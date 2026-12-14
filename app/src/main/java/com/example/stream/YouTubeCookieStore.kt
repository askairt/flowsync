package com.example.stream

import android.webkit.CookieManager
import java.security.MessageDigest

/**
 * Safely reads YouTube session cookies from Android's [CookieManager] (gracefully returning null
 * in JVM unit tests) and builds standard YouTube `SAPISIDHASH` headers when the user has signed in
 * via the in-app YouTube verification/sign-in WebView.
 */
object YouTubeCookieStore {

    private const val YOUTUBE_ORIGIN = "https://www.youtube.com"

    fun getCookieForUrl(url: String): String? {
        return runCatching {
            val cm = CookieManager.getInstance()
            cm.getCookie(url)?.takeIf { it.isNotBlank() }
                ?: cm.getCookie(YOUTUBE_ORIGIN)?.takeIf { it.isNotBlank() }
                ?: cm.getCookie("https://m.youtube.com")?.takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    fun hasSignedInSession(): Boolean {
        val cookie = getCookieForUrl(YOUTUBE_ORIGIN) ?: return false
        return extractSapisid(cookie) != null
    }

    fun flushCookies() {
        runCatching { CookieManager.getInstance().flush() }
    }

    fun clearYouTubeCookies() {
        runCatching {
            val cm = CookieManager.getInstance()
            cm.removeAllCookies(null)
            cm.flush()
        }
    }

    fun extractSapisid(cookieHeader: String): String? {
        val pairs = cookieHeader.split(";")
        var fallback: String? = null
        for (raw in pairs) {
            val idx = raw.indexOf('=')
            if (idx <= 0) continue
            val name = raw.substring(0, idx).trim()
            val value = raw.substring(idx + 1).trim()
            if (value.isBlank()) continue
            if (name == "__Secure-3PAPISID" || name == "SAPISID") {
                return value
            }
            if (name == "__Secure-1PAPISID" && fallback == null) {
                fallback = value
            }
        }
        return fallback
    }

    fun buildSapisidHash(
        sapisid: String,
        origin: String = YOUTUBE_ORIGIN,
        epochSeconds: Long = System.currentTimeMillis() / 1000L
    ): String {
        val payload = "$epochSeconds $sapisid $origin"
        val digest = MessageDigest.getInstance("SHA-1").digest(payload.toByteArray(Charsets.UTF_8))
        val hex = digest.joinToString("") { "%02x".format(it) }
        return "SAPISIDHASH ${epochSeconds}_$hex"
    }

    fun buildWebAuthHeaders(url: String, origin: String = YOUTUBE_ORIGIN): Map<String, String> {
        val cookie = getCookieForUrl(url) ?: return emptyMap()
        val headers = linkedMapOf("Cookie" to cookie)
        val sapisid = extractSapisid(cookie)
        if (!sapisid.isNullOrBlank()) {
            headers["Authorization"] = buildSapisidHash(sapisid, origin)
            headers["Origin"] = origin
            headers["X-Origin"] = origin
        }
        return headers
    }
}
