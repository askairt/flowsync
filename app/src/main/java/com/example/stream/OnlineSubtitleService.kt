package com.example.stream

import android.content.Context
import android.net.Uri
import androidx.media3.common.MimeTypes
import com.example.data.ExternalSubtitleConfig
import com.example.data.OnlineMediaMatch
import com.example.data.OnlineSubtitleResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayInputStream
import java.io.File
import java.net.URLEncoder
import java.util.Locale
import java.util.zip.ZipInputStream

/**
 * Keyless, zero-account online subtitle search and download service.
 *
 * Uses Stremio's public OpenSubtitles v3 addon (`opensubtitles-v3.strem.io`) paired with
 * Stremio Cinemeta (`v3-cinemeta.strem.io`) for title -> IMDb ID lookup, plus direct URL
 * downloading (.srt, .vtt, .ass, .ttml, or zipped .srt archives) cached locally for reliable
 * ExoPlayer rendering.
 */
class OnlineSubtitleService(private val httpClient: OkHttpClient) {

    companion object {
        private const val CINEMETA_BASE = "https://v3-cinemeta.strem.io"
        private const val OPENSUBTITLES_V3_BASE = "https://opensubtitles-v3.strem.io"
        private const val USER_AGENT = "FlowSync-SVP-Player/1.0 (Android)"

        private val IMDB_ID_REGEX = Regex("""^(tt\d{6,10})(?::(\d+):(\d+))?$""", RegexOption.IGNORE_CASE)

        private val ISO639_2_NAMES = mapOf(
            "eng" to "English",
            "ind" to "Indonesian",
            "msa" to "Malay",
            "may" to "Malay",
            "jpn" to "Japanese",
            "kor" to "Korean",
            "zho" to "Chinese",
            "chi" to "Chinese",
            "spa" to "Spanish",
            "fre" to "French",
            "fra" to "French",
            "ger" to "German",
            "deu" to "German",
            "por" to "Portuguese",
            "pob" to "Portuguese (BR)",
            "ita" to "Italian",
            "rus" to "Russian",
            "ara" to "Arabic",
            "hin" to "Hindi",
            "tha" to "Thai",
            "vie" to "Vietnamese",
            "tur" to "Turkish",
            "pol" to "Polish",
            "dut" to "Dutch",
            "nld" to "Dutch",
            "swe" to "Swedish",
            "nor" to "Norwegian",
            "dan" to "Danish",
            "fin" to "Finnish",
            "ces" to "Czech",
            "cze" to "Czech",
            "hun" to "Hungarian",
            "ron" to "Romanian",
            "rum" to "Romanian",
            "ukr" to "Ukrainian",
            "ell" to "Greek",
            "gre" to "Greek",
            "heb" to "Hebrew",
            "tgl" to "Tagalog",
            "fil" to "Filipino"
        )

        fun cleanSearchQueryFromTitle(rawTitle: String): String {
            return rawTitle
                .replace(Regex("""\.[a-zA-Z0-9]{2,4}$"""), "")
                .replace(Regex("""\([^)]*\)"""), " ")
                .replace(Regex("""\[[^]]*]"""), " ")
                .replace(Regex("""\b(1080p|720p|2160p|4k|hdr|x264|x265|hevc|webrip|bluray|official|mv|video|hls|dash)\b""", RegexOption.IGNORE_CASE), " ")
                .replace(Regex("""[._-]+"""), " ")
                .replace(Regex("""\s+"""), " ")
                .trim()
        }

        fun iso6392ToDisplayLanguage(code: String): String {
            val clean = code.trim().lowercase(Locale.US)
            if (clean.isBlank()) return "Unknown"
            ISO639_2_NAMES[clean]?.let { return it }
            return runCatching {
                val display = Locale.forLanguageTag(clean).displayLanguage
                if (display.isNotBlank() && !display.equals(clean, ignoreCase = true)) display
                else clean.uppercase(Locale.US)
            }.getOrDefault(clean.uppercase(Locale.US))
        }

        @Suppress("UNCHECKED_CAST")
        fun parseCinemetaCatalogJson(jsonText: String, mediaType: String): List<OnlineMediaMatch> {
            return runCatching {
                val root = SimpleJson.parse(jsonText) as? Map<String, Any?> ?: return@runCatching emptyList()
                val metas = root["metas"] as? List<*> ?: return@runCatching emptyList()
                buildList {
                    for (entry in metas) {
                        val item = entry as? Map<String, Any?> ?: continue
                        val imdbId = (item["id"] as? String)?.takeIf { it.startsWith("tt", ignoreCase = true) } ?: continue
                        val name = (item["name"] as? String)?.takeIf { it.isNotBlank() } ?: continue
                        val year = (item["releaseInfo"]?.toString()?.takeIf { it.isNotBlank() })
                            ?: item["year"]?.toString()?.takeIf { it.isNotBlank() }
                        add(
                            OnlineMediaMatch(
                                imdbId = imdbId,
                                title = name,
                                year = year,
                                type = (item["type"] as? String)?.takeIf { it.isNotBlank() } ?: mediaType
                            )
                        )
                    }
                }
            }.getOrDefault(emptyList())
        }

        @Suppress("UNCHECKED_CAST")
        fun parseOpenSubtitlesV3Json(jsonText: String): List<OnlineSubtitleResult> {
            return runCatching {
                val root = SimpleJson.parse(jsonText) as? Map<String, Any?> ?: return@runCatching emptyList()
                val array = root["subtitles"] as? List<*> ?: return@runCatching emptyList()
                val langCounts = mutableMapOf<String, Int>()
                val rawList = buildList {
                    array.forEachIndexed { i, entry ->
                        val obj = entry as? Map<String, Any?> ?: return@forEachIndexed
                        val url = (obj["url"] as? String)?.takeIf { it.startsWith("http") } ?: return@forEachIndexed
                        val langCode = (obj["lang"] as? String)?.takeIf { it.isNotBlank() } ?: "und"
                        val langName = iso6392ToDisplayLanguage(langCode)
                        val count = (langCounts[langCode] ?: 0) + 1
                        langCounts[langCode] = count
                        val rawLabel = (obj["label"] as? String)?.takeIf { it.isNotBlank() }
                        val displayLabel = rawLabel ?: if (count == 1) langName else "$langName #$count"
                        val id = obj["id"]?.toString()?.takeIf { it.isNotBlank() } ?: "osv3_${langCode}_$i"
                        val mimeType = when {
                            url.lowercase(Locale.US).contains(".vtt") -> MimeTypes.TEXT_VTT
                            url.lowercase(Locale.US).contains(".ass") || url.lowercase(Locale.US).contains(".ssa") -> MimeTypes.TEXT_SSA
                            else -> MimeTypes.APPLICATION_SUBRIP
                        }
                        add(
                            OnlineSubtitleResult(
                                id = id,
                                label = displayLabel,
                                language = langName,
                                languageCode = langCode,
                                downloadUrl = url,
                                provider = "OpenSubtitles v3",
                                mimeType = mimeType
                            )
                        )
                    }
                }
                val deviceLang = Locale.getDefault().displayLanguage
                rawList.sortedWith(
                    compareByDescending<OnlineSubtitleResult> {
                        it.language.equals(deviceLang, ignoreCase = true)
                    }.thenByDescending {
                        it.languageCode.equals("eng", ignoreCase = true)
                    }.thenByDescending {
                        it.languageCode.equals("ind", ignoreCase = true)
                    }.thenBy { it.language }
                )
            }.getOrDefault(emptyList())
        }

        fun detectSubtitleFormatFromContent(content: String, fallbackUrl: String): Pair<String, String> {
            val head = content.trimStart('\uFEFF', ' ', '\t', '\r', '\n').take(256)
            return when {
                head.startsWith("WEBVTT", ignoreCase = true) -> "vtt" to MimeTypes.TEXT_VTT
                head.contains("[Script Info]", ignoreCase = true) -> "ass" to MimeTypes.TEXT_SSA
                head.startsWith("<?xml", ignoreCase = true) || head.contains("<tt", ignoreCase = true) ->
                    "ttml" to MimeTypes.APPLICATION_TTML
                else -> {
                    val lower = fallbackUrl.lowercase(Locale.US).substringBefore("?")
                    when {
                        lower.endsWith(".vtt") -> "vtt" to MimeTypes.TEXT_VTT
                        lower.endsWith(".ass") || lower.endsWith(".ssa") -> "ass" to MimeTypes.TEXT_SSA
                        lower.endsWith(".ttml") || lower.endsWith(".xml") -> "ttml" to MimeTypes.APPLICATION_TTML
                        else -> "srt" to MimeTypes.APPLICATION_SUBRIP
                    }
                }
            }
        }
    }

    suspend fun searchMediaTitles(rawQuery: String): Result<List<OnlineMediaMatch>> = withContext(Dispatchers.IO) {
        runCatching {
            val query = rawQuery.trim()
            require(query.isNotBlank()) { "Enter a movie, show title, or IMDb ID (e.g. tt0111161)." }

            // Direct IMDb ID input support (e.g. tt1411697 or tt0944947:1:1)
            val imdbMatch = IMDB_ID_REGEX.matchEntire(query)
            if (imdbMatch != null) {
                val id = imdbMatch.groupValues[1]
                val hasEpisode = imdbMatch.groupValues[2].isNotBlank()
                return@runCatching listOf(
                    OnlineMediaMatch(
                        imdbId = id,
                        title = "IMDb $id",
                        year = null,
                        type = if (hasEpisode) "series" else "movie"
                    )
                )
            }

            val encoded = URLEncoder.encode(query, "UTF-8").replace("+", "%20")
            val movies = fetchCinemetaCatalog("$CINEMETA_BASE/catalog/movie/top/search=$encoded.json", "movie")
            val series = fetchCinemetaCatalog("$CINEMETA_BASE/catalog/series/top/search=$encoded.json", "series")
            val combined = (movies.take(8) + series.take(6)).distinctBy { "${it.type}_${it.imdbId}" }
            combined
        }
    }

    private fun fetchCinemetaCatalog(url: String, mediaType: String): List<OnlineMediaMatch> {
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyList()
                parseCinemetaCatalogJson(resp.body?.string().orEmpty(), mediaType)
            }
        }.getOrDefault(emptyList())
    }

    suspend fun fetchSubtitlesForMedia(
        match: OnlineMediaMatch,
        season: Int = 1,
        episode: Int = 1
    ): Result<List<OnlineSubtitleResult>> = withContext(Dispatchers.IO) {
        runCatching {
            val endpointId = if (match.type.equals("series", ignoreCase = true)) {
                "${match.imdbId}:${season.coerceAtLeast(1)}:${episode.coerceAtLeast(1)}"
            } else {
                match.imdbId
            }
            val typePath = if (match.type.equals("series", ignoreCase = true)) "series" else "movie"
            val url = "$OPENSUBTITLES_V3_BASE/subtitles/$typePath/$endpointId.json"

            val req = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .build()

            httpClient.newCall(req).execute().use { resp ->
                require(resp.isSuccessful) { "OpenSubtitles v3 returned HTTP ${resp.code}." }
                val body = resp.body?.string().orEmpty()
                parseOpenSubtitlesV3Json(body)
            }
        }
    }

    suspend fun downloadSubtitleToCache(
        context: Context,
        downloadUrl: String,
        displayName: String,
        headers: Map<String, String> = emptyMap()
    ): Result<ExternalSubtitleConfig> = withContext(Dispatchers.IO) {
        runCatching {
            val trimmedUrl = downloadUrl.trim()
            require(trimmedUrl.startsWith("http://") || trimmedUrl.startsWith("https://")) {
                "Enter a valid http:// or https:// subtitle URL."
            }

            val reqBuilder = Request.Builder()
                .url(trimmedUrl)
                .header("User-Agent", headers["User-Agent"] ?: USER_AGENT)
            headers.forEach { (k, v) ->
                if (!k.equals("User-Agent", ignoreCase = true)) {
                    reqBuilder.header(k, v)
                }
            }

            val rawBytes = httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                require(resp.isSuccessful) { "Failed to download subtitle (HTTP ${resp.code})." }
                resp.body?.bytes() ?: error("Empty subtitle response.")
            }
            require(rawBytes.isNotEmpty()) { "Subtitle file was empty." }

            // Transparently unpack .zip subtitle archives if returned by provider
            val unpackedBytes = if (rawBytes.size >= 4 &&
                rawBytes[0] == 0x50.toByte() &&
                rawBytes[1] == 0x4B.toByte() &&
                rawBytes[2] == 0x03.toByte() &&
                rawBytes[3] == 0x04.toByte()
            ) {
                extractSubtitleFromZip(rawBytes) ?: error("ZIP archive contained no supported subtitle file.")
            } else {
                rawBytes
            }

            val textPreview = String(unpackedBytes, Charsets.UTF_8)
            val (ext, mimeType) = detectSubtitleFormatFromContent(textPreview, trimmedUrl)

            val cacheDir = File(context.cacheDir, "subtitles").apply { mkdirs() }
            val safeName = "online_${System.currentTimeMillis()}_${displayName.hashCode().toUInt()}.$ext"
            val outFile = File(cacheDir, safeName)
            outFile.writeBytes(unpackedBytes)

            ExternalSubtitleConfig(
                uriString = Uri.fromFile(outFile).toString(),
                displayName = displayName.ifBlank { "Online Subtitles" },
                mimeType = mimeType
            )
        }
    }

    private fun extractSubtitleFromZip(zipBytes: ByteArray): ByteArray? {
        val supportedExts = listOf(".srt", ".vtt", ".ass", ".ssa", ".ttml")
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val lower = entry.name.lowercase(Locale.US)
                if (!entry.isDirectory && supportedExts.any { lower.endsWith(it) }) {
                    return zis.readBytes()
                }
                entry = zis.nextEntry
            }
        }
        return null
    }
}

private object SimpleJson {
    fun parse(input: String): Any? = Parser(input).parseValue()

    private class Parser(private val s: String) {
        private var pos = 0

        private fun skipWs() {
            while (pos < s.length && s[pos].isWhitespace()) pos++
        }

        fun parseValue(): Any? {
            skipWs()
            if (pos >= s.length) return null
            return when (s[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> { pos += 4; true }
                'f' -> { pos += 5; false }
                'n' -> { pos += 4; null }
                else -> parseNumber()
            }
        }

        private fun parseObject(): Map<String, Any?> {
            val map = linkedMapOf<String, Any?>()
            pos++ // '{'
            skipWs()
            if (pos < s.length && s[pos] == '}') {
                pos++
                return map
            }
            while (pos < s.length) {
                skipWs()
                val key = parseString()
                skipWs()
                if (pos < s.length && s[pos] == ':') pos++
                val value = parseValue()
                map[key] = value
                skipWs()
                if (pos < s.length && s[pos] == ',') {
                    pos++
                } else {
                    if (pos < s.length && s[pos] == '}') pos++
                    break
                }
            }
            return map
        }

        private fun parseArray(): List<Any?> {
            val list = mutableListOf<Any?>()
            pos++ // '['
            skipWs()
            if (pos < s.length && s[pos] == ']') {
                pos++
                return list
            }
            while (pos < s.length) {
                list.add(parseValue())
                skipWs()
                if (pos < s.length && s[pos] == ',') {
                    pos++
                } else {
                    if (pos < s.length && s[pos] == ']') pos++
                    break
                }
            }
            return list
        }

        private fun parseString(): String {
            pos++ // opening '"'
            val sb = StringBuilder()
            while (pos < s.length) {
                val c = s[pos++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> if (pos < s.length) {
                        when (val esc = s[pos++]) {
                            '"', '\\', '/' -> sb.append(esc)
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> if (pos + 4 <= s.length) {
                                val code = s.substring(pos, pos + 4).toIntOrNull(16)
                                if (code != null) sb.append(code.toChar())
                                pos += 4
                            }
                            else -> sb.append(esc)
                        }
                    }
                    else -> sb.append(c)
                }
            }
            return sb.toString()
        }

        private fun parseNumber(): String {
            val start = pos
            while (pos < s.length && s[pos] in "0123456789+-.eE") pos++
            return s.substring(start, pos)
        }
    }
}
