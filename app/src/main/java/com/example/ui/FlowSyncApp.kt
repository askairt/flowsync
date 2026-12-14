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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.AppThemeMode
import com.example.data.GpuCapabilities
import com.example.data.InterpolationTelemetry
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
import com.example.ui.components.AppGlassNav
import com.example.ui.components.GlassNavItem
import com.example.ui.components.appBackdrop
import com.example.ui.components.rememberAppBackdrop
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
    onRunHardwareBenchmark: () -> Unit,
    onApplyBenchmarkRecommendation: () -> Unit,
    onUpdateSvpConfig: ((SvpConfig) -> SvpConfig) -> Unit,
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

        val navItems = NAV_ITEMS.map { item ->
            GlassNavItem(
                label = stringResource(item.labelRes),
                icon = item.unselectedIcon,
                selectedIcon = item.selectedIcon,
                tag = item.tag
            )
        }
        val activeIndex = NAV_ITEMS.indexOfFirst { it.tab == uiState.activeTab }.coerceAtLeast(0)
        val navBackdrop = rememberAppBackdrop()
        // Sample the page behind the pill only when it can show through. Wrapping
        // the live video surface in a graphics layer is never worth the risk, so
        // the player tab falls back to the flat frosted surface.
        val sampleNavBackdrop = showChrome && uiState.activeTab != AppTab.PLAYER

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
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 10.dp),
                        contentAlignment = Alignment.BottomCenter
                    ) {
                        AppGlassNav(
                            items = navItems,
                            activeIndex = activeIndex,
                            onSelect = { onSelectTab(NAV_ITEMS[it].tab) },
                            modifier = Modifier.fillMaxWidth(),
                            backdrop = if (sampleNavBackdrop) navBackdrop else null
                        )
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
                    AppGlassNav(
                        items = navItems,
                        activeIndex = activeIndex,
                        onSelect = { onSelectTab(NAV_ITEMS[it].tab) },
                        backdrop = if (sampleNavBackdrop) navBackdrop else null,
                        vertical = true,
                        modifier = Modifier
                            .align(Alignment.CenterVertically)
                            .padding(12.dp)
                    )
                }

                // Stable keyed slot guarantees PlayerScreen & GLSurfaceView resize seamlessly without disposal
                key("flowsync_primary_content_slot") {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .then(if (sampleNavBackdrop) Modifier.appBackdrop(navBackdrop) else Modifier)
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
                            onRunHardwareBenchmark = onRunHardwareBenchmark,
                            onApplyBenchmarkRecommendation = onApplyBenchmarkRecommendation,
                            onUpdateSvpConfig = onUpdateSvpConfig,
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
    onRunHardwareBenchmark: () -> Unit,
    onApplyBenchmarkRecommendation: () -> Unit,
    onUpdateSvpConfig: ((SvpConfig) -> SvpConfig) -> Unit,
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
            onUpdateSvpConfig = onUpdateSvpConfig,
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
