package com.example.stream

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * Pure timestamp shifter for SRT, WebVTT, and ASS/SSA subtitles.
 * Supports both positive (+ms, delay) and negative (-ms, advance) offsets,
 * clamping shifted cues to >= 0 ms so subtitles stay valid for Media3.
 */
object SubtitleTimeShifter {

    private val SRT_CUE_REGEX = Regex(
        """(\d{1,2}):(\d{2}):(\d{2})[,.](\d{1,3})\s*-->\s*(\d{1,2}):(\d{2}):(\d{2})[,.](\d{1,3})"""
    )

    private val VTT_CUE_REGEX = Regex(
        """(?:(\d{1,2}):)?(\d{2}):(\d{2})[.,](\d{1,3})\s*-->\s*(?:(\d{1,2}):)?(\d{2}):(\d{2})[.,](\d{1,3})"""
    )

    private val ASS_DIALOGUE_REGEX = Regex(
        """^(Dialogue:\s*\d+,)(\d+:\d{2}:\d{2}\.\d{2})(,)(\d+:\d{2}:\d{2}\.\d{2})(,.*)$""",
        RegexOption.MULTILINE
    )

    fun shiftSubtitleContent(content: String, mimeType: String, delayMs: Long): String {
        if (delayMs == 0L || content.isBlank()) return content
        val trimmed = content.trimStart('\uFEFF', ' ', '\t', '\r', '\n')
        return when {
            mimeType.contains("vtt", ignoreCase = true) || trimmed.startsWith("WEBVTT", ignoreCase = true) ->
                shiftVtt(content, delayMs)
            mimeType.contains("ssa", ignoreCase = true) ||
                mimeType.contains("ass", ignoreCase = true) ||
                trimmed.contains("[Events]", ignoreCase = true) ||
                trimmed.contains("Dialogue:", ignoreCase = true) ->
                shiftAss(content, delayMs)
            else -> shiftSrt(content, delayMs)
        }
    }

    fun shiftSrt(content: String, delayMs: Long): String {
        if (delayMs == 0L) return content
        return SRT_CUE_REGEX.replace(content) { match ->
            val startMs = parseHmsMs(
                match.groupValues[1],
                match.groupValues[2],
                match.groupValues[3],
                match.groupValues[4]
            )
            val endMs = parseHmsMs(
                match.groupValues[5],
                match.groupValues[6],
                match.groupValues[7],
                match.groupValues[8]
            )
            val newStart = (startMs + delayMs).coerceAtLeast(0L)
            val newEnd = (endMs + delayMs).coerceAtLeast(newStart + 200L)
            "${formatSrtTime(newStart)} --> ${formatSrtTime(newEnd)}"
        }
    }

    fun shiftVtt(content: String, delayMs: Long): String {
        if (delayMs == 0L) return content
        return VTT_CUE_REGEX.replace(content) { match ->
            val startMs = parseHmsMs(
                match.groupValues[1].ifEmpty { "0" },
                match.groupValues[2],
                match.groupValues[3],
                match.groupValues[4]
            )
            val endMs = parseHmsMs(
                match.groupValues[5].ifEmpty { "0" },
                match.groupValues[6],
                match.groupValues[7],
                match.groupValues[8]
            )
            val newStart = (startMs + delayMs).coerceAtLeast(0L)
            val newEnd = (endMs + delayMs).coerceAtLeast(newStart + 200L)
            "${formatVttTime(newStart)} --> ${formatVttTime(newEnd)}"
        }
    }

    fun shiftAss(content: String, delayMs: Long): String {
        if (delayMs == 0L) return content
        return ASS_DIALOGUE_REGEX.replace(content) { match ->
            val prefix = match.groupValues[1]
            val startMs = parseAssTime(match.groupValues[2])
            val comma = match.groupValues[3]
            val endMs = parseAssTime(match.groupValues[4])
            val tail = match.groupValues[5]
            val newStart = (startMs + delayMs).coerceAtLeast(0L)
            val newEnd = (endMs + delayMs).coerceAtLeast(newStart + 200L)
            "$prefix${formatAssTime(newStart)}$comma${formatAssTime(newEnd)}$tail"
        }
    }

    suspend fun createShiftedSubtitleFile(
        context: Context,
        sourceUriString: String,
        mimeType: String,
        delayMs: Long
    ): Uri? = withContext(Dispatchers.IO) {
        if (delayMs == 0L) return@withContext Uri.parse(sourceUriString)
        runCatching {
            val sourceUri = Uri.parse(sourceUriString)
            val rawText = readSubtitleText(context, sourceUri) ?: return@runCatching null
            val shifted = shiftSubtitleContent(rawText, mimeType, delayMs)

            val ext = when {
                mimeType.contains("vtt", ignoreCase = true) -> "vtt"
                mimeType.contains("ssa", ignoreCase = true) || mimeType.contains("ass", ignoreCase = true) -> "ass"
                else -> "srt"
            }
            val subDir = File(context.cacheDir, "subtitles").apply { mkdirs() }
            // Keep cache tidy by deleting older shifted copies
            subDir.listFiles()?.filter { it.name.startsWith("shifted_") }?.forEach { it.delete() }
            val safeHash = (sourceUriString.hashCode().toUInt().toString(16))
            val outFile = File(subDir, "shifted_${safeHash}_${delayMs}.$ext")
            outFile.writeText(shifted, StandardCharsets.UTF_8)
            Uri.fromFile(outFile)
        }.getOrNull()
    }

    private fun readSubtitleText(context: Context, uri: Uri): String? {
        if (uri.scheme == "file" || uri.scheme.isNullOrBlank()) {
            val path = uri.path ?: return null
            val f = File(path)
            if (f.exists()) return f.readText(StandardCharsets.UTF_8)
        }
        return context.contentResolver.openInputStream(uri)?.use { stream ->
            stream.readBytes().toString(StandardCharsets.UTF_8)
        }
    }

    private fun parseHmsMs(h: String, m: String, s: String, msRaw: String): Long {
        val hours = h.toLongOrNull() ?: 0L
        val mins = m.toLongOrNull() ?: 0L
        val secs = s.toLongOrNull() ?: 0L
        val msPadded = when (msRaw.length) {
            1 -> "${msRaw}00"
            2 -> "${msRaw}0"
            else -> msRaw.take(3)
        }
        val millis = msPadded.toLongOrNull() ?: 0L
        return ((hours * 3600L + mins * 60L + secs) * 1000L) + millis
    }

    private fun formatSrtTime(totalMs: Long): String {
        val clamped = totalMs.coerceAtLeast(0L)
        val hours = clamped / 3_600_000L
        val mins = (clamped % 3_600_000L) / 60_000L
        val secs = (clamped % 60_000L) / 1000L
        val ms = clamped % 1000L
        return String.format(Locale.US, "%02d:%02d:%02d,%03d", hours, mins, secs, ms)
    }

    private fun formatVttTime(totalMs: Long): String {
        val clamped = totalMs.coerceAtLeast(0L)
        val hours = clamped / 3_600_000L
        val mins = (clamped % 3_600_000L) / 60_000L
        val secs = (clamped % 60_000L) / 1000L
        val ms = clamped % 1000L
        return String.format(Locale.US, "%02d:%02d:%02d.%03d", hours, mins, secs, ms)
    }

    private fun parseAssTime(raw: String): Long {
        val parts = raw.split(':', '.')
        if (parts.size < 4) return 0L
        val h = parts[0].toLongOrNull() ?: 0L
        val m = parts[1].toLongOrNull() ?: 0L
        val s = parts[2].toLongOrNull() ?: 0L
        val cs = parts[3].take(2).padEnd(2, '0').toLongOrNull() ?: 0L
        return ((h * 3600L + m * 60L + s) * 1000L) + cs * 10L
    }

    private fun formatAssTime(totalMs: Long): String {
        val clamped = totalMs.coerceAtLeast(0L)
        val hours = clamped / 3_600_000L
        val mins = (clamped % 3_600_000L) / 60_000L
        val secs = (clamped % 60_000L) / 1000L
        val cs = (clamped % 1000L) / 10L
        return String.format(Locale.US, "%d:%02d:%02d.%02d", hours, mins, secs, cs)
    }
}
