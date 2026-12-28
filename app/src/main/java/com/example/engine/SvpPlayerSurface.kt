package com.example.engine

import android.app.ActivityManager
import android.content.Context
import android.opengl.GLSurfaceView
import android.os.Build
import android.view.Choreographer
import android.view.Surface
import android.view.SurfaceHolder
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import android.util.Log
import com.example.data.GpuCapabilities
import com.example.data.InterpolationTelemetry
import com.example.data.SvpConfig
import com.example.data.TargetFpsMode
import com.example.data.VideoColorMetadata
import com.example.data.VideoScaleMode
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs

private const val PACER_TAG = "FlowSyncPacer"

private enum class SurfaceDragMode {
    NONE,
    PINCH_ZOOM,
    ZOOM_PAN,
    SPLIT_DRAG,
    VOLUME_SWIPE,
    BRIGHTNESS_SWIPE,
    MINIMIZE_DRAG
}

@Composable
fun SvpPlayerSurface(
    config: SvpConfig,
    scaleMode: VideoScaleMode,
    isFullscreen: Boolean,
    manualZoom: Float,
    panOffsetX: Float,
    panOffsetY: Float,
    videoWidth: Int,
    videoHeight: Int,
    sourceFrameRate: Float = 0f,
    thermalTier: ThermalThrottleTier = ThermalThrottleTier.NONE,
    hdrSource: Boolean = false,
    videoColorMetadata: VideoColorMetadata = VideoColorMetadata.empty(),
    hdrPassthroughActive: Boolean = false,
    isPlaying: Boolean,
    streamResetToken: Int,
    displayRefreshRates: List<Float>,
    maxDisplayHz: Float,
    onDecoderSurfaceReady: (Surface) -> Unit,
    onDecoderSurfaceReleased: (Surface?) -> Unit,
    onCapabilitiesDetected: (GpuCapabilities) -> Unit,
    onTelemetryUpdate: (InterpolationTelemetry) -> Unit,
    onSplitDividerChanged: (Float) -> Unit,
    onZoomPanChanged: (Float, Float, Float) -> Unit,
    onSingleTap: () -> Unit = {},
    onDoubleTapSide: (Int) -> Unit = {},
    onVerticalEdgeSwipeStart: (Boolean) -> Unit = {},
    onVerticalEdgeSwipeDelta: (Boolean, Float) -> Unit = { _, _ -> },
    onVerticalEdgeSwipeEnd: () -> Unit = {},
    onSpeedBoostStart: () -> Unit = {},
    onSpeedBoostEnd: () -> Unit = {},
    onMinimizeGesture: () -> Unit = {},
    onMinimizeDragUpdate: (Float) -> Unit = {},
    onMinimizeDragCancel: () -> Unit = {},
    gesturesEnabled: Boolean = true,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val latestGesturesEnabled = rememberUpdatedState(gesturesEnabled)
    val latestConfig = rememberUpdatedState(config)
    val latestPlaying = rememberUpdatedState(isPlaying)
    val latestScaleMode = rememberUpdatedState(scaleMode)
    val latestFullscreen = rememberUpdatedState(isFullscreen)
    val latestZoom = rememberUpdatedState(manualZoom)
    val latestPanX = rememberUpdatedState(panOffsetX)
    val latestPanY = rememberUpdatedState(panOffsetY)
    val latestVideoW = rememberUpdatedState(videoWidth)
    val latestVideoH = rememberUpdatedState(videoHeight)
    // Gesture detectors below run inside pointerInput(Unit), so their lambdas are captured once.
    // Route taps through rememberUpdatedState or they keep firing the callbacks of the very first
    // composition (e.g. a tap while screen-locked would never see isControlsLocked == true).
    val latestOnSingleTap = rememberUpdatedState(onSingleTap)
    val latestOnDoubleTapSide = rememberUpdatedState(onDoubleTapSide)
    val latestEdgeSwipeStart = rememberUpdatedState(onVerticalEdgeSwipeStart)
    val latestEdgeSwipeDelta = rememberUpdatedState(onVerticalEdgeSwipeDelta)
    val latestEdgeSwipeEnd = rememberUpdatedState(onVerticalEdgeSwipeEnd)
    val latestSpeedBoostStart = rememberUpdatedState(onSpeedBoostStart)
    val latestSpeedBoostEnd = rememberUpdatedState(onSpeedBoostEnd)
    val latestMinimizeGesture = rememberUpdatedState(onMinimizeGesture)
    val latestMinimizeDragUpdate = rememberUpdatedState(onMinimizeDragUpdate)
    val latestMinimizeDragCancel = rememberUpdatedState(onMinimizeDragCancel)
    val latestSplitDividerChanged = rememberUpdatedState(onSplitDividerChanged)
    val latestZoomPanChanged = rememberUpdatedState(onZoomPanChanged)
    val glViewRef = remember { AtomicReference<GLSurfaceView?>(null) }
    // Lets any state change (play, seek, config, zoom, new decoded frame) re-arm the vsync pacer
    // after it parked itself while paused.
    val pacerWakeRef = remember { AtomicReference<() -> Unit>({}) }

    val renderer = remember {
        SvpGlRenderer(
            displayRefreshRates = displayRefreshRates,
            maxDisplayHz = maxDisplayHz,
            onSurfaceReady = onDecoderSurfaceReady,
            onSurfaceReleased = onDecoderSurfaceReleased,
            onCapabilitiesDetected = onCapabilitiesDetected,
            onTelemetryUpdate = onTelemetryUpdate,
            onNewDecodedFrame = {
                // Immediately render when a decoded frame arrives while paused or in Native (OFF) mode
                val cfg = latestConfig.value
                if (!latestPlaying.value || cfg.targetFpsMode == TargetFpsMode.OFF) {
                    pacerWakeRef.get().invoke()
                    glViewRef.get()?.requestRender()
                }
            }
        )
    }

    fun applySurfaceFrameRateHint(surface: Surface?, mode: TargetFpsMode) {
        if (surface == null || !surface.isValid) return
        val desiredFps = mode.resolveTargetFps(renderer.currentSourceFps(), maxDisplayHz)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching {
                surface.setFrameRate(
                    desiredFps,
                    Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE,
                    Surface.CHANGE_FRAME_RATE_ALWAYS
                )
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                surface.setFrameRate(desiredFps, Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE)
            }
        }
    }

    val glSurfaceView = remember {
        FlowSyncGLSurfaceView(
            context = context,
            onSurfaceGeometryChanged = { surface ->
                // A resize needs a couple of fresh buffers; wake the pacer in case it is parked
                // after a pause, otherwise SurfaceSyncGroup would stall waiting for them.
                pacerWakeRef.get().invoke()
                // Defer setFrameRate out of SurfaceView's surfaceChanged critical section
                // so it never competes with an open SurfaceSyncGroup transaction.
                glViewRef.get()?.post {
                    applySurfaceFrameRateHint(surface, latestConfig.value.targetFpsMode)
                }
            }
        ).apply {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val reqGlEs = am?.deviceConfigurationInfo?.reqGlEsVersion ?: 0x20000
            setEGLContextClientVersion(if (reqGlEs >= 0x30000) 3 else 2)
            setEGLConfigChooser(SafeHdrEglConfigChooser(prefer10Bit = hdrPassthroughActive))
            preserveEGLContextOnPause = true
            setRenderer(renderer)
            // Driven by VSync-aligned Choreographer frame pacer so selecting 60 FPS on a 120 Hz screen
            // strictly renders at 60.0 FPS instead of spinning continuously at 120 Hz.
            renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
        }.also { glViewRef.set(it) }
    }

    // Re-apply frame rate hint when TargetFpsMode changes or when the SurfaceHolder is created
    LaunchedEffect(config.targetFpsMode, maxDisplayHz) {
        renderer.updateConfig(config)
        applySurfaceFrameRateHint(glSurfaceView.holder.surface, config.targetFpsMode)
        glSurfaceView.requestRender()
    }

    LaunchedEffect(config) {
        renderer.updateConfig(config)
        pacerWakeRef.get().invoke()
        glSurfaceView.requestRender()
    }

    LaunchedEffect(videoWidth, videoHeight) {
        renderer.updateVideoSize(videoWidth, videoHeight)
        glSurfaceView.requestRender()
    }

    LaunchedEffect(sourceFrameRate) {
        renderer.setNominalSourceFps(sourceFrameRate)
        glSurfaceView.requestRender()
    }

    LaunchedEffect(scaleMode, manualZoom, panOffsetX, panOffsetY) {
        renderer.updateViewportTransform(scaleMode, manualZoom, panOffsetX, panOffsetY)
        pacerWakeRef.get().invoke()
        glSurfaceView.requestRender()
    }

    LaunchedEffect(isPlaying) {
        renderer.updatePlayingState(isPlaying)
        pacerWakeRef.get().invoke()
        glSurfaceView.requestRender()
    }

    LaunchedEffect(thermalTier) {
        renderer.setThermalTier(thermalTier)
        pacerWakeRef.get().invoke()
        glSurfaceView.requestRender()
    }

    LaunchedEffect(hdrSource, videoColorMetadata, hdrPassthroughActive) {
        renderer.setVideoColorMetadata(videoColorMetadata, hdrPassthroughActive)
        renderer.setHdrSource(hdrSource || videoColorMetadata.isHdr)
        pacerWakeRef.get().invoke()
        glSurfaceView.requestRender()
    }

    LaunchedEffect(streamResetToken) {
        renderer.notifyStreamReset()
        pacerWakeRef.get().invoke()
        glSurfaceView.requestRender()
    }

    // VSync-aligned Choreographer pacer + safe ON_START/ON_STOP lifecycle (PiP-safe)
    DisposableEffect(lifecycleOwner, glSurfaceView) {
        val choreographer = Choreographer.getInstance()
        var active = true
        var nextRenderDeadlineNs = 0L
        var lastVsyncNs = 0L
        var estimatedVsyncIntervalNs = (1_000_000_000.0 / maxDisplayHz.coerceAtLeast(60f)).toLong()

        // When true the pacer has parked itself: playback is paused and there is nothing left to
        // present, so we stop posting frame callbacks and let the GPU/SurfaceFlinger idle at 0%.
        var parked = false

        val frameCallback = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                if (!active) return

                if (lastVsyncNs > 0L) {
                    val delta = frameTimeNanos - lastVsyncNs
                    if (delta in 4_000_000L..35_000_000L) {
                        estimatedVsyncIntervalNs = (estimatedVsyncIntervalNs * 3L + delta) / 4L
                    }
                }
                lastVsyncNs = frameTimeNanos

                // Unconditionally pump a few frames right after surface resize/rotation so
                // BLASTBufferQueue receives a matching-size buffer immediately (even when paused
                // or in Native/OFF mode), preventing 1000ms SurfaceSyncGroup timeouts.
                if (glSurfaceView.consumeResizeSyncFrame()) {
                    nextRenderDeadlineNs = 0L
                    glSurfaceView.requestRender()
                    choreographer.postFrameCallback(this)
                    return
                }

                val cfg = latestConfig.value
                val playing = latestPlaying.value

                if (!playing) {
                    nextRenderDeadlineNs = 0L
                    if (renderer.hasPendingDecodedFrame()) {
                        glSurfaceView.requestRender()
                    } else {
                        // Nothing left to show: the last presented frame is already on screen, so
                        // stop the vsync loop entirely instead of ticking 120 times a second.
                        parked = true
                        Log.d(PACER_TAG, "pacer parked: paused with nothing to present")
                        return
                    }
                } else if (cfg.targetFpsMode == TargetFpsMode.OFF) {
                    // Native cadence: render strictly when a fresh decoded frame arrives
                    nextRenderDeadlineNs = 0L
                    if (renderer.hasPendingDecodedFrame()) {
                        glSurfaceView.requestRender()
                    }
                } else {
                    val sourceFps = renderer.currentSourceFps()
                    val targetFps = cfg.targetFpsMode.resolveTargetFps(sourceFps, maxDisplayHz)
                    val panelHz = (1_000_000_000.0 / estimatedVsyncIntervalNs.coerceAtLeast(4_000_000L)).toFloat()

                    if (cfg.targetFpsMode == TargetFpsMode.MATCH_DISPLAY || targetFps >= panelHz - 1.5f) {
                        nextRenderDeadlineNs = 0L
                        glSurfaceView.requestRender()
                    } else {
                        val targetIntervalNs = (1_000_000_000.0 / targetFps.coerceAtLeast(15f)).toLong()
                        val halfVsyncNs = estimatedVsyncIntervalNs / 2L
                        if (nextRenderDeadlineNs == 0L || frameTimeNanos - nextRenderDeadlineNs > targetIntervalNs * 2L) {
                            nextRenderDeadlineNs = frameTimeNanos + targetIntervalNs
                            glSurfaceView.requestRender()
                        } else if (frameTimeNanos + halfVsyncNs >= nextRenderDeadlineNs) {
                            nextRenderDeadlineNs += targetIntervalNs
                            glSurfaceView.requestRender()
                        }
                    }
                }

                choreographer.postFrameCallback(this)
            }
        }

        // Re-arm hook for every state change that must produce a frame (play, seek, config, resize).
        pacerWakeRef.set({
            if (active && parked) {
                parked = false
                nextRenderDeadlineNs = 0L
                Log.d(PACER_TAG, "pacer resumed")
                choreographer.postFrameCallback(frameCallback)
            }
        })

        choreographer.postFrameCallback(frameCallback)

        // Use ON_START / ON_STOP instead of ON_RESUME / ON_PAUSE so Picture-in-Picture
        // transitions and translucent system dialogs never pause GLThread during a
        // SurfaceSyncGroup resize transaction.
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    active = true
                    parked = false
                    nextRenderDeadlineNs = 0L
                    glSurfaceView.onResume()
                    choreographer.removeFrameCallback(frameCallback)
                    choreographer.postFrameCallback(frameCallback)
                    glSurfaceView.post {
                        applySurfaceFrameRateHint(glSurfaceView.holder.surface, latestConfig.value.targetFpsMode)
                        glSurfaceView.requestRender()
                    }
                }
                Lifecycle.Event.ON_STOP -> {
                    active = false
                    choreographer.removeFrameCallback(frameCallback)
                    glSurfaceView.onPause()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)

        onDispose {
            active = false
            parked = false
            pacerWakeRef.set({})
            choreographer.removeFrameCallback(frameCallback)
            lifecycleOwner.lifecycle.removeObserver(observer)
            runCatching { glSurfaceView.onPause() }
            // Detach from ExoPlayer synchronously BEFORE releasing the Surface/SurfaceTexture
            val surfaceToDetach = renderer.currentDecoderSurface()
            onDecoderSurfaceReleased(surfaceToDetach)
            renderer.release()
            glViewRef.set(null)
        }
    }

    Box(
        modifier = modifier
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { latestOnSingleTap.value() },
                    onDoubleTap = { offset ->
                        if (latestGesturesEnabled.value && latestFullscreen.value && size.width > 0) {
                            val ratio = offset.x / size.width.toFloat()
                            val zone = when {
                                ratio < 0.45f -> -1
                                ratio > 0.55f -> 1
                                else -> 0
                            }
                            latestOnDoubleTapSide.value(zone)
                        } else {
                            latestOnSingleTap.value()
                        }
                    }
                )
            }
            .pointerInput(Unit) {
                // Hold anywhere on the fullscreen stage (when unlocked) for 2× speed boost.
                // Uses withTimeoutOrNull so holding completely still activates 2× right at
                // longPressTimeoutMillis, and always restores normal speed on pointer up/cancel.
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val downTime = down.uptimeMillis
                    val timeoutMs = viewConfiguration.longPressTimeoutMillis
                    var boosting = false
                    var aborted = false
                    try {
                        while (true) {
                            val event = if (!boosting && !aborted) {
                                val remaining = (timeoutMs - (android.os.SystemClock.uptimeMillis() - downTime)).coerceAtLeast(1L)
                                withTimeoutOrNull(remaining) { awaitPointerEvent() }
                            } else {
                                awaitPointerEvent()
                            }
                            if (event == null) {
                                // Timeout reached while finger stayed still -> activate 2× boost
                                if (latestFullscreen.value && latestGesturesEnabled.value) {
                                    boosting = true
                                    latestSpeedBoostStart.value()
                                } else {
                                    aborted = true
                                }
                                continue
                            }
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            val moved = (change.position - down.position).getDistance() > viewConfiguration.touchSlop
                            if (moved) {
                                if (boosting) {
                                    boosting = false
                                    latestSpeedBoostEnd.value()
                                }
                                aborted = true
                            }
                        }
                    } finally {
                        if (boosting) {
                            boosting = false
                            latestSpeedBoostEnd.value()
                        }
                    }
                }
            }
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                // Screen-lock mode disables pinch / pan / edge-swipe / split-drag gestures; only the
                // outer single-tap (to reveal the floating Unlock button) stays live.
                .pointerInput(gesturesEnabled) {
                    if (!gesturesEnabled) return@pointerInput
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val startX = down.position.x
                        var totalDrag = Offset.Zero
                        var dragMode = SurfaceDragMode.NONE
                        val touchSlop = viewConfiguration.touchSlop
                        val minimizeDragDistancePx = 90.dp.toPx()

                        try {
                            do {
                                val event = awaitPointerEvent()
                                val pressedCount = event.changes.count { it.pressed }
                                if (pressedCount == 0) break

                                if (pressedCount >= 2) {
                                    if (dragMode == SurfaceDragMode.VOLUME_SWIPE ||
                                        dragMode == SurfaceDragMode.BRIGHTNESS_SWIPE
                                    ) {
                                        latestEdgeSwipeEnd.value()
                                    }
                                    dragMode = SurfaceDragMode.PINCH_ZOOM
                                    val zoomChange = event.calculateZoom()
                                    val panChange = event.calculatePan()
                                    if (zoomChange != 1f || panChange != Offset.Zero) {
                                        val nextZoom = (latestZoom.value * zoomChange).coerceIn(1.0f, 4.0f)
                                        val (sx, sy) = SvpGlRenderer.computePresentAspectScale(
                                            videoWidth = latestVideoW.value,
                                            videoHeight = latestVideoH.value,
                                            viewportWidth = size.width.coerceAtLeast(1),
                                            viewportHeight = size.height.coerceAtLeast(1),
                                            mode = latestScaleMode.value
                                        )
                                        val dxNdc = if (size.width > 0) (panChange.x / size.width) * 2f else 0f
                                        val dyNdc = if (size.height > 0) (-panChange.y / size.height) * 2f else 0f
                                        val (clampedX, clampedY) = SvpGlRenderer.clampPanOffset(
                                            scaleX = sx,
                                            scaleY = sy,
                                            zoom = nextZoom,
                                            panX = latestPanX.value + dxNdc,
                                            panY = latestPanY.value + dyNdc
                                        )
                                        latestZoomPanChanged.value(nextZoom, clampedX, clampedY)
                                        event.changes.forEach { it.consume() }
                                    }
                                } else {
                                    if (dragMode == SurfaceDragMode.PINCH_ZOOM) {
                                        event.changes.forEach { it.consume() }
                                        continue
                                    }

                                    val panChange = event.calculatePan()
                                    val splitEnabled = latestConfig.value.splitScreenCompare
                                    if (dragMode == SurfaceDragMode.NONE) {
                                        totalDrag += panChange
                                        if (totalDrag.getDistance() > touchSlop) {
                                            when {
                                                latestZoom.value > 1.02f -> {
                                                    dragMode = SurfaceDragMode.ZOOM_PAN
                                                }
                                                !latestFullscreen.value &&
                                                    latestGesturesEnabled.value &&
                                                    latestZoom.value <= 1.02f &&
                                                    !splitEnabled &&
                                                    totalDrag.y > 0f &&
                                                    abs(totalDrag.y) > abs(totalDrag.x) * 1.4f -> {
                                                    dragMode = SurfaceDragMode.MINIMIZE_DRAG
                                                    latestMinimizeDragUpdate.value(totalDrag.y)
                                                }
                                                latestFullscreen.value &&
                                                    abs(totalDrag.y) > abs(totalDrag.x) * 1.25f &&
                                                    size.height > 0 -> {
                                                    val isRight = startX >= size.width * 0.5f
                                                    dragMode = if (isRight) {
                                                        SurfaceDragMode.VOLUME_SWIPE
                                                    } else {
                                                        SurfaceDragMode.BRIGHTNESS_SWIPE
                                                    }
                                                    latestEdgeSwipeStart.value(isRight)
                                                    val deltaFrac = -totalDrag.y / (size.height * 0.65f)
                                                    latestEdgeSwipeDelta.value(isRight, deltaFrac)
                                                    event.changes.forEach { it.consume() }
                                                }
                                                splitEnabled && abs(totalDrag.x) >= abs(totalDrag.y) -> {
                                                    dragMode = SurfaceDragMode.SPLIT_DRAG
                                                }
                                            }
                                        }
                                    } else {
                                        when (dragMode) {
                                            SurfaceDragMode.ZOOM_PAN -> {
                                                val (sx, sy) = SvpGlRenderer.computePresentAspectScale(
                                                    videoWidth = latestVideoW.value,
                                                    videoHeight = latestVideoH.value,
                                                    viewportWidth = size.width.coerceAtLeast(1),
                                                    viewportHeight = size.height.coerceAtLeast(1),
                                                    mode = latestScaleMode.value
                                                )
                                                val dxNdc = if (size.width > 0) (panChange.x / size.width) * 2f else 0f
                                                val dyNdc = if (size.height > 0) (-panChange.y / size.height) * 2f else 0f
                                                val (clampedX, clampedY) = SvpGlRenderer.clampPanOffset(
                                                    scaleX = sx,
                                                    scaleY = sy,
                                                    zoom = latestZoom.value,
                                                    panX = latestPanX.value + dxNdc,
                                                    panY = latestPanY.value + dyNdc
                                                )
                                                latestZoomPanChanged.value(latestZoom.value, clampedX, clampedY)
                                                event.changes.forEach { it.consume() }
                                            }
                                            SurfaceDragMode.VOLUME_SWIPE -> {
                                                if (size.height > 0 && panChange.y != 0f) {
                                                    latestEdgeSwipeDelta.value(true, -panChange.y / (size.height * 0.65f))
                                                }
                                                event.changes.forEach { it.consume() }
                                            }
                                            SurfaceDragMode.BRIGHTNESS_SWIPE -> {
                                                if (size.height > 0 && panChange.y != 0f) {
                                                    latestEdgeSwipeDelta.value(false, -panChange.y / (size.height * 0.65f))
                                                }
                                                event.changes.forEach { it.consume() }
                                            }
                                            SurfaceDragMode.SPLIT_DRAG -> {
                                                if (size.width > 0) {
                                                    val nextRatio = (latestConfig.value.splitDividerRatio + panChange.x / size.width)
                                                        .coerceIn(0.12f, 0.88f)
                                                    latestSplitDividerChanged.value(nextRatio)
                                                }
                                                event.changes.forEach { it.consume() }
                                            }
                                            SurfaceDragMode.MINIMIZE_DRAG -> {
                                                totalDrag += panChange
                                                latestMinimizeDragUpdate.value(totalDrag.y)
                                                event.changes.forEach { it.consume() }
                                            }
                                            SurfaceDragMode.NONE, SurfaceDragMode.PINCH_ZOOM -> Unit
                                        }
                                    }
                                }
                            } while (event.changes.any { it.pressed })
                        } finally {
                            if (dragMode == SurfaceDragMode.VOLUME_SWIPE ||
                                dragMode == SurfaceDragMode.BRIGHTNESS_SWIPE
                            ) {
                                latestEdgeSwipeEnd.value()
                            }
                            if (dragMode == SurfaceDragMode.MINIMIZE_DRAG) {
                                val committed = latestGesturesEnabled.value &&
                                    (totalDrag.y > minimizeDragDistancePx ||
                                        (totalDrag.y > touchSlop * 4f &&
                                            abs(totalDrag.y) > abs(totalDrag.x) * 1.4f))
                                if (committed) {
                                    latestMinimizeGesture.value()
                                } else {
                                    latestMinimizeDragCancel.value()
                                }
                            }
                        }
                    }
                }
        ) {
            AndroidView(
                factory = { glSurfaceView },
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

/**
 * Custom GLSurfaceView that cooperates cleanly with Android 14+ SurfaceSyncGroup and
 * BLASTBufferQueue during rotation, fullscreen toggle, and Picture-in-Picture resizes.
 *
 * When a SurfaceView resizes while GLThread is mid-swap on an older buffer geometry,
 * BLASTBufferQueue rejects the stale-size buffer and waits for a buffer matching the new
 * requested_size. Under RENDERMODE_WHEN_DIRTY (especially when paused or in Native/OFF mode),
 * stock GLSurfaceView may not submit a follow-up frame, causing a 1000ms SurfaceSyncGroup timeout.
 * Pumping a few unconditional resize sync frames guarantees a matching buffer arrives on the
 * very next VSync.
 */
private class FlowSyncGLSurfaceView(
    context: Context,
    private val onSurfaceGeometryChanged: (Surface?) -> Unit
) : GLSurfaceView(context) {

    private val pendingResizeSyncFrames = AtomicInteger(0)

    fun consumeResizeSyncFrame(): Boolean {
        while (true) {
            val current = pendingResizeSyncFrames.get()
            if (current <= 0) return false
            if (pendingResizeSyncFrames.compareAndSet(current, current - 1)) return true
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        super.surfaceCreated(holder)
        pendingResizeSyncFrames.set(3)
        onSurfaceGeometryChanged(holder.surface)
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, w: Int, h: Int) {
        pendingResizeSyncFrames.set(4)
        super.surfaceChanged(holder, format, w, h)
        onSurfaceGeometryChanged(holder.surface)
        post { requestRender() }
    }

    override fun surfaceRedrawNeededAsync(holder: SurfaceHolder, finishDrawing: Runnable) {
        if (pendingResizeSyncFrames.get() < 3) {
            pendingResizeSyncFrames.set(3)
        }
        super.surfaceRedrawNeededAsync(holder, finishDrawing)
    }
}

/**
 * EGLConfigChooser that optionally prefers a 10-10-10-2 config for HDR passthrough displays
 * and always falls back safely to 8-8-8-8 on SDR GPUs and emulators.
 */
private class SafeHdrEglConfigChooser(
    private val prefer10Bit: Boolean
) : GLSurfaceView.EGLConfigChooser {
    override fun chooseConfig(
        egl: javax.microedition.khronos.egl.EGL10,
        display: javax.microedition.khronos.egl.EGLDisplay
    ): javax.microedition.khronos.egl.EGLConfig {
        val candidates = if (prefer10Bit) {
            listOf(
                intArrayOf(
                    javax.microedition.khronos.egl.EGL10.EGL_RED_SIZE, 10,
                    javax.microedition.khronos.egl.EGL10.EGL_GREEN_SIZE, 10,
                    javax.microedition.khronos.egl.EGL10.EGL_BLUE_SIZE, 10,
                    javax.microedition.khronos.egl.EGL10.EGL_ALPHA_SIZE, 2,
                    javax.microedition.khronos.egl.EGL10.EGL_RENDERABLE_TYPE, 4,
                    javax.microedition.khronos.egl.EGL10.EGL_NONE
                ),
                intArrayOf(
                    javax.microedition.khronos.egl.EGL10.EGL_RED_SIZE, 8,
                    javax.microedition.khronos.egl.EGL10.EGL_GREEN_SIZE, 8,
                    javax.microedition.khronos.egl.EGL10.EGL_BLUE_SIZE, 8,
                    javax.microedition.khronos.egl.EGL10.EGL_ALPHA_SIZE, 8,
                    javax.microedition.khronos.egl.EGL10.EGL_RENDERABLE_TYPE, 4,
                    javax.microedition.khronos.egl.EGL10.EGL_NONE
                )
            )
        } else {
            listOf(
                intArrayOf(
                    javax.microedition.khronos.egl.EGL10.EGL_RED_SIZE, 8,
                    javax.microedition.khronos.egl.EGL10.EGL_GREEN_SIZE, 8,
                    javax.microedition.khronos.egl.EGL10.EGL_BLUE_SIZE, 8,
                    javax.microedition.khronos.egl.EGL10.EGL_ALPHA_SIZE, 8,
                    javax.microedition.khronos.egl.EGL10.EGL_RENDERABLE_TYPE, 4,
                    javax.microedition.khronos.egl.EGL10.EGL_NONE
                )
            )
        }
        val numConfig = IntArray(1)
        for (spec in candidates) {
            if (egl.eglChooseConfig(display, spec, null, 0, numConfig) && numConfig[0] > 0) {
                val configs = arrayOfNulls<javax.microedition.khronos.egl.EGLConfig>(numConfig[0])
                if (egl.eglChooseConfig(display, spec, configs, numConfig[0], numConfig)) {
                    configs.firstOrNull()?.let { return it }
                }
            }
        }
        val anySpec = intArrayOf(javax.microedition.khronos.egl.EGL10.EGL_NONE)
        val fallback = arrayOfNulls<javax.microedition.khronos.egl.EGLConfig>(1)
        egl.eglChooseConfig(display, anySpec, fallback, 1, numConfig)
        return fallback[0] ?: error("No EGLConfig available")
    }
}
