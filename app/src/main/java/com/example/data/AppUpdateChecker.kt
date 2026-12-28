package com.example.data

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import kotlin.coroutines.coroutineContext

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

/** In-app APK download & install state for [com.example.ui.AppUpdateDialog]. */
sealed interface AppUpdateDownloadState {
    data object Idle : AppUpdateDownloadState
    data class Downloading(val downloadedBytes: Long, val totalBytes: Long) : AppUpdateDownloadState {
        val fraction: Float?
            get() = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else null
    }
    data class ReadyToInstall(val apkFile: File) : AppUpdateDownloadState
    data class Error(val message: String) : AppUpdateDownloadState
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
     * True when [latest] is a strictly higher version than [current].
     *
     * Supports both CineraTV-style timestamp versions (`YYMMDD-HHMM`, e.g. `261228-0805`) and
     * legacy semver strings (`1.9.2`, `v1.8.2`), tolerating optional leading `v` and ignoring
     * build/pre-release suffixes. Any timestamp version (`YYMMDD-HHMM`) is strictly newer than a
     * legacy semver version. Non-numeric junk never wins.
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

    private val TIMESTAMP_VERSION_REGEX = Regex("^(\\d{6})-(\\d{4})(?:[+].*)?$")

    /**
     * Numeric components of a version string, or null when nothing numeric is present.
     *
     * Timestamp versions (`YYMMDD-HHMM`) become `[YYMMDD, HHMM]` so same-day builds order
     * chronologically and automatically beat legacy semver versions like `1.9.2` (`[1, 9, 2]`).
     */
    internal fun parseVersion(raw: String): List<Int>? {
        val trimmed = raw.trim().removePrefix("v").removePrefix("V")
        if (trimmed.isEmpty()) return null
        val tsMatch = TIMESTAMP_VERSION_REGEX.matchEntire(trimmed)
        if (tsMatch != null) {
            val datePart = tsMatch.groupValues[1].toIntOrNull() ?: return null
            val timePart = tsMatch.groupValues[2].toIntOrNull() ?: return null
            return listOf(datePart, timePart)
        }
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

    /** Request headers for the release check; manual checks bypass GitHub CDN cache. */
    fun releaseRequestHeaders(currentVersion: String, forceRefresh: Boolean): Map<String, String> =
        buildMap {
            put("Accept", "application/vnd.github+json")
            put("User-Agent", "FlowSync/$currentVersion")
            if (forceRefresh) put("Cache-Control", "no-cache")
        }

    /** Best-effort network check. Returns null when up to date, offline, or rate-limited. */
    suspend fun check(
        client: OkHttpClient,
        currentVersion: String,
        forceRefresh: Boolean = false
    ): AppUpdateInfo? = withContext(Dispatchers.IO) {
        runCatching {
            val builder = Request.Builder()
                .url(RELEASES_API)
            for ((name, value) in releaseRequestHeaders(currentVersion, forceRefresh)) {
                builder.header(name, value)
            }
            val request = builder.build()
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

    /**
     * Streams a release APK into [destFile] (via a `.tmp` staging file) while reporting progress.
     * Cleans up partial files on failure or cancellation.
     */
    suspend fun downloadApk(
        client: OkHttpClient,
        apkUrl: String,
        destFile: File,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        val tmpFile = File(destFile.parentFile, "${destFile.name}.tmp")
        runCatching {
            destFile.parentFile?.mkdirs()
            if (tmpFile.exists()) tmpFile.delete()

            val request = Request.Builder()
                .url(apkUrl)
                .header("Accept", "application/octet-stream")
                .header("User-Agent", "FlowSync-Updater")
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    error("Download failed (HTTP ${response.code})")
                }
                val body = response.body ?: error("Empty response body")
                val totalBytes = body.contentLength()
                var downloaded = 0L
                var lastReportMs = 0L

                body.byteStream().use { input ->
                    FileOutputStream(tmpFile).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            coroutineContext.ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            val now = System.currentTimeMillis()
                            if (now - lastReportMs >= 80L || (totalBytes > 0L && downloaded >= totalBytes)) {
                                lastReportMs = now
                                onProgress(downloaded, totalBytes)
                            }
                        }
                        output.flush()
                    }
                }
                onProgress(downloaded, totalBytes)
            }

            if (destFile.exists()) destFile.delete()
            if (!tmpFile.renameTo(destFile)) {
                tmpFile.copyTo(destFile, overwrite = true)
                tmpFile.delete()
            }
            destFile
        }.onFailure {
            tmpFile.delete()
        }
    }
}
