package com.example.ui

import android.annotation.SuppressLint
import android.net.Uri
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.MimeTypes
import com.example.ui.theme.SmoothCornerShape
import com.example.R
import com.example.data.QualityOption
import com.example.data.ResolvedMedia
import com.example.data.StreamSourceType
import com.example.stream.YouTubeCookieStore
import com.example.stream.YouTubeStreamResolver
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicReference

private val WEBVIEW_MUXED_ITAGS = setOf("18", "22", "37", "38", "43")

private const val EXTRACT_PLAYER_RESPONSE_JS = """
(function() {
  try {
    var pr = window.ytInitialPlayerResponse;
    if (!pr || !pr.streamingData) return null;
    var sd = pr.streamingData;
    var title = (pr.videoDetails && pr.videoDetails.title) ? pr.videoDetails.title : "";
    var author = (pr.videoDetails && pr.videoDetails.author) ? pr.videoDetails.author : "YouTube";
    var muxed = (sd.formats || []).filter(function(f){ return !!f.url; }).map(function(f){
      return { url: f.url, w: f.width || 640, h: f.height || 360, fps: f.fps || 30, label: f.qualityLabel || "" };
    });
    var adaptive = (sd.adaptiveFormats || []).filter(function(f){ return !!f.url; }).map(function(f){
      return { url: f.url, mime: f.mimeType || "", w: f.width || 0, h: f.height || 0, fps: f.fps || 30, bitrate: f.bitrate || 0, label: f.qualityLabel || "" };
    });
    return {
      title: title,
      author: author,
      hls: sd.hlsManifestUrl || null,
      muxed: muxed,
      adaptive: adaptive
    };
  } catch (e) {
    return null;
  }
})();
"""

private data class LiveCapturedStream(
    val hlsUrl: String? = null,
    val muxedUrl: String? = null,
    val videoUrl: String? = null,
    val audioUrl: String? = null,
    val videoItag: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val pageTitle: String? = null
)

/**
 * Visible, Window-attached Android WebView dialog for YouTube sign-in / bot-check verification.
 *
 * Solves two YouTube roadblocks on Android emulators, VPNs, and carrier-NAT IPs:
 *  1. Persists authenticated YouTube session cookies into [CookieManager] so `NewPipeExtractor`
 *     can bypass `"Sign in to confirm that you're not a bot"` (`LOGIN_REQUIRED`).
 *  2. Captures stream candidates from WebView / `ytInitialPlayerResponse` and actively verifies
 *     them with OkHttp (`onVerifyCandidate`) before enabling `"Play in SVP"`, preventing raw
 *     MSE/UMP URLs from triggering immediate HTTP 403 errors in ExoPlayer.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun YouTubeSignInDialog(
    videoId: String?,
    originalUrl: String?,
    onDismiss: () -> Unit,
    onCookiesSavedRetry: () -> Unit,
    onVerifyCandidate: suspend (ResolvedMedia) -> ResolvedMedia?,
    onStreamCaptured: (ResolvedMedia) -> Unit
) {
    val startUrl = remember(videoId) {
        if (!videoId.isNullOrBlank()) {
            "https://m.youtube.com/watch?v=$videoId"
        } else {
            "https://m.youtube.com"
        }
    }

    val coroutineScope = rememberCoroutineScope()
    var loadProgress by remember { mutableIntStateOf(0) }
    var verifiedMedia by remember { mutableStateOf<ResolvedMedia?>(null) }
    var isVerifyingCapture by remember { mutableStateOf(false) }
    var captureBlockedHint by remember { mutableStateOf(false) }

    val captureStateRef = remember { AtomicReference(LiveCapturedStream()) }
    val probedSignatures = remember { mutableSetOf<String>() }
    val verifyJobRef = remember { AtomicReference<Job?>(null) }
    var webViewInstance by remember { mutableStateOf<WebView?>(null) }

    fun submitCandidateForVerification(candidate: ResolvedMedia) {
        val signature = "${candidate.videoUrl}|${candidate.audioUrl.orEmpty()}|${candidate.availableQualities.size}"
        if (!probedSignatures.add(signature)) return

        verifyJobRef.get()?.cancel()
        val job = coroutineScope.launch {
            isVerifyingCapture = true
            val verified = runCatching { onVerifyCandidate(candidate) }.getOrNull()
            isVerifyingCapture = false
            if (verified != null) {
                verifiedMedia = verified
                captureBlockedHint = false
            } else if (verifiedMedia == null) {
                captureBlockedHint = true
            }
        }
        verifyJobRef.set(job)
    }

    DisposableEffect(Unit) {
        onDispose {
            verifyJobRef.getAndSet(null)?.cancel()
            YouTubeCookieStore.flushCookies()
            webViewInstance?.let { wv ->
                runCatching {
                    wv.stopLoading()
                    wv.loadUrl("about:blank")
                    wv.destroy()
                }
            }
            webViewInstance = null
        }
    }

    Dialog(
        onDismissRequest = {
            YouTubeCookieStore.flushCookies()
            onDismiss()
        },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = SmoothCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .fillMaxHeight(0.88f)
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.background)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.VerifiedUser,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.title_youtube_verify),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = stringResource(R.string.subtitle_youtube_verify),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(
                        onClick = {
                            YouTubeCookieStore.flushCookies()
                            onDismiss()
                        },
                        modifier = Modifier.testTag("youtube_verify_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = stringResource(R.string.cd_close_dialog),
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                if (loadProgress in 1..99) {
                    LinearProgressIndicator(
                        progress = { loadProgress / 100f },
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = Color.Transparent,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.5.dp)
                    )
                }

                // Live captured stream status banner (only enables Play in SVP once OkHttp verified)
                val readyMedia = verifiedMedia
                when {
                    readyMedia != null -> {
                        Surface(
                            color = MaterialTheme.colorScheme.tertiaryContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.25f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            shape = SmoothCornerShape(12.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.CheckCircle,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.tertiary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "Verified playable stream ready (${readyMedia.qualityLabel})",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                    isVerifyingCapture -> {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            shape = SmoothCornerShape(12.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = "Verifying captured stream access…",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                    captureBlockedHint -> {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            shape = SmoothCornerShape(12.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Info,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "Sign in (if prompted), then tap Done & Retry",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }

                // Real Window-attached Chromium WebView
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(Color.Black)
                ) {
                    AndroidView(
                        factory = { ctx ->
                            WebView(ctx).apply {
                                layoutParams = ViewGroup.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT
                                )
                                val cm = CookieManager.getInstance()
                                cm.setAcceptCookie(true)
                                cm.setAcceptThirdPartyCookies(this, true)

                                val cleanChromeUa = settings.userAgentString.replace("; wv", "")
                                settings.apply {
                                    javaScriptEnabled = true
                                    domStorageEnabled = true
                                    mediaPlaybackRequiresUserGesture = false
                                    userAgentString = cleanChromeUa
                                    mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                                    useWideViewPort = true
                                    loadWithOverviewMode = true
                                }

                                webChromeClient = object : WebChromeClient() {
                                    override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                        loadProgress = newProgress
                                    }

                                    override fun onReceivedTitle(view: WebView?, title: String?) {
                                        val cleaned = title?.replace(Regex("""\s*-\s*YouTube\s*$""", RegexOption.IGNORE_CASE), "")
                                            ?.trim()
                                        if (!cleaned.isNullOrBlank() && cleaned != "YouTube") {
                                            captureStateRef.updateAndGet { it.copy(pageTitle = cleaned) }
                                        }
                                    }
                                }

                                webViewClient = object : WebViewClient() {
                                    override fun onPageFinished(view: WebView?, url: String?) {
                                        super.onPageFinished(view, url)
                                        YouTubeCookieStore.flushCookies()
                                        view?.evaluateJavascript(EXTRACT_PLAYER_RESPONSE_JS) { rawResult ->
                                            if (rawResult.isNullOrBlank() || rawResult == "null") return@evaluateJavascript
                                            val candidate = parsePlayerResponseJsResult(
                                                rawJson = rawResult,
                                                pageUrl = url ?: startUrl,
                                                userAgent = cleanChromeUa,
                                                videoId = videoId,
                                                originalUrl = originalUrl ?: startUrl
                                            )
                                            if (candidate != null) {
                                                submitCandidateForVerification(candidate)
                                            }
                                        }
                                    }

                                    override fun shouldInterceptRequest(
                                        view: WebView?,
                                        request: WebResourceRequest?
                                    ): WebResourceResponse? {
                                        val reqUrl = request?.url?.toString() ?: return null
                                        val isHls = reqUrl.contains("manifest.googlevideo.com") &&
                                            (reqUrl.contains(".m3u8") || reqUrl.contains("hls_variant"))
                                        val isPlayback = reqUrl.contains("googlevideo.com/videoplayback")

                                        if (isHls || isPlayback) {
                                            val reqHeaders = buildCapturedHeaders(
                                                streamUrl = reqUrl,
                                                fallbackUa = cleanChromeUa,
                                                requestHeaders = request.requestHeaders
                                            )
                                            val updated = if (isHls) {
                                                captureStateRef.updateAndGet {
                                                    it.copy(hlsUrl = reqUrl, headers = reqHeaders)
                                                }
                                            } else {
                                                val uri = runCatching { Uri.parse(reqUrl) }.getOrNull()
                                                val mime = uri?.getQueryParameter("mime").orEmpty().lowercase()
                                                val itag = uri?.getQueryParameter("itag").orEmpty()
                                                val isSabr = uri?.getQueryParameter("sabr") == "1"
                                                val cleanUrl = YouTubeStreamResolver.cleanGoogleVideoUrl(reqUrl)

                                                captureStateRef.updateAndGet { cur ->
                                                    if (isSabr && mime.isBlank() && itag.isBlank()) {
                                                        cur
                                                    } else when {
                                                        itag in WEBVIEW_MUXED_ITAGS -> cur.copy(
                                                            muxedUrl = cleanUrl,
                                                            headers = reqHeaders
                                                        )
                                                        mime.startsWith("video/") -> cur.copy(
                                                            videoUrl = cleanUrl,
                                                            videoItag = itag,
                                                            headers = reqHeaders
                                                        )
                                                        mime.startsWith("audio/") -> cur.copy(
                                                            audioUrl = cleanUrl,
                                                            headers = reqHeaders
                                                        )
                                                        else -> cur
                                                    }
                                                }
                                            }

                                            val built = buildCapturedResolvedMedia(
                                                captured = updated,
                                                videoId = videoId,
                                                originalUrl = originalUrl ?: startUrl
                                            )
                                            if (built != null) {
                                                view?.post { submitCandidateForVerification(built) }
                                            }
                                        }
                                        return null
                                    }
                                }

                                loadUrl(startUrl)
                                webViewInstance = this
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                }

                // Footer action buttons
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.background)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (readyMedia != null) {
                        Button(
                            onClick = {
                                YouTubeCookieStore.flushCookies()
                                onStreamCaptured(readyMedia)
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.onSurface,
                                contentColor = MaterialTheme.colorScheme.surface
                            ),
                            shape = SmoothCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1.3f)
                                .height(48.dp)
                                .testTag("youtube_play_captured_button")
                        ) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.btn_play_captured_svp),
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    OutlinedButton(
                        onClick = {
                            YouTubeCookieStore.flushCookies()
                            onCookiesSavedRetry()
                        },
                        shape = SmoothCornerShape(12.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("youtube_done_retry_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Refresh,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.btn_done_retry_youtube),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

private fun parsePlayerResponseJsResult(
    rawJson: String,
    pageUrl: String,
    userAgent: String,
    videoId: String?,
    originalUrl: String
): ResolvedMedia? {
    return runCatching {
        val json = JSONObject(rawJson)
        val title = json.optString("title").takeIf { it.isNotBlank() }
            ?: "YouTube Video (${videoId ?: "Stream"})"
        val author = json.optString("author").takeIf { it.isNotBlank() } ?: "YouTube"
        val hls = json.optString("hls").takeIf { it.isNotBlank() && it != "null" }
        val headers = buildCapturedHeaders(pageUrl, userAgent, null)

        val qualities = mutableListOf<QualityOption>()
        if (hls != null) {
            qualities.add(
                QualityOption(
                    label = "Auto HLS",
                    videoUrl = hls,
                    audioUrl = null,
                    width = 1920,
                    height = 1080,
                    fps = 30,
                    mimeType = MimeTypes.APPLICATION_M3U8,
                    headers = headers
                )
            )
        }

        val muxedArr = json.optJSONArray("muxed")
        if (muxedArr != null) {
            for (i in 0 until muxedArr.length()) {
                val obj = muxedArr.optJSONObject(i) ?: continue
                val url = obj.optString("url").takeIf { it.isNotBlank() } ?: continue
                val h = obj.optInt("h", 360)
                val w = obj.optInt("w", 640)
                val fps = obj.optInt("fps", 30)
                val label = obj.optString("label").takeIf { it.isNotBlank() } ?: "${h}p"
                qualities.add(
                    QualityOption(
                        label = "$label (Muxed)",
                        videoUrl = url,
                        audioUrl = null,
                        width = w,
                        height = h,
                        fps = fps,
                        mimeType = null,
                        headers = headers
                    )
                )
            }
        }

        val adaptiveArr = json.optJSONArray("adaptive")
        if (adaptiveArr != null) {
            var bestAudioUrl: String? = null
            var bestAudioScore = -1
            for (i in 0 until adaptiveArr.length()) {
                val obj = adaptiveArr.optJSONObject(i) ?: continue
                val mime = obj.optString("mime")
                val url = obj.optString("url").takeIf { it.isNotBlank() } ?: continue
                if (mime.startsWith("audio/")) {
                    val bitrate = obj.optInt("bitrate", 0)
                    val score = bitrate + if (mime.contains("mp4a")) 100_000 else 0
                    if (score > bestAudioScore) {
                        bestAudioScore = score
                        bestAudioUrl = url
                    }
                }
            }
            if (bestAudioUrl != null) {
                for (i in 0 until adaptiveArr.length()) {
                    val obj = adaptiveArr.optJSONObject(i) ?: continue
                    val mime = obj.optString("mime")
                    val url = obj.optString("url").takeIf { it.isNotBlank() } ?: continue
                    if (!mime.startsWith("video/")) continue
                    if (!mime.contains("avc1") && !mime.contains("vp9")) continue
                    val h = obj.optInt("h", 0)
                    val w = obj.optInt("w", 0)
                    val fps = obj.optInt("fps", 30)
                    if (h in 360..1440) {
                        val label = obj.optString("label").takeIf { it.isNotBlank() } ?: "${h}p"
                        qualities.add(
                            QualityOption(
                                label = label,
                                videoUrl = url,
                                audioUrl = bestAudioUrl,
                                width = w,
                                height = h,
                                fps = fps,
                                mimeType = null,
                                headers = headers
                            )
                        )
                    }
                }
            }
        }

        val distinct = qualities.distinctBy { it.label }
        val first = distinct.firstOrNull() ?: return null
        ResolvedMedia(
            title = title,
            author = author,
            videoUrl = first.videoUrl,
            audioUrl = first.audioUrl,
            originalUrl = originalUrl,
            sourceType = StreamSourceType.YOUTUBE,
            thumbnailUrl = videoId?.let { "https://i.ytimg.com/vi/$it/hqdefault.jpg" },
            qualityLabel = first.label,
            availableQualities = distinct,
            headers = first.headers,
            mimeType = first.mimeType,
            reportedFps = first.fps.takeIf { it > 0 }?.toFloat() ?: 30f
        )
    }.getOrNull()
}

private fun buildCapturedHeaders(
    streamUrl: String,
    fallbackUa: String,
    requestHeaders: Map<String, String>?
): Map<String, String> {
    val result = linkedMapOf<String, String>()
    val ua = requestHeaders?.entries
        ?.firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }
        ?.value
        ?: fallbackUa
    result["User-Agent"] = ua
    result["Origin"] = "https://m.youtube.com"
    result["Referer"] = "https://m.youtube.com/"
    val cookie = YouTubeCookieStore.getCookieForUrl(streamUrl)
    if (!cookie.isNullOrBlank()) {
        result["Cookie"] = cookie
    }
    return result
}

private fun buildCapturedResolvedMedia(
    captured: LiveCapturedStream,
    videoId: String?,
    originalUrl: String
): ResolvedMedia? {
    val qualities = mutableListOf<QualityOption>()
    if (!captured.hlsUrl.isNullOrBlank()) {
        qualities.add(
            QualityOption(
                label = "Auto HLS",
                videoUrl = captured.hlsUrl,
                audioUrl = null,
                width = 1920,
                height = 1080,
                fps = 30,
                mimeType = MimeTypes.APPLICATION_M3U8,
                headers = captured.headers
            )
        )
    }
    if (!captured.videoUrl.isNullOrBlank() && !captured.audioUrl.isNullOrBlank()) {
        val label = when (captured.videoItag) {
            "137", "248", "299", "303", "399" -> "1080p"
            "136", "247", "298", "302", "398" -> "720p"
            "135", "244", "397" -> "480p"
            "134", "243", "396" -> "360p"
            "271", "308", "400" -> "1440p"
            else -> "Web HD"
        }
        qualities.add(
            QualityOption(
                label = label,
                videoUrl = captured.videoUrl,
                audioUrl = captured.audioUrl,
                width = 1280,
                height = 720,
                fps = 30,
                mimeType = null,
                headers = captured.headers
            )
        )
    }
    if (!captured.muxedUrl.isNullOrBlank()) {
        qualities.add(
            QualityOption(
                label = "Muxed MP4",
                videoUrl = captured.muxedUrl,
                audioUrl = null,
                width = 640,
                height = 360,
                fps = 30,
                mimeType = null,
                headers = captured.headers
            )
        )
    }

    val first = qualities.firstOrNull() ?: return null
    val idLabel = videoId ?: "Stream"
    return ResolvedMedia(
        title = captured.pageTitle?.takeIf { it.isNotBlank() } ?: "YouTube Video ($idLabel)",
        author = "YouTube",
        videoUrl = first.videoUrl,
        audioUrl = first.audioUrl,
        originalUrl = originalUrl,
        sourceType = StreamSourceType.YOUTUBE,
        thumbnailUrl = videoId?.let { "https://i.ytimg.com/vi/$it/hqdefault.jpg" },
        qualityLabel = first.label,
        availableQualities = qualities,
        headers = first.headers,
        mimeType = first.mimeType,
        reportedFps = 30f
    )
}
