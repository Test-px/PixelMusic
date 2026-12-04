@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalFoundationApi::class)

package com.saurav.pixelmusic.presentation.screens

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas as ComposeCanvas
import androidx.compose.foundation.ExperimentalFoundationApi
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.core.content.FileProvider
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.saurav.pixelmusic.data.stats.PlaybackStatsRepository.SongPlaybackSummary
import com.saurav.pixelmusic.data.stats.PlaybackStatsRepository.WrappedSummary
import com.saurav.pixelmusic.presentation.components.SmartImage
import com.saurav.pixelmusic.presentation.navigation.Screen
import com.saurav.pixelmusic.presentation.navigation.navigateSafely
import com.saurav.pixelmusic.presentation.viewmodel.PlayerViewModel
import com.saurav.pixelmusic.presentation.viewmodel.WrappedViewModel
import com.saurav.pixelmusic.ui.theme.ExpTitleTypography
import com.saurav.pixelmusic.utils.formatListeningDurationCompact
import com.saurav.pixelmusic.utils.formatListeningDurationLong
import com.saurav.pixelmusic.utils.shapes.RoundedStarShape
import java.io.File
import java.io.FileOutputStream
import kotlin.math.absoluteValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import racra.compose.smooth_corner_rect_library.AbsoluteSmoothCornerShape

private const val WRAPPED_PAGE_COUNT = 7

@Composable
fun WrappedScreen(
    navController: NavController,
    playerViewModel: PlayerViewModel,
    initialYear: Int? = null,
    wrappedViewModel: WrappedViewModel = hiltViewModel()
) {
    val uiState by wrappedViewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(initialYear) {
        wrappedViewModel.load(initialYear)
    }

    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val pagerState = rememberPagerState(pageCount = { WRAPPED_PAGE_COUNT })

    val surfaceColor = MaterialTheme.colorScheme.surface
    val primaryContainer = MaterialTheme.colorScheme.primaryContainer
    val onPrimaryContainer = MaterialTheme.colorScheme.onPrimaryContainer
    val secondaryContainer = MaterialTheme.colorScheme.secondaryContainer
    val onSecondaryContainer = MaterialTheme.colorScheme.onSecondaryContainer
    val tertiaryContainer = MaterialTheme.colorScheme.tertiaryContainer
    val onTertiaryContainer = MaterialTheme.colorScheme.onTertiaryContainer

    // Auto-preview #1 track when entering the #1 Track Spotlight slide (page 3)
    var autoPreviewedYear by rememberSaveable { mutableStateOf<Int?>(null) }
    LaunchedEffect(pagerState.currentPage, uiState.summary?.year) {
        val summary = uiState.summary
        if (pagerState.currentPage == 3 && summary != null && autoPreviewedYear != summary.year) {
            summary.topSongs.firstOrNull()?.let { topSong ->
                autoPreviewedYear = summary.year
                wrappedViewModel.playTopTrack(topSong, playerViewModel)
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(surfaceColor)
            .padding(top = statusBarTop + 12.dp, bottom = navBarBottom + 16.dp)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Story Progress Pills
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                repeat(WRAPPED_PAGE_COUNT) { index ->
                    val targetProgress = when {
                        index < pagerState.currentPage -> 1f
                        index == pagerState.currentPage -> 1f
                        else -> 0.22f
                    }
                    val animatedProgress by animateFloatAsState(
                        targetValue = targetProgress,
                        animationSpec = tween(durationMillis = 750, easing = FastOutSlowInEasing),
                        label = "wrapped_step_$index"
                    )
                    val pillColor = if (index <= pagerState.currentPage) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHighest
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(6.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                            .clickable {
                                scope.launch {
                                    pagerState.animateScrollToPage(
                                        page = index,
                                        animationSpec = tween(durationMillis = 750, easing = FastOutSlowInEasing)
                                    )
                                }
                            }
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(animatedProgress)
                                .height(6.dp)
                                .clip(CircleShape)
                                .background(pillColor)
                        )
                    }
                }
            }

            // Header Pill + Share + Close
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Star,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "PixelMusic Wrapped ${uiState.selectedYear}",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val summary = uiState.summary
                    if (summary != null && summary.totalPlayCount > 0) {
                        FilledIconButton(
                            onClick = {
                                scope.launch {
                                    shareWrappedPoster(
                                        context = context,
                                        summary = summary,
                                        bgArgb = surfaceColor.toArgb(),
                                        cardArgb = primaryContainer.toArgb(),
                                        onCardArgb = onPrimaryContainer.toArgb(),
                                        secondaryCardArgb = secondaryContainer.toArgb(),
                                        onSecondaryCardArgb = onSecondaryContainer.toArgb(),
                                        tertiaryCardArgb = tertiaryContainer.toArgb(),
                                        onTertiaryCardArgb = onTertiaryContainer.toArgb()
                                    )
                                }
                            },
                            colors = IconButtonDefaults.filledIconButtonColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                contentColor = MaterialTheme.colorScheme.onSurface
                            )
                        ) {
                            Icon(imageVector = Icons.Rounded.Share, contentDescription = "Share Wrapped")
                        }
                    }

                    FilledIconButton(
                        onClick = { navController.popBackStack() },
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            contentColor = MaterialTheme.colorScheme.onSurface
                        )
                    ) {
                        Icon(imageVector = Icons.Rounded.Close, contentDescription = "Close Wrapped")
                    }
                }
            }

            AnimatedContent(
                targetState = uiState.isLoading,
                transitionSpec = {
                    (fadeIn(tween(650, easing = FastOutSlowInEasing)) +
                        scaleIn(initialScale = 0.96f, animationSpec = tween(700, easing = FastOutSlowInEasing)))
                        .togetherWith(fadeOut(tween(450, easing = FastOutSlowInEasing)))
                },
                modifier = Modifier.weight(1f),
                label = "wrapped_loading_content"
            ) { loading ->
                val summary = uiState.summary
                if (loading || summary == null) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        ContainedLoadingIndicator()
                    }
                } else {
                    HorizontalPager(
                        state = pagerState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 20.dp),
                        pageSpacing = 16.dp
                    ) { page ->
                        val pageOffset = ((pagerState.currentPage - page) + pagerState.currentPageOffsetFraction)
                            .absoluteValue.coerceIn(0f, 1f)
                        val scale = lerp(1f, 0.94f, pageOffset)
                        val alpha = lerp(1f, 0.55f, pageOffset)

                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    scaleX = scale
                                    scaleY = scale
                                    this.alpha = alpha
                                }
                        ) {
                            when (page) {
                                0 -> WrappedSplashIntroPage(
                                    summary = summary,
                                    onYearSelected = wrappedViewModel::selectYear
                                )
                                1 -> WrappedAggregateCounterPage(summary = summary)
                                2 -> WrappedArtistQuizPage(summary = summary)
                                3 -> WrappedTopTrackPage(
                                    summary = summary,
                                    onPlayTrack = { track ->
                                        wrappedViewModel.playTopTrack(track, playerViewModel)
                                    }
                                )
                                4 -> WrappedRankedListsPage(
                                    summary = summary,
                                    onPlayTrack = { track ->
                                        wrappedViewModel.playTopTrack(track, playerViewModel)
                                    }
                                )
                                5 -> WrappedPersonaAndRhythmPage(summary = summary)
                                else -> WrappedBentoFinalePage(
                                    summary = summary,
                                    isSavingPlaylist = uiState.isSavingPlaylist,
                                    savedPlaylistId = uiState.savedPlaylistId,
                                    onSavePlaylist = {
                                        wrappedViewModel.saveWrappedPlaylist { createdId ->
                                            if (createdId != null) {
                                                navController.navigateSafely(Screen.PlaylistDetail.createRoute(createdId))
                                            }
                                        }
                                    },
                                    onSharePoster = {
                                        scope.launch {
                                            shareWrappedPoster(
                                                context = context,
                                                summary = summary,
                                                bgArgb = surfaceColor.toArgb(),
                                                cardArgb = primaryContainer.toArgb(),
                                                onCardArgb = onPrimaryContainer.toArgb(),
                                                secondaryCardArgb = secondaryContainer.toArgb(),
                                                onSecondaryCardArgb = onSecondaryContainer.toArgb(),
                                                tertiaryCardArgb = tertiaryContainer.toArgb(),
                                                onTertiaryCardArgb = onTertiaryContainer.toArgb()
                                            )
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }

            // Bottom smooth navigation pills
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilledTonalButton(
                    onClick = {
                        if (pagerState.currentPage > 0) {
                            scope.launch {
                                pagerState.animateScrollToPage(
                                    page = pagerState.currentPage - 1,
                                    animationSpec = tween(durationMillis = 750, easing = FastOutSlowInEasing)
                                )
                            }
                        }
                    },
                    enabled = pagerState.currentPage > 0,
                    shape = CircleShape
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Previous")
                }

                Text(
                    text = "${pagerState.currentPage + 1} / $WRAPPED_PAGE_COUNT",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Button(
                    onClick = {
                        if (pagerState.currentPage < WRAPPED_PAGE_COUNT - 1) {
                            scope.launch {
                                pagerState.animateScrollToPage(
                                    page = pagerState.currentPage + 1,
                                    animationSpec = tween(durationMillis = 750, easing = FastOutSlowInEasing)
                                )
                            }
                        } else {
                            navController.popBackStack()
                        }
                    },
                    shape = CircleShape
                ) {
                    Text(if (pagerState.currentPage < WRAPPED_PAGE_COUNT - 1) "Next" else "Done")
                    if (pagerState.currentPage < WRAPPED_PAGE_COUNT - 1) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun rememberExpressiveCardShape(radiusDp: Int = 32): AbsoluteSmoothCornerShape {
    return remember(radiusDp) {
        AbsoluteSmoothCornerShape(
            cornerRadiusTL = radiusDp.dp,
            smoothnessAsPercentTR = 60,
            cornerRadiusBR = radiusDp.dp,
            smoothnessAsPercentTL = 60,
            cornerRadiusBL = radiusDp.dp,
            smoothnessAsPercentBR = 60,
            cornerRadiusTR = radiusDp.dp,
            smoothnessAsPercentBL = 60
        )
    }
}

// Slide 1: Splash / Intro Card with 60fps real-time vector animations
@Composable
private fun WrappedSplashIntroPage(
    summary: WrappedSummary,
    onYearSelected: (Int) -> Unit
) {
    val infiniteTransition = rememberInfiniteTransition(label = "splash_vector")
    val rotation by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 18000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "star_rotation"
    )
    val pulse by infiniteTransition.animateFloat(
        initialValue = 0.92f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_ring"
    )

    Card(
        modifier = Modifier.fillMaxSize(),
        shape = rememberExpressiveCardShape(32),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(26.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            if (summary.availableYears.size > 1) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(summary.availableYears) { year ->
                        FilterChip(
                            selected = year == summary.year,
                            onClick = { onYearSelected(year) },
                            label = { Text(year.toString(), fontWeight = FontWeight.SemiBold) },
                            shape = CircleShape,
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                                containerColor = MaterialTheme.colorScheme.surfaceContainerLowest
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = year == summary.year,
                                borderColor = Color.Transparent,
                                selectedBorderColor = Color.Transparent
                            )
                        )
                    }
                }
            } else {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary
                ) {
                    Text(
                        text = "${summary.year} EDITION",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                    )
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(220.dp),
                contentAlignment = Alignment.Center
            ) {
                val ringColor = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.22f)
                val innerColor = MaterialTheme.colorScheme.secondary.copy(alpha = 0.28f)
                ComposeCanvas(modifier = Modifier.size(210.dp)) {
                    drawCircle(color = ringColor, radius = (size.minDimension / 2f) * pulse)
                    drawCircle(color = innerColor, radius = (size.minDimension / 3.1f) * (2f - pulse))
                }
                Box(
                    modifier = Modifier
                        .size(120.dp)
                        .graphicsLayer { rotationZ = rotation }
                        .clip(RoundedStarShape(sides = 8, curve = 0.14, rotation = 0f))
                        .background(MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "${summary.year}",
                        style = ExpTitleTypography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.graphicsLayer { rotationZ = -rotation }
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Your ${summary.year} Wrapped is here.",
                    style = ExpTitleTypography.displayMedium.copy(fontSize = 36.sp),
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
                Text(
                    text = "Swipe through your year in music — built from your listening sessions, streaks, and top tracks.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                )
            }
        }
    }
}

// Slide 2: Aggregate Counter Card
@Composable
private fun WrappedAggregateCounterPage(summary: WrappedSummary) {
    var revealed by remember(summary.year) { mutableStateOf(false) }
    LaunchedEffect(summary.year) {
        delay(100)
        revealed = true
    }

    val totalMinutes = (summary.totalDurationMs / 60000L).toInt().coerceAtLeast(0)
    val animatedMinutes by animateIntAsState(
        targetValue = if (revealed) totalMinutes else 0,
        animationSpec = tween(durationMillis = 1500, easing = FastOutSlowInEasing),
        label = "wrapped_minutes"
    )
    val animatedPlays by animateIntAsState(
        targetValue = if (revealed) summary.totalPlayCount else 0,
        animationSpec = tween(durationMillis = 1350, easing = FastOutSlowInEasing),
        label = "wrapped_plays"
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = rememberExpressiveCardShape(32),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "MINUTES LISTENED",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.78f)
                )
                Text(
                    text = "$animatedMinutes min",
                    style = ExpTitleTypography.displayMedium.copy(fontSize = 46.sp),
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
                Text(
                    text = if (summary.totalDurationMs > 0L) {
                        "That's ${formatListeningDurationLong(summary.totalDurationMs)} of pure sound in ${summary.year}."
                    } else {
                        "Start playing tracks in ${summary.year} to fill your Wrapped counter."
                    },
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.9f)
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            WrappedStatTile(
                label = "Total Plays",
                value = animatedPlays.toString(),
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.weight(1f)
            )
            WrappedStatTile(
                label = "Unique Tracks",
                value = summary.uniqueSongs.toString(),
                containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                modifier = Modifier.weight(1f)
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            WrappedStatTile(
                label = "Artists Explored",
                value = summary.uniqueArtists.toString(),
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            WrappedStatTile(
                label = "Active Days",
                value = "${summary.activeDays}d",
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

// Slide 3: Interactive Quiz & Reveal Card
@Composable
private fun WrappedArtistQuizPage(summary: WrappedSummary) {
    val topArtist = summary.topArtists.firstOrNull()
    val options = summary.quizArtistOptions
    var selectedGuess by rememberSaveable(summary.year) { mutableStateOf<String?>(null) }

    Card(
        modifier = Modifier.fillMaxSize(),
        shape = rememberExpressiveCardShape(32),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.secondaryContainer
            ) {
                Text(
                    text = "QUICK GUESS",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                )
            }

            Text(
                text = "Which artist ruled your ${summary.year}?",
                style = ExpTitleTypography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )

            if (topArtist == null || options.isEmpty()) {
                Text(
                    text = "Play more tracks to unlock your #1 artist quiz.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                AnimatedContent(
                    targetState = selectedGuess,
                    transitionSpec = {
                        (fadeIn(tween(650, easing = FastOutSlowInEasing)) +
                            scaleIn(initialScale = 0.96f, animationSpec = tween(650, easing = FastOutSlowInEasing)))
                            .togetherWith(fadeOut(tween(400, easing = FastOutSlowInEasing)))
                    },
                    label = "artist_quiz_reveal"
                ) { guess ->
                    if (guess == null) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            options.forEach { candidate ->
                                Surface(
                                    onClick = { selectedGuess = candidate },
                                    shape = RoundedCornerShape(22.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerLowest
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 18.dp, vertical = 18.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = candidate,
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        val isCorrect = guess == topArtist.artist
                        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            Card(
                                shape = rememberExpressiveCardShape(26),
                                colors = CardDefaults.cardColors(
                                    containerColor = if (isCorrect) {
                                        MaterialTheme.colorScheme.primaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.tertiaryContainer
                                    }
                                )
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(20.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = if (isCorrect) "Nailed it!" else "Plot twist — it was:",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = if (isCorrect) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onTertiaryContainer
                                    )
                                    Text(
                                        text = topArtist.artist,
                                        style = ExpTitleTypography.displayMedium.copy(fontSize = 32.sp),
                                        fontWeight = FontWeight.Bold,
                                        color = if (isCorrect) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onTertiaryContainer
                                    )
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.surfaceContainerLowest
                                    ) {
                                        Text(
                                            text = summary.topFanBadge,
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                        )
                                    }
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                WrappedStatTile(
                                    label = "Time Together",
                                    value = formatListeningDurationCompact(topArtist.totalDurationMs),
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                                    contentColor = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f)
                                )
                                WrappedStatTile(
                                    label = "Total Plays",
                                    value = "${topArtist.playCount}",
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                                    contentColor = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WrappedStatTile(
    label: String,
    value: String,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier,
        shape = rememberExpressiveCardShape(26),
        colors = CardDefaults.cardColors(containerColor = containerColor)
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = contentColor.copy(alpha = 0.8f)
            )
            Text(
                text = value,
                style = ExpTitleTypography.displayMedium.copy(fontSize = 28.sp),
                fontWeight = FontWeight.Bold,
                color = contentColor
            )
        }
    }
}

// Slide 4: #1 Track Spotlight + Auto-Preview
@Composable
private fun WrappedTopTrackPage(
    summary: WrappedSummary,
    onPlayTrack: (SongPlaybackSummary) -> Unit
) {
    val topSong = summary.topSongs.firstOrNull()
    val pulseTransition = rememberInfiniteTransition(label = "top_track_pulse")
    val artScale by pulseTransition.animateFloat(
        initialValue = 0.985f,
        targetValue = 1.02f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "art_breathing"
    )

    Card(
        modifier = Modifier.fillMaxSize(),
        shape = rememberExpressiveCardShape(32),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
    ) {
        if (topSong == null) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = "No top track recorded for ${summary.year} yet.",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(24.dp)
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.tertiaryContainer
                ) {
                    Text(
                        text = "YOUR #1 TRACK OF ${summary.year}",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    )
                }

                SmartImage(
                    model = topSong.albumArtUri,
                    contentDescription = topSong.title,
                    shape = RoundedCornerShape(32.dp),
                    modifier = Modifier
                        .size(210.dp)
                        .graphicsLayer {
                            scaleX = artScale
                            scaleY = artScale
                        }
                        .clip(RoundedCornerShape(32.dp))
                )

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = topSong.title,
                        style = ExpTitleTypography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = topSong.artist,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    WrappedStatTile(
                        label = "Plays",
                        value = "${topSong.playCount}",
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.weight(1f)
                    )
                    WrappedStatTile(
                        label = "Time Spent",
                        value = formatListeningDurationCompact(topSong.totalDurationMs),
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.weight(1f)
                    )
                }

                Button(
                    onClick = { onPlayTrack(topSong) },
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(imageVector = Icons.Rounded.PlayArrow, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Replay #1 Track")
                }
            }
        }
    }
}

private enum class WrappedRankTab(val label: String) {
    SONGS("Songs"),
    ARTISTS("Artists"),
    ALBUMS("Albums"),
    GENRES("Genres")
}

// Slide 5: Ranked List Card with category pills (Songs / Artists / Albums / Genres)
@Composable
private fun WrappedRankedListsPage(
    summary: WrappedSummary,
    onPlayTrack: (SongPlaybackSummary) -> Unit
) {
    var selectedTab by rememberSaveable { mutableStateOf(WrappedRankTab.SONGS) }

    Card(
        modifier = Modifier.fillMaxSize(),
        shape = rememberExpressiveCardShape(32),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = "Your Top Charts",
                style = ExpTitleTypography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )

            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(WrappedRankTab.entries) { tab ->
                    val isSelected = tab == selectedTab
                    FilterChip(
                        selected = isSelected,
                        onClick = { selectedTab = tab },
                        label = {
                            Text(
                                text = tab.label,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                            )
                        },
                        shape = CircleShape,
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primary,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLowest
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = isSelected,
                            borderColor = Color.Transparent,
                            selectedBorderColor = Color.Transparent
                        )
                    )
                }
            }

            AnimatedContent(
                targetState = selectedTab,
                transitionSpec = {
                    (fadeIn(tween(550, easing = FastOutSlowInEasing)) +
                        scaleIn(initialScale = 0.97f, animationSpec = tween(550, easing = FastOutSlowInEasing)))
                        .togetherWith(fadeOut(tween(350, easing = FastOutSlowInEasing)))
                },
                label = "wrapped_ranked_tab"
            ) { tab ->
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    when (tab) {
                        WrappedRankTab.SONGS -> {
                            val list = summary.topSongs.take(5)
                            val maxDur = list.maxOfOrNull { it.totalDurationMs }?.coerceAtLeast(1L) ?: 1L
                            list.forEachIndexed { idx, song ->
                                RankedBarItem(
                                    rank = idx + 1,
                                    title = song.title,
                                    subtitle = "${song.artist} · ${song.playCount} plays",
                                    durationMs = song.totalDurationMs,
                                    maxDurationMs = maxDur,
                                    artUri = song.albumArtUri,
                                    onClick = { onPlayTrack(song) }
                                )
                            }
                        }
                        WrappedRankTab.ARTISTS -> {
                            val list = summary.topArtists.take(5)
                            val maxDur = list.maxOfOrNull { it.totalDurationMs }?.coerceAtLeast(1L) ?: 1L
                            list.forEachIndexed { idx, artist ->
                                RankedBarItem(
                                    rank = idx + 1,
                                    title = artist.artist,
                                    subtitle = "${artist.playCount} plays · ${artist.uniqueSongs} tracks",
                                    durationMs = artist.totalDurationMs,
                                    maxDurationMs = maxDur
                                )
                            }
                        }
                        WrappedRankTab.ALBUMS -> {
                            val list = summary.topAlbums.take(5)
                            val maxDur = list.maxOfOrNull { it.totalDurationMs }?.coerceAtLeast(1L) ?: 1L
                            list.forEachIndexed { idx, album ->
                                RankedBarItem(
                                    rank = idx + 1,
                                    title = album.album,
                                    subtitle = "${album.playCount} plays · ${album.uniqueSongs} tracks",
                                    durationMs = album.totalDurationMs,
                                    maxDurationMs = maxDur,
                                    artUri = album.albumArtUri
                                )
                            }
                        }
                        WrappedRankTab.GENRES -> {
                            val list = summary.topGenres.take(5)
                            val maxDur = list.maxOfOrNull { it.totalDurationMs }?.coerceAtLeast(1L) ?: 1L
                            list.forEachIndexed { idx, genre ->
                                RankedBarItem(
                                    rank = idx + 1,
                                    title = genre.genre,
                                    subtitle = "${genre.playCount} plays · ${genre.uniqueArtists} artists",
                                    durationMs = genre.totalDurationMs,
                                    maxDurationMs = maxDur
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RankedBarItem(
    rank: Int,
    title: String,
    subtitle: String,
    durationMs: Long,
    maxDurationMs: Long,
    artUri: String? = null,
    onClick: (() -> Unit)? = null
) {
    var show by remember(title, rank) { mutableStateOf(false) }
    LaunchedEffect(title, rank) {
        delay(60)
        show = true
    }
    val fraction by animateFloatAsState(
        targetValue = if (show) (durationMs.toFloat() / maxDurationMs.toFloat()).coerceIn(0.08f, 1f) else 0f,
        animationSpec = tween(durationMillis = 950, delayMillis = rank * 60, easing = FastOutSlowInEasing),
        label = "ranked_bar_$rank"
    )

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = if (rank == 1) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f) else MaterialTheme.colorScheme.surfaceContainerLowest,
        modifier = if (onClick != null) {
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .clickable(onClick = onClick)
        } else {
            Modifier.fillMaxWidth()
        }
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = if (rank == 1) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.size(30.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = "$rank",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = if (rank == 1) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                }
                if (artUri != null) {
                    SmartImage(
                        model = artUri,
                        contentDescription = title,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(12.dp))
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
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
                Text(
                    text = formatListeningDurationCompact(durationMs),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            LinearProgressIndicator(
                progress = { fraction },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(CircleShape),
                color = if (rank == 1) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
                trackColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
            )
        }
    }
}

// Slide 6: Persona, Listening Age & Monthly Rhythm
@Composable
private fun WrappedPersonaAndRhythmPage(summary: WrappedSummary) {
    val maxMonthDuration = summary.monthlyTrend.maxOfOrNull { it.totalDurationMs }?.coerceAtLeast(1L) ?: 1L
    var animateTrend by remember(summary.year) { mutableStateOf(false) }
    LaunchedEffect(summary.year) {
        delay(100)
        animateTrend = true
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = rememberExpressiveCardShape(32),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)
        ) {
            Column(
                modifier = Modifier.padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "YOUR LISTENING PERSONA",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.78f)
                    )
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.tertiary
                    ) {
                        Text(
                            text = "Age ${summary.listeningAge}",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onTertiary,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                        )
                    }
                }
                Text(
                    text = summary.listeningPersonaTitle,
                    style = ExpTitleTypography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onTertiaryContainer
                )
                Text(
                    text = summary.listeningPersonaSubtitle,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.9f)
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            WrappedStatTile(
                label = "Peak Vibe",
                value = summary.peakTimeOfDayLabel,
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            WrappedStatTile(
                label = "Longest Streak",
                value = "${summary.longestStreakDays}d",
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = rememberExpressiveCardShape(28),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Monthly Rhythm",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    summary.peakMonthLabel?.let { peak ->
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Text(
                                text = "Peak: $peak",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(110.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.Bottom
                ) {
                    summary.monthlyTrend.forEachIndexed { index, entry ->
                        val targetFraction = (entry.totalDurationMs.toFloat() / maxMonthDuration.toFloat())
                            .coerceIn(0.06f, 1f)
                        val animatedFraction by animateFloatAsState(
                            targetValue = if (animateTrend) targetFraction else 0.06f,
                            animationSpec = tween(
                                durationMillis = 950,
                                delayMillis = index * 45,
                                easing = FastOutSlowInEasing
                            ),
                            label = "month_bar_$index"
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Bottom
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height((80.dp * animatedFraction).coerceAtLeast(8.dp))
                                    .clip(CircleShape)
                                    .background(
                                        if (entry.label == summary.peakMonthLabel) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.secondary.copy(alpha = 0.7f)
                                        }
                                    )
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = entry.label.take(1),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

// Slide 7: Consolidated Bento-Grid Summary & Share Card
@Composable
private fun WrappedBentoFinalePage(
    summary: WrappedSummary,
    isSavingPlaylist: Boolean,
    savedPlaylistId: String?,
    onSavePlaylist: () -> Unit,
    onSharePoster: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Bento Top Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Card(
                modifier = Modifier.weight(1.3f),
                shape = rememberExpressiveCardShape(26),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
            ) {
                Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "WRAPPED ${summary.year}",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.75f)
                    )
                    Text(
                        text = formatListeningDurationCompact(summary.totalDurationMs),
                        style = ExpTitleTypography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    Text(
                        text = "${summary.totalPlayCount} plays",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                    )
                }
            }
            Card(
                modifier = Modifier.weight(1f),
                shape = rememberExpressiveCardShape(26),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)
            ) {
                Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "AGE & BADGE",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.75f)
                    )
                    Text(
                        text = "${summary.listeningAge} yrs",
                        style = ExpTitleTypography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onTertiaryContainer
                    )
                    Text(
                        text = summary.topFanBadge,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        // Bento Middle: Top 3 Songs & Top 3 Artists side-by-side
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Card(
                modifier = Modifier.weight(1f),
                shape = rememberExpressiveCardShape(26),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Top Songs",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    summary.topSongs.take(3).forEachIndexed { idx, song ->
                        Text(
                            text = "${idx + 1}. ${song.title}",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            Card(
                modifier = Modifier.weight(1f),
                shape = rememberExpressiveCardShape(26),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Top Artists",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.secondary
                    )
                    summary.topArtists.take(3).forEachIndexed { idx, artist ->
                        Text(
                            text = "${idx + 1}. ${artist.artist}",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        // Persona Bento Strip
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = rememberExpressiveCardShape(24),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = summary.listeningPersonaTitle,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                    Text(
                        text = "Peak: ${summary.peakTimeOfDayLabel} · Streak: ${summary.longestStreakDays}d",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f)
                    )
                }
            }
        }

        Button(
            onClick = onSavePlaylist,
            enabled = summary.topSongs.isNotEmpty() && !isSavingPlaylist,
            shape = CircleShape,
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(
                imageVector = if (savedPlaylistId != null) Icons.Rounded.Check else Icons.Rounded.Add,
                contentDescription = null
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                when {
                    savedPlaylistId != null -> "Saved Top Songs Playlist"
                    isSavingPlaylist -> "Creating Playlist…"
                    else -> "Your Top Songs ${summary.year} Playlist"
                }
            )
        }

        FilledTonalButton(
            onClick = onSharePoster,
            enabled = summary.totalPlayCount > 0,
            shape = CircleShape,
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(imageVector = Icons.Rounded.Share, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text("Share Bento Poster")
        }
    }
}

private suspend fun shareWrappedPoster(
    context: Context,
    summary: WrappedSummary,
    bgArgb: Int,
    cardArgb: Int,
    onCardArgb: Int,
    secondaryCardArgb: Int,
    onSecondaryCardArgb: Int,
    tertiaryCardArgb: Int,
    onTertiaryCardArgb: Int
) {
    val uri = withContext(Dispatchers.IO) {
        val width = 1080
        val height = 1920
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(bgArgb)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        // Hero rounded card
        paint.color = cardArgb
        canvas.drawRoundRect(RectF(64f, 96f, width - 64f, 470f), 64f, 64f, paint)

        paint.color = onCardArgb
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        paint.textSize = 42f
        canvas.drawText("PIXELMUSIC WRAPPED · ${summary.year}", 116f, 184f, paint)

        paint.textSize = 96f
        val mins = (summary.totalDurationMs / 60000L).toInt()
        canvas.drawText("$mins min listened", 116f, 312f, paint)

        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        paint.textSize = 36f
        canvas.drawText(
            "${summary.totalPlayCount} plays · ${summary.uniqueSongs} tracks · ${summary.topFanBadge}",
            116f,
            396f,
            paint
        )

        // Persona + Listening Age rounded card
        paint.color = tertiaryCardArgb
        canvas.drawRoundRect(RectF(64f, 510f, width - 64f, 770f), 64f, 64f, paint)

        paint.color = onTertiaryCardArgb
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        paint.textSize = 36f
        canvas.drawText("LISTENING PERSONA · AGE ${summary.listeningAge}", 116f, 588f, paint)
        paint.textSize = 56f
        canvas.drawText(summary.listeningPersonaTitle, 116f, 672f, paint)
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        paint.textSize = 34f
        canvas.drawText("Peak vibe: ${summary.peakTimeOfDayLabel} · Longest streak: ${summary.longestStreakDays}d", 116f, 730f, paint)

        // Top 5 songs rounded card
        paint.color = secondaryCardArgb
        canvas.drawRoundRect(RectF(64f, 810f, width - 64f, 1460f), 64f, 64f, paint)

        paint.color = onSecondaryCardArgb
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        paint.textSize = 44f
        canvas.drawText("TOP SONGS", 116f, 896f, paint)

        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        paint.textSize = 38f
        summary.topSongs.take(5).forEachIndexed { index, song ->
            val y = 980f + index * 90f
            val line = "${index + 1}. ${song.title.take(30)} — ${song.artist.take(20)}"
            canvas.drawText(line, 116f, y, paint)
        }

        // Top artists rounded card
        paint.color = cardArgb
        canvas.drawRoundRect(RectF(64f, 1500f, width - 64f, 1824f), 64f, 64f, paint)

        paint.color = onCardArgb
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        paint.textSize = 42f
        canvas.drawText("TOP ARTISTS", 116f, 1580f, paint)

        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        paint.textSize = 36f
        val artistLine = summary.topArtists.take(3).mapIndexed { i, a -> "#${i + 1} ${a.artist}" }.joinToString("   ·   ")
        canvas.drawText(artistLine.ifBlank { "Keep listening to unlock top artists" }, 116f, 1664f, paint)
        canvas.drawText("PixelMusic · YouTube Music Edition", 116f, 1756f, paint)

        val outFile = File(context.cacheDir, "pixelmusic_wrapped_${summary.year}.png")
        FileOutputStream(outFile).use { stream ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
        }
        bitmap.recycle()
        FileProvider.getUriForFile(context, "${context.packageName}.provider", outFile)
    }

    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "image/png"
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_TEXT, "My PixelMusic Wrapped ${summary.year}")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, "Share PixelMusic Wrapped"))
}
