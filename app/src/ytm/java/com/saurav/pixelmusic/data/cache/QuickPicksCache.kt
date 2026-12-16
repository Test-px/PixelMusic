package com.saurav.pixelmusic.data.cache

import android.content.Context
import com.saurav.pixelmusic.data.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber

/**
 * Process-wide memory + disk cache for Quick Picks.
 * Prewarmed during Application.onCreate() so Home, Explore, and QuickPicksAll render
 * instantly on frame 1 and only refresh when the user manually swipes down to refresh.
 */
object QuickPicksCache {

    private const val PREFS_NAME = "quick_picks_cache"
    private const val KEY_SONGS = "songs_json"
    private const val KEY_CATEGORIES = "categories_json"
    private const val KEY_CACHE_TIMESTAMP = "cache_timestamp"

    private val _songsFlow = MutableStateFlow<List<Song>>(emptyList())
    val songsFlow: StateFlow<List<Song>> = _songsFlow.asStateFlow()

    private val _categoriesFlow = MutableStateFlow<List<String>>(listOf("All"))
    val categoriesFlow: StateFlow<List<String>> = _categoriesFlow.asStateFlow()

    @Volatile
    var isHydrated: Boolean = false
        private set

    fun peekSongs(): List<Song> = _songsFlow.value

    fun peekCategories(): List<String> = _categoriesFlow.value

    suspend fun hydrate(context: Context): List<Song> {
        if (isHydrated && _songsFlow.value.isNotEmpty()) {
            return _songsFlow.value
        }
        val restored = withContext(Dispatchers.IO) {
            try {
                val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val songsJson = prefs.getString(KEY_SONGS, null) ?: return@withContext null
                val categoriesJson = prefs.getString(KEY_CATEGORIES, null)

                val songsArray = JSONArray(songsJson)
                val songs = ArrayList<Song>(songsArray.length())
                for (i in 0 until songsArray.length()) {
                    songs.add(songFromJson(songsArray.getJSONObject(i)))
                }

                val cats = if (categoriesJson != null) {
                    val catArray = JSONArray(categoriesJson)
                    ArrayList<String>(catArray.length()).apply {
                        for (i in 0 until catArray.length()) add(catArray.getString(i))
                    }
                } else {
                    emptyList()
                }
                songs to cats
            } catch (e: Exception) {
                Timber.tag("QuickPicksCache").w(e, "Failed to hydrate Quick Picks cache")
                null
            }
        }
        isHydrated = true
        if (restored != null) {
            if (restored.first.isNotEmpty() && _songsFlow.value.isEmpty()) {
                _songsFlow.value = restored.first
            }
            if (restored.second.isNotEmpty()) {
                _categoriesFlow.value = restored.second
            }
        }
        return _songsFlow.value
    }

    fun save(context: Context, songs: List<Song>, categories: List<String>) {
        isHydrated = true
        _songsFlow.value = songs
        if (categories.isNotEmpty()) {
            _categoriesFlow.value = categories
        }
        try {
            val songsArray = JSONArray()
            songs.forEach { songsArray.put(songToJson(it)) }
            val catArray = JSONArray()
            categories.forEach { catArray.put(it) }
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_SONGS, songsArray.toString())
                .putString(KEY_CATEGORIES, catArray.toString())
                .putLong(KEY_CACHE_TIMESTAMP, System.currentTimeMillis())
                .apply()
        } catch (e: Exception) {
            Timber.tag("QuickPicksCache").w(e, "Failed to save Quick Picks cache")
        }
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
