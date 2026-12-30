package com.example.stream

import android.net.Uri
import android.util.Log
import androidx.media3.common.MimeTypes
import com.example.data.CuratedTestStream
import com.example.data.OnlineSubtitleResult
import com.example.data.QualityOption
import com.example.data.ResolvedMedia
import com.example.data.StreamSourceType
import com.example.data.YouTubeAudioTrackOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.TimeUnit

sealed interface StreamResolutionResult {
    data class Success(val media: ResolvedMedia) : StreamResolutionResult
    data class Failure(
        val message: String,
        val isYouTube: Boolean = false,
        val requiresYouTubeSignIn: Boolean = false,
        val failedVideoId: String? = null
    ) : StreamResolutionResult
}

class YouTubeStreamResolver(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()
) {
    private val newPipeExtractor = NewPipeYouTubeExtractor(httpClient)

    companion object {
        private const val TAG = "YouTubeResolver"
        private val URL_EXTRACT_REGEX = Regex("""https?://[^\s"'<>]+""")
        private val YOUTUBE_PATTERNS = listOf(
            Regex("""(?:youtu\.be/)([a-zA-Z0-9_-]{11})"""),
            Regex("""(?:youtube\.com/watch\?.*?[&?]v=|youtube\.com/watch\?v=)([a-zA-Z0-9_-]{11})"""),
            Regex("""(?:youtube\.com/(?:shorts|embed|live|v)/)([a-zA-Z0-9_-]{11})""")
        )
        private val VISITOR_DATA_REGEX = Regex(""""visitorData"\s*:\s*"([^"]+)"""")

        private val STRIP_GOOGLEVIDEO_PARAMS = setOf(
            "range", "rn", "rbuf", "ump", "srfvp", "alr", "pbj", "buf"
        )

        private val LEGACY_SAMPLE_URL_MIGRATIONS = mapOf(
            "tearsofsteel.mp4" to "https://demo.unified-streaming.com/k8s/features/stable/video/tears-of-steel/tears-of-steel.ism/.m3u8",
            "bigbuckbunny.mp4" to "https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8",
            "sintel.mp4" to "https://storage.googleapis.com/shaka-demo-assets/sintel/dash.mpd"
        )

        val CURATED_TEST_STREAMS = listOf(
            CuratedTestStream(
                id = "tears_of_steel",
                title = "Tears of Steel (Open Sci-Fi)",
                subtitle = "24 fps cinematic action & VFX — ideal for 60/120 FPS motion test",
                url = "https://demo.unified-streaming.com/k8s/features/stable/video/tears-of-steel/tears-of-steel.ism/.m3u8",
                sourceFpsBadge = "24 FPS",
                resolutionBadge = "750p HLS",
                sourceType = StreamSourceType.HLS
            ),
            CuratedTestStream(
                id = "big_buck_bunny",
                title = "Big Buck Bunny (Blender)",
                subtitle = "Crisp 3D animation panning shots — test Anime/Adaptive masking",
                url = "https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8",
                sourceFpsBadge = "30 FPS",
                resolutionBadge = "1080p HLS",
                sourceType = StreamSourceType.HLS
            ),
            CuratedTestStream(
                id = "sintel_open",
                title = "Sintel (Open Movie)",
                subtitle = "24 fps sword choreography & multi-language subtitles for optical flow stress",
                url = "https://storage.googleapis.com/shaka-demo-assets/sintel/dash.mpd",
                sourceFpsBadge = "24 FPS",
                resolutionBadge = "1080p DASH",
                sourceType = StreamSourceType.DASH
            ),
            CuratedTestStream(
                id = "hls_bipbop",
                title = "Adaptive HLS Showcase",
                subtitle = "Multi-bitrate HLS .m3u8 stream for live network playback test",
                url = "https://devstreaming-cdn.apple.com/videos/streaming/examples/img_bipbop_adv_example_fmp4/master.m3u8",
                sourceFpsBadge = "30 FPS",
                resolutionBadge = "HLS",
                sourceType = StreamSourceType.HLS
            ),
            CuratedTestStream(
                id = "yt_newjeans_omg",
                title = "NewJeans 'OMG' Official MV (Perf. ver.1)",
                subtitle = "HYBE LABELS • Fast dance choreography motion interpolation test",
                url = "https://youtu.be/sVTy_wmn5SU?si=nAahWJ3_MIh7Ayex",
                sourceFpsBadge = "YouTube",
                resolutionBadge = "Perf MV",
                sourceType = StreamSourceType.YOUTUBE,
                thumbnailUrl = "https://i.ytimg.com/vi/sVTy_wmn5SU/hqdefault.jpg"
            ),
            CuratedTestStream(
                id = "yt_illit_its_me",
                title = "ILLIT 'It’s Me' Official MV (Perf. ver.)",
                subtitle = "HYBE LABELS • Smooth camera sweeps & rhythmic choreography test",
                url = "https://youtu.be/lOpdrEgmYzY?si=mwSzNpwkyiMLCNgS",
                sourceFpsBadge = "YouTube",
                resolutionBadge = "Perf MV",
                sourceType = StreamSourceType.YOUTUBE,
                thumbnailUrl = "https://i.ytimg.com/vi/lOpdrEgmYzY/hqdefault.jpg"
            ),
            CuratedTestStream(
                id = "yt_babymonster_sheesh",
                title = "BABYMONSTER - ‘SHEESH’ PERFORMANCE",
                subtitle = "BABYMONSTER • Rapid cuts & stage lighting optical flow test",
                url = "https://youtu.be/kOanBE5Wg24?si=AOdXIhXsTyJYCbT9",
                sourceFpsBadge = "YouTube",
                resolutionBadge = "Perf Video",
                sourceType = StreamSourceType.YOUTUBE,
                thumbnailUrl = "https://i.ytimg.com/vi/kOanBE5Wg24/hqdefault.jpg"
            )
        )

        /**
         * Google retired public anonymous reads on `gtv-videos-bucket` sample MP4 files (HTTP 403).
         * Rewrites those legacy URLs—including previously saved Recent Streams—to verified public mirrors.
         */
        fun migrateLegacySampleUrl(rawUrl: String): String {
            val lower = rawUrl.trim().lowercase()
            if (!lower.contains("gtv-videos-bucket/sample/")) return rawUrl
            val fileKey = lower.substringAfter("gtv-videos-bucket/sample/").substringBefore("?")
            return LEGACY_SAMPLE_URL_MIGRATIONS[fileKey] ?: rawUrl
        }

        fun extractUrlFromText(rawInput: String): String {
            val trimmed = rawInput.trim()
            if (trimmed.startsWith("content://") || trimmed.startsWith("file://") || trimmed.startsWith("rtsp://")) {
                return trimmed
            }
            return URL_EXTRACT_REGEX.find(trimmed)?.value?.trimEnd('.', ',', ')', ']') ?: trimmed
        }

        fun extractYouTubeVideoId(input: String): String? {
            val url = extractUrlFromText(input)
            for (pattern in YOUTUBE_PATTERNS) {
                val match = pattern.find(url)
                if (match != null) return match.groupValues[1]
            }
            return null
        }

        fun detectStreamType(url: String): StreamSourceType {
            val lower = url.lowercase()
            return when {
                extractYouTubeVideoId(url) != null -> StreamSourceType.YOUTUBE
                lower.startsWith("content://") || lower.startsWith("file://") -> StreamSourceType.LOCAL_FILE
                lower.startsWith("rtsp://") -> StreamSourceType.RTSP
                lower.contains(".m3u8") || lower.contains("format=m3u8") || lower.contains("hls_variant") -> StreamSourceType.HLS
                lower.contains(".mpd") || lower.contains("manifest(format=mpd") -> StreamSourceType.DASH
                else -> StreamSourceType.DIRECT_URL
            }
        }

        /**
         * Strips session-chunking query parameters from intercepted `googlevideo.com/videoplayback`
         * URLs so ExoPlayer can issue clean HTTP Range requests from byte 0.
         */
        fun cleanGoogleVideoUrl(rawUrl: String): String {
            return runCatching {
                val uri = Uri.parse(rawUrl)
                val builder = uri.buildUpon().clearQuery()
                for (name in uri.queryParameterNames) {
                    if (name.lowercase() in STRIP_GOOGLEVIDEO_PARAMS) continue
                    for (value in uri.getQueryParameters(name)) {
                        builder.appendQueryParameter(name, value)
                    }
                }
                builder.build().toString()
            }.getOrDefault(rawUrl)
        }

        fun scoreInnerTubeAudioFormat(
            displayName: String?,
            trackId: String?,
            isDefault: Boolean,
            isAutoDubbed: Boolean,
            isMp4Audio: Boolean,
            bitrate: Int
        ): Long {
            val lowerName = displayName.orEmpty().lowercase(Locale.US)
            val lowerId = trackId.orEmpty().lowercase(Locale.US)
            val isDescriptive = lowerName.contains("descriptive") || lowerId.endsWith(".10")
            val isDubbed = isAutoDubbed || lowerName.contains("dubbed")
            val isOriginal = lowerName.contains("original") || lowerId.endsWith(".4") ||
                (displayName.isNullOrBlank() && trackId.isNullOrBlank() && !isDubbed && !isDescriptive)

            val trackTier = when {
                isOriginal -> 400_000_000L
                !isDubbed && !isDescriptive && isDefault -> 300_000_000L
                !isDubbed && !isDescriptive -> 250_000_000L
                isDubbed && !isDescriptive -> 100_000_000L
                else -> 0L
            }
            val codecBonus = if (isMp4Audio) 1_000_000L else 0L
            return trackTier + codecBonus + bitrate.coerceAtLeast(0).toLong()
        }
    }

    private data class InnerTubeClient(
        val clientName: String,
        val clientVersion: String,
        val headerClientId: String,
        val userAgent: String,
        val osName: String? = null,
        val osVersion: String? = null,
        val androidSdkVersion: Int? = null,
        val deviceMake: String? = null,
        val deviceModel: String? = null,
        val clientScreen: String? = null,
        val deviceType: String? = null,
        val preferHls: Boolean = false
    )

    /**
     * Anonymous InnerTube clients, most playable first. VISIONOS is the client NewPipeExtractor
     * 0.27.x relies on; the older app clients remain as fallbacks.
     */
    private val clientProfiles = listOf(
        InnerTubeClient(
            clientName = "VISIONOS",
            clientVersion = "1.04",
            headerClientId = "101",
            userAgent = "com.google.visionos.youtube/1.04(RealityDevice17,1; U; CPU visionOS 26_6_0 like Mac OS X; US)",
            osName = "visionOS",
            osVersion = "26.6.0.23O770",
            deviceMake = "Apple",
            deviceModel = "RealityDevice17,1",
            clientScreen = "WATCH",
            deviceType = "MOBILE"
        ),
        InnerTubeClient(
            clientName = "ANDROID_VR",
            clientVersion = "1.65.10",
            headerClientId = "28",
            userAgent = "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
            osName = "Android",
            osVersion = "12L",
            androidSdkVersion = 32,
            deviceMake = "Oculus",
            deviceModel = "Quest 3"
        ),
        InnerTubeClient(
            clientName = "IOS",
            clientVersion = "20.11.6",
            headerClientId = "5",
            userAgent = "com.google.ios.youtube/20.11.6 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
            osName = "iPhone",
            osVersion = "18.3.2.22D82",
            deviceMake = "Apple",
            deviceModel = "iPhone16,2",
            preferHls = true
        ),
        InnerTubeClient(
            clientName = "ANDROID",
            clientVersion = "20.10.38",
            headerClientId = "3",
            userAgent = "com.google.android.youtube/20.10.38 (Linux; U; Android 14) gzip",
            osName = "Android",
            osVersion = "14",
            androidSdkVersion = 34,
            deviceMake = "Google",
            deviceModel = "Pixel 8 Pro"
        )
    )

    suspend fun resolve(
        rawInput: String,
        customTitle: String? = null,
        customHeaders: Map<String, String> = emptyMap()
    ): StreamResolutionResult =
        withContext(Dispatchers.IO) {
            val cleanUrl = migrateLegacySampleUrl(extractUrlFromText(rawInput))
            if (cleanUrl.isBlank()) {
                return@withContext StreamResolutionResult.Failure("Please enter a valid video URL or YouTube link.")
            }

            val ytVideoId = extractYouTubeVideoId(cleanUrl)
            if (ytVideoId != null) {
                return@withContext resolveYouTubeVideo(ytVideoId, cleanUrl)
            }

            val sourceType = detectStreamType(cleanUrl)
            val mimeType = when (sourceType) {
                StreamSourceType.HLS -> MimeTypes.APPLICATION_M3U8
                StreamSourceType.DASH -> MimeTypes.APPLICATION_MPD
                else -> null
            }
            val fallbackTitle = ExternalIntentParser.sanitizeTitle(customTitle)
                ?: ExternalIntentParser.deriveTitleFromUrl(cleanUrl)

            StreamResolutionResult.Success(
                ResolvedMedia(
                    title = fallbackTitle,
                    author = sourceType.badge,
                    videoUrl = cleanUrl,
                    audioUrl = null,
                    originalUrl = cleanUrl,
                    sourceType = sourceType,
                    thumbnailUrl = null,
                    qualityLabel = sourceType.badge,
                    availableQualities = listOf(
                        QualityOption(
                            label = sourceType.badge,
                            videoUrl = cleanUrl,
                            mimeType = mimeType,
                            headers = customHeaders
                        )
                    ),
                    headers = customHeaders,
                    mimeType = mimeType,
                    reportedFps = 24f
                )
            )
        }

    private fun resolveYouTubeVideo(videoId: String, originalUrl: String): StreamResolutionResult {
        var lastError = "YouTube rejected direct stream playback (HTTP 403)."
        var requiresSignIn = false

        // Phase 1 (Primary): NewPipeExtractor v0.27.1 with exact c=-matched client User-Agents
        newPipeExtractor.extract(videoId, originalUrl).fold(
            onSuccess = { candidate ->
                val verified = verifyPlayableMedia(candidate)
                if (verified != null) {
                    return StreamResolutionResult.Success(verified)
                }
                lastError = "Extracted streams returned HTTP 403 on CDN probe."
            },
            onFailure = { err ->
                Log.d(TAG, "phase1 NewPipe failed: ${err.javaClass.simpleName}: ${err.message}")
                if (NewPipeYouTubeExtractor.isBotCheckOrSignInError(err)) {
                    requiresSignIn = true
                    lastError = "YouTube requires sign-in or human verification on this network."
                } else {
                    lastError = err.localizedMessage ?: err.javaClass.simpleName
                }
            }
        )

        val visitorData = fetchVisitorData(videoId)

        val signedInSession = YouTubeCookieStore.hasSignedInSession()
        Log.d(TAG, "resolve $videoId: signedIn=$signedInSession phase1=$lastError")

        // Phase 2: Direct InnerTube clients (VISIONOS, ANDROID_VR, IOS, ANDROID) with live probe
        for (client in clientProfiles) {
            try {
                NewPipeYouTubeExtractor.registerClientUserAgent(client.clientName, client.userAgent)
                val payload = buildInnerTubeBody(videoId, client, visitorData)
                val reqBuilder = Request.Builder()
                    .url("https://www.youtube.com/youtubei/v1/player?prettyPrint=false")
                    .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .header("User-Agent", client.userAgent)
                    .header("Content-Type", "application/json")
                    .header("X-YouTube-Client-Name", client.headerClientId)
                    .header("X-YouTube-Client-Version", client.clientVersion)
                    .header("X-Goog-Api-Format-Version", "2")
                    .header("Accept-Language", "en-US,en;q=0.9")

                if (!visitorData.isNullOrBlank()) {
                    reqBuilder.header("X-Goog-Visitor-Id", visitorData)
                }

                httpClient.newCall(reqBuilder.build()).execute().use { response ->
                    if (!response.isSuccessful) {
                        lastError = "${client.clientName} returned HTTP ${response.code}"
                        Log.d(TAG, "${client.clientName}: HTTP ${response.code}")
                        return@use
                    }
                    val bodyStr = response.body?.string().orEmpty()
                    if (bodyStr.isBlank()) return@use

                    val json = JSONObject(bodyStr)
                    val playability = json.optJSONObject("playabilityStatus")
                    val status = playability?.optString("status").orEmpty()
                    if (status != "OK") {
                        val reason = playability?.optString("reason").orEmpty()
                        Log.d(TAG, "${client.clientName}: status=$status reason=$reason")
                        if (status == "LOGIN_REQUIRED" ||
                            reason.contains("not a bot", ignoreCase = true) ||
                            reason.contains("Sign in", ignoreCase = true)
                        ) {
                            requiresSignIn = true
                            lastError = reason.ifBlank { "YouTube requires sign-in to confirm you're not a bot." }
                        } else if (reason.isNotBlank()) {
                            lastError = reason
                        }
                        return@use
                    }

                    val candidate = parseInnerTubePlayerResponse(json, videoId, originalUrl, client)
                    Log.d(TAG, "${client.clientName}: status=OK candidate=${candidate != null} qualities=${candidate?.availableQualities?.size ?: 0}")
                    if (candidate != null) {
                        val verified = verifyPlayableMedia(candidate)
                        if (verified != null) {
                            return StreamResolutionResult.Success(verified)
                        } else {
                            lastError = "${client.clientName} stream URLs rejected (HTTP 403)."
                        }
                    }
                }
            } catch (e: Exception) {
                Log.d(TAG, "${client.clientName} failed: ${e.javaClass.simpleName}: ${e.message}")
                lastError = e.localizedMessage ?: "Network error while contacting YouTube."
            }
        }

        val friendlyMessage = if (requiresSignIn && signedInSession) {
            "YouTube is blocking this network's IP (bot check), and a signed-in session no longer unlocks it because YouTube now serves signed-in web players through its SABR protocol. Switch to mobile data or another Wi-Fi and tap Refresh stream, or play the video inside the Verify / Sign in web view."
        } else if (requiresSignIn) {
            "YouTube blocked anonymous access on this network (bot check). Switch Wi-Fi/mobile data and tap Refresh stream, or tap Verify / Sign in to YouTube to play in the web view."
        } else {
            "YouTube stream blocked ($lastError). Tap Refresh stream to retry, or Verify / Sign in to YouTube to play in the web view."
        }

        return StreamResolutionResult.Failure(
            message = friendlyMessage,
            isYouTube = true,
            requiresYouTubeSignIn = true,
            failedVideoId = videoId
        )
    }

    private fun fetchVisitorData(videoId: String): String? {
        return runCatching {
            val req = Request.Builder()
                .url("https://www.youtube.com/embed/$videoId")
                .header(
                    "User-Agent",
                    "Mozilla/5.0 (Linux; Android 14; Pixel 8 Pro) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
                )
                .header("Accept-Language", "en-US,en;q=0.9")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val html = resp.body?.string().orEmpty()
                    VISITOR_DATA_REGEX.find(html)?.groupValues?.getOrNull(1)
                } else null
            }
        }.getOrNull()
    }

    private fun buildInnerTubeBody(
        videoId: String,
        client: InnerTubeClient,
        visitorData: String?
    ): String {
        val clientObj = JSONObject().apply {
            put("clientName", client.clientName)
            put("clientVersion", client.clientVersion)
            put("userAgent", client.userAgent)
            put("hl", "en")
            put("gl", "US")
            visitorData?.let { put("visitorData", it) }
            client.osName?.let { put("osName", it) }
            client.osVersion?.let { put("osVersion", it) }
            client.androidSdkVersion?.let { put("androidSdkVersion", it) }
            client.deviceMake?.let {
                put("deviceMake", it)
                put("brand", it)
            }
            client.deviceModel?.let {
                put("deviceModel", it)
                put("model", it)
            }
            client.clientScreen?.let { put("clientScreen", it) }
            client.deviceType?.let { put("deviceType", it) }
        }
        val contextObj = JSONObject().apply {
            put("client", clientObj)
        }
        return JSONObject().apply {
            put("videoId", videoId)
            put("context", contextObj)
            put("contentCheckOk", true)
            put("racyCheckOk", true)
        }.toString()
    }

    private fun parseInnerTubePlayerResponse(
        json: JSONObject,
        videoId: String,
        originalUrl: String,
        client: InnerTubeClient
    ): ResolvedMedia? {
        val videoDetails = json.optJSONObject("videoDetails")
        val title = videoDetails?.optString("title")?.takeIf { it.isNotBlank() } ?: "YouTube Video ($videoId)"
        val author = videoDetails?.optString("author")?.takeIf { it.isNotBlank() } ?: "YouTube"
        val thumbnail = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"

        val streamingData = json.optJSONObject("streamingData") ?: return null
        val hlsManifestUrl = streamingData.optString("hlsManifestUrl").takeIf { it.isNotBlank() }
        val streamHeaders = mapOf("User-Agent" to client.userAgent)

        val hlsOptions = mutableListOf<QualityOption>()
        val muxedOptions = mutableListOf<QualityOption>()
        val adaptiveOptions = mutableListOf<QualityOption>()

        if (hlsManifestUrl != null) {
            hlsOptions.add(
                QualityOption(
                    label = "Auto HLS",
                    videoUrl = hlsManifestUrl,
                    audioUrl = null,
                    width = 1920,
                    height = 1080,
                    fps = 30,
                    mimeType = MimeTypes.APPLICATION_M3U8,
                    headers = streamHeaders
                )
            )
        }

        // 1. Muxed progressive streams (single stream with video + audio)
        val muxedFormats = streamingData.optJSONArray("formats") ?: JSONArray()
        for (i in 0 until muxedFormats.length()) {
            val fmt = muxedFormats.optJSONObject(i) ?: continue
            val url = fmt.optString("url").takeIf { it.isNotBlank() } ?: continue
            val height = fmt.optInt("height", 0)
            val width = fmt.optInt("width", 0)
            val fps = fmt.optInt("fps", 30)
            val label = fmt.optString("qualityLabel").takeIf { it.isNotBlank() }
                ?: if (height > 0) "${height}p" else "Standard"
            muxedOptions.add(
                QualityOption(
                    label = "$label (Muxed)",
                    videoUrl = url,
                    audioUrl = null,
                    width = width,
                    height = height,
                    fps = fps,
                    mimeType = null,
                    headers = streamHeaders
                )
            )
        }

        // 2. Adaptive streams (separate high-res video + ORIGINAL audio merged via ExoPlayer MergingMediaSource)
        val adaptiveFormats = streamingData.optJSONArray("adaptiveFormats") ?: JSONArray()
        data class ParsedAudio(
            val trackKey: String,
            val label: String,
            val language: String?,
            val detail: String?,
            val url: String,
            val isOriginal: Boolean,
            val score: Long
        )
        val parsedAudios = mutableListOf<ParsedAudio>()

        for (i in 0 until adaptiveFormats.length()) {
            val fmt = adaptiveFormats.optJSONObject(i) ?: continue
            val mime = fmt.optString("mimeType")
            val url = fmt.optString("url").takeIf { it.isNotBlank() } ?: continue
            if (mime.startsWith("audio/")) {
                val bitrate = fmt.optInt("bitrate", 0)
                val isMp4Audio = mime.contains("mp4a")
                val audioTrackObj = fmt.optJSONObject("audioTrack")
                val displayName = audioTrackObj?.optString("displayName")?.takeIf { it.isNotBlank() }
                val trackId = audioTrackObj?.optString("id")?.takeIf { it.isNotBlank() }
                val isDefault = audioTrackObj?.optBoolean("audioIsDefault", false) == true
                val isAutoDubbed = fmt.optBoolean("isAutoDubbed", false) ||
                    displayName.orEmpty().contains("dubbed", ignoreCase = true)
                val isDescriptive = displayName.orEmpty().contains("descriptive", ignoreCase = true) ||
                    trackId.orEmpty().endsWith(".10")
                val isOriginal = displayName.orEmpty().contains("original", ignoreCase = true) ||
                    trackId.orEmpty().endsWith(".4") ||
                    (audioTrackObj == null && !isAutoDubbed && !isDescriptive)
                val score = scoreInnerTubeAudioFormat(
                    displayName = displayName,
                    trackId = trackId,
                    isDefault = isDefault,
                    isAutoDubbed = isAutoDubbed,
                    isMp4Audio = isMp4Audio,
                    bitrate = bitrate
                )
                val langCode = trackId?.substringBefore(".")?.takeIf { it.isNotBlank() }
                val label = when {
                    displayName != null && isOriginal && !displayName.contains("original", ignoreCase = true) ->
                        "$displayName (Original)"
                    displayName != null -> displayName
                    isOriginal -> "Original Audio"
                    else -> "Audio Track"
                }
                val codec = if (isMp4Audio) "AAC" else if (mime.contains("opus")) "Opus" else "Audio"
                val kbps = (bitrate / 1000).takeIf { it > 0 }?.let { "${it} kbps" }
                val typeTag = if (isOriginal) "Original" else if (isAutoDubbed) "Dubbed" else null
                val detail = listOfNotNull(typeTag, codec, kbps).joinToString(" • ").takeIf { it.isNotBlank() }
                parsedAudios.add(
                    ParsedAudio(
                        trackKey = trackId?.substringBefore(".") ?: displayName?.lowercase(Locale.US) ?: "original",
                        label = label,
                        language = langCode,
                        detail = detail,
                        url = url,
                        isOriginal = isOriginal,
                        score = score
                    )
                )
            }
        }

        val sortedAudios = parsedAudios.sortedByDescending { it.score }
        val bestAudioUrl = sortedAudios.firstOrNull()?.url
        val availableAudioTracks = sortedAudios
            .groupBy { it.trackKey }
            .values
            .mapIndexed { idx, group ->
                val best = group.first()
                YouTubeAudioTrackOption(
                    id = "it_aud_${best.trackKey}_$idx",
                    label = best.label,
                    language = best.language,
                    detail = best.detail,
                    audioUrl = best.url,
                    headers = streamHeaders,
                    isOriginal = best.isOriginal
                )
            }
            .sortedByDescending { it.isOriginal }

        if (bestAudioUrl != null) {
            val seenHeights = mutableSetOf<String>()
            for (i in 0 until adaptiveFormats.length()) {
                val fmt = adaptiveFormats.optJSONObject(i) ?: continue
                val mime = fmt.optString("mimeType")
                val url = fmt.optString("url").takeIf { it.isNotBlank() } ?: continue
                if (!mime.startsWith("video/")) continue
                val isHardwareFriendly = mime.contains("avc1") || mime.contains("vp9")
                if (!isHardwareFriendly) continue

                val height = fmt.optInt("height", 0)
                val width = fmt.optInt("width", 0)
                val fps = fmt.optInt("fps", 30)
                // Floor at 144p (not 360p): on bot-checked IPs YouTube 403s every higher
                // rendition but still serves the low adaptive ones (avc1 240p verified live),
                // so excluding them here made playback impossible instead of just low-res.
                if (height in 144..1440) {
                    val label = fmt.optString("qualityLabel").takeIf { it.isNotBlank() } ?: "${height}p"
                    val key = "${height}_${fps}"
                    if (seenHeights.add(key)) {
                        adaptiveOptions.add(
                            QualityOption(
                                label = label,
                                videoUrl = url,
                                audioUrl = bestAudioUrl,
                                width = width,
                                height = height,
                                fps = fps,
                                mimeType = null,
                                headers = streamHeaders,
                                audioHeaders = streamHeaders
                            )
                        )
                    }
                }
            }
        }

        // 3. Built-in YouTube captions from InnerTube response
        val ytSubtitles = buildList {
            val tracks = json.optJSONObject("captions")
                ?.optJSONObject("playerCaptionsTracklistRenderer")
                ?.optJSONArray("captionTracks")
                ?: JSONArray()
            for (i in 0 until tracks.length()) {
                val cap = tracks.optJSONObject(i) ?: continue
                val baseUrl = cap.optString("baseUrl").takeIf { it.startsWith("http") } ?: continue
                val langCode = cap.optString("languageCode")
                val nameObj = cap.optJSONObject("name")
                val simpleName = nameObj?.optString("simpleText")?.takeIf { it.isNotBlank() }
                    ?: nameObj?.optJSONArray("runs")?.optJSONObject(0)?.optString("text")?.takeIf { it.isNotBlank() }
                    ?: langCode.uppercase(Locale.US).ifBlank { "Captions ${i + 1}" }
                val isAuto = cap.optString("kind").equals("asr", ignoreCase = true)
                val vttUrl = if (baseUrl.contains("fmt=")) {
                    baseUrl.replace(Regex("fmt=[^&]+"), "fmt=vtt")
                } else if (baseUrl.contains("?")) {
                    "$baseUrl&fmt=vtt"
                } else {
                    "$baseUrl?fmt=vtt"
                }
                add(
                    OnlineSubtitleResult(
                        id = "it_sub_${langCode}_$i",
                        label = if (isAuto && !simpleName.contains("auto", ignoreCase = true)) "$simpleName (Auto)" else simpleName,
                        language = simpleName,
                        languageCode = langCode,
                        downloadUrl = vttUrl,
                        provider = "YouTube CC",
                        mimeType = MimeTypes.TEXT_VTT,
                        headers = streamHeaders
                    )
                )
            }
        }

        val ordered = buildList {
            if (client.preferHls) addAll(hlsOptions)
            addAll(adaptiveOptions.sortedByDescending { it.height })
            addAll(muxedOptions.sortedByDescending { it.height })
            if (!client.preferHls) addAll(hlsOptions)
        }.distinctBy { it.label }

        if (ordered.isEmpty()) return null

        val initial = if (client.preferHls && hlsOptions.isNotEmpty()) {
            hlsOptions.first()
        } else {
            ordered.firstOrNull { it.height in 720..1080 } ?: ordered.first()
        }

        return ResolvedMedia(
            title = title,
            author = author,
            videoUrl = initial.videoUrl,
            audioUrl = initial.audioUrl,
            originalUrl = originalUrl,
            sourceType = StreamSourceType.YOUTUBE,
            thumbnailUrl = thumbnail,
            qualityLabel = initial.label,
            availableQualities = ordered,
            availableAudioTracks = availableAudioTracks,
            availableSubtitles = ytSubtitles,
            headers = initial.headers,
            audioHeaders = initial.audioHeaders,
            mimeType = initial.mimeType,
            reportedFps = initial.fps.takeIf { it > 0 }?.toFloat() ?: 24f
        )
    }

    /**
     * Public helper so WebView-captured or extracted candidates can be verified with OkHttp
     * BEFORE ExoPlayer tries to open them (eliminating mid-playback HTTP 403 surprises).
     */
    fun verifyCandidatePlayable(media: ResolvedMedia): ResolvedMedia? = verifyPlayableMedia(media)

    /**
     * Actively probes extracted URLs with a tiny Range GET (`bytes=0-63`)—and for HLS playlists,
     * also probes the first media segment inside the `.m3u8`—across matched header variants.
     * Filters `availableQualities` down to ONLY streams verified playable so fallbacks never hit 403.
     */
    private fun verifyPlayableMedia(media: ResolvedMedia): ResolvedMedia? {
        // Probe order matters on bot-checked IPs: YouTube may 403 every rendition except the
        // lowest adaptive one (e.g. avc1 240p), while muxed itag18 403s. Probe the chosen
        // stream first, then all adaptive (video+audio) options, then HLS, then the rest
        // (muxed/DASH last), and look deeper than before so a late low-bitrate fallback is
        // actually reached instead of the probe budget expiring on dead high renditions.
        fun isHlsOption(opt: QualityOption): Boolean =
            opt.mimeType == MimeTypes.APPLICATION_M3U8 ||
                opt.videoUrl.contains(".m3u8", ignoreCase = true) ||
                opt.videoUrl.contains("hls_variant", ignoreCase = true)

        val chosenOption = media.availableQualities.firstOrNull { it.videoUrl == media.videoUrl }
        val adaptiveOptions = media.availableQualities.filter {
            !it.audioUrl.isNullOrBlank() && !isHlsOption(it) && it.mimeType != MimeTypes.APPLICATION_MPD
        }
        val hlsOptions = media.availableQualities.filter { isHlsOption(it) }
        val restOptions = media.availableQualities.filter {
            it !== chosenOption && it !in adaptiveOptions && it !in hlsOptions
        }
        val candidatesToCheck = buildList {
            chosenOption?.let { add(it) }
            addAll(adaptiveOptions)
            addAll(hlsOptions)
            addAll(restOptions)
        }.distinctBy { it.videoUrl }

        val verifiedQualities = mutableListOf<QualityOption>()
        for (opt in candidatesToCheck.take(8)) {
            val isHls = opt.mimeType == MimeTypes.APPLICATION_M3U8 ||
                opt.videoUrl.contains(".m3u8", ignoreCase = true) ||
                opt.videoUrl.contains("hls_variant", ignoreCase = true)

            val workingVideoHeaders = findWorkingHeaders(opt.videoUrl, opt.headers, isManifest = isHls)
            if (workingVideoHeaders == null) {
                Log.d(TAG, "probe rejected ${opt.label} h=${opt.height} url=${opt.videoUrl.take(64)}")
                continue
            }

            var workingAudioHeaders: Map<String, String> = emptyMap()
            if (!opt.audioUrl.isNullOrBlank()) {
                val audioCandidates = NewPipeYouTubeExtractor.buildHeadersForStreamUrl(opt.audioUrl)
                workingAudioHeaders = findWorkingHeaders(opt.audioUrl, audioCandidates, isManifest = false)
                    ?: findWorkingHeaders(opt.audioUrl, workingVideoHeaders, isManifest = false)
                    ?: continue
            }

            Log.d(TAG, "probe ok ${opt.label} h=${opt.height}")
            verifiedQualities.add(
                opt.copy(
                    headers = workingVideoHeaders,
                    audioHeaders = workingAudioHeaders
                )
            )
            // Stop probing once we have up to 3 verified options (keeps resolution snappy)
            if (verifiedQualities.size >= 3) break
        }

        val chosen = verifiedQualities.firstOrNull { it.height in 720..1080 }
            ?: verifiedQualities.firstOrNull()
            ?: return null

        return media.copy(
            videoUrl = chosen.videoUrl,
            audioUrl = chosen.audioUrl,
            qualityLabel = chosen.label,
            availableQualities = verifiedQualities,
            headers = chosen.headers,
            audioHeaders = chosen.audioHeaders,
            mimeType = chosen.mimeType,
            reportedFps = chosen.fps.takeIf { it > 0 }?.toFloat() ?: media.reportedFps
        )
    }

    private fun findWorkingHeaders(
        url: String,
        preferredHeaders: Map<String, String>,
        isManifest: Boolean
    ): Map<String, String>? {
        val matchedUa = NewPipeYouTubeExtractor.resolveUserAgentForStreamUrl(url)
        val headerVariants = buildList {
            if (preferredHeaders.isNotEmpty()) add(preferredHeaders)
            add(mapOf("User-Agent" to matchedUa))
            val cookie = YouTubeCookieStore.getCookieForUrl(url)
            if (!cookie.isNullOrBlank()) {
                add(
                    mapOf(
                        "User-Agent" to matchedUa,
                        "Origin" to "https://www.youtube.com",
                        "Referer" to "https://www.youtube.com/",
                        "Cookie" to cookie
                    )
                )
                add(
                    mapOf(
                        "User-Agent" to matchedUa,
                        "Origin" to "https://m.youtube.com",
                        "Referer" to "https://m.youtube.com/",
                        "Cookie" to cookie
                    )
                )
            }
        }.distinct()

        for (headers in headerVariants) {
            if (probeStreamUrl(url, headers, isManifest)) {
                return headers
            }
        }
        return null
    }

    private fun probeStreamUrl(
        url: String,
        headers: Map<String, String>,
        isManifest: Boolean,
        hlsDepth: Int = 0
    ): Boolean {
        return runCatching {
            val builder = Request.Builder().url(url)
            headers.forEach { (k, v) -> builder.header(k, v) }
            if (!isManifest) {
                builder.header("Range", "bytes=0-63")
            }
            val probeClient = httpClient.newBuilder()
                .connectTimeout(6, TimeUnit.SECONDS)
                .readTimeout(6, TimeUnit.SECONDS)
                .build()
            probeClient.newCall(builder.build()).execute().use { resp ->
                if (resp.code != 200 && resp.code != 206) {
                    Log.d(TAG, "probe HTTP ${resp.code} url=${url.take(64)}")
                    return@use false
                }
                if (!isManifest) {
                    return@use true
                }

                // Deep HLS check: ensure the .m3u8 master/variant AND its first media segment return 200/206
                val playlistText = resp.body?.string().orEmpty()
                if (!playlistText.contains("#EXTM3U")) return@use false

                val firstEntry = parseFirstHlsEntryUrl(
                    baseUrl = resp.request.url.toString(),
                    playlistText = playlistText
                ) ?: return@use false

                val childIsManifest = firstEntry.contains(".m3u8", ignoreCase = true) ||
                    firstEntry.contains("hls_playlist", ignoreCase = true) ||
                    firstEntry.contains("/manifest/hls_", ignoreCase = true)

                if (childIsManifest && hlsDepth < 2) {
                    probeStreamUrl(firstEntry, headers, isManifest = true, hlsDepth = hlsDepth + 1)
                } else {
                    probeStreamUrl(firstEntry, headers, isManifest = false, hlsDepth = hlsDepth + 1)
                }
            }
        }.getOrDefault(false)
    }

    internal fun parseFirstHlsEntryUrl(baseUrl: String, playlistText: String): String? {
        val rawLine = playlistText.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.isNotEmpty() && !it.startsWith("#") }
            ?: run {
                // Fallback for #EXT-X-MAP:URI="..." in fMP4 HLS playlists
                Regex("""#EXT-X-MAP:[^\n]*URI="([^"]+)"""")
                    .find(playlistText)?.groupValues?.getOrNull(1)
            }
            ?: return null

        if (rawLine.startsWith("http://") || rawLine.startsWith("https://")) {
            return rawLine
        }
        return runCatching {
            java.net.URI(baseUrl).resolve(rawLine).toString()
        }.getOrNull()
    }
}
