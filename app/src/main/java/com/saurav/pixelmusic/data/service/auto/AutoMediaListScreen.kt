package com.saurav.pixelmusic.data.service.auto

import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.constraints.ConstraintManager
import androidx.car.app.model.Action
import androidx.car.app.model.CarIcon
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.saurav.pixelmusic.R
import com.saurav.pixelmusic.data.model.Album
import com.saurav.pixelmusic.data.model.Artist
import com.saurav.pixelmusic.data.model.Playlist
import com.saurav.pixelmusic.data.model.Song
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class AutoMediaListScreen(
    carContext: CarContext,
    private val state: AutoCarSessionState,
    private val mode: Mode,
    private val screenTitle: String,
    private val targetId: String? = null
) : Screen(carContext) {

    enum class Mode {
        LIKED_SONGS,
        PLAYLISTS,
        PLAYLIST_SONGS,
        ALBUMS,
        ALBUM_SONGS,
        ARTISTS,
        ARTIST_SONGS,
        ALL_SONGS,
        YT_HISTORY
    }

    private var isLoading = true
    private var songs: List<Song> = emptyList()
    private var playlists: List<Playlist> = emptyList()
    private var albums: List<Album> = emptyList()
    private var artists: List<Artist> = emptyList()
    private var icons: Map<String, CarIcon> = emptyMap()
    private var loadJob: Job? = null

    private val stateListener: () -> Unit = { invalidate() }

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                state.addStateListener(stateListener)
                loadData()
            }

            override fun onStop(owner: LifecycleOwner) {
                state.removeStateListener(stateListener)
                loadJob?.cancel()
                loadJob = null
            }
        })
    }

    private fun currentListLimit(): Int = runCatching {
        carContext.getCarService(ConstraintManager::class.java)
            .getContentLimit(ConstraintManager.CONTENT_LIMIT_TYPE_LIST)
    }.getOrDefault(40).coerceIn(1, 60)

    private fun loadData() {
        loadJob?.cancel()
        loadJob = state.sessionScope.launch {
            val listLimit = currentListLimit()

            when (mode) {
                Mode.LIKED_SONGS -> {
                    songs = runCatching {
                        state.musicRepository.getFavoriteSongsPage(limit = listLimit, offset = 0)
                    }.getOrDefault(emptyList())
                }
                Mode.ALL_SONGS -> {
                    songs = runCatching {
                        state.musicRepository.getSongsPage(limit = listLimit, offset = 0)
                    }.getOrDefault(emptyList())
                }
                Mode.YT_HISTORY -> {
                    songs = runCatching { state.editionHooks.fetchYoutubeHistory() }
                        .getOrDefault(emptyList())
                        .take(listLimit)
                }
                Mode.PLAYLISTS -> {
                    playlists = runCatching {
                        state.playlistPreferencesRepository.userPlaylistsFlow.first()
                    }.getOrDefault(emptyList()).take(listLimit)
                }
                Mode.PLAYLIST_SONGS -> {
                    val playlist = runCatching {
                        state.playlistPreferencesRepository.userPlaylistsFlow.first()
                            .find { it.id == targetId }
                    }.getOrNull()
                    if (playlist != null) {
                        val loaded = runCatching {
                            state.musicRepository.getSongsByIdsOnce(playlist.songIds)
                        }.getOrDefault(emptyList())
                        val byId = loaded.associateBy { it.id }
                        songs = playlist.songIds.mapNotNull { byId[it] }.take(listLimit)
                    }
                }
                Mode.ALBUMS -> {
                    albums = runCatching {
                        state.musicRepository.getAlbumsPage(limit = listLimit, offset = 0, minTracks = 1)
                    }.getOrDefault(emptyList())
                }
                Mode.ALBUM_SONGS -> {
                    val albumId = targetId?.toLongOrNull()
                    if (albumId != null) {
                        songs = runCatching {
                            state.musicRepository.getSongsForAlbum(albumId).first()
                        }.getOrDefault(emptyList()).take(listLimit)
                    }
                }
                Mode.ARTISTS -> {
                    artists = runCatching {
                        state.musicRepository.getArtistsPage(limit = listLimit, offset = 0)
                    }.getOrDefault(emptyList())
                }
                Mode.ARTIST_SONGS -> {
                    val artistId = targetId?.toLongOrNull()
                    if (artistId != null) {
                        songs = runCatching {
                            state.musicRepository.getSongsForArtist(artistId).first()
                        }.getOrDefault(emptyList()).take(listLimit)
                    }
                }
            }

            isLoading = false
            invalidate()

            icons = coroutineScope {
                val jobs = buildList {
                    songs.take(20).forEach { song ->
                        add(async {
                            song.id to state.loadArtworkCarIcon(
                                song.albumArtUriString,
                                R.drawable.ic_music_placeholder
                            )
                        })
                    }
                    albums.take(20).forEach { album ->
                        add(async {
                            album.id.toString() to state.loadArtworkCarIcon(
                                album.albumArtUriString,
                                R.drawable.rounded_album_24
                            )
                        })
                    }
                    playlists.take(20).forEach { playlist ->
                        add(async {
                            playlist.id to state.loadArtworkCarIcon(
                                playlist.coverImageUri,
                                R.drawable.ic_shortcut_playlist
                            )
                        })
                    }
                    artists.take(20).forEach { artist ->
                        add(async {
                            artist.id.toString() to state.loadArtworkCarIcon(
                                artist.effectiveImageUrl,
                                R.drawable.rounded_artist_24
                            )
                        })
                    }
                }
                jobs.awaitAll().toMap()
            }
            invalidate()
        }
    }

    @Suppress("DEPRECATION")
    override fun onGetTemplate(): Template {
        val builder = ListTemplate.Builder()
            .setHeaderAction(Action.BACK)
            .setTitle(screenTitle.ifBlank { "Library" })
            .setLoading(isLoading)

        if (!isLoading) {
            val maxItems = currentListLimit()
            val listBuilder = ItemList.Builder()
                .setNoItemsMessage("Nothing here yet")

            when (mode) {
                Mode.PLAYLISTS -> {
                    val fallback = CarIcon.Builder(
                        IconCompat.createWithResource(carContext, R.drawable.ic_shortcut_playlist)
                    ).build()
                    playlists.take(maxItems).forEach { playlist ->
                        val count = playlist.songIds.size
                        val title = playlist.name.ifBlank { "Untitled playlist" }
                        listBuilder.addItem(
                            Row.Builder()
                                .setTitle(title)
                                .addText(if (count == 1) "1 song" else "$count songs")
                                .setImage(icons[playlist.id] ?: fallback, Row.IMAGE_TYPE_LARGE)
                                .setBrowsable(true)
                                .setOnClickListener {
                                    state.pushScreenSafely(
                                        screenManager,
                                        AutoMediaListScreen(
                                            carContext,
                                            state,
                                            Mode.PLAYLIST_SONGS,
                                            title,
                                            playlist.id
                                        )
                                    )
                                }
                                .build()
                        )
                    }
                }
                Mode.ALBUMS -> {
                    val fallback = CarIcon.Builder(
                        IconCompat.createWithResource(carContext, R.drawable.rounded_album_24)
                    ).build()
                    albums.take(maxItems).forEach { album ->
                        val title = album.title.ifBlank { "Unknown album" }
                        listBuilder.addItem(
                            Row.Builder()
                                .setTitle(title)
                                .addText(album.artist.ifBlank { "Unknown artist" })
                                .setImage(icons[album.id.toString()] ?: fallback, Row.IMAGE_TYPE_LARGE)
                                .setBrowsable(true)
                                .setOnClickListener {
                                    state.pushScreenSafely(
                                        screenManager,
                                        AutoMediaListScreen(
                                            carContext,
                                            state,
                                            Mode.ALBUM_SONGS,
                                            title,
                                            album.id.toString()
                                        )
                                    )
                                }
                                .build()
                        )
                    }
                }
                Mode.ARTISTS -> {
                    val fallback = CarIcon.Builder(
                        IconCompat.createWithResource(carContext, R.drawable.rounded_artist_24)
                    ).build()
                    artists.take(maxItems).forEach { artist ->
                        val title = artist.name.ifBlank { "Unknown artist" }
                        listBuilder.addItem(
                            Row.Builder()
                                .setTitle(title)
                                .setImage(icons[artist.id.toString()] ?: fallback, Row.IMAGE_TYPE_LARGE)
                                .setBrowsable(true)
                                .setOnClickListener {
                                    state.pushScreenSafely(
                                        screenManager,
                                        AutoMediaListScreen(
                                            carContext,
                                            state,
                                            Mode.ARTIST_SONGS,
                                            title,
                                            artist.id.toString()
                                        )
                                    )
                                }
                                .build()
                        )
                    }
                }
                else -> {
                    val includeShuffle = songs.size >= 2 && maxItems >= 2
                    if (includeShuffle) {
                        val shuffleIcon = CarIcon.Builder(
                            IconCompat.createWithResource(carContext, R.drawable.ic_shortcut_shuffle)
                        ).build()
                        listBuilder.addItem(
                            Row.Builder()
                                .setTitle("Shuffle All")
                                .addText("Play ${songs.size} tracks in random order")
                                .setImage(shuffleIcon, Row.IMAGE_TYPE_ICON)
                                .setOnClickListener {
                                    state.playSongs(songs.shuffled(), 0)
                                    state.openNowPlaying(screenManager)
                                }
                                .build()
                        )
                    }

                    val songSlots = if (includeShuffle) (maxItems - 1).coerceAtLeast(0) else maxItems
                    val fallback = CarIcon.Builder(
                        IconCompat.createWithResource(carContext, R.drawable.ic_music_placeholder)
                    ).build()
                    songs.take(songSlots).forEachIndexed { index, song ->
                        listBuilder.addItem(
                            Row.Builder()
                                .setTitle(song.title.ifBlank { "Unknown track" })
                                .addText(song.displayArtist.ifBlank { "Unknown artist" })
                                .setImage(icons[song.id] ?: fallback, Row.IMAGE_TYPE_LARGE)
                                .setOnClickListener {
                                    state.playSongs(songs, index)
                                    state.openNowPlaying(screenManager)
                                }
                                .build()
                        )
                    }
                }
            }

            builder.setSingleList(listBuilder.build())
        }

        state.nowPlayingFab(screenManager)?.let { builder.addAction(it) }
        return builder.build()
    }
}
