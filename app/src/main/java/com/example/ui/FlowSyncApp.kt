package com.example.ui

import android.view.Surface
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import com.example.R
import com.example.data.AppThemeMode
import com.example.engine.ClipExportRangeMode
import com.example.data.AudioEnhancementConfig
import com.example.data.DiscoveryCategory
import com.example.data.LocalMediaFile
import com.example.data.GpuCapabilities
import com.example.data.InterpolationTelemetry
import com.example.data.LoopMode
import com.example.data.MediaTrackOption
import com.example.data.OnlineMediaMatch
import com.example.data.OnlineSubtitleResult
import com.example.data.PictureTuningConfig
import com.example.data.QualityOption
import com.example.data.QueueMediaItem
import com.example.data.ResolvedMedia
import com.example.data.SubtitleStyleConfig
import com.example.data.SvpConfig
import com.example.data.VideoScaleMode
import com.example.viewmodel.AppTab
import com.example.viewmodel.FlowSyncUiState
import kotlin.math.abs
import kotlin.math.roundToInt

private data class NavDestination(
    val tab: AppTab,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val tag: String
)

// Docked mini-player geometry (video card + compact ticker banner underneath).
private val MINI_VIDEO_WIDTH = 168.dp
private val MINI_VIDEO_HEIGHT = 94.dp
private val MINI_BANNER_HEIGHT = 34.dp
private val MINI_BOTTOM_PADDING = 8.dp
private val MINI_SIDE_PADDING = 10.dp

private val NAV_ITEMS = listOf(
    NavDestination(AppTab.HOME, R.string.nav_home, Icons.Filled.Home, Icons.Outlined.Home, "nav_home"),
    NavDestination(AppTab.PLAYER, R.string.nav_player, Icons.Filled.PlayCircle, Icons.Outlined.PlayCircle, "nav_player"),
    NavDestination(AppTab.ENGINE, R.string.nav_engine, Icons.Filled.Tune, Icons.Outlined.Tune, "nav_engine")
)

@Composable
fun FlowSyncApp(
    uiState: FlowSyncUiState,
    displayRefreshRates: List<Float>,
    maxDisplayHz: Float,
    onSelectTab: (AppTab) -> Unit,
    onSetThemeMode: (AppThemeMode) -> Unit,
    onUrlChange: (String) -> Unit,
    onPlayUrl: (String, String?) -> Unit,
    onPickLocalVideo: () -> Unit,
    onPickLocalPlaylist: () -> Unit,
    onDeleteRecent: (String) -> Unit,
    onPlayShowcaseQueue: (Int) -> Unit,
    onEnqueueItem: (QueueMediaItem) -> Unit,
    onPlayNextInQueue: () -> Unit,
    onPlayPreviousInQueue: () -> Unit,
    onPlayQueueIndex: (Int) -> Unit,
    onRemoveFromQueue: (Int) -> Unit,
    onClearQueue: () -> Unit,
    onEnterPip: () -> Unit,
    onDismissResumeNotice: () -> Unit,
    onAttachSurface: (Surface) -> Unit,
    onDetachSurface: (Surface?) -> Unit,
    onCapabilitiesDetected: (GpuCapabilities) -> Unit,
    onTelemetryUpdate: (InterpolationTelemetry) -> Unit,
    onTogglePlayPause: () -> Unit,
    onStopAndClosePlayback: () -> Unit = {},
    onSeekTo: (Long) -> Unit,
    onSeekBy: (Long) -> Unit,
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
    onRunHardwareBenchmark: () -> Unit,
    onApplyBenchmarkRecommendation: () -> Unit,
    onUpdateSvpConfig: ((SvpConfig) -> SvpConfig) -> Unit,
    onToggleControlsLock: () -> Unit,
    onSetLoopMode: (LoopMode) -> Unit,
    onMarkAbLoopStart: () -> Unit,
    onMarkAbLoopEnd: () -> Unit,
    onClearAbLoop: () -> Unit,
    onOpenYouTubeVerify: () -> Unit,
    onRefreshCurrentStream: () -> Unit = {},
    onDismissYouTubeVerify: () -> Unit,
    onRetryAfterYouTubeVerify: () -> Unit,
    onVerifyCapturedMedia: suspend (ResolvedMedia) -> ResolvedMedia?,
    onPlayCapturedYouTubeMedia: (ResolvedMedia) -> Unit,
    onSetDiscoveryCategory: (DiscoveryCategory) -> Unit = {},
    onToggleDiscovery: () -> Unit = {},
    onRefreshDiscovery: () -> Unit = {},
    onOpenDiscoverySearch: () -> Unit = {},
    onCloseDiscoverySearch: () -> Unit = {},
    onDiscoveryQueryChange: (String) -> Unit = {},
    onRunDiscoverySearch: () -> Unit = {},
    onNextDiscoveryPage: () -> Unit = {},
    onPreviousDiscoveryPage: () -> Unit = {},
    onAddLocalFolder: () -> Unit = {},
    onRemoveLocalFolder: (String) -> Unit = {},
    onSelectLocalFolder: (String) -> Unit = {},
    onPlayLocalFile: (LocalMediaFile) -> Unit = {},
    onPlayLocalFolder: (List<LocalMediaFile>) -> Unit = {},
    onOpenUpdate: () -> Unit = {},
    onCheckForUpdates: () -> Unit = {},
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
    onDismissUpNext: () -> Unit = {}
) {
    // Handle back press on secondary tabs to return cleanly to Home
    BackHandler(enabled = !uiState.isFullscreen && !uiState.isInPictureInPicture && uiState.activeTab != AppTab.HOME) {
        onSelectTab(AppTab.HOME)
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavRail = maxWidth >= 600.dp
        val showChrome = !uiState.isFullscreen && !uiState.isInPictureInPicture

        // Single unified Scaffold keeps ActiveTabContent (and SvpPlayerSurface / GLSurfaceView)
        // in the exact same composition slot across portrait, landscape, fullscreen, and PiP transitions,
        // preventing MediaCodecVideoRenderer surface tear-down crashes (ERROR_CODE_DECODING_FAILED).
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = if (uiState.isFullscreen || uiState.isInPictureInPicture || uiState.activeTab == AppTab.PLAYER) {
                WindowInsets(0, 0, 0, 0)
            } else {
                WindowInsets.safeDrawing
            },
            bottomBar = {
                if (showChrome && !useNavRail) {
                    Column {
                        HorizontalDivider(
                            thickness = 1.dp,
                            color = MaterialTheme.colorScheme.outlineVariant
                        )
                        NavigationBar(
                            containerColor = MaterialTheme.colorScheme.surface,
                            tonalElevation = 0.dp
                        ) {
                            NAV_ITEMS.forEach { item ->
                                val selected = uiState.activeTab == item.tab
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { onSelectTab(item.tab) },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                            contentDescription = stringResource(item.labelRes)
                                        )
                                    },
                                    label = {
                                        Text(
                                            text = stringResource(item.labelRes),
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                                        )
                                    },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = MaterialTheme.colorScheme.primary,
                                        selectedTextColor = MaterialTheme.colorScheme.onSurface,
                                        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                        indicatorColor = MaterialTheme.colorScheme.primaryContainer
                                    ),
                                    modifier = Modifier.testTag(item.tag)
                                )
                            }
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (showChrome && useNavRail) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface
                    ) {
                        NAV_ITEMS.forEach { item ->
                            val selected = uiState.activeTab == item.tab
                            NavigationRailItem(
                                selected = selected,
                                onClick = { onSelectTab(item.tab) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                        contentDescription = stringResource(item.labelRes)
                                    )
                                },
                                label = {
                                    Text(
                                        text = stringResource(item.labelRes),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                                    )
                                },
                                colors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = MaterialTheme.colorScheme.primary,
                                    selectedTextColor = MaterialTheme.colorScheme.onSurface,
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    indicatorColor = MaterialTheme.colorScheme.primaryContainer
                                ),
                                modifier = Modifier.testTag(item.tag)
                            )
                        }
                    }
                    VerticalDivider(
                        thickness = 1.dp,
                        color = MaterialTheme.colorScheme.outlineVariant
                    )
                }

                // Stable keyed slot guarantees PlayerScreen & GLSurfaceView resize seamlessly without disposal
                key("flowsync_primary_content_slot") {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    ) {
                        // Child 0 stays exactly ActiveTabContent so the player keeps its tree slot.
                        ActiveTabContent(
                            uiState = uiState,
                            displayRefreshRates = displayRefreshRates,
                            maxDisplayHz = maxDisplayHz,
                            onSelectTab = onSelectTab,
                            onSetThemeMode = onSetThemeMode,
                            onUrlChange = onUrlChange,
                            onPlayUrl = onPlayUrl,
                            onPickLocalVideo = onPickLocalVideo,
                            onPickLocalPlaylist = onPickLocalPlaylist,
                            onDeleteRecent = onDeleteRecent,
                            onPlayShowcaseQueue = onPlayShowcaseQueue,
                            onEnqueueItem = onEnqueueItem,
                            onPlayNextInQueue = onPlayNextInQueue,
                            onPlayPreviousInQueue = onPlayPreviousInQueue,
                            onPlayQueueIndex = onPlayQueueIndex,
                            onRemoveFromQueue = onRemoveFromQueue,
                            onClearQueue = onClearQueue,
                            onEnterPip = onEnterPip,
                            onDismissResumeNotice = onDismissResumeNotice,
                            onAttachSurface = onAttachSurface,
                            onDetachSurface = onDetachSurface,
                            onCapabilitiesDetected = onCapabilitiesDetected,
                            onTelemetryUpdate = onTelemetryUpdate,
                            onTogglePlayPause = onTogglePlayPause,
                            onSeekTo = onSeekTo,
                            onSeekBy = onSeekBy,
                            onSelectQuality = onSelectQuality,
                            onSetPlaybackSpeed = onSetPlaybackSpeed,
                            onToggleFullscreen = onToggleFullscreen,
                            onSetFullscreenScaleMode = onSetFullscreenScaleMode,
                            onZoomPanChanged = onZoomPanChanged,
                            onResetZoomPan = onResetZoomPan,
                            onSelectAudioTrack = onSelectAudioTrack,
                            onSelectSubtitleTrack = onSelectSubtitleTrack,
                            onDisableSubtitles = onDisableSubtitles,
                            onPickSubtitleFile = onPickSubtitleFile,
                            onSearchOnlineSubtitles = onSearchOnlineSubtitles,
                            onFetchOnlineSubtitlesForMatch = onFetchOnlineSubtitlesForMatch,
                            onClearOnlineSubtitleMatch = onClearOnlineSubtitleMatch,
                            onLoadOnlineSubtitle = onLoadOnlineSubtitle,
                            onLoadOnlineSubtitleFromUrl = onLoadOnlineSubtitleFromUrl,
                            onUpdateSubtitleStyle = onUpdateSubtitleStyle,
                            onResetSubtitleStyle = onResetSubtitleStyle,
                            onUpdatePictureTuning = onUpdatePictureTuning,
                            onResetPictureTuning = onResetPictureTuning,
                            onUpdateAudioEnhancement = onUpdateAudioEnhancement,
                            onRunHardwareBenchmark = onRunHardwareBenchmark,
                            onApplyBenchmarkRecommendation = onApplyBenchmarkRecommendation,
                            onUpdateSvpConfig = onUpdateSvpConfig,
                            onToggleControlsLock = onToggleControlsLock,
                            onSetLoopMode = onSetLoopMode,
                            onMarkAbLoopStart = onMarkAbLoopStart,
                            onMarkAbLoopEnd = onMarkAbLoopEnd,
                            onClearAbLoop = onClearAbLoop,
                            onOpenYouTubeVerify = {
                                if (uiState.isFullscreen) onToggleFullscreen(false)
                                onOpenYouTubeVerify()
                            },
                            onRefreshCurrentStream = onRefreshCurrentStream,
                            onSetDiscoveryCategory = onSetDiscoveryCategory,
                            onToggleDiscovery = onToggleDiscovery,
                            onRefreshDiscovery = onRefreshDiscovery,
                            onOpenDiscoverySearch = onOpenDiscoverySearch,
                            onCloseDiscoverySearch = onCloseDiscoverySearch,
                            onDiscoveryQueryChange = onDiscoveryQueryChange,
                            onRunDiscoverySearch = onRunDiscoverySearch,
                            onNextDiscoveryPage = onNextDiscoveryPage,
                            onPreviousDiscoveryPage = onPreviousDiscoveryPage,
                            onAddLocalFolder = onAddLocalFolder,
                            onRemoveLocalFolder = onRemoveLocalFolder,
                            onSelectLocalFolder = onSelectLocalFolder,
                            onPlayLocalFile = onPlayLocalFile,
                            onPlayLocalFolder = onPlayLocalFolder,
                            onOpenUpdate = onOpenUpdate,
                            onCheckForUpdates = onCheckForUpdates,
                            onStopAndClosePlayback = onStopAndClosePlayback,
                            onBeginSpeedBoost = onBeginSpeedBoost,
                            onEndSpeedBoost = onEndSpeedBoost,
                            onSkipIntroTo = onSkipIntroTo,
                            onSkipFallbackIntro = onSkipFallbackIntro,
                            onMinimizeToMiniPlayer = onMinimizeToMiniPlayer,
                            onExpandMiniPlayer = onExpandMiniPlayer,
                            onOpenClipExport = onOpenClipExport,
                            onExportClip = onExportClip,
                            onCancelClipExport = onCancelClipExport,
                            onDismissExportState = onDismissExportState,
                            onDismissUpNext = onDismissUpNext
                        )
                    }
                }
            }
        }

        if (uiState.showYouTubeVerifyDialog) {
            YouTubeSignInDialog(
                videoId = uiState.pendingYouTubeVideoId,
                originalUrl = uiState.pendingYouTubeUrl,
                onDismiss = onDismissYouTubeVerify,
                onCookiesSavedRetry = onRetryAfterYouTubeVerify,
                onVerifyCandidate = onVerifyCapturedMedia,
                onStreamCaptured = onPlayCapturedYouTubeMedia
            )
        }
    }
}

@Composable
private fun ActiveTabContent(
    uiState: FlowSyncUiState,
    displayRefreshRates: List<Float>,
    maxDisplayHz: Float,
    onSelectTab: (AppTab) -> Unit,
    onSetThemeMode: (AppThemeMode) -> Unit,
    onUrlChange: (String) -> Unit,
    onPlayUrl: (String, String?) -> Unit,
    onPickLocalVideo: () -> Unit,
    onPickLocalPlaylist: () -> Unit,
    onDeleteRecent: (String) -> Unit,
    onPlayShowcaseQueue: (Int) -> Unit,
    onEnqueueItem: (QueueMediaItem) -> Unit,
    onPlayNextInQueue: () -> Unit,
    onPlayPreviousInQueue: () -> Unit,
    onPlayQueueIndex: (Int) -> Unit,
    onRemoveFromQueue: (Int) -> Unit,
    onClearQueue: () -> Unit,
    onEnterPip: () -> Unit,
    onDismissResumeNotice: () -> Unit,
    onAttachSurface: (Surface) -> Unit,
    onDetachSurface: (Surface?) -> Unit,
    onCapabilitiesDetected: (GpuCapabilities) -> Unit,
    onTelemetryUpdate: (InterpolationTelemetry) -> Unit,
    onTogglePlayPause: () -> Unit,
    onStopAndClosePlayback: () -> Unit = {},
    onSeekTo: (Long) -> Unit,
    onSeekBy: (Long) -> Unit,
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
    onRunHardwareBenchmark: () -> Unit,
    onApplyBenchmarkRecommendation: () -> Unit,
    onUpdateSvpConfig: ((SvpConfig) -> SvpConfig) -> Unit,
    onToggleControlsLock: () -> Unit,
    onSetLoopMode: (LoopMode) -> Unit,
    onMarkAbLoopStart: () -> Unit,
    onMarkAbLoopEnd: () -> Unit,
    onClearAbLoop: () -> Unit,
    onOpenYouTubeVerify: () -> Unit,
    onRefreshCurrentStream: () -> Unit = {},
    onSetDiscoveryCategory: (DiscoveryCategory) -> Unit = {},
    onToggleDiscovery: () -> Unit = {},
    onRefreshDiscovery: () -> Unit = {},
    onOpenDiscoverySearch: () -> Unit = {},
    onCloseDiscoverySearch: () -> Unit = {},
    onDiscoveryQueryChange: (String) -> Unit = {},
    onRunDiscoverySearch: () -> Unit = {},
    onNextDiscoveryPage: () -> Unit = {},
    onPreviousDiscoveryPage: () -> Unit = {},
    onAddLocalFolder: () -> Unit = {},
    onRemoveLocalFolder: (String) -> Unit = {},
    onSelectLocalFolder: (String) -> Unit = {},
    onPlayLocalFile: (LocalMediaFile) -> Unit = {},
    onPlayLocalFolder: (List<LocalMediaFile>) -> Unit = {},
    onOpenUpdate: () -> Unit = {},
    onCheckForUpdates: () -> Unit = {},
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
    onDismissUpNext: () -> Unit = {}
) {
    val isMiniPlayerActive = uiState.activeTab != AppTab.PLAYER && uiState.currentMedia != null && !uiState.isFullscreen
    var miniContainerSize by remember { mutableStateOf(IntSize.Zero) }
    var miniOffsetX by remember { mutableFloatStateOf(0f) }
    var miniDockAtEnd by rememberSaveable { mutableStateOf(false) }
    var isMiniDragging by remember { mutableStateOf(false) }
    val miniScope = rememberCoroutineScope()
    var miniDockAnimJob by remember { mutableStateOf<Job?>(null) }
    val density = LocalDensity.current
    val miniSidePaddingPx = with(density) { MINI_SIDE_PADDING.toPx() }
    val miniVideoWidthPx = with(density) { MINI_VIDEO_WIDTH.toPx() }
    val maxDockXPx = (miniContainerSize.width - miniVideoWidthPx - miniSidePaddingPx * 2f)
        .coerceAtLeast(0f)

    fun settleMiniDock(dockAtEnd: Boolean) {
        miniDockAtEnd = dockAtEnd
        val target = if (dockAtEnd) maxDockXPx else 0f
        miniDockAnimJob?.cancel()
        miniDockAnimJob = miniScope.launch {
            animate(
                initialValue = miniOffsetX,
                targetValue = target,
                animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing)
            ) { value, _ -> miniOffsetX = value }
        }
    }

    LaunchedEffect(maxDockXPx, isMiniPlayerActive, miniDockAtEnd) {
        if (!isMiniDragging && miniContainerSize.width > 0 && isMiniPlayerActive) {
            val target = if (miniDockAtEnd) maxDockXPx else 0f
            if (abs(miniOffsetX - target) > 0.5f) {
                miniDockAnimJob?.cancel()
                miniDockAnimJob = miniScope.launch {
                    animate(
                        initialValue = miniOffsetX,
                        targetValue = target,
                        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing)
                    ) { value, _ -> miniOffsetX = value }
                }
            }
        }
    }

    val miniDockDragModifier = Modifier.pointerInput(maxDockXPx, isMiniPlayerActive) {
        if (!isMiniPlayerActive) return@pointerInput
        detectHorizontalDragGestures(
            onDragStart = {
                isMiniDragging = true
                miniDockAnimJob?.cancel()
            },
            onHorizontalDrag = { change, dragAmount ->
                change.consume()
                miniOffsetX = (miniOffsetX + dragAmount).coerceIn(0f, maxDockXPx)
            },
            onDragCancel = {
                isMiniDragging = false
                settleMiniDock(miniOffsetX > maxDockXPx / 2f)
            },
            onDragEnd = {
                isMiniDragging = false
                settleMiniDock(miniOffsetX > maxDockXPx / 2f)
            }
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { miniContainerSize = it }
    ) {
        // Child 0: persistent PlayerScreen / SvpPlayerSurface slot. It is always composed here so
        // tab switches and the docked mini-player never dispose GLSurfaceView / MediaCodec surfaces.
        val playerSlotModifier = when {
            uiState.activeTab == AppTab.PLAYER -> Modifier.fillMaxSize()
            isMiniPlayerActive -> Modifier
                .zIndex(2f)
                .align(Alignment.BottomStart)
                .offset { IntOffset(miniOffsetX.roundToInt(), 0) }
                .padding(
                    start = MINI_SIDE_PADDING,
                    bottom = MINI_BOTTOM_PADDING + MINI_BANNER_HEIGHT
                )
                .width(MINI_VIDEO_WIDTH)
                .height(MINI_VIDEO_HEIGHT)
                .clip(RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp))
                .testTag("mini_player_video")
                .then(miniDockDragModifier)
            else -> Modifier.size(1.dp)
        }
        PlayerScreen(
            uiState = uiState,
            displayRefreshRates = displayRefreshRates,
            maxDisplayHz = maxDisplayHz,
            onBack = {
                if (uiState.isFullscreen) onToggleFullscreen(false) else onSelectTab(AppTab.HOME)
            },
            onAttachSurface = onAttachSurface,
            onDetachSurface = onDetachSurface,
            onCapabilitiesDetected = onCapabilitiesDetected,
            onTelemetryUpdate = onTelemetryUpdate,
            onTogglePlayPause = onTogglePlayPause,
            onSeekTo = onSeekTo,
            onSeekBy = onSeekBy,
            onPlayNextInQueue = onPlayNextInQueue,
            onPlayPreviousInQueue = onPlayPreviousInQueue,
            onPlayQueueIndex = onPlayQueueIndex,
            onRemoveFromQueue = onRemoveFromQueue,
            onClearQueue = onClearQueue,
            onPickLocalPlaylist = onPickLocalPlaylist,
            onPlayShowcaseQueue = { onPlayShowcaseQueue(0) },
            onEnterPip = onEnterPip,
            onDismissResumeNotice = onDismissResumeNotice,
            onSelectQuality = onSelectQuality,
            onSetPlaybackSpeed = onSetPlaybackSpeed,
            onToggleFullscreen = onToggleFullscreen,
            onSetFullscreenScaleMode = onSetFullscreenScaleMode,
            onZoomPanChanged = onZoomPanChanged,
            onResetZoomPan = onResetZoomPan,
            onSelectAudioTrack = onSelectAudioTrack,
            onSelectSubtitleTrack = onSelectSubtitleTrack,
            onDisableSubtitles = onDisableSubtitles,
            onPickSubtitleFile = onPickSubtitleFile,
            onSearchOnlineSubtitles = onSearchOnlineSubtitles,
            onFetchOnlineSubtitlesForMatch = onFetchOnlineSubtitlesForMatch,
            onClearOnlineSubtitleMatch = onClearOnlineSubtitleMatch,
            onLoadOnlineSubtitle = onLoadOnlineSubtitle,
            onLoadOnlineSubtitleFromUrl = onLoadOnlineSubtitleFromUrl,
            onUpdateSubtitleStyle = onUpdateSubtitleStyle,
            onResetSubtitleStyle = onResetSubtitleStyle,
            onUpdatePictureTuning = onUpdatePictureTuning,
            onResetPictureTuning = onResetPictureTuning,
            onUpdateAudioEnhancement = onUpdateAudioEnhancement,
            onUpdateSvpConfig = onUpdateSvpConfig,
            onToggleControlsLock = onToggleControlsLock,
            onSetLoopMode = onSetLoopMode,
            onMarkAbLoopStart = onMarkAbLoopStart,
            onMarkAbLoopEnd = onMarkAbLoopEnd,
            onClearAbLoop = onClearAbLoop,
            onRetryOrOpenHome = {
                if (uiState.isFullscreen) onToggleFullscreen(false)
                onSelectTab(AppTab.HOME)
            },
            onOpenYouTubeVerify = onOpenYouTubeVerify,
            onRefreshCurrentStream = onRefreshCurrentStream,
            onStopAndClosePlayback = onStopAndClosePlayback,
            onBeginSpeedBoost = onBeginSpeedBoost,
            onEndSpeedBoost = onEndSpeedBoost,
            onSkipIntroTo = onSkipIntroTo,
            onSkipFallbackIntro = onSkipFallbackIntro,
            onMinimizeToMiniPlayer = onMinimizeToMiniPlayer,
            onExpandMiniPlayer = onExpandMiniPlayer,
            onOpenClipExport = onOpenClipExport,
            onExportClip = onExportClip,
            onCancelClipExport = onCancelClipExport,
            onDismissExportState = onDismissExportState,
            onDismissUpNext = onDismissUpNext,
            miniPlayerMode = isMiniPlayerActive,
            miniPlayerDockedAtEnd = miniDockAtEnd,
            modifier = playerSlotModifier
        )

        // Child 1: active non-player tab content overlays the mini player dock area.
        if (uiState.activeTab == AppTab.HOME) {
            Box(modifier = Modifier.fillMaxSize()) {
                HomeScreen(
                    uiState = uiState,
                    onUrlChange = onUrlChange,
                    onPlayUrl = onPlayUrl,
                    onPickLocalVideo = onPickLocalVideo,
                    onPickLocalPlaylist = onPickLocalPlaylist,
                    onDeleteRecent = onDeleteRecent,
                    onSetDiscoveryCategory = onSetDiscoveryCategory,
                    onToggleDiscovery = onToggleDiscovery,
                    onRefreshDiscovery = onRefreshDiscovery,
                    onOpenDiscoverySearch = onOpenDiscoverySearch,
                    onCloseDiscoverySearch = onCloseDiscoverySearch,
                    onDiscoveryQueryChange = onDiscoveryQueryChange,
                    onRunDiscoverySearch = onRunDiscoverySearch,
                    onNextDiscoveryPage = onNextDiscoveryPage,
                    onPreviousDiscoveryPage = onPreviousDiscoveryPage,
                    onAddLocalFolder = onAddLocalFolder,
                    onRemoveLocalFolder = onRemoveLocalFolder,
                    onSelectLocalFolder = onSelectLocalFolder,
                    onPlayLocalFile = onPlayLocalFile,
                    onPlayLocalFolder = onPlayLocalFolder,
                    onOpenUpdate = onOpenUpdate,
                    onOpenEngineLab = { onSelectTab(AppTab.ENGINE) },
                    onCycleThemeMode = { onSetThemeMode(uiState.themeMode.next()) }
                )
            }
        }
        if (uiState.activeTab == AppTab.ENGINE) {
            Box(modifier = Modifier.fillMaxSize()) {
                EngineLabScreen(
                    config = uiState.svpConfig,
                    capabilities = uiState.gpuCapabilities,
                    codecCapabilities = uiState.codecCapabilities,
                    themeMode = uiState.themeMode,
                    isBenchmarkRunning = uiState.isBenchmarkRunning,
                    benchmarkProgressLabel = uiState.benchmarkProgressLabel,
                    benchmarkProgress = uiState.benchmarkProgress,
                    benchmarkSummary = uiState.benchmarkSummary,
                    onSetThemeMode = onSetThemeMode,
                    onUpdateConfig = onUpdateSvpConfig,
                    onRunBenchmark = onRunHardwareBenchmark,
                    onApplyBenchmarkRecommendation = onApplyBenchmarkRecommendation,
                    isCheckingForUpdates = uiState.isCheckingForUpdates,
                    availableUpdateVersion = uiState.availableUpdate?.latestVersion,
                    onCheckForUpdates = { onCheckForUpdates() }
                )
            }
        }

        // Compact "Now playing" ticker banner sits directly below the docked mini-player video.
        // Both follow the same dock offset so the pair can be dragged to the left or right edge.
        if (isMiniPlayerActive) {
            val activeMedia = uiState.currentMedia
            UnifiedMiniPlayerBanner(
                media = activeMedia,
                isPlaying = uiState.isPlaying,
                isBuffering = uiState.isBuffering,
                onTogglePlayPause = onTogglePlayPause,
                onStopAndClosePlayback = onStopAndClosePlayback,
                onExpandMiniPlayer = onExpandMiniPlayer,
                modifier = Modifier
                    .zIndex(2f)
                    .align(Alignment.BottomStart)
                    .offset { IntOffset(miniOffsetX.roundToInt(), 0) }
                    .padding(start = MINI_SIDE_PADDING, bottom = MINI_BOTTOM_PADDING)
                    .width(MINI_VIDEO_WIDTH)
                    .height(MINI_BANNER_HEIGHT)
                    .then(miniDockDragModifier)
            )
        }
    }
}

/**
 * Compact "Now playing" ticker banner shown directly below the docked mini-player video.
 * Single-line marquee text scrolls the status + title like a ticker; play/pause and stop controls
 * stay pinned on the right. Tapping expands back to the full Player tab; dragging docks the pair.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun UnifiedMiniPlayerBanner(
    media: ResolvedMedia,
    isPlaying: Boolean,
    isBuffering: Boolean,
    onTogglePlayPause: () -> Unit,
    onStopAndClosePlayback: () -> Unit,
    onExpandMiniPlayer: () -> Unit,
    modifier: Modifier = Modifier
) {
    val statusText = if (isBuffering) {
        stringResource(R.string.label_now_playing_buffering)
    } else {
        stringResource(R.string.label_now_playing)
    }
    Surface(
        shape = RoundedCornerShape(bottomStart = 12.dp, bottomEnd = 12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        tonalElevation = 3.dp,
        shadowElevation = 5.dp,
        modifier = modifier
            .clip(RoundedCornerShape(bottomStart = 12.dp, bottomEnd = 12.dp))
            .clickable(onClick = onExpandMiniPlayer)
            .testTag("now_playing_mini_bar")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 8.dp, end = 2.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(
                        if (isBuffering) {
                            MaterialTheme.colorScheme.tertiary
                        } else {
                            MaterialTheme.colorScheme.primary
                        }
                    )
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = "$statusText  ·  ${media.title}",
                style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.5.sp),
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier
                    .weight(1f)
                    .basicMarquee(
                        iterations = Int.MAX_VALUE,
                        initialDelayMillis = 1400,
                        repeatDelayMillis = 900,
                        velocity = 26.dp
                    )
                    .testTag("mini_bar_ticker")
            )
            IconButton(
                onClick = onTogglePlayPause,
                modifier = Modifier
                    .size(28.dp)
                    .testTag("mini_bar_play_pause")
            ) {
                if (isBuffering) {
                    CircularProgressIndicator(
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(14.dp)
                    )
                } else {
                    Icon(
                        imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = stringResource(R.string.cd_play_pause),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            IconButton(
                onClick = onStopAndClosePlayback,
                modifier = Modifier
                    .size(28.dp)
                    .testTag("mini_player_close")
            ) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = stringResource(R.string.action_close),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(15.dp)
                )
            }
        }
    }
}
