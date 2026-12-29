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
import com.example.data.VideoColorMetadata
import com.example.data.VideoEnhanceConfig
import com.example.data.TargetFpsMode
import com.example.data.UpscalerMode
import com.example.data.VideoScaleMode
import com.example.engine.neural.NeuralBackendManager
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
 * GPU flow pipeline (2-level coarse-to-fine, single direction):
 *   1. Captures hardware-decoded ExoPlayer frames via SurfaceTexture (OES).
 *   2. Packs prev/curr luma into one RGBA8 texture (R = prev, G = curr) at 160x90 and at 80x45.
 *   3. Coarse 80x45 block match: wide LDSP/SDSP search over radius +/-8 coarse px (= the same
 *      +/-16 px optical range), then a component-wise 3x3 median.
 *   4. Fine 160x90 refinement seeded by the upsampled coarse median: tight local diamond search
 *      plus two-stage parabolic sub-pixel fitting, then the 3x3 median + divergence pass.
 *   5. 1x1 frame-level cut probe (mean |prev-curr| luma) so hard cuts never morph.
 *   6. Warps both frames at full display resolution with per-pixel confidence / warp-error gates.
 *
 * Deliberately NOT a bidirectionally-fused pyramid: that fusion shredded warps on real Mali/Adreno
 * devices. Flow is stored half-float (RGBA16F) when the driver verifies the FBO, else RGBA8.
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
        // Two-level coarse-to-fine dense block-matching flow. The fine level is still a direct GPU
        // port of CpuMotionEstimator; the coarse level searches the wide radius cheaply on a
        // half-resolution grid and seeds the fine pass, which only walks a tight local diamond.
        internal const val BM_W = 160
        internal const val BM_H = 90
        internal const val BM_COARSE_W = BM_W / 2
        internal const val BM_COARSE_H = BM_H / 2
        internal const val BM_DOWNSCALE = 2
        private const val BM_RADIUS = 16f
        private const val BM_STATIC_BIAS = 0.12f

        /** Coarse-grid search radius that covers the same optical range as [fineRadiusPx]. */
        internal fun coarseSearchRadiusPx(fineRadiusPx: Float, downscale: Int = BM_DOWNSCALE): Float =
            fineRadiusPx / downscale.coerceAtLeast(1)

        /** A displacement of N coarse pixels is N * downscale fine pixels. */
        internal fun coarseToFinePx(coarsePx: Float, downscale: Int = BM_DOWNSCALE): Float =
            coarsePx * downscale.coerceAtLeast(1)

        /** Extra fine pixels of search to absorb the sub-pixel residual after coarse quantization. */
        private const val FINE_REFINE_MARGIN_PX = 2.0f

        /**
         * Local refinement radius on the fine grid. Half of one coarse step (0.5 * downscale fine px)
         * is the worst-case quantization error of the seed, plus [FINE_REFINE_MARGIN_PX] of margin.
         */
        internal fun fineRefineRadiusPx(downscale: Int = BM_DOWNSCALE): Float =
            downscale.coerceAtLeast(1) * 0.5f + FINE_REFINE_MARGIN_PX

        /** Coarse-grid search radius in coarse pixels (8 for a 16 px fine radius at 2x). */
        internal val GPU_COARSE_RADIUS: Float = coarseSearchRadiusPx(BM_RADIUS)

        // Per-axis flow headroom derived from the search radius instead of a magic scalar.
        // A single value had to be the *smaller* of 16/160 = 0.100 UV (horizontal) and
        // 16/90 = 0.178 UV (vertical), so it either wasted vertical range or truncated fast pans.
        internal const val GPU_MAX_FLOW_U = BM_RADIUS / BM_W
        internal const val GPU_MAX_FLOW_V = BM_RADIUS / BM_H
        internal const val BMW = BM_W
        internal const val BMH = BM_H
        internal const val BMR = BM_RADIUS

        /** Bias/scale pair written into the flow texture: RGBA8 stores 0.5/0.5, RGBA16F 0/1. */
        internal fun flowBiasScale(fp16: Boolean): Pair<Float, Float> =
            if (fp16) 0f to 1f else 0.5f to 0.5f

        /** Mirrors BLOCK_MATCH_FS' encoder: value is clipped to +/-1 of the (per-axis) range. */
        internal fun encodeFlowAxis(mvUv: Float, axisMax: Float, fp16: Boolean): Float {
            val biasScale = flowBiasScale(fp16)
            val norm = (mvUv / axisMax).coerceIn(-1f, 1f)
            return norm * biasScale.second + biasScale.first
        }

        /** Mirrors MCFI_WARP_PRESENT_FS' decoder. */
        internal fun decodeFlowAxis(encoded: Float, axisMax: Float, fp16: Boolean): Float {
            val biasScale = flowBiasScale(fp16)
            return ((encoded - biasScale.first) / biasScale.second) * axisMax
        }

        // Frame-level cut probe threshold on mean |prev - curr| luma (see CUT_MEAN_FS), scaled by
        // the user's Scene Cut Detection slider (0.28 = default = 0.14).
        private const val BASE_CUT_MEAN_THRESHOLD = 0.14f
        private const val DEFAULT_SCENE_CUT_THRESHOLD = 0.28f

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
    @Volatile private var gpuFlowHealthy = true
    @Volatile private var thermalTier = ThermalThrottleTier.NONE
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
    private var progFlowMedian = 0
    private var progLumaPack = 0
    private var progBlockMatch = 0
    private var progBlockMatchRefine = 0
    private var progMcfiPresent = 0

    // Framebuffer & texture ring buffers
    private var frameFboW = 0
    private var frameFboH = 0
    private val frameFbos = IntArray(2)
    private val frameTexs = IntArray(2)

    private var flowFusedFbo = 0
    private var flowFusedTex = 0
    private var flowMedianFbo = 0
    private var flowMedianTex = 0
    private var bmLumaFbo = 0
    private var bmLumaTex = 0

    // Coarse level (BM_COARSE_W x BM_COARSE_H) of the coarse-to-fine matcher.
    private var coarseLumaFbo = 0
    private var coarseLumaTex = 0
    private var coarseFlowFbo = 0
    private var coarseFlowTex = 0
    private var coarseMedianFbo = 0
    private var coarseMedianTex = 0

    /** True when the last GPU frame only ran the coarse level (thermal throttle). */
    @Volatile private var gpuFlowCoarseOnly = false

    // Cached location of the present pass' uFlowTexSize (resolved once after program creation;
    // reset together with the program handles on context loss).
    private var presentFlowTexSizeLoc = -1
    private var cutMeanFbo = 0
    private var cutMeanTex = 0
    private var progCutMean = 0
    private val cutMeanReadbackBuffer: ByteBuffer = ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder())
    private var lastCutMeanDiff: Float = 1f
    private val animeCadenceTracker = AnimeCadenceTracker()
    private var effectivePairIntervalNs: Float = 41_666_667f
    private var lastFlowWorkMode: FlowWorkMode = FlowWorkMode.FULL_2L

    // v1.7.0 compile-time present-shader variants (keyed by PresentShaderKey.variantId) and the
    // ambient glow (Ambilight) 16x9 ping-pong chain.
    private val presentVariantPrograms = HashMap<String, Int>()
    private val presentFlowTexSizeLocs = HashMap<Int, Int>()
    private var progAmbientDownsample = 0
    private var progAmbientPresent = 0
    private var ambientFboA = 0
    private var ambientTexA = 0
    private var ambientFboB = 0
    private var ambientTexB = 0
    /** Which of the two 16x9 targets holds the newest EMA result. */
    private var ambientNewestIsA = false
    private var ambientHasFrame = false

    /** Ring-buffer precision selected for 10-bit/HDR vs SDR sources. */
    private enum class FrameBufferFormat { RGBA8, RGB10_A2, RGBA16F }

    /** True when ExoPlayer reported PQ (HDR10) / HLG transfer for the current video track. */
    @Volatile private var hdrSourceDetected = false
    @Volatile private var videoColorMetadata = VideoColorMetadata.empty()
    @Volatile private var hdrPassthroughActive = false
    private var frameFboFormat = FrameBufferFormat.RGBA8
    private var lastAmbientActive = false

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
    @Volatile private var lastCpuMaxFlowUv = CpuMotionEstimator.MAX_FLOW_UV

    // Experimental neural super-resolution resources (TFLite 2x model, see NeuralBackendManager).
    // All handles are 0 / null until the first NEURAL_SR frame, and reset with the GL context.
    private var progSrCopy = 0
    private var srInputFbo = 0
    private var srInputTex = 0
    private var srOutTex = 0
    private var srOutW = 0
    private var srOutH = 0
    private var srReadback: ByteBuffer? = null

    // Ping-pong indices & frame timing state
    private var currSlot = 0
    private var decodedFrameCount = 0L
    private var lastDecodedWallNs = 0L
    private var lastDecodedPtsNs = 0L
    private var smoothedSourceIntervalNs = 41_666_667f // default 24fps
    @Volatile private var nominalSourceFps = 0f
    private var sceneCutDetected = false

    // Output telemetry & pacing
    private var lastTelemetryEmitNs = 0L
    private val fpsSampler = FpsWindowSampler()
    private val sourceCadence = SourceCadenceEstimator()
    private var totalInterpolatedFrames = 0L
    private var smoothedFrameTimeMs = 16.6f
    private var smoothedFlowTimeMs = 1.6f

    fun updateConfig(config: SvpConfig) {
        configRef.set(config)
    }

    fun updateVideoSize(width: Int, height: Int) {
        if (width > 0 && height > 0) {
            videoWidth = width
            videoHeight = height
        }
    }

    /**
     * Declared frame rate of the video track. When known it anchors the source cadence, so a decoder
     * frame drop no longer makes the HUD report 20 fps on a 30 fps stream (and flip the target rate).
     */
    fun setNominalSourceFps(fps: Float) {
        nominalSourceFps = if (fps.isFinite() && fps in 1f..240f) fps else 0f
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
        // A new stream must not inherit the previous stream's cadence / FPS history
        sourceCadence.clear()
        fpsSampler.reset()
        lastTelemetryEmitNs = 0L
    }

    fun currentSourceFps(): Float {
        val measured = 1_000_000_000f / smoothedSourceIntervalNs
        val nominal = nominalSourceFps
        val fps = if (nominal > 1f) {
            // Follow the real cadence only when the measurement clearly disagrees with the container
            // (true variable-frame-rate or mislabelled content); otherwise the declared rate wins.
            if (measured.isFinite() && measured in nominal * 0.88f..nominal * 1.12f) nominal else measured
        } else {
            measured
        }
        return fps.coerceIn(12f, 120f)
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
        ensureAmbientResources()
        ensureFrameRingBuffers(videoWidth, videoHeight)
        evaluateGpuFlowHealth()
        drainGlErrors()
    }

    /**
     * Verifies the flow shader programs actually linked and surfaces the result in the capabilities
     * card. If any failed, [shouldUseGpuOpticalFlow] silently falls back to the CPU estimator, which
     * keeps video clean instead of showing a shredded warp from uninitialised flow textures.
     */
    private fun evaluateGpuFlowHealth() {
        val linked = isProgramLinked(progLumaPack) &&
            isProgramLinked(progBlockMatch) &&
            isProgramLinked(progBlockMatchRefine) &&
            isProgramLinked(progFlowMedian) &&
            isProgramLinked(progCutMean) &&
            isProgramLinked(progMcfiPresent)
        gpuFlowHealthy = linked
        if (!linked) {
            Log.e(TAG, "GPU optical-flow shaders failed to link; falling back to CPU optical flow")
        }
        val flowFormat = if (useFp16Flow) "RGBA16F" else "RGBA8"
        val suffix = if (linked) {
            " | GPU flow: OK (2-level block-match $flowFormat)"
        } else {
            " | GPU flow: SHADER LINK FAILED — using CPU fallback"
        }
        onCapabilitiesDetected(
            detectedCapabilities.copy(optimizationNote = detectedCapabilities.optimizationNote + suffix)
        )
    }

    private fun isProgramLinked(program: Int): Boolean {
        if (program == 0) return false
        val status = IntArray(1)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, status, 0)
        return status[0] != 0
    }

    private fun resetGlObjectHandles() {
        oesTexId = 0
        progOesToRgba = 0
        progLumaGrad = 0
        progFlowMedian = 0
        progLumaPack = 0
        progBlockMatch = 0
        progBlockMatchRefine = 0
        progMcfiPresent = 0
        presentFlowTexSizeLoc = -1
        presentVariantPrograms.clear()
        presentFlowTexSizeLocs.clear()
        progAmbientDownsample = 0
        progAmbientPresent = 0
        ambientFboA = 0
        ambientTexA = 0
        ambientFboB = 0
        ambientTexB = 0
        ambientNewestIsA = false
        ambientHasFrame = false
        frameFboW = 0
        frameFboH = 0
        frameFboFormat = FrameBufferFormat.RGBA8
        frameFbos.fill(0)
        frameTexs.fill(0)
        flowFusedFbo = 0
        flowFusedTex = 0
        flowMedianFbo = 0
        flowMedianTex = 0
        bmLumaFbo = 0
        bmLumaTex = 0
        coarseLumaFbo = 0
        coarseLumaTex = 0
        coarseFlowFbo = 0
        coarseFlowTex = 0
        coarseMedianFbo = 0
        coarseMedianTex = 0
        cutMeanFbo = 0
        cutMeanTex = 0
        progCutMean = 0
        cpuLumaFbo = 0
        cpuLumaTex = 0
        cpuFlowTex = 0
        cpuFlowTexW = 0
        cpuFlowTexH = 0
        progSrCopy = 0
        srInputFbo = 0
        srInputTex = 0
        srOutTex = 0
        srOutW = 0
        srOutH = 0
        srReadback = null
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
        val desiredFrameFormat = chooseFrameBufferFormat(videoColorMetadata)
        if (targetFboW != frameFboW || targetFboH != frameFboH || desiredFrameFormat != frameFboFormat) {
            ensureFrameRingBuffers(targetFboW, targetFboH, desiredFrameFormat)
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
            lastCpuMaxFlowUv = cpuResult.maxFlowUv
            if (!useGpuFlow) {
                sceneCutDetected = cpuResult.isSceneCut
            }
        }

        // 3. Compute sub-frame interpolation phase alpha in [0, 1]
        val sourceFps = currentSourceFps()
        val targetFps = cfg.targetFpsMode.resolveTargetFps(sourceFps, maxDisplayHz)
        // SEVERE thermal pressure drops to native passthrough until the device recovers.
        val interpolationEnabled = cfg.targetFpsMode != TargetFpsMode.OFF &&
            thermalTier.allowsInterpolation &&
            decodedFrameCount >= 2 &&
            targetFps > sourceFps * 1.05f

        val elapsedSinceFrameNs = if (lastDecodedWallNs > 0L) (drawStartNs - lastDecodedWallNs) else 0L
        val rawAlpha = if (!isPlaybackPlaying || decodedFrameCount < 2) {
            1.0f
        } else {
            val pairInterval = if (cfg.smartAnimeCadenceEnabled) {
                effectivePairIntervalNs
            } else {
                smoothedSourceIntervalNs
            }.coerceAtLeast(8_000_000f)
            val ratio = elapsedSinceFrameNs.toFloat() / pairInterval
            if (ratio > 1.45f) 1.0f else ratio.coerceIn(0f, 1f)
        }
        val effectiveAlpha = if (!interpolationEnabled) 1.0f else rawAlpha

        // v1.7.0: thermally shed the expensive post effects before they ever reach the shader.
        val effectiveEnhance = ThermalPostFx.shed(cfg.videoEnhance, thermalTier)
        val hdrSource = hdrSourceDetected && effectiveEnhance.hdrToneMapEnabled
        // Experimental neural super-resolution: when the TFLite 2x model is loaded, both ring
        // slots are replaced by its super-resolved frame (the present pass samples it with the
        // same UVs; flow is resolution-independent). Falls back to the raw frame on any failure.
        val srTex = if (effectiveEnhance.upscalerMode == UpscalerMode.NEURAL_SR &&
            decodedFrameCount > 0L &&
            thermalTier.allowsPostEffects
        ) {
            renderNeuralSrFrame(frameTexs[currSlot])
        } else {
            0
        }
        val videoAspect = rawW.toFloat() / rawH.toFloat()
        val viewAspect = viewportWidth.toFloat() / viewportHeight.coerceAtLeast(1).toFloat()
        val ambientActive = AmbientGlow.shouldRender(
            enabled = effectiveEnhance.ambientGlowEnabled,
            scaleMode = scaleMode,
            videoAspect = videoAspect,
            viewAspect = viewAspect
        )
        if (ambientActive != lastAmbientActive) {
            lastAmbientActive = ambientActive
            Log.d(
                TAG,
                "ambient=$ambientActive glow=${effectiveEnhance.ambientGlowEnabled} " +
                    "mode=$scaleMode video=$videoAspect view=$viewAspect tier=$thermalTier"
            )
        }

        // 4. Present final Motion-Compensated Frame to Screen
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        GLES20.glViewport(0, 0, viewportWidth, viewportHeight)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

        if (decodedFrameCount > 0L && ambientActive) {
            // 16x9 EMA downsample of the newest frame, drawn fullscreen behind the video quad. The
            // video quad then covers the centre; only the letterbox bars show the glow.
            drawAmbientGlow(
                frameTex = frameTexs[currSlot],
                intensity = effectiveEnhance.ambientGlowIntensity
            )
        }

        if (decodedFrameCount > 0L) {
            val prevSlot = 1 - currSlot
            val activeIsGpu = useGpuFlow || cpuFlowTex == 0
            val activeFlowTex: Int
            val activeFlowTexW: Int
            val activeFlowTexH: Int
            when {
                !activeIsGpu -> {
                    activeFlowTex = cpuFlowTex
                    // The CPU backend's flow grid dimensions (exact size of the uploaded texture).
                    activeFlowTexW = cpuFlowTexW.coerceAtLeast(1)
                    activeFlowTexH = cpuFlowTexH.coerceAtLeast(1)
                }
                // Coarse-only (thermal MODERATE) presents the coarse median directly: the flow is
                // stored in UV, so the present pass samples it with the same decode math.
                gpuFlowCoarseOnly -> {
                    activeFlowTex = coarseMedianTex
                    activeFlowTexW = BM_COARSE_W
                    activeFlowTexH = BM_COARSE_H
                }
                else -> {
                    activeFlowTex = flowMedianTex
                    activeFlowTexW = BM_W
                    activeFlowTexH = BM_H
                }
            }
            drawMcfiPresentPass(
                prevTex = if (srTex != 0) srTex else frameTexs[prevSlot],
                currTex = if (srTex != 0) srTex else frameTexs[currSlot],
                flowTex = activeFlowTex,
                flowTexWidth = activeFlowTexW,
                flowTexHeight = activeFlowTexH,
                alpha = effectiveAlpha,
                interpolationEnabled = interpolationEnabled,
                sceneCut = sceneCutDetected,
                activeIsGpu = activeIsGpu,
                cfg = cfg,
                enhance = effectiveEnhance,
                hdrSource = hdrSource
            )
            if (interpolationEnabled && isPlaybackPlaying && rawAlpha in 0.05f..0.95f) {
                totalInterpolatedFrames++
            }
        }

        // 5. Update telemetry metrics
        val drawEndNs = System.nanoTime()
        val frameCostMs = (drawEndNs - drawStartNs) / 1_000_000f
        smoothedFrameTimeMs = smoothedFrameTimeMs * 0.92f + frameCostMs * 0.08f

        // Fixed 500 ms buckets with pause/buffer filtering: the old code flushed on the first frame
        // after 300 ms (so every bucket length differed by one frame period) and also emitted
        // near-zero samples for paused/buffering windows, which is what made the graph look jumpy.
        val flushedSample = fpsSampler.onFrameRendered(drawEndNs, isPlaying = isPlaybackPlaying)

        if (lastTelemetryEmitNs == 0L) {
            lastTelemetryEmitNs = drawEndNs
        } else if (flushedSample != null) {
            lastTelemetryEmitNs = drawEndNs
            val measuredOutFps = flushedSample.coerceIn(0f, maxDisplayHz * 1.1f)

            val backendLabel = if (useGpuFlow) {
                val vendor = if (detectedCapabilities.isAdreno) "ADRENO" else "GPU"
                val storage = if (useFp16Flow) "FP16" else "8B"
                when {
                    !thermalTier.allowsInterpolation -> "$vendor • THERMAL NATIVE"
                    lastFlowWorkMode == FlowWorkMode.SKIP_STATIC -> "$vendor • STATIC $storage"
                    gpuFlowCoarseOnly -> "$vendor • BM1L $storage"
                    else -> "$vendor • BM2L $storage"
                }
            } else {
                if (cfg.computeBackend == ComputeBackend.NEURAL_NNAPI && NeuralBackendManager.isNeuralFlowReady) {
                    val neural = NeuralBackendManager.flowBackend
                    "NEURAL • ${if (neural?.usesNnApi == true) "NNAPI" else "TFLITE"}"
                } else {
                    "CPU • ${cfg.cpuThreads}T"
                }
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
                    fpsHistory = fpsSampler.history()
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
            // Modal cadence with hysteresis instead of an EMA: dropped decoder frames no longer make
            // a 30 fps stream report 20/25 fps (which dragged target FPS and interpolation gating).
            if (sampleDelta in SourceCadenceEstimator.MIN_INTERVAL_NS..SourceCadenceEstimator.MAX_INTERVAL_NS) {
                val cadenceNs = sourceCadence.add(sampleDelta)
                if (cadenceNs > 0L) smoothedSourceIntervalNs = cadenceNs.toFloat()
            } else if (sampleDelta > 250_000_000L) {
                isLargeJump = true
            }
        }
        lastDecodedWallNs = wallNs
        lastDecodedPtsNs = ptsNs

        val oldCurrSlot = currSlot
        val incomingSlot = 1 - currSlot

        // Pass 1: Capture OES SurfaceTexture into full-res incomingSlot FBO
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, frameFbos[incomingSlot])
        GLES20.glViewport(0, 0, frameFboW, frameFboH)
        drawExternalToRgbaPass()

        if (decodedFrameCount == 0L) {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, frameFbos[oldCurrSlot])
            GLES20.glViewport(0, 0, frameFboW, frameFboH)
            drawExternalToRgbaPass()
            animeCadenceTracker.reset()
        }

        decodedFrameCount++

        if (decodedFrameCount >= 2L && isPlaybackPlaying) {
            if (useGpuFlow) {
                // Zero-stall read of the *previous* frame's completed 1x1 cut probe (mean |prev-curr|).
                if (decodedFrameCount > 2L && cutMeanFbo != 0) {
                    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, cutMeanFbo)
                    cutMeanReadbackBuffer.rewind()
                    GLES20.glReadPixels(0, 0, 1, 1, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, cutMeanReadbackBuffer)
                    lastCutMeanDiff = (cutMeanReadbackBuffer.get(0).toInt() and 0xFF) / 255f
                }

                // Always pack luma and update the 1x1 cut probe from the real incoming frame vs oldCurrSlot.
                if (thermalTier.allowsInterpolation) {
                    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, bmLumaFbo)
                    GLES20.glViewport(0, 0, BM_W, BM_H)
                    drawLumaPackPass(frameTexs[oldCurrSlot], frameTexs[incomingSlot])

                    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, cutMeanFbo)
                    GLES20.glViewport(0, 0, 1, 1)
                    drawCutMeanPass(bmLumaTex)
                }

                val isAnimeMode = cfg.smartAnimeCadenceEnabled || cfg.svpProfile == com.example.data.SvpProfile.ANIME
                var skipDuplicateSwap = false
                if (isAnimeMode && !isLargeJump) {
                    val decision = animeCadenceTracker.onFrame(
                        ptsNs = if (ptsNs > 0L) ptsNs else wallNs,
                        baseIntervalNs = smoothedSourceIntervalNs.toLong(),
                        meanLumaDiff = lastCutMeanDiff
                    )
                    effectivePairIntervalNs = decision.effectiveIntervalNs.toFloat()
                    skipDuplicateSwap = decision.isDuplicate
                } else {
                    effectivePairIntervalNs = smoothedSourceIntervalNs
                    if (isLargeJump) animeCadenceTracker.reset()
                }

                if (!skipDuplicateSwap) {
                    currSlot = incomingSlot
                    val workMode = FlowWorkGate.decide(
                        sourceFps = currentSourceFps(),
                        thermalTier = thermalTier,
                        meanLumaDiff = if (isLargeJump) 1f else lastCutMeanDiff
                    )
                    lastFlowWorkMode = workMode
                    gpuFlowCoarseOnly = workMode == FlowWorkMode.COARSE_ONLY_1L

                    if (thermalTier.allowsInterpolation && workMode.runsAnyFlow) {
                        // Coarse packed luma: rendering LUMA_PACK at 80x45 is a bilinear downsample.
                        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, coarseLumaFbo)
                        GLES20.glViewport(0, 0, BM_COARSE_W, BM_COARSE_H)
                        drawLumaPackPass(frameTexs[oldCurrSlot], frameTexs[incomingSlot])

                        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, coarseFlowFbo)
                        GLES20.glViewport(0, 0, BM_COARSE_W, BM_COARSE_H)
                        drawBlockMatchPass(coarseLumaTex, useFp16Flow, coarse = true)

                        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, coarseMedianFbo)
                        GLES20.glViewport(0, 0, BM_COARSE_W, BM_COARSE_H)
                        drawFlowMedianPass(coarseFlowTex, BM_COARSE_W, BM_COARSE_H)

                        if (workMode.runsFineLevel) {
                            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, flowFusedFbo)
                            GLES20.glViewport(0, 0, BM_W, BM_H)
                            drawBlockMatchRefinePass(bmLumaTex, coarseMedianTex)

                            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, flowMedianFbo)
                            GLES20.glViewport(0, 0, BM_W, BM_H)
                            drawFlowMedianPass(flowFusedTex, BM_W, BM_H)
                        }
                    }
                }

                sceneCutDetected = isLargeJump
                val flowCostMs = (System.nanoTime() - flowStartNs) / 1_000_000f
                // Slower EMA: the flow pass only runs on decoded frames (24/s), so 0.15 made the
                // FLOW stat chase per-frame DVFS/thermal variance.
                smoothedFlowTimeMs = smoothedFlowTimeMs * 0.94f + flowCostMs * 0.06f
            } else {
                currSlot = incomingSlot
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
                    // Neural (TFLite NNAPI) flow when selected and a compatible model is loaded;
                    // otherwise the proven multi-core diamond-search block matcher.
                    val neuralFlow = if (cfg.computeBackend == ComputeBackend.NEURAL_NNAPI) {
                        NeuralBackendManager.flowBackend
                    } else {
                        null
                    }
                    scope.launch {
                        try {
                            val result = if (neuralFlow != null) {
                                neuralFlow.estimateFlow(
                                    prevLuma = snapshotPrev,
                                    currLuma = snapshotCurr,
                                    width = CPU_LUMA_W,
                                    height = CPU_LUMA_H,
                                    grid = cfg.vectorGrid,
                                    sceneCutThreshold = cfg.sceneChangeThreshold
                                )
                            } else {
                                cpuEstimator.estimateFlow(
                                    prevLuma = snapshotPrev,
                                    currLuma = snapshotCurr,
                                    width = CPU_LUMA_W,
                                    height = CPU_LUMA_H,
                                    grid = cfg.vectorGrid,
                                    sceneCutThreshold = cfg.sceneChangeThreshold,
                                    threadCount = cfg.cpuThreads
                                )
                            }
                            pendingCpuFlow.set(result)
                        } finally {
                            cpuJobBusy.set(false)
                        }
                    }
                }
            }
        }
    }

    private fun shouldUseGpuOpticalFlow(cfg: SvpConfig): Boolean {
        return when (cfg.computeBackend) {
            ComputeBackend.GPU_GLES3_ADRENO -> gpuFlowHealthy
            // NEURAL_NNAPI reuses the async CPU-style flow upload path (128x72 luma -> model ->
            // RGBA8 field), so it never runs the GLES block matcher either.
            ComputeBackend.CPU_MULTICORE, ComputeBackend.NEURAL_NNAPI -> false
            ComputeBackend.AUTO_HYBRID -> gpuFlowHealthy && !detectedCapabilities.isSoftwareRenderer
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
        // RGBA16F flow removes the 8-bit quantization of the motion vectors (and the +/-1 clamp
        // around a 0.5 bias), but only where the driver can actually render to a half-float FBO.
        // probeFp16ColorBufferSupport() already checks the extension *and* does a real render +
        // readback, so unsupported / emulator drivers keep the RGBA8 fallback.
        useFp16Flow = fp16Supported && !isSoftware
        val cpuCores = Runtime.getRuntime().availableProcessors()

        val recommended = if (isSoftware) ComputeBackend.CPU_MULTICORE else ComputeBackend.GPU_GLES3_ADRENO
        val fp16Tag = if (useFp16Flow) "RGBA16F FP16" else "RGBA8"
        val note = when {
            isAdreno -> "${adrenoModel ?: "Qualcomm Adreno"} detected — 2-level coarse-to-fine block matching (80x45 → 160x90, ±16 px, $fp16Tag flow) active for silky 60–${maxDisplayHz.toInt()} FPS."
            isMali -> "ARM Mali GPU detected — 2-level coarse-to-fine block matching (80x45 → 160x90, ±16 px, $fp16Tag flow) & median/divergence occlusion fill active."
            isSoftware -> "Virtual/Software GPU detected — Auto mode uses $cpuCores-core CPU Diamond-Search block matching for best responsiveness."
            else -> "Hardware GPU detected ($renderer) — 2-level coarse-to-fine block matching (80x45 → 160x90, ±16 px, $fp16Tag flow) active with $cpuCores-core CPU fallback."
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

    private fun drawLumaPackPass(prevTex: Int, currTex: Int) {
        GLES20.glUseProgram(progLumaPack)
        bindQuad(progLumaPack)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, prevTex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(progLumaPack, "uPrevFrame"), 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, currTex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(progLumaPack, "uCurrFrame"), 1)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    /**
     * Wide diamond-search block match. [coarse] selects the 80x45 grid: the texel size halves and the
     * radius scales with it, so both levels cover exactly the same optical range in UV.
     */
    private fun drawBlockMatchPass(lumaTex: Int, fp16: Boolean, coarse: Boolean = false) {
        GLES20.glUseProgram(progBlockMatch)
        bindQuad(progBlockMatch)
        val gridW = if (coarse) BM_COARSE_W else BM_W
        val gridH = if (coarse) BM_COARSE_H else BM_H
        val radius = if (coarse) GPU_COARSE_RADIUS else BM_RADIUS
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, lumaTex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(progBlockMatch, "uLuma"), 0)
        GLES20.glUniform2f(GLES20.glGetUniformLocation(progBlockMatch, "uTexel"), 1f / gridW, 1f / gridH)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(progBlockMatch, "uRadius"), radius)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(progBlockMatch, "uStaticBias"), BM_STATIC_BIAS)
        GLES20.glUniform2f(
            GLES20.glGetUniformLocation(progBlockMatch, "uMaxFlowUv"),
            GPU_MAX_FLOW_U,
            GPU_MAX_FLOW_V
        )
        // Encoder must write the same bias/scale the median pass and present pass decode with.
        GLES20.glUniform1f(GLES20.glGetUniformLocation(progBlockMatch, "uFlowBias"), if (fp16) 0f else 0.5f)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(progBlockMatch, "uFlowScale"), if (fp16) 1f else 0.5f)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    /** Renders the 1x1 frame-level cut probe from the packed (prev,curr) luma texture. */
    private fun drawCutMeanPass(lumaTex: Int) {
        if (progCutMean == 0) return
        GLES20.glUseProgram(progCutMean)
        bindQuad(progCutMean)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, lumaTex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(progCutMean, "uLuma"), 0)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    /** Fine-level refinement: tight local search seeded by the coarse median. */
    private fun drawBlockMatchRefinePass(lumaTex: Int, coarseFlowTex: Int) {
        if (progBlockMatchRefine == 0) return
        GLES20.glUseProgram(progBlockMatchRefine)
        bindQuad(progBlockMatchRefine)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, lumaTex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(progBlockMatchRefine, "uLuma"), 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, coarseFlowTex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(progBlockMatchRefine, "uCoarseFlow"), 1)
        GLES20.glUniform2f(
            GLES20.glGetUniformLocation(progBlockMatchRefine, "uTexel"),
            1f / BM_W,
            1f / BM_H
        )
        GLES20.glUniform1f(
            GLES20.glGetUniformLocation(progBlockMatchRefine, "uRadius"),
            fineRefineRadiusPx()
        )
        GLES20.glUniform1f(
            GLES20.glGetUniformLocation(progBlockMatchRefine, "uStaticBias"),
            BM_STATIC_BIAS
        )
        GLES20.glUniform2f(
            GLES20.glGetUniformLocation(progBlockMatchRefine, "uMaxFlowUv"),
            GPU_MAX_FLOW_U,
            GPU_MAX_FLOW_V
        )
        GLES20.glUniform1f(GLES20.glGetUniformLocation(progBlockMatchRefine, "uFlowBias"), if (useFp16Flow) 0f else 0.5f)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(progBlockMatchRefine, "uFlowScale"), if (useFp16Flow) 1f else 0.5f)
        // Coarse and fine levels share one storage format, so the coarse decode uses the same pair.
        GLES20.glUniform1f(GLES20.glGetUniformLocation(progBlockMatchRefine, "uCoarseBias"), if (useFp16Flow) 0f else 0.5f)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(progBlockMatchRefine, "uCoarseScale"), if (useFp16Flow) 1f else 0.5f)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun drawFlowMedianPass(sourceTex: Int, srcW: Int, srcH: Int) {
        GLES20.glUseProgram(progFlowMedian)
        bindQuad(progFlowMedian)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, sourceTex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(progFlowMedian, "uFlowTex"), 0)
        GLES20.glUniform2f(
            GLES20.glGetUniformLocation(progFlowMedian, "uTexelSize"),
            1f / srcW,
            1f / srcH
        )
        GLES20.glUniform1f(GLES20.glGetUniformLocation(progFlowMedian, "uFlowBias"), if (useFp16Flow) 0f else 0.5f)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(progFlowMedian, "uFlowScale"), if (useFp16Flow) 1f else 0.5f)
        GLES20.glUniform2f(
            GLES20.glGetUniformLocation(progFlowMedian, "uMaxFlowUv"),
            GPU_MAX_FLOW_U,
            GPU_MAX_FLOW_V
        )
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun drawMcfiPresentPass(
        prevTex: Int,
        currTex: Int,
        flowTex: Int,
        flowTexWidth: Int,
        flowTexHeight: Int,
        alpha: Float,
        interpolationEnabled: Boolean,
        sceneCut: Boolean,
        activeIsGpu: Boolean,
        cfg: SvpConfig,
        enhance: VideoEnhanceConfig,
        hdrSource: Boolean
    ) {
        // Pick the compiled #define variant for this frame's active effects; a variant that failed
        // to link already fell back to the base program.
        val variantKey = PresentShaderKey.forConfig(enhance, hdrSource)
        val program = presentProgramFor(variantKey)
        GLES20.glUseProgram(program)
        bindQuad(program)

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
        GLES20.glUniform2f(GLES20.glGetUniformLocation(program, "uAspectScale"), scaleX, scaleY)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uManualZoom"), zoom)
        GLES20.glUniform2f(GLES20.glGetUniformLocation(program, "uPanOffset"), clampedPanX, clampedPanY)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, prevTex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "uPrevTex"), 0)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, currTex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "uCurrTex"), 1)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, flowTex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "uFlowTex"), 2)
        // Exact flow texture dimensions for the weighted 4-tap motion fetch (location cached per
        // program handle, because each compiled variant has its own uniform table).
        val flowTexSizeLoc = presentFlowTexSizeLocs.getOrPut(program) {
            GLES20.glGetUniformLocation(program, "uFlowTexSize")
        }
        GLES20.glUniform2f(
            flowTexSizeLoc,
            flowTexWidth.coerceAtLeast(1).toFloat(),
            flowTexHeight.coerceAtLeast(1).toFloat()
        )

        GLES20.glActiveTexture(GLES20.GL_TEXTURE3)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, cutMeanTex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "uCutTex"), 3)
        // CPU flow leaves the probe stale, so use an unreachable threshold there (mean |diff| <= 1).
        val cutThreshold = if (activeIsGpu) {
            (BASE_CUT_MEAN_THRESHOLD * (cfg.sceneChangeThreshold / DEFAULT_SCENE_CUT_THRESHOLD))
                .coerceIn(0.04f, 0.45f)
        } else {
            2.0f
        }
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uCutThreshold"), cutThreshold)

        // The CPU estimator encodes both axes with one scalar, so broadcast it; the GPU path uses
        // its true per-axis range.
        val maxFlowU = if (activeIsGpu) GPU_MAX_FLOW_U else lastCpuMaxFlowUv
        val maxFlowV = if (activeIsGpu) GPU_MAX_FLOW_V else lastCpuMaxFlowUv
        val flowBias = if (activeIsGpu && useFp16Flow) 0.0f else 0.5f
        val flowScale = if (activeIsGpu && useFp16Flow) 1.0f else 0.5f

        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uAlpha"), alpha)
        GLES20.glUniform2f(GLES20.glGetUniformLocation(program, "uMaxFlowUv"), maxFlowU, maxFlowV)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uFlowBias"), flowBias)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uFlowScale"), flowScale)
        // Both the GPU block-match and the CPU estimator now produce a single forward flow whose .a
        // channel carries a divergence/occlusion measure, so the present pass uses the proven
        // CPU-style occlusion branch for both.
        GLES20.glUniform1f(
            GLES20.glGetUniformLocation(program, "uIsBidirGpuFlow"),
            0f
        )
        GLES20.glUniform1f(
            GLES20.glGetUniformLocation(program, "uArtifactMaskStrength"),
            cfg.artifactMasking.strength
        )
        GLES20.glUniform1f(
            GLES20.glGetUniformLocation(program, "uBlendCurve"),
            cfg.motionSmoothness.coerceIn(0f, 1f)
        )
        GLES20.glUniform1f(
            GLES20.glGetUniformLocation(program, "uShutterBlur"),
            if (cfg.filmShutterBlend) (0.42f * cfg.motionSmoothness.coerceIn(0.35f, 1f)) else 0.0f
        )
        GLES20.glUniform1f(
            GLES20.glGetUniformLocation(program, "uInterpolationEnabled"),
            if (interpolationEnabled) 1f else 0f
        )
        GLES20.glUniform1f(
            GLES20.glGetUniformLocation(program, "uSceneCut"),
            if (sceneCut) 1f else 0f
        )
        GLES20.glUniform1f(
            GLES20.glGetUniformLocation(program, "uSplitCompare"),
            if (cfg.splitScreenCompare) 1f else 0f
        )
        GLES20.glUniform1f(
            GLES20.glGetUniformLocation(program, "uSplitPos"),
            cfg.splitDividerRatio.coerceIn(0.1f, 0.9f)
        )
        GLES20.glUniform1f(
            GLES20.glGetUniformLocation(program, "uShowVectors"),
            if (cfg.showMotionVectors) 1f else 0f
        )
        val gridCount = when (cfg.vectorGrid) {
            MotionVectorGrid.FINE_8PX -> 30f
            MotionVectorGrid.BALANCED_12PX -> 22f
            MotionVectorGrid.COARSE_16PX -> 16f
        }
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uVectorGridCount"), gridCount)

        val pt = cfg.pictureTuning
        GLES20.glUniform1f(
            GLES20.glGetUniformLocation(program, "uPictureContrast"),
            pt.contrast.coerceIn(0.6f, 1.5f)
        )
        GLES20.glUniform1f(
            GLES20.glGetUniformLocation(program, "uPictureSaturation"),
            pt.saturation.coerceIn(0.0f, 1.8f)
        )
        GLES20.glUniform1f(
            GLES20.glGetUniformLocation(program, "uPictureWarmth"),
            pt.warmth.coerceIn(-1.0f, 1.0f)
        )
        GLES20.glUniform1f(
            GLES20.glGetUniformLocation(program, "uPictureSharpness"),
            pt.sharpness.coerceIn(0.0f, 1.0f)
        )
        GLES20.glUniform2f(
            GLES20.glGetUniformLocation(program, "uVideoTexelSize"),
            1f / max(1, frameFboW),
            1f / max(1, frameFboH)
        )

        GLES20.glUniform1f(
            GLES20.glGetUniformLocation(program, "uEnhanceStrength"),
            enhance.upscalerStrength.coerceIn(0f, 1f)
        )
        val colorMeta = videoColorMetadata
        GLES20.glUniform1i(
            GLES20.glGetUniformLocation(program, "uColorTransfer"),
            HdrColorMath.shaderTransferId(colorMeta.colorTransfer)
        )
        GLES20.glUniform1i(
            GLES20.glGetUniformLocation(program, "uColorSpace"),
            HdrColorMath.shaderColorSpaceId(colorMeta.colorSpace)
        )
        GLES20.glUniform1f(
            GLES20.glGetUniformLocation(program, "uHdrPassthrough"),
            if (hdrPassthroughActive) 1f else 0f
        )

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    /**
     * Ambient glow: downsamples the newest decoded frame into a 16x9 RGBA target with a temporal
     * EMA (0.85 * prev + 0.15 * curr), then stretches that glow across the viewport with a soft
     * vignette. Two tiny FBOs ping-pong; the whole thing is two fullscreen quads at 16x9 and one
     * full-viewport quad, which costs well under 0.15 ms and is skipped entirely when the video
     * already fills the screen.
     */
    private fun drawAmbientGlow(frameTex: Int, intensity: Float) {
        if (progAmbientDownsample == 0 || progAmbientPresent == 0) return
        if (ambientFboA == 0 || ambientFboB == 0) ensureAmbientResources()
        if (ambientFboA == 0 || ambientFboB == 0) return

        val writeFbo = if (ambientNewestIsA) ambientFboB else ambientFboA
        val writeTex = if (ambientNewestIsA) ambientTexB else ambientTexA
        val readTex = if (ambientNewestIsA) ambientTexA else ambientTexB

        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, writeFbo)
        GLES20.glViewport(0, 0, AmbientGlow.DOWNSAMPLE_W, AmbientGlow.DOWNSAMPLE_H)
        GLES20.glUseProgram(progAmbientDownsample)
        bindQuad(progAmbientDownsample)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, frameTex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(progAmbientDownsample, "uFrameTex"), 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, readTex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(progAmbientDownsample, "uPrevGlowTex"), 1)
        // First frame after a start/reset snaps to the picture instead of fading in from black.
        GLES20.glUniform1f(
            GLES20.glGetUniformLocation(progAmbientDownsample, "uEmaCurrent"),
            if (ambientHasFrame) AmbientGlow.EMA_CURRENT_WEIGHT else 1.0f
        )
        GLES20.glUniform2f(
            GLES20.glGetUniformLocation(progAmbientDownsample, "uFrameTexel"),
            1f / max(1, frameFboW),
            1f / max(1, frameFboH)
        )
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        ambientNewestIsA = !ambientNewestIsA
        ambientHasFrame = true

        // Draw the glow backdrop into the default framebuffer, underneath the video quad.
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        GLES20.glViewport(0, 0, viewportWidth, viewportHeight)
        GLES20.glUseProgram(progAmbientPresent)
        bindQuad(progAmbientPresent)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, writeTex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(progAmbientPresent, "uGlowTex"), 0)
        GLES20.glUniform1f(
            GLES20.glGetUniformLocation(progAmbientPresent, "uGlowIntensity"),
            intensity.coerceIn(0f, 1f)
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
        // Coarse-to-fine flow field: fine level at BM_W x BM_H, coarse level at half resolution.
        // RGBA16F when the driver allows it (higher vector precision, no 0.5 bias), otherwise the
        // byte-exact RGBA8 layout.
        val fused = createVerifiedFlowFbo()
        flowFusedFbo = fused.first
        flowFusedTex = fused.second

        val median = createVerifiedFlowFbo()
        flowMedianFbo = median.first
        flowMedianTex = median.second

        val luma = createFboWithTexture(BM_W, BM_H, fp16 = false)
        bmLumaFbo = luma.first
        bmLumaTex = luma.second

        val coarse = createCoarseFlowFbo()
        coarseFlowFbo = coarse.first
        coarseFlowTex = coarse.second

        val coarseMedian = createCoarseFlowFbo()
        coarseMedianFbo = coarseMedian.first
        coarseMedianTex = coarseMedian.second

        val coarseLuma = createFboWithTexture(BM_COARSE_W, BM_COARSE_H, fp16 = false)
        coarseLumaFbo = coarseLuma.first
        coarseLumaTex = coarseLuma.second

        val cut = createFboWithTexture(1, 1, fp16 = false)
        cutMeanFbo = cut.first
        cutMeanTex = cut.second

        val cpuPair = createFboWithTexture(CPU_LUMA_W, CPU_LUMA_H, fp16 = false)
        cpuLumaFbo = cpuPair.first
        cpuLumaTex = cpuPair.second
    }

    /**
     * Creates a BM_W x BM_H flow target and verifies it is actually renderable. If the FP16 FBO
     * comes back incomplete (some emulators advertise the extension but cannot attach RGBA16F),
     * fall back to RGBA8 for the whole flow chain and report that through [useFp16Flow].
     */
    private fun createVerifiedFlowFbo(): Pair<Int, Int> {
        val wantFp16 = useFp16Flow
        val created = createFboWithTexture(BM_W, BM_H, fp16 = wantFp16)
        if (!wantFp16) return created

        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, created.first)
        val status = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        if (status == GLES20.GL_FRAMEBUFFER_COMPLETE) return created

        Log.w(TAG, "RGBA16F flow FBO incomplete (0x${Integer.toHexString(status)}); using RGBA8")
        GLES20.glDeleteFramebuffers(1, intArrayOf(created.first), 0)
        GLES20.glDeleteTextures(1, intArrayOf(created.second), 0)
        useFp16Flow = false
        return createFboWithTexture(BM_W, BM_H, fp16 = false)
    }

    /**
     * Coarse-level flow target. It must use the same storage format as the fine level so the refine
     * pass can decode it with one bias/scale pair, and so a thermal downgrade to coarse-only still
     * feeds the present pass a decodable texture.
     */
    private fun createCoarseFlowFbo(): Pair<Int, Int> {
        val created = createFboWithTexture(BM_COARSE_W, BM_COARSE_H, fp16 = useFp16Flow)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, created.first)
        val status = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        if (status == GLES20.GL_FRAMEBUFFER_COMPLETE) return created

        Log.w(TAG, "Coarse flow FBO incomplete (0x${Integer.toHexString(status)}); using RGBA8")
        GLES20.glDeleteFramebuffers(1, intArrayOf(created.first), 0)
        GLES20.glDeleteTextures(1, intArrayOf(created.second), 0)
        useFp16Flow = false
        return createFboWithTexture(BM_COARSE_W, BM_COARSE_H, fp16 = false)
    }

    /**
     * Thermal / pause policy hook. Must be called on the GL thread or before the next frame; the
     * value is read once per decoded frame while building the flow chain.
     */
    fun setThermalTier(tier: ThermalThrottleTier) {
        thermalTier = tier
    }

    /** Set from the player's input-format callback when the track is PQ (HDR10) or HLG. */
    fun setHdrSource(isHdr: Boolean) {
        hdrSourceDetected = isHdr
    }

    /** Updates full 10-bit/HDR color metadata so frame ring buffers and shader EOTF match the stream. */
    fun setVideoColorMetadata(metadata: VideoColorMetadata, passthroughActive: Boolean) {
        videoColorMetadata = metadata
        hdrSourceDetected = metadata.isHdr
        hdrPassthroughActive = passthroughActive
    }

    private fun chooseFrameBufferFormat(metadata: VideoColorMetadata): FrameBufferFormat {
        val wantHighBitDepth = metadata.is10Bit || metadata.isHdr
        if (!wantHighBitDepth) return FrameBufferFormat.RGBA8
        if (detectedCapabilities.isSoftwareRenderer || !detectedCapabilities.supportsGles3) {
            return FrameBufferFormat.RGBA8
        }
        if (useFp16Flow) return FrameBufferFormat.RGBA16F
        return FrameBufferFormat.RGB10_A2
    }

    private fun ensureFrameRingBuffers(
        w: Int,
        h: Int,
        format: FrameBufferFormat = frameFboFormat
    ) {
        if (frameFbos[0] != 0) {
            GLES20.glDeleteFramebuffers(2, frameFbos, 0)
            GLES20.glDeleteTextures(2, frameTexs, 0)
        }
        frameFboW = w
        frameFboH = h
        var actualFormat = format
        for (i in 0..1) {
            val pair = createFrameFboVerified(w, h, actualFormat)
            frameFbos[i] = pair.first.first
            frameTexs[i] = pair.first.second
            actualFormat = pair.second
        }
        frameFboFormat = actualFormat
        if (actualFormat != FrameBufferFormat.RGBA8) {
            Log.d(TAG, "Frame ring buffer allocated as $actualFormat (${w}x${h})")
        }
    }

    private fun createFrameFboVerified(
        w: Int,
        h: Int,
        requested: FrameBufferFormat
    ): Pair<Pair<Int, Int>, FrameBufferFormat> {
        if (requested == FrameBufferFormat.RGBA8) {
            return createFboWithTexture(w, h, fp16 = false) to FrameBufferFormat.RGBA8
        }
        val created = when (requested) {
            FrameBufferFormat.RGBA16F -> createFboWithTexture(w, h, fp16 = true)
            FrameBufferFormat.RGB10_A2 -> createRgb10A2Fbo(w, h)
            FrameBufferFormat.RGBA8 -> createFboWithTexture(w, h, fp16 = false)
        }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, created.first)
        val status = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        if (status == GLES20.GL_FRAMEBUFFER_COMPLETE) {
            return created to requested
        }
        Log.w(TAG, "$requested frame FBO incomplete (0x${Integer.toHexString(status)}); falling back")
        GLES20.glDeleteFramebuffers(1, intArrayOf(created.first), 0)
        GLES20.glDeleteTextures(1, intArrayOf(created.second), 0)
        return if (requested == FrameBufferFormat.RGBA16F) {
            createFrameFboVerified(w, h, FrameBufferFormat.RGB10_A2)
        } else {
            createFboWithTexture(w, h, fp16 = false) to FrameBufferFormat.RGBA8
        }
    }

    private fun createRgb10A2Fbo(w: Int, h: Int): Pair<Int, Int> {
        val texIds = IntArray(1)
        val fboIds = IntArray(1)
        GLES20.glGenTextures(1, texIds, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texIds[0])
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES30.glTexImage2D(
            GLES20.GL_TEXTURE_2D, 0, GLES30.GL_RGB10_A2,
            w, h, 0, GLES20.GL_RGBA, GLES30.GL_UNSIGNED_INT_2_10_10_10_REV, null
        )
        GLES20.glGenFramebuffers(1, fboIds, 0)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboIds[0])
        GLES20.glFramebufferTexture2D(
            GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0,
            GLES20.GL_TEXTURE_2D, texIds[0], 0
        )
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        return fboIds[0] to texIds[0]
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
        progFlowMedian = linkProgram(OpticalFlowShaders.SIMPLE_QUAD_VS, OpticalFlowShaders.FLOW_MEDIAN_FS)
        progLumaPack = linkProgram(OpticalFlowShaders.SIMPLE_QUAD_VS, OpticalFlowShaders.LUMA_PACK_FS)
        progBlockMatch = linkProgram(OpticalFlowShaders.SIMPLE_QUAD_VS, OpticalFlowShaders.BLOCK_MATCH_FS)
        progBlockMatchRefine = linkProgram(
            OpticalFlowShaders.SIMPLE_QUAD_VS,
            OpticalFlowShaders.BLOCK_MATCH_REFINE_FS
        )
        progCutMean = linkProgram(OpticalFlowShaders.SIMPLE_QUAD_VS, OpticalFlowShaders.CUT_MEAN_FS)
        // The base program is the all-off variant: it must go through the same #define preamble as
        // every other variant, or the `#if ENABLE_*` blocks would see undefined identifiers.
        progMcfiPresent = linkProgram(
            OpticalFlowShaders.PRESENT_ASPECT_VS,
            PresentShaderSource.fragmentSource(PresentShaderKey.BASE)
        )
        progAmbientDownsample = linkProgram(OpticalFlowShaders.SIMPLE_QUAD_VS, OpticalFlowShaders.AMBIENT_DOWNSAMPLE_FS)
        progAmbientPresent = linkProgram(OpticalFlowShaders.SIMPLE_QUAD_VS, OpticalFlowShaders.AMBIENT_PRESENT_FS)
        progSrCopy = linkProgram(OpticalFlowShaders.SIMPLE_QUAD_VS, OpticalFlowShaders.SR_COPY_FS)
        presentVariantPrograms.clear()
        presentFlowTexSizeLocs.clear()
        if (isProgramLinked(progMcfiPresent)) {
            presentVariantPrograms[PresentShaderKey.BASE.variantId] = progMcfiPresent
        }
    }

    /**
     * Returns the present program for [key], compiling the `#define` variant on first use.
     * A variant that fails to compile/link falls back to the base program, never to nothing.
     */
    private fun presentProgramFor(key: PresentShaderKey): Int {
        if (key.isBase) return progMcfiPresent
        return presentVariantPrograms.getOrPut(key.variantId) {
            val program = linkProgramChecked(
                OpticalFlowShaders.PRESENT_ASPECT_VS,
                PresentShaderSource.fragmentSource(key)
            )
            if (program != 0) {
                Log.d(TAG, "Present variant ${key.variantId} linked")
                program
            } else {
                Log.w(TAG, "Present variant ${key.variantId} failed to link; falling back to base")
                progMcfiPresent
            }
        }
    }

    /** Like [linkProgram] but returns 0 (and deletes the failed program) on a link failure. */
    private fun linkProgramChecked(vsSource: String, fsSource: String): Int {
        val vs = compileShader(GLES20.GL_VERTEX_SHADER, vsSource)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fsSource)
        val program = GLES20.glCreateProgram()
        GLES20.glAttachShader(program, vs)
        GLES20.glAttachShader(program, fs)
        GLES20.glLinkProgram(program)
        val status = IntArray(1)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, status, 0)
        GLES20.glDeleteShader(vs)
        GLES20.glDeleteShader(fs)
        if (status[0] == 0) {
            Log.e(TAG, "Variant link failed: ${GLES20.glGetProgramInfoLog(program)}")
            GLES20.glDeleteProgram(program)
            return 0
        }
        return program
    }

    private fun ensureAmbientResources() {
        if (ambientFboA != 0 && ambientFboB != 0) return
        val a = createFboWithTexture(AmbientGlow.DOWNSAMPLE_W, AmbientGlow.DOWNSAMPLE_H, fp16 = false)
        ambientFboA = a.first
        ambientTexA = a.second
        val b = createFboWithTexture(AmbientGlow.DOWNSAMPLE_W, AmbientGlow.DOWNSAMPLE_H, fp16 = false)
        ambientFboB = b.first
        ambientTexB = b.second
        ambientNewestIsA = false
        ambientHasFrame = false
    }

    /**
     * Experimental neural super-resolution stage: copies [srcTex] into the TFLite model's input
     * resolution, runs the 2x model and uploads the result. Returns the SR texture id, or 0 when
     * the model is absent / inference failed so the caller presents the raw frame instead.
     */
    private fun renderNeuralSrFrame(srcTex: Int): Int {
        val backend = NeuralBackendManager.superResolutionBackend ?: return 0
        if (progSrCopy == 0 || srcTex == 0) return 0
        val inW = backend.inputWidth
        val inH = backend.inputHeight
        val readback = srReadback?.takeIf { it.capacity() == inW * inH * 4 }
            ?: ByteBuffer.allocateDirect(inW * inH * 4).order(ByteOrder.nativeOrder()).also { srReadback = it }
        if (srInputFbo == 0) {
            val pair = createFboWithTexture(inW, inH, fp16 = false)
            srInputFbo = pair.first
            srInputTex = pair.second
        }

        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, srInputFbo)
        GLES20.glViewport(0, 0, inW, inH)
        GLES20.glUseProgram(progSrCopy)
        bindQuad(progSrCopy)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, srcTex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(progSrCopy, "uTex"), 0)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        val pixels = ByteArray(inW * inH * 4)
        readback.rewind()
        GLES20.glReadPixels(0, 0, inW, inH, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, readback)
        readback.rewind()
        readback.get(pixels)

        val out = backend.superResolve(pixels) ?: return 0
        if (srOutTex == 0 || srOutW != backend.outputWidth || srOutH != backend.outputHeight) {
            if (srOutTex != 0) {
                GLES20.glDeleteTextures(1, intArrayOf(srOutTex), 0)
            }
            val ids = IntArray(1)
            GLES20.glGenTextures(1, ids, 0)
            srOutTex = ids[0]
            srOutW = backend.outputWidth
            srOutH = backend.outputHeight
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, srOutTex)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexImage2D(
                GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA,
                srOutW, srOutH, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, ByteBuffer.wrap(out)
            )
        } else {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, srOutTex)
            GLES20.glTexSubImage2D(
                GLES20.GL_TEXTURE_2D, 0, 0, 0,
                srOutW, srOutH, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, ByteBuffer.wrap(out)
            )
        }
        return srOutTex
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
