/**
 * Convx Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

@file:OptIn(ExperimentalSharedTransitionApi::class)

package com.saurav.pixelmusic.ui.liquidglass.floatingtabbar

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import com.saurav.pixelmusic.ui.liquidglass.backdrop.catalog.utils.InteractiveHighlight
import com.saurav.pixelmusic.ui.liquidglass.shapes.shadowShape

@Composable
internal fun SharedTransitionScope.tabPillBounds(animatedVisibilityScope: AnimatedVisibilityScope): Modifier =
    Modifier.sharedBounds(
        sharedContentState = rememberSharedContentState("tabPill"),
        animatedVisibilityScope = animatedVisibilityScope,
        enter = fadeIn(tween(60)),
        exit = fadeOut(tween(70)),
        boundsTransform = LocalBarBoundsTransforms.current.bar,
        resizeMode = SharedTransitionScope.ResizeMode.RemeasureToBounds,
        zIndexInOverlay = 1f,
    )

internal class BarBoundsTransforms(
    val bar: BoundsTransform,
    val item: BoundsTransform,
) {
    companion object {
        val Collapse = BarBoundsTransforms(
            bar = BoundsTransform { _, _ -> BarMotion.surface(CollapseMorphMs, BarMotion.BarSurfaceCollapseSpring) },
            item = BoundsTransform { _, _ -> tween(CollapseMorphMs, easing = BarMotion.Travel) },
        )
        val Expand = BarBoundsTransforms(
            bar = BoundsTransform { _, _ -> BarMotion.surface(ExpandMorphMs, BarMotion.BarSurfaceExpandSpring, BarMotion.BarSurfaceExpandWidthSpring) },
            item = BoundsTransform { _, _ -> tween(ExpandMorphMs, easing = BarMotion.Travel) },
        )
    }
}

internal val LocalBarBoundsTransforms = staticCompositionLocalOf { BarBoundsTransforms.Collapse }

internal const val LandingEchoShare = 0.4f

internal fun Modifier.landingEcho(): Modifier = graphicsLayer {
    translationY = 0f * LandingEchoShare
}

internal fun Modifier.pillShadow(shape: Shape, elevation: Dp): Modifier = graphicsLayer {
    shadowElevation = elevation.toPx() * 1f
    this.shape = shape.shadowShape
    clip = false
}

internal fun Modifier.clipWhilePressed(
    glow: InteractiveHighlight,
    shape: Shape,
): Modifier = graphicsLayer {
    this.shape = shape
    clip = glow.pressProgress > 0f
}
