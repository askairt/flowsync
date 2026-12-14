package com.example.engine

import com.example.data.MotionVectorGrid
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Multi-threaded Android CPU Block-Matching Motion Estimator (SVP / MVTools style).
 *
 * Performs:
 * 1. Global frame SAD scene-cut detection.
 * 2. Parallelized Large-Diamond -> Small-Diamond Search Pattern (LDSP/SDSP) block matching
 *    across Android CPU cores, with bounded (early-exit) SAD evaluation.
 * 3. Parabolic sub-pixel motion vector refinement.
 * 4. 3x3 spatial vector median regularization & occlusion divergence estimation to suppress halos.
 */
class CpuMotionEstimator {

    data class CpuFlowResult(
        val gridCols: Int,
        val gridRows: Int,
        val rgbaFlowBytes: ByteArray,
        val isSceneCut: Boolean,
        val avgMotionPx: Float,
        val computeTimeMs: Float,
        /**
         * Maximum motion-vector magnitude (in normalized UV units) that [rgbaFlowBytes] can
         * represent. A single value scales both axes, so it must cover the larger of
         * `searchRadius / width` and `searchRadius / height`. Passing this back to the warp
         * shader keeps vertical motion from being clipped: the previous fixed [MAX_FLOW_UV]
         * constant only matched the horizontal search range on a 16:9 luma buffer, silently
         * saturating (and mis-warping) vertical pans and scrolling content.
         */
        val maxFlowUv: Float = MAX_FLOW_UV
    )

    companion object {
        // Large Diamond Search Pattern (9 points)
        private val LDSP_DX = intArrayOf(0, 0, 2, 1, 0, -1, -2, -1, 1)
        private val LDSP_DY = intArrayOf(0, -2, 0, -1, 2, 1, 0, -1, 1)

        // Small Diamond Search Pattern (5 points)
        private val SDSP_DX = intArrayOf(0, 0, 1, 0, -1)
        private val SDSP_DY = intArrayOf(0, -1, 0, 1, 0)

        /**
         * Fallback normalisation constant retained for source compatibility. Live callers should
         * prefer [CpuFlowResult.maxFlowUv], which is derived from the active search radius.
         */
        const val MAX_FLOW_UV = 0.085f
    }

    suspend fun estimateFlow(
        prevLuma: ByteArray,
        currLuma: ByteArray,
        width: Int,
        height: Int,
        grid: MotionVectorGrid,
        sceneCutThreshold: Float,
        threadCount: Int
    ): CpuFlowResult = coroutineScope {
        val startNs = System.nanoTime()

        // Map user grid preference to analysis macroblock size on the downscaled luma frame
        val blockSize = when (grid) {
            MotionVectorGrid.FINE_8PX -> 4
            MotionVectorGrid.BALANCED_12PX -> 6
            MotionVectorGrid.COARSE_16PX -> 8
        }
        val searchRadius = when (grid) {
            MotionVectorGrid.FINE_8PX -> 7
            MotionVectorGrid.BALANCED_12PX -> 9
            MotionVectorGrid.COARSE_16PX -> 11
        }

        // One UV scale that covers the whole search range on both axes (+0.5px sub-pixel headroom).
        val maxFlowUv = (searchRadius + 0.5f) / min(width, height).coerceAtLeast(1).toFloat()

        val cols = max(4, width / blockSize)
        val rows = max(4, height / blockSize)
        val totalBlocks = cols * rows

        // 1. Fast subsampled global SAD for scene-cut detection
        var globalDiffSum = 0L
        var globalSamples = 0
        var y = 2
        while (y < height - 2) {
            val rowOff = y * width
            var x = 2
            while (x < width - 2) {
                val p = prevLuma[rowOff + x].toInt() and 0xFF
                val c = currLuma[rowOff + x].toInt() and 0xFF
                globalDiffSum += abs(p - c)
                globalSamples++
                x += 3
            }
            y += 3
        }
        val normalizedGlobalDiff = if (globalSamples > 0) {
            globalDiffSum.toFloat() / (globalSamples * 255f)
        } else 0f

        val isSceneCut = normalizedGlobalDiff > sceneCutThreshold
        if (isSceneCut) {
            val zeroRgba = ByteArray(totalBlocks * 4)
            var idx = 0
            while (idx < zeroRgba.size) {
                zeroRgba[idx] = 128.toByte()
                zeroRgba[idx + 1] = 128.toByte()
                zeroRgba[idx + 2] = 0
                zeroRgba[idx + 3] = 255.toByte()
                idx += 4
            }
            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000f
            return@coroutineScope CpuFlowResult(
                gridCols = cols,
                gridRows = rows,
                rgbaFlowBytes = zeroRgba,
                isSceneCut = true,
                avgMotionPx = 0f,
                computeTimeMs = elapsedMs,
                maxFlowUv = maxFlowUv
            )
        }

        // 2. Parallel Diamond-Search Block Matching across CPU worker slices
        val rawVx = FloatArray(totalBlocks)
        val rawVy = FloatArray(totalBlocks)
        val rawConf = FloatArray(totalBlocks)

        val workers = threadCount.coerceIn(1, rows)
        val rowsPerWorker = (rows + workers - 1) / workers

        val jobs = (0 until workers).map { workerIdx ->
            val startRow = workerIdx * rowsPerWorker
            val endRow = min(rows, startRow + rowsPerWorker)
            async(Dispatchers.Default) {
                // Reused per worker: clamped column indices for the shifted "current" block.
                val xIdx = IntArray(blockSize)
                for (by in startRow until endRow) {
                    val py = min(by * blockSize, max(0, height - blockSize))
                    for (bx in 0 until cols) {
                        val px = min(bx * blockSize, max(0, width - blockSize))
                        val blockIndex = by * cols + bx

                        // Zero-motion baseline SAD (gives slight stability preference to static backgrounds)
                        val zeroSad = blockSad(
                            prevLuma, currLuma, width, height, px, py, 0, 0, blockSize, Int.MAX_VALUE, xIdx
                        )
                        var bestDx = 0
                        var bestDy = 0
                        var bestSad = zeroSad - (blockSize * blockSize * 2) // small static bias

                        // Coarse LDSP iterations (bounded SAD aborts early once it cannot win)
                        var cx = 0
                        var cy = 0
                        for (iter in 0 until 4) {
                            var improved = false
                            var nextX = cx
                            var nextY = cy
                            for (p in 1 until LDSP_DX.size) {
                                val tx = cx + LDSP_DX[p]
                                val ty = cy + LDSP_DY[p]
                                if (abs(tx) > searchRadius || abs(ty) > searchRadius) continue
                                val sad = blockSad(
                                    prevLuma, currLuma, width, height, px, py, tx, ty, blockSize, bestSad, xIdx
                                )
                                if (sad < bestSad) {
                                    bestSad = sad
                                    bestDx = tx
                                    bestDy = ty
                                    nextX = tx
                                    nextY = ty
                                    improved = true
                                }
                            }
                            cx = nextX
                            cy = nextY
                            if (!improved) break
                        }

                        // Fine SDSP refinement
                        for (p in 1 until SDSP_DX.size) {
                            val tx = bestDx + SDSP_DX[p]
                            val ty = bestDy + SDSP_DY[p]
                            if (abs(tx) > searchRadius || abs(ty) > searchRadius) continue
                            val sad = blockSad(
                                prevLuma, currLuma, width, height, px, py, tx, ty, blockSize, bestSad, xIdx
                            )
                            if (sad < bestSad) {
                                bestSad = sad
                                bestDx = tx
                                bestDy = ty
                            }
                        }

                        // Parabolic sub-pixel refinement along X and Y (exact SADs required here)
                        val sadLeft = blockSad(
                            prevLuma, currLuma, width, height, px, py, bestDx - 1, bestDy, blockSize, Int.MAX_VALUE, xIdx
                        )
                        val sadRight = blockSad(
                            prevLuma, currLuma, width, height, px, py, bestDx + 1, bestDy, blockSize, Int.MAX_VALUE, xIdx
                        )
                        val sadUp = blockSad(
                            prevLuma, currLuma, width, height, px, py, bestDx, bestDy - 1, blockSize, Int.MAX_VALUE, xIdx
                        )
                        val sadDown = blockSad(
                            prevLuma, currLuma, width, height, px, py, bestDx, bestDy + 1, blockSize, Int.MAX_VALUE, xIdx
                        )

                        val denomX = (sadLeft - 2 * bestSad + sadRight).toFloat()
                        val subX = if (abs(denomX) > 4f) {
                            (0.5f * (sadLeft - sadRight) / denomX).coerceIn(-0.5f, 0.5f)
                        } else 0f

                        val denomY = (sadUp - 2 * bestSad + sadDown).toFloat()
                        val subY = if (abs(denomY) > 4f) {
                            (0.5f * (sadUp - sadDown) / denomY).coerceIn(-0.5f, 0.5f)
                        } else 0f

                        val normBlockSad = max(0, bestSad).toFloat() / (blockSize * blockSize * 255f)
                        rawVx[blockIndex] = (bestDx + subX) / width.toFloat()
                        rawVy[blockIndex] = (bestDy + subY) / height.toFloat()
                        rawConf[blockIndex] = (1f - normBlockSad * 3.5f).coerceIn(0f, 1f)
                    }
                }
            }
        }
        jobs.awaitAll()

        // 3. 3x3 Vector Median Regularization + Divergence calculation (SVP artifact suppression)
        val rgba = ByteArray(totalBlocks * 4)
        val neighX = FloatArray(9)
        val neighY = FloatArray(9)
        var motionMagSum = 0f

        for (by in 0 until rows) {
            for (bx in 0 until cols) {
                var count = 0
                val centerIdx = by * cols + bx
                val cvx = rawVx[centerIdx]
                val cvy = rawVy[centerIdx]
                var divSum = 0f

                for (dy in -1..1) {
                    val ny = (by + dy).coerceIn(0, rows - 1)
                    for (dx in -1..1) {
                        val nx = (bx + dx).coerceIn(0, cols - 1)
                        val nIdx = ny * cols + nx
                        val nvx = rawVx[nIdx]
                        val nvy = rawVy[nIdx]
                        neighX[count] = nvx
                        neighY[count] = nvy
                        divSum += abs(nvx - cvx) + abs(nvy - cvy)
                        count++
                    }
                }

                val medVx = medianOfNine(neighX)
                val medVy = medianOfNine(neighY)

                motionMagSum += hypot(medVx * width, medVy * height)

                val encX = (((medVx / maxFlowUv) * 0.5f + 0.5f).coerceIn(0f, 1f) * 255f).toInt()
                val encY = (((medVy / maxFlowUv) * 0.5f + 0.5f).coerceIn(0f, 1f) * 255f).toInt()
                val encConf = (rawConf[centerIdx].coerceIn(0f, 1f) * 255f).toInt()
                val encDiv = ((divSum / (9f * 0.025f)).coerceIn(0f, 1f) * 255f).toInt()

                val outIdx = centerIdx * 4
                rgba[outIdx] = encX.toByte()
                rgba[outIdx + 1] = encY.toByte()
                rgba[outIdx + 2] = encConf.toByte()
                rgba[outIdx + 3] = encDiv.toByte()
            }
        }

        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000f
        CpuFlowResult(
            gridCols = cols,
            gridRows = rows,
            rgbaFlowBytes = rgba,
            isSceneCut = false,
            avgMotionPx = if (totalBlocks > 0) motionMagSum / totalBlocks else 0f,
            computeTimeMs = elapsedMs,
            maxFlowUv = maxFlowUv
        )
    }

    /**
     * Sum of absolute differences between the (unshifted, always in-bounds) previous block and the
     * `curr` block shifted by (dx, dy). Evaluation aborts as soon as the running sum reaches
     * [bound], which is safe because the result is only ever compared with `< bestSad`.
     *
     * `xIdx` is a scratch buffer of size `blockSize` reused across calls to hoist the current-frame
     * column clamp out of the innermost loop.
     */
    private fun blockSad(
        prev: ByteArray,
        curr: ByteArray,
        width: Int,
        height: Int,
        px: Int,
        py: Int,
        dx: Int,
        dy: Int,
        blockSize: Int,
        bound: Int,
        xIdx: IntArray
    ): Int {
        var i = 0
        while (i < blockSize) {
            val xc = px + i + dx
            xIdx[i] = if (xc < 0) 0 else if (xc >= width) width - 1 else xc
            i++
        }

        var sad = 0
        var j = 0
        while (j < blockSize) {
            val yc = py + j + dy
            val cRow = (if (yc < 0) 0 else if (yc >= height) height - 1 else yc) * width
            val pRow = (py + j) * width + px
            i = 0
            while (i < blockSize) {
                val d = (prev[pRow + i].toInt() and 0xFF) - (curr[cRow + xIdx[i]].toInt() and 0xFF)
                sad += if (d < 0) -d else d
                if (sad >= bound) return sad
                i++
            }
            j++
        }
        return sad
    }

    /**
     * In-place ascending insertion sort of the 9 samples, returning the median. Avoids the
     * `java.util.Arrays.sort` call overhead on this very hot per-block path.
     */
    private fun medianOfNine(a: FloatArray): Float {
        for (i in 1 until 9) {
            val v = a[i]
            var j = i - 1
            while (j >= 0 && a[j] > v) {
                a[j + 1] = a[j]
                j--
            }
            a[j + 1] = v
        }
        return a[4]
    }

    /**
     * Converts RGBA byte buffer read back from the downscaled Luma FBO into packed single-channel luma bytes.
     */
    fun extractLumaFromRgbaBuffer(rgbaBuffer: ByteBuffer, pixelCount: Int, outLuma: ByteArray) {
        rgbaBuffer.rewind()
        for (i in 0 until pixelCount) {
            val r = rgbaBuffer.get()
            rgbaBuffer.get()
            rgbaBuffer.get()
            rgbaBuffer.get()
            outLuma[i] = r
        }
    }
}
