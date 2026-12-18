package com.saurav.pixelmusic.lyrics.providers.genius

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Genius.com public search + lyrics container scraper (plain lyrics fallback).
 */
object GeniusLyrics {
    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .callTimeout(12, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    private val NOISE_PARENS_REGEX = Regex(
        """\s*[\(\[](?:official\s*(?:music\s*)?(?:video|audio|lyric\s*video)|lyrics?|audio|hd|4k|hq|mv|remaster(?:ed)?|explicit|clean)[\)\]]""",
        RegexOption.IGNORE_CASE
    )
    private val LYRICS_CONTAINER_START = Regex(
        """<div[^>]*data-lyrics-container="true"[^>]*>""",
        RegexOption.IGNORE_CASE
    )
    private val HEADER_STRIP_REGEX = Regex(
        """<div[^>]*data-exclude-from-selection="true"[^>]*>.*?</div>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val BR_REGEX = Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE)
    private val BLOCK_END_REGEX = Regex("""</(?:p|div|li|h[1-6])>""", RegexOption.IGNORE_CASE)
    private val TAG_REGEX = Regex("""<[^>]+>""")
    private val MULTI_NEWLINE_REGEX = Regex("""\n{3,}""")

    suspend fun getLyrics(
        title: String,
        artist: String,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanTitle = title.replace(NOISE_PARENS_REGEX, "").trim()
            val cleanArtist = artist.substringBefore(",").substringBefore("&").trim()
            require(cleanTitle.isNotBlank()) { "Empty title" }

            val query = listOf(cleanTitle, cleanArtist).filter { it.isNotBlank() }.joinToString(" ")
            val searchUrl = "https://genius.com/api/search/multi".toHttpUrl().newBuilder()
                .addQueryParameter("per_page", "5")
                .addQueryParameter("q", query)
                .build()

            val songUrl = findBestSongUrl(searchUrl.toString(), cleanTitle, cleanArtist)
                ?: throw IllegalStateException("No Genius song match")

            val html = fetchPageHtml(songUrl)
                ?: throw IllegalStateException("Failed to fetch Genius page")

            val lyrics = extractLyricsFromHtml(html)
            if (lyrics.isBlank()) throw IllegalStateException("No lyrics extracted from Genius")
            lyrics
        }
    }

    private fun findBestSongUrl(url: String, targetTitle: String, targetArtist: String): String? {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .build()

        val body = client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            resp.body?.string().orEmpty()
        }
        if (body.isBlank()) return null

        val sections = JSONObject(body)
            .optJSONObject("response")
            ?.optJSONArray("sections") ?: return null

        val targetTitleNorm = normalize(targetTitle)
        val targetArtistNorm = normalize(targetArtist)

        var bestUrl: String? = null
        var bestScore = -1

        for (s in 0 until sections.length()) {
            val section = sections.optJSONObject(s) ?: continue
            val hits = section.optJSONArray("hits") ?: continue
            for (h in 0 until hits.length()) {
                val hit = hits.optJSONObject(h) ?: continue
                if (!hit.optString("type").equals("song", ignoreCase = true) &&
                    !hit.optString("index").equals("song", ignoreCase = true)
                ) continue
                val res = hit.optJSONObject("result") ?: continue
                val hitUrl = res.optString("url").takeIf { it.startsWith("https://genius.com/") } ?: continue
                val hitTitle = normalize(res.optString("title"))
                val hitArtist = normalize(
                    res.optString("artist_names").ifBlank {
                        res.optJSONObject("primary_artist")?.optString("name").orEmpty()
                    }
                )

                var score = 0
                if (hitTitle == targetTitleNorm) score += 60
                else if (hitTitle.contains(targetTitleNorm) || targetTitleNorm.contains(hitTitle)) score += 35

                if (targetArtistNorm.isNotBlank()) {
                    if (hitArtist == targetArtistNorm) score += 40
                    else if (hitArtist.contains(targetArtistNorm) || targetArtistNorm.contains(hitArtist)) score += 25
                }

                if (score >= 35 && score > bestScore) {
                    bestScore = score
                    bestUrl = hitUrl
                }
            }
        }
        return bestUrl
    }

    private fun fetchPageHtml(url: String): String? {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "text/html,application/xhtml+xml")
            .build()
        return client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            resp.body?.string()
        }
    }

    private fun extractLyricsFromHtml(html: String): String {
        val containers = mutableListOf<String>()
        for (match in LYRICS_CONTAINER_START.findAll(html)) {
            val startIdx = match.range.last + 1
            var depth = 1
            var pos = startIdx
            while (pos < html.length && depth > 0) {
                val nextOpen = html.indexOf("<div", pos, ignoreCase = true)
                val nextClose = html.indexOf("</div>", pos, ignoreCase = true)
                if (nextClose == -1) break
                if (nextOpen != -1 && nextOpen < nextClose) {
                    depth++
                    pos = nextOpen + 4
                } else {
                    depth--
                    if (depth == 0) {
                        containers.add(html.substring(startIdx, nextClose))
                    }
                    pos = nextClose + 6
                }
            }
        }
        if (containers.isEmpty()) return ""

        val cleaned = containers.joinToString("\n") { chunk ->
            chunk
                .replace(HEADER_STRIP_REGEX, "")
                .replace(BR_REGEX, "\n")
                .replace(BLOCK_END_REGEX, "\n")
                .replace(TAG_REGEX, "")
        }

        return decodeEntities(cleaned)
            .lines()
            .map { it.trim() }
            .joinToString("\n")
            .replace(MULTI_NEWLINE_REGEX, "\n\n")
            .trim()
    }

    private fun decodeEntities(text: String): String = text
        .replace("&amp;", "&")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&#x27;", "'")
        .replace("&apos;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&nbsp;", " ")
        .replace(Regex("&#(\\d+);")) { m ->
            m.groupValues[1].toIntOrNull()?.toChar()?.toString() ?: m.value
        }

    private fun normalize(s: String): String = s
        .lowercase(Locale.US)
        .replace(Regex("""[^\p{L}\p{N}\s]"""), " ")
        .replace(Regex("""\s+"""), " ")
        .trim()
}
