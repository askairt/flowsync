package com.example

import com.example.data.ComputeBackend
import com.example.data.MediaChapter
import com.example.data.MotionVectorGrid
import com.example.data.UpscalerMode
import com.example.data.VideoEnhanceConfig
import com.example.engine.AnimeCadenceTracker
import com.example.engine.CpuMotionEstimator
import com.example.engine.FlowWorkGate
import com.example.engine.FlowWorkMode
import com.example.engine.PresentShaderKey
import com.example.engine.PresentShaderSource
import com.example.engine.ThermalPostFx
import com.example.engine.ThermalThrottleTier
import com.example.engine.neural.NeuralBackendPolicy
import com.example.engine.neural.NeuralFlowEncoder
import com.example.stream.CommunitySkipService
import com.example.viewmodel.SkipHintEngine
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Golden-frame + policy tests for the v1.8 neural backends (TFLite NNAPI flow, neural SR),
 * the skip-hint priority chain, and the thermal/shed matrix. Pure-JVM: no GL, no Android.
 */
class FlowSyncNeuralAndSkipUnitTest {

    // --- Neural backend fallback chain -------------------------------------------------

    @Test
    fun neuralBackendPolicyFallsBackWhenModelsAbsent() {
        assertEquals(
            "NEURAL_NNAPI without a loaded model must run the CPU block matcher",
            ComputeBackend.CPU_MULTICORE,
            NeuralBackendPolicy.resolveFlowBackend(ComputeBackend.NEURAL_NNAPI, neuralFlowAvailable = false)
        )
        assertEquals(
            "NEURAL_NNAPI with a loaded model stays neural",
            ComputeBackend.NEURAL_NNAPI,
            NeuralBackendPolicy.resolveFlowBackend(ComputeBackend.NEURAL_NNAPI, neuralFlowAvailable = true)
        )
        assertEquals(
            "GPU preference is untouched by neural availability",
            ComputeBackend.GPU_GLES3_ADRENO,
            NeuralBackendPolicy.resolveFlowBackend(ComputeBackend.GPU_GLES3_ADRENO, neuralFlowAvailable = false)
        )
        assertEquals(
            "NEURAL_SR without a model degrades to the CAS shader",
            UpscalerMode.CAS_SHARP,
            NeuralBackendPolicy.resolveUpscaler(UpscalerMode.NEURAL_SR, neuralSrAvailable = false)
        )
        assertEquals(
            "NEURAL_SR with a model stays neural",
            UpscalerMode.NEURAL_SR,
            NeuralBackendPolicy.resolveUpscaler(UpscalerMode.NEURAL_SR, neuralSrAvailable = true)
        )
    }

    @Test
    fun neuralAnalysisGridMatchesCpuBlockSize() {
        // Same grid -> macroblock mapping as CpuMotionEstimator so results are drop-in.
        assertEquals(32 to 18, NeuralBackendPolicy.analysisGrid(128, 72, MotionVectorGrid.FINE_8PX))
        assertEquals(21 to 12, NeuralBackendPolicy.analysisGrid(128, 72, MotionVectorGrid.BALANCED_12PX))
        assertEquals(16 to 9, NeuralBackendPolicy.analysisGrid(128, 72, MotionVectorGrid.COARSE_16PX))
    }

    // --- Neural flow encoding golden values ---------------------------------------------

    @Test
    fun neuralFlowEncoderGoldenEncodeDecode() {
        val maxFlow = NeuralFlowEncoder.MAX_FLOW_UV
        // Golden encodings: uv/maxFlow * 0.5 + 0.5 scaled to 0..255.
        val flowU = floatArrayOf(maxFlow, 0f, -maxFlow, maxFlow * 0.5f)
        val flowV = floatArrayOf(0f, maxFlow, -maxFlow, 0f)
        val rgba = NeuralFlowEncoder.encode(flowU, flowV, cols = 4, rows = 1)

        assertEquals(16, rgba.size)
        fun ch(i: Int, c: Int) = rgba[i * 4 + c].toInt() and 0xFF
        // Encoding truncates via toInt(): +max -> 255, zero -> 127 (127.5), -max -> 0, half -> 191.
        assertEquals(255, ch(0, 0))
        assertEquals(127, ch(0, 1))
        assertEquals(0, ch(2, 0))
        assertEquals(191, ch(3, 0))
        // Neural flow is always full-confidence with zero divergence.
        for (i in 0 until 4) {
            assertEquals(255, ch(i, 2))
            assertEquals(0, ch(i, 3))
        }
    }

    @Test
    fun neuralFlowEncoderResampleGridIsIdentityWhenSizesMatch() {
        val w = 8
        val h = 4
        val srcU = FloatArray(w * h) { it.toFloat() * 0.01f }
        val srcV = FloatArray(w * h) { -it.toFloat() * 0.01f }
        val dstU = FloatArray(w * h)
        val dstV = FloatArray(w * h)
        NeuralFlowEncoder.resampleGrid(w, h, w, h, srcU, srcV, dstU, dstV)
        for (i in 0 until w * h) {
            assertEquals(srcU[i], dstU[i], 1e-5f)
            assertEquals(srcV[i], dstV[i], 1e-5f)
        }
    }

    @Test
    fun neuralFlowEncoderResampleLumaDownscalesWithoutCrash() {
        val src = ByteArray(64 * 36) { ((it * 7) % 256).toByte() }
        val dst = ByteArray(16 * 9)
        NeuralFlowEncoder.resampleLuma(src, 64, 36, 16, 9, dst)
        assertEquals(16 * 9, dst.size)
        // Corner sample must round-trip the source corner (nearest neighbour).
        assertEquals(src[0], dst[0])
    }

    @Test
    fun neuralFlowEncoderMeanLumaDiffGolden() {
        val w = 12
        val h = 12
        val prev = ByteArray(w * h) { 100 }
        val curr = ByteArray(w * h) { 100 }
        assertEquals(0f, NeuralFlowEncoder.meanLumaDiff(prev, curr, w, h), 1e-6f)
        // Interior-only sampling: change the border only -> still 0 (mirrors CPU cut probe).
        curr[0] = 200.toByte()
        curr[w - 1] = 200.toByte()
        assertEquals(0f, NeuralFlowEncoder.meanLumaDiff(prev, curr, w, h), 1e-6f)
        // One interior pixel +100 out of 255 -> ~1/255 * (1/samples fraction).
        curr[5 * w + 5] = 200.toByte()
        val diff = NeuralFlowEncoder.meanLumaDiff(prev, curr, w, h)
        assertTrue("interior change must register, got $diff", diff > 0f)
    }

    // --- Golden-frame regression: CPU estimator math is unchanged by the neural path ----

    @Test
    fun cpuEstimatorGoldenHorizontalShiftDecodesToGoldenVector() = runTest {
        val estimator = CpuMotionEstimator()
        val w = 64
        val h = 36
        val prev = ByteArray(w * h) { 20 }
        val curr = ByteArray(w * h) { 20 }
        // Textured block shifted exactly +4 px horizontally.
        for (y in 10 until 26) {
            for (x in 18 until 34) {
                val pattern = (140 + ((x * 11 + y * 7) % 100)).toByte()
                prev[y * w + x] = pattern
                curr[y * w + (x + 4)] = pattern
            }
        }
        val result = estimator.estimateFlow(
            prevLuma = prev,
            currLuma = curr,
            width = w,
            height = h,
            grid = MotionVectorGrid.FINE_8PX,
            sceneCutThreshold = 0.30f,
            threadCount = 2
        )
        assertFalse(result.isSceneCut)
        // Decode the strongest X vector: must land on the golden +4 px shift (±1 px search slack).
        var bestU = 0f
        var idx = 0
        while (idx < result.rgbaFlowBytes.size) {
            val encX = result.rgbaFlowBytes[idx].toInt() and 0xFF
            val uvX = (encX / 255f * 2f - 1f) * result.maxFlowUv
            if (uvX > bestU) bestU = uvX
            idx += 4
        }
        val pixels = bestU * w
        assertTrue(
            "golden +4px shift decoded to ${"%.2f".format(pixels)}px (expected 3..5px)",
            pixels in 3f..5f
        )
    }

    // --- Work-gate + cadence golden matrix ----------------------------------------------

    @Test
    fun flowWorkGateGoldenMatrix() {
        assertEquals(FlowWorkMode.SKIP_STATIC, FlowWorkGate.decide(24f, ThermalThrottleTier.SEVERE, 0.2f))
        assertEquals(FlowWorkMode.COARSE_ONLY_1L, FlowWorkGate.decide(24f, ThermalThrottleTier.MODERATE, 0.2f))
        assertEquals(FlowWorkMode.SKIP_STATIC, FlowWorkGate.decide(24f, ThermalThrottleTier.NONE, 0.001f))
        assertEquals(FlowWorkMode.COARSE_ONLY_1L, FlowWorkGate.decide(60f, ThermalThrottleTier.NONE, 0.2f))
        assertEquals(FlowWorkMode.FULL_2L, FlowWorkGate.decide(24f, ThermalThrottleTier.NONE, 0.2f))
    }

    @Test
    fun animeCadenceTrackerGoldenTwosStretch() {
        val tracker = AnimeCadenceTracker()
        val base = 41_666_667L // 24 fps
        // The tracker anchors on the first frame with ptsNs > 0 (pts=0 stays the unanchored
        // sentinel), so golden playback cadences start at one base interval in.
        val first = tracker.onFrame(ptsNs = base, baseIntervalNs = base, meanLumaDiff = 0.5f)
        assertFalse(first.isDuplicate)
        assertEquals(base, first.effectiveIntervalNs)
        // Two held duplicates (anime on twos) stretch the effective pair interval.
        val dup1 = tracker.onFrame(ptsNs = 2 * base, baseIntervalNs = base, meanLumaDiff = 0.001f)
        assertTrue(dup1.isDuplicate)
        assertEquals(2 * base, dup1.effectiveIntervalNs)
        val dup2 = tracker.onFrame(ptsNs = 3 * base, baseIntervalNs = base, meanLumaDiff = 0.001f)
        assertTrue(dup2.isDuplicate)
        assertEquals(3 * base, dup2.effectiveIntervalNs)
        // A real new frame resets the hold chain; its measured interval spans from the last
        // unique anchor (pts=base) across the two held duplicates -> 3 base intervals.
        val next = tracker.onFrame(ptsNs = 4 * base, baseIntervalNs = base, meanLumaDiff = 0.4f)
        assertFalse(next.isDuplicate)
        assertEquals(3 * base, next.effectiveIntervalNs)
        assertEquals(0, next.heldDuplicateCount)
    }

    // --- Thermal shed + present-variant matrix ------------------------------------------

    @Test
    fun thermalShedDropsNeuralSrFirst() {
        val enhance = VideoEnhanceConfig(
            upscalerMode = UpscalerMode.NEURAL_SR,
            debandEnabled = true,
            ambientGlowEnabled = true
        )
        val moderate = ThermalPostFx.shed(enhance, ThermalThrottleTier.MODERATE)
        assertEquals(UpscalerMode.OFF, moderate.upscalerMode)
        assertFalse(moderate.debandEnabled)
        assertFalse(moderate.ambientGlowEnabled)

        val severe = ThermalPostFx.shed(enhance, ThermalThrottleTier.SEVERE)
        assertEquals(UpscalerMode.OFF, severe.upscalerMode)

        val cool = ThermalPostFx.shed(enhance, ThermalThrottleTier.NONE)
        assertEquals(UpscalerMode.NEURAL_SR, cool.upscalerMode)
    }

    @Test
    fun neuralSrSharesCasShaderVariant() {
        val key = PresentShaderKey.forConfig(
            VideoEnhanceConfig(upscalerMode = UpscalerMode.NEURAL_SR),
            hdrSource = false
        )
        assertTrue("NEURAL_SR must compile the CAS-enabled present variant", key.useCas)
        // The variant source must compile standalone (base preamble + defines).
        val source = PresentShaderSource.fragmentSource(key)
        assertTrue(source.contains("ENABLE_CAS"))
    }

    // --- Skip-hint priority chain ---------------------------------------------------------

    private fun chapter(title: String, startMs: Long, endMs: Long) = MediaChapter(
        title = title,
        startMs = startMs,
        endMs = endMs
    )

    @Test
    fun skipHintEngineChapterBeatsCommunityAndCustom() {
        val chapters = listOf(chapter("Opening", 0L, 90_000L))
        val hint = SkipHintEngine.evaluate(
            chapters = chapters,
            positionMs = 10_000L,
            communityStartMs = 5_000L,
            communityEndMs = 95_000L,
            customSkipStartSec = 0,
            customSkipEndSec = 100
        )
        assertNotNull("chapter skip must win", hint.suggestion)
        assertEquals("Opening", hint.suggestion?.chapterTitle)
    }

    @Test
    fun skipHintEngineCommunityWindowGating() {
        // Inside the OP window with enough remaining time.
        val inside = SkipHintEngine.evaluate(
            chapters = emptyList(),
            positionMs = 50_000L,
            communityStartMs = 10_000L,
            communityEndMs = 95_000L
        )
        assertNotNull(inside.suggestion)
        assertEquals(95_000L, inside.suggestion?.targetMs)
        assertEquals("Community OP", inside.suggestion?.chapterTitle)

        // Too little remaining time to be a useful skip.
        val nearEnd = SkipHintEngine.evaluate(
            chapters = emptyList(),
            positionMs = 94_500L,
            communityStartMs = 10_000L,
            communityEndMs = 95_000L
        )
        assertNull(nearEnd.suggestion)

        // Before the lead-in window.
        val early = SkipHintEngine.evaluate(
            chapters = emptyList(),
            positionMs = 5_000L,
            communityStartMs = 10_000L,
            communityEndMs = 95_000L
        )
        assertNull(early.suggestion)
    }

    @Test
    fun skipHintEngineCustomWindowFallback() {
        val hint = SkipHintEngine.evaluate(
            chapters = emptyList(),
            positionMs = 20_000L,
            customSkipStartSec = 5,
            customSkipEndSec = 92
        )
        assertNotNull(hint.suggestion)
        assertEquals(92_000L, hint.suggestion?.targetMs)
        assertEquals("Custom OP window", hint.suggestion?.chapterTitle)

        // Unset window (-1) never fires.
        val unset = SkipHintEngine.evaluate(
            chapters = emptyList(),
            positionMs = 20_000L,
            customSkipStartSec = SkipHintEngine.UNSET_SECONDS,
            customSkipEndSec = SkipHintEngine.UNSET_SECONDS
        )
        assertNull(unset.suggestion)

        // Inverted window is ignored.
        val inverted = SkipHintEngine.evaluate(
            chapters = emptyList(),
            positionMs = 20_000L,
            customSkipStartSec = 90,
            customSkipEndSec = 10
        )
        assertNull(inverted.suggestion)
    }

    @Test
    fun communitySkipCacheKeyIsNormalized() {
        assertEquals(
            CommunitySkipService.cacheKey("  Fate/Zero ", 1, 12),
            CommunitySkipService.cacheKey("fate/zero", 1, 12)
        )
        assertFalse(
            CommunitySkipService.cacheKey("Show A", 1, 1) ==
                CommunitySkipService.cacheKey("Show A", 1, 2)
        )
    }
}