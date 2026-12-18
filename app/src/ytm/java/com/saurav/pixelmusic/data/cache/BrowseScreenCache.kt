package com.saurav.pixelmusic.data.cache

import android.content.Context
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonElement
import com.google.gson.TypeAdapter
import com.google.gson.TypeAdapterFactory
import com.google.gson.reflect.TypeToken
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter
import com.saurav.pixelmusic.presentation.screens.MoodSectionData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import saurav.shru.pixelmusic.innertube.YouTube
import saurav.shru.pixelmusic.innertube.models.AlbumItem
import saurav.shru.pixelmusic.innertube.models.ArtistItem
import saurav.shru.pixelmusic.innertube.models.PlaylistItem
import saurav.shru.pixelmusic.innertube.models.SongItem
import saurav.shru.pixelmusic.innertube.models.YTItem
import saurav.shru.pixelmusic.innertube.pages.ChartsPage
import timber.log.Timber
import com.saurav.pixelmusic.data.image.ThumbnailPrefetcher
import java.io.File
import java.lang.reflect.Type
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Persistent memory + disk cache for YTM browse screens (Podcasts, Charts, New Releases,
 * Moods & Genres, and Mood Detail) so content loads once and stays cached across navigations
 * and app restarts until the user explicitly triggers pull-to-refresh.
 */
object BrowseScreenCache {

    // v2: v1 files were written before YouTube$* keep rules, with obfuscated field names;
    // reading them crashes, so start a fresh directory.
    private const val CACHE_DIR_NAME = "browse_screen_cache_v3"

    private val gson: Gson by lazy {
        GsonBuilder()
            .registerTypeAdapterFactory(YTItemTypeAdapterFactory())
            .create()
    }

    @Volatile
    private var podcastsMemory: YouTube.PodcastsPage? = null
    private val chartsMemory = ConcurrentHashMap<String, ChartsPage>()
    private val newReleasesMemory = ConcurrentHashMap<String, List<AlbumItem>>()
    private val moodsAndGenresMemory = ConcurrentHashMap<String, List<YouTube.MoodsAndGenresSection>>()
    private val moodDetailMemory = ConcurrentHashMap<String, List<MoodSectionData>>()

    private fun regionAuthKey(): String {
        val gl = YouTube.locale.gl?.uppercase(Locale.US)?.takeIf { it.isNotBlank() } ?: "AUTO"
        val auth = if (YouTube.hasLoginCookie()) "auth" else "anon"
        return "v3_${gl}_${auth}"
    }

    fun clearRegionMemory() {
        newReleasesMemory.clear()
        moodsAndGenresMemory.clear()
        moodDetailMemory.clear()
    }

    private fun cacheFile(context: Context, key: String): File {
        val dir = File(context.cacheDir, CACHE_DIR_NAME)
        if (!dir.exists()) dir.mkdirs()
        val safeName = key.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(120)
        return File(dir, "$safeName.json")
    }

    // ---- Podcasts ----

    fun peekPodcasts(): YouTube.PodcastsPage? = podcastsMemory

    suspend fun getPodcasts(context: Context): YouTube.PodcastsPage? {
        podcastsMemory?.let { return it }
        return withContext(Dispatchers.IO) {
            try {
                val file = cacheFile(context, "podcasts")
                if (!file.exists()) return@withContext null
                gson.fromJson(file.readText(), YouTube.PodcastsPage::class.java)?.also {
                    podcastsMemory = it
                }
            } catch (e: Exception) {
                Timber.w(e, "Failed to read podcasts cache")
                null
            }
        }
    }

    suspend fun putPodcasts(context: Context, page: YouTube.PodcastsPage) {
        podcastsMemory = page
        withContext(Dispatchers.IO) {
            try {
                cacheFile(context, "podcasts").writeText(gson.toJson(page))
            } catch (e: Exception) {
                Timber.w(e, "Failed to write podcasts cache")
            }
        }
    }

    // ---- Charts ----

    private fun chartsKey(countryCode: String?): String = "charts_${countryCode ?: "GLOBAL"}"

    fun peekCharts(countryCode: String?): ChartsPage? = chartsMemory[chartsKey(countryCode)]

    suspend fun getCharts(context: Context, countryCode: String?): ChartsPage? {
        val key = chartsKey(countryCode)
        chartsMemory[key]?.let { return it }
        return withContext(Dispatchers.IO) {
            try {
                val file = cacheFile(context, key)
                if (!file.exists()) return@withContext null
                gson.fromJson(file.readText(), ChartsPage::class.java)?.also {
                    chartsMemory[key] = it
                }
            } catch (e: Exception) {
                Timber.w(e, "Failed to read charts cache for $key")
                null
            }
        }
    }

    suspend fun putCharts(context: Context, countryCode: String?, page: ChartsPage) {
        val key = chartsKey(countryCode)
        chartsMemory[key] = page
        withContext(Dispatchers.IO) {
            try {
                cacheFile(context, key).writeText(gson.toJson(page))
            } catch (e: Exception) {
                Timber.w(e, "Failed to write charts cache for $key")
            }
        }
    }

    // ---- New Releases ----

    private fun newReleasesKey(): String = "new_releases_${regionAuthKey()}"

    fun peekNewReleases(): List<AlbumItem>? = newReleasesMemory[newReleasesKey()]

    suspend fun getNewReleases(context: Context): List<AlbumItem>? {
        val key = newReleasesKey()
        newReleasesMemory[key]?.let { return it }
        return withContext(Dispatchers.IO) {
            try {
                val file = cacheFile(context, key)
                if (!file.exists()) return@withContext null
                val type = object : TypeToken<List<AlbumItem>>() {}.type
                val list: List<AlbumItem>? = gson.fromJson(file.readText(), type)
                list?.takeIf { it.isNotEmpty() }?.also { newReleasesMemory[key] = it }
            } catch (e: Exception) {
                Timber.w(e, "Failed to read new releases cache")
                null
            }
        }
    }

    suspend fun putNewReleases(context: Context, albums: List<AlbumItem>) {
        val key = newReleasesKey()
        newReleasesMemory[key] = albums
        withContext(Dispatchers.IO) {
            try {
                cacheFile(context, key).writeText(gson.toJson(albums))
            } catch (e: Exception) {
                Timber.w(e, "Failed to write new releases cache")
            }
        }
    }

    // ---- Moods & Genres ----

    private fun moodsAndGenresKey(): String = "moods_and_genres_${regionAuthKey()}"

    fun peekMoodsAndGenres(): List<YouTube.MoodsAndGenresSection>? = moodsAndGenresMemory[moodsAndGenresKey()]

    suspend fun getMoodsAndGenres(context: Context): List<YouTube.MoodsAndGenresSection>? {
        val key = moodsAndGenresKey()
        moodsAndGenresMemory[key]?.let { return it }
        return withContext(Dispatchers.IO) {
            try {
                val file = cacheFile(context, key)
                if (!file.exists()) return@withContext null
                val type = object : TypeToken<List<YouTube.MoodsAndGenresSection>>() {}.type
                val list: List<YouTube.MoodsAndGenresSection>? = gson.fromJson(file.readText(), type)
                list?.takeIf { it.isNotEmpty() }?.also { moodsAndGenresMemory[key] = it }
            } catch (e: Exception) {
                Timber.w(e, "Failed to read moods & genres cache")
                null
            }
        }
    }

    suspend fun putMoodsAndGenres(context: Context, sections: List<YouTube.MoodsAndGenresSection>) {
        val key = moodsAndGenresKey()
        moodsAndGenresMemory[key] = sections
        withContext(Dispatchers.IO) {
            try {
                cacheFile(context, key).writeText(gson.toJson(sections))
            } catch (e: Exception) {
                Timber.w(e, "Failed to write moods & genres cache")
            }
        }
    }

    // ---- Mood Detail ----

    private fun moodDetailKey(cacheKey: String): String = "mood_detail_${regionAuthKey()}_${cacheKey.hashCode()}"

    fun peekMoodDetail(cacheKey: String): List<MoodSectionData>? = moodDetailMemory[moodDetailKey(cacheKey)]

    suspend fun getMoodDetail(context: Context, cacheKey: String): List<MoodSectionData>? {
        val key = moodDetailKey(cacheKey)
        moodDetailMemory[key]?.let { return it }
        return withContext(Dispatchers.IO) {
            try {
                val file = cacheFile(context, key)
                if (!file.exists()) return@withContext null
                val type = object : TypeToken<List<MoodSectionData>>() {}.type
                val list: List<MoodSectionData>? = gson.fromJson(file.readText(), type)
                list?.takeIf { it.isNotEmpty() }?.also { moodDetailMemory[key] = it }
            } catch (e: Exception) {
                Timber.w(e, "Failed to read mood detail cache")
                null
            }
        }
    }

    suspend fun putMoodDetail(context: Context, cacheKey: String, sections: List<MoodSectionData>) {
        val key = moodDetailKey(cacheKey)
        moodDetailMemory[key] = sections
        withContext(Dispatchers.IO) {
            try {
                cacheFile(context, key).writeText(gson.toJson(sections))
            } catch (e: Exception) {
                Timber.w(e, "Failed to write mood detail cache")
            }
        }
    }

    /**
     * Hydrates cached browse screens into RAM at app startup and prefetches their artwork
     * into Coil so Charts, New Releases, Moods & Genres, and Podcasts open instantaneously.
     */
    suspend fun prewarm(context: Context, thumbnailPrefetcher: ThumbnailPrefetcher) {
        val appCtx = context.applicationContext
        val deviceCountry = Locale.getDefault().country.uppercase(Locale.US).takeIf { it.isNotBlank() }
        val urls = mutableListOf<String?>()

        runCatching {
            getNewReleases(appCtx)?.take(12)?.forEach { urls.add(it.thumbnail) }
        }
        runCatching {
            val charts = getCharts(appCtx, "IN")
                ?: deviceCountry?.let { getCharts(appCtx, it) }
                ?: getCharts(appCtx, null)
            charts?.sections?.take(2)?.forEach { sec ->
                sec.items.take(8).forEach { urls.add(it.thumbnail) }
            }
        }
        runCatching {
            val podcasts = getPodcasts(appCtx)
            podcasts?.savedShows?.take(8)?.forEach { urls.add(it.thumbnail) }
            podcasts?.browseSections?.take(2)?.forEach { sec ->
                sec.items.take(6).forEach { urls.add(it.thumbnail) }
            }
        }
        runCatching {
            getMoodsAndGenres(appCtx)
        }
        if (urls.isNotEmpty()) {
            thumbnailPrefetcher.prefetchUrls(urls, maxCount = 24)
        }
    }

    private class YTItemTypeAdapterFactory : TypeAdapterFactory {
        @Suppress("UNCHECKED_CAST")
        override fun <T> create(gson: Gson, type: TypeToken<T>): TypeAdapter<T>? {
            if (type.rawType != YTItem::class.java) return null
            val elementAdapter = gson.getAdapter(JsonElement::class.java)
            val songDelegate = gson.getDelegateAdapter(this, TypeToken.get(SongItem::class.java))
            val albumDelegate = gson.getDelegateAdapter(this, TypeToken.get(AlbumItem::class.java))
            val artistDelegate = gson.getDelegateAdapter(this, TypeToken.get(ArtistItem::class.java))
            val playlistDelegate = gson.getDelegateAdapter(this, TypeToken.get(PlaylistItem::class.java))

            return object : TypeAdapter<YTItem>() {
                override fun write(out: JsonWriter, value: YTItem?) {
                    if (value == null) {
                        out.nullValue()
                        return
                    }
                    val obj = when (value) {
                        is SongItem -> songDelegate.toJsonTree(value).asJsonObject.apply { addProperty("_yt_type", "song") }
                        is AlbumItem -> albumDelegate.toJsonTree(value).asJsonObject.apply { addProperty("_yt_type", "album") }
                        is ArtistItem -> artistDelegate.toJsonTree(value).asJsonObject.apply { addProperty("_yt_type", "artist") }
                        is PlaylistItem -> playlistDelegate.toJsonTree(value).asJsonObject.apply { addProperty("_yt_type", "playlist") }
                    }
                    elementAdapter.write(out, obj)
                }

                override fun read(reader: JsonReader): YTItem? {
                    val elem = elementAdapter.read(reader)
                    if (!elem.isJsonObject) return null
                    val obj = elem.asJsonObject
                    val typeTag = obj.get("_yt_type")?.takeIf { it.isJsonPrimitive }?.asString ?: return null
                    return when (typeTag) {
                        "song" -> songDelegate.fromJsonTree(obj)
                        "album" -> albumDelegate.fromJsonTree(obj)
                        "artist" -> artistDelegate.fromJsonTree(obj)
                        "playlist" -> playlistDelegate.fromJsonTree(obj)
                        else -> null
                    }
                }
            } as TypeAdapter<T>
        }
    }
}
