package com.saurav.pixelmusic.data.cache

import android.content.Context
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonDeserializationContext
import com.google.gson.JsonDeserializer
import com.google.gson.JsonElement
import com.google.gson.JsonParseException
import com.google.gson.JsonSerializationContext
import com.google.gson.JsonSerializer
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
            .registerTypeAdapter(YTItem::class.java, ExploreYTItemTypeAdapter())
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
                        val safeSections = parsed.sections?.filterNotNull().orEmpty()
                        val safeAlbums = parsed.albums?.filterNotNull().orEmpty()
                        if (safeSections.isNotEmpty()) homePageSections = safeSections
                        if (safeAlbums.isNotEmpty()) newReleaseAlbums = safeAlbums
                        if (parsed.charts != null) {
                            chartsPage = parsed.charts
                            chartsCache["IN"] = parsed.charts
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
                            if (!k.isNullOrBlank() && v != null && v.sections.isNotEmpty()) {
                                moodCache[k] = v
                            }
                        }
                        parsed.trending?.forEach { (k, v) ->
                            if (!k.isNullOrBlank() && v != null && v.tracks.isNotEmpty()) {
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

    private class ExploreYTItemTypeAdapter : JsonSerializer<YTItem>, JsonDeserializer<YTItem> {
        override fun serialize(src: YTItem, typeOfSrc: Type, context: JsonSerializationContext): JsonElement {
            val obj = context.serialize(src).asJsonObject
            val typeName = when (src) {
                is SongItem -> "SongItem"
                is AlbumItem -> "AlbumItem"
                is PlaylistItem -> "PlaylistItem"
                is ArtistItem -> "ArtistItem"
            }
            obj.addProperty("type", typeName)
            return obj
        }

        override fun deserialize(json: JsonElement, typeOfT: Type, context: JsonDeserializationContext): YTItem {
            val obj = json.asJsonObject
            val type = obj.get("type").asString
            val clazz = when (type) {
                "SongItem" -> SongItem::class.java
                "AlbumItem" -> AlbumItem::class.java
                "PlaylistItem" -> PlaylistItem::class.java
                "ArtistItem" -> ArtistItem::class.java
                else -> throw JsonParseException("Unknown type: $type")
            }
            return context.deserialize(obj, clazz)
        }
    }
}
