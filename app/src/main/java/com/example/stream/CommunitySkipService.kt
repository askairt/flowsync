package com.example.stream

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder

/**
 * Optional tier-2 Skip Intro source: AniSkip / IntroDB style community timestamps for a series
 * episode (`SxxExx`). Best-effort only — any network or parse failure returns null so the UI falls
 * back to exact chapters or the user's configurable quick-skip button.
 */
object CommunitySkipService {

    data class OpeningWindow(val startMs: Long, val endMs: Long)

    suspend fun fetchOpeningWindow(
        client: OkHttpClient,
        seriesTitle: String,
        season: Int,
        episode: Int
    ): OpeningWindow? = withContext(Dispatchers.IO) {
        runCatching {
            val query = URLEncoder.encode(seriesTitle, Charsets.UTF_8.name())
            val jikanUrl = "https://api.jikan.moe/v4/anime?q=$query&limit=1&type=tv"
            val malId = getJson(client, jikanUrl)
                ?.optJSONArray("data")
                ?.optJSONObject(0)
                ?.optInt("mal_id", 0)
                ?.takeIf { it > 0 }
                ?: return@runCatching null
            // AniSkip's episode API keys on absolute episode number for most long-running shows.
            val skipUrl =
                "https://api.aniskip.com/v2/skip/$malId/episode/$episode" +
                    "?types[]=op&types[]=ed&types[]=mixed-op&types[]=mixed-ed&episodeLength=0"
            val results = getJson(client, skipUrl)?.optJSONArray("results") ?: return@runCatching null
            for (i in 0 until results.length()) {
                val item = results.optJSONObject(i) ?: continue
                val type = item.optString("skipType")
                if (type != "op" && type != "mixed-op") continue
                val interval = item.optJSONObject("interval") ?: continue
                val startSec = interval.optDouble("startTime", -1.0)
                val endSec = interval.optDouble("endTime", -1.0)
                if (startSec >= 0.0 && endSec > startSec) {
                    return@runCatching OpeningWindow(
                        startMs = (startSec * 1000.0).toLong(),
                        endMs = (endSec * 1000.0).toLong()
                    )
                }
            }
            null
        }.getOrNull()
    }

    private fun getJson(client: OkHttpClient, url: String): JSONObject? {
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("User-Agent", "FlowSync/1.8 (Android)")
            .build()
        client.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val body = resp.body?.string().orEmpty()
            if (body.isBlank()) return null
            return JSONObject(body)
        }
    }
}
