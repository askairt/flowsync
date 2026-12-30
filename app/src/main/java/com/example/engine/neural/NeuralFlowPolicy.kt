package com.example.engine.neural

import com.example.data.ComputeBackend
import com.example.data.MotionVectorGrid
import com.example.data.UpscalerMode
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

/**
 * Pure decision + encoding math for the optional TFLite neural backends (neural optical flow via
 * NNAPI and neural super-resolution). Kept Android-free so the fallback chain, grid mapping and
 * flow-texture encoding are unit-testable on the JVM exactly like [com.example.engine.CpuMotionEstimator].
 *
 * Model contract (drop-in assets, no model is bundled — see NeuralBackendManager):
 *  - `assets/models/flow_net.tflite`: FLOAT32 input `[1, H, W, 2]` = (prevLuma, currLuma) / 255,
 *    FLOAT32 output `[1, gh, gw, 2]` = per-cell optical flow in normalized UV units (dx/width, dy/height).
 *  - `assets/models/sr_x2.tflite`: FLOAT32 input `[1, H, W, 3]` RGB / 255, output `[1, 2H, 2W, 3]`.
 *
 * Any model that does not match the contract is rejected at load time and the engine falls back
 * to the proven GPU/CPU block matcher or the CAS shader upscaler.
 */
object NeuralBackendPolicy {

    /** Effective flow backend after availability fallback. NEURAL_NNAPI without a loaded model runs CPU. */
    fun resolveFlowBackend(preference: ComputeBackend, neuralFlowAvailable: Boolean): ComputeBackend =
        if (preference == ComputeBackend.NEURAL_NNAPI && !neuralFlowAvailable) {
            ComputeBackend.CPU_MULTICORE
        } else {
            preference
        }

    /** Effective upscaler after availability fallback. NEURAL_SR without a model degrades to CAS Sharp. */
    fun resolveUpscaler(requested: UpscalerMode, neuralSrAvailable: Boolean): UpscalerMode =
        if (requested == UpscalerMode.NEURAL_SR && !neuralSrAvailable) UpscalerMode.CAS_SHARP else requested

    /**
     * Analysis grid for a luma frame, mirroring [com.example.engine.CpuMotionEstimator]'s
     * grid → macroblock mapping so neural and CPU results are drop-in interchangeable.
     */
    fun analysisGrid(width: Int, height: Int, grid: MotionVectorGrid): Pair<Int, Int> {
        val blockSize = when (grid) {
            MotionVectorGrid.FINE_8PX -> 4
            MotionVectorGrid.BALANCED_12PX -> 6
            MotionVectorGrid.COARSE_16PX -> 8
        }
        return max(4, width / blockSize) to max(4, height / blockSize)
    }
}

/**
 * Pure encoding of a neural flow field into the RGBA8 byte layout consumed by
 * [com.example.engine.SvpGlRenderer.uploadCpuFlowTexture]: R = encoded flow X, G = encoded flow Y,
 * B = confidence, A = divergence/occlusion. Neural flow is already spatially smooth, so it is
 * encoded at full confidence with zero divergence (the present shader then skips the occlusion
 * fill branch instead of guessing).
 */
object NeuralFlowEncoder {

    /**
     * Encoding range for the neural field. The CPU estimator derives this from its search radius;
     * a neural net has no radius, so a generous fixed headroom covers realistic inter-frame motion
     * without clipping. The renderer decodes with the same value the result reports.
     */
    const val MAX_FLOW_UV = 0.35f

    /** Mean |prev - curr| luma difference (subsampled like the CPU estimator's scene-cut probe). */
    fun meanLumaDiff(prevLuma: ByteArray, currLuma: ByteArray, width: Int, height: Int): Float {
        var sum = 0L
        var samples = 0
        var y = 2
        while (y < height - 2) {
            val rowOff = y * width
            var x = 2
            while (x < width - 2) {
                val p = prevLuma[rowOff + x].toInt() and 0xFF
                val c = currLuma[rowOff + x].toInt() and 0xFF
                sum += abs(p - c)
                samples++
                x += 3
            }
            y += 3
        }
        return if (samples > 0) sum.toFloat() / (samples * 255f) else 0f
    }

    /** Nearest-neighbour luma resample (frame → model input resolution). */
    fun resampleLuma(
        src: ByteArray,
        srcW: Int,
        srcH: Int,
        dstW: Int,
        dstH: Int,
        out: ByteArray
    ) {
        val xScale = srcW.toFloat() / dstW.coerceAtLeast(1)
        val yScale = srcH.toFloat() / dstH.coerceAtLeast(1)
        for (dy in 0 until dstH) {
            val sy = (dy * yScale).toInt().coerceIn(0, srcH - 1)
            for (dx in 0 until dstW) {
                val sx = (dx * xScale).toInt().coerceIn(0, srcW - 1)
                out[dy * dstW + dx] = src[sy * srcW + sx]
            }
        }
    }

    /** Bilinear resample of a coarse model grid onto the analysis grid (UV units preserved). */
    fun resampleGrid(
        srcW: Int,
        srcH: Int,
        dstW: Int,
        dstH: Int,
        srcU: FloatArray,
        srcV: FloatArray,
        dstU: FloatArray,
        dstV: FloatArray
    ) {
        val xScale = srcW.toFloat() / dstW.coerceAtLeast(1)
        val yScale = srcH.toFloat() / dstH.coerceAtLeast(1)
        for (dy in 0 until dstH) {
            val fy = ((dy + 0.5f) * yScale - 0.5f).coerceAtLeast(0f)
            val y0 = fy.toInt().coerceIn(0, srcH - 1)
            val y1 = (y0 + 1).coerceIn(0, srcH - 1)
            val wy = fy - y0
            for (dx in 0 until dstW) {
                val fx = ((dx + 0.5f) * xScale - 0.5f).coerceAtLeast(0f)
                val x0 = fx.toInt().coerceIn(0, srcW - 1)
                val x1 = (x0 + 1).coerceIn(0, srcW - 1)
                val wx = fx - x0
                val u00 = srcU[y0 * srcW + x0]
                val u10 = srcU[y0 * srcW + x1]
                val u01 = srcU[y1 * srcW + x0]
                val u11 = srcU[y1 * srcW + x1]
                dstU[dy * dstW + dx] =
                    (u00 * (1 - wx) + u10 * wx) * (1 - wy) + (u01 * (1 - wx) + u11 * wx) * wy
                val v00 = srcV[y0 * srcW + x0]
                val v10 = srcV[y0 * srcW + x1]
                val v01 = srcV[y1 * srcW + x0]
                val v11 = srcV[y1 * srcW + x1]
                dstV[dy * dstW + dx] =
                    (v00 * (1 - wx) + v10 * wx) * (1 - wy) + (v01 * (1 - wx) + v11 * wx) * wy
            }
        }
    }

    /**
     * Encode a flow field into the RGBA8 layout of [com.example.engine.CpuMotionEstimator.CpuFlowResult]:
     * R/G = (uv / maxFlowUv) * 0.5 + 0.5, B = confidence (full for neural), A = divergence (zero).
     */
    fun encode(
        flowU: FloatArray,
        flowV: FloatArray,
        cols: Int,
        rows: Int,
        maxFlowUv: Float = MAX_FLOW_UV
    ): ByteArray {
        val total = cols * rows
        val rgba = ByteArray(total * 4)
        var idx = 0
        for (i in 0 until total) {
            val encX = (((flowU[i] / maxFlowUv) * 0.5f + 0.5f).coerceIn(0f, 1f) * 255f).toInt()
            val encY = (((flowV[i] / maxFlowUv) * 0.5f + 0.5f).coerceIn(0f, 1f) * 255f).toInt()
            rgba[idx] = encX.toByte()
            rgba[idx + 1] = encY.toByte()
            rgba[idx + 2] = 255.toByte() // neural flow: full confidence
            rgba[idx + 3] = 0 // no divergence estimate from a single forward field
            idx += 4
        }
        return rgba
    }

    /** Mean motion magnitude in pixels, matching the CPU result's avgMotionPx semantics. */
    fun avgMotionPx(flowU: FloatArray, flowV: FloatArray, cols: Int, rows: Int, width: Int, height: Int): Float {
        val total = cols * rows
        if (total <= 0) return 0f
        var sum = 0f
        for (i in 0 until total) {
            sum += hypot(flowU[i] * width, flowV[i] * height)
        }
        return sum / total
    }
}