package com.example.engine

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Surface
import com.example.data.ComputeBackend
import com.example.data.GpuCapabilities
import com.example.data.InterpolationTelemetry
import com.example.data.MotionVectorGrid
import com.example.data.SvpConfig
import com.example.data.TargetFpsMode
import com.example.data.VideoScaleMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs
import kotlin.math.max

/**
 * Real-time SVP-style OpenGL ES Motion-Compensated Frame Interpolation Renderer.
 *
 * Upgraded GPU Pyramid Pipeline:
 *   1. Captures hardware-decoded ExoPlayer frames via SurfaceTexture (OES).
 *   2. Builds a 3-level Luma + Spatial Gradient pyramid (80x45 -> 160x90 -> 320x180).
 *   3. Computes Coarse-to-Fine Bidirectional Optical Flow (Forward prev->curr + Backward curr->prev)
 *      in native GLES 3.0 `RGBA16F` half-float precision (with `RGBA8` fallback).
 *   4. Fuses forward/backward vectors with zero-stall GPU scene-cut detection and occlusion balance.
 *   5. Warps frames bidirectionally at full display resolution with SVP Single-Sided Occlusion Fill.
 */
class SvpGlRenderer(
    private val displayRefreshRates: List<Float>,
    private val maxDisplayHz: Float,
    private val onSurfaceReady: (Surface) -> Unit,
    private val onSurfaceReleased: (Surface) -> Unit,
    private val onCapabilitiesDetected: (GpuCapabilities) -> Unit,
    private val onTelemetryUpdate: (InterpolationTelemetry) -> Unit,
    private val onNewDecodedFrame: () -> Unit = {}
) : GLSurfaceView.Renderer, SurfaceTexture.OnFrameAvailableListener {

    companion object {
        private const val TAG = "SvpGlRenderer"
        private val PYR_WIDTHS = intArrayOf(80, 160, 320)
        private val PYR_HEIGHTS = intArrayOf(45, 90, 180)
        private const val PYR_LEVELS = 3
        private const val GPU_MAX_FLOW_UV = 0.18f

        private const val CPU_LUMA_W = 128
        private const val CPU_LUMA_H = 72

        private val QUAD_VERTICES = floatArrayOf(
            -1f, -1f, 0f, 0f,
             1f, -1f, 1f, 0f,
            -1f,  1f, 0f, 1f,
             1f,  1f, 1f, 1f
        )

        fun computePresentAspectScale(
            videoWidth: Int,
            videoHeight: Int,
            viewportWidth: Int,
            viewportHeight: Int,
            mode: VideoScaleMode
        ): Pair<Float, Float> {
            val vw = videoWidth.coerceAtLeast(1).toFloat()
            val vh = videoHeight.coerceAtLeast(1).toFloat()
            val pw = viewportWidth.coerceAtLeast(1).toFloat()
            val ph = viewportHeight.coerceAtLeast(1).toFloat()
            val videoAspect = vw / vh
            val viewAspect = pw / ph
            return when (mode) {
                VideoScaleMode.STRETCH -> 1f to 1f
                VideoScaleMode.FIT -> {
                    if (videoAspect > viewAspect) {
                        1f to (viewAspect / videoAspect)
                    } else {
                        (videoAspect / viewAspect) to 1f
                    }
                }
                VideoScaleMode.CROP -> {
                    if (videoAspect > viewAspect) {
                        (videoAspect / viewAspect) to 1f
                    } else {
                        1f to (viewAspect / videoAspect)
                    }
                }
            }
        }

        fun clampPanOffset(
            scaleX: Float,
            scaleY: Float,
            zoom: Float,
            panX: Float,
            panY: Float
        ): Pair<Float, Float> {
            val safeZoom = zoom.coerceIn(1f, 4f)
            val maxPanX = (scaleX * safeZoom - 1f).coerceAtLeast(0f)
            val maxPanY = (scaleY * safeZoom - 1f).coerceAtLeast(0f)
            return panX.coerceIn(-maxPanX, maxPanX) to panY.coerceIn(-maxPanY, maxPanY)
        }

        internal fun isVirtualOrSoftwareGpu(vendor: String, renderer: String): Boolean {
            val lower = "$vendor $renderer".lowercase()
            val isAdreno = lower.contains("adreno") || lower.contains("qualcomm")
            val isMali = lower.contains("mali")
            val isVirtualOrSw = lower.contains("swiftshader") ||
                lower.contains("llvmpipe") ||
                lower.contains("softpipe") ||
                lower.contains("lavapipe") ||
                lower.contains("emulator") ||
                lower.contains("goldfish") ||
                lower.contains("ranchu") ||
                lower.contains("cuttlefish") ||
                lower.contains("virtio")
            val isNonMobileAngle = lower.contains("angle") && !isAdreno && !isMali
            return isVirtualOrSw || isNonMobileAngle
        }

        internal fun shouldSkipFp16Probe(vendor: String, renderer: String): Boolean {
            val lower = "$vendor $renderer".lowercase()
            return isVirtualOrSoftwareGpu(vendor, renderer) || lower.contains("angle")
        }
    }

    private val configRef = AtomicReference(SvpConfig())
    private val frameAvailable = AtomicBoolean(false)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val cpuEstimator = CpuMotionEstimator()
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile private var videoWidth = 1280
    @Volatile private var videoHeight = 720
    @Volatile private var viewportWidth = 1
    @Volatile private var viewportHeight = 1
    @Volatile private var scaleMode = VideoScaleMode.FIT
    @Volatile private var manualZoom = 1.0f
    @Volatile private var panOffsetX = 0f
    @Volatile private var panOffsetY = 0f
    @Volatile private var isPlaybackPlaying = true
    @Volatile private var useFp16Flow = false
    @Volatile private var detectedCapabilities = GpuCapabilities(
        maxDisplayHz = maxDisplayHz,
        supportedRefreshRates = displayRefreshRates
    )

    // Decoder SurfaceTexture bridge
    // Pre-allocated in detached state on the creator (non-GL) thread so AOSP's
    // SurfaceTexture_init -> isProtectedContext() short-circuits when EGL_NO_CONTEXT is current
    // and never calls eglQueryContext(EGL_PROTECTED_CONTENT_EXT / 0x32c0), avoiding
    // Android Emulator EGL_emulation EGL_BAD_ATTRIBUTE errors.
    private val preallocatedSurfaceTexture = AtomicReference<SurfaceTexture?>(
        createDetachedSurfaceTextureIfPossible()
    )
    private var oesTexId = 0
    private var surfaceTexture: SurfaceTexture? = null
    private var decoderSurface: Surface? = null
    private val texMatrix = FloatArray(16)

    // Quad geometry buffer
    private val quadBuffer: FloatBuffer = ByteBuffer
        .allocateDirect(QUAD_VERTICES.size * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply { put(QUAD_VERTICES); position(0) }

    // Shader programs
    private var progOesToRgba = 0
    private var progLumaGrad = 0
    private var progDownsamplePyr = 0
    private var progPyrFlowCoarse = 0
    private var progPyrFlowRefine = 0
    private var progFlowBidirFusion = 0
    private var progMcfiPresent = 0

    // Framebuffer & texture ring buffers
    private var frameFboW = 0
    private var frameFboH = 0
    private val frameFbos = IntArray(2)
    private val frameTexs = IntArray(2)

    // 3-Level Luma + Gradient Pyramids for slot 0 and slot 1 (0 = 80x45, 1 = 160x90, 2 = 320x180)
    private val pyrFbos = Array(2) { IntArray(PYR_LEVELS) }
    private val pyrTexs = Array(2) { IntArray(PYR_LEVELS) }

    // Coarse-to-Fine Bidirectional Flow FBOs (RGBA16F when supported, else RGBA8)
    private val flowFwdFbos = IntArray(PYR_LEVELS)
    private val flowFwdTexs = IntArray(PYR_LEVELS)
    private val flowBwdFbos = IntArray(PYR_LEVELS)
    private val flowBwdTexs = IntArray(PYR_LEVELS)
    private var flowFusedFbo = 0
    private var flowFusedTex = 0

    // CPU motion estimation textures & buffers
    private var cpuLumaFbo = 0
    private var cpuLumaTex = 0
    private var cpuFlowTex = 0
    private var cpuFlowTexW = 0
    private var cpuFlowTexH = 0
    private val cpuReadbackBuffer: ByteBuffer = ByteBuffer.allocateDirect(CPU_LUMA_W * CPU_LUMA_H * 4)
    private var cpuPrevLuma = ByteArray(CPU_LUMA_W * CPU_LUMA_H)
    private var cpuCurrLuma = ByteArray(CPU_LUMA_W * CPU_LUMA_H)
    private val cpuJobBusy = AtomicBoolean(false)
    private val pendingCpuFlow = AtomicReference<CpuMotionEstimator.CpuFlowResult?>(null)
    @Volatile private var lastCpuComputeMs = 0f
    @Volatile private var lastCpuAvgMotionPx = 0f
    @Volatile private var lastCpuSceneCut = false

    // Ping-pong indices & frame timing state
    private var currSlot = 0
    private var decodedFrameCount = 0L
    private var lastDecodedWallNs = 0L
    private var lastDecodedPtsNs = 0L
    private var smoothedSourceIntervalNs = 41_666_667f // default 24fps
    private var sceneCutDetected = false

    // Output telemetry & pacing
    private var lastTelemetryEmitNs = 0L
    private var outputFramesInWindow = 0
    private var totalInterpolatedFrames = 0L
    private var smoothedFrameTimeMs = 16.6f
    private var smoothedFlowTimeMs = 1.6f
    private val fpsHistoryRing = ArrayDeque<Float>(30)

    fun updateConfig(config: SvpConfig) {
        configRef.set(config)
    }

    fun updateVideoSize(width: Int, height: Int) {
        if (width > 0 && height > 0) {
            videoWidth = width
            videoHeight = height
        }
    }

    fun updateViewportTransform(mode: VideoScaleMode, zoom: Float, panX: Float, panY: Float) {
        scaleMode = mode
        manualZoom = zoom.coerceIn(1.0f, 4.0f)
        panOffsetX = panX
        panOffsetY = panY
    }

    fun updatePlayingState(playing: Boolean) {
        isPlaybackPlaying = playing
    }

    fun notifyStreamReset() {
        decodedFrameCount = 0L
        lastDecodedWallNs = 0L
        lastDecodedPtsNs = 0L
        sceneCutDetected = true
    }

    fun currentSourceFps(): Float {
        return (1_000_000_000f / smoothedSourceIntervalNs).coerceIn(12f, 120f)
    }

    fun hasPendingDecodedFrame(): Boolean = frameAvailable.get()

    fun currentDecoderSurface(): Surface? = decoderSurface

    private fun detachAndReleaseSurfaceSafely(oldSurface: Surface?, oldSt: SurfaceTexture?) {
        val cleanup = {
            if (oldSurface != null) {
                onSurfaceReleased(oldSurface)
                runCatching { oldSurface.release() }
            }
            if (oldSt != null) {
                runCatching {
                    oldSt.setOnFrameAvailableListener(null)
                    oldSt.release()
                }
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            cleanup()
        } else {
            mainHandler.post(cleanup)
        }
    }

    fun release() {
        scope.cancel()
        val unusedPreallocated = preallocatedSurfaceTexture.getAndSet(null)
        if (unusedPreallocated != null) {
            runCatching { unusedPreallocated.release() }
        }
        val oldSurface = decoderSurface
        val oldSt = surfaceTexture
        decoderSurface = null
        surfaceTexture = null
        detachAndReleaseSurfaceSafely(oldSurface, oldSt)
    }

    override fun onFrameAvailable(st: SurfaceTexture?) {
        frameAvailable.set(true)
        onNewDecodedFrame()
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        // Any prior EGL context has been destroyed; clear cached GL object handles so
        // we never call glDelete* on handles belonging to a newly created context.
        resetGlObjectHandles()
        drainGlErrors()

        GLES20.glClearColor(0.03f, 0.04f, 0.06f, 1.0f)
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glDisable(GLES20.GL_BLEND)

        detectHardwareCapabilities()
        compileAllPrograms()
        createOesTextureAndSurface()
        createFlowResources()
        ensureFrameRingBuffers(videoWidth, videoHeight)
        drainGlErrors()
    }

    private fun resetGlObjectHandles() {
        oesTexId = 0
        progOesToRgba = 0
        progLumaGrad = 0
        progDownsamplePyr = 0
        progPyrFlowCoarse = 0
        progPyrFlowRefine = 0
        progFlowBidirFusion = 0
        progMcfiPresent = 0
        frameFboW = 0
        frameFboH = 0
        frameFbos.fill(0)
        frameTexs.fill(0)
        for (slot in 0..1) {
            pyrFbos[slot].fill(0)
            pyrTexs[slot].fill(0)
        }
        flowFwdFbos.fill(0)
        flowFwdTexs.fill(0)
        flowBwdFbos.fill(0)
        flowBwdTexs.fill(0)
        flowFusedFbo = 0
        flowFusedTex = 0
        cpuLumaFbo = 0
        cpuLumaTex = 0
        cpuFlowTex = 0
        cpuFlowTexW = 0
        cpuFlowTexH = 0
        currSlot = 0
        decodedFrameCount = 0L
        frameAvailable.set(false)
    }

    private fun drainGlErrors() {
        var guard = 0
        while (guard++ < 16 && GLES20.glGetError() != GLES20.GL_NO_ERROR) {
            // drain
        }
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        viewportWidth = max(1, width)
        viewportHeight = max(1, height)
        GLES20.glViewport(0, 0, viewportWidth, viewportHeight)
    }

    override fun onDrawFrame(gl: GL10?) {
        val drawStartNs = System.nanoTime()
        val cfg = configRef.get()

        val rawW = videoWidth.coerceAtLeast(1)
        val rawH = videoHeight.coerceAtLeast(1)
        val longEdge = maxOf(rawW, rawH).toFloat()
        val downscale = if (longEdge > 1920f) 1920f / longEdge else 1f
        val targetFboW = (rawW * downscale).toInt().coerceAtLeast(240)
        val targetFboH = (rawH * downscale).toInt().coerceAtLeast(240)
        if (targetFboW != frameFboW || targetFboH != frameFboH) {
            ensureFrameRingBuffers(targetFboW, targetFboH)
        }

        val useGpuFlow = shouldUseGpuOpticalFlow(cfg)

        // 1. Ingest newly decoded video frame from ExoPlayer
        if (frameAvailable.getAndSet(false)) {
            val st = surfaceTexture
            if (st != null) {
                try {
                    st.updateTexImage()
                    st.getTransformMatrix(texMatrix)
                    processIncomingDecodedFrame(drawStartNs, st.timestamp, cfg, useGpuFlow)
                } catch (e: Exception) {
                    Log.w(TAG, "Frame ingestion error: ${e.message}")
                }
            }
        }

        // 2. Upload latest CPU motion vector field if CPU backend finished computing
        val cpuResult = pendingCpuFlow.getAndSet(null)
        if (cpuResult != null) {
            uploadCpuFlowTexture(cpuResult)
            lastCpuComputeMs = cpuResult.computeTimeMs
            lastCpuAvgMotionPx = cpuResult.avgMotionPx
            lastCpuSceneCut = cpuResult.isSceneCut
            if (!useGpuFlow) {
                sceneCutDetected = cpuResult.isSceneCut
            }
        }

        // 3. Compute sub-frame interpolation phase alpha in [0, 1]
        val sourceFps = currentSourceFps()
        val targetFps = cfg.targetFpsMode.resolveTargetFps(sourceFps, maxDisplayHz)
        val interpolationEnabled = cfg.targetFpsMode != TargetFpsMode.OFF &&
            decodedFrameCount >= 2 &&
            targetFps > sourceFps * 1.05f

        val elapsedSinceFrameNs = if (lastDecodedWallNs > 0L) (drawStartNs - lastDecodedWallNs) else 0L
        val rawAlpha = if (!isPlaybackPlaying || decodedFrameCount < 2) {
            1.0f
        } else {
            val ratio = elapsedSinceFrameNs.toFloat() / smoothedSourceIntervalNs.coerceAtLeast(8_000_000f)
            if (ratio > 1.45f) 1.0f else ratio.coerceIn(0f, 1f)
        }
        val effectiveAlpha = if (!interpolationEnabled) 1.0f else rawAlpha

        // 4. Present final Motion-Compensated Frame to Screen
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        GLES20.glViewport(0, 0, viewportWidth, viewportHeight)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

        if (decodedFrameCount > 0L) {
            val prevSlot = 1 - currSlot
            val activeIsGpu = useGpuFlow || cpuFlowTex == 0
            val activeFlowTex = if (activeIsGpu) flowFusedTex else cpuFlowTex
            drawMcfiPresentPass(
                prevTex = frameTexs[prevSlot],
                currTex = frameTexs[currSlot],
                flowTex = activeFlowTex,
                alpha = effectiveAlpha,
                interpolationEnabled = interpolationEnabled,
                sceneCut = sceneCutDetected,
                activeIsGpu = activeIsGpu,
                cfg = cfg
            )
            if (interpolationEnabled && isPlaybackPlaying && rawAlpha in 0.05f..0.95f) {
                totalInterpolatedFrames++
            }
        }

        // 5. Update telemetry metrics
        val drawEndNs = System.nanoTime()
        val frameCostMs = (drawEndNs - drawStartNs) / 1_000_000f
        smoothedFrameTimeMs = smoothedFrameTimeMs * 0.88f + frameCostMs * 0.12f
        outputFramesInWindow++

        if (lastTelemetryEmitNs == 0L) {
            lastTelemetryEmitNs = drawEndNs
        } else if (drawEndNs - lastTelemetryEmitNs >= 300_000_000L) {
            val windowSec = (drawEndNs - lastTelemetryEmitNs) / 1_000_000_000f
            val measuredOutFps = (outputFramesInWindow / windowSec).coerceIn(0f, maxDisplayHz * 1.1f)
            outputFramesInWindow = 0
            lastTelemetryEmitNs = drawEndNs

            if (fpsHistoryRing.size >= 28) fpsHistoryRing.removeFirst()
            fpsHistoryRing.addLast(measuredOutFps)

            val backendLabel = if (useGpuFlow) {
                when {
                    detectedCapabilities.isAdreno && useFp16Flow -> "ADRENO • PYR FP16"
                    useFp16Flow -> "GPU • PYR FP16"
                    detectedCapabilities.isAdreno -> "ADRENO • PYR 8B"
                    else -> "GPU • PYR 8B"
                }
            } else {
                "CPU • ${cfg.cpuThreads}T"
            }

            onTelemetryUpdate(
                InterpolationTelemetry(
                    sourceFps = snapDisplaySourceFps(sourceFps),
                    outputFps = measuredOutFps,
                    targetFps = targetFps,
                    frameTimeMs = smoothedFrameTimeMs,
                    flowComputeMs = if (useGpuFlow) smoothedFlowTimeMs else lastCpuComputeMs,
                    activeBackendLabel = backendLabel,
                    isUsingGpuFlow = useGpuFlow,
                    sceneCutActive = sceneCutDetected,
                    avgMotionPx = lastCpuAvgMotionPx,
                    videoWidth = videoWidth,
                    videoHeight = videoHeight,
                    interpolatedFramesTotal = totalInterpolatedFrames,
                    fpsHistory = fpsHistoryRing.toList()
                )
            )
        }
    }

    private fun processIncomingDecodedFrame(
        wallNs: Long,
        ptsNs: Long,
        cfg: SvpConfig,
        useGpuFlow: Boolean
    ) {
        val flowStartNs = System.nanoTime()

        // Measure source cadence cleanly from PTS or wall clock
        var isLargeJump = false
        if (decodedFrameCount > 0L && lastDecodedWallNs > 0L) {
            val ptsDelta = if (ptsNs > 0L && lastDecodedPtsNs > 0L) abs(ptsNs - lastDecodedPtsNs) else 0L
            val wallDelta = wallNs - lastDecodedWallNs
            val sampleDelta = if (ptsDelta in 8_000_000L..120_000_000L) ptsDelta else wallDelta
            if (sampleDelta in 8_000_000L..110_000_000L) {
                smoothedSourceIntervalNs = smoothedSourceIntervalNs * 0.82f + sampleDelta * 0.18f
            } else if (sampleDelta > 250_000_000L) {
                isLargeJump = true
            }
        }
        lastDecodedWallNs = wallNs
        lastDecodedPtsNs = ptsNs

        val prevSlot = currSlot
        currSlot = 1 - currSlot

        // Pass 1: Capture OES SurfaceTexture into full-res currSlot FBO
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, frameFbos[currSlot])
        GLES20.glViewport(0, 0, frameFboW, frameFboH)
        drawExternalToRgbaPass()

        if (decodedFrameCount == 0L) {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, frameFbos[prevSlot])
            GLES20.glViewport(0, 0, frameFboW, frameFboH)
            drawExternalToRgbaPass()
        }

        // Pass 2: Build 3-level Luma + Spatial Gradient pyramid (320x180 -> 160x90 -> 80x45)
        buildLumaPyramid(currSlot)
        if (decodedFrameCount == 0L) {
            buildLumaPyramid(prevSlot)
        }

        decodedFrameCount++

        if (decodedFrameCount >= 2L) {
            if (useGpuFlow) {
                val flowBias = if (useFp16Flow) 0.0f else 0.5f
                val flowScale = if (useFp16Flow) 1.0f else 0.5f
                val searchRadiusMul = when (cfg.vectorGrid) {
                    MotionVectorGrid.FINE_8PX -> 0.85f
                    MotionVectorGrid.BALANCED_12PX -> 1.0f
                    MotionVectorGrid.COARSE_16PX -> 1.25f
                }

                // Forward 3-level Coarse-to-Fine Optical Flow (prev -> curr)
                runBidirectionalPyramidFlow(
                    prevSlot = prevSlot,
                    currSlot = currSlot,
                    outFbos = flowFwdFbos,
                    outTexs = flowFwdTexs,
                    searchRadiusMul = searchRadiusMul,
                    flowBias = flowBias,
                    flowScale = flowScale
                )

                // Backward 3-level Coarse-to-Fine Optical Flow (curr -> prev)
                runBidirectionalPyramidFlow(
                    prevSlot = currSlot,
                    currSlot = prevSlot,
                    outFbos = flowBwdFbos,
                    outTexs = flowBwdTexs,
                    searchRadiusMul = searchRadiusMul,
                    flowBias = flowBias,
                    flowScale = flowScale
                )

                // Pass 4: Bidirectional Fusion + Occlusion Analysis + Zero-Stall Global Scene Cut
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, flowFusedFbo)
                GLES20.glViewport(0, 0, PYR_WIDTHS[2], PYR_HEIGHTS[2])
                drawFlowBidirFusionPass(
                    fwdTex = flowFwdTexs[2],
                    bwdTex = flowBwdTexs[2],
                    coarsePrevTex = pyrTexs[prevSlot][0],
                    coarseCurrTex = pyrTexs[currSlot][0],
                    sceneCutThreshold = cfg.sceneChangeThreshold,
                    flowBias = flowBias,
                    flowScale = flowScale
                )

                sceneCutDetected = isLargeJump
                val flowCostMs = (System.nanoTime() - flowStartNs) / 1_000_000f
                smoothedFlowTimeMs = smoothedFlowTimeMs * 0.85f + flowCostMs * 0.15f
            } else {
                // CPU Multi-Core Backend: render tiny 128x72 luma FBO and dispatch async CPU block-matching
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, cpuLumaFbo)
                GLES20.glViewport(0, 0, CPU_LUMA_W, CPU_LUMA_H)
                drawLumaGradientPass(frameTexs[currSlot], frameFboW, frameFboH)

                if (cpuJobBusy.compareAndSet(false, true)) {
                    cpuReadbackBuffer.rewind()
                    GLES20.glReadPixels(
                        0, 0, CPU_LUMA_W, CPU_LUMA_H,
                        GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, cpuReadbackBuffer
                    )
                    val nextPrev = cpuCurrLuma.copyOf()
                    val nextCurr = ByteArray(CPU_LUMA_W * CPU_LUMA_H)
                    cpuEstimator.extractLumaFromRgbaBuffer(cpuReadbackBuffer, CPU_LUMA_W * CPU_LUMA_H, nextCurr)
                    cpuPrevLuma = nextPrev
                    cpuCurrLuma = nextCurr

                    val snapshotPrev = nextPrev
                    val snapshotCurr = nextCurr
                    scope.launch {
                        try {
                            val result = cpuEstimator.estimateFlow(
                                prevLuma = snapshotPrev,
                                currLuma = snapshotCurr,
                                width = CPU_LUMA_W,
                                height = CPU_LUMA_H,
                                grid = cfg.vectorGrid,
                                sceneCutThreshold = cfg.sceneChangeThreshold,
                                threadCount = cfg.cpuThreads
                            )
                            pendingCpuFlow.set(result)
                        } finally {
                            cpuJobBusy.set(false)
                        }
                    }
                }
            }
        }
    }

    private fun buildLumaPyramid(slot: Int) {
        // Level 2 (Fine 320x180) directly from full-res RGB texture
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, pyrFbos[slot][2])
        GLES20.glViewport(0, 0, PYR_WIDTHS[2], PYR_HEIGHTS[2])
        drawLumaGradientPass(frameTexs[slot], frameFboW, frameFboH)

        // Level 1 (Medium 160x90) from Level 2
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, pyrFbos[slot][1])
        GLES20.glViewport(0, 0, PYR_WIDTHS[1], PYR_HEIGHTS[1])
        drawDownsamplePyrPass(pyrTexs[slot][2], PYR_WIDTHS[2], PYR_HEIGHTS[2])

        // Level 0 (Coarse 80x45) from Level 1
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, pyrFbos[slot][0])
        GLES20.glViewport(0, 0, PYR_WIDTHS[0], PYR_HEIGHTS[0])
        drawDownsamplePyrPass(pyrTexs[slot][1], PYR_WIDTHS[1], PYR_HEIGHTS[1])
    }

    private fun runBidirectionalPyramidFlow(
        prevSlot: Int,
        currSlot: Int,
        outFbos: IntArray,
        outTexs: IntArray,
        searchRadiusMul: Float,
        flowBias: Float,
        flowScale: Float
    ) {
        // Level 0 (Coarse 80x45)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, outFbos[0])
        GLES20.glViewport(0, 0, PYR_WIDTHS[0], PYR_HEIGHTS[0])
        drawPyrCoarseFlowPass(
            prevLumaTex = pyrTexs[prevSlot][0],
            currLumaTex = pyrTexs[currSlot][0],
            levelW = PYR_WIDTHS[0],
            levelH = PYR_HEIGHTS[0],
            flowBias = flowBias,
            flowScale = flowScale
        )

        // Level 1 (Medium 160x90) guided by Level 0
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, outFbos[1])
        GLES20.glViewport(0, 0, PYR_WIDTHS[1], PYR_HEIGHTS[1])
        drawPyrRefineFlowPass(
            prevLumaTex = pyrTexs[prevSlot][1],
            currLumaTex = pyrTexs[currSlot][1],
            coarseFlowTex = outTexs[0],
            levelW = PYR_WIDTHS[1],
            levelH = PYR_HEIGHTS[1],
            coarseW = PYR_WIDTHS[0],
            coarseH = PYR_HEIGHTS[0],
            searchRadiusMul = searchRadiusMul,
            flowBias = flowBias,
            flowScale = flowScale
        )

        // Level 2 (Fine 320x180) guided by Level 1
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, outFbos[2])
        GLES20.glViewport(0, 0, PYR_WIDTHS[2], PYR_HEIGHTS[2])
        drawPyrRefineFlowPass(
            prevLumaTex = pyrTexs[prevSlot][2],
            currLumaTex = pyrTexs[currSlot][2],
            coarseFlowTex = outTexs[1],
            levelW = PYR_WIDTHS[2],
            levelH = PYR_HEIGHTS[2],
            coarseW = PYR_WIDTHS[1],
            coarseH = PYR_HEIGHTS[1],
            searchRadiusMul = searchRadiusMul,
            flowBias = flowBias,
            flowScale = flowScale
        )
    }

    private fun shouldUseGpuOpticalFlow(cfg: SvpConfig): Boolean {
        return when (cfg.computeBackend) {
            ComputeBackend.GPU_GLES3_ADRENO -> true
            ComputeBackend.CPU_MULTICORE -> false
            ComputeBackend.AUTO_HYBRID -> !detectedCapabilities.isSoftwareRenderer
        }
    }

    private fun detectHardwareCapabilities() {
        val vendor = GLES20.glGetString(GLES20.GL_VENDOR).orEmpty().ifBlank { "Unknown Vendor" }
        val renderer = GLES20.glGetString(GLES20.GL_RENDERER).orEmpty().ifBlank { "OpenGL ES GPU" }
        val version = GLES20.glGetString(GLES20.GL_VERSION).orEmpty().ifBlank { "OpenGL ES 3.0" }
        val lower = "$vendor $renderer".lowercase()

        val isAdreno = lower.contains("adreno") || lower.contains("qualcomm")
        val isMali = lower.contains("mali")
        val isSoftware = isVirtualOrSoftwareGpu(vendor, renderer)
        val skipFp16 = shouldSkipFp16Probe(vendor, renderer)
        val adrenoMatch = Regex("""adreno\s*(?:\(tm\))?\s*(\d{3})""", RegexOption.IGNORE_CASE).find(renderer)
        val adrenoModel = adrenoMatch?.groupValues?.getOrNull(1)?.let { "Adreno $it" }
        val supportsGles3 = version.contains("OpenGL ES 3.")
        val fp16Supported = if (!skipFp16 && supportsGles3) {
            probeFp16ColorBufferSupport(true)
        } else {
            false
        }
        useFp16Flow = fp16Supported
        val cpuCores = Runtime.getRuntime().availableProcessors()

        val recommended = if (isSoftware) ComputeBackend.CPU_MULTICORE else ComputeBackend.GPU_GLES3_ADRENO
        val fp16Tag = if (fp16Supported) "RGBA16F FP16" else "RGBA8"
        val note = when {
            isAdreno -> "${adrenoModel ?: "Qualcomm Adreno"} detected — 3-level Bidirectional Optical Flow Pyramid ($fp16Tag) active for silky 60–${maxDisplayHz.toInt()} FPS."
            isMali -> "ARM Mali GPU detected — 3-level Bidirectional Optical Flow Pyramid ($fp16Tag) & occlusion fill active."
            isSoftware -> "Virtual/Software GPU detected — Auto mode uses $cpuCores-core CPU Diamond-Search block matching for best responsiveness."
            else -> "Hardware GPU detected ($renderer) — 3-level Bidirectional Optical Flow Pyramid ($fp16Tag) active with $cpuCores-core CPU fallback."
        }

        detectedCapabilities = GpuCapabilities(
            glVendor = vendor,
            glRenderer = renderer,
            glVersion = version,
            isAdreno = isAdreno,
            adrenoModel = adrenoModel,
            isMali = isMali,
            isSoftwareRenderer = isSoftware,
            supportsGles3 = supportsGles3,
            supportsFp16Flow = fp16Supported,
            cpuCores = cpuCores,
            maxDisplayHz = maxDisplayHz,
            supportedRefreshRates = displayRefreshRates,
            recommendedBackend = recommended,
            optimizationNote = note
        )
        onCapabilitiesDetected(detectedCapabilities)
    }

    private fun probeFp16ColorBufferSupport(supportsGles3: Boolean): Boolean {
        if (!supportsGles3) return false
        return runCatching {
            val extensions = GLES20.glGetString(GLES20.GL_EXTENSIONS).orEmpty()
            val hasColorBufferFloatExt = extensions.contains("GL_EXT_color_buffer_float") ||
                extensions.contains("GL_EXT_color_buffer_half_float")
            if (!hasColorBufferFloatExt) return false

            drainGlErrors()
            val texIds = IntArray(1)
            val fboIds = IntArray(1)
            GLES20.glGenTextures(1, texIds, 0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texIds[0])
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GLES30.glTexImage2D(
                GLES20.GL_TEXTURE_2D, 0, GLES30.GL_RGBA16F,
                4, 4, 0, GLES20.GL_RGBA, GLES30.GL_HALF_FLOAT, null
            )
            GLES20.glGenFramebuffers(1, fboIds, 0)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboIds[0])
            GLES20.glFramebufferTexture2D(
                GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0,
                GLES20.GL_TEXTURE_2D, texIds[0], 0
            )
            val status = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)
            val err = GLES20.glGetError()
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            GLES20.glDeleteFramebuffers(1, fboIds, 0)
            GLES20.glDeleteTextures(1, texIds, 0)
            status == GLES20.GL_FRAMEBUFFER_COMPLETE && err == GLES20.GL_NO_ERROR
        }.getOrDefault(false)
    }

    private fun snapDisplaySourceFps(rawFps: Float): Float {
        val standards = floatArrayOf(23.98f, 24f, 25f, 29.97f, 30f, 50f, 59.94f, 60f)
        for (std in standards) {
            if (abs(rawFps - std) < 0.8f) return std
        }
        return rawFps
    }

    private fun drawExternalToRgbaPass() {
        GLES20.glUseProgram(progOesToRgba)
        bindQuad(progOesToRgba)
        val matrixLoc = GLES20.glGetUniformLocation(progOesToRgba, "uTexMatrix")
        GLES20.glUniformMatrix4fv(matrixLoc, 1, false, texMatrix, 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexId)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(progOesToRgba, "uExternalTex"), 0)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun drawLumaGradientPass(srcTex: Int, srcW: Int, srcH: Int) {
        GLES20.glUseProgram(progLumaGrad)
        bindQuad(progLumaGrad)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, srcTex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(progLumaGrad, "uSourceTex"), 0)
        GLES20.glUniform2f(
            GLES20.glGetUniformLocation(progLumaGrad, "uTexelSize"),
            1f / max(1, srcW),
            1f / max(1, srcH)
        )
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun drawDownsamplePyrPass(srcPyrTex: Int, srcW: Int, srcH: Int) {
        GLES20.glUseProgram(progDownsamplePyr)
        bindQuad(progDownsamplePyr)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, srcPyrTex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(progDownsamplePyr, "uSrcPyrTex"), 0)
        GLES20.glUniform2f(
            GLES20.glGetUniformLocation(progDownsamplePyr, "uSrcTexelSize"),
            1f / max(1, srcW),
            1f / max(1, srcH)
        )
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun drawPyrCoarseFlowPass(
        prevLumaTex: Int,
        currLumaTex: Int,
        levelW: Int,
        levelH: Int,
        flowBias: Float,
        flowScale: Float
    ) {
        GLES20.glUseProgram(progPyrFlowCoarse)
        bindQuad(progPyrFlowCoarse)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, prevLumaTex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(progPyrFlowCoarse, "uPrevLuma"), 0)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, currLumaTex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(progPyrFlowCoarse, "uCurrLuma"), 1)

        GLES20.glUniform2f(
            GLES20.glGetUniformLocation(progPyrFlowCoarse, "uLevelTexelSize"),
            1f / levelW,
            1f / levelH
        )
        GLES20.glUniform1f(GLES20.glGetUniformLocation(progPyrFlowCoarse, "uMaxFlowUv"), GPU_MAX_FLOW_UV)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(progPyrFlowCoarse, "uFlowBias"), flowBias)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(progPyrFlowCoarse, "uFlowScale"), flowScale)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun drawPyrRefineFlowPass(
        prevLumaTex: Int,
        currLumaTex: Int,
        coarseFlowTex: Int,
        levelW: Int,
        levelH: Int,
        coarseW: Int,
        coarseH: Int,
        searchRadiusMul: Float,
        flowBias: Float,
        flowScale: Float
    ) {
        GLES20.glUseProgram(progPyrFlowRefine)
        bindQuad(progPyrFlowRefine)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, prevLumaTex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(progPyrFlowRefine, "uPrevLuma"), 0)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, currLumaTex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(progPyrFlowRefine, "uCurrLuma"), 1)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, coarseFlowTex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(progPyrFlowRefine, "uCoarseFlow"), 2)

        GLES20.glUniform2f(
            GLES20.glGetUniformLocation(progPyrFlowRefine, "uLevelTexelSize"),
            1f / levelW,
            1f / levelH
        )
        GLES20.glUniform2f(
            GLES20.glGetUniformLocation(progPyrFlowRefine, "uCoarseTexelSize"),
            1f / coarseW,
            1f / coarseH
        )
        GLES20.glUniform1f(GLES20.glGetUniformLocation(progPyrFlowRefine, "uSearchRadiusMul"), searchRadiusMul)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(progPyrFlowRefine, "uMaxFlowUv"), GPU_MAX_FLOW_UV)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(progPyrFlowRefine, "uFlowBias"), flowBias)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(progPyrFlowRefine, "uFlowScale"), flowScale)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun drawFlowBidirFusionPass(
        fwdTex: Int,
        bwdTex: Int,
        coarsePrevTex: Int,
        coarseCurrTex: Int,
        sceneCutThreshold: Float,
        flowBias: Float,
        flowScale: Float
    ) {
        GLES20.glUseProgram(progFlowBidirFusion)
        bindQuad(progFlowBidirFusion)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, fwdTex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(progFlowBidirFusion, "uFwdFlowTex"), 0)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, bwdTex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(progFlowBidirFusion, "uBwdFlowTex"), 1)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, coarsePrevTex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(progFlowBidirFusion, "uCoarsePrevLuma"), 2)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE3)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, coarseCurrTex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(progFlowBidirFusion, "uCoarseCurrLuma"), 3)

        GLES20.glUniform2f(
            GLES20.glGetUniformLocation(progFlowBidirFusion, "uFlowTexelSize"),
            1f / PYR_WIDTHS[2],
            1f / PYR_HEIGHTS[2]
        )
        GLES20.glUniform1f(GLES20.glGetUniformLocation(progFlowBidirFusion, "uMaxFlowUv"), GPU_MAX_FLOW_UV)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(progFlowBidirFusion, "uSceneCutThreshold"), sceneCutThreshold)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(progFlowBidirFusion, "uFlowBias"), flowBias)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(progFlowBidirFusion, "uFlowScale"), flowScale)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun drawMcfiPresentPass(
        prevTex: Int,
        currTex: Int,
        flowTex: Int,
        alpha: Float,
        interpolationEnabled: Boolean,
        sceneCut: Boolean,
        activeIsGpu: Boolean,
        cfg: SvpConfig
    ) {
        GLES20.glUseProgram(progMcfiPresent)
        bindQuad(progMcfiPresent)

        val (scaleX, scaleY) = computePresentAspectScale(
            videoWidth = videoWidth,
            videoHeight = videoHeight,
            viewportWidth = viewportWidth,
            viewportHeight = viewportHeight,
            mode = scaleMode
        )
        val zoom = manualZoom.coerceIn(1.0f, 4.0f)
        val (clampedPanX, clampedPanY) = clampPanOffset(
            scaleX = scaleX,
            scaleY = scaleY,
            zoom = zoom,
            panX = panOffsetX,
            panY = panOffsetY
        )
        GLES20.glUniform2f(GLES20.glGetUniformLocation(progMcfiPresent, "uAspectScale"), scaleX, scaleY)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(progMcfiPresent, "uManualZoom"), zoom)
        GLES20.glUniform2f(GLES20.glGetUniformLocation(progMcfiPresent, "uPanOffset"), clampedPanX, clampedPanY)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, prevTex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(progMcfiPresent, "uPrevTex"), 0)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, currTex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(progMcfiPresent, "uCurrTex"), 1)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, flowTex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(progMcfiPresent, "uFlowTex"), 2)

        val maxFlowUv = if (activeIsGpu) GPU_MAX_FLOW_UV else CpuMotionEstimator.MAX_FLOW_UV
        val flowBias = if (activeIsGpu && useFp16Flow) 0.0f else 0.5f
        val flowScale = if (activeIsGpu && useFp16Flow) 1.0f else 0.5f

        GLES20.glUniform1f(GLES20.glGetUniformLocation(progMcfiPresent, "uAlpha"), alpha)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(progMcfiPresent, "uMaxFlowUv"), maxFlowUv)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(progMcfiPresent, "uFlowBias"), flowBias)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(progMcfiPresent, "uFlowScale"), flowScale)
        GLES20.glUniform1f(
            GLES20.glGetUniformLocation(progMcfiPresent, "uIsBidirGpuFlow"),
            if (activeIsGpu) 1f else 0f
        )
        GLES20.glUniform1f(
            GLES20.glGetUniformLocation(progMcfiPresent, "uArtifactMaskStrength"),
            cfg.artifactMasking.strength
        )
        GLES20.glUniform1f(
            GLES20.glGetUniformLocation(progMcfiPresent, "uBlendCurve"),
            cfg.motionSmoothness.coerceIn(0f, 1f)
        )
        GLES20.glUniform1f(
            GLES20.glGetUniformLocation(progMcfiPresent, "uShutterBlur"),
            if (cfg.filmShutterBlend) (0.42f * cfg.motionSmoothness.coerceIn(0.35f, 1f)) else 0.0f
        )
        GLES20.glUniform1f(
            GLES20.glGetUniformLocation(progMcfiPresent, "uInterpolationEnabled"),
            if (interpolationEnabled) 1f else 0f
        )
        GLES20.glUniform1f(
            GLES20.glGetUniformLocation(progMcfiPresent, "uSceneCut"),
            if (sceneCut) 1f else 0f
        )
        GLES20.glUniform1f(
            GLES20.glGetUniformLocation(progMcfiPresent, "uSplitCompare"),
            if (cfg.splitScreenCompare) 1f else 0f
        )
        GLES20.glUniform1f(
            GLES20.glGetUniformLocation(progMcfiPresent, "uSplitPos"),
            cfg.splitDividerRatio.coerceIn(0.1f, 0.9f)
        )
        GLES20.glUniform1f(
            GLES20.glGetUniformLocation(progMcfiPresent, "uShowVectors"),
            if (cfg.showMotionVectors) 1f else 0f
        )
        val gridCount = when (cfg.vectorGrid) {
            MotionVectorGrid.FINE_8PX -> 30f
            MotionVectorGrid.BALANCED_12PX -> 22f
            MotionVectorGrid.COARSE_16PX -> 16f
        }
        GLES20.glUniform1f(GLES20.glGetUniformLocation(progMcfiPresent, "uVectorGridCount"), gridCount)

        val pt = cfg.pictureTuning
        GLES20.glUniform1f(
            GLES20.glGetUniformLocation(progMcfiPresent, "uPictureContrast"),
            pt.contrast.coerceIn(0.6f, 1.5f)
        )
        GLES20.glUniform1f(
            GLES20.glGetUniformLocation(progMcfiPresent, "uPictureSaturation"),
            pt.saturation.coerceIn(0.0f, 1.8f)
        )
        GLES20.glUniform1f(
            GLES20.glGetUniformLocation(progMcfiPresent, "uPictureWarmth"),
            pt.warmth.coerceIn(-1.0f, 1.0f)
        )
        GLES20.glUniform1f(
            GLES20.glGetUniformLocation(progMcfiPresent, "uPictureSharpness"),
            pt.sharpness.coerceIn(0.0f, 1.0f)
        )
        GLES20.glUniform2f(
            GLES20.glGetUniformLocation(progMcfiPresent, "uVideoTexelSize"),
            1f / max(1, frameFboW),
            1f / max(1, frameFboH)
        )

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun uploadCpuFlowTexture(result: CpuMotionEstimator.CpuFlowResult) {
        val buf = ByteBuffer.wrap(result.rgbaFlowBytes)
        if (cpuFlowTex == 0) {
            val ids = IntArray(1)
            GLES20.glGenTextures(1, ids, 0)
            cpuFlowTex = ids[0]
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, cpuFlowTex)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        } else {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, cpuFlowTex)
        }

        if (cpuFlowTexW != result.gridCols || cpuFlowTexH != result.gridRows) {
            cpuFlowTexW = result.gridCols
            cpuFlowTexH = result.gridRows
            GLES20.glTexImage2D(
                GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA,
                result.gridCols, result.gridRows, 0,
                GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf
            )
        } else {
            GLES20.glTexSubImage2D(
                GLES20.GL_TEXTURE_2D, 0, 0, 0,
                result.gridCols, result.gridRows,
                GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf
            )
        }
    }

    private fun bindQuad(program: Int) {
        if (program == 0) return
        val posLoc = GLES20.glGetAttribLocation(program, "aPosition")
        val uvLoc = GLES20.glGetAttribLocation(program, "aTexCoord")
        if (posLoc >= 0) {
            quadBuffer.position(0)
            GLES20.glEnableVertexAttribArray(posLoc)
            GLES20.glVertexAttribPointer(posLoc, 2, GLES20.GL_FLOAT, false, 16, quadBuffer)
        }
        if (uvLoc >= 0) {
            quadBuffer.position(2)
            GLES20.glEnableVertexAttribArray(uvLoc)
            GLES20.glVertexAttribPointer(uvLoc, 2, GLES20.GL_FLOAT, false, 16, quadBuffer)
        }
    }

    private fun createDetachedSurfaceTextureIfPossible(): SurfaceTexture? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
        val hasActiveEglContext = runCatching {
            EGL14.eglGetCurrentContext() != EGL14.EGL_NO_CONTEXT
        }.getOrDefault(false)
        if (!hasActiveEglContext) {
            return runCatching { SurfaceTexture(false) }.getOrNull()
        }
        // When called on the GLThread (e.g. after an EGL context loss), allocate the detached
        // SurfaceTexture on a transient non-GL thread where EGL_NO_CONTEXT is guaranteed so
        // AOSP's isProtectedContext() skips eglQueryContext(EGL_PROTECTED_CONTENT_EXT / 0x32c0).
        val allocated = AtomicReference<SurfaceTexture?>(null)
        val latch = CountDownLatch(1)
        val worker = Thread({
            try {
                allocated.set(SurfaceTexture(false))
            } catch (t: Throwable) {
                Log.w(TAG, "Detached SurfaceTexture allocation failed: ${t.message}")
            } finally {
                latch.countDown()
            }
        }, "FlowSync-STInit")
        worker.start()
        runCatching { latch.await(500L, TimeUnit.MILLISECONDS) }
        return allocated.get()
    }

    private fun createOesTextureAndSurface() {
        val prevSurface = decoderSurface
        val prevSt = surfaceTexture
        decoderSurface = null
        surfaceTexture = null
        if (prevSurface != null || prevSt != null) {
            detachAndReleaseSurfaceSafely(prevSurface, prevSt)
        }

        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        oesTexId = ids[0]

        val detachedCandidate = preallocatedSurfaceTexture.getAndSet(null)
            ?: createDetachedSurfaceTextureIfPossible()

        val st: SurfaceTexture = if (detachedCandidate != null) {
            val attached = runCatching {
                detachedCandidate.attachToGLContext(oesTexId)
                true
            }.getOrElse { err ->
                Log.w(TAG, "attachToGLContext fallback to direct SurfaceTexture: ${err.message}")
                runCatching { detachedCandidate.release() }
                false
            }
            if (attached) {
                detachedCandidate
            } else {
                SurfaceTexture(oesTexId)
            }
        } else {
            SurfaceTexture(oesTexId)
        }

        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexId)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

        st.setOnFrameAvailableListener(this@SvpGlRenderer)
        surfaceTexture = st
        val surf = Surface(st)
        decoderSurface = surf
        onSurfaceReady(surf)
    }

    private fun createFlowResources() {
        for (slot in 0..1) {
            for (lvl in 0 until PYR_LEVELS) {
                val pair = createFboWithTexture(PYR_WIDTHS[lvl], PYR_HEIGHTS[lvl], fp16 = false)
                pyrFbos[slot][lvl] = pair.first
                pyrTexs[slot][lvl] = pair.second
            }
        }
        for (lvl in 0 until PYR_LEVELS) {
            val fwd = createFboWithTexture(PYR_WIDTHS[lvl], PYR_HEIGHTS[lvl], fp16 = useFp16Flow)
            flowFwdFbos[lvl] = fwd.first
            flowFwdTexs[lvl] = fwd.second

            val bwd = createFboWithTexture(PYR_WIDTHS[lvl], PYR_HEIGHTS[lvl], fp16 = useFp16Flow)
            flowBwdFbos[lvl] = bwd.first
            flowBwdTexs[lvl] = bwd.second
        }
        val fused = createFboWithTexture(PYR_WIDTHS[2], PYR_HEIGHTS[2], fp16 = useFp16Flow)
        flowFusedFbo = fused.first
        flowFusedTex = fused.second

        val cpuPair = createFboWithTexture(CPU_LUMA_W, CPU_LUMA_H, fp16 = false)
        cpuLumaFbo = cpuPair.first
        cpuLumaTex = cpuPair.second
    }

    private fun ensureFrameRingBuffers(w: Int, h: Int) {
        if (frameFbos[0] != 0) {
            GLES20.glDeleteFramebuffers(2, frameFbos, 0)
            GLES20.glDeleteTextures(2, frameTexs, 0)
        }
        frameFboW = w
        frameFboH = h
        for (i in 0..1) {
            val pair = createFboWithTexture(w, h, fp16 = false)
            frameFbos[i] = pair.first
            frameTexs[i] = pair.second
        }
    }

    private fun createFboWithTexture(w: Int, h: Int, fp16: Boolean): Pair<Int, Int> {
        val texIds = IntArray(1)
        val fboIds = IntArray(1)
        GLES20.glGenTextures(1, texIds, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texIds[0])
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        if (fp16) {
            GLES30.glTexImage2D(
                GLES20.GL_TEXTURE_2D, 0, GLES30.GL_RGBA16F,
                w, h, 0, GLES20.GL_RGBA, GLES30.GL_HALF_FLOAT, null
            )
        } else {
            GLES20.glTexImage2D(
                GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA,
                w, h, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null
            )
        }
        GLES20.glGenFramebuffers(1, fboIds, 0)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboIds[0])
        GLES20.glFramebufferTexture2D(
            GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0,
            GLES20.GL_TEXTURE_2D, texIds[0], 0
        )
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        return fboIds[0] to texIds[0]
    }

    private fun compileAllPrograms() {
        progOesToRgba = linkProgram(OpticalFlowShaders.EXTERNAL_OES_VS, OpticalFlowShaders.EXTERNAL_TO_RGBA_FS)
        progLumaGrad = linkProgram(OpticalFlowShaders.SIMPLE_QUAD_VS, OpticalFlowShaders.LUMA_GRADIENT_FS)
        progDownsamplePyr = linkProgram(OpticalFlowShaders.SIMPLE_QUAD_VS, OpticalFlowShaders.DOWNSAMPLE_LUMA_GRAD_FS)
        progPyrFlowCoarse = linkProgram(OpticalFlowShaders.SIMPLE_QUAD_VS, OpticalFlowShaders.PYR_FLOW_COARSE_FS)
        progPyrFlowRefine = linkProgram(OpticalFlowShaders.SIMPLE_QUAD_VS, OpticalFlowShaders.PYR_FLOW_REFINE_FS)
        progFlowBidirFusion = linkProgram(OpticalFlowShaders.SIMPLE_QUAD_VS, OpticalFlowShaders.FLOW_BIDIR_FUSION_FS)
        progMcfiPresent = linkProgram(OpticalFlowShaders.PRESENT_ASPECT_VS, OpticalFlowShaders.MCFI_WARP_PRESENT_FS)
    }

    private fun linkProgram(vsSource: String, fsSource: String): Int {
        val vs = compileShader(GLES20.GL_VERTEX_SHADER, vsSource)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fsSource)
        val program = GLES20.glCreateProgram()
        GLES20.glAttachShader(program, vs)
        GLES20.glAttachShader(program, fs)
        GLES20.glLinkProgram(program)
        val status = IntArray(1)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, status, 0)
        if (status[0] == 0) {
            Log.e(TAG, "Program link failed: ${GLES20.glGetProgramInfoLog(program)}")
        }
        GLES20.glDeleteShader(vs)
        GLES20.glDeleteShader(fs)
        return program
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val status = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            Log.e(TAG, "Shader compile error ($type): ${GLES20.glGetShaderInfoLog(shader)}")
        }
        return shader
    }
}
