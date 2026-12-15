package com.saurav.pixelmusic.ui.liquidglass

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastCoerceIn
import androidx.compose.ui.util.fastRoundToInt
import androidx.compose.ui.util.lerp
import com.saurav.pixelmusic.ui.liquidglass.backdrop.backdrops.layerBackdrop
import com.saurav.pixelmusic.ui.liquidglass.backdrop.backdrops.rememberBackdrop
import com.saurav.pixelmusic.ui.liquidglass.backdrop.backdrops.rememberCanvasBackdrop
import com.saurav.pixelmusic.ui.liquidglass.backdrop.backdrops.rememberCombinedBackdrop
import com.saurav.pixelmusic.ui.liquidglass.backdrop.backdrops.rememberLayerBackdrop
import com.saurav.pixelmusic.ui.liquidglass.backdrop.catalog.utils.DampedDragAnimation
import com.saurav.pixelmusic.ui.liquidglass.backdrop.drawBackdrop
import com.saurav.pixelmusic.ui.liquidglass.backdrop.effects.blur
import com.saurav.pixelmusic.ui.liquidglass.backdrop.effects.lens
import com.saurav.pixelmusic.ui.liquidglass.backdrop.highlight.Highlight
import com.saurav.pixelmusic.ui.liquidglass.backdrop.shadow.InnerShadow
import com.saurav.pixelmusic.ui.liquidglass.backdrop.shadow.Shadow

/**
 * Split-segment Liquid Glass pager indicator adapted from [LiquidSlider]:
 * - Track is split into discrete pill segments per page.
 * - Thumb is a sleek pill that turns into translucent refractive liquid glass while
 *   auto-sliding, swiping, or dragging, and settles cleanly to solid white when stopped.
 */
@Composable
fun LiquidPagerIndicator(
    pageCount: Int,
    currentPage: Int,
    currentPageOffsetFraction: Float = 0f,
    isMoving: Boolean = false,
    onPageSelected: (Int) -> Unit = {},
    modifier: Modifier = Modifier,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.25f),
    segmentWidth: Dp = 18.dp,
    segmentHeight: Dp = 5.dp,
    segmentGap: Dp = 6.dp,
    thumbWidth: Dp = 28.dp,
    thumbHeight: Dp = 16.dp,
) {
    if (pageCount <= 1) return

    val safePage = currentPage.mod(pageCount)
    val surfaceColor = MaterialTheme.colorScheme.background
    val surfaceBackdrop = rememberCanvasBackdrop(
        remember(surfaceColor) {
            { drawRect(surfaceColor) }
        }
    )
    val trackBackdrop = rememberLayerBackdrop()
    val capsuleShape = remember { RoundedCornerShape(percent = 50) }
    val density = LocalDensity.current
    val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
    val animationScope = rememberCoroutineScope()
    val currentOnPageSelected by rememberUpdatedState(onPageSelected)

    val maxIndex = (pageCount - 1).coerceAtLeast(1)
    val totalTrackWidthDp = segmentWidth * pageCount + segmentGap * (pageCount - 1)
    val totalTrackWidthPx = with(density) { totalTrackWidthDp.toPx() }.coerceAtLeast(1f)
    val segmentWidthPx = with(density) { segmentWidth.toPx() }
    val segmentGapPx = with(density) { segmentGap.toPx() }
    val stepPx = segmentWidthPx + segmentGapPx
    val firstCenterPx = segmentWidthPx / 2f
    val lastCenterPx = totalTrackWidthPx - segmentWidthPx / 2f
    val travelSpanPx = (lastCenterPx - firstCenterPx).coerceAtLeast(1f)

    var didDrag by remember { mutableStateOf(false) }
    var isDragging by remember { mutableStateOf(false) }
    val activeGlassProgress by animateFloatAsState(
        targetValue = if (isMoving || isDragging) 1f else 0f,
        animationSpec = tween(durationMillis = if (isMoving || isDragging) 180 else 280, easing = FastOutSlowInEasing),
        label = "liquidPagerIndicatorGlass",
    )

    val dampedDragAnimation = remember(animationScope, pageCount) {
        DampedDragAnimation(
            animationScope = animationScope,
            initialValue = (safePage.toFloat() / maxIndex.toFloat()).coerceIn(0f, 1f),
            valueRange = 0f..1f,
            visibilityThreshold = 0.001f,
            initialScale = 1f,
            pressedScale = 1.32f,
            consumeDragEvents = true,
            onDragStarted = {
                isDragging = true
            },
            onDragStopped = {
                if (didDrag) {
                    val targetPage = (targetValue * maxIndex).fastRoundToInt().coerceIn(0, pageCount - 1)
                    settleToValue(targetPage.toFloat() / maxIndex.toFloat())
                    currentOnPageSelected(targetPage)
                }
                isDragging = false
                didDrag = false
            },
            onDrag = { _, dragAmount ->
                if (!didDrag) {
                    didDrag = dragAmount.x != 0f
                }
                val delta = dragAmount.x / travelSpanPx
                val newValue =
                    if (isLtr) (targetValue + delta).coerceIn(0f, 1f)
                    else (targetValue - delta).coerceIn(0f, 1f)
                updateValue(newValue)
            },
        )
    }

    val rawContinuousPage = safePage + currentPageOffsetFraction
    val isWrapping = rawContinuousPage < 0f || rawContinuousPage > maxIndex.toFloat()
    val targetFraction = (safePage.toFloat() / maxIndex.toFloat()).coerceIn(0f, 1f)

    // Keep thumb synced without calling animateToValue() (which re-triggers press()
    // and can leave pressProgress elevated after auto-scroll settles).
    LaunchedEffect(dampedDragAnimation, safePage, currentPageOffsetFraction, isMoving, isDragging) {
        if (isDragging) return@LaunchedEffect
        if (isMoving && !isWrapping) {
            val continuousFraction = (rawContinuousPage / maxIndex.toFloat()).coerceIn(0f, 1f)
            dampedDragAnimation.snapValue(continuousFraction)
        } else if (kotlin.math.abs(dampedDragAnimation.value - targetFraction) > 0.001f) {
            dampedDragAnimation.settleToValue(targetFraction)
        }
    }

    Box(
        modifier = modifier
            .width(totalTrackWidthDp)
            .height(thumbHeight * 1.5f),
        contentAlignment = Alignment.CenterStart,
    ) {
        // Split segment track
        Row(
            modifier = Modifier
                .layerBackdrop(trackBackdrop)
                .pointerInput(animationScope, pageCount) {
                    detectTapGestures { offset ->
                        val localX = if (isLtr) offset.x else (totalTrackWidthPx - offset.x)
                        val tappedIndex = (localX / stepPx).toInt().coerceIn(0, pageCount - 1)
                        dampedDragAnimation.settleToValue(tappedIndex.toFloat() / maxIndex.toFloat())
                        currentOnPageSelected(tappedIndex)
                    }
                },
            horizontalArrangement = Arrangement.spacedBy(segmentGap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            repeat(pageCount) { index ->
                val isSelected = index == safePage
                Box(
                    modifier = Modifier
                        .width(segmentWidth)
                        .height(segmentHeight)
                        .clip(capsuleShape)
                        .background(if (isSelected) accentColor else trackColor),
                )
            }
        }

        // Pill liquid glass / solid white thumb
        Box(
            Modifier
                .graphicsLayer {
                    val centerX = firstCenterPx + travelSpanPx * dampedDragAnimation.progress
                    translationX = (centerX - size.width / 2f)
                        .fastCoerceIn(-size.width / 6f, totalTrackWidthPx - size.width * 5f / 6f) *
                        if (isLtr) 1f else -1f
                }
                .then(dampedDragAnimation.modifier)
                .drawBackdrop(
                    backdrop = rememberCombinedBackdrop(
                        surfaceBackdrop,
                        rememberBackdrop(trackBackdrop) { drawBackdrop ->
                            val progress = maxOf(activeGlassProgress, dampedDragAnimation.pressProgress)
                            val scaleX = lerp(2f / 3f, 1f, progress)
                            val scaleY = lerp(0f, 1f, progress)
                            scale(scaleX, scaleY) {
                                drawBackdrop()
                            }
                        },
                    ),
                    shape = { capsuleShape },
                    effects = {
                        val progress = maxOf(activeGlassProgress, dampedDragAnimation.pressProgress)
                        val minHalf = minOf(size.width, size.height) * 0.5f
                        blur(6f.dp.toPx() * (1f - progress))
                        lens(
                            refractionHeight = (minHalf * 0.6f) * progress,
                            refractionAmount = (minHalf * 0.95f) * progress,
                            chromaticAberration = true,
                            chromaticAberrationAmount = 0.45f,
                        )
                    },
                    highlight = {
                        val progress = maxOf(activeGlassProgress, dampedDragAnimation.pressProgress)
                        Highlight.Ambient.copy(
                            width = Highlight.Ambient.width / 1.5f,
                            blurRadius = Highlight.Ambient.blurRadius / 1.5f,
                            alpha = progress,
                        )
                    },
                    shadow = {
                        Shadow(
                            radius = 4f.dp,
                            color = Color.Black.copy(alpha = 0.12f),
                        )
                    },
                    innerShadow = {
                        val progress = maxOf(activeGlassProgress, dampedDragAnimation.pressProgress)
                        InnerShadow(
                            radius = 4f.dp * progress,
                            alpha = progress,
                        )
                    },
                    layerBlock = {
                        val moveScale = if (isMoving && dampedDragAnimation.pressProgress < 0.05f) 1.15f else 1f
                        scaleX = dampedDragAnimation.scaleX * moveScale
                        scaleY = dampedDragAnimation.scaleY * moveScale
                        val velocity = dampedDragAnimation.velocity / 10f
                        scaleX /= 1f - (velocity * 0.75f).fastCoerceIn(-0.2f, 0.2f)
                        scaleY *= 1f - (velocity * 0.25f).fastCoerceIn(-0.2f, 0.2f)
                    },
                    onDrawSurface = {
                        val progress = maxOf(activeGlassProgress, dampedDragAnimation.pressProgress)
                        drawRect(Color.White.copy(alpha = 1f - progress))
                        drawRect(Color.White.copy(alpha = 0.12f * progress))
                    },
                )
                .size(thumbWidth, thumbHeight),
        )
    }
}
