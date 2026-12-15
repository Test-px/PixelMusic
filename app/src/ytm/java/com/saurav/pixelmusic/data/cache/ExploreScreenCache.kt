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
import com.saurav.pixelmusic.presentation.viewmodel.DailyCachedMoodEntry
import com.saurav.pixelmusic.presentation.viewmodel.DailyCachedTrendingEntry
import com.saurav.pixelmusic.presentation.viewmodel.ExploreCacheModel
import com.saurav.pixelmusic.presentation.viewmodel.ExploreDailyCacheModel
import com.saurav.pixelmusic.presentation.viewmodel.ExploreUiState
import com.saurav.pixelmusic.presentation.viewmodel.TrendingPlatform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import saurav.shru.pixelmusic.innertube.YouTube
import saurav.shru.pixelmusic.innertube.models.AlbumItem
import saurav.shru.pixelmusic.innertube.models.ArtistItem
import saurav.shru.pixelmusic.innertube.models.PlaylistItem
import saurav.shru.pixelmusic.innertube.models.SongItem
import saurav.shru.pixelmusic.innertube.models.YTItem
import saurav.shru.pixelmusic.innertube.pages.ChartsPage
import saurav.shru.pixelmusic.innertube.pages.HomePage
import timber.log.Timber
import java.io.File
import java.lang.reflect.Type
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Process-wide memory + disk cache for ExploreScreen.
 * Hydrated during app startup so navigating to Explore renders immediately on frame 1
 * with prewarmed album art and zero automatic network reloads until manual pull-to-refresh.
 */
object ExploreScreenCache {

    private val gson: Gson by lazy {
        GsonBuilder()
            .registerTypeAdapterFactory(ExploreYTItemTypeAdapterFactory())
            .create()
    }

    @Volatile
    var isHydrated: Boolean = false
        private set

    @Volatile
    var homePageSections: List<HomePage.Section> = emptyList()

    @Volatile
    var homePageContinuation: String? = null

    @Volatile
    var newReleaseAlbums: List<AlbumItem> = emptyList()

    @Volatile
    var chartsPage: ChartsPage? = null

    @Volatile
    var moodsAndGenresSections: List<YouTube.MoodsAndGenresSection> = emptyList()

    @Volatile
    var videoSpotlightItems: List<SongItem> = emptyList()

    @Volatile
    var podcastPlaylists: List<PlaylistItem> = emptyList()

    val moodCache = ConcurrentHashMap<String, DailyCachedMoodEntry>()
    val chartsCache = ConcurrentHashMap<String, ChartsPage>()
    val trendingCache = ConcurrentHashMap<String, DailyCachedTrendingEntry>()

    fun hasMainData(): Boolean =
        homePageSections.isNotEmpty() || newReleaseAlbums.isNotEmpty() || chartsPage != null

    fun buildInitialUiState(): ExploreUiState {
        val defaultMood = "Feel good"
        val defaultPlatform = TrendingPlatform.APPLE_MUSIC
        val regionCode = "IN"
        val regionName = "India"
        val cachedMood = moodCache[defaultMood]?.sections.orEmpty()
        val trendKey = "${defaultPlatform.name}_$regionCode"
        val cachedTrend = trendingCache[trendKey]?.tracks.orEmpty()
        val hasMain = hasMainData()

        return ExploreUiState(
            isLoading = !hasMain,
            homePageSections = homePageSections,
            homePageContinuation = homePageContinuation,
            newReleaseAlbums = newReleaseAlbums,
            chartsPage = chartsPage,
            selectedMood = defaultMood,
            moodSections = cachedMood,
            moodsAndGenresSections = moodsAndGenresSections,
            selectedChartCountryName = regionName,
            selectedChartCountryCode = regionCode,
            selectedTrendingPlatform = defaultPlatform,
            trendingTracks = cachedTrend,
            trendingRegionLabel = regionName,
            videoSpotlightItems = videoSpotlightItems,
            podcastPlaylists = podcastPlaylists
        )
    }

    suspend fun hydrate(context: Context): List<String?> {
        if (isHydrated && hasMainData()) {
            return collectArtworkUrls()
        }
        withContext(Dispatchers.IO) {
            val appCtx = context.applicationContext
            // 1. Main explore cache
            try {
                val mainFile = File(appCtx.cacheDir, "explore_cache.json")
                if (mainFile.exists()) {
                    val parsed = gson.fromJson(mainFile.readText(), ExploreCacheModel::class.java)
                    if (parsed != null && parsed.cacheVersion == ExploreCacheModel.CURRENT_CACHE_VERSION) {
                        val safeSections = parsed.sections
                            ?.filterNotNull()
                            ?.map { sec -> sec.copy(items = sec.items.filterIsInstance<YTItem>()) }
                            ?.filter { it.items.isNotEmpty() }
                            .orEmpty()
                        val safeAlbums = parsed.albums?.filterNotNull().orEmpty()
                        if (safeSections.isNotEmpty()) homePageSections = safeSections
                        if (safeAlbums.isNotEmpty()) newReleaseAlbums = safeAlbums
                        if (parsed.charts != null) {
                            val safeCharts = parsed.charts.copy(
                                sections = parsed.charts.sections.map { sec ->
                                    sec.copy(items = sec.items.filterIsInstance<YTItem>())
                                }
                            )
                            chartsPage = safeCharts
                            chartsCache["IN"] = safeCharts
                        }
                        if (parsed.continuation != null) {
                            homePageContinuation = parsed.continuation
                        }
                    }
                }
            } catch (e: Exception) {
                Timber.tag("ExploreScreenCache").w(e, "Failed to hydrate explore_cache.json")
            }

            // 2. Daily mood & trending cache
            try {
                val dailyFile = File(appCtx.cacheDir, "explore_daily_cache.json")
                if (dailyFile.exists()) {
                    val parsed = gson.fromJson(dailyFile.readText(), ExploreDailyCacheModel::class.java)
                    if (parsed != null && parsed.cacheVersion == ExploreDailyCacheModel.CURRENT_CACHE_VERSION) {
                        parsed.moods?.forEach { (k, v) ->
                            if (!k.isNullOrBlank() && v.sections.isNotEmpty()) {
                                moodCache[k] = v
                            }
                        }
                        parsed.trending?.forEach { (k, v) ->
                            if (!k.isNullOrBlank() && v.tracks.isNotEmpty()) {
                                trendingCache[k] = v
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                Timber.tag("ExploreScreenCache").w(e, "Failed to hydrate explore_daily_cache.json")
            }

            // 3. Also pull cached moods & genres if BrowseScreenCache has them
            if (moodsAndGenresSections.isEmpty()) {
                BrowseScreenCache.getMoodsAndGenres(appCtx)?.let {
                    moodsAndGenresSections = it
                }
            }
        }
        isHydrated = true
        return collectArtworkUrls()
    }

    fun updateMemoryFromState(state: ExploreUiState) {
        isHydrated = true
        if (state.homePageSections.isNotEmpty()) homePageSections = state.homePageSections
        if (state.homePageContinuation != null) homePageContinuation = state.homePageContinuation
        if (state.newReleaseAlbums.isNotEmpty()) newReleaseAlbums = state.newReleaseAlbums
        if (state.chartsPage != null) chartsPage = state.chartsPage
        if (state.moodsAndGenresSections.isNotEmpty()) moodsAndGenresSections = state.moodsAndGenresSections
        if (state.videoSpotlightItems.isNotEmpty()) videoSpotlightItems = state.videoSpotlightItems
        if (state.podcastPlaylists.isNotEmpty()) podcastPlaylists = state.podcastPlaylists
    }

    suspend fun persistMain(context: Context, state: ExploreUiState) {
        updateMemoryFromState(state)
        withContext(Dispatchers.IO) {
            try {
                val cache = ExploreCacheModel(
                    sections = state.homePageSections,
                    albums = state.newReleaseAlbums,
                    charts = state.chartsPage,
                    continuation = state.homePageContinuation,
                    timestamp = System.currentTimeMillis(),
                    cacheVersion = ExploreCacheModel.CURRENT_CACHE_VERSION
                )
                File(context.applicationContext.cacheDir, "explore_cache.json")
                    .writeText(gson.toJson(cache))
            } catch (e: Exception) {
                Timber.tag("ExploreScreenCache").w(e, "Failed to persist explore_cache.json")
            }
        }
    }

    suspend fun persistDaily(context: Context) {
        withContext(Dispatchers.IO) {
            try {
                val model = ExploreDailyCacheModel(
                    moods = HashMap(moodCache),
                    trending = HashMap(trendingCache),
                    cacheVersion = ExploreDailyCacheModel.CURRENT_CACHE_VERSION
                )
                File(context.applicationContext.cacheDir, "explore_daily_cache.json")
                    .writeText(gson.toJson(model))
            } catch (e: Exception) {
                Timber.tag("ExploreScreenCache").w(e, "Failed to persist explore_daily_cache.json")
            }
        }
    }

    fun collectArtworkUrls(): List<String?> = buildList {
        homePageSections.take(4).forEach { section ->
            section.items.take(8).forEach { add(it.thumbnail) }
        }
        newReleaseAlbums.take(10).forEach { add(it.thumbnail) }
        chartsPage?.sections?.take(2)?.forEach { section ->
            section.items.take(8).forEach { add(it.thumbnail) }
        }
        moodCache["Feel good"]?.sections?.take(2)?.forEach { section ->
            section.items.take(6).forEach { add(it.thumbnail) }
        }
        val regionCode = Locale.getDefault().country.uppercase(Locale.US).ifBlank { "IN" }
        val defaultTrend = trendingCache["${TrendingPlatform.APPLE_MUSIC.name}_IN"]
            ?: trendingCache["${TrendingPlatform.APPLE_MUSIC.name}_$regionCode"]
        defaultTrend?.tracks?.take(10)?.forEach { add(it.artworkUrl) }
    }

    private class ExploreYTItemTypeAdapterFactory : TypeAdapterFactory {
        @Suppress("UNCHECKED_CAST")
        override fun <T> create(gson: Gson, type: TypeToken<T>): TypeAdapter<T>? {
            if (type.rawType != YTItem::class.java) return null
            val elementAdapter = gson.getAdapter(JsonElement::class.java)
            val songDelegate = gson.getDelegateAdapter(this, TypeToken.get(SongItem::class.java))
            val albumDelegate = gson.getDelegateAdapter(this, TypeToken.get(AlbumItem::class.java))
            val playlistDelegate = gson.getDelegateAdapter(this, TypeToken.get(PlaylistItem::class.java))
            val artistDelegate = gson.getDelegateAdapter(this, TypeToken.get(ArtistItem::class.java))

            return object : TypeAdapter<YTItem>() {
                override fun write(out: JsonWriter, value: YTItem?) {
                    if (value == null) {
                        out.nullValue()
                        return
                    }
                    val obj = when (value) {
                        is SongItem -> songDelegate.toJsonTree(value).asJsonObject.apply { addProperty("type", "SongItem") }
                        is AlbumItem -> albumDelegate.toJsonTree(value).asJsonObject.apply { addProperty("type", "AlbumItem") }
                        is PlaylistItem -> playlistDelegate.toJsonTree(value).asJsonObject.apply { addProperty("type", "PlaylistItem") }
                        is ArtistItem -> artistDelegate.toJsonTree(value).asJsonObject.apply { addProperty("type", "ArtistItem") }
                    }
                    elementAdapter.write(out, obj)
                }

                override fun read(reader: JsonReader): YTItem? {
                    val elem = elementAdapter.read(reader)
                    if (!elem.isJsonObject) return null
                    val obj = elem.asJsonObject
                    val typeName = obj.get("type")?.takeIf { it.isJsonPrimitive }?.asString ?: return null
                    return when (typeName) {
                        "SongItem" -> songDelegate.fromJsonTree(obj)
                        "AlbumItem" -> albumDelegate.fromJsonTree(obj)
                        "PlaylistItem" -> playlistDelegate.fromJsonTree(obj)
                        "ArtistItem" -> artistDelegate.fromJsonTree(obj)
                        else -> null
                    }
                }
            } as TypeAdapter<T>
        }
    }
}
