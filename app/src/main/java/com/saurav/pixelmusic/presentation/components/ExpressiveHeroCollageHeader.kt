package com.saurav.pixelmusic.presentation.components

import android.os.Build
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.core.view.HapticFeedbackConstantsCompat
import androidx.core.view.ViewCompat
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.lifecycle.repeatOnLifecycle
import coil.Coil
import coil.request.ImageRequest
import com.saurav.pixelmusic.R
import com.saurav.pixelmusic.data.model.Song
import com.saurav.pixelmusic.ui.theme.GoogleSansRounded
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

// Explore-style one-by-one sliding hero motion tuning
private val HeroSlideEasing = CubicBezierEasing(0.32f, 0f, 0.15f, 1f)
private const val HeroSlideMillis = 1150
private const val HeroAdvanceMillis = 5500L
private const val HeroMediaTravel = 0.18f
private const val HeroWipeFeather = 0.55f
private const val HeroWipeTrail = 0.25f
private val HeroSwitchBlur = 20.dp
private const val HeroWipeCurveReach = 0.6f
private const val HeroWipeFlat = 0.04f
private const val HeroWipeSettled = 0.001f
private const val HeroWipeHidden = 0.999f
private val HeroFeatherEase = floatArrayOf(0f, 0.104f, 0.352f, 0.648f, 0.896f, 1f)

/**
 * Computes a smooth 0..1 alpha for the top status-bar scrim/blur overlay on hero screens:
 * 0f while the hero album art is at the top of the screen, fading in smoothly to 1f once
 * the user scrolls down past the hero artwork (and fading back out when scrolling back up).
 */
@Composable
fun rememberHeroTopScrimAlpha(
    listState: LazyListState,
    heroHeight: Dp = 420.dp,
): Float {
    val density = LocalDensity.current
    val rawAlpha by remember(listState, heroHeight, density) {
        derivedStateOf {
            if (listState.firstVisibleItemIndex > 0) {
                1f
            } else {
                val heroPx = with(density) { heroHeight.toPx() }.coerceAtLeast(1f)
                val fadeStart = heroPx * 0.45f
                val fadeEnd = heroPx * 0.85f
                ((listState.firstVisibleItemScrollOffset - fadeStart) / (fadeEnd - fadeStart))
                    .coerceIn(0f, 1f)
            }
        }
    }
    val animatedAlpha by animateFloatAsState(
        targetValue = rawAlpha,
        animationSpec = tween(durationMillis = 180),
        label = "heroTopScrimAlpha"
    )
    return animatedAlpha
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ExpressiveHeroCollageHeader(
    title: String,
    subtitle: String,
    songs: List<Song>,
    modifier: Modifier = Modifier,
    headerHeight: Dp = 420.dp,
    parallaxOffset: Float = 0f,
    collageAlpha: Float = 1f,
    showCollage: Boolean = true,
    isLandscapeFullHeight: Boolean = false,
    bottomContentPadding: Dp = 18.dp,
    artworkUriOverride: String? = null,
    trailingAction: (@Composable () -> Unit)? = null,
    actionsContent: (@Composable () -> Unit)? = null
) {
    val heroArtUrls = remember(artworkUriOverride, songs) {
        buildList {
            artworkUriOverride?.takeIf { it.isNotBlank() }?.let { add(it) }
            for (song in songs) {
                val art = song.albumArtUriString?.takeIf { it.isNotBlank() } ?: continue
                if (art !in this) {
                    add(art)
                    if (size >= 12) break
                }
            }
        }
    }

    val surfaceColor = MaterialTheme.colorScheme.surface
    val primaryGlow = MaterialTheme.colorScheme.primary
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val lifecycleState by lifecycle.currentStateAsState()
    val isHeroActive = lifecycleState.isAtLeast(Lifecycle.State.RESUMED)
    val blurSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    val portraitHeroShape = remember {
        RoundedCornerShape(bottomStart = 32.dp, bottomEnd = 32.dp)
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (isLandscapeFullHeight) {
                    Modifier
                        .fillMaxHeight()
                        .clipToBounds()
                } else {
                    Modifier
                        .height(headerHeight)
                        .clip(portraitHeroShape)
                }
            )
    ) {
        // Subtle fallback ambient gradient
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            primaryGlow.copy(alpha = 0.24f),
                            surfaceColor.copy(alpha = 0.5f),
                            surfaceColor
                        )
                    )
                )
        )

        // Explore-style one-by-one sliding album art carousel backdrop
        if (showCollage && heroArtUrls.isNotEmpty()) {
            val isSingleItem = heroArtUrls.size == 1
            val pagerState = rememberPagerState(
                initialPage = if (isSingleItem) 0 else (Int.MAX_VALUE / 2) - ((Int.MAX_VALUE / 2) % heroArtUrls.size),
                pageCount = { if (isSingleItem) 1 else Int.MAX_VALUE }
            )
            val dragging by pagerState.interactionSource.collectIsDraggedAsState()

            if (!isSingleItem) {
                LaunchedEffect(pagerState, heroArtUrls.size, dragging, lifecycle) {
                    if (dragging) return@LaunchedEffect
                    lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                        while (true) {
                            delay(HeroAdvanceMillis)
                            if (collageAlpha < 0.25f) continue
                            pagerState.animateScrollToPage(
                                page = pagerState.currentPage + 1,
                                animationSpec = tween(HeroSlideMillis, easing = HeroSlideEasing)
                            )
                        }
                    }
                }

                LaunchedEffect(pagerState.currentPage, heroArtUrls) {
                    val nextUrl = heroArtUrls[(pagerState.currentPage + 1).mod(heroArtUrls.size)]
                    if (nextUrl.isNotBlank()) {
                        val request = ImageRequest.Builder(context)
                            .data(nextUrl)
                            .size(1200)
                            .build()
                        Coil.imageLoader(context).enqueue(request)
                    }
                }
            }

            var userSwipe by remember { mutableStateOf(false) }
            LaunchedEffect(dragging) { if (dragging) userSwipe = true }
            LaunchedEffect(pagerState) {
                snapshotFlow { pagerState.isScrollInProgress }.collect { inProgress ->
                    if (!inProgress) userSwipe = false
                }
            }
            val wipeCurve by animateFloatAsState(
                targetValue = if (userSwipe) 1f else 0f,
                animationSpec = tween(260),
                label = "heroHeaderWipeCurve"
            )

            HorizontalPager(
                state = pagerState,
                userScrollEnabled = !isSingleItem,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        translationY = parallaxOffset
                        alpha = collageAlpha * 0.92f
                    }
            ) { page ->
                val artUrl = heroArtUrls[page.mod(heroArtUrls.size)]
                HeroHeaderFeatheredWipe(
                    pageOffset = { pagerState.heroPageOffset(page) },
                    curve = { wipeCurve },
                    blurEnabled = blurSupported,
                    isActive = isHeroActive && !isSingleItem
                ) {
                    SmartImage(
                        model = artUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .heroHeaderMediaDrift { pagerState.heroPageOffset(page) }
                    )
                }
            }
        } else if (showCollage) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        translationY = parallaxOffset
                        alpha = collageAlpha * 0.35f
                    },
                contentAlignment = Alignment.Center
            ) {
                SmartImage(
                    model = R.drawable.rounded_album_24,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.size(120.dp)
                )
            }
        }

        // Bottom-only legibility melt (no top scrim so the full hero album art stays crisp at the top)
        if (isLandscapeFullHeight) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colorStops = arrayOf(
                                0.0f to Color.Transparent,
                                0.50f to Color.Transparent,
                                0.74f to surfaceColor.copy(alpha = 0.56f),
                                0.90f to surfaceColor.copy(alpha = 0.84f),
                                1.0f to surfaceColor.copy(alpha = 0.90f)
                            )
                        )
                    )
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.horizontalGradient(
                            colorStops = arrayOf(
                                0.0f to Color.Transparent,
                                0.62f to Color.Transparent,
                                0.86f to surfaceColor.copy(alpha = 0.88f),
                                0.96f to surfaceColor,
                                1.0f to surfaceColor
                            )
                        )
                    )
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colorStops = if (actionsContent != null) {
                                arrayOf(
                                    0.0f to Color.Transparent,
                                    0.38f to Color.Transparent,
                                    0.58f to surfaceColor.copy(alpha = 0.42f),
                                    0.78f to surfaceColor.copy(alpha = 0.82f),
                                    0.94f to surfaceColor.copy(alpha = 0.95f),
                                    1.0f to surfaceColor.copy(alpha = 0.98f)
                                )
                            } else {
                                arrayOf(
                                    0.0f to Color.Transparent,
                                    0.46f to Color.Transparent,
                                    0.68f to surfaceColor.copy(alpha = 0.45f),
                                    0.85f to surfaceColor.copy(alpha = 0.86f),
                                    0.96f to surfaceColor.copy(alpha = 0.96f),
                                    1.0f to surfaceColor.copy(alpha = 0.98f)
                                )
                            }
                        )
                    )
            )
        }

        // Centered Title + Subtitle + optional floating action buttons anchored over the hero art
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(
                    start = 20.dp,
                    end = 20.dp,
                    top = 14.dp,
                    bottom = bottomContentPadding
                ),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
                modifier = Modifier.padding(horizontal = 4.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineLarge.copy(
                        fontFamily = GoogleSansRounded,
                        fontWeight = FontWeight.Black
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (trailingAction != null) {
                    Spacer(modifier = Modifier.size(6.dp))
                    trailingAction()
                }
            }
            if (subtitle.isNotBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontFamily = GoogleSansRounded
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            }
            if (actionsContent != null) {
                Spacer(modifier = Modifier.height(16.dp))
                actionsContent()
            }
        }
    }
}

/**
 * Material 3 Expressive dual hero action buttons featuring:
 * - Pill (fully rounded) resting shape that morphs into a rounded-rectangle on press and springs back to pill.
 * - Connected expressive neighbor-push physics: pressing one button expands its width and pushes the neighbor,
 *   then bounces back smoothly on release.
 * - Tactile haptic feedback on press.
 */
@Composable
fun ExpressiveHeroActionButtons(
    primaryLabel: String,
    primaryIcon: @Composable () -> Unit,
    onPrimaryClick: () -> Unit,
    secondaryLabel: String,
    secondaryIcon: @Composable () -> Unit,
    onSecondaryClick: () -> Unit,
    modifier: Modifier = Modifier,
    primaryEnabled: Boolean = true,
    secondaryEnabled: Boolean = true,
    secondaryContainerColor: Color = MaterialTheme.colorScheme.secondaryContainer,
    secondaryContentColor: Color = MaterialTheme.colorScheme.onSecondaryContainer,
    buttonHeight: Dp = 56.dp,
) {
    val view = LocalView.current
    val primaryInteraction = remember { MutableInteractionSource() }
    val secondaryInteraction = remember { MutableInteractionSource() }
    val primaryPressed by primaryInteraction.collectIsPressedAsState()
    val secondaryPressed by secondaryInteraction.collectIsPressedAsState()

    LaunchedEffect(primaryPressed) {
        if (primaryPressed && primaryEnabled) {
            ViewCompat.performHapticFeedback(view, HapticFeedbackConstantsCompat.KEYBOARD_TAP)
        }
    }
    LaunchedEffect(secondaryPressed) {
        if (secondaryPressed && secondaryEnabled) {
            ViewCompat.performHapticFeedback(view, HapticFeedbackConstantsCompat.KEYBOARD_TAP)
        }
    }

    val weightSpring = spring<Float>(
        dampingRatio = 0.56f,
        stiffness = 380f
    )
    val cornerSpring = spring<Dp>(
        dampingRatio = 0.60f,
        stiffness = 440f
    )

    val primaryWeight by animateFloatAsState(
        targetValue = when {
            primaryPressed && primaryEnabled -> 1.18f
            secondaryPressed && secondaryEnabled -> 0.84f
            else -> 1f
        },
        animationSpec = weightSpring,
        label = "expressivePrimaryWeight"
    )
    val secondaryWeight by animateFloatAsState(
        targetValue = when {
            secondaryPressed && secondaryEnabled -> 1.18f
            primaryPressed && primaryEnabled -> 0.84f
            else -> 1f
        },
        animationSpec = weightSpring,
        label = "expressiveSecondaryWeight"
    )

    val restingCorner = buttonHeight / 2
    val pressedCorner = 14.dp
    val primaryCorner by animateDpAsState(
        targetValue = if (primaryPressed && primaryEnabled) pressedCorner else restingCorner,
        animationSpec = cornerSpring,
        label = "expressivePrimaryCorner"
    )
    val secondaryCorner by animateDpAsState(
        targetValue = if (secondaryPressed && secondaryEnabled) pressedCorner else restingCorner,
        animationSpec = cornerSpring,
        label = "expressiveSecondaryCorner"
    )

    val primaryShape = RoundedCornerShape(primaryCorner)
    val secondaryShape = RoundedCornerShape(secondaryCorner)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(buttonHeight),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Button(
            onClick = onPrimaryClick,
            enabled = primaryEnabled,
            interactionSource = primaryInteraction,
            shape = primaryShape,
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary
            ),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
            modifier = Modifier
                .weight(primaryWeight.coerceAtLeast(0.5f))
                .fillMaxHeight()
        ) {
            primaryIcon()
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = primaryLabel,
                fontFamily = GoogleSansRounded,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        FilledTonalButton(
            onClick = onSecondaryClick,
            enabled = secondaryEnabled,
            interactionSource = secondaryInteraction,
            shape = secondaryShape,
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = secondaryContainerColor,
                contentColor = secondaryContentColor
            ),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
            modifier = Modifier
                .weight(secondaryWeight.coerceAtLeast(0.5f))
                .fillMaxHeight()
        ) {
            secondaryIcon()
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = secondaryLabel,
                fontFamily = GoogleSansRounded,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
private fun PagerState.heroPageOffset(page: Int): Float =
    (page - currentPage) - currentPageOffsetFraction

@Composable
private fun HeroHeaderFeatheredWipe(
    pageOffset: () -> Float,
    curve: () -> Float,
    blurEnabled: Boolean,
    isActive: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val blurPx = if (blurEnabled) with(LocalDensity.current) { HeroSwitchBlur.toPx() } else 0f
    val edge = remember { HeroHeaderWipeEdge() }

    Box(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer {
                val d = pageOffset()
                val a = abs(d)
                translationX = -d * size.width
                alpha = when {
                    !isActive -> if (a >= 0.5f) 0f else 1f
                    a >= HeroWipeHidden -> 0f
                    else -> 1f
                }
            }
            .clipToBounds()
            .graphicsLayer {
                if (!isActive) {
                    compositingStrategy = CompositingStrategy.Auto
                    renderEffect = null
                    return@graphicsLayer
                }
                val a = abs(pageOffset())
                val moving = a in HeroWipeSettled..HeroWipeHidden
                compositingStrategy = if (moving) CompositingStrategy.Offscreen else CompositingStrategy.Auto
                val r = if (moving && blurPx > 0f) (a * blurPx).roundToInt().toFloat() else 0f
                renderEffect = if (r >= 1f && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    BlurEffect(r, r, TileMode.Clamp)
                } else {
                    null
                }
            }
            .drawWithContent {
                drawContent()
                if (!isActive) return@drawWithContent
                if (!edge.update(pageOffset(), size, curve(), blurPx)) return@drawWithContent
                if (edge.outer <= 1f) return@drawWithContent
                val center = Offset(edge.centerX, edge.centerY)
                val startFraction = (edge.inner / edge.outer).coerceIn(0f, 0.999f)
                val stops = if (edge.incoming) {
                    heroHeaderFeatherStops(startFraction, inside = Color.Transparent, outside = Color.Black)
                } else {
                    heroHeaderFeatherStops(startFraction, inside = Color.Black, outside = Color.Transparent)
                }
                drawRect(
                    brush = Brush.radialGradient(
                        *stops,
                        center = center,
                        radius = edge.outer,
                        tileMode = TileMode.Clamp,
                    ),
                    blendMode = BlendMode.DstOut,
                )
            },
        content = content,
    )
}

private class HeroHeaderWipeEdge {
    var incoming = false
    var centerX = 0f
    var centerY = 0f
    var inner = 0f
    var outer = 0f

    fun update(d: Float, size: Size, curve: Float, blurPx: Float): Boolean {
        val a = abs(d)
        if (a < HeroWipeSettled || a >= HeroWipeHidden) return false
        val w = size.width
        if (w <= 0f || size.height <= 0f) return false
        val feather = w * HeroWipeFeather
        val progress = if (d > 0f) 1f - d else -d
        val off = w * HeroWipeCurveReach / curve.coerceIn(HeroWipeFlat, 1f)
        centerX = w + off
        centerY = size.height / 2f
        val from = off - feather
        val to = hypot(centerX, centerY)
        val r = from + (to - from) * progress
        incoming = d > 0f
        if (incoming) {
            inner = r.coerceAtLeast(0f)
            outer = (r + feather).coerceAtLeast(1f)
        } else {
            inner = (r - feather * HeroWipeTrail).coerceAtLeast(0f)
            outer = (inner + feather).coerceAtLeast(1f)
        }
        val erases = if (incoming) inner < to else outer > off
        return erases || (a * blurPx) > 0.5f
    }
}

private fun heroHeaderFeatherStops(start: Float, inside: Color, outside: Color): Array<Pair<Float, Color>> {
    val s = start.coerceIn(0f, 0.999f)
    return Array(HeroFeatherEase.size) { i ->
        val t = i / (HeroFeatherEase.size - 1f)
        (s + (1f - s) * t) to lerp(inside, outside, HeroFeatherEase[i])
    }
}

private fun Modifier.heroHeaderMediaDrift(pageOffset: () -> Float): Modifier = graphicsLayer {
    val d = pageOffset().coerceIn(-1f, 1f)
    val scale = 1f + 2f * HeroMediaTravel * abs(d)
    scaleX = scale
    scaleY = scale
    translationX = d * size.width * HeroMediaTravel
}
