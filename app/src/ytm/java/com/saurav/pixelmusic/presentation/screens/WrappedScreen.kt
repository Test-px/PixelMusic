@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalFoundationApi::class)

package com.saurav.pixelmusic.presentation.screens

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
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
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.saurav.pixelmusic.R
import com.saurav.pixelmusic.data.stats.PlaybackStatsRepository.SongPlaybackSummary
import com.saurav.pixelmusic.data.stats.PlaybackStatsRepository.WrappedSummary
import com.saurav.pixelmusic.presentation.components.ExpressiveGroupedCardSpacing
import com.saurav.pixelmusic.presentation.components.SmartImage
import com.saurav.pixelmusic.presentation.components.expressiveGroupedCardShape
import com.saurav.pixelmusic.presentation.navigation.Screen
import com.saurav.pixelmusic.presentation.navigation.navigateSafely
import com.saurav.pixelmusic.presentation.viewmodel.PlayerViewModel
import com.saurav.pixelmusic.presentation.viewmodel.WrappedViewModel
import com.saurav.pixelmusic.ui.theme.FontSettings
import com.saurav.pixelmusic.utils.CustomFontManager
import com.saurav.pixelmusic.utils.formatListeningDurationCompact
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlin.math.PI
import kotlin.math.absoluteValue
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class WrappedSlide(val headerTitle: String) {
    INTRO("Intro"),
    MINUTES("Minutes listened"),
    TOP_SONG("Top song"),
    TOP_SONGS("Top songs"),
    TOP_ARTISTS("Top artists"),
    TOP_ALBUMS("Top albums"),
    GENRES("Genres"),
    CLOCK("Listening clock"),
    HABITS("Habits"),
    PERSONALITY("Listening personality"),
    SUMMARY("Summary")
}

private data class SlidePalette(
    val background: Color,
    val onBackground: Color,
    val pillBg: Color,
    val onPill: Color,
    val cardBg: Color,
    val onCard: Color,
    val accent: Color,
    val blobColor: Color
)

@Composable
private fun slidePaletteFor(slide: WrappedSlide): SlidePalette {
    val cs = MaterialTheme.colorScheme
    return when (slide) {
        WrappedSlide.INTRO -> SlidePalette(
            background = Color(0xFFB7C472),
            onBackground = Color(0xFF1F2705),
            pillBg = Color(0xFF2E380B),
            onPill = Color(0xFFE9F5A6),
            cardBg = Color(0xFF2E380B),
            onCard = Color(0xFFE9F5A6),
            accent = Color(0xFF2E380B),
            blobColor = Color(0xFF9EAD56).copy(alpha = 0.55f)
        )
        WrappedSlide.MINUTES -> SlidePalette(
            background = Color(0xFF1F4D3F),
            onBackground = Color(0xFFCFF4E4),
            pillBg = Color(0xFFCFF4E4),
            onPill = Color(0xFF0E3328),
            cardBg = Color(0xFF2C6050),
            onCard = Color(0xFFCFF4E4),
            accent = Color(0xFFA8E6CE),
            blobColor = Color(0xFF2B6150).copy(alpha = 0.6f)
        )
        WrappedSlide.TOP_SONG -> SlidePalette(
            background = Color(0xFFE9E9DF),
            onBackground = Color(0xFF1E2216),
            pillBg = Color(0xFF474E31),
            onPill = Color(0xFFF3F4E7),
            cardBg = Color(0xFF474E31),
            onCard = Color(0xFFF3F4E7),
            accent = Color(0xFF474E31),
            blobColor = Color(0xFFD9DBD0).copy(alpha = 0.7f)
        )
        WrappedSlide.TOP_SONGS -> SlidePalette(
            background = Color(0xFF4C5910),
            onBackground = Color(0xFFF3F8C8),
            pillBg = Color(0xFFDDE88E),
            onPill = Color(0xFF222A04),
            cardBg = Color(0xFFDDE88E),
            onCard = Color(0xFF222A04),
            accent = Color(0xFFDDE88E),
            blobColor = Color(0xFF5D6C17).copy(alpha = 0.6f)
        )
        WrappedSlide.TOP_ARTISTS -> SlidePalette(
            background = Color(0xFFC8CCB1),
            onBackground = Color(0xFF1E2211),
            pillBg = Color(0xFF4B5233),
            onPill = Color(0xFFF2F5DE),
            cardBg = Color(0xFF3E4528),
            onCard = Color(0xFFF2F5DE),
            accent = Color(0xFF1F240D),
            blobColor = Color(0xFFB7BCA0).copy(alpha = 0.6f)
        )
        WrappedSlide.TOP_ALBUMS -> SlidePalette(
            background = Color(0xFF555E3D),
            onBackground = Color(0xFFF4F6E6),
            pillBg = Color(0xFFD9E3B2),
            onPill = Color(0xFF242B12),
            cardBg = Color(0xFF3A4227),
            onCard = Color(0xFFF4F6E6),
            accent = Color(0xFFD9E3B2),
            blobColor = Color(0xFF67724B).copy(alpha = 0.55f)
        )
        WrappedSlide.GENRES -> SlidePalette(
            background = Color(0xFF9AD3C0),
            onBackground = Color(0xFF0A2E24),
            pillBg = Color(0xFF0E3A2D),
            onPill = Color(0xFFCFF5E7),
            cardBg = Color(0xFF0E3A2D),
            onCard = Color(0xFFCFF5E7),
            accent = Color(0xFF0E3A2D),
            blobColor = Color(0xFF81C2AC).copy(alpha = 0.55f)
        )
        WrappedSlide.CLOCK -> SlidePalette(
            background = Color(0xFF3A3C2E),
            onBackground = Color(0xFFF1F2E4),
            pillBg = Color(0xFF4B4E3C),
            onPill = Color(0xFFF1F2E4),
            cardBg = Color(0xFF535643),
            onCard = Color(0xFFF1F2E4),
            accent = Color(0xFFF1F2E4),
            blobColor = Color(0xFF4B4E3C).copy(alpha = 0.5f)
        )
        WrappedSlide.HABITS -> SlidePalette(
            background = Color(0xFF49580B),
            onBackground = Color(0xFFF2F7C5),
            pillBg = Color(0xFFDCE88B),
            onPill = Color(0xFF212902),
            cardBg = Color(0xFF596A13),
            onCard = Color(0xFFF2F7C5),
            accent = Color(0xFFDCE88B),
            blobColor = Color(0xFF5B6E10).copy(alpha = 0.55f)
        )
        WrappedSlide.PERSONALITY -> SlidePalette(
            background = Color(0xFF5A5D3B),
            onBackground = Color(0xFFF5F6E4),
            pillBg = Color(0xFF6F734B),
            onPill = Color(0xFFF5F6E4),
            cardBg = Color(0xFFE7E8CC),
            onCard = Color(0xFF282B13),
            accent = Color(0xFFE7E8CC),
            blobColor = Color(0xFF6A6D47).copy(alpha = 0.55f)
        )
        WrappedSlide.SUMMARY -> SlidePalette(
            background = lerp(Color(0xFFE8E9DC), cs.surface, 0.12f),
            onBackground = Color(0xFF1F2217),
            pillBg = Color(0xFF2C2F23),
            onPill = Color(0xFFF4F5E8),
            cardBg = Color(0xFF2C2F23),
            onCard = Color(0xFFF4F5E8),
            accent = Color(0xFF3E4528),
            blobColor = Color(0xFFD7D9CA).copy(alpha = 0.7f)
        )
    }
}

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
    val slides = WrappedSlide.entries
    val pagerState = rememberPagerState(pageCount = { slides.size })

    LaunchedEffect(initialYear) {
        wrappedViewModel.load(initialYear)
    }

    // Release isolated background ExoPlayer cleanly when leaving Wrapped
    DisposableEffect(Unit) {
        onDispose {
            wrappedViewModel.releasePreviewPlayer()
        }
    }

    // Continuous shuffled soundtrack of most-listened & recently played tracks with smooth crossfades
    // Completely isolated from MiniPlayer and Now Playing screen!
    LaunchedEffect(uiState.summary?.year) {
        val summary = uiState.summary ?: return@LaunchedEffect
        wrappedViewModel.startWrappedSoundtrack(summary)
    }

    LaunchedEffect(pagerState.currentPage) {
        if (uiState.summary != null && pagerState.currentPage > 0) {
            wrappedViewModel.onWrappedPageBrowsed()
        }
    }

    val currentSlide = slides[pagerState.currentPage]
    val palette = slidePaletteFor(currentSlide)
    val animatedBg by animateColorAsState(
        targetValue = palette.background,
        animationSpec = tween(durationMillis = 480, easing = FastOutSlowInEasing),
        label = "wrapped_bg"
    )
    val animatedOnBg by animateColorAsState(
        targetValue = palette.onBackground,
        animationSpec = tween(durationMillis = 420, easing = FastOutSlowInEasing),
        label = "wrapped_on_bg"
    )
    val animatedBlobColor by animateColorAsState(
        targetValue = palette.blobColor,
        animationSpec = tween(durationMillis = 520, easing = FastOutSlowInEasing),
        label = "wrapped_blob_color"
    )
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(animatedBg)
    ) {
        // Isolated rotating official Material 3 Expressive corner shapes so pager never recomposes per frame
        WrappedDecorativeBlobs(blobColor = animatedBlobColor)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = statusBarTop + 10.dp, bottom = navBarBottom + 14.dp)
        ) {
            // Top Story Progress Indicators
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                slides.forEachIndexed { idx, _ ->
                    val filled = idx <= pagerState.currentPage
                    val frac by animateFloatAsState(
                        targetValue = if (filled) 1f else 0f,
                        animationSpec = tween(durationMillis = 650, easing = FastOutSlowInEasing),
                        label = "story_bar_$idx"
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(if (idx == pagerState.currentPage) 4.dp else 3.dp)
                            .clip(CircleShape)
                            .background(animatedOnBg.copy(alpha = 0.22f))
                            .clickable {
                                scope.launch {
                                    pagerState.animateScrollToPage(
                                        page = idx,
                                        animationSpec = tween(durationMillis = 560, easing = FastOutSlowInEasing)
                                    )
                                }
                            }
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(frac)
                                .fillMaxHeight()
                                .clip(CircleShape)
                                .background(animatedOnBg)
                        )
                    }
                }
            }

            // Top Chrome Bar: Slide Title + Pause/Play + Share + Close
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                AnimatedContent(
                    targetState = currentSlide.headerTitle,
                    transitionSpec = {
                        fadeIn(tween(450, easing = FastOutSlowInEasing))
                            .togetherWith(fadeOut(tween(300, easing = FastOutSlowInEasing)))
                    },
                    label = "slide_header"
                ) { title ->
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.onBackground
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (uiState.activeHighlightSongId != null) {
                        IconButton(onClick = { wrappedViewModel.toggleAudioPause() }) {
                            Icon(
                                painter = painterResource(
                                    if (uiState.isAudioPaused) R.drawable.rounded_play_arrow_24
                                    else R.drawable.rounded_pause_24
                                ),
                                contentDescription = if (uiState.isAudioPaused) "Play preview" else "Pause preview",
                                tint = palette.onBackground,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                    uiState.summary?.let { summary ->
                        if (summary.totalPlayCount > 0) {
                            IconButton(
                                onClick = {
                                    scope.launch {
                                        shareWrappedPoster(
                                            context = context,
                                            summary = summary,
                                            bgArgb = palette.background.toArgb(),
                                            cardArgb = palette.cardBg.toArgb(),
                                            onCardArgb = palette.onCard.toArgb(),
                                            textArgb = palette.onBackground.toArgb()
                                        )
                                    }
                                }
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Share,
                                    contentDescription = "Share",
                                    tint = palette.onBackground,
                                    modifier = Modifier.size(21.dp)
                                )
                            }
                        }
                    }
                    IconButton(onClick = { navController.popBackStack() }) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Close",
                            tint = palette.onBackground,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }

            // Full-bleed Story Pager
            if (uiState.isLoading || uiState.summary == null) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    ContainedLoadingIndicator()
                }
            } else {
                val summary = uiState.summary!!
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .pointerInput(slides.size) {
                            detectTapGestures { offset ->
                                if (slides[pagerState.currentPage] == WrappedSlide.SUMMARY) return@detectTapGestures
                                val widthPx = size.width.toFloat()
                                if (widthPx <= 0f) return@detectTapGestures
                                when {
                                    offset.x < widthPx * 0.25f && pagerState.currentPage > 0 -> {
                                        scope.launch {
                                            pagerState.animateScrollToPage(
                                                pagerState.currentPage - 1,
                                                animationSpec = tween(520, easing = FastOutSlowInEasing)
                                            )
                                        }
                                    }
                                    offset.x > widthPx * 0.75f && pagerState.currentPage < slides.lastIndex -> {
                                        scope.launch {
                                            pagerState.animateScrollToPage(
                                                pagerState.currentPage + 1,
                                                animationSpec = tween(520, easing = FastOutSlowInEasing)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                ) {
                    HorizontalPager(
                        state = pagerState,
                        beyondViewportPageCount = 1,
                        modifier = Modifier.fillMaxSize()
                    ) { pageIndex ->
                        val slide = slides[pageIndex]
                        val p = slidePaletteFor(slide)
                        val isActive = pagerState.currentPage == pageIndex
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    val pageOffset = ((pagerState.currentPage - pageIndex) + pagerState.currentPageOffsetFraction)
                                        .absoluteValue
                                        .coerceIn(0f, 1f)
                                    val scaleFactor = 1f - (0.05f * pageOffset)
                                    scaleX = scaleFactor
                                    scaleY = scaleFactor
                                    alpha = 1f - (0.35f * pageOffset)
                                }
                        ) {
                            when (slide) {
                                WrappedSlide.INTRO -> IntroStorySlide(summary, p, isActive)
                                WrappedSlide.MINUTES -> MinutesStorySlide(summary, p, isActive)
                                WrappedSlide.TOP_SONG -> TopSongStorySlide(summary, p, isActive)
                                WrappedSlide.TOP_SONGS -> TopSongsStorySlide(summary, p, isActive)
                                WrappedSlide.TOP_ARTISTS -> TopArtistsStorySlide(summary, p, isActive)
                                WrappedSlide.TOP_ALBUMS -> TopAlbumsStorySlide(summary, p, isActive)
                                WrappedSlide.GENRES -> GenresStorySlide(summary, p, isActive)
                                WrappedSlide.CLOCK -> ListeningClockStorySlide(summary, p, isActive)
                                WrappedSlide.HABITS -> HabitsStorySlide(summary, p, isActive)
                                WrappedSlide.PERSONALITY -> PersonalityStorySlide(summary, p, isActive)
                                WrappedSlide.SUMMARY -> SummaryStorySlide(
                                    summary = summary,
                                    palette = p,
                                    isActive = isActive,
                                    isSavingPlaylist = uiState.isSavingPlaylist,
                                    savedPlaylistId = uiState.savedPlaylistId,
                                    onReplay = {
                                        scope.launch {
                                            pagerState.animateScrollToPage(
                                                page = 0,
                                                animationSpec = tween(720, easing = FastOutSlowInEasing)
                                            )
                                        }
                                    },
                                    onSaveImage = {
                                        scope.launch {
                                            saveWrappedPosterToPictures(
                                                context = context,
                                                summary = summary,
                                                bgArgb = p.background.toArgb(),
                                                cardArgb = p.cardBg.toArgb(),
                                                onCardArgb = p.onCard.toArgb(),
                                                textArgb = p.onBackground.toArgb()
                                            )
                                        }
                                    },
                                    onShare = {
                                        scope.launch {
                                            shareWrappedPoster(
                                                context = context,
                                                summary = summary,
                                                bgArgb = p.background.toArgb(),
                                                cardArgb = p.cardBg.toArgb(),
                                                onCardArgb = p.onCard.toArgb(),
                                                textArgb = p.onBackground.toArgb()
                                            )
                                        }
                                    },
                                    onSavePlaylist = {
                                        wrappedViewModel.saveWrappedPlaylist { createdId ->
                                            if (createdId != null) {
                                                navController.navigateSafely(Screen.PlaylistDetail.createRoute(createdId))
                                            }
                                        }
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

private fun Modifier.wrappedCardFill(
    fillColor: Color,
    progressProvider: () -> Float
): Modifier = drawWithCache {
    val fillPath = Path()
    val maxRadiusPx = 22.dp.toPx()
    onDrawBehind {
        val fraction = progressProvider().coerceIn(0f, 1f)
        if (fraction > 0f) {
            val fillWidth = size.width * fraction
            val rightRadius = minOf(maxRadiusPx, size.height / 2f, fillWidth / 2f)
            val rightCorner = CornerRadius(rightRadius, rightRadius)
            fillPath.reset()
            fillPath.addRoundRect(
                RoundRect(
                    left = 0f,
                    top = 0f,
                    right = fillWidth,
                    bottom = size.height,
                    topLeftCornerRadius = CornerRadius.Zero,
                    bottomLeftCornerRadius = CornerRadius.Zero,
                    topRightCornerRadius = rightCorner,
                    bottomRightCornerRadius = rightCorner
                )
            )
            drawPath(path = fillPath, color = fillColor)
        }
    }
}

@Composable
private fun WrappedDecorativeBlobs(blobColor: Color) {
    val topBlobShape = MaterialShapes.Cookie9Sided.toShape()
    val bottomBlobShape = MaterialShapes.Cookie12Sided.toShape()
    val blobTransition = rememberInfiniteTransition(label = "wrapped_blobs")
    val blobRotation = blobTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 42000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "blob_rot"
    )
    Box(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .offset(x = 70.dp, y = (-40).dp)
                .size(216.dp)
                .graphicsLayer { rotationZ = blobRotation.value }
                .clip(topBlobShape)
                .background(blobColor)
        )
        Box(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .offset(x = (-75).dp, y = 60.dp)
                .size(236.dp)
                .graphicsLayer { rotationZ = -blobRotation.value * 0.7f }
                .clip(bottomBlobShape)
                .background(blobColor)
        )
    }
}

@Composable
private fun StoryBadgePill(text: String, palette: SlidePalette) {
    Surface(
        shape = CircleShape,
        color = palette.pillBg
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = palette.onPill,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 7.dp)
        )
    }
}

@Composable
private fun IntroStorySlide(summary: WrappedSummary, palette: SlidePalette, isActive: Boolean) {
    var visible by remember(summary.year) { mutableStateOf(false) }
    LaunchedEffect(isActive, summary.year) {
        if (isActive) {
            visible = false
            delay(45)
            visible = true
        } else {
            visible = false
        }
    }
    val scale = animateFloatAsState(
        targetValue = if (visible) 1f else 0.72f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow),
        label = "intro_blob_scale"
    )
    val rotation = animateFloatAsState(
        targetValue = if (visible) 0f else -14f,
        animationSpec = tween(durationMillis = 900, easing = FastOutSlowInEasing),
        label = "intro_blob_rot"
    )
    val badgeShape = MaterialShapes.Cookie9Sided.toShape()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(tween(420, easing = FastOutSlowInEasing)) +
                slideInVertically(initialOffsetY = { -it / 2 }, animationSpec = tween(480, easing = FastOutSlowInEasing))
        ) {
            StoryBadgePill("✦ PixelWrapped", palette)
        }
        Spacer(modifier = Modifier.height(28.dp))
        Box(
            modifier = Modifier
                .size(216.dp)
                .graphicsLayer {
                    scaleX = scale.value
                    scaleY = scale.value
                    rotationZ = rotation.value
                }
                .clip(badgeShape)
                .background(palette.cardBg),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "${summary.year}",
                style = MaterialTheme.typography.displayLarge.copy(fontSize = 54.sp, lineHeight = 58.sp),
                fontWeight = FontWeight.ExtraBold,
                color = palette.onCard
            )
        }
        Spacer(modifier = Modifier.height(34.dp))
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(tween(550, delayMillis = 160, easing = FastOutSlowInEasing)) +
                slideInVertically(initialOffsetY = { it / 2 }, animationSpec = tween(600, delayMillis = 160, easing = FastOutSlowInEasing))
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = "Your ${summary.year} in\nmusic",
                    style = MaterialTheme.typography.displayMedium.copy(fontSize = 36.sp, lineHeight = 42.sp),
                    fontWeight = FontWeight.Bold,
                    color = palette.onBackground,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "So far — the story is still being written.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = palette.onBackground.copy(alpha = 0.8f),
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

@Composable
private fun MinutesStorySlide(summary: WrappedSummary, palette: SlidePalette, isActive: Boolean) {
    var revealed by remember(summary.year) { mutableStateOf(false) }
    LaunchedEffect(isActive, summary.year) {
        if (isActive) {
            revealed = false
            delay(50)
            revealed = true
        } else {
            revealed = false
        }
    }
    val totalMinutes = (summary.totalDurationMs / 60000L).toInt().coerceAtLeast(0)
    val animatedMinutes by animateIntAsState(
        targetValue = if (revealed) totalMinutes else 0,
        animationSpec = tween(1400, easing = FastOutSlowInEasing),
        label = "minutes_tick"
    )
    val daysOfMusic = summary.totalDurationMs / 86_400_000.0
    val minPerDay = if (summary.activeDays > 0) (totalMinutes / summary.activeDays).coerceAtLeast(1) else 0
    val maxMonthMs = summary.monthlyTrend.maxOfOrNull { it.totalDurationMs }?.coerceAtLeast(1L) ?: 1L

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 26.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Spacer(modifier = Modifier.height(32.dp))
            StoryBadgePill("You listened for", palette)
            Text(
                text = "$animatedMinutes",
                style = MaterialTheme.typography.displayLarge.copy(fontSize = 82.sp, lineHeight = 86.sp),
                fontWeight = FontWeight.ExtraBold,
                color = palette.onBackground
            )
            Text(
                text = "minutes",
                style = MaterialTheme.typography.headlineMedium.copy(fontSize = 32.sp, lineHeight = 36.sp),
                fontWeight = FontWeight.Bold,
                color = palette.onBackground.copy(alpha = 0.9f)
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(shape = CircleShape, color = palette.cardBg) {
                    Text(
                        text = String.format(Locale.US, "≈ %.1f days of music", daysOfMusic),
                        style = MaterialTheme.typography.labelLarge,
                        color = palette.onCard,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                    )
                }
                Surface(shape = CircleShape, color = palette.cardBg) {
                    Text(
                        text = "$minPerDay min a day",
                        style = MaterialTheme.typography.labelLarge,
                        color = palette.onCard,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                    )
                }
            }
        }

        // 12-month animated pill bars at bottom
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(130.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Bottom
            ) {
                summary.monthlyTrend.forEachIndexed { idx, entry ->
                    val target = (entry.totalDurationMs.toFloat() / maxMonthMs.toFloat()).coerceIn(0.05f, 1f)
                    val animFrac by animateFloatAsState(
                        targetValue = if (revealed) target else 0.05f,
                        animationSpec = tween(1000, delayMillis = idx * 45, easing = FastOutSlowInEasing),
                        label = "min_month_$idx"
                    )
                    val isPeak = entry.label == summary.peakMonthLabel && entry.totalDurationMs > 0L
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(animFrac)
                            .clip(CircleShape)
                            .background(
                                if (isPeak) palette.onBackground else palette.onBackground.copy(alpha = 0.30f)
                            )
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Jan", style = MaterialTheme.typography.labelMedium, color = palette.onBackground.copy(alpha = 0.7f))
                Text(
                    text = summary.peakMonthLabel?.let { "Peak: $it" } ?: "",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = palette.onBackground
                )
                Text("Dec", style = MaterialTheme.typography.labelMedium, color = palette.onBackground.copy(alpha = 0.7f))
            }
        }
    }
}

@Composable
private fun TopSongStorySlide(summary: WrappedSummary, palette: SlidePalette, isActive: Boolean) {
    val topSong = summary.topSongs.firstOrNull()
    var revealed by remember(summary.year) { mutableStateOf(false) }
    LaunchedEffect(isActive, summary.year) {
        if (isActive) {
            revealed = false
            delay(45)
            revealed = true
        } else {
            revealed = false
        }
    }
    val entryScale = animateFloatAsState(
        targetValue = if (revealed) 1f else 0.78f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow),
        label = "top_song_entry"
    )
    val artShape = MaterialShapes.Cookie12Sided.toShape()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        AnimatedVisibility(
            visible = revealed,
            enter = fadeIn(tween(420, easing = FastOutSlowInEasing))
        ) {
            StoryBadgePill("Your song of ${summary.year}", palette)
        }
        Spacer(modifier = Modifier.height(28.dp))
        if (topSong == null) {
            Text(
                text = "No tracks logged yet.",
                style = MaterialTheme.typography.titleLarge,
                color = palette.onBackground
            )
        } else {
            SmartImage(
                model = topSong.albumArtUri,
                contentDescription = topSong.title,
                shape = artShape,
                modifier = Modifier
                    .size(234.dp)
                    .graphicsLayer {
                        scaleX = entryScale.value
                        scaleY = entryScale.value
                    }
                    .clip(artShape)
            )
            Spacer(modifier = Modifier.height(28.dp))
            AnimatedVisibility(
                visible = revealed,
                enter = fadeIn(tween(550, delayMillis = 140, easing = FastOutSlowInEasing)) +
                    slideInVertically(initialOffsetY = { it / 2 }, animationSpec = tween(580, delayMillis = 140, easing = FastOutSlowInEasing))
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = topSong.title,
                        style = MaterialTheme.typography.displayMedium.copy(fontSize = 32.sp, lineHeight = 36.sp),
                        fontWeight = FontWeight.ExtraBold,
                        color = palette.onBackground,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = topSong.artist,
                        style = MaterialTheme.typography.titleMedium,
                        color = palette.onBackground.copy(alpha = 0.78f),
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(22.dp))
                    Surface(shape = CircleShape, color = palette.cardBg) {
                        Text(
                            text = "${topSong.playCount} plays · ${formatListeningDurationCompact(topSong.totalDurationMs)}",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = palette.onCard,
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 9.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TopSongsStorySlide(summary: WrappedSummary, palette: SlidePalette, isActive: Boolean) {
    var visible by remember(summary.year) { mutableStateOf(false) }
    LaunchedEffect(isActive, summary.year) {
        if (isActive) {
            visible = false
            delay(45)
            visible = true
        } else {
            visible = false
        }
    }
    val topSongs = remember(summary.topSongs) { summary.topSongs.take(5) }
    val maxDuration = remember(topSongs) { topSongs.maxOfOrNull { it.totalDurationMs }?.coerceAtLeast(1L) ?: 1L }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        StoryBadgePill("Top songs", palette)
        Text(
            text = "The songs you\ncouldn't skip",
            style = MaterialTheme.typography.displayMedium.copy(fontSize = 36.sp, lineHeight = 40.sp),
            fontWeight = FontWeight.ExtraBold,
            color = palette.onBackground
        )
        Spacer(modifier = Modifier.height(4.dp))
        Column(verticalArrangement = Arrangement.spacedBy(ExpressiveGroupedCardSpacing)) {
            topSongs.forEachIndexed { idx, song ->
                val isFirst = idx == 0
                val targetFill = (song.totalDurationMs.toFloat() / maxDuration.toFloat()).coerceIn(0.12f, 1f)
                val animatedFill = animateFloatAsState(
                    targetValue = if (visible) targetFill else 0f,
                    animationSpec = tween(durationMillis = 850, delayMillis = idx * 90, easing = FastOutSlowInEasing),
                    label = "top_song_fill_$idx"
                )
                AnimatedVisibility(
                    visible = visible,
                    enter = fadeIn(tween(520, delayMillis = idx * 85, easing = FastOutSlowInEasing)) +
                        slideInVertically(
                            initialOffsetY = { it / 3 },
                            animationSpec = tween(580, delayMillis = idx * 85, easing = FastOutSlowInEasing)
                        )
                ) {
                    Surface(
                        shape = expressiveGroupedCardShape(idx, topSongs.size),
                        color = palette.onBackground.copy(alpha = 0.08f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .wrappedCardFill(
                                    fillColor = if (isFirst) palette.cardBg else palette.onBackground.copy(alpha = 0.14f)
                                ) { animatedFill.value }
                                .padding(horizontal = 16.dp, vertical = 13.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Text(
                                text = "${idx + 1}",
                                style = MaterialTheme.typography.headlineSmall.copy(fontSize = 24.sp),
                                fontWeight = FontWeight.ExtraBold,
                                color = if (isFirst) palette.onCard else palette.onBackground.copy(alpha = 0.88f),
                                modifier = Modifier.width(24.dp)
                            )
                            SmartImage(
                                model = song.albumArtUri,
                                contentDescription = song.title,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .size(50.dp)
                                    .clip(RoundedCornerShape(14.dp))
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = song.title,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isFirst) palette.onCard else palette.onBackground,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = song.artist,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (isFirst) palette.onCard.copy(alpha = 0.78f) else palette.onBackground.copy(alpha = 0.76f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Text(
                                text = "${song.playCount}×",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = if (isFirst) palette.onCard else palette.onBackground.copy(alpha = 0.88f)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TopArtistsStorySlide(summary: WrappedSummary, palette: SlidePalette, isActive: Boolean) {
    var visible by remember(summary.year) { mutableStateOf(false) }
    LaunchedEffect(isActive, summary.year) {
        if (isActive) {
            visible = false
            delay(45)
            visible = true
        } else {
            visible = false
        }
    }
    val topArtist = summary.topArtists.firstOrNull()
    val otherArtists = remember(summary.topArtists) { summary.topArtists.drop(1).take(4) }
    val maxDuration = remember(summary.topArtists) {
        summary.topArtists.maxOfOrNull { it.totalDurationMs }?.coerceAtLeast(1L) ?: 1L
    }
    val topArtistArt = remember(summary) {
        val name = topArtist?.artist
        summary.topSongs.firstOrNull {
            name != null && it.artist.contains(name, ignoreCase = true)
        }?.albumArtUri ?: summary.topSongs.firstOrNull()?.albumArtUri
    }
    val heroScale = animateFloatAsState(
        targetValue = if (visible) 1f else 0.8f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow),
        label = "top_artist_hero"
    )
    val artistHeroShape = MaterialShapes.Cookie9Sided.toShape()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 22.dp),
        verticalArrangement = Arrangement.Center
    ) {
        StoryBadgePill("Your top artist", palette)
        Spacer(modifier = Modifier.height(22.dp))
        if (topArtist != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                SmartImage(
                    model = topArtistArt,
                    contentDescription = topArtist.artist,
                    shape = artistHeroShape,
                    modifier = Modifier
                        .size(128.dp)
                        .graphicsLayer {
                            scaleX = heroScale.value
                            scaleY = heroScale.value
                        }
                        .clip(artistHeroShape)
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = topArtist.artist,
                        style = MaterialTheme.typography.displayMedium.copy(fontSize = 32.sp, lineHeight = 36.sp),
                        fontWeight = FontWeight.ExtraBold,
                        color = palette.onBackground,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${formatListeningDurationCompact(topArtist.totalDurationMs)} · ${topArtist.uniqueSongs} songs",
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.onBackground.copy(alpha = 0.78f)
                    )
                }
            }
            Spacer(modifier = Modifier.height(26.dp))
            Column(verticalArrangement = Arrangement.spacedBy(ExpressiveGroupedCardSpacing)) {
                otherArtists.forEachIndexed { idx, artist ->
                    val artistArt = remember(artist.artist, summary.topSongs) {
                        summary.topSongs.firstOrNull {
                            it.artist.contains(artist.artist, ignoreCase = true)
                        }?.albumArtUri
                    }
                    val targetFill = (artist.totalDurationMs.toFloat() / maxDuration.toFloat()).coerceIn(0.10f, 1f)
                    val animatedFill = animateFloatAsState(
                        targetValue = if (visible) targetFill else 0f,
                        animationSpec = tween(durationMillis = 820, delayMillis = (idx + 1) * 90, easing = FastOutSlowInEasing),
                        label = "artist_fill_$idx"
                    )
                    AnimatedVisibility(
                        visible = visible,
                        enter = fadeIn(tween(520, delayMillis = idx * 90, easing = FastOutSlowInEasing)) +
                            slideInVertically(initialOffsetY = { it / 3 }, animationSpec = tween(560, delayMillis = idx * 90, easing = FastOutSlowInEasing))
                    ) {
                        Surface(
                            shape = expressiveGroupedCardShape(idx, otherArtists.size),
                            color = palette.onBackground.copy(alpha = 0.07f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .wrappedCardFill(fillColor = palette.onBackground.copy(alpha = 0.13f)) { animatedFill.value }
                                    .padding(horizontal = 14.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                Text(
                                    text = "${idx + 2}",
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = palette.onBackground.copy(alpha = 0.78f),
                                    modifier = Modifier.width(24.dp)
                                )
                                SmartImage(
                                    model = artistArt,
                                    contentDescription = artist.artist,
                                    shape = CircleShape,
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(CircleShape)
                                )
                                Text(
                                    text = artist.artist,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = palette.onBackground,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = formatListeningDurationCompact(artist.totalDurationMs),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = palette.onBackground.copy(alpha = 0.85f)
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
private fun TopAlbumsStorySlide(summary: WrappedSummary, palette: SlidePalette, isActive: Boolean) {
    val topAlbum = summary.topAlbums.firstOrNull()
    var revealed by remember(summary.year) { mutableStateOf(false) }
    LaunchedEffect(isActive, summary.year) {
        if (isActive) {
            revealed = false
            delay(45)
            revealed = true
        } else {
            revealed = false
        }
    }
    val heroScale = animateFloatAsState(
        targetValue = if (revealed) 1f else 0.9f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessLow),
        label = "top_album_scale"
    )
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.Center
    ) {
        StoryBadgePill("Top albums", palette)
        Spacer(modifier = Modifier.height(14.dp))
        Text(
            text = "Albums on heavy\nrotation",
            style = MaterialTheme.typography.displayMedium.copy(fontSize = 34.sp, lineHeight = 38.sp),
            fontWeight = FontWeight.ExtraBold,
            color = palette.onBackground
        )
        Spacer(modifier = Modifier.height(22.dp))
        if (topAlbum == null) {
            Text(
                text = "Keep listening to reveal your top albums.",
                style = MaterialTheme.typography.bodyLarge,
                color = palette.onBackground.copy(alpha = 0.8f)
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(270.dp)
                    .graphicsLayer {
                        scaleX = heroScale.value
                        scaleY = heroScale.value
                    }
                    .clip(RoundedCornerShape(30.dp))
                    .background(palette.cardBg)
            ) {
                SmartImage(
                    model = topAlbum.albumArtUri,
                    contentDescription = topAlbum.album,
                    shape = RoundedCornerShape(30.dp),
                    modifier = Modifier.fillMaxSize()
                )
                Surface(
                    shape = CircleShape,
                    color = Color(0xFF1F2217).copy(alpha = 0.88f),
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(14.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(shape = CircleShape, color = palette.pillBg, modifier = Modifier.size(22.dp)) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = "1",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = palette.onPill
                                )
                            }
                        }
                        Text(
                            text = topAlbum.album,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                summary.topAlbums.drop(1).take(3).forEachIndexed { idx, album ->
                    AnimatedVisibility(
                        visible = revealed,
                        enter = fadeIn(tween(480, delayMillis = 160 + idx * 80, easing = FastOutSlowInEasing)) +
                            scaleIn(initialScale = 0.82f, animationSpec = tween(520, delayMillis = 160 + idx * 80, easing = FastOutSlowInEasing))
                    ) {
                        SmartImage(
                            model = album.albumArtUri,
                            contentDescription = album.album,
                            shape = RoundedCornerShape(20.dp),
                            modifier = Modifier
                                .size(86.dp)
                                .clip(RoundedCornerShape(20.dp))
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GenresStorySlide(summary: WrappedSummary, palette: SlidePalette, isActive: Boolean) {
    var revealed by remember(summary.year) { mutableStateOf(false) }
    LaunchedEffect(isActive, summary.year) {
        if (isActive) {
            revealed = false
            delay(45)
            revealed = true
        } else {
            revealed = false
        }
    }
    val topGenres = remember(summary.topGenres) { summary.topGenres.take(4) }
    val topGenre = topGenres.firstOrNull()?.genre ?: "Eclectic"
    val totalGenreMs = remember(summary.topGenres) { summary.topGenres.sumOf { it.totalDurationMs }.coerceAtLeast(1L) }
    val maxGenreMs = remember(topGenres) { topGenres.firstOrNull()?.totalDurationMs?.coerceAtLeast(1L) ?: 1L }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 22.dp),
        verticalArrangement = Arrangement.Center
    ) {
        StoryBadgePill("Genres", palette)
        Spacer(modifier = Modifier.height(14.dp))
        Text(
            text = "Your sound was\n$topGenre",
            style = MaterialTheme.typography.displayMedium.copy(fontSize = 36.sp, lineHeight = 40.sp),
            fontWeight = FontWeight.ExtraBold,
            color = palette.onBackground
        )
        Spacer(modifier = Modifier.height(26.dp))
        Column(verticalArrangement = Arrangement.spacedBy(ExpressiveGroupedCardSpacing)) {
            topGenres.forEachIndexed { idx, genre ->
                val share = ((genre.totalDurationMs.toFloat() / totalGenreMs.toFloat()) * 100f).roundToInt()
                val targetFill = (genre.totalDurationMs.toFloat() / maxGenreMs.toFloat()).coerceIn(0.12f, 1f)
                val animatedFill = animateFloatAsState(
                    targetValue = if (revealed) targetFill else 0f,
                    animationSpec = tween(880, delayMillis = idx * 85, easing = FastOutSlowInEasing),
                    label = "genre_fill_$idx"
                )
                val isFirst = idx == 0
                Surface(
                    shape = expressiveGroupedCardShape(idx, topGenres.size),
                    color = palette.onBackground.copy(alpha = 0.08f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .wrappedCardFill(
                                fillColor = if (isFirst) palette.cardBg else palette.onBackground.copy(alpha = 0.16f)
                            ) { animatedFill.value }
                            .padding(horizontal = 20.dp, vertical = 17.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = genre.genre,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = if (isFirst) palette.onCard else palette.onBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "$share%",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = if (isFirst) palette.onCard.copy(alpha = 0.9f) else palette.onBackground.copy(alpha = 0.85f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ListeningClockStorySlide(summary: WrappedSummary, palette: SlidePalette, isActive: Boolean) {
    var revealed by remember(summary.year) { mutableStateOf(false) }
    LaunchedEffect(isActive, summary.year) {
        if (isActive) {
            revealed = false
            delay(45)
            revealed = true
        } else {
            revealed = false
        }
    }
    val sweepProgress by animateFloatAsState(
        targetValue = if (revealed) 1f else 0f,
        animationSpec = tween(1300, easing = FastOutSlowInEasing),
        label = "clock_rays"
    )
    val hourly = if (summary.hourlyDurationsMs.size == 24) summary.hourlyDurationsMs else List(24) { 0L }
    val maxHr = hourly.maxOrNull()?.coerceAtLeast(1L) ?: 1L
    val peakHourText = String.format(Locale.US, "%02d:00", summary.peakHourOfDay)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        StoryBadgePill("Listening clock", palette)
        Spacer(modifier = Modifier.height(18.dp))
        Text(
            text = "You're a ${summary.peakTimeOfDayLabel.lowercase(Locale.US)}\nlistener",
            style = MaterialTheme.typography.displayMedium.copy(fontSize = 32.sp, lineHeight = 36.sp),
            fontWeight = FontWeight.ExtraBold,
            color = palette.onBackground,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(28.dp))

        // 24-Hour Radial Sun/Clock Burst
        Box(
            modifier = Modifier.size(250.dp),
            contentAlignment = Alignment.Center
        ) {
            ComposeCanvas(modifier = Modifier.fillMaxSize()) {
                val center = Offset(size.width / 2f, size.height / 2f)
                val innerR = size.minDimension * 0.25f
                val maxRayLen = size.minDimension * 0.22f
                for (hour in 0 until 24) {
                    val angleRad = ((hour / 24.0) * 2.0 * PI) - (PI / 2.0)
                    val norm = (hourly[hour].toFloat() / maxHr.toFloat()).coerceIn(0.08f, 1f)
                    val isPeak = hour == summary.peakHourOfDay
                    val rayLen = maxRayLen * norm * sweepProgress
                    val start = Offset(
                        center.x + (innerR * cos(angleRad)).toFloat(),
                        center.y + (innerR * sin(angleRad)).toFloat()
                    )
                    val end = Offset(
                        center.x + ((innerR + rayLen) * cos(angleRad)).toFloat(),
                        center.y + ((innerR + rayLen) * sin(angleRad)).toFloat()
                    )
                    drawLine(
                        color = if (isPeak) palette.accent else palette.onBackground.copy(alpha = 0.32f),
                        start = start,
                        end = end,
                        strokeWidth = if (isPeak) 18f else 10f,
                        cap = StrokeCap.Round
                    )
                }
            }
            Surface(
                shape = CircleShape,
                color = palette.cardBg,
                modifier = Modifier.size(106.dp)
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = peakHourText,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = palette.onCard
                    )
                    Text(
                        text = "peak hour",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.onCard.copy(alpha = 0.78f)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(26.dp))
        Text(
            text = summary.peakDayLabel?.let { "$it was your loudest day of the week." }
                ?: "Your listening rhythm across the 24-hour clock.",
            style = MaterialTheme.typography.bodyLarge,
            color = palette.onBackground.copy(alpha = 0.85f),
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun HabitsStorySlide(summary: WrappedSummary, palette: SlidePalette, isActive: Boolean) {
    var revealed by remember(summary.year) { mutableStateOf(false) }
    LaunchedEffect(isActive, summary.year) {
        if (isActive) {
            revealed = false
            delay(45)
            revealed = true
        } else {
            revealed = false
        }
    }
    val animatedActiveDays by animateIntAsState(
        targetValue = if (revealed) summary.activeDays else 0,
        animationSpec = tween(900, easing = FastOutSlowInEasing),
        label = "habits_days"
    )
    val animatedStreak by animateIntAsState(
        targetValue = if (revealed) summary.longestStreakDays else 0,
        animationSpec = tween(900, delayMillis = 80, easing = FastOutSlowInEasing),
        label = "habits_streak"
    )
    val animatedSessions by animateIntAsState(
        targetValue = if (revealed) summary.totalSessions else 0,
        animationSpec = tween(950, delayMillis = 160, easing = FastOutSlowInEasing),
        label = "habits_sessions"
    )
    val animatedUniqueSongs by animateIntAsState(
        targetValue = if (revealed) summary.uniqueSongs else 0,
        animationSpec = tween(950, delayMillis = 220, easing = FastOutSlowInEasing),
        label = "habits_unique"
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 22.dp),
        verticalArrangement = Arrangement.Center
    ) {
        StoryBadgePill("Habits", palette)
        Spacer(modifier = Modifier.height(14.dp))
        Text(
            text = "How you listened",
            style = MaterialTheme.typography.displayMedium.copy(fontSize = 36.sp, lineHeight = 40.sp),
            fontWeight = FontWeight.ExtraBold,
            color = palette.onBackground
        )
        Spacer(modifier = Modifier.height(22.dp))
        AnimatedVisibility(
            visible = revealed,
            enter = fadeIn(tween(500, easing = FastOutSlowInEasing)) +
                slideInVertically(initialOffsetY = { it / 3 }, animationSpec = tween(550, easing = FastOutSlowInEasing))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .defaultMinSize(minHeight = 142.dp),
                    shape = RoundedCornerShape(28.dp),
                    color = palette.pillBg
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(20.dp),
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "$animatedActiveDays",
                            style = MaterialTheme.typography.displayMedium.copy(fontSize = 42.sp, lineHeight = 46.sp),
                            fontWeight = FontWeight.ExtraBold,
                            color = palette.onPill
                        )
                        Text(
                            text = "active days\nin ${summary.year}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.onPill.copy(alpha = 0.84f)
                        )
                    }
                }
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .defaultMinSize(minHeight = 142.dp),
                    shape = RoundedCornerShape(28.dp),
                    color = palette.cardBg
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(20.dp),
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "$animatedStreak",
                            style = MaterialTheme.typography.displayMedium.copy(fontSize = 42.sp, lineHeight = 46.sp),
                            fontWeight = FontWeight.ExtraBold,
                            color = palette.onCard
                        )
                        Text(
                            text = "day\nstreak",
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.onCard.copy(alpha = 0.84f)
                        )
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(12.dp))
        AnimatedVisibility(
            visible = revealed,
            enter = fadeIn(tween(520, delayMillis = 120, easing = FastOutSlowInEasing)) +
                slideInVertically(initialOffsetY = { it / 3 }, animationSpec = tween(560, delayMillis = 120, easing = FastOutSlowInEasing))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .defaultMinSize(minHeight = 142.dp),
                    shape = RoundedCornerShape(28.dp),
                    color = palette.cardBg
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(20.dp),
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = formatListeningDurationCompact(summary.longestSessionDurationMs),
                            style = MaterialTheme.typography.displayMedium.copy(fontSize = 36.sp, lineHeight = 40.sp),
                            fontWeight = FontWeight.ExtraBold,
                            color = palette.onCard
                        )
                        Text(
                            text = "longest\nsession",
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.onCard.copy(alpha = 0.84f)
                        )
                    }
                }
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .defaultMinSize(minHeight = 142.dp),
                    shape = RoundedCornerShape(28.dp),
                    color = palette.cardBg
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(20.dp),
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "$animatedSessions",
                            style = MaterialTheme.typography.displayMedium.copy(fontSize = 36.sp, lineHeight = 40.sp),
                            fontWeight = FontWeight.ExtraBold,
                            color = palette.onCard
                        )
                        Text(
                            text = "listening\nsessions",
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.onCard.copy(alpha = 0.84f)
                        )
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(12.dp))
        AnimatedVisibility(
            visible = revealed,
            enter = fadeIn(tween(540, delayMillis = 220, easing = FastOutSlowInEasing)) +
                slideInVertically(initialOffsetY = { it / 3 }, animationSpec = tween(580, delayMillis = 220, easing = FastOutSlowInEasing))
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(28.dp),
                color = palette.cardBg
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Text(
                        text = "$animatedUniqueSongs",
                        style = MaterialTheme.typography.headlineMedium.copy(fontSize = 34.sp),
                        fontWeight = FontWeight.ExtraBold,
                        color = palette.onCard
                    )
                    Text(
                        text = "different songs from ${summary.uniqueArtists} artists",
                        style = MaterialTheme.typography.bodyLarge,
                        color = palette.onCard.copy(alpha = 0.88f)
                    )
                }
            }
        }
    }
}

@Composable
private fun PersonalityStorySlide(summary: WrappedSummary, palette: SlidePalette, isActive: Boolean) {
    var revealed by remember(summary.year) { mutableStateOf(false) }
    LaunchedEffect(isActive, summary.year) {
        if (isActive) {
            revealed = false
            delay(45)
            revealed = true
        } else {
            revealed = false
        }
    }
    val badgeScale = animateFloatAsState(
        targetValue = if (revealed) 1f else 0.72f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow),
        label = "personality_badge_scale"
    )
    val badgeShape = MaterialShapes.SoftBurst.toShape()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        StoryBadgePill("Listening personality", palette)
        Spacer(modifier = Modifier.height(28.dp))
        Box(
            modifier = Modifier
                .size(168.dp)
                .graphicsLayer {
                    scaleX = badgeScale.value
                    scaleY = badgeScale.value
                }
                .clip(badgeShape)
                .background(palette.cardBg),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.Favorite,
                contentDescription = null,
                tint = palette.onCard,
                modifier = Modifier.size(56.dp)
            )
        }
        Spacer(modifier = Modifier.height(28.dp))
        AnimatedVisibility(
            visible = revealed,
            enter = fadeIn(tween(520, delayMillis = 140, easing = FastOutSlowInEasing)) +
                slideInVertically(initialOffsetY = { it / 2 }, animationSpec = tween(560, delayMillis = 140, easing = FastOutSlowInEasing))
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = summary.listeningPersonaTitle,
                    style = MaterialTheme.typography.displayMedium.copy(fontSize = 34.sp, lineHeight = 38.sp),
                    fontWeight = FontWeight.ExtraBold,
                    color = palette.onBackground,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = summary.listeningPersonaSubtitle,
                    style = MaterialTheme.typography.bodyLarge,
                    color = palette.onBackground.copy(alpha = 0.85f),
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(24.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StoryBadgePill(summary.peakTimeOfDayLabel.lowercase(Locale.US), palette)
                    summary.topGenres.firstOrNull()?.let { StoryBadgePill(it.genre, palette) }
                }
                Spacer(modifier = Modifier.height(8.dp))
                StoryBadgePill("${summary.longestStreakDays}-day streak · Age ${summary.listeningAge}", palette)
            }
        }
    }
}

@Composable
private fun SummaryStorySlide(
    summary: WrappedSummary,
    palette: SlidePalette,
    isActive: Boolean,
    isSavingPlaylist: Boolean,
    savedPlaylistId: String?,
    onReplay: () -> Unit,
    onSaveImage: () -> Unit,
    onShare: () -> Unit,
    onSavePlaylist: () -> Unit
) {
    var revealed by remember(summary.year) { mutableStateOf(false) }
    LaunchedEffect(isActive, summary.year) {
        if (isActive) {
            revealed = false
            delay(45)
            revealed = true
        } else {
            revealed = false
        }
    }
    val rawMinutes = (summary.totalDurationMs / 60000L).toInt().coerceAtLeast(0)
    val totalMinutes by animateIntAsState(
        targetValue = if (revealed) rawMinutes else 0,
        animationSpec = tween(950, easing = FastOutSlowInEasing),
        label = "summary_minutes"
    )
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 22.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = "PixelWrapped ${summary.year}",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.ExtraBold,
            color = palette.onBackground
        )

        // Dark hero minutes pill
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = palette.cardBg,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                SmartImage(
                    model = summary.topSongs.firstOrNull()?.albumArtUri,
                    contentDescription = null,
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier
                        .size(72.dp)
                        .clip(RoundedCornerShape(18.dp))
                )
                Column {
                    Text(
                        text = "$totalMinutes",
                        style = MaterialTheme.typography.displayMedium.copy(fontSize = 42.sp, lineHeight = 46.sp),
                        fontWeight = FontWeight.ExtraBold,
                        color = palette.onCard
                    )
                    Text(
                        text = "minutes",
                        style = MaterialTheme.typography.titleSmall,
                        color = palette.onCard.copy(alpha = 0.8f)
                    )
                }
            }
        }

        // Two-column Top Artists & Top Songs
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Top artists",
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.onBackground.copy(alpha = 0.7f)
                )
                summary.topArtists.take(5).forEachIndexed { idx, artist ->
                    Text(
                        text = "${idx + 1}  ${artist.artist}",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Top songs",
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.onBackground.copy(alpha = 0.7f)
                )
                summary.topSongs.take(5).forEachIndexed { idx, song ->
                    Text(
                        text = "${idx + 1}  ${song.title}",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        // Top Genre + Personality tiles (equal-height grid)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Surface(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                shape = RoundedCornerShape(22.dp),
                color = palette.onBackground.copy(alpha = 0.08f)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Top genre", style = MaterialTheme.typography.labelMedium, color = palette.onBackground.copy(alpha = 0.7f))
                    Text(
                        text = summary.topGenres.firstOrNull()?.genre ?: "Mixed",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = palette.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Surface(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                shape = RoundedCornerShape(22.dp),
                color = palette.onBackground.copy(alpha = 0.08f)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Personality", style = MaterialTheme.typography.labelMedium, color = palette.onBackground.copy(alpha = 0.7f))
                    Text(
                        text = summary.listeningPersonaTitle,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = palette.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        // Save Top Songs Playlist button
        FilledTonalButton(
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
                    savedPlaylistId != null -> "Saved PixelWrapped ${summary.year} Playlist"
                    isSavingPlaylist -> "Saving Playlist…"
                    else -> "Save Top Songs Playlist"
                }
            )
        }

        // Bottom Replay / Save PNG / Share Recap row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            FilledTonalButton(
                onClick = onReplay,
                shape = CircleShape,
                modifier = Modifier.weight(0.9f)
            ) {
                Icon(imageVector = Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Replay")
            }
            FilledTonalButton(
                onClick = onSaveImage,
                shape = CircleShape,
                modifier = Modifier.weight(0.9f)
            ) {
                Text("Save")
            }
            Button(
                onClick = onShare,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.cardBg,
                    contentColor = palette.onCard
                ),
                modifier = Modifier.weight(1.2f)
            ) {
                Icon(imageVector = Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Share")
            }
        }
    }
}

private fun ellipsizeCanvasText(text: String, paint: Paint, maxWidth: Float): String {
    if (paint.measureText(text) <= maxWidth) return text
    val ellipsis = "…"
    val avail = (maxWidth - paint.measureText(ellipsis)).coerceAtLeast(0f)
    val count = paint.breakText(text, true, avail, null)
    return text.take(count.coerceAtLeast(1)).trimEnd() + ellipsis
}

private fun renderWrappedBitmap(
    context: Context,
    summary: WrappedSummary,
    bgArgb: Int,
    cardArgb: Int,
    onCardArgb: Int,
    textArgb: Int
): Bitmap {
    val width = 1080
    val height = 1600
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    canvas.drawColor(bgArgb)

    val regularTypeface = CustomFontManager.resolveTypeface(context, FontSettings.appFontMode, bold = false)
    val boldTypeface = CustomFontManager.resolveTypeface(context, FontSettings.appFontMode, bold = true)

    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    paint.color = textArgb
    paint.typeface = boldTypeface
    paint.textSize = 62f
    canvas.drawText("PixelWrapped ${summary.year}", 80f, 150f, paint)

    // Hero pill card
    paint.color = cardArgb
    canvas.drawRoundRect(RectF(72f, 200f, width - 72f, 450f), 64f, 64f, paint)

    paint.color = onCardArgb
    paint.textSize = 112f
    val mins = (summary.totalDurationMs / 60000L).toInt()
    canvas.drawText("$mins", 130f, 340f, paint)
    paint.typeface = regularTypeface
    paint.textSize = 44f
    canvas.drawText("minutes · ${summary.totalPlayCount} plays", 130f, 405f, paint)

    // Top artists & Top songs columns
    paint.color = textArgb
    paint.typeface = boldTypeface
    paint.textSize = 36f
    canvas.drawText("Top artists", 80f, 540f, paint)
    canvas.drawText("Top songs", 560f, 540f, paint)

    paint.typeface = regularTypeface
    paint.textSize = 34f
    val colMaxWidth = 440f
    summary.topArtists.take(5).forEachIndexed { idx, artist ->
        val line = ellipsizeCanvasText("${idx + 1}  ${artist.artist}", paint, colMaxWidth)
        canvas.drawText(line, 80f, 610f + idx * 66f, paint)
    }
    summary.topSongs.take(5).forEachIndexed { idx, song ->
        val line = ellipsizeCanvasText("${idx + 1}  ${song.title}", paint, colMaxWidth)
        canvas.drawText(line, 560f, 610f + idx * 66f, paint)
    }

    // Bottom Genre & Personality tiles
    paint.color = cardArgb
    paint.alpha = 32
    canvas.drawRoundRect(RectF(72f, 1020f, 520f, 1230f), 48f, 48f, paint)
    canvas.drawRoundRect(RectF(560f, 1020f, width - 72f, 1230f), 48f, 48f, paint)

    paint.color = textArgb
    paint.alpha = 255
    paint.textSize = 30f
    canvas.drawText("Top genre", 112f, 1090f, paint)
    canvas.drawText("Personality", 600f, 1090f, paint)

    paint.typeface = boldTypeface
    paint.textSize = 38f
    val tileTextWidth = 376f
    canvas.drawText(
        ellipsizeCanvasText(summary.topGenres.firstOrNull()?.genre ?: "Mixed", paint, tileTextWidth),
        112f,
        1165f,
        paint
    )
    canvas.drawText(
        ellipsizeCanvasText(summary.listeningPersonaTitle, paint, tileTextWidth),
        600f,
        1165f,
        paint
    )

    paint.typeface = regularTypeface
    paint.textSize = 32f
    val footer = "PixelMusic · PixelWrapped ${summary.year}"
    val footerX = (width - paint.measureText(footer)) / 2f
    canvas.drawText(footer, footerX, 1480f, paint)

    return bitmap
}

private suspend fun saveWrappedPosterToPictures(
    context: Context,
    summary: WrappedSummary,
    bgArgb: Int,
    cardArgb: Int,
    onCardArgb: Int,
    textArgb: Int
) {
    val saved = withContext(Dispatchers.IO) {
        runCatching {
            val bitmap = renderWrappedBitmap(context, summary, bgArgb, cardArgb, onCardArgb, textArgb)
            val filename = "PixelWrapped_${summary.year}_${System.currentTimeMillis()}.png"
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, filename)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/PixelMusic")
                }
            }
            val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            if (uri != null) {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
            }
            bitmap.recycle()
            uri != null
        }.getOrDefault(false)
    }
    Toast.makeText(
        context,
        if (saved) "Saved to Pictures/PixelMusic" else "Could not save recap image",
        Toast.LENGTH_SHORT
    ).show()
}

private suspend fun shareWrappedPoster(
    context: Context,
    summary: WrappedSummary,
    bgArgb: Int,
    cardArgb: Int,
    onCardArgb: Int,
    textArgb: Int
) {
    val uri = withContext(Dispatchers.IO) {
        val bitmap = renderWrappedBitmap(context, summary, bgArgb, cardArgb, onCardArgb, textArgb)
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
        putExtra(Intent.EXTRA_TEXT, "My PixelWrapped ${summary.year}")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, "Share PixelWrapped"))
}
