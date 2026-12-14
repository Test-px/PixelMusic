package com.saurav.pixelmusic.presentation.viewmodel

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.saurav.pixelmusic.R
import com.saurav.pixelmusic.data.model.Artist
import com.saurav.pixelmusic.data.model.Song
import com.saurav.pixelmusic.data.repository.ArtistImageRepository
import com.saurav.pixelmusic.data.repository.MusicRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import com.saurav.pixelmusic.data.database.toArtist
import com.saurav.pixelmusic.data.database.toSong
import com.saurav.pixelmusic.data.preferences.UserPreferencesRepository
import com.saurav.pixelmusic.edition.ArtistBrowseMoreRef
import com.saurav.pixelmusic.edition.EditionHooks
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.Dispatchers
import javax.inject.Inject

private object ArtistPageCache {
    private const val MAX_ENTRIES = 24
    private data class Entry(
        val uiState: ArtistDetailUiState,
        val colorScheme: ColorSchemePair?
    )

    private val lock = Any()
    private val cache = object : LinkedHashMap<String, Entry>(MAX_ENTRIES + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?): Boolean =
            size > MAX_ENTRIES
    }

    fun get(key: String): Pair<ArtistDetailUiState, ColorSchemePair?>? = synchronized(lock) {
        cache[key]?.let { it.uiState to it.colorScheme }
    }

    fun put(keys: List<String>, uiState: ArtistDetailUiState, colorScheme: ColorSchemePair?) {
        synchronized(lock) {
            val entry = Entry(uiState = uiState, colorScheme = colorScheme)
            keys.forEach { key ->
                if (key.isNotBlank()) cache[key] = entry
            }
        }
    }

    fun updateColorScheme(keys: List<String>, colorScheme: ColorSchemePair?) {
        synchronized(lock) {
            keys.forEach { key ->
                val existing = cache[key]
                if (existing != null) {
                    cache[key] = existing.copy(colorScheme = colorScheme)
                }
            }
        }
    }
}

/**
 * Holds the full UI state for ArtistDetailScreen.
 *
 * [effectiveImageUrl] is the resolved image to display (custom takes priority over Deezer).
 * It is updated after artist data loads and again whenever the user changes the custom image.
 */
data class ArtistDetailUiState(
    val artist: Artist? = null,
    val songs: List<Song> = emptyList(),
    val popularSongs: List<Song> = emptyList(),
    val albumSections: List<ArtistAlbumSection> = emptyList(),
    val singlesAndEPs: List<ArtistAlbumSection> = emptyList(),
    val effectiveImageUrl: String? = null,
    val isLoading: Boolean = false,
    val error: String? = null,
    val isOnlineArtist: Boolean = false,
    val artistDescription: String? = null,
    val subscriberCount: String? = null,
    val browseId: String? = null,
    val albumsMoreEndpoint: ArtistBrowseMoreRef? = null,
    val singlesMoreEndpoint: ArtistBrowseMoreRef? = null,
    val songsMoreEndpoint: ArtistBrowseMoreRef? = null,
    val radioPlaylistId: String? = null,
    val radioVideoId: String? = null,
    val shufflePlaylistId: String? = null,
    val shuffleVideoId: String? = null,
    val allItems: List<ArtistAlbumSection> = emptyList(),
    val isAllItemsLoading: Boolean = false,
    val allItemsContinuation: String? = null,
    val allItemsError: String? = null,
    val popularSongsAll: List<Song> = emptyList(),
    val isPopularSongsAllLoading: Boolean = false,
    val popularSongsAllContinuation: String? = null,
    val popularSongsAllError: String? = null
)

enum class ArtistSectionType { ALBUM, SINGLE_EP, SONGS }

@Immutable
data class ArtistAlbumSection(
    val albumId: Long,
    val title: String,
    val year: Int?,
    val albumArtUriString: String?,
    val songs: List<Song>,
    val browseId: String? = null,
    val sectionType: ArtistSectionType = ArtistSectionType.ALBUM
)

@HiltViewModel
class ArtistDetailViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val musicRepository: MusicRepository,
    private val artistImageRepository: ArtistImageRepository,
    val themeStateHolder: ThemeStateHolder,
    val userPreferencesRepository: UserPreferencesRepository,
    private val savedStateHandle: SavedStateHandle,
    private val musicDao: com.saurav.pixelmusic.data.database.MusicDao,
    private val editionHooks: EditionHooks
) : ViewModel() {

    private val _uiState = MutableStateFlow(ArtistDetailUiState())
    val uiState: StateFlow<ArtistDetailUiState> = _uiState.asStateFlow()

    private val _artistColorScheme = MutableStateFlow<ColorSchemePair?>(null)
    val artistColorScheme: StateFlow<ColorSchemePair?> = _artistColorScheme.asStateFlow()

    val isSubscribed: Flow<Boolean> = combine(
        savedStateHandle.getStateFlow<String?>("artistId", null),
        userPreferencesRepository.subscribedArtistIdsFlow
    ) { artistIdStr, subscribedIds ->
        artistIdStr != null && subscribedIds.contains(artistIdStr)
    }

    fun toggleSubscription() {
        val artistIdStr = savedStateHandle.get<String?>("artistId") ?: return
        viewModelScope.launch {
            val browseId = uiState.value.browseId ?: if (artistIdStr.toLongOrNull() == null) artistIdStr else null
            val currentSubscribed = userPreferencesRepository.subscribedArtistIdsFlow.first()
            val isCurrentlySubscribed = currentSubscribed.contains(artistIdStr)
            val subscribe = !isCurrentlySubscribed

            if (browseId != null && !com.saurav.pixelmusic.BuildConfig.IS_OFFLINE_EDITION) {
                val ok = withContext(Dispatchers.IO) {
                    editionHooks.subscribeYoutubeChannelResult(browseId, subscribe)
                }
                if (!ok) {
                    Log.e("ArtistDetailViewModel", "Failed to toggle remote subscription for $browseId")
                    return@launch
                }
            }

            userPreferencesRepository.subscribeArtist(artistIdStr, subscribe)
            if (browseId != null && browseId != artistIdStr) {
                userPreferencesRepository.subscribeArtist(browseId, subscribe)
            }

            val artist = uiState.value.artist
            if (artist != null) {
                val finalArtistId = if (artist.id < 0) artist.id else -(17_000_000_000_000L + kotlin.math.abs(artist.name.lowercase().hashCode().toLong()))
                withContext(Dispatchers.IO) {
                    if (subscribe) {
                        val artistEntity = com.saurav.pixelmusic.data.database.ArtistEntity(
                            id = finalArtistId,
                            name = artist.name,
                            trackCount = artist.songCount,
                            imageUrl = artist.imageUrl ?: uiState.value.effectiveImageUrl,
                            customImageUri = artist.customImageUri,
                            channelId = browseId ?: artist.channelId,
                            inLibrary = true
                        )
                        musicDao.insertArtists(listOf(artistEntity))
                        musicDao.setArtistInLibrary(finalArtistId, true)
                    } else {
                        musicDao.setArtistInLibrary(finalArtistId, false)
                    }
                    runCatching { editionHooks.syncYoutubeSubscribedArtists() }
                }
            }
        }
    }

    init {
        val artistIdStr: String? = savedStateHandle.get("artistId")
        if (artistIdStr != null) {
            loadArtistData(artistIdStr)
        } else {
            _uiState.update { it.copy(error = context.getString(R.string.artist_id_not_found), isLoading = false) }
        }
    }

    private var currentLoadJob: Job? = null

    private fun loadArtistData(artistIdStr: String) {
        currentLoadJob?.cancel()
        val cached = ArtistPageCache.get(artistIdStr)
        if (cached != null) {
            _artistColorScheme.value = cached.second
            _uiState.value = cached.first
            if (cached.second == null) {
                val url = cached.first.effectiveImageUrl
                if (!url.isNullOrBlank()) {
                    loadColorSchemeAsync(url, listOfNotNull(artistIdStr, cached.first.browseId))
                }
            }
            return
        }
        currentLoadJob = viewModelScope.launch {
            Log.d("ArtistDebug", "loadArtistData: idStr=$artistIdStr")
            _uiState.update { it.copy(isLoading = true, error = null) }
            try {
                val numericId = artistIdStr.toLongOrNull()
                var browseId: String? = null
                if (numericId == null || artistIdStr.startsWith("UC") || artistIdStr.startsWith("LA") || artistIdStr.startsWith("MPLA")) {
                    browseId = artistIdStr
                } else {
                    val mappedChannelId = SearchStateHolder.artistIdMap[numericId]?.takeIf { it.isNotBlank() }
                    val localArtist = withContext(Dispatchers.IO) {
                        runCatching { musicRepository.getArtistById(numericId).first() }.getOrNull()
                    }
                    val directChannelId = mappedChannelId ?: localArtist?.channelId?.takeIf { it.isNotBlank() }
                    if (directChannelId != null) {
                        browseId = directChannelId
                    } else {
                        val candidateName = localArtist?.name?.takeIf { it.isNotBlank() }
                            ?: SearchStateHolder.artistNameMap[numericId]?.takeIf { it.isNotBlank() }
                        if (candidateName != null) {
                            val primaryArtistName = candidateName.split(
                                ", ", " & ", " feat.", " feat ", " Feat.", " Feat ", " FT.", " FT ", " ft.", " ft "
                            ).firstOrNull()?.trim() ?: candidateName

                            browseId = withTimeoutOrNull(12_000L) {
                                withContext(Dispatchers.IO) {
                                    editionHooks.searchYoutubeArtistBrowseId(primaryArtistName)
                                }
                            }
                            if (browseId != null) {
                                SearchStateHolder.artistIdMap[numericId] = browseId
                            }
                        }
                    }
                }

                if (browseId != null && (browseId.startsWith("UC") || browseId.startsWith("LA") || browseId.startsWith("MPLA") || numericId == null)) {
                    val cachedByBrowse = ArtistPageCache.get(browseId)
                    if (cachedByBrowse != null) {
                        _artistColorScheme.value = cachedByBrowse.second
                        _uiState.value = cachedByBrowse.first
                        ArtistPageCache.put(listOf(artistIdStr, browseId), cachedByBrowse.first, cachedByBrowse.second)
                        return@launch
                    }

                    val artistPageResult = withTimeoutOrNull(12_000L) {
                        withContext(Dispatchers.IO) {
                            editionHooks.fetchFullYoutubeArtistPage(browseId)
                        }
                    }

                    if (artistPageResult != null) {
                        val ytPopularSongs = artistPageResult.popularSongs

                        val resolvedLocalArtistId = numericId ?: withContext(Dispatchers.IO) {
                            runCatching { musicRepository.getArtistIdByName(artistPageResult.artist.name) }.getOrNull()
                        }
                        val localSongs = if (resolvedLocalArtistId != null) {
                            withContext(Dispatchers.IO) {
                                runCatching { musicRepository.getSongsForArtist(resolvedLocalArtistId).first() }.getOrDefault(emptyList())
                            }
                        } else emptyList()
                        val deviceLocalSongs = localSongs.filter { !it.contentUriString.startsWith("youtube://") }

                        val popularSongs = (deviceLocalSongs + ytPopularSongs + if (ytPopularSongs.isEmpty()) localSongs else emptyList())
                            .distinctBy { it.id }
                            .take(10)

                        val localCount = withContext(Dispatchers.IO) {
                            runCatching {
                                musicDao.getLocalSongCountByArtistName(artistPageResult.artist.name)
                            }.getOrDefault(0)
                        }

                        val artistModel = artistPageResult.artist.copy(
                            songCount = if (popularSongs.isNotEmpty()) maxOf(localCount, popularSongs.size) else localCount
                        )

                        val albumSections = artistPageResult.albumSections.map { sec ->
                            sec.browseId?.let { SearchStateHolder.albumIdMap[sec.albumId] = it }
                            ArtistAlbumSection(
                                albumId = sec.albumId,
                                title = sec.title,
                                year = sec.year,
                                albumArtUriString = sec.albumArtUriString,
                                browseId = sec.browseId,
                                songs = emptyList(),
                                sectionType = ArtistSectionType.ALBUM
                            )
                        }

                        val singlesAndEPs = artistPageResult.singlesAndEPs.map { sec ->
                            sec.browseId?.let { SearchStateHolder.albumIdMap[sec.albumId] = it }
                            ArtistAlbumSection(
                                albumId = sec.albumId,
                                title = sec.title,
                                year = sec.year,
                                albumArtUriString = sec.albumArtUriString,
                                browseId = sec.browseId,
                                songs = emptyList(),
                                sectionType = ArtistSectionType.SINGLE_EP
                            )
                        }

                        val effectiveImageUrl = artistModel.imageUrl
                        val readyState = ArtistDetailUiState(
                            artist = artistModel,
                            songs = popularSongs,
                            popularSongs = popularSongs,
                            albumSections = albumSections,
                            singlesAndEPs = singlesAndEPs,
                            effectiveImageUrl = effectiveImageUrl,
                            isLoading = false,
                            isOnlineArtist = true,
                            artistDescription = artistPageResult.description,
                            subscriberCount = artistPageResult.subscriberCount,
                            browseId = browseId,
                            albumsMoreEndpoint = artistPageResult.albumsMoreRef,
                            singlesMoreEndpoint = artistPageResult.singlesMoreRef,
                            songsMoreEndpoint = artistPageResult.songsMoreRef,
                            radioPlaylistId = artistPageResult.radioPlaylistId,
                            radioVideoId = artistPageResult.radioVideoId,
                            shufflePlaylistId = artistPageResult.shufflePlaylistId,
                            shuffleVideoId = artistPageResult.shuffleVideoId
                        )

                        // Emit UI immediately — never block screen rendering on Room writes or palette extraction
                        val cacheKeys = listOf(artistIdStr, browseId)
                        ArtistPageCache.put(cacheKeys, readyState, _artistColorScheme.value)
                        _uiState.value = readyState

                        if (ytPopularSongs.isNotEmpty()) {
                            viewModelScope.launch(Dispatchers.IO) {
                                runCatching { musicRepository.insertYoutubeSongs(ytPopularSongs) }
                            }
                        }
                        if (!effectiveImageUrl.isNullOrBlank()) {
                            loadColorSchemeAsync(effectiveImageUrl, cacheKeys)
                        }
                    } else if (numericId != null) {
                        loadLocalArtistFallback(numericId, Exception("Artist page unavailable"))
                    } else {
                        _uiState.update {
                            it.copy(
                                error = context.getString(R.string.error_loading_artist, "Artist page unavailable"),
                                isLoading = false
                            )
                        }
                    }
                } else {
                    val id = numericId ?: return@launch
                    val artistDetailsFlow = musicRepository.getArtistById(id)
                    val artistSongsFlow = musicRepository.getSongsForArtist(id)

                    combine(artistDetailsFlow, artistSongsFlow) { artist, songs ->
                        Log.d("ArtistDebug", "loadArtistData: id=$id found=${artist != null} songs=${songs.size}")
                        artist to songs
                    }
                        .catch { e ->
                            _uiState.update {
                                it.copy(
                                    error = context.getString(R.string.error_loading_artist, e.localizedMessage ?: ""),
                                    isLoading = false
                                )
                            }
                        }
                        .collect { (artist, songs) ->
                            val resolvedArtist = artist ?: songs.firstOrNull()?.let { first ->
                                Artist(
                                    id = id,
                                    name = first.artist.ifBlank { "Unknown Artist" },
                                    songCount = songs.size,
                                    imageUrl = first.albumArtUriString
                                )
                            }
                            if (resolvedArtist == null) {
                                _uiState.update {
                                    it.copy(error = context.getString(R.string.could_not_find_artist), isLoading = false)
                                }
                                return@collect
                            }

                            val albumSections = buildAlbumSections(songs)
                            val orderedSongs = albumSections.flatMap { it.songs }
                            val initialImageUrl = resolvedArtist.effectiveImageUrl

                            _uiState.value = ArtistDetailUiState(
                                artist = resolvedArtist.copy(songCount = orderedSongs.size),
                                songs = orderedSongs,
                                popularSongs = emptyList(),
                                albumSections = albumSections,
                                singlesAndEPs = emptyList(),
                                effectiveImageUrl = initialImageUrl,
                                isLoading = false,
                                isOnlineArtist = false
                            )

                            resolveLocalArtistImageAndPaletteAsync(
                                artistIdStr = artistIdStr,
                                resolvedArtist = resolvedArtist,
                                initialImageUrl = initialImageUrl
                            )
                        }
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        error = context.getString(R.string.error_loading_artist, e.localizedMessage ?: ""),
                        isLoading = false
                    )
                }
            }
        }
    }

    private fun loadColorSchemeAsync(imageUrl: String, cacheKeys: List<String>) {
        viewModelScope.launch(Dispatchers.Default) {
            val newScheme = runCatching {
                themeStateHolder.getOrGenerateColorScheme(imageUrl)
            }.getOrNull()
            if (newScheme != null) {
                _artistColorScheme.value = newScheme
                ArtistPageCache.updateColorScheme(cacheKeys, newScheme)
            }
        }
    }

    private fun resolveLocalArtistImageAndPaletteAsync(
        artistIdStr: String,
        resolvedArtist: Artist,
        initialImageUrl: String?
    ) {
        viewModelScope.launch {
            val effectiveUrl = withTimeoutOrNull(8_000L) {
                withContext(Dispatchers.IO) {
                    runCatching {
                        artistImageRepository.getEffectiveArtistImageUrl(
                            artistId = resolvedArtist.id,
                            artistName = resolvedArtist.name
                        )
                    }.getOrNull()
                }
            } ?: initialImageUrl

            if (!effectiveUrl.isNullOrBlank() && effectiveUrl != _uiState.value.effectiveImageUrl) {
                _uiState.update { state ->
                    state.copy(
                        effectiveImageUrl = effectiveUrl,
                        artist = state.artist?.copy(
                            imageUrl = if (state.artist.customImageUri.isNullOrBlank()) effectiveUrl else state.artist.imageUrl
                        )
                    )
                }
            }

            if (!effectiveUrl.isNullOrBlank()) {
                loadColorSchemeAsync(effectiveUrl, listOf(artistIdStr))
            }
        }
    }

    private suspend fun loadLocalArtistFallback(id: Long, onlineError: Throwable) {
        val artist = withContext(Dispatchers.IO) {
            runCatching { musicRepository.getArtistById(id).first() }.getOrNull()
        }
        val songs = withContext(Dispatchers.IO) {
            runCatching { musicRepository.getSongsForArtist(id).first() }.getOrDefault(emptyList())
        }
        if (artist != null && songs.isNotEmpty()) {
            val albumSections = buildAlbumSections(songs)
            val orderedSongs = albumSections.flatMap { it.songs }
            val initialUrl = artist.effectiveImageUrl
            _uiState.value = ArtistDetailUiState(
                artist = artist,
                songs = orderedSongs,
                popularSongs = emptyList(),
                albumSections = albumSections,
                singlesAndEPs = emptyList(),
                effectiveImageUrl = initialUrl,
                isLoading = false,
                isOnlineArtist = false
            )
            resolveLocalArtistImageAndPaletteAsync(
                artistIdStr = id.toString(),
                resolvedArtist = artist,
                initialImageUrl = initialUrl
            )
        } else {
            _uiState.update {
                it.copy(
                    error = context.getString(R.string.error_loading_artist, onlineError.localizedMessage ?: ""),
                    isLoading = false
                )
            }
        }
    }

    /**
     * Called from the UI when the user selects a custom image from the system photo picker.
     * Copies the image to internal storage, persists the path to DB, and triggers palette regeneration.
     */
    fun setCustomImage(sourceUri: Uri) {
        val artistId = _uiState.value.artist?.id ?: return
        viewModelScope.launch {
            try {
                val internalPath = artistImageRepository.setCustomArtistImage(context, artistId, sourceUri)
                if (!internalPath.isNullOrBlank()) {
                    val oldEffectiveUrl = _uiState.value.effectiveImageUrl

                    // Regenerate palette from the new image url — invalidate old and warm-up new
                    if (!oldEffectiveUrl.isNullOrBlank() && oldEffectiveUrl != internalPath) {
                        themeStateHolder.forceRegenerateColorScheme(oldEffectiveUrl)
                    }
                    val newScheme = try {
                        themeStateHolder.forceRegenerateColorScheme(internalPath)
                        themeStateHolder.getOrGenerateColorScheme(internalPath)
                    } catch (e: Exception) {
                        Log.w("ArtistDebug", "Failed to regenerate color scheme for custom image: ${e.message}")
                        null
                    }

                    _artistColorScheme.value = newScheme
                    _uiState.update { state ->
                        // Cache-busting: add timestamp to internalPath to force Coil to reload
                        val effectiveUrlWithBust = "$internalPath?t=${System.currentTimeMillis()}"
                        state.copy(
                            effectiveImageUrl = effectiveUrlWithBust,
                            artist = state.artist?.copy(customImageUri = internalPath)
                        )
                    }
                }
            } catch (e: Exception) {
                Log.e("ArtistDebug", "Failed to set custom image: ${e.message}")
            }
        }
    }

    /**
     * Called when the user wants to revert to the Deezer-sourced image.
     */
    fun clearCustomImage() {
        val artist = _uiState.value.artist ?: return
        viewModelScope.launch {
            try {
                val oldEffectiveUrl = _uiState.value.effectiveImageUrl
                artistImageRepository.clearCustomArtistImage(context, artist.id)

                // Fall back to Deezer URL
                val fallbackUrl = artistImageRepository.getArtistImageUrl(artist.name, artist.id)
                val newEffectiveUrl = fallbackUrl.takeIf { !it.isNullOrBlank() }

                // Invalidate old custom image palette
                if (!oldEffectiveUrl.isNullOrBlank()) {
                    themeStateHolder.forceRegenerateColorScheme(oldEffectiveUrl)
                }

                val newScheme = if (!newEffectiveUrl.isNullOrBlank()) {
                    try {
                        themeStateHolder.getOrGenerateColorScheme(newEffectiveUrl)
                    } catch (e: Exception) {
                        Log.w("ArtistDebug", "Failed to regenerate palette after clear: ${e.message}")
                        null
                    }
                } else null

                _artistColorScheme.value = newScheme
                _uiState.update { state ->
                    state.copy(
                        effectiveImageUrl = newEffectiveUrl,
                        artist = state.artist?.copy(customImageUri = null, imageUrl = fallbackUrl)
                    )
                }

            } catch (e: Exception) {
                Log.e("ArtistDebug", "Failed to clear custom image: ${e.message}")
            }
        }
    }

    fun removeSongFromAlbumSection(songId: String) {
        _uiState.update { currentState ->
            val updatedAlbumSections = currentState.albumSections.map { section ->
                val updatedSongs = section.songs.filterNot { it.id == songId }
                section.copy(songs = updatedSongs)
            }.filter { it.songs.isNotEmpty() }

            currentState.copy(
                albumSections = updatedAlbumSections,
                popularSongs = currentState.popularSongs.filterNot { it.id == songId },
                songs = currentState.songs.filterNot { it.id == songId }
            )
        }
    }

    private var allItemsJob: Job? = null

    fun loadAllItems(type: String) {
        val fallbackItems = if (type == "singles") {
            _uiState.value.singlesAndEPs
        } else {
            _uiState.value.albumSections
        }
        val endpoint = if (type == "singles") {
            _uiState.value.singlesMoreEndpoint
        } else {
            _uiState.value.albumsMoreEndpoint
        }

        if (endpoint == null) {
            _uiState.update { it.copy(allItems = fallbackItems, allItemsContinuation = null, isAllItemsLoading = false) }
            return
        }

        allItemsJob?.cancel()
        allItemsJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isAllItemsLoading = true,
                    allItems = fallbackItems,
                    allItemsContinuation = null,
                    allItemsError = null
                )
            }
            try {
                val page = withContext(Dispatchers.IO) {
                    editionHooks.fetchYoutubeArtistItems(endpoint)
                }
                if (page != null && page.albums.isNotEmpty()) {
                    val mappedItems = page.albums.map { item ->
                        ArtistAlbumSection(
                            albumId = item.albumId,
                            title = item.title,
                            year = item.year,
                            albumArtUriString = item.albumArtUriString,
                            browseId = item.browseId,
                            songs = emptyList(),
                            sectionType = if (type == "singles") ArtistSectionType.SINGLE_EP else ArtistSectionType.ALBUM
                        )
                    }
                    _uiState.update {
                        it.copy(
                            allItems = mappedItems,
                            allItemsContinuation = page.continuation,
                            isAllItemsLoading = false
                        )
                    }
                } else {
                    _uiState.update {
                        it.copy(
                            allItems = fallbackItems,
                            allItemsContinuation = null,
                            allItemsError = if (fallbackItems.isEmpty()) "Failed to load items" else null,
                            isAllItemsLoading = false
                        )
                    }
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        allItems = fallbackItems,
                        allItemsError = if (fallbackItems.isEmpty()) e.localizedMessage else null,
                        isAllItemsLoading = false
                    )
                }
            }
        }
    }

    fun loadMoreAllItems(type: String) {
        val continuation = _uiState.value.allItemsContinuation ?: return
        if (_uiState.value.isAllItemsLoading) return

        viewModelScope.launch {
            _uiState.update { it.copy(isAllItemsLoading = true) }
            try {
                val page = withContext(Dispatchers.IO) {
                    editionHooks.fetchYoutubeArtistItemsContinuation(continuation)
                }
                if (page != null) {
                    val mappedItems = page.albums.map { item ->
                        ArtistAlbumSection(
                            albumId = item.albumId,
                            title = item.title,
                            year = item.year,
                            albumArtUriString = item.albumArtUriString,
                            browseId = item.browseId,
                            songs = emptyList(),
                            sectionType = if (type == "singles") ArtistSectionType.SINGLE_EP else ArtistSectionType.ALBUM
                        )
                    }
                    _uiState.update {
                        it.copy(
                            allItems = it.allItems + mappedItems,
                            allItemsContinuation = page.continuation,
                            isAllItemsLoading = false
                        )
                    }
                } else {
                    _uiState.update {
                        it.copy(
                            allItemsError = "Failed to load more items",
                            isAllItemsLoading = false
                        )
                    }
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        allItemsError = e.localizedMessage,
                        isAllItemsLoading = false
                    )
                }
            }
        }
    }

    private var popularSongsAllJob: Job? = null

    fun loadAllPopularSongs() {
        val fallbackSongs = _uiState.value.popularSongs.ifEmpty { _uiState.value.songs }
        val endpoint = _uiState.value.songsMoreEndpoint
        if (endpoint == null) {
            _uiState.update {
                it.copy(
                    popularSongsAll = fallbackSongs,
                    popularSongsAllContinuation = null,
                    isPopularSongsAllLoading = false
                )
            }
            return
        }

        popularSongsAllJob?.cancel()
        popularSongsAllJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isPopularSongsAllLoading = true,
                    popularSongsAll = fallbackSongs,
                    popularSongsAllContinuation = null,
                    popularSongsAllError = null
                )
            }
            try {
                val page = withContext(Dispatchers.IO) {
                    editionHooks.fetchYoutubeArtistItems(endpoint)
                }
                if (page != null && page.songs.isNotEmpty()) {
                    _uiState.update {
                        it.copy(
                            popularSongsAll = page.songs,
                            popularSongsAllContinuation = page.continuation,
                            isPopularSongsAllLoading = false
                        )
                    }
                } else {
                    _uiState.update {
                        it.copy(
                            popularSongsAll = fallbackSongs,
                            popularSongsAllContinuation = null,
                            popularSongsAllError = if (fallbackSongs.isEmpty()) "Failed to load songs" else null,
                            isPopularSongsAllLoading = false
                        )
                    }
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        popularSongsAll = fallbackSongs,
                        popularSongsAllError = if (fallbackSongs.isEmpty()) e.localizedMessage else null,
                        isPopularSongsAllLoading = false
                    )
                }
            }
        }
    }

    fun loadMorePopularSongs() {
        val continuation = _uiState.value.popularSongsAllContinuation ?: return
        if (_uiState.value.isPopularSongsAllLoading) return

        viewModelScope.launch {
            _uiState.update { it.copy(isPopularSongsAllLoading = true) }
            try {
                val page = withContext(Dispatchers.IO) {
                    editionHooks.fetchYoutubeArtistItemsContinuation(continuation)
                }
                if (page != null) {
                    _uiState.update {
                        it.copy(
                            popularSongsAll = it.popularSongsAll + page.songs,
                            popularSongsAllContinuation = page.continuation,
                            isPopularSongsAllLoading = false
                        )
                    }
                } else {
                    _uiState.update {
                        it.copy(
                            popularSongsAllError = "Failed to load more songs",
                            isPopularSongsAllLoading = false
                        )
                    }
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        popularSongsAllError = e.localizedMessage,
                        isPopularSongsAllLoading = false
                    )
                }
            }
        }
    }
}

private val songDisplayComparator = compareBy<Song> { it.discNumber ?: 1 }
    .thenBy { if (it.trackNumber > 0) it.trackNumber else Int.MAX_VALUE }
    .thenBy { it.title.lowercase() }

private fun buildAlbumSections(songs: List<Song>): List<ArtistAlbumSection> {
    if (songs.isEmpty()) return emptyList()

    val sections = songs
        .groupBy { it.albumId to it.album }
        .map { (key, albumSongs) ->
            val sortedSongs = albumSongs.sortedWith(songDisplayComparator)
            val albumYear = albumSongs.mapNotNull { song -> song.year.takeIf { it > 0 } }.maxOrNull()
            val albumArtUri = albumSongs.firstNotNullOfOrNull { it.albumArtUriString }
            ArtistAlbumSection(
                albumId = key.first,
                title = (key.second.takeIf { it.isNotBlank() } ?: "Unknown Album"),
                year = albumYear,
                albumArtUriString = albumArtUri,
                songs = sortedSongs
            )
        }

    val (withYear, withoutYear) = sections.partition { it.year != null }
    val withYearSorted = withYear.sortedWith(
        compareByDescending<ArtistAlbumSection> { it.year ?: Int.MIN_VALUE }
            .thenBy { it.title.lowercase() }
    )
    val withoutYearSorted = withoutYear.sortedBy { it.title.lowercase() }

    return withYearSorted + withoutYearSorted
}
