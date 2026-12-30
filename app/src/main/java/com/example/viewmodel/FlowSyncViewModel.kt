package com.example.viewmodel

import android.app.Application
import android.content.Context
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import android.view.Display
import android.view.Surface
import androidx.annotation.OptIn
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.NextRenderersFactory
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MergingMediaSource
import com.example.BuildConfig
import com.example.data.AbLoopBounds
import com.example.data.AppThemeMode
import com.example.data.AppUpdateChecker
import com.example.data.AppUpdateInfo
import com.example.data.AudioEnhancementConfig
import com.example.data.AudioPreset
import com.example.data.BenchmarkSummary
import com.example.data.VideoColorMetadata
import com.example.data.VideoColorRange
import com.example.data.VideoColorSpace
import com.example.data.VideoColorTransfer
import com.example.engine.CodecCapabilities
import com.example.engine.CodecCapabilitySummary
import com.example.data.CuratedTestStream
import com.example.data.DiscoveryCategory
import com.example.data.DiscoveryPage
import com.example.data.DiscoveryPager
import com.example.data.DiscoveryVideo
import com.example.data.LocalFolderBookmark
import com.example.data.LocalMediaFile
import com.example.data.ExternalSubtitleConfig
import com.example.data.ChapterSkip
import com.example.data.GpuCapabilities
import com.example.data.InterpolationTelemetry
import com.example.data.LoopMode
import com.example.data.MediaChapter
import com.example.data.MediaTrackOption
import com.example.data.SkipIntroSuggestion
import com.example.data.YouTubePlaylistUrls
import com.example.data.OnlineMediaMatch
import com.example.data.OnlineSubtitleResult
import com.example.data.PictureTuningConfig
import com.example.data.PreferencesRepository
import com.example.data.QualityOption
import com.example.data.QueueMediaItem
import com.example.data.RecentStreamItem
import com.example.data.ResolvedMedia
import com.example.data.StreamSourceType
import com.example.data.SubtitleStyleConfig
import com.example.data.SvpConfig
import com.example.data.VideoProgressEntry
import com.example.data.VideoScaleMode
import com.example.engine.AudioDelayProcessor
import com.example.engine.AudioEnhancementController
import com.example.engine.ClipExportMath
import com.example.engine.ClipExportProgress
import com.example.engine.ClipExportRequest
import com.example.engine.ClipExportResult
import com.example.engine.ClipExporter
import com.example.engine.ClipExportRangeMode
import com.example.engine.FlowSyncBenchmark
import com.example.engine.ThermalThrottleTier
import com.example.service.FlowSyncPlaybackService
import com.example.service.PlaybackBridge
import com.example.service.PlaybackBridgeCallbacks
import com.example.service.PlaybackBridgeState
import com.example.stream.ExternalIntentParser
import com.example.stream.CommunitySkipService
import com.example.stream.ExternalStreamRequest
import com.example.stream.LocalLibraryScanner
import com.example.stream.LocalMediaMetadata
import com.example.stream.NewPipeYouTubeExtractor
import com.example.stream.OnlineSubtitleService
import com.example.stream.StreamResolutionResult
import com.example.stream.SubtitleTimeShifter
import com.example.stream.YouTubeStreamResolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

enum class AppTab { HOME, PLAYER, ENGINE }

sealed interface ClipExportUiState {
    data object Idle : ClipExportUiState
    /** Setup form: the user picks a range + cadence before the render starts. */
    data object Setup : ClipExportUiState
    data class Running(
        val progress: ClipExportProgress,
        val outputFps: Int,
        val startMs: Long,
        val endMs: Long,
        val title: String
    ) : ClipExportUiState
    data class Success(val result: ClipExportResult) : ClipExportUiState
    data class Error(val message: String) : ClipExportUiState
}

data class FlowSyncUiState(
    val activeTab: AppTab = AppTab.HOME,
    val themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    val urlInput: String = "",
    val svpConfig: SvpConfig = SvpConfig(),
    val gpuCapabilities: GpuCapabilities = GpuCapabilities(),
    val telemetry: InterpolationTelemetry = InterpolationTelemetry(),
    val currentMedia: ResolvedMedia? = null,
    val recentStreams: List<RecentStreamItem> = emptyList(),
    val curatedStreams: List<CuratedTestStream> = YouTubeStreamResolver.CURATED_TEST_STREAMS,
    val isResolving: Boolean = false,
    val resolvingMessage: String = "",
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val bufferedPositionMs: Long = 0L,
    val videoWidth: Int = 1280,
    val videoHeight: Int = 720,
    val isVerticalVideo: Boolean = false,
    /**
     * True once the current media has shown at least one video frame. Stays false across
     * re-prepares (e.g. a YouTube 403 mid-startup) so recovery policy can tell "never played"
     * apart from "stalled mid-play" — the former must not re-arm the resolve budget.
     */
    val hasRenderedFirstFrame: Boolean = false,
    /** Nominal container/track frame rate; keeps the SVP source-FPS readout from wobbling. */
    val sourceFrameRate: Float = 0f,
    /** Device thermal pressure, mapped to the interpolation work the engine is allowed to do. */
    val thermalTier: ThermalThrottleTier = ThermalThrottleTier.NONE,
    /** YouTube discovery rail on Home (metadata only, fetched lazily). */
    val discoveryVideos: List<DiscoveryVideo> = emptyList(),
    /** Page cache so "previous page" is instant; index points at the page on screen. */
    val discoveryPages: List<DiscoveryPage> = emptyList(),
    val discoveryPageIndex: Int = 0,
    /** Text in the discovery search box, and the query that was actually executed (null = category). */
    val discoveryQuery: String = "",
    val discoveryActiveQuery: String? = null,
    val isDiscoverySearchOpen: Boolean = false,
    val discoveryCategory: DiscoveryCategory = DiscoveryCategory.DEFAULT,
    val isDiscoveryLoading: Boolean = false,
    val discoveryError: String? = null,
    /** User folded the discovery rail away; persisted. */
    val isDiscoveryCollapsed: Boolean = false,
    /** SAF local library: bookmarked folders, the selected one, and its scanned videos. */
    val localFolderBookmarks: List<LocalFolderBookmark> = emptyList(),
    val selectedLocalFolderUri: String? = null,
    val localFolderFiles: List<LocalMediaFile> = emptyList(),
    val isScanningLocalFolder: Boolean = false,
    val localFolderError: String? = null,
    /** True while the current video track is HDR10 (PQ) or HLG, so the ACES tone-map can engage. */
    val isHdrSource: Boolean = false,
    /** Normalized 10-bit / HDR colour metadata for the active video track. */
    val videoColorMetadata: VideoColorMetadata = VideoColorMetadata.empty(),
    /** Probed hardware 10-bit decoder & HDR display capabilities. */
    val codecCapabilities: CodecCapabilitySummary = CodecCapabilitySummary.EMPTY,
    /** Set when a newer GitHub release exists for this build. */
    val availableUpdate: AppUpdateInfo? = null,
    val isCheckingForUpdates: Boolean = false,
    val manualZoom: Float = 1.0f,
    val panOffsetX: Float = 0f,
    val panOffsetY: Float = 0f,
    val audioTracks: List<MediaTrackOption> = emptyList(),
    val subtitleTracks: List<MediaTrackOption> = emptyList(),
    val areSubtitlesDisabled: Boolean = false,
    val externalSubtitle: ExternalSubtitleConfig? = null,
    val activeSubtitleCues: List<String> = emptyList(),
    val isSearchingOnlineSubtitles: Boolean = false,
    val isDownloadingOnlineSubtitle: Boolean = false,
    val onlineSubtitleError: String? = null,
    val onlineMediaMatches: List<OnlineMediaMatch> = emptyList(),
    val selectedOnlineMediaMatch: OnlineMediaMatch? = null,
    val onlineSubtitleResults: List<OnlineSubtitleResult> = emptyList(),
    val playbackSpeed: Float = 1.0f,
    val isFullscreen: Boolean = false,
    val isControlsLocked: Boolean = false,
    val loopMode: LoopMode = LoopMode.OFF,
    val abLoopStartMs: Long? = null,
    val abLoopEndMs: Long? = null,
    val streamResetToken: Int = 0,
    val errorMessage: String? = null,
    val isYouTubeError: Boolean = false,
    val showYouTubeVerifyDialog: Boolean = false,
    val pendingYouTubeVideoId: String? = null,
    val pendingYouTubeUrl: String? = null,
    val sharedBannerMessage: String? = null,
    val watchProgress: Map<String, VideoProgressEntry> = emptyMap(),
    val upNextQueue: List<QueueMediaItem> = emptyList(),
    val currentQueueIndex: Int = -1,
    val isInPictureInPicture: Boolean = false,
    val isBenchmarkRunning: Boolean = false,
    val benchmarkProgressLabel: String = "",
    val benchmarkProgress: Float = 0f,
    val benchmarkSummary: BenchmarkSummary? = null,
    val resumedFromMs: Long? = null,
    val chapters: List<MediaChapter> = emptyList(),
    val currentChapterTitle: String? = null,
    val skipIntroSuggestion: SkipIntroSuggestion? = null,
    val isSpeedBoostActive: Boolean = false,
    val isUpNextDismissed: Boolean = false,
    val upNextCountdownSeconds: Int? = null,
    val exportState: ClipExportUiState = ClipExportUiState.Idle,
    val isPlaylistLoading: Boolean = false
) {
    val hasPreviousInQueue: Boolean
        get() = currentQueueIndex > 0 && upNextQueue.isNotEmpty()

    val hasNextInQueue: Boolean
        get() = currentQueueIndex in 0 until (upNextQueue.size - 1)
}

@OptIn(UnstableApi::class)
class FlowSyncViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val preferencesRepo = PreferencesRepository(appContext)
    private val okHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()
    private val streamResolver = YouTubeStreamResolver(httpClient = okHttpClient)
    private val discoveryController = DiscoveryController(
        scope = viewModelScope,
        extractor = NewPipeYouTubeExtractor(httpClient = okHttpClient),
        preferencesRepository = preferencesRepo
    )
    private val localLibraryScanner = LocalLibraryScanner(appContext)
    private val newPipeExtractor = NewPipeYouTubeExtractor(httpClient = okHttpClient)
    private val onlineSubtitleService = OnlineSubtitleService(httpClient = okHttpClient)
    private val audioEnhancement = AudioEnhancementController()
    private val audioDelayProcessor = AudioDelayProcessor()

    private val _uiState = MutableStateFlow(FlowSyncUiState())
    val uiState: StateFlow<FlowSyncUiState> = _uiState.asStateFlow()

    val displayRefreshRates: List<Float>
    val maxDisplayHz: Float

    private val mainHandler = Handler(Looper.getMainLooper())
    private var exoPlayer: ExoPlayer? = null
    private var activeDecoderSurface: Surface? = null
    private var positionPollJob: Job? = null
    private var resolveJob: Job? = null
    private var subtitleSyncJob: Job? = null
    private var embeddedCueDelayJob: Job? = null
    private var benchmarkJob: Job? = null
    private var exportJob: Job? = null
    private var playlistJob: Job? = null
    private var communitySkipJob: Job? = null
    private var resumeToastJob: Job? = null
    private var saveConfigJob: Job? = null
    private var speedBeforeBoost: Float = 1.0f
    private var communitySkipStartMs: Long? = null
    private var communitySkipEndMs: Long? = null
    private val clipExporter by lazy { ClipExporter(appContext) }
    private var thermalListener: PowerManager.OnThermalStatusChangedListener? = null
    private var updateCheckStarted = false
    private val failedStreamUrls = mutableSetOf<String>()
    /**
     * "videoUrl|audioUrl" signatures that already failed inside the current playback. Cleared when a
     * fresh media replaces the old one, but kept across automatic re-resolves so a resolver handing
     * back the same stale URLs cannot loop (see YouTubeStreamRecovery.isFailedSignature).
     */
    private val failedStreamSignatures = mutableSetOf<String>()
    private var decoderRecoveryAttempts = 0
    /**
     * Automatic fresh-URL re-resolves for the current playback. Reset only when a frame actually
     * renders (or a fresh media is opened / the user refreshes), never on READY alone.
     */
    private var youtubeReResolveAttempts = 0
    private var currentMediaHasExplicitTitle = false
    private var intentExternalSubtitles: List<ExternalSubtitleConfig> = emptyList()

    init {
        val rates = detectDisplayRefreshRates(appContext)
        displayRefreshRates = rates
        maxDisplayHz = rates.maxOrNull() ?: 60f

        _uiState.update { state ->
            state.copy(
                gpuCapabilities = state.gpuCapabilities.copy(
                    maxDisplayHz = maxDisplayHz,
                    supportedRefreshRates = rates
                ),
                codecCapabilities = CodecCapabilities.probe(appContext)
            )
        }

        registerPlaybackBridgeCallbacks()
        initExoPlayer()
        observePreferences()
        observeDiscoveryState()
        discoveryController.observePreferences()
        observeLocalFolders()
        startPositionPolling()
        observeThermalStatus()
        checkForUpdatesOncePerSession()
    }

    // --- Home discovery (all state/logic lives in DiscoveryController) -------------------

    fun refreshDiscovery(force: Boolean = false) = discoveryController.refresh(force)

    fun setDiscoveryCategory(category: DiscoveryCategory) = discoveryController.selectCategory(category)

    fun toggleDiscoveryCollapsed() = discoveryController.toggleCollapsed()

    fun openDiscoverySearch() = discoveryController.openSearch()

    fun closeDiscoverySearch() = discoveryController.closeSearch()

    fun setDiscoveryQuery(query: String) = discoveryController.setQuery(query)

    fun runDiscoverySearch() = discoveryController.runSearch()

    fun nextDiscoveryPage() = discoveryController.nextPage()

    fun previousDiscoveryPage() = discoveryController.previousPage()

    private fun observeDiscoveryState() {
        viewModelScope.launch {
            discoveryController.state.collect { discovery ->
                _uiState.update {
                    it.copy(
                        discoveryVideos = discovery.videos,
                        discoveryPages = discovery.pages,
                        discoveryPageIndex = discovery.pageIndex,
                        discoveryQuery = discovery.query,
                        discoveryActiveQuery = discovery.activeQuery,
                        isDiscoverySearchOpen = discovery.isSearchOpen,
                        discoveryCategory = discovery.category,
                        isDiscoveryLoading = discovery.isLoading,
                        discoveryError = discovery.error,
                        isDiscoveryCollapsed = discovery.isCollapsed
                    )
                }
            }
        }
    }

    // --- Local folder library (SAF OpenDocumentTree, zero storage permissions) ----------

    private fun observeLocalFolders() {
        viewModelScope.launch {
            preferencesRepo.localFolderBookmarksFlow.collect { bookmarks ->
                _uiState.update { state ->
                    val stillThere = state.selectedLocalFolderUri?.takeIf { uri ->
                        bookmarks.any { it.treeUri == uri }
                    }
                    state.copy(
                        localFolderBookmarks = bookmarks,
                        selectedLocalFolderUri = stillThere,
                        localFolderFiles = if (stillThere == null) emptyList() else state.localFolderFiles
                    )
                }
                // Cold start: scan the first saved folder so its videos are on screen right away.
                val current = _uiState.value
                if (current.selectedLocalFolderUri == null &&
                    bookmarks.isNotEmpty() &&
                    !current.isScanningLocalFolder
                ) {
                    selectLocalFolder(bookmarks.first().treeUri)
                }
            }
        }
    }

    fun addLocalFolder(treeUri: String, displayName: String) {
        val uri = treeUri.trim()
        if (uri.isEmpty()) return
        val existing = _uiState.value.localFolderBookmarks
        if (existing.none { it.treeUri == uri }) {
            val bookmark = LocalFolderBookmark(
                treeUri = uri,
                displayName = displayName.ifBlank { "Local Folder" }
            )
            val updated = existing + bookmark
            _uiState.update { it.copy(localFolderBookmarks = updated) }
            viewModelScope.launch { preferencesRepo.saveLocalFolderBookmarks(updated) }
        }
        selectLocalFolder(uri)
    }

    fun removeLocalFolder(treeUri: String) {
        val remaining = _uiState.value.localFolderBookmarks.filterNot { it.treeUri == treeUri }
        _uiState.update { state ->
            val wasSelected = state.selectedLocalFolderUri == treeUri
            state.copy(
                localFolderBookmarks = remaining,
                selectedLocalFolderUri = if (wasSelected) null else state.selectedLocalFolderUri,
                localFolderFiles = if (wasSelected) emptyList() else state.localFolderFiles,
                localFolderError = null
            )
        }
        viewModelScope.launch { preferencesRepo.saveLocalFolderBookmarks(remaining) }
    }

    /** Scans the chosen bookmark on IO; a revoked grant turns into an inline error, never a crash. */
    fun selectLocalFolder(treeUri: String) {
        _uiState.update {
            it.copy(
                selectedLocalFolderUri = treeUri,
                isScanningLocalFolder = true,
                localFolderError = null
            )
        }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { localLibraryScanner.scan(treeUri) }
            result.fold(
                onSuccess = { files ->
                    _uiState.update { state ->
                        if (state.selectedLocalFolderUri != treeUri) return@update state
                        state.copy(
                            localFolderFiles = files,
                            isScanningLocalFolder = false,
                            localFolderError = if (files.isEmpty()) "No videos in this folder" else null
                        )
                    }
                },
                onFailure = { err ->
                    Log.w(TAG, "Local folder scan failed for $treeUri: ${err.message}")
                    _uiState.update { state ->
                        if (state.selectedLocalFolderUri != treeUri) return@update state
                        state.copy(
                            localFolderFiles = emptyList(),
                            isScanningLocalFolder = false,
                            localFolderError = err.message ?: "Folder is unavailable"
                        )
                    }
                }
            )
        }
    }

    fun playLocalFolderFile(file: LocalMediaFile) {
        val uri = Uri.parse(file.uri)
        openLocalVideoUri(
            uri = uri,
            displayName = file.parsedTitle.ifBlank { file.displayName }
        )
    }

    /** Queues every scanned file of the folder and starts the first one. */
    fun playLocalFolder(files: List<LocalMediaFile>) {
        if (files.isEmpty()) return
        enqueueLocalVideos(
            files = files.map { file ->
                Uri.parse(file.uri) to file.parsedTitle.ifBlank { file.displayName }
            },
            playImmediatelyIfIdle = true
        )
    }

    // --- In-app updates ----------------------------------------------------------------

    private fun checkForUpdatesOncePerSession() {
        if (updateCheckStarted) return
        updateCheckStarted = true
        checkForUpdates(force = false)
    }

    fun checkForUpdates(force: Boolean) {
        if (_uiState.value.isCheckingForUpdates) return
        _uiState.update { it.copy(isCheckingForUpdates = true) }
        viewModelScope.launch {
            val info = AppUpdateChecker.check(okHttpClient, BuildConfig.VERSION_NAME, forceRefresh = force)
            Log.d(TAG, "update check: ${info?.latestVersion ?: "up to date"}")
            _uiState.update { it.copy(availableUpdate = info, isCheckingForUpdates = false) }
            if (force) {
                _uiState.update {
                    it.copy(
                        sharedBannerMessage = info?.let { update ->
                            "FlowSync ${update.latestVersion} is available"
                        } ?: "FlowSync is up to date (${BuildConfig.VERSION_NAME})"
                    )
                }
            }
        }
    }

    fun dismissUpdateBanner() {
        _uiState.update { it.copy(availableUpdate = null) }
    }

    /**
     * Thermal pressure drives the interpolation work budget (see [ThermalThrottleTier]). API 29+ only:
     * older devices simply stay on the full pipeline, which is what they were already doing.
     */
    private fun observeThermalStatus() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        runCatching {
            val power = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            thermalListener = PowerManager.OnThermalStatusChangedListener { status ->
                val tier = ThermalThrottleTier.fromThermalStatus(status)
                if (tier != _uiState.value.thermalTier) {
                    Log.d(TAG, "thermal status=$status -> $tier")
                    _uiState.update { it.copy(thermalTier = tier) }
                }
            }
            thermalListener?.let { power.addThermalStatusListener(it) }
            _uiState.update {
                it.copy(thermalTier = ThermalThrottleTier.fromThermalStatus(power.currentThermalStatus))
            }
        }.onFailure { err ->
            Log.w(TAG, "Thermal status unavailable: ${err.message}")
        }
    }

    private fun detectDisplayRefreshRates(context: Context): List<Float> {
        return runCatching {
            val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
            val display = dm?.getDisplay(Display.DEFAULT_DISPLAY)
            if (display != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                display.supportedModes
                    .map { it.refreshRate.roundToInt().toFloat() }
                    .filter { it >= 59f }
                    .distinct()
                    .sorted()
                    .ifEmpty { listOf(60f) }
            } else {
                listOf(60f)
            }
        }.getOrDefault(listOf(60f))
    }

    private fun initExoPlayer() {
        // Buffer policy tuned against real CDN jitter: the old 1.5 s start / 3 s after-rebuffer
        // targets turned any brief segment hiccup into a visible "Buffering stream…" stop. A 30 s
        // floor also keeps YouTube's separate video+audio tracks far enough ahead that one slow
        // connection cannot stall playback.
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 30_000,
                /* maxBufferMs = */ 60_000,
                /* bufferForPlaybackMs = */ 2_500,
                /* bufferForPlaybackAfterRebufferMs = */ 5_000
            )
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()
        val dvFallbackSelector = MediaCodecSelector { mimeType, requiresSecureDecoder, requiresTunnelingDecoder ->
            val primary = MediaCodecSelector.DEFAULT.getDecoderInfos(
                mimeType,
                requiresSecureDecoder,
                requiresTunnelingDecoder
            )
            if (primary.isEmpty() && mimeType.equals(MimeTypes.VIDEO_DOLBY_VISION, ignoreCase = true)) {
                MediaCodecSelector.DEFAULT.getDecoderInfos(
                    MimeTypes.VIDEO_H265,
                    requiresSecureDecoder,
                    requiresTunnelingDecoder
                )
            } else {
                primary
            }
        }
        // NextRenderersFactory adds FFmpeg software video decoding (including HEVC Main10 / 10-bit)
        // for devices whose hardware MediaCodec lacks Main10 (e.g. Snapdragon 6s Gen 3 / moto g45).
        // EXTENSION_RENDERER_MODE_ON keeps zero-copy hardware MediaCodec for supported streams and
        // falls back to FFmpeg automatically when MediaCodec cannot decode the track.
        val renderersFactory = object : NextRenderersFactory(appContext) {
            override fun buildAudioSink(
                context: android.content.Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean
            ): androidx.media3.exoplayer.audio.AudioSink? {
                return androidx.media3.exoplayer.audio.DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .setAudioProcessors(arrayOf(audioDelayProcessor))
                    .build()
            }
        }
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
            .setMediaCodecSelector(dvFallbackSelector)
            .setEnableDecoderFallback(true)

        val player = ExoPlayer.Builder(appContext, renderersFactory)
            .setLooper(Looper.getMainLooper())
            .setLoadControl(loadControl)
            .build()

        // Sub-aggressive retry policy: transient network stalls recover in place instead of
        // surfacing as a hard error (which used to land on a black player screen with no frame
        // ever rendered). Wired via DefaultMediaSourceFactory\u2019s setLoadErrorHandlingPolicy in
        // buildMediaSourceFactory() \u2014 ExoPlayer.Builder has no such setter in Media3 1.7.1.
        // HTTP 404/410 are fatal (a dead resource must not be retried), everything else gets
        // 3 quick tries; past that, exponential backoff keeps long streams alive, and once the
        // budget is spent we escalate to a fresh resolve instead of spinning on dead URLs.

        player.videoScalingMode = C.VIDEO_SCALING_MODE_SCALE_TO_FIT
        player.repeatMode = repeatModeFor(_uiState.value.loopMode)
        player.addListener(object : Player.Listener {
            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                audioEnhancement.attach(audioSessionId, _uiState.value.svpConfig.audioEnhancement)
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                _uiState.update { it.copy(isPlaying = isPlaying) }
                if (!isPlaying) {
                    persistCurrentProgressSnapshot()
                }
                syncPlaybackBridge(startServiceIfNeeded = false)
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                val buffering = playbackState == Player.STATE_BUFFERING
                val dur = player.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L
                _uiState.update {
                    it.copy(
                        isBuffering = buffering,
                        durationMs = dur
                    )
                }
                if (playbackState == Player.STATE_ENDED) {
                    persistCurrentProgressSnapshot(forceClear = true)
                    val st = _uiState.value
                    if (st.loopMode == LoopMode.LOOP_ONE) {
                        player.seekTo(0L)
                        player.play()
                        return
                    }
                    if (st.svpConfig.autoPlayQueue && st.hasNextInQueue && !st.isUpNextDismissed) {
                        playNextInQueue()
                    } else {
                        syncPlaybackBridge(startServiceIfNeeded = false)
                    }
                }
            }

            override fun onRenderedFirstFrame() {
                if (!_uiState.value.hasRenderedFirstFrame) {
                    _uiState.update { it.copy(hasRenderedFirstFrame = true) }
                    Log.d(TAG, "first video frame rendered")
                }
                // Only a rendered frame proves the stream is alive; a READY state alone can precede
                // a 403 storm. Re-arming the YouTube re-resolve budget only here keeps a dead stream
                // from looping through fresh resolves forever.
                youtubeReResolveAttempts = 0
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    _uiState.update {
                        it.copy(
                            videoWidth = videoSize.width,
                            videoHeight = videoSize.height,
                            isVerticalVideo = videoSize.height > videoSize.width
                        )
                    }
                }
            }

            override fun onTracksChanged(tracks: Tracks) {
                updateAvailableTracks(tracks)
            }

            override fun onCues(cueGroup: CueGroup) {
                val lines = cueGroup.cues.mapNotNull { cue ->
                    cue.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                }
                val delayMs = _uiState.value.svpConfig.subtitleStyle.delayMs
                val hasExternal = _uiState.value.externalSubtitle != null
                if (!hasExternal && delayMs > 0L && lines.isNotEmpty()) {
                    embeddedCueDelayJob?.cancel()
                    embeddedCueDelayJob = viewModelScope.launch {
                        delay(delayMs.coerceAtMost(5_000L))
                        _uiState.update { it.copy(activeSubtitleCues = lines) }
                    }
                } else {
                    embeddedCueDelayJob?.cancel()
                    _uiState.update { it.copy(activeSubtitleCues = lines) }
                }
            }

            override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
                // Embedded MP4/MKV title tags are often scene-style names
                // ("Show.Name.S01E05.1080p.WEB-DL.x265") -> parse into "Show Name · S01E05".
                val embeddedTitle = ExternalIntentParser.formatMediaTitle(
                    mediaMetadata.title?.toString() ?: mediaMetadata.displayTitle?.toString()
                ) ?: return
                val current = _uiState.value.currentMedia ?: return
                val shouldUpgradeTitle = !currentMediaHasExplicitTitle ||
                    ExternalIntentParser.isGenericFallbackTitle(current.title)
                if (shouldUpgradeTitle && current.title != embeddedTitle) {
                    val updated = current.copy(title = embeddedTitle)
                    _uiState.update { it.copy(currentMedia = updated) }
                    if (updated.sourceType != StreamSourceType.LOCAL_FILE) {
                        viewModelScope.launch {
                            preferencesRepo.addRecentStream(
                                RecentStreamItem(
                                    id = updated.originalUrl,
                                    title = updated.title,
                                    url = updated.originalUrl,
                                    sourceType = updated.sourceType,
                                    thumbnailUrl = updated.thumbnailUrl,
                                    subtitle = "${updated.author} • ${updated.qualityLabel}",
                                    lastPlayedMs = System.currentTimeMillis()
                                )
                            )
                        }
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                val current = _uiState.value.currentMedia
                val isHttpStatusError = error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
                if (isHttpStatusError && current != null) {
                    failedStreamUrls.add(current.videoUrl)
                    val fallbackOption = current.availableQualities.firstOrNull { opt ->
                        opt.videoUrl !in failedStreamUrls
                    }
                    if (fallbackOption != null) {
                        selectQuality(fallbackOption)
                        return
                    }
                }

                // Every quality from the current resolution is gone. googlevideo URLs are short-lived
                // and can start returning 403 after a while (or the first byte probe passed while the
                // real stream was already throttled), so re-resolve for fresh URLs and resume where
                // the viewer was instead of making them tap Verify / refresh by hand. Guarded by
                // the signature set so a resolver handing back the same stale URLs cannot spin;
                // the budget re-arms only after a frame actually renders.
                val currentSignature = current?.let {
                    YouTubeStreamRecovery.signatureOf(it.videoUrl, it.audioUrl)
                }
                val currentAlreadyFailed = current != null && YouTubeStreamRecovery.isFailedSignature(
                    url = current.videoUrl,
                    audioUrl = current.audioUrl,
                    alreadyFailedSignatures = failedStreamSignatures
                )
                if (currentSignature != null) failedStreamSignatures.add(currentSignature)
                val isYtExpiredStream = current != null && YouTubeStreamRecovery.shouldReResolve(
                    sourceType = current.sourceType,
                    isHttpStatusError = isHttpStatusError,
                    isIoUnspecifiedError = error.errorCode == PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
                    attemptsSoFar = youtubeReResolveAttempts
                ) && !currentAlreadyFailed
                if (isYtExpiredStream) {
                    youtubeReResolveAttempts++
                    val resumePos = _uiState.value.positionMs.coerceAtLeast(0L)
                    Log.d(TAG, "YouTube URLs rejected after resolve; re-resolving fresh links at $resumePos ms")
                    failedStreamUrls.clear()
                    openStreamUrl(
                        rawUrl = current!!.originalUrl,
                        customTitle = if (currentMediaHasExplicitTitle) current.title else null,
                        startPositionMs = resumePos,
                        hasExplicitTitle = currentMediaHasExplicitTitle
                    )
                    return
                }

                // Recover gracefully once from transient MediaCodec surface/rotation decode glitches
                val isDecodeError = error.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED ||
                    error.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED
                if (isDecodeError && current != null && decoderRecoveryAttempts < 2) {
                    decoderRecoveryAttempts++
                    val resumePos = _uiState.value.positionMs.coerceAtLeast(0L)
                    startExoPlayerWithMedia(current, startPositionMs = resumePos)
                    return
                }

                val httpCodeDetail = (error.cause as? HttpDataSource.InvalidResponseCodeException)
                    ?.let { "HTTP ${it.responseCode}" }
                val detail = httpCodeDetail ?: error.localizedMessage ?: "Stream unreachable"
                val isYt = current?.sourceType == StreamSourceType.YOUTUBE
                _uiState.update {
                    it.copy(
                        isBuffering = false,
                        isPlaying = false,
                        isYouTubeError = isYt,
                        pendingYouTubeVideoId = if (isYt) {
                            YouTubeStreamResolver.extractYouTubeVideoId(current.originalUrl)
                                ?: it.pendingYouTubeVideoId
                        } else it.pendingYouTubeVideoId,
                        pendingYouTubeUrl = if (isYt) current.originalUrl else it.pendingYouTubeUrl,
                        errorMessage = if (isYt) {
                            "Playback error (${error.errorCodeName} • $detail). Tap \"Verify / Sign in to YouTube\" below or try another quality."
                        } else {
                            "Playback error (${error.errorCodeName} • $detail). Try another quality or stream."
                        }
                    )
                }
            }
        })
        // Playback has no other instrumentation, which makes a user-reported "it stopped" stall hard
        // to diagnose after the fact. Log state transitions and load failures so logcat always shows
        // whether a stall was a network wait, an HTTP error, or a decode fault.
        player.addAnalyticsListener(object : AnalyticsListener {
            override fun onTracksChanged(
                eventTime: AnalyticsListener.EventTime,
                tracks: Tracks
            ) {
                // The declared video track frame rate is stable, unlike a per-frame PTS estimate
                // that follows decoder frame drops. The SVP HUD uses it as the source cadence.
                val declaredFps = tracks.groups
                    .asSequence()
                    .filter { it.type == C.TRACK_TYPE_VIDEO }
                    .flatMap { group ->
                        (0 until group.length).asSequence().mapNotNull { index ->
                            runCatching { group.getTrackFormat(index).frameRate }.getOrNull()
                        }
                    }
                    .firstOrNull { it.isFinite() && it > 1f }
                    ?: 0f
                applyDeclaredVideoFrameRate(declaredFps, "onTracksChanged")
                tracks.groups.asSequence()
                    .filter { it.type == C.TRACK_TYPE_VIDEO && it.length > 0 }
                    .mapNotNull { group -> runCatching { group.getTrackFormat(0) }.getOrNull() }
                    .firstOrNull()
                    ?.let(::applyHdrSource)
            }

            override fun onVideoInputFormatChanged(
                eventTime: AnalyticsListener.EventTime,
                format: androidx.media3.common.Format,
                decoderReuseEvaluation: androidx.media3.exoplayer.DecoderReuseEvaluation?
            ) {
                // Progressive MP4 streams usually carry no frame rate in the manifest; the container
                // value only arrives with the first decoded input format.
                applyDeclaredVideoFrameRate(format.frameRate, "onVideoInputFormatChanged")
                applyHdrSource(format)
            }

            override fun onPlaybackStateChanged(
                eventTime: AnalyticsListener.EventTime,
                state: Int
            ) {
                // Budget re-arm lives in Player.Listener.onRenderedFirstFrame: READY can precede
                // a 403 storm (or sit at 0 frames presented), so it must never reset attempts.
                val label = when (state) {
                    Player.STATE_IDLE -> "IDLE"
                    Player.STATE_BUFFERING -> "BUFFERING"
                    Player.STATE_READY -> "READY"
                    Player.STATE_ENDED -> "ENDED"
                    else -> "STATE_$state"
                }
                Log.d(TAG, "player state=$label playWhenReady=${_uiState.value.isPlaying}")
            }

            override fun onLoadError(
                eventTime: AnalyticsListener.EventTime,
                loadEventInfo: androidx.media3.exoplayer.source.LoadEventInfo,
                mediaLoadData: androidx.media3.exoplayer.source.MediaLoadData,
                error: java.io.IOException,
                wasCanceled: Boolean
            ) {
                val codeDetail =
                    (error as? HttpDataSource.InvalidResponseCodeException)?.let { "HTTP ${it.responseCode}" }
                Log.w(
                    TAG,
                    "load error (${error.javaClass.simpleName}): ${codeDetail ?: error.message} cancelled=$wasCanceled"
                )
            }
        })
        exoPlayer = player
        audioEnhancement.attach(player.audioSessionId, _uiState.value.svpConfig.audioEnhancement)
    }

    /**
     * HDR10 (PQ) and HLG tracks get the ACES tone-map automatically, but only when the user's
     * "Auto HDR Tone-Map" switch is on; SDR tracks always bypass it. Non-video formats (audio
     * renders) are ignored so they cannot clear the flag mid-playback.
     */
    private fun applyHdrSource(format: androidx.media3.common.Format) {
        val mime = format.sampleMimeType ?: return
        if (!mime.startsWith("video/")) return
        val ci = format.colorInfo
        val transfer = when (ci?.colorTransfer) {
            C.COLOR_TRANSFER_ST2084 -> VideoColorTransfer.PQ_HDR10
            C.COLOR_TRANSFER_HLG -> VideoColorTransfer.HLG
            else -> VideoColorTransfer.SDR
        }
        val space = when (ci?.colorSpace) {
            C.COLOR_SPACE_BT2020 -> VideoColorSpace.BT2020
            C.COLOR_SPACE_BT601 -> VideoColorSpace.BT601
            else -> VideoColorSpace.BT709
        }
        val range = if (ci?.colorRange == C.COLOR_RANGE_FULL) {
            VideoColorRange.FULL
        } else {
            VideoColorRange.LIMITED
        }
        val metadata = VideoColorMetadata.fromCodecAndColor(
            codecMime = mime,
            codecs = format.codecs,
            bitDepth = ci?.lumaBitdepth?.takeIf { it > 0 },
            colorTransfer = transfer,
            colorSpace = space,
            colorRange = range
        ) ?: VideoColorMetadata.empty()
        val isHdr = metadata.isHdr
        if (isHdr != _uiState.value.isHdrSource || metadata != _uiState.value.videoColorMetadata) {
            Log.d(TAG, "color metadata=$metadata (badge=${metadata.badgeLabel})")
            _uiState.update { it.copy(isHdrSource = isHdr, videoColorMetadata = metadata) }
        }
    }

    private fun applyDeclaredVideoFrameRate(fps: Float, source: String) {
        val sanitized = if (fps.isFinite() && fps in 1f..240f) fps else 0f
        // These callbacks only fire on track/format changes (a handful per session), so log every
        // one: an "unchanged" line is what proves the container simply kept the same cadence after a
        // quality switch, instead of the hook silently not running.
        val previous = _uiState.value.sourceFrameRate
        if (sanitized == previous) {
            Log.d(TAG, "declared video frameRate unchanged=$sanitized (§$source)")
            return
        }
        Log.d(TAG, "declared video frameRate=$sanitized (was $previous, §$source)")
        _uiState.update { it.copy(sourceFrameRate = sanitized) }
    }

    private fun repeatModeFor(mode: LoopMode): Int =
        if (mode == LoopMode.LOOP_ONE) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF

    /** True when the audio effects chain opened at least one platform effect. */
    val isAudioEnhancementSupported: Boolean
        get() = audioEnhancement.isSupported

    private fun observePreferences() {
        // Hydrate persisted config and theme once on startup so ViewModel stays the
        // authoritative in-memory source of truth during rapid slider drags (preventing
        // stale DataStore writes or periodic watch-progress saves from resetting sliders).
        viewModelScope.launch {
            val savedConfig = preferencesRepo.svpConfigFlow.first()
            _uiState.update { it.copy(svpConfig = savedConfig) }
            audioEnhancement.applyConfig(savedConfig.audioEnhancement)
            audioDelayProcessor.setDelayMs(savedConfig.audioEnhancement.audioDelayMs)
        }
        viewModelScope.launch {
            val savedTheme = preferencesRepo.themeModeFlow.first()
            _uiState.update { it.copy(themeMode = savedTheme) }
        }
        viewModelScope.launch {
            preferencesRepo.recentStreamsFlow.collect { history ->
                _uiState.update { it.copy(recentStreams = history) }
            }
        }
        viewModelScope.launch {
            preferencesRepo.watchProgressFlow.collect { progressMap ->
                _uiState.update { it.copy(watchProgress = progressMap) }
            }
        }
    }

    private fun startPositionPolling() {
        positionPollJob?.cancel()
        positionPollJob = viewModelScope.launch(Dispatchers.Main) {
            var ticks = 0
            while (isActive) {
                val player = exoPlayer
                if (player != null && _uiState.value.currentMedia != null) {
                    var pos = player.currentPosition.coerceAtLeast(0L)
                    val dur = player.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: _uiState.value.durationMs
                    val buf = player.bufferedPosition.coerceAtLeast(0L)
                    val loopState = _uiState.value
                    val abLoopTarget = AbLoopBounds.seekTarget(
                        loopMode = loopState.loopMode,
                        startMs = loopState.abLoopStartMs,
                        endMs = loopState.abLoopEndMs,
                        positionMs = pos,
                        durationMs = dur
                    )
                    if (abLoopTarget != null) {
                        player.seekTo(abLoopTarget)
                        pos = abLoopTarget
                    }
                    _uiState.update {
                        it.copy(
                            positionMs = pos,
                            durationMs = dur,
                            bufferedPositionMs = buf
                        )
                    }
                    updatePlaybackHints(pos, dur)
                    ticks++
                    if (ticks % 12 == 0 && player.isPlaying) {
                        persistCurrentProgressSnapshot()
                        syncPlaybackBridge(startServiceIfNeeded = false)
                    }
                }
                delay(250L)
            }
        }
    }

    private fun updatePlaybackHints(positionMs: Long, durationMs: Long) {
        val st = _uiState.value
        if (st.currentMedia == null) return
        val chapterTitle = ChapterSkip.currentChapter(st.chapters, positionMs)?.title
        val communityStart = communitySkipStartMs
        val communityEnd = communitySkipEndMs
        val suggestion = SkipHintEngine.evaluate(
            chapters = st.chapters,
            positionMs = positionMs,
            communityStartMs = communityStart,
            communityEndMs = communityEnd,
            customSkipStartSec = st.svpConfig.customSkipStartSeconds,
            customSkipEndSec = st.svpConfig.customSkipEndSeconds
        ).suggestion

        val remaining = durationMs - positionMs
        val countdown = if (
            !st.isUpNextDismissed &&
            st.svpConfig.autoPlayQueue &&
            st.hasNextInQueue &&
            durationMs > 20_000L &&
            remaining in 1L..10_000L
        ) {
            ((remaining + 999L) / 1_000L).toInt().coerceIn(1, 5)
        } else null

        if (
            chapterTitle != st.currentChapterTitle ||
            suggestion != st.skipIntroSuggestion ||
            countdown != st.upNextCountdownSeconds
        ) {
            _uiState.update {
                it.copy(
                    currentChapterTitle = chapterTitle,
                    skipIntroSuggestion = suggestion,
                    upNextCountdownSeconds = countdown
                )
            }
        }
    }

    private fun applyMediaExtras(media: ResolvedMedia) {
        communitySkipStartMs = null
        communitySkipEndMs = null
        _uiState.update {
            it.copy(
                chapters = media.chapters,
                currentChapterTitle = ChapterSkip.currentChapter(media.chapters, it.positionMs)?.title,
                skipIntroSuggestion = null,
                isUpNextDismissed = false,
                upNextCountdownSeconds = null
            )
        }
        if (media.sourceType == StreamSourceType.LOCAL_FILE) {
            viewModelScope.launch(Dispatchers.IO) {
                val chapters = LocalMediaMetadata.extractChapters(appContext, Uri.parse(media.originalUrl))
                if (chapters.isNotEmpty() && _uiState.value.currentMedia?.originalUrl == media.originalUrl) {
                    _uiState.update { it.copy(chapters = chapters) }
                }
            }
        } else if (media.chapters.isEmpty()) {
            launchCommunitySkipLookup(media)
        }
    }

    private fun launchCommunitySkipLookup(media: ResolvedMedia) {
        communitySkipJob?.cancel()
        val parsed = ExternalIntentParser.parseMediaTitle(media.title) ?: return
        val season = parsed.season ?: return
        val episode = parsed.episode ?: return
        if (!parsed.isSeries) return
        communitySkipJob = viewModelScope.launch {
            val window = CommunitySkipService.fetchOpeningWindow(
                client = okHttpClient,
                seriesTitle = parsed.title,
                season = season,
                episode = episode
            ) ?: return@launch
            if (_uiState.value.currentMedia?.originalUrl == media.originalUrl) {
                communitySkipStartMs = window.startMs
                communitySkipEndMs = window.endMs
            }
        }
    }

    fun attachDecoderSurface(surface: Surface) {
        val action = {
            if (surface.isValid) {
                activeDecoderSurface = surface
                exoPlayer?.setVideoSurface(surface)
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            action()
        } else {
            mainHandler.post(action)
        }
    }

    fun detachDecoderSurface(surface: Surface? = null) {
        val action = {
            if (surface == null || activeDecoderSurface === surface) {
                if (surface != null) {
                    exoPlayer?.clearVideoSurface(surface)
                } else {
                    exoPlayer?.clearVideoSurface()
                }
                activeDecoderSurface = null
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            action()
        } else {
            mainHandler.post(action)
        }
    }

    fun onGpuCapabilitiesDetected(caps: GpuCapabilities) {
        _uiState.update { it.copy(gpuCapabilities = caps) }
    }

    fun onTelemetryUpdate(telemetry: InterpolationTelemetry) {
        _uiState.update { it.copy(telemetry = telemetry) }
    }

    fun updateUrlInput(value: String) {
        _uiState.update { it.copy(urlInput = value, errorMessage = null) }
    }

    fun setTab(tab: AppTab) {
        if (tab != AppTab.PLAYER && _uiState.value.isSpeedBoostActive) endSpeedBoost()
        _uiState.update {
            it.copy(
                activeTab = tab,
                isFullscreen = if (tab != AppTab.PLAYER) false else it.isFullscreen,
                isControlsLocked = if (tab != AppTab.PLAYER) false else it.isControlsLocked,
                isSpeedBoostActive = if (tab != AppTab.PLAYER) false else it.isSpeedBoostActive
            )
        }
    }

    /** Drag-down / mini button: shrink the live surface into Home's docked Now Playing strip. */
    fun minimizeToMiniPlayer() {
        endSpeedBoost()
        _uiState.update {
            it.copy(
                activeTab = AppTab.HOME,
                isFullscreen = false,
                isControlsLocked = false
            )
        }
    }

    fun expandMiniPlayer() {
        _uiState.update { it.copy(activeTab = AppTab.PLAYER) }
    }

    fun dismissUpNextCountdown() {
        _uiState.update { it.copy(isUpNextDismissed = true, upNextCountdownSeconds = null) }
    }

    fun setFullscreen(fullscreen: Boolean) {
        _uiState.update {
            it.copy(
                isFullscreen = fullscreen,
                isControlsLocked = controlsLockedAfterFullscreenChange(it.isControlsLocked, fullscreen),
                manualZoom = 1.0f,
                panOffsetX = 0f,
                panOffsetY = 0f
            )
        }
    }

    // --- Screen Lock Mode ---

    fun setControlsLocked(locked: Boolean) {
        _uiState.update { it.copy(isControlsLocked = locked) }
    }

    fun toggleControlsLock() {
        _uiState.update { it.copy(isControlsLocked = !it.isControlsLocked) }
    }

    // --- Loop Mode (Repeat One & A–B) ---

    fun setLoopMode(mode: LoopMode) {
        _uiState.update { it.copy(loopMode = mode) }
        exoPlayer?.repeatMode = repeatModeFor(mode)
    }

    fun cycleLoopMode() {
        setLoopMode(_uiState.value.loopMode.next())
    }

    fun markAbLoopStart() {
        val st = _uiState.value
        val positionMs = exoPlayer?.currentPosition?.coerceAtLeast(0L) ?: st.positionMs
        val bounds = AbLoopBounds(st.abLoopStartMs, st.abLoopEndMs)
            .withStart(positionMs, st.durationMs)
        _uiState.update {
            it.copy(
                loopMode = LoopMode.AB_LOOP,
                abLoopStartMs = bounds.startMs,
                abLoopEndMs = bounds.endMs
            )
        }
        exoPlayer?.repeatMode = repeatModeFor(LoopMode.AB_LOOP)
    }

    fun markAbLoopEnd() {
        val st = _uiState.value
        val positionMs = exoPlayer?.currentPosition?.coerceAtLeast(0L) ?: st.positionMs
        val bounds = AbLoopBounds(st.abLoopStartMs, st.abLoopEndMs)
            .withEnd(positionMs, st.durationMs)
        _uiState.update {
            it.copy(
                loopMode = LoopMode.AB_LOOP,
                abLoopStartMs = bounds.startMs,
                abLoopEndMs = bounds.endMs
            )
        }
        exoPlayer?.repeatMode = repeatModeFor(LoopMode.AB_LOOP)
    }

    fun clearAbLoop() {
        _uiState.update {
            it.copy(
                loopMode = if (it.loopMode == LoopMode.AB_LOOP) LoopMode.OFF else it.loopMode,
                abLoopStartMs = null,
                abLoopEndMs = null
            )
        }
        exoPlayer?.repeatMode = repeatModeFor(_uiState.value.loopMode)
    }

    // --- Equalizer & Audio Enhancement ---

    fun updateAudioEnhancement(
        transform: (AudioEnhancementConfig) -> AudioEnhancementConfig
    ) {
        val next = transform(_uiState.value.svpConfig.audioEnhancement).sanitized()
        updateSvpConfig { it.copy(audioEnhancement = next) }
        audioEnhancement.applyConfig(next)
        audioDelayProcessor.setDelayMs(next.audioDelayMs)
    }

    fun setAudioEnhancementPreset(preset: AudioPreset) {
        updateAudioEnhancement { it.withPreset(preset, enable = true) }
    }

    fun resetAudioEnhancement() {
        updateAudioEnhancement { it.reset() }
    }

    fun setZoomPan(zoom: Float, panX: Float, panY: Float) {
        _uiState.update {
            it.copy(
                manualZoom = zoom.coerceIn(1.0f, 4.0f),
                panOffsetX = panX,
                panOffsetY = panY
            )
        }
    }

    fun resetZoomPan() {
        _uiState.update {
            it.copy(
                manualZoom = 1.0f,
                panOffsetX = 0f,
                panOffsetY = 0f
            )
        }
    }

    fun setFullscreenScaleMode(mode: VideoScaleMode) {
        resetZoomPan()
        updateSvpConfig { it.copy(fullscreenScaleMode = mode) }
    }

    fun clearError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    fun dismissSharedBanner() {
        _uiState.update { it.copy(sharedBannerMessage = null) }
    }

    fun handleIncomingShareText(sharedText: String) {
        val extractedUrl = YouTubeStreamResolver.extractUrlFromText(sharedText)
        if (extractedUrl.isBlank()) return
        val inferredTitle = ExternalIntentParser.extractTitleFromSharedText(sharedText, extractedUrl)
        handleExternalStreamRequest(
            ExternalStreamRequest(
                url = extractedUrl,
                title = inferredTitle,
                hasExplicitTitle = inferredTitle != null
            )
        )
    }

    fun handleExternalStreamRequest(request: ExternalStreamRequest) {
        val cleanUrl = request.url.trim()
        if (cleanUrl.isBlank()) return
        val lower = cleanUrl.lowercase(Locale.US)
        if (lower.startsWith("content://") || lower.startsWith("file://")) {
            openLocalVideoUri(
                uri = Uri.parse(cleanUrl),
                displayName = request.title ?: "Shared Video",
                initialSubtitles = request.subtitles,
                startPositionMs = request.startPositionMs,
                hasExplicitTitle = request.hasExplicitTitle
            )
            return
        }
        val isYt = YouTubeStreamResolver.extractYouTubeVideoId(cleanUrl) != null
        val banner = when {
            isYt -> "YouTube link received — resolving stream for SVP interpolation"
            !request.title.isNullOrBlank() -> "Opening \"${request.title}\""
            else -> "Stream link received"
        }
        _uiState.update {
            it.copy(
                urlInput = cleanUrl,
                sharedBannerMessage = banner,
                errorMessage = null
            )
        }
        openStreamUrl(
            rawUrl = cleanUrl,
            customTitle = request.title,
            customHeaders = request.headers,
            initialSubtitles = request.subtitles,
            startPositionMs = request.startPositionMs,
            hasExplicitTitle = request.hasExplicitTitle
        )
    }

    fun openYouTubeVerifyDialog() {
        _uiState.update { it.copy(showYouTubeVerifyDialog = true) }
    }

    fun dismissYouTubeVerifyDialog() {
        _uiState.update { it.copy(showYouTubeVerifyDialog = false) }
    }

    fun retryAfterYouTubeVerify() {
        val retryUrl = _uiState.value.pendingYouTubeUrl
            ?: _uiState.value.currentMedia?.originalUrl
            ?: _uiState.value.urlInput
        _uiState.update { it.copy(showYouTubeVerifyDialog = false, errorMessage = null, isYouTubeError = false) }
        if (retryUrl.isNotBlank()) {
            openStreamUrl(retryUrl)
        }
    }

    suspend fun verifyYouTubeCandidate(candidate: ResolvedMedia): ResolvedMedia? =
        withContext(Dispatchers.IO) {
            streamResolver.verifyCandidatePlayable(candidate)
        }

    fun playCapturedYouTubeMedia(media: ResolvedMedia) {
        persistCurrentProgressSnapshot()
        failedStreamUrls.clear()
        failedStreamSignatures.clear()
        youtubeReResolveAttempts = 0
        currentMediaHasExplicitTitle = true
        intentExternalSubtitles = emptyList()
        val savedResume = resolveSavedResumePosition(media.originalUrl, 0L)
        _uiState.update {
            it.copy(
                activeTab = AppTab.PLAYER,
                showYouTubeVerifyDialog = false,
                currentMedia = media,
                hasRenderedFirstFrame = false,
                isResolving = false,
                resolvingMessage = "",
                errorMessage = null,
                isYouTubeError = false,
                isVerticalVideo = false,
                manualZoom = 1.0f,
                panOffsetX = 0f,
                panOffsetY = 0f,
                audioTracks = buildExternalAudioTrackOptions(media),
                subtitleTracks = emptyList(),
                areSubtitlesDisabled = false,
                externalSubtitle = null,
                activeSubtitleCues = emptyList(),
                onlineMediaMatches = emptyList(),
                selectedOnlineMediaMatch = null,
                onlineSubtitleResults = emptyList(),
                onlineSubtitleError = null,
                streamResetToken = it.streamResetToken + 1,
                sharedBannerMessage = null
            )
        }
        if (savedResume > 0L) showResumeNotice(savedResume)
        startExoPlayerWithMedia(media, startPositionMs = savedResume, externalSubtitle = null)
        syncPlaybackBridge(startServiceIfNeeded = false)
        viewModelScope.launch {
            preferencesRepo.addRecentStream(
                RecentStreamItem(
                    id = media.originalUrl,
                    title = media.title,
                    url = media.originalUrl,
                    sourceType = media.sourceType,
                    thumbnailUrl = media.thumbnailUrl,
                    subtitle = "${media.author} • ${media.qualityLabel}",
                    lastPlayedMs = System.currentTimeMillis()
                )
            )
        }
    }

    /**
     * Manual "Refresh stream" action: re-resolves the current media for fresh URLs and resumes at
     * the current position. Mainly useful for YouTube links whose googlevideo URLs expired.
     */
    fun refreshCurrentStream() {
        val state = _uiState.value
        val current = state.currentMedia
        if (current?.sourceType == StreamSourceType.LOCAL_FILE) return
        // A failed resolve has no currentMedia yet, so fall back to the URL that failed.
        val rawUrl = current?.originalUrl?.takeIf { it.isNotBlank() }
            ?: state.pendingYouTubeUrl?.takeIf { it.isNotBlank() }
            ?: return
        val resumePos = if (current != null) state.positionMs.coerceAtLeast(0L) else 0L
        failedStreamUrls.clear()
        failedStreamSignatures.clear()
        youtubeReResolveAttempts = 0
        Log.d(TAG, "Refreshing stream (${current?.sourceType ?: StreamSourceType.YOUTUBE}) at $resumePos ms")
        openStreamUrl(
            rawUrl = rawUrl,
            customTitle = if (currentMediaHasExplicitTitle) current?.title else null,
            startPositionMs = resumePos,
            hasExplicitTitle = currentMediaHasExplicitTitle
        )
    }

    fun openStreamUrl(
        rawUrl: String,
        customTitle: String? = null,
        customHeaders: Map<String, String> = emptyMap(),
        initialSubtitles: List<ExternalSubtitleConfig> = emptyList(),
        startPositionMs: Long = 0L,
        hasExplicitTitle: Boolean = !customTitle.isNullOrBlank()
    ) {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) {
            _uiState.update { it.copy(errorMessage = "Enter a video URL or YouTube link first.", isYouTubeError = false) }
            return
        }

        persistCurrentProgressSnapshot()
        val ytId = YouTubeStreamResolver.extractYouTubeVideoId(trimmed)
        val isYt = ytId != null
        val playlistId = YouTubePlaylistUrls.extractPlaylistId(trimmed)
        if (playlistId != null && ytId == null) {
            importYouTubePlaylistAndPlay(playlistId)
            return
        }
        if (playlistId != null) {
            importYouTubePlaylistInBackground(playlistId, preferredVideoUrl = "https://www.youtube.com/watch?v=$ytId")
        }
        resolveJob?.cancel()
        resolveJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    activeTab = AppTab.PLAYER,
                    isResolving = true,
                    resolvingMessage = if (isYt) "Resolving YouTube stream & adaptive tracks…" else "Connecting to stream…",
                    errorMessage = null,
                    isYouTubeError = false,
                    pendingYouTubeVideoId = ytId ?: it.pendingYouTubeVideoId,
                    pendingYouTubeUrl = if (isYt) trimmed else it.pendingYouTubeUrl
                )
            }

            when (val result = streamResolver.resolve(trimmed, customTitle, customHeaders)) {
                is StreamResolutionResult.Success -> {
                    val media = result.media
                    failedStreamUrls.clear()
                    decoderRecoveryAttempts = 0
                    // The failed-signature set survives automatic re-resolves so stale URLs cannot loop.
                    val incomingSignature = YouTubeStreamRecovery.signatureOf(media.videoUrl, media.audioUrl)
                    if (YouTubeStreamRecovery.isFailedSignature(
                            url = media.videoUrl,
                            audioUrl = media.audioUrl,
                            alreadyFailedSignatures = failedStreamSignatures
                        )
                    ) {
                        Log.d(TAG, "resolver returned already-failed signature; keeping failed-set guard")
                    } else {
                        val previousMedia = _uiState.value.currentMedia
                        if (previousMedia == null ||
                            YouTubeStreamRecovery.signatureOf(previousMedia.videoUrl, previousMedia.audioUrl) != incomingSignature
                        ) {
                            failedStreamSignatures.clear()
                            if (previousMedia == null || previousMedia.originalUrl != media.originalUrl) {
                                youtubeReResolveAttempts = 0
                            }
                        }
                    }
                    currentMediaHasExplicitTitle = hasExplicitTitle || media.sourceType == StreamSourceType.YOUTUBE
                    intentExternalSubtitles = initialSubtitles
                    val primarySub = initialSubtitles.firstOrNull()
                    val effectiveStartMs = resolveSavedResumePosition(media.originalUrl, startPositionMs)
                    val resolvedVideoId = YouTubeStreamResolver.extractYouTubeVideoId(media.originalUrl)
                        ?: YouTubeStreamResolver.extractYouTubeVideoId(trimmed)
                    val matchedQueueIdx = _uiState.value.upNextQueue.indexOfFirst { item ->
                        item.url == media.originalUrl || item.url == trimmed ||
                            (resolvedVideoId != null &&
                                YouTubeStreamResolver.extractYouTubeVideoId(item.url) == resolvedVideoId)
                    }
                    _uiState.update {
                        it.copy(
                            currentMedia = media,
                            hasRenderedFirstFrame = false,
                            isResolving = false,
                            resolvingMessage = "",
                            errorMessage = null,
                            isYouTubeError = false,
                            isVerticalVideo = false,
                            manualZoom = 1.0f,
                            panOffsetX = 0f,
                            panOffsetY = 0f,
                            audioTracks = buildExternalAudioTrackOptions(media),
                            subtitleTracks = emptyList(),
                            areSubtitlesDisabled = false,
                            externalSubtitle = primarySub,
                            activeSubtitleCues = emptyList(),
                            onlineMediaMatches = emptyList(),
                            selectedOnlineMediaMatch = null,
                            onlineSubtitleResults = emptyList(),
                            onlineSubtitleError = null,
                            streamResetToken = it.streamResetToken + 1,
                            sharedBannerMessage = null,
                            currentQueueIndex = if (matchedQueueIdx >= 0) matchedQueueIdx else it.currentQueueIndex
                        )
                    }
                    if (startPositionMs <= 0L && effectiveStartMs > 0L) {
                        showResumeNotice(effectiveStartMs)
                    }
                    startExoPlayerWithMedia(
                        media = media,
                        startPositionMs = effectiveStartMs,
                        externalSubtitle = primarySub
                    )
                    syncPlaybackBridge(startServiceIfNeeded = false)
                    preferencesRepo.addRecentStream(
                        RecentStreamItem(
                            id = media.originalUrl,
                            title = media.title,
                            url = media.originalUrl,
                            sourceType = media.sourceType,
                            thumbnailUrl = media.thumbnailUrl,
                            subtitle = "${media.author} • ${media.qualityLabel}",
                            lastPlayedMs = System.currentTimeMillis()
                        )
                    )
                }
                is StreamResolutionResult.Failure -> {
                    _uiState.update {
                        it.copy(
                            isResolving = false,
                            resolvingMessage = "",
                            errorMessage = result.message,
                            isYouTubeError = result.isYouTube || result.requiresYouTubeSignIn,
                            pendingYouTubeVideoId = result.failedVideoId ?: ytId ?: it.pendingYouTubeVideoId,
                            pendingYouTubeUrl = if (isYt) trimmed else it.pendingYouTubeUrl
                        )
                    }
                }
            }
        }
    }

    fun openLocalVideoUri(
        uri: Uri,
        displayName: String,
        initialSubtitles: List<ExternalSubtitleConfig> = emptyList(),
        startPositionMs: Long = 0L,
        hasExplicitTitle: Boolean = false
    ) {
        persistCurrentProgressSnapshot()
        val url = uri.toString()
        val media = ResolvedMedia(
            title = displayName.ifBlank { "Local Video" },
            author = "Device Storage",
            videoUrl = url,
            audioUrl = null,
            originalUrl = url,
            sourceType = StreamSourceType.LOCAL_FILE,
            qualityLabel = "Local File",
            availableQualities = listOf(QualityOption("Original", url))
        )
        currentMediaHasExplicitTitle = hasExplicitTitle
        intentExternalSubtitles = initialSubtitles
        val primarySub = initialSubtitles.firstOrNull()
        val effectiveStartMs = resolveSavedResumePosition(url, startPositionMs)
        val matchedQueueIdx = _uiState.value.upNextQueue.indexOfFirst { it.url == url }
        _uiState.update {
            it.copy(
                activeTab = AppTab.PLAYER,
                currentMedia = media,
                hasRenderedFirstFrame = false,
                isResolving = false,
                errorMessage = null,
                isVerticalVideo = false,
                manualZoom = 1.0f,
                panOffsetX = 0f,
                panOffsetY = 0f,
                audioTracks = emptyList(),
                subtitleTracks = emptyList(),
                areSubtitlesDisabled = false,
                externalSubtitle = primarySub,
                activeSubtitleCues = emptyList(),
                onlineMediaMatches = emptyList(),
                selectedOnlineMediaMatch = null,
                onlineSubtitleResults = emptyList(),
                onlineSubtitleError = null,
                streamResetToken = it.streamResetToken + 1,
                currentQueueIndex = if (matchedQueueIdx >= 0) matchedQueueIdx else it.currentQueueIndex
            )
        }
        if (startPositionMs <= 0L && effectiveStartMs > 0L) {
            showResumeNotice(effectiveStartMs)
        }
        startExoPlayerWithMedia(
            media = media,
            startPositionMs = effectiveStartMs,
            externalSubtitle = primarySub
        )
        syncPlaybackBridge(startServiceIfNeeded = false)
    }

    fun selectQuality(option: QualityOption) {
        val current = _uiState.value.currentMedia ?: return
        val resumePos = exoPlayer?.currentPosition?.coerceAtLeast(0L) ?: 0L
        val keepSelectedExternalAudio = option.audioUrl != null &&
            current.availableAudioTracks.size > 1 &&
            !current.audioUrl.isNullOrBlank()
        val chosenAudioUrl = if (keepSelectedExternalAudio) current.audioUrl else option.audioUrl
        val chosenAudioHeaders = if (keepSelectedExternalAudio) {
            current.audioHeaders
        } else if (option.audioHeaders.isNotEmpty()) {
            option.audioHeaders
        } else {
            current.audioHeaders
        }
        val updated = current.copy(
            videoUrl = option.videoUrl,
            audioUrl = chosenAudioUrl,
            qualityLabel = option.label,
            headers = if (option.headers.isNotEmpty()) option.headers else current.headers,
            audioHeaders = chosenAudioHeaders,
            mimeType = option.mimeType,
            reportedFps = option.fps.takeIf { it > 0 }?.toFloat() ?: current.reportedFps
        )
        _uiState.update {
            it.copy(
                currentMedia = updated,
                hasRenderedFirstFrame = false,
                audioTracks = buildExternalAudioTrackOptions(updated).ifEmpty { it.audioTracks },
                streamResetToken = it.streamResetToken + 1,
                errorMessage = null
            )
        }
        startExoPlayerWithMedia(updated, startPositionMs = resumePos)
    }

    private fun buildMediaSourceFactory(headers: Map<String, String>): DefaultMediaSourceFactory {
        val httpFactory = OkHttpDataSource.Factory(okHttpClient).apply {
            val userAgent = headers["User-Agent"] ?: "FlowSync-SVP-Player/1.0 (Android)"
            setUserAgent(userAgent)
            val extraHeaders = headers.filterKeys { !it.equals("User-Agent", ignoreCase = true) }
            if (extraHeaders.isNotEmpty()) {
                setDefaultRequestProperties(extraHeaders)
            }
        }
        return DefaultMediaSourceFactory(DefaultDataSource.Factory(appContext, httpFactory))
            .setLoadErrorHandlingPolicy(object : LoadErrorHandlingPolicy by DefaultLoadErrorHandlingPolicy() {
                override fun getRetryDelayMsFor(errorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
                    val cause = errorInfo.exception
                    if (cause is HttpDataSource.InvalidResponseCodeException &&
                        (cause.responseCode == 404 || cause.responseCode == 410)
                    ) {
                        return C.LENGTH_UNSET.toLong()
                    }
                    return if (errorInfo.errorCount < 3) {
                        1000L
                    } else if (errorInfo.errorCount < 6) {
                        // Media3 defaults back off at 5000/10000ms: stalling a black screen on
                        // that is what we saw live. Cap retries 3-5 at 1000ms so a 403 storm
                        // burns through to a fresh resolve fast; keep 10s for 6th+.
                        1000L
                    } else {
                        10000L
                    }
                }
            })
    }

    private fun startExoPlayerWithMedia(
        media: ResolvedMedia,
        startPositionMs: Long,
        externalSubtitle: ExternalSubtitleConfig? = _uiState.value.externalSubtitle,
        autoPlay: Boolean = true
    ) {
        viewModelScope.launch(Dispatchers.Main) {
            val player = exoPlayer ?: return@launch
            applyMediaExtras(media)
            try {
                val videoHeaders = media.headers.ifEmpty {
                    if (media.sourceType == StreamSourceType.YOUTUBE) {
                        NewPipeYouTubeExtractor.buildHeadersForStreamUrl(media.videoUrl)
                    } else emptyMap()
                }
                val videoSourceFactory = buildMediaSourceFactory(videoHeaders)

                val allExternalSubs = buildList {
                    externalSubtitle?.let { add(it) }
                    intentExternalSubtitles.forEach { candidate ->
                        if (none { it.uriString == candidate.uriString }) {
                            add(candidate)
                        }
                    }
                }
                val subtitleConfigs = allExternalSubs.mapIndexed { idx, sub ->
                    MediaItem.SubtitleConfiguration.Builder(Uri.parse(sub.uriString))
                        .setMimeType(sub.mimeType)
                        .setLanguage("en")
                        .setLabel(sub.displayName)
                        .apply {
                            if (idx == 0) {
                                setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                            }
                        }
                        .build()
                }

                val videoItem = MediaItem.Builder()
                    .setUri(media.videoUrl)
                    .apply {
                        if (!media.mimeType.isNullOrBlank()) {
                            setMimeType(media.mimeType)
                        }
                        if (subtitleConfigs.isNotEmpty()) {
                            setSubtitleConfigurations(subtitleConfigs)
                        }
                    }
                    .build()

                if (!media.audioUrl.isNullOrBlank()) {
                    val resolvedAudioHeaders = media.audioHeaders.ifEmpty {
                        val videoClient = NewPipeYouTubeExtractor.extractClientParam(media.videoUrl)
                        val audioClient = NewPipeYouTubeExtractor.extractClientParam(media.audioUrl)
                        if (
                            media.sourceType == StreamSourceType.YOUTUBE &&
                            audioClient != null &&
                            audioClient != videoClient
                        ) {
                            NewPipeYouTubeExtractor.buildHeadersForStreamUrl(media.audioUrl)
                        } else {
                            videoHeaders
                        }
                    }
                    val audioSourceFactory = if (resolvedAudioHeaders == videoHeaders) {
                        videoSourceFactory
                    } else {
                        buildMediaSourceFactory(resolvedAudioHeaders)
                    }

                    val videoSource = videoSourceFactory.createMediaSource(videoItem)
                    val audioSource = audioSourceFactory.createMediaSource(MediaItem.fromUri(media.audioUrl))
                    val merged = MergingMediaSource(videoSource, audioSource)
                    player.setMediaSource(merged, startPositionMs)
                } else {
                    val singleSource = videoSourceFactory.createMediaSource(videoItem)
                    player.setMediaSource(singleSource, startPositionMs)
                }

                // Restarting the same media (decode recovery, quality fallback) reuses this path;
                // clear the frame flag so a stale `true` from the previous attempt cannot re-arm
                // the re-resolve budget before any frame is actually rendered.
                _uiState.update { it.copy(hasRenderedFirstFrame = false) }
                activeDecoderSurface?.let { player.setVideoSurface(it) }
                player.playbackParameters = PlaybackParameters(_uiState.value.playbackSpeed)
                player.prepare()
                player.playWhenReady = autoPlay
                if (autoPlay && media.sourceType == StreamSourceType.YOUTUBE) {
                    val expectedStart = startPositionMs.coerceAtLeast(0L)
                    viewModelScope.launch(Dispatchers.Main) {
                        delay(4_500L)
                        val p = exoPlayer
                        if (p === player &&
                            p.playWhenReady &&
                            p.playbackState == Player.STATE_BUFFERING &&
                            p.currentPosition <= expectedStart + 500L
                        ) {
                            Log.w(TAG, "YouTube startup buffer stall detected; nudging seek flush")
                            activeDecoderSurface?.takeIf { it.isValid }?.let { p.setVideoSurface(it) }
                            p.seekTo(p.currentPosition.coerceAtLeast(0L))
                            p.play()
                        }
                    }
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isBuffering = false,
                        isPlaying = false,
                        errorMessage = "Could not load stream: ${e.localizedMessage ?: "Unsupported format"}"
                    )
                }
            }
        }
    }

    private fun buildExternalAudioTrackOptions(media: ResolvedMedia): List<MediaTrackOption> {
        if (media.availableAudioTracks.isEmpty() || media.audioUrl.isNullOrBlank()) return emptyList()
        val activeUrl = media.audioUrl
        val hasExactMatch = media.availableAudioTracks.any { it.audioUrl == activeUrl }
        return media.availableAudioTracks.mapIndexed { idx, track ->
            val selected = if (hasExactMatch) {
                track.audioUrl == activeUrl
            } else {
                track.isOriginal || idx == 0
            }
            MediaTrackOption(
                id = track.id,
                groupIndex = -1,
                trackIndex = idx,
                label = track.label,
                language = track.language,
                detail = track.detail,
                isSelected = selected,
                isOriginal = track.isOriginal,
                streamUrl = track.audioUrl,
                streamHeaders = track.headers
            )
        }
    }

    fun selectAudioTrack(option: MediaTrackOption) {
        if (!option.streamUrl.isNullOrBlank()) {
            val current = _uiState.value.currentMedia ?: return
            val player = exoPlayer
            val resumePos = player?.currentPosition?.coerceAtLeast(0L) ?: _uiState.value.positionMs
            val wasPlaying = player?.isPlaying ?: true
            val resolvedHeaders = option.streamHeaders.ifEmpty {
                NewPipeYouTubeExtractor.buildHeadersForStreamUrl(option.streamUrl)
            }
            val updatedMedia = current.copy(
                audioUrl = option.streamUrl,
                audioHeaders = resolvedHeaders
            )
            _uiState.update { state ->
                state.copy(
                    currentMedia = updatedMedia,
                    audioTracks = state.audioTracks.map { it.copy(isSelected = it.id == option.id) }
                )
            }
            startExoPlayerWithMedia(
                media = updatedMedia,
                startPositionMs = resumePos,
                autoPlay = wasPlaying
            )
            return
        }

        viewModelScope.launch(Dispatchers.Main) {
            val player = exoPlayer ?: return@launch
            val group = player.currentTracks.groups.getOrNull(option.groupIndex) ?: return@launch
            if (group.type != C.TRACK_TYPE_AUDIO) return@launch
            player.trackSelectionParameters = player.trackSelectionParameters
                .buildUpon()
                .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, option.trackIndex))
                .build()
        }
    }

    fun selectSubtitleTrack(option: MediaTrackOption) {
        viewModelScope.launch(Dispatchers.Main) {
            val player = exoPlayer ?: return@launch
            val group = player.currentTracks.groups.getOrNull(option.groupIndex) ?: return@launch
            if (group.type != C.TRACK_TYPE_TEXT) return@launch
            player.trackSelectionParameters = player.trackSelectionParameters
                .buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, option.trackIndex))
                .build()
            _uiState.update { it.copy(areSubtitlesDisabled = false) }
        }
    }

    fun disableSubtitles() {
        viewModelScope.launch(Dispatchers.Main) {
            val player = exoPlayer ?: return@launch
            player.trackSelectionParameters = player.trackSelectionParameters
                .buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .build()
            _uiState.update {
                it.copy(
                    areSubtitlesDisabled = true,
                    activeSubtitleCues = emptyList()
                )
            }
        }
    }

    fun loadExternalSubtitleUri(uri: Uri, displayName: String) {
        val mimeType = inferSubtitleMimeType(displayName)
        applyExternalSubtitleConfig(
            ExternalSubtitleConfig(
                uriString = uri.toString(),
                displayName = displayName.ifBlank { "External Subtitles" },
                mimeType = mimeType
            )
        )
    }

    private fun applyExternalSubtitleConfig(subConfig: ExternalSubtitleConfig) {
        val media = _uiState.value.currentMedia ?: return
        val delayMs = _uiState.value.svpConfig.subtitleStyle.delayMs
        viewModelScope.launch {
            val effectiveSub = if (delayMs != 0L) {
                val shiftedUri = SubtitleTimeShifter.createShiftedSubtitleFile(
                    context = appContext,
                    sourceUriString = subConfig.sourceUriString,
                    mimeType = subConfig.mimeType,
                    delayMs = delayMs
                )
                if (shiftedUri != null) {
                    subConfig.copy(uriString = shiftedUri.toString())
                } else subConfig
            } else {
                subConfig.copy(uriString = subConfig.sourceUriString)
            }
            withContext(Dispatchers.Main) {
                val player = exoPlayer
                val resumePos = player?.currentPosition?.coerceAtLeast(0L) ?: _uiState.value.positionMs
                val wasPlaying = player?.isPlaying ?: true
                player?.let {
                    it.trackSelectionParameters = it.trackSelectionParameters
                        .buildUpon()
                        .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                        .build()
                }
                _uiState.update {
                    it.copy(
                        externalSubtitle = effectiveSub,
                        areSubtitlesDisabled = false,
                        activeSubtitleCues = emptyList(),
                        onlineSubtitleError = null
                    )
                }
                startExoPlayerWithMedia(
                    media = media,
                    startPositionMs = resumePos,
                    externalSubtitle = effectiveSub,
                    autoPlay = wasPlaying
                )
            }
        }
    }

    fun searchOnlineMediaTitles(query: String) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isSearchingOnlineSubtitles = true,
                    onlineSubtitleError = null,
                    selectedOnlineMediaMatch = null,
                    onlineSubtitleResults = emptyList()
                )
            }
            onlineSubtitleService.searchMediaTitles(query).fold(
                onSuccess = { matches ->
                    _uiState.update {
                        it.copy(
                            isSearchingOnlineSubtitles = false,
                            onlineMediaMatches = matches,
                            onlineSubtitleError = if (matches.isEmpty()) {
                                "No matching movies or shows found for \"$query\". Try a shorter title or IMDb ID (e.g. tt0111161)."
                            } else null
                        )
                    }
                    // If user typed a direct IMDb ID for a movie, fetch its subtitles immediately
                    if (matches.size == 1 && matches.first().type.equals("movie", ignoreCase = true) &&
                        query.trim().startsWith("tt", ignoreCase = true)
                    ) {
                        fetchOnlineSubtitlesForMatch(matches.first())
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isSearchingOnlineSubtitles = false,
                            onlineSubtitleError = err.localizedMessage ?: "Subtitle catalog search failed."
                        )
                    }
                }
            )
        }
    }

    fun fetchOnlineSubtitlesForMatch(match: OnlineMediaMatch, season: Int = 1, episode: Int = 1) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isSearchingOnlineSubtitles = true,
                    selectedOnlineMediaMatch = match,
                    onlineSubtitleError = null,
                    onlineSubtitleResults = emptyList()
                )
            }
            onlineSubtitleService.fetchSubtitlesForMedia(match, season, episode).fold(
                onSuccess = { subs ->
                    _uiState.update {
                        it.copy(
                            isSearchingOnlineSubtitles = false,
                            onlineSubtitleResults = subs,
                            onlineSubtitleError = if (subs.isEmpty()) {
                                "No subtitles found on OpenSubtitles v3 for this title/episode."
                            } else null
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isSearchingOnlineSubtitles = false,
                            onlineSubtitleError = err.localizedMessage ?: "Could not fetch subtitles from OpenSubtitles v3."
                        )
                    }
                }
            )
        }
    }

    fun clearOnlineSubtitleMatchSelection() {
        _uiState.update {
            it.copy(
                selectedOnlineMediaMatch = null,
                onlineSubtitleResults = emptyList(),
                onlineSubtitleError = null
            )
        }
    }

    fun loadOnlineSubtitle(result: OnlineSubtitleResult, onLoaded: () -> Unit = {}) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isDownloadingOnlineSubtitle = true,
                    onlineSubtitleError = null
                )
            }
            onlineSubtitleService.downloadSubtitleToCache(
                context = appContext,
                downloadUrl = result.downloadUrl,
                displayName = "${result.label} (${result.provider})",
                headers = result.headers
            ).fold(
                onSuccess = { config ->
                    _uiState.update { it.copy(isDownloadingOnlineSubtitle = false) }
                    applyExternalSubtitleConfig(config)
                    onLoaded()
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isDownloadingOnlineSubtitle = false,
                            onlineSubtitleError = err.localizedMessage ?: "Could not download subtitle."
                        )
                    }
                }
            )
        }
    }

    fun loadOnlineSubtitleFromUrl(rawUrl: String, label: String = "", onLoaded: () -> Unit = {}) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isDownloadingOnlineSubtitle = true,
                    onlineSubtitleError = null
                )
            }
            val inferredName = label.trim().ifBlank {
                runCatching {
                    Uri.parse(rawUrl.trim()).lastPathSegment?.substringBefore("?")?.takeIf { it.isNotBlank() }
                }.getOrNull() ?: "Internet Subtitles"
            }
            onlineSubtitleService.downloadSubtitleToCache(
                context = appContext,
                downloadUrl = rawUrl,
                displayName = inferredName
            ).fold(
                onSuccess = { config ->
                    _uiState.update { it.copy(isDownloadingOnlineSubtitle = false) }
                    applyExternalSubtitleConfig(config)
                    onLoaded()
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isDownloadingOnlineSubtitle = false,
                            onlineSubtitleError = err.localizedMessage ?: "Could not load subtitle from URL."
                        )
                    }
                }
            )
        }
    }

    private fun updateAvailableTracks(tracks: Tracks) {
        val exoAudioList = mutableListOf<MediaTrackOption>()
        val subtitleList = mutableListOf<MediaTrackOption>()

        tracks.groups.forEachIndexed { groupIndex, group ->
            when (group.type) {
                C.TRACK_TYPE_AUDIO -> {
                    for (trackIndex in 0 until group.length) {
                        if (!group.isTrackSupported(trackIndex)) continue
                        val fmt = group.getTrackFormat(trackIndex)
                        val langDisplay = fmt.language?.let { code ->
                            runCatching { Locale.forLanguageTag(code).displayLanguage }
                                .getOrNull()
                                ?.takeIf { it.isNotBlank() && !it.equals(code, ignoreCase = true) }
                                ?: code.uppercase(Locale.US)
                        }
                        val label = fmt.label?.takeIf { it.isNotBlank() }
                            ?: langDisplay
                            ?: "Audio ${exoAudioList.size + 1}"
                        val channelStr = when (fmt.channelCount) {
                            1 -> "Mono"
                            2 -> "Stereo"
                            6 -> "5.1"
                            8 -> "7.1"
                            in 3..16 -> "${fmt.channelCount}ch"
                            else -> null
                        }
                        val detail = listOfNotNull(channelStr, shortCodecName(fmt.sampleMimeType))
                            .joinToString(" • ")
                            .takeIf { it.isNotBlank() }
                        exoAudioList.add(
                            MediaTrackOption(
                                id = "aud_${groupIndex}_$trackIndex",
                                groupIndex = groupIndex,
                                trackIndex = trackIndex,
                                label = label,
                                language = fmt.language,
                                detail = detail,
                                isSelected = group.isTrackSelected(trackIndex),
                                isOriginal = label.contains("original", ignoreCase = true)
                            )
                        )
                    }
                }
                C.TRACK_TYPE_TEXT -> {
                    for (trackIndex in 0 until group.length) {
                        val fmt = group.getTrackFormat(trackIndex)
                        val langDisplay = fmt.language?.let { code ->
                            runCatching { Locale.forLanguageTag(code).displayLanguage }
                                .getOrNull()
                                ?.takeIf { it.isNotBlank() && !it.equals(code, ignoreCase = true) }
                                ?: code.uppercase(Locale.US)
                        }
                        val label = fmt.label?.takeIf { it.isNotBlank() }
                            ?: langDisplay
                            ?: "Subtitle ${subtitleList.size + 1}"
                        subtitleList.add(
                            MediaTrackOption(
                                id = "sub_${groupIndex}_$trackIndex",
                                groupIndex = groupIndex,
                                trackIndex = trackIndex,
                                label = label,
                                language = fmt.language,
                                detail = shortCodecName(fmt.sampleMimeType),
                                isSelected = group.isTrackSelected(trackIndex)
                            )
                        )
                    }
                }
            }
        }

        val currentMedia = _uiState.value.currentMedia
        val ytExternalAudios = currentMedia?.let { buildExternalAudioTrackOptions(it) }.orEmpty()
        val resolvedAudioTracks = when {
            exoAudioList.size > 1 -> exoAudioList
            ytExternalAudios.isNotEmpty() -> {
                val activeExoDetail = exoAudioList.firstOrNull { it.isSelected }?.detail
                    ?: exoAudioList.firstOrNull()?.detail
                ytExternalAudios.map { opt ->
                    if (opt.isSelected && opt.detail.isNullOrBlank() && !activeExoDetail.isNullOrBlank()) {
                        opt.copy(detail = activeExoDetail)
                    } else opt
                }
            }
            else -> exoAudioList
        }

        val textDisabled = exoPlayer?.trackSelectionParameters?.disabledTrackTypes?.contains(C.TRACK_TYPE_TEXT) == true ||
            (subtitleList.isNotEmpty() && subtitleList.none { it.isSelected })

        _uiState.update {
            it.copy(
                audioTracks = resolvedAudioTracks,
                subtitleTracks = subtitleList,
                areSubtitlesDisabled = textDisabled
            )
        }
    }

    private fun shortCodecName(mime: String?): String? {
        if (mime.isNullOrBlank()) return null
        val lower = mime.lowercase(Locale.US)
        return when {
            lower.contains("mp4a") || lower.contains("aac") -> "AAC"
            lower.contains("opus") -> "Opus"
            lower.contains("vorbis") -> "Vorbis"
            lower.contains("eac3") -> "E-AC-3"
            lower.contains("ac3") -> "AC-3"
            lower.contains("flac") -> "FLAC"
            lower.contains("subrip") -> "SRT"
            lower.contains("vtt") -> "VTT"
            lower.contains("ssa") -> "ASS/SSA"
            lower.contains("ttml") -> "TTML"
            lower.contains("cea608") || lower.contains("cea708") -> "CC"
            else -> mime.substringAfter('/').uppercase(Locale.US)
        }
    }

    companion object {
        private const val TAG = "FlowSyncPlayer"

        /** Lock mode never survives leaving fullscreen; otherwise it is preserved. */
        fun controlsLockedAfterFullscreenChange(locked: Boolean, isFullscreen: Boolean): Boolean =
            isFullscreen && locked

        fun inferSubtitleMimeType(fileName: String): String {
            val lower = fileName.lowercase(Locale.US)
            return when {
                lower.endsWith(".vtt") -> MimeTypes.TEXT_VTT
                lower.endsWith(".ass") || lower.endsWith(".ssa") -> MimeTypes.TEXT_SSA
                lower.endsWith(".ttml") || lower.endsWith(".xml") || lower.endsWith(".dfxp") -> MimeTypes.APPLICATION_TTML
                else -> MimeTypes.APPLICATION_SUBRIP
            }
        }
    }

    fun togglePlayPause() {
        viewModelScope.launch(Dispatchers.Main) {
            val player = exoPlayer ?: return@launch
            if (player.isPlaying) {
                player.pause()
            } else {
                if (player.playbackState == Player.STATE_ENDED) {
                    player.seekTo(0L)
                }
                player.play()
            }
        }
    }

    fun seekTo(positionMs: Long) {
        viewModelScope.launch(Dispatchers.Main) {
            val player = exoPlayer ?: return@launch
            val clamped = positionMs.coerceIn(0L, _uiState.value.durationMs.coerceAtLeast(1L))
            player.seekTo(clamped)
            _uiState.update { it.copy(positionMs = clamped) }
        }
    }

    fun seekBy(deltaMs: Long) {
        val target = (_uiState.value.positionMs + deltaMs).coerceAtLeast(0L)
        seekTo(target)
    }

    fun setPlaybackSpeed(speed: Float) {
        viewModelScope.launch(Dispatchers.Main) {
            val effective = if (_uiState.value.isSpeedBoostActive) 2.0f else speed
            exoPlayer?.playbackParameters = PlaybackParameters(effective)
            _uiState.update { it.copy(playbackSpeed = speed) }
        }
    }

    // --- Long-press 2× speed boost ---

    fun beginSpeedBoost() {
        val st = _uiState.value
        if (st.isSpeedBoostActive || st.currentMedia == null) return
        speedBeforeBoost = st.playbackSpeed
        _uiState.update { it.copy(isSpeedBoostActive = true) }
        viewModelScope.launch(Dispatchers.Main.immediate) {
            exoPlayer?.playbackParameters = PlaybackParameters(2.0f)
        }
    }

    fun endSpeedBoost() {
        val st = _uiState.value
        val restore = speedBeforeBoost.takeIf { it in 0.25f..4f } ?: st.playbackSpeed.takeIf { it in 0.25f..4f } ?: 1.0f
        if (st.isSpeedBoostActive) {
            _uiState.update { it.copy(isSpeedBoostActive = false) }
        }
        viewModelScope.launch(Dispatchers.Main.immediate) {
            exoPlayer?.playbackParameters = PlaybackParameters(restore)
        }
    }

    // --- Smart Skip Intro ---

    fun skipIntroTo(targetMs: Long) {
        if (targetMs <= 0L) return
        seekTo(targetMs)
        _uiState.update { it.copy(skipIntroSuggestion = null) }
    }

    fun skipFallbackIntro() {
        val st = _uiState.value
        val target = ChapterSkip.fallbackTargetMs(
            fallbackSeconds = st.svpConfig.skipIntroFallbackSeconds,
            positionMs = st.positionMs,
            durationMs = st.durationMs,
            chapters = st.chapters
        ) ?: return
        skipIntroTo(target)
    }

    fun updateSvpConfig(transform: (SvpConfig) -> SvpConfig) {
        _uiState.update { state -> state.copy(svpConfig = transform(state.svpConfig)) }
        saveConfigJob?.cancel()
        saveConfigJob = viewModelScope.launch {
            delay(120L)
            preferencesRepo.saveSvpConfig(_uiState.value.svpConfig)
        }
    }

    fun setThemeMode(mode: AppThemeMode) {
        _uiState.update { it.copy(themeMode = mode) }
        viewModelScope.launch {
            preferencesRepo.saveThemeMode(mode)
        }
    }

    fun removeRecentStream(id: String) {
        viewModelScope.launch {
            preferencesRepo.removeRecentStream(id)
            preferencesRepo.clearWatchProgress(id)
        }
    }

    // --- Watch Progress & Resume ---

    private fun resolveSavedResumePosition(url: String, explicitStartMs: Long): Long {
        if (explicitStartMs > 0L) return explicitStartMs
        val entry = _uiState.value.watchProgress[url]
        return if (entry?.isResumable == true) entry.positionMs else 0L
    }

    private fun showResumeNotice(positionMs: Long) {
        resumeToastJob?.cancel()
        _uiState.update { it.copy(resumedFromMs = positionMs) }
        resumeToastJob = viewModelScope.launch {
            delay(3_600L)
            _uiState.update { it.copy(resumedFromMs = null) }
        }
    }

    fun dismissResumeNotice() {
        resumeToastJob?.cancel()
        _uiState.update { it.copy(resumedFromMs = null) }
    }

    private fun persistCurrentProgressSnapshot(forceClear: Boolean = false) {
        val state = _uiState.value
        val media = state.currentMedia ?: return
        val pos = exoPlayer?.currentPosition?.coerceAtLeast(0L) ?: state.positionMs
        val dur = exoPlayer?.duration?.takeIf { it != C.TIME_UNSET && it > 0L } ?: state.durationMs
        viewModelScope.launch {
            val nearEnd = dur > 0L && (pos >= dur - 8_000L || (pos.toFloat() / dur.toFloat()) >= 0.95f)
            if (forceClear || nearEnd) {
                preferencesRepo.clearWatchProgress(media.originalUrl)
            } else if (pos >= 3_000L) {
                preferencesRepo.saveWatchProgress(
                    VideoProgressEntry(
                        url = media.originalUrl,
                        positionMs = pos,
                        durationMs = dur,
                        updatedAtMs = System.currentTimeMillis()
                    )
                )
            }
        }
    }

    // --- Playlist & Up-Next Queue ---

    fun playCuratedShowcaseQueue(startIndex: Int = 0) {
        val items = _uiState.value.curatedStreams.map { stream ->
            QueueMediaItem(
                id = stream.id,
                title = stream.title,
                url = stream.url,
                sourceType = stream.sourceType,
                subtitle = "${stream.sourceFpsBadge} • ${stream.resolutionBadge}",
                thumbnailUrl = stream.thumbnailUrl,
                isLocal = false
            )
        }
        playQueue(items, startIndex)
    }

    fun playQueue(items: List<QueueMediaItem>, startIndex: Int = 0) {
        if (items.isEmpty()) return
        val safeIdx = startIndex.coerceIn(0, items.lastIndex)
        _uiState.update {
            it.copy(
                upNextQueue = items,
                currentQueueIndex = safeIdx,
                isUpNextDismissed = false,
                upNextCountdownSeconds = null
            )
        }
        openQueueItem(items[safeIdx])
        syncPlaybackBridge(startServiceIfNeeded = false)
    }

    fun enqueueItem(item: QueueMediaItem) {
        val currentState = _uiState.value
        val updatedQueue = currentState.upNextQueue.toMutableList()
        var nextIndex = currentState.currentQueueIndex
        if (updatedQueue.isEmpty() && currentState.currentMedia != null) {
            val cur = currentState.currentMedia
            updatedQueue.add(
                QueueMediaItem(
                    id = cur.originalUrl,
                    title = cur.title,
                    url = cur.originalUrl,
                    sourceType = cur.sourceType,
                    subtitle = "${cur.author} • ${cur.qualityLabel}",
                    thumbnailUrl = cur.thumbnailUrl,
                    isLocal = cur.sourceType == StreamSourceType.LOCAL_FILE
                )
            )
            nextIndex = 0
        }
        if (updatedQueue.none { it.url == item.url }) {
            updatedQueue.add(item)
        }
        _uiState.update {
            it.copy(
                upNextQueue = updatedQueue,
                currentQueueIndex = nextIndex,
                sharedBannerMessage = "Queued \"${item.title}\" (${updatedQueue.size} in playlist)"
            )
        }
        syncPlaybackBridge(startServiceIfNeeded = false)
    }

    fun enqueueLocalVideos(files: List<Pair<Uri, String>>, playImmediatelyIfIdle: Boolean = true) {
        if (files.isEmpty()) return
        val newItems = files.map { (uri, name) ->
            val cleanName = name.substringBeforeLast('.').ifBlank { name.ifBlank { "Local Video" } }
            QueueMediaItem(
                id = uri.toString(),
                title = cleanName,
                url = uri.toString(),
                sourceType = StreamSourceType.LOCAL_FILE,
                subtitle = "Local File",
                isLocal = true
            )
        }
        val state = _uiState.value
        if (playImmediatelyIfIdle && (state.upNextQueue.isEmpty() || state.currentMedia == null)) {
            playQueue(newItems, 0)
            return
        }
        val merged = state.upNextQueue.toMutableList()
        var nextIndex = state.currentQueueIndex
        if (merged.isEmpty() && state.currentMedia != null) {
            val cur = state.currentMedia
            merged.add(
                QueueMediaItem(
                    id = cur.originalUrl,
                    title = cur.title,
                    url = cur.originalUrl,
                    sourceType = cur.sourceType,
                    subtitle = "${cur.author} • ${cur.qualityLabel}",
                    thumbnailUrl = cur.thumbnailUrl,
                    isLocal = cur.sourceType == StreamSourceType.LOCAL_FILE
                )
            )
            nextIndex = 0
        }
        newItems.forEach { candidate ->
            if (merged.none { it.url == candidate.url }) merged.add(candidate)
        }
        _uiState.update {
            it.copy(
                upNextQueue = merged,
                currentQueueIndex = nextIndex,
                sharedBannerMessage = "Added ${newItems.size} file(s) to Up Next"
            )
        }
        syncPlaybackBridge(startServiceIfNeeded = false)
    }

    fun playNextInQueue() {
        val st = _uiState.value
        if (!st.hasNextInQueue) return
        val nextIdx = st.currentQueueIndex + 1
        _uiState.update {
            it.copy(
                currentQueueIndex = nextIdx,
                isUpNextDismissed = false,
                upNextCountdownSeconds = null
            )
        }
        openQueueItem(st.upNextQueue[nextIdx])
    }

    // --- YouTube Playlist Import ---

    private fun importYouTubePlaylistInBackground(playlistId: String, preferredVideoUrl: String? = null) {
        playlistJob?.cancel()
        playlistJob = viewModelScope.launch {
            _uiState.update { it.copy(isPlaylistLoading = true) }
            val url = YouTubePlaylistUrls.canonicalPlaylistUrl(playlistId)
            val loaded = withContext(Dispatchers.IO) {
                newPipeExtractor.extractPlaylist(url)
            }
            loaded.fold(
                onSuccess = { items ->
                    if (items.isNotEmpty()) {
                        val st = _uiState.value
                        val preferredIndex = items.indexOfFirst { item ->
                            preferredVideoUrl != null && (
                                item.url == preferredVideoUrl ||
                                    YouTubeStreamResolver.extractYouTubeVideoId(item.url) ==
                                    YouTubeStreamResolver.extractYouTubeVideoId(preferredVideoUrl)
                                )
                        }
                        val currentVideoId = st.currentMedia?.let {
                            YouTubeStreamResolver.extractYouTubeVideoId(it.originalUrl)
                        }
                        val currentIndex = when {
                            preferredIndex >= 0 -> preferredIndex
                            currentVideoId != null -> items.indexOfFirst { item ->
                                YouTubeStreamResolver.extractYouTubeVideoId(item.url) == currentVideoId
                            }
                            else -> -1
                        }
                        _uiState.update {
                            it.copy(
                                upNextQueue = items,
                                currentQueueIndex = currentIndex,
                                isPlaylistLoading = false,
                                sharedBannerMessage = "Imported ${items.size} videos from YouTube playlist"
                            )
                        }
                    } else {
                        _uiState.update {
                            it.copy(
                                isPlaylistLoading = false,
                                sharedBannerMessage = "YouTube playlist is empty or unavailable"
                            )
                        }
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isPlaylistLoading = false,
                            errorMessage = "Playlist import failed: ${err.localizedMessage ?: "unknown error"}"
                        )
                    }
                }
            )
        }
    }

    private fun importYouTubePlaylistAndPlay(playlistId: String) {
        playlistJob?.cancel()
        playlistJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    activeTab = AppTab.PLAYER,
                    isResolving = true,
                    resolvingMessage = "Importing YouTube playlist…",
                    isPlaylistLoading = true,
                    errorMessage = null
                )
            }
            val url = YouTubePlaylistUrls.canonicalPlaylistUrl(playlistId)
            val loaded = withContext(Dispatchers.IO) {
                newPipeExtractor.extractPlaylist(url)
            }
            loaded.fold(
                onSuccess = { items ->
                    if (items.isEmpty()) {
                        _uiState.update {
                            it.copy(
                                isResolving = false,
                                isPlaylistLoading = false,
                                resolvingMessage = "",
                                errorMessage = "YouTube playlist is empty or unavailable."
                            )
                        }
                        return@fold
                    }
                    _uiState.update {
                        it.copy(
                            isResolving = false,
                            isPlaylistLoading = false,
                            resolvingMessage = "",
                            sharedBannerMessage = "Imported ${items.size} videos from YouTube playlist"
                        )
                    }
                    playQueue(items, 0)
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isResolving = false,
                            isPlaylistLoading = false,
                            resolvingMessage = "",
                            errorMessage = "Playlist import failed: ${err.localizedMessage ?: "unknown error"}"
                        )
                    }
                }
            )
        }
    }

    // --- Clip Exporter (dedicated Export button sheet) ---

    /** Opens the export setup form; the dedicated player Export button calls this. */
    fun openExportSheet() {
        _uiState.update { it.copy(exportState = ClipExportUiState.Setup) }
    }

    /**
     * Starts an export from the range + cadence picked in the export sheet.
     * A–B uses the stored loop points, Whole video is 0..duration, and Custom
     * uses the typed start/duration — all resolved and capped by
     * [ClipExportMath.resolveRange] (30 s max).
     */
    fun exportClip(mode: ClipExportRangeMode, outputFps: Int, customStartMs: Long = 0L, customDurationMs: Long = 0L) {
        val st = _uiState.value
        val media = st.currentMedia
        if (media == null) {
            _uiState.update { it.copy(exportState = ClipExportUiState.Error("No active video to export.")) }
            return
        }
        val validation = ClipExportMath.resolveRange(
            mode = mode,
            durationMs = st.durationMs,
            abStartMs = st.abLoopStartMs,
            abEndMs = st.abLoopEndMs,
            customStartMs = customStartMs,
            customDurationMs = customDurationMs
        )
        if (!validation.valid) {
            _uiState.update { it.copy(exportState = ClipExportUiState.Error(validation.message)) }
            return
        }
        if (exportJob?.isActive == true) return
        val fps = ClipExportMath.clampOutputFps(outputFps)
        val sourceUri = if (media.sourceType == StreamSourceType.LOCAL_FILE) {
            media.originalUrl
        } else {
            media.videoUrl
        }
        val headers = media.headers.ifEmpty {
            if (media.sourceType == StreamSourceType.YOUTUBE) {
                NewPipeYouTubeExtractor.buildHeadersForStreamUrl(media.videoUrl)
            } else emptyMap()
        }
        val totalFrames = ClipExportMath.outputFrameCount(validation.durationMs, fps)
        _uiState.update {
            it.copy(
                exportState = ClipExportUiState.Running(
                    progress = ClipExportProgress(
                        percent = 0,
                        renderedFrames = 0,
                        totalFrames = totalFrames,
                        etaSeconds = 0,
                        currentMs = 0L,
                        totalMs = validation.durationMs
                    ),
                    outputFps = fps,
                    startMs = validation.startMs,
                    endMs = validation.endMs,
                    title = media.title
                )
            )
        }
        val audioUri = media.audioUrl?.takeIf { it.isNotBlank() }
        val audioHeaders = if (audioUri != null && media.sourceType == StreamSourceType.YOUTUBE) {
            NewPipeYouTubeExtractor.buildHeadersForStreamUrl(audioUri)
        } else headers
        val request = ClipExportRequest(
            sourceUri = sourceUri,
            headers = headers,
            audioUri = audioUri,
            audioHeaders = audioHeaders,
            startMs = validation.startMs,
            endMs = validation.endMs,
            sourceFps = if (st.sourceFrameRate > 1f) st.sourceFrameRate else media.reportedFps,
            outputFps = fps,
            videoWidth = st.videoWidth,
            videoHeight = st.videoHeight,
            config = st.svpConfig,
            titleHint = media.title
        )
        exportJob = viewModelScope.launch {
            val result = clipExporter.export(request) { progress ->
                _uiState.update { state ->
                    val running = state.exportState as? ClipExportUiState.Running ?: return@update state
                    state.copy(exportState = running.copy(progress = progress))
                }
            }
            result.fold(
                onSuccess = { exportResult ->
                    _uiState.update {
                        it.copy(exportState = ClipExportUiState.Success(exportResult))
                    }
                },
                onFailure = { err ->
                    if (err is kotlinx.coroutines.CancellationException) {
                        _uiState.update { it.copy(exportState = ClipExportUiState.Idle) }
                    } else {
                        _uiState.update {
                            it.copy(
                                exportState = ClipExportUiState.Error(
                                    err.localizedMessage ?: "Clip export failed"
                                )
                            )
                        }
                    }
                }
            )
        }
    }

    fun cancelClipExport() {
        exportJob?.cancel()
        exportJob = null
        _uiState.update { it.copy(exportState = ClipExportUiState.Idle) }
    }

    fun dismissExportState() {
        if (_uiState.value.exportState is ClipExportUiState.Running) {
            exportJob?.cancel()
            exportJob = null
        }
        _uiState.update { it.copy(exportState = ClipExportUiState.Idle) }
    }

    fun playPreviousInQueue() {
        val st = _uiState.value
        if (!st.hasPreviousInQueue) return
        val prevIdx = st.currentQueueIndex - 1
        _uiState.update { it.copy(currentQueueIndex = prevIdx) }
        openQueueItem(st.upNextQueue[prevIdx])
    }

    fun playQueueIndex(index: Int) {
        val st = _uiState.value
        val item = st.upNextQueue.getOrNull(index) ?: return
        _uiState.update { it.copy(currentQueueIndex = index) }
        openQueueItem(item)
    }

    fun removeFromQueue(index: Int) {
        val st = _uiState.value
        if (index !in st.upNextQueue.indices) return
        val mutable = st.upNextQueue.toMutableList()
        mutable.removeAt(index)
        val newIndex = when {
            mutable.isEmpty() -> -1
            index < st.currentQueueIndex -> st.currentQueueIndex - 1
            index == st.currentQueueIndex -> st.currentQueueIndex.coerceAtMost(mutable.lastIndex)
            else -> st.currentQueueIndex
        }
        _uiState.update {
            it.copy(
                upNextQueue = mutable,
                currentQueueIndex = newIndex
            )
        }
        syncPlaybackBridge(startServiceIfNeeded = false)
    }

    fun clearQueue() {
        _uiState.update { it.copy(upNextQueue = emptyList(), currentQueueIndex = -1) }
        syncPlaybackBridge(startServiceIfNeeded = false)
    }

    private fun openQueueItem(item: QueueMediaItem) {
        if (item.isLocal || item.sourceType == StreamSourceType.LOCAL_FILE) {
            openLocalVideoUri(
                uri = Uri.parse(item.url),
                displayName = item.title,
                hasExplicitTitle = true
            )
        } else {
            openStreamUrl(
                rawUrl = item.url,
                customTitle = item.title,
                hasExplicitTitle = true
            )
        }
    }

    // --- Subtitle Timing Sync (±ms) & Styling ---

    fun updateSubtitleStyle(transform: (SubtitleStyleConfig) -> SubtitleStyleConfig) {
        val prevStyle = _uiState.value.svpConfig.subtitleStyle
        val nextStyle = transform(prevStyle).clamped()
        updateSvpConfig { it.copy(subtitleStyle = nextStyle) }

        if (nextStyle.delayMs != prevStyle.delayMs) {
            val activeExt = _uiState.value.externalSubtitle
            if (activeExt != null) {
                subtitleSyncJob?.cancel()
                subtitleSyncJob = viewModelScope.launch {
                    delay(260L)
                    applyExternalSubtitleConfig(activeExt)
                }
            }
        }
    }

    fun resetSubtitleStyle() {
        updateSubtitleStyle { SubtitleStyleConfig() }
    }

    // --- In-Shader Picture Tuning ---

    fun updatePictureTuning(transform: (PictureTuningConfig) -> PictureTuningConfig) {
        updateSvpConfig { cfg ->
            val next = transform(cfg.pictureTuning).let { p ->
                p.copy(
                    contrast = p.contrast.coerceIn(0.70f, 1.40f),
                    saturation = p.saturation.coerceIn(0.0f, 1.60f),
                    warmth = p.warmth.coerceIn(-1.0f, 1.0f),
                    sharpness = p.sharpness.coerceIn(0.0f, 1.0f)
                )
            }
            cfg.copy(pictureTuning = next)
        }
    }

    fun resetPictureTuning() {
        updatePictureTuning { PictureTuningConfig() }
    }

    // --- On-Device GPU Benchmark & Auto-Tuner ---

    fun runHardwareBenchmark() {
        if (_uiState.value.isBenchmarkRunning) return
        benchmarkJob?.cancel()
        benchmarkJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isBenchmarkRunning = true,
                    benchmarkProgress = 0.02f,
                    benchmarkProgressLabel = "Warming up optical flow pipeline…"
                )
            }
            val caps = _uiState.value.gpuCapabilities
            val threads = _uiState.value.svpConfig.cpuThreads
            val summary = FlowSyncBenchmark.runBenchmark(
                capabilities = caps,
                cpuThreads = threads
            ) { label, frac ->
                _uiState.update {
                    it.copy(
                        benchmarkProgressLabel = label,
                        benchmarkProgress = frac.coerceIn(0f, 1f)
                    )
                }
            }
            _uiState.update {
                it.copy(
                    isBenchmarkRunning = false,
                    benchmarkProgress = 1f,
                    benchmarkProgressLabel = "Benchmark complete",
                    benchmarkSummary = summary
                )
            }
        }
    }

    fun applyBenchmarkRecommendation() {
        val summary = _uiState.value.benchmarkSummary ?: return
        updateSvpConfig {
            it.copy(
                vectorGrid = summary.recommendedGrid,
                computeBackend = summary.recommendedBackend,
                targetFpsMode = summary.recommendedTargetFps
            )
        }
        _uiState.update {
            it.copy(
                sharedBannerMessage = "Applied ${summary.recommendedGrid.label} • ${summary.recommendedTargetFps.label}"
            )
        }
    }

    // --- Picture-in-Picture & Background Audio Service ---

    fun setInPictureInPicture(inPip: Boolean) {
        _uiState.update { it.copy(isInPictureInPicture = inPip) }
        if (inPip && _uiState.value.currentMedia != null) {
            syncPlaybackBridge(startServiceIfNeeded = true)
        }
    }

    fun onAppBackgrounded() {
        persistCurrentProgressSnapshot()
        val st = _uiState.value
        if (st.isInPictureInPicture) {
            syncPlaybackBridge(startServiceIfNeeded = true)
            return
        }
        if (st.currentMedia != null && st.isPlaying) {
            if (st.svpConfig.backgroundAudioEnabled) {
                syncPlaybackBridge(startServiceIfNeeded = true)
            } else {
                exoPlayer?.pause()
            }
        }
    }

    fun onAppForegrounded() {
        activeDecoderSurface?.takeIf { it.isValid }?.let { surface ->
            exoPlayer?.setVideoSurface(surface)
        }
        syncPlaybackBridge(startServiceIfNeeded = false)
    }

    fun stopBackgroundPlayback() {
        viewModelScope.launch(Dispatchers.Main) {
            exoPlayer?.pause()
            FlowSyncPlaybackService.stop(appContext)
        }
    }

    /** Stops playback completely, clears ExoPlayer media items, and dismisses the Now Playing bar. */
    fun stopAndClosePlayback() {
        viewModelScope.launch(Dispatchers.Main) {
            exoPlayer?.apply {
                playWhenReady = false
                stop()
                clearMediaItems()
            }
            FlowSyncPlaybackService.stop(appContext)
            _uiState.update {
                it.copy(
                    currentMedia = null,
                    isPlaying = false,
                    isBuffering = false,
                    positionMs = 0L,
                    durationMs = 0L,
                    isControlsLocked = false,
                    abLoopStartMs = null,
                    abLoopEndMs = null,
                    chapters = emptyList(),
                    currentChapterTitle = null,
                    skipIntroSuggestion = null,
                    upNextCountdownSeconds = null
                )
            }
            syncPlaybackBridge(startServiceIfNeeded = false)
        }
    }

    private fun registerPlaybackBridgeCallbacks() {
        PlaybackBridge.callbacks = object : PlaybackBridgeCallbacks {
            override fun onTogglePlayPause() = togglePlayPause()
            override fun onPlayNext() = playNextInQueue()
            override fun onPlayPrevious() = playPreviousInQueue()
            override fun onStopPlayback() = stopBackgroundPlayback()
            override fun onSeekTo(positionMs: Long) = seekTo(positionMs)
        }
    }

    private fun syncPlaybackBridge(startServiceIfNeeded: Boolean) {
        val st = _uiState.value
        val media = st.currentMedia
        if (media == null) {
            FlowSyncPlaybackService.stop(appContext)
            return
        }
        PlaybackBridge.state = PlaybackBridgeState(
            title = media.title,
            author = media.author,
            isPlaying = st.isPlaying,
            positionMs = st.positionMs,
            durationMs = st.durationMs,
            hasPrevious = st.hasPreviousInQueue,
            hasNext = st.hasNextInQueue
        )
        // Only promote to a foreground service when playback is genuinely active. Requesting a
        // foreground start for an idle/ended player was the trigger for
        // ForegroundServiceDidNotStartInTimeException (start then quick stop).
        val shouldPromote = startServiceIfNeeded &&
            (st.isPlaying || st.isInPictureInPicture) &&
            (st.svpConfig.backgroundAudioEnabled || st.isInPictureInPicture)
        if (shouldPromote) {
            FlowSyncPlaybackService.startOrUpdate(appContext)
        } else {
            FlowSyncPlaybackService.updateIfRunning(appContext)
        }
    }

    override fun onCleared() {
        super.onCleared()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                val power = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
                thermalListener?.let { power?.removeThermalStatusListener(it) }
            }
        }
        thermalListener = null
        persistCurrentProgressSnapshot()
        PlaybackBridge.callbacks = null
        FlowSyncPlaybackService.stop(appContext)
        positionPollJob?.cancel()
        resolveJob?.cancel()
        subtitleSyncJob?.cancel()
        embeddedCueDelayJob?.cancel()
        benchmarkJob?.cancel()
        exportJob?.cancel()
        playlistJob?.cancel()
        communitySkipJob?.cancel()
        resumeToastJob?.cancel()
        audioEnhancement.release()
        exoPlayer?.release()
        exoPlayer = null
    }
}
