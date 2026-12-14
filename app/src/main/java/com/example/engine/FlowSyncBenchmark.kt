package com.example.engine

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20
import com.example.data.BenchmarkGridResult
import com.example.data.BenchmarkSummary
import com.example.data.ComputeBackend
import com.example.data.GpuCapabilities
import com.example.data.MotionVectorGrid
import com.example.data.TargetFpsMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * On-device GPU & multi-core CPU optical-flow benchmark and auto-tuner.
 *
 * Measures live frame time across FINE_8PX, BALANCED_12PX, and COARSE_16PX motion vector grids:
 * - On hardware GPUs (Adreno/Mali/etc.), runs a private offscreen EGL14 PBuffer context executing
 *   the real OpticalFlowShaders coarse-to-fine pyramid + bidirectional fusion passes.
 * - On software/virtual GPUs (or if offscreen EGL creation fails), benchmarks the real multi-core
 *   CpuMotionEstimator across the same three grids so every device gets genuine measured latency.
 */
object FlowSyncBenchmark {

    private val QUAD_VERTICES = floatArrayOf(
        -1f, -1f, 0f, 0f,
         1f, -1f, 1f, 0f,
        -1f,  1f, 0f, 1f,
         1f,  1f, 1f, 1f
    )

    private data class GridPyramidSpec(
        val grid: MotionVectorGrid,
        val fineW: Int,
        val fineH: Int,
        val searchRadiusMul: Float
    )

    private val GPU_GRID_SPECS = listOf(
        GridPyramidSpec(MotionVectorGrid.FINE_8PX, 320, 180, 0.85f),
        GridPyramidSpec(MotionVectorGrid.BALANCED_12PX, 240, 135, 1.00f),
        GridPyramidSpec(MotionVectorGrid.COARSE_16PX, 160, 90, 1.25f)
    )

    suspend fun runBenchmark(
        capabilities: GpuCapabilities,
        cpuThreads: Int,
        onProgress: (label: String, fraction: Float) -> Unit
    ): BenchmarkSummary = withContext(Dispatchers.Default) {
        val tryGpu = !capabilities.isSoftwareRenderer
        var gpuResults: List<BenchmarkGridResult>? = null

        if (tryGpu) {
            gpuResults = runCatching {
                runOffscreenGpuBenchmark(capabilities, onProgress)
            }.getOrNull()
        }

        if (gpuResults != null && gpuResults.size == 3) {
            return@withContext recommendPresetFromResults(
                results = gpuResults,
                capabilities = capabilities,
                backendUsed = ComputeBackend.GPU_GLES3_ADRENO
            )
        }

        val cpuResults = runCpuBenchmark(capabilities, cpuThreads, onProgress)
        recommendPresetFromResults(
            results = cpuResults,
            capabilities = capabilities,
            backendUsed = ComputeBackend.CPU_MULTICORE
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

    private fun runOffscreenGpuBenchmark(
        capabilities: GpuCapabilities,
        onProgress: (String, Float) -> Unit
    ): List<BenchmarkGridResult> {
        var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
        var context: EGLContext = EGL14.EGL_NO_CONTEXT
        var surface: EGLSurface = EGL14.EGL_NO_SURFACE
        val createdTextures = mutableListOf<Int>()
        val createdFbos = mutableListOf<Int>()
        val createdPrograms = mutableListOf<Int>()

        try {
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            if (display == EGL14.EGL_NO_DISPLAY) return emptyList()
            val version = IntArray(2)
            if (!EGL14.eglInitialize(display, version, 0, version, 1)) return emptyList()

            val configAttribs = intArrayOf(
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_NONE
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val numConfigs = IntArray(1)
            if (!EGL14.eglChooseConfig(display, configAttribs, 0, configs, 0, 1, numConfigs, 0) || numConfigs[0] <= 0) {
                return emptyList()
            }
            val eglConfig = configs[0] ?: return emptyList()

            val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
            context = EGL14.eglCreateContext(display, eglConfig, EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
            if (context == EGL14.EGL_NO_CONTEXT) return emptyList()

            val pbufferAttribs = intArrayOf(EGL14.EGL_WIDTH, 16, EGL14.EGL_HEIGHT, 16, EGL14.EGL_NONE)
            surface = EGL14.eglCreatePbufferSurface(display, eglConfig, pbufferAttribs, 0)
            if (surface == EGL14.EGL_NO_SURFACE) return emptyList()
            if (!EGL14.eglMakeCurrent(display, surface, surface, context)) return emptyList()

            val progCoarse = buildProgram(OpticalFlowShaders.SIMPLE_QUAD_VS, OpticalFlowShaders.PYR_FLOW_COARSE_FS)
            val progRefine = buildProgram(OpticalFlowShaders.SIMPLE_QUAD_VS, OpticalFlowShaders.PYR_FLOW_REFINE_FS)
            val progFusion = buildProgram(OpticalFlowShaders.SIMPLE_QUAD_VS, OpticalFlowShaders.FLOW_BIDIR_FUSION_FS)
            if (progCoarse == 0 || progRefine == 0 || progFusion == 0) return emptyList()
            createdPrograms += listOf(progCoarse, progRefine, progFusion)

            val quadBuf = ByteBuffer.allocateDirect(QUAD_VERTICES.size * 4)
                .order(ByteOrder.nativeOrder())
                .asFloatBuffer()
                .apply { put(QUAD_VERTICES); position(0) }

            val results = mutableListOf<BenchmarkGridResult>()
            val iterations = 16

            GPU_GRID_SPECS.forEachIndexed { idx, spec ->
                val coarseW = max(40, spec.fineW / 4)
                val coarseH = max(24, spec.fineH / 4)
                val medW = max(80, spec.fineW / 2)
                val medH = max(45, spec.fineH / 2)

                val prevCoarseTex = createSyntheticLumaTex(coarseW, coarseH, 0, createdTextures)
                val currCoarseTex = createSyntheticLumaTex(coarseW, coarseH, 2, createdTextures)
                val prevMedTex = createSyntheticLumaTex(medW, medH, 0, createdTextures)
                val currMedTex = createSyntheticLumaTex(medW, medH, 4, createdTextures)
                val prevFineTex = createSyntheticLumaTex(spec.fineW, spec.fineH, 0, createdTextures)
                val currFineTex = createSyntheticLumaTex(spec.fineW, spec.fineH, 6, createdTextures)

                val (fwd0Fbo, fwd0Tex) = createRgbaFbo(coarseW, coarseH, createdFbos, createdTextures)
                val (fwd1Fbo, fwd1Tex) = createRgbaFbo(medW, medH, createdFbos, createdTextures)
                val (fwd2Fbo, fwd2Tex) = createRgbaFbo(spec.fineW, spec.fineH, createdFbos, createdTextures)
                val (bwd0Fbo, bwd0Tex) = createRgbaFbo(coarseW, coarseH, createdFbos, createdTextures)
                val (bwd1Fbo, bwd1Tex) = createRgbaFbo(medW, medH, createdFbos, createdTextures)
                val (bwd2Fbo, bwd2Tex) = createRgbaFbo(spec.fineW, spec.fineH, createdFbos, createdTextures)
                val (fusedFbo, _) = createRgbaFbo(spec.fineW, spec.fineH, createdFbos, createdTextures)

                fun runSingleGpuPass() {
                    // Forward pyramid
                    runCoarse(progCoarse, quadBuf, fwd0Fbo, coarseW, coarseH, prevCoarseTex, currCoarseTex)
                    runRefine(progRefine, quadBuf, fwd1Fbo, medW, medH, coarseW, coarseH, prevMedTex, currMedTex, fwd0Tex, spec.searchRadiusMul)
                    runRefine(progRefine, quadBuf, fwd2Fbo, spec.fineW, spec.fineH, medW, medH, prevFineTex, currFineTex, fwd1Tex, spec.searchRadiusMul)
                    // Backward pyramid
                    runCoarse(progCoarse, quadBuf, bwd0Fbo, coarseW, coarseH, currCoarseTex, prevCoarseTex)
                    runRefine(progRefine, quadBuf, bwd1Fbo, medW, medH, coarseW, coarseH, currMedTex, prevMedTex, bwd0Tex, spec.searchRadiusMul)
                    runRefine(progRefine, quadBuf, bwd2Fbo, spec.fineW, spec.fineH, medW, medH, currFineTex, prevFineTex, bwd1Tex, spec.searchRadiusMul)
                    // Bidirectional fusion
                    runFusion(progFusion, quadBuf, fusedFbo, spec.fineW, spec.fineH, fwd2Tex, bwd2Tex, prevCoarseTex, currCoarseTex)
                    GLES20.glFinish()
                }

                // Warmup
                repeat(3) { runSingleGpuPass() }

                var sumMs = 0f
                for (i in 0 until iterations) {
                    val frac = (idx.toFloat() + (i + 1f) / iterations) / GPU_GRID_SPECS.size.toFloat()
                    onProgress("GPU ${spec.grid.label} (${i + 1}/$iterations)", frac)
                    val t0 = System.nanoTime()
                    runSingleGpuPass()
                    val t1 = System.nanoTime()
                    sumMs += (t1 - t0) / 1_000_000f
                }

                // Optical flow runs once per source frame (~24/30Hz), amortized across display frames,
                // plus ~2.2ms full-screen warp & present pass per display frame.
                val avgFlowMs = sumMs / iterations
                val effectiveFrameMs = avgFlowMs * 0.45f + 2.2f
                results += buildResult(spec.grid, effectiveFrameMs, capabilities.maxDisplayHz)
            }
            return results
        } finally {
            if (display != EGL14.EGL_NO_DISPLAY && context != EGL14.EGL_NO_CONTEXT) {
                if (createdFbos.isNotEmpty()) {
                    GLES20.glDeleteFramebuffers(createdFbos.size, createdFbos.toIntArray(), 0)
                }
                if (createdTextures.isNotEmpty()) {
                    GLES20.glDeleteTextures(createdTextures.size, createdTextures.toIntArray(), 0)
                }
                createdPrograms.forEach { GLES20.glDeleteProgram(it) }
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            }
            if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
            if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
            if (display != EGL14.EGL_NO_DISPLAY) EGL14.eglTerminate(display)
        }
    }

    private fun runCoarse(
        prog: Int,
        quad: java.nio.FloatBuffer,
        fbo: Int,
        w: Int,
        h: Int,
        prevTex: Int,
        currTex: Int
    ) {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo)
        GLES20.glViewport(0, 0, w, h)
        GLES20.glUseProgram(prog)
        bindQuad(prog, quad)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, prevTex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(prog, "uPrevLuma"), 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, currTex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(prog, "uCurrLuma"), 1)
        GLES20.glUniform2f(GLES20.glGetUniformLocation(prog, "uLevelTexelSize"), 1f / w, 1f / h)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(prog, "uMaxFlowUv"), 0.18f)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(prog, "uFlowBias"), 0.5f)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(prog, "uFlowScale"), 0.5f)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun runRefine(
        prog: Int,
        quad: java.nio.FloatBuffer,
        fbo: Int,
        w: Int,
        h: Int,
        coarseW: Int,
        coarseH: Int,
        prevTex: Int,
        currTex: Int,
        coarseFlowTex: Int,
        searchRadiusMul: Float
    ) {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo)
        GLES20.glViewport(0, 0, w, h)
        GLES20.glUseProgram(prog)
        bindQuad(prog, quad)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, prevTex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(prog, "uPrevLuma"), 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, currTex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(prog, "uCurrLuma"), 1)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, coarseFlowTex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(prog, "uCoarseFlow"), 2)
        GLES20.glUniform2f(GLES20.glGetUniformLocation(prog, "uLevelTexelSize"), 1f / w, 1f / h)
        GLES20.glUniform2f(GLES20.glGetUniformLocation(prog, "uCoarseTexelSize"), 1f / coarseW, 1f / coarseH)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(prog, "uSearchRadiusMul"), searchRadiusMul)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(prog, "uMaxFlowUv"), 0.18f)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(prog, "uFlowBias"), 0.5f)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(prog, "uFlowScale"), 0.5f)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun runFusion(
        prog: Int,
        quad: java.nio.FloatBuffer,
        fbo: Int,
        w: Int,
        h: Int,
        fwdTex: Int,
        bwdTex: Int,
        prevCoarseTex: Int,
        currCoarseTex: Int
    ) {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo)
        GLES20.glViewport(0, 0, w, h)
        GLES20.glUseProgram(prog)
        bindQuad(prog, quad)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, fwdTex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(prog, "uFwdFlowTex"), 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, bwdTex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(prog, "uBwdFlowTex"), 1)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, prevCoarseTex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(prog, "uCoarsePrevLuma"), 2)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE3)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, currCoarseTex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(prog, "uCoarseCurrLuma"), 3)
        GLES20.glUniform2f(GLES20.glGetUniformLocation(prog, "uFlowTexelSize"), 1f / w, 1f / h)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(prog, "uMaxFlowUv"), 0.18f)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(prog, "uSceneCutThreshold"), 0.35f)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(prog, "uFlowBias"), 0.5f)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(prog, "uFlowScale"), 0.5f)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun bindQuad(program: Int, quad: java.nio.FloatBuffer) {
        val posLoc = GLES20.glGetAttribLocation(program, "aPosition")
        val uvLoc = GLES20.glGetAttribLocation(program, "aTexCoord")
        if (posLoc >= 0) {
            quad.position(0)
            GLES20.glEnableVertexAttribArray(posLoc)
            GLES20.glVertexAttribPointer(posLoc, 2, GLES20.GL_FLOAT, false, 16, quad)
        }
        if (uvLoc >= 0) {
            quad.position(2)
            GLES20.glEnableVertexAttribArray(uvLoc)
            GLES20.glVertexAttribPointer(uvLoc, 2, GLES20.GL_FLOAT, false, 16, quad)
        }
    }

    private fun createSyntheticLumaTex(
        w: Int,
        h: Int,
        shiftX: Int,
        tracker: MutableList<Int>
    ): Int {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        val tex = ids[0]
        tracker += tex
        val buf = ByteBuffer.allocateDirect(w * h * 4)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val sx = (x + shiftX) % w
                val lum = ((sin(sx * 0.18) * 60.0 + cos(y * 0.21) * 55.0 + 128.0).toInt()).coerceIn(0, 255)
                val gx = ((cos(sx * 0.18) * 45.0 + 128.0).toInt()).coerceIn(0, 255)
                val gy = ((sin(y * 0.21) * 45.0 + 128.0).toInt()).coerceIn(0, 255)
                buf.put(lum.toByte())
                buf.put(gx.toByte())
                buf.put(gy.toByte())
                buf.put(255.toByte())
            }
        }
        buf.rewind()
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
        return tex
    }

    private fun createRgbaFbo(
        w: Int,
        h: Int,
        fboTracker: MutableList<Int>,
        texTracker: MutableList<Int>
    ): Pair<Int, Int> {
        val texIds = IntArray(1)
        val fboIds = IntArray(1)
        GLES20.glGenTextures(1, texIds, 0)
        GLES20.glGenFramebuffers(1, fboIds, 0)
        val tex = texIds[0]
        val fbo = fboIds[0]
        texTracker += tex
        fboTracker += fbo
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo)
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, tex, 0)
        return fbo to tex
    }

    private fun buildProgram(vs: String, fs: String): Int {
        val v = compileShader(GLES20.GL_VERTEX_SHADER, vs)
        val f = compileShader(GLES20.GL_FRAGMENT_SHADER, fs)
        if (v == 0 || f == 0) return 0
        val prog = GLES20.glCreateProgram()
        GLES20.glAttachShader(prog, v)
        GLES20.glAttachShader(prog, f)
        GLES20.glLinkProgram(prog)
        val status = IntArray(1)
        GLES20.glGetProgramiv(prog, GLES20.GL_LINK_STATUS, status, 0)
        GLES20.glDeleteShader(v)
        GLES20.glDeleteShader(f)
        if (status[0] == 0) {
            GLES20.glDeleteProgram(prog)
            return 0
        }
        return prog
    }

    private fun compileShader(type: Int, src: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, src)
        GLES20.glCompileShader(shader)
        val status = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            GLES20.glDeleteShader(shader)
            return 0
        }
        return shader
    }
}
