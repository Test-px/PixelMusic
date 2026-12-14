package com.saurav.pixelmusic.data.cache

import android.content.Context
import com.saurav.pixelmusic.data.model.Song
import com.saurav.pixelmusic.presentation.model.RecentlyPlayedSongUiModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber

/**
 * Shared process-wide + disk-backed cache for YouTube Music listening history.
 * Hydrated during app startup so Home, Explore, and Recently Played render immediately
 * with prewarmed album art and only hit the network on first-ever load or manual pull-to-refresh.
 */
object YtmHistoryCache {

    private const val PREFS_NAME = "ytm_history_cache"
    private const val KEY_SONGS = "songs_json"

    private val _songsFlow = MutableStateFlow<List<Song>>(emptyList())
    val songsFlow: StateFlow<List<Song>> = _songsFlow.asStateFlow()

    @Volatile
    private var loaded: Boolean = false

    @Volatile
    private var hydratedFromDisk: Boolean = false

    fun hasLoaded(): Boolean = loaded

    fun peekSongs(): List<Song> = _songsFlow.value

    fun peekAsRecentlyPlayed(): List<RecentlyPlayedSongUiModel> {
        val songs = _songsFlow.value
        if (songs.isEmpty()) return emptyList()
        val now = System.currentTimeMillis()
        return songs.mapIndexed { idx, s ->
            RecentlyPlayedSongUiModel(
                song = s,
                lastPlayedTimestamp = now - (idx * 60_000L)
            )
        }
    }

    fun collectArtworkUrls(): List<String?> = _songsFlow.value.map { it.albumArtUriString }

    suspend fun hydrate(context: Context): List<Song> {
        if (hydratedFromDisk) return _songsFlow.value
        val restored = withContext(Dispatchers.IO) {
            try {
                val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val raw = prefs.getString(KEY_SONGS, null) ?: return@withContext emptyList<Song>()
                val arr = JSONArray(raw)
                val list = ArrayList<Song>(arr.length())
                for (i in 0 until arr.length()) {
                    list.add(songFromJson(arr.getJSONObject(i)))
                }
                list
            } catch (e: Exception) {
                Timber.tag("YtmHistoryCache").w(e, "Failed to hydrate YTM history cache")
                emptyList()
            }
        }
        hydratedFromDisk = true
        if (restored.isNotEmpty() && _songsFlow.value.isEmpty()) {
            _songsFlow.value = restored
            loaded = true
        }
        return _songsFlow.value
    }

    suspend fun save(context: Context, songs: List<Song>) {
        loaded = true
        hydratedFromDisk = true
        if (songs.isNotEmpty()) {
            _songsFlow.value = songs
            withContext(Dispatchers.IO) {
                try {
                    val arr = JSONArray()
                    songs.forEach { arr.put(songToJson(it)) }
                    context.applicationContext
                        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                        .edit()
                        .putString(KEY_SONGS, arr.toString())
                        .apply()
                } catch (e: Exception) {
                    Timber.tag("YtmHistoryCache").w(e, "Failed to save YTM history cache")
                }
            }
        }
    }

    fun markLoadedEmpty() {
        loaded = true
    }

    private fun songToJson(song: Song): JSONObject = JSONObject().apply {
        put("id", song.id)
        put("title", song.title)
        put("artist", song.artist)
        put("artistId", song.artistId)
        put("album", song.album)
        put("albumId", song.albumId)
        put("albumArtist", song.albumArtist ?: "")
        put("path", song.path)
        put("contentUriString", song.contentUriString)
        put("albumArtUriString", song.albumArtUriString ?: "")
        put("duration", song.duration)
        put("genre", song.genre ?: "")
        put("mimeType", song.mimeType ?: "")
        put("bitrate", song.bitrate ?: 0)
        put("sampleRate", song.sampleRate ?: 0)
        put("youtubeId", song.youtubeId ?: "")
        put("albumBrowseId", song.albumBrowseId ?: "")
    }

    private fun songFromJson(obj: JSONObject): Song = Song(
        id = obj.optString("id"),
        title = obj.optString("title"),
        artist = obj.optString("artist", ""),
        artistId = obj.optLong("artistId", 0L),
        album = obj.optString("album", ""),
        albumId = obj.optLong("albumId", 0L),
        albumArtist = obj.optString("albumArtist").takeIf { it.isNotBlank() },
        path = obj.optString("path", ""),
        contentUriString = obj.optString("contentUriString", ""),
        albumArtUriString = obj.optString("albumArtUriString").takeIf { it.isNotBlank() },
        duration = obj.optLong("duration", 0L),
        genre = obj.optString("genre").takeIf { it.isNotBlank() },
        mimeType = obj.optString("mimeType").takeIf { it.isNotBlank() },
        bitrate = obj.optInt("bitrate", 0),
        sampleRate = obj.optInt("sampleRate", 0),
        youtubeId = obj.optString("youtubeId").takeIf { it.isNotBlank() },
        albumBrowseId = obj.optString("albumBrowseId").takeIf { it.isNotBlank() }
    )
}
