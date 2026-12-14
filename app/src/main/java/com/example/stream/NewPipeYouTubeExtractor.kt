package com.example.stream

import androidx.media3.common.MimeTypes
import com.example.data.OnlineSubtitleResult
import com.example.data.QualityOption
import com.example.data.ResolvedMedia
import com.example.data.StreamSourceType
import com.example.data.YouTubeAudioTrackOption
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Production YouTube extractor backed by TeamNewPipe's NewPipeExtractor (v0.27.1).
 *
 * Key anti-403 measures:
 *  - Uses NewPipeExtractor's built-in Mozilla Rhino JS evaluator to solve YouTube's `base.js`
 *    `n`-parameter throttling/403 challenge and `signatureCipher` deobfuscation.
 *  - Records the exact `User-Agent` sent per InnerTube client (`ANDROID_VR`, `IOS`, `ANDROID`,
 *    `WEB`, `MWEB`, etc.) and matches each extracted `googlevideo.com` URL's `c=` client query
 *    parameter to its corresponding `User-Agent` so ExoPlayer never triggers a client-mismatch 403.
 *  - Automatically forwards in-app YouTube WebView cookies & `SAPISIDHASH` auth on web requests
 *    when the user signs in to clear cloud/VPN/emulator IP bot-checks.
 */
class NewPipeYouTubeExtractor(private val httpClient: OkHttpClient) {

    companion object {
        const val DEFAULT_WEB_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0"

        private val CLIENT_PARAM_REGEX = Regex("""(?:[?&]|%26)c=([^&%]+)""", RegexOption.IGNORE_CASE)
        private val BODY_CLIENT_NAME_REGEX = Regex(""""clientName"\s*:\s*"([^"]+)"""")

        private val KNOWN_CLIENT_USER_AGENTS = mapOf(
            "ANDROID_VR" to "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
            "ANDROID" to "com.google.android.youtube/20.10.38 (Linux; U; Android 14) gzip",
            "ANDROID_MUSIC" to "com.google.android.apps.youtube.music/7.29.52 (Linux; U; Android 14) gzip",
            "ANDROID_TESTSUITE" to "com.google.android.youtube/1.9 (Linux; U; Android 14) gzip",
            "IOS" to "com.google.ios.youtube/20.11.6 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
            "MWEB" to "Mozilla/5.0 (Linux; Android 14; Pixel 8 Pro) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36",
            "WEB" to DEFAULT_WEB_USER_AGENT,
            "WEB_EMBEDDED_PLAYER" to DEFAULT_WEB_USER_AGENT,
            "WEB_REMIX" to DEFAULT_WEB_USER_AGENT,
            "TVHTML5" to "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version"
        )

        private val capturedClientUserAgents = ConcurrentHashMap<String, String>()
        private val initialized = AtomicBoolean(false)

        /**
         * Extracts YouTube's `c=` client tag from a `googlevideo.com` URL (e.g., `ANDROID_VR`,
         * `IOS`, `WEB`, `ANDROID`). Pure regex implementation so it works identically on Android
         * and JVM unit tests.
         */
        fun extractClientParam(streamUrl: String): String? {
            return CLIENT_PARAM_REGEX.find(streamUrl)?.groupValues?.getOrNull(1)?.uppercase()
        }

        /**
         * Resolves the exact HTTP `User-Agent` required by `googlevideo.com` for [streamUrl]
         * based on its `c=` query parameter and the recorded InnerTube client headers.
         */
        fun resolveUserAgentForStreamUrl(
            streamUrl: String,
            recordedUserAgents: Map<String, String> = capturedClientUserAgents
        ): String {
            val clientTag = extractClientParam(streamUrl) ?: return DEFAULT_WEB_USER_AGENT
            return recordedUserAgents[clientTag]
                ?: KNOWN_CLIENT_USER_AGENTS[clientTag]
                ?: DEFAULT_WEB_USER_AGENT
        }

        /**
         * Builds the HTTP header map for playing or probing a YouTube stream URL.
         * Includes matched `User-Agent` and, for web-client streams, `Origin`/`Referer` + cookies.
         */
        fun buildHeadersForStreamUrl(
            streamUrl: String,
            recordedUserAgents: Map<String, String> = capturedClientUserAgents
        ): Map<String, String> {
            val clientTag = extractClientParam(streamUrl)
            val ua = resolveUserAgentForStreamUrl(streamUrl, recordedUserAgents)
            val headers = linkedMapOf("User-Agent" to ua)
            val isWebClient = clientTag == null ||
                clientTag.startsWith("WEB") ||
                clientTag == "MWEB" ||
                clientTag.startsWith("TV")

            if (isWebClient) {
                headers["Origin"] = "https://www.youtube.com"
                headers["Referer"] = "https://www.youtube.com/"
                val cookie = YouTubeCookieStore.getCookieForUrl(streamUrl)
                if (!cookie.isNullOrBlank()) {
                    headers["Cookie"] = cookie
                }
            }
            return headers
        }

        /**
         * Ranks YouTube audio tracks so the creator's Original audio track is ALWAYS chosen over
         * auto-dubbed, dubbed, secondary, or descriptive tracks.
         */
        fun audioTrackPriority(
            trackType: AudioTrackType?,
            trackName: String?,
            trackId: String?
        ): Int {
            val lowerName = trackName.orEmpty().lowercase(Locale.US)
            val lowerId = trackId.orEmpty().lowercase(Locale.US)
            return when {
                trackType == AudioTrackType.ORIGINAL -> 4
                lowerName.contains("original") || lowerId.endsWith(".4") -> 4
                trackType == AudioTrackType.DESCRIPTIVE || lowerName.contains("descriptive") -> 0
                trackType == AudioTrackType.DUBBED || lowerName.contains("dubbed") -> 1
                trackType == AudioTrackType.SECONDARY -> 2
                else -> 3
            }
        }

        fun isOriginalAudioTrack(
            trackType: AudioTrackType?,
            trackName: String?,
            trackId: String?
        ): Boolean = audioTrackPriority(trackType, trackName, trackId) >= 3

        fun isBotCheckOrSignInError(throwable: Throwable?): Boolean {
            var cur: Throwable? = throwable
            while (cur != null) {
                val cls = cur.javaClass.simpleName
                val msg = cur.message.orEmpty()
                if (cls.contains("SignInConfirmNotBot", ignoreCase = true) ||
                    cls.contains("ReCaptcha", ignoreCase = true) ||
                    msg.contains("confirm that you're not a bot", ignoreCase = true) ||
                    msg.contains("confirm you’re not a bot", ignoreCase = true) ||
                    msg.contains("LOGIN_REQUIRED", ignoreCase = true) ||
                    msg.contains("Sign in to confirm", ignoreCase = true)
                ) {
                    return true
                }
                cur = cur.cause
            }
            return false
        }
    }

    private class OkHttpNewPipeDownloader(private val client: OkHttpClient) : Downloader() {
        override fun execute(request: Request): Response {
            val method = request.httpMethod()
            val data = request.dataToSend()
            val body = when {
                data != null -> data.toRequestBody(null)
                method.equals("POST", ignoreCase = true) || method.equals("PUT", ignoreCase = true) ->
                    ByteArray(0).toRequestBody(null)
                else -> null
            }

            val reqUrl = request.url()
            val reqBuilder = okhttp3.Request.Builder()
                .method(method, body)
                .url(reqUrl)

            var requestUserAgent: String? = null
            var hasCookieHeader = false
            var hasAuthHeader = false

            for ((headerName, values) in request.headers()) {
                if (headerName.equals("User-Agent", ignoreCase = true)) {
                    requestUserAgent = values.firstOrNull()
                }
                if (headerName.equals("Cookie", ignoreCase = true)) {
                    hasCookieHeader = true
                }
                if (headerName.equals("Authorization", ignoreCase = true)) {
                    hasAuthHeader = true
                }
                reqBuilder.removeHeader(headerName)
                for (value in values) {
                    reqBuilder.addHeader(headerName, value)
                }
            }

            val effectiveUa = requestUserAgent ?: DEFAULT_WEB_USER_AGENT
            if (requestUserAgent == null) {
                reqBuilder.header("User-Agent", effectiveUa)
            }

            // Record exact InnerTube client -> User-Agent mapping so playback matches 1:1
            var bodyClientName: String? = null
            if (data != null && reqUrl.contains("youtubei/v1/", ignoreCase = true)) {
                val bodyPreview = runCatching { String(data, Charsets.UTF_8) }.getOrNull()
                if (bodyPreview != null) {
                    bodyClientName = BODY_CLIENT_NAME_REGEX.find(bodyPreview)
                        ?.groupValues?.getOrNull(1)?.uppercase()
                    if (!bodyClientName.isNullOrBlank()) {
                        capturedClientUserAgents[bodyClientName] = effectiveUa
                    }
                }
            }

            // Forward signed-in YouTube WebView cookies on web YouTube requests (helps clear bot checks)
            val isYouTubeHost = reqUrl.contains("youtube.com", ignoreCase = true)
            val isMobileApiClient = bodyClientName != null &&
                (bodyClientName.startsWith("ANDROID") || bodyClientName == "IOS")
            if (isYouTubeHost && !isMobileApiClient) {
                val authHeaders = YouTubeCookieStore.buildWebAuthHeaders(reqUrl)
                val cookie = authHeaders["Cookie"]
                if (!hasCookieHeader && !cookie.isNullOrBlank()) {
                    reqBuilder.header("Cookie", cookie)
                }
                val sapisidAuth = authHeaders["Authorization"]
                if (!hasAuthHeader && !sapisidAuth.isNullOrBlank() && reqUrl.contains("youtubei/v1/")) {
                    reqBuilder.header("Authorization", sapisidAuth)
                    reqBuilder.header("Origin", "https://www.youtube.com")
                    reqBuilder.header("X-Origin", "https://www.youtube.com")
                }
            }

            client.newCall(reqBuilder.build()).execute().use { resp ->
                if (resp.code == 429) {
                    throw ReCaptchaException("reCaptcha Challenge requested", reqUrl)
                }
                val bodyString = resp.body?.string()
                return Response(
                    resp.code,
                    resp.message,
                    resp.headers.toMultimap(),
                    bodyString,
                    resp.request.url.toString()
                )
            }
        }
    }

    private fun ensureInitialized() {
        if (initialized.compareAndSet(false, true)) {
            NewPipe.init(
                OkHttpNewPipeDownloader(httpClient),
                Localization.DEFAULT,
                ContentCountry.DEFAULT
            )
        }
    }

    fun extract(videoId: String, originalUrl: String): Result<ResolvedMedia> {
        return runCatching {
            ensureInitialized()
            val canonicalUrl = "https://www.youtube.com/watch?v=$videoId"
            val info = StreamInfo.getInfo(ServiceList.YouTube, canonicalUrl)

            val title = info.name?.takeIf { it.isNotBlank() } ?: "YouTube Video ($videoId)"
            val author = info.uploaderName?.takeIf { it.isNotBlank() } ?: "YouTube"
            val thumbnail = info.thumbnails.maxByOrNull { it.width }?.url
                ?: "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"

            val qualities = mutableListOf<QualityOption>()

            // 1. HLS manifest (if live or iOS HLS available)
            val hlsUrl = info.hlsUrl?.takeIf { it.isNotBlank() }
            if (hlsUrl != null) {
                qualities.add(
                    QualityOption(
                        label = "Auto HLS",
                        videoUrl = hlsUrl,
                        audioUrl = null,
                        width = 1920,
                        height = 1080,
                        fps = 30,
                        mimeType = MimeTypes.APPLICATION_M3U8,
                        headers = buildHeadersForStreamUrl(hlsUrl)
                    )
                )
            }

            // 2. Collect HTTP audio streams, prioritizing ORIGINAL track over auto-dubbed/dubbed tracks
            val httpAudios = info.audioStreams
                .filter { it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP && it.content.startsWith("http") }
                .sortedWith(
                    compareByDescending<AudioStream> {
                        audioTrackPriority(it.audioTrackType, it.audioTrackName, it.audioTrackId)
                    }.thenByDescending {
                        it.format?.mimeType?.contains("mp4", ignoreCase = true) == true
                    }.thenByDescending { it.averageBitrate }
                )

            val preferredTrackPriority = httpAudios.firstOrNull()?.let {
                audioTrackPriority(it.audioTrackType, it.audioTrackName, it.audioTrackId)
            } ?: 0
            val preferredAudios = httpAudios.filter {
                audioTrackPriority(it.audioTrackType, it.audioTrackName, it.audioTrackId) == preferredTrackPriority
            }.ifEmpty { httpAudios }

            fun bestAudioForClient(videoClient: String?): AudioStream? {
                if (preferredAudios.isEmpty()) return null
                if (videoClient != null) {
                    val sameClientOriginal = preferredAudios.firstOrNull {
                        extractClientParam(it.content) == videoClient
                    }
                    if (sameClientOriginal != null) return sameClientOriginal
                }
                return preferredAudios.first()
            }

            // Build selectable multi-language audio track list (Original always first)
            val availableAudioTracks = buildList {
                val grouped = httpAudios.groupBy { stream ->
                    stream.audioTrackId?.substringBefore(".")
                        ?: stream.audioLocale?.toLanguageTag()
                        ?: stream.audioTrackName?.lowercase(Locale.US)
                        ?: "original"
                }
                grouped.values.forEachIndexed { idx, streams ->
                    val best = streams.firstOrNull() ?: return@forEachIndexed
                    val isOrig = isOriginalAudioTrack(best.audioTrackType, best.audioTrackName, best.audioTrackId)
                    val langDisplay = best.audioLocale?.displayLanguage?.takeIf { it.isNotBlank() }
                    val rawName = best.audioTrackName?.takeIf { it.isNotBlank() }
                    val trackLabel = when {
                        rawName != null && isOrig && !rawName.contains("original", ignoreCase = true) -> "$rawName (Original)"
                        rawName != null -> rawName
                        langDisplay != null && isOrig -> "$langDisplay (Original)"
                        langDisplay != null && best.audioTrackType == AudioTrackType.DUBBED -> "$langDisplay (Dubbed)"
                        langDisplay != null -> langDisplay
                        isOrig -> "Original Audio"
                        else -> "Audio Track ${idx + 1}"
                    }
                    val bitrateKbps = (best.averageBitrate / 1000).takeIf { it > 0 }?.let { "${it} kbps" }
                    val codec = best.codec?.substringBefore(".")?.uppercase(Locale.US)
                    val typeTag = when {
                        isOrig -> "Original"
                        best.audioTrackType == AudioTrackType.DUBBED -> "Dubbed"
                        best.audioTrackType == AudioTrackType.DESCRIPTIVE -> "Descriptive"
                        else -> null
                    }
                    val detail = listOfNotNull(typeTag, codec, bitrateKbps).joinToString(" • ").takeIf { it.isNotBlank() }
                    add(
                        YouTubeAudioTrackOption(
                            id = "yt_aud_${best.audioTrackId ?: idx}",
                            label = trackLabel,
                            language = best.audioLocale?.language,
                            detail = detail,
                            audioUrl = best.content,
                            headers = buildHeadersForStreamUrl(best.content),
                            isOriginal = isOrig
                        )
                    )
                }
            }.sortedByDescending { it.isOriginal }

            // 3. Adaptive HD video-only streams (360p..1440p) paired with matching ORIGINAL audio
            if (httpAudios.isNotEmpty()) {
                val seen = mutableSetOf<String>()
                info.videoOnlyStreams
                    .filter {
                        it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP &&
                            it.content.startsWith("http") &&
                            it.height in 360..1440
                    }
                    .sortedWith(
                        compareByDescending<org.schabi.newpipe.extractor.stream.VideoStream> { it.height }
                            .thenByDescending { it.format?.mimeType?.contains("mp4", ignoreCase = true) == true }
                            .thenBy { it.fps }
                    )
                    .forEach { vs ->
                        val label = vs.getResolution().takeIf { it.isNotBlank() } ?: "${vs.height}p"
                        val key = "${vs.height}_${vs.fps}"
                        if (seen.add(key)) {
                            val videoClient = extractClientParam(vs.content)
                            val audio = bestAudioForClient(videoClient)
                            if (audio != null) {
                                qualities.add(
                                    QualityOption(
                                        label = label,
                                        videoUrl = vs.content,
                                        audioUrl = audio.content,
                                        width = vs.width,
                                        height = vs.height,
                                        fps = vs.fps,
                                        mimeType = null,
                                        headers = buildHeadersForStreamUrl(vs.content),
                                        audioHeaders = buildHeadersForStreamUrl(audio.content)
                                    )
                                )
                            }
                        }
                    }
            }

            // 4. Muxed progressive streams (video + audio in a single stream, zero merge overhead)
            info.videoStreams
                .filter { it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP && it.content.startsWith("http") }
                .sortedByDescending { it.height }
                .forEach { vs ->
                    val label = vs.getResolution().takeIf { it.isNotBlank() } ?: "${vs.height}p"
                    qualities.add(
                        QualityOption(
                            label = "$label (Muxed)",
                            videoUrl = vs.content,
                            audioUrl = null,
                            width = vs.width,
                            height = vs.height,
                            fps = vs.fps,
                            mimeType = null,
                            headers = buildHeadersForStreamUrl(vs.content)
                        )
                    )
                }

            // 5. DASH manifest fallback if provided
            val dashUrl = info.dashMpdUrl?.takeIf { it.isNotBlank() }
            if (dashUrl != null) {
                qualities.add(
                    QualityOption(
                        label = "Auto DASH",
                        videoUrl = dashUrl,
                        audioUrl = null,
                        width = 1920,
                        height = 1080,
                        fps = 30,
                        mimeType = MimeTypes.APPLICATION_MPD,
                        headers = buildHeadersForStreamUrl(dashUrl)
                    )
                )
            }

            // 6. YouTube built-in subtitles/captions (zero API key, direct VTT/TTML)
            val ytSubtitles = info.subtitles
                .filter { it.content.startsWith("http") }
                .sortedWith(
                    compareBy<org.schabi.newpipe.extractor.stream.SubtitlesStream> { it.isAutoGenerated }
                        .thenByDescending { it.extension.equals("vtt", ignoreCase = true) }
                        .thenBy { it.displayLanguageName.orEmpty() }
                )
                .distinctBy { "${it.languageTag.orEmpty()}_${it.isAutoGenerated}" }
                .mapIndexed { idx, sub ->
                    val langName = sub.displayLanguageName?.takeIf { it.isNotBlank() }
                        ?: sub.languageTag?.uppercase(Locale.US)
                        ?: "Captions ${idx + 1}"
                    val label = if (sub.isAutoGenerated) "$langName (Auto)" else langName
                    val subUrl = if (sub.content.contains("fmt=")) {
                        sub.content.replace(Regex("fmt=[^&]+"), "fmt=vtt")
                    } else if (sub.content.contains("?")) {
                        "${sub.content}&fmt=vtt"
                    } else {
                        "${sub.content}?fmt=vtt"
                    }
                    OnlineSubtitleResult(
                        id = "yt_sub_${sub.languageTag ?: idx}_${if (sub.isAutoGenerated) "auto" else "cc"}",
                        label = label,
                        language = langName,
                        languageCode = sub.languageTag.orEmpty(),
                        downloadUrl = subUrl,
                        provider = "YouTube CC",
                        mimeType = MimeTypes.TEXT_VTT,
                        headers = buildHeadersForStreamUrl(subUrl)
                    )
                }

            val deduped = qualities.distinctBy { it.label }
            require(deduped.isNotEmpty()) { "NewPipeExtractor returned no playable streams for $videoId" }

            // Prefer 720p-1080p adaptive or muxed stream for smooth real-time 60-144fps interpolation
            val preferred = deduped.firstOrNull { it.height in 720..1080 }
                ?: deduped.first()

            ResolvedMedia(
                title = title,
                author = author,
                videoUrl = preferred.videoUrl,
                audioUrl = preferred.audioUrl,
                originalUrl = originalUrl,
                sourceType = StreamSourceType.YOUTUBE,
                thumbnailUrl = thumbnail,
                qualityLabel = preferred.label,
                availableQualities = deduped,
                availableAudioTracks = availableAudioTracks,
                availableSubtitles = ytSubtitles,
                headers = preferred.headers,
                audioHeaders = preferred.audioHeaders,
                mimeType = preferred.mimeType,
                reportedFps = preferred.fps.takeIf { it > 0 }?.toFloat() ?: 24f
            )
        }
    }
}
