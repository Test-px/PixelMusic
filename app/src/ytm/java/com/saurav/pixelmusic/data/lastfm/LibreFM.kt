package com.saurav.pixelmusic.data.lastfm

import com.saurav.pixelmusic.data.lastfm.models.Authentication
import com.saurav.pixelmusic.data.lastfm.models.LastFmError
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.request.forms.FormDataContent
import io.ktor.client.statement.bodyAsText
import io.ktor.http.Parameters
import io.ktor.http.userAgent
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json
import java.security.MessageDigest

/**
 * Libre.fm Audioscrobbler 2.0 API client.
 * Supports auth.getMobileSession (via authToken), track.updateNowPlaying,
 * track.scrobble, track.love, and track.unlove.
 */
object LibreFM {
    private const val API_URL = "https://libre.fm/2.0/"
    private const val CLIENT_API_KEY = "pixelmusic_librefm_client_key_01"
    private const val CLIENT_SECRET = "pixelmusic_librefm_secret_key_01"

    @Volatile
    var sessionKey: String? = null

    private val json = Json {
        isLenient = true
        ignoreUnknownKeys = true
    }

    private val client by lazy {
        HttpClient(OkHttp) {
            install(ContentNegotiation) {
                json(json)
            }
            defaultRequest { url(API_URL) }
            expectSuccess = false
        }
    }

    private fun md5(input: String): String {
        val digest = MessageDigest.getInstance("MD5").digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun Map<String, String>.apiSig(secret: String): String {
        val sorted = toSortedMap()
        val toHash = sorted.entries.joinToString("") { it.key + it.value } + secret
        return md5(toHash)
    }

    private fun HttpRequestBuilder.librefmParams(
        method: String,
        sessionKey: String? = null,
        extra: Map<String, String> = emptyMap(),
        format: String = "json"
    ) {
        userAgent("PixelMusic (https://github.com/PixelMusicApp/PixelMusic)")
        val paramsForSig = mutableMapOf(
            "method" to method,
            "api_key" to CLIENT_API_KEY
        ).apply {
            sessionKey?.let { put("sk", it) }
            putAll(extra)
        }
        val apiSig = paramsForSig.apiSig(CLIENT_SECRET)

        setBody(FormDataContent(Parameters.build {
            paramsForSig.forEach { (k, v) -> append(k, v) }
            append("api_sig", apiSig)
            append("format", format)
        }))
    }

    class LibreFmException(val code: Int, val rawMessage: String) : Exception("[Error $code] $rawMessage") {
        override fun toString(): String = "LibreFmException(code=$code, message=$rawMessage)"
    }

    private fun checkError(responseText: String) {
        if (responseText.contains("\"error\"")) {
            val error = runCatching { json.decodeFromString<LastFmError>(responseText) }.getOrNull()
            if (error != null) {
                throw LibreFmException(error.error, error.message)
            }
        }
    }

    suspend fun getMobileSession(username: String, password: String): Result<Authentication> = runCatching {
        val trimmedUser = username.trim()
        require(trimmedUser.isNotBlank()) { "Username is required" }
        require(password.isNotEmpty()) { "Password is required" }

        val passwordHash = md5(password)
        suspend fun attempt(userForToken: String): Authentication {
            val authToken = md5(userForToken + passwordHash)
            val response = client.post {
                librefmParams(
                    method = "auth.getMobileSession",
                    extra = mapOf(
                        "username" to trimmedUser,
                        "authToken" to authToken
                    )
                )
            }
            val responseText = response.bodyAsText()
            checkError(responseText)
            return json.decodeFromString<Authentication>(responseText)
        }

        try {
            attempt(trimmedUser)
        } catch (e: LibreFmException) {
            val lower = trimmedUser.lowercase()
            if (e.code == 4 && lower != trimmedUser) {
                attempt(lower)
            } else {
                throw e
            }
        }
    }

    suspend fun updateNowPlaying(
        artist: String,
        track: String,
        album: String? = null,
        trackNumber: Int? = null,
        duration: Int? = null
    ) = runCatching {
        val sk = sessionKey?.takeIf { it.isNotBlank() } ?: return@runCatching
        val response = client.post {
            librefmParams(
                method = "track.updateNowPlaying",
                sessionKey = sk,
                extra = buildMap {
                    put("artist", artist)
                    put("track", track)
                    album?.takeIf { it.isNotBlank() }?.let { put("album", it) }
                    trackNumber?.takeIf { it > 0 }?.let { put("trackNumber", it.toString()) }
                    duration?.takeIf { it > 0 }?.let { put("duration", it.toString()) }
                }
            )
        }
        checkError(response.bodyAsText())
    }

    suspend fun scrobble(
        artist: String,
        track: String,
        timestamp: Long,
        album: String? = null,
        trackNumber: Int? = null,
        duration: Int? = null
    ) = runCatching {
        val sk = sessionKey?.takeIf { it.isNotBlank() } ?: return@runCatching
        val response = client.post {
            librefmParams(
                method = "track.scrobble",
                sessionKey = sk,
                extra = buildMap {
                    put("artist[0]", artist)
                    put("track[0]", track)
                    put("timestamp[0]", timestamp.toString())
                    album?.takeIf { it.isNotBlank() }?.let { put("album[0]", it) }
                    trackNumber?.takeIf { it > 0 }?.let { put("trackNumber[0]", it.toString()) }
                    duration?.takeIf { it > 0 }?.let { put("duration[0]", it.toString()) }
                }
            )
        }
        checkError(response.bodyAsText())
    }

    suspend fun loveTrack(artist: String, track: String) = runCatching {
        val sk = sessionKey?.takeIf { it.isNotBlank() } ?: return@runCatching
        val response = client.post {
            librefmParams(
                method = "track.love",
                sessionKey = sk,
                extra = mapOf(
                    "artist" to artist,
                    "track" to track
                )
            )
        }
        checkError(response.bodyAsText())
    }

    suspend fun unloveTrack(artist: String, track: String) = runCatching {
        val sk = sessionKey?.takeIf { it.isNotBlank() } ?: return@runCatching
        val response = client.post {
            librefmParams(
                method = "track.unlove",
                sessionKey = sk,
                extra = mapOf(
                    "artist" to artist,
                    "track" to track
                )
            )
        }
        checkError(response.bodyAsText())
    }
}
