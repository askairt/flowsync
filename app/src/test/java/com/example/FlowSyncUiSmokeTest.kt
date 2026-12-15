package com.example

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import com.example.data.GpuCapabilities
import com.example.data.ResolvedMedia
import com.example.data.StreamSourceType
import com.example.data.SvpConfig
import com.example.ui.EngineLabScreen
import com.example.ui.HomeScreen
import com.example.ui.PlayerControlsOverlay
import com.example.ui.PortraitStudioConsole
import com.example.ui.QuickSvpTuneSheet
import com.example.viewmodel.FlowSyncUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Robolectric + Compose smoke tests for the high-value UI contracts.
 *
 * Deliberately narrow: no ExoPlayer, no GLSurfaceView, no MediaCodec, no network. Every test drives a
 * single composable with a plain [FlowSyncUiState] and asserts the behavioural contract through the
 * same `testTag`s the UI automation and manual testing use.
 *
 * Pinned to SDK 34 because Robolectric's SDK 36 sandbox needs a Java 21 toolchain and this project
 * builds on Java 17.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
class FlowSyncUiSmokeTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val testMedia = ResolvedMedia(
        title = "Smoke Test Clip",
        author = "FlowSync",
        videoUrl = "https://example.com/video.m3u8",
        originalUrl = "https://example.com/video.m3u8",
        sourceType = StreamSourceType.HLS
    )

    // --- 1. Console advanced tuning accordion -------------------------------------------------

    @Test
    fun `console advanced tuning starts collapsed and toggles open and closed`() {
        composeRule.setContent {
            var config by remember { mutableStateOf(SvpConfig()) }
            PortraitStudioConsole(
                uiState = FlowSyncUiState(svpConfig = config, curatedStreams = emptyList()),
                onUpdateSvpConfig = { transform -> config = transform(config) },
                onOpenSvpSheet = {},
                onOpenYouTubeVerify = {}
            )
        }

        composeRule.onNodeWithTag("player_studio_console")
            .performScrollToNode(hasTestTag("advanced_tuning_header"))
        // Essentials are on screen from the start; the low-level panel is folded away.
        composeRule.onNodeWithTag("interpolation_switch").assertIsDisplayed()
        composeRule.onNodeWithTag("quick_backend_auto").assertDoesNotExist()

        composeRule.onNodeWithTag("advanced_tuning_header").performClick()
        composeRule.onNodeWithTag("player_studio_console")
            .performScrollToNode(hasTestTag("quick_backend_auto"))
        composeRule.onNodeWithTag("quick_backend_auto").assertIsDisplayed()

        composeRule.onNodeWithTag("advanced_tuning_header").performClick()
        composeRule.onNodeWithTag("quick_backend_auto").assertDoesNotExist()
    }

    // --- 2. Engine Lab advanced tuning accordion ----------------------------------------------

    @Test
    fun `engine lab advanced tuning hides low level controls until expanded`() {
        composeRule.setContent {
            var config by remember { mutableStateOf(SvpConfig()) }
            EngineLabScreen(
                config = config,
                capabilities = GpuCapabilities(),
                themeMode = com.example.data.AppThemeMode.SYSTEM,
                isBenchmarkRunning = false,
                benchmarkProgressLabel = "",
                benchmarkProgress = 0f,
                benchmarkSummary = null,
                onSetThemeMode = {},
                onUpdateConfig = { transform -> config = transform(config) },
                onRunBenchmark = {},
                onApplyBenchmarkRecommendation = {}
            )
        }

        // The essentials lead the screen; the low-level panel is folded away.
        composeRule.onNodeWithTag("engine_lab_list")
            .performScrollToNode(hasTestTag("lab_interpolation_switch"))
        composeRule.onNodeWithTag("lab_interpolation_switch").assertIsDisplayed()
        composeRule.onNodeWithTag("cpu_threads_slider").assertDoesNotExist()
        composeRule.onNodeWithTag("mask_strong").assertDoesNotExist()

        composeRule.onNodeWithTag("engine_lab_list")
            .performScrollToNode(hasTestTag("lab_advanced_tuning_header"))
        composeRule.onNodeWithTag("lab_advanced_tuning_header").performClick()
        composeRule.onNodeWithTag("engine_lab_list")
            .performScrollToNode(hasTestTag("cpu_threads_slider"))
        composeRule.onNodeWithTag("cpu_threads_slider").assertIsDisplayed()

        composeRule.onNodeWithTag("engine_lab_list")
            .performScrollToNode(hasTestTag("lab_advanced_tuning_header"))
        composeRule.onNodeWithTag("lab_advanced_tuning_header").performClick()
        composeRule.onNodeWithTag("cpu_threads_slider").assertDoesNotExist()
    }

    // --- 3. Telemetry HUD switch in the live settings sheet -----------------------------------

    @Test
    fun `show telemetry hud switch reflects state and reports the new value`() {
        var latestTelemetryHud = true
        composeRule.setContent {
            var config by remember { mutableStateOf(SvpConfig(showTelemetryHud = true)) }
            QuickSvpTuneSheet(
                config = config,
                capabilities = GpuCapabilities(),
                onUpdateSvpConfig = { transform ->
                    config = transform(config)
                    latestTelemetryHud = config.showTelemetryHud
                },
                onUpdatePictureTuning = {},
                onResetPictureTuning = {},
                onSetFullscreenScaleMode = {},
                onUpdateAudioEnhancement = {}
            )
        }

        composeRule.onNodeWithTag("toggle_show_telemetry_hud").performScrollTo()
        composeRule.onNodeWithText("Show Telemetry HUD").assertIsDisplayed()
        assertTrue(latestTelemetryHud)

        composeRule.onNodeWithTag("toggle_show_telemetry_hud").performClick()
        assertFalse("Switch must push showTelemetryHud = false", latestTelemetryHud)
    }

    // --- 4. Player HUD overflow menu ----------------------------------------------------------

    @Test
    fun `player more button expands and collapses the secondary action strip`() {
        composeRule.setContent {
            PlayerControlsOverlay(
                uiState = FlowSyncUiState(currentMedia = testMedia, isPlaying = true),
                onBack = {},
                onTogglePlayPause = {},
                onSeekTo = {},
                onSeekBy = {},
                onPlayPrevious = {},
                onPlayNext = {},
                onOpenQueue = {},
                onEnterPip = {},
                onSelectQuality = {},
                onSetPlaybackSpeed = {},
                onSetFullscreenScaleMode = {},
                onSelectAudioTrack = {},
                onSelectSubtitleTrack = {},
                onDisableSubtitles = {},
                onPickSubtitleFile = {},
                onOpenOnlineSubtitles = {},
                onOpenSubtitleSyncStyle = {},
                onLoadOnlineSubtitle = {},
                onOpenSvpSheet = {},
                onToggleFullscreen = {},
                onToggleControlsLock = {},
                onSetLoopMode = {},
                onMarkAbLoopStart = {},
                onMarkAbLoopEnd = {},
                onClearAbLoop = {}
            )
        }

        // Calm HUD: back, title and the overflow button only.
        composeRule.onNodeWithTag("player_back_button").assertIsDisplayed()
        composeRule.onNodeWithTag("player_more_menu_button").assertIsDisplayed()
        composeRule.onNodeWithTag("subtitles_button").assertDoesNotExist()

        composeRule.onNodeWithTag("player_more_menu_button").performClick()
        composeRule.onNodeWithTag("subtitles_button").assertIsDisplayed()
        composeRule.onNodeWithTag("audio_track_button").assertIsDisplayed()

        composeRule.onNodeWithTag("player_more_menu_button").performClick()
        composeRule.onNodeWithTag("subtitles_button").assertDoesNotExist()
    }

    // --- 5. Home launcher + empty state -------------------------------------------------------

    @Test
    fun `home launcher exposes url actions and renders the empty recent state`() {
        var typedUrl = ""
        composeRule.setContent {
            HomeScreen(
                uiState = FlowSyncUiState(
                    urlInput = "",
                    recentStreams = emptyList(),
                    curatedStreams = emptyList()
                ),
                onUrlChange = { typedUrl = it },
                onPlayUrl = { _, _ -> },
                onPickLocalVideo = {},
                onPickLocalPlaylist = {},
                onDeleteRecent = {},
                onPlayShowcaseQueue = {},
                onEnqueueItem = {},
                onOpenEngineLab = {},
                onCycleThemeMode = {}
            )
        }

        composeRule.onNodeWithTag("stream_url_input").assertIsDisplayed()
        composeRule.onNodeWithTag("paste_url_button").assertIsDisplayed()
        composeRule.onNodeWithTag("play_stream_button").assertIsDisplayed()
        composeRule.onNodeWithTag("pick_local_video_button").assertIsDisplayed()
        // Clear is only offered once there is something to clear.
        composeRule.onNodeWithTag("clear_url_button").assertDoesNotExist()
        composeRule.onNodeWithText("No Recent Streams").assertIsDisplayed()

        composeRule.onNodeWithTag("stream_url_input").performTextInput("https://example.com/a.m3u8")
        assertEquals("https://example.com/a.m3u8", typedUrl)
    }

    @Test
    fun `home launcher shows the clear action for a populated url`() {
        composeRule.setContent {
            HomeScreen(
                uiState = FlowSyncUiState(
                    urlInput = "https://example.com/b.m3u8",
                    recentStreams = emptyList(),
                    curatedStreams = emptyList()
                ),
                onUrlChange = {},
                onPlayUrl = { _, _ -> },
                onPickLocalVideo = {},
                onPickLocalPlaylist = {},
                onDeleteRecent = {},
                onPlayShowcaseQueue = {},
                onEnqueueItem = {},
                onOpenEngineLab = {},
                onCycleThemeMode = {}
            )
        }
        composeRule.onNodeWithTag("clear_url_button").assertIsDisplayed()
    }
}
