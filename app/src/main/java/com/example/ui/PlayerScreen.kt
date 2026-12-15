package com.example.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.media.AudioManager
import android.provider.Settings
import android.view.Surface
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.BrightnessHigh
import androidx.compose.material.icons.filled.BrightnessLow
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.ZoomOutMap
import androidx.compose.material.icons.outlined.Subtitles
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.AudioEnhancementConfig
import com.example.data.GpuCapabilities
import com.example.data.InterpolationTelemetry
import com.example.data.LoopMode
import com.example.data.MediaTrackOption
import com.example.data.OnlineMediaMatch
import com.example.data.OnlineSubtitleResult
import com.example.data.PictureTuningConfig
import com.example.data.QualityOption
import com.example.data.SubtitleStyleConfig
import com.example.data.SvpConfig
import com.example.data.TargetFpsMode
import com.example.data.VideoScaleMode
import com.example.engine.SvpPlayerSurface
import com.example.ui.theme.CarbonInk
import com.example.ui.theme.CinemaOverlayGlass
import com.example.ui.theme.CinemaOverlayInk
import com.example.ui.theme.CinemaOverlayMuted
import com.example.ui.theme.CinemaOverlayPill
import com.example.ui.theme.CinemaAmberAccent
import com.example.ui.theme.CinemaCyanAccent
import com.example.ui.theme.CinemaSignalAccent
import com.example.ui.theme.CinemaStageBlack
import com.example.ui.theme.ForestSage
import com.example.viewmodel.FlowSyncUiState
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class GestureHudType {
    VOLUME,
    BRIGHTNESS
}

/** Panels rendered either as a bottom sheet (portrait) or a right-hand sidebar (landscape fullscreen). */
private enum class PlayerPanel(val label: String) {
    SVP_TUNE("Motion"),
    AUDIO("Audio"),
    CAPTIONS("Captions"),
    ONLINE_SUBTITLES("Online"),
    QUEUE("Queue")
}

private val PLAYER_SIDEBAR_WIDTH = 320.dp

internal data class PlayerStageBounds(
    val isLandscapeSplit: Boolean,
    val stageWidthDp: Float,
    val stageHeightDp: Float,
    val consoleWidthDp: Float,
    val consoleHeightDp: Float
)

internal fun computePlayerStageBounds(
    totalWidthDp: Float,
    totalHeightDp: Float,
    statusTopDp: Float,
    navBottomDp: Float,
    isFullscreen: Boolean,
    isVerticalVideo: Boolean
): PlayerStageBounds {
    val safeW = totalWidthDp.coerceAtLeast(1f)
    val safeH = totalHeightDp.coerceAtLeast(1f)
    if (isFullscreen) {
        return PlayerStageBounds(
            isLandscapeSplit = false,
            stageWidthDp = safeW,
            stageHeightDp = safeH,
            consoleWidthDp = 0f,
            consoleHeightDp = 0f
        )
    }
    val isLandscape = safeW > safeH
    return if (isLandscape) {
        val stageW = (safeW * 0.62f).coerceIn(220f.coerceAtMost(safeW), safeW)
        val stageH = (safeH - statusTopDp - navBottomDp).coerceAtLeast(180f.coerceAtMost(safeH))
        PlayerStageBounds(
            isLandscapeSplit = true,
            stageWidthDp = stageW,
            stageHeightDp = stageH,
            consoleWidthDp = (safeW - stageW).coerceAtLeast(0f),
            consoleHeightDp = stageH
        )
    } else {
        val targetAspect = if (isVerticalVideo) 3f / 4f else 16f / 9f
        val usableH = (safeH - statusTopDp).coerceAtLeast(180f.coerceAtMost(safeH))
        val stageH = minOf(safeW / targetAspect, usableH * 0.56f)
        PlayerStageBounds(
            isLandscapeSplit = false,
            stageWidthDp = safeW,
            stageHeightDp = stageH,
            consoleWidthDp = safeW,
            consoleHeightDp = (usableH - stageH).coerceAtLeast(0f)
        )
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PlayerScreen(
    uiState: FlowSyncUiState,
    displayRefreshRates: List<Float>,
    maxDisplayHz: Float,
    onBack: () -> Unit,
    onAttachSurface: (Surface) -> Unit,
    onDetachSurface: (Surface?) -> Unit,
    onCapabilitiesDetected: (GpuCapabilities) -> Unit,
    onTelemetryUpdate: (InterpolationTelemetry) -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onSeekBy: (Long) -> Unit,
    onPlayNextInQueue: () -> Unit,
    onPlayPreviousInQueue: () -> Unit,
    onPlayQueueIndex: (Int) -> Unit,
    onRemoveFromQueue: (Int) -> Unit,
    onClearQueue: () -> Unit,
    onPickLocalPlaylist: () -> Unit,
    onPlayShowcaseQueue: () -> Unit,
    onEnterPip: () -> Unit,
    onDismissResumeNotice: () -> Unit,
    onSelectQuality: (QualityOption) -> Unit,
    onSetPlaybackSpeed: (Float) -> Unit,
    onToggleFullscreen: (Boolean) -> Unit,
    onSetFullscreenScaleMode: (VideoScaleMode) -> Unit,
    onZoomPanChanged: (Float, Float, Float) -> Unit,
    onResetZoomPan: () -> Unit,
    onSelectAudioTrack: (MediaTrackOption) -> Unit,
    onSelectSubtitleTrack: (MediaTrackOption) -> Unit,
    onDisableSubtitles: () -> Unit,
    onPickSubtitleFile: () -> Unit,
    onSearchOnlineSubtitles: (String) -> Unit,
    onFetchOnlineSubtitlesForMatch: (OnlineMediaMatch, Int, Int) -> Unit,
    onClearOnlineSubtitleMatch: () -> Unit,
    onLoadOnlineSubtitle: (OnlineSubtitleResult, () -> Unit) -> Unit,
    onLoadOnlineSubtitleFromUrl: (String, String, () -> Unit) -> Unit,
    onUpdateSubtitleStyle: ((SubtitleStyleConfig) -> SubtitleStyleConfig) -> Unit,
    onResetSubtitleStyle: () -> Unit,
    onUpdatePictureTuning: ((PictureTuningConfig) -> PictureTuningConfig) -> Unit,
    onResetPictureTuning: () -> Unit,
    onUpdateAudioEnhancement: ((AudioEnhancementConfig) -> AudioEnhancementConfig) -> Unit,
    onUpdateSvpConfig: ((SvpConfig) -> SvpConfig) -> Unit,
    onToggleControlsLock: () -> Unit,
    onSetLoopMode: (LoopMode) -> Unit,
    onMarkAbLoopStart: () -> Unit,
    onMarkAbLoopEnd: () -> Unit,
    onClearAbLoop: () -> Unit,
    onRetryOrOpenHome: () -> Unit,
    onOpenYouTubeVerify: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val audioManager = remember(context) {
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }

    val haptics = LocalHapticFeedback.current
    var controlsVisible by remember { mutableStateOf(true) }
    var activePanel by remember { mutableStateOf<PlayerPanel?>(null) }
    var showUnlockButton by remember { mutableStateOf(false) }

    // Fullscreen vertical edge swipe state (Right = Volume, Left = Brightness)
    var gestureHudType by remember { mutableStateOf<GestureHudType?>(null) }
    var gestureHudProgress by remember { mutableFloatStateOf(0f) }
    var isGestureSwiping by remember { mutableStateOf(false) }
    var gestureHudSeq by remember { mutableIntStateOf(0) }
    var volumeFraction by remember { mutableFloatStateOf(0.5f) }
    var brightnessFraction by remember { mutableFloatStateOf(0.5f) }
    var hasAdjustedBrightness by remember { mutableStateOf(false) }

    // Fullscreen double-tap seek indicator (-5s left / +5s right)
    var doubleTapSeekSide by remember { mutableIntStateOf(0) }
    var doubleTapSeekAccumulatedMs by remember { mutableLongStateOf(0L) }
    var doubleTapSeekSeq by remember { mutableIntStateOf(0) }

    BackHandler(enabled = uiState.isFullscreen) {
        onToggleFullscreen(false)
    }

    // Restore system brightness override when leaving the player screen
    DisposableEffect(context) {
        onDispose {
            if (hasAdjustedBrightness) {
                context.findActivity()?.window?.let { win ->
                    val lp = win.attributes
                    if (lp.screenBrightness >= 0f) {
                        lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                        win.attributes = lp
                    }
                }
            }
        }
    }

    // Auto-hide player HUD controls after 4 seconds while playing
    LaunchedEffect(controlsVisible, uiState.isPlaying, uiState.isResolving) {
        if (controlsVisible && uiState.isPlaying && !uiState.isResolving) {
            delay(4000L)
            controlsVisible = false
        }
    }

    // Auto-hide Volume/Brightness HUD shortly after finger lifts
    LaunchedEffect(gestureHudSeq, isGestureSwiping, gestureHudType) {
        if (gestureHudType != null && !isGestureSwiping) {
            delay(900L)
            gestureHudType = null
        }
    }

    // Auto-hide Double-Tap seek feedback pill
    LaunchedEffect(doubleTapSeekSeq) {
        if (doubleTapSeekSide != 0) {
            delay(750L)
            doubleTapSeekSide = 0
            doubleTapSeekAccumulatedMs = 0L
        }
    }

    // Screen lock hides the HUD and every settings panel, then flashes the Unlock affordance
    LaunchedEffect(uiState.isControlsLocked) {
        if (uiState.isControlsLocked) {
            controlsVisible = false
            activePanel = null
            showUnlockButton = true
        } else {
            showUnlockButton = false
            // Unlocking brings the playback HUD straight back so gestures/taps are discoverable again
            controlsVisible = true
        }
    }

    // The floating Unlock button fades back out so the locked frame stays clean
    LaunchedEffect(showUnlockButton) {
        if (showUnlockButton) {
            delay(3_200L)
            showUnlockButton = false
        }
    }

    val media = uiState.currentMedia
    val config = uiState.svpConfig
    val telemetry = uiState.telemetry
    val isPip = uiState.isInPictureInPicture
    val isLandscapeLayout = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    // Landscape fullscreen uses a translucent right-hand sidebar so the interpolated frame stays
    // visible on the left ~60% of a phone screen while settings are adjusted live.
    val useLandscapeSidebar = uiState.isFullscreen && isLandscapeLayout && !isPip
    val effectiveControlsVisible = controlsVisible &&
        !uiState.isControlsLocked &&
        !(useLandscapeSidebar && activePanel != null)

    val layoutDirection = LocalLayoutDirection.current
    val statusTopDp = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navInsets = WindowInsets.navigationBars.asPaddingValues()
    val navBottomDp = navInsets.calculateBottomPadding()
    val navEndDp = navInsets.calculateEndPadding(layoutDirection)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(CinemaStageBlack)
    ) {
        // When entering fullscreen for a horizontal video while currently in portrait (or vice versa),
        // wait briefly (<=260ms) for WindowManager to finish rotating before resizing GLSurfaceView to
        // fillMaxSize(). This avoids a bogus 1080x2400 intermediate resize right before 2400x1080
        // rotation that triggers BLASTBufferQueue buffer rejections and SurfaceSyncGroup stalls.
        val orientationMismatch = uiState.isFullscreen && !isPip && (
            (!uiState.isVerticalVideo && maxHeight > maxWidth) ||
                (uiState.isVerticalVideo && maxWidth > maxHeight)
            )
        var orientationWaitTimedOut by remember(uiState.isFullscreen, uiState.isVerticalVideo) {
            mutableStateOf(false)
        }
        LaunchedEffect(uiState.isFullscreen, orientationMismatch) {
            if (orientationMismatch) {
                delay(260L)
                orientationWaitTimedOut = true
            } else {
                orientationWaitTimedOut = false
            }
        }

        val isEdgeToEdgeStage = isPip || (uiState.isFullscreen && (!orientationMismatch || orientationWaitTimedOut))
        val activeScaleMode = if (isPip) {
            VideoScaleMode.FIT
        } else if (uiState.isFullscreen) {
            config.fullscreenScaleMode
        } else {
            VideoScaleMode.FIT
        }

        val effectiveNavBottomDp = if (maxWidth >= 600.dp) navBottomDp else 0.dp
        val stageBounds = computePlayerStageBounds(
            totalWidthDp = maxWidth.value,
            totalHeightDp = maxHeight.value,
            statusTopDp = statusTopDp.value,
            navBottomDp = effectiveNavBottomDp.value,
            isFullscreen = isEdgeToEdgeStage,
            isVerticalVideo = uiState.isVerticalVideo
        )

        val videoStageModifier = when {
            isEdgeToEdgeStage -> {
                Modifier
                    .align(Alignment.TopStart)
                    .fillMaxSize()
            }
            stageBounds.isLandscapeSplit -> {
                Modifier
                    .align(Alignment.TopStart)
                    .padding(top = statusTopDp, bottom = effectiveNavBottomDp)
                    .width(stageBounds.stageWidthDp.dp)
                    .height(stageBounds.stageHeightDp.dp)
            }
            else -> {
                Modifier
                    .align(Alignment.TopStart)
                    .padding(top = statusTopDp)
                    .fillMaxWidth()
                    .height(stageBounds.stageHeightDp.dp)
            }
        }

        // Single persistent root Box keeps VideoStage / SvpPlayerSurface in slot 0 across
        // portrait, non-fullscreen landscape, and fullscreen transitions without tearing down GLSurfaceView.
        Box(modifier = Modifier.fillMaxSize()) {
            // Child 0: Video Stage Container
            Box(
                modifier = videoStageModifier.background(CinemaStageBlack)
            ) {
                SvpPlayerSurface(
                    config = config,
                    scaleMode = activeScaleMode,
                    isFullscreen = uiState.isFullscreen,
                    manualZoom = uiState.manualZoom,
                    panOffsetX = uiState.panOffsetX,
                    panOffsetY = uiState.panOffsetY,
                    videoWidth = uiState.videoWidth,
                    videoHeight = uiState.videoHeight,
                    sourceFrameRate = uiState.sourceFrameRate,
                    thermalTier = uiState.thermalTier,
                    isPlaying = uiState.isPlaying,
                    streamResetToken = uiState.streamResetToken,
                    displayRefreshRates = displayRefreshRates,
                    maxDisplayHz = maxDisplayHz,
                    onDecoderSurfaceReady = onAttachSurface,
                    onDecoderSurfaceReleased = onDetachSurface,
                    onCapabilitiesDetected = onCapabilitiesDetected,
                    onTelemetryUpdate = onTelemetryUpdate,
                    onSplitDividerChanged = { ratio ->
                        onUpdateSvpConfig { it.copy(splitDividerRatio = ratio) }
                    },
                    onZoomPanChanged = onZoomPanChanged,
                    gesturesEnabled = !uiState.isControlsLocked,
                    onSingleTap = {
                        if (uiState.isControlsLocked) {
                            // While locked a tap may only ever reveal the Unlock pill, never hide it
                            showUnlockButton = true
                        } else if (useLandscapeSidebar && activePanel != null) {
                            activePanel = null
                        } else {
                            controlsVisible = !controlsVisible
                        }
                    },
                    onDoubleTapSide = { zone ->
                        if (media != null && !uiState.isResolving && !uiState.isControlsLocked) {
                            when (zone) {
                                -1, 1 -> {
                                    val deltaMs = if (zone == 1) 5_000L else -5_000L
                                    onSeekBy(deltaMs)
                                    doubleTapSeekAccumulatedMs = if (doubleTapSeekSide == zone) {
                                        doubleTapSeekAccumulatedMs + deltaMs
                                    } else {
                                        deltaMs
                                    }
                                    doubleTapSeekSide = zone
                                    doubleTapSeekSeq++
                                }
                                else -> onTogglePlayPause()
                            }
                        } else {
                            controlsVisible = !controlsVisible
                        }
                    },
                    onVerticalEdgeSwipeStart = { isRightSide ->
                        isGestureSwiping = true
                        if (isRightSide) {
                            val maxVol = audioManager
                                ?.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                                ?.coerceAtLeast(1) ?: 15
                            val curVol = audioManager
                                ?.getStreamVolume(AudioManager.STREAM_MUSIC)
                                ?.coerceIn(0, maxVol) ?: 0
                            volumeFraction = (curVol.toFloat() / maxVol.toFloat()).coerceIn(0f, 1f)
                            gestureHudType = GestureHudType.VOLUME
                            gestureHudProgress = volumeFraction
                        } else {
                            val activity = context.findActivity()
                            val curWinBrightness = activity?.window?.attributes?.screenBrightness ?: -1f
                            val initial = if (curWinBrightness >= 0f) {
                                curWinBrightness
                            } else {
                                runCatching {
                                    Settings.System.getInt(
                                        context.contentResolver,
                                        Settings.System.SCREEN_BRIGHTNESS,
                                        128
                                    ) / 255f
                                }.getOrDefault(0.5f)
                            }
                            brightnessFraction = initial.coerceIn(0.02f, 1.0f)
                            gestureHudType = GestureHudType.BRIGHTNESS
                            gestureHudProgress = brightnessFraction
                        }
                    },
                    onVerticalEdgeSwipeDelta = { isRightSide, deltaFraction ->
                        if (isRightSide) {
                            val maxVol = audioManager
                                ?.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                                ?.coerceAtLeast(1) ?: 15
                            volumeFraction = (volumeFraction + deltaFraction).coerceIn(0f, 1f)
                            val targetStep = (volumeFraction * maxVol).roundToInt().coerceIn(0, maxVol)
                            if (audioManager != null &&
                                audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) != targetStep
                            ) {
                                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetStep, 0)
                            }
                            gestureHudType = GestureHudType.VOLUME
                            gestureHudProgress = volumeFraction
                        } else {
                            brightnessFraction = (brightnessFraction + deltaFraction).coerceIn(0.02f, 1.0f)
                            hasAdjustedBrightness = true
                            context.findActivity()?.window?.let { win ->
                                val lp = win.attributes
                                lp.screenBrightness = brightnessFraction
                                win.attributes = lp
                            }
                            gestureHudType = GestureHudType.BRIGHTNESS
                            gestureHudProgress = brightnessFraction
                        }
                    },
                    onVerticalEdgeSwipeEnd = {
                        isGestureSwiping = false
                        gestureHudSeq++
                    },
                    modifier = Modifier.fillMaxSize()
                )

                // Split-Screen A/B Monitor Badges
                if (!isPip && config.splitScreenCompare && media != null && !uiState.isResolving) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomCenter)
                            // Lift clear of the seekbar + timestamp row while the HUD is up (they used
                            // to sit right on top of both track ends); drop back down when it hides.
                            .padding(
                                horizontal = 12.dp,
                                vertical = if (effectiveControlsVisible) 96.dp else 12.dp
                            )
                            .testTag("split_ab_badges"),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Surface(
                            color = CinemaOverlayGlass,
                            shape = RoundedCornerShape(50),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)),
                            modifier = Modifier.testTag("split_badge_native")
                        ) {
                            Text(
                                text = "NATIVE ${telemetry.sourceFps.toInt()} FPS",
                                style = MaterialTheme.typography.labelSmall,
                                color = CinemaOverlayInk,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                        Surface(
                            color = CinemaOverlayGlass,
                            shape = RoundedCornerShape(50),
                            border = BorderStroke(1.dp, CinemaCyanAccent.copy(alpha = 0.6f)),
                            modifier = Modifier.testTag("split_badge_flowsync")
                        ) {
                            val flowBadgeFps = if (telemetry.outputFps >= 1f) {
                                telemetry.outputFps.toInt()
                            } else {
                                telemetry.targetFps.toInt()
                            }
                            Text(
                                text = "FLOWSYNC $flowBadgeFps FPS",
                                style = MaterialTheme.typography.labelSmall,
                                color = CinemaOverlayInk,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }
                }

                // Live Subtitle Cue Overlay (respects user font size, bottom offset, and backdrop contrast)
                if (uiState.activeSubtitleCues.isNotEmpty() && !uiState.areSubtitlesDisabled && !uiState.isResolving) {
                    val subStyle = config.subtitleStyle
                    val effectiveBottomPad = if (isPip) {
                        8.dp
                    } else if (effectiveControlsVisible) {
                        maxOf(86, subStyle.bottomPaddingDp + 58).dp
                    } else {
                        subStyle.bottomPaddingDp.dp
                    }
                    val effectiveFontSp = if (isPip) {
                        (subStyle.fontSizeSp * 0.72f).coerceIn(10f, 14f).sp
                    } else {
                        subStyle.fontSizeSp.sp
                    }
                    // User-chosen glyph colour, backing plate opacity and outline all come from
                    // SubtitleStyleConfig, so the captions sheet edits exactly what is drawn here.
                    val subtitleInk = Color(subStyle.textColorArgb)
                    val subtitleShadow = when {
                        subStyle.edgeOutline -> Shadow(
                            color = Color.Black,
                            offset = Offset(1.6f, 1.6f),
                            blurRadius = 0.6f
                        )
                        subStyle.backgroundAlpha < 0.25f -> Shadow(
                            color = Color.Black,
                            offset = Offset(1.5f, 1.5f),
                            blurRadius = 4f
                        )
                        else -> null
                    }
                    Surface(
                        color = Color.Black.copy(alpha = subStyle.backgroundAlpha.coerceIn(0f, 0.95f)),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(
                                start = 20.dp,
                                end = 20.dp,
                                bottom = effectiveBottomPad
                            )
                    ) {
                        Text(
                            text = uiState.activeSubtitleCues.joinToString("\n"),
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontSize = effectiveFontSp,
                                lineHeight = (effectiveFontSp.value * 1.32f).sp,
                                fontWeight = FontWeight.SemiBold,
                                shadow = subtitleShadow
                            ),
                            color = subtitleInk,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                        )
                    }
                }

                // Auto-Resume notification chip (tap to start over from 00:00)
                val resumedMs = uiState.resumedFromMs
                AnimatedVisibility(
                    visible = !isPip && resumedMs != null && resumedMs > 0L && !uiState.isResolving,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(top = if (effectiveControlsVisible) 52.dp else 12.dp, start = 12.dp)
                ) {
                    if (resumedMs != null) {
                        Surface(
                            onClick = {
                                onDismissResumeNotice()
                                onSeekTo(0L)
                            },
                            color = CinemaOverlayGlass,
                            shape = RoundedCornerShape(50),
                            border = BorderStroke(1.dp, CinemaCyanAccent.copy(alpha = 0.55f)),
                            modifier = Modifier.testTag("resumed_from_pill")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.History,
                                    contentDescription = null,
                                    tint = CinemaCyanAccent,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = "${stringResource(R.string.resumed_from_toast, formatTimestamp(resumedMs))} · Restart",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = CinemaOverlayInk,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }

                // Pinch-to-zoom active indicator & 1-tap reset pill
                if (!isPip && uiState.manualZoom > 1.02f && !uiState.isResolving) {
                    Surface(
                        onClick = onResetZoomPan,
                        color = CinemaOverlayGlass,
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)),
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(top = if (effectiveControlsVisible) 50.dp else 10.dp, start = 10.dp)
                            .testTag("reset_zoom_button")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.ZoomOutMap,
                                contentDescription = null,
                                tint = CinemaCyanAccent,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = "${String.format(Locale.US, "%.1f", uiState.manualZoom)}× · Reset",
                                style = MaterialTheme.typography.labelSmall,
                                color = CinemaOverlayInk,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                // Live Monitor Telemetry HUD (top-right corner)
                if (!isPip && config.showTelemetryHud && media != null && !uiState.isResolving) {
                    LiveTelemetryBadge(
                        telemetry = telemetry,
                        config = config,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(
                                // Sit clear of the top bar row so the pill never crowds the ⋮ button.
                                top = if (effectiveControlsVisible) 56.dp else 10.dp,
                                end = if (useLandscapeSidebar && activePanel != null) {
                                    PLAYER_SIDEBAR_WIDTH + 10.dp
                                } else {
                                    10.dp
                                }
                            )
                    )
                }

                // Empty / Loading / Error overlay inside Video Stage
                if (media == null && !uiState.isResolving) {
                    EmptyVideoStageOverlay(
                        errorMessage = uiState.errorMessage,
                        isYouTubeError = uiState.isYouTubeError,
                        onGoHome = onRetryOrOpenHome,
                        onOpenYouTubeVerify = onOpenYouTubeVerify
                    )
                } else if (uiState.isResolving || uiState.isBuffering) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color(0xA60A0B0D)),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(
                                color = CinemaOverlayInk,
                                strokeWidth = 2.5.dp,
                                modifier = Modifier.size(34.dp)
                            )
                            Text(
                                text = if (uiState.isResolving) {
                                    uiState.resolvingMessage.ifBlank { stringResource(R.string.status_resolving_youtube) }
                                } else {
                                    stringResource(R.string.status_buffering)
                                },
                                style = MaterialTheme.typography.labelLarge,
                                color = CinemaOverlayInk
                            )
                        }
                    }
                }

                // Double-tap seek feedback overlay (-5s left / +5s right)
                AnimatedVisibility(
                    visible = doubleTapSeekSide != 0,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier
                        .align(if (doubleTapSeekSide < 0) Alignment.CenterStart else Alignment.CenterEnd)
                        .padding(horizontal = 36.dp)
                ) {
                    DoubleTapSeekPill(deltaMs = doubleTapSeekAccumulatedMs)
                }

                // Vertical swipe HUD overlay (Volume on Right, Brightness on Left)
                val activeGestureType = gestureHudType
                AnimatedVisibility(
                    visible = activeGestureType != null,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier.align(Alignment.Center)
                ) {
                    if (activeGestureType != null) {
                        GestureLevelHud(
                            type = activeGestureType,
                            progress = gestureHudProgress
                        )
                    }
                }

                // A–B loop position badge
                if (!isPip && media != null && uiState.loopMode == LoopMode.AB_LOOP) {
                    AbLoopBadge(
                        startMs = uiState.abLoopStartMs,
                        endMs = uiState.abLoopEndMs,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(top = if (effectiveControlsVisible) 50.dp else 10.dp, start = 12.dp)
                    )
                }

                // Screen lock keeps the frame completely clean and only shows a transient Unlock pill
                AnimatedVisibility(
                    visible = !isPip && uiState.isControlsLocked && media != null,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier
                        .align(if (useLandscapeSidebar) Alignment.TopStart else Alignment.TopEnd)
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Surface(
                        color = CinemaOverlayGlass,
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)),
                        modifier = Modifier.testTag("controls_locked_badge")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Lock,
                                contentDescription = null,
                                tint = CinemaAmberAccent,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = stringResource(R.string.label_controls_locked),
                                style = MaterialTheme.typography.labelSmall,
                                color = CinemaOverlayInk,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                // Interactive Cinema Playback Overlay Controls
                AnimatedVisibility(
                    visible = !isPip && effectiveControlsVisible && media != null,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier.fillMaxSize()
                ) {
                    PlayerControlsOverlay(
                        uiState = uiState,
                        onBack = {
                            if (uiState.isFullscreen) onToggleFullscreen(false) else onBack()
                        },
                        onTogglePlayPause = onTogglePlayPause,
                        onSeekTo = onSeekTo,
                        onSeekBy = onSeekBy,
                        onPlayPrevious = onPlayPreviousInQueue,
                        onPlayNext = onPlayNextInQueue,
                        onOpenQueue = { activePanel = PlayerPanel.QUEUE },
                        onEnterPip = onEnterPip,
                        onSelectQuality = onSelectQuality,
                        onSetPlaybackSpeed = onSetPlaybackSpeed,
                        onSetFullscreenScaleMode = onSetFullscreenScaleMode,
                        onSelectAudioTrack = onSelectAudioTrack,
                        onSelectSubtitleTrack = onSelectSubtitleTrack,
                        onDisableSubtitles = onDisableSubtitles,
                        onPickSubtitleFile = onPickSubtitleFile,
                        onOpenOnlineSubtitles = { activePanel = PlayerPanel.ONLINE_SUBTITLES },
                        onOpenSubtitleSyncStyle = { activePanel = PlayerPanel.CAPTIONS },
                        onLoadOnlineSubtitle = { sub -> onLoadOnlineSubtitle(sub) {} },
                        onOpenSvpSheet = { activePanel = PlayerPanel.SVP_TUNE },
                        onToggleFullscreen = { onToggleFullscreen(!uiState.isFullscreen) },
                        onToggleControlsLock = onToggleControlsLock,
                        onSetLoopMode = onSetLoopMode,
                        onMarkAbLoopStart = onMarkAbLoopStart,
                        onMarkAbLoopEnd = onMarkAbLoopEnd,
                        onClearAbLoop = onClearAbLoop
                    )
                }
            }

            // Child 1: Clean-Room Studio Console beside video in non-fullscreen Landscape, or below video in Portrait
            if (!isEdgeToEdgeStage) {
                val consoleModifier = if (stageBounds.isLandscapeSplit) {
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(
                            top = statusTopDp,
                            bottom = effectiveNavBottomDp,
                            end = navEndDp
                        )
                        .width(stageBounds.consoleWidthDp.dp)
                        .height(stageBounds.consoleHeightDp.dp)
                } else {
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(stageBounds.consoleHeightDp.dp)
                }
                PortraitStudioConsole(
                    uiState = uiState,
                    onUpdateSvpConfig = onUpdateSvpConfig,
                    onOpenSvpSheet = { activePanel = PlayerPanel.SVP_TUNE },
                    onOpenYouTubeVerify = onOpenYouTubeVerify,
                    modifier = consoleModifier
                )
            }

            // Child 2: Landscape fullscreen settings sidebar. It overlays the live interpolated
            // frame instead of covering it with a bottom sheet, so the left ~60% stays previewable.
            val sidebarPanel = activePanel
            AnimatedVisibility(
                visible = useLandscapeSidebar && sidebarPanel != null,
                enter = slideInHorizontally(initialOffsetX = { it }) + fadeIn(),
                exit = slideOutHorizontally(targetOffsetX = { it }) + fadeOut(),
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .width(PLAYER_SIDEBAR_WIDTH)
            ) {
                if (sidebarPanel != null) {
                    Surface(
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                        shape = RoundedCornerShape(topStart = 18.dp, bottomStart = 18.dp),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)),
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("landscape_settings_sidebar")
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(vertical = 10.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 18.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                    Text(
                                        text = stringResource(R.string.label_live_settings),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        text = stringResource(R.string.label_settings_preview_hint),
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                                IconButton(
                                    onClick = { activePanel = null },
                                    modifier = Modifier.testTag("close_settings_sidebar_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Close,
                                        contentDescription = stringResource(R.string.cd_close_settings_sidebar),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            FlowRow(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                PlayerPanel.entries.forEach { panel ->
                                    FilterChip(
                                        selected = sidebarPanel == panel,
                                        onClick = { activePanel = panel },
                                        label = {
                                            Text(
                                                text = panel.label,
                                                style = MaterialTheme.typography.labelSmall
                                            )
                                        },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = MaterialTheme.colorScheme.onSurface,
                                            selectedLabelColor = MaterialTheme.colorScheme.surface,
                                            containerColor = MaterialTheme.colorScheme.surface,
                                            labelColor = MaterialTheme.colorScheme.onSurface
                                        ),
                                        modifier = Modifier.testTag("sidebar_tab_${panel.name.lowercase()}")
                                    )
                                }
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(top = 8.dp)
                            ) {
                                when (sidebarPanel) {
                                    PlayerPanel.SVP_TUNE -> QuickSvpTuneSheet(
                                        config = config,
                                        capabilities = uiState.gpuCapabilities,
                                        onUpdateSvpConfig = onUpdateSvpConfig,
                                        onUpdatePictureTuning = onUpdatePictureTuning,
                                        onResetPictureTuning = onResetPictureTuning,
                                        onSetFullscreenScaleMode = onSetFullscreenScaleMode,
                                        onUpdateAudioEnhancement = onUpdateAudioEnhancement
                                    )
                                    PlayerPanel.AUDIO -> Column(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .verticalScroll(rememberScrollState())
                                            .padding(horizontal = 18.dp)
                                            .padding(bottom = 24.dp)
                                    ) {
                                        AudioEqualizerSection(
                                            config = config.audioEnhancement,
                                            onUpdateAudioEnhancement = onUpdateAudioEnhancement
                                        )
                                    }
                                    PlayerPanel.CAPTIONS -> SubtitleSyncStyleSheet(
                                        style = config.subtitleStyle,
                                        hasExternalSubtitle = uiState.externalSubtitle != null,
                                        onUpdateSubtitleStyle = onUpdateSubtitleStyle,
                                        onResetSubtitleStyle = onResetSubtitleStyle
                                    )
                                    PlayerPanel.ONLINE_SUBTITLES -> Column(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .verticalScroll(rememberScrollState())
                                    ) {
                                        OnlineSubtitleSheetContent(
                                            uiState = uiState,
                                            onSearchTitles = onSearchOnlineSubtitles,
                                            onSelectMatch = onFetchOnlineSubtitlesForMatch,
                                            onClearMatchSelection = onClearOnlineSubtitleMatch,
                                            onLoadOnlineSubtitle = { sub ->
                                                onLoadOnlineSubtitle(sub) { activePanel = null }
                                            },
                                            onLoadSubtitleFromUrl = { url, label ->
                                                onLoadOnlineSubtitleFromUrl(url, label) {
                                                    activePanel = null
                                                }
                                            }
                                        )
                                    }
                                    PlayerPanel.QUEUE -> UpNextQueueSheet(
                                        queue = uiState.upNextQueue,
                                        currentQueueIndex = uiState.currentQueueIndex,
                                        autoPlayQueue = config.autoPlayQueue,
                                        onToggleAutoPlayQueue = { enabled ->
                                            onUpdateSvpConfig { it.copy(autoPlayQueue = enabled) }
                                        },
                                        onPlayIndex = { idx ->
                                            onPlayQueueIndex(idx)
                                            activePanel = null
                                        },
                                        onRemoveIndex = onRemoveFromQueue,
                                        onClearQueue = onClearQueue,
                                        onPickLocalPlaylist = {
                                            activePanel = null
                                            onPickLocalPlaylist()
                                        },
                                        onPlayShowcaseQueue = {
                                            activePanel = null
                                            onPlayShowcaseQueue()
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Screen-lock Unlock affordance (single tap while locked re-reveals it)
            AnimatedVisibility(
                visible = !isPip && media != null && uiState.isControlsLocked && showUnlockButton,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.Center)
            ) {
                Surface(
                    onClick = {
                        showUnlockButton = false
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        onToggleControlsLock()
                    },
                    color = CinemaOverlayGlass,
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(1.dp, CinemaAmberAccent.copy(alpha = 0.55f)),
                    modifier = Modifier.testTag("unlock_controls_button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.LockOpen,
                            contentDescription = null,
                            tint = CinemaAmberAccent,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = stringResource(R.string.btn_unlock_controls),
                            style = MaterialTheme.typography.labelLarge,
                            color = CinemaOverlayInk,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }

    // Portrait / non-fullscreen keep the bottom-sheet presentation; landscape fullscreen uses the sidebar.
    val sheetPanel = if (useLandscapeSidebar || isPip) null else activePanel

    if (sheetPanel == PlayerPanel.SVP_TUNE) {
        ModalBottomSheet(
            onDismissRequest = { activePanel = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            QuickSvpTuneSheet(
                config = config,
                capabilities = uiState.gpuCapabilities,
                onUpdateSvpConfig = onUpdateSvpConfig,
                onUpdatePictureTuning = onUpdatePictureTuning,
                onResetPictureTuning = onResetPictureTuning,
                onSetFullscreenScaleMode = onSetFullscreenScaleMode,
                onUpdateAudioEnhancement = onUpdateAudioEnhancement
            )
        }
    }

    if (sheetPanel == PlayerPanel.AUDIO) {
        ModalBottomSheet(
            onDismissRequest = { activePanel = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 22.dp)
                    .padding(bottom = 28.dp)
            ) {
                AudioEqualizerSection(
                    config = config.audioEnhancement,
                    onUpdateAudioEnhancement = onUpdateAudioEnhancement
                )
            }
        }
    }

    if (sheetPanel == PlayerPanel.ONLINE_SUBTITLES) {
        ModalBottomSheet(
            onDismissRequest = { activePanel = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            OnlineSubtitleSheetContent(
                uiState = uiState,
                onSearchTitles = onSearchOnlineSubtitles,
                onSelectMatch = onFetchOnlineSubtitlesForMatch,
                onClearMatchSelection = onClearOnlineSubtitleMatch,
                onLoadOnlineSubtitle = { sub ->
                    onLoadOnlineSubtitle(sub) { activePanel = null }
                },
                onLoadSubtitleFromUrl = { url, label ->
                    onLoadOnlineSubtitleFromUrl(url, label) { activePanel = null }
                }
            )
        }
    }

    if (sheetPanel == PlayerPanel.CAPTIONS) {
        ModalBottomSheet(
            onDismissRequest = { activePanel = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            SubtitleSyncStyleSheet(
                style = config.subtitleStyle,
                hasExternalSubtitle = uiState.externalSubtitle != null,
                onUpdateSubtitleStyle = onUpdateSubtitleStyle,
                onResetSubtitleStyle = onResetSubtitleStyle
            )
        }
    }

    if (sheetPanel == PlayerPanel.QUEUE) {
        ModalBottomSheet(
            onDismissRequest = { activePanel = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            UpNextQueueSheet(
                queue = uiState.upNextQueue,
                currentQueueIndex = uiState.currentQueueIndex,
                autoPlayQueue = config.autoPlayQueue,
                onToggleAutoPlayQueue = { enabled ->
                    onUpdateSvpConfig { it.copy(autoPlayQueue = enabled) }
                },
                onPlayIndex = { idx ->
                    onPlayQueueIndex(idx)
                    activePanel = null
                },
                onRemoveIndex = onRemoveFromQueue,
                onClearQueue = onClearQueue,
                onPickLocalPlaylist = {
                    activePanel = null
                    onPickLocalPlaylist()
                },
                onPlayShowcaseQueue = {
                    activePanel = null
                    onPlayShowcaseQueue()
                }
            )
        }
    }
}

@Composable
private fun LiveTelemetryBadge(
    telemetry: InterpolationTelemetry,
    config: SvpConfig,
    modifier: Modifier = Modifier
) {
    val isOff = config.targetFpsMode == TargetFpsMode.OFF

    val fpsText = if (isOff) {
        "NATIVE ${String.format(Locale.US, "%.0f", telemetry.sourceFps)} FPS"
    } else {
        "${String.format(Locale.US, "%.0f", telemetry.sourceFps)}→${String.format(Locale.US, "%.0f", telemetry.outputFps)} FPS"
    }

    // One calm line: engine · cadence · cost. A single Text keeps the pill narrow enough to sit in
    // the corner without competing with the picture.
    Surface(
        color = CinemaOverlayGlass,
        shape = RoundedCornerShape(50),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)),
        modifier = modifier.testTag("live_telemetry_hud")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(
                        when {
                            telemetry.sceneCutActive -> CinemaAmberAccent
                            isOff -> CinemaOverlayMuted
                            else -> CinemaCyanAccent
                        }
                    )
            )
            Text(
                text = buildAnnotatedString {
                    withStyle(SpanStyle(color = CinemaOverlayMuted)) {
                        append(telemetry.activeBackendLabel)
                    }
                    append("  ")
                    withStyle(SpanStyle(color = CinemaOverlayInk)) { append(fpsText) }
                    append("  ")
                    withStyle(SpanStyle(color = CinemaOverlayMuted)) {
                        append(String.format(Locale.US, "%.1fms", telemetry.flowComputeMs))
                    }
                },
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

// Internal (not private) so FlowSyncUiSmokeTest can drive the HUD in isolation: the overlay owns no
// player state beyond uiState, so it composes fine without ExoPlayer or a GLSurfaceView.
@Composable
internal fun PlayerControlsOverlay(
    uiState: FlowSyncUiState,
    onBack: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onSeekBy: (Long) -> Unit,
    onPlayPrevious: () -> Unit,
    onPlayNext: () -> Unit,
    onOpenQueue: () -> Unit,
    onEnterPip: () -> Unit,
    onSelectQuality: (QualityOption) -> Unit,
    onSetPlaybackSpeed: (Float) -> Unit,
    onSetFullscreenScaleMode: (VideoScaleMode) -> Unit,
    onSelectAudioTrack: (MediaTrackOption) -> Unit,
    onSelectSubtitleTrack: (MediaTrackOption) -> Unit,
    onDisableSubtitles: () -> Unit,
    onPickSubtitleFile: () -> Unit,
    onOpenOnlineSubtitles: () -> Unit,
    onOpenSubtitleSyncStyle: () -> Unit,
    onLoadOnlineSubtitle: (OnlineSubtitleResult) -> Unit,
    onOpenSvpSheet: () -> Unit,
    onToggleFullscreen: () -> Unit,
    onToggleControlsLock: () -> Unit,
    onSetLoopMode: (LoopMode) -> Unit,
    onMarkAbLoopStart: () -> Unit,
    onMarkAbLoopEnd: () -> Unit,
    onClearAbLoop: () -> Unit
) {
    val media = uiState.currentMedia ?: return
    var showQualityMenu by remember { mutableStateOf(false) }
    var showAudioMenu by remember { mutableStateOf(false) }
    var showSubtitleMenu by remember { mutableStateOf(false) }
    var showScaleMenu by remember { mutableStateOf(false) }
    var showSpeedMenu by remember { mutableStateOf(false) }
    var showLoopMenu by remember { mutableStateOf(false) }
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubPositionMs by remember { mutableFloatStateOf(0f) }
    // Secondary transport actions stay folded away so the HUD reads as back · title · picture.
    var showActionStrip by remember { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current
    val wideLayout = LocalConfiguration.current.screenWidthDp >= 600

    val durationMs = uiState.durationMs.coerceAtLeast(1L)
    val displayPosMs = if (isScrubbing) scrubPositionMs.toLong() else uiState.positionMs
    val subtitlesActive = !uiState.areSubtitlesDisabled && uiState.subtitleTracks.any { it.isSelected }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color.Black.copy(alpha = 0.62f),
                        Color.Black.copy(alpha = 0.10f),
                        Color.Black.copy(alpha = 0.10f),
                        Color.Black.copy(alpha = 0.78f)
                    )
                )
            )
            .then(if (uiState.isFullscreen) Modifier.displayCutoutPadding() else Modifier)
    ) {
        // Top Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.testTag("player_back_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.cd_back),
                    tint = CinemaOverlayInk
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = media.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = CinemaOverlayInk,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = buildString {
                        // "HLS · HLS" reads like a bug; only add the badge when it says something new.
                        if (media.author.isNotBlank() &&
                            !media.author.equals(media.sourceType.badge, ignoreCase = true)
                        ) {
                            append(media.author)
                            append(" · ")
                        }
                        append(media.sourceType.badge)
                        if (uiState.isVerticalVideo) {
                            append(" · Vertical")
                        }
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = CinemaOverlayMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Up-Next Queue button (when a queue is active)
            if (uiState.upNextQueue.isNotEmpty()) {
                IconButton(
                    onClick = onOpenQueue,
                    modifier = Modifier.size(38.dp).testTag("player_queue_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.QueueMusic,
                        contentDescription = stringResource(R.string.cd_open_queue),
                        tint = CinemaCyanAccent,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            // Picture-in-Picture / Miniplayer button (direct access in top-right)
            IconButton(
                onClick = onEnterPip,
                modifier = Modifier.size(38.dp).testTag("player_pip_button")
            ) {
                Icon(
                    imageVector = Icons.Filled.PictureInPictureAlt,
                    contentDescription = stringResource(R.string.cd_enter_pip),
                    tint = CinemaOverlayInk,
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        // Center Transport Controls
        Row(
            modifier = Modifier.align(Alignment.Center),
            horizontalArrangement = Arrangement.spacedBy(if (uiState.upNextQueue.size > 1) 14.dp else 26.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (uiState.upNextQueue.size > 1) {
                IconButton(
                    onClick = onPlayPrevious,
                    enabled = uiState.hasPreviousInQueue,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(CinemaOverlayGlass)
                        .testTag("queue_previous_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.SkipPrevious,
                        contentDescription = stringResource(R.string.queue_previous),
                        tint = if (uiState.hasPreviousInQueue) CinemaOverlayInk else CinemaOverlayMuted.copy(alpha = 0.45f),
                        modifier = Modifier.size(24.dp)
                    )
                }
            }

            IconButton(
                onClick = { onSeekBy(-10_000L) },
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(CinemaOverlayGlass)
                    .testTag("seek_back_button")
            ) {
                Icon(
                    imageVector = Icons.Filled.Replay10,
                    contentDescription = stringResource(R.string.cd_seek_back),
                    tint = CinemaOverlayInk,
                    modifier = Modifier.size(26.dp)
                )
            }

            IconButton(
                onClick = onTogglePlayPause,
                modifier = Modifier
                    .size(62.dp)
                    .clip(CircleShape)
                    .background(CinemaOverlayInk)
                    .testTag("play_pause_button")
            ) {
                Icon(
                    imageVector = if (uiState.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    contentDescription = stringResource(R.string.cd_play_pause),
                    tint = CarbonInk,
                    modifier = Modifier.size(32.dp)
                )
            }

            IconButton(
                onClick = { onSeekBy(10_000L) },
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(CinemaOverlayGlass)
                    .testTag("seek_forward_button")
            ) {
                Icon(
                    imageVector = Icons.Filled.Forward10,
                    contentDescription = stringResource(R.string.cd_seek_forward),
                    tint = CinemaOverlayInk,
                    modifier = Modifier.size(26.dp)
                )
            }

            if (uiState.upNextQueue.size > 1) {
                IconButton(
                    onClick = onPlayNext,
                    enabled = uiState.hasNextInQueue,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(CinemaOverlayGlass)
                        .testTag("queue_next_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.SkipNext,
                        contentDescription = stringResource(R.string.queue_next),
                        tint = if (uiState.hasNextInQueue) CinemaOverlayInk else CinemaOverlayMuted.copy(alpha = 0.45f),
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
        }

        // Bottom Timeline Scrub Bar + Aspect Scale + Speed + Fullscreen
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            Slider(
                value = displayPosMs.toFloat().coerceIn(0f, durationMs.toFloat()),
                onValueChange = {
                    isScrubbing = true
                    scrubPositionMs = it
                },
                onValueChangeFinished = {
                    onSeekTo(scrubPositionMs.toLong())
                    isScrubbing = false
                },
                valueRange = 0f..durationMs.toFloat(),
                colors = SliderDefaults.colors(
                    thumbColor = CinemaOverlayInk,
                    activeTrackColor = CinemaCyanAccent,
                    inactiveTrackColor = Color.White.copy(alpha = 0.25f)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(28.dp)
                    .testTag("playback_seek_slider")
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${formatTimestamp(displayPosMs)} / ${formatTimestamp(uiState.durationMs)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = CinemaOverlayInk,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .padding(end = 8.dp)
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    // Direct Subtitles button
                    Box {
                        IconButton(
                            onClick = { showSubtitleMenu = true },
                            modifier = Modifier.size(36.dp).testTag("subtitles_button")
                        ) {
                            Icon(
                                imageVector = if (subtitlesActive) Icons.Filled.Subtitles else Icons.Outlined.Subtitles,
                                contentDescription = stringResource(R.string.cd_subtitles),
                                tint = if (subtitlesActive) CinemaCyanAccent else CinemaOverlayInk,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        DropdownMenu(
                            expanded = showSubtitleMenu,
                            onDismissRequest = { showSubtitleMenu = false }
                        ) {
                            val isOff = uiState.areSubtitlesDisabled || uiState.subtitleTracks.none { it.isSelected }
                            DropdownMenuItem(
                                text = { Text("Subtitles Off") },
                                trailingIcon = if (isOff) {
                                    {
                                        Icon(
                                            Icons.Filled.Check,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                } else null,
                                onClick = {
                                    showSubtitleMenu = false
                                    onDisableSubtitles()
                                }
                            )
                            uiState.subtitleTracks.forEach { track ->
                                val selected = !uiState.areSubtitlesDisabled && track.isSelected
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text(
                                                text = track.label,
                                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                                            )
                                            if (!track.detail.isNullOrBlank()) {
                                                Text(
                                                    text = track.detail,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                    },
                                    trailingIcon = if (selected) {
                                        {
                                            Icon(
                                                Icons.Filled.Check,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                    } else null,
                                    onClick = {
                                        showSubtitleMenu = false
                                        onSelectSubtitleTrack(track)
                                    }
                                )
                            }
                            if (media.availableSubtitles.isNotEmpty()) {
                                HorizontalDivider()
                                media.availableSubtitles.take(8).forEach { ytSub ->
                                    DropdownMenuItem(
                                        text = {
                                            Column {
                                                Text(text = ytSub.label)
                                                Text(
                                                    text = ytSub.provider,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.tertiary
                                                )
                                            }
                                        },
                                        onClick = {
                                            showSubtitleMenu = false
                                            onLoadOnlineSubtitle(ytSub)
                                        }
                                    )
                                }
                            }
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.btn_search_online_subtitles)) },
                                leadingIcon = {
                                    Icon(
                                        Icons.Filled.CloudDownload,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                },
                                onClick = {
                                    showSubtitleMenu = false
                                    onOpenOnlineSubtitles()
                                },
                                modifier = Modifier.testTag("menu_search_online_subtitles")
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.btn_load_subtitle_file)) },
                                leadingIcon = {
                                    Icon(
                                        Icons.Filled.FolderOpen,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                },
                                onClick = {
                                    showSubtitleMenu = false
                                    onPickSubtitleFile()
                                },
                                modifier = Modifier.testTag("menu_load_subtitle_file")
                            )
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = {
                                    val d = uiState.svpConfig.subtitleStyle.delayMs
                                    val suffix = if (d != 0L) " (${if (d > 0) "+" else ""}${d}ms)" else ""
                                    Text("${stringResource(R.string.menu_subtitle_sync_style)}$suffix")
                                },
                                leadingIcon = {
                                    Icon(
                                        Icons.Filled.Timer,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                },
                                onClick = {
                                    showSubtitleMenu = false
                                    onOpenSubtitleSyncStyle()
                                },
                                modifier = Modifier.testTag("menu_subtitle_sync_style")
                            )
                        }
                    }

                    // Direct Audio Track button
                    Box {
                        val hasMultiAudio = uiState.audioTracks.size > 1
                        IconButton(
                            onClick = { showAudioMenu = true },
                            modifier = Modifier.size(36.dp).testTag("audio_track_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Audiotrack,
                                contentDescription = stringResource(R.string.cd_audio_tracks),
                                tint = if (hasMultiAudio) CinemaCyanAccent else CinemaOverlayInk,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        DropdownMenu(
                            expanded = showAudioMenu,
                            onDismissRequest = { showAudioMenu = false }
                        ) {
                            if (uiState.audioTracks.isEmpty()) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = "Default Audio (Original)",
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    },
                                    enabled = false,
                                    onClick = {}
                                )
                            } else {
                                uiState.audioTracks.forEach { track ->
                                    DropdownMenuItem(
                                        text = {
                                            Column {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                ) {
                                                    Text(
                                                        text = track.label,
                                                        fontWeight = if (track.isSelected) FontWeight.Bold else FontWeight.Normal
                                                    )
                                                    if (track.isOriginal) {
                                                        Surface(
                                                            color = MaterialTheme.colorScheme.primaryContainer,
                                                            shape = RoundedCornerShape(4.dp)
                                                        ) {
                                                            Text(
                                                                text = "ORIGINAL",
                                                                style = MaterialTheme.typography.labelSmall,
                                                                color = MaterialTheme.colorScheme.primary,
                                                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                                            )
                                                        }
                                                    }
                                                }
                                                if (!track.detail.isNullOrBlank()) {
                                                    Text(
                                                        text = track.detail,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                }
                                            }
                                        },
                                        trailingIcon = if (track.isSelected) {
                                            {
                                                Icon(
                                                    Icons.Filled.Check,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.primary
                                                )
                                            }
                                        } else null,
                                        onClick = {
                                            showAudioMenu = false
                                            onSelectAudioTrack(track)
                                        }
                                    )
                                }
                            }
                        }
                    }

                    // Direct Quality Picker (when multiple qualities exist)
                    if (media.availableQualities.size > 1) {
                        Box {
                            Surface(
                                onClick = { showQualityMenu = true },
                                color = CinemaOverlayPill,
                                shape = RoundedCornerShape(6.dp),
                                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)),
                                modifier = Modifier.testTag("quality_selector_button")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.HighQuality,
                                        contentDescription = null,
                                        tint = CinemaOverlayInk,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = media.qualityLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = CinemaOverlayInk
                                    )
                                }
                            }
                            DropdownMenu(
                                expanded = showQualityMenu,
                                onDismissRequest = { showQualityMenu = false }
                            ) {
                                media.availableQualities.forEach { option ->
                                    DropdownMenuItem(
                                        text = {
                                            Text("${option.label}${if (option.fps > 0) " (${option.fps}fps)" else ""}")
                                        },
                                        onClick = {
                                            showQualityMenu = false
                                            onSelectQuality(option)
                                        }
                                    )
                                }
                            }
                        }
                    }

                    // Loop mode: shown directly when bar has room (landscape / wide)
                    if (wideLayout) {
                    Box {
                        val loopActive = uiState.loopMode != LoopMode.OFF
                        Surface(
                            onClick = { showLoopMenu = true },
                            color = CinemaOverlayPill,
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(
                                1.dp,
                                if (loopActive) {
                                    CinemaCyanAccent.copy(alpha = 0.7f)
                                } else {
                                    Color.White.copy(alpha = 0.10f)
                                }
                            ),
                            modifier = Modifier.testTag("toggle_loop_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = if (uiState.loopMode == LoopMode.LOOP_ONE) {
                                        Icons.Filled.RepeatOne
                                    } else {
                                        Icons.Filled.Repeat
                                    },
                                    contentDescription = stringResource(R.string.cd_toggle_loop_mode),
                                    tint = if (loopActive) CinemaCyanAccent else CinemaOverlayInk,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = uiState.loopMode.shortLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = CinemaOverlayInk
                                )
                            }
                        }
                        DropdownMenu(
                            expanded = showLoopMenu,
                            onDismissRequest = { showLoopMenu = false }
                        ) {
                            LoopMode.entries.forEach { mode ->
                                val selected = uiState.loopMode == mode
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = mode.label,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                                        )
                                    },
                                    trailingIcon = if (selected) {
                                        {
                                            Icon(
                                                Icons.Filled.Check,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                    } else null,
                                    onClick = {
                                        showLoopMenu = false
                                        onSetLoopMode(mode)
                                    },
                                    modifier = Modifier.testTag("loop_menu_${mode.name.lowercase()}")
                                )
                            }
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = stringResource(
                                            R.string.menu_loop_set_a,
                                            formatTimestamp(uiState.positionMs)
                                        )
                                    )
                                },
                                onClick = {
                                    showLoopMenu = false
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onMarkAbLoopStart()
                                },
                                modifier = Modifier.testTag("loop_set_a_button")
                            )
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = stringResource(
                                            R.string.menu_loop_set_b,
                                            formatTimestamp(uiState.positionMs)
                                        )
                                    )
                                },
                                onClick = {
                                    showLoopMenu = false
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onMarkAbLoopEnd()
                                },
                                modifier = Modifier.testTag("loop_set_b_button")
                            )
                            if (uiState.abLoopStartMs != null || uiState.abLoopEndMs != null) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.menu_loop_clear_ab)) },
                                    onClick = {
                                        showLoopMenu = false
                                        onClearAbLoop()
                                    },
                                    modifier = Modifier.testTag("loop_clear_ab_button")
                                )
                            }
                        }
                    }
                    }

                    // Aspect + speed are secondary readouts: only shown when the bar has room.
                    if (wideLayout) {
                    // Fullscreen Display Aspect Mode
                    Box {
                        Surface(
                            onClick = { showScaleMenu = true },
                            color = CinemaOverlayPill,
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)),
                            modifier = Modifier.testTag("scale_mode_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.AspectRatio,
                                    contentDescription = stringResource(R.string.cd_scale_mode),
                                    tint = CinemaOverlayInk,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = uiState.svpConfig.fullscreenScaleMode.shortLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = CinemaOverlayInk
                                )
                            }
                        }
                        DropdownMenu(
                            expanded = showScaleMenu,
                            onDismissRequest = { showScaleMenu = false }
                        ) {
                            VideoScaleMode.entries.forEach { mode ->
                                val selected = uiState.svpConfig.fullscreenScaleMode == mode
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = if (mode == VideoScaleMode.STRETCH) "${mode.label} (Default)" else mode.label,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                                        )
                                    },
                                    trailingIcon = if (selected) {
                                        {
                                            Icon(
                                                Icons.Filled.Check,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                    } else null,
                                    onClick = {
                                        showScaleMenu = false
                                        onSetFullscreenScaleMode(mode)
                                    }
                                )
                            }
                        }
                    }

                    Box {
                        Surface(
                            onClick = { showSpeedMenu = true },
                            color = CinemaOverlayPill,
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)),
                            modifier = Modifier.testTag("playback_speed_button")
                        ) {
                            Text(
                                text = "${uiState.playbackSpeed}×",
                                style = MaterialTheme.typography.labelSmall,
                                color = CinemaOverlayInk,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                        DropdownMenu(
                            expanded = showSpeedMenu,
                            onDismissRequest = { showSpeedMenu = false }
                        ) {
                            listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f).forEach { spd ->
                                DropdownMenuItem(
                                    text = { Text("${spd}×") },
                                    onClick = {
                                        showSpeedMenu = false
                                        onSetPlaybackSpeed(spd)
                                    }
                                )
                            }
                        }
                    }

                    }

                    if (uiState.isFullscreen) {
                        IconButton(
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                onToggleControlsLock()
                            },
                            modifier = Modifier.testTag("toggle_lock_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Lock,
                                contentDescription = stringResource(R.string.cd_lock_controls),
                                tint = if (uiState.isControlsLocked) CinemaAmberAccent else CinemaOverlayInk
                            )
                        }
                    }

                    // Settings / sidebar entry point (same panel the top bar used to duplicate)
                    IconButton(
                        onClick = onOpenSvpSheet,
                        modifier = Modifier.testTag("player_svp_settings_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Tune,
                            contentDescription = stringResource(R.string.cd_open_svp_settings),
                            tint = if (!uiState.svpConfig.pictureTuning.isNeutral) CinemaCyanAccent else CinemaOverlayInk
                        )
                    }

                    IconButton(
                        onClick = onToggleFullscreen,
                        modifier = Modifier.testTag("toggle_fullscreen_button")
                    ) {
                        Icon(
                            imageVector = if (uiState.isFullscreen) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen,
                            contentDescription = stringResource(R.string.cd_toggle_fullscreen),
                            tint = CinemaOverlayInk
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AbLoopBadge(
    startMs: Long?,
    endMs: Long?,
    modifier: Modifier = Modifier
) {
    val pending = startMs == null || endMs == null
    Surface(
        color = CinemaOverlayGlass,
        shape = RoundedCornerShape(50),
        border = BorderStroke(1.dp, CinemaCyanAccent.copy(alpha = 0.55f)),
        modifier = modifier.testTag("ab_loop_badge")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.Repeat,
                contentDescription = null,
                tint = CinemaCyanAccent,
                modifier = Modifier.size(13.dp)
            )
            Text(
                text = buildString {
                    append("A ")
                    append(startMs?.let { formatTimestamp(it) } ?: "--:--")
                    append("  ")
                    append("B ")
                    append(endMs?.let { formatTimestamp(it) } ?: "--:--")
                    if (pending) append(" · pick both")
                },
                style = MaterialTheme.typography.labelSmall,
                color = CinemaOverlayInk,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
private fun DoubleTapSeekPill(
    deltaMs: Long,
    modifier: Modifier = Modifier
) {
    val isForward = deltaMs >= 0L
    val absSeconds = (abs(deltaMs) / 1000L).coerceAtLeast(5L)
    val label = if (isForward) "+${absSeconds}s" else "-${absSeconds}s"

    Surface(
        color = CinemaOverlayGlass,
        shape = RoundedCornerShape(50),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)),
        modifier = modifier.testTag("double_tap_seek_feedback")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (!isForward) {
                Icon(
                    imageVector = Icons.Filled.FastRewind,
                    contentDescription = null,
                    tint = CinemaOverlayInk,
                    modifier = Modifier.size(20.dp)
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = CinemaOverlayInk
            )
            if (isForward) {
                Icon(
                    imageVector = Icons.Filled.FastForward,
                    contentDescription = null,
                    tint = CinemaOverlayInk,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
private fun GestureLevelHud(
    type: GestureHudType,
    progress: Float,
    modifier: Modifier = Modifier
) {
    val clamped = progress.coerceIn(0f, 1f)
    val percent = (clamped * 100f).roundToInt().coerceIn(0, 100)
    val icon = when (type) {
        GestureHudType.VOLUME -> if (percent == 0) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp
        GestureHudType.BRIGHTNESS -> if (percent < 35) Icons.Filled.BrightnessLow else Icons.Filled.BrightnessHigh
    }
    val labelRes = when (type) {
        GestureHudType.VOLUME -> R.string.label_gesture_volume
        GestureHudType.BRIGHTNESS -> R.string.label_gesture_brightness
    }

    Surface(
        color = CinemaOverlayGlass,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)),
        modifier = modifier.testTag("gesture_volume_brightness_hud")
    ) {
        Column(
            modifier = Modifier
                .width(172.dp)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = CinemaOverlayInk,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "${stringResource(labelRes)} $percent%",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = CinemaOverlayInk
                )
            }
            LinearProgressIndicator(
                progress = { clamped },
                color = CinemaCyanAccent,
                trackColor = Color.White.copy(alpha = 0.22f),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(5.dp)
                    .clip(RoundedCornerShape(3.dp))
            )
        }
    }
}

@Composable
private fun EmptyVideoStageOverlay(
    errorMessage: String?,
    isYouTubeError: Boolean,
    onGoHome: () -> Unit,
    onOpenYouTubeVerify: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(CinemaStageBlack),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = if (!errorMessage.isNullOrBlank()) "Playback Interrupted" else "No Active Video",
                style = MaterialTheme.typography.titleMedium,
                color = if (!errorMessage.isNullOrBlank()) CinemaSignalAccent else CinemaOverlayInk
            )
            Text(
                text = errorMessage ?: "Pick a showcase film, paste a URL, or open a local video file to begin.",
                style = MaterialTheme.typography.bodySmall,
                color = CinemaOverlayMuted,
                textAlign = TextAlign.Center,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (isYouTubeError) {
                    Button(
                        onClick = onOpenYouTubeVerify,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CinemaOverlayInk,
                            contentColor = CarbonInk
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.testTag("empty_stage_verify_youtube_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.VerifiedUser,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.btn_verify_youtube), fontWeight = FontWeight.SemiBold)
                    }
                } else {
                    Button(
                        onClick = onGoHome,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CinemaOverlayInk,
                            contentColor = CarbonInk
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.testTag("empty_stage_home_button")
                    ) {
                        Text("Browse Streams", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

private fun formatTimestamp(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val hrs = totalSec / 3600L
    val mins = (totalSec % 3600L) / 60L
    val secs = totalSec % 60L
    return if (hrs > 0) {
        String.format(Locale.US, "%d:%02d:%02d", hrs, mins, secs)
    } else {
        String.format(Locale.US, "%02d:%02d", mins, secs)
    }
}
