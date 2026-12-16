package com.saurav.pixelmusic.data.network.lyrics

import com.google.gson.Gson
import com.saurav.pixelmusic.utils.HttpStatusException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Client interface for interacting with the LRCLIB API.
 */
interface LrcLibApiService {

    /**
     * Busca la letra de una canción utilizando sus metadatos.
     * @param trackName El nombre de la canción.
     * @param artistName El nombre del artista.
     * @param albumName El nombre del álbum.
     * @param duration La duración de la canción en segundos.
     * @return Una instancia de LrcLibResponse si se encuentra, o null.
     */
    suspend fun getLyrics(
        trackName: String,
        artistName: String,
        albumName: String,
        duration: Int
    ): LrcLibResponse?

    /**
     * Search for lyrics using flexible query parameters.
     * At least one of q or trackName should be provided.
     * @param query General search query (can include title, artist, or lyrics fragment).
     * @param trackName The name of the track.
     * @param artistName The name of the artist (optional filter).
     * @param albumName The name of the album (optional filter).
     * @return An array of LrcLibResponse objects.
     */
    suspend fun searchLyrics(
        query: String? = null,
        trackName: String? = null,
        artistName: String? = null,
        albumName: String? = null
    ): Array<LrcLibResponse>?
}

class OkHttpLrcLibApiService(
    private val okHttpClient: OkHttpClient,
    private val gson: Gson = Gson()
) : LrcLibApiService {

    override suspend fun getLyrics(
        trackName: String,
        artistName: String,
        albumName: String,
        duration: Int
    ): LrcLibResponse? = withContext(Dispatchers.IO) {
        val url = "https://lrclib.net/api/get".toHttpUrl().newBuilder()
            .addQueryParameter("track_name", trackName)
            .addQueryParameter("artist_name", artistName)
            .addQueryParameter("album_name", albumName)
            .addQueryParameter("duration", duration.toString())
            .build()
        val request = Request.Builder().url(url).get().build()
        okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw HttpStatusException(response.code, response.message)
            }
            val body = response.body?.string().orEmpty()
            if (body.isBlank()) null else gson.fromJson(body, LrcLibResponse::class.java)
        }
    }

    override suspend fun searchLyrics(
        query: String?,
        trackName: String?,
        artistName: String?,
        albumName: String?
    ): Array<LrcLibResponse>? = withContext(Dispatchers.IO) {
        val urlBuilder = "https://lrclib.net/api/search".toHttpUrl().newBuilder()
        if (query != null) urlBuilder.addQueryParameter("q", query)
        if (trackName != null) urlBuilder.addQueryParameter("track_name", trackName)
        if (artistName != null) urlBuilder.addQueryParameter("artist_name", artistName)
        if (albumName != null) urlBuilder.addQueryParameter("album_name", albumName)
        val request = Request.Builder().url(urlBuilder.build()).get().build()
        okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw HttpStatusException(response.code, response.message)
            }
            val body = response.body?.string().orEmpty()
            if (body.isBlank()) null else gson.fromJson(body, Array<LrcLibResponse>::class.java)
        }
    }
}
