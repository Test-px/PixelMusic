@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.saurav.pixelmusic.presentation.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.saurav.pixelmusic.presentation.components.AiPlaylistGeneratingFullScreenPage
import com.saurav.pixelmusic.presentation.components.AiSmoothMorphEasing
import com.saurav.pixelmusic.presentation.components.PixelToast as Toast
import com.saurav.pixelmusic.presentation.components.SmartImage
import com.saurav.pixelmusic.presentation.navigation.Screen
import com.saurav.pixelmusic.presentation.navigation.navigateSafelyReplacing
import com.saurav.pixelmusic.presentation.viewmodel.PlayerViewModel
import com.saurav.pixelmusic.presentation.viewmodel.YtmArtistVariety
import com.saurav.pixelmusic.presentation.viewmodel.YtmMixFilter
import com.saurav.pixelmusic.presentation.viewmodel.YtmMixSeedItem
import com.saurav.pixelmusic.presentation.viewmodel.YtmMixUiState
import com.saurav.pixelmusic.presentation.viewmodel.YtmMixViewModel
import com.saurav.pixelmusic.presentation.viewmodel.YtmMusicDiscovery
import com.saurav.pixelmusic.ui.theme.GoogleSansRounded
import racra.compose.smooth_corner_rect_library.AbsoluteSmoothCornerShape

@Composable
fun YtmMixScreen(
    navController: NavController,
    playerViewModel: PlayerViewModel,
    viewModel: YtmMixViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current
    val haptic = LocalHapticFeedback.current
    var showSearchField by remember { mutableStateOf(false) }

    LaunchedEffect(uiState.generatedPlaylistId) {
        uiState.generatedPlaylistId?.let { playlistId ->
            viewModel.clearGeneratedPlaylistId()
            navController.navigateSafelyReplacing(
                route = Screen.PlaylistDetail.createRoute(playlistId),
                patternToPop = Screen.YtmMix.route
            )
        }
    }

    LaunchedEffect(uiState.errorMessage) {
        uiState.errorMessage?.let { msg ->
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            viewModel.clearError()
        }
    }

    BackHandler(enabled = uiState.step == 1 && !uiState.isGenerating) {
        viewModel.goToPickMusicStep()
    }

    val navBarInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.surface,
            topBar = {
                TopAppBar(
                    title = {
                        AnimatedContent(
                            targetState = uiState.step,
                            transitionSpec = {
                                fadeIn(tween(220)) togetherWith fadeOut(tween(180))
                            },
                            label = "ytm_mix_title"
                        ) { step ->
                            Text(
                                text = if (step == 0) "Pick music" else "Adjust",
                                fontFamily = GoogleSansRounded,
                                fontWeight = FontWeight.Bold,
                                fontSize = 24.sp
                            )
                        }
                    },
                    navigationIcon = {
                        if (uiState.step == 1) {
                            IconButton(onClick = { viewModel.goToPickMusicStep() }) {
                                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                            }
                        }
                    },
                    actions = {
                        if (uiState.step == 0) {
                            IconButton(onClick = {
                                showSearchField = !showSearchField
                                if (!showSearchField) viewModel.updateSearchQuery("")
                            }) {
                                Icon(
                                    imageVector = Icons.Rounded.Search,
                                    contentDescription = "Search artists or songs"
                                )
                            }
                        }
                        IconButton(onClick = { navController.popBackStack() }) {
                            Icon(Icons.Rounded.Close, contentDescription = "Close")
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    )
                )
            },
            bottomBar = {
                Surface(
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                    shadowElevation = 0.dp
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 14.dp)
                            .padding(bottom = navBarInset),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (uiState.step == 1) {
                            FilledTonalIconButton(
                                onClick = { viewModel.goToPickMusicStep() },
                                modifier = Modifier.size(54.dp),
                                colors = IconButtonDefaults.filledTonalIconButtonColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                    contentColor = MaterialTheme.colorScheme.onSurface
                                )
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Pick music")
                            }
                        }

                        val canProceed = uiState.selectedSeeds.isNotEmpty()
                        val ctaInteraction = remember { MutableInteractionSource() }
                        val isCtaPressed by ctaInteraction.collectIsPressedAsState()
                        val ctaScale by animateFloatAsState(
                            targetValue = if (isCtaPressed) 0.97f else 1f,
                            animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
                            label = "ytm_mix_cta_scale"
                        )
                        Surface(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                if (uiState.step == 0) {
                                    if (canProceed) viewModel.goToAdjustStep()
                                    else Toast.makeText(context, "Select at least 1 artist, song, or genre", Toast.LENGTH_SHORT).show()
                                } else {
                                    viewModel.generateMix()
                                }
                            },
                            interactionSource = ctaInteraction,
                            shape = CircleShape,
                            color = if (canProceed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest,
                            contentColor = if (canProceed) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .weight(1f)
                                .height(54.dp)
                                .graphicsLayer {
                                    scaleX = ctaScale
                                    scaleY = ctaScale
                                }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = if (uiState.step == 0) {
                                        if (uiState.selectedSeeds.isEmpty()) "Next" else "Next (${uiState.selectedSeeds.size})"
                                    } else {
                                        "Done"
                                    },
                                    fontFamily = GoogleSansRounded,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 16.sp
                                )
                            }
                        }
                    }
                }
            }
        ) { innerPadding ->
            AnimatedContent(
                targetState = uiState.step,
                transitionSpec = {
                    val forward = targetState > initialState
                    (slideInHorizontally(tween(340, easing = AiSmoothMorphEasing)) {
                        if (forward) it / 3 else -it / 3
                    } + fadeIn(tween(280))) togetherWith (slideOutHorizontally(tween(260)) {
                        if (forward) -it / 4 else it / 4
                    } + fadeOut(tween(200)))
                },
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                label = "ytm_mix_steps"
            ) { step ->
                if (step == 0) {
                    PickMusicStep(
                        uiState = uiState,
                        showSearchField = showSearchField,
                        onQueryChange = viewModel::updateSearchQuery,
                        onToggleSeed = { seed ->
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            viewModel.toggleSeed(seed)
                        },
                        onLoadMore = {
                            if (uiState.searchQuery.isNotBlank()) {
                                viewModel.loadMoreSearchResults()
                            } else {
                                viewModel.loadMoreSeeds()
                            }
                        }
                    )
                } else {
                    AdjustMixStep(
                        uiState = uiState,
                        onSelectVariety = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            viewModel.setArtistVariety(it)
                        },
                        onSelectDiscovery = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            viewModel.setMusicDiscovery(it)
                        },
                        onToggleFilter = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            viewModel.toggleFilter(it)
                        }
                    )
                }
            }
        }

        if (uiState.isGenerating || uiState.isGenerationSuccess) {
            AiPlaylistGeneratingFullScreenPage(
                isSuccess = uiState.isGenerationSuccess,
                status = uiState.generationStatus,
                error = null,
                customHeadlines = listOf(
                    "Building your YouTube Music Mix…",
                    "Balancing artist variety…",
                    "Tuning discovery & mood filters…",
                    "Curating your custom mix…"
                ),
                customPhases = listOf(
                    "Resolving your chosen artists, songs & genres…",
                    "Mixing familiar favorites with fresh picks…",
                    "Saving your mix playlist…"
                ),
                successHeadline = "Your Mix is Ready!",
                successSubtitle = "Opening your new playlist…",
                preferLiveStatus = true,
                onDismiss = {}
            )
        }
    }
}

@Composable
private fun PickMusicStep(
    uiState: YtmMixUiState,
    showSearchField: Boolean,
    onQueryChange: (String) -> Unit,
    onToggleSeed: (YtmMixSeedItem) -> Unit,
    onLoadMore: () -> Unit
) {
    val activeItems = if (uiState.searchQuery.isNotBlank()) uiState.searchResults else uiState.seedGridItems
    val selectedKeys = remember(uiState.selectedSeeds) { uiState.selectedSeeds.map { it.seedKey }.toSet() }
    val gridState = rememberLazyGridState()
    val isLoadingMore = if (uiState.searchQuery.isNotBlank()) uiState.isLoadingMoreSearch else uiState.isLoadingMoreSeeds

    LaunchedEffect(gridState, activeItems.size, uiState.searchQuery) {
        snapshotFlow {
            val lastVisible = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            val total = gridState.layoutInfo.totalItemsCount
            total > 0 && lastVisible >= total - 6
        }.collect { nearEnd ->
            if (nearEnd) {
                onLoadMore()
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = showSearchField,
            enter = expandVertically(tween(240)) + fadeIn(tween(200)),
            exit = shrinkVertically(tween(200)) + fadeOut(tween(150))
        ) {
            OutlinedTextField(
                value = uiState.searchQuery,
                onValueChange = onQueryChange,
                placeholder = { Text("Search artists, songs, or genres…") },
                singleLine = true,
                shape = CircleShape,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                    unfocusedBorderColor = Color.Transparent
                ),
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                trailingIcon = {
                    if (uiState.searchQuery.isNotEmpty()) {
                        IconButton(onClick = { onQueryChange("") }) {
                            Icon(Icons.Rounded.Close, contentDescription = "Clear")
                        }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            )
        }

        if (uiState.isLoadingSeeds || uiState.isSearching) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            }
        } else {
            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Fixed(3),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(items = activeItems, key = { it.seedKey }) { item ->
                    val isSelected = item.seedKey in selectedKeys
                    SeedGridCard(
                        item = item,
                        isSelected = isSelected,
                        onClick = { onToggleSeed(item) }
                    )
                }
                if (isLoadingMore) {
                    item(span = { GridItemSpan(maxLineSpan) }, key = "load_more_seeds_spinner") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 16.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(26.dp),
                                strokeWidth = 2.5.dp,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SeedGridCard(
    item: YtmMixSeedItem,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val isPressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = when {
            isPressed -> 0.93f
            isSelected -> 0.96f
            else -> 1f
        },
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "seed_card_scale"
    )
    val borderColor by animateColorAsState(
        targetValue = if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent,
        animationSpec = tween(200),
        label = "seed_border"
    )

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
    ) {
        val isArtist = item is YtmMixSeedItem.ArtistSeed
        val cardShape = if (isArtist) CircleShape else RoundedCornerShape(14.dp)

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(cardShape)
                .border(width = if (isSelected) 3.dp else 0.dp, color = borderColor, shape = cardShape)
        ) {
            when (item) {
                is YtmMixSeedItem.ArtistSeed -> {
                    SmartImage(
                        model = item.imageUrl,
                        contentDescription = item.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                is YtmMixSeedItem.SongSeed -> {
                    SmartImage(
                        model = item.imageUrl,
                        contentDescription = item.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                is YtmMixSeedItem.GenreSeed -> {
                    val palette = listOf(
                        Color(0xFF7B2FF7) to Color(0xFF5612D6),
                        Color(0xFF0077B6) to Color(0xFF023E8A),
                        Color(0xFFD90429) to Color(0xFF8D0801),
                        Color(0xFF2D6A4F) to Color(0xFF1B4332),
                        Color(0xFFE76F51) to Color(0xFFB54126)
                    )
                    val (c1, c2) = palette[item.accentIndex % palette.size]
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Brush.linearGradient(listOf(c1, c2))),
                        contentAlignment = Alignment.Center
                    ) {
                        GenreWaveformGraphic(
                            color = Color.White.copy(alpha = 0.92f),
                            modifier = Modifier.size(56.dp)
                        )
                    }
                }
            }

            androidx.compose.animation.AnimatedVisibility(
                visible = isSelected,
                enter = scaleIn(spring(dampingRatio = 0.6f)) + fadeIn(),
                exit = scaleOut() + fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(6.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(24.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        Text(
            text = item.displayTitle,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontFamily = GoogleSansRounded,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
            ),
            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
        if (item is YtmMixSeedItem.SongSeed) {
            Text(
                text = item.artist,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun GenreWaveformGraphic(
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val heights = listOf(0.28f, 0.56f, 0.85f, 0.45f, 0.95f, 0.65f, 0.88f, 0.40f, 0.72f, 0.30f)
        val barWidth = size.width / (heights.size * 1.9f)
        val gap = (size.width - barWidth * heights.size) / (heights.size - 1).coerceAtLeast(1)
        heights.forEachIndexed { idx, frac ->
            val h = size.height * frac
            val x = idx * (barWidth + gap)
            val y = (size.height - h) / 2f
            drawLine(
                color = color,
                start = Offset(x + barWidth / 2f, y),
                end = Offset(x + barWidth / 2f, y + h),
                strokeWidth = barWidth,
                cap = StrokeCap.Round
            )
        }
    }
}

@Composable
private fun AdjustMixStep(
    uiState: YtmMixUiState,
    onSelectVariety: (YtmArtistVariety) -> Unit,
    onSelectDiscovery: (YtmMusicDiscovery) -> Unit,
    onToggleFilter: (YtmMixFilter) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp)
    ) {
        // 1. Artist variety segmented pill
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                text = "Artist variety",
                style = MaterialTheme.typography.titleMedium.copy(
                    fontFamily = GoogleSansRounded,
                    fontWeight = FontWeight.SemiBold
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    YtmArtistVariety.entries.forEach { option ->
                        val selected = uiState.artistVariety == option
                        val bgColor by animateColorAsState(
                            targetValue = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
                            animationSpec = tween(220),
                            label = "variety_bg"
                        )
                        val textColor by animateColorAsState(
                            targetValue = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                            animationSpec = tween(220),
                            label = "variety_fg"
                        )
                        Surface(
                            onClick = { onSelectVariety(option) },
                            shape = CircleShape,
                            color = bgColor,
                            contentColor = textColor,
                            modifier = Modifier
                                .weight(1f)
                                .height(42.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = option.label,
                                    fontFamily = GoogleSansRounded,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    fontSize = 14.sp
                                )
                            }
                        }
                    }
                }
            }
        }

        // 2. Music discovery 3 circular expressive graphics
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(
                text = "Music discovery",
                style = MaterialTheme.typography.titleMedium.copy(
                    fontFamily = GoogleSansRounded,
                    fontWeight = FontWeight.SemiBold
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                YtmMusicDiscovery.entries.forEach { option ->
                    val selected = uiState.musicDiscovery == option
                    val scale by animateFloatAsState(
                        targetValue = if (selected) 1.04f else 0.96f,
                        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
                        label = "discovery_scale"
                    )
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .weight(1f)
                            .graphicsLayer {
                                scaleX = scale
                                scaleY = scale
                            }
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = { onSelectDiscovery(option) }
                            )
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(1f)
                                .clip(CircleShape)
                                .then(
                                    if (selected) {
                                        Modifier.background(
                                            Brush.linearGradient(
                                                listOf(
                                                    MaterialTheme.colorScheme.primaryContainer,
                                                    MaterialTheme.colorScheme.tertiaryContainer
                                                )
                                            )
                                        )
                                    } else {
                                        Modifier
                                            .background(MaterialTheme.colorScheme.surfaceContainer)
                                            .border(
                                                1.5.dp,
                                                MaterialTheme.colorScheme.outlineVariant,
                                                CircleShape
                                            )
                                    }
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            DiscoveryOrbGraphic(
                                mode = option,
                                strokeColor = if (selected) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                                },
                                modifier = Modifier.fillMaxSize(0.68f)
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = option.label,
                            fontFamily = GoogleSansRounded,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            fontSize = 14.sp,
                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // 3. Filters FlowRow
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                text = "Filters",
                style = MaterialTheme.typography.titleMedium.copy(
                    fontFamily = GoogleSansRounded,
                    fontWeight = FontWeight.SemiBold
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                YtmMixFilter.entries.forEach { filter ->
                    val selected = filter in uiState.selectedFilters
                    val bg by animateColorAsState(
                        targetValue = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh,
                        animationSpec = tween(180),
                        label = "filter_bg"
                    )
                    val fg by animateColorAsState(
                        targetValue = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                        animationSpec = tween(180),
                        label = "filter_fg"
                    )
                    val corner by animateDpAsState(
                        targetValue = if (selected) 20.dp else 12.dp,
                        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
                        label = "filter_corner"
                    )
                    Surface(
                        onClick = { onToggleFilter(filter) },
                        shape = AbsoluteSmoothCornerShape(corner, 60),
                        color = bg,
                        contentColor = fg
                    ) {
                        Text(
                            text = filter.label,
                            fontFamily = GoogleSansRounded,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            fontSize = 14.sp,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DiscoveryOrbGraphic(
    mode: YtmMusicDiscovery,
    strokeColor: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
        val cx = size.width / 2f
        val cy = size.height / 2f
        val maxR = size.minDimension / 2f

        when (mode) {
            YtmMusicDiscovery.FAMILIAR -> {
                // Symmetric horizontal wave arcs
                drawCircle(color = strokeColor, radius = maxR * 0.14f, center = Offset(cx, cy), style = stroke)
                for (i in 1..4) {
                    val r = maxR * (0.28f + i * 0.17f)
                    val rectSize = Size(r * 2f, r * 2f)
                    val topLeft = Offset(cx - r, cy - r)
                    drawArc(color = strokeColor, startAngle = -42f, sweepAngle = 84f, useCenter = false, topLeft = topLeft, size = rectSize, style = stroke)
                    drawArc(color = strokeColor, startAngle = 138f, sweepAngle = 84f, useCenter = false, topLeft = topLeft, size = rectSize, style = stroke)
                }
            }
            YtmMusicDiscovery.BLEND -> {
                // Swirling twin arcs
                drawCircle(color = strokeColor, radius = maxR * 0.14f, center = Offset(cx, cy), style = stroke)
                for (i in 1..4) {
                    val r = maxR * (0.28f + i * 0.17f)
                    val rectSize = Size(r * 2f, r * 2f)
                    val topLeft = Offset(cx - r, cy - r)
                    val rot = i * 16f
                    drawArc(color = strokeColor, startAngle = -65f + rot, sweepAngle = 95f, useCenter = false, topLeft = topLeft, size = rectSize, style = stroke)
                    drawArc(color = strokeColor, startAngle = 115f + rot, sweepAngle = 95f, useCenter = false, topLeft = topLeft, size = rectSize, style = stroke)
                }
            }
            YtmMusicDiscovery.DISCOVER -> {
                // Concentric ripple rings
                drawCircle(color = strokeColor, radius = maxR * 0.14f, center = Offset(cx, cy), style = stroke)
                for (i in 1..4) {
                    val r = maxR * (0.28f + i * 0.17f)
                    val rectSize = Size(r * 2f, r * 2f)
                    val topLeft = Offset(cx - r, cy - r)
                    val offsetAngle = i * 48f
                    drawArc(color = strokeColor, startAngle = offsetAngle, sweepAngle = 210f, useCenter = false, topLeft = topLeft, size = rectSize, style = stroke)
                    drawArc(color = strokeColor, startAngle = offsetAngle + 235f, sweepAngle = 85f, useCenter = false, topLeft = topLeft, size = rectSize, style = stroke)
                }
            }
        }
    }
}
