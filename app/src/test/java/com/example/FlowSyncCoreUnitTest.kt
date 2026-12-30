package com.example

import androidx.media3.common.MimeTypes
import com.example.data.AbLoopBounds
import com.example.data.AppUpdateChecker
import com.example.data.DiscoveryCategory
import com.example.data.DiscoveryPage
import com.example.data.DiscoveryPager
import com.example.data.AudioEnhancementConfig
import com.example.data.AudioPreset
import com.example.data.BenchmarkGridResult
import com.example.data.ChapterSkip
import com.example.data.ColorLookPreset
import com.example.data.MediaChapter
import com.example.data.SkipSegmentKind
import com.example.data.YouTubePlaylistUrls
import com.example.data.ComputeBackend
import com.example.data.GpuCapabilities
import com.example.data.LoopMode
import com.example.data.MotionVectorGrid
import com.example.data.PictureTuningConfig
import com.example.data.StreamSourceType
import com.example.data.SubtitleStyleConfig
import com.example.data.SvpConfig
import com.example.data.SvpProfile
import com.example.data.TargetFpsMode
import com.example.data.UpscalerMode
import com.example.data.VideoEnhanceConfig
import com.example.data.VideoProgressEntry
import com.example.data.VideoScaleMode
import com.example.engine.AmbientGlow
import com.example.engine.ClipExportMath
import com.example.engine.CpuMotionEstimator
import com.example.engine.FlowSyncBenchmark
import com.example.engine.PresentShaderKey
import com.example.engine.PresentShaderSource
import com.example.engine.ThermalPostFx
import com.example.engine.ThermalThrottleTier
import com.example.engine.SvpGlRenderer
import com.example.data.LocalFolderBookmark
import com.example.data.LocalMediaFile
import com.example.stream.LocalMediaRules
import com.example.stream.NewPipeYouTubeExtractor
import com.example.stream.OnlineSubtitleService
import com.example.stream.SubtitleTimeShifter
import com.example.stream.YouTubeStreamResolver
import com.example.viewmodel.YouTubeStreamRecovery
import com.example.viewmodel.FlowSyncViewModel
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.stream.AudioTrackType

class FlowSyncCoreUnitTest {

    @Test
    fun extractsYouTubeIdsFromAllShareFormats() {
        assertEquals(
            "dQw4w9WgXcQ",
            YouTubeStreamResolver.extractYouTubeVideoId("https://youtu.be/dQw4w9WgXcQ?si=xyz123")
        )
        assertEquals(
            "dQw4w9WgXcQ",
            YouTubeStreamResolver.extractYouTubeVideoId("Watch this! https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=42s")
        )
        assertEquals(
            "abcDEF12345",
            YouTubeStreamResolver.extractYouTubeVideoId("https://m.youtube.com/shorts/abcDEF12345")
        )
        assertEquals(
            "liveID_9876",
            YouTubeStreamResolver.extractYouTubeVideoId("https://youtube.com/live/liveID_9876?feature=share")
        )
        assertNull(
            YouTubeStreamResolver.extractYouTubeVideoId("https://example.com/video/movie.mp4")
        )
    }

    @Test
    fun detectsStreamTypesAccurately() {
        assertEquals(StreamSourceType.YOUTUBE, YouTubeStreamResolver.detectStreamType("https://youtu.be/dQw4w9WgXcQ"))
        assertEquals(StreamSourceType.HLS, YouTubeStreamResolver.detectStreamType("https://cdn.example.com/live/master.m3u8"))
        assertEquals(StreamSourceType.DASH, YouTubeStreamResolver.detectStreamType("https://cdn.example.com/stream.mpd"))
        assertEquals(StreamSourceType.RTSP, YouTubeStreamResolver.detectStreamType("rtsp://192.168.1.50:554/stream"))
        assertEquals(StreamSourceType.DIRECT_URL, YouTubeStreamResolver.detectStreamType("https://cdn.example.com/clip.mp4"))
        assertEquals(StreamSourceType.LOCAL_FILE, YouTubeStreamResolver.detectStreamType("content://media/external/video/12"))
    }

    @Test
    fun resolvesTargetFpsAcrossModes() {
        assertEquals(120f, TargetFpsMode.MATCH_DISPLAY.resolveTargetFps(24f, 120f), 0.01f)
        assertEquals(60f, TargetFpsMode.FPS_60.resolveTargetFps(24f, 120f), 0.01f)
        assertEquals(48f, TargetFpsMode.MULTIPLIER_2X.resolveTargetFps(24f, 120f), 0.01f)
        assertEquals(72f, TargetFpsMode.MULTIPLIER_3X.resolveTargetFps(24f, 120f), 0.01f)
        assertEquals(24f, TargetFpsMode.OFF.resolveTargetFps(24f, 120f), 0.01f)
    }

    @Test
    fun cpuMotionEstimatorDetectsHorizontalMotionAndSceneCuts() = runTest {
        val estimator = CpuMotionEstimator()
        val w = 64
        val h = 36
        val prev = ByteArray(w * h) { 20 }
        val curr = ByteArray(w * h) { 20 }

        // Draw a bright textured block at (20, 12) in prev and shifted +4px right at (24, 12) in curr
        for (y in 10 until 26) {
            for (x in 18 until 34) {
                val pattern = (140 + ((x * 11 + y * 7) % 100)).toByte()
                prev[y * w + x] = pattern
                curr[y * w + (x + 4)] = pattern
            }
        }

        val motionResult = estimator.estimateFlow(
            prevLuma = prev,
            currLuma = curr,
            width = w,
            height = h,
            grid = MotionVectorGrid.FINE_8PX,
            sceneCutThreshold = 0.30f,
            threadCount = 2
        )
        assertFalse("Smooth object shift should not trigger a scene cut", motionResult.isSceneCut)
        assertTrue("Motion magnitude should be > 0 for shifted block", motionResult.avgMotionPx > 0.1f)

        // Scene cut test: flash from dark frame to bright white frame
        val brightFrame = ByteArray(w * h) { 245.toByte() }
        val cutResult = estimator.estimateFlow(
            prevLuma = prev,
            currLuma = brightFrame,
            width = w,
            height = h,
            grid = MotionVectorGrid.BALANCED_12PX,
            sceneCutThreshold = 0.30f,
            threadCount = 2
        )
        assertTrue("Hard brightness jump should trigger SVP scene cut detection", cutResult.isSceneCut)
    }

    @Test
    fun cpuFlowReportsUnclippedMaxFlowCoveringVerticalMotion() = runTest {
        val estimator = CpuMotionEstimator()
        val w = 64
        val h = 36
        val prev = ByteArray(w * h) { 20 }
        val curr = ByteArray(w * h) { 20 }

        // Textured block at (18,10)..(34,26) in prev, shifted DOWN by 4px in curr.
        for (y in 10 until 26) {
            for (x in 18 until 34) {
                val pattern = (150 + ((x * 11 + y * 7) % 90)).toByte()
                prev[y * w + x] = pattern
                curr[(y + 4) * w + x] = pattern
            }
        }

        val result = estimator.estimateFlow(
            prevLuma = prev,
            currLuma = curr,
            width = w,
            height = h,
            grid = MotionVectorGrid.FINE_8PX,
            sceneCutThreshold = 0.30f,
            threadCount = 2
        )
        assertFalse(result.isSceneCut)

        // Regression: the old fixed MAX_FLOW_UV (0.085) only covered the horizontal search range on a
        // 16:9 luma buffer, so vertical motion beyond ~searchRadius/height was silently clipped.
        // The reported scale must cover the vertical search radius.
        assertTrue(
            "maxFlowUv=${result.maxFlowUv} must cover vertical search radius (7px) on h=$h",
            result.maxFlowUv >= 7f / h
        )

        var sawPositiveY = false
        var saturatedY = 0
        var idx = 0
        while (idx < result.rgbaFlowBytes.size) {
            val encY = result.rgbaFlowBytes[idx + 1].toInt() and 0xFF
            if (encY == 0 || encY == 255) saturatedY++
            if (encY > 128) sawPositiveY = true
            idx += 4
        }
        assertTrue("Expected at least one block reporting downward motion", sawPositiveY)
        assertTrue(
            "Vertical vectors must not saturate against the reported max flow (saturated=$saturatedY)",
            saturatedY == 0
        )
    }

    @Test
    fun matchesYouTubeStreamClientParamToExactUserAgent() {
        val vrUrl = "https://rr1---sn-abc.googlevideo.com/videoplayback?expire=1700000000&c=ANDROID_VR&itag=137"
        val iosUrl = "https://manifest.googlevideo.com/api/manifest/hls_variant/c/IOS/source/youtube?c=IOS"
        val webUrl = "https://rr2---sn-xyz.googlevideo.com/videoplayback?itag=22&c=WEB&n=abc123"

        assertEquals("ANDROID_VR", com.example.stream.NewPipeYouTubeExtractor.extractClientParam(vrUrl))
        assertEquals("IOS", com.example.stream.NewPipeYouTubeExtractor.extractClientParam(iosUrl))
        assertEquals("WEB", com.example.stream.NewPipeYouTubeExtractor.extractClientParam(webUrl))

        val recorded = mapOf(
            "ANDROID_VR" to "com.google.android.apps.youtube.vr.oculus/1.99.0 (CustomRecorded)"
        )
        assertEquals(
            "com.google.android.apps.youtube.vr.oculus/1.99.0 (CustomRecorded)",
            com.example.stream.NewPipeYouTubeExtractor.resolveUserAgentForStreamUrl(vrUrl, recorded)
        )
        assertTrue(
            com.example.stream.NewPipeYouTubeExtractor.resolveUserAgentForStreamUrl(iosUrl, recorded)
                .contains("com.google.ios.youtube")
        )
        assertEquals(
            com.example.stream.NewPipeYouTubeExtractor.DEFAULT_WEB_USER_AGENT,
            com.example.stream.NewPipeYouTubeExtractor.resolveUserAgentForStreamUrl(webUrl, recorded)
        )
    }

    @Test
    fun extractsSapisidAndBuildsValidSapisidHash() {
        val cookie = "CONSENT=YES+; SAPISID=abc123_XYZ/999; PREF=f6=40000000"
        val sapisid = com.example.stream.YouTubeCookieStore.extractSapisid(cookie)
        assertEquals("abc123_XYZ/999", sapisid)

        val authHeader = com.example.stream.YouTubeCookieStore.buildSapisidHash(
            sapisid = sapisid!!,
            origin = "https://www.youtube.com",
            epochSeconds = 1700000000L
        )
        assertTrue(authHeader.startsWith("SAPISIDHASH 1700000000_"))
        assertEquals("SAPISIDHASH 1700000000_".length + 40, authHeader.length)
    }

    @Test
    fun selectsMatchingDisplayRefreshRateForTargetFps() {
        val rates120 = listOf(60f, 90f, 120f)
        assertEquals(60f, TargetFpsMode.selectBestDisplayHz(60f, rates120), 0.01f)
        assertEquals(90f, TargetFpsMode.selectBestDisplayHz(90f, rates120), 0.01f)
        assertEquals(120f, TargetFpsMode.selectBestDisplayHz(120f, rates120), 0.01f)
        assertEquals(60f, TargetFpsMode.selectBestDisplayHz(48f, listOf(60f, 120f)), 0.01f)
        assertEquals(120f, TargetFpsMode.selectBestDisplayHz(72f, listOf(60f, 120f)), 0.01f)
        assertEquals(120f, TargetFpsMode.FPS_144.resolveTargetFps(24f, 120f), 0.01f)
    }

    @Test
    fun parsesHlsEntryUrlsFromPlaylists() {
        val resolver = YouTubeStreamResolver()

        val masterPlaylist = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=2500000,RESOLUTION=1280x720
            https://manifest.googlevideo.com/api/manifest/hls_playlist/expire/1700000/index.m3u8
        """.trimIndent()
        assertEquals(
            "https://manifest.googlevideo.com/api/manifest/hls_playlist/expire/1700000/index.m3u8",
            resolver.parseFirstHlsEntryUrl("https://manifest.googlevideo.com/master.m3u8", masterPlaylist)
        )

        val relativeSegmentPlaylist = """
            #EXTM3U
            #EXT-X-TARGETDURATION:6
            #EXTINF:6.0,
            segments/chunk_0001.ts
        """.trimIndent()
        assertEquals(
            "https://cdn.example.com/live/720p/segments/chunk_0001.ts",
            resolver.parseFirstHlsEntryUrl("https://cdn.example.com/live/720p/prog.m3u8", relativeSegmentPlaylist)
        )

        val fmp4InitMapPlaylist = """
            #EXTM3U
            #EXT-X-MAP:URI="init_fmp4.mp4"
        """.trimIndent()
        assertEquals(
            "https://cdn.example.com/live/720p/init_fmp4.mp4",
            resolver.parseFirstHlsEntryUrl("https://cdn.example.com/live/720p/prog.m3u8", fmp4InitMapPlaylist)
        )
    }

    @Test
    fun computesFullscreenScaleModesAndPinchPanBounds() {
        assertEquals(VideoScaleMode.STRETCH, SvpConfig().fullscreenScaleMode)

        // 16:9 (1920x1080) video on a wider 20:9 (2400x1080) landscape screen
        val fitScale = SvpGlRenderer.computePresentAspectScale(1920, 1080, 2400, 1080, VideoScaleMode.FIT)
        assertEquals(0.8f, fitScale.first, 0.01f)
        assertEquals(1.0f, fitScale.second, 0.01f)

        val cropScale = SvpGlRenderer.computePresentAspectScale(1920, 1080, 2400, 1080, VideoScaleMode.CROP)
        assertEquals(1.0f, cropScale.first, 0.01f)
        assertEquals(1.25f, cropScale.second, 0.01f)

        val stretchScale = SvpGlRenderer.computePresentAspectScale(1920, 1080, 2400, 1080, VideoScaleMode.STRETCH)
        assertEquals(1.0f, stretchScale.first, 0.01f)
        assertEquals(1.0f, stretchScale.second, 0.01f)

        // Clamp pan: at 1.0x stretch, max pan is 0; at 2.0x zoom, pan clamps to [-1, 1]
        val panAt1x = SvpGlRenderer.clampPanOffset(1f, 1f, 1.0f, 0.5f, -0.5f)
        assertEquals(0f, panAt1x.first, 0.001f)
        assertEquals(0f, panAt1x.second, 0.001f)

        val panAt2x = SvpGlRenderer.clampPanOffset(1f, 1f, 2.0f, 1.8f, -1.8f)
        assertEquals(1.0f, panAt2x.first, 0.001f)
        assertEquals(-1.0f, panAt2x.second, 0.001f)
    }

    @Test
    fun infersSubtitleMimeTypesFromFileNames() {
        assertEquals(MimeTypes.APPLICATION_SUBRIP, FlowSyncViewModel.inferSubtitleMimeType("movie.en.srt"))
        assertEquals(MimeTypes.TEXT_VTT, FlowSyncViewModel.inferSubtitleMimeType("captions.VTT"))
        assertEquals(MimeTypes.TEXT_SSA, FlowSyncViewModel.inferSubtitleMimeType("anime.ass"))
        assertEquals(MimeTypes.TEXT_SSA, FlowSyncViewModel.inferSubtitleMimeType("legacy.ssa"))
        assertEquals(MimeTypes.APPLICATION_TTML, FlowSyncViewModel.inferSubtitleMimeType("timed.ttml"))
    }

    @Test
    fun computesLandscapeAndPortraitStageBoundsWithoutClippingBottomControls() {
        // Non-fullscreen phone landscape (with NavigationRail on left -> ~760x390dp available)
        val landscapeNormal = com.example.ui.computePlayerStageBounds(
            totalWidthDp = 760f,
            totalHeightDp = 390f,
            statusTopDp = 24f,
            navBottomDp = 16f,
            isFullscreen = false,
            isVerticalVideo = false
        )
        assertTrue(landscapeNormal.isLandscapeSplit)
        assertTrue(landscapeNormal.stageHeightDp <= 390f - 24f - 16f + 0.01f)
        assertTrue(landscapeNormal.stageWidthDp > 400f)
        assertTrue(landscapeNormal.consoleWidthDp > 200f)

        // Vertical video in non-fullscreen landscape also stays strictly inside height bounds
        val landscapeVertical = com.example.ui.computePlayerStageBounds(
            totalWidthDp = 760f,
            totalHeightDp = 390f,
            statusTopDp = 24f,
            navBottomDp = 16f,
            isFullscreen = false,
            isVerticalVideo = true
        )
        assertTrue(landscapeVertical.isLandscapeSplit)
        assertTrue(landscapeVertical.stageHeightDp <= 390f - 24f - 16f + 0.01f)

        // Portrait phone caps vertical video stage <= 56% usable height so console remains visible
        val portraitVertical = com.example.ui.computePlayerStageBounds(
            totalWidthDp = 412f,
            totalHeightDp = 840f,
            statusTopDp = 24f,
            navBottomDp = 0f,
            isFullscreen = false,
            isVerticalVideo = true
        )
        assertFalse(portraitVertical.isLandscapeSplit)
        assertTrue(portraitVertical.stageHeightDp <= (840f - 24f) * 0.56f + 0.01f)
        assertTrue(portraitVertical.consoleHeightDp > 300f)
    }

    @Test
    fun replacesDeprecatedGtvBucketSampleUrlsAndMigratesLegacyLinks() {
        YouTubeStreamResolver.CURATED_TEST_STREAMS.forEach { stream ->
            assertFalse(
                "Curated stream ${stream.id} must not point to 403 gtv-videos-bucket",
                stream.url.contains("gtv-videos-bucket/sample/", ignoreCase = true)
            )
        }

        val migratedToS = YouTubeStreamResolver.migrateLegacySampleUrl(
            "https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/TearsOfSteel.mp4"
        )
        val migratedBunny = YouTubeStreamResolver.migrateLegacySampleUrl(
            "http://commondatastorage.googleapis.com/gtv-videos-bucket/sample/BigBuckBunny.mp4"
        )
        val migratedSintel = YouTubeStreamResolver.migrateLegacySampleUrl(
            "https://storage.googleapis.com/gtv-videos-bucket/sample/Sintel.mp4"
        )

        assertTrue(migratedToS.contains("unified-streaming.com"))
        assertTrue(migratedBunny.contains("mux.dev"))
        assertTrue(migratedSintel.contains("shaka-demo-assets/sintel/dash.mpd"))
        assertEquals(StreamSourceType.HLS, YouTubeStreamResolver.detectStreamType(migratedToS))
        assertEquals(StreamSourceType.HLS, YouTubeStreamResolver.detectStreamType(migratedBunny))
        assertEquals(StreamSourceType.DASH, YouTubeStreamResolver.detectStreamType(migratedSintel))
    }

    @Test
    fun includesRequestedYouTubePerformanceVideosInCuratedHomeStreams() {
        val ytStreams = YouTubeStreamResolver.CURATED_TEST_STREAMS
            .filter { it.sourceType == StreamSourceType.YOUTUBE }
        val ids = ytStreams.mapNotNull { YouTubeStreamResolver.extractYouTubeVideoId(it.url) }.toSet()

        assertTrue(ids.contains("sVTy_wmn5SU"))
        assertTrue(ids.contains("lOpdrEgmYzY"))
        assertTrue(ids.contains("kOanBE5Wg24"))
        ytStreams.forEach { stream ->
            assertFalse("YouTube curated card must include thumbnail", stream.thumbnailUrl.isNullOrBlank())
        }
    }

    @Test
    fun distinguishesCinemaFilmAndSmoothSportsPresetsWithLegacyMigration() {
        assertTrue(SvpProfile.CINEMA_FILM.defaultFilmShutterBlend)
        assertEquals(0.75f, SvpProfile.CINEMA_FILM.defaultSmoothness, 0.001f)

        assertFalse(SvpProfile.SMOOTH_SPORTS.defaultFilmShutterBlend)
        assertEquals(1.0f, SvpProfile.SMOOTH_SPORTS.defaultSmoothness, 0.001f)

        assertEquals(SvpProfile.CINEMA_FILM, SvpProfile.fromPersistedName("CINEMA_SMOOTH"))
        assertEquals(SvpProfile.CINEMA_FILM, SvpProfile.fromPersistedName("CINEMA_FILM"))
        assertEquals(SvpProfile.SMOOTH_SPORTS, SvpProfile.fromPersistedName("UNIFORM_1M"))
        assertEquals(SvpProfile.SMOOTH_SPORTS, SvpProfile.fromPersistedName("SMOOTH_SPORTS"))
        assertEquals(SvpProfile.ADAPTIVE_2M, SvpProfile.fromPersistedName("UNKNOWN_PRESET"))
        assertEquals(SvpProfile.ADAPTIVE_2M, SvpProfile.fromPersistedName(null))

        val defaultConfig = SvpConfig()
        assertEquals(0.90f, defaultConfig.motionSmoothness, 0.001f)
        assertFalse(defaultConfig.filmShutterBlend)
    }

    @Test
    fun prefersOriginalYouTubeAudioTrackOverDubbedAndDescriptive() {
        val originalPriority = NewPipeYouTubeExtractor.audioTrackPriority(
            trackType = AudioTrackType.ORIGINAL,
            trackName = "Korean original",
            trackId = "ko.4"
        )
        val dubbedPriority = NewPipeYouTubeExtractor.audioTrackPriority(
            trackType = AudioTrackType.DUBBED,
            trackName = "English (auto-dubbed)",
            trackId = "en.3"
        )
        val descriptivePriority = NewPipeYouTubeExtractor.audioTrackPriority(
            trackType = AudioTrackType.DESCRIPTIVE,
            trackName = "English descriptive",
            trackId = "en.10"
        )
        assertTrue(originalPriority > dubbedPriority)
        assertTrue(dubbedPriority > descriptivePriority)

        val innerTubeOrigScore = YouTubeStreamResolver.scoreInnerTubeAudioFormat(
            displayName = "Korean original",
            trackId = "ko.4",
            isDefault = false,
            isAutoDubbed = false,
            isMp4Audio = true,
            bitrate = 128_000
        )
        val innerTubeDubScore = YouTubeStreamResolver.scoreInnerTubeAudioFormat(
            displayName = "English (auto-dubbed)",
            trackId = "en.3",
            isDefault = true,
            isAutoDubbed = true,
            isMp4Audio = true,
            bitrate = 256_000
        )
        assertTrue(
            "Original YouTube audio must outrank higher-bitrate auto-dubbed audio",
            innerTubeOrigScore > innerTubeDubScore
        )
    }

    @Test
    fun parsesCinemetaAndOpenSubtitlesV3ResponsesAndDetectsSubtitleFormats() {
        assertEquals(
            "Tears of Steel",
            OnlineSubtitleService.cleanSearchQueryFromTitle("Tears of Steel (Open Sci-Fi) [1080p].mp4")
        )
        assertEquals("English", OnlineSubtitleService.iso6392ToDisplayLanguage("eng"))
        assertEquals("Indonesian", OnlineSubtitleService.iso6392ToDisplayLanguage("ind"))

        val catalogJson = """
            {"metas":[
              {"id":"tt2285752","type":"movie","name":"Tears of Steel","releaseInfo":"2012"},
              {"id":"invalid_id","type":"movie","name":"Ignored"}
            ]}
        """.trimIndent()
        val matches = OnlineSubtitleService.parseCinemetaCatalogJson(catalogJson, "movie")
        assertEquals(1, matches.size)
        assertEquals("tt2285752", matches[0].imdbId)
        assertEquals("Tears of Steel", matches[0].title)
        assertEquals("2012", matches[0].year)

        val subsJson = """
            {"subtitles":[
              {"id":"101","url":"https://subs5.strem.io/download/101.srt","lang":"ind"},
              {"id":"102","url":"https://subs5.strem.io/download/102.srt","lang":"eng","label":"English HI"}
            ]}
        """.trimIndent()
        val subs = OnlineSubtitleService.parseOpenSubtitlesV3Json(subsJson)
        assertEquals(2, subs.size)
        assertTrue(subs.any { it.language == "English" && it.label == "English HI" })
        assertTrue(subs.any { it.language == "Indonesian" && it.downloadUrl.endsWith("101.srt") })

        assertEquals(
            "vtt" to MimeTypes.TEXT_VTT,
            OnlineSubtitleService.detectSubtitleFormatFromContent("WEBVTT\n\n00:00:01.000 --> 00:00:02.000\nHello", "https://example.com/sub")
        )
        assertEquals(
            "ass" to MimeTypes.TEXT_SSA,
            OnlineSubtitleService.detectSubtitleFormatFromContent("[Script Info]\nTitle: Test", "https://example.com/sub")
        )
        assertEquals(
            "srt" to MimeTypes.APPLICATION_SUBRIP,
            OnlineSubtitleService.detectSubtitleFormatFromContent("1\n00:00:01,000 --> 00:00:03,000\nHi", "https://example.com/sub")
        )
    }

    @Test
    fun classifiesVirtualAndHardwareGpusSafely() {
        assertTrue(SvpGlRenderer.isVirtualOrSoftwareGpu("Google (NVIDIA)", "Android Emulator OpenGL ES Translator"))
        assertTrue(SvpGlRenderer.isVirtualOrSoftwareGpu("Google Inc.", "ANGLE (Google, Vulkan 1.3.0 (SwiftShader Device))"))
        assertTrue(SvpGlRenderer.isVirtualOrSoftwareGpu("Mesa", "llvmpipe (LLVM 15.0)"))
        assertTrue(SvpGlRenderer.shouldSkipFp16Probe("Google Inc.", "ANGLE (Qualcomm, Adreno 740)"))
        assertFalse(SvpGlRenderer.isVirtualOrSoftwareGpu("Qualcomm", "Adreno (TM) 750"))
        assertFalse(SvpGlRenderer.shouldSkipFp16Probe("Qualcomm", "Adreno (TM) 750"))
        assertFalse(SvpGlRenderer.isVirtualOrSoftwareGpu("ARM", "Mali-G715"))
    }

    @Test
    fun parsesExternalIntentTitlesHeadersAndFallbackUrlNames() {
        assertEquals(
            "Dune Part Two (2024)",
            com.example.stream.ExternalIntentParser.extractTitleFromSharedText(
                sharedText = "Dune Part Two (2024) - https://cdn.example.com/hls/abc123/master.m3u8",
                extractedUrl = "https://cdn.example.com/hls/abc123/master.m3u8"
            )
        )
        assertNull(
            com.example.stream.ExternalIntentParser.sanitizeTitle("https://cdn.example.com/master.m3u8")
        )

        // Alternating pair headers (MX Player / CloudStream / Stremio convention) + CRLF injection stripped
        val pairHeaders = com.example.stream.ExternalIntentParser.parseHeaderStringArray(
            arrayOf("Referer", "https://stream.example.com/\r\nX-Injected: bad", "User-Agent", "CustomPlayer/2.0")
        )
        assertEquals(2, pairHeaders.size)
        assertEquals("https://stream.example.com/X-Injected: bad", pairHeaders["Referer"])
        assertEquals("CustomPlayer/2.0", pairHeaders["User-Agent"])

        // Colon-delimited header array format
        val colonHeaders = com.example.stream.ExternalIntentParser.parseHeaderStringArray(
            arrayOf("Origin: https://app.example.com", "Referer: https://app.example.com/watch")
        )
        assertEquals("https://app.example.com", colonHeaders["Origin"])
        assertEquals("https://app.example.com/watch", colonHeaders["Referer"])

        // Smart URL title fallback avoids "master.m3u8" when a descriptive folder exists
        assertEquals(
            "Tears of Steel",
            com.example.stream.ExternalIntentParser.deriveTitleFromUrl(
                "https://cdn.example.com/movies/Tears_of_Steel/master.m3u8?token=abc"
            )
        )
        assertTrue(com.example.stream.ExternalIntentParser.isGenericFallbackTitle("master.m3u8"))
        assertTrue(com.example.stream.ExternalIntentParser.isGenericFallbackTitle("index.m3u8"))
        assertFalse(com.example.stream.ExternalIntentParser.isGenericFallbackTitle("Inception (2010)"))
    }

    @Test
    fun evaluatesVideoWatchProgressAndResumability() {
        val tooEarly = VideoProgressEntry(
            url = "https://example.com/a.mp4",
            positionMs = 2_500L,
            durationMs = 120_000L
        )
        assertFalse(tooEarly.isResumable)

        val midMovie = VideoProgressEntry(
            url = "https://example.com/a.mp4",
            positionMs = 45_000L,
            durationMs = 120_000L
        )
        assertTrue(midMovie.isResumable)
        assertEquals(0.375f, midMovie.progressFraction, 0.001f)

        val almostFinished = VideoProgressEntry(
            url = "https://example.com/a.mp4",
            positionMs = 115_000L,
            durationMs = 120_000L
        )
        assertFalse("Within 8s / >=95% of end should not prompt resume", almostFinished.isResumable)
    }

    @Test
    fun shiftsSubtitleTimestampsForSrtVttAndAss() {
        val srt = """
            1
            00:00:01,500 --> 00:00:04,000
            Hello world
        """.trimIndent()
        val delayedSrt = SubtitleTimeShifter.shiftSrt(srt, 1_250L)
        assertTrue(delayedSrt.contains("00:00:02,750 --> 00:00:05,250"))

        val clampedSrt = SubtitleTimeShifter.shiftSrt(srt, -5_000L)
        assertTrue(clampedSrt.contains("00:00:00,000 --> 00:00:00,200"))

        val vtt = """
            WEBVTT

            00:01:02.100 --> 00:01:05.600
            Sample cue
        """.trimIndent()
        val advancedVtt = SubtitleTimeShifter.shiftVtt(vtt, -600L)
        assertTrue(advancedVtt.contains("00:01:01.500 --> 00:01:05.000"))

        val ass = "Dialogue: 0,0:00:10.50,0:00:12.00,Default,,0,0,0,,Line"
        val shiftedAss = SubtitleTimeShifter.shiftAss(ass, 1_500L)
        assertTrue(shiftedAss.contains("Dialogue: 0,0:00:12.00,0:00:13.50,Default"))
    }

    @Test
    fun recommendsOptimalGridAndFpsFromGpuBenchmark() {
        val caps120 = GpuCapabilities(
            glRenderer = "Adreno (TM) 750",
            maxDisplayHz = 120f
        )

        // Fast flagship GPU sustains 8px grid within 120Hz budget (<= 6.67ms)
        val flagshipSummary = FlowSyncBenchmark.recommendPresetFromResults(
            results = listOf(
                BenchmarkGridResult(MotionVectorGrid.FINE_8PX, 4.2f, 238f, true, true),
                BenchmarkGridResult(MotionVectorGrid.BALANCED_12PX, 2.8f, 357f, true, true),
                BenchmarkGridResult(MotionVectorGrid.COARSE_16PX, 1.9f, 526f, true, true)
            ),
            capabilities = caps120,
            backendUsed = ComputeBackend.GPU_GLES3_ADRENO
        )
        assertEquals(MotionVectorGrid.FINE_8PX, flagshipSummary.recommendedGrid)
        assertEquals(TargetFpsMode.MATCH_DISPLAY, flagshipSummary.recommendedTargetFps)

        // Mid-tier GPU misses 120Hz budget on all grids, but sustains 12px at 60 FPS (<= 13.33ms)
        val midTierSummary = FlowSyncBenchmark.recommendPresetFromResults(
            results = listOf(
                BenchmarkGridResult(MotionVectorGrid.FINE_8PX, 16.5f, 60.6f, false, false),
                BenchmarkGridResult(MotionVectorGrid.BALANCED_12PX, 9.8f, 102f, true, false),
                BenchmarkGridResult(MotionVectorGrid.COARSE_16PX, 7.4f, 135f, true, false)
            ),
            capabilities = caps120,
            backendUsed = ComputeBackend.GPU_GLES3_ADRENO
        )
        assertEquals(MotionVectorGrid.BALANCED_12PX, midTierSummary.recommendedGrid)
        assertEquals(TargetFpsMode.FPS_60, midTierSummary.recommendedTargetFps)

        // Heavy load / low-end fallback picks Coarse 16px + 2x Source
        val slowSummary = FlowSyncBenchmark.recommendPresetFromResults(
            results = listOf(
                BenchmarkGridResult(MotionVectorGrid.FINE_8PX, 32f, 31f, false, false),
                BenchmarkGridResult(MotionVectorGrid.BALANCED_12PX, 24f, 41f, false, false),
                BenchmarkGridResult(MotionVectorGrid.COARSE_16PX, 18f, 55f, false, false)
            ),
            capabilities = caps120,
            backendUsed = ComputeBackend.CPU_MULTICORE
        )
        assertEquals(MotionVectorGrid.COARSE_16PX, slowSummary.recommendedGrid)
        assertEquals(TargetFpsMode.MULTIPLIER_2X, slowSummary.recommendedTargetFps)
    }

    @Test
    fun detectsNeutralVsModifiedPictureTuning() {
        assertTrue(PictureTuningConfig().isNeutral)
        assertFalse(PictureTuningConfig(contrast = 1.12f).isNeutral)
        assertFalse(PictureTuningConfig(saturation = 0.85f).isNeutral)
        assertFalse(PictureTuningConfig(warmth = 0.25f).isNeutral)
        assertFalse(PictureTuningConfig(sharpness = 0.40f).isNeutral)
    }

    @Test
    fun cyclesLoopModesAndRestoresPersistedNames() {
        assertEquals(LoopMode.LOOP_ONE, LoopMode.OFF.next())
        assertEquals(LoopMode.AB_LOOP, LoopMode.LOOP_ONE.next())
        assertEquals(LoopMode.OFF, LoopMode.AB_LOOP.next())

        assertFalse(LoopMode.OFF.isLooping)
        assertTrue(LoopMode.LOOP_ONE.isLooping)
        assertTrue(LoopMode.AB_LOOP.isLooping)

        assertEquals(LoopMode.LOOP_ONE, LoopMode.fromPersistedName("LOOP_ONE"))
        assertEquals(LoopMode.AB_LOOP, LoopMode.fromPersistedName("AB_LOOP"))
        assertEquals(LoopMode.OFF, LoopMode.fromPersistedName(null))
        assertEquals(LoopMode.OFF, LoopMode.fromPersistedName("BOGUS"))
    }

    @Test
    fun computesAbLoopPointsAndWrapTargets() {
        val bounds = AbLoopBounds()
            .withStart(10_000L, 120_000L)
            .withEnd(25_000L, 120_000L)
        assertTrue(bounds.isComplete)
        assertEquals(10_000L, bounds.startMs)
        assertEquals(25_000L, bounds.endMs)
        assertEquals(15_000L, bounds.spanMs)

        // B must land at least MIN_SPAN_MS after A; a too-short region is dropped
        val tooTight = AbLoopBounds()
            .withStart(10_000L, 120_000L)
            .withEnd(10_200L, 120_000L)
        assertFalse(tooTight.isComplete)
        assertNull(tooTight.endMs)

        // Bounds clamp into the media duration
        val clamped = AbLoopBounds(-500L, 999_000L).sanitized(60_000L)
        assertEquals(0L, clamped.startMs)
        assertEquals(60_000L, clamped.endMs)

        // Re-anchoring A drops a B that is no longer ahead of it
        val reanchored = AbLoopBounds(10_000L, 20_000L).withStart(40_000L, 120_000L)
        assertEquals(40_000L, reanchored.startMs)
        assertNull(reanchored.endMs)
    }

    @Test
    fun seeksBackOnlyWhenAbLoopIsArmedAndReached() {
        // Off / Repeat One never seek
        assertNull(AbLoopBounds.seekTarget(LoopMode.OFF, 10_000L, 20_000L, 25_000L, 60_000L))
        assertNull(AbLoopBounds.seekTarget(LoopMode.LOOP_ONE, 10_000L, 20_000L, 25_000L, 60_000L))

        // Inside the region nothing happens, at/past B we jump back to A
        assertNull(AbLoopBounds.seekTarget(LoopMode.AB_LOOP, 10_000L, 20_000L, 19_999L, 60_000L))
        assertEquals(
            10_000L,
            AbLoopBounds.seekTarget(LoopMode.AB_LOOP, 10_000L, 20_000L, 20_000L, 60_000L)
        )
        assertEquals(
            10_000L,
            AbLoopBounds.seekTarget(LoopMode.AB_LOOP, 10_000L, 20_000L, 20_400L, 60_000L)
        )

        // Incomplete region (only A set) must not trigger
        assertNull(AbLoopBounds.seekTarget(LoopMode.AB_LOOP, 10_000L, null, 40_000L, 60_000L))

        // B beyond the duration clamps to the end before comparing
        assertNull(AbLoopBounds.seekTarget(LoopMode.AB_LOOP, 10_000L, 90_000L, 59_000L, 60_000L))
        assertEquals(
            10_000L,
            AbLoopBounds.seekTarget(LoopMode.AB_LOOP, 10_000L, 90_000L, 61_000L, 60_000L)
        )
    }

    @Test
    fun appliesAudioEnhancementPresetsAndClampsLevels() {
        val defaultConfig = AudioEnhancementConfig()
        assertFalse(defaultConfig.enabled)
        assertTrue(defaultConfig.isNeutral)
        assertEquals(AudioEnhancementConfig.BAND_COUNT, defaultConfig.normalizedBandLevels().size)

        val cinema = AudioEnhancementConfig.fromPreset(AudioPreset.CINEMA)
        assertTrue(cinema.enabled)
        assertEquals(AudioPreset.CINEMA, cinema.preset)
        assertEquals(AudioPreset.CINEMA.bandLevelsMb, cinema.normalizedBandLevels())
        assertFalse(cinema.isNeutral)

        val night = AudioEnhancementConfig.fromPreset(AudioPreset.NIGHT_MODE)
        assertTrue(night.loudnessGainMb > 0)
        assertEquals(AudioPreset.NIGHT_MODE, night.preset)

        // Bands clamp to +/-1500 mB and are padded to 5 entries
        val clamped = AudioEnhancementConfig(bandLevelsMb = listOf(9_000, -9_000, 0)).sanitized()
        assertEquals(AudioEnhancementConfig.BAND_COUNT, clamped.normalizedBandLevels().size)
        assertEquals(AudioEnhancementConfig.MAX_BAND_MB, clamped.normalizedBandLevels()[0])
        assertEquals(AudioEnhancementConfig.MIN_BAND_MB, clamped.normalizedBandLevels()[1])
        assertEquals(0, clamped.normalizedBandLevels()[4])

        val extraClamped = AudioEnhancementConfig(bassBoostStrength = 5_000, loudnessGainMb = -400)
            .sanitized()
        assertEquals(AudioEnhancementConfig.MAX_BASS_STRENGTH, extraClamped.bassBoostStrength)
        assertEquals(0, extraClamped.loudnessGainMb)

        // Dragging a band switches the preset to CUSTOM and keeps the drawn curve
        val custom = AudioEnhancementConfig()
            .withPreset(AudioPreset.CINEMA, enable = true)
            .withBandLevel(2, 250)
        assertEquals(AudioPreset.CUSTOM, custom.preset)
        assertEquals(250, custom.normalizedBandLevels()[2])
        assertEquals(2, custom.normalizedBandLevels().indexOf(250))

        // Reset keeps the enabled flag but flattens the curve
        val reset = custom.reset()
        assertTrue(reset.enabled)
        assertTrue(reset.isNeutral)
    }

    @Test
    fun roundTripsAudioEnhancementPersistenceEncoding() {
        val original = AudioEnhancementConfig(
            enabled = true,
            preset = AudioPreset.NIGHT_MODE,
            bandLevelsMb = listOf(120, -80, 300, 240, -200),
            bassBoostStrength = 220,
            loudnessGainMb = 480
        )
        val decoded = AudioEnhancementConfig.decode(original.encode())
        assertTrue(decoded != null)
        assertEquals(original.preset, decoded?.preset)
        assertEquals(original.normalizedBandLevels(), decoded?.normalizedBandLevels())
        assertEquals(original.bassBoostStrength, decoded?.bassBoostStrength)
        assertEquals(original.loudnessGainMb, decoded?.loudnessGainMb)
        assertEquals(true, decoded?.enabled)

        assertNull(AudioEnhancementConfig.decode(null))
        assertNull(AudioEnhancementConfig.decode(""))
        assertNull(AudioEnhancementConfig.decode("nonsense"))
        assertNull(AudioEnhancementConfig.decode("1|CINEMA|1,2,3|100|100"))

        // Unknown preset names degrade gracefully to FLAT instead of failing the whole config
        val fallback = AudioEnhancementConfig.decode("1|UNKNOWN_PRESET|0,0,0,0,0|0|0")
        assertEquals(AudioPreset.FLAT, fallback?.preset)
        assertTrue(fallback?.enabled == true)
    }

    @Test
    fun parsesMovieTitlesWithYearAndStripsReleaseNoise() {
        val movie = com.example.stream.ExternalIntentParser.parseMediaTitle(
            "Dune.Part.Two.2024.1080p.WEB-DL.x265.AAC5.1-GROUP.mkv"
        )
        assertEquals("Dune Part Two", movie?.title)
        assertEquals(2024, movie?.year)
        assertNull(movie?.season)
        assertNull(movie?.episode)
        assertEquals("Dune Part Two (2024)", movie?.formatted)

        assertEquals(
            "Movie Title (2024)",
            com.example.stream.ExternalIntentParser.parseMediaTitle("Movie.Title.[2024].1080p")?.formatted
        )
        assertEquals(
            "Some Film (1999)",
            com.example.stream.ExternalIntentParser.parseMediaTitle("Some Film (1999)")?.formatted
        )
        // A resolution must never be mistaken for a year
        assertNull(com.example.stream.ExternalIntentParser.parseMediaTitle("Holiday Clip 1080p 720p")?.year)
        assertEquals(
            "Holiday Clip",
            com.example.stream.ExternalIntentParser.parseMediaTitle("Holiday Clip 1080p 720p")?.title
        )
    }

    @Test
    fun parsesSeriesTitlesInSxxExxXFormatAndLongForms() {
        val sxxeyy = com.example.stream.ExternalIntentParser.parseMediaTitle(
            "Show.Name.S01E05.1080p.WEB-DL.x264-GROUP.mkv"
        )
        assertEquals("Show Name", sxxeyy?.title)
        assertEquals(1, sxxeyy?.season)
        assertEquals(5, sxxeyy?.episode)
        assertTrue(sxxeyy?.isSeries == true)
        assertEquals("Show Name · S01E05", sxxeyy?.formatted)

        val xFormat = com.example.stream.ExternalIntentParser.parseMediaTitle("Show.Name.2x07.720p.HDTV")
        assertEquals(2, xFormat?.season)
        assertEquals(7, xFormat?.episode)
        assertEquals("Show Name · S02E07", xFormat?.formatted)

        val longForm = com.example.stream.ExternalIntentParser.parseMediaTitle(
            "Show Name Season 3 Episode 12 1080p WEB-DL"
        )
        assertEquals("Show Name", longForm?.title)
        assertEquals(3, longForm?.season)
        assertEquals(12, longForm?.episode)

        val epOnly = com.example.stream.ExternalIntentParser.parseMediaTitle("Anime Series Ep 05 [1080p]")
        assertNull(epOnly?.season)
        assertEquals(5, epOnly?.episode)
        assertEquals("Anime Series · E05", epOnly?.formatted)

        // Episode title extras append after the episode code
        val withEpisodeTitle = com.example.stream.ExternalIntentParser.parseMediaTitle(
            "Show.Name.S01E05.1080p",
            episodeTitle = "The Pilot"
        )
        assertEquals("Show Name · S01E05 · The Pilot", withEpisodeTitle?.formatted)
    }

    @Test
    fun keepsReadableTitlesAndRejectsOpaqueOnes() {
        // Already-clean names survive untouched
        assertEquals(
            "Tears of Steel",
            com.example.stream.ExternalIntentParser.parseMediaTitle("Tears of Steel")?.title
        )
        assertEquals(
            "Spider Man",
            com.example.stream.ExternalIntentParser.parseMediaTitle("Spider Man (2002)")?.title
        )

        // Opaque hash / generic names must not be promoted to titles
        assertNull(com.example.stream.ExternalIntentParser.parseMediaTitle("a1b2c3d4e5f6a7b8"))
        assertNull(com.example.stream.ExternalIntentParser.parseMediaTitle("master"))
        assertNull(com.example.stream.ExternalIntentParser.parseMediaTitle(null))

        // URL fallback never surfaces the hash segment
        val derived = com.example.stream.ExternalIntentParser.deriveTitleFromUrl(
            "https://cdn.example.com/a1b2c3d4e5f6a7b8/master.m3u8"
        )
        assertFalse(derived.contains("a1b2c3d4e5f6a7b8"))

        // Scene-style folder names are formatted through the same parser
        assertEquals(
            "Tears of Steel",
            com.example.stream.ExternalIntentParser.deriveTitleFromUrl(
                "https://cdn.example.com/movies/Tears_of_Steel/master.m3u8"
            )
        )
        assertEquals(
            "Movie Name (2023)",
            com.example.stream.ExternalIntentParser.deriveTitleFromUrl(
                "https://cdn.example.com/Movie.Name.2023.1080p.WEB-DL/index.m3u8"
            )
        )
    }

    @Test
    fun samplesTelemetryInFixedBucketsAndSkipsIdleWindows() {
        val sampler = com.example.engine.FpsWindowSampler(bucketNs = 500_000_000L, historyLimit = 3)
        val frameNs = 10_000_000L // 100 fps so a bucket closes exactly on the 50th frame
        var now = 0L
        sampler.onFrameRendered(now)

        // 50 frames of 10 ms = exactly 500 ms -> first sample lands on the bucket boundary
        var sample: Float? = null
        for (i in 1..50) {
            now += frameNs
            sampler.onFrameRendered(now)?.let { sample = it }
        }
        assertTrue("A full 500 ms bucket must produce a sample", sample != null)
        assertEquals(100f, sample!!, 2f)

        // A paused / buffering window produces no sample and no history entry
        val historyBefore = sampler.history().size
        now += 1_000_000_000L
        assertNull(sampler.onFrameRendered(now))
        assertNull(sampler.onFrameRendered(now + frameNs, isPlaying = false))
        assertEquals(historyBefore, sampler.history().size)

        // History stays capped at the configured limit
        repeat(6) {
            repeat(50) {
                now += frameNs
                sampler.onFrameRendered(now)
            }
        }
        assertTrue(sampler.history().size <= 3)

        sampler.reset()
        assertTrue(sampler.history().isEmpty())
    }

    @Test
    fun cadenceEstimatorIgnoresDroppedFramesAndSeeks() {
        val cadence = com.example.engine.SourceCadenceEstimator(windowSize = 21, switchStreak = 3)
        // 30 fps stream: 60% on-time frames, 40% dropped (50 ms gaps) - the case measured on device
        // that made the HUD report 20/25 fps on a 30 fps stream.
        repeat(12) { index ->
            if (index % 5 == 0) cadence.add(50_000_000L) else cadence.add(33_333_333L)
        }
        assertEquals(33_333_333L, cadence.cadenceNs())

        // A seek / buffer stall (out of the valid range) never reaches the estimator
        cadence.add(400_000_000L)
        assertEquals(33_333_333L, cadence.cadenceNs())

        // A sustained real cadence change (24 fps) is followed once it dominates the window
        repeat(20) { cadence.add(41_708_333L) }
        assertEquals(41_708_333L, cadence.cadenceNs())
        assertEquals(24f, 1_000_000_000f / cadence.cadenceNs(), 0.2f)

        cadence.clear()
        assertFalse(cadence.hasEstimate)
        assertEquals(0, cadence.sampleCount())
    }

    @Test
    fun coarseToFineSearchMathCoversTheSameOpticalRange() {
        val fineRadius = com.example.engine.SvpGlRenderer.BMR
        val fineW = com.example.engine.SvpGlRenderer.BMW
        val fineH = com.example.engine.SvpGlRenderer.BMH
        val downscale = com.example.engine.SvpGlRenderer.BM_DOWNSCALE

        // Half-resolution grid, so half the radius searches the same physical distance.
        assertEquals(2, downscale)
        assertEquals(fineW / 2, com.example.engine.SvpGlRenderer.BM_COARSE_W)
        assertEquals(fineH / 2, com.example.engine.SvpGlRenderer.BM_COARSE_H)

        val coarseRadius = com.example.engine.SvpGlRenderer.coarseSearchRadiusPx(fineRadius)
        assertEquals(fineRadius / downscale, coarseRadius, 1e-6f)
        assertEquals(
            com.example.engine.SvpGlRenderer.GPU_COARSE_RADIUS,
            coarseRadius,
            1e-6f
        )

        // A coarse displacement of N coarse pixels is N * downscale fine pixels.
        assertEquals(
            fineRadius,
            com.example.engine.SvpGlRenderer.coarseToFinePx(coarseRadius),
            1e-6f
        )

        // Both levels must cover exactly the same optical range in UV, which is what lets one
        // uMaxFlowUv pair serve the coarse pass, the refine pass and the present pass.
        val fineRangeUv = fineRadius / fineW
        val coarseRangeUv = coarseRadius / com.example.engine.SvpGlRenderer.BM_COARSE_W
        assertEquals(fineRangeUv, coarseRangeUv, 1e-6f)
        assertEquals(fineRangeUv, com.example.engine.SvpGlRenderer.GPU_MAX_FLOW_U, 1e-6f)
        assertEquals(fineRadius / fineH, com.example.engine.SvpGlRenderer.GPU_MAX_FLOW_V, 1e-6f)

        // The refinement radius must cover the coarse quantization error (half a coarse step)
        // plus margin, otherwise a correct coarse seed could never be refined to its true vector.
        val refineRadius = com.example.engine.SvpGlRenderer.fineRefineRadiusPx()
        assertTrue(refineRadius >= com.example.engine.SvpGlRenderer.coarseToFinePx(0.5f))
        assertTrue(refineRadius >= 2f)
        assertTrue(refineRadius < fineRadius)

        // Degenerate / different downscale factors stay well defined (no division by zero).
        assertEquals(16f, com.example.engine.SvpGlRenderer.coarseSearchRadiusPx(16f, downscale = 1), 1e-6f)
        assertEquals(4f, com.example.engine.SvpGlRenderer.coarseSearchRadiusPx(16f, downscale = 4), 1e-6f)
        assertEquals(32f, com.example.engine.SvpGlRenderer.coarseToFinePx(8f, downscale = 4), 1e-6f)
        assertEquals(16f, com.example.engine.SvpGlRenderer.coarseSearchRadiusPx(16f, downscale = 0), 1e-6f)
    }

    @Test
    fun thermalThrottleTierMapsPlatformStatusToWorkBudget() {
        // PowerManager.THERMAL_STATUS_*: NONE=0, LIGHT=1, MODERATE=2, SEVERE=3, CRITICAL=4,
        // EMERGENCY=5, SHUTDOWN=6.
        assertEquals(ThermalThrottleTier.NONE, ThermalThrottleTier.fromThermalStatus(0))
        assertEquals(ThermalThrottleTier.NONE, ThermalThrottleTier.fromThermalStatus(1))
        assertEquals(ThermalThrottleTier.MODERATE, ThermalThrottleTier.fromThermalStatus(2))
        assertEquals(ThermalThrottleTier.SEVERE, ThermalThrottleTier.fromThermalStatus(3))
        assertEquals(ThermalThrottleTier.SEVERE, ThermalThrottleTier.fromThermalStatus(4))
        assertEquals(ThermalThrottleTier.SEVERE, ThermalThrottleTier.fromThermalStatus(5))
        assertEquals(ThermalThrottleTier.SEVERE, ThermalThrottleTier.fromThermalStatus(6))

        // Unknown / future / negative values must never disable interpolation by accident.
        assertEquals(ThermalThrottleTier.NONE, ThermalThrottleTier.fromThermalStatus(-1))
        assertEquals(ThermalThrottleTier.NONE, ThermalThrottleTier.fromThermalStatus(99))

        // Work budget only ever shrinks as the tier climbs.
        assertTrue(ThermalThrottleTier.NONE.allowsFineLevel)
        assertTrue(ThermalThrottleTier.NONE.allowsInterpolation)
        assertFalse(ThermalThrottleTier.MODERATE.allowsFineLevel)
        assertTrue(ThermalThrottleTier.MODERATE.allowsInterpolation)
        assertFalse(ThermalThrottleTier.SEVERE.allowsFineLevel)
        assertFalse(ThermalThrottleTier.SEVERE.allowsInterpolation)
    }

    @Test
    fun derivesPerAxisFlowRangeFromSearchRadius() {
        // Horizontal headroom is BM_RADIUS / BM_W, vertical is BM_RADIUS / BM_H; the whole point of
        // the vec2 range is that vertical gets its full radius instead of the horizontal scalar.
        assertEquals(16f / 160f, SvpGlRenderer.GPU_MAX_FLOW_U, 1e-6f)
        assertEquals(16f / 90f, SvpGlRenderer.GPU_MAX_FLOW_V, 1e-6f)
        assertTrue(
            "Vertical range must exceed horizontal on a 160x90 grid",
            SvpGlRenderer.GPU_MAX_FLOW_V > SvpGlRenderer.GPU_MAX_FLOW_U
        )
        assertEquals(16f, SvpGlRenderer.GPU_MAX_FLOW_U * SvpGlRenderer.BMW, 1e-3f)
        assertEquals(16f, SvpGlRenderer.GPU_MAX_FLOW_V * SvpGlRenderer.BMH, 1e-3f)

        // 8-bit vs FP16 storage contract
        assertEquals(0.5f to 0.5f, SvpGlRenderer.flowBiasScale(fp16 = false))
        assertEquals(0f to 1f, SvpGlRenderer.flowBiasScale(fp16 = true))
    }

    @Test
    fun roundTripsPerAxisFlowEncodingInBothStorageFormats() {
        listOf(true, false).forEach { fp16 ->
            val maxU = SvpGlRenderer.GPU_MAX_FLOW_U
            val maxV = SvpGlRenderer.GPU_MAX_FLOW_V

            // Full-scale positive and negative vectors survive encode -> decode
            assertEquals(0f, SvpGlRenderer.decodeFlowAxis(SvpGlRenderer.encodeFlowAxis(0f, maxU, fp16), maxU, fp16), 1e-4f)
            assertEquals(maxU, SvpGlRenderer.decodeFlowAxis(SvpGlRenderer.encodeFlowAxis(maxU, maxU, fp16), maxU, fp16), 1e-4f)
            assertEquals(-maxV, SvpGlRenderer.decodeFlowAxis(SvpGlRenderer.encodeFlowAxis(-maxV, maxV, fp16), maxV, fp16), 1e-4f)

            // A mid-range vector decodes back to itself (FP16 has far less quantization error)
            val midU = 0.037f
            val decodedU = SvpGlRenderer.decodeFlowAxis(SvpGlRenderer.encodeFlowAxis(midU, maxU, fp16), maxU, fp16)
            assertEquals(midU, decodedU, if (fp16) 1e-4f else 1e-3f)

            // Values beyond the axis range saturate to exactly the range, never past it
            assertEquals(maxV, SvpGlRenderer.decodeFlowAxis(SvpGlRenderer.encodeFlowAxis(maxV * 3f, maxV, fp16), maxV, fp16), 1e-4f)
        }

        // Encoders store a normalized ratio, so FP16 keeps the exact value while RGBA8 has to
        // place it into the 0.5-biased byte range (0.25 = a quarter of the code space).
        assertEquals(-0.5f, SvpGlRenderer.encodeFlowAxis(-0.05f, SvpGlRenderer.GPU_MAX_FLOW_U, fp16 = true), 1e-6f)
        assertEquals(0.25f, SvpGlRenderer.encodeFlowAxis(-0.05f, SvpGlRenderer.GPU_MAX_FLOW_U, fp16 = false), 1e-6f)
        assertEquals(-0.05f, SvpGlRenderer.decodeFlowAxis(-0.5f, SvpGlRenderer.GPU_MAX_FLOW_U, fp16 = true), 1e-6f)
    }

    @Test
    fun keepsScreenLockOnlyWhileFullscreen() {
        assertTrue(FlowSyncViewModel.controlsLockedAfterFullscreenChange(locked = true, isFullscreen = true))
        assertFalse(FlowSyncViewModel.controlsLockedAfterFullscreenChange(locked = true, isFullscreen = false))
        assertFalse(FlowSyncViewModel.controlsLockedAfterFullscreenChange(locked = false, isFullscreen = true))
        assertFalse(FlowSyncViewModel.controlsLockedAfterFullscreenChange(locked = false, isFullscreen = false))
    }
    @Test
    fun comparesSemanticVersions() {
        assertTrue(AppUpdateChecker.isNewerVersion("1.4.0", "1.5.0"))
        assertTrue(AppUpdateChecker.isNewerVersion("1.4.0", "v1.4.1"))
        assertTrue(AppUpdateChecker.isNewerVersion("1.4.9", "1.5"))
        assertTrue(AppUpdateChecker.isNewerVersion("1.9.9", "2.0.0"))
        assertFalse(AppUpdateChecker.isNewerVersion("1.5.0", "1.5.0"))
        assertFalse(AppUpdateChecker.isNewerVersion("1.5.0", "1.4.9"))
        // Build metadata and pre-release suffixes never make a build look newer.
        assertFalse(AppUpdateChecker.isNewerVersion("1.5.0", "1.5.0-rc1"))
        assertTrue(AppUpdateChecker.isNewerVersion("1.5.0", "1.5.1+build.9"))
        // Junk input is treated as "no update" rather than crashing the banner.
        assertFalse(AppUpdateChecker.isNewerVersion("1.5.0", "nightly"))
        assertFalse(AppUpdateChecker.isNewerVersion("1.5.0", ""))
        // CineraTV-style YYMMDD-HHMM timestamp versions beat legacy semver and order chronologically.
        assertTrue(AppUpdateChecker.isNewerVersion("1.9.2", "261228-0805"))
        assertTrue(AppUpdateChecker.isNewerVersion("1.8.2", "v261228-0805"))
        assertTrue(AppUpdateChecker.isNewerVersion("261228-0805", "261228-0930"))
        assertTrue(AppUpdateChecker.isNewerVersion("261228-2359", "261229-0001"))
        assertFalse(AppUpdateChecker.isNewerVersion("261228-0805", "261228-0805"))
        assertFalse(AppUpdateChecker.isNewerVersion("261228-0930", "261228-0805"))
        assertFalse(AppUpdateChecker.isNewerVersion("261228-0805", "1.9.2"))
    }

    @Test
    fun flowWorkGateSkipsStaticFramesAndDownshiftsHighFps() {
        assertEquals(
            com.example.engine.FlowWorkMode.FULL_2L,
            com.example.engine.FlowWorkGate.decide(
                sourceFps = 24f,
                thermalTier = com.example.engine.ThermalThrottleTier.NONE,
                meanLumaDiff = 0.05f
            )
        )
        assertEquals(
            com.example.engine.FlowWorkMode.SKIP_STATIC,
            com.example.engine.FlowWorkGate.decide(
                sourceFps = 24f,
                thermalTier = com.example.engine.ThermalThrottleTier.NONE,
                meanLumaDiff = 0.004f
            )
        )
        assertEquals(
            com.example.engine.FlowWorkMode.COARSE_ONLY_1L,
            com.example.engine.FlowWorkGate.decide(
                sourceFps = 60f,
                thermalTier = com.example.engine.ThermalThrottleTier.NONE,
                meanLumaDiff = 0.05f
            )
        )
        assertEquals(
            com.example.engine.FlowWorkMode.COARSE_ONLY_1L,
            com.example.engine.FlowWorkGate.decide(
                sourceFps = 24f,
                thermalTier = com.example.engine.ThermalThrottleTier.MODERATE,
                meanLumaDiff = 0.05f
            )
        )
        assertEquals(
            com.example.engine.FlowWorkMode.SKIP_STATIC,
            com.example.engine.FlowWorkGate.decide(
                sourceFps = 24f,
                thermalTier = com.example.engine.ThermalThrottleTier.SEVERE,
                meanLumaDiff = 0.12f
            )
        )
    }

    @Test
    fun animeCadenceTrackerHoldsDuplicatesAndStretchesInterval() {
        val tracker = com.example.engine.AnimeCadenceTracker()
        val base24 = 41_666_667L

        val first = tracker.onFrame(ptsNs = 1_000_000_000L, baseIntervalNs = base24, meanLumaDiff = 0.08f)
        assertFalse(first.isDuplicate)
        assertEquals(0, first.heldDuplicateCount)

        val dup1 = tracker.onFrame(ptsNs = 1_000_000_000L + base24, baseIntervalNs = base24, meanLumaDiff = 0.001f)
        assertTrue(dup1.isDuplicate)
        assertEquals(1, dup1.heldDuplicateCount)
        assertEquals(base24 * 2, dup1.effectiveIntervalNs)

        val unique = tracker.onFrame(ptsNs = 1_000_000_000L + base24 * 2, baseIntervalNs = base24, meanLumaDiff = 0.09f)
        assertFalse(unique.isDuplicate)
        assertEquals(0, unique.heldDuplicateCount)
        assertEquals(base24 * 2, unique.effectiveIntervalNs)
    }

    @Test
    fun audioDelayMathAndVoiceClarityPresetRoundTrip() {
        assertEquals(0, com.example.engine.AudioDelayMath.delayBytes(0L, 48_000, 4))
        assertEquals(48_000 * 4 / 2, com.example.engine.AudioDelayMath.delayBytes(500L, 48_000, 4))
        assertEquals(-48_000 * 4 / 2, com.example.engine.AudioDelayMath.delayBytes(-500L, 48_000, 4))
        assertEquals(500L, com.example.engine.AudioDelayMath.clampDelayMs(999L))
        assertEquals(-500L, com.example.engine.AudioDelayMath.clampDelayMs(-999L))

        val clarity = com.example.data.AudioEnhancementConfig
            .fromPreset(com.example.data.AudioPreset.VOICE_CLARITY)
            .withAudioDelay(175L)
        assertEquals(com.example.data.AudioPreset.VOICE_CLARITY, clarity.preset)
        assertEquals(175L, clarity.audioDelayMs)
        val decoded = com.example.data.AudioEnhancementConfig.decode(clarity.encode())
        assertEquals(clarity, decoded)

        // Legacy 5-field encoding decodes cleanly with audioDelayMs = 0.
        val legacy = com.example.data.AudioEnhancementConfig.decode("1|CINEMA|300,180,0,160,260|320|200")
        assertEquals(0L, legacy?.audioDelayMs)
        assertEquals(com.example.data.AudioPreset.CINEMA, legacy?.preset)

        assertTrue(com.example.engine.ClipExporter.isManifestStream("https://example.com/master.m3u8"))
        assertTrue(com.example.engine.ClipExporter.isManifestStream("https://example.com/stream.mpd"))
        assertFalse(com.example.engine.ClipExporter.isManifestStream("https://example.com/movie.mp4"))
    }

    @Test
    fun clampsAndRoundTripsSubtitleStyle() {
        val wild = SubtitleStyleConfig(
            delayMs = 99_000L,
            fontSizeSp = 90f,
            textColorArgb = 0x1_FFFFFFFFL,
            backgroundAlpha = 3f,
            edgeOutline = true,
            bottomPaddingDp = 400
        ).clamped()

        assertEquals(SubtitleStyleConfig.MAX_DELAY_MS, wild.delayMs)
        assertEquals(SubtitleStyleConfig.MAX_FONT_SP, wild.fontSizeSp, 1e-4f)
        assertEquals(0.95f, wild.backgroundAlpha, 1e-4f)
        assertEquals(SubtitleStyleConfig.MAX_BOTTOM_DP, wild.bottomPaddingDp)
        assertTrue(wild.edgeOutline)
        // Only the low 32 bits are meaningful once it reaches Compose's Color().
        assertEquals(0xFFFFFFFFL, wild.textColorArgb)

        val restored = SubtitleStyleConfig.decode(wild.encode())
        assertEquals(wild, restored)
        assertNull(SubtitleStyleConfig.decode(null))
        assertNull(SubtitleStyleConfig.decode("garbage"))
        assertNull(SubtitleStyleConfig.decode("1|2|3"))
    }

    @Test
    fun keepsDiscoveryDefaults() {
        assertEquals(DiscoveryCategory.K_POP_MV, DiscoveryCategory.DEFAULT)
        assertEquals(DiscoveryCategory.DEFAULT, DiscoveryCategory.fromPersistedName(null))
        assertEquals(DiscoveryCategory.DEFAULT, DiscoveryCategory.fromPersistedName("NOT_A_CATEGORY"))
        assertEquals(DiscoveryCategory.NATURE, DiscoveryCategory.fromPersistedName("NATURE"))
        assertEquals(5, DiscoveryCategory.entries.size)
        assertEquals(
            listOf("K-Pop MV", "Anime", "Action / Trailers", "Gaming", "Nature"),
            DiscoveryCategory.entries.map { it.label }
        )
    }
    @Test
    fun paginatesDiscoveryResults() {
        val first = DiscoveryPage(videos = emptyList(), nextToken = "p1")
        val last = DiscoveryPage(videos = emptyList(), nextToken = null)

        assertFalse(DiscoveryPager.canGoPrevious(0))
        assertTrue(DiscoveryPager.canGoPrevious(1))
        assertTrue(DiscoveryPager.canGoNext(first))
        assertFalse(DiscoveryPager.canGoNext(last))
        assertFalse(DiscoveryPager.canGoNext(null))
        assertEquals("Page 1", DiscoveryPager.pageLabel(0))
        assertEquals("Page 7", DiscoveryPager.pageLabel(6))

        // The cache keeps the newest pages only, so a long session cannot grow unbounded.
        var pages = emptyList<DiscoveryPage>()
        repeat(DiscoveryPager.MAX_CACHED_PAGES + 3) { index ->
            pages = DiscoveryPager.append(pages, DiscoveryPage(nextToken = "t$index"))
        }
        assertEquals(DiscoveryPager.MAX_CACHED_PAGES, pages.size)
        assertEquals("t${DiscoveryPager.MAX_CACHED_PAGES + 2}", pages.last().nextToken)
    }

    // ------------------------------------------------------------------
    // Weighted 4-tap motion fetch (MCFI_WARP_PRESENT_FS)
    // ------------------------------------------------------------------

    @Test
    fun weightedMotionFetchShaderIsGles20SafeAndWired() {
        val present = com.example.engine.OpticalFlowShaders.MCFI_WARP_PRESENT_FS

        assertTrue(
            "Present pass must declare the uFlowTexSize uniform",
            present.contains("uniform highp vec2 uFlowTexSize;")
        )
        assertTrue(
            "Present pass must define sampleMotionWeighted",
            present.contains("vec4 sampleMotionWeighted(highp vec2 uv)")
        )
        assertTrue(
            "Present pass must fetch flow through sampleMotionWeighted(uv)",
            present.contains("vec4 flowSample = sampleMotionWeighted(uv);")
        )
        assertFalse(
            "Raw single-tap flow fetch must be gone",
            present.contains("vec4 flowSample = texture2D(uFlowTex, uv);")
        )

        // MCFI_WARP_PRESENT_FS is GLSL ES 1.00 (#version 100): texel-centre addressing must come
        // from uFlowTexSize, never from ES 3.0-only builtins that would break GLES 2.0 linking.
        assertFalse(present.contains("texelFetch"))
        assertFalse(present.contains("textureSize"))
        assertFalse(present.contains("#version 300 es"))
    }

    @Test
    fun weightedMotionFetchQualityWeightingMathIsConservative() {
        // Pure-JVM mirror of the shader's tap weighting: bilinear weight * quality factor
        // (max(conf, 0.05) * (1 - 0.75 * divergence)), normalised by max(wSum, 1e-4).
        fun quality(conf: Float, div: Float): Float =
            conf.coerceAtLeast(0.05f) * (1f - 0.75f * div.coerceIn(0f, 1f))

        fun blend(
            weights: List<Float>,
            confs: List<Float>,
            divs: List<Float>,
            mvs: List<Float>
        ): Triple<Float, Float, Float> {
            val qs = weights.indices.map { weights[it] * quality(confs[it], divs[it]) }
            val wSum = qs.sum()
            val mv = qs.indices.sumOf { (qs[it] * mvs[it]).toDouble() }.toFloat() / maxOf(wSum, 1e-4f)
            // Confidence stays conservative (never diluted above the worst tap), divergence is a max.
            val conf = minOf(confs.min(), wSum)
            val div = divs.max()
            return Triple(mv, conf, div)
        }

        // 1. A high-confidence tap next to a low-confidence neighbour must dominate the vector.
        val (mv1, conf1, _) = blend(
            weights = listOf(0.25f, 0.25f, 0.25f, 0.25f),
            confs = listOf(1.0f, 1.0f, 1.0f, 0.05f),
            divs = listOf(0f, 0f, 0f, 0f),
            mvs = listOf(0.8f, 0.8f, 0.8f, 0.0f)
        )
        assertTrue("Trustworthy taps must dominate the blended vector", mv1 > 0.6f)
        assertTrue("Confidence must stay at/below the worst tap", conf1 <= 0.05f + 1e-6f)

        // 2. High divergence on one tap must down-weight it, not just the confidence.
        val (mv2, _, div2) = blend(
            weights = listOf(0.25f, 0.25f, 0.25f, 0.25f),
            confs = listOf(1f, 1f, 1f, 1f),
            divs = listOf(0f, 0f, 0f, 1.0f),
            mvs = listOf(0.4f, 0.4f, 0.4f, 0.0f)
        )
        assertTrue("Divergent tap must be down-weighted", mv2 > 0.3f)
        assertEquals(1.0f, div2, 1e-6f)

        // 3. Hard cut (all taps conf ~0): the < 0.02 gate must survive the fetch untouched.
        val (_, conf3, _) = blend(
            weights = listOf(0.25f, 0.25f, 0.25f, 0.25f),
            confs = listOf(0.01f, 0.01f, 0.01f, 0.01f),
            divs = listOf(0f, 0f, 0f, 0f),
            mvs = listOf(0.9f, 0.9f, 0.9f, 0.9f)
        )
        assertTrue("Hard-cut confidence gate must not be diluted", conf3 < 0.02f)

        // 4. Uniform high-quality field: plain bilinear result is reproduced exactly.
        val (mv4, conf4, div4) = blend(
            weights = listOf(0.1f, 0.2f, 0.3f, 0.4f),
            confs = listOf(1f, 1f, 1f, 1f),
            divs = listOf(0f, 0f, 0f, 0f),
            mvs = listOf(0.1f, 0.2f, 0.3f, 0.4f)
        )
        assertEquals(0.3f, mv4, 1e-5f)
        assertEquals(1.0f, conf4, 1e-6f)
        assertEquals(0.0f, div4, 1e-6f)
    }

    @Test
    fun flowTextureDimensionsMatchWeightedFetchExpectations() {
        // The renderer passes these exact grid sizes as uFlowTexSize for each active flow texture:
        // fine 160x90 (BM2L), coarse 80x45 (BM1L thermal), CPU grid at runtime.
        assertEquals(160, com.example.engine.SvpGlRenderer.BM_W)
        assertEquals(90, com.example.engine.SvpGlRenderer.BM_H)
        assertEquals(80, com.example.engine.SvpGlRenderer.BM_COARSE_W)
        assertEquals(45, com.example.engine.SvpGlRenderer.BM_COARSE_H)
    }
    @Test
    fun roundTripsLocalFolderBookmarks() {
        val bookmarks = listOf(
            LocalFolderBookmark("content://com.android.externalstorage.documents/tree/primary%3AMovies", "Movies"),
            LocalFolderBookmark("content://com.android.externalstorage.documents/tree/primary%3ATV%20Shows", "TV\tShows\nPart 1 \\ Beta")
        )
        val encoded = LocalFolderBookmark.encodeList(bookmarks)
        val restored = LocalFolderBookmark.decodeList(encoded)
        assertEquals(bookmarks, restored)

        // Corrupt lines and duplicates are dropped rather than crashing the Home list.
        val messy = listOf(
            "Movies\tcontent://tree/a",
            "no-separator",
            "\t",
            "Dup\tcontent://tree/a",
            "TV\tcontent://tree/b"
        ).joinToString("\n")
        assertEquals(
            listOf(
                LocalFolderBookmark("content://tree/a", "Movies"),
                LocalFolderBookmark("content://tree/b", "TV")
            ),
            LocalFolderBookmark.decodeList(messy)
        )
        assertTrue(LocalFolderBookmark.decodeList(null).isEmpty())
        assertTrue(LocalFolderBookmark.decodeList("   ").isEmpty())
    }

    @Test
    fun filtersVideoFilesInFolderListings() {
        assertTrue(LocalMediaRules.isVideoFile("clip.mp4", null))
        assertTrue(LocalMediaRules.isVideoFile("Clip.MKV", "application/octet-stream"))
        assertTrue(LocalMediaRules.isVideoFile("episode.webm", null))
        assertTrue(LocalMediaRules.isVideoFile("movie.mov", null))
        assertTrue(LocalMediaRules.isVideoFile("old.avi", null))
        assertTrue(LocalMediaRules.isVideoFile("stream.ts", null))
        assertTrue(LocalMediaRules.isVideoFile("phone.m4v", null))
        assertTrue(LocalMediaRules.isVideoFile("recording", "video/mp4"))

        assertFalse(LocalMediaRules.isVideoFile("notes.txt", "text/plain"))
        assertFalse(LocalMediaRules.isVideoFile("poster.jpg", "image/jpeg"))
        assertFalse(LocalMediaRules.isVideoFile("subs.srt", "application/x-subrip"))
        assertFalse(LocalMediaRules.isVideoFile("noextension", null))
        assertFalse(LocalMediaRules.isVideoFile(".nomedia", null))
        assertFalse(LocalMediaRules.isVideoFile("._clip.mp4", "video/mp4"))
        assertFalse(LocalMediaRules.isVideoFile("folder.mp4", "vnd.android.document/directory"))

        assertEquals("mp4", LocalMediaRules.extensionOf("Clip.MP4"))
        assertEquals("", LocalMediaRules.extensionOf(".mp4"))
        assertEquals("", LocalMediaRules.extensionOf("clip"))
    }

    @Test
    fun sortsLocalFilesNaturally() {
        // Numeric runs compare by value, not character by character.
        assertTrue(LocalMediaRules.naturalCompare("Ep 2", "Ep 10") < 0)
        assertTrue(LocalMediaRules.naturalCompare("Ep 10", "Ep 2") > 0)
        assertEquals(0, LocalMediaRules.naturalCompare("Clip 01", "Clip 1"))
        assertTrue(LocalMediaRules.naturalCompare("alpha", "Beta") < 0)

        val files = listOf(
            LocalMediaRules.toMediaFile("uri://3", "Show.S01E10.1080p.mkv", 3L, 0L, "video/x-matroska"),
            LocalMediaRules.toMediaFile("uri://1", "Show.S01E02.1080p.mkv", 1L, 0L, "video/x-matroska"),
            LocalMediaRules.toMediaFile("uri://2", "Show.S01E03.1080p.mkv", 2L, 0L, "video/x-matroska")
        )
        val sorted = LocalMediaRules.sortFiles(files)
        assertEquals(listOf("uri://1", "uri://2", "uri://3"), sorted.map { it.uri })
        assertTrue(sorted.first().parsedTitle.contains("S01E02"))
        assertFalse(sorted.first().parsedTitle.contains("1080p"))

        // The parsed title also drives ordering, so "Part 2" lands before "Part 10".
        val parts = listOf("Part 10.mp4", "Part 2.mp4", "Part 1.mp4").mapIndexed { i, name ->
            LocalMediaRules.toMediaFile("uri://p$i", name, 0L, 0L, "video/mp4")
        }
        assertEquals(
            listOf("Part 1.mp4", "Part 2.mp4", "Part 10.mp4"),
            LocalMediaRules.sortFiles(parts).map { it.displayName }
        )

        assertEquals("", LocalMediaRules.formatSize(0L))
        assertEquals("2.0 GB", LocalMediaRules.formatSize(2L * 1024 * 1024 * 1024))
        assertTrue(LocalMediaRules.formatSize(5L * 1024 * 1024).endsWith("MB"))
    }
    @Test
    fun clampsAndRoundTripsVideoEnhanceConfig() {
        val wild = VideoEnhanceConfig(
            upscalerMode = UpscalerMode.ANIME4K_LITE,
            upscalerStrength = 4.2f,
            debandEnabled = true,
            colorLook = ColorLookPreset.NIGHT_EYE_CARE,
            hdrToneMapEnabled = false,
            ambientGlowEnabled = true,
            ambientGlowIntensity = -3f
        ).sanitized()
        assertEquals(1f, wild.upscalerStrength, 1e-4f)
        assertEquals(0f, wild.ambientGlowIntensity, 1e-4f)

        val restored = VideoEnhanceConfig.decode(wild.encode())
        assertEquals(wild, restored)
        assertNull(VideoEnhanceConfig.decode(null))
        assertNull(VideoEnhanceConfig.decode("garbage"))
        assertNull(VideoEnhanceConfig.decode("OFF|0.5|1|NONE"))
        // Unknown names fall back to the safe defaults instead of throwing.
        val tolerant = VideoEnhanceConfig.decode("NOT_A_MODE|0.9|1|NOT_A_LOOK|1|0|0.4")
        assertEquals(UpscalerMode.OFF, tolerant?.upscalerMode)
        assertEquals(ColorLookPreset.NONE, tolerant?.colorLook)
        assertTrue(tolerant?.debandEnabled == true)
        assertFalse(tolerant?.isNeutral == true)

        val neutral = VideoEnhanceConfig()
        assertTrue(neutral.isNeutral)
        assertFalse(neutral.copy(colorLook = ColorLookPreset.OLED_PUNCH).isNeutral)
        assertFalse(neutral.copy(ambientGlowEnabled = true).isNeutral)
    }

    @Test
    fun buildsPresentShaderVariantsAndDefines() {
        val base = PresentShaderKey.BASE
        assertTrue(base.isBase)
        assertEquals("#define ENABLE_CAS 0", base.defines.lineSequence().first())

        val cas = PresentShaderKey.forConfig(
            VideoEnhanceConfig(upscalerMode = UpscalerMode.CAS_SHARP, upscalerStrength = 0.7f),
            hdrSource = false
        )
        assertTrue(cas.useCas)
        assertFalse(cas.useAnime4k)
        assertFalse(cas.useHdrToneMap)
        assertTrue(cas.defines.contains("#define ENABLE_CAS 1"))
        assertTrue(cas.defines.contains("#define ENABLE_ANIME4K 0"))
        assertTrue(cas.defines.contains("#define COLOR_LOOK_PRESET 0"))

        val anime = PresentShaderKey.forConfig(
            VideoEnhanceConfig(
                upscalerMode = UpscalerMode.ANIME4K_LITE,
                debandEnabled = true,
                colorLook = ColorLookPreset.OLED_PUNCH,
                hdrToneMapEnabled = true
            ),
            hdrSource = true
        )
        assertTrue(anime.useAnime4k)
        assertTrue(anime.useDeband)
        assertTrue(anime.useHdrToneMap)
        assertEquals(ColorLookPreset.OLED_PUNCH, anime.colorLook)
        assertTrue(anime.defines.contains("#define ENABLE_DEBAND 1"))
        assertTrue(anime.defines.contains("#define ENABLE_HDR_TONEMAP 1"))
        assertTrue(anime.defines.contains("#define COLOR_LOOK_PRESET ${ColorLookPreset.OLED_PUNCH.ordinal}"))

        // HDR tone-map only activates for an actual HDR source, and the user switch can veto it.
        assertFalse(
            PresentShaderKey.forConfig(VideoEnhanceConfig(hdrToneMapEnabled = true), hdrSource = false)
                .useHdrToneMap
        )
        assertFalse(
            PresentShaderKey.forConfig(VideoEnhanceConfig(hdrToneMapEnabled = false), hdrSource = true)
                .useHdrToneMap
        )
        // Upscaler modes are mutually exclusive in the key.
        assertFalse(cas.useAnime4k && anime.useCas)

        // Every combination gets its own cache id, and the source is the defines + base shader.
        val keys = listOf(base, cas, anime, anime.copy(colorLook = ColorLookPreset.WARM_35MM))
        assertEquals(keys.size, keys.map { it.variantId }.distinct().size)
        val source = PresentShaderSource.fragmentSource(cas)
        assertTrue(source.startsWith(cas.defines))
        assertTrue(source.contains("applyEnhanceStage"))
        assertTrue(source.contains("ENABLE_CAS"))
    }

    @Test
    fun shedsPostFxUnderThermalPressure() {
        val full = VideoEnhanceConfig(
            upscalerMode = UpscalerMode.ANIME4K_LITE,
            upscalerStrength = 0.8f,
            debandEnabled = true,
            colorLook = ColorLookPreset.WARM_35MM,
            hdrToneMapEnabled = true,
            ambientGlowEnabled = true,
            ambientGlowIntensity = 0.7f
        )

        // No thermal pressure: everything the user picked runs.
        assertEquals(full, ThermalPostFx.shed(full, ThermalThrottleTier.NONE))

        // MODERATE: sheds Anime4K-lite, deband and ambilight first, keeps the cheap CAS path.
        val moderate = ThermalPostFx.shed(full, ThermalThrottleTier.MODERATE)
        assertEquals(UpscalerMode.OFF, moderate.upscalerMode)
        assertFalse(moderate.debandEnabled)
        assertFalse(moderate.ambientGlowEnabled)
        assertEquals(ColorLookPreset.WARM_35MM, moderate.colorLook)
        assertTrue(moderate.hdrToneMapEnabled)

        val cas = full.copy(upscalerMode = UpscalerMode.CAS_SHARP)
        assertEquals(UpscalerMode.CAS_SHARP, ThermalPostFx.shed(cas, ThermalThrottleTier.MODERATE).upscalerMode)

        // SEVERE: no enhance upscaler at all, other cheap grades still survive.
        val severe = ThermalPostFx.shed(cas, ThermalThrottleTier.SEVERE)
        assertEquals(UpscalerMode.OFF, severe.upscalerMode)
        assertFalse(severe.debandEnabled)
        assertFalse(severe.ambientGlowEnabled)
        assertEquals(ColorLookPreset.WARM_35MM, severe.colorLook)

        assertTrue(ThermalThrottleTier.NONE.allowsPostEffects)
        assertFalse(ThermalThrottleTier.MODERATE.allowsPostEffects)
    }

    @Test
    fun rendersAmbilightOnlyForLetterboxedFitVideo() {
        assertTrue(AmbientGlow.shouldRender(true, VideoScaleMode.FIT, 16f / 9f, 20f / 9f))
        assertTrue(AmbientGlow.shouldRender(true, VideoScaleMode.FIT, 4f / 3f, 16f / 9f))
        assertFalse(AmbientGlow.shouldRender(false, VideoScaleMode.FIT, 16f / 9f, 20f / 9f))
        // Filling the screen (stretch/crop) or an aspect that already matches costs nothing.
        assertFalse(AmbientGlow.shouldRender(true, VideoScaleMode.STRETCH, 16f / 9f, 20f / 9f))
        assertFalse(AmbientGlow.shouldRender(true, VideoScaleMode.FIT, 16f / 9f, 16f / 9f + 0.01f))
        assertFalse(AmbientGlow.shouldRender(true, VideoScaleMode.FIT, 0f, 1.7f))
        assertEquals(16, AmbientGlow.DOWNSAMPLE_W)
        assertEquals(9, AmbientGlow.DOWNSAMPLE_H)
        assertEquals(0.15f, AmbientGlow.EMA_CURRENT_WEIGHT, 1e-6f)
    }
    @Test
    fun detectsChapterSkipIntroAndConfigurableFallback() {
        val chapters = listOf(
            MediaChapter(0L, 85_000L, "Intro"),
            MediaChapter(85_000L, 120_000L, "Part A"),
            MediaChapter(120_000L, 135_000L, "Credits")
        )
        assertEquals(SkipSegmentKind.INTRO, ChapterSkip.classifyTitle("Opening 1"))
        assertEquals(SkipSegmentKind.INTRO, ChapterSkip.classifyTitle("OP"))
        assertEquals(SkipSegmentKind.RECAP, ChapterSkip.classifyTitle("Recap"))
        assertEquals(SkipSegmentKind.OUTRO, ChapterSkip.classifyTitle("ED"))
        assertEquals(SkipSegmentKind.CREDITS, ChapterSkip.classifyTitle("Ending Credits"))
        assertNull(ChapterSkip.classifyTitle("Operation Smile"))

        val introSkip = ChapterSkip.detectChapterSkip(chapters, 10_000L)
        assertEquals("Skip Intro", introSkip?.label)
        assertEquals(85_000L, introSkip?.targetMs)
        assertNull(ChapterSkip.detectChapterSkip(chapters, 100_000L))

        val creditsSkip = ChapterSkip.detectChapterSkip(chapters, 125_000L)
        assertEquals("Skip Credits", creditsSkip?.label)
        assertEquals(135_000L, creditsSkip?.targetMs)

        assertTrue(ChapterSkip.shouldOfferFallback(emptyList(), 60_000L))
        assertEquals(85_000L, ChapterSkip.fallbackTargetMs(85, 5_000L, 120_000L, emptyList()))
        assertEquals(30_000L, ChapterSkip.fallbackTargetMs(30, 5_000L, 120_000L, emptyList()))
        assertNull(ChapterSkip.fallbackTargetMs(85, 90_000L, 120_000L, emptyList()))
        assertNull(ChapterSkip.fallbackTargetMs(85, 5_000L, 120_000L, chapters))
    }

    @Test
    fun detectsYouTubePlaylistUrlsAndWatchWithList() {
        assertEquals(
            "PL123abc",
            YouTubePlaylistUrls.extractPlaylistId("https://www.youtube.com/playlist?list=PL123abc")
        )
        assertEquals(
            "PL123abc",
            YouTubePlaylistUrls.extractPlaylistId("https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=PL123abc&index=2")
        )
        assertTrue(YouTubePlaylistUrls.isPlaylistOnlyUrl("https://www.youtube.com/playlist?list=PL123abc"))
        assertFalse(
            YouTubePlaylistUrls.isPlaylistOnlyUrl(
                "https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=PL123abc"
            )
        )
        assertNull(YouTubePlaylistUrls.extractPlaylistId("https://vimeo.com/123456"))
        assertNull(YouTubePlaylistUrls.extractPlaylistId("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertEquals(
            "https://www.youtube.com/playlist?list=PL123abc",
            YouTubePlaylistUrls.canonicalPlaylistUrl("PL123abc")
        )
    }

    @Test
    fun clipExporterScheduleAndPresetMath() {
        val fullRange = ClipExportMath.validateRange(5_000L, 95_000L, 120_000L)
        assertTrue(fullRange.valid)
        assertFalse(fullRange.capped)
        assertEquals(5_000L, fullRange.startMs)
        assertEquals(95_000L, fullRange.endMs)
        assertEquals(90_000L, fullRange.durationMs)

        assertFalse(ClipExportMath.validateRange(1_000L, 1_200L).valid)
        assertFalse(ClipExportMath.validateRange(5_000L, 4_000L).valid)

        assertEquals(120, ClipExportMath.clampOutputFps(120))
        assertEquals(60, ClipExportMath.clampOutputFps(30))
        assertEquals(60, ClipExportMath.outputFrameCount(1_000L, 60))
        assertEquals(120, ClipExportMath.outputFrameCount(1_000L, 120))

        val schedule = ClipExportMath.frameSchedule(1_000L, 24f, 60)
        assertEquals(60, schedule.size)
        assertEquals(0L, schedule.first().presentationTimeUs)
        assertTrue(schedule.zipWithNext().all { (a, b) -> b.presentationTimeUs > a.presentationTimeUs })
        assertTrue(schedule.all { it.alpha in 0f..1f && it.sourceFrameIndex >= 0 })

        assertTrue(ClipExportMath.videoBitrate(1920, 1080, 120) > ClipExportMath.videoBitrate(1280, 720, 60))
        val preset = ClipExportMath.preset(1921, 1081, 120)
        assertEquals(1920, preset.width)
        assertEquals(1080, preset.height)
        assertEquals(120, preset.outputFps)
        assertEquals(50, ClipExportMath.progressPercent(5_000L, 10_000L))
    }

    @Test
    fun manualUpdateCheckAddsNoCacheHeader() {
        val manual = AppUpdateChecker.releaseRequestHeaders("1.8.0", forceRefresh = true)
        assertEquals("no-cache", manual["Cache-Control"])
        assertEquals("FlowSync/1.8.0", manual["User-Agent"])
        assertEquals("application/vnd.github+json", manual["Accept"])

        val automatic = AppUpdateChecker.releaseRequestHeaders("1.8.0", forceRefresh = false)
        assertNull(automatic["Cache-Control"])
        assertEquals("FlowSync/1.8.0", automatic["User-Agent"])
    }

    @Test
    fun reResolvesExpiredYouTubeStreamsOnlyOnce() {
        // A YouTube HTTP 403 with budget left triggers one automatic fresh-URL resolve.
        assertTrue(YouTubeStreamRecovery.shouldReResolve(StreamSourceType.YOUTUBE, true, false, 0))
        assertTrue(YouTubeStreamRecovery.shouldReResolve(StreamSourceType.YOUTUBE, false, true, 0))
        // Second failure in the same playback does not loop; the viewer sees the error + refresh.
        assertFalse(YouTubeStreamRecovery.shouldReResolve(StreamSourceType.YOUTUBE, true, false, 1))
        // Other sources and other error classes are handled by their own recovery paths.
        assertFalse(YouTubeStreamRecovery.shouldReResolve(StreamSourceType.HLS, true, false, 0))
        assertFalse(YouTubeStreamRecovery.shouldReResolve(StreamSourceType.LOCAL_FILE, true, false, 0))
        assertFalse(YouTubeStreamRecovery.shouldReResolve(null, true, false, 0))
        assertFalse(YouTubeStreamRecovery.shouldReResolve(StreamSourceType.YOUTUBE, false, false, 0))
    }

    @Test
    fun parses10BitHevcAv1Vp9AndDolbyVisionColorMetadata() {
        val hevcHdr = com.example.data.VideoColorMetadata.fromCodecAndColor(
            codecMime = "video/hevc",
            codecs = "hev1.2.4.L120.B0",
            colorTransfer = com.example.data.VideoColorTransfer.PQ_HDR10,
            colorSpace = com.example.data.VideoColorSpace.BT2020
        )!!
        assertTrue(hevcHdr.is10Bit)
        assertTrue(hevcHdr.isHdr)
        assertEquals("HEVC 10-bit · HDR10", hevcHdr.badgeLabel)

        val av1Hlg = com.example.data.VideoColorMetadata.fromCodecAndColor(
            codecMime = "video/av01",
            codecs = "av01.0.08M.10",
            colorTransfer = com.example.data.VideoColorTransfer.HLG,
            colorSpace = com.example.data.VideoColorSpace.BT2020
        )!!
        assertTrue(av1Hlg.is10Bit)
        assertTrue(av1Hlg.isHdr)
        assertEquals("AV1 10-bit · HLG", av1Hlg.badgeLabel)

        val vp9Sdr10 = com.example.data.VideoColorMetadata.fromCodecAndColor(
            codecMime = "video/x-vnd.on2.vp9",
            codecs = "vp09.02.10.10",
            colorTransfer = com.example.data.VideoColorTransfer.SDR,
            colorSpace = com.example.data.VideoColorSpace.BT709
        )!!
        assertTrue(vp9Sdr10.is10Bit)
        assertFalse(vp9Sdr10.isHdr)
        assertEquals("10-bit SDR", vp9Sdr10.badgeLabel)

        val dv = com.example.data.VideoColorMetadata.fromCodecAndColor(
            codecMime = "video/dolby-vision",
            codecs = "dvhe.08.06",
            colorTransfer = com.example.data.VideoColorTransfer.PQ_HDR10,
            colorSpace = com.example.data.VideoColorSpace.BT2020
        )!!
        assertTrue(dv.isDolbyVision)
        assertTrue(dv.is10Bit)
        assertTrue(dv.isHdr)
        assertEquals("Dolby Vision 10-bit · Dolby Vision", dv.badgeLabel)

        val plain8Bit = com.example.data.VideoColorMetadata.fromCodecAndColor(
            codecMime = "video/avc",
            codecs = "avc1.640028"
        )!!
        assertFalse(plain8Bit.is10Bit)
        assertFalse(plain8Bit.isHdr)
        assertNull(plain8Bit.badgeLabel)
    }

    @Test
    fun videoEnhanceConfigBackwardsCompatibleWithHdrOutputMode() {
        val legacy7Field = "CAS_SHARP|0.6|1|OLED_PUNCH|1|0|0.65"
        val decodedLegacy = VideoEnhanceConfig.decode(legacy7Field)!!
        assertEquals(com.example.data.HdrOutputMode.AUTO_TONEMAP_SDR, decodedLegacy.hdrOutputMode)

        val passthrough = decodedLegacy.copy(hdrOutputMode = com.example.data.HdrOutputMode.HDR_PASSTHROUGH)
        val roundTrip = VideoEnhanceConfig.decode(passthrough.encode())!!
        assertEquals(com.example.data.HdrOutputMode.HDR_PASSTHROUGH, roundTrip.hdrOutputMode)
    }

    @Test
    fun hdrColorMathPreservesWhitePointAndMonotonicity() {
        val (wr, wg, wb) = com.example.engine.HdrColorMath.bt2020ToBt709(1f, 1f, 1f)
        assertEquals(1f, wr, 0.002f)
        assertEquals(1f, wg, 0.002f)
        assertEquals(1f, wb, 0.002f)

        val low = com.example.engine.HdrColorMath.pqToLinearSdr(0.2f)
        val mid = com.example.engine.HdrColorMath.pqToLinearSdr(0.5f)
        val high = com.example.engine.HdrColorMath.pqToLinearSdr(0.8f)
        assertTrue(low < mid && mid < high)
        assertEquals(0f, com.example.engine.HdrColorMath.pqToLinearSdr(0f), 1e-6f)

        val hlgLow = com.example.engine.HdrColorMath.hlgToLinear(0.25f)
        val hlgHigh = com.example.engine.HdrColorMath.hlgToLinear(0.75f)
        assertTrue(hlgLow < hlgHigh)

        val mappedMid = com.example.engine.HdrColorMath.acesToneMap(1f)
        val mappedBright = com.example.engine.HdrColorMath.acesToneMap(10f)
        assertTrue(mappedMid in 0.5f..0.9f)
        assertTrue(mappedBright in mappedMid..1f)

        assertEquals(0f, com.example.engine.HdrColorMath.linearToSrgb(0f), 1e-6f)
        assertEquals(1f, com.example.engine.HdrColorMath.linearToSrgb(1f), 1e-4f)
    }

    @Test
    fun hdrShaderUniformsPresentAndGles20Safe() {
        val fs = com.example.engine.OpticalFlowShaders.MCFI_WARP_PRESENT_FS
        assertTrue(fs.contains("uniform int uColorTransfer;"))
        assertTrue(fs.contains("uniform int uColorSpace;"))
        assertTrue(fs.contains("uniform float uHdrPassthrough;"))
        assertTrue(fs.contains("pqToLinearSdr"))
        assertTrue(fs.contains("bt2020ToBt709"))
        assertFalse(fs.contains("texelFetch"))
        assertFalse(fs.contains("textureSize"))

        assertEquals(
            "Decoders: HEVC-10 · VP9-P2  |  Panel: HDR10",
            com.example.engine.CodecCapabilitySummary(
                hevc10BitHardware = true,
                vp9Profile2Hardware = true,
                panelHdr10 = true
            ).compactSummary()
        )
    }
}
