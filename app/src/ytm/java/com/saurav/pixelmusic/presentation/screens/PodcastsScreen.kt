@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class
)
package com.saurav.pixelmusic.presentation.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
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
import androidx.compose.ui.graphics.Brush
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
import com.saurav.pixelmusic.ui.modifiers.scrollMotionBlur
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

private enum class PodcastHubTab(val label: String) {
    ALL("All"),
    YOUR_LIBRARY("Your Library"),
    CHANNELS("Channels"),
    BROWSE("Browse")
}

@androidx.annotation.OptIn(UnstableApi::class)
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PodcastsScreen(
    navController: NavController,
    playerViewModel: PlayerViewModel,
    onBackClick: () -> Unit
) {
    var isLoading by remember { mutableStateOf(true) }
    var isRefreshing by remember { mutableStateOf(false) }
    var podcastsPage by remember { mutableStateOf<YouTube.PodcastsPage?>(null) }
    var selectedTab by remember { mutableStateOf(PodcastHubTab.ALL) }
    var showSearch by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var isSearching by remember { mutableStateOf(false) }
    var searchedShows by remember { mutableStateOf<List<PlaylistItem>>(emptyList()) }
    var searchedEpisodes by remember { mutableStateOf<List<SongItem>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val pullRefreshState = rememberPullToRefreshState()

    fun loadPodcasts(refresh: Boolean = false) {
        scope.launch {
            if (refresh) isRefreshing = true else isLoading = true
            error = null
            try {
                val page = withContext(Dispatchers.IO) {
                    YouTube.podcasts().getOrNull()
                }
                if (page != null) {
                    podcastsPage = page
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
                    YouTube.search(q, YouTube.SearchFilter.FILTER_PODCAST)
                        .getOrNull()?.items?.filterIsInstance<PlaylistItem>().orEmpty()
                }
                val e = async {
                    YouTube.search(q, YouTube.SearchFilter.FILTER_EPISODE)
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
                    modifier = Modifier
                        .fillMaxSize()
                        .scrollMotionBlur(listState, enabled = true),
                    contentPadding = PaddingValues(
                        top = statusBarTop + 8.dp,
                        bottom = navBarBottom + MiniPlayerHeight + 32.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(20.dp)
                ) {
                    // Header Bar + Search Toggle
                    item(key = "header") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(onClick = onBackClick) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                    contentDescription = "Back",
                                    tint = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Podcasts",
                                fontFamily = GoogleSansRounded,
                                fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.headlineMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(onClick = {
                                showSearch = !showSearch
                                if (!showSearch) searchQuery = ""
                            }) {
                                Icon(
                                    imageVector = if (showSearch) Icons.Rounded.Close else Icons.Rounded.Search,
                                    contentDescription = "Search podcasts"
                                )
                            }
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
                                    PodcastSectionTitle("Shows")
                                }
                                item(key = "search_shows_row") {
                                    PodcastShowsCarousel(searchedShows, navController)
                                }
                            }
                            if (searchedEpisodes.isNotEmpty()) {
                                item(key = "search_episodes_header") {
                                    PodcastSectionTitle("Episodes")
                                }
                                items(searchedEpisodes, key = { "search_ep_${it.id}" }) { episode ->
                                    PodcastEpisodeCard(
                                        episode = episode,
                                        contextEpisodes = searchedEpisodes,
                                        queueName = "Podcast Search",
                                        playerViewModel = playerViewModel
                                    )
                                }
                            }
                        }
                    } else if (page != null) {
                        val showLibrary = selectedTab == PodcastHubTab.ALL || selectedTab == PodcastHubTab.YOUR_LIBRARY
                        val showChannels = selectedTab == PodcastHubTab.ALL || selectedTab == PodcastHubTab.CHANNELS
                        val showCategories = selectedTab == PodcastHubTab.ALL || selectedTab == PodcastHubTab.BROWSE
                        val showBrowseShelves = selectedTab == PodcastHubTab.ALL || selectedTab == PodcastHubTab.BROWSE

                        // 1. Account Saved Shows
                        if (showLibrary && page.savedShows.isNotEmpty()) {
                            item(key = "saved_shows_header") {
                                PodcastSectionTitle("Your Saved Shows")
                            }
                            item(key = "saved_shows_carousel") {
                                PodcastShowsCarousel(page.savedShows, navController)
                            }
                        }

                        // 2. Account Episodes for Later
                        if (showLibrary && page.savedEpisodes.isNotEmpty()) {
                            item(key = "saved_episodes_header") {
                                PodcastSectionTitle("Episodes for Later")
                            }
                            items(page.savedEpisodes.take(if (selectedTab == PodcastHubTab.YOUR_LIBRARY) 30 else 6), key = { "saved_ep_${it.id}" }) { episode ->
                                PodcastEpisodeCard(
                                    episode = episode,
                                    contextEpisodes = page.savedEpisodes,
                                    queueName = "Episodes for Later",
                                    playerViewModel = playerViewModel
                                )
                            }
                        }

                        if (selectedTab == PodcastHubTab.YOUR_LIBRARY && page.savedShows.isEmpty() && page.savedEpisodes.isEmpty()) {
                            item(key = "empty_library_podcasts") {
                                Text(
                                    text = if (YouTube.hasLoginCookie()) {
                                        "No saved podcasts or episodes in your YouTube Music library yet."
                                    } else {
                                        "Sign in with your YouTube Music account in Settings to view your saved shows and episodes."
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)
                                )
                            }
                        }

                        // 3. Podcast Channels
                        if (showChannels && page.channels.isNotEmpty()) {
                            item(key = "channels_header") {
                                PodcastSectionTitle("Podcast Channels")
                            }
                            item(key = "channels_carousel") {
                                LazyRow(
                                    contentPadding = PaddingValues(horizontal = 16.dp),
                                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                                ) {
                                    items(page.channels, key = { "channel_${it.id}" }) { channel ->
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            modifier = Modifier
                                                .width(104.dp)
                                                .clickable {
                                                    navController.navigateSafely(Screen.ArtistDetail.createRoute(channel.id))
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
                        }

                        // 4. Browse Categories / Lists
                        if (showCategories && page.categories.isNotEmpty()) {
                            item(key = "categories_header") {
                                PodcastSectionTitle("Browse Categories")
                            }
                            item(key = "categories_carousel") {
                                LazyRow(
                                    contentPadding = PaddingValues(horizontal = 16.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    items(page.categories, key = { "cat_${it.browseId}_${it.params}" }) { cat ->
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

                        // 5. Personalized & Popular FEmusic_podcasts Shelves
                        if (showBrowseShelves) {
                            page.browseSections.forEachIndexed { idx, section ->
                                val secShows = section.items.filterIsInstance<PlaylistItem>()
                                val secEpisodes = section.items.filterIsInstance<SongItem>()
                                val secChannels = section.items.filterIsInstance<ArtistItem>()
                                val secTitle = section.title ?: "Podcasts"

                                if (secShows.isNotEmpty()) {
                                    item(key = "sec_shows_h_$idx") {
                                        PodcastSectionTitle(secTitle)
                                    }
                                    item(key = "sec_shows_c_$idx") {
                                        PodcastShowsCarousel(secShows, navController)
                                    }
                                }
                                if (secEpisodes.isNotEmpty()) {
                                    item(key = "sec_eps_h_$idx") {
                                        PodcastSectionTitle(secTitle)
                                    }
                                    items(secEpisodes, key = { "sec_ep_${idx}_${it.id}" }) { episode ->
                                        PodcastEpisodeCard(
                                            episode = episode,
                                            contextEpisodes = secEpisodes,
                                            queueName = secTitle,
                                            playerViewModel = playerViewModel
                                        )
                                    }
                                }
                                if (secChannels.isNotEmpty() && selectedTab == PodcastHubTab.BROWSE) {
                                    item(key = "sec_ch_h_$idx") {
                                        PodcastSectionTitle(secTitle)
                                    }
                                    item(key = "sec_ch_c_$idx") {
                                        LazyRow(
                                            contentPadding = PaddingValues(horizontal = 16.dp),
                                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                                        ) {
                                            items(secChannels, key = { "sec_ch_${idx}_${it.id}" }) { ch ->
                                                Column(
                                                    horizontalAlignment = Alignment.CenterHorizontally,
                                                    modifier = Modifier
                                                        .width(104.dp)
                                                        .clickable {
                                                            navController.navigateSafely(Screen.ArtistDetail.createRoute(ch.id))
                                                        }
                                                ) {
                                                    SmartImage(
                                                        model = ch.thumbnail,
                                                        contentDescription = ch.title,
                                                        contentScale = ContentScale.Crop,
                                                        shape = CircleShape,
                                                        modifier = Modifier.size(96.dp)
                                                    )
                                                    Spacer(modifier = Modifier.height(6.dp))
                                                    Text(
                                                        text = ch.title,
                                                        style = MaterialTheme.typography.bodyMedium,
                                                        fontWeight = FontWeight.SemiBold,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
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
private fun PodcastSectionTitle(title: String) {
    Text(
        text = title,
        fontFamily = GoogleSansRounded,
        fontWeight = FontWeight.Bold,
        style = MaterialTheme.typography.titleLarge,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(horizontal = 20.dp)
    )
}

@Composable
private fun PodcastShowsCarousel(
    shows: List<PlaylistItem>,
    navController: NavController
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        items(shows, key = { "show_${it.id}" }) { show ->
            Column(
                modifier = Modifier
                    .width(152.dp)
                    .clickable {
                        navController.navigateSafely(Screen.PlaylistDetail.createRoute(show.id))
                    }
            ) {
                SmartImage(
                    model = show.thumbnail,
                    contentDescription = show.title,
                    contentScale = ContentScale.Crop,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.size(152.dp)
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = show.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = show.author?.name ?: show.songCountText ?: "Podcast Show",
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
private fun PodcastEpisodeCard(
    episode: SongItem,
    contextEpisodes: List<SongItem>,
    queueName: String,
    playerViewModel: PlayerViewModel
) {
    val songNative = episode.toNativeSong()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clickable {
                playerViewModel.showAndPlaySong(
                    song = songNative,
                    contextSongs = contextEpisodes.map { it.toNativeSong() },
                    queueName = queueName
                )
            }
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(16.dp))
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
                    color = Color.Black.copy(alpha = 0.8f),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(8.dp)
                ) {
                    Text(
                        text = timeText,
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = episode.title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = episode.artists.firstOrNull()?.name ?: "Podcast Episode",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(8.dp))
    }
}
