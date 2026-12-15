package com.saurav.pixelmusic.ui.liquidglass

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastCoerceIn
import androidx.compose.ui.util.fastRoundToInt
import com.saurav.pixelmusic.ui.liquidglass.backdrop.backdrops.layerBackdrop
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
import com.saurav.pixelmusic.ui.theme.LocalPixelMusicDarkTheme
import kotlinx.coroutines.launch
import kotlin.math.abs

private val SegmentedControlHeight = 44.dp
private val SegmentedIndicatorPadding = 4.dp
private val SegmentedMinSlotWidth = 96.dp
private const val ConvxPressedScale = 78f / 56f

/**
 * Liquid Glass segmented control adapted from the Convx CupertinoSegmentedControl pack
 * and extended for arbitrary option counts:
 * - For <= 3 options (or when all options fit comfortably), divides the bar width evenly.
 * - For 4+ options, renders all options in an unbounded horizontal strip inside the capsule
 *   and supports hold-and-slide selection with automatic left/right edge scrolling.
 * - Uses Convx's 78f/56f (~1.393x) pressed height/width morphology and velocity stretch
 *   when holding or sliding the indicator pill.
 */
@Composable
fun LiquidSegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onOptionSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (options.isEmpty()) return

    val safeSelectedIndex = selectedIndex.coerceIn(0, options.lastIndex)
    val isDark = LocalPixelMusicDarkTheme.current
    val colorScheme = MaterialTheme.colorScheme
    val surfaceColor = colorScheme.surface
    val containerColor = if (isDark) {
        colorScheme.surfaceContainerHighest.copy(alpha = 0.56f)
    } else {
        colorScheme.surfaceContainerHigh.copy(alpha = 0.78f)
    }
    val indicatorColor = if (isDark) {
        colorScheme.surfaceContainerLow.copy(alpha = 0.92f)
    } else {
        Color.White.copy(alpha = 0.96f)
    }
    val separatorColor = colorScheme.outlineVariant.copy(alpha = 0.25f)
    val selectedTextColor = colorScheme.primary
    val unselectedTextColor = colorScheme.onSurfaceVariant

    // LiquidSegmentedControl is rendered inside screens that are descendants of
    // MainActivity's layerBackdrop(appBackdrop). Sampling LocalAppBackdrop from
    // inside its own subtree creates a RenderNode cycle and overflows
    // RenderThread's stack (SIGSEGV in libhwui computeTransformImpl). Use a
    // local surface CanvasBackdrop combined with a sibling trackBackdrop instead.
    val surfaceBackdrop = rememberCanvasBackdrop(
        remember(surfaceColor) { { drawRect(surfaceColor) } }
    )
    val trackBackdrop = rememberLayerBackdrop()
    val capsuleShape = remember { RoundedCornerShape(percent = 50) }
    val animationScope = rememberCoroutineScope()
    val density = LocalDensity.current
    val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
    val haptics = LocalHapticFeedback.current

    val currentOnOptionSelected by rememberUpdatedState(onOptionSelected)
    val currentOptionCount by rememberUpdatedState(options.size)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(SegmentedControlHeight)
    ) {
        val viewportWidthPx = with(density) { maxWidth.toPx().coerceAtLeast(1f) }
        val fitsWithoutScroll = options.size <= 3 || (SegmentedMinSlotWidth * options.size <= maxWidth)
        val slotWidthDp = if (fitsWithoutScroll) {
            maxWidth / options.size
        } else {
            maxOf(SegmentedMinSlotWidth, maxWidth / 3.4f)
        }
        val slotWidthPx = with(density) { slotWidthDp.toPx().coerceAtLeast(1f) }
        val totalContentWidthDp = slotWidthDp * options.size
        val maxScrollPx = with(density) { (totalContentWidthDp - maxWidth).coerceAtLeast(0.dp).toPx() }

        val currentSlotWidthPx by rememberUpdatedState(slotWidthPx)
        val currentViewportWidthPx by rememberUpdatedState(viewportWidthPx)
        val currentMaxScrollPx by rememberUpdatedState(maxScrollPx)

        val scrollOffset = remember { Animatable(0f) }
        var isDragging by remember { mutableStateOf(false) }
        var didDrag by remember { mutableStateOf(false) }
        var totalDragPx by remember { mutableFloatStateOf(0f) }
        var pressStartX by remember { mutableFloatStateOf(0f) }
        var lastPointerX by remember { mutableFloatStateOf(-1f) }
        var lastHapticIndex by remember { mutableIntStateOf(safeSelectedIndex) }
        var dragSettlingIndex by remember { mutableStateOf<Int?>(null) }

        val dampedDragAnimation = remember(animationScope, options.size, isLtr) {
            DampedDragAnimation(
                animationScope = animationScope,
                initialValue = safeSelectedIndex.toFloat(),
                valueRange = 0f..options.lastIndex.coerceAtLeast(1).toFloat(),
                visibilityThreshold = 0.001f,
                initialScale = 1f,
                pressedScale = ConvxPressedScale,
                consumeDragEvents = true,
                onDragStarted = { position ->
                    isDragging = true
                    didDrag = false
                    totalDragPx = 0f
                    pressStartX = position.x
                    lastPointerX = position.x
                    lastHapticIndex = targetValue.fastRoundToInt().coerceIn(0, currentOptionCount - 1)
                },
                onDragStopped = {
                    isDragging = false
                    lastPointerX = -1f
                    val count = currentOptionCount
                    val resolvedIndex = if (didDrag) {
                        targetValue.fastRoundToInt().coerceIn(0, count - 1)
                    } else {
                        val logicalX = if (isLtr) {
                            pressStartX + scrollOffset.value
                        } else {
                            (currentViewportWidthPx - pressStartX) + scrollOffset.value
                        }
                        (logicalX / currentSlotWidthPx).toInt().coerceIn(0, count - 1)
                    }
                    dragSettlingIndex = resolvedIndex
                    if (didDrag) {
                        settleToValue(resolvedIndex.toFloat())
                    } else {
                        animateToValue(resolvedIndex.toFloat())
                    }
                    if (currentMaxScrollPx > 0f) {
                        val centeredScroll = ((resolvedIndex + 0.5f) * currentSlotWidthPx - currentViewportWidthPx / 2f)
                            .coerceIn(0f, currentMaxScrollPx)
                        animationScope.launch {
                            scrollOffset.animateTo(
                                targetValue = centeredScroll,
                                animationSpec = spring(dampingRatio = 0.85f, stiffness = 420f),
                            )
                        }
                    }
                    currentOnOptionSelected(resolvedIndex)
                },
                onDrag = { _, dragAmount ->
                    if (dragAmount != Offset.Zero) {
                        totalDragPx += abs(dragAmount.x)
                        if (totalDragPx > 6f) {
                            didDrag = true
                        }
                    }
                    lastPointerX = (lastPointerX + dragAmount.x).coerceIn(0f, currentViewportWidthPx)
                    if (didDrag && currentSlotWidthPx > 0f) {
                        val maxIdx = (currentOptionCount - 1).coerceAtLeast(0).toFloat()
                        val deltaIdx = (dragAmount.x / currentSlotWidthPx) * if (isLtr) 1f else -1f
                        val nextVal = (targetValue + deltaIdx).fastCoerceIn(0f, maxIdx)
                        updateValue(nextVal)

                        val rounded = nextVal.fastRoundToInt().coerceIn(0, (currentOptionCount - 1).coerceAtLeast(0))
                        if (rounded != lastHapticIndex) {
                            lastHapticIndex = rounded
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                    }
                },
            )
        }

        // Sync indicator and scroll position when selection changes externally
        LaunchedEffect(safeSelectedIndex, dampedDragAnimation, maxScrollPx) {
            if (dragSettlingIndex == safeSelectedIndex) {
                dragSettlingIndex = null
            } else if (!isDragging && abs(dampedDragAnimation.targetValue - safeSelectedIndex.toFloat()) > 0.001f) {
                dampedDragAnimation.settleToValue(safeSelectedIndex.toFloat())
            }
            if (!isDragging) {
                val targetScroll = if (maxScrollPx > 0f) {
                    ((safeSelectedIndex + 0.5f) * slotWidthPx - viewportWidthPx / 2f)
                        .coerceIn(0f, maxScrollPx)
                } else {
                    0f
                }
                if (abs(scrollOffset.value - targetScroll) > 1f) {
                    scrollOffset.animateTo(
                        targetValue = targetScroll,
                        animationSpec = spring(dampingRatio = 0.85f, stiffness = 420f),
                    )
                }
            }
        }

        // Edge auto-scroll while holding & sliding near left/right edge for 4+ options
        LaunchedEffect(isDragging, maxScrollPx, slotWidthPx, viewportWidthPx, isLtr) {
            if (!isDragging || maxScrollPx <= 0f) return@LaunchedEffect
            val edgeZonePx = with(density) { 56.dp.toPx() }
            val maxStepPx = with(density) { 9.dp.toPx() }
            while (isDragging) {
                withFrameNanos { }
                if (!didDrag) continue
                val px = lastPointerX
                if (px < 0f) continue
                val dirMultiplier = if (isLtr) 1f else -1f
                val scrollDelta = when {
                    px > viewportWidthPx - edgeZonePx -> {
                        val intensity = ((px - (viewportWidthPx - edgeZonePx)) / edgeZonePx).coerceIn(0f, 1f)
                        maxStepPx * intensity * dirMultiplier
                    }
                    px < edgeZonePx -> {
                        val intensity = ((edgeZonePx - px) / edgeZonePx).coerceIn(0f, 1f)
                        -maxStepPx * intensity * dirMultiplier
                    }
                    else -> 0f
                }
                if (scrollDelta != 0f) {
                    val newScroll = (scrollOffset.value + scrollDelta).coerceIn(0f, maxScrollPx)
                    val appliedDelta = newScroll - scrollOffset.value
                    if (appliedDelta != 0f) {
                        scrollOffset.snapTo(newScroll)
                        val maxIdx = (currentOptionCount - 1).coerceAtLeast(0).toFloat()
                        val nextVal = (dampedDragAnimation.targetValue + appliedDelta / slotWidthPx)
                            .fastCoerceIn(0f, maxIdx)
                        dampedDragAnimation.updateValue(nextVal)
                        val rounded = nextVal.fastRoundToInt().coerceIn(0, (currentOptionCount - 1).coerceAtLeast(0))
                        if (rounded != lastHapticIndex) {
                            lastHapticIndex = rounded
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                    }
                }
            }
        }

        val activeVisualIndex = if (isDragging && didDrag) {
            dampedDragAnimation.value.fastRoundToInt().coerceIn(0, options.lastIndex)
        } else {
            safeSelectedIndex
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(SegmentedControlHeight)
                .then(dampedDragAnimation.modifier)
        ) {
            // Outer blurred liquid-glass capsule track (recorded into trackBackdrop for pill refraction)
            Spacer(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(SegmentedControlHeight)
                    .layerBackdrop(trackBackdrop)
                    .drawBackdrop(
                        backdrop = surfaceBackdrop,
                        shape = { capsuleShape },
                        effects = {
                            blur(8.dp.toPx())
                        },
                        highlight = {
                            Highlight.Ambient.copy(
                                width = Highlight.Ambient.width / 1.4f,
                                blurRadius = Highlight.Ambient.blurRadius / 1.4f,
                                alpha = if (isDark) 0.55f else 0.7f,
                            )
                        },
                        shadow = null,
                        onDrawSurface = {
                            drawRect(containerColor)
                        },
                    )
                    .drawBehind {
                        val scroll = scrollOffset.value
                        for (i in 1 until options.size) {
                            val x = if (isLtr) {
                                i * slotWidthPx - scroll
                            } else {
                                size.width - (i * slotWidthPx - scroll)
                            }
                            if (x > 8f && x < size.width - 8f) {
                                drawLine(
                                    color = separatorColor,
                                    start = Offset(x, size.height * 0.25f),
                                    end = Offset(x, size.height * 0.75f),
                                    strokeWidth = 1.dp.toPx(),
                                )
                            }
                        }
                    }
            )

            // Sliding refractive liquid-glass indicator pill (Convx height/scale + jelly velocity morphology)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(SegmentedControlHeight)
            ) {
                Spacer(
                    modifier = Modifier
                        .fillMaxWidth()
                        .wrapContentSize(Alignment.CenterStart)
                        .width(slotWidthDp)
                        .fillMaxHeight()
                        .graphicsLayer {
                            clip = false
                            val rawIndex = dampedDragAnimation.value.fastCoerceIn(0f, options.lastIndex.toFloat())
                            val logicalLeft = rawIndex * slotWidthPx - scrollOffset.value
                            val clampedLeft = logicalLeft.fastCoerceIn(0f, (viewportWidthPx - slotWidthPx).coerceAtLeast(0f))
                            translationX = if (isLtr) clampedLeft else -clampedLeft
                        }
                        .padding(SegmentedIndicatorPadding)
                        .graphicsLayer {
                            clip = false
                            scaleX = dampedDragAnimation.scaleX
                            scaleY = dampedDragAnimation.scaleY
                            val velocity = dampedDragAnimation.velocity / 10f
                            scaleX /= 1f - (velocity * 0.75f).fastCoerceIn(-0.2f, 0.2f)
                            scaleY *= 1f - (velocity * 0.25f).fastCoerceIn(-0.2f, 0.2f)
                        }
                        .drawBackdrop(
                            backdrop = rememberCombinedBackdrop(
                                surfaceBackdrop,
                                trackBackdrop,
                            ),
                            shape = { capsuleShape },
                            effects = {
                                val progress = dampedDragAnimation.pressProgress
                                lens(
                                    refractionHeight = 10.dp.toPx() * progress,
                                    refractionAmount = 14.dp.toPx() * progress,
                                    chromaticAberration = true,
                                )
                            },
                            highlight = {
                                Highlight.Default.copy(alpha = dampedDragAnimation.pressProgress)
                            },
                            shadow = {
                                Shadow(alpha = dampedDragAnimation.pressProgress)
                            },
                            innerShadow = {
                                val progress = dampedDragAnimation.pressProgress
                                InnerShadow(
                                    radius = 8.dp * progress,
                                    alpha = progress,
                                )
                            },
                            onDrawSurface = {
                                val progress = dampedDragAnimation.pressProgress
                                drawRect(
                                    indicatorColor,
                                    alpha = 1f - progress,
                                )
                                drawRect(Color.Black.copy(alpha = 0.03f * progress))
                            },
                        )
                )
            }

            // Clipped unbounded horizontally-sliding options row (shows all options without clamping)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(SegmentedControlHeight)
                    .clip(capsuleShape),
                contentAlignment = Alignment.CenterStart,
            ) {
                Row(
                    modifier = Modifier
                        .wrapContentWidth(Alignment.Start, unbounded = true)
                        .width(totalContentWidthDp)
                        .fillMaxHeight()
                        .graphicsLayer {
                            translationX = if (isLtr) -scrollOffset.value else scrollOffset.value
                        },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    options.forEachIndexed { index, label ->
                        val isSelected = index == activeVisualIndex
                        val textColor by animateColorAsState(
                            targetValue = if (isSelected) selectedTextColor else unselectedTextColor,
                            animationSpec = tween(durationMillis = 180),
                            label = "segmentedLabelColor",
                        )
                        Box(
                            modifier = Modifier
                                .width(slotWidthDp)
                                .fillMaxHeight()
                                .padding(horizontal = 6.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelLarge.copy(
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    textAlign = TextAlign.Center,
                                ),
                                color = textColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}
