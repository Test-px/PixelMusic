@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.saurav.pixelmusic.presentation.screens

import android.content.res.Configuration
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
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
import com.saurav.pixelmusic.presentation.viewmodel.ArtistAlbumSection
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
import racra.compose.smooth_corner_rect_library.AbsoluteSmoothCornerShape

@androidx.annotation.OptIn(UnstableApi::class)
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ArtistDetailScreen(
    artistId: String,
    navController: NavController,
    playerViewModel: PlayerViewModel,
    viewModel: ArtistDetailViewModel = hiltViewModel(),
    playlistViewModel: PlaylistViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val artistCurrentSongId by remember(playerViewModel.stablePlayerState) {
        playerViewModel.stablePlayerState.map { it.currentSong?.id }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = null)
    val artistIsPlaying by remember(playerViewModel.stablePlayerState) {
        playerViewModel.stablePlayerState.map { it.isPlaying }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = false)
    val isSubscribed by viewModel.isSubscribed.collectAsStateWithLifecycle(initialValue = false)
    val favoriteIds by playerViewModel.favoriteSongIds.collectAsStateWithLifecycle()
    val navBarCompactMode by playerViewModel.navBarCompactMode.collectAsStateWithLifecycle()
    val isMotionBlurEnabled by viewModel.userPreferencesRepository.uiMotionBlurEnabledFlow
        .collectAsStateWithLifecycle(initialValue = false)

    var showSongInfoBottomSheet by remember { mutableStateOf(false) }
    val selectedSongForInfo by playerViewModel.selectedSongForInfo.collectAsStateWithLifecycle()
    var showPlaylistBottomSheet by remember { mutableStateOf(false) }
    var playlistSheetSongs by remember { mutableStateOf<List<Song>>(emptyList()) }
    var showImageMenu by remember { mutableStateOf(false) }
    var expandBio by remember { mutableStateOf(false) }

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

    val imagePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        uri?.let { viewModel.setCustomImage(it) }
    }

    LaunchedEffect(Unit) {
        playerViewModel.collapsePlayerSheet()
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
                    primaryColor.copy(alpha = 0.25f),
                    surfaceColor.copy(alpha = 0.55f),
                    surfaceColor
                ),
                endY = 1200f
            )
        }

        val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(backgroundBrush)
        ) {
            when {
                uiState.isLoading && uiState.artist == null -> {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        ContainedLoadingIndicator()
                    }
                }

                uiState.error != null && uiState.artist == null -> {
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

                uiState.artist != null -> {
                    val artist = uiState.artist!!
                    val songs = uiState.songs
                    val popularSongs = uiState.popularSongs
                    val albumSections = uiState.albumSections
                    val singlesAndEPs = uiState.singlesAndEPs
                    val isOnlineArtist = uiState.isOnlineArtist

                    val artistSubtitle = remember(
                        isOnlineArtist,
                        uiState.subscriberCount,
                        artist.songCount,
                        songs.size
                    ) {
                        buildList {
                            if (isOnlineArtist && !uiState.subscriberCount.isNullOrBlank()) {
                                add(uiState.subscriberCount!!)
                            }
                            val count = if (isOnlineArtist && artist.songCount > 0) artist.songCount else songs.size
                            if (count > 0) {
                                add(formatSongCount(count))
                            }
                        }.joinToString(" • ")
                    }

                    val lazyListState = rememberLazyListState()
                    val expandedSections = remember { mutableStateMapOf<String, Boolean>() }
                    LaunchedEffect(albumSections) {
                        val currentKeys = albumSections.map { "${it.albumId}_${it.title}" }.toSet()
                        currentKeys.forEach { key ->
                            if (expandedSections[key] == null) expandedSections[key] = true
                        }
                        expandedSections.keys
                            .filterNot { it in currentKeys }
                            .forEach { staleKey -> expandedSections.remove(staleKey) }
                    }

                    Row(modifier = Modifier.fillMaxSize()) {
                        if (isLandscape) {
                            ExpressiveHeroCollageHeader(
                                title = artist.name,
                                subtitle = artistSubtitle,
                                songs = songs,
                                artworkUriOverride = uiState.effectiveImageUrl,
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
                                item(key = "artist_hero_header") {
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
                                        title = artist.name,
                                        subtitle = artistSubtitle,
                                        songs = songs,
                                        artworkUriOverride = uiState.effectiveImageUrl,
                                        headerHeight = 330.dp,
                                        parallaxOffset = parallaxOffset,
                                        collageAlpha = collageAlpha
                                    )
                                }
                            }

                            // Expressive Play / Shuffle & Subscribe action pills
                            item(key = "artist_actions_row") {
                                ArtistDetailActionsRow(
                                    canPlay = songs.isNotEmpty() || popularSongs.isNotEmpty() || isOnlineArtist,
                                    isSubscribed = isSubscribed,
                                    onShufflePlay = {
                                        val seedSongs = if (popularSongs.isNotEmpty()) popularSongs else songs
                                        playerViewModel.playArtistSongsShuffledWithRelated(
                                            artistName = artist.name,
                                            initialArtistSongs = seedSongs,
                                            songsMoreEndpoint = if (isOnlineArtist) uiState.songsMoreEndpoint else null,
                                            isOnline = isOnlineArtist
                                        )
                                    },
                                    onToggleSubscribe = { viewModel.toggleSubscription() },
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                                )
                            }

                            // Popular Songs (Online Artist)
                            if (isOnlineArtist && popularSongs.isNotEmpty()) {
                                item(key = "popular_songs_header") {
                                    ArtistExpressiveSectionHeader(
                                        title = "Popular Songs",
                                        iconRes = R.drawable.rounded_music_note_24,
                                        showSeeAll = uiState.songsMoreEndpoint != null,
                                        onSeeAllClick = {
                                            navController.navigateSafely(
                                                Screen.ArtistSongsAll.createRoute(artistId)
                                            )
                                        }
                                    )
                                }

                                itemsIndexed(
                                    items = popularSongs,
                                    key = { idx, song -> "popular_${song.id}_$idx" },
                                    contentType = { _, _ -> "popular_song_item" }
                                ) { idx, song ->
                                    val isSongSelected = selectedSongIds.contains(song.id)
                                    EnhancedSongListItem(
                                        modifier = Modifier
                                            .padding(horizontal = 16.dp)
                                            .animateItem()
                                            .expressiveListItemScrollAnimation(lazyListState),
                                        song = song,
                                        isPlaying = artistIsPlaying,
                                        isCurrentSong = artistCurrentSongId == song.id,
                                        customShape = expressiveGroupedCardShape(idx, popularSongs.size),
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
                                            playerViewModel.showAndPlaySong(song, popularSongs)
                                        }
                                    )
                                }
                            }

                            // Albums (Online Artist)
                            if (isOnlineArtist && albumSections.isNotEmpty()) {
                                item(key = "albums_spacer") { Spacer(modifier = Modifier.height(12.dp)) }
                                item(key = "albums_header") {
                                    ArtistExpressiveSectionHeader(
                                        title = "Albums",
                                        iconRes = R.drawable.rounded_album_24,
                                        showSeeAll = albumSections.size > 5 || uiState.albumsMoreEndpoint != null,
                                        onSeeAllClick = {
                                            navController.navigateSafely(
                                                Screen.ArtistAlbumsAll.createRoute(artistId, "albums")
                                            )
                                        }
                                    )
                                }
                                item(key = "albums_carousel") {
                                    LazyRow(
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        itemsIndexed(
                                            items = albumSections.take(10),
                                            key = { idx, section -> "album_${section.albumId}_${section.browseId ?: idx}_$idx" }
                                        ) { _, section ->
                                            ArtistReleaseCard(
                                                title = section.title,
                                                year = section.year,
                                                thumbnailUrl = section.albumArtUriString,
                                                onClick = {
                                                    section.browseId?.let { browseId ->
                                                        navController.navigateSafely(
                                                            Screen.AlbumDetail.createRoute(browseId)
                                                        )
                                                    }
                                                }
                                            )
                                        }
                                    }
                                }
                            }

                            // Singles & EPs (Online Artist)
                            if (isOnlineArtist && singlesAndEPs.isNotEmpty()) {
                                item(key = "singles_spacer") { Spacer(modifier = Modifier.height(12.dp)) }
                                item(key = "singles_header") {
                                    ArtistExpressiveSectionHeader(
                                        title = "Singles & EPs",
                                        iconRes = R.drawable.rounded_album_24,
                                        showSeeAll = singlesAndEPs.size > 5 || uiState.singlesMoreEndpoint != null,
                                        onSeeAllClick = {
                                            navController.navigateSafely(
                                                Screen.ArtistAlbumsAll.createRoute(artistId, "singles")
                                            )
                                        }
                                    )
                                }
                                item(key = "singles_carousel") {
                                    LazyRow(
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        itemsIndexed(
                                            items = singlesAndEPs.take(10),
                                            key = { idx, section -> "single_${section.albumId}_${section.browseId ?: idx}_$idx" }
                                        ) { _, section ->
                                            ArtistReleaseCard(
                                                title = section.title,
                                                year = section.year,
                                                thumbnailUrl = section.albumArtUriString,
                                                onClick = {
                                                    section.browseId?.let { browseId ->
                                                        navController.navigateSafely(
                                                            Screen.AlbumDetail.createRoute(browseId)
                                                        )
                                                    }
                                                }
                                            )
                                        }
                                    }
                                }
                            }

                            // Local Album Sections (Offline / Local Artist)
                            if (!isOnlineArtist) {
                                albumSections.forEachIndexed { sectionIdx, section ->
                                    if (section.songs.isEmpty()) return@forEachIndexed
                                    val sectionKey = "${section.albumId}_${section.title}"
                                    val isExpanded = expandedSections[sectionKey] ?: true

                                    if (sectionIdx > 0) {
                                        item(key = "${sectionKey}_spacer") {
                                            Spacer(modifier = Modifier.height(10.dp))
                                        }
                                    }

                                    item(key = "${sectionKey}_header") {
                                        LocalArtistAlbumHeader(
                                            section = section,
                                            isExpanded = isExpanded,
                                            onToggleExpanded = {
                                                expandedSections[sectionKey] = !isExpanded
                                            },
                                            onPlayAlbum = {
                                                section.songs.firstOrNull()?.let { firstSong ->
                                                    playerViewModel.showAndPlaySong(firstSong, section.songs)
                                                }
                                            }
                                        )
                                    }

                                    if (isExpanded) {
                                        itemsIndexed(
                                            items = section.songs,
                                            key = { songIdx, song -> "${sectionKey}_song_${song.id}_$songIdx" },
                                            contentType = { _, _ -> "local_artist_song" }
                                        ) { songIdx, song ->
                                            val isSongSelected = selectedSongIds.contains(song.id)
                                            EnhancedSongListItem(
                                                modifier = Modifier
                                                    .padding(horizontal = 16.dp)
                                                    .animateItem()
                                                    .expressiveListItemScrollAnimation(lazyListState),
                                                song = song,
                                                isPlaying = artistIsPlaying,
                                                isCurrentSong = artistCurrentSongId == song.id,
                                                customShape = expressiveGroupedCardShape(songIdx, section.songs.size),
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
                                                    playerViewModel.showAndPlaySong(song, section.songs)
                                                }
                                            )
                                        }
                                    }
                                }
                            }

                            // About section (Online Artist description if available)
                            if (!uiState.artistDescription.isNullOrBlank()) {
                                item(key = "about_spacer") { Spacer(modifier = Modifier.height(12.dp)) }
                                item(key = "about_card") {
                                    Surface(
                                        onClick = { expandBio = !expandBio },
                                        shape = RoundedCornerShape(20.dp),
                                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp)
                                    ) {
                                        Column(modifier = Modifier.padding(16.dp)) {
                                            Text(
                                                text = "About",
                                                fontFamily = GoogleSansRounded,
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                            Spacer(modifier = Modifier.height(6.dp))
                                            Text(
                                                text = uiState.artistDescription!!,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = if (expandBio) Int.MAX_VALUE else 4,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    SongMultiSelectionOverlay(
                        playerViewModel = playerViewModel,
                        playlistViewModel = playlistViewModel,
                        allSelectableSongs = {
                            if (popularSongs.isNotEmpty()) popularSongs else songs
                        },
                        bottomPadding = systemNavBarInset + (if (artistCurrentSongId != null) MiniPlayerHeight else 0.dp)
                    )

                    // Progressive status bar scrim (appears smoothly once hero scrolls off top)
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

            if (uiState.artist != null) {
                val hasCustomImage = !uiState.artist?.customImageUri.isNullOrBlank()
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .statusBarsPadding()
                        .padding(end = 14.dp, top = 8.dp)
                ) {
                    FilledTonalIconButton(
                        onClick = { showImageMenu = true },
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.82f),
                            contentColor = MaterialTheme.colorScheme.onSurface
                        ),
                        modifier = Modifier.size(42.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Edit,
                            contentDescription = "Edit artist photo",
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    DropdownMenu(
                        expanded = showImageMenu,
                        onDismissRequest = { showImageMenu = false },
                        shape = RoundedCornerShape(16.dp),
                        containerColor = MaterialTheme.colorScheme.surfaceContainer
                    ) {
                        DropdownMenuItem(
                            text = { Text("Change Artist Photo") },
                            leadingIcon = {
                                Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                            },
                            onClick = {
                                showImageMenu = false
                                imagePickerLauncher.launch("image/*")
                            }
                        )
                        if (hasCustomImage) {
                            DropdownMenuItem(
                                text = { Text("Reset to Default Photo") },
                                leadingIcon = {
                                    Icon(Icons.Rounded.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                                },
                                onClick = {
                                    showImageMenu = false
                                    viewModel.clearCustomImage()
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    if (showSongInfoBottomSheet && selectedSongForInfo != null) {
        val currentSong = selectedSongForInfo!!
        val isFavorite = remember(currentSong.id, favoriteIds) {
            favoriteIds.contains(currentSong.id)
        }
        val removeFromListTrigger = remember(uiState.songs, uiState.popularSongs) {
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

@Composable
private fun ArtistDetailActionsRow(
    canPlay: Boolean,
    isSubscribed: Boolean,
    onShufflePlay: () -> Unit,
    onToggleSubscribe: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Button(
            onClick = onShufflePlay,
            enabled = canPlay,
            shape = CircleShape,
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary
            ),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
            modifier = Modifier
                .weight(1f)
                .height(52.dp)
                .expressiveTapColorWave(
                    waveColor = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.28f),
                    shape = CircleShape
                )
        ) {
            Icon(
                painter = painterResource(R.drawable.rounded_shuffle_24),
                contentDescription = null,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.shortcut_shuffle_short),
                fontFamily = GoogleSansRounded,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
        }

        FilledTonalButton(
            onClick = onToggleSubscribe,
            shape = CircleShape,
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = if (isSubscribed) {
                    MaterialTheme.colorScheme.secondaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                },
                contentColor = if (isSubscribed) {
                    MaterialTheme.colorScheme.onSecondaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurface
                }
            ),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
            modifier = Modifier
                .weight(1f)
                .height(52.dp)
                .expressiveTapColorWave(
                    waveColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.22f),
                    shape = CircleShape
                )
        ) {
            Icon(
                imageVector = if (isSubscribed) Icons.Rounded.Check else Icons.Rounded.Add,
                contentDescription = null,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = if (isSubscribed) "Subscribed" else "Subscribe",
                fontFamily = GoogleSansRounded,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun ArtistExpressiveSectionHeader(
    title: String,
    iconRes: Int,
    showSeeAll: Boolean,
    onSeeAllClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 12.dp, top = 8.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = title,
                fontFamily = GoogleSansRounded,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
        if (showSeeAll) {
            TextButton(onClick = onSeeAllClick) {
                Text(
                    text = "See all",
                    fontFamily = GoogleSansRounded,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.width(2.dp))
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

@Composable
private fun ArtistReleaseCard(
    title: String,
    year: Int?,
    thumbnailUrl: String?,
    onClick: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.72f)
        ),
        shape = AbsoluteSmoothCornerShape(16.dp, 60),
        modifier = Modifier
            .width(148.dp)
            .clickable(onClick = onClick)
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            SmartImage(
                model = thumbnailUrl,
                contentDescription = title,
                contentScale = ContentScale.Crop,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(128.dp)
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = title,
                fontFamily = GoogleSansRounded,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (year != null && year > 0) {
                Text(
                    text = year.toString(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun LocalArtistAlbumHeader(
    section: ArtistAlbumSection,
    isExpanded: Boolean,
    onToggleExpanded: () -> Unit,
    onPlayAlbum: () -> Unit
) {
    Surface(
        onClick = onToggleExpanded,
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SmartImage(
                model = section.albumArtUriString,
                contentDescription = section.title,
                contentScale = ContentScale.Crop,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.size(48.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = section.title,
                    fontFamily = GoogleSansRounded,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val meta = buildList {
                    section.year?.takeIf { it > 0 }?.let { add(it.toString()) }
                    add(formatSongCount(section.songs.size))
                }.joinToString(" • ")
                Text(
                    text = meta,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
            FilledTonalIconButton(
                onClick = onPlayAlbum,
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                ),
                modifier = Modifier.size(36.dp)
            ) {
                Icon(
                    painter = painterResource(R.drawable.rounded_play_arrow_filled_24),
                    contentDescription = "Play album",
                    modifier = Modifier.size(18.dp)
                )
            }
            Spacer(modifier = Modifier.width(4.dp))
            Icon(
                imageVector = if (isExpanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                contentDescription = if (isExpanded) "Collapse" else "Expand",
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
