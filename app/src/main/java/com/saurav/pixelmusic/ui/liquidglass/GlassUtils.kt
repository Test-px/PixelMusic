package com.saurav.pixelmusic.ui.liquidglass

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastCoerceAtMost
import androidx.compose.ui.util.lerp
import androidx.core.graphics.ColorUtils
import com.saurav.pixelmusic.ui.liquidglass.backdrop.catalog.utils.InteractiveHighlight
import com.saurav.pixelmusic.ui.liquidglass.tokens.PixelGlassDesignTokens
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tanh

val LocalSampledChromeDark = compositionLocalOf<Boolean?> { null }
val LocalAmbientBackgroundColor = compositionLocalOf<State<Color>> { mutableStateOf(Color.Unspecified) }
val LocalAmbientDarkChrome = compositionLocalOf<State<Boolean>> { mutableStateOf(false) }
val LocalAccentColor = compositionLocalOf { PixelGlassDesignTokens.Colors.AccentRed }

fun Color.isHueless(): Boolean {
    val hsl = FloatArray(3)
    ColorUtils.colorToHSL(toArgb(), hsl)
    return hsl[1] < 0.08f
}

fun Color.asPuckTint(isDark: Boolean): Color {
    val hsl = FloatArray(3)
    ColorUtils.colorToHSL(toArgb(), hsl)
    hsl[1] = hsl[1].coerceIn(0.28f, 0.50f)
    hsl[2] = if (isDark) hsl[2].coerceIn(0.22f, 0.36f) else hsl[2].coerceIn(0.72f, 0.86f)
    return Color(ColorUtils.HSLToColor(hsl))
}

internal fun elasticStretchLayerBlock(
    interactiveHighlight: InteractiveHighlight,
    magnitude: Float = 1f,
): GraphicsLayerScope.() -> Unit = {
    val width = size.width
    val height = size.height

    val progress = interactiveHighlight.pressProgress
    val scale = lerp(1f, 1f + magnitude * 4f.dp.toPx() / size.height, progress)

    val maxOffset = size.minDimension
    val initialDerivative = 0.05f
    val offset = interactiveHighlight.offset
    translationX = magnitude * maxOffset * tanh(initialDerivative * offset.x / maxOffset)
    translationY = magnitude * maxOffset * tanh(initialDerivative * offset.y / maxOffset)

    val maxDragScale = magnitude * 4f.dp.toPx() / size.height
    val offsetAngle = atan2(offset.y, offset.x)
    scaleX = scale +
        maxDragScale * abs(cos(offsetAngle) * offset.x / size.maxDimension) *
        (width / height).fastCoerceAtMost(1f)
    scaleY = scale +
        maxDragScale * abs(sin(offsetAngle) * offset.y / size.maxDimension) *
        (height / width).fastCoerceAtMost(1f)
}

@Composable
internal fun rememberElasticStretch(): InteractiveHighlight {
    val animationScope = rememberCoroutineScope()
    return remember(animationScope) { InteractiveHighlight(animationScope) }
}

/**
 * Dark counterpart to the specular rim for PixelMusic glass surfaces.
 */
fun Modifier.outerDarkRim(
    shape: Shape,
    width: Dp = 1.6.dp,
    alpha: Float = 0.32f,
    angle: Float = 45f,
    insideOnly: Boolean = false,
): Modifier = drawWithCache {
    val inset = if (insideOnly) width.toPx() / 4f else 0f
    val outline = shape.createOutline(
        Size(size.width - inset * 2f, size.height - inset * 2f),
        layoutDirection,
        this,
    )
    val stroke = Stroke(width = if (insideOnly) width.toPx() / 2f else width.toPx())
    val center = Offset(size.width / 2f, size.height / 2f)
    fun flankBrush(axisDeg: Float): Brush {
        val a = axisDeg * (PI / 180f).toFloat()
        val dir = Offset(cos(a), sin(a))
        val reach = dir * (abs(dir.x) * size.width + abs(dir.y) * size.height) / 2f
        return Brush.linearGradient(
            0f to Color.Black.copy(alpha = alpha),
            0.5f to Color.Transparent,
            1f to Color.Black.copy(alpha = alpha),
            start = center - reach,
            end = center + reach,
        )
    }
    val firstBrush = flankBrush(angle)
    val secondBrush = flankBrush(angle + 90f)
    onDrawWithContent {
        drawContent()
        translate(inset, inset) {
            drawOutline(outline = outline, brush = firstBrush, style = stroke)
            drawOutline(outline = outline, brush = secondBrush, style = stroke)
        }
    }
}
