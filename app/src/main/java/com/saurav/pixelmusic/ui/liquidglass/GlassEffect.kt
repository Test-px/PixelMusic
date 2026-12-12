/**
 * Convx Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.saurav.pixelmusic.ui.liquidglass

import android.app.ActivityManager
import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.saurav.pixelmusic.ui.liquidglass.backdrop.Backdrop
import com.saurav.pixelmusic.ui.liquidglass.backdrop.BackdropEffectScope
import com.saurav.pixelmusic.ui.liquidglass.backdrop.backdrops.LayerBackdrop
import com.saurav.pixelmusic.ui.liquidglass.backdrop.drawBackdrop
import com.saurav.pixelmusic.ui.liquidglass.backdrop.drawPlainBackdrop
import com.saurav.pixelmusic.ui.liquidglass.backdrop.effects.blur
import com.saurav.pixelmusic.ui.liquidglass.backdrop.effects.colorControls
import com.saurav.pixelmusic.ui.liquidglass.backdrop.effects.lens
import com.saurav.pixelmusic.ui.liquidglass.backdrop.highlight.Highlight
import com.saurav.pixelmusic.ui.liquidglass.backdrop.highlight.HighlightStyle
import com.saurav.pixelmusic.ui.liquidglass.backdrop.isRenderEffectSupported
import com.saurav.pixelmusic.ui.liquidglass.backdrop.poolLens
import com.saurav.pixelmusic.ui.liquidglass.backdrop.shadow.Shadow
import com.saurav.pixelmusic.ui.liquidglass.tokens.ConvxDesignTokens
import com.saurav.pixelmusic.ui.liquidglass.tokens.GlassTintTokens

/**
 * User-configurable parameters of the liquid glass effect, sourced from DataStore
 * preferences and distributed through [LocalGlassEffectConfig].
 */
@Stable
data class GlassEffectConfig(
    val globalEnabled: Boolean = false,
    val vibrancy: Float = ConvxDesignTokens.Glass.MiniPlayerSaturation,
    val blurRadius: Float = ConvxDesignTokens.Glass.MiniPlayerBlurDp,
    val lensHeight: Float = ConvxDesignTokens.Glass.MiniPlayerLensHeight,
    val lensAmount: Float = ConvxDesignTokens.Glass.MiniPlayerLensAmount,
    val chromaticAberration: Boolean = false,
    val depthEffect: Boolean = false,
    val surfaceTintColor: Color = Color.Unspecified,
    val highlightColor: Color = Color.Unspecified,
    val highlightOpacity: Float = EdgeHighlightAlpha,
    val style: GlassStyle = GlassStyle.LIQUID,
    val puckColor: Color = Color.Unspecified,
    val puckOpacity: Float = ConvxDesignTokens.Glass.DarkSelectedPuckOpacity,
    val surfaceOpacity: Float = 0.5f,
    val textColor: Color = Color.Unspecified,
    val miniPlayerEnabled: Boolean = true,
    val navBarEnabled: Boolean = true,
    val sidePanelEnabled: Boolean = true,
    val sidePanelVibrancy: Float = ConvxDesignTokens.Glass.SidePanelSaturation,
    val sidePanelBlurRadius: Float = ConvxDesignTokens.Glass.SidePanelBlurDp,
    val sidePanelLensHeight: Float = ConvxDesignTokens.Glass.SidePanelLensHeight,
    val sidePanelLensAmount: Float = ConvxDesignTokens.Glass.SidePanelLensAmount,
    val sidePanelColor: Color = Color.Unspecified,
    val sidePanelSurfaceOpacity: Float = ConvxDesignTokens.Glass.SidePanelTintOpacity,
    val sidePanelTextColor: Color = Color.Unspecified,
) {
    fun forSidePanel(isDark: Boolean? = null): GlassEffectConfig = copy(
        vibrancy = sidePanelVibrancy,
        blurRadius = sidePanelBlurRadius,
        lensHeight = sidePanelLensHeight,
        lensAmount = sidePanelLensAmount,
        surfaceTintColor = if (sidePanelColor.isSpecified || isDark == null) sidePanelColor
            else if (isDark) Color.Black else Color.White,
        surfaceOpacity = sidePanelSurfaceOpacity,
        textColor = sidePanelTextColor,
    )

    fun forAccessory(): GlassEffectConfig = this

    fun isEnabledFor(component: GlassComponent): Boolean =
        globalEnabled && when (component) {
            GlassComponent.MINI_PLAYER -> miniPlayerEnabled
            GlassComponent.NAV_BAR -> navBarEnabled
            GlassComponent.SIDE_PANEL -> sidePanelEnabled
        }

    val anyComponentEnabled: Boolean
        get() = globalEnabled
}

enum class GlassStyle {
    LIQUID,
    BLUR,
    TRANSPARENT,
}

fun shouldUseTranslucentGlassFallback(style: GlassStyle, renderEffectSupported: Boolean): Boolean =
    style == GlassStyle.TRANSPARENT || !renderEffectSupported

enum class GlassComponent {
    MINI_PLAYER,
    NAV_BAR,
    SIDE_PANEL,
}

internal const val LENS_MAX_DP = ConvxDesignTokens.Glass.MaxLensDp
internal const val PLAYER_BLUR_MULTIPLIER = 4f
internal const val MIN_GLASS_RESOLUTION_SCALE = 0.30f
internal const val FULL_QUALITY_BLUR_DP = 2.5f

fun glassResolutionScale(blurRadiusDp: Float): Float {
    val t = (blurRadiusDp / FULL_QUALITY_BLUR_DP).coerceIn(0f, 1f)
    return 1f - t * (1f - MIN_GLASS_RESOLUTION_SCALE)
}

fun isGlassSupported(sdkInt: Int = Build.VERSION.SDK_INT): Boolean = sdkInt >= Build.VERSION_CODES.VANILLA_ICE_CREAM

@Composable
fun isLowRamDevice(): Boolean {
    val context = LocalContext.current
    return remember {
        context.getSystemService(ActivityManager::class.java)?.isLowRamDevice ?: false
    }
}

@Composable
fun isGlassAllowed(): Boolean = isGlassSupported() && !isLowRamDevice()

fun glassSaturation(vibrancy: Float): Float = 1f + 0.5f * vibrancy.coerceIn(0f, 2f)

fun glassContentColorFor(behind: Color, tint: Color, opacity: Float): Color {
    val effective = if (tint.isSpecified) {
        lerp(behind, tint, opacity.coerceIn(0f, 1f))
    } else {
        behind
    }
    return if (effective.luminance() > 0.5f) Color(0xFF1A1A1A) else Color.White
}

internal val EdgeHighlightWidth = 0.8f.dp
private const val EdgeHighlightAlpha = 0.55f

private const val HighlightAngleMin = 25f
private const val HighlightAngleMax = 65f

internal const val HighlightAngleFrozen = (HighlightAngleMin + HighlightAngleMax) / 2f

val LocalGlassEffectConfig = staticCompositionLocalOf { GlassEffectConfig() }

@Composable
fun glassUsesDarkAppearance(): Boolean =
    LocalSampledChromeDark.current
        ?: (LocalAmbientDarkChrome.current.value ||
            MaterialTheme.colorScheme.surface.luminance() <= 0.5f)

fun GlassEffectConfig.withFixedStyle(): GlassEffectConfig = copy(globalEnabled = true)

@Composable
fun GlassEffectConfig.resolvedTextColor(
    activeTint: Color = Color.Unspecified,
    isSelected: Boolean = false,
    isTitle: Boolean = false,
    isUnselectedTabLabel: Boolean = false,
): Color {
    if (textColor.isSpecified) return textColor
    val isDark = glassUsesDarkAppearance()
    val ambient = if (activeTint.isSpecified) activeTint else LocalAmbientBackgroundColor.current.value
    val effectiveDark = LocalSampledChromeDark.current ?: (isDark || (ambient.isSpecified && !ambient.isHueless()))
    return GlassTintTokens.glassContentColor(
        isDark = effectiveDark,
        activeTint = ambient,
        isSelected = isSelected,
        isTitle = isTitle,
        isUnselectedTabLabel = isUnselectedTabLabel,
    )
}

val LocalAppBackdrop = staticCompositionLocalOf<Backdrop> {
    com.saurav.pixelmusic.ui.liquidglass.backdrop.backdrops.emptyBackdrop()
}

@Stable
class PooledGlass(
    val backdrop: LayerBackdrop,
    val blurRadiusDp: Float,
    val vibrancy: Float,
)

val LocalPooledGlass = staticCompositionLocalOf<PooledGlass?> { null }

val LocalAppBackdropFrozen = staticCompositionLocalOf<() -> Boolean> { { false } }

val LocalAppMotionFrozen = staticCompositionLocalOf<State<Boolean>> {
    object : State<Boolean> {
        override val value: Boolean get() = false
    }
}

val LocalBackdropLoopBucket = staticCompositionLocalOf<(() -> Int)?> { null }

val LocalAppleMusicUi = staticCompositionLocalOf { false }

@Composable
fun Modifier.liquidGlass(
    config: GlassEffectConfig,
    shape: CornerBasedShape = RoundedCornerShape(0.dp),
    applyEdgeEffects: Boolean = true,
    blurRadiusDp: Float = config.blurRadius,
    highlightAlpha: Float = EdgeHighlightAlpha,
    backdropScale: Float = glassResolutionScale(blurRadiusDp),
    frozen: () -> Boolean = LocalAppBackdropFrozen.current,
    loopBucket: (() -> Int)? = LocalBackdropLoopBucket.current,
    rimTintColor: Color = Color.Unspecified,
    outerShadow: Boolean = true,
): Modifier {
    if (!isGlassAllowed()) {
        val dark = glassUsesDarkAppearance()
        val base = GlassTintTokens.glassBaseColor(dark)
        val tint = config.surfaceTintColor.takeIf { it.isSpecified }
        return this.clip(shape)
            .background(base.copy(alpha = 0.85f))
            .then(if (tint != null) Modifier.background(tint.copy(alpha = config.surfaceOpacity.coerceIn(0f, 1f))) else Modifier)
    }
    val pool = LocalPooledGlass.current
    val usePool = pool != null &&
        blurRadiusDp == pool.blurRadiusDp &&
        config.vibrancy == pool.vibrancy &&
        !config.chromaticAberration
    val backdrop = if (usePool) pool.backdrop else LocalAppBackdrop.current
    val density = LocalDensity.current
    val resolutionScale = if (usePool) 1f else backdropScale.coerceIn(0.05f, 1f)
    val blurPx = with(density) { blurRadiusDp.dp.toPx() } * resolutionScale
    val saturation = glassSaturation(config.vibrancy)
    val lensHeightPx = with(density) { (config.lensHeight * LENS_MAX_DP).dp.toPx() } * resolutionScale
    val lensAmountPx = with(density) { (config.lensAmount * LENS_MAX_DP).dp.toPx() } * resolutionScale
    val ambientColor = LocalAmbientBackgroundColor.current.value
    val isDark = glassUsesDarkAppearance()
    val baseSurfaceColor = GlassTintTokens.glassBaseColor(isDark)
    val baseSurfaceOpacity = if (config.surfaceTintColor.isSpecified) 0f else if (isDark) {
        GlassTintTokens.BaseSurfaceOpacityDark
    } else {
        GlassTintTokens.BaseSurfaceOpacityLight
    }

    val isHeroContext = ambientColor.isSpecified && !ambientColor.isHueless()
    val tintColor = when {
        config.surfaceTintColor.isSpecified -> config.surfaceTintColor
        isHeroContext -> ambientColor
        else -> GlassTintTokens.neutralTintColor(isDark)
    }
    val tintOpacity = when {
        config.surfaceTintColor.isSpecified -> config.surfaceOpacity.coerceIn(0f, 1f)
        isHeroContext -> GlassTintTokens.heroTintOpacity(isDark)
        else -> 1f
    }
    val effectiveTintAlpha = (tintColor.alpha * tintOpacity).coerceIn(0f, 1f)

    val glassFade = tween<Color>(GlassThemeFadeMillis)
    val animBaseColor = animateColorAsState(baseSurfaceColor.copy(alpha = baseSurfaceOpacity), glassFade, label = "glassBase")
    val animTintColor = animateColorAsState(tintColor.copy(alpha = effectiveTintAlpha), glassFade, label = "glassTint")

    if (shouldUseTranslucentGlassFallback(config.style, isRenderEffectSupported())) {
        return this
            .clip(shape)
            .background(baseSurfaceColor.copy(alpha = baseSurfaceOpacity))
            .background(tintColor.copy(alpha = effectiveTintAlpha))
    }

    val animatedHighlightAngle = HighlightAngleFrozen
    val shapeBlock: () -> Shape = remember(shape) { { shape } }
    val plainBlur = config.style == GlassStyle.BLUR

    val effectsBlock: BackdropEffectScope.() -> Unit = remember(
        saturation,
        blurPx,
        applyEdgeEffects,
        plainBlur,
        lensHeightPx,
        lensAmountPx,
        config.depthEffect,
        config.chromaticAberration,
        usePool,
    ) {
        {
            if (!usePool && saturation != 1f) {
                colorControls(saturation = saturation)
            }
            if (!usePool && blurPx > 0f) {
                blur(blurPx)
            }
            if (!plainBlur &&
                applyEdgeEffects &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                (lensHeightPx > 0f || lensAmountPx > 0f)
            ) {
                if (usePool) {
                    poolLens(
                        refractionHeight = lensHeightPx,
                        refractionAmount = lensAmountPx,
                        depthEffect = config.depthEffect,
                    )
                } else lens(
                    refractionHeight = lensHeightPx,
                    refractionAmount = lensAmountPx,
                    depthEffect = config.depthEffect,
                    chromaticAberration = config.chromaticAberration,
                )
            }
        }
    }

    val isHeroContextForPluck = (ambientColor.isSpecified && !ambientColor.isHueless()) || rimTintColor.isSpecified
    val rimColor = when {
        config.highlightColor.isSpecified -> config.highlightColor
        rimTintColor.isSpecified -> rimTintColor
        else -> GlassTintTokens.pluckColor(isDark, ambientColor)
    }
    val baseHighlightAlpha = when {
        highlightAlpha != EdgeHighlightAlpha -> highlightAlpha
        else -> GlassTintTokens.pluckOpacity(isDark, isHeroContextForPluck)
    }
    val rimAlpha = (baseHighlightAlpha * (config.highlightOpacity / EdgeHighlightAlpha)).coerceIn(0f, 1f)

    val animRim = animateColorAsState(rimColor.copy(alpha = rimAlpha), glassFade, label = "glassRim")
    val highlightBlock: (() -> Highlight?)? = remember(applyEdgeEffects, plainBlur, rimTintColor, animatedHighlightAngle) {
        if (applyEdgeEffects && !plainBlur) {
            {
                Highlight(
                    width = EdgeHighlightWidth,
                    style = HighlightStyle.Default(
                        color = animRim.value,
                        angle = animatedHighlightAngle,
                    ),
                )
            }
        } else {
            null
        }
    }

    val shadowBlock: (() -> Shadow?)? = remember(applyEdgeEffects, usePool, outerShadow) {
        if (applyEdgeEffects && !usePool && outerShadow) ({ Shadow.Default }) else null
    }

    val darkRimAlpha = (DarkRimAlpha * (config.highlightOpacity / EdgeHighlightAlpha)).coerceIn(0f, 1f)

    val surfaceBlock: DrawScope.() -> Unit = remember(usePool, shape) {
        {
            val outline = if (usePool) shape.createOutline(size, layoutDirection, this) else null
            val base = animBaseColor.value
            if (base.alpha > 0f) {
                if (outline != null) drawOutline(outline, base) else drawRect(color = base, size = size)
            }
            val tint = animTintColor.value
            if (tint.alpha > 0f) {
                if (outline != null) drawOutline(outline, tint) else drawRect(color = tint, size = size)
            }
        }
    }

    return drawBackdrop(
        backdrop = backdrop,
        shape = shapeBlock,
        effects = effectsBlock,
        highlight = highlightBlock,
        shadow = shadowBlock,
        onDrawSurface = surfaceBlock,
        backdropScale = resolutionScale,
        frozen = frozen,
        loopBucket = loopBucket,
    ).then(
        if (applyEdgeEffects && !plainBlur && darkRimAlpha > 0f) {
            Modifier.outerDarkRim(
                shape = shape,
                width = DarkRimWidth,
                alpha = darkRimAlpha,
                angle = animatedHighlightAngle,
                insideOnly = usePool,
            )
        } else {
            Modifier
        }
    )
}

/**
 * Frosted glass background for modal bottom sheet containers when Liquid Glass mode is enabled.
 * Applies a smooth Gaussian backdrop blur, gentle vibrancy, translucent Material You surface tint,
 * and a soft top specular rim — strictly on the sheet container background, leaving inner contents untouched.
 */
@Composable
fun Modifier.frostedSheetGlass(
    config: GlassEffectConfig,
    shape: Shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    blurRadiusDp: Float = 26f,
    frozen: () -> Boolean = LocalAppBackdropFrozen.current,
): Modifier {
    val isDark = containerColor.luminance() <= 0.5f
    if (!isGlassAllowed() || shouldUseTranslucentGlassFallback(config.style, isRenderEffectSupported())) {
        return this
            .clip(shape)
            .background(containerColor.copy(alpha = if (isDark) 0.88f else 0.92f))
    }

    val backdrop = LocalAppBackdrop.current
    val density = LocalDensity.current
    val effectiveBlurDp = (blurRadiusDp + (config.blurRadius - ConvxDesignTokens.Glass.MiniPlayerBlurDp) * 0.6f)
        .coerceIn(14f, 40f)
    val resolutionScale = glassResolutionScale(effectiveBlurDp).coerceIn(0.25f, 1f)
    val blurPx = with(density) { effectiveBlurDp.dp.toPx() } * resolutionScale
    val saturation = (1f + 0.35f * config.vibrancy.coerceIn(0f, 2f)).coerceIn(1.05f, 1.7f)
    val shapeBlock: () -> Shape = remember(shape) { { shape } }

    val effectsBlock: BackdropEffectScope.() -> Unit = remember(saturation, blurPx) {
        {
            if (saturation != 1f) {
                colorControls(saturation = saturation)
            }
            if (blurPx > 0f) {
                blur(blurPx)
            }
        }
    }

    val tintAlpha = if (isDark) 0.68f else 0.76f
    val frostedTint = containerColor.copy(alpha = tintAlpha)
    val topSheenColor = if (isDark) Color.White.copy(alpha = 0.06f) else Color.White.copy(alpha = 0.24f)
    val rimTopColor = if (isDark) Color.White.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.52f)
    val rimStrokeWidthPx = with(density) { 1.dp.toPx() }

    val surfaceBlock: DrawScope.() -> Unit = remember(frostedTint, topSheenColor) {
        {
            drawRect(color = frostedTint, size = size)
            val sheenHeight = (size.height * 0.22f).coerceAtMost(140f)
            if (sheenHeight > 0f) {
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(topSheenColor, Color.Transparent),
                        startY = 0f,
                        endY = sheenHeight
                    ),
                    size = size.copy(height = sheenHeight)
                )
            }
        }
    }

    val frontBlock: DrawScope.() -> Unit = remember(shape, rimTopColor, rimStrokeWidthPx) {
        {
            val outline = shape.createOutline(size, layoutDirection, this)
            val rimFadeHeight = (size.height * 0.35f).coerceAtMost(220f).coerceAtLeast(1f)
            drawOutline(
                outline = outline,
                brush = Brush.verticalGradient(
                    colors = listOf(rimTopColor, Color.Transparent),
                    startY = 0f,
                    endY = rimFadeHeight
                ),
                style = Stroke(width = rimStrokeWidthPx)
            )
        }
    }

    return drawPlainBackdrop(
        backdrop = backdrop,
        shape = shapeBlock,
        effects = effectsBlock,
        onDrawSurface = surfaceBlock,
        onDrawFront = frontBlock,
        backdropScale = resolutionScale,
        frozen = frozen,
    )
}

private const val GlassThemeFadeMillis = 280
private val DarkRimWidth = 1.6.dp
private const val DarkRimAlpha = 0.32f
