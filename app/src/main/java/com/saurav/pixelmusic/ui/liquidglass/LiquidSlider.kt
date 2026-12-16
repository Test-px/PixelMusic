package com.saurav.pixelmusic.ui.liquidglass

import androidx.annotation.IntRange
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderColors
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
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
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastCoerceIn
import androidx.compose.ui.util.fastRoundToInt
import androidx.compose.ui.util.lerp
import com.saurav.pixelmusic.ui.liquidglass.backdrop.Backdrop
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

private fun snapSliderValue(
    raw: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
): Float {
    val coerced = raw.coerceIn(range)
    if (steps <= 0) return coerced
    val intervals = steps + 1
    val span = (range.endInclusive - range.start).coerceAtLeast(1e-6f)
    val fraction = ((coerced - range.start) / span).coerceIn(0f, 1f)
    val snappedFraction = (fraction * intervals).fastRoundToInt().toFloat() / intervals
    return (range.start + snappedFraction * span).coerceIn(range)
}

/**
 * Drop-in replacement for Material 3 [Slider] that renders [LiquidSlider]
 * when Liquid Glass is enabled on supported Android 15+ devices, and falls
 * back to the standard Material You [Slider] otherwise.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LiquidGlassSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    @IntRange(from = 0) steps: Int = 0,
    onValueChangeFinished: (() -> Unit)? = null,
    colors: SliderColors = SliderDefaults.colors(),
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
    thumb: (@Composable (SliderState) -> Unit)? = null,
    track: (@Composable (SliderState) -> Unit)? = null,
) {
    val useLiquidGlass = LocalGlassEffectConfig.current.globalEnabled && isGlassAllowed()
    if (useLiquidGlass) {
        val accentColor = MaterialTheme.colorScheme.primary
        val trackColor = MaterialTheme.colorScheme.surfaceVariant
        val surfaceColor = MaterialTheme.colorScheme.surfaceContainer
        val safeBackdrop = rememberCanvasBackdrop(
            remember(surfaceColor) {
                { drawRect(surfaceColor) }
            }
        )
        LiquidSlider(
            value = { value.coerceIn(valueRange) },
            onValueChange = { raw ->
                if (enabled) {
                    onValueChange(snapSliderValue(raw, valueRange, steps))
                }
            },
            onValueChangeFinished = onValueChangeFinished,
            valueRange = valueRange,
            steps = steps,
            backdrop = safeBackdrop,
            enabled = enabled,
            accentColor = accentColor,
            trackColor = trackColor,
            modifier = modifier.padding(vertical = 8.dp),
        )
    } else {
        if (thumb == null && track == null) {
            Slider(
                value = value,
                onValueChange = onValueChange,
                modifier = modifier,
                enabled = enabled,
                valueRange = valueRange,
                steps = steps,
                onValueChangeFinished = onValueChangeFinished,
                colors = colors,
                interactionSource = interactionSource,
            )
        } else {
            Slider(
                value = value,
                onValueChange = onValueChange,
                modifier = modifier,
                enabled = enabled,
                onValueChangeFinished = onValueChangeFinished,
                colors = colors,
                interactionSource = interactionSource,
                steps = steps,
                thumb = thumb ?: {
                    SliderDefaults.Thumb(
                        interactionSource = interactionSource,
                        colors = colors,
                        enabled = enabled,
                    )
                },
                track = track ?: { sliderState ->
                    SliderDefaults.Track(
                        colors = colors,
                        enabled = enabled,
                        sliderState = sliderState,
                    )
                },
                valueRange = valueRange,
            )
        }
    }
}

@Composable
fun LiquidSlider(
    value: () -> Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    visibilityThreshold: Float = 0.001f,
    backdrop: Backdrop,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    steps: Int = 0,
    onValueChangeFinished: (() -> Unit)? = null,
    accentColor: Color = Color(0xFF34C759),
    trackColor: Color = Color.White.copy(alpha = 0.22f),
    isPlaying: Boolean? = null,
    readOnly: Boolean = false,
) {
    val trackBackdrop = rememberLayerBackdrop()
    val capsuleShape = remember { RoundedCornerShape(percent = 50) }
    val currentOnValueChange by rememberUpdatedState(onValueChange)
    val currentOnValueChangeFinished by rememberUpdatedState(onValueChangeFinished)
    val currentValueRange by rememberUpdatedState(valueRange)
    val currentSteps by rememberUpdatedState(steps)
    val currentEnabled by rememberUpdatedState(enabled)
    val playingGlassProgress by animateFloatAsState(
        targetValue = if (isPlaying == true) 1f else 0f,
        animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing),
        label = "liquidSliderPlayingGlass",
    )

    val isInteractive = enabled && !readOnly

    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .graphicsLayer { alpha = if (enabled || readOnly) 1f else 0.45f },
        contentAlignment = Alignment.CenterStart,
    ) {
        val trackWidth = constraints.maxWidth.coerceAtLeast(1)
        val currentTrackWidth by rememberUpdatedState(trackWidth)

        val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
        val animationScope = rememberCoroutineScope()
        var didDrag by remember { mutableStateOf(false) }
        var isDragging by remember { mutableStateOf(false) }

        val isMediaProgress = isPlaying != null
        val dampedDragAnimation = remember(animationScope, valueRange, isMediaProgress) {
            DampedDragAnimation(
                animationScope = animationScope,
                initialValue = value().coerceIn(valueRange),
                valueRange = valueRange,
                visibilityThreshold = visibilityThreshold,
                initialScale = 1f,
                pressedScale = if (isMediaProgress) 1.35f else 1.5f,
                consumeDragEvents = true,
                onDragStarted = {
                    isDragging = true
                },
                onDragStopped = {
                    if (didDrag) {
                        val snapped = snapSliderValue(targetValue, currentValueRange, currentSteps)
                        currentOnValueChange(snapped)
                        if (snapped != targetValue) {
                            settleToValue(snapped)
                        }
                        currentOnValueChangeFinished?.invoke()
                    }
                    isDragging = false
                    didDrag = false
                },
                onDrag = { _, dragAmount ->
                    if (!didDrag) {
                        didDrag = dragAmount.x != 0f
                    }
                    val span = currentValueRange.endInclusive - currentValueRange.start
                    val delta = span * (dragAmount.x / currentTrackWidth.toFloat())
                    val newValue =
                        if (isLtr) (targetValue + delta).coerceIn(currentValueRange)
                        else (targetValue - delta).coerceIn(currentValueRange)
                    updateValue(newValue)
                },
            )
        }

        val externalValue = value().coerceIn(valueRange)
        LaunchedEffect(dampedDragAnimation, externalValue, isMediaProgress) {
            if (!isDragging && kotlin.math.abs(dampedDragAnimation.targetValue - externalValue) > visibilityThreshold) {
                if (isMediaProgress) {
                    dampedDragAnimation.snapValue(externalValue)
                } else {
                    dampedDragAnimation.animateToValue(externalValue)
                }
            }
        }

        LaunchedEffect(dampedDragAnimation) {
            var lastDispatched = Float.NaN
            while (true) {
                kotlinx.coroutines.delay(40L)
                if (isDragging && didDrag) {
                    val snapped = snapSliderValue(dampedDragAnimation.targetValue, currentValueRange, currentSteps)
                    if (snapped != lastDispatched) {
                        lastDispatched = snapped
                        currentOnValueChange(snapped)
                    }
                }
            }
        }

        Box(Modifier.layerBackdrop(trackBackdrop)) {
            Box(
                Modifier
                    .clip(capsuleShape)
                    .background(trackColor)
                    .then(
                        if (isInteractive) {
                            Modifier.pointerInput(animationScope) {
                                detectTapGestures { position ->
                                    if (!currentEnabled) return@detectTapGestures
                                    val span = currentValueRange.endInclusive - currentValueRange.start
                                    val delta = span * (position.x / currentTrackWidth.toFloat())
                                    val rawTarget =
                                        (if (isLtr) currentValueRange.start + delta
                                        else currentValueRange.endInclusive - delta)
                                            .coerceIn(currentValueRange)
                                    val targetValue = snapSliderValue(rawTarget, currentValueRange, currentSteps)
                                    dampedDragAnimation.animateToValue(targetValue)
                                    currentOnValueChange(targetValue)
                                    currentOnValueChangeFinished?.invoke()
                                }
                            }
                        } else {
                            Modifier
                        }
                    )
                    .height(6f.dp)
                    .fillMaxWidth(),
            )

            Box(
                Modifier
                    .clip(capsuleShape)
                    .background(accentColor)
                    .height(6f.dp)
                    .layout { measurable, constraints ->
                        val placeable = measurable.measure(constraints)
                        val width = (constraints.maxWidth * dampedDragAnimation.progress)
                            .fastRoundToInt()
                            .coerceIn(0, constraints.maxWidth)
                        layout(width, placeable.height) {
                            placeable.place(0, 0)
                        }
                    },
            )
        }

        Box(
            Modifier
                .graphicsLayer {
                    translationX =
                        (-size.width / 2f + trackWidth * dampedDragAnimation.progress)
                            .fastCoerceIn(-size.width / 4f, trackWidth - size.width * 3f / 4f) * if (isLtr) 1f else -1f
                }
                .then(if (isInteractive) dampedDragAnimation.modifier else Modifier)
                .drawBackdrop(
                    backdrop = rememberCombinedBackdrop(
                        backdrop,
                        rememberBackdrop(trackBackdrop) { drawBackdrop ->
                            val progress = if (isMediaProgress) {
                                maxOf(playingGlassProgress, dampedDragAnimation.pressProgress)
                            } else {
                                dampedDragAnimation.pressProgress
                            }
                            val scaleX = lerp(2f / 3f, 1f, progress)
                            val scaleY = lerp(0f, 1f, progress)
                            scale(scaleX, scaleY) {
                                drawBackdrop()
                            }
                        },
                    ),
                    shape = { capsuleShape },
                    effects = {
                        val progress = if (isMediaProgress) {
                            maxOf(playingGlassProgress, dampedDragAnimation.pressProgress)
                        } else {
                            dampedDragAnimation.pressProgress
                        }
                        blur(8f.dp.toPx() * (1f - progress))
                        lens(
                            10f.dp.toPx() * progress,
                            14f.dp.toPx() * progress,
                            chromaticAberration = true,
                        )
                    },
                    highlight = {
                        val progress = if (isMediaProgress) {
                            maxOf(playingGlassProgress, dampedDragAnimation.pressProgress)
                        } else {
                            dampedDragAnimation.pressProgress
                        }
                        Highlight.Ambient.copy(
                            width = Highlight.Ambient.width / 1.5f,
                            blurRadius = Highlight.Ambient.blurRadius / 1.5f,
                            alpha = progress,
                        )
                    },
                    shadow = {
                        Shadow(
                            radius = 4f.dp,
                            color = Color.Black.copy(alpha = 0.05f),
                        )
                    },
                    innerShadow = {
                        val progress = if (isMediaProgress) {
                            maxOf(playingGlassProgress, dampedDragAnimation.pressProgress)
                        } else {
                            dampedDragAnimation.pressProgress
                        }
                        InnerShadow(
                            radius = 4f.dp * progress,
                            alpha = progress,
                        )
                    },
                    layerBlock = {
                        scaleX = dampedDragAnimation.scaleX
                        scaleY = dampedDragAnimation.scaleY
                        val velocity = dampedDragAnimation.velocity / 10f
                        scaleX /= 1f - (velocity * 0.75f).fastCoerceIn(-0.2f, 0.2f)
                        scaleY *= 1f - (velocity * 0.25f).fastCoerceIn(-0.2f, 0.2f)
                    },
                    onDrawSurface = {
                        val progress = if (isMediaProgress) {
                            maxOf(playingGlassProgress, dampedDragAnimation.pressProgress)
                        } else {
                            dampedDragAnimation.pressProgress
                        }
                        drawRect(Color.White.copy(alpha = 1f - progress))
                    },
                )
                .size(40f.dp, 24f.dp),
        )
    }
}
