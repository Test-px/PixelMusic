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

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                loadData()
            }
        })
    }

    private fun loadData() {
        state.sessionScope.launch {
            val listLimit = runCatching {
                carContext.getCarService(ConstraintManager::class.java)
                    .getContentLimit(ConstraintManager.CONTENT_LIMIT_TYPE_LIST)
            }.getOrDefault(40).coerceAtMost(60)

            when (mode) {
                Mode.LIKED_SONGS -> {
                    songs = state.musicRepository.getFavoriteSongsPage(limit = listLimit, offset = 0)
                }
                Mode.ALL_SONGS -> {
                    songs = state.musicRepository.getSongsPage(limit = listLimit, offset = 0)
                }
                Mode.YT_HISTORY -> {
                    songs = runCatching { state.editionHooks.fetchYoutubeHistory() }
                        .getOrDefault(emptyList())
                        .take(listLimit)
                }
                Mode.PLAYLISTS -> {
                    playlists = state.playlistPreferencesRepository.userPlaylistsFlow.first()
                        .take(listLimit)
                }
                Mode.PLAYLIST_SONGS -> {
                    val playlist = state.playlistPreferencesRepository.userPlaylistsFlow.first()
                        .find { it.id == targetId }
                    if (playlist != null) {
                        val loaded = state.musicRepository.getSongsByIdsOnce(playlist.songIds)
                        val byId = loaded.associateBy { it.id }
                        songs = playlist.songIds.mapNotNull { byId[it] }.take(listLimit)
                    }
                }
                Mode.ALBUMS -> {
                    albums = state.musicRepository.getAlbumsPage(limit = listLimit, offset = 0, minTracks = 1)
                }
                Mode.ALBUM_SONGS -> {
                    val albumId = targetId?.toLongOrNull()
                    if (albumId != null) {
                        songs = state.musicRepository.getSongsForAlbum(albumId).first().take(listLimit)
                    }
                }
                Mode.ARTISTS -> {
                    artists = state.musicRepository.getArtistsPage(limit = listLimit, offset = 0)
                }
                Mode.ARTIST_SONGS -> {
                    val artistId = targetId?.toLongOrNull()
                    if (artistId != null) {
                        songs = state.musicRepository.getSongsForArtist(artistId).first().take(listLimit)
                    }
                }
            }

            isLoading = false
            invalidate()

            val loadedIcons = mutableMapOf<String, CarIcon>()
            for (song in songs.take(20)) {
                loadedIcons[song.id] = state.loadArtworkCarIcon(
                    song.albumArtUriString,
                    R.drawable.ic_music_placeholder
                )
            }
            for (album in albums.take(20)) {
                loadedIcons[album.id.toString()] = state.loadArtworkCarIcon(
                    album.albumArtUriString,
                    R.drawable.rounded_album_24
                )
            }
            for (playlist in playlists.take(20)) {
                loadedIcons[playlist.id] = state.loadArtworkCarIcon(
                    playlist.coverImageUri,
                    R.drawable.ic_shortcut_playlist
                )
            }
            for (artist in artists.take(20)) {
                loadedIcons[artist.id.toString()] = state.loadArtworkCarIcon(
                    artist.effectiveImageUrl,
                    R.drawable.rounded_artist_24
                )
            }
            icons = loadedIcons
            invalidate()
        }
    }

    override fun onGetTemplate(): Template {
        val builder = ListTemplate.Builder()
            .setHeaderAction(Action.BACK)
            .setTitle(screenTitle)
            .setLoading(isLoading)

        if (!isLoading) {
            val listBuilder = ItemList.Builder()
                .setNoItemsMessage("Nothing here yet")

            when (mode) {
                Mode.PLAYLISTS -> {
                    val fallback = CarIcon.Builder(
                        IconCompat.createWithResource(carContext, R.drawable.ic_shortcut_playlist)
                    ).build()
                    playlists.forEach { playlist ->
                        val count = playlist.songIds.size
                        listBuilder.addItem(
                            Row.Builder()
                                .setTitle(playlist.name)
                                .addText(if (count == 1) "1 song" else "$count songs")
                                .setImage(icons[playlist.id] ?: fallback, Row.IMAGE_TYPE_LARGE)
                                .setBrowsable(true)
                                .setOnClickListener {
                                    screenManager.push(
                                        AutoMediaListScreen(
                                            carContext,
                                            state,
                                            Mode.PLAYLIST_SONGS,
                                            playlist.name,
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
                    albums.forEach { album ->
                        listBuilder.addItem(
                            Row.Builder()
                                .setTitle(album.title)
                                .addText(album.artist)
                                .setImage(icons[album.id.toString()] ?: fallback, Row.IMAGE_TYPE_LARGE)
                                .setBrowsable(true)
                                .setOnClickListener {
                                    screenManager.push(
                                        AutoMediaListScreen(
                                            carContext,
                                            state,
                                            Mode.ALBUM_SONGS,
                                            album.title,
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
                    artists.forEach { artist ->
                        listBuilder.addItem(
                            Row.Builder()
                                .setTitle(artist.name)
                                .setImage(icons[artist.id.toString()] ?: fallback, Row.IMAGE_TYPE_LARGE)
                                .setBrowsable(true)
                                .setOnClickListener {
                                    screenManager.push(
                                        AutoMediaListScreen(
                                            carContext,
                                            state,
                                            Mode.ARTIST_SONGS,
                                            artist.name,
                                            artist.id.toString()
                                        )
                                    )
                                }
                                .build()
                        )
                    }
                }
                else -> {
                    if (songs.size >= 2) {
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
                                    screenManager.push(AutoNowPlayingScreen(carContext, state))
                                }
                                .build()
                        )
                    }

                    val fallback = CarIcon.Builder(
                        IconCompat.createWithResource(carContext, R.drawable.ic_music_placeholder)
                    ).build()
                    songs.forEachIndexed { index, song ->
                        listBuilder.addItem(
                            Row.Builder()
                                .setTitle(song.title)
                                .addText(song.displayArtist)
                                .setImage(icons[song.id] ?: fallback, Row.IMAGE_TYPE_LARGE)
                                .setOnClickListener {
                                    state.playSongs(songs, index)
                                    screenManager.push(AutoNowPlayingScreen(carContext, state))
                                }
                                .build()
                        )
                    }
                }
            }

            builder.setSingleList(listBuilder.build())
        }

        return builder.build()
    }
}
