package com.saurav.pixelmusic.lyrics.providers.lastwave

import com.saurav.pixelmusic.lyrics.providers.betterlyrics.TTMLParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Lastwave Lyrics API provider (https://clashgram.org).
 * Supports word-synced TTML, line-synced LRC, and LRCLIB-compatible /api/get lookups.
 */
object LastwaveLyrics {
    private const val BASE_URL = "https://clashgram.org"
    private const val USER_AGENT = "PixelMusic/4.5 (Android)"

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .callTimeout(12, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    suspend fun getLyrics(
        title: String,
        artist: String,
        durationSec: Int = -1,
        album: String? = null,
        youtubeId: String? = null,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanTitle = title.trim()
            val cleanArtist = artist.trim()
            require(cleanTitle.isNotBlank()) { "Empty title" }

            var plainFallback: String? = null

            // 1. Primary /v1/lyrics endpoint (supports TTML word-sync, LRC, and YouTube ID)
            val v1Url = "$BASE_URL/v1/lyrics".toHttpUrl().newBuilder().apply {
                addQueryParameter("title", cleanTitle)
                if (cleanArtist.isNotBlank()) addQueryParameter("artist", cleanArtist)
                if (!album.isNullOrBlank()) addQueryParameter("album", album.trim())
                if (durationSec > 0) addQueryParameter("duration", durationSec.toString())
                if (!youtubeId.isNullOrBlank() && youtubeId.length == 11) {
                    addQueryParameter("youtube_id", youtubeId)
                }
            }.build()

            fetchJson(v1Url.toString())?.let { json ->
                extractBestLyricsFromJson(json)?.let { (lyrics, isSynced) ->
                    if (isSynced) return@runCatching lyrics
                    if (plainFallback == null) plainFallback = lyrics
                }
            }

            // 2. LRCLIB-compatible /api/get endpoint
            val lrcUrl = "$BASE_URL/api/get".toHttpUrl().newBuilder().apply {
                addQueryParameter("track_name", cleanTitle)
                if (cleanArtist.isNotBlank()) addQueryParameter("artist_name", cleanArtist)
                if (!album.isNullOrBlank()) addQueryParameter("album_name", album.trim())
                if (durationSec > 0) addQueryParameter("duration", durationSec.toString())
            }.build()

            fetchJson(lrcUrl.toString())?.let { json ->
                extractBestLyricsFromJson(json)?.let { (lyrics, isSynced) ->
                    if (isSynced) return@runCatching lyrics
                    if (plainFallback == null) plainFallback = lyrics
                }
            }

            // 3. Full-text search fallback (/v1/search)
            val searchQuery = listOf(cleanTitle, cleanArtist).filter { it.isNotBlank() }.joinToString(" ")
            val searchUrl = "$BASE_URL/v1/search".toHttpUrl().newBuilder()
                .addQueryParameter("q", searchQuery)
                .build()

            fetchSearchCandidate(searchUrl.toString(), durationSec)?.let { candidate ->
                extractBestLyricsFromJson(candidate)?.let { (lyrics, isSynced) ->
                    if (isSynced) return@runCatching lyrics
                    if (plainFallback == null) plainFallback = lyrics
                }
            }

            plainFallback?.takeIf { it.isNotBlank() }
                ?: throw IllegalStateException("Lastwave Lyrics unavailable")
        }
    }

    private fun fetchJson(url: String): JSONObject? {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .build()
        return runCatching {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body?.string().orEmpty().trim()
                if (body.startsWith("{")) JSONObject(body) else null
            }
        }.getOrNull()
    }

    private fun fetchSearchCandidate(url: String, targetDurationSec: Int): JSONObject? {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .build()
        return runCatching {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body?.string().orEmpty().trim()
                val arr: JSONArray? = when {
                    body.startsWith("[") -> JSONArray(body)
                    body.startsWith("{") -> {
                        val obj = JSONObject(body)
                        obj.optJSONArray("results") ?: obj.optJSONArray("tracks") ?: obj.optJSONArray("data")
                    }
                    else -> null
                }
                if (arr == null || arr.length() == 0) return@use null
                var best: JSONObject? = null
                var bestDiff = Int.MAX_VALUE
                for (i in 0 until minOf(arr.length(), 8)) {
                    val item = arr.optJSONObject(i) ?: continue
                    val dur = item.optInt("duration", -1).takeIf { it > 0 }
                        ?: (item.optLong("duration_ms", -1L) / 1000L).toInt().takeIf { it > 0 }
                        ?: -1
                    val diff = if (targetDurationSec > 0 && dur > 0) kotlin.math.abs(dur - targetDurationSec) else 0
                    if (best == null || diff < bestDiff) {
                        best = item
                        bestDiff = diff
                    }
                }
                best
            }
        }.getOrNull()
    }

    private fun extractBestLyricsFromJson(root: JSONObject): Pair<String, Boolean>? {
        val obj = root.optJSONObject("data") ?: root.optJSONObject("lyrics") ?: root

        val ttml = obj.optString("ttml").takeIf { it.isNotBlank() && it != "null" }
        if (ttml != null) {
            val converted = runCatching {
                val lines = TTMLParser.parseTTML(ttml)
                if (lines.isNotEmpty()) TTMLParser.toLRC(lines) else null
            }.getOrNull()
            if (!converted.isNullOrBlank()) return converted to true
        }

        val synced = listOf("syncedLyrics", "synced_lyrics", "lrc", "synced")
            .firstNotNullOfOrNull { key ->
                obj.optString(key).takeIf { it.isNotBlank() && it != "null" }
            }
        if (synced != null) return synced to true

        val plain = listOf("plainLyrics", "plain_lyrics", "plain", "text")
            .firstNotNullOfOrNull { key ->
                obj.optString(key).takeIf { it.isNotBlank() && it != "null" }
            }
        if (plain != null) return plain to false

        return null
    }
}
