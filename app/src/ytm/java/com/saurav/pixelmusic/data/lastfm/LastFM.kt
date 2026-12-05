package com.saurav.pixelmusic.data.lastfm

import com.saurav.pixelmusic.data.lastfm.models.Authentication
import com.saurav.pixelmusic.data.lastfm.models.LastFmError
import com.saurav.pixelmusic.data.lastfm.models.TokenResponse
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.*
import io.ktor.client.request.forms.FormDataContent
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json
import java.security.MessageDigest

object LastFM {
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
            defaultRequest { url("https://ws.audioscrobbler.com/2.0/") }
            expectSuccess = false
        }
    }

    private fun Map<String, String>.apiSig(secret: String): String {
        val sorted = toSortedMap()
        val toHash = sorted.entries.joinToString("") { it.key + it.value } + secret
        val digest = MessageDigest.getInstance("MD5").digest(toHash.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun HttpRequestBuilder.lastfmParams(
        method: String,
        apiKey: String,
        secret: String,
        sessionKey: String? = null,
        extra: Map<String, String> = emptyMap(),
        format: String = "json"
    ) {
        userAgent("PixelMusic (https://github.com/Saurav-02/PixelMusic)")
        val paramsForSig = mutableMapOf(
            "method" to method,
            "api_key" to apiKey
        ).apply {
            sessionKey?.let { put("sk", it) }
            putAll(extra)
        }
        val apiSig = paramsForSig.apiSig(secret)
        
        setBody(FormDataContent(Parameters.build {
            paramsForSig.forEach { (k, v) -> append(k, v) }
            append("api_sig", apiSig)
            append("format", format)
        }))
    }

    private fun HttpRequestBuilder.lastfmQueryParams(
        method: String,
        apiKey: String,
        secret: String,
        extra: Map<String, String> = emptyMap(),
        format: String = "json"
    ) {
        userAgent("PixelMusic (https://github.com/Saurav-02/PixelMusic)")
        val paramsForSig = mutableMapOf(
            "method" to method,
            "api_key" to apiKey
        ).apply {
            putAll(extra)
        }
        val apiSig = paramsForSig.apiSig(secret)
        url {
            paramsForSig.forEach { (k, v) -> parameters.append(k, v) }
            parameters.append("api_sig", apiSig)
            parameters.append("format", format)
        }
    }

    suspend fun getToken() = runCatching {
        val response = client.get {
            lastfmQueryParams(
                method = "auth.getToken",
                apiKey = API_KEY,
                secret = SECRET
            )
        }
        val responseText = response.bodyAsText()
        if (responseText.contains("\"error\"")) {
            val error = json.decodeFromString<LastFmError>(responseText)
            throw LastFmException(error.error, error.message)
        }
        json.decodeFromString<TokenResponse>(responseText)
    }

    suspend fun getSession(token: String) = runCatching {
        val response = client.get {
            lastfmQueryParams(
                method = "auth.getSession",
                apiKey = API_KEY,
                secret = SECRET,
                extra = mapOf("token" to token)
            )
        }
        val responseText = response.bodyAsText()
        if (responseText.contains("\"error\"")) {
            val error = json.decodeFromString<LastFmError>(responseText)
            throw LastFmException(error.error, error.message)
        }
        json.decodeFromString<Authentication>(responseText)
    }

    fun getAuthUrl(token: String): String {
        return "https://www.last.fm/api/auth/?api_key=$API_KEY&token=$token"
    }

    class LastFmException(val code: Int, val rawMessage: String) : Exception("[Error $code] $rawMessage") {
        override fun toString(): String = "LastFmException(code=$code, message=$rawMessage)"
    }

    suspend fun updateNowPlaying(
        artist: String, track: String,
        album: String? = null, trackNumber: Int? = null, duration: Int? = null
    ) = runCatching {
        val sk = sessionKey?.takeIf { it.isNotBlank() } ?: return@runCatching
        val response = client.post {
            lastfmParams(
                method = "track.updateNowPlaying",
                apiKey = API_KEY,
                secret = SECRET,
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
        val responseText = response.bodyAsText()
        if (responseText.contains("\"error\"")) {
            val error = json.decodeFromString<LastFmError>(responseText)
            throw LastFmException(error.error, error.message)
        }
    }

    suspend fun scrobble(
        artist: String, track: String, timestamp: Long,
        album: String? = null, trackNumber: Int? = null, duration: Int? = null
    ) = runCatching {
        val sk = sessionKey?.takeIf { it.isNotBlank() } ?: return@runCatching
        val response = client.post {
            lastfmParams(
                method = "track.scrobble",
                apiKey = API_KEY,
                secret = SECRET,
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
        val responseText = response.bodyAsText()
        if (responseText.contains("\"error\"")) {
            val error = json.decodeFromString<LastFmError>(responseText)
            throw LastFmException(error.error, error.message)
        }
    }

    suspend fun get(method: String, params: Map<String, String>): Result<String> = runCatching {
        val errorRegex = Regex("\"error\"\\s*:\\s*\\d+")
        val sk = sessionKey?.takeIf { it.isNotBlank() }
        val useSignedUserQuery = sk != null && method.startsWith("user.", ignoreCase = true)

        suspend fun execute(withSession: Boolean): String {
            val responseText = client.get {
                if (withSession && sk != null) {
                    userAgent("PixelMusic (https://github.com/Saurav-02/PixelMusic)")
                    val paramsForSig = mutableMapOf(
                        "method" to method,
                        "api_key" to API_KEY,
                        "sk" to sk
                    ).apply { putAll(params) }
                    val apiSig = paramsForSig.apiSig(SECRET)
                    url {
                        paramsForSig.forEach { (k, v) -> parameters.append(k, v) }
                        parameters.append("api_sig", apiSig)
                        parameters.append("format", "json")
                    }
                } else {
                    userAgent("PixelMusic (https://github.com/Saurav-02/PixelMusic)")
                    url {
                        parameters.append("method", method)
                        parameters.append("api_key", API_KEY)
                        parameters.append("format", "json")
                        params.forEach { (k, v) ->
                            parameters.append(k, v)
                        }
                    }
                }
            }.bodyAsText()

            if (errorRegex.containsMatchIn(responseText)) {
                val error = json.decodeFromString<LastFmError>(responseText)
                throw LastFmException(error.error, error.message)
            }
            return responseText
        }

        if (useSignedUserQuery) {
            try {
                execute(withSession = true)
            } catch (e: LastFmException) {
                // Retry unsigned for public endpoints if session/signature fails
                if (e.code in listOf(4, 9, 10, 13)) {
                    execute(withSession = false)
                } else {
                    throw e
                }
            }
        } else {
            execute(withSession = false)
        }
    }

    const val DEFAULT_API_KEY = "ffb648875fdb97a786630e887320dcd7"
    const val DEFAULT_SECRET = "eb27ad1aca46257cbf18f0f663b0a38d"

    private var API_KEY = DEFAULT_API_KEY
    private var SECRET = DEFAULT_SECRET

    fun initialize(apiKey: String, secret: String) {
        API_KEY = apiKey.ifBlank { DEFAULT_API_KEY }
        SECRET = secret.ifBlank { DEFAULT_SECRET }
    }

    fun isInitialized(): Boolean = API_KEY.isNotEmpty() && SECRET.isNotEmpty()

    const val DEFAULT_SCROBBLE_DELAY_PERCENT = 0.5f
    const val DEFAULT_SCROBBLE_MIN_SONG_DURATION = 30
    const val DEFAULT_SCROBBLE_DELAY_SECONDS = 180
}
