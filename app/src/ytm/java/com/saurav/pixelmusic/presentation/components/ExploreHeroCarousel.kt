package com.saurav.pixelmusic.presentation.components

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import coil.Coil
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Size as CoilSize
import coil.transform.Transformation
import com.saurav.pixelmusic.R
import com.saurav.pixelmusic.data.remote.youtube.upgradeThumbnailUrlToHighQuality
import com.saurav.pixelmusic.ui.theme.GoogleSansRounded
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import saurav.shru.pixelmusic.innertube.models.AlbumItem
import kotlin.math.abs
import kotlin.math.roundToInt

// Motion & optical tuning for PixelMusic Explore Hero
private const val HeroHeightFraction = 0.60f
private const val LandscapeHeroHeightFraction = 0.82f

private val HeroTransitionEasing = CubicBezierEasing(0.32f, 0f, 0.15f, 1f)
private const val HeroTransitionMillis = 900
private const val HeroAdvanceMillis = 5500L
private const val HeroPauseScrollThreshold = 0.08f
private const val HeroSwipeCommitThreshold = 0.16f

private const val HeroDarkDimAlpha = 0.28f
private val HeroDarkPillFill = Color.White.copy(alpha = 0.82f)
private val HeroDarkPillContent = Color(0xFF1C1C1C)
private val HeroDarkLabelColor = Color.White.copy(alpha = 0.78f)

/**
 * Full-bleed edge-to-edge New Releases hero carousel for PixelMusic's Explore screen.
 *
 * Uses a lightweight state-driven full-bleed blur crossfade (with Coil-cached off-main-thread
 * blurred bitmaps) instead of HorizontalPager(Int.MAX_VALUE) or live GPU RenderEffect / Offscreen
 * layers, guaranteeing zero sharp transition seams and zero HWUI RenderThread deadlocks during
 * screen navigation on Android 15/16.
 */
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
    val scope = rememberCoroutineScope()
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val heroHeightDp = configuration.screenHeightDp * if (isLandscape) LandscapeHeroHeightFraction else HeroHeightFraction
    val heroHeight = heroHeightDp.dp
    val heroAspectRatio = (configuration.screenWidthDp / heroHeightDp.coerceAtLeast(1f)).coerceIn(0.4f, 3.0f)
    val aspectBucket = (heroAspectRatio * 20f).roundToInt() / 20f
    val colorScheme = MaterialTheme.colorScheme
    val pageBackgroundColor = colorScheme.background
    val isLightTheme = pageBackgroundColor.luminance() > 0.5f
    val isSingleItem = albums.size == 1

    var currentIndex by rememberSaveable(albums.size) { mutableIntStateOf(0) }
    val safeCurrentIndex = currentIndex.coerceIn(0, albums.lastIndex)
    var previousIndex by remember(albums.size) { mutableIntStateOf(safeCurrentIndex) }
    var slideDirection by remember { mutableIntStateOf(1) }
    val transitionProgress = remember { Animatable(1f) }

    var isDragging by remember { mutableStateOf(false) }
    var dragDeltaPx by remember { mutableFloatStateOf(0f) }
    var heroWidthPx by remember { mutableFloatStateOf(1080f) }

    val lifecycle = LocalLifecycleOwner.current.lifecycle

    fun transitionTo(targetIndex: Int, direction: Int, initialProgress: Float = 0f) {
        if (isSingleItem) return
        val normalizedTarget = targetIndex.mod(albums.size)
        if (normalizedTarget == safeCurrentIndex && transitionProgress.value >= 0.999f) return
        previousIndex = safeCurrentIndex
        currentIndex = normalizedTarget
        slideDirection = direction
        scope.launch {
            transitionProgress.snapTo(initialProgress.coerceIn(0f, 1f))
            transitionProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = ((1f - initialProgress.coerceIn(0f, 1f)) * HeroTransitionMillis)
                        .roundToInt()
                        .coerceAtLeast(220),
                    easing = HeroTransitionEasing,
                ),
            )
        }
    }

    // Auto-advance every 5.5s; pauses while dragging, backgrounded, or scrolled past 8% of hero.
    if (!isSingleItem) {
        LaunchedEffect(albums.size, isDragging, lifecycle) {
            if (isDragging) return@LaunchedEffect
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (true) {
                    delay(HeroAdvanceMillis)
                    if (isDragging || heroScrollProgressProvider() > HeroPauseScrollThreshold) continue
                    val nextIndex = (currentIndex + 1).mod(albums.size)
                    previousIndex = currentIndex.coerceIn(0, albums.lastIndex)
                    currentIndex = nextIndex
                    slideDirection = 1
                    transitionProgress.snapTo(0f)
                    transitionProgress.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(HeroTransitionMillis, easing = HeroTransitionEasing),
                    )
                }
            }
        }

        // Prefetch the next album's sharp + blurred covers so transitions never flash unloaded frames.
        LaunchedEffect(safeCurrentIndex, albums, isLightTheme, aspectBucket) {
            val nextAlbum = albums[(safeCurrentIndex + 1).mod(albums.size)]
            val nextUrl = upgradeThumbnailUrlToHighQuality(nextAlbum.thumbnail) ?: nextAlbum.thumbnail
            if (!nextUrl.isNullOrBlank()) {
                val loader = Coil.imageLoader(context)
                loader.enqueue(
                    ImageRequest.Builder(context)
                        .data(nextUrl)
                        .size(1200)
                        .build()
                )
                loader.enqueue(
                    ImageRequest.Builder(context)
                        .data(nextUrl)
                        .size(220)
                        .transformations(HeroFullBlurTransformation(aspectBucket))
                        .allowHardware(false)
                        .build()
                )
                loader.enqueue(
                    ImageRequest.Builder(context)
                        .data(nextUrl)
                        .size(256)
                        .transformations(HeroEdgeBlurTransformation(isLightTheme, aspectBucket))
                        .allowHardware(false)
                        .build()
                )
            }
        }
    }

    // Compute live drag preview progress when user is swiping horizontally.
    val dragFraction = if (isDragging && heroWidthPx > 1f) {
        (dragDeltaPx / heroWidthPx).coerceIn(-1f, 1f)
    } else {
        0f
    }
    val dragActive = isDragging && abs(dragFraction) > 0.005f && !isSingleItem
    val dragDirection = if (dragFraction < 0f) 1 else -1
    val dragTargetIndex = (safeCurrentIndex + dragDirection).mod(albums.size)

    val outgoingAlbum = when {
        dragActive -> albums[safeCurrentIndex]
        else -> albums[previousIndex.coerceIn(0, albums.lastIndex)]
    }
    val incomingAlbum = when {
        dragActive -> albums[dragTargetIndex]
        else -> albums[safeCurrentIndex]
    }
    val progress = when {
        dragActive -> abs(dragFraction).coerceIn(0f, 1f)
        else -> transitionProgress.value.coerceIn(0f, 1f)
    }
    val activeDirection = if (dragActive) dragDirection else slideDirection
    val isTransitioning = dragActive || (progress < 0.999f && outgoingAlbum.browseId != incomingAlbum.browseId)

    val currentAlbum = albums[safeCurrentIndex]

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
                .background(pageBackgroundColor)
                .onSizeChanged { size ->
                    if (size.width > 0) heroWidthPx = size.width.toFloat()
                }
                .then(
                    if (!isSingleItem) {
                        Modifier.pointerInput(albums.size) {
                            detectHorizontalDragGestures(
                                onDragStart = {
                                    isDragging = true
                                    dragDeltaPx = 0f
                                },
                                onHorizontalDrag = { _, dragAmount ->
                                    dragDeltaPx += dragAmount
                                },
                                onDragEnd = {
                                    val fraction = if (heroWidthPx > 1f) dragDeltaPx / heroWidthPx else 0f
                                    isDragging = false
                                    dragDeltaPx = 0f
                                    if (abs(fraction) >= HeroSwipeCommitThreshold) {
                                        val dir = if (fraction < 0f) 1 else -1
                                        transitionTo(
                                            targetIndex = safeCurrentIndex + dir,
                                            direction = dir,
                                            initialProgress = abs(fraction).coerceIn(0.05f, 0.85f),
                                        )
                                    }
                                },
                                onDragCancel = {
                                    isDragging = false
                                    dragDeltaPx = 0f
                                },
                            )
                        }
                    } else {
                        Modifier
                    }
                )
                .clickable {
                    if (currentAlbum.browseId.isNotBlank()) {
                        onAlbumClick(currentAlbum)
                    }
                },
        ) {
            // Outgoing cover: dissolves into full blur and fades out softly (zero hard edges)
            if (isTransitioning) {
                HeroArtworkLayer(
                    album = outgoingAlbum,
                    aspectBucket = aspectBucket,
                    isLightTheme = isLightTheme,
                    layerAlpha = (1f - progress * 0.9f).coerceIn(0f, 1f),
                    blurMix = (progress * 1.6f).coerceIn(0f, 1f),
                    driftFraction = -activeDirection * progress,
                    zoomFraction = progress,
                )
            }

            // Incoming / active cover: fades in full-bleed from lush blur into crisp artwork
            HeroArtworkLayer(
                album = incomingAlbum,
                aspectBucket = aspectBucket,
                isLightTheme = isLightTheme,
                layerAlpha = if (isTransitioning) progress.coerceIn(0f, 1f) else 1f,
                blurMix = if (isTransitioning) (1f - ((progress - 0.2f) / 0.8f).coerceIn(0f, 1f)) else 0f,
                driftFraction = if (isTransitioning) activeDirection * (1f - progress) else 0f,
                zoomFraction = if (isTransitioning) (1f - progress) else 0f,
            )

            // Adaptive Light/Dark vertical scrim & seamless bottom melt into page background
            ExploreHeroScrims(
                isLightTheme = isLightTheme,
                pageBackgroundColor = pageBackgroundColor,
            )

            // Bottom-left editorial title, artist, and adaptive Play pill
            ExploreHeroTextOverlay(
                album = currentAlbum,
                isLightTheme = isLightTheme,
                transitionProgress = if (isTransitioning) progress else 1f,
                direction = activeDirection,
                onOpenAlbum = {
                    if (currentAlbum.browseId.isNotBlank()) {
                        onAlbumClick(currentAlbum)
                    }
                },
            )
        }

        // Compact page indicators + All New Releases link
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                repeat(albums.size) { idx ->
                    val isCurrent = safeCurrentIndex == idx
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
                            .clickable(enabled = !isCurrent && !isSingleItem) {
                                val dir = if (idx > safeCurrentIndex) 1 else -1
                                transitionTo(targetIndex = idx, direction = dir)
                            },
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

@Composable
private fun HeroArtworkLayer(
    album: AlbumItem,
    aspectBucket: Float,
    isLightTheme: Boolean,
    layerAlpha: Float,
    blurMix: Float,
    driftFraction: Float,
    zoomFraction: Float,
) {
    if (layerAlpha <= 0.005f) return

    val context = LocalContext.current
    val hqThumb = remember(album.thumbnail) {
        upgradeThumbnailUrlToHighQuality(album.thumbnail) ?: album.thumbnail
    }
    val edgeBlurRequest = remember(hqThumb, isLightTheme, aspectBucket) {
        if (hqThumb.isNullOrBlank()) null
        else ImageRequest.Builder(context)
            .data(hqThumb)
            .size(256)
            .transformations(HeroEdgeBlurTransformation(isLightTheme, aspectBucket))
            .crossfade(false)
            .allowHardware(false)
            .build()
    }
    val fullBlurRequest = remember(hqThumb, aspectBucket) {
        if (hqThumb.isNullOrBlank()) null
        else ImageRequest.Builder(context)
            .data(hqThumb)
            .size(220)
            .transformations(HeroFullBlurTransformation(aspectBucket))
            .crossfade(false)
            .allowHardware(false)
            .build()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                alpha = layerAlpha
                val scale = 1f + 0.08f * zoomFraction
                scaleX = scale
                scaleY = scale
                translationX = driftFraction * size.width * 0.08f
            },
    ) {
        // Crisp primary artwork
        SmartImage(
            crossfadeDurationMillis = 0,
            model = hqThumb,
            contentDescription = album.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )

        // Progressive top/bottom soft edge blur (settled state)
        if (edgeBlurRequest != null) {
            AsyncImage(
                model = edgeBlurRequest,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }

        // Full-frame dreamy blur overlay blended in smoothly during artwork transitions
        if (fullBlurRequest != null && blurMix > 0.01f) {
            AsyncImage(
                model = fullBlurRequest,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = blurMix },
            )
        }
    }
}

@Composable
private fun BoxScope.ExploreHeroTextOverlay(
    album: AlbumItem,
    isLightTheme: Boolean,
    transitionProgress: Float,
    direction: Int,
    onOpenAlbum: () -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    val artistLine = remember(album.artists) {
        album.artists?.joinToString(", ") { it.name }.orEmpty().ifBlank { "New Release" }
    }
    val labelText = remember(album.year) {
        if (album.year != null) "Featured Release • ${album.year}" else "Featured Release"
    }
    val eyebrowColor = if (isLightTheme) colorScheme.primary else HeroDarkLabelColor
    val titleColor = if (isLightTheme) colorScheme.onBackground else Color.White
    val artistColor = if (isLightTheme) {
        colorScheme.onBackground.copy(alpha = 0.78f)
    } else {
        Color.White.copy(alpha = 0.86f)
    }
    val pillFillColor = if (isLightTheme) colorScheme.primary else HeroDarkPillFill
    val pillContentColor = if (isLightTheme) colorScheme.onPrimary else HeroDarkPillContent

    Column(
        modifier = Modifier
            .align(Alignment.BottomStart)
            .fillMaxWidth()
            .padding(start = 20.dp, end = 20.dp, bottom = 26.dp)
            .graphicsLayer {
                val p = transitionProgress.coerceIn(0f, 1f)
                alpha = if (p < 0.999f) ((p - 0.15f) / 0.85f).coerceIn(0f, 1f) else 1f
                translationX = direction * (1f - p) * 28.dp.toPx()
            },
    ) {
        Text(
            text = labelText,
            fontFamily = GoogleSansRounded,
            fontWeight = FontWeight.SemiBold,
            style = MaterialTheme.typography.labelMedium,
            color = eyebrowColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )

        Spacer(modifier = Modifier.height(4.dp))

        Text(
            text = album.title,
            fontFamily = GoogleSansRounded,
            fontWeight = FontWeight.ExtraBold,
            style = MaterialTheme.typography.headlineMedium.copy(
                fontSize = 26.sp,
                lineHeight = 31.sp,
            ),
            color = titleColor,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )

        Spacer(modifier = Modifier.height(4.dp))

        Text(
            text = artistLine,
            fontFamily = GoogleSansRounded,
            fontWeight = FontWeight.Medium,
            style = MaterialTheme.typography.bodyMedium,
            color = artistColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )

        Spacer(modifier = Modifier.height(14.dp))

        ExploreHeroPlayPill(
            containerColor = pillFillColor,
            contentColor = pillContentColor,
            onClick = onOpenAlbum,
        )
    }
}

@Composable
private fun ExploreHeroPlayPill(
    containerColor: Color,
    contentColor: Color,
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
            .height(36.dp)
            .clip(RoundedCornerShape(50))
            .background(containerColor)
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
            tint = contentColor,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = "Listen Now",
            fontFamily = GoogleSansRounded,
            fontWeight = FontWeight.Bold,
            style = MaterialTheme.typography.labelLarge,
            color = contentColor,
        )
    }
}

@Composable
private fun BoxScope.ExploreHeroScrims(
    isLightTheme: Boolean,
    pageBackgroundColor: Color,
) {
    Box(
        modifier = Modifier
            .matchParentSize()
            .drawWithCache {
                if (isLightTheme) {
                    val topLightScrim = Brush.verticalGradient(
                        0.00f to pageBackgroundColor.copy(alpha = 0.80f),
                        0.12f to pageBackgroundColor.copy(alpha = 0.44f),
                        0.24f to pageBackgroundColor.copy(alpha = 0.12f),
                        0.36f to Color.Transparent,
                        startY = 0f,
                        endY = size.height,
                    )
                    val bottomLightMelt = Brush.verticalGradient(
                        0.36f to Color.Transparent,
                        0.54f to pageBackgroundColor.copy(alpha = 0.50f),
                        0.70f to pageBackgroundColor.copy(alpha = 0.86f),
                        0.85f to pageBackgroundColor.copy(alpha = 0.97f),
                        1.00f to pageBackgroundColor,
                        startY = 0f,
                        endY = size.height,
                    )
                    onDrawBehind {
                        drawRect(topLightScrim)
                        drawRect(bottomLightMelt)
                    }
                } else {
                    val topEnd = 0.40f
                    val bottomStart = 0.44f
                    val verticalScrim = Brush.verticalGradient(
                        0.00f to heroDarkScrim(0.56f),
                        0.18f to heroDarkScrim(0.24f),
                        topEnd to heroDarkScrim(0f),
                        bottomStart to heroDarkScrim(0f),
                        0.68f to heroDarkScrim(0.58f),
                        0.86f to pageBackgroundColor.copy(alpha = 0.92f),
                        1.00f to pageBackgroundColor,
                        startY = 0f,
                        endY = size.height,
                    )
                    val wordBackdrop = Brush.horizontalGradient(
                        0.00f to Color.Black.copy(alpha = 0.36f),
                        0.45f to Color.Black.copy(alpha = 0.14f),
                        0.78f to Color.Transparent,
                        endX = size.width,
                    )
                    onDrawBehind {
                        drawRect(verticalScrim)
                        drawRect(wordBackdrop)
                    }
                }
            },
    )
}

private fun heroDarkScrim(gradient: Float): Color =
    Color.Black.copy(alpha = 1f - (1f - HeroDarkDimAlpha) * (1f - gradient))

/**
 * Off-main-thread full-frame 2-pass separable box blur cached by Coil for smooth blurry transitions.
 */
private class HeroFullBlurTransformation(
    private val targetAspect: Float,
) : Transformation {
    override val cacheKey: String = "hero_full_blur_$targetAspect"

    override suspend fun transform(input: Bitmap, size: CoilSize): Bitmap {
        val (outW, outH, cropRect) = computeHeroCrop(input, targetAspect, maxDim = 180)
        val bmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        Canvas(bmp).drawBitmap(input, cropRect, Rect(0, 0, outW, outH), null)

        val pixels = IntArray(outW * outH)
        val temp = IntArray(outW * outH)
        bmp.getPixels(pixels, 0, outW, 0, 0, outW, outH)

        val radius = 14
        repeat(2) {
            heroBoxBlurHorizontal(pixels, temp, outW, outH, radius)
            heroBoxBlurVertical(temp, pixels, outW, outH, radius)
        }

        bmp.setPixels(pixels, 0, outW, 0, 0, outW, outH)
        return bmp
    }
}

/**
 * Off-main-thread 2-pass separable box blur + progressive top/bottom alpha fade cached by Coil.
 */
private class HeroEdgeBlurTransformation(
    private val isLightTheme: Boolean,
    private val targetAspect: Float,
) : Transformation {
    override val cacheKey: String = "hero_edge_blur_${isLightTheme}_$targetAspect"

    override suspend fun transform(input: Bitmap, size: CoilSize): Bitmap {
        val (outW, outH, cropRect) = computeHeroCrop(input, targetAspect, maxDim = 220)
        val bmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        Canvas(bmp).drawBitmap(input, cropRect, Rect(0, 0, outW, outH), null)

        val pixels = IntArray(outW * outH)
        val temp = IntArray(outW * outH)
        bmp.getPixels(pixels, 0, outW, 0, 0, outW, outH)

        val radius = 12
        repeat(2) {
            heroBoxBlurHorizontal(pixels, temp, outW, outH, radius)
            heroBoxBlurVertical(temp, pixels, outW, outH, radius)
        }

        val denom = (outH - 1).coerceAtLeast(1).toFloat()
        for (y in 0 until outH) {
            val alpha = (edgeMaskAlpha(y / denom, isLightTheme) * 255f).roundToInt().coerceIn(0, 255)
            val rowOffset = y * outW
            for (x in 0 until outW) {
                pixels[rowOffset + x] = (alpha shl 24) or (pixels[rowOffset + x] and 0x00FFFFFF)
            }
        }

        bmp.setPixels(pixels, 0, outW, 0, 0, outW, outH)
        return bmp
    }

    private fun edgeMaskAlpha(t: Float, light: Boolean): Float = if (light) {
        when {
            t <= 0.22f -> 0.80f * (1f - t / 0.22f)
            t <= 0.48f -> 0f
            t <= 0.72f -> 0.90f * ((t - 0.48f) / 0.24f)
            else -> 0.90f + 0.10f * ((t - 0.72f) / 0.28f)
        }
    } else {
        when {
            t <= 0.24f -> 0.85f * (1f - t / 0.24f)
            t <= 0.52f -> 0f
            t <= 0.76f -> 0.88f * ((t - 0.52f) / 0.24f)
            else -> 0.88f + 0.12f * ((t - 0.76f) / 0.24f)
        }
    }
}

private fun computeHeroCrop(input: Bitmap, targetAspect: Float, maxDim: Int): Triple<Int, Int, Rect> {
    val srcW = input.width.coerceAtLeast(1)
    val srcH = input.height.coerceAtLeast(1)
    val srcAspect = srcW.toFloat() / srcH.toFloat()

    val cropRect = if (srcAspect > targetAspect) {
        val cropW = (srcH * targetAspect).roundToInt().coerceIn(1, srcW)
        val left = (srcW - cropW) / 2
        Rect(left, 0, left + cropW, srcH)
    } else {
        val cropH = (srcW / targetAspect).roundToInt().coerceIn(1, srcH)
        val top = (srcH - cropH) / 2
        Rect(0, top, srcW, top + cropH)
    }

    val outW: Int
    val outH: Int
    if (targetAspect >= 1f) {
        outW = maxDim
        outH = (maxDim / targetAspect).roundToInt().coerceAtLeast(32)
    } else {
        outH = maxDim
        outW = (maxDim * targetAspect).roundToInt().coerceAtLeast(32)
    }
    return Triple(outW, outH, cropRect)
}

private fun heroBoxBlurHorizontal(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
    val window = r * 2 + 1
    for (y in 0 until h) {
        val rowOffset = y * w
        var rSum = 0
        var gSum = 0
        var bSum = 0
        for (i in -r..r) {
            val px = src[rowOffset + i.coerceIn(0, w - 1)]
            rSum += (px ushr 16) and 0xFF
            gSum += (px ushr 8) and 0xFF
            bSum += px and 0xFF
        }
        for (x in 0 until w) {
            dst[rowOffset + x] = (0xFF shl 24) or
                ((rSum / window) shl 16) or
                ((gSum / window) shl 8) or
                (bSum / window)
            val addPx = src[rowOffset + (x + r + 1).coerceAtMost(w - 1)]
            val subPx = src[rowOffset + (x - r).coerceAtLeast(0)]
            rSum += ((addPx ushr 16) and 0xFF) - ((subPx ushr 16) and 0xFF)
            gSum += ((addPx ushr 8) and 0xFF) - ((subPx ushr 8) and 0xFF)
            bSum += (addPx and 0xFF) - (subPx and 0xFF)
        }
    }
}

private fun heroBoxBlurVertical(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
    val window = r * 2 + 1
    for (x in 0 until w) {
        var rSum = 0
        var gSum = 0
        var bSum = 0
        for (i in -r..r) {
            val px = src[i.coerceIn(0, h - 1) * w + x]
            rSum += (px ushr 16) and 0xFF
            gSum += (px ushr 8) and 0xFF
            bSum += px and 0xFF
        }
        for (y in 0 until h) {
            dst[y * w + x] = (0xFF shl 24) or
                ((rSum / window) shl 16) or
                ((gSum / window) shl 8) or
                (bSum / window)
            val addPx = src[(y + r + 1).coerceAtMost(h - 1) * w + x]
            val subPx = src[(y - r).coerceAtLeast(0) * w + x]
            rSum += ((addPx ushr 16) and 0xFF) - ((subPx ushr 16) and 0xFF)
            gSum += ((addPx ushr 8) and 0xFF) - ((subPx ushr 8) and 0xFF)
            bSum += (addPx and 0xFF) - (subPx and 0xFF)
        }
    }
}
