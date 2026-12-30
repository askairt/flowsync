package com.example.engine

import kotlin.math.ceil
import kotlin.math.roundToInt

/** One output frame to render through the interpolated pipeline. */
data class ClipExportFrame(
    /** Presentation timestamp relative to the clip start, microseconds. */
    val presentationTimeUs: Long,
    /** Index of the source frame pair (prev = index, curr = index + 1). */
    val sourceFrameIndex: Int,
    /** Interpolation phase in 0..1 between prev and curr. */
    val alpha: Float
)

data class ClipExportValidation(
    val valid: Boolean,
    val message: String,
    val startMs: Long = 0L,
    val endMs: Long = 0L,
    val durationMs: Long = 0L,
    val capped: Boolean = false
)

data class ClipExportPreset(
    val width: Int,
    val height: Int,
    val outputFps: Int,
    val videoBitrate: Int,
    val audioBitrate: Int,
    val mimeType: String
)

enum class ClipExportRangeMode { A_B, WHOLE_VIDEO, CUSTOM }

/**
 * Pure frame-schedule / cap / bitrate math for [ClipExporter]. Kept free of Android classes so the
 * 30 s cap, 60/120 FPS schedule and encoder settings are covered by fast JVM unit tests.
 */
object ClipExportMath {
    const val MAX_DURATION_MS = 30_000L
    const val MIN_DURATION_MS = 500L
    const val OUTPUT_FPS_60 = 60
    const val OUTPUT_FPS_120 = 120

    /**
     * Resolves the range a user picked in the dedicated Export sheet into a validated span.
     *
     * - [ClipExportRangeMode.A_B]: the stored A–B loop points.
     * - [ClipExportRangeMode.WHOLE_VIDEO]: `0..duration`; still subject to [MAX_DURATION_MS],
     *   so a long video exports its first 30 s and reports `capped = true`.
     * - [ClipExportRangeMode.CUSTOM]: the typed start/duration inputs.
     *
     * Every mode runs through [validateRange], so the 0.5 s minimum and the 30 s cap always hold.
     */
    fun resolveRange(
        mode: ClipExportRangeMode,
        durationMs: Long,
        abStartMs: Long?,
        abEndMs: Long?,
        customStartMs: Long = 0L,
        customDurationMs: Long = 0L
    ): ClipExportValidation = when (mode) {
        ClipExportRangeMode.A_B -> validateRange(abStartMs ?: -1L, abEndMs ?: -1L, durationMs)
        ClipExportRangeMode.WHOLE_VIDEO -> validateRange(0L, durationMs, durationMs)
        ClipExportRangeMode.CUSTOM -> validateRange(customStartMs, customStartMs + customDurationMs, durationMs)
    }

    /** Validates and clamps any export range to the 30 s export cap. */
    fun validateRange(startMs: Long, endMs: Long, durationMs: Long = 0L): ClipExportValidation {
        val safeStart = startMs.coerceAtLeast(0L)
        val rawEnd = if (durationMs > 0L) endMs.coerceAtMost(durationMs) else endMs
        if (rawEnd <= safeStart) {
            return ClipExportValidation(false, "Choose a start before the end (the range must be at least 0.5 s).")
        }
        val span = rawEnd - safeStart
        if (span < MIN_DURATION_MS) {
            return ClipExportValidation(false, "Clip is too short (minimum 0.5 s).")
        }
        val cappedEnd = safeStart + span.coerceAtMost(MAX_DURATION_MS)
        val duration = cappedEnd - safeStart
        return ClipExportValidation(
            valid = true,
            message = if (cappedEnd < rawEnd) {
                "Clip capped at 30 s (${(duration / 1000.0).let { "%.1f".format(java.util.Locale.US, it) }} s)"
            } else {
                "Exporting ${(duration / 1000.0).let { "%.1f".format(java.util.Locale.US, it) }} s"
            },
            startMs = safeStart,
            endMs = cappedEnd,
            durationMs = duration,
            capped = cappedEnd < rawEnd
        )
    }

    fun clampOutputFps(requested: Int): Int = if (requested >= 100) OUTPUT_FPS_120 else OUTPUT_FPS_60

    /** Total output frames for [durationMs] at [outputFps] (at least one frame). */
    fun outputFrameCount(durationMs: Long, outputFps: Int): Int {
        val safeDuration = durationMs.coerceIn(0L, MAX_DURATION_MS)
        val fps = clampOutputFps(outputFps)
        return ceil(safeDuration * fps / 1_000.0).toInt().coerceAtLeast(1)
    }

    fun sourceFpsOrDefault(reportedFps: Float): Float {
        val fps = reportedFps.takeIf { it.isFinite() && it > 1f } ?: 24f
        return fps.coerceIn(12f, 120f)
    }

    /**
     * Builds the deterministic interpolation schedule for a clip: every output frame time maps to
     * the source pair [sourceFrameIndex, sourceFrameIndex + 1] and the alpha within that pair.
     */
    fun frameSchedule(
        durationMs: Long,
        sourceFps: Float,
        outputFps: Int
    ): List<ClipExportFrame> {
        val safeDuration = durationMs.coerceIn(0L, MAX_DURATION_MS)
        val srcFps = sourceFpsOrDefault(sourceFps)
        val outFps = clampOutputFps(outputFps)
        val count = outputFrameCount(safeDuration, outFps)
        val sourceIntervalUs = 1_000_000.0 / srcFps
        val outputIntervalUs = 1_000_000.0 / outFps
        return buildList(count) {
            for (frame in 0 until count) {
                val tUs = (frame * outputIntervalUs).toLong()
                val rawIndex = tUs / sourceIntervalUs
                val baseIndex = rawIndex.toInt().coerceAtLeast(0)
                val alpha = (rawIndex - baseIndex).toFloat().coerceIn(0f, 1f)
                add(
                    ClipExportFrame(
                        presentationTimeUs = tUs,
                        sourceFrameIndex = baseIndex,
                        alpha = alpha
                    )
                )
            }
        }
    }

    /** Rough H.264/HEVC bitrate ladder for the chosen resolution and output cadence. */
    fun videoBitrate(width: Int, height: Int, outputFps: Int): Int {
        val w = width.coerceIn(240, 3840)
        val h = height.coerceIn(240, 2160)
        val pixels = w.toLong() * h.toLong()
        val fps = clampOutputFps(outputFps).toLong()
        val bitsPerPixel = 0.09
        val raw = (pixels * fps * bitsPerPixel).toLong()
        return raw.coerceIn(2_000_000L, 24_000_000L).toInt()
    }

    fun audioBitrate(): Int = 192_000

    fun preset(width: Int, height: Int, outputFps: Int, preferHevc: Boolean = false): ClipExportPreset {
        val safeW = width.coerceIn(240, 3840) and 0xFFFFFFFE.toInt()
        val safeH = height.coerceIn(240, 2160) and 0xFFFFFFFE.toInt()
        val fps = clampOutputFps(outputFps)
        return ClipExportPreset(
            width = safeW,
            height = safeH,
            outputFps = fps,
            videoBitrate = videoBitrate(safeW, safeH, fps),
            audioBitrate = audioBitrate(),
            mimeType = if (preferHevc) "video/hevc" else "video/avc"
        )
    }

    fun progressPercent(positionMs: Long, durationMs: Long): Int {
        if (durationMs <= 0L) return 0
        return ((positionMs.toFloat() / durationMs.toFloat()) * 100f)
            .roundToInt()
            .coerceIn(0, 100)
    }

    fun etaSeconds(processedMs: Long, totalMs: Long, elapsedMs: Long): Int {
        if (processedMs <= 0L || totalMs <= 0L || elapsedMs <= 0L) return 0
        val rate = processedMs.toDouble() / elapsedMs.toDouble()
        if (rate <= 0.0) return 0
        return ((totalMs - processedMs).coerceAtLeast(0L) / rate / 1000.0).roundToInt().coerceAtLeast(0)
    }
}
