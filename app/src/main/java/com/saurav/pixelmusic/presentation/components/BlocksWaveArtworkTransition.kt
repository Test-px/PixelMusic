package com.saurav.pixelmusic.presentation.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp

// Matches svg-spinners:blocks-wave (3x3 grid, diagonal stagger 0.1s, cell cycle 0.6s, scale 1.0 -> 0.18 -> 1.0)
private const val BlocksWaveGridSize = 3
private const val BlocksWaveDiagonalStagger = 0.10f
private const val BlocksWaveCellDuration = 0.60f
private const val BlocksWaveMinScale = 0.18f
internal const val BlocksWaveTransitionDurationMs = 560
internal const val BlocksWaveLoadingDebounceMs = 45L

internal sealed interface BlocksWaveVisual {
    data object Placeholder : BlocksWaveVisual
    data object Error : BlocksWaveVisual
    data class Loaded(val painter: Painter, val key: Any?) : BlocksWaveVisual
}

@Stable
internal class BlocksWaveTransitionState(
    initialVisual: BlocksWaveVisual = BlocksWaveVisual.Placeholder
) {
    var currentVisual by mutableStateOf<BlocksWaveVisual>(initialVisual)
        private set
    var previousVisual by mutableStateOf<BlocksWaveVisual?>(null)
        private set
    var hasSeenFirstLoad by mutableStateOf(false)
        private set
    val progress = Animatable(1f)

    suspend fun transitionTo(visual: BlocksWaveVisual, animate: Boolean) {
        if (isSameVisual(currentVisual, visual)) {
            hasSeenFirstLoad = true
            return
        }
        if (!animate) {
            previousVisual = null
            currentVisual = visual
            hasSeenFirstLoad = true
            progress.snapTo(1f)
            return
        }
        previousVisual = currentVisual
        currentVisual = visual
        hasSeenFirstLoad = true
        progress.snapTo(0f)
        progress.animateTo(
            targetValue = 1f,
            animationSpec = tween(
                durationMillis = BlocksWaveTransitionDurationMs,
                easing = LinearEasing
            )
        )
        previousVisual = null
    }

    private fun isSameVisual(a: BlocksWaveVisual, b: BlocksWaveVisual): Boolean {
        return when {
            a is BlocksWaveVisual.Placeholder && b is BlocksWaveVisual.Placeholder -> true
            a is BlocksWaveVisual.Error && b is BlocksWaveVisual.Error -> true
            a is BlocksWaveVisual.Loaded && b is BlocksWaveVisual.Loaded ->
                a.painter === b.painter && a.key == b.key
            else -> false
        }
    }
}

internal fun DrawScope.drawBlocksWaveTransition(
    previous: BlocksWaveVisual,
    current: BlocksWaveVisual,
    progress: Float,
    contentScale: ContentScale,
    alpha: Float,
    colorFilter: ColorFilter?,
    placeholderPainter: Painter,
    errorPainter: Painter,
    placeholderBackgroundColor: Color,
    placeholderIconColor: Color
) {
    if (size.width <= 0f || size.height <= 0f) return

    drawRect(color = placeholderBackgroundColor, alpha = alpha)

    val cellW = size.width / BlocksWaveGridSize
    val cellH = size.height / BlocksWaveGridSize

    for (row in 0 until BlocksWaveGridSize) {
        for (col in 0 until BlocksWaveGridSize) {
            val diagonal = col + row
            val start = diagonal * BlocksWaveDiagonalStagger
            val localProgress = ((progress - start) / BlocksWaveCellDuration).coerceIn(0f, 1f)

            val left = col * cellW
            val top = row * cellH
            val right = if (col == BlocksWaveGridSize - 1) size.width else left + cellW
            val bottom = if (row == BlocksWaveGridSize - 1) size.height else top + cellH

            if (localProgress <= 0f) {
                clipRect(
                    left = (left - 0.5f).coerceAtLeast(0f),
                    top = (top - 0.5f).coerceAtLeast(0f),
                    right = (right + 0.5f).coerceAtMost(size.width),
                    bottom = (bottom + 0.5f).coerceAtMost(size.height)
                ) {
                    drawBlocksWaveVisual(
                        visual = previous,
                        contentScale = contentScale,
                        alpha = alpha,
                        colorFilter = colorFilter,
                        placeholderPainter = placeholderPainter,
                        errorPainter = errorPainter,
                        placeholderBackgroundColor = placeholderBackgroundColor,
                        placeholderIconColor = placeholderIconColor
                    )
                }
            } else if (localProgress >= 1f) {
                clipRect(
                    left = (left - 0.5f).coerceAtLeast(0f),
                    top = (top - 0.5f).coerceAtLeast(0f),
                    right = (right + 0.5f).coerceAtMost(size.width),
                    bottom = (bottom + 0.5f).coerceAtMost(size.height)
                ) {
                    drawBlocksWaveVisual(
                        visual = current,
                        contentScale = contentScale,
                        alpha = alpha,
                        colorFilter = colorFilter,
                        placeholderPainter = placeholderPainter,
                        errorPainter = errorPainter,
                        placeholderBackgroundColor = placeholderBackgroundColor,
                        placeholderIconColor = placeholderIconColor
                    )
                }
            } else {
                val cx = (left + right) * 0.5f
                val cy = (top + bottom) * 0.5f
                val isShrinking = localProgress < 0.5f
                val halfT = if (isShrinking) localProgress * 2f else (localProgress - 0.5f) * 2f
                val eased = FastOutSlowInEasing.transform(halfT.coerceIn(0f, 1f))
                val tileScale = if (isShrinking) {
                    1f - (1f - BlocksWaveMinScale) * eased
                } else {
                    BlocksWaveMinScale + (1f - BlocksWaveMinScale) * eased
                }
                val tileAlpha = if (isShrinking) {
                    (1f - eased).coerceIn(0f, 1f)
                } else {
                    eased.coerceIn(0f, 1f)
                }
                val visual = if (isShrinking) previous else current

                if (tileAlpha > 0.01f) {
                    scale(scaleX = tileScale, scaleY = tileScale, pivot = Offset(cx, cy)) {
                        clipRect(left = left, top = top, right = right, bottom = bottom) {
                            drawBlocksWaveVisual(
                                visual = visual,
                                contentScale = contentScale,
                                alpha = alpha * tileAlpha,
                                colorFilter = colorFilter,
                                placeholderPainter = placeholderPainter,
                                errorPainter = errorPainter,
                                placeholderBackgroundColor = placeholderBackgroundColor,
                                placeholderIconColor = placeholderIconColor
                            )
                        }
                    }
                }
            }
        }
    }
}

internal fun DrawScope.drawBlocksWaveVisual(
    visual: BlocksWaveVisual,
    contentScale: ContentScale,
    alpha: Float,
    colorFilter: ColorFilter?,
    placeholderPainter: Painter,
    errorPainter: Painter,
    placeholderBackgroundColor: Color,
    placeholderIconColor: Color
) {
    when (visual) {
        is BlocksWaveVisual.Loaded -> {
            drawScaledPainter(
                painter = visual.painter,
                contentScale = contentScale,
                alpha = alpha,
                colorFilter = colorFilter
            )
        }
        is BlocksWaveVisual.Placeholder,
        is BlocksWaveVisual.Error -> {
            val iconPainter = if (visual is BlocksWaveVisual.Error) errorPainter else placeholderPainter
            drawRect(color = placeholderBackgroundColor, alpha = alpha)
            val minDim = minOf(size.width, size.height)
            if (minDim > 0f) {
                val iconSizePx = (minDim * 0.44f).coerceIn(
                    minimumValue = 18.dp.toPx().coerceAtMost(minDim),
                    maximumValue = 64.dp.toPx()
                )
                val dx = (size.width - iconSizePx) * 0.5f
                val dy = (size.height - iconSizePx) * 0.5f
                translate(left = dx, top = dy) {
                    with(iconPainter) {
                        draw(
                            size = Size(iconSizePx, iconSizePx),
                            alpha = alpha,
                            colorFilter = ColorFilter.tint(placeholderIconColor)
                        )
                    }
                }
            }
        }
    }
}

private fun DrawScope.drawScaledPainter(
    painter: Painter,
    contentScale: ContentScale,
    alpha: Float,
    colorFilter: ColorFilter?
) {
    val dstSize = size
    val srcSize = painter.intrinsicSize
    val drawSize = if (
        srcSize.isSpecified &&
        srcSize.width > 0f &&
        srcSize.height > 0f &&
        !srcSize.width.isInfinite() &&
        !srcSize.height.isInfinite()
    ) {
        val scaleFactor = contentScale.computeScaleFactor(srcSize, dstSize)
        Size(srcSize.width * scaleFactor.scaleX, srcSize.height * scaleFactor.scaleY)
    } else {
        dstSize
    }
    val dx = (dstSize.width - drawSize.width) * 0.5f
    val dy = (dstSize.height - drawSize.height) * 0.5f
    translate(left = dx, top = dy) {
        with(painter) {
            draw(size = drawSize, alpha = alpha, colorFilter = colorFilter)
        }
    }
}
