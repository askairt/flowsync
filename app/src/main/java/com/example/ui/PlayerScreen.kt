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
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.ui.input.pointer.pointerInput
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
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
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
import androidx.compose.ui.zIndex
import com.example.R
import com.example.data.AudioEnhancementConfig
import com.example.data.ChapterSkip
import com.example.data.GpuCapabilities
import com.example.data.InterpolationTelemetry
import com.example.data.LoopMode
import com.example.data.MediaTrackOption
import com.example.data.OnlineMediaMatch
import com.example.data.OnlineSubtitleResult
import com.example.data.PictureTuningConfig
import com.example.data.QualityOption
import com.example.data.StreamSourceType
import com.example.data.SubtitleStyleConfig
import com.example.data.SvpConfig
import com.example.data.TargetFpsMode
import com.example.data.VideoScaleMode
import com.example.engine.ClipExportRangeMode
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
import com.example.viewmodel.ClipExportUiState
import com.example.viewmodel.FlowSyncUiState
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

internal enum class GestureHudType {
    VOLUME,
    BRIGHTNESS
}

/** Panels rendered either as a bottom sheet (portrait) or a right-hand sidebar (landscape fullscreen). */
private enum class PlayerPanel(val label: String) {
    SVP_TUNE("Motion"),
    VISUAL("Display"),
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
    onRefreshCurrentStream: () -> Unit = {},
    onStopAndClosePlayback: () -> Unit = {},
    onBeginSpeedBoost: () -> Unit = {},
    onEndSpeedBoost: () -> Unit = {},
    onSkipIntroTo: (Long) -> Unit = {},
    onSkipFallbackIntro: () -> Unit = {},
    onMinimizeToMiniPlayer: () -> Unit = {},
    onExpandMiniPlayer: () -> Unit = {},
    onOpenClipExport: () -> Unit = {},
    onExportClip: (ClipExportRangeMode, Int, Long, Long) -> Unit = { _, _, _, _ -> },
    onCancelClipExport: () -> Unit = {},
    onDismissExportState: () -> Unit = {},
    onDismissUpNext: () -> Unit = {},
    miniPlayerMode: Boolean = false,
    miniPlayerDockedAtEnd: Boolean = false,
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

    // Portrait drag-down minimize: the stage follows the finger, then eases/shrinks into the
    // docked mini-player card before the tab switches.
    val minimizeScope = rememberCoroutineScope()
    var minimizeDragDy by remember { mutableFloatStateOf(0f) }
    var isMinimizeCollapsing by remember { mutableStateOf(false) }
    val minimizeCollapse = remember { Animatable(0f) }
    var minimizeCancelJob by remember { mutableStateOf<Job?>(null) }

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

        val isEdgeToEdgeStage = miniPlayerMode || isPip || (uiState.isFullscreen && (!orientationMismatch || orientationWaitTimedOut))
        val activeScaleMode = if (isPip) {
            VideoScaleMode.FIT
        } else if (uiState.isFullscreen) {
            config.fullscreenScaleMode
        } else {
            VideoScaleMode.FIT
        }

        val effectiveNavBottomDp = if (maxWidth >= 600.dp) navBottomDp else 0.dp
        val stageBounds = if (miniPlayerMode) {
            PlayerStageBounds(
                isLandscapeSplit = false,
                stageWidthDp = maxWidth.value,
                stageHeightDp = maxHeight.value,
                consoleWidthDp = maxWidth.value,
                consoleHeightDp = 0f
            )
        } else {
            computePlayerStageBounds(
                totalWidthDp = maxWidth.value,
                totalHeightDp = maxHeight.value,
                statusTopDp = statusTopDp.value,
                navBottomDp = effectiveNavBottomDp.value,
                isFullscreen = isEdgeToEdgeStage,
                isVerticalVideo = uiState.isVerticalVideo
            )
        }

        val videoStageModifier = when {
            miniPlayerMode || isEdgeToEdgeStage -> {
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

        val maxHeightPx = with(LocalDensity.current) { maxHeight.toPx() }
        val contentWidthPx = with(LocalDensity.current) { maxWidth.toPx() }
        // Single persistent root Box keeps VideoStage / SvpPlayerSurface in slot 0 across
        // portrait, non-fullscreen landscape, and fullscreen transitions without tearing down GLSurfaceView.
        Box(modifier = Modifier.fillMaxSize()) {
            // Child 0: Video Stage Container. Only this stage follows the drag-down minimize gesture;
            // the Studio console and the rest of the player page stay put underneath.
            Box(
                modifier = videoStageModifier
                    .zIndex(if (!uiState.isFullscreen && !isEdgeToEdgeStage) 1f else 0f)
                    .graphicsLayer {
                        if (!miniPlayerMode) {
                            val dragPx = minimizeDragDy
                            val dragProgress = (dragPx / 90.dp.toPx()).coerceIn(0f, 1f)
                            val collapseProgress = if (isMinimizeCollapsing) minimizeCollapse.value else 0f
                            val startScale = 1f - 0.12f * dragProgress
                            val startTransY = dragPx * 0.55f
                            // Full-collapse target: the stage rect lands on the mini-player video slot
                            // (168x94dp, 10dp from the docked edge, 42dp above the content bottom =
                            // 8dp bottom pad + 34dp ticker banner, flush with the banner) for a seamless handoff.
                            val targetScale = if (size.width > 0f) {
                                (168.dp.toPx() / size.width)
                            } else {
                                0.4f
                            }
                            val targetTransX = if (miniPlayerDockedAtEnd) {
                                (contentWidthPx - 10.dp.toPx() - 168.dp.toPx()).coerceAtLeast(0f)
                            } else {
                                10.dp.toPx()
                            }
                            val targetTransY = (maxHeightPx - 8.dp.toPx() - 34.dp.toPx() -
                                94.dp.toPx()) - statusTopDp.toPx()
                            val sc = startScale + (targetScale - startScale) * collapseProgress
                            scaleX = sc
                            scaleY = sc
                            translationX = targetTransX * collapseProgress
                            translationY = startTransY + (targetTransY - startTransY) * collapseProgress
                            transformOrigin = TransformOrigin(0f, 0f)
                        }
                    }
                    .background(CinemaStageBlack)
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
                    hdrSource = uiState.isHdrSource,
                    videoColorMetadata = uiState.videoColorMetadata,
                    hdrPassthroughActive = uiState.svpConfig.videoEnhance.hdrOutputMode ==
                        com.example.data.HdrOutputMode.HDR_PASSTHROUGH &&
                        com.example.engine.CodecCapabilities.canUseHdrPassthrough(
                            sdkInt = android.os.Build.VERSION.SDK_INT,
                            panelSupportsHdr = uiState.codecCapabilities.panelSupportsHdr,
                            sourceIsHdr = uiState.videoColorMetadata.isHdr
                        ),
                    isPlaying = uiState.isPlaying && !uiState.isSpeedBoostActive,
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
                    gesturesEnabled = !uiState.isControlsLocked && !miniPlayerMode,
                    onSingleTap = {
                        if (miniPlayerMode) {
                            onExpandMiniPlayer()
                        } else if (uiState.isControlsLocked) {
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
                    onSpeedBoostStart = onBeginSpeedBoost,
                    onSpeedBoostEnd = onEndSpeedBoost,
                    onMinimizeGesture = {
                        if (!miniPlayerMode && !uiState.isFullscreen && uiState.currentMedia != null &&
                            !isMinimizeCollapsing
                        ) {
                            minimizeCancelJob?.cancel()
                            isMinimizeCollapsing = true
                            minimizeScope.launch {
                                minimizeCollapse.snapTo(0f)
                                minimizeCollapse.animateTo(
                                    targetValue = 1f,
                                    animationSpec = tween(
                                        durationMillis = 280,
                                        easing = FastOutSlowInEasing
                                    )
                                )
                                onMinimizeToMiniPlayer()
                                minimizeDragDy = 0f
                                isMinimizeCollapsing = false
                                minimizeCollapse.snapTo(0f)
                            }
                        }
                    },
                    onMinimizeDragUpdate = { dy ->
                        if (!miniPlayerMode && !isMinimizeCollapsing) {
                            minimizeCancelJob?.cancel()
                            minimizeDragDy = dy.coerceAtLeast(0f)
                        }
                    },
                    onMinimizeDragCancel = {
                        if (!miniPlayerMode && !isMinimizeCollapsing) {
                            minimizeCancelJob?.cancel()
                            minimizeCancelJob = minimizeScope.launch {
                                animate(
                                    initialValue = minimizeDragDy,
                                    targetValue = 0f,
                                    animationSpec = tween(
                                        durationMillis = 180,
                                        easing = FastOutSlowInEasing
                                    )
                                ) { value, _ ->
                                    minimizeDragDy = value
                                }
                            }
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )

                if (!miniPlayerMode) {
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
                        onOpenYouTubeVerify = onOpenYouTubeVerify,
                        onRefreshStream = onRefreshCurrentStream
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

                // Long-press 2× speed boost pill
                if (!isPip && uiState.isSpeedBoostActive && media != null) {
                    SpeedBoostPill(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 14.dp)
                    )
                }

                // Smart Skip Intro / configurable fallback quick-skip pill (non-YouTube only, auto-hides after 5s)
                if (!isPip &&
                    media != null &&
                    media.sourceType != StreamSourceType.YOUTUBE &&
                    !uiState.isResolving &&
                    !uiState.isControlsLocked
                ) {
                    val chapterSuggestion = uiState.skipIntroSuggestion
                    val fallbackTarget = if (chapterSuggestion == null) {
                        ChapterSkip.fallbackTargetMs(
                            fallbackSeconds = config.skipIntroFallbackSeconds,
                            positionMs = uiState.positionMs,
                            durationMs = uiState.durationMs,
                            chapters = uiState.chapters
                        )
                    } else null
                    val activeSkipKey = when {
                        chapterSuggestion != null -> "${media.originalUrl}|ch|${chapterSuggestion.targetMs}"
                        fallbackTarget != null -> "${media.originalUrl}|fb"
                        else -> null
                    }
                    var skipAutoHidden by remember(activeSkipKey) { mutableStateOf(false) }
                    LaunchedEffect(activeSkipKey) {
                        if (activeSkipKey != null) {
                            skipAutoHidden = false
                            delay(5_000L)
                            skipAutoHidden = true
                        }
                    }
                    if (!skipAutoHidden && chapterSuggestion != null) {
                        SkipIntroPill(
                            label = chapterSuggestion.label,
                            onClick = { onSkipIntroTo(chapterSuggestion.targetMs) },
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(
                                    end = 12.dp,
                                    bottom = if (effectiveControlsVisible) 96.dp else 14.dp
                                )
                        )
                    } else if (!skipAutoHidden && fallbackTarget != null) {
                        SkipIntroPill(
                            label = "Skip Intro",
                            onClick = onSkipFallbackIntro,
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(
                                    end = 12.dp,
                                    bottom = if (effectiveControlsVisible) 96.dp else 14.dp
                                )
                        )
                    }
                }

                // Netflix-style Up Next countdown in the final 10 seconds
                val upNextCountdown = uiState.upNextCountdownSeconds
                if (!isPip && upNextCountdown != null && media != null && !uiState.isControlsLocked) {
                    val nextItem = uiState.upNextQueue.getOrNull(uiState.currentQueueIndex + 1)
                    if (nextItem != null) {
                        UpNextCountdownCard(
                            title = nextItem.title,
                            seconds = upNextCountdown,
                            onPlayNow = onPlayNextInQueue,
                            onCancel = onDismissUpNext,
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(
                                    end = 12.dp,
                                    bottom = if (effectiveControlsVisible) 104.dp else 28.dp
                                )
                        )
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
                        onClearAbLoop = onClearAbLoop,
                        onOpenClipExport = onOpenClipExport
                    )
                }
                }
            }

            // Child 1: Clean-Room Studio Console beside video in non-fullscreen Landscape, or below video in Portrait
            if (!isEdgeToEdgeStage && !miniPlayerMode) {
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
                    onRefreshStream = onRefreshCurrentStream,
                    modifier = consoleModifier
                )
            }

            // Child 2: Landscape fullscreen settings sidebar. It overlays the live interpolated
            // frame instead of covering it with a bottom sheet, so the left ~60% stays previewable.
            val sidebarPanel = activePanel
            AnimatedVisibility(
                visible = !miniPlayerMode && useLandscapeSidebar && sidebarPanel != null,
                enter = slideInHorizontally(initialOffsetX = { it }) + fadeIn(),
                exit = slideOutHorizontally(targetOffsetX = { it }) + fadeOut(),
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .width(PLAYER_SIDEBAR_WIDTH)
            ) {
                if (sidebarPanel != null) {
                    Surface(
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.75f),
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
                            // Scrollable tab row: six tabs never wrap or squeeze on narrow landscape
                            // phones, and the active tab stays reachable by drag.
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState())
                                    .padding(horizontal = 14.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                PlayerPanel.entries.forEach { panel ->
                                    FilterChip(
                                        selected = sidebarPanel == panel,
                                        onClick = { activePanel = panel },
                                        label = {
                                            Text(
                                                text = panel.label,
                                                style = MaterialTheme.typography.labelSmall,
                                                maxLines = 1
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
                                        onUpdateAudioEnhancement = onUpdateAudioEnhancement,
                                        section = TuneSection.MOTION
                                    )
                                    PlayerPanel.VISUAL -> QuickSvpTuneSheet(
                                        config = config,
                                        capabilities = uiState.gpuCapabilities,
                                        onUpdateSvpConfig = onUpdateSvpConfig,
                                        onUpdatePictureTuning = onUpdatePictureTuning,
                                        onResetPictureTuning = onResetPictureTuning,
                                        onSetFullscreenScaleMode = onSetFullscreenScaleMode,
                                        onUpdateAudioEnhancement = onUpdateAudioEnhancement,
                                        section = TuneSection.DISPLAY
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
                visible = !miniPlayerMode && !isPip && media != null && uiState.isControlsLocked && showUnlockButton,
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
    val sheetPanel = if (useLandscapeSidebar || isPip || miniPlayerMode) null else activePanel

    // Portrait has no sidebar tabs, so the sheet carries its own Motion | Display switch.
    var tuneSection by remember { mutableStateOf(TuneSection.MOTION) }
    if (sheetPanel == PlayerPanel.SVP_TUNE || sheetPanel == PlayerPanel.VISUAL) {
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
                onUpdateAudioEnhancement = onUpdateAudioEnhancement,
                section = tuneSection,
                onSelectSection = { tuneSection = it }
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

    val exportState = uiState.exportState
    if (!miniPlayerMode && exportState !is ClipExportUiState.Idle) {
        ModalBottomSheet(
            onDismissRequest = {
                if (exportState is ClipExportUiState.Running) onCancelClipExport() else onDismissExportState()
            },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            ClipExportSheetContent(
                state = exportState,
                onCancel = onCancelClipExport,
                onDismiss = onDismissExportState,
                durationMs = uiState.durationMs,
                positionMs = uiState.positionMs,
                abStartMs = uiState.abLoopStartMs,
                abEndMs = uiState.abLoopEndMs,
                onConfirm = { choice ->
                    onExportClip(choice.mode, choice.outputFps, choice.customStartMs, choice.customDurationMs)
                }
            )
        }
    }
}
