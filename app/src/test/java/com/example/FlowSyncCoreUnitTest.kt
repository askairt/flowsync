package com.example

import androidx.media3.common.MimeTypes
import com.example.data.BenchmarkGridResult
import com.example.data.ComputeBackend
import com.example.data.GpuCapabilities
import com.example.data.MotionVectorGrid
import com.example.data.PictureTuningConfig
import com.example.data.StreamSourceType
import com.example.data.SvpConfig
import com.example.data.SvpProfile
import com.example.data.TargetFpsMode
import com.example.data.VideoProgressEntry
import com.example.data.VideoScaleMode
import com.example.engine.CpuMotionEstimator
import com.example.engine.FlowSyncBenchmark
import com.example.engine.SvpGlRenderer
import com.example.stream.NewPipeYouTubeExtractor
import com.example.stream.OnlineSubtitleService
import com.example.stream.SubtitleTimeShifter
import com.example.stream.YouTubeStreamResolver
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
}
