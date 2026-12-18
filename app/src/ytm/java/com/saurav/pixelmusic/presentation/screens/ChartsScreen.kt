@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class
)

package com.saurav.pixelmusic.presentation.screens

import android.content.res.Configuration
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import androidx.navigation.NavController
import com.saurav.pixelmusic.R
import com.saurav.pixelmusic.data.cache.BrowseScreenCache
import com.saurav.pixelmusic.data.remote.youtube.toNativeSong
import com.saurav.pixelmusic.data.remote.youtube.upgradeThumbnailUrlToHighQuality
import com.saurav.pixelmusic.presentation.components.ExpressiveGroupedCardSpacing
import com.saurav.pixelmusic.presentation.components.ExpressiveHeroCollageHeader
import com.saurav.pixelmusic.presentation.components.MiniPlayerHeight
import com.saurav.pixelmusic.presentation.components.SmartImage
import com.saurav.pixelmusic.presentation.components.expressiveGroupedCardShape
import com.saurav.pixelmusic.presentation.components.subcomps.ExpressiveSelectionOverlayBadge
import com.saurav.pixelmusic.presentation.components.subcomps.SongMultiSelectionOverlay
import com.saurav.pixelmusic.presentation.components.subcomps.rememberCardSelectionAnimState
import com.saurav.pixelmusic.presentation.components.subcomps.selectionBorder
import com.saurav.pixelmusic.presentation.navigation.Screen
import com.saurav.pixelmusic.presentation.navigation.navigateSafely
import com.saurav.pixelmusic.presentation.viewmodel.PlayerViewModel
import com.saurav.pixelmusic.ui.blur.ProgressiveStatusBarHeaderBackdrop
import com.saurav.pixelmusic.ui.modifiers.scrollMotionBlur
import com.saurav.pixelmusic.ui.theme.GoogleSansRounded
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import saurav.shru.pixelmusic.innertube.YouTube
import saurav.shru.pixelmusic.innertube.models.AlbumItem
import saurav.shru.pixelmusic.innertube.models.ArtistItem
import saurav.shru.pixelmusic.innertube.models.PlaylistItem
import saurav.shru.pixelmusic.innertube.models.SongItem

private val CHART_COUNTRIES = listOf(
    "India" to "IN",
    "Global" to null,
    "United States" to "US",
    "United Kingdom" to "GB",
    "Japan" to "JP",
    "South Korea" to "KR",
    "Germany" to "DE",
    "France" to "FR",
    "Brazil" to "BR",
    "Canada" to "CA",
    "Australia" to "AU"
)

@androidx.annotation.OptIn(UnstableApi::class)
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ChartsScreen(
    navController: NavController,
    playerViewModel: PlayerViewModel,
    onBackClick: () -> Unit
) {
    var selectedCountryName by remember { mutableStateOf("India") }
    var selectedCountryCode by remember { mutableStateOf<String?>("IN") }
    var chartsPage by remember {
        mutableStateOf(BrowseScreenCache.peekCharts(selectedCountryCode))
    }
    var isLoading by remember { mutableStateOf(chartsPage == null) }
    var isRefreshing by remember { mutableStateOf(false) }
    var showCountryMenu by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val context = LocalContext.current
    val stablePlayerState by playerViewModel.stablePlayerState.collectAsStateWithLifecycle(initialValue = null)
    val isPlaying = stablePlayerState?.isPlaying == true
    val currentSongId = stablePlayerState?.currentSong?.id
    val isMotionBlurEnabled by playerViewModel.userPreferencesRepository.uiMotionBlurEnabledFlow
        .collectAsStateWithLifecycle(initialValue = false)

    val multiSelectionState = playerViewModel.multiSelectionStateHolder
    val isSelectionMode by multiSelectionState.isSelectionMode.collectAsStateWithLifecycle()
    val selectedSongIds by multiSelectionState.selectedSongIds.collectAsStateWithLifecycle()
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val pullRefreshState = rememberPullToRefreshState()

    fun loadCharts(countryCode: String?, refresh: Boolean = false) {
        scope.launch {
            if (!refresh) {
                val cached = BrowseScreenCache.getCharts(context, countryCode)
                if (cached != null && cached.sections.isNotEmpty()) {
                    chartsPage = cached
                    isLoading = false
                    return@launch
                }
            }
            if (refresh) isRefreshing = true else isLoading = true
            error = null
            val result = withContext(Dispatchers.IO) {
                YouTube.getChartsPage(countryCode).getOrNull()
            }
            if (result != null && result.sections.isNotEmpty()) {
                chartsPage = result
                BrowseScreenCache.putCharts(context, countryCode, result)
            } else if (result != null && result.sections.isEmpty()) {
                chartsPage = result
                error = "No charts available for this region"
            } else {
                error = "Failed to load charts"
            }
            isLoading = false
            isRefreshing = false
        }
    }

    LaunchedEffect(selectedCountryCode) {
        loadCharts(selectedCountryCode, refresh = false)
    }

    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    val surfaceColor = MaterialTheme.colorScheme.surface
    val primaryColor = MaterialTheme.colorScheme.primary
    val backgroundBrush = remember(surfaceColor, primaryColor) {
        Brush.verticalGradient(
            colors = listOf(
                primaryColor.copy(alpha = 0.20f),
                surfaceColor.copy(alpha = 0.58f),
                surfaceColor
            ),
            endY = 1000f
        )
    }

    val heroArtwork = remember(chartsPage) {
        chartsPage?.sections
            ?.asSequence()
            ?.flatMap { it.items.asSequence() }
            ?.mapNotNull { item ->
                val raw = when (item) {
                    is SongItem -> item.thumbnail
                    is AlbumItem -> item.thumbnail
                    is PlaylistItem -> item.thumbnail
                    is ArtistItem -> item.thumbnail
                }
                raw?.takeIf { it.isNotBlank() }?.let { upgradeThumbnailUrlToHighQuality(it) ?: it }
            }
            ?.firstOrNull()
    }
    val subtitleText = "$selectedCountryName • Top Music"

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(backgroundBrush)
    ) {
        PullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = { loadCharts(selectedCountryCode, refresh = true) },
            state = pullRefreshState,
            modifier = Modifier.fillMaxSize(),
            indicator = {
                PullToRefreshDefaults.LoadingIndicator(
                    state = pullRefreshState,
                    isRefreshing = isRefreshing,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = statusBarTop + 12.dp)
                )
            }
        ) {
            when {
                isLoading && chartsPage == null -> {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        ContainedLoadingIndicator()
                    }
                }

                error != null && chartsPage == null -> {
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
                        Button(onClick = { loadCharts(selectedCountryCode, refresh = false) }) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Retry")
                        }
                    }
                }

                else -> {
                    Row(modifier = Modifier.fillMaxSize()) {
                        if (isLandscape) {
                            ExpressiveHeroCollageHeader(
                                title = "Charts",
                                subtitle = subtitleText,
                                songs = emptyList(),
                                artworkUriOverride = heroArtwork,
                                isLandscapeFullHeight = true,
                                bottomContentPadding = MiniPlayerHeight + navBarBottom + 20.dp,
                                modifier = Modifier
                                    .weight(0.45f)
                                    .fillMaxHeight(),
                                trailingAction = {
                                    IconButton(
                                        onClick = { loadCharts(selectedCountryCode, refresh = true) },
                                        modifier = Modifier.size(34.dp),
                                        enabled = !isRefreshing
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Refresh,
                                            contentDescription = "Refresh",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            )
                        }

                        LazyColumn(
                            state = listState,
                            modifier = Modifier
                                .weight(if (isLandscape) 0.55f else 1f)
                                .fillMaxHeight()
                                .scrollMotionBlur(listState, enabled = isMotionBlurEnabled),
                            contentPadding = PaddingValues(
                                top = if (isLandscape) statusBarTop + 12.dp else 0.dp,
                                bottom = navBarBottom + MiniPlayerHeight + 28.dp
                            ),
                            verticalArrangement = Arrangement.spacedBy(18.dp)
                        ) {
                            if (!isLandscape) {
                                item(key = "charts_hero_header") {
                                    val parallaxOffset by remember {
                                        derivedStateOf {
                                            if (listState.firstVisibleItemIndex == 0) {
                                                listState.firstVisibleItemScrollOffset * 0.45f
                                            } else {
                                                0f
                                            }
                                        }
                                    }
                                    val collageAlpha by remember {
                                        derivedStateOf {
                                            (1f - (listState.firstVisibleItemScrollOffset / 520f)).coerceIn(0f, 1f)
                                        }
                                    }
                                    ExpressiveHeroCollageHeader(
                                        title = "Charts",
                                        subtitle = subtitleText,
                                        songs = emptyList(),
                                        artworkUriOverride = heroArtwork,
                                        headerHeight = 380.dp,
                                        parallaxOffset = parallaxOffset,
                                        collageAlpha = collageAlpha,
                                        trailingAction = {
                                            IconButton(
                                                onClick = { loadCharts(selectedCountryCode, refresh = true) },
                                                modifier = Modifier.size(34.dp),
                                                enabled = !isRefreshing
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Refresh,
                                                    contentDescription = "Refresh",
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(20.dp)
                                                )
                                            }
                                        }
                                    )
                                }
                            }

                            // Country Selector Pill
                            item(key = "country_selector") {
                                val countryPillInteractionSource = remember { MutableInteractionSource() }
                                CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) {
                                    Box(modifier = Modifier.padding(horizontal = 20.dp)) {
                                        Surface(
                                            onClick = { showCountryMenu = true },
                                            interactionSource = countryPillInteractionSource,
                                            shape = CircleShape,
                                            color = MaterialTheme.colorScheme.secondaryContainer,
                                            tonalElevation = 0.dp,
                                            shadowElevation = 0.dp,
                                            modifier = Modifier.clip(CircleShape)
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Text(
                                                    text = selectedCountryName,
                                                    fontFamily = GoogleSansRounded,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = FontWeight.Bold,
                                                    color = MaterialTheme.colorScheme.onSecondaryContainer
                                                )
                                                Icon(
                                                    imageVector = Icons.Rounded.ArrowDropDown,
                                                    contentDescription = "Select country",
                                                    tint = MaterialTheme.colorScheme.onSecondaryContainer
                                                )
                                            }
                                        }

                                        DropdownMenu(
                                            expanded = showCountryMenu,
                                            onDismissRequest = { showCountryMenu = false },
                                            offset = DpOffset(0.dp, 6.dp),
                                            shape = RoundedCornerShape(18.dp),
                                            containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                            tonalElevation = 3.dp,
                                            shadowElevation = 3.dp
                                        ) {
                                            CHART_COUNTRIES.forEach { (name, code) ->
                                                val isSelected = selectedCountryCode == code
                                                DropdownMenuItem(
                                                    text = {
                                                        Text(
                                                            text = name,
                                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                                            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                                        )
                                                    },
                                                    trailingIcon = if (isSelected) {
                                                        {
                                                            Icon(
                                                                imageVector = Icons.Rounded.Check,
                                                                contentDescription = null,
                                                                tint = MaterialTheme.colorScheme.primary,
                                                                modifier = Modifier.size(18.dp)
                                                            )
                                                        }
                                                    } else null,
                                                    onClick = {
                                                        selectedCountryName = name
                                                        selectedCountryCode = code
                                                        showCountryMenu = false
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            // Chart sections
                            chartsPage?.sections?.forEachIndexed { index, section ->
                                item(key = "chart_section_${index}_header") {
                                    Text(
                                        text = section.title,
                                        fontFamily = GoogleSansRounded,
                                        fontWeight = FontWeight.Bold,
                                        style = MaterialTheme.typography.titleLarge,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.padding(horizontal = 20.dp)
                                    )
                                }

                                val allSongs = section.items.filterIsInstance<SongItem>()
                                if (allSongs.isNotEmpty() && allSongs.size == section.items.size) {
                                    val songListNative = allSongs.map { it.toNativeSong() }
                                    val columns = songListNative.chunked(4)
                                    item(key = "chart_song_deck_$index") {
                                        LazyRow(
                                            contentPadding = PaddingValues(horizontal = 16.dp),
                                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                                        ) {
                                            items(columns.size, key = { "chart_col_${index}_$it" }) { colIdx ->
                                                val colSongs = columns[colIdx]
                                                Column(
                                                    modifier = Modifier.width(300.dp),
                                                    verticalArrangement = Arrangement.spacedBy(ExpressiveGroupedCardSpacing)
                                                ) {
                                                    colSongs.forEachIndexed { rowIdx, nativeSong ->
                                                        val rank = colIdx * 4 + rowIdx + 1
                                                        Surface(
                                                            onClick = {
                                                                playerViewModel.showAndPlaySong(
                                                                    song = nativeSong,
                                                                    contextSongs = songListNative,
                                                                    queueName = section.title
                                                                )
                                                            },
                                                            shape = expressiveGroupedCardShape(rowIdx, colSongs.size),
                                                            color = MaterialTheme.colorScheme.surfaceContainerLow
                                                        ) {
                                                            Row(
                                                                modifier = Modifier
                                                                    .fillMaxWidth()
                                                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                                                verticalAlignment = Alignment.CenterVertically
                                                            ) {
                                                                Text(
                                                                    text = rank.toString(),
                                                                    fontFamily = GoogleSansRounded,
                                                                    style = MaterialTheme.typography.titleMedium,
                                                                    fontWeight = FontWeight.Bold,
                                                                    color = MaterialTheme.colorScheme.primary,
                                                                    modifier = Modifier.width(28.dp)
                                                                )
                                                                SmartImage(
                                                                    crossfadeDurationMillis = 0,
                                                                    model = nativeSong.albumArtUriString,
                                                                    contentDescription = nativeSong.title,
                                                                    contentScale = ContentScale.Crop,
                                                                    shape = RoundedCornerShape(10.dp),
                                                                    modifier = Modifier.size(48.dp)
                                                                )
                                                                Spacer(modifier = Modifier.width(12.dp))
                                                                Column(modifier = Modifier.weight(1f)) {
                                                                    Text(
                                                                        text = nativeSong.title,
                                                                        fontFamily = GoogleSansRounded,
                                                                        style = MaterialTheme.typography.bodyMedium,
                                                                        fontWeight = FontWeight.SemiBold,
                                                                        color = MaterialTheme.colorScheme.onSurface,
                                                                        maxLines = 1,
                                                                        overflow = TextOverflow.Ellipsis
                                                                    )
                                                                    Text(
                                                                        text = nativeSong.artist,
                                                                        fontFamily = GoogleSansRounded,
                                                                        style = MaterialTheme.typography.bodySmall,
                                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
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
                                } else {
                                    item(key = "chart_section_${index}_items") {
                                        LazyRow(
                                            contentPadding = PaddingValues(horizontal = 16.dp),
                                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                                        ) {
                                            items(section.items, key = { "chart_item_${it.id}_$index" }) { item ->
                                                when (item) {
                                                    is SongItem -> {
                                                        val nativeSong = item.toNativeSong()
                                                        val isPlayingThis = currentSongId == nativeSong.id && isPlaying
                                                        val isSelected = selectedSongIds.contains(nativeSong.id)
                                                        ChartCardItem(
                                                            title = item.title,
                                                            subtitle = item.artists.firstOrNull()?.name ?: "Song",
                                                            thumbnail = upgradeThumbnailUrlToHighQuality(item.thumbnail) ?: item.thumbnail,
                                                            isPlayingThis = isPlayingThis,
                                                            isSelected = isSelected,
                                                            selectionIndex = if (isSelected) multiSelectionState.getSelectionIndex(nativeSong.id) else null,
                                                            onClick = {
                                                                if (isSelectionMode) {
                                                                    multiSelectionState.toggleSelection(nativeSong)
                                                                } else {
                                                                    playerViewModel.showAndPlaySong(
                                                                        song = nativeSong,
                                                                        contextSongs = section.items.filterIsInstance<SongItem>().map { it.toNativeSong() },
                                                                        queueName = section.title
                                                                    )
                                                                }
                                                            },
                                                            onLongClick = {
                                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                                multiSelectionState.toggleSelection(nativeSong)
                                                            },
                                                            onPlayPauseClick = {
                                                                if (isSelectionMode) {
                                                                    multiSelectionState.toggleSelection(nativeSong)
                                                                } else if (isPlayingThis) {
                                                                    playerViewModel.playPause()
                                                                } else {
                                                                    playerViewModel.showAndPlaySong(
                                                                        song = nativeSong,
                                                                        contextSongs = section.items.filterIsInstance<SongItem>().map { it.toNativeSong() },
                                                                        queueName = section.title
                                                                    )
                                                                }
                                                            }
                                                        )
                                                    }

                                                    is PlaylistItem -> {
                                                        ChartCardItem(
                                                            title = item.title,
                                                            subtitle = item.author?.name ?: "Chart • YouTube Music",
                                                            thumbnail = upgradeThumbnailUrlToHighQuality(item.thumbnail) ?: item.thumbnail.orEmpty(),
                                                            onClick = {
                                                                navController.navigateSafely(Screen.PlaylistDetail.createRoute(item.id))
                                                            }
                                                        )
                                                    }

                                                    is AlbumItem -> {
                                                        ChartCardItem(
                                                            title = item.title,
                                                            subtitle = "Album • ${item.artists?.firstOrNull()?.name ?: ""}",
                                                            thumbnail = upgradeThumbnailUrlToHighQuality(item.thumbnail) ?: item.thumbnail,
                                                            onClick = {
                                                                navController.navigateSafely(Screen.AlbumDetail.createRoute(item.browseId))
                                                            }
                                                        )
                                                    }

                                                    is ArtistItem -> {
                                                        ArtistCardItem(
                                                            artist = item,
                                                            onClick = {
                                                                navController.navigateSafely(Screen.ArtistDetail.createRoute(item.id))
                                                            }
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

        SongMultiSelectionOverlay(
            playerViewModel = playerViewModel,
            allSelectableSongs = {
                chartsPage?.sections
                    ?.flatMap { it.items.filterIsInstance<SongItem>() }
                    ?.map { it.toNativeSong() }
                    ?.distinctBy { it.id }
                    .orEmpty()
            },
            bottomPadding = navBarBottom + (if (currentSongId != null) MiniPlayerHeight else 0.dp)
        )

        ProgressiveStatusBarHeaderBackdrop(
            extraHeight = 64.dp,
            alpha = com.saurav.pixelmusic.presentation.components.rememberHeroTopScrimAlpha(listState, heroHeight = 380.dp),
            scrimColor = MaterialTheme.colorScheme.surface,
            modifier = Modifier.align(Alignment.TopCenter)
        )

        FilledTonalIconButton(
            onClick = onBackClick,
            colors = IconButtonDefaults.filledTonalIconButtonColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.82f),
                contentColor = MaterialTheme.colorScheme.onSurface
            ),
            modifier = Modifier
                .align(Alignment.TopStart)
                .statusBarsPadding()
                .padding(start = 14.dp, top = 8.dp)
                .size(42.dp)
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = "Back"
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChartCardItem(
    title: String,
    subtitle: String,
    thumbnail: String,
    isPlayingThis: Boolean = false,
    isSelected: Boolean = false,
    selectionIndex: Int? = null,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    onPlayPauseClick: () -> Unit = onClick
) {
    val colorScheme = MaterialTheme.colorScheme
    val selectionAnim = rememberCardSelectionAnimState(isSelected = isSelected, targetScale = 0.96f)
    val artShape = remember { RoundedCornerShape(16.dp) }

    Column(
        modifier = Modifier
            .width(156.dp)
            .scale(selectionAnim.scale)
            .clip(artShape)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
    ) {
        Card(
            shape = artShape,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            modifier = Modifier
                .size(156.dp)
                .selectionBorder(selectionAnim, artShape)
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                SmartImage(
                    crossfadeDurationMillis = 0,
                    model = thumbnail,
                    contentDescription = title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                ExpressiveSelectionOverlayBadge(
                    isSelected = isSelected,
                    selectionIndex = selectionIndex,
                    shape = artShape,
                    iconSize = 30.dp,
                    modifier = Modifier.fillMaxSize()
                )
                Surface(
                    onClick = onPlayPauseClick,
                    shape = CircleShape,
                    color = colorScheme.primary,
                    tonalElevation = 0.dp,
                    shadowElevation = 2.dp,
                    modifier = Modifier
                        .padding(8.dp)
                        .size(36.dp)
                        .align(Alignment.BottomEnd)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            painter = painterResource(
                                if (isPlayingThis) R.drawable.rounded_pause_filled_24
                                else R.drawable.rounded_play_arrow_filled_24
                            ),
                            contentDescription = if (isPlayingThis) "Pause" else "Play",
                            tint = colorScheme.onPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = title,
            fontFamily = GoogleSansRounded,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
