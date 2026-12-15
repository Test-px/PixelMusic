package com.saurav.pixelmusic.presentation.components

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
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
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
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
import androidx.lifecycle.compose.currentStateAsState
import androidx.lifecycle.repeatOnLifecycle
import coil.Coil
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Size as CoilSize
import coil.transform.Transformation
import com.saurav.pixelmusic.R
import com.saurav.pixelmusic.data.model.Song
import com.saurav.pixelmusic.data.remote.youtube.upgradeThumbnailUrlToHighQuality
import com.saurav.pixelmusic.ui.liquidglass.LiquidPagerIndicator
import com.saurav.pixelmusic.ui.liquidglass.LocalGlassEffectConfig
import com.saurav.pixelmusic.ui.liquidglass.isGlassAllowed
import com.saurav.pixelmusic.ui.theme.GoogleSansRounded
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

// Motion & optical tuning created for PixelMusic Explore Hero
private const val HeroHeightFraction = 0.60f
private const val LandscapeHeroHeightFraction = 0.82f

private val HeroSlideEasing = CubicBezierEasing(0.32f, 0f, 0.15f, 1f)
private const val HeroSlideMillis = 1150
private const val HeroAdvanceMillis = 5500L
private const val HeroPauseScrollThreshold = 0.08f

private const val HeroDarkDimAlpha = 0.28f
private val HeroDarkPillFill = Color.White.copy(alpha = 0.82f)
private val HeroDarkPillContent = Color(0xFF1C1C1C)
private val HeroDarkLabelColor = Color.White.copy(alpha = 0.78f)

private const val PageMediaTravel = 0.18f
private const val PageTextTravel = 0.42f
private const val PageWipeFeather = 0.55f
private const val PageWipeTrail = 0.25f
private val PageSwitchBlur = 20.dp
private const val PageWipeCurveReach = 0.6f
private const val PageWipeFlat = 0.04f
private const val PageWipeSettled = 0.001f
private const val PageWipeHidden = 0.999f

private val FeatherEase = floatArrayOf(0f, 0.104f, 0.352f, 0.648f, 0.896f, 1f)

/**
 * Full-bleed edge-to-edge Recently Played hero carousel created for PixelMusic's Explore screen.
 *
 * Extends behind the status bar and floating Explore header, with progressive top & bottom
 * fade blur, a dreamy blurry curved wipe transition (without nested GraphicsLayer recordings
 * so screen transitions stay deadlock-free on Android 15/16 HWUI), and adaptive Light/Dark
 * Mode scrims and typography.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ExploreHeroCarousel(
    songs: List<Song>,
    currentSongId: String? = null,
    isPlaying: Boolean = false,
    onSongClick: (Song) -> Unit,
    onSeeAllHistory: () -> Unit,
    heroScrollProgressProvider: () -> Float = { 0f },
    modifier: Modifier = Modifier,
) {
    if (songs.isEmpty()) return

    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val heroHeightDp = configuration.screenHeightDp * if (isLandscape) LandscapeHeroHeightFraction else HeroHeightFraction
    val heroHeight = heroHeightDp.dp
    val heroAspectRatio = (configuration.screenWidthDp / heroHeightDp.coerceAtLeast(1f)).coerceIn(0.4f, 3.0f)
    val colorScheme = MaterialTheme.colorScheme
    val pageBackgroundColor = colorScheme.background
    val isLightTheme = pageBackgroundColor.luminance() > 0.5f

    val isSingleItem = songs.size == 1
    val pagerState = rememberPagerState(
        initialPage = if (isSingleItem) 0 else (Int.MAX_VALUE / 2) - ((Int.MAX_VALUE / 2) % songs.size),
        pageCount = { if (isSingleItem) 1 else Int.MAX_VALUE },
    )

    val dragging by pagerState.interactionSource.collectIsDraggedAsState()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val lifecycleState by lifecycle.currentStateAsState()
    val isHeroActive = lifecycleState.isAtLeast(Lifecycle.State.RESUMED)

    // Auto-advance every 5.5s; pauses while dragging, backgrounded, or scrolled past 8% of hero.
    if (!isSingleItem) {
        LaunchedEffect(pagerState, songs.size, dragging, lifecycle) {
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

        // Prefetch the next song cover so wipes never reveal an unloaded frame.
        LaunchedEffect(pagerState.currentPage, songs) {
            val nextSong = songs[(pagerState.currentPage + 1).mod(songs.size)]
            val nextUrl = upgradeThumbnailUrlToHighQuality(nextSong.albumArtUriString) ?: nextSong.albumArtUriString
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
                val song = songs[page.mod(songs.size)]
                val isThisSongPlaying = isPlaying && currentSongId != null && (
                    currentSongId == song.id ||
                        (song.youtubeId != null && currentSongId == "youtube_${song.youtubeId}")
                    )
                ExploreHeroPage(
                    song = song,
                    isThisSongPlaying = isThisSongPlaying,
                    pageOffset = { pagerState.offsetOf(page) },
                    wipeCurve = { wipeCurve },
                    blurEnabled = blurSupported,
                    isHeroActive = isHeroActive,
                    heroAspectRatio = heroAspectRatio,
                    isLightTheme = isLightTheme,
                    pageBackgroundColor = pageBackgroundColor,
                    onPlaySong = { onSongClick(song) },
                )
            }
        }

        // Compact page indicators + All History link
        val indicatorScope = rememberCoroutineScope()
        val useLiquidGlass = LocalGlassEffectConfig.current.globalEnabled && isGlassAllowed()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val activeIndex = pagerState.currentPage.mod(songs.size)
            if (useLiquidGlass && songs.size > 1) {
                LiquidPagerIndicator(
                    pageCount = songs.size,
                    currentPage = activeIndex,
                    currentPageOffsetFraction = pagerState.currentPageOffsetFraction,
                    isMoving = pagerState.isScrollInProgress,
                    onPageSelected = { targetIdx ->
                        val delta = targetIdx - activeIndex
                        if (delta != 0) {
                            indicatorScope.launch {
                                pagerState.animateScrollToPage(
                                    page = pagerState.currentPage + delta,
                                    animationSpec = tween(HeroSlideMillis, easing = HeroSlideEasing),
                                )
                            }
                        }
                    },
                    accentColor = colorScheme.primary,
                    trackColor = colorScheme.onSurfaceVariant.copy(alpha = 0.25f),
                )
            } else {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    repeat(songs.size) { idx ->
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
            }

            Text(
                text = "All History",
                fontFamily = GoogleSansRounded,
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.labelLarge,
                color = colorScheme.primary,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onSeeAllHistory)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}

private fun PagerState.offsetOf(page: Int): Float =
    (page - currentPage) - currentPageOffsetFraction

@Composable
private fun ExploreHeroPage(
    song: Song,
    isThisSongPlaying: Boolean,
    pageOffset: () -> Float,
    wipeCurve: () -> Float,
    blurEnabled: Boolean,
    isHeroActive: Boolean,
    heroAspectRatio: Float,
    isLightTheme: Boolean,
    pageBackgroundColor: Color,
    onPlaySong: () -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    val hqThumb = remember(song.albumArtUriString) {
        upgradeThumbnailUrlToHighQuality(song.albumArtUriString) ?: song.albumArtUriString
    }
    val artistLine = remember(song.displayArtist) {
        song.displayArtist.ifBlank { "Unknown Artist" }
    }
    val labelText = remember(song.album, song.title) {
        val albumName = song.album.takeIf {
            it.isNotBlank() &&
                !it.equals("YouTube Music", ignoreCase = true) &&
                !it.equals(song.title, ignoreCase = true) &&
                !it.equals("<unknown>", ignoreCase = true)
        }
        if (albumName != null) "Recently Played • $albumName" else "Recently Played"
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

    ExploreHeroFeatheredWipe(
        pageOffset = pageOffset,
        curve = wipeCurve,
        blurEnabled = blurEnabled,
        isActive = isHeroActive,
    ) {
        // Full-bleed artwork + Coil-cached progressive top/bottom fade blur overlay (zero nested RenderEffects)
        ExploreHeroMedia(
            imageUrl = hqThumb,
            contentDescription = song.title,
            heroAspectRatio = heroAspectRatio,
            isLightTheme = isLightTheme,
            onClick = onPlaySong,
            modifier = Modifier.exploreHeroMediaDrift(pageOffset),
        )

        // Adaptive Light/Dark vertical scrim & seamless bottom melt into page background
        ExploreHeroScrims(
            isLightTheme = isLightTheme,
            pageBackgroundColor = pageBackgroundColor,
        )

        // Bottom-left editorial title, artist, and adaptive Play pill
        Box(
            modifier = Modifier
                .matchParentSize()
                .exploreHeroTextDrift(pageOffset),
        ) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 20.dp, bottom = 26.dp),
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

                AnimatedContent(
                    targetState = song.title,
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
                        color = titleColor,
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
                    color = artistColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                Spacer(modifier = Modifier.height(14.dp))

                ExploreHeroPlayPill(
                    isPlaying = isThisSongPlaying,
                    containerColor = pillFillColor,
                    contentColor = pillContentColor,
                    onClick = onPlaySong,
                )
            }
        }
    }
}

/**
 * Stacked in-place feathered blurry wipe transition created for PixelMusic.
 *
 * Uses direct Offscreen RenderEffect + radial DstOut masking with zero nested
 * GraphicsLayer.record() calls, giving the dreamy blurry morph between covers
 * without HWUI RenderNode deadlocks during navigation transitions.
 */
@Composable
private fun ExploreHeroFeatheredWipe(
    pageOffset: () -> Float,
    curve: () -> Float,
    blurEnabled: Boolean,
    isActive: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val blurPx = if (blurEnabled) with(LocalDensity.current) { PageSwitchBlur.toPx() } else 0f
    val edge = remember { HeroWipeEdge() }

    Box(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer {
                val d = pageOffset()
                val a = abs(d)
                // Stack adjacent pages directly on top of each other BEFORE clipping so there is never a hard vertical seam
                translationX = -d * size.width
                alpha = when {
                    !isActive -> if (a >= 0.5f) 0f else 1f
                    a >= PageWipeHidden -> 0f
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
                val moving = a in PageWipeSettled..PageWipeHidden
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
                    heroFeatherStops(startFraction, inside = Color.Transparent, outside = Color.Black)
                } else {
                    heroFeatherStops(startFraction, inside = Color.Black, outside = Color.Transparent)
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

private class HeroWipeEdge {
    var incoming = false
    var centerX = 0f
    var centerY = 0f
    var inner = 0f
    var outer = 0f

    fun update(d: Float, size: Size, curve: Float, blurPx: Float): Boolean {
        val a = abs(d)
        if (a < PageWipeSettled || a >= PageWipeHidden) return false
        val w = size.width
        if (w <= 0f || size.height <= 0f) return false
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
            inner = r.coerceAtLeast(0f)
            outer = (r + feather).coerceAtLeast(1f)
        } else {
            inner = (r - feather * PageWipeTrail).coerceAtLeast(0f)
            outer = (inner + feather).coerceAtLeast(1f)
        }
        val erases = if (incoming) inner < to else outer > off
        return erases || (a * blurPx) > 0.5f
    }
}

private fun heroFeatherStops(start: Float, inside: Color, outside: Color): Array<Pair<Float, Color>> {
    val s = start.coerceIn(0f, 0.999f)
    return Array(FeatherEase.size) { i ->
        val t = i / (FeatherEase.size - 1f)
        (s + (1f - s) * t) to lerp(inside, outside, FeatherEase[i])
    }
}

@Composable
private fun ExploreHeroMedia(
    imageUrl: String?,
    contentDescription: String,
    heroAspectRatio: Float,
    isLightTheme: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val aspectBucket = (heroAspectRatio * 20f).roundToInt() / 20f
    val edgeBlurRequest = remember(imageUrl, isLightTheme, aspectBucket) {
        if (imageUrl.isNullOrBlank()) null
        else ImageRequest.Builder(context)
            .data(imageUrl)
            .size(256)
            .transformations(HeroEdgeBlurTransformation(isLightTheme, aspectBucket))
            .crossfade(260)
            .allowHardware(false)
            .build()
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .clickable(onClick = onClick),
    ) {
        // Sharp primary hero artwork
        SmartImage(
            crossfadeDurationMillis = 260,
            model = imageUrl,
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )

        // Coil-cached progressive top & bottom blur overlay (zero live Offscreen/RenderEffect layers,
        // preventing Android 15/16 HWUI RenderThread deadlocks during rounded screen transitions).
        if (edgeBlurRequest != null) {
            AsyncImage(
                model = edgeBlurRequest,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/**
 * Off-main-thread 2-pass separable box blur + progressive top/bottom alpha fade cached by Coil.
 * Eliminates nested live GPU RenderEffect + Offscreen layers inside the Explore hero pager.
 */
private class HeroEdgeBlurTransformation(
    private val isLightTheme: Boolean,
    private val targetAspect: Float,
) : Transformation {
    override val cacheKey: String = "hero_edge_blur_${isLightTheme}_$targetAspect"

    override suspend fun transform(input: Bitmap, size: CoilSize): Bitmap {
        val srcW = input.width.coerceAtLeast(1)
        val srcH = input.height.coerceAtLeast(1)
        val srcAspect = srcW.toFloat() / srcH.toFloat()

        // Center-crop to match the hero container aspect ratio so vertical alpha stops align accurately.
        val cropRect = if (srcAspect > targetAspect) {
            val cropW = (srcH * targetAspect).roundToInt().coerceIn(1, srcW)
            val left = (srcW - cropW) / 2
            Rect(left, 0, left + cropW, srcH)
        } else {
            val cropH = (srcW / targetAspect).roundToInt().coerceIn(1, srcH)
            val top = (srcH - cropH) / 2
            Rect(0, top, srcW, top + cropH)
        }

        val maxDim = 220
        val outW: Int
        val outH: Int
        if (targetAspect >= 1f) {
            outW = maxDim
            outH = (maxDim / targetAspect).roundToInt().coerceAtLeast(32)
        } else {
            outH = maxDim
            outW = (maxDim * targetAspect).roundToInt().coerceAtLeast(32)
        }

        val bmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        Canvas(bmp).drawBitmap(input, cropRect, Rect(0, 0, outW, outH), null)

        val pixels = IntArray(outW * outH)
        val temp = IntArray(outW * outH)
        bmp.getPixels(pixels, 0, outW, 0, 0, outW, outH)

        val radius = 12
        repeat(2) {
            boxBlurHorizontal(pixels, temp, outW, outH, radius)
            boxBlurVertical(temp, pixels, outW, outH, radius)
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

    private fun boxBlurHorizontal(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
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

    private fun boxBlurVertical(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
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
}

@Composable
private fun ExploreHeroPlayPill(
    isPlaying: Boolean,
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
            painter = painterResource(
                if (isPlaying) R.drawable.rounded_pause_filled_24
                else R.drawable.rounded_play_arrow_filled_24
            ),
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = if (isPlaying) "Pause" else "Play Now",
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
                    // Light Mode: luminous top veil for crisp dark status bar icons, and a pure
                    // light-background bottom melt with zero muddy black-under-white overlap.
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
                    // Dark Mode: cinematic dark vignette & seamless melt into dark page background.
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
