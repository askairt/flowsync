package com.example.ui

import android.view.Surface
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.AppThemeMode
import com.example.data.AudioEnhancementConfig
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

private data class NavDestination(
    val tab: AppTab,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val tag: String
)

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
    onDismissYouTubeVerify: () -> Unit,
    onRetryAfterYouTubeVerify: () -> Unit,
    onVerifyCapturedMedia: suspend (ResolvedMedia) -> ResolvedMedia?,
    onPlayCapturedYouTubeMedia: (ResolvedMedia) -> Unit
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
                            }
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
    onOpenYouTubeVerify: () -> Unit
) {
    when (uiState.activeTab) {
        AppTab.HOME -> HomeScreen(
            uiState = uiState,
            onUrlChange = onUrlChange,
            onPlayUrl = onPlayUrl,
            onPickLocalVideo = onPickLocalVideo,
            onPickLocalPlaylist = onPickLocalPlaylist,
            onDeleteRecent = onDeleteRecent,
            onPlayShowcaseQueue = onPlayShowcaseQueue,
            onEnqueueItem = onEnqueueItem,
            onOpenEngineLab = { onSelectTab(AppTab.ENGINE) },
            onCycleThemeMode = { onSetThemeMode(uiState.themeMode.next()) }
        )
        AppTab.PLAYER -> PlayerScreen(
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
            onOpenYouTubeVerify = onOpenYouTubeVerify
        )
        AppTab.ENGINE -> EngineLabScreen(
            config = uiState.svpConfig,
            capabilities = uiState.gpuCapabilities,
            themeMode = uiState.themeMode,
            isBenchmarkRunning = uiState.isBenchmarkRunning,
            benchmarkProgressLabel = uiState.benchmarkProgressLabel,
            benchmarkProgress = uiState.benchmarkProgress,
            benchmarkSummary = uiState.benchmarkSummary,
            onSetThemeMode = onSetThemeMode,
            onUpdateConfig = onUpdateSvpConfig,
            onRunBenchmark = onRunHardwareBenchmark,
            onApplyBenchmarkRecommendation = onApplyBenchmarkRecommendation
        )
    }
}
