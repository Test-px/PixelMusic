package com.saurav.pixelmusic.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.saurav.pixelmusic.ui.liquidglass.LocalGlassEffectConfig
import com.saurav.pixelmusic.ui.liquidglass.isGlassAllowed

/**
 * Meta Astryx Design System tokens & primitives for Jetpack Compose.
 *
 * Active exclusively when Liquid Glass mode is enabled; when Liquid Glass mode is off,
 * PixelMusic preserves its default Material You Expressive UI untouched.
 *
 * Token scale follows Astryx Foundations:
 * - Layered surface hierarchy: body -> surface -> card -> popover (+ muted)
 * - Radius scale (4dp grid): inner (8dp) -> element (12dp) -> container (16dp) -> sheet (20dp)
 * - Crisp 1dp structural borders (--border-width: 1px)
 * - Geometric typography scale (14sp base, 12sp supporting/labels, SemiBold headings)
 */
@Composable
fun isAstryxUiEnabled(): Boolean =
    LocalGlassEffectConfig.current.globalEnabled && isGlassAllowed()

/**
 * Indicates whether a settings row is currently rendered inside an [AstryxGroupContainer]
 * so child items render flush with the parent container's 16dp border and 1dp hairline dividers.
 */
val LocalInsideAstryxGroup = compositionLocalOf { false }

@Immutable
data class AstryxColorTokens(
    val isDark: Boolean,
    val backgroundBody: Color,
    val backgroundSurface: Color,
    val backgroundCard: Color,
    val backgroundPopover: Color,
    val backgroundMuted: Color,
    val border: Color,
    val borderEmphasized: Color,
    val borderControl: Color,
    val accent: Color,
    val accentMuted: Color,
    val onAccent: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val iconPrimary: Color,
    val iconSecondary: Color,
    val error: Color,
    val errorMuted: Color,
)

object AstryxTokens {
    val RadiusNone: Dp = 0.dp
    val RadiusInner: Dp = 8.dp
    val RadiusElement: Dp = 12.dp
    val RadiusContainer: Dp = 16.dp
    val RadiusSheet: Dp = 20.dp
    val BorderWidth: Dp = 1.dp

    val InnerShape: Shape = RoundedCornerShape(RadiusInner)
    val ElementShape: Shape = RoundedCornerShape(RadiusElement)
    val ContainerShape: Shape = RoundedCornerShape(RadiusContainer)
    val SheetTopShape: Shape = RoundedCornerShape(topStart = RadiusSheet, topEnd = RadiusSheet)
    val SheetRightShape: Shape = RoundedCornerShape(topStart = RadiusSheet, bottomStart = RadiusSheet)
}

@Composable
fun rememberAstryxTokens(): AstryxColorTokens {
    val scheme = MaterialTheme.colorScheme
    val isDark = scheme.surface.luminance() < 0.5f
    return remember(scheme, isDark) {
        if (isDark) {
            AstryxColorTokens(
                isDark = true,
                backgroundBody = lerp(Color(0xFF0E0E11), scheme.background, 0.18f),
                backgroundSurface = lerp(Color(0xFF151519), scheme.surfaceContainerLow, 0.18f),
                backgroundCard = lerp(Color(0xFF1B1B20), scheme.surfaceContainer, 0.16f),
                backgroundPopover = lerp(Color(0xFF1F1F25), scheme.surfaceContainerHigh, 0.16f),
                backgroundMuted = lerp(Color(0xFF27272E), scheme.surfaceContainerHighest, 0.18f),
                border = Color.White.copy(alpha = 0.09f),
                borderEmphasized = Color.White.copy(alpha = 0.17f),
                borderControl = Color.White.copy(alpha = 0.14f),
                accent = scheme.primary,
                accentMuted = scheme.primary.copy(alpha = 0.16f),
                onAccent = scheme.onPrimary,
                textPrimary = scheme.onSurface,
                textSecondary = scheme.onSurfaceVariant,
                iconPrimary = scheme.onSurface,
                iconSecondary = scheme.onSurfaceVariant,
                error = scheme.error,
                errorMuted = scheme.error.copy(alpha = 0.16f),
            )
        } else {
            AstryxColorTokens(
                isDark = false,
                backgroundBody = lerp(Color(0xFFF6F7F9), scheme.background, 0.18f),
                backgroundSurface = Color(0xFFFFFFFF),
                backgroundCard = Color(0xFFFFFFFF),
                backgroundPopover = Color(0xFFFFFFFF),
                backgroundMuted = lerp(Color(0xFFF1F4F7), scheme.surfaceContainerLow, 0.22f),
                border = Color(0x170F172A),
                borderEmphasized = Color(0x2B0F172A),
                borderControl = Color(0x240F172A),
                accent = scheme.primary,
                accentMuted = scheme.primary.copy(alpha = 0.10f),
                onAccent = scheme.onPrimary,
                textPrimary = scheme.onSurface,
                textSecondary = scheme.onSurfaceVariant,
                iconPrimary = scheme.onSurface,
                iconSecondary = scheme.onSurfaceVariant,
                error = scheme.error,
                errorMuted = scheme.error.copy(alpha = 0.10f),
            )
        }
    }
}

/**
 * Astryx grouped card container: 16dp container radius, crisp 1dp outer border,
 * and automatic 1dp horizontal hairline dividers between child rows.
 */
@Composable
fun AstryxGroupContainer(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val tokens = rememberAstryxTokens()
    CompositionLocalProvider(LocalInsideAstryxGroup provides true) {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .clip(AstryxTokens.ContainerShape)
                .border(AstryxTokens.BorderWidth, tokens.border, AstryxTokens.ContainerShape)
                .background(tokens.border),
            verticalArrangement = Arrangement.spacedBy(AstryxTokens.BorderWidth),
            content = content,
        )
    }
}

/**
 * Astryx section heading: clean 12sp SemiBold secondary label aligned to container edge.
 */
@Composable
fun AstryxSectionLabel(
    text: String,
    modifier: Modifier = Modifier,
) {
    val tokens = rememberAstryxTokens()
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium.copy(
            fontSize = 12.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.2.sp,
        ),
        color = tokens.textSecondary,
        modifier = modifier,
    )
}

/**
 * Astryx leading icon container: 34dp squircle (8dp --radius-inner) on muted fill with 1dp border.
 */
@Composable
fun AstryxLeadingIconBox(
    modifier: Modifier = Modifier,
    containerColor: Color = Color.Unspecified,
    borderColor: Color = Color.Unspecified,
    size: Dp = 34.dp,
    shape: Shape = AstryxTokens.InnerShape,
    content: @Composable () -> Unit,
) {
    val tokens = rememberAstryxTokens()
    val bg = if (containerColor == Color.Unspecified) tokens.backgroundMuted else containerColor
    val stroke = if (borderColor == Color.Unspecified) tokens.border else borderColor
    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(bg, shape)
            .border(AstryxTokens.BorderWidth, stroke, shape),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

/**
 * Astryx semantic token/value badge: 8dp radius, muted surface, 1dp border.
 */
@Composable
fun AstryxValueBadge(
    text: String,
    modifier: Modifier = Modifier,
    accent: Boolean = true,
) {
    val tokens = rememberAstryxTokens()
    Surface(
        color = if (accent) tokens.accentMuted else tokens.backgroundMuted,
        shape = AstryxTokens.InnerShape,
        border = BorderStroke(
            AstryxTokens.BorderWidth,
            if (accent) tokens.accent.copy(alpha = 0.28f) else tokens.border,
        ),
        modifier = modifier,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium.copy(
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            ),
            color = if (accent) tokens.accent else tokens.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

/**
 * Refined Astryx drag handle for modal bottom sheets.
 */
@Composable
fun AstryxDragHandle(modifier: Modifier = Modifier) {
    val tokens = rememberAstryxTokens()
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 10.dp, bottom = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .width(36.dp)
                .height(4.dp)
                .clip(CircleShape)
                .background(tokens.borderEmphasized)
        )
    }
}
