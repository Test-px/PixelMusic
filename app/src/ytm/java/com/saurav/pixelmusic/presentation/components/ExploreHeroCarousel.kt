package com.saurav.pixelmusic.presentation.components

import android.content.res.Configuration
import android.os.Build
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import coil.Coil
import coil.request.ImageRequest
import com.saurav.pixelmusic.R
import com.saurav.pixelmusic.data.remote.youtube.upgradeThumbnailUrlToHighQuality
import com.saurav.pixelmusic.ui.theme.GoogleSansRounded
import kotlinx.coroutines.delay
import saurav.shru.pixelmusic.innertube.models.AlbumItem
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sqrt

// Motion & optical tuning created for PixelMusic Explore Hero
private const val HeroHeightFraction = 0.60f
private const val LandscapeHeroHeightFraction = 0.82f

private val HeroSlideEasing = CubicBezierEasing(0.32f, 0f, 0.15f, 1f)
private const val HeroSlideMillis = 1150
private const val HeroAdvanceMillis = 5500L
private const val HeroPauseScrollThreshold = 0.08f

private const val HeroDimAlpha = 0.36f
private val HeroPillFill = Color.White.copy(alpha = 0.72f)
private val HeroPillContent = Color(0xFF222222)
private val HeroLabelColor = Color.White.copy(alpha = 0.74f)

private const val PageMediaTravel = 0.18f
private const val PageTextTravel = 0.42f
private const val PageWipeFeather = 0.55f
private const val PageWipeTrail = 0.25f
private val PageSwitchBlur = 18.dp
private const val PageWipeCurveReach = 0.6f
private const val PageWipeFlat = 0.04f
private const val PageWipeSettled = 0.001f
private const val PageWipeHidden = 0.999f

private val FeatherEase = floatArrayOf(0f, 0.104f, 0.352f, 0.648f, 0.896f, 1f)

/**
 * Full-bleed edge-to-edge New Releases hero carousel created for PixelMusic's Explore screen.
 *
 * Extends behind the status bar and floating Explore header, with progressive top & bottom
 * fade blur bands, feathered curved wipe transitions, parallax media & text drift, and a
 * seamless bottom fade into the page background.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ExploreHeroCarousel(
    albums: List<AlbumItem>,
    onAlbumClick: (AlbumItem) -> Unit,
    onSeeAllNewReleases: () -> Unit,
    heroScrollProgressProvider: () -> Float = { 0f },
    modifier: Modifier = Modifier,
) {
    if (albums.isEmpty()) return

    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val heroHeight = (configuration.screenHeightDp * if (isLandscape) LandscapeHeroHeightFraction else HeroHeightFraction).dp
    val colorScheme = MaterialTheme.colorScheme
    val pageBackgroundColor = colorScheme.background

    val isSingleItem = albums.size == 1
    val pagerState = rememberPagerState(
        initialPage = if (isSingleItem) 0 else (Int.MAX_VALUE / 2) - ((Int.MAX_VALUE / 2) % albums.size),
        pageCount = { if (isSingleItem) 1 else Int.MAX_VALUE },
    )

    val dragging by pagerState.interactionSource.collectIsDraggedAsState()
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    // Auto-advance every 5.5s; pauses while dragging, backgrounded, or scrolled past 8% of hero.
    if (!isSingleItem) {
        LaunchedEffect(pagerState, albums.size, dragging, lifecycle) {
            if (dragging) return@LaunchedEffect
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (true) {
                    delay(HeroAdvanceMillis)
                    if (heroScrollProgressProvider() > HeroPauseScrollThreshold) continue
                    pagerState.animateScrollToPage(
                        page = pagerState.currentPage + 1,
                        animationSpec = tween(HeroSlideMillis, easing = HeroSlideEasing),
                    )
                }
            }
        }

        // Prefetch the next album cover so wipes never reveal an unloaded frame.
        LaunchedEffect(pagerState.currentPage, albums) {
            val nextAlbum = albums[(pagerState.currentPage + 1).mod(albums.size)]
            val nextUrl = upgradeThumbnailUrlToHighQuality(nextAlbum.thumbnail) ?: nextAlbum.thumbnail
            if (!nextUrl.isNullOrBlank()) {
                val request = ImageRequest.Builder(context)
                    .data(nextUrl)
                    .size(1200)
                    .build()
                Coil.imageLoader(context).enqueue(request)
            }
        }
    }

    // User swipe bows the wipe edge; auto-advance sweeps straight.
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
        label = "exploreHeroWipeCurve",
    )

    val blurSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Full-bleed edge-to-edge hero artwork (zero horizontal margins, zero card border)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(heroHeight)
                .clipToBounds()
                .background(pageBackgroundColor),
        ) {
            HorizontalPager(
                state = pagerState,
                userScrollEnabled = !isSingleItem,
                modifier = Modifier.fillMaxSize(),
            ) { page ->
                val album = albums[page.mod(albums.size)]
                ExploreHeroPage(
                    album = album,
                    pageOffset = { pagerState.offsetOf(page) },
                    wipeCurve = { wipeCurve },
                    blurEnabled = blurSupported,
                    pageBackgroundColor = pageBackgroundColor,
                    onOpenAlbum = { onAlbumClick(album) },
                )
            }
        }

        // Compact page indicators + All New Releases link
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val activeIndex = pagerState.currentPage.mod(albums.size)
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                repeat(albums.size) { idx ->
                    val isCurrent = activeIndex == idx
                    val width by animateDpAsState(
                        targetValue = if (isCurrent) 24.dp else 7.dp,
                        animationSpec = spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMedium),
                        label = "heroDotWidth_$idx",
                    )
                    Box(
                        modifier = Modifier
                            .height(7.dp)
                            .width(width)
                            .clip(RoundedCornerShape(50))
                            .background(
                                if (isCurrent) colorScheme.primary
                                else colorScheme.onSurfaceVariant.copy(alpha = 0.25f)
                            )
                    )
                }
            }

            Text(
                text = "All New Releases",
                fontFamily = GoogleSansRounded,
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.labelLarge,
                color = colorScheme.primary,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onSeeAllNewReleases)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}

private fun PagerState.offsetOf(page: Int): Float =
    (page - currentPage) - currentPageOffsetFraction

@Composable
private fun ExploreHeroPage(
    album: AlbumItem,
    pageOffset: () -> Float,
    wipeCurve: () -> Float,
    blurEnabled: Boolean,
    pageBackgroundColor: Color,
    onOpenAlbum: () -> Unit,
) {
    val hqThumb = remember(album.thumbnail) {
        upgradeThumbnailUrlToHighQuality(album.thumbnail) ?: album.thumbnail
    }
    val artistLine = remember(album.artists) {
        album.artists?.joinToString(", ") { it.name }.orEmpty().ifBlank { "New Release" }
    }
    val labelText = remember(album.year) {
        if (album.year != null) "Featured Release • ${album.year}" else "Featured Release"
    }

    ExploreHeroPageWipe(
        pageOffset = pageOffset,
        curve = wipeCurve,
        blurEnabled = blurEnabled,
    ) {
        // Full-bleed artwork + progressive top/bottom blur bands
        ExploreHeroMedia(
            imageUrl = hqThumb,
            contentDescription = album.title,
            edgeBlur = blurEnabled,
            onClick = onOpenAlbum,
            modifier = Modifier.exploreHeroMediaDrift(pageOffset),
        )

        // Layered vertical dim + bottom seamless fade into page background
        ExploreHeroScrims(pageBackgroundColor = pageBackgroundColor)

        // Bottom-left editorial title, artist, and frosted light Play pill
        Box(
            modifier = Modifier
                .matchParentSize()
                .exploreHeroTextDrift(pageOffset),
        ) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 20.dp, bottom = 54.dp),
            ) {
                Text(
                    text = labelText,
                    fontFamily = GoogleSansRounded,
                    fontWeight = FontWeight.SemiBold,
                    style = MaterialTheme.typography.labelMedium,
                    color = HeroLabelColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                Spacer(modifier = Modifier.height(4.dp))

                AnimatedContent(
                    targetState = album.title,
                    transitionSpec = {
                        fadeIn(tween(220)) togetherWith fadeOut(tween(140))
                    },
                    label = "exploreHeroTitle",
                ) { titleText ->
                    Text(
                        text = titleText,
                        fontFamily = GoogleSansRounded,
                        fontWeight = FontWeight.ExtraBold,
                        style = MaterialTheme.typography.headlineMedium.copy(
                            fontSize = 26.sp,
                            lineHeight = 31.sp,
                        ),
                        color = Color.White,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Spacer(modifier = Modifier.height(4.dp))

                Text(
                    text = artistLine,
                    fontFamily = GoogleSansRounded,
                    fontWeight = FontWeight.Medium,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.86f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                Spacer(modifier = Modifier.height(14.dp))

                ExploreHeroPlayPill(onClick = onOpenAlbum)
            }
        }
    }
}

@Composable
private fun ExploreHeroMedia(
    imageUrl: String?,
    contentDescription: String,
    edgeBlur: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val mediaLayer = rememberGraphicsLayer()

    Box(modifier = modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(onClick = onClick)
                .then(
                    if (edgeBlur) {
                        Modifier.drawWithContent {
                            mediaLayer.record { this@drawWithContent.drawContent() }
                            drawLayer(mediaLayer)
                        }
                    } else {
                        Modifier
                    }
                ),
        ) {
            SmartImage(
                crossfadeDurationMillis = 260,
                model = imageUrl,
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }

        // Progressive edge fade blur bands: top (behind floating header) and bottom (behind title & pill)
        if (edgeBlur && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ExploreHeroBlurBand(
                mediaLayer = mediaLayer,
                atTop = true,
                heightFraction = 0.44f,
                blurRadiusDp = 22f,
            )
            ExploreHeroBlurBand(
                mediaLayer = mediaLayer,
                atTop = false,
                heightFraction = 0.50f,
                blurRadiusDp = 30f,
            )
        }
    }
}

@Composable
private fun BoxScope.ExploreHeroBlurBand(
    mediaLayer: GraphicsLayer,
    atTop: Boolean,
    heightFraction: Float,
    blurRadiusDp: Float,
) {
    val blurRadiusPx = with(LocalDensity.current) { blurRadiusDp.dp.toPx() }
    val mask = remember(atTop) {
        if (atTop) {
            Brush.verticalGradient(
                0f to Color.Black,
                0.35f to Color.Black.copy(alpha = 0.85f),
                1f to Color.Transparent,
            )
        } else {
            Brush.verticalGradient(
                0f to Color.Transparent,
                0.55f to Color.Black.copy(alpha = 0.85f),
                1f to Color.Black,
            )
        }
    }

    // Outer layer applies the smooth gradient alpha mask (DstIn); inner layer draws the blurred media copy.
    Box(
        modifier = Modifier
            .align(if (atTop) Alignment.TopCenter else Alignment.BottomCenter)
            .fillMaxWidth()
            .fillMaxHeight(heightFraction)
            .graphicsLayer {
                compositingStrategy = CompositingStrategy.Offscreen
            }
            .drawWithContent {
                drawContent()
                drawRect(brush = mask, blendMode = BlendMode.DstIn)
            },
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && blurRadiusPx > 0.5f) {
                        renderEffect = BlurEffect(blurRadiusPx, blurRadiusPx, TileMode.Clamp)
                    }
                }
                .drawWithContent {
                    val layerH = mediaLayer.size.height.toFloat()
                    if (layerH > 0f) {
                        val dy = if (atTop) 0f else size.height - layerH
                        translate(top = dy) { drawLayer(mediaLayer) }
                    }
                },
        )
    }
}

@Composable
private fun ExploreHeroPlayPill(
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.94f else 1f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = 500f),
        label = "heroPillScale",
    )

    Row(
        modifier = Modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .height(35.dp)
            .clip(RoundedCornerShape(50))
            .background(HeroPillFill)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            painter = painterResource(R.drawable.rounded_play_arrow_filled_24),
            contentDescription = null,
            tint = HeroPillContent,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = "Listen Now",
            fontFamily = GoogleSansRounded,
            fontWeight = FontWeight.Bold,
            style = MaterialTheme.typography.labelLarge,
            color = HeroPillContent,
        )
    }
}

@Composable
private fun BoxScope.ExploreHeroScrims(
    pageBackgroundColor: Color,
) {
    Box(
        modifier = Modifier
            .matchParentSize()
            .drawWithCache {
                val topEnd = 0.44f
                val bottomStart = 0.48f
                val bottomEnd = 0.96f
                val verticalScrim = Brush.verticalGradient(
                    0f to heroScrimBlack(0.60f),
                    0.475f * topEnd to heroScrimBlack(0.28f),
                    topEnd to heroScrimBlack(0f),
                    bottomStart to heroScrimBlack(0f),
                    bottomStart + 0.457f * (bottomEnd - bottomStart) to heroScrimBlack(0.58f),
                    bottomEnd to heroScrimBlack(0.88f),
                    1f to heroScrimBlack(0.88f),
                    startY = 0f,
                    endY = size.height,
                )
                val wordBackdrop = Brush.horizontalGradient(
                    0f to Color.Black.copy(alpha = 0.42f),
                    0.45f to Color.Black.copy(alpha = 0.18f),
                    0.80f to Color.Transparent,
                    endX = size.width,
                )
                // Smooth bottom melt into the page background so there is zero hard cutoff edge.
                val bottomMelt = Brush.verticalGradient(
                    0.82f to Color.Transparent,
                    0.94f to pageBackgroundColor.copy(alpha = 0.72f),
                    1f to pageBackgroundColor,
                    startY = 0f,
                    endY = size.height,
                )
                onDrawBehind {
                    drawRect(verticalScrim)
                    drawRect(wordBackdrop)
                    drawRect(bottomMelt)
                }
            },
    )
}

private fun heroScrimBlack(gradient: Float): Color =
    Color.Black.copy(alpha = 1f - (1f - HeroDimAlpha) * (1f - gradient))

// ─────────────────────────────────────────────────────────────────────────────
// FEATHERED CURVED PAGE WIPE ENGINE (CREATED FOR PIXELMUSIC)
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun ExploreHeroPageWipe(
    pageOffset: () -> Float,
    curve: () -> Float,
    blurEnabled: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val blurPx = if (blurEnabled) with(LocalDensity.current) { PageSwitchBlur.toPx() } else 0f
    val pageLayer = rememberGraphicsLayer()
    val sourceEdge = remember { HeroWipeEdge() }

    Box(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer {
                val d = pageOffset()
                translationX = -d * size.width
                alpha = if (abs(d) >= PageWipeHidden) 0f else 1f
            },
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clipToBounds()
                .drawWithContent {
                    if (sourceEdge.update(pageOffset(), size, curve(), blurPx)) {
                        pageLayer.record { this@drawWithContent.drawContent() }
                    } else {
                        drawContent()
                    }
                },
            content = content,
        )
        ExploreHeroWipeCopy(
            pageLayer = pageLayer,
            pageOffset = pageOffset,
            curve = curve,
            blurPx = blurPx,
        )
    }
}

private class HeroWipeEdge {
    var incoming = false
    var centerX = 0f
    var centerY = 0f
    var inner = 0f
    var outer = 0f
    var blur = 0f

    fun update(d: Float, size: Size, curve: Float, blurPx: Float): Boolean {
        val a = abs(d)
        if (a < PageWipeSettled || a >= PageWipeHidden) return false
        val w = size.width
        val feather = w * PageWipeFeather
        val progress = if (d > 0f) 1f - d else -d
        val off = w * PageWipeCurveReach / curve.coerceIn(PageWipeFlat, 1f)
        centerX = w + off
        centerY = size.height / 2f
        val from = off - feather
        val to = hypot(centerX, centerY)
        val r = from + (to - from) * progress
        incoming = d > 0f
        if (incoming) {
            inner = r
            outer = r + feather
        } else {
            inner = r - feather * PageWipeTrail
            outer = inner + feather
        }
        blur = a * blurPx
        val erases = if (incoming) inner < to else outer > off
        return erases || blur > 0.5f
    }
}

@Composable
private fun ExploreHeroWipeCopy(
    pageLayer: GraphicsLayer,
    pageOffset: () -> Float,
    curve: () -> Float,
    blurPx: Float,
) {
    val edge = remember { HeroWipeEdge() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                val a = abs(pageOffset())
                val moving = a in PageWipeSettled..PageWipeHidden
                compositingStrategy = if (moving) CompositingStrategy.Offscreen else CompositingStrategy.Auto
                val r = if (moving && blurPx > 0f) (a * blurPx).coerceAtLeast(0f) else 0f
                renderEffect = if (r > 0.5f && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    BlurEffect(r, r, TileMode.Clamp)
                } else {
                    null
                }
            }
            .drawWithContent {
                if (!edge.update(pageOffset(), size, curve(), blurPx)) return@drawWithContent
                val w = size.width
                val h = size.height
                val halfH = h / 2f

                fun fullyInside(radius: Float): Float =
                    if (radius > halfH) min(w, edge.centerX - sqrt(radius * radius - halfH * halfH)) else w

                val left: Float
                val right: Float
                val maskLeft: Float
                val maskRight: Float
                if (edge.incoming) {
                    left = (edge.centerX - edge.outer).coerceAtLeast(0f)
                    right = w
                    maskLeft = left
                    maskRight = fullyInside(edge.inner)
                } else {
                    left = 0f
                    right = fullyInside(edge.inner)
                    maskLeft = (edge.centerX - edge.outer).coerceAtLeast(0f)
                    maskRight = right
                }
                if (right <= left) return@drawWithContent
                clipRect(left, 0f, right, h) { drawLayer(pageLayer) }
                if (maskRight > maskLeft) {
                    val center = Offset(edge.centerX, edge.centerY)
                    val stops = if (edge.incoming) {
                        heroFeatherStops(edge.inner / edge.outer, inside = Color.Transparent, outside = Color.Black)
                    } else {
                        heroFeatherStops(edge.inner / edge.outer, inside = Color.Black, outside = Color.Transparent)
                    }
                    drawRect(
                        brush = Brush.radialGradient(*stops, center = center, radius = edge.outer),
                        topLeft = Offset(maskLeft, 0f),
                        size = Size(maskRight - maskLeft, h),
                        blendMode = BlendMode.DstOut,
                    )
                }
            },
    )
}

private fun heroFeatherStops(start: Float, inside: Color, outside: Color): Array<Pair<Float, Color>> {
    val s = start.coerceIn(0f, 0.999f)
    return Array(FeatherEase.size) { i ->
        val t = i / (FeatherEase.size - 1f)
        (s + (1f - s) * t) to lerp(inside, outside, FeatherEase[i])
    }
}

private fun Modifier.exploreHeroMediaDrift(pageOffset: () -> Float): Modifier = graphicsLayer {
    val d = pageOffset().coerceIn(-1f, 1f)
    val scale = 1f + 2f * PageMediaTravel * abs(d)
    scaleX = scale
    scaleY = scale
    translationX = d * size.width * PageMediaTravel
}

private fun Modifier.exploreHeroTextDrift(pageOffset: () -> Float): Modifier = graphicsLayer {
    val d = pageOffset()
    translationX = d * size.width * (PageTextTravel + PageMediaTravel)
    alpha = (1f - abs(d) * 1.9f).coerceIn(0f, 1f)
}
