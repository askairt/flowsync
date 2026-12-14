package com.example.engine

import com.example.data.BenchmarkGridResult
import com.example.data.BenchmarkSummary
import com.example.data.ComputeBackend
import com.example.data.GpuCapabilities
import com.example.data.MotionVectorGrid
import com.example.data.TargetFpsMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * On-device multi-core CPU optical-flow benchmark and auto-tuner.
 *
 * Measures live frame time of the CpuMotionEstimator across FINE_8PX, BALANCED_12PX and
 * COARSE_16PX grids and recommends a grid / target FPS combination. The GPU path now runs the
 * same block-matching algorithm on the GPU, so estimator timing is representative of both.
 */
object FlowSyncBenchmark {

    suspend fun runBenchmark(
        capabilities: GpuCapabilities,
        cpuThreads: Int,
        onProgress: (label: String, fraction: Float) -> Unit
    ): BenchmarkSummary = withContext(Dispatchers.Default) {
        val results = runCpuBenchmark(capabilities, cpuThreads, onProgress)
        recommendPresetFromResults(
            results = results,
            capabilities = capabilities,
            backendUsed = if (capabilities.isSoftwareRenderer) {
                ComputeBackend.CPU_MULTICORE
            } else {
                ComputeBackend.GPU_GLES3_ADRENO
            }
        )
    }

    /**
     * Pure-JVM testable recommendation engine.
     * Selects the sharpest motion grid that stays within 80% of the frame budget to prevent drops.
     */
    fun recommendPresetFromResults(
        results: List<BenchmarkGridResult>,
        capabilities: GpuCapabilities,
        backendUsed: ComputeBackend
    ): BenchmarkSummary {
        val displayHz = capabilities.maxDisplayHz.coerceIn(60f, 165f)
        val displayBudgetMs = (1000f / displayHz) * 0.80f
        val budget60Ms = (1000f / 60f) * 0.80f

        val orderedBySharpness = listOf(
            MotionVectorGrid.FINE_8PX,
            MotionVectorGrid.BALANCED_12PX,
            MotionVectorGrid.COARSE_16PX
        )
        val byGrid = results.associateBy { it.grid }

        val bestForDisplay = orderedBySharpness
            .mapNotNull { byGrid[it] }
            .firstOrNull { it.avgFrameTimeMs <= displayBudgetMs }

        val bestFor60 = orderedBySharpness
            .mapNotNull { byGrid[it] }
            .firstOrNull { it.avgFrameTimeMs <= budget60Ms }

        val recommendedGrid: MotionVectorGrid
        val recommendedTargetFps: TargetFpsMode
        val verdict: String

        when {
            bestForDisplay != null -> {
                recommendedGrid = bestForDisplay.grid
                recommendedTargetFps = if (displayHz >= 85f) TargetFpsMode.MATCH_DISPLAY else TargetFpsMode.FPS_60
                verdict = "${recommendedGrid.label} averaged ${"%.1f".format(bestForDisplay.avgFrameTimeMs)} ms/frame — sustains full ${displayHz.roundToInt()} Hz with headroom."
            }
            bestFor60 != null -> {
                recommendedGrid = bestFor60.grid
                recommendedTargetFps = TargetFpsMode.FPS_60
                verdict = "${recommendedGrid.label} averaged ${"%.1f".format(bestFor60.avgFrameTimeMs)} ms/frame — locked 60 FPS recommended to avoid drops at ${displayHz.roundToInt()} Hz."
            }
            else -> {
                val fastest = results.minByOrNull { it.avgFrameTimeMs }
                recommendedGrid = fastest?.grid ?: MotionVectorGrid.COARSE_16PX
                recommendedTargetFps = TargetFpsMode.MULTIPLIER_2X
                val msStr = fastest?.let { "%.1f".format(it.avgFrameTimeMs) } ?: "—"
                verdict = "Heavy load (${msStr} ms/frame on ${recommendedGrid.label}) — 2× Source with Coarse 16 px grid keeps frame pacing steady."
            }
        }

        val deviceLabel = capabilities.adrenoModel
            ?: capabilities.glRenderer.ifBlank { "${capabilities.cpuCores}-core CPU" }

        return BenchmarkSummary(
            backendUsed = backendUsed,
            deviceLabel = deviceLabel,
            displayHz = displayHz,
            gridResults = orderedBySharpness.mapNotNull { byGrid[it] },
            recommendedGrid = recommendedGrid,
            recommendedBackend = backendUsed,
            recommendedTargetFps = recommendedTargetFps,
            verdictNote = verdict
        )
    }

    private fun buildResult(
        grid: MotionVectorGrid,
        avgMs: Float,
        displayHz: Float
    ): BenchmarkGridResult {
        val safeMs = avgMs.coerceAtLeast(0.15f)
        val maxFps = (1000f / safeMs).coerceIn(1f, 999f)
        return BenchmarkGridResult(
            grid = grid,
            avgFrameTimeMs = safeMs,
            estimatedMaxFps = maxFps,
            sustains60Fps = safeMs <= (1000f / 60f) * 0.80f,
            sustainsDisplayHz = safeMs <= (1000f / displayHz.coerceAtLeast(60f)) * 0.80f
        )
    }

    private suspend fun runCpuBenchmark(
        capabilities: GpuCapabilities,
        cpuThreads: Int,
        onProgress: (String, Float) -> Unit
    ): List<BenchmarkGridResult> {
        val w = 128
        val h = 72
        val prev = ByteArray(w * h)
        val curr = ByteArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val v1 = ((sin(x * 0.19) * 60.0 + cos(y * 0.23) * 55.0 + 128.0).toInt()).coerceIn(0, 255)
                val sx = (x - 3).coerceIn(0, w - 1)
                val sy = (y - 1).coerceIn(0, h - 1)
                val v2 = ((sin(sx * 0.19) * 60.0 + cos(sy * 0.23) * 55.0 + 128.0).toInt()).coerceIn(0, 255)
                prev[y * w + x] = v1.toByte()
                curr[y * w + x] = v2.toByte()
            }
        }

        val estimator = CpuMotionEstimator()
        val grids = listOf(
            MotionVectorGrid.FINE_8PX,
            MotionVectorGrid.BALANCED_12PX,
            MotionVectorGrid.COARSE_16PX
        )
        val results = mutableListOf<BenchmarkGridResult>()
        val iterations = 14

        grids.forEachIndexed { idx, grid ->
            // Warmup 2 frames
            repeat(2) {
                estimator.estimateFlow(prev, curr, w, h, grid, 0.35f, cpuThreads)
            }
            var totalMs = 0f
            for (i in 0 until iterations) {
                val frac = (idx.toFloat() + (i + 1f) / iterations) / grids.size.toFloat()
                onProgress("CPU ${grid.label} (${i + 1}/$iterations)", frac)
                val r = estimator.estimateFlow(prev, curr, w, h, grid, 0.35f, cpuThreads)
                totalMs += r.computeTimeMs
            }
            // Add small 1.6ms GPU warp/present overhead estimate to reflect real end-to-end frame time
            val avgMs = (totalMs / iterations) + 1.6f
            results += buildResult(grid, avgMs, capabilities.maxDisplayHz)
        }
        return results
    }

}
