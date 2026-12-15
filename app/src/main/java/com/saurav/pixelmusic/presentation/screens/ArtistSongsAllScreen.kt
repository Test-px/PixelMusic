@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.saurav.pixelmusic.presentation.screens

import android.content.res.Configuration
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import androidx.navigation.NavController
import com.saurav.pixelmusic.R
import com.saurav.pixelmusic.data.model.Song
import com.saurav.pixelmusic.presentation.components.ExpressiveGroupedCardSpacing
import com.saurav.pixelmusic.presentation.components.ExpressiveHeroCollageHeader
import com.saurav.pixelmusic.presentation.components.MiniPlayerHeight
import com.saurav.pixelmusic.presentation.components.PlaylistBottomSheet
import com.saurav.pixelmusic.presentation.components.SongInfoBottomSheet
import com.saurav.pixelmusic.presentation.components.expressiveGroupedCardShape
import com.saurav.pixelmusic.presentation.components.expressiveListItemScrollAnimation
import com.saurav.pixelmusic.presentation.components.expressiveTapColorWave
import com.saurav.pixelmusic.presentation.components.resolveNavBarOccupiedHeight
import com.saurav.pixelmusic.presentation.components.subcomps.EnhancedSongListItem
import com.saurav.pixelmusic.presentation.components.subcomps.SongMultiSelectionOverlay
import com.saurav.pixelmusic.presentation.navigation.Screen
import com.saurav.pixelmusic.presentation.navigation.navigateSafelyReplacing
import com.saurav.pixelmusic.presentation.viewmodel.ArtistDetailViewModel
import com.saurav.pixelmusic.presentation.viewmodel.PlayerViewModel
import com.saurav.pixelmusic.presentation.viewmodel.PlaylistViewModel
import com.saurav.pixelmusic.ui.blur.ProgressiveStatusBarHeaderBackdrop
import com.saurav.pixelmusic.ui.modifiers.scrollMotionBlur
import com.saurav.pixelmusic.ui.theme.GoogleSansRounded
import com.saurav.pixelmusic.ui.theme.LocalPixelMusicDarkTheme
import com.saurav.pixelmusic.utils.formatSongCount
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

@androidx.annotation.OptIn(UnstableApi::class)
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ArtistSongsAllScreen(
    artistId: String,
    navController: NavController,
    playerViewModel: PlayerViewModel,
    viewModel: ArtistDetailViewModel = hiltViewModel(),
    playlistViewModel: PlaylistViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val allSongsCurrentSongId by remember(playerViewModel.stablePlayerState) {
        playerViewModel.stablePlayerState.map { it.currentSong?.id }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = null)
    val allSongsIsPlaying by remember(playerViewModel.stablePlayerState) {
        playerViewModel.stablePlayerState.map { it.isPlaying }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = false)
    val favoriteIds by playerViewModel.favoriteSongIds.collectAsStateWithLifecycle()
    val navBarCompactMode by playerViewModel.navBarCompactMode.collectAsStateWithLifecycle()
    val isMotionBlurEnabled by viewModel.userPreferencesRepository.uiMotionBlurEnabledFlow
        .collectAsStateWithLifecycle(initialValue = false)

    var showSongInfoBottomSheet by remember { mutableStateOf(false) }
    val selectedSongForInfo by playerViewModel.selectedSongForInfo.collectAsStateWithLifecycle()
    var showPlaylistBottomSheet by remember { mutableStateOf(false) }
    var playlistSheetSongs by remember { mutableStateOf<List<Song>>(emptyList()) }
    val multiSelectionState = playerViewModel.multiSelectionStateHolder
    val isSelectionMode by multiSelectionState.isSelectionMode.collectAsStateWithLifecycle()
    val selectedSongIds by multiSelectionState.selectedSongIds.collectAsStateWithLifecycle()
    val haptic = LocalHapticFeedback.current

    val systemNavBarInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val statusBarTopPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bottomBarHeightDp = resolveNavBarOccupiedHeight(systemNavBarInset, navBarCompactMode)

    val isDarkTheme = LocalPixelMusicDarkTheme.current
    val baseColorScheme = MaterialTheme.colorScheme
    val artistColorSchemePair by viewModel.artistColorScheme.collectAsStateWithLifecycle()
    val artistColorScheme = remember(artistColorSchemePair, isDarkTheme, baseColorScheme) {
        artistColorSchemePair?.let { pair -> if (isDarkTheme) pair.dark else pair.light }
            ?: baseColorScheme
    }

    LaunchedEffect(artistId, uiState.artist?.id, uiState.isLoading) {
        if (!uiState.isLoading && uiState.artist != null) {
            viewModel.loadAllPopularSongs()
        }
    }

    val listState = rememberLazyListState()
    val shouldLoadMore = remember {
        derivedStateOf {
            val layoutInfo = listState.layoutInfo
            val totalItems = layoutInfo.totalItemsCount
            val lastVisibleItemIndex = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            totalItems > 0 && lastVisibleItemIndex >= totalItems - 4
        }
    }

    LaunchedEffect(shouldLoadMore.value) {
        if (shouldLoadMore.value) {
            viewModel.loadMorePopularSongs()
        }
    }

    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val subtitle = remember(uiState.artist?.name, uiState.popularSongsAll.size) {
        buildList {
            uiState.artist?.name?.takeIf { it.isNotBlank() }?.let { add(it) }
            if (uiState.popularSongsAll.isNotEmpty()) add(formatSongCount(uiState.popularSongsAll.size))
        }.joinToString(" • ")
    }

    MaterialTheme(
        colorScheme = artistColorScheme,
        typography = MaterialTheme.typography,
        shapes = MaterialTheme.shapes
    ) {
        val surfaceColor = MaterialTheme.colorScheme.surface
        val primaryColor = MaterialTheme.colorScheme.primary
        val backgroundBrush = remember(surfaceColor, primaryColor) {
            Brush.verticalGradient(
                colors = listOf(
                    primaryColor.copy(alpha = 0.22f),
                    surfaceColor.copy(alpha = 0.55f),
                    surfaceColor
                ),
                endY = 1000f
            )
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(backgroundBrush)
        ) {
            when {
                uiState.isPopularSongsAllLoading && uiState.popularSongsAll.isEmpty() -> {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        ContainedLoadingIndicator()
                    }
                }

                uiState.popularSongsAll.isEmpty() -> {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.rounded_music_note_24),
                                contentDescription = null,
                                modifier = Modifier.size(48.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                            )
                            Text(
                                text = "No songs found",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                else -> {
                    Row(modifier = Modifier.fillMaxSize()) {
                        if (isLandscape) {
                            ExpressiveHeroCollageHeader(
                                title = "Popular Songs",
                                subtitle = subtitle,
                                songs = uiState.popularSongsAll,
                                artworkUriOverride = uiState.effectiveImageUrl,
                                isLandscapeFullHeight = true,
                                bottomContentPadding = MiniPlayerHeight + systemNavBarInset + 20.dp,
                                modifier = Modifier
                                    .weight(0.45f)
                                    .fillMaxHeight()
                            )
                        }

                        LazyColumn(
                            state = listState,
                            modifier = Modifier
                                .weight(if (isLandscape) 0.55f else 1f)
                                .fillMaxHeight()
                                .scrollMotionBlur(listState, enabled = isMotionBlurEnabled),
                            contentPadding = PaddingValues(
                                top = if (isLandscape) statusBarTopPadding + 12.dp else 0.dp,
                                bottom = MiniPlayerHeight + systemNavBarInset + 24.dp
                            ),
                            verticalArrangement = Arrangement.spacedBy(ExpressiveGroupedCardSpacing)
                        ) {
                            if (!isLandscape) {
                                item(key = "artist_songs_hero") {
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
                                        title = "Popular Songs",
                                        subtitle = subtitle,
                                        songs = uiState.popularSongsAll,
                                        artworkUriOverride = uiState.effectiveImageUrl,
                                        headerHeight = 300.dp,
                                        parallaxOffset = parallaxOffset,
                                        collageAlpha = collageAlpha
                                    )
                                }
                            }

                            item(key = "songs_action_pills") {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Button(
                                        onClick = {
                                            val songs = uiState.popularSongsAll
                                            val first = songs.firstOrNull() ?: return@Button
                                            playerViewModel.playSongs(songs, first, uiState.artist?.name ?: "Popular Songs")
                                        },
                                        shape = CircleShape,
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = MaterialTheme.colorScheme.primary,
                                            contentColor = MaterialTheme.colorScheme.onPrimary
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(50.dp)
                                            .expressiveTapColorWave(
                                                waveColor = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.28f),
                                                shape = CircleShape
                                            )
                                    ) {
                                        Icon(
                                            painter = painterResource(R.drawable.rounded_play_arrow_filled_24),
                                            contentDescription = null,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = stringResource(R.string.presentation_batch_b_play_it),
                                            fontFamily = GoogleSansRounded,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                    FilledTonalButton(
                                        onClick = {
                                            val songs = uiState.popularSongsAll
                                            if (songs.isNotEmpty()) {
                                                playerViewModel.playSongsShuffled(songs, uiState.artist?.name ?: "Popular Songs")
                                            }
                                        },
                                        shape = CircleShape,
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(50.dp)
                                            .expressiveTapColorWave(
                                                waveColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.22f),
                                                shape = CircleShape
                                            )
                                    ) {
                                        Icon(
                                            painter = painterResource(R.drawable.rounded_shuffle_24),
                                            contentDescription = null,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = stringResource(R.string.shortcut_shuffle_short),
                                            fontFamily = GoogleSansRounded,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }

                            itemsIndexed(
                                items = uiState.popularSongsAll,
                                key = { idx, song -> "${song.id}_$idx" }
                            ) { index, song ->
                                val isSongSelected = selectedSongIds.contains(song.id)
                                EnhancedSongListItem(
                                    modifier = Modifier
                                        .padding(horizontal = 16.dp)
                                        .animateItem()
                                        .expressiveListItemScrollAnimation(listState),
                                    song = song,
                                    isPlaying = allSongsIsPlaying,
                                    isCurrentSong = allSongsCurrentSongId == song.id,
                                    customShape = expressiveGroupedCardShape(index, uiState.popularSongsAll.size),
                                    isSelected = isSongSelected,
                                    selectionIndex = if (isSongSelected) multiSelectionState.getSelectionIndex(song.id) else null,
                                    isSelectionMode = isSelectionMode,
                                    onLongPress = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        multiSelectionState.toggleSelection(song)
                                    },
                                    onMoreOptionsClick = {
                                        playerViewModel.selectSongForInfo(song)
                                        showSongInfoBottomSheet = true
                                    },
                                    onClick = {
                                        playerViewModel.showAndPlaySong(song, uiState.popularSongsAll)
                                    }
                                )
                            }

                            if (uiState.isPopularSongsAllLoading) {
                                item(key = "loading_indicator") {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(16.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        ContainedLoadingIndicator()
                                    }
                                }
                            }
                        }
                    }
                }
            }

            SongMultiSelectionOverlay(
                playerViewModel = playerViewModel,
                playlistViewModel = playlistViewModel,
                allSelectableSongs = { uiState.popularSongsAll },
                bottomPadding = systemNavBarInset + (if (allSongsCurrentSongId != null) MiniPlayerHeight else 0.dp)
            )

            ProgressiveStatusBarHeaderBackdrop(
                extraHeight = 64.dp,
                alpha = com.saurav.pixelmusic.presentation.components.rememberHeroTopScrimAlpha(listState),
                scrimColor = MaterialTheme.colorScheme.surface,
                modifier = Modifier.align(Alignment.TopCenter)
            )

            FilledTonalIconButton(
                onClick = { navController.popBackStack() },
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
                    contentDescription = stringResource(R.string.auth_cd_back)
                )
            }
        }
    }

    if (showSongInfoBottomSheet && selectedSongForInfo != null) {
        val currentSong = selectedSongForInfo!!
        val isFavorite = remember(currentSong.id, favoriteIds) {
            favoriteIds.contains(currentSong.id)
        }
        val removeFromListTrigger = remember(uiState.popularSongsAll) {
            { viewModel.removeSongFromAlbumSection(currentSong.id) }
        }
        SongInfoBottomSheet(
            song = currentSong,
            isFavorite = isFavorite,
            onToggleFavorite = { playerViewModel.toggleFavoriteSpecificSong(currentSong) },
            onDismiss = { showSongInfoBottomSheet = false },
            onPlaySong = {
                playerViewModel.showAndPlaySong(currentSong)
                showSongInfoBottomSheet = false
            },
            onAddToQueue = {
                playerViewModel.addSongToQueue(currentSong)
                showSongInfoBottomSheet = false
            },
            onAddNextToQueue = {
                playerViewModel.addSongNextToQueue(currentSong)
                showSongInfoBottomSheet = false
            },
            onAddToPlayList = {
                playlistSheetSongs = listOf(currentSong)
                showSongInfoBottomSheet = false
                showPlaylistBottomSheet = true
            },
            onDeleteFromDevice = playerViewModel::deleteFromDevice,
            onNavigateToAlbum = {
                navController.navigateSafelyReplacing(
                    route = Screen.AlbumDetail.createRoute(currentSong.albumId),
                    patternToPop = Screen.AlbumDetail.route
                )
                showSongInfoBottomSheet = false
            },
            onNavigateToArtist = {
                navController.navigateSafelyReplacing(
                    route = Screen.ArtistDetail.createRoute(currentSong.artistId),
                    patternToPop = Screen.ArtistDetail.route
                )
                showSongInfoBottomSheet = false
            },
            onNavigateToArtistById = { targetArtistId ->
                navController.navigateSafelyReplacing(
                    route = Screen.ArtistDetail.createRoute(targetArtistId),
                    patternToPop = Screen.ArtistDetail.route
                )
                showSongInfoBottomSheet = false
            },
            onNavigateToGenre = {},
            onEditSong = { newTitle, newArtist, newAlbum, newAlbumArtist, newComposer, newGenre, newLyrics, newTrackNumber, newDiscNumber, replayGainTrackGainDb, replayGainAlbumGainDb, coverArtUpdate ->
                playerViewModel.editSongMetadata(
                    currentSong,
                    newTitle,
                    newArtist,
                    newAlbum,
                    newAlbumArtist,
                    newComposer,
                    newGenre,
                    newLyrics,
                    newTrackNumber,
                    newDiscNumber,
                    replayGainTrackGainDb,
                    replayGainAlbumGainDb,
                    coverArtUpdate
                )
            },
            generateAiMetadata = { fields ->
                playerViewModel.generateAiMetadata(currentSong, fields)
            },
            removeFromListTrigger = removeFromListTrigger
        )
    }

    if (showPlaylistBottomSheet) {
        val playlistUiState by playlistViewModel.uiState.collectAsStateWithLifecycle()
        PlaylistBottomSheet(
            playlistUiState = playlistUiState,
            songs = playlistSheetSongs,
            onDismiss = { showPlaylistBottomSheet = false },
            bottomBarHeight = bottomBarHeightDp,
            playerViewModel = playerViewModel
        )
    }
}
