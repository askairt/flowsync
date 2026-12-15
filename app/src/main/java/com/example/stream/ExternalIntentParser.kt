package com.example.stream

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Parcelable
import com.example.data.ExternalSubtitleConfig
import com.example.viewmodel.FlowSyncViewModel
import java.net.URLDecoder
import java.util.Locale

/**
 * Parsed payload from third-party apps invoking FlowSync via ACTION_VIEW / ACTION_SEND
 * (compatible with standard Android, MX Player, VLC, MPV, Stremio, CloudStream, Aniyomi, and Jellyfin extras).
 */
data class ExternalStreamRequest(
    val url: String,
    val title: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val subtitles: List<ExternalSubtitleConfig> = emptyList(),
    val startPositionMs: Long = 0L,
    val hasExplicitTitle: Boolean = false
)

/**
 * Structured result of parsing a raw media title (Intent extra, embedded container tag, shared
 * text or URL segment) into what a person expects to read in the player HUD.
 */
data class ParsedMediaTitle(
    val title: String,
    val year: Int? = null,
    val season: Int? = null,
    val episode: Int? = null,
    val episodeTitle: String? = null
) {
    val isSeries: Boolean
        get() = season != null || episode != null

    /** `Movie Title (2024)` or `Series Name · S01E05 · Episode Title`. */
    val formatted: String
        get() = buildString {
            append(title)
            when {
                season != null && episode != null ->
                    append(String.format(Locale.US, " · S%02dE%02d", season, episode))
                episode != null -> append(String.format(Locale.US, " · E%02d", episode))
            }
            if (!episodeTitle.isNullOrBlank()) {
                append(" · ").append(episodeTitle)
            }
            if (!isSeries && year != null) {
                append(" (").append(year).append(')')
            }
        }
}

object ExternalIntentParser {

    private val TITLE_EXTRA_KEYS = listOf(
        "title",
        Intent.EXTRA_TITLE,
        Intent.EXTRA_SUBJECT,
        "video_title",
        "media_title",
        "movie_title",
        "episode_title",
        "name",
        "filename",
        "display_name"
    )

    private val EPISODE_TITLE_KEYS = listOf("episode_title", "episode_name", "ep_title")

    // --- Structured title parsing ------------------------------------------------------------

    private val SERIES_SXXEXX = Regex("(?i)\\bS(\\d{1,2})[\\s._\\-]?E(\\d{1,3})\\b")
    private val SERIES_XFORMAT = Regex("(?i)\\b(\\d{1,2})[xX](\\d{1,3})\\b")
    private val SERIES_LONG = Regex(
        "(?i)\\bseason\\s*(\\d{1,2})\\s*[,._\\-]?\\s*(?:episode|ep)\\s*[._\\-]?\\s*(\\d{1,3})\\b"
    )
    private val SERIES_EP_ONLY = Regex("(?i)\\b(?:episode|ep)\\s*[._\\-]?\\s*(\\d{1,3})\\b")
    private val YEAR_BRACKETED = Regex("[\\(\\[\\{](19|20)(\\d{2})[\\)\\]\\}]")
    private val YEAR_STANDALONE = Regex("(?<![0-9])(19|20)(\\d{2})(?![0-9])")
    private val BRACKET_TAG = Regex("\\[[^\\]]{1,24}\\]")
    private val FILE_EXTENSION = Regex("(?i)\\.(mkv|mp4|avi|mov|m4v|webm|ts|m2ts|flv|wmv|mpg|mpeg)$")

    /** Scene-release noise that must never reach the player title. */
    private val RELEASE_NOISE = Regex(
        "(?i)\\b(?:" +
            "2160p|1440p|1080p|1080i|720p|576p|480p|360p|4k|uhd|" +
            "web[._\\-]?dl|webrip|web|blu[._\\-]?ray|brrip|bdrip|hdtv|dvdrip|hdrip|remux|hdcam|cam|ts|tc|" +
            "x265|x264|h[._\\-]?265|h[._\\-]?264|hevc|avc|av1|vp9|xvid|divx|" +
            "aac(?:[._\\-]?\\d(?:[._]\\d)?)?|ac3|eac3|dts(?:[._\\-]?hd)?|ddp?(?:[._\\-]?\\d(?:[._]\\d)?)?|" +
            "atmos|truehd|flac|opus|mp3|" +
            "hdr10\\+?|hdr|dolby[._\\-]?vision|dv|sdr|10bit|8bit|" +
            "proper|repack|extended|unrated|uncut|multi|dual[._\\-]?audio|subbed|dubbed|hardcoded|" +
            "yts(?:[._\\-]?mx)?|yify|rarbg|eztv|galaxyrg|ntb" +
            ")\\b"
    )

    /**
     * Parses a raw title into title + year / season / episode, stripping release-group noise.
     * Returns null for blank input or for opaque hash-like names so callers can fall back.
     */
    internal fun parseMediaTitle(raw: String?, episodeTitle: String? = null): ParsedMediaTitle? {
        val cleaned = sanitizeTitle(raw) ?: return null

        var season: Int? = null
        var episode: Int? = null
        SERIES_SXXEXX.find(cleaned)?.let { m ->
            season = m.groupValues[1].toIntOrNull()
            episode = m.groupValues[2].toIntOrNull()
        }
        if (season == null && episode == null) {
            SERIES_LONG.find(cleaned)?.let { m ->
                season = m.groupValues[1].toIntOrNull()
                episode = m.groupValues[2].toIntOrNull()
            }
        }
        if (season == null && episode == null) {
            SERIES_XFORMAT.find(cleaned)?.let { m ->
                season = m.groupValues[1].toIntOrNull()
                episode = m.groupValues[2].toIntOrNull()
            }
        }
        if (episode == null) {
            SERIES_EP_ONLY.find(cleaned)?.let { m ->
                episode = m.groupValues[1].toIntOrNull()
            }
        }

        val year = (YEAR_BRACKETED.find(cleaned) ?: YEAR_STANDALONE.find(cleaned))
            ?.value
            ?.filter { it.isDigit() }
            ?.toIntOrNull()
            ?.takeIf { it in 1900..2099 }

        val baseName = FILE_EXTENSION.replace(cleaned, " ")
        // Trailing "-GROUP" release tag (RARBG/NTB/GROUP...) only when it really is a dashed suffix
        val dashedGroup = Regex("-([A-Za-z0-9]{2,14})$").find(baseName.trim())?.groupValues?.get(1)

        var text = baseName
        // Series / year markers never belong to the display name
        text = SERIES_SXXEXX.replace(text, " ")
        text = SERIES_LONG.replace(text, " ")
        text = SERIES_XFORMAT.replace(text, " ")
        text = SERIES_EP_ONLY.replace(text, " ")
        text = YEAR_BRACKETED.replace(text, " ")
        // Standalone dotted year ("Movie.Name.2024.1080p") is part of the metadata, not the name
        if (year != null) {
            val withoutYear = text.replace(Regex("(?<![0-9])" + year + "(?![0-9])"), " ")
            if (withoutYear.isNotBlank()) text = withoutYear
        }
        // Bracketed tags such as [YTS.MX], [4.4GB], [1080p] (a bracketed year is already gone above)
        text = BRACKET_TAG.replace(text, " ")
        text = RELEASE_NOISE.replace(text, " ")
        if (!dashedGroup.isNullOrBlank() && !dashedGroup.any { it.isDigit() }) {
            text = text.replace(Regex("(?i)\\b" + Regex.escape(dashedGroup) + "\\b"), " ")
        }
        text = text
            .replace('_', ' ')
            .replace(Regex("\\.(?=[^0-9])"), " ")
            .replace(Regex("[\\s._\\-]+"), " ")
            .trim(' ', '-', '.', '_', '|', '–', '—')
            .trim()

        if (text.isBlank()) return null
        if (HASH_LIKE_REGEX.matches(text.replace(" ", ""))) return null
        if (isGenericSegment(text.lowercase(Locale.US))) return null

        val cleanedEpisodeTitle = sanitizeTitle(episodeTitle)
        return ParsedMediaTitle(
            title = text.take(120),
            year = year,
            season = season,
            episode = episode,
            episodeTitle = cleanedEpisodeTitle
        )
    }

    /** Convenience wrapper used by the player HUD, notification and recent list. */
    internal fun formatMediaTitle(raw: String?, episodeTitle: String? = null): String? =
        parseMediaTitle(raw, episodeTitle)?.formatted

    private val GENERIC_STREAM_FILENAMES = setOf(
        "master", "index", "playlist", "manifest", "stream", "video", "media",
        "live", "hls", "dash", "prog_index", "chunklist", "playback", "play",
        "watch", "default", "source", "output", "out", "file", "movie"
    )

    private val HASH_LIKE_REGEX = Regex("^[0-9a-fA-F\\-_]{16,}$")
    private val ALLOWED_SUBTITLE_SCHEMES = setOf("http", "https", "content", "file")

    fun parseViewIntent(intent: Intent, fallbackLocalDisplayName: String? = null): ExternalStreamRequest? {
        val uri = intent.data ?: return null
        val url = uri.toString().trim()
        if (url.isBlank()) return null

        val episodeTitleExtra = extractEpisodeTitleFromBundle(intent.extras)
        val explicitTitle = extractTitleFromBundle(intent.extras)
        val resolvedTitle = explicitTitle
            ?.let { formatMediaTitle(it, episodeTitleExtra) }
            ?: fallbackLocalDisplayName?.let { formatMediaTitle(it, episodeTitleExtra) }
        val headers = extractHeadersFromBundle(intent.extras)
        val subtitles = extractSubtitlesFromBundle(intent.extras)
        val startPositionMs = extractStartPositionMs(intent.extras)

        return ExternalStreamRequest(
            url = url,
            title = resolvedTitle,
            headers = headers,
            subtitles = subtitles,
            startPositionMs = startPositionMs,
            hasExplicitTitle = explicitTitle != null
        )
    }

    fun parseSendIntent(intent: Intent): ExternalStreamRequest? {
        val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty().trim()
        if (sharedText.isBlank()) return null
        val extractedUrl = YouTubeStreamResolver.extractUrlFromText(sharedText)
        if (extractedUrl.isBlank()) return null

        val episodeTitleExtra = extractEpisodeTitleFromBundle(intent.extras)
        // Only a real extra / shared-text caption counts as an explicit title; a URL-derived guess
        // must stay non-explicit so embedded container metadata can still upgrade it later.
        val rawTitle = extractTitleFromBundle(intent.extras)
            ?: extractTitleFromSharedText(sharedText, extractedUrl)
        val explicitTitle = rawTitle?.let { formatMediaTitle(it, episodeTitleExtra) }
        val headers = extractHeadersFromBundle(intent.extras)
        val subtitles = extractSubtitlesFromBundle(intent.extras)
        val startPositionMs = extractStartPositionMs(intent.extras)

        return ExternalStreamRequest(
            url = extractedUrl,
            title = explicitTitle,
            headers = headers,
            subtitles = subtitles,
            startPositionMs = startPositionMs,
            hasExplicitTitle = explicitTitle != null
        )
    }

    internal fun sanitizeTitle(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val cleaned = raw
            .replace(Regex("[\\r\\n\\t]+"), " ")
            .replace(Regex("\\s{2,}"), " ")
            .trim()
        if (cleaned.isBlank()) return null
        val lower = cleaned.lowercase(Locale.US)
        if (lower.startsWith("http://") || lower.startsWith("https://") || lower.startsWith("rtsp://")) {
            return null
        }
        return cleaned.take(160)
    }

    internal fun extractTitleFromSharedText(sharedText: String, extractedUrl: String): String? {
        val remainder = sharedText
            .replace(extractedUrl, " ")
            .trim()
            .trim('-', '|', ':', '•', '—', '–', '"', '\'')
            .trim()
        return sanitizeTitle(remainder)
    }

    /**
     * Parses HTTP headers supplied by external launchers in any of the common Android conventions:
     * - MX Player / CloudStream / Stremio alternating String[] pairs: ["Referer", "https://...", "User-Agent", "..."]
     * - Colon-delimited String[] entries: ["Referer: https://...", "User-Agent: ..."]
     */
    internal fun parseHeaderStringArray(entries: Array<String>?): Map<String, String> {
        if (entries.isNullOrEmpty()) return emptyMap()
        val result = LinkedHashMap<String, String>()
        // Detect if entries are "Key: Value" lines rather than alternating pairs
        val allColonStyle = entries.all { it.contains(":") && !it.trim().startsWith("http", ignoreCase = true) }
        if (allColonStyle && (entries.size % 2 != 0 || entries.any { it.substringBefore(":").none(Char::isWhitespace) })) {
            for (line in entries) {
                val idx = line.indexOf(':')
                if (idx > 0) {
                    putSanitizedHeader(result, line.substring(0, idx), line.substring(idx + 1))
                }
            }
            return result
        }
        var i = 0
        while (i + 1 < entries.size) {
            putSanitizedHeader(result, entries[i], entries[i + 1])
            i += 2
        }
        return result
    }

    internal fun putSanitizedHeader(target: MutableMap<String, String>, rawKey: String?, rawValue: String?) {
        if (target.size >= 24) return
        val key = rawKey?.replace(Regex("[\\r\\n\\u0000]"), "")?.trim().orEmpty()
        val value = rawValue?.replace(Regex("[\\r\\n\\u0000]"), "")?.trim().orEmpty()
        if (key.isBlank() || value.isBlank()) return
        if (!key.all { it.code in 33..126 && it != ':' }) return
        target[key.take(64)] = value.take(2048)
    }

    /**
     * Derives a cleaner human-readable fallback title from a stream URL when the calling app
     * sent no title extra, avoiding opaque names like "master.m3u8" or "index.m3u8" when a
     * descriptive parent folder exists (e.g. "/Tears_of_Steel/master.m3u8" -> "Tears of Steel").
     */
    internal fun deriveTitleFromUrl(url: String): String {
        val parsed = runCatching { java.net.URI(url) }.getOrNull()
        val rawPath = parsed?.rawPath.orEmpty()
        val segments = rawPath.split('/')
            .mapNotNull { seg ->
                val decoded = runCatching { URLDecoder.decode(seg, "UTF-8") }.getOrDefault(seg).trim()
                decoded.takeIf { it.isNotBlank() }
            }

        for (seg in segments.asReversed()) {
            val base = seg.substringBeforeLast('.', seg)
            val lowerBase = base.lowercase(Locale.US)
            if (isGenericSegment(lowerBase)) continue
            val prettified = base
                .replace('_', ' ')
                .replace(Regex("\\.(?=[^0-9])"), " ")
                .replace(Regex("\\s{2,}"), " ")
                .trim()
            if (prettified.length >= 2) {
                // Scene-style folder names (Movie.2024.1080p.WEB-DL) become "Movie (2024)"
                return formatMediaTitle(prettified) ?: prettified.take(120)
            }
        }

        val lastSegment = segments.lastOrNull()?.takeIf { it.isNotBlank() }
        val host = parsed?.host?.removePrefix("www.")?.takeIf { it.isNotBlank() }
        return lastSegment ?: host ?: "Network Stream"
    }

    internal fun isGenericFallbackTitle(title: String?): Boolean {
        if (title.isNullOrBlank()) return true
        val trimmed = title.trim()
        val lower = trimmed.lowercase(Locale.US)
        if (lower == "network stream" || lower == "shared video" || lower == "local video") return true
        if (lower.endsWith(".m3u8") || lower.endsWith(".mpd") || lower.endsWith(".ts")) {
            val base = lower.substringBeforeLast('.')
            if (isGenericSegment(base)) return true
        }
        return isGenericSegment(lower)
    }

    private fun isGenericSegment(lowerBase: String): Boolean {
        if (lowerBase.isBlank()) return true
        if (lowerBase in GENERIC_STREAM_FILENAMES) return true
        if (lowerBase.startsWith("chunklist") || lowerBase.startsWith("playlist_") || lowerBase.startsWith("index_")) {
            return true
        }
        if (lowerBase.all { it.isDigit() }) return true
        if (HASH_LIKE_REGEX.matches(lowerBase)) return true
        if (lowerBase in setOf("hls", "dash", "vod", "live", "streams", "stream", "video", "videos", "media", "api", "cdn", "v1", "v2", "v3")) {
            return true
        }
        return false
    }

    private fun extractTitleFromBundle(extras: Bundle?): String? {
        if (extras == null) return null
        for (key in TITLE_EXTRA_KEYS) {
            val value = extras.getCharSequence(key)?.toString()
            val sanitized = sanitizeTitle(value)
            if (sanitized != null) return sanitized
        }
        return null
    }

    /** Separate episode title extra (Jellyfin/Kodi/Stremio send this next to the series title). */
    private fun extractEpisodeTitleFromBundle(extras: Bundle?): String? {
        if (extras == null) return null
        for (key in EPISODE_TITLE_KEYS) {
            val value = extras.getCharSequence(key)?.toString()
            val sanitized = sanitizeTitle(value)
            if (sanitized != null) return sanitized
        }
        return null
    }

    private fun extractHeadersFromBundle(extras: Bundle?): Map<String, String> {
        if (extras == null) return emptyMap()
        val result = LinkedHashMap<String, String>()

        for (headerKey in listOf("headers", "http_headers", "extra_headers")) {
            if (!extras.containsKey(headerKey)) continue
            extras.getStringArray(headerKey)?.let { arr ->
                result.putAll(parseHeaderStringArray(arr))
            }
            extras.getStringArrayList(headerKey)?.let { list ->
                result.putAll(parseHeaderStringArray(list.toTypedArray()))
            }
            extras.getBundle(headerKey)?.let { bundle ->
                for (k in bundle.keySet()) {
                    putSanitizedHeader(result, k, bundle.getCharSequence(k)?.toString())
                }
            }
            @Suppress("DEPRECATION")
            val serializable = extras.getSerializable(headerKey)
            if (serializable is Map<*, *>) {
                for ((k, v) in serializable) {
                    putSanitizedHeader(result, k?.toString(), v?.toString())
                }
            }
        }

        // Direct single-header extras used by some launchers
        val singleHeaderAliases = listOf(
            "User-Agent" to listOf("User-Agent", "user-agent", "user_agent"),
            "Referer" to listOf("Referer", "referer", "referrer", "Referrer"),
            "Origin" to listOf("Origin", "origin"),
            "Cookie" to listOf("Cookie", "cookie")
        )
        for ((canonical, aliases) in singleHeaderAliases) {
            if (result.keys.any { it.equals(canonical, ignoreCase = true) }) continue
            for (alias in aliases) {
                val value = extras.getCharSequence(alias)?.toString()
                if (!value.isNullOrBlank()) {
                    putSanitizedHeader(result, canonical, value)
                    break
                }
            }
        }
        return result
    }

    private fun extractSubtitlesFromBundle(extras: Bundle?): List<ExternalSubtitleConfig> {
        if (extras == null) return emptyList()
        val rawUris = mutableListOf<String>()

        fun appendUriCandidate(candidate: String?) {
            val trimmed = candidate?.trim().orEmpty()
            if (trimmed.isBlank()) return
            val scheme = runCatching { Uri.parse(trimmed).scheme?.lowercase(Locale.US) }.getOrNull()
            if (scheme in ALLOWED_SUBTITLE_SCHEMES && trimmed !in rawUris) {
                rawUris.add(trimmed)
            }
        }

        // Prioritize explicitly enabled subtitles first (MX Player "subs.enable")
        val enabledUris = readUriList(extras, "subs.enable")
        enabledUris.forEach(::appendUriCandidate)

        // All provided subtitles (MX Player / CloudStream / Stremio "subs")
        val allSubUris = readUriList(extras, "subs")
        allSubUris.forEach(::appendUriCandidate)

        // VLC single subtitle extra
        appendUriCandidate(extras.getCharSequence("subtitles_location")?.toString())
        readParcelableUri(extras, "subtitles_location")?.let { appendUriCandidate(it.toString()) }

        if (rawUris.isEmpty()) return emptyList()

        val names = extras.getStringArray("subs.name")?.toList()
            ?: extras.getStringArrayList("subs.name")
            ?: emptyList()
        val nameByUri = allSubUris.mapIndexedNotNull { idx, uriStr ->
            val label = names.getOrNull(idx)?.trim()?.takeIf { it.isNotBlank() }
            if (label != null) uriStr to label else null
        }.toMap()

        return rawUris.take(12).mapIndexed { index, uriStr ->
            val displayName = nameByUri[uriStr]
                ?: runCatching { Uri.parse(uriStr).lastPathSegment?.substringBefore("?") }
                    .getOrNull()
                    ?.takeIf { it.isNotBlank() }
                ?: "External Subtitle ${index + 1}"
            ExternalSubtitleConfig(
                uriString = uriStr,
                displayName = displayName.take(80),
                mimeType = FlowSyncViewModel.inferSubtitleMimeType(uriStr)
            )
        }
    }

    private fun readUriList(extras: Bundle, key: String): List<String> {
        if (!extras.containsKey(key)) return emptyList()
        val out = mutableListOf<String>()
        extras.getStringArray(key)?.forEach { if (!it.isNullOrBlank()) out.add(it.trim()) }
        extras.getStringArrayList(key)?.forEach { if (!it.isNullOrBlank()) out.add(it.trim()) }
        extras.getCharSequence(key)?.toString()?.takeIf { it.isNotBlank() }?.let { out.add(it.trim()) }

        @Suppress("DEPRECATION")
        val parcelableArray: Array<Parcelable>? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { extras.getParcelableArray(key, Uri::class.java)?.map { it as Parcelable }?.toTypedArray() }
                .getOrNull()
        } else {
            extras.getParcelableArray(key)
        }
        parcelableArray?.forEach { p ->
            if (p is Uri) out.add(p.toString())
        }

        @Suppress("DEPRECATION")
        val parcelableList: ArrayList<Uri>? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { extras.getParcelableArrayList(key, Uri::class.java) }.getOrNull()
        } else {
            extras.getParcelableArrayList(key)
        }
        parcelableList?.forEach { uri -> out.add(uri.toString()) }

        return out.distinct()
    }

    private fun readParcelableUri(extras: Bundle, key: String): Uri? {
        if (!extras.containsKey(key)) return null
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { extras.getParcelable(key, Uri::class.java) }.getOrNull()
        } else {
            @Suppress("DEPRECATION")
            extras.getParcelable(key) as? Uri
        }
    }

    private fun extractStartPositionMs(extras: Bundle?): Long {
        if (extras == null) return 0L
        for (key in listOf("position", "start_position", "resume_position")) {
            if (!extras.containsKey(key)) continue
            val asLong = extras.getLong(key, -1L)
            if (asLong > 0L) return asLong
            val asInt = extras.getInt(key, -1)
            if (asInt > 0) return asInt.toLong()
        }
        return 0L
    }
}
