@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class
)
package com.saurav.pixelmusic.presentation.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.util.UnstableApi
import androidx.navigation.NavController
import com.saurav.pixelmusic.data.remote.youtube.toNativeSong
import com.saurav.pixelmusic.presentation.components.MiniPlayerHeight
import com.saurav.pixelmusic.presentation.components.SmartImage
import com.saurav.pixelmusic.presentation.components.SourceSyncBeacon
import com.saurav.pixelmusic.presentation.components.SyncSourceType
import com.saurav.pixelmusic.presentation.navigation.Screen
import com.saurav.pixelmusic.presentation.navigation.navigateSafely
import com.saurav.pixelmusic.presentation.viewmodel.PlayerViewModel
import com.saurav.pixelmusic.ui.theme.GoogleSansRounded
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import racra.compose.smooth_corner_rect_library.AbsoluteSmoothCornerShape
import saurav.shru.pixelmusic.innertube.YouTube
import saurav.shru.pixelmusic.innertube.models.ArtistItem
import saurav.shru.pixelmusic.innertube.models.PlaylistItem
import saurav.shru.pixelmusic.innertube.models.SongItem
import saurav.shru.pixelmusic.innertube.models.YTItem

private enum class PodcastHubTab(val label: String) {
    ALL("All"),
    YOUR_LIBRARY("Your Library"),
    CHANNELS("Channels"),
    BROWSE("Browse")
}

private data class ExpandedPodcastSectionState(
    val sectionKey: String,
    val title: String,
    val isEpisodeList: Boolean,
    val items: List<YTItem>,
    val isLoadingMore: Boolean = false
)

@androidx.annotation.OptIn(UnstableApi::class)
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PodcastsScreen(
    navController: NavController,
    playerViewModel: PlayerViewModel,
    onBackClick: () -> Unit
) {
    var podcastsPage by remember {
        mutableStateOf(com.saurav.pixelmusic.data.cache.BrowseScreenCache.peekPodcasts())
    }
    var isLoading by remember { mutableStateOf(podcastsPage == null) }
    var isRefreshing by remember { mutableStateOf(false) }
    var selectedTab by remember { mutableStateOf(PodcastHubTab.ALL) }
    var showSearch by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var isSearching by remember { mutableStateOf(false) }
    var searchedShows by remember { mutableStateOf<List<PlaylistItem>>(emptyList()) }
    var searchedEpisodes by remember { mutableStateOf<List<SongItem>>(emptyList()) }
    var expandedSection by remember { mutableStateOf<ExpandedPodcastSectionState?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val pullRefreshState = rememberPullToRefreshState()

    BackHandler(enabled = expandedSection != null) {
        expandedSection = null
    }

    fun openExpandedSection(
        title: String,
        initialItems: List<YTItem>,
        isEpisodeList: Boolean,
        moreBrowseId: String? = null,
        moreParams: String? = null
    ) {
        val key = "${title}_${isEpisodeList}_${moreBrowseId.orEmpty()}_${moreParams.orEmpty()}"
        expandedSection = ExpandedPodcastSectionState(
            sectionKey = key,
            title = title,
            isEpisodeList = isEpisodeList,
            items = initialItems,
            isLoadingMore = !moreBrowseId.isNullOrBlank()
        )
        if (!moreBrowseId.isNullOrBlank()) {
            scope.launch {
                val fetched = try {
                    withContext(Dispatchers.IO) {
                        YouTube.browse(
                            browseId = moreBrowseId,
                            params = moreParams,
                            setLogin = YouTube.hasLoginCookie()
                        ).getOrNull()?.items?.flatMap { it.items }.orEmpty()
                    }
                } catch (_: Exception) {
                    emptyList()
                }
                expandedSection = expandedSection?.let { current ->
                    if (current.sectionKey == key) {
                        val merged = (fetched + current.items).distinctBy { it.id }
                        current.copy(items = merged, isLoadingMore = false)
                    } else {
                        current
                    }
                }
            }
        }
    }

    fun loadPodcasts(refresh: Boolean = false) {
        scope.launch {
            if (!refresh) {
                val cached = com.saurav.pixelmusic.data.cache.BrowseScreenCache.getPodcasts(context)
                if (cached != null) {
                    podcastsPage = cached
                    isLoading = false
                    return@launch
                }
            }
            if (refresh) isRefreshing = true else isLoading = true
            error = null
            try {
                val page = withContext(Dispatchers.IO) {
                    YouTube.podcasts().getOrNull()
                }
                if (page != null) {
                    podcastsPage = page
                    com.saurav.pixelmusic.data.cache.BrowseScreenCache.putPodcasts(context, page)
                    com.saurav.pixelmusic.data.image.ThumbnailPrefetcher.prefetch(
                        context = context,
                        urls = buildList {
                            page.savedShows.take(10).forEach { add(it.thumbnail) }
                            page.sections.take(3).forEach { section ->
                                section.items.take(8).forEach { add(it.thumbnail) }
                            }
                        },
                        maxCount = 24
                    )
                    if (YouTube.hasLoginCookie()) {
                        SourceSyncBeacon.emit(
                            source = SyncSourceType.YOUTUBE,
                            title = "Podcasts Synced",
                            subtitle = "${page.savedShows.size} saved shows"
                        )
                    }
                } else {
                    error = "Failed to load podcasts from YouTube Music"
                }
            } catch (e: Exception) {
                error = "Failed to load podcasts"
            }
            isLoading = false
            isRefreshing = false
        }
    }

    LaunchedEffect(Unit) {
        loadPodcasts(refresh = false)
    }

    LaunchedEffect(searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) {
            searchedShows = emptyList()
            searchedEpisodes = emptyList()
            isSearching = false
            return@LaunchedEffect
        }
        delay(320L)
        isSearching = true
        val (showsRes, episodesRes) = withContext(Dispatchers.IO) {
            coroutineScope {
                val s = async {
                    YouTube.search(q, YouTube.SearchFilter.FILTER_PODCAST, setLogin = YouTube.hasLoginCookie())
                        .getOrNull()?.items?.filterIsInstance<PlaylistItem>().orEmpty()
                }
                val e = async {
                    YouTube.search(q, YouTube.SearchFilter.FILTER_EPISODE, setLogin = YouTube.hasLoginCookie())
                        .getOrNull()?.items?.filterIsInstance<SongItem>().orEmpty()
                }
                s.await() to e.await()
            }
        }
        searchedShows = showsRes
        searchedEpisodes = episodesRes
        isSearching = false
    }

    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    // Smooth directional page navigation between the main Podcasts hub and drill-down views
    AnimatedContent(
        targetState = expandedSection,
        transitionSpec = {
            if (targetState != null && initialState == null) {
                (slideInHorizontally(tween(260, easing = FastOutSlowInEasing)) { it / 3 } +
                    fadeIn(tween(220, easing = FastOutSlowInEasing)))
                    .togetherWith(
                        slideOutHorizontally(tween(240, easing = FastOutSlowInEasing)) { -it / 6 } +
                            fadeOut(tween(180))
                    )
            } else if (targetState == null && initialState != null) {
                (slideInHorizontally(tween(260, easing = FastOutSlowInEasing)) { -it / 6 } +
                    fadeIn(tween(220, easing = FastOutSlowInEasing)))
                    .togetherWith(
                        slideOutHorizontally(tween(240, easing = FastOutSlowInEasing)) { it / 3 } +
                            fadeOut(tween(180))
                    )
            } else {
                fadeIn(tween(200)).togetherWith(fadeOut(tween(160)))
            }
        },
        contentKey = { it?.sectionKey ?: "hub" },
        label = "podcasts_navigation"
    ) { currentExpanded ->
        if (currentExpanded != null) {
            Scaffold(
                modifier = Modifier.fillMaxSize(),
                containerColor = MaterialTheme.colorScheme.background,
                topBar = {
                    TopAppBar(
                        title = {
                            Text(
                                text = currentExpanded.title,
                                fontFamily = GoogleSansRounded,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        navigationIcon = {
                            IconButton(onClick = { expandedSection = null }) {
                                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.background
                        )
                    )
                }
            ) { innerPadding ->
                if (currentExpanded.isEpisodeList) {
                    val episodes = currentExpanded.items.filterIsInstance<SongItem>()
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding),
                        contentPadding = PaddingValues(
                            top = 8.dp,
                            bottom = navBarBottom + MiniPlayerHeight + 32.dp
                        ),
                        verticalArrangement = Arrangement.spacedBy(18.dp)
                    ) {
                        if (currentExpanded.isLoadingMore) {
                            item(key = "expanded_loading") {
                                LinearProgressIndicator(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp)
                                )
                            }
                        }
                        itemsIndexed(episodes, key = { idx, ep -> "exp_ep_${idx}_${ep.id}" }) { _, episode ->
                            PodcastEpisodeFullWidthCard(
                                episode = episode,
                                contextEpisodes = episodes,
                                queueName = currentExpanded.title,
                                playerViewModel = playerViewModel
                            )
                        }
                    }
                } else {
                    val shows = currentExpanded.items.filterIsInstance<PlaylistItem>()
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(2),
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding),
                        contentPadding = PaddingValues(
                            start = 16.dp,
                            end = 16.dp,
                            top = 8.dp,
                            bottom = navBarBottom + MiniPlayerHeight + 32.dp
                        ),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalArrangement = Arrangement.spacedBy(18.dp)
                    ) {
                        if (currentExpanded.isLoadingMore) {
                            item(key = "expanded_grid_loading", span = { GridItemSpan(maxLineSpan) }) {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            }
                        }
                        itemsIndexed(shows, key = { idx, show -> "exp_show_${idx}_${show.id}" }) { _, show ->
                            PodcastShowGridCard(show = show, navController = navController)
                        }
                    }
                }
            }
            return@AnimatedContent
        }

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background
        ) { innerPadding ->
        PullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = { loadPodcasts(refresh = true) },
            state = pullRefreshState,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            indicator = {
                PullToRefreshDefaults.LoadingIndicator(
                    state = pullRefreshState,
                    isRefreshing = isRefreshing,
                    modifier = Modifier.align(Alignment.TopCenter)
                )
            }
        ) {
            val page = podcastsPage
            if (isLoading && page == null) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                }
            } else if (error != null && page == null) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = error ?: "Unknown error",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.error
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Button(onClick = { loadPodcasts(refresh = false) }) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Retry")
                    }
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        top = statusBarTop + 6.dp,
                        bottom = navBarBottom + MiniPlayerHeight + 32.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(22.dp)
                ) {
                    // Top Row: Back + Search (matches YouTube Music Podcasts)
                    item(key = "header") {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IconButton(onClick = onBackClick) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                        contentDescription = "Back",
                                        tint = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                                IconButton(onClick = {
                                    showSearch = !showSearch
                                    if (!showSearch) searchQuery = ""
                                }) {
                                    Icon(
                                        imageVector = if (showSearch) Icons.Rounded.Close else Icons.Rounded.Search,
                                        contentDescription = "Search podcasts",
                                        tint = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                            Text(
                                text = "Podcasts",
                                fontFamily = GoogleSansRounded,
                                fontWeight = FontWeight.ExtraBold,
                                style = MaterialTheme.typography.headlineLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
                            )
                        }
                    }

                    // Search Bar
                    item(key = "search_bar") {
                        AnimatedVisibility(
                            visible = showSearch,
                            enter = expandVertically() + fadeIn(),
                            exit = shrinkVertically() + fadeOut()
                        ) {
                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                placeholder = { Text("Search podcasts, shows, or episodes…") },
                                singleLine = true,
                                shape = CircleShape,
                                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                                trailingIcon = {
                                    if (searchQuery.isNotEmpty()) {
                                        IconButton(onClick = { searchQuery = "" }) {
                                            Icon(Icons.Rounded.Close, contentDescription = "Clear")
                                        }
                                    }
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp)
                            )
                        }
                    }

                    // Filter Tabs (All / Your Library / Channels / Browse)
                    if (searchQuery.isBlank()) {
                        item(key = "filter_chips") {
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 16.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                items(PodcastHubTab.entries) { tab ->
                                    val selected = selectedTab == tab
                                    FilterChip(
                                        selected = selected,
                                        onClick = { selectedTab = tab },
                                        label = {
                                            Text(
                                                text = tab.label,
                                                fontFamily = GoogleSansRounded,
                                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                            )
                                        },
                                        shape = CircleShape
                                    )
                                }
                            }
                        }
                    }

                    // Search Results Mode
                    if (searchQuery.isNotBlank()) {
                        if (isSearching) {
                            item(key = "search_loading") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(32.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                                }
                            }
                        } else {
                            if (searchedShows.isNotEmpty()) {
                                item(key = "search_shows_header") {
                                    PodcastSectionHeader(
                                        title = "Shows",
                                        onSeeAllClick = { openExpandedSection("Shows", searchedShows, isEpisodeList = false) }
                                    )
                                }
                                item(key = "search_shows_row") {
                                    PodcastShowsCarousel(searchedShows, navController)
                                }
                            }
                            if (searchedEpisodes.isNotEmpty()) {
                                item(key = "search_episodes_header") {
                                    PodcastSectionHeader(
                                        title = "Episodes",
                                        onSeeAllClick = { openExpandedSection("Episodes", searchedEpisodes, isEpisodeList = true) }
                                    )
                                }
                                itemsIndexed(searchedEpisodes, key = { idx, ep -> "search_ep_${idx}_${ep.id}" }) { _, episode ->
                                    PodcastEpisodeFullWidthCard(
                                        episode = episode,
                                        contextEpisodes = searchedEpisodes,
                                        queueName = "Podcast Search",
                                        playerViewModel = playerViewModel
                                    )
                                }
                            }
                            if (searchedShows.isEmpty() && searchedEpisodes.isEmpty()) {
                                item(key = "search_empty") {
                                    PodcastEmptyStateCard(
                                        title = "No matching podcasts",
                                        message = "No shows or episodes found for \"${searchQuery.trim()}\"."
                                    )
                                }
                            }
                        }
                    } else if (page != null) {
                        val showLibrary = selectedTab == PodcastHubTab.ALL || selectedTab == PodcastHubTab.YOUR_LIBRARY
                        val showChannels = selectedTab == PodcastHubTab.CHANNELS
                        val showCategories = selectedTab == PodcastHubTab.ALL || selectedTab == PodcastHubTab.BROWSE
                        val showBrowseShelves = selectedTab == PodcastHubTab.ALL || selectedTab == PodcastHubTab.BROWSE

                        // 1. Account Saved Shows (when logged in)
                        if (showLibrary && page.savedShows.isNotEmpty()) {
                            item(key = "saved_shows_header") {
                                PodcastSectionHeader(
                                    title = "Your saved shows",
                                    onSeeAllClick = { openExpandedSection("Your saved shows", page.savedShows, isEpisodeList = false) }
                                )
                            }
                            item(key = "saved_shows_carousel") {
                                PodcastShowsCarousel(page.savedShows, navController)
                            }
                        }

                        // 2. Account Episodes for Later (horizontal 16:9 carousel in All, vertical list in Your Library)
                        if (showLibrary && page.savedEpisodes.isNotEmpty()) {
                            item(key = "saved_episodes_header") {
                                PodcastSectionHeader(
                                    title = "Episodes for later",
                                    onSeeAllClick = { openExpandedSection("Episodes for later", page.savedEpisodes, isEpisodeList = true) }
                                )
                            }
                            if (selectedTab == PodcastHubTab.YOUR_LIBRARY) {
                                itemsIndexed(page.savedEpisodes.take(40), key = { idx, ep -> "saved_ep_${idx}_${ep.id}" }) { _, episode ->
                                    PodcastEpisodeFullWidthCard(
                                        episode = episode,
                                        contextEpisodes = page.savedEpisodes,
                                        queueName = "Episodes for later",
                                        playerViewModel = playerViewModel
                                    )
                                }
                            } else {
                                item(key = "saved_episodes_carousel") {
                                    PodcastEpisodesCarousel(
                                        episodes = page.savedEpisodes.take(15),
                                        queueName = "Episodes for later",
                                        playerViewModel = playerViewModel
                                    )
                                }
                            }
                        }

                        if (selectedTab == PodcastHubTab.YOUR_LIBRARY && page.savedShows.isEmpty() && page.savedEpisodes.isEmpty()) {
                            item(key = "empty_library_podcasts") {
                                PodcastEmptyStateCard(
                                    title = "Your podcast library is empty",
                                    message = if (YouTube.hasLoginCookie()) {
                                        "Save shows or episodes in YouTube Music and they will appear here."
                                    } else {
                                        "Sign in with your YouTube Music account in Settings to see your personalized podcasts and saved library."
                                    }
                                )
                            }
                        }

                        // 3. Personalized & Popular FEmusic_podcasts Shelves (exact YTM horizontal carousel style)
                        if (showBrowseShelves) {
                            val activeSections = if (page.sections.isNotEmpty()) {
                                page.sections
                            } else {
                                page.browseSections.map {
                                    YouTube.PodcastSection(
                                        title = it.title ?: "Podcasts",
                                        items = it.items,
                                        isEpisodeShelf = it.items.any { item -> item is SongItem }
                                    )
                                }
                            }

                            activeSections.forEachIndexed { idx, section ->
                                val secShows = section.items.filterIsInstance<PlaylistItem>()
                                val secEpisodes = section.items.filterIsInstance<SongItem>()
                                val secChannels = section.items.filterIsInstance<ArtistItem>()
                                val secTitle = section.title

                                val isMixedShelf = secShows.isNotEmpty() && secEpisodes.isNotEmpty()
                                if (secShows.isNotEmpty()) {
                                    val showHeaderTitle = if (isMixedShelf) "$secTitle · Shows" else secTitle
                                    item(key = "sec_shows_h_$idx") {
                                        PodcastSectionHeader(
                                            title = showHeaderTitle,
                                            onSeeAllClick = {
                                                openExpandedSection(
                                                    title = showHeaderTitle,
                                                    initialItems = secShows,
                                                    isEpisodeList = false,
                                                    moreBrowseId = section.moreBrowseId,
                                                    moreParams = section.moreParams
                                                )
                                            }
                                        )
                                    }
                                    item(key = "sec_shows_c_$idx") {
                                        PodcastShowsCarousel(secShows, navController)
                                    }
                                }
                                if (secEpisodes.isNotEmpty()) {
                                    val epHeaderTitle = if (isMixedShelf) "$secTitle · Episodes" else secTitle
                                    item(key = "sec_eps_h_$idx") {
                                        PodcastSectionHeader(
                                            title = epHeaderTitle,
                                            onSeeAllClick = {
                                                openExpandedSection(
                                                    title = epHeaderTitle,
                                                    initialItems = secEpisodes,
                                                    isEpisodeList = true,
                                                    moreBrowseId = section.moreBrowseId,
                                                    moreParams = section.moreParams
                                                )
                                            }
                                        )
                                    }
                                    item(key = "sec_eps_c_$idx") {
                                        PodcastEpisodesCarousel(
                                            episodes = secEpisodes,
                                            queueName = epHeaderTitle,
                                            playerViewModel = playerViewModel
                                        )
                                    }
                                }
                                if (secChannels.isNotEmpty() && selectedTab == PodcastHubTab.BROWSE) {
                                    item(key = "sec_ch_h_$idx") {
                                        PodcastSectionHeader(title = secTitle)
                                    }
                                    item(key = "sec_ch_c_$idx") {
                                        PodcastChannelsCarousel(secChannels, navController)
                                    }
                                }
                            }
                        }

                        // 4. Podcast Channels Tab
                        if (showChannels) {
                            if (page.channels.isNotEmpty()) {
                                item(key = "channels_header") {
                                    PodcastSectionHeader(title = "Podcast channels")
                                }
                                item(key = "channels_carousel") {
                                    PodcastChannelsCarousel(page.channels, navController)
                                }
                            } else {
                                item(key = "empty_channels_podcasts") {
                                    PodcastEmptyStateCard(
                                        title = "No podcast channels yet",
                                        message = "Channels from your saved and recommended shows will appear here."
                                    )
                                }
                            }
                        }

                        if (selectedTab == PodcastHubTab.ALL &&
                            page.savedShows.isEmpty() &&
                            page.savedEpisodes.isEmpty() &&
                            page.sections.isEmpty() &&
                            page.browseSections.isEmpty() &&
                            page.categories.isEmpty()
                        ) {
                            item(key = "empty_all_podcasts") {
                                PodcastEmptyStateCard(
                                    title = "Couldn't load podcasts",
                                    message = "Pull down or tap retry to refresh your YouTube Music podcasts feed.",
                                    onRetry = { loadPodcasts(refresh = true) }
                                )
                            }
                        }

                        // 5. Browse Categories
                        if (showCategories && page.categories.isNotEmpty()) {
                            item(key = "categories_header") {
                                PodcastSectionHeader(title = "Categories")
                            }
                            item(key = "categories_carousel") {
                                LazyRow(
                                    contentPadding = PaddingValues(horizontal = 16.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    itemsIndexed(page.categories, key = { idx, cat -> "cat_${idx}_${cat.browseId}_${cat.params}" }) { _, cat ->
                                        val stripe = cat.stripeColor?.let { Color(it) } ?: MaterialTheme.colorScheme.primary
                                        Surface(
                                            onClick = {
                                                navController.navigateSafely(
                                                    Screen.MoodDetail.createRoute(cat.title, cat.browseId, cat.params)
                                                )
                                            },
                                            shape = AbsoluteSmoothCornerShape(16.dp, 60),
                                            color = MaterialTheme.colorScheme.surfaceContainerHigh
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                modifier = Modifier.padding(end = 16.dp)
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .width(6.dp)
                                                        .height(48.dp)
                                                        .background(stripe)
                                                )
                                                Spacer(modifier = Modifier.width(12.dp))
                                                Text(
                                                    text = cat.title,
                                                    fontFamily = GoogleSansRounded,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = MaterialTheme.colorScheme.onSurface
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    }
}

@Composable
private fun PodcastEmptyStateCard(
    title: String,
    message: String,
    onRetry: (() -> Unit)? = null
) {
    Surface(
        shape = AbsoluteSmoothCornerShape(20.dp, 60),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 22.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = title,
                fontFamily = GoogleSansRounded,
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (onRetry != null) {
                Spacer(modifier = Modifier.height(6.dp))
                FilledTonalButton(onClick = onRetry, shape = CircleShape) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Retry", fontFamily = GoogleSansRounded, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun PodcastSectionHeader(
    title: String,
    onSeeAllClick: (() -> Unit)? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onSeeAllClick != null) Modifier.clickable(onClick = onSeeAllClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = title,
            fontFamily = GoogleSansRounded,
            fontWeight = FontWeight.Bold,
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (onSeeAllClick != null) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = "See all $title",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(26.dp)
            )
        }
    }
}

@Composable
private fun PodcastShowsCarousel(
    shows: List<PlaylistItem>,
    navController: NavController
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        itemsIndexed(shows, key = { idx, show -> "show_${idx}_${show.id}" }) { _, show ->
            Column(
                modifier = Modifier
                    .width(156.dp)
                    .clickable {
                        if (show.id.isNotBlank()) {
                            navController.navigateSafely(Screen.PlaylistDetail.createRoute(show.id))
                        }
                    }
            ) {
                SmartImage(
                    model = show.thumbnail,
                    contentDescription = show.title,
                    contentScale = ContentScale.Crop,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.size(156.dp)
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = show.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = show.author?.name ?: show.songCountText ?: "Podcast",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun PodcastShowGridCard(
    show: PlaylistItem,
    navController: NavController
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable {
                if (show.id.isNotBlank()) {
                    navController.navigateSafely(Screen.PlaylistDetail.createRoute(show.id))
                }
            }
    ) {
        SmartImage(
            model = show.thumbnail,
            contentDescription = show.title,
            contentScale = ContentScale.Crop,
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = show.title,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = show.author?.name ?: show.songCountText ?: "Podcast",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun PodcastEpisodesCarousel(
    episodes: List<SongItem>,
    queueName: String,
    playerViewModel: PlayerViewModel
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        itemsIndexed(episodes, key = { idx, ep -> "ep_row_${idx}_${ep.id}" }) { _, episode ->
            Column(
                modifier = Modifier
                    .width(296.dp)
                    .clickable {
                        val songNative = episode.toNativeSong()
                        playerViewModel.showAndPlaySong(
                            song = songNative,
                            contextSongs = episodes.map { it.toNativeSong() },
                            queueName = queueName
                        )
                    }
            ) {
                PodcastEpisodeThumbnail(episode = episode)
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = episode.title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = episode.artists.joinToString(" · ") { it.name }.ifBlank { "Podcast Episode" },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun PodcastEpisodeFullWidthCard(
    episode: SongItem,
    contextEpisodes: List<SongItem>,
    queueName: String,
    playerViewModel: PlayerViewModel
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clickable {
                val songNative = episode.toNativeSong()
                playerViewModel.showAndPlaySong(
                    song = songNative,
                    contextSongs = contextEpisodes.map { it.toNativeSong() },
                    queueName = queueName
                )
            }
    ) {
        PodcastEpisodeThumbnail(episode = episode)
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = episode.title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = episode.artists.joinToString(" · ") { it.name }.ifBlank { "Podcast Episode" },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun PodcastEpisodeThumbnail(episode: SongItem) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(10.dp))
    ) {
        SmartImage(
            model = episode.thumbnail,
            contentDescription = episode.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
        if (episode.duration != null && episode.duration > 0) {
            val minutes = episode.duration / 60
            val seconds = episode.duration % 60
            val timeText = if (minutes >= 60) {
                val hours = minutes / 60
                val remMinutes = minutes % 60
                String.format("%d:%02d:%02d", hours, remMinutes, seconds)
            } else {
                String.format("%d:%02d", minutes, seconds)
            }
            Surface(
                shape = RoundedCornerShape(4.dp),
                color = Color.Black.copy(alpha = 0.82f),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(8.dp)
            ) {
                Text(
                    text = timeText,
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
        }
    }
}

@Composable
private fun PodcastChannelsCarousel(
    channels: List<ArtistItem>,
    navController: NavController
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        itemsIndexed(channels, key = { idx, ch -> "channel_${idx}_${ch.id}" }) { _, channel ->
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .width(104.dp)
                    .clickable {
                        if (channel.id.isNotBlank()) {
                            navController.navigateSafely(Screen.ArtistDetail.createRoute(channel.id))
                        }
                    }
            ) {
                SmartImage(
                    model = channel.thumbnail,
                    contentDescription = channel.title,
                    contentScale = ContentScale.Crop,
                    shape = CircleShape,
                    modifier = Modifier.size(96.dp)
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = channel.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}
