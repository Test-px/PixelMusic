@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class
)

package com.saurav.pixelmusic.presentation.screens

import android.content.res.Configuration
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import androidx.navigation.NavController
import com.saurav.pixelmusic.data.cache.BrowseScreenCache
import com.saurav.pixelmusic.data.remote.youtube.toNativeSong
import com.saurav.pixelmusic.presentation.components.ExpressiveHeroCollageHeader
import com.saurav.pixelmusic.presentation.components.MiniPlayerHeight
import com.saurav.pixelmusic.presentation.components.SmartImage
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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import saurav.shru.pixelmusic.innertube.YouTube
import saurav.shru.pixelmusic.innertube.models.AlbumItem
import saurav.shru.pixelmusic.innertube.models.PlaylistItem
import saurav.shru.pixelmusic.innertube.models.SongItem
import saurav.shru.pixelmusic.innertube.models.YTItem

data class MoodSectionData(
    val title: String,
    val items: List<YTItem>
)

@androidx.annotation.OptIn(UnstableApi::class)
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class, ExperimentalFoundationApi::class)
@Composable
fun MoodDetailScreen(
    title: String,
    browseId: String = "FEmusic_moods_and_genre_category",
    params: String? = null,
    navController: NavController,
    playerViewModel: PlayerViewModel,
    onBackClick: () -> Unit
) {
    val cacheKey = remember(title, browseId, params) {
        "${title}_${browseId}_${params.orEmpty()}"
    }
    var sections by remember(cacheKey) {
        mutableStateOf(BrowseScreenCache.peekMoodDetail(cacheKey).orEmpty())
    }
    var isLoading by remember(cacheKey) { mutableStateOf(sections.isEmpty()) }
    var isRefreshing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val pullRefreshState = rememberPullToRefreshState()
    val isMotionBlurEnabled by playerViewModel.userPreferencesRepository.uiMotionBlurEnabledFlow
        .collectAsStateWithLifecycle(initialValue = false)

    fun loadMoodData(refresh: Boolean = false) {
        scope.launch {
            if (!refresh) {
                val cached = BrowseScreenCache.getMoodDetail(context, cacheKey)
                if (!cached.isNullOrEmpty()) {
                    sections = cached
                    isLoading = false
                    return@launch
                }
            }
            if (refresh) isRefreshing = true else isLoading = true
            error = null
            try {
                val data = withContext(Dispatchers.IO) {
                    val browseResult = if (browseId.isNotBlank()) {
                        YouTube.browse(browseId = browseId, params = params).getOrNull()
                    } else null

                    if (browseResult != null && browseResult.items.isNotEmpty()) {
                        browseResult.items.map { shelf ->
                            MoodSectionData(
                                title = shelf.title ?: title,
                                items = shelf.items
                            )
                        }
                    } else {
                        val searchPlaylists = YouTube.search(
                            "$title playlist",
                            YouTube.SearchFilter.FILTER_FEATURED_PLAYLIST
                        ).getOrNull()?.items?.filterIsInstance<PlaylistItem>() ?: emptyList()

                        if (searchPlaylists.isNotEmpty()) {
                            listOf(MoodSectionData("$title Playlists", searchPlaylists))
                        } else emptyList()
                    }
                }
                sections = data
                if (data.isNotEmpty()) {
                    BrowseScreenCache.putMoodDetail(context, cacheKey, data)
                } else {
                    error = "No content available for $title"
                }
            } catch (e: Exception) {
                error = e.localizedMessage ?: "Failed to load $title"
            }
            isLoading = false
            isRefreshing = false
        }
    }

    LaunchedEffect(title, browseId, params) {
        loadMoodData(refresh = false)
    }

    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    val currentSongId by remember(playerViewModel.stablePlayerState) {
        playerViewModel.stablePlayerState.map { it.currentSong?.id }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = null)
    val multiSelectionState = playerViewModel.multiSelectionStateHolder
    val isSelectionMode by multiSelectionState.isSelectionMode.collectAsStateWithLifecycle()
    val selectedSongIds by multiSelectionState.selectedSongIds.collectAsStateWithLifecycle()
    val haptic = LocalHapticFeedback.current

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

    val heroArtwork = remember(sections) {
        sections
            .asSequence()
            .flatMap { it.items.asSequence() }
            .mapNotNull { item ->
                when (item) {
                    is PlaylistItem -> item.thumbnail
                    is AlbumItem -> item.thumbnail
                    is SongItem -> item.thumbnail
                    else -> null
                }?.takeIf { it.isNotBlank() }
            }
            .firstOrNull()
    }
    val subtitleText = if (sections.isNotEmpty()) {
        "${sections.size} curated collections"
    } else {
        "Moods & genres"
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(backgroundBrush)
    ) {
        PullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = { loadMoodData(refresh = true) },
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
                isLoading && sections.isEmpty() -> {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        ContainedLoadingIndicator()
                    }
                }

                error != null && sections.isEmpty() -> {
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
                        Button(onClick = { loadMoodData(refresh = false) }) {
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
                                title = title,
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
                                        onClick = { loadMoodData(refresh = true) },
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
                            verticalArrangement = Arrangement.spacedBy(20.dp)
                        ) {
                            if (!isLandscape) {
                                item(key = "mood_hero_header") {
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
                                        title = title,
                                        subtitle = subtitleText,
                                        songs = emptyList(),
                                        artworkUriOverride = heroArtwork,
                                        headerHeight = 310.dp,
                                        parallaxOffset = parallaxOffset,
                                        collageAlpha = collageAlpha,
                                        trailingAction = {
                                            IconButton(
                                                onClick = { loadMoodData(refresh = true) },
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

                            sections.forEachIndexed { index, section ->
                                item(key = "mood_section_${index}_header") {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 20.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = section.title,
                                            fontFamily = GoogleSansRounded,
                                            fontWeight = FontWeight.Bold,
                                            style = MaterialTheme.typography.titleLarge,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }

                                item(key = "mood_section_${index}_carousel") {
                                    LazyRow(
                                        contentPadding = PaddingValues(horizontal = 16.dp),
                                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                                    ) {
                                        items(section.items, key = { "mood_item_${it.id}_$index" }) { item ->
                                            when (item) {
                                                is PlaylistItem -> {
                                                    Column(
                                                        modifier = Modifier
                                                            .width(148.dp)
                                                            .clickable {
                                                                navController.navigateSafely(Screen.PlaylistDetail.createRoute(item.id))
                                                            }
                                                    ) {
                                                        SmartImage(
                                                            model = item.thumbnail,
                                                            contentDescription = item.title,
                                                            contentScale = ContentScale.Crop,
                                                            shape = RoundedCornerShape(16.dp),
                                                            modifier = Modifier.size(148.dp)
                                                        )
                                                        Spacer(modifier = Modifier.height(6.dp))
                                                        Text(
                                                            text = item.title,
                                                            fontFamily = GoogleSansRounded,
                                                            style = MaterialTheme.typography.bodyMedium,
                                                            fontWeight = FontWeight.Bold,
                                                            color = MaterialTheme.colorScheme.onSurface,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                        Text(
                                                            text = item.author?.name ?: "Playlist • YouTube Music",
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                    }
                                                }

                                                is AlbumItem -> {
                                                    Column(
                                                        modifier = Modifier
                                                            .width(148.dp)
                                                            .clickable {
                                                                navController.navigateSafely(Screen.AlbumDetail.createRoute(item.browseId))
                                                            }
                                                    ) {
                                                        SmartImage(
                                                            model = item.thumbnail,
                                                            contentDescription = item.title,
                                                            contentScale = ContentScale.Crop,
                                                            shape = RoundedCornerShape(16.dp),
                                                            modifier = Modifier.size(148.dp)
                                                        )
                                                        Spacer(modifier = Modifier.height(6.dp))
                                                        Text(
                                                            text = item.title,
                                                            fontFamily = GoogleSansRounded,
                                                            style = MaterialTheme.typography.bodyMedium,
                                                            fontWeight = FontWeight.Bold,
                                                            color = MaterialTheme.colorScheme.onSurface,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                        Text(
                                                            text = "Album • ${item.artists?.firstOrNull()?.name ?: ""}",
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                    }
                                                }

                                                is SongItem -> {
                                                    val songNative = item.toNativeSong()
                                                    val isSelected = selectedSongIds.contains(songNative.id)
                                                    val selectionAnim = rememberCardSelectionAnimState(isSelected = isSelected, targetScale = 0.96f)
                                                    val artShape = remember { RoundedCornerShape(16.dp) }
                                                    Column(
                                                        modifier = Modifier
                                                            .width(148.dp)
                                                            .scale(selectionAnim.scale)
                                                            .clip(artShape)
                                                            .combinedClickable(
                                                                onClick = {
                                                                    if (isSelectionMode) {
                                                                        multiSelectionState.toggleSelection(songNative)
                                                                    } else {
                                                                        playerViewModel.showAndPlaySong(
                                                                            song = songNative,
                                                                            contextSongs = section.items.filterIsInstance<SongItem>().map { it.toNativeSong() },
                                                                            queueName = section.title
                                                                        )
                                                                    }
                                                                },
                                                                onLongClick = {
                                                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                                    multiSelectionState.toggleSelection(songNative)
                                                                }
                                                            )
                                                    ) {
                                                        Box(
                                                            modifier = Modifier
                                                                .size(148.dp)
                                                                .selectionBorder(selectionAnim, artShape)
                                                                .clip(artShape)
                                                        ) {
                                                            SmartImage(
                                                                model = item.thumbnail,
                                                                contentDescription = item.title,
                                                                contentScale = ContentScale.Crop,
                                                                shape = artShape,
                                                                modifier = Modifier.fillMaxSize()
                                                            )
                                                            ExpressiveSelectionOverlayBadge(
                                                                isSelected = isSelected,
                                                                selectionIndex = if (isSelected) multiSelectionState.getSelectionIndex(songNative.id) else null,
                                                                shape = artShape,
                                                                iconSize = 28.dp,
                                                                modifier = Modifier.fillMaxSize()
                                                            )
                                                        }
                                                        Spacer(modifier = Modifier.height(6.dp))
                                                        Text(
                                                            text = item.title,
                                                            fontFamily = GoogleSansRounded,
                                                            style = MaterialTheme.typography.bodyMedium,
                                                            fontWeight = FontWeight.Bold,
                                                            color = MaterialTheme.colorScheme.onSurface,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                        Text(
                                                            text = item.artists.firstOrNull()?.name ?: "Song",
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                    }
                                                }

                                                else -> {}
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
                sections
                    .flatMap { it.items.filterIsInstance<SongItem>() }
                    .map { it.toNativeSong() }
                    .distinctBy { it.id }
            },
            bottomPadding = navBarBottom + (if (currentSongId != null) MiniPlayerHeight else 0.dp)
        )

        ProgressiveStatusBarHeaderBackdrop(
            extraHeight = 64.dp,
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
