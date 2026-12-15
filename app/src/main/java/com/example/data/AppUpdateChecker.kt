package com.example.data

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

/** One newer GitHub release that FlowSync can offer to the user. */
data class AppUpdateInfo(
    val latestVersion: String,
    val currentVersion: String,
    val releaseNotes: String,
    val releaseUrl: String,
    val apkUrl: String?
) {
    val headline: String get() = "FlowSync $latestVersion is available"
}

/**
 * Lightweight "is there a newer release?" check against the public GitHub releases API.
 *
 * Network work is best-effort and silent: any failure simply reports "no update". Version handling
 * is a pure function so it is unit-testable without touching the network.
 */
object AppUpdateChecker {

    private const val TAG = "FlowSyncUpdate"
    const val RELEASES_API = "https://api.github.com/repos/askairt/flowsync/releases/latest"

    /**
     * True when [latest] is a strictly higher semver than [current].
     *
     * Accepts an optional leading `v`, ignores build/pre-release suffixes and tolerates short forms
     * ("1.5" == "1.5.0"). Non-numeric junk never wins: a malformed candidate is treated as equal.
     */
    fun isNewerVersion(current: String, latest: String): Boolean {
        val currentParts = parseVersion(current) ?: return false
        val latestParts = parseVersion(latest) ?: return false
        val size = maxOf(currentParts.size, latestParts.size)
        for (index in 0 until size) {
            val a = currentParts.getOrElse(index) { 0 }
            val b = latestParts.getOrElse(index) { 0 }
            if (b != a) return b > a
        }
        return false
    }

    /** Numeric components of a version string, or null when nothing numeric is present. */
    internal fun parseVersion(raw: String): List<Int>? {
        val trimmed = raw.trim().removePrefix("v").removePrefix("V")
        if (trimmed.isEmpty()) return null
        // Drop pre-release / build metadata: 1.5.0-rc1+build.7 -> 1.5.0
        val numeric = trimmed.takeWhile { it.isDigit() || it == '.' }
        val parts = numeric.split('.').filter { it.isNotEmpty() }
        if (parts.isEmpty()) return null
        val values = parts.mapNotNull { it.toIntOrNull() }
        return values.ifEmpty { null }
    }

    /** Extracts the direct release APK download URL from a release JSON payload. */
    internal fun extractApkUrl(releaseJson: JSONObject): String? {
        val assets = releaseJson.optJSONArray("assets") ?: return null
        var fallback: String? = null
        for (index in 0 until assets.length()) {
            val asset = assets.optJSONObject(index) ?: continue
            val name = asset.optString("name")
            if (!name.endsWith(".apk", ignoreCase = true)) continue
            val url = asset.optString("browser_download_url").takeIf { it.isNotBlank() } ?: continue
            if (name.contains("release", ignoreCase = true)) return url
            if (fallback == null) fallback = url
        }
        return fallback
    }

    /** Parses the GitHub "latest release" payload into an [AppUpdateInfo]. */
    internal fun parseRelease(releaseJson: String, currentVersion: String): AppUpdateInfo? {
        return runCatching {
            val root = JSONObject(releaseJson)
            val tag = root.optString("tag_name").ifBlank { return null }
            if (!isNewerVersion(currentVersion, tag)) return null
            AppUpdateInfo(
                latestVersion = tag.removePrefix("v").removePrefix("V"),
                currentVersion = currentVersion,
                releaseNotes = root.optString("body").trim(),
                releaseUrl = root.optString("html_url"),
                apkUrl = extractApkUrl(root)
            )
        }.getOrElse { err ->
            Log.w(TAG, "Malformed release payload: ${err.message}")
            null
        }
    }

    /** Best-effort network check. Returns null when up to date, offline, or rate-limited. */
    suspend fun check(
        client: OkHttpClient,
        currentVersion: String
    ): AppUpdateInfo? = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder()
                .url(RELEASES_API)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "FlowSync/$currentVersion")
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    Log.d(TAG, "Release check HTTP ${response.code}")
                    return@use null
                }
                val body = response.body?.string() ?: return@use null
                parseRelease(body, currentVersion)
            }
        }.getOrElse { err ->
            Log.d(TAG, "Release check skipped: ${err.message}")
            null
        }
    }
}
