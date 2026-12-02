package com.saurav.pixelmusic.data.service.auto

import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.constraints.ConstraintManager
import androidx.car.app.model.Action
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarIcon
import androidx.car.app.model.GridItem
import androidx.car.app.model.GridSection
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.SectionedItemTemplate
import androidx.car.app.model.Tab
import androidx.car.app.model.TabContents
import androidx.car.app.model.TabTemplate
import androidx.car.app.model.Template
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.saurav.pixelmusic.R
import com.saurav.pixelmusic.data.model.Song
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class AutoHomeTabScreen(
    carContext: CarContext,
    private val state: AutoCarSessionState
) : Screen(carContext) {

    private var activeTabId: String = TAB_HOME
    private var isLoadingHome: Boolean = true
    private var isLoadingRecent: Boolean = true
    private var isLoadingLibrary: Boolean = true

    private var quickPickSongs: List<Song> = emptyList()
    private var quickPickIcons: Map<String, CarIcon> = emptyMap()
    private var recentSongs: List<Song> = emptyList()
    private var recentIcons: Map<String, CarIcon> = emptyMap()

    private var likedCount: Int = 0
    private var playlistCount: Int = 0
    private var albumCount: Int = 0
    private var artistCount: Int = 0
    private var totalSongCount: Int = 0

    private val stateListener: () -> Unit = { invalidate() }

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                state.addStateListener(stateListener)
                loadAllTabsData()
            }

            override fun onStop(owner: LifecycleOwner) {
                state.removeStateListener(stateListener)
            }
        })
    }

    private fun loadAllTabsData() {
        state.sessionScope.launch {
            val gridLimit = runCatching {
                carContext.getCarService(ConstraintManager::class.java)
                    .getContentLimit(ConstraintManager.CONTENT_LIMIT_TYPE_GRID)
            }.getOrDefault(8).coerceIn(4, 12)

            val listLimit = runCatching {
                carContext.getCarService(ConstraintManager::class.java)
                    .getContentLimit(ConstraintManager.CONTENT_LIMIT_TYPE_LIST)
            }.getOrDefault(25).coerceAtMost(50)

            // Home: Quick picks (recent + random mix)
            val recentEngagements = runCatching {
                state.engagementDao.getRecentlyPlayedSongs(gridLimit)
            }.getOrDefault(emptyList())
            val recentFromDb = if (recentEngagements.isNotEmpty()) {
                val ids = recentEngagements.map { it.songId }
                val byId = state.musicRepository.getSongsByIdsOnce(ids).associateBy { it.id }
                ids.mapNotNull { byId[it] }
            } else {
                emptyList()
            }
            val quickPicks = if (recentFromDb.size >= gridLimit) {
                recentFromDb.take(gridLimit)
            } else {
                val randomFill = runCatching {
                    state.musicRepository.getRandomSongs(gridLimit)
                }.getOrDefault(emptyList())
                (recentFromDb + randomFill).distinctBy { it.id }.take(gridLimit)
            }
            quickPickSongs = quickPicks
            isLoadingHome = false
            invalidate()

            val loadedQuickIcons = mutableMapOf<String, CarIcon>()
            for (song in quickPicks) {
                loadedQuickIcons[song.id] = state.loadArtworkCarIcon(
                    song.albumArtUriString,
                    R.drawable.ic_music_placeholder
                )
            }
            quickPickIcons = loadedQuickIcons
            invalidate()

            // Recent tab
            val fullRecent = runCatching {
                val engagements = state.engagementDao.getRecentlyPlayedSongs(listLimit)
                val ids = engagements.map { it.songId }
                val byId = state.musicRepository.getSongsByIdsOnce(ids).associateBy { it.id }
                ids.mapNotNull { byId[it] }
            }.getOrDefault(emptyList())
            recentSongs = fullRecent
            isLoadingRecent = false
            invalidate()

            val loadedRecentIcons = mutableMapOf<String, CarIcon>()
            for (song in fullRecent.take(20)) {
                loadedRecentIcons[song.id] = state.loadArtworkCarIcon(
                    song.albumArtUriString,
                    R.drawable.ic_music_placeholder
                )
            }
            recentIcons = loadedRecentIcons
            invalidate()

            // Library counts
            likedCount = runCatching { state.musicRepository.getFavoriteSongCountFlow().first() }.getOrDefault(0)
            playlistCount = runCatching { state.playlistPreferencesRepository.userPlaylistsFlow.first().size }.getOrDefault(0)
            albumCount = runCatching { state.musicRepository.getAllAlbumsOnce().size }.getOrDefault(0)
            artistCount = runCatching { state.musicRepository.getAllArtistsOnce().size }.getOrDefault(0)
            totalSongCount = runCatching { state.musicRepository.getSongCountFlow().first() }.getOrDefault(0)
            isLoadingLibrary = false
            invalidate()
        }
    }

    override fun onGetTemplate(): Template {
        val activeContent = when (activeTabId) {
            TAB_RECENT -> buildRecentTemplate()
            TAB_LIBRARY -> buildLibraryTemplate()
            else -> buildHomeTemplate()
        }

        val homeIcon = CarIcon.Builder(IconCompat.createWithResource(carContext, R.drawable.home_24_rounded_filled)).build()
        val recentIcon = CarIcon.Builder(IconCompat.createWithResource(carContext, R.drawable.ic_auto_history)).build()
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
                    .setTitle("Library")
                    .setIcon(libraryIcon)
                    .setContentId(TAB_LIBRARY)
                    .build()
            )
            .setActiveTabContentId(activeTabId)
            .setTabContents(TabContents.Builder(activeContent).build())
            .build()
    }

    private fun buildHomeTemplate(): Template {
        val builder = SectionedItemTemplate.Builder()
            .setLoading(isLoadingHome)

        if (!isLoadingHome && quickPickSongs.isNotEmpty()) {
            val placeholderIcon = CarIcon.Builder(
                IconCompat.createWithResource(carContext, R.drawable.ic_music_placeholder)
            ).build()

            val gridSectionBuilder = GridSection.Builder()
                .setTitle("Quick picks")
                .setItemSize(GridSection.ITEM_SIZE_LARGE)

            quickPickSongs.forEachIndexed { index, song ->
                gridSectionBuilder.addItem(
                    GridItem.Builder()
                        .setTitle(song.title)
                        .setText(song.displayArtist)
                        .setImage(quickPickIcons[song.id] ?: placeholderIcon, GridItem.IMAGE_TYPE_LARGE)
                        .setOnClickListener {
                            state.playSongs(quickPickSongs, index)
                            screenManager.push(AutoNowPlayingScreen(carContext, state))
                        }
                        .build()
                )
            }
            builder.addSection(gridSectionBuilder.build())
        }

        nowPlayingFab()?.let { builder.addAction(it) }
        return builder.build()
    }

    private fun buildRecentTemplate(): Template {
        val builder = ListTemplate.Builder()
            .setLoading(isLoadingRecent)

        if (!isLoadingRecent) {
            val listBuilder = ItemList.Builder()
                .setNoItemsMessage("No recently played tracks")
            val placeholderIcon = CarIcon.Builder(
                IconCompat.createWithResource(carContext, R.drawable.ic_music_placeholder)
            ).build()

            recentSongs.forEachIndexed { index, song ->
                listBuilder.addItem(
                    Row.Builder()
                        .setTitle(song.title)
                        .addText(song.displayArtist)
                        .setImage(recentIcons[song.id] ?: placeholderIcon, Row.IMAGE_TYPE_LARGE)
                        .setOnClickListener {
                            state.playSongs(recentSongs, index)
                            screenManager.push(AutoNowPlayingScreen(carContext, state))
                        }
                        .build()
                )
            }
            builder.setSingleList(listBuilder.build())
        }

        nowPlayingFab()?.let { builder.addAction(it) }
        return builder.build()
    }

    private fun buildLibraryTemplate(): Template {
        val builder = ListTemplate.Builder()
            .setLoading(isLoadingLibrary)

        if (!isLoadingLibrary) {
            val listBuilder = ItemList.Builder()

            listBuilder.addItem(
                buildCategoryRow(
                    title = "Liked songs",
                    subtitle = songCountLabel(likedCount),
                    iconRes = R.drawable.round_favorite_24
                ) {
                    screenManager.push(
                        AutoMediaListScreen(
                            carContext,
                            state,
                            AutoMediaListScreen.Mode.LIKED_SONGS,
                            "Liked songs"
                        )
                    )
                }
            )
            listBuilder.addItem(
                buildCategoryRow(
                    title = "Playlists",
                    subtitle = if (playlistCount == 1) "1 playlist" else "$playlistCount playlists",
                    iconRes = R.drawable.ic_shortcut_playlist
                ) {
                    screenManager.push(
                        AutoMediaListScreen(
                            carContext,
                            state,
                            AutoMediaListScreen.Mode.PLAYLISTS,
                            "Playlists"
                        )
                    )
                }
            )
            listBuilder.addItem(
                buildCategoryRow(
                    title = "Albums",
                    subtitle = if (albumCount == 1) "1 album" else "$albumCount albums",
                    iconRes = R.drawable.rounded_album_24
                ) {
                    screenManager.push(
                        AutoMediaListScreen(
                            carContext,
                            state,
                            AutoMediaListScreen.Mode.ALBUMS,
                            "Albums"
                        )
                    )
                }
            )
            listBuilder.addItem(
                buildCategoryRow(
                    title = "Artists",
                    subtitle = if (artistCount == 1) "1 artist" else "$artistCount artists",
                    iconRes = R.drawable.rounded_artist_24
                ) {
                    screenManager.push(
                        AutoMediaListScreen(
                            carContext,
                            state,
                            AutoMediaListScreen.Mode.ARTISTS,
                            "Artists"
                        )
                    )
                }
            )
            listBuilder.addItem(
                buildCategoryRow(
                    title = "All songs",
                    subtitle = songCountLabel(totalSongCount),
                    iconRes = R.drawable.ic_music_note_widget_preview
                ) {
                    screenManager.push(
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
                listBuilder.addItem(
                    buildCategoryRow(
                        title = "YT Music History",
                        subtitle = "Recently streamed",
                        iconRes = R.drawable.ic_yt_music
                    ) {
                        screenManager.push(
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

            builder.setSingleList(listBuilder.build())
        }

        nowPlayingFab()?.let { builder.addAction(it) }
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

    private fun nowPlayingFab(): Action? {
        if (state.currentMediaItem() == null) return null
        val icon = CarIcon.Builder(
            IconCompat.createWithResource(carContext, R.drawable.outline_graph_1_24)
        ).build()
        return Action.Builder()
            .setIcon(icon)
            .setBackgroundColor(CarColor.PRIMARY)
            .setOnClickListener {
                screenManager.push(AutoNowPlayingScreen(carContext, state))
            }
            .build()
    }

    private fun songCountLabel(count: Int): String = if (count == 1) "1 song" else "$count songs"

    companion object {
        private const val TAB_HOME = "tab_home"
        private const val TAB_RECENT = "tab_recent"
        private const val TAB_LIBRARY = "tab_library"
    }
}
