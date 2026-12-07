package com.saurav.pixelmusic.presentation.viewmodel

import android.os.SystemClock
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.saurav.pixelmusic.data.database.MusicDao
import com.saurav.pixelmusic.data.model.Song
import com.saurav.pixelmusic.data.preferences.PlaylistPreferencesRepository
import com.saurav.pixelmusic.data.remote.youtube.toNativeSong
import com.saurav.pixelmusic.data.repository.MusicRepository
import com.saurav.pixelmusic.edition.EditionHooks
import com.saurav.pixelmusic.presentation.components.SourceSyncBeacon
import com.saurav.pixelmusic.presentation.components.SyncSourceType
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import saurav.shru.pixelmusic.innertube.YouTube
import saurav.shru.pixelmusic.innertube.models.ArtistItem
import saurav.shru.pixelmusic.innertube.models.SongItem
import saurav.shru.pixelmusic.innertube.models.WatchEndpoint
import saurav.shru.pixelmusic.innertube.models.filterVideo
import timber.log.Timber
import javax.inject.Inject

enum class YtmArtistVariety(val label: String, val maxPerArtist: Int) {
    LOW("Low", 6),
    MEDIUM("Medium", 3),
    HIGH("High", 2)
}

enum class YtmMusicDiscovery(val label: String) {
    FAMILIAR("Familiar"),
    BLEND("Blend"),
    DISCOVER("Discover")
}

enum class YtmMixFilter(val label: String, val queryHint: String) {
    POPULAR("Popular", "popular top hits"),
    DEEP_CUTS("Deep cuts", "underrated deep cuts album track"),
    NEW_REASES("New releases", "new release latest 2025 2026"),
    PUMP_UP("Pump-up", "energetic workout pump up"),
    CHILL("Chill", "chill acoustic relaxing"),
    UPBEAT("Upbeat", "upbeat feel good"),
    DOWNBEAT("Downbeat", "sad slow melancholic"),
    FOCUS("Focus", "focus instrumental lo-fi")
}

@Immutable
sealed interface YtmMixSeedItem {
    val seedKey: String
    val displayTitle: String

    @Immutable
    data class ArtistSeed(
        val id: String,
        val name: String,
        val imageUrl: String?
    ) : YtmMixSeedItem {
        override val seedKey: String = "artist:$name"
        override val displayTitle: String = name
    }

    @Immutable
    data class SongSeed(
        val videoId: String,
        val title: String,
        val artist: String,
        val imageUrl: String?
    ) : YtmMixSeedItem {
        override val seedKey: String = "song:$videoId"
        override val displayTitle: String = title
    }

    @Immutable
    data class GenreSeed(
        val id: String,
        val name: String,
        val accentIndex: Int
    ) : YtmMixSeedItem {
        override val seedKey: String = "genre:$name"
        override val displayTitle: String = name
    }
}

data class YtmMixUiState(
    val step: Int = 0, // 0 = Pick music, 1 = Adjust
    val isLoadingSeeds: Boolean = true,
    val seedGridItems: List<YtmMixSeedItem> = emptyList(),
    val searchQuery: String = "",
    val isSearching: Boolean = false,
    val searchResults: List<YtmMixSeedItem> = emptyList(),
    val selectedSeeds: List<YtmMixSeedItem> = emptyList(),
    val artistVariety: YtmArtistVariety = YtmArtistVariety.MEDIUM,
    val musicDiscovery: YtmMusicDiscovery = YtmMusicDiscovery.BLEND,
    val selectedFilters: Set<YtmMixFilter> = emptySet(),
    val isGenerating: Boolean = false,
    val isGenerationSuccess: Boolean = false,
    val generationStatus: String = "Tuning your YouTube Music Mix…",
    val errorMessage: String? = null,
    val generatedPlaylistId: String? = null
)

@HiltViewModel
class YtmMixViewModel @Inject constructor(
    private val musicDao: MusicDao,
    private val musicRepository: MusicRepository,
    private val playlistPreferencesRepository: PlaylistPreferencesRepository,
    private val editionHooks: EditionHooks
) : ViewModel() {

    private val _uiState = MutableStateFlow(YtmMixUiState())
    val uiState: StateFlow<YtmMixUiState> = _uiState.asStateFlow()

    private var searchJob: Job? = null

    private val curatedGenres = listOf(
        "Indian film music",
        "Hindi film music",
        "Pop",
        "Lo-fi",
        "Hip-Hop",
        "Indie",
        "Punjabi",
        "Chill",
        "Rock",
        "Electronic"
    )

    init {
        loadInitialSeeds()
    }

    private fun loadInitialSeeds() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingSeeds = true) }
            val items = withContext(Dispatchers.IO) {
                val artists = runCatching {
                    musicRepository.getAllArtistsOnce()
                        .asSequence()
                        .filter { it.name.isNotBlank() && !it.name.equals("<unknown>", ignoreCase = true) }
                        .sortedByDescending { it.songCount }
                        .distinctBy { it.name.lowercase() }
                        .take(10)
                        .map { row ->
                            YtmMixSeedItem.ArtistSeed(
                                id = row.channelId?.takeIf { it.isNotBlank() } ?: row.name,
                                name = row.name,
                                imageUrl = row.effectiveImageUrl
                            )
                        }
                        .toList()
                }.getOrDefault(emptyList()).toMutableList()

                val songs = runCatching {
                    musicRepository.getRandomSongs(limit = 20)
                        .asSequence()
                        .filter { !it.youtubeId.isNullOrBlank() }
                        .distinctBy { it.youtubeId }
                        .take(8)
                        .map { row ->
                            YtmMixSeedItem.SongSeed(
                                videoId = row.youtubeId!!,
                                title = row.title,
                                artist = row.artist,
                                imageUrl = row.albumArtUriString
                            )
                        }
                        .toList()
                }.getOrDefault(emptyList()).toMutableList()

                if (artists.size < 6) {
                    val fetchedArtists = runCatching {
                        YouTube.search("popular music artists", YouTube.SearchFilter.FILTER_ARTIST)
                            .getOrNull()?.items?.filterIsInstance<ArtistItem>().orEmpty()
                    }.getOrDefault(emptyList())
                    for (item in fetchedArtists) {
                        if (artists.none { it.name.equals(item.title, ignoreCase = true) }) {
                            artists.add(
                                YtmMixSeedItem.ArtistSeed(
                                    id = item.id,
                                    name = item.title,
                                    imageUrl = item.thumbnail
                                )
                            )
                        }
                        if (artists.size >= 10) break
                    }
                }

                if (songs.size < 6) {
                    val fetchedSongs = runCatching {
                        YouTube.search("trending hits", YouTube.SearchFilter.FILTER_SONG)
                            .getOrNull()?.items?.filterIsInstance<SongItem>()?.filterVideo(true).orEmpty()
                    }.getOrDefault(emptyList())
                    for (item in fetchedSongs) {
                        if (songs.none { it.videoId == item.id }) {
                            songs.add(
                                YtmMixSeedItem.SongSeed(
                                    videoId = item.id,
                                    title = item.title,
                                    artist = item.artists.joinToString(", ") { it.name },
                                    imageUrl = item.thumbnail
                                )
                            )
                        }
                        if (songs.size >= 8) break
                    }
                }

                val genres = curatedGenres.mapIndexed { idx, g ->
                    YtmMixSeedItem.GenreSeed(id = "genre_$idx", name = g, accentIndex = idx)
                }

                // Interleave artists, songs, and genres in a 3-column rhythm matching YouTube Music
                val combined = mutableListOf<YtmMixSeedItem>()
                var aIdx = 0
                var sIdx = 0
                var gIdx = 0
                while (aIdx < artists.size || sIdx < songs.size || gIdx < genres.size) {
                    if (aIdx < artists.size) combined.add(artists[aIdx++])
                    if (sIdx < songs.size) combined.add(songs[sIdx++])
                    if (gIdx < genres.size && (combined.size % 3 == 2 || (aIdx >= artists.size && sIdx >= songs.size))) {
                        combined.add(genres[gIdx++])
                    } else if (aIdx < artists.size) {
                        combined.add(artists[aIdx++])
                    } else if (sIdx < songs.size) {
                        combined.add(songs[sIdx++])
                    }
                }
                combined
            }
            _uiState.update { it.copy(seedGridItems = items, isLoadingSeeds = false) }
        }
    }

    fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
        searchJob?.cancel()
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            _uiState.update { it.copy(isSearching = false, searchResults = emptyList()) }
            return
        }
        searchJob = viewModelScope.launch {
            delay(320L)
            _uiState.update { it.copy(isSearching = true) }
            val results = withContext(Dispatchers.IO) {
                coroutineScope {
                    val artistDeferred = async {
                        runCatching {
                            YouTube.search(trimmed, YouTube.SearchFilter.FILTER_ARTIST)
                                .getOrNull()?.items?.filterIsInstance<ArtistItem>().orEmpty()
                                .take(6)
                                .map { YtmMixSeedItem.ArtistSeed(it.id, it.title, it.thumbnail) }
                        }.getOrDefault(emptyList())
                    }
                    val songDeferred = async {
                        runCatching {
                            YouTube.search(trimmed, YouTube.SearchFilter.FILTER_SONG)
                                .getOrNull()?.items?.filterIsInstance<SongItem>()?.filterVideo(true).orEmpty()
                                .take(9)
                                .map {
                                    YtmMixSeedItem.SongSeed(
                                        videoId = it.id,
                                        title = it.title,
                                        artist = it.artists.joinToString(", ") { a -> a.name },
                                        imageUrl = it.thumbnail
                                    )
                                }
                        }.getOrDefault(emptyList())
                    }
                    val matchingGenres = curatedGenres
                        .filter { it.contains(trimmed, ignoreCase = true) }
                        .mapIndexed { idx, g -> YtmMixSeedItem.GenreSeed("search_genre_$idx", g, idx) }

                    val artists = artistDeferred.await()
                    val songs = songDeferred.await()
                    val merged = mutableListOf<YtmMixSeedItem>()
                    merged.addAll(artists)
                    merged.addAll(matchingGenres)
                    merged.addAll(songs)
                    if (merged.isEmpty()) {
                        merged.add(YtmMixSeedItem.GenreSeed("custom_$trimmed", trimmed, 0))
                    }
                    merged
                }
            }
            _uiState.update { it.copy(searchResults = results, isSearching = false) }
        }
    }

    fun toggleSeed(item: YtmMixSeedItem) {
        _uiState.update { state ->
            val exists = state.selectedSeeds.any { it.seedKey == item.seedKey }
            val updated = if (exists) {
                state.selectedSeeds.filterNot { it.seedKey == item.seedKey }
            } else {
                (state.selectedSeeds + item).takeLast(12)
            }
            state.copy(selectedSeeds = updated)
        }
    }

    fun goToAdjustStep() {
        _uiState.update { it.copy(step = 1, errorMessage = null) }
    }

    fun goToPickMusicStep() {
        _uiState.update { it.copy(step = 0, errorMessage = null) }
    }

    fun setArtistVariety(variety: YtmArtistVariety) {
        _uiState.update { it.copy(artistVariety = variety) }
    }

    fun setMusicDiscovery(discovery: YtmMusicDiscovery) {
        _uiState.update { it.copy(musicDiscovery = discovery) }
    }

    fun toggleFilter(filter: YtmMixFilter) {
        _uiState.update { state ->
            val updated = if (filter in state.selectedFilters) {
                state.selectedFilters - filter
            } else {
                state.selectedFilters + filter
            }
            state.copy(selectedFilters = updated)
        }
    }

    fun clearError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    fun clearGeneratedPlaylistId() {
        _uiState.update { it.copy(generatedPlaylistId = null) }
    }

    fun generateMix() {
        val state = _uiState.value
        if (state.isGenerating) return
        val seeds = state.selectedSeeds
        if (seeds.isEmpty()) {
            _uiState.update { it.copy(errorMessage = "Pick at least one artist, song, or genre first.") }
            return
        }

        viewModelScope.launch {
            val startedAt = SystemClock.elapsedRealtime()
            _uiState.update {
                it.copy(
                    isGenerating = true,
                    isGenerationSuccess = false,
                    errorMessage = null,
                    generationStatus = "Analyzing your selected artists & vibes…"
                )
            }
            try {
                val filterHints = state.selectedFilters.joinToString(" ") { it.queryHint }.trim()
                val targetCount = 28

                val knownLibraryVideoIds: Set<String> = withContext(Dispatchers.IO) {
                    runCatching {
                        musicRepository.getAllSongsOnce()
                            .mapNotNull { it.youtubeId?.takeIf { id -> id.isNotBlank() } }
                            .toSet()
                    }.getOrDefault(emptySet())
                }

                val candidatePool = mutableListOf<Song>()
                val semaphore = Semaphore(3)

                _uiState.update { it.copy(generationStatus = "Pulling tracks & radio mixes from YouTube Music…") }

                withContext(Dispatchers.IO) {
                    val jobs = seeds.map { seed ->
                        async {
                            semaphore.withPermit {
                                val seedSongs = mutableListOf<Song>()
                                when (seed) {
                                    is YtmMixSeedItem.ArtistSeed -> {
                                        val q = if (filterHints.isNotEmpty()) "${seed.name} $filterHints" else seed.name
                                        val searchRes = YouTube.search(q, YouTube.SearchFilter.FILTER_SONG).getOrNull()
                                        val topHits = searchRes?.items?.filterIsInstance<SongItem>()?.filterVideo(true).orEmpty()
                                        seedSongs.addAll(topHits.take(6).map { it.toNativeSong() })

                                        // Follow YouTube Music automix radio from the top seed track for discovery & variety
                                        val anchorId = topHits.firstOrNull()?.id
                                        if (anchorId != null && state.musicDiscovery != YtmMusicDiscovery.FAMILIAR) {
                                            val radio = YouTube.next(WatchEndpoint(videoId = anchorId), followAutomixPreview = true).getOrNull()
                                            radio?.items?.filterVideo(true)?.take(10)?.let { radioItems ->
                                                seedSongs.addAll(radioItems.map { it.toNativeSong() })
                                            }
                                        }
                                    }
                                    is YtmMixSeedItem.SongSeed -> {
                                        val radio = YouTube.next(WatchEndpoint(videoId = seed.videoId), followAutomixPreview = true).getOrNull()
                                        val radioSongs = radio?.items.orEmpty().filterVideo(true).map { it.toNativeSong() }
                                        seedSongs.addAll(radioSongs.take(12))
                                    }
                                    is YtmMixSeedItem.GenreSeed -> {
                                        val q = listOf(seed.name, filterHints, "music").filter { it.isNotBlank() }.joinToString(" ")
                                        val searchRes = YouTube.search(q, YouTube.SearchFilter.FILTER_SONG).getOrNull()
                                        val genreSongs = searchRes?.items?.filterIsInstance<SongItem>()?.filterVideo(true).orEmpty()
                                        seedSongs.addAll(genreSongs.take(12).map { it.toNativeSong() })
                                    }
                                }
                                synchronized(candidatePool) {
                                    candidatePool.addAll(seedSongs)
                                }
                            }
                        }
                    }
                    jobs.awaitAll()
                }

                // Rank & filter according to Discovery + Artist Variety
                val deduped = candidatePool
                    .filter { !it.youtubeId.isNullOrBlank() }
                    .distinctBy { it.youtubeId }

                if (deduped.isEmpty()) {
                    throw IllegalStateException("No playable tracks returned from YouTube Music. Try different seeds or filters.")
                }

                val discoverySorted = when (state.musicDiscovery) {
                    YtmMusicDiscovery.FAMILIAR -> deduped.sortedByDescending { song ->
                        val isSeedArtist = seeds.any { seed ->
                            seed is YtmMixSeedItem.ArtistSeed && song.artist.contains(seed.name, ignoreCase = true)
                        }
                        (if (song.youtubeId in knownLibraryVideoIds) 2 else 0) + (if (isSeedArtist) 2 else 0)
                    }
                    YtmMusicDiscovery.DISCOVER -> deduped.sortedBy { song ->
                        if (song.youtubeId in knownLibraryVideoIds) 1 else 0
                    }
                    YtmMusicDiscovery.BLEND -> {
                        val familiar = deduped.filter { it.youtubeId in knownLibraryVideoIds }.shuffled()
                        val fresh = deduped.filter { it.youtubeId !in knownLibraryVideoIds }.shuffled()
                        val interleaved = mutableListOf<Song>()
                        val maxLen = maxOf(familiar.size, fresh.size)
                        for (i in 0 until maxLen) {
                            if (i < familiar.size) interleaved.add(familiar[i])
                            if (i < fresh.size) interleaved.add(fresh[i])
                        }
                        interleaved
                    }
                }

                val maxPerArtist = state.artistVariety.maxPerArtist
                val artistCounts = HashMap<String, Int>()
                val finalSongs = mutableListOf<Song>()
                for (song in discoverySorted) {
                    val primaryArtist = song.artist.substringBefore(",").trim().lowercase()
                    val count = artistCounts[primaryArtist] ?: 0
                    if (count < maxPerArtist) {
                        finalSongs.add(song)
                        artistCounts[primaryArtist] = count + 1
                        if (finalSongs.size >= targetCount) break
                    }
                }
                if (finalSongs.size < 12) {
                    for (song in discoverySorted) {
                        if (finalSongs.none { it.youtubeId == song.youtubeId }) {
                            finalSongs.add(song)
                            if (finalSongs.size >= targetCount) break
                        }
                    }
                }

                _uiState.update { it.copy(generationStatus = "Saving your YouTube Music Mix…") }
                withContext(Dispatchers.IO) {
                    musicRepository.insertYoutubeSongs(finalSongs)
                }

                val titlePrefix = seeds.take(2).joinToString(" & ") { it.displayTitle }
                val baseTitle = if (seeds.size > 2) "$titlePrefix + Mix" else "$titlePrefix Mix"
                val songIds = finalSongs.map { "youtube_${it.youtubeId}" }
                val videoIds = finalSongs.mapNotNull { it.youtubeId?.takeIf { id -> id.isNotBlank() } }
                val coverUri = finalSongs.firstOrNull { !it.albumArtUriString.isNullOrBlank() }?.albumArtUriString

                val targetPlaylistId = withContext(Dispatchers.IO) {
                    if (editionHooks.hasYoutubeLoginCookie()) {
                        val uploadedId = editionHooks.createYoutubePlaylist(baseTitle, videoIds)
                            .getOrNull()
                        if (!uploadedId.isNullOrBlank()) {
                            return@withContext "yt_${uploadedId.removePrefix("VL")}"
                        }
                    }
                    playlistPreferencesRepository.createPlaylist(
                        name = baseTitle,
                        songIds = songIds,
                        isAiGenerated = true,
                        coverImageUri = coverUri,
                        source = "YTM_MIX"
                    ).id
                }

                val remainingVisualMs = 5200L - (SystemClock.elapsedRealtime() - startedAt)
                if (remainingVisualMs > 0L) {
                    delay(remainingVisualMs)
                }

                SourceSyncBeacon.emit(
                    source = SyncSourceType.YOUTUBE,
                    title = "YouTube Music Mix Ready",
                    subtitle = "$baseTitle · ${finalSongs.size} tracks"
                )

                _uiState.update {
                    it.copy(
                        isGenerationSuccess = true,
                        generatedPlaylistId = targetPlaylistId
                    )
                }
                delay(1380L)
                _uiState.update {
                    it.copy(
                        isGenerating = false,
                        isGenerationSuccess = false
                    )
                }
            } catch (e: Exception) {
                Timber.e(e, "YTM Mix generation failed")
                _uiState.update {
                    it.copy(
                        isGenerating = false,
                        isGenerationSuccess = false,
                        errorMessage = e.localizedMessage ?: "Failed to generate YouTube Music Mix"
                    )
                }
            }
        }
    }
}
