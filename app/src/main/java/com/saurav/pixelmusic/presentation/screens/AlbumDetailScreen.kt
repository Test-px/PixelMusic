@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.saurav.pixelmusic.presentation.screens

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import androidx.navigation.NavController
import com.saurav.pixelmusic.BuildConfig
import com.saurav.pixelmusic.R
import com.saurav.pixelmusic.data.model.Song
import com.saurav.pixelmusic.presentation.components.ExpressiveGroupedCardSpacing
import com.saurav.pixelmusic.presentation.components.ExpressiveHeroCollageHeader
import com.saurav.pixelmusic.presentation.components.MiniPlayerHeight
import com.saurav.pixelmusic.presentation.components.PlaylistBottomSheet
import com.saurav.pixelmusic.presentation.components.SmartImage
import com.saurav.pixelmusic.presentation.components.SongInfoBottomSheet
import com.saurav.pixelmusic.presentation.components.expressiveGroupedCardShape
import com.saurav.pixelmusic.presentation.components.expressiveListItemScrollAnimation
import com.saurav.pixelmusic.presentation.components.expressiveTapColorWave
import com.saurav.pixelmusic.presentation.components.resolveNavBarOccupiedHeight
import com.saurav.pixelmusic.presentation.components.subcomps.EnhancedSongListItem
import com.saurav.pixelmusic.presentation.components.subcomps.SongMultiSelectionOverlay
import com.saurav.pixelmusic.presentation.navigation.Screen
import com.saurav.pixelmusic.presentation.navigation.navigateSafely
import com.saurav.pixelmusic.presentation.navigation.navigateSafelyReplacing
import com.saurav.pixelmusic.presentation.viewmodel.AlbumDetailViewModel
import com.saurav.pixelmusic.presentation.viewmodel.PlayerViewModel
import com.saurav.pixelmusic.presentation.viewmodel.PlaylistViewModel
import com.saurav.pixelmusic.ui.blur.ProgressiveStatusBarHeaderBackdrop
import com.saurav.pixelmusic.ui.modifiers.scrollMotionBlur
import com.saurav.pixelmusic.ui.theme.LocalPixelMusicDarkTheme
import com.saurav.pixelmusic.utils.formatDuration
import com.saurav.pixelmusic.utils.formatSongCount
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import racra.compose.smooth_corner_rect_library.AbsoluteSmoothCornerShape

@androidx.annotation.OptIn(UnstableApi::class)
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun AlbumDetailScreen(
    albumId: String,
    navController: NavController,
    playerViewModel: PlayerViewModel,
    viewModel: AlbumDetailViewModel = hiltViewModel(),
    playlistViewModel: PlaylistViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val albumCurrentSongId by remember(playerViewModel.stablePlayerState) {
        playerViewModel.stablePlayerState.map { it.currentSong?.id }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = null)
    val albumIsPlaying by remember(playerViewModel.stablePlayerState) {
        playerViewModel.stablePlayerState.map { it.isPlaying }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = false)
    val isShuffleEnabled by remember(playerViewModel.stablePlayerState) {
        playerViewModel.stablePlayerState.map { it.isShuffleEnabled }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = false)
    val favoriteIds by playerViewModel.favoriteSongIds.collectAsStateWithLifecycle()
    val navBarCompactMode by playerViewModel.navBarCompactMode.collectAsStateWithLifecycle()
    val isMotionBlurEnabled by playerViewModel.userPreferencesRepository.uiMotionBlurEnabledFlow.collectAsStateWithLifecycle(initialValue = false)

    var showSongInfoBottomSheet by remember { mutableStateOf(false) }
    val selectedSongForInfo by playerViewModel.selectedSongForInfo.collectAsStateWithLifecycle()
    val multiSelectionState = playerViewModel.multiSelectionStateHolder
    val isSelectionMode by multiSelectionState.isSelectionMode.collectAsStateWithLifecycle()
    val selectedSongIds by multiSelectionState.selectedSongIds.collectAsStateWithLifecycle()
    val haptic = LocalHapticFeedback.current

    val systemNavBarInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val statusBarTopPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bottomBarHeightDp = resolveNavBarOccupiedHeight(systemNavBarInset, navBarCompactMode)

    var showPlaylistBottomSheet by remember { mutableStateOf(false) }
    var playlistSheetSongs by remember { mutableStateOf<List<Song>>(emptyList()) }

    val isDarkTheme = LocalPixelMusicDarkTheme.current
    val baseColorScheme = MaterialTheme.colorScheme
    val albumArtUri = uiState.album?.albumArtUriString?.takeIf { it.isNotBlank() }
    val albumColorSchemeFlow = remember(albumArtUri) {
        albumArtUri?.let { playerViewModel.themeStateHolder.getAlbumColorSchemeFlow(it, eager = false) }
    }
    val albumColorSchemePair = (albumColorSchemeFlow ?: remember { flowOf(null) })
        .collectAsStateWithLifecycle(initialValue = null).value
    val albumColorScheme = remember(albumColorSchemePair, isDarkTheme, baseColorScheme) {
        albumColorSchemePair?.let { pair -> if (isDarkTheme) pair.dark else pair.light }
            ?: baseColorScheme
    }

    LaunchedEffect(albumArtUri) {
        if (albumArtUri != null) {
            playerViewModel.themeStateHolder.ensureAlbumColorScheme(albumArtUri)
        }
    }

    MaterialTheme(
        colorScheme = albumColorScheme,
        typography = MaterialTheme.typography,
        shapes = MaterialTheme.shapes
    ) {
        val surfaceColor = MaterialTheme.colorScheme.surface
        val primaryColor = MaterialTheme.colorScheme.primary
        val backgroundBrush = remember(surfaceColor, primaryColor) {
            Brush.verticalGradient(
                colors = listOf(
                    primaryColor.copy(alpha = 0.25f),
                    surfaceColor.copy(alpha = 0.55f),
                    surfaceColor
                ),
                endY = 1200f
            )
        }

        val playItLabel = stringResource(R.string.presentation_batch_b_play_it)
        val shuffleLabel = stringResource(R.string.shortcut_shuffle_short)
        val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(backgroundBrush)
        ) {
            when {
                uiState.isLoading && uiState.album == null -> {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        ContainedLoadingIndicator()
                    }
                }

                uiState.error != null && uiState.album == null -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = uiState.error!!,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyLarge,
                            textAlign = TextAlign.Center
                        )
                    }
                }

                uiState.album != null -> {
                    val album = uiState.album!!
                    val songs = uiState.songs
                    val songsByDisc = remember(songs) {
                        songs.groupBy { it.discNumber ?: 1 }
                    }
                    val totalDuration = remember(songs) { songs.sumOf { it.duration } }
                    val albumSubtitle = remember(album.artist, album.year, songs.size, totalDuration) {
                        buildList {
                            if (album.artist.isNotBlank()) add(album.artist)
                            if (album.year > 0) add(album.year.toString())
                            add(formatSongCount(songs.size))
                            if (totalDuration > 0L) add(formatDuration(totalDuration))
                        }.joinToString(" • ")
                    }

                    val lazyListState = rememberLazyListState()

                    Row(modifier = Modifier.fillMaxSize()) {
                        if (isLandscape) {
                            ExpressiveHeroCollageHeader(
                                title = album.title,
                                subtitle = albumSubtitle,
                                songs = songs,
                                artworkUriOverride = album.albumArtUriString,
                                isLandscapeFullHeight = true,
                                bottomContentPadding = MiniPlayerHeight + systemNavBarInset + 20.dp,
                                modifier = Modifier
                                    .weight(0.45f)
                                    .fillMaxHeight()
                            )
                        }

                        LazyColumn(
                            state = lazyListState,
                            modifier = Modifier
                                .weight(if (isLandscape) 0.55f else 1f)
                                .fillMaxHeight()
                                .scrollMotionBlur(lazyListState, enabled = isMotionBlurEnabled),
                            contentPadding = PaddingValues(
                                top = if (isLandscape) statusBarTopPadding + 12.dp else 0.dp,
                                bottom = MiniPlayerHeight + systemNavBarInset + 24.dp
                            ),
                            verticalArrangement = Arrangement.spacedBy(ExpressiveGroupedCardSpacing)
                        ) {
                            if (!isLandscape) {
                                item(key = "album_hero_header") {
                                    val parallaxOffset by remember {
                                        derivedStateOf {
                                            if (lazyListState.firstVisibleItemIndex == 0) {
                                                lazyListState.firstVisibleItemScrollOffset * 0.45f
                                            } else {
                                                0f
                                            }
                                        }
                                    }
                                    val collageAlpha by remember {
                                        derivedStateOf {
                                            (1f - (lazyListState.firstVisibleItemScrollOffset / 520f)).coerceIn(0f, 1f)
                                        }
                                    }
                                    ExpressiveHeroCollageHeader(
                                        title = album.title,
                                        subtitle = albumSubtitle,
                                        songs = songs,
                                        artworkUriOverride = album.albumArtUriString,
                                        headerHeight = 330.dp,
                                        parallaxOffset = parallaxOffset,
                                        collageAlpha = collageAlpha
                                    )
                                }
                            }

                            if (songs.isNotEmpty()) {
                                item(key = "album_actions_row") {
                                    AlbumDetailActionsRow(
                                        playLabel = playItLabel,
                                        shuffleLabel = shuffleLabel,
                                        enabled = songs.isNotEmpty(),
                                        onPlay = {
                                            val first = songs.firstOrNull() ?: return@AlbumDetailActionsRow
                                            playerViewModel.playSongs(songs, first, album.title)
                                            if (isShuffleEnabled) playerViewModel.toggleShuffle()
                                        },
                                        onShuffle = {
                                            playerViewModel.playSongsShuffled(
                                                songsToPlay = songs,
                                                queueName = album.title,
                                                startAtZero = true
                                            )
                                        },
                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                                    )
                                }
                            }

                            songsByDisc.forEach { (discNumber, discSongs) ->
                                if (songsByDisc.size > 1) {
                                    item(key = "disc_header_$discNumber") {
                                        Text(
                                            text = stringResource(R.string.disc_number_header, discNumber),
                                            style = MaterialTheme.typography.labelLarge,
                                            color = MaterialTheme.colorScheme.primary,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(
                                                start = 24.dp,
                                                end = 16.dp,
                                                top = 14.dp,
                                                bottom = 6.dp
                                            )
                                        )
                                    }
                                }
                                items(
                                    count = discSongs.size,
                                    key = { index -> "album_song_${discNumber}_${discSongs[index].id}_$index" },
                                    contentType = { "album_song" }
                                ) { index ->
                                    val song = discSongs[index]
                                    val isSongSelected = selectedSongIds.contains(song.id)
                                    EnhancedSongListItem(
                                        modifier = Modifier
                                            .animateItem()
                                            .padding(horizontal = 16.dp)
                                            .expressiveListItemScrollAnimation(lazyListState),
                                        song = song,
                                        isCurrentSong = albumCurrentSongId == song.id,
                                        isPlaying = albumCurrentSongId == song.id && albumIsPlaying,
                                        showAlbumArt = false,
                                        customShape = expressiveGroupedCardShape(index, discSongs.size),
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
                                        onClick = { playerViewModel.showAndPlaySong(song, songs) }
                                    )
                                }
                            }

                            if (uiState.relatedSongs.isNotEmpty()) {
                                item(key = "related_songs_spacer", contentType = "spacer") {
                                    Spacer(modifier = Modifier.height(16.dp))
                                }
                                item(key = "related_songs_header", contentType = "section_header") {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
                                    ) {
                                        Icon(
                                            painter = painterResource(R.drawable.rounded_music_note_24),
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Text(
                                            text = "Related Songs",
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }
                                itemsIndexed(
                                    items = uiState.relatedSongs,
                                    key = { idx, song -> "album_related_song_${song.id}_$idx" },
                                    contentType = { _, _ -> "album_related_song" }
                                ) { idx, song ->
                                    val isSongSelected = selectedSongIds.contains(song.id)
                                    EnhancedSongListItem(
                                        modifier = Modifier.padding(horizontal = 16.dp),
                                        song = song,
                                        isCurrentSong = albumCurrentSongId == song.id,
                                        isPlaying = albumCurrentSongId == song.id && albumIsPlaying,
                                        showAlbumArt = true,
                                        customShape = expressiveGroupedCardShape(idx, uiState.relatedSongs.size),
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
                                        onClick = { playerViewModel.showAndPlaySong(song, uiState.relatedSongs) }
                                    )
                                }
                            }

                            if (uiState.relatedAlbums.isNotEmpty()) {
                                item(key = "related_albums_spacer", contentType = "spacer") {
                                    Spacer(modifier = Modifier.height(16.dp))
                                }
                                item(key = "related_albums_header", contentType = "section_header") {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
                                    ) {
                                        Icon(
                                            painter = painterResource(R.drawable.rounded_album_24),
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Text(
                                            text = "More Albums",
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }
                                item(key = "related_albums_row", contentType = "related_albums_row") {
                                    LazyRow(
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        itemsIndexed(
                                            items = uiState.relatedAlbums,
                                            key = { idx, relatedAlbum -> "related_album_${relatedAlbum.id}_$idx" }
                                        ) { _, relatedAlbum ->
                                            Card(
                                                colors = CardDefaults.cardColors(
                                                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.6f)
                                                ),
                                                shape = AbsoluteSmoothCornerShape(16.dp, 60),
                                                modifier = Modifier
                                                    .width(140.dp)
                                                    .clickable {
                                                        navController.navigateSafely(
                                                            Screen.AlbumDetail.createRoute(relatedAlbum.id)
                                                        )
                                                    }
                                            ) {
                                                Column(
                                                    modifier = Modifier.padding(12.dp),
                                                    horizontalAlignment = Alignment.Start
                                                ) {
                                                    SmartImage(
                                                        model = relatedAlbum.albumArtUriString,
                                                        contentDescription = relatedAlbum.title,
                                                        modifier = Modifier
                                                            .size(116.dp)
                                                            .clip(RoundedCornerShape(10.dp))
                                                    )
                                                    Spacer(modifier = Modifier.height(8.dp))
                                                    Text(
                                                        text = relatedAlbum.title,
                                                        style = MaterialTheme.typography.bodyMedium,
                                                        fontWeight = FontWeight.SemiBold,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                        color = MaterialTheme.colorScheme.onSurface
                                                    )
                                                    Text(
                                                        text = if (relatedAlbum.year > 0) relatedAlbum.year.toString() else relatedAlbum.artist,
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

                            if (uiState.relatedArtists.isNotEmpty()) {
                                item(key = "related_artists_spacer", contentType = "spacer") {
                                    Spacer(modifier = Modifier.height(16.dp))
                                }
                                item(key = "related_artists_header", contentType = "section_header") {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
                                    ) {
                                        Icon(
                                            painter = painterResource(R.drawable.rounded_artist_24),
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Text(
                                            text = "Artists",
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }
                                item(key = "related_artists_row", contentType = "related_artists_row") {
                                    LazyRow(
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        itemsIndexed(
                                            items = uiState.relatedArtists,
                                            key = { idx, artistItem -> "related_artist_${artistItem.id}_$idx" }
                                        ) { _, artistItem ->
                                            Card(
                                                colors = CardDefaults.cardColors(
                                                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.6f)
                                                ),
                                                shape = AbsoluteSmoothCornerShape(16.dp, 60),
                                                modifier = Modifier
                                                    .width(120.dp)
                                                    .clickable {
                                                        navController.navigateSafely(
                                                            Screen.ArtistDetail.createRoute(artistItem.id)
                                                        )
                                                    }
                                            ) {
                                                Column(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(12.dp),
                                                    horizontalAlignment = Alignment.CenterHorizontally
                                                ) {
                                                    Box(
                                                        modifier = Modifier
                                                            .size(84.dp)
                                                            .clip(CircleShape)
                                                            .background(MaterialTheme.colorScheme.primaryContainer),
                                                        contentAlignment = Alignment.Center
                                                    ) {
                                                        if (!artistItem.imageUrl.isNullOrBlank()) {
                                                            SmartImage(
                                                                model = artistItem.imageUrl,
                                                                contentDescription = artistItem.name,
                                                                contentScale = ContentScale.Crop,
                                                                modifier = Modifier.fillMaxSize()
                                                            )
                                                        } else {
                                                            Icon(
                                                                imageVector = Icons.Outlined.Person,
                                                                contentDescription = artistItem.name,
                                                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                                                modifier = Modifier.size(36.dp)
                                                            )
                                                        }
                                                    }
                                                    Spacer(modifier = Modifier.height(8.dp))
                                                    Text(
                                                        text = artistItem.name,
                                                        style = MaterialTheme.typography.bodyMedium,
                                                        fontWeight = FontWeight.SemiBold,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                        textAlign = TextAlign.Center,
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

                    SongMultiSelectionOverlay(
                        playerViewModel = playerViewModel,
                        playlistViewModel = playlistViewModel,
                        allSelectableSongs = { songs },
                        bottomPadding = systemNavBarInset + (if (albumCurrentSongId != null) MiniPlayerHeight else 0.dp)
                    )

                    ProgressiveStatusBarHeaderBackdrop(
                        extraHeight = 64.dp,
                        alpha = com.saurav.pixelmusic.presentation.components.rememberHeroTopScrimAlpha(lazyListState),
                        scrimColor = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.align(Alignment.TopCenter)
                    )
                }
            }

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

            if (!BuildConfig.IS_OFFLINE_EDITION && uiState.onlinePlaylistId != null) {
                FilledTonalIconButton(
                    onClick = { viewModel.toggleSaveToYtmLibrary() },
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.82f),
                        contentColor = MaterialTheme.colorScheme.onSurface
                    ),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .statusBarsPadding()
                        .padding(end = 14.dp, top = 8.dp)
                        .size(42.dp)
                ) {
                    Icon(
                        painter = painterResource(
                            if (uiState.isSavedToYtmLibrary) R.drawable.rounded_bookmark_24
                            else R.drawable.rounded_bookmark_border_24
                        ),
                        contentDescription = if (uiState.isSavedToYtmLibrary) {
                            "Remove album from YouTube Music library"
                        } else {
                            "Save album to YouTube Music library"
                        }
                    )
                }
            }
        }

        if (showSongInfoBottomSheet && selectedSongForInfo != null) {
            val currentSong = selectedSongForInfo
            val isFavorite = remember(currentSong?.id, favoriteIds) {
                derivedStateOf { currentSong?.let { favoriteIds.contains(it.id) } }
            }.value ?: false

            if (currentSong != null) {
                val removeFromListTrigger = remember(uiState.songs) {
                    {
                        viewModel.update(uiState.songs.filterNot { it.id == currentSong.id })
                    }
                }
                SongInfoBottomSheet(
                    song = currentSong,
                    isFavorite = isFavorite,
                    onToggleFavorite = {
                        playerViewModel.toggleFavoriteSpecificSong(currentSong)
                    },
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
                    onNavigateToArtistById = { artistId ->
                        navController.navigateSafelyReplacing(
                            route = Screen.ArtistDetail.createRoute(artistId),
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
}

@Composable
private fun AlbumDetailActionsRow(
    playLabel: String,
    shuffleLabel: String,
    enabled: Boolean,
    onPlay: () -> Unit,
    onShuffle: () -> Unit,
    modifier: Modifier = Modifier
) {
    val playShape = RoundedCornerShape(
        topStart = 60.dp,
        topEnd = 14.dp,
        bottomStart = 60.dp,
        bottomEnd = 14.dp
    )
    val shuffleShape = RoundedCornerShape(
        topStart = 14.dp,
        topEnd = 60.dp,
        bottomStart = 14.dp,
        bottomEnd = 60.dp
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(60.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Button(
            onClick = onPlay,
            enabled = enabled,
            shape = playShape,
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary
            ),
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .expressiveTapColorWave(
                    waveColor = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.28f),
                    shape = playShape,
                    enabled = enabled
                )
        ) {
            Icon(
                painter = painterResource(R.drawable.rounded_play_arrow_filled_24),
                contentDescription = stringResource(R.string.cd_play),
                modifier = Modifier.size(ButtonDefaults.IconSize)
            )
            Spacer(Modifier.size(ButtonDefaults.IconSpacing))
            Text(playLabel)
        }
        FilledTonalButton(
            onClick = onShuffle,
            enabled = enabled,
            shape = shuffleShape,
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer
            ),
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .expressiveTapColorWave(
                    waveColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.26f),
                    shape = shuffleShape,
                    enabled = enabled
                )
        ) {
            Icon(
                painter = painterResource(R.drawable.rounded_shuffle_24),
                contentDescription = shuffleLabel,
                modifier = Modifier.size(ButtonDefaults.IconSize)
            )
            Spacer(Modifier.size(ButtonDefaults.IconSpacing))
            Text(shuffleLabel)
        }
    }
}
