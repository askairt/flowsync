package com.example

import android.Manifest
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.provider.Settings
import android.util.Rational
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.annotation.RequiresApi
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.AppUpdateChecker
import com.example.data.AppUpdateDownloadState
import com.example.data.TargetFpsMode
import com.example.engine.neural.NeuralBackendManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.io.File
import com.example.stream.ExternalIntentParser
import com.example.stream.LocalLibraryScanner
import com.example.ui.AppUpdateDialog
import com.example.ui.FlowSyncApp
import com.example.ui.theme.FlowSyncTheme
import com.example.viewmodel.AppTab
import com.example.viewmodel.FlowSyncUiState
import com.example.viewmodel.FlowSyncViewModel

class MainActivity : ComponentActivity() {

    companion object {
        private const val ACTION_PIP_TOGGLE_PLAY = "com.example.ACTION_PIP_TOGGLE_PLAY"
        private const val ACTION_PIP_NEXT = "com.example.ACTION_PIP_NEXT"
        private const val ACTION_PIP_PREVIOUS = "com.example.ACTION_PIP_PREVIOUS"
    }

    private val viewModel: FlowSyncViewModel by viewModels()

    private val pipActionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                ACTION_PIP_TOGGLE_PLAY -> viewModel.togglePlayPause()
                ACTION_PIP_NEXT -> viewModel.playNextInQueue()
                ACTION_PIP_PREVIOUS -> viewModel.playPreviousInQueue()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        registerPipReceiver()
        // Load optional TFLite models (assets/models/*.tflite) in the background; absent models
        // leave the proven GPU/CPU pipelines untouched (see NeuralBackendManager).
        NeuralBackendManager.warmUp(application)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT
            ),
            navigationBarStyle = SystemBarStyle.light(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT
            )
        )
        handleIncomingIntent(intent)

        setContent {
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            val systemInDarkTheme = isSystemInDarkTheme()
            val isDarkTheme = uiState.themeMode.isDark(systemInDarkTheme)
            var askedNotificationPermission by rememberSaveable { mutableStateOf(false) }
            var showUpdateDialog by rememberSaveable { mutableStateOf(false) }

            // Runtime POST_NOTIFICATIONS launcher for Android 13+ background media controls
            val notificationPermissionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestPermission()
            ) { /* Granted or denied gracefully; playback always works either way */ }

            LaunchedEffect(uiState.svpConfig.backgroundAudioEnabled, uiState.isPlaying) {
                if (
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    uiState.svpConfig.backgroundAudioEnabled &&
                    uiState.isPlaying &&
                    !askedNotificationPermission
                ) {
                    val granted = ContextCompat.checkSelfPermission(
                        this@MainActivity,
                        Manifest.permission.POST_NOTIFICATIONS
                    ) == PackageManager.PERMISSION_GRANTED
                    if (!granted) {
                        askedNotificationPermission = true
                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
            }

            // Zero-permission local video picker via Android Storage Access Framework (Play Policy compliant)
            val localVideoLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.OpenDocument()
            ) { uri: Uri? ->
                if (uri != null) {
                    runCatching {
                        contentResolver.takePersistableUriPermission(
                            uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION
                        )
                    }
                    val name = queryDisplayName(uri) ?: "Local Video"
                    viewModel.openLocalVideoUri(uri, name)
                }
            }

            // Zero-permission multi-file playlist picker via Android SAF (Play Policy compliant)
            val localPlaylistLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.OpenMultipleDocuments()
            ) { uris: List<Uri> ->
                if (uris.isNotEmpty()) {
                    val items = uris.map { uri ->
                        runCatching {
                            contentResolver.takePersistableUriPermission(
                                uri,
                                Intent.FLAG_GRANT_READ_URI_PERMISSION
                            )
                        }
                        uri to (queryDisplayName(uri) ?: "Local Video")
                    }
                    viewModel.enqueueLocalVideos(items, playImmediatelyIfIdle = true)
                }
            }

            // Zero-permission local folder browser via SAF OpenDocumentTree (persisted read grant)
            val localFolderLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.OpenDocumentTree()
            ) { treeUri: Uri? ->
                if (treeUri != null) {
                    LocalLibraryScanner.persistPermission(this@MainActivity, treeUri)
                    val name = LocalLibraryScanner.displayNameFor(this@MainActivity, treeUri)
                    viewModel.addLocalFolder(treeUri.toString(), name)
                }
            }

            // Zero-permission subtitle file picker via Android Storage Access Framework (Play Policy compliant)
            val subtitlePickerLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.OpenDocument()
            ) { uri: Uri? ->
                if (uri != null) {
                    runCatching {
                        contentResolver.takePersistableUriPermission(
                            uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION
                        )
                    }
                    val name = queryDisplayName(uri) ?: "subtitles.srt"
                    viewModel.loadExternalSubtitleUri(uri, name)
                }
            }

            // Keep PiP parameters (aspect ratio, actions, auto-enter on API 31+) synced
            LaunchedEffect(
                uiState.activeTab,
                uiState.currentMedia,
                uiState.isPlaying,
                uiState.videoWidth,
                uiState.videoHeight,
                uiState.hasPreviousInQueue,
                uiState.hasNextInQueue
            ) {
                syncPipParams(uiState)
            }

            LaunchedEffect(uiState.isPlaying) {
                if (uiState.isPlaying) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }

            // Automatically enter portrait fullscreen for vertical videos (9:16) or landscape for horizontal videos
            var lastBarsHidden by rememberSaveable { mutableStateOf<Boolean?>(null) }
            LaunchedEffect(
                uiState.isFullscreen,
                uiState.isInPictureInPicture,
                uiState.isVerticalVideo,
                uiState.activeTab,
                isDarkTheme
            ) {
                if (!uiState.isInPictureInPicture) {
                    val desiredOrientation = if (uiState.isFullscreen) {
                        if (uiState.isVerticalVideo) {
                            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                        } else {
                            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                        }
                    } else {
                        ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                    }
                    if (requestedOrientation != desiredOrientation) {
                        requestedOrientation = desiredOrientation
                    }
                }

                val insetsController = WindowCompat.getInsetsController(window, window.decorView)
                insetsController.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                insetsController.isAppearanceLightStatusBars =
                    !isDarkTheme && !uiState.isFullscreen && uiState.activeTab != AppTab.PLAYER
                insetsController.isAppearanceLightNavigationBars = !isDarkTheme && !uiState.isFullscreen
                if (lastBarsHidden != uiState.isFullscreen) {
                    lastBarsHidden = uiState.isFullscreen
                    if (uiState.isFullscreen) {
                        insetsController.hide(WindowInsetsCompat.Type.systemBars())
                    } else {
                        insetsController.show(WindowInsetsCompat.Type.systemBars())
                    }
                }
            }

            // Toggle wide-color/HDR window mode when HDR passthrough is active on a capable panel.
            LaunchedEffect(
                uiState.activeTab,
                uiState.videoColorMetadata,
                uiState.svpConfig.videoEnhance.hdrOutputMode,
                uiState.codecCapabilities.panelSupportsHdr
            ) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    val useHdrWindow = uiState.activeTab == AppTab.PLAYER &&
                        uiState.svpConfig.videoEnhance.hdrOutputMode ==
                        com.example.data.HdrOutputMode.HDR_PASSTHROUGH &&
                        com.example.engine.CodecCapabilities.canUseHdrPassthrough(
                            sdkInt = Build.VERSION.SDK_INT,
                            panelSupportsHdr = uiState.codecCapabilities.panelSupportsHdr,
                            sourceIsHdr = uiState.videoColorMetadata.isHdr
                        )
                    val desiredColorMode = if (useHdrWindow) {
                        ActivityInfo.COLOR_MODE_HDR
                    } else {
                        ActivityInfo.COLOR_MODE_DEFAULT
                    }
                    if (window.colorMode != desiredColorMode) {
                        runCatching { window.colorMode = desiredColorMode }
                    }
                }
            }

            // Dynamically switch display refresh mode to match the user's chosen Target FPS
            LaunchedEffect(uiState.svpConfig.targetFpsMode, uiState.activeTab, viewModel.maxDisplayHz) {
                val desiredFps = if (uiState.activeTab == AppTab.PLAYER) {
                    uiState.svpConfig.targetFpsMode.resolveTargetFps(
                        sourceFps = uiState.telemetry.sourceFps.takeIf { it > 0f } ?: 24f,
                        displayHz = viewModel.maxDisplayHz
                    )
                } else {
                    viewModel.maxDisplayHz
                }
                applyPreferredRefreshRateMode(desiredFps)
            }

            FlowSyncTheme(darkTheme = isDarkTheme) {
                FlowSyncApp(
                    uiState = uiState,
                    displayRefreshRates = viewModel.displayRefreshRates,
                    maxDisplayHz = viewModel.maxDisplayHz,
                    onSelectTab = viewModel::setTab,
                    onSetThemeMode = viewModel::setThemeMode,
                    onUrlChange = viewModel::updateUrlInput,
                    onPlayUrl = viewModel::openStreamUrl,
                    onPickLocalVideo = { localVideoLauncher.launch(arrayOf("video/*")) },
                    onPickLocalPlaylist = { localPlaylistLauncher.launch(arrayOf("video/*")) },
                    onDeleteRecent = viewModel::removeRecentStream,
                    onPlayShowcaseQueue = viewModel::playCuratedShowcaseQueue,
                    onEnqueueItem = viewModel::enqueueItem,
                    onPlayNextInQueue = viewModel::playNextInQueue,
                    onPlayPreviousInQueue = viewModel::playPreviousInQueue,
                    onPlayQueueIndex = viewModel::playQueueIndex,
                    onRemoveFromQueue = viewModel::removeFromQueue,
                    onClearQueue = viewModel::clearQueue,
                    onEnterPip = ::enterPlayerPipMode,
                    onDismissResumeNotice = viewModel::dismissResumeNotice,
                    onAttachSurface = viewModel::attachDecoderSurface,
                    onDetachSurface = viewModel::detachDecoderSurface,
                    onCapabilitiesDetected = viewModel::onGpuCapabilitiesDetected,
                    onTelemetryUpdate = viewModel::onTelemetryUpdate,
                    onTogglePlayPause = viewModel::togglePlayPause,
                    onStopAndClosePlayback = viewModel::stopAndClosePlayback,
                    onSeekTo = viewModel::seekTo,
                    onSeekBy = viewModel::seekBy,
                    onSelectQuality = viewModel::selectQuality,
                    onSetPlaybackSpeed = viewModel::setPlaybackSpeed,
                    onToggleFullscreen = { enter ->
                        if (!uiState.isInPictureInPicture) {
                            val desiredOrientation = if (enter) {
                                if (uiState.isVerticalVideo) {
                                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                                } else {
                                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                                }
                            } else {
                                ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                            }
                            if (requestedOrientation != desiredOrientation) {
                                requestedOrientation = desiredOrientation
                            }
                        }
                        viewModel.setFullscreen(enter)
                    },
                    onSetFullscreenScaleMode = viewModel::setFullscreenScaleMode,
                    onZoomPanChanged = viewModel::setZoomPan,
                    onResetZoomPan = viewModel::resetZoomPan,
                    onSelectAudioTrack = viewModel::selectAudioTrack,
                    onSelectSubtitleTrack = viewModel::selectSubtitleTrack,
                    onDisableSubtitles = viewModel::disableSubtitles,
                    onPickSubtitleFile = {
                        subtitlePickerLauncher.launch(
                            arrayOf(
                                "application/x-subrip",
                                "text/vtt",
                                "text/x-ssa",
                                "text/x-ass",
                                "application/ttml+xml",
                                "text/plain",
                                "*/*"
                            )
                        )
                    },
                    onSearchOnlineSubtitles = viewModel::searchOnlineMediaTitles,
                    onFetchOnlineSubtitlesForMatch = viewModel::fetchOnlineSubtitlesForMatch,
                    onClearOnlineSubtitleMatch = viewModel::clearOnlineSubtitleMatchSelection,
                    onLoadOnlineSubtitle = viewModel::loadOnlineSubtitle,
                    onLoadOnlineSubtitleFromUrl = viewModel::loadOnlineSubtitleFromUrl,
                    onUpdateSubtitleStyle = viewModel::updateSubtitleStyle,
                    onResetSubtitleStyle = viewModel::resetSubtitleStyle,
                    onUpdatePictureTuning = viewModel::updatePictureTuning,
                    onResetPictureTuning = viewModel::resetPictureTuning,
                    onUpdateAudioEnhancement = viewModel::updateAudioEnhancement,
                    onRunHardwareBenchmark = viewModel::runHardwareBenchmark,
                    onApplyBenchmarkRecommendation = viewModel::applyBenchmarkRecommendation,
                    onUpdateSvpConfig = viewModel::updateSvpConfig,
                    onToggleControlsLock = viewModel::toggleControlsLock,
                    onSetLoopMode = viewModel::setLoopMode,
                    onMarkAbLoopStart = viewModel::markAbLoopStart,
                    onMarkAbLoopEnd = viewModel::markAbLoopEnd,
                    onClearAbLoop = viewModel::clearAbLoop,
                    onOpenYouTubeVerify = viewModel::openYouTubeVerifyDialog,
                    onRefreshCurrentStream = viewModel::refreshCurrentStream,
                    onDismissYouTubeVerify = viewModel::dismissYouTubeVerifyDialog,
                    onRetryAfterYouTubeVerify = viewModel::retryAfterYouTubeVerify,
                    onVerifyCapturedMedia = viewModel::verifyYouTubeCandidate,
                    onPlayCapturedYouTubeMedia = viewModel::playCapturedYouTubeMedia,
                    onSetDiscoveryCategory = viewModel::setDiscoveryCategory,
                    onToggleDiscovery = viewModel::toggleDiscoveryCollapsed,
                    onRefreshDiscovery = { viewModel.refreshDiscovery(force = true) },
                    onOpenDiscoverySearch = viewModel::openDiscoverySearch,
                    onCloseDiscoverySearch = viewModel::closeDiscoverySearch,
                    onDiscoveryQueryChange = viewModel::setDiscoveryQuery,
                    onRunDiscoverySearch = viewModel::runDiscoverySearch,
                    onNextDiscoveryPage = viewModel::nextDiscoveryPage,
                    onPreviousDiscoveryPage = viewModel::previousDiscoveryPage,
                    onAddLocalFolder = { localFolderLauncher.launch(null) },
                    onRemoveLocalFolder = viewModel::removeLocalFolder,
                    onSelectLocalFolder = viewModel::selectLocalFolder,
                    onPlayLocalFile = viewModel::playLocalFolderFile,
                    onPlayLocalFolder = viewModel::playLocalFolder,
                    onOpenUpdate = { showUpdateDialog = true },
                    onCheckForUpdates = { viewModel.checkForUpdates(force = true) },
                    onBeginSpeedBoost = viewModel::beginSpeedBoost,
                    onEndSpeedBoost = viewModel::endSpeedBoost,
                    onSkipIntroTo = viewModel::skipIntroTo,
                    onSkipFallbackIntro = viewModel::skipFallbackIntro,
                    onMinimizeToMiniPlayer = viewModel::minimizeToMiniPlayer,
                    onExpandMiniPlayer = viewModel::expandMiniPlayer,
                    onOpenClipExport = viewModel::openExportSheet,
                    onExportClip = viewModel::exportClip,
                    onCancelClipExport = viewModel::cancelClipExport,
                    onDismissExportState = viewModel::dismissExportState,
                    onDismissUpNext = viewModel::dismissUpNextCountdown
                )

                val updateScope = rememberCoroutineScope()
                var updateDownloadState by remember { mutableStateOf<AppUpdateDownloadState>(AppUpdateDownloadState.Idle) }
                var updateDownloadJob by remember { mutableStateOf<Job?>(null) }
                val updateHttpClient = remember {
                    OkHttpClient.Builder()
                        .followRedirects(true)
                        .followSslRedirects(true)
                        .build()
                }

                uiState.availableUpdate?.let { update ->
                    if (showUpdateDialog) {
                        AppUpdateDialog(
                            update = update,
                            downloadState = updateDownloadState,
                            onDismiss = {
                                updateDownloadJob?.cancel()
                                updateDownloadJob = null
                                updateDownloadState = AppUpdateDownloadState.Idle
                                showUpdateDialog = false
                                viewModel.dismissUpdateBanner()
                            },
                            onDownload = {
                                val apkUrl = update.apkUrl
                                if (apkUrl.isNullOrBlank()) {
                                    showUpdateDialog = false
                                    openUpdateDownload(update)
                                } else {
                                    updateDownloadJob?.cancel()
                                    updateDownloadState = AppUpdateDownloadState.Downloading(0L, -1L)
                                    updateDownloadJob = updateScope.launch {
                                        val dest = File(File(cacheDir, "updates"), "flowsync-${update.latestVersion}.apk")
                                        val result = AppUpdateChecker.downloadApk(
                                            client = updateHttpClient,
                                            apkUrl = apkUrl,
                                            destFile = dest,
                                            onProgress = { downloaded, total ->
                                                updateDownloadState = AppUpdateDownloadState.Downloading(downloaded, total)
                                            }
                                        )
                                        result.onSuccess { apkFile ->
                                            updateDownloadState = AppUpdateDownloadState.ReadyToInstall(apkFile)
                                            launchApkInstaller(apkFile)
                                        }.onFailure { err ->
                                            updateDownloadState = AppUpdateDownloadState.Error(
                                                err.message ?: "Download failed"
                                            )
                                        }
                                    }
                                }
                            },
                            onInstallApk = { apkFile -> launchApkInstaller(apkFile) },
                            onOpenBrowser = {
                                showUpdateDialog = false
                                openUpdateDownload(update)
                            }
                        )
                    }
                }
            }
        }
    }

    /** Launches Android's package installer for a downloaded APK via FileProvider. */
    private fun launchApkInstaller(apkFile: File) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !packageManager.canRequestPackageInstalls()) {
                val settingsIntent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:$packageName")
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(settingsIntent)
                return
            }
            val contentUri = FileProvider.getUriForFile(
                this,
                "${packageName}.fileprovider",
                apkFile
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(installIntent)
        }.onFailure { err ->
            android.util.Log.w("FlowSyncUpdate", "Cannot launch APK installer: ${err.message}")
        }
    }

    /** Opens the release page or the APK asset in whatever browser is installed. */
    private fun openUpdateDownload(update: com.example.data.AppUpdateInfo) {
        val target = update.apkUrl ?: update.releaseUrl
        if (target.isBlank()) return
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(target)))
        }.onFailure { err ->
            android.util.Log.w("FlowSyncUpdate", "Cannot open $target: ${err.message}")
        }
    }

    override fun onStart() {
        super.onStart()
        viewModel.onAppForegrounded()
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) {
            viewModel.onAppBackgrounded()
        }
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(pipActionReceiver) }
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT in Build.VERSION_CODES.O until Build.VERSION_CODES.S) {
            val st = viewModel.uiState.value
            if (st.activeTab == AppTab.PLAYER && st.currentMedia != null && st.isPlaying) {
                enterPlayerPipMode()
            }
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        viewModel.setInPictureInPicture(isInPictureInPictureMode)
    }

    private fun registerPipReceiver() {
        val filter = IntentFilter().apply {
            addAction(ACTION_PIP_TOGGLE_PLAY)
            addAction(ACTION_PIP_NEXT)
            addAction(ACTION_PIP_PREVIOUS)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(pipActionReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(pipActionReceiver, filter)
        }
    }

    private fun isPipSupported(): Boolean {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
    }

    private fun enterPlayerPipMode() {
        if (!isPipSupported()) return
        val st = viewModel.uiState.value
        if (st.currentMedia == null) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching {
                enterPictureInPictureMode(buildPipParams(st))
            }
        }
    }

    private fun syncPipParams(state: FlowSyncUiState) {
        if (!isPipSupported()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching {
                setPictureInPictureParams(buildPipParams(state))
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun buildPipParams(state: FlowSyncUiState): PictureInPictureParams {
        val rawW = state.videoWidth.coerceAtLeast(16)
        val rawH = state.videoHeight.coerceAtLeast(9)
        val ratioFloat = (rawW.toFloat() / rawH.toFloat()).coerceIn(0.45f, 2.35f)
        val aspect = Rational((ratioFloat * 1000).toInt(), 1000)

        val actions = mutableListOf<RemoteAction>()
        if (state.hasPreviousInQueue) {
            actions += createPipAction(
                iconRes = android.R.drawable.ic_media_previous,
                title = getString(R.string.queue_previous),
                action = ACTION_PIP_PREVIOUS,
                requestCode = 301
            )
        }
        actions += createPipAction(
            iconRes = if (state.isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
            title = if (state.isPlaying) getString(R.string.cd_pause) else getString(R.string.cd_play),
            action = ACTION_PIP_TOGGLE_PLAY,
            requestCode = 302
        )
        if (state.hasNextInQueue) {
            actions += createPipAction(
                iconRes = android.R.drawable.ic_media_next,
                title = getString(R.string.queue_next),
                action = ACTION_PIP_NEXT,
                requestCode = 303
            )
        }

        val builder = PictureInPictureParams.Builder()
            .setAspectRatio(aspect)
            .setActions(actions)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val canAutoEnter = state.activeTab == AppTab.PLAYER &&
                state.currentMedia != null &&
                state.isPlaying
            builder.setAutoEnterEnabled(canAutoEnter)
            builder.setSeamlessResizeEnabled(true)
        }
        return builder.build()
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun createPipAction(
        iconRes: Int,
        title: String,
        action: String,
        requestCode: Int
    ): RemoteAction {
        val pi = PendingIntent.getBroadcast(
            this,
            requestCode,
            Intent(action).setPackage(packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return RemoteAction(
            Icon.createWithResource(this, iconRes),
            title,
            title,
            pi
        )
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            Intent.ACTION_SEND -> {
                if (intent.type?.startsWith("text/") == true) {
                    val request = ExternalIntentParser.parseSendIntent(intent) ?: return
                    android.util.Log.d(
                        "FlowSyncIntent",
                        "SEND title=\"${request.title}\" explicit=${request.hasExplicitTitle} " +
                            "headers=${request.headers.size} positionMs=${request.startPositionMs}"
                    )
                    viewModel.handleExternalStreamRequest(request)
                }
            }
            Intent.ACTION_VIEW -> {
                val uri = intent.data ?: return
                val localDisplayName = if (uri.scheme == "content" || uri.scheme == "file") {
                    queryDisplayName(uri) ?: "Shared Video"
                } else {
                    null
                }
                val request = ExternalIntentParser.parseViewIntent(intent, localDisplayName) ?: return
                // Intent parsing is invisible otherwise: log what an external player actually sent so
                // a wrong/ugly title can be traced back to the sender or to the parser.
                android.util.Log.d(
                    "FlowSyncIntent",
                    "VIEW title=\"${request.title}\" explicit=${request.hasExplicitTitle} " +
                        "headers=${request.headers.size} positionMs=${request.startPositionMs} " +
                        "subtitles=${request.subtitles.size}"
                )
                viewModel.handleExternalStreamRequest(request)
            }
        }
    }

    private fun applyPreferredRefreshRateMode(desiredFps: Float) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            runCatching {
                val currentDisplay = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    display
                } else {
                    @Suppress("DEPRECATION")
                    windowManager.defaultDisplay
                } ?: return
                val activeMode = currentDisplay.mode
                val sameResolutionModes = currentDisplay.supportedModes.filter {
                    it.physicalWidth == activeMode.physicalWidth &&
                        it.physicalHeight == activeMode.physicalHeight
                }
                if (sameResolutionModes.isEmpty()) return

                val chosenHz = TargetFpsMode.selectBestDisplayHz(
                    desiredFps = desiredFps,
                    supportedRates = sameResolutionModes.map { it.refreshRate }
                )
                val bestMode = sameResolutionModes.minByOrNull {
                    kotlin.math.abs(it.refreshRate - chosenHz)
                }

                val params = window.attributes
                var changed = false
                if (bestMode != null && params.preferredDisplayModeId != bestMode.modeId) {
                    params.preferredDisplayModeId = bestMode.modeId
                    changed = true
                }
                if (params.preferredRefreshRate != chosenHz) {
                    params.preferredRefreshRate = chosenHz
                    changed = true
                }
                if (changed) {
                    window.attributes = params
                }
            }
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        return runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else null
            }
        }.getOrNull()
    }
}
