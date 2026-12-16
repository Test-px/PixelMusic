package com.saurav.pixelmusic.data.lastfm

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.http.userAgent
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.concurrent.ConcurrentHashMap

/**
 * ListenBrainz (and compatible server) API client.
 * Supports token validation, playing_now (with return_msid), single listen submission,
 * clearing playing_now, MusicBrainz metadata lookup, and recording love/unlove feedback.
 */
object ListenBrainz {
    const val DEFAULT_SERVER_URL = "https://api.listenbrainz.org"
    private const val CLIENT_NAME = "PixelMusic"

    @Volatile
    var token: String? = null

    @Volatile
    var serverUrl: String = DEFAULT_SERVER_URL

    private val recordingMsidCache = ConcurrentHashMap<String, String>()
    private val recordingMbidCache = ConcurrentHashMap<String, String>()

    private val json = Json {
        isLenient = true
        ignoreUnknownKeys = true
    }

    private val client by lazy {
        HttpClient(OkHttp) {
            expectSuccess = false
        }
    }

    private fun normalizeBaseUrl(rawUrl: String?): String {
        val cleaned = rawUrl?.trim()?.trimEnd('/').orEmpty()
        return if (cleaned.startsWith("http://") || cleaned.startsWith("https://")) {
            cleaned
        } else if (cleaned.isNotBlank()) {
            "https://$cleaned"
        } else {
            DEFAULT_SERVER_URL
        }
    }

    private fun trackCacheKey(artist: String, track: String): String =
        "${artist.trim().lowercase()}||${track.trim().lowercase()}"

    private fun buildTrackMetadataJson(
        artist: String,
        track: String,
        album: String?,
        durationMs: Long?
    ): JsonObject = buildJsonObject {
        put("artist_name", artist)
        put("track_name", track)
        album?.takeIf { it.isNotBlank() }?.let { put("release_name", it) }
        put("additional_info", buildJsonObject {
            put("media_player", CLIENT_NAME)
            put("submission_client", CLIENT_NAME)
            durationMs?.takeIf { it > 0L }?.let { put("duration_ms", it) }
        })
    }

    suspend fun validateToken(
        userToken: String,
        baseUrl: String = DEFAULT_SERVER_URL
    ): Result<String> = runCatching {
        val cleanToken = userToken.trim()
        require(cleanToken.isNotBlank()) { "User token is required" }
        val base = normalizeBaseUrl(baseUrl)

        val response = client.get("$base/1/validate-token") {
            userAgent("PixelMusic (https://github.com/PixelMusicApp/PixelMusic)")
            header(HttpHeaders.Authorization, "Token $cleanToken")
        }
        val body = response.bodyAsText()
        val obj = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
        val valid = obj?.get("valid")?.jsonPrimitive?.booleanOrNull == true
        val username = obj?.get("user_name")?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (response.status.isSuccess() && valid && username.isNotBlank()) {
            username
        } else {
            val message = obj?.get("message")?.jsonPrimitive?.contentOrNull
                ?: obj?.get("error")?.jsonPrimitive?.contentOrNull
                ?: "Invalid ListenBrainz token (HTTP ${response.status.value})"
            throw IllegalArgumentException(message)
        }
    }

    suspend fun updateNowPlaying(
        artist: String,
        track: String,
        album: String? = null,
        durationMs: Long? = null
    ) = runCatching {
        val tk = token?.takeIf { it.isNotBlank() } ?: return@runCatching
        val base = normalizeBaseUrl(serverUrl)
        val payload = buildJsonObject {
            put("listen_type", "playing_now")
            put("payload", buildJsonArray {
                add(buildJsonObject {
                    put("track_metadata", buildTrackMetadataJson(artist, track, album, durationMs))
                })
            })
        }

        val response = client.post("$base/1/submit-listens") {
            userAgent("PixelMusic (https://github.com/PixelMusicApp/PixelMusic)")
            header(HttpHeaders.Authorization, "Token $tk")
            parameter("return_msid", "true")
            contentType(ContentType.Application.Json)
            setBody(payload.toString())
        }
        val body = response.bodyAsText()
        if (!response.status.isSuccess()) {
            throw IllegalStateException("ListenBrainz playing_now failed (HTTP ${response.status.value}): $body")
        }
        val obj = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
        val msid = obj?.get("recording_msid")?.jsonPrimitive?.contentOrNull
            ?: obj?.get("payload")?.let { el ->
                runCatching { el.jsonObject["recording_msid"]?.jsonPrimitive?.contentOrNull }.getOrNull()
            }
        if (!msid.isNullOrBlank()) {
            if (recordingMsidCache.size > 200) recordingMsidCache.clear()
            recordingMsidCache[trackCacheKey(artist, track)] = msid
        }
    }

    suspend fun clearNowPlaying() = runCatching {
        val tk = token?.takeIf { it.isNotBlank() } ?: return@runCatching
        val base = normalizeBaseUrl(serverUrl)
        val payload = buildJsonObject {
            put("client", CLIENT_NAME)
        }
        client.post("$base/1/playing-now/delete") {
            userAgent("PixelMusic (https://github.com/PixelMusicApp/PixelMusic)")
            header(HttpHeaders.Authorization, "Token $tk")
            contentType(ContentType.Application.Json)
            setBody(payload.toString())
        }
    }

    suspend fun scrobble(
        artist: String,
        track: String,
        timestampSec: Long,
        album: String? = null,
        durationMs: Long? = null
    ) = runCatching {
        val tk = token?.takeIf { it.isNotBlank() } ?: return@runCatching
        val base = normalizeBaseUrl(serverUrl)
        val payload = buildJsonObject {
            put("listen_type", "single")
            put("payload", buildJsonArray {
                add(buildJsonObject {
                    put("listened_at", timestampSec)
                    put("track_metadata", buildTrackMetadataJson(artist, track, album, durationMs))
                })
            })
        }

        val response = client.post("$base/1/submit-listens") {
            userAgent("PixelMusic (https://github.com/PixelMusicApp/PixelMusic)")
            header(HttpHeaders.Authorization, "Token $tk")
            contentType(ContentType.Application.Json)
            setBody(payload.toString())
        }
        if (!response.status.isSuccess()) {
            throw IllegalStateException("ListenBrainz scrobble failed (HTTP ${response.status.value}): ${response.bodyAsText()}")
        }
    }

    suspend fun lookupRecordingMbid(
        artist: String,
        track: String,
        album: String? = null
    ): String? {
        val key = trackCacheKey(artist, track)
        recordingMbidCache[key]?.let { return it }

        val base = normalizeBaseUrl(serverUrl)
        val response = runCatching {
            client.get("$base/1/metadata/lookup/") {
                userAgent("PixelMusic (https://github.com/PixelMusicApp/PixelMusic)")
                parameter("artist_name", artist)
                parameter("recording_name", track)
                album?.takeIf { it.isNotBlank() }?.let { parameter("release_name", it) }
            }
        }.getOrNull() ?: return null

        if (!response.status.isSuccess()) return null
        val body = runCatching { response.bodyAsText() }.getOrNull().orEmpty()
        val mbid = runCatching {
            json.parseToJsonElement(body).jsonObject["recording_mbid"]?.jsonPrimitive?.contentOrNull
        }.getOrNull()?.takeIf { it.isNotBlank() }

        if (mbid != null) {
            if (recordingMbidCache.size > 200) recordingMbidCache.clear()
            recordingMbidCache[key] = mbid
        }
        return mbid
    }

    suspend fun submitFeedback(
        artist: String,
        track: String,
        album: String? = null,
        loved: Boolean
    ) = runCatching {
        val tk = token?.takeIf { it.isNotBlank() } ?: return@runCatching
        val base = normalizeBaseUrl(serverUrl)
        val key = trackCacheKey(artist, track)
        val mbid = lookupRecordingMbid(artist, track, album)
        val msid = recordingMsidCache[key]

        if (mbid == null && msid == null) {
            return@runCatching
        }

        val payload = buildJsonObject {
            mbid?.let { put("recording_mbid", it) }
            msid?.let { put("recording_msid", it) }
            put("score", if (loved) 1 else 0)
        }

        val response = client.post("$base/1/feedback/recording-feedback") {
            userAgent("PixelMusic (https://github.com/PixelMusicApp/PixelMusic)")
            header(HttpHeaders.Authorization, "Token $tk")
            contentType(ContentType.Application.Json)
            setBody(payload.toString())
        }
        if (!response.status.isSuccess()) {
            throw IllegalStateException("ListenBrainz feedback failed (HTTP ${response.status.value}): ${response.bodyAsText()}")
        }
    }
}
