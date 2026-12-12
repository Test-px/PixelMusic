package com.saurav.pixelmusic.ui.liquidglass

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.saurav.pixelmusic.presentation.components.expressiveGroupedCardShape
import com.saurav.pixelmusic.ui.liquidglass.shapes.ContinuousCapsule
import com.saurav.pixelmusic.ui.liquidglass.shapes.ContinuousRoundedRectangle
import com.saurav.pixelmusic.ui.liquidglass.tokens.GlassTintTokens
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Astryx Design System tokens & layered surface roles adapted for PixelMusic Liquid Glass.
 * Layer hierarchy mirrors Astryx color architecture: Body -> Surface -> Card -> Popover.
 */
object AstryxGlassTokens {
    // Spacing scale (4dp base rhythm)
    val Space1 = 4.dp
    val Space2 = 8.dp
    val Space3 = 12.dp
    val Space4 = 16.dp
    val Space5 = 20.dp
    val Space6 = 24.dp

    // Shape scale (Astryx inner -> element -> container -> page -> pill)
    val RadiusInner = 4.dp
    val RadiusElement = 8.dp
    val RadiusGroupedInner = 6.dp
    val RadiusContainer = 16.dp
    val RadiusGroupedOuter = 24.dp
    val RadiusPage = 28.dp

    val BorderWidth = 1.dp
    val HairlineWidth = 0.65.dp

    fun concentricCorner(outer: Dp, padding: Dp): Dp =
        (outer - padding).coerceAtLeast(RadiusInner)
}

enum class AstryxGlassSurfaceRole {
    Surface,
    Card,
    Popover,
    AccentCard,
    SubtleChip,
}

enum class AstryxGlassElevation(val shadowDp: Dp) {
    None(0.dp),
    Low(2.dp),
    Med(6.dp),
    High(14.dp),
}

@Immutable
data class AstryxGlassResolvedStyle(
    val fillColor: Color,
    val topSheenAlpha: Float,
    val rimPrimaryColor: Color,
    val rimSecondaryColor: Color,
    val outerBorderColor: Color,
    val strokePxFactor: Float,
)

@Composable
fun isLiquidGlassActive(): Boolean =
    LocalGlassEffectConfig.current.globalEnabled && isGlassAllowed()

@Composable
fun glassSurfaceColor(defaultColor: Color): Color =
    if (isLiquidGlassActive()) Color.Transparent else defaultColor

@Composable
@ReadOnlyComposable
fun glassContainerShape(corner: Dp): Shape =
    if (LocalGlassEffectConfig.current.globalEnabled) {
        ContinuousRoundedRectangle(corner)
    } else {
        RoundedCornerShape(corner)
    }

@Composable
fun astryxGroupedGlassShape(index: Int, totalCount: Int): Shape {
    if (!isLiquidGlassActive()) return expressiveGroupedCardShape(index, totalCount)
    val outer = AstryxGlassTokens.RadiusGroupedOuter
    val inner = AstryxGlassTokens.RadiusGroupedInner
    return when {
        totalCount <= 1 -> ContinuousRoundedRectangle(outer)
        index == 0 -> ContinuousRoundedRectangle(topStart = outer, topEnd = outer, bottomStart = inner, bottomEnd = inner)
        index == totalCount - 1 -> ContinuousRoundedRectangle(topStart = inner, topEnd = inner, bottomStart = outer, bottomEnd = outer)
        else -> ContinuousRoundedRectangle(inner)
    }
}

fun resolveAstryxGlassStyle(
    colorScheme: ColorScheme,
    config: GlassEffectConfig,
    role: AstryxGlassSurfaceRole,
    tintOverride: Color = Color.Unspecified,
): AstryxGlassResolvedStyle {
    val isDark = colorScheme.surface.luminance() <= 0.5f
    val opacitySlider = config.surfaceOpacity.coerceIn(0f, 1f)
    val styleScale = when (config.style) {
        GlassStyle.LIQUID -> 1f
        GlassStyle.BLUR -> 1.06f
        GlassStyle.TRANSPARENT -> 0.72f
    }
    val rimStrength = when (config.style) {
        GlassStyle.LIQUID -> 1f
        GlassStyle.BLUR -> 0.55f
        GlassStyle.TRANSPARENT -> 1.1f
    } * (config.highlightOpacity / 0.55f).coerceIn(0.4f, 1.4f)

    val baseFill = when (role) {
        AstryxGlassSurfaceRole.Surface -> if (isDark) {
            lerp(colorScheme.surfaceContainer, colorScheme.surfaceBright, 0.14f)
        } else {
            lerp(colorScheme.surfaceContainerLowest, colorScheme.surfaceContainer, 0.28f)
        }
        AstryxGlassSurfaceRole.Card -> if (isDark) {
            lerp(colorScheme.surfaceContainerHigh, colorScheme.primaryContainer, 0.10f)
        } else {
            lerp(Color.White, colorScheme.surfaceContainerLow, 0.32f)
        }
        AstryxGlassSurfaceRole.Popover -> if (isDark) {
            lerp(colorScheme.surfaceContainerHighest, colorScheme.surfaceContainerHigh, 0.35f)
        } else {
            lerp(Color.White, colorScheme.surfaceContainerLowest, 0.40f)
        }
        AstryxGlassSurfaceRole.AccentCard -> if (tintOverride.isSpecified) {
            tintOverride
        } else {
            colorScheme.primaryContainer
        }
        AstryxGlassSurfaceRole.SubtleChip -> if (isDark) {
            lerp(colorScheme.surfaceContainerHigh, colorScheme.primary, 0.12f)
        } else {
            lerp(Color.White, colorScheme.primaryContainer, 0.22f)
        }
    }

    val effectiveSource = if (tintOverride.isSpecified && role != AstryxGlassSurfaceRole.AccentCard) {
        lerp(baseFill, tintOverride, 0.62f)
    } else {
        baseFill
    }

    val baseAlpha = when (role) {
        AstryxGlassSurfaceRole.Surface -> if (isDark) 0.54f + opacitySlider * 0.22f else 0.66f + opacitySlider * 0.20f
        AstryxGlassSurfaceRole.Card -> if (isDark) 0.58f + opacitySlider * 0.22f else 0.72f + opacitySlider * 0.18f
        AstryxGlassSurfaceRole.Popover -> if (isDark) 0.80f + opacitySlider * 0.14f else 0.84f + opacitySlider * 0.12f
        AstryxGlassSurfaceRole.AccentCard -> if (isDark) 0.68f + opacitySlider * 0.18f else 0.74f + opacitySlider * 0.16f
        AstryxGlassSurfaceRole.SubtleChip -> if (isDark) 0.52f + opacitySlider * 0.22f else 0.68f + opacitySlider * 0.18f
    }
    val finalAlpha = (baseAlpha * styleScale).coerceIn(0.30f, 0.96f)

    val sheenAlpha = ((if (isDark) 0.085f else 0.42f) * rimStrength).coerceIn(0.02f, 0.55f)

    val highlightTint = if (config.chromaticAberration) {
        lerp(Color.White, colorScheme.primary, if (isDark) 0.30f else 0.20f)
    } else if (tintOverride.isSpecified) {
        lerp(Color.White, tintOverride, if (isDark) 0.22f else 0.12f)
    } else {
        Color.White
    }
    val secondaryBounce = if (config.chromaticAberration) {
        lerp(Color.White, colorScheme.tertiary, if (isDark) 0.34f else 0.22f)
    } else {
        highlightTint
    }

    val primaryRimAlpha = ((if (isDark) 0.26f else 0.78f) * rimStrength).coerceIn(0.08f, 0.90f)
    val secondaryRimAlpha = ((if (isDark) 0.12f else 0.36f) * rimStrength).coerceIn(0.04f, 0.48f)
    val outerBorder = if (isDark) {
        GlassTintTokens.BorderDark
    } else {
        colorScheme.outlineVariant.copy(alpha = 0.22f)
    }

    return AstryxGlassResolvedStyle(
        fillColor = effectiveSource.copy(alpha = finalAlpha),
        topSheenAlpha = sheenAlpha,
        rimPrimaryColor = highlightTint.copy(alpha = primaryRimAlpha),
        rimSecondaryColor = secondaryBounce.copy(alpha = secondaryRimAlpha),
        outerBorderColor = outerBorder,
        strokePxFactor = if (config.style == GlassStyle.BLUR) 0.8f else 1f,
    )
}

/**
 * Atmospheric Astryx Liquid Glass canvas background for pages, settings, and detail screens.
 * Renders soft radial chromatic blooms behind translucent glass surfaces while staying
 * crisp in both light/dark and AMOLED pure black themes.
 */
fun Modifier.astryxGlassCanvas(
    enabled: Boolean = true,
): Modifier = composed {
    if (!enabled || !isLiquidGlassActive()) return@composed this
    val colorScheme = MaterialTheme.colorScheme
    val isDark = colorScheme.surface.luminance() <= 0.5f
    val isPureBlack = colorScheme.background == Color.Black
    val vibrancy = LocalGlassEffectConfig.current.vibrancy.coerceIn(0.5f, 2f)
    val primary = colorScheme.primary
    val tertiary = colorScheme.tertiary
    val secondary = colorScheme.secondaryContainer
    val baseBg = colorScheme.background

    val primaryAlpha = ((if (isPureBlack) 0.08f else if (isDark) 0.15f else 0.16f) * (0.7f + 0.25f * vibrancy)).coerceIn(0.04f, 0.28f)
    val tertiaryAlpha = ((if (isPureBlack) 0.05f else if (isDark) 0.11f else 0.13f) * (0.7f + 0.25f * vibrancy)).coerceIn(0.03f, 0.22f)
    val midAlpha = if (isPureBlack) 0.03f else if (isDark) 0.06f else 0.08f

    this.drawWithCache {
        val w = size.width.coerceAtLeast(1f)
        val h = size.height.coerceAtLeast(1f)
        val topLeftOrb = Brush.radialGradient(
            colors = listOf(primary.copy(alpha = primaryAlpha), Color.Transparent),
            center = Offset(w * 0.12f, h * 0.10f),
            radius = maxOf(w, h) * 0.72f,
        )
        val bottomRightOrb = Brush.radialGradient(
            colors = listOf(tertiary.copy(alpha = tertiaryAlpha), Color.Transparent),
            center = Offset(w * 0.88f, h * 0.78f),
            radius = maxOf(w, h) * 0.75f,
        )
        val midOrb = Brush.radialGradient(
            colors = listOf(secondary.copy(alpha = midAlpha), Color.Transparent),
            center = Offset(w * 0.55f, h * 0.42f),
            radius = maxOf(w, h) * 0.65f,
        )
        onDrawBehind {
            drawRect(color = baseBg)
            drawRect(brush = topLeftOrb)
            drawRect(brush = midOrb)
            drawRect(brush = bottomRightOrb)
        }
    }
}

/**
 * Safe in-subtree Astryx Liquid Glass surface modifier (no RenderNode backdrop cycle).
 * Applies continuous smooth corners, translucent tinted body, curved dome sheen,
 * 45° specular highlight rim, and outer hairline border.
 */
fun Modifier.astryxGlassSurface(
    shape: Shape = ContinuousRoundedRectangle(AstryxGlassTokens.RadiusContainer),
    role: AstryxGlassSurfaceRole = AstryxGlassSurfaceRole.Card,
    elevation: AstryxGlassElevation = AstryxGlassElevation.Low,
    tintColor: Color = Color.Unspecified,
    enabled: Boolean = true,
): Modifier = composed {
    if (!enabled || !isLiquidGlassActive()) return@composed this
    val colorScheme = MaterialTheme.colorScheme
    val config = LocalGlassEffectConfig.current
    val resolved = resolveAstryxGlassStyle(colorScheme, config, role, tintColor)
    val isDark = colorScheme.surface.luminance() <= 0.5f

    val shadowMod = if (elevation.shadowDp > 0.dp) {
        Modifier.shadow(
            elevation = elevation.shadowDp,
            shape = shape,
            ambientColor = if (isDark) GlassTintTokens.ShadowColorDark else GlassTintTokens.ShadowColorLight,
            spotColor = if (isDark) GlassTintTokens.ShadowColorDark else GlassTintTokens.ShadowColorLight,
        )
    } else {
        Modifier
    }

    this
        .then(shadowMod)
        .clip(shape)
        .drawWithCache {
            val outline = shape.createOutline(size, layoutDirection, this)
            val borderStroke = Stroke(width = AstryxGlassTokens.BorderWidth.toPx() * resolved.strokePxFactor)
            val hairlineStroke = Stroke(width = AstryxGlassTokens.HairlineWidth.toPx())
            val angleRad = (45.0 * PI / 180.0).toFloat()
            val dir = Offset(cos(angleRad), sin(angleRad))
            val reach = dir * (abs(dir.x) * size.width + abs(dir.y) * size.height) * 0.5f
            val center = Offset(size.width * 0.5f, size.height * 0.5f)
            val rimBrush = Brush.linearGradient(
                0f to resolved.rimPrimaryColor,
                0.42f to Color.Transparent,
                0.68f to Color.Transparent,
                1f to resolved.rimSecondaryColor,
                start = center - reach,
                end = center + reach,
            )
            val topSheenBrush = Brush.verticalGradient(
                0f to Color.White.copy(alpha = resolved.topSheenAlpha),
                0.46f to Color.Transparent,
                1f to Color.Transparent,
            )
            onDrawBehind {
                drawOutline(outline = outline, color = resolved.fillColor)
                drawOutline(outline = outline, brush = topSheenBrush)
                drawOutline(outline = outline, color = resolved.outerBorderColor, style = hairlineStroke)
                drawOutline(outline = outline, brush = rimBrush, style = borderStroke)
            }
        }
}

fun Modifier.astryxGlassPill(
    role: AstryxGlassSurfaceRole = AstryxGlassSurfaceRole.Card,
    elevation: AstryxGlassElevation = AstryxGlassElevation.Med,
    tintColor: Color = Color.Unspecified,
    enabled: Boolean = true,
): Modifier = astryxGlassSurface(
    shape = ContinuousCapsule,
    role = role,
    elevation = elevation,
    tintColor = tintColor,
    enabled = enabled,
)

/**
 * Drop-in container that renders as an Astryx Liquid Glass surface when Liquid Glass is ON,
 * or a standard Material 3 [Surface] when OFF.
 */
@Composable
fun AstryxGlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(AstryxGlassTokens.RadiusContainer),
    glassShape: Shape = ContinuousRoundedRectangle(AstryxGlassTokens.RadiusContainer),
    color: Color = MaterialTheme.colorScheme.surfaceContainer,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    role: AstryxGlassSurfaceRole = AstryxGlassSurfaceRole.Card,
    elevation: AstryxGlassElevation = AstryxGlassElevation.Low,
    tintColor: Color = Color.Unspecified,
    tonalElevation: Dp = 0.dp,
    shadowElevation: Dp = 0.dp,
    content: @Composable () -> Unit,
) {
    val glassActive = isLiquidGlassActive()
    Surface(
        modifier = modifier.then(
            if (glassActive) {
                Modifier.astryxGlassSurface(
                    shape = glassShape,
                    role = role,
                    elevation = elevation,
                    tintColor = tintColor,
                )
            } else {
                Modifier
            }
        ),
        shape = if (glassActive) glassShape else shape,
        color = if (glassActive) Color.Transparent else color,
        contentColor = contentColor,
        tonalElevation = if (glassActive) 0.dp else tonalElevation,
        shadowElevation = if (glassActive) 0.dp else shadowElevation,
        content = content,
    )
}
