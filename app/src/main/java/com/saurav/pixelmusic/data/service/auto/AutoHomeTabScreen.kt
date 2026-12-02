package com.saurav.pixelmusic.data.service.auto

import androidx.annotation.OptIn
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.annotations.ExperimentalCarApi
import androidx.car.app.constraints.ConstraintManager
import androidx.car.app.model.Action
import androidx.car.app.model.CarIcon
import androidx.car.app.model.GridItem
import androidx.car.app.model.GridTemplate
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Tab
import androidx.car.app.model.TabContents
import androidx.car.app.model.TabTemplate
import androidx.car.app.model.Template
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.saurav.pixelmusic.R
import com.saurav.pixelmusic.data.model.Song
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class AutoHomeTabScreen(
    carContext: CarContext,
    private val state: AutoCarSessionState
) : Screen(carContext) {

    private var activeTabId: String = TAB_HOME
    private var isLoadingHome: Boolean = true
    private var isLoadingRecent: Boolean = true
    private var isLoadingFavorites: Boolean = true
    private var isLoadingLibrary: Boolean = true

    private var quickPickSongs: List<Song> = emptyList()
    private var quickPickIcons: Map<String, CarIcon> = emptyMap()
    private var recentSongs: List<Song> = emptyList()
    private var recentIcons: Map<String, CarIcon> = emptyMap()
    private var favoriteSongs: List<Song> = emptyList()
    private var favoriteIcons: Map<String, CarIcon> = emptyMap()

    private var likedCount: Int = 0
    private var playlistCount: Int = 0
    private var albumCount: Int = 0
    private var artistCount: Int = 0
    private var totalSongCount: Int = 0

    private var loadJob: Job? = null
    private val stateListener: () -> Unit = { invalidate() }

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                state.addStateListener(stateListener)
                loadAllTabsData()
            }

            override fun onStop(owner: LifecycleOwner) {
                state.removeStateListener(stateListener)
                loadJob?.cancel()
                loadJob = null
            }
        })
    }

    private fun currentGridLimit(): Int = runCatching {
        carContext.getCarService(ConstraintManager::class.java)
            .getContentLimit(ConstraintManager.CONTENT_LIMIT_TYPE_GRID)
    }.getOrDefault(8).coerceIn(4, 12)

    private fun currentListLimit(): Int = runCatching {
        carContext.getCarService(ConstraintManager::class.java)
            .getContentLimit(ConstraintManager.CONTENT_LIMIT_TYPE_LIST)
    }.getOrDefault(25).coerceIn(1, 50)

    private fun loadAllTabsData() {
        loadJob?.cancel()
        loadJob = state.sessionScope.launch {
            val gridLimit = currentGridLimit()
            val listLimit = currentListLimit()

            // 1. Load metadata for all tabs first so every tab becomes interactive immediately
            val recentEngagements = runCatching {
                state.engagementDao.getRecentlyPlayedSongs(listLimit)
            }.getOrDefault(emptyList())

            val fullRecent = if (recentEngagements.isNotEmpty()) {
                val ids = recentEngagements.map { it.songId }
                val byId = runCatching { state.musicRepository.getSongsByIdsOnce(ids) }
                    .getOrDefault(emptyList())
                    .associateBy { it.id }
                ids.mapNotNull { byId[it] }
            } else {
                emptyList()
            }

            val quickPicks = if (fullRecent.size >= gridLimit) {
                fullRecent.take(gridLimit)
            } else {
                val randomFill = runCatching {
                    state.musicRepository.getRandomSongs(gridLimit)
                }.getOrDefault(emptyList())
                (fullRecent + randomFill).distinctBy { it.id }.take(gridLimit)
            }
            quickPickSongs = quickPicks
            isLoadingHome = false
            recentSongs = fullRecent
            isLoadingRecent = false
            invalidate()

            val loadedFavorites = runCatching {
                state.musicRepository.getFavoriteSongsPage(limit = listLimit, offset = 0)
            }.getOrDefault(emptyList())
            favoriteSongs = loadedFavorites
            isLoadingFavorites = false

            likedCount = runCatching { state.musicRepository.getFavoriteSongCountFlow().first() }.getOrDefault(0)
            playlistCount = runCatching { state.playlistPreferencesRepository.userPlaylistsFlow.first().size }.getOrDefault(0)
            albumCount = runCatching { state.musicRepository.getAllAlbumsOnce().size }.getOrDefault(0)
            artistCount = runCatching { state.musicRepository.getAllArtistsOnce().size }.getOrDefault(0)
            totalSongCount = runCatching { state.musicRepository.getSongCountFlow().first() }.getOrDefault(0)
            isLoadingLibrary = false
            invalidate()

            // 2. Load artwork icons concurrently (cached in AutoCarSessionState)
            quickPickIcons = loadSongIcons(quickPicks)
            invalidate()

            recentIcons = loadSongIcons(fullRecent.take(20))
            if (activeTabId == TAB_RECENT) invalidate()

            favoriteIcons = loadSongIcons(loadedFavorites.take(20))
            if (activeTabId == TAB_FAVORITES) invalidate()
        }
    }

    private suspend fun loadSongIcons(songs: List<Song>): Map<String, CarIcon> = coroutineScope {
        songs.map { song ->
            async {
                song.id to state.loadArtworkCarIcon(
                    song.albumArtUriString,
                    R.drawable.ic_music_placeholder
                )
            }
        }.awaitAll().toMap()
    }

    @Suppress("DEPRECATION")
    override fun onGetTemplate(): Template {
        val activeContent = when (activeTabId) {
            TAB_RECENT -> buildRecentTemplate()
            TAB_FAVORITES -> buildFavoritesTemplate()
            TAB_LIBRARY -> buildLibraryTemplate()
            else -> buildHomeTemplate()
        }

        val homeIcon = CarIcon.Builder(IconCompat.createWithResource(carContext, R.drawable.home_24_rounded_filled)).build()
        val recentIcon = CarIcon.Builder(IconCompat.createWithResource(carContext, R.drawable.ic_auto_history)).build()
        val favoritesIcon = CarIcon.Builder(IconCompat.createWithResource(carContext, R.drawable.round_favorite_24)).build()
        val libraryIcon = CarIcon.Builder(IconCompat.createWithResource(carContext, R.drawable.round_library_music_24)).build()

        return TabTemplate.Builder(object : TabTemplate.TabCallback {
            override fun onTabSelected(tabContentId: String) {
                activeTabId = tabContentId
                invalidate()
            }
        })
            .setHeaderAction(Action.APP_ICON)
            .addTab(
                Tab.Builder()
                    .setTitle("Home")
                    .setIcon(homeIcon)
                    .setContentId(TAB_HOME)
                    .build()
            )
            .addTab(
                Tab.Builder()
                    .setTitle("Recent")
                    .setIcon(recentIcon)
                    .setContentId(TAB_RECENT)
                    .build()
            )
            .addTab(
                Tab.Builder()
                    .setTitle("Favorites")
                    .setIcon(favoritesIcon)
                    .setContentId(TAB_FAVORITES)
                    .build()
            )
            .addTab(
                Tab.Builder()
                    .setTitle("Library")
                    .setIcon(libraryIcon)
                    .setContentId(TAB_LIBRARY)
                    .build()
            )
            .setActiveTabContentId(activeTabId)
            .setTabContents(TabContents.Builder(activeContent).build())
            .build()
    }

    @OptIn(ExperimentalCarApi::class)
    private fun buildHomeTemplate(): Template {
        val builder = GridTemplate.Builder()
            .setItemSize(GridTemplate.ITEM_SIZE_LARGE)
            .setLoading(isLoadingHome)

        if (!isLoadingHome) {
            val maxItems = currentGridLimit()
            val visibleSongs = quickPickSongs.take(maxItems)
            val listBuilder = ItemList.Builder()
                .setNoItemsMessage("No songs found in your library yet")
            val placeholderIcon = CarIcon.Builder(
                IconCompat.createWithResource(carContext, R.drawable.ic_music_placeholder)
            ).build()

            visibleSongs.forEachIndexed { index, song ->
                listBuilder.addItem(
                    GridItem.Builder()
                        .setTitle(song.title.ifBlank { "Unknown track" })
                        .setText(song.displayArtist.ifBlank { "Unknown artist" })
                        .setImage(quickPickIcons[song.id] ?: placeholderIcon, GridItem.IMAGE_TYPE_LARGE)
                        .setOnClickListener {
                            state.playSongs(quickPickSongs, index)
                            state.openNowPlaying(screenManager)
                        }
                        .build()
                )
            }
            builder.setSingleList(listBuilder.build())
        }

        state.nowPlayingFab(screenManager)?.let { builder.addAction(it) }
        return builder.build()
    }

    private fun buildRecentTemplate(): Template {
        val builder = ListTemplate.Builder()
            .setLoading(isLoadingRecent)

        if (!isLoadingRecent) {
            val maxItems = currentListLimit()
            val visibleSongs = recentSongs.take(maxItems)
            val listBuilder = ItemList.Builder()
                .setNoItemsMessage("No recently played tracks")
            val placeholderIcon = CarIcon.Builder(
                IconCompat.createWithResource(carContext, R.drawable.ic_music_placeholder)
            ).build()

            visibleSongs.forEachIndexed { index, song ->
                listBuilder.addItem(
                    Row.Builder()
                        .setTitle(song.title.ifBlank { "Unknown track" })
                        .addText(song.displayArtist.ifBlank { "Unknown artist" })
                        .setImage(recentIcons[song.id] ?: placeholderIcon, Row.IMAGE_TYPE_LARGE)
                        .setOnClickListener {
                            state.playSongs(recentSongs, index)
                            state.openNowPlaying(screenManager)
                        }
                        .build()
                )
            }
            builder.setSingleList(listBuilder.build())
        }

        state.nowPlayingFab(screenManager)?.let { builder.addAction(it) }
        return builder.build()
    }

    private fun buildFavoritesTemplate(): Template {
        val builder = ListTemplate.Builder()
            .setLoading(isLoadingFavorites)

        if (!isLoadingFavorites) {
            val maxItems = currentListLimit()
            val listBuilder = ItemList.Builder()
                .setNoItemsMessage("No liked songs yet")

            val includeShuffle = favoriteSongs.size >= 2 && maxItems >= 2
            if (includeShuffle) {
                val shuffleIcon = CarIcon.Builder(
                    IconCompat.createWithResource(carContext, R.drawable.ic_shortcut_shuffle)
                ).build()
                listBuilder.addItem(
                    Row.Builder()
                        .setTitle("Shuffle Favorites")
                        .addText("Play ${favoriteSongs.size} liked tracks in random order")
                        .setImage(shuffleIcon, Row.IMAGE_TYPE_ICON)
                        .setOnClickListener {
                            state.playSongs(favoriteSongs.shuffled(), 0)
                            state.openNowPlaying(screenManager)
                        }
                        .build()
                )
            }

            val songSlots = if (includeShuffle) (maxItems - 1).coerceAtLeast(0) else maxItems
            val placeholderIcon = CarIcon.Builder(
                IconCompat.createWithResource(carContext, R.drawable.ic_music_placeholder)
            ).build()

            favoriteSongs.take(songSlots).forEachIndexed { index, song ->
                listBuilder.addItem(
                    Row.Builder()
                        .setTitle(song.title.ifBlank { "Unknown track" })
                        .addText(song.displayArtist.ifBlank { "Unknown artist" })
                        .setImage(favoriteIcons[song.id] ?: placeholderIcon, Row.IMAGE_TYPE_LARGE)
                        .setOnClickListener {
                            state.playSongs(favoriteSongs, index)
                            state.openNowPlaying(screenManager)
                        }
                        .build()
                )
            }
            builder.setSingleList(listBuilder.build())
        }

        state.nowPlayingFab(screenManager)?.let { builder.addAction(it) }
        return builder.build()
    }

    private fun buildLibraryTemplate(): Template {
        val builder = ListTemplate.Builder()
            .setLoading(isLoadingLibrary)

        if (!isLoadingLibrary) {
            val maxItems = currentListLimit()
            val listBuilder = ItemList.Builder()
            val rows = mutableListOf(
                buildCategoryRow(
                    title = "Liked songs",
                    subtitle = songCountLabel(likedCount),
                    iconRes = R.drawable.round_favorite_24
                ) {
                    state.pushScreenSafely(
                        screenManager,
                        AutoMediaListScreen(
                            carContext,
                            state,
                            AutoMediaListScreen.Mode.LIKED_SONGS,
                            "Liked songs"
                        )
                    )
                },
                buildCategoryRow(
                    title = "Playlists",
                    subtitle = if (playlistCount == 1) "1 playlist" else "$playlistCount playlists",
                    iconRes = R.drawable.ic_shortcut_playlist
                ) {
                    state.pushScreenSafely(
                        screenManager,
                        AutoMediaListScreen(
                            carContext,
                            state,
                            AutoMediaListScreen.Mode.PLAYLISTS,
                            "Playlists"
                        )
                    )
                },
                buildCategoryRow(
                    title = "Albums",
                    subtitle = if (albumCount == 1) "1 album" else "$albumCount albums",
                    iconRes = R.drawable.rounded_album_24
                ) {
                    state.pushScreenSafely(
                        screenManager,
                        AutoMediaListScreen(
                            carContext,
                            state,
                            AutoMediaListScreen.Mode.ALBUMS,
                            "Albums"
                        )
                    )
                },
                buildCategoryRow(
                    title = "Artists",
                    subtitle = if (artistCount == 1) "1 artist" else "$artistCount artists",
                    iconRes = R.drawable.rounded_artist_24
                ) {
                    state.pushScreenSafely(
                        screenManager,
                        AutoMediaListScreen(
                            carContext,
                            state,
                            AutoMediaListScreen.Mode.ARTISTS,
                            "Artists"
                        )
                    )
                },
                buildCategoryRow(
                    title = "All songs",
                    subtitle = songCountLabel(totalSongCount),
                    iconRes = R.drawable.ic_music_note_widget_preview
                ) {
                    state.pushScreenSafely(
                        screenManager,
                        AutoMediaListScreen(
                            carContext,
                            state,
                            AutoMediaListScreen.Mode.ALL_SONGS,
                            "All songs"
                        )
                    )
                }
            )

            if (state.editionHooks.hasYoutubeLoginCookie()) {
                rows.add(
                    buildCategoryRow(
                        title = "YT Music History",
                        subtitle = "Recently streamed",
                        iconRes = R.drawable.ic_yt_music
                    ) {
                        state.pushScreenSafely(
                            screenManager,
                            AutoMediaListScreen(
                                carContext,
                                state,
                                AutoMediaListScreen.Mode.YT_HISTORY,
                                "YT Music History"
                            )
                        )
                    }
                )
            }

            rows.take(maxItems).forEach { listBuilder.addItem(it) }
            builder.setSingleList(listBuilder.build())
        }

        state.nowPlayingFab(screenManager)?.let { builder.addAction(it) }
        return builder.build()
    }

    private fun buildCategoryRow(
        title: String,
        subtitle: String,
        iconRes: Int,
        onClick: () -> Unit
    ): Row {
        val icon = CarIcon.Builder(IconCompat.createWithResource(carContext, iconRes)).build()
        return Row.Builder()
            .setTitle(title)
            .addText(subtitle)
            .setImage(icon, Row.IMAGE_TYPE_ICON)
            .setBrowsable(true)
            .setOnClickListener(onClick)
            .build()
    }

    private fun songCountLabel(count: Int): String = if (count == 1) "1 song" else "$count songs"

    companion object {
        private const val TAB_HOME = "tab_home"
        private const val TAB_RECENT = "tab_recent"
        private const val TAB_FAVORITES = "tab_favorites"
        private const val TAB_LIBRARY = "tab_library"
    }
}
