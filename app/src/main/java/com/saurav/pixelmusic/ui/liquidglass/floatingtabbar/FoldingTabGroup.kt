/**
 * Convx Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 *
 * Selector adapted from Convx's FloatingTabBarTabs / Backdrop catalog's LiquidBottomTabs
 * (Kyant0/AndroidLiquidGlass, Apache-2.0). The group draws no shell: [FoldingTabBar] owns the surface.
 */

package com.saurav.pixelmusic.ui.liquidglass.floatingtabbar

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastCoerceIn
import androidx.compose.ui.util.fastRoundToInt
import androidx.compose.ui.util.lerp
import com.saurav.pixelmusic.ui.liquidglass.backdrop.Backdrop
import com.saurav.pixelmusic.ui.liquidglass.backdrop.backdrops.layerBackdrop
import com.saurav.pixelmusic.ui.liquidglass.backdrop.backdrops.rememberCombinedBackdrop
import com.saurav.pixelmusic.ui.liquidglass.backdrop.backdrops.rememberLayerBackdrop
import com.saurav.pixelmusic.ui.liquidglass.backdrop.catalog.components.LocalLiquidBottomTabScale
import com.saurav.pixelmusic.ui.liquidglass.backdrop.catalog.utils.DampedDragAnimation
import com.saurav.pixelmusic.ui.liquidglass.backdrop.catalog.utils.InteractiveHighlight
import com.saurav.pixelmusic.ui.liquidglass.backdrop.drawBackdrop
import com.saurav.pixelmusic.ui.liquidglass.backdrop.effects.lens
import com.saurav.pixelmusic.ui.liquidglass.backdrop.highlight.Highlight
import com.saurav.pixelmusic.ui.liquidglass.backdrop.shadow.InnerShadow
import com.saurav.pixelmusic.ui.liquidglass.shapes.ContinuousCapsule
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sign

@Composable
internal fun FoldingTabGroup(
    selectedTabIndex: () -> Int,
    onTabSelected: (Int) -> Unit,
    backdrop: Backdrop,
    surfaceBackdrop: Backdrop,
    tabsCount: Int,
    accentColor: Color,
    containerColor: Color,
    height: Dp,
    modifier: Modifier = Modifier,
    indicatorVisible: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    val isLightTheme = !com.saurav.pixelmusic.ui.liquidglass.glassUsesDarkAppearance()
    val tabsBackdrop = rememberLayerBackdrop()
    val widthPx = remember { mutableFloatStateOf(0f) }
    val onSelected by rememberUpdatedState(onTabSelected)

    Box(
        modifier.onSizeChanged { widthPx.floatValue = it.width.toFloat() },
        contentAlignment = Alignment.CenterStart,
    ) {
        val density = LocalDensity.current
        val padPx = with(density) { 4.dp.toPx() }
        val tabWidth: () -> Float = remember(density, tabsCount) {
            { ((widthPx.floatValue - padPx * 2f) / tabsCount).coerceAtLeast(1f) }
        }

        val offsetAnimation = remember(tabsCount) { Animatable(0f) }
        val panelOffset by remember(density, tabsCount) {
            derivedStateOf {
                val tw = tabWidth()
                val fraction = if (tw > 0f) (offsetAnimation.value / tw).fastCoerceIn(-1f, 1f) else 0f
                with(density) { 6.dp.toPx() * fraction.sign * EaseOut.transform(abs(fraction)) }
            }
        }

        val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
        val animationScope = rememberCoroutineScope()
        var currentIndex by remember { mutableIntStateOf(selectedTabIndex()) }
        var lastDraggedIndex by remember { mutableIntStateOf(-1) }

        class DampedDragHolder {
            var instance: DampedDragAnimation? = null
        }
        val holder = remember { DampedDragHolder() }
        val dampedDragAnimation = remember(animationScope, tabsCount, density, isLtr) {
            DampedDragAnimation(
                animationScope = animationScope,
                initialValue = selectedTabIndex().toFloat(),
                valueRange = 0f..(tabsCount - 1).coerceAtLeast(0).toFloat(),
                visibilityThreshold = 0.001f,
                initialScale = 1f,
                pressedScale = 78f / 56f,
                canDrag = { offset ->
                    val anim = holder.instance ?: return@DampedDragAnimation true
                    val totalW = widthPx.floatValue
                    val tw = tabWidth()
                    if (totalW <= 0f || tw <= 0f) return@DampedDragAnimation false
                    val indicatorX = anim.value * tw
                    val globalTouchX = if (isLtr) {
                        padPx + indicatorX + offset.x
                    } else {
                        totalW - padPx - tw - indicatorX + offset.x
                    }
                    globalTouchX in 0f..totalW
                },
                onDragStarted = {},
                onDragStopped = {
                    val targetIndex = targetValue.fastRoundToInt().fastCoerceIn(0, tabsCount - 1)
                    lastDraggedIndex = targetIndex
                    currentIndex = targetIndex
                    settleToValue(targetIndex.toFloat())
                    onSelected(targetIndex)
                    animationScope.launch { offsetAnimation.animateTo(0f, spring(1f, 300f, 0.5f)) }
                },
                onOverDrag = { dragAmount ->
                    animationScope.launch { offsetAnimation.snapTo(offsetAnimation.value + dragAmount.x) }
                },
                onDrag = { _, dragAmount ->
                    val tw = tabWidth()
                    if (tw > 0f) {
                        updateValue(
                            (targetValue + dragAmount.x / tw * if (isLtr) 1f else -1f)
                                .fastCoerceIn(0f, (tabsCount - 1).coerceAtLeast(0).toFloat())
                        )
                        animationScope.launch { offsetAnimation.snapTo(offsetAnimation.value + dragAmount.x) }
                    }
                },
            ).also { holder.instance = it }
        }
        LaunchedEffect(Unit) {
            snapshotFlow { selectedTabIndex() }.collectLatest { currentIndex = it }
        }
        LaunchedEffect(dampedDragAnimation) {
            snapshotFlow { currentIndex }
                .drop(1)
                .collectLatest { index ->
                    if (lastDraggedIndex == index) {
                        lastDraggedIndex = -1
                        return@collectLatest
                    }
                    lastDraggedIndex = -1
                    dampedDragAnimation.animateToValue(index.toFloat())
                    if (index != selectedTabIndex()) onSelected(index)
                }
        }

        val interactiveHighlight = remember(animationScope) {
            InteractiveHighlight(
                animationScope = animationScope,
                position = { size, _ ->
                    Offset(
                        if (isLtr) padPx + (dampedDragAnimation.value + 0.5f) * tabWidth() + panelOffset
                        else size.width - padPx - (dampedDragAnimation.value + 0.5f) * tabWidth() + panelOffset,
                        size.height / 2f,
                    )
                },
            )
        }

        val parentNudge = LocalFoldingTabBarNudgeState.current
        DisposableEffect(parentNudge, dampedDragAnimation, density) {
            parentNudge?.panelOffsetProvider = { panelOffset }
            parentNudge?.pressProgressProvider = { dampedDragAnimation.pressProgress }
            onDispose {
                parentNudge?.panelOffsetProvider = { 0f }
                parentNudge?.pressProgressProvider = { 0f }
            }
        }

        val pressed by remember(dampedDragAnimation) {
            derivedStateOf { dampedDragAnimation.pressProgress > 0f }
        }

        CompositionLocalProvider(
            LocalLiquidBottomTabScale provides { lerp(1f, 1.12f, dampedDragAnimation.pressProgress) },
        ) {
            Row(
                Modifier
                    .graphicsLayer {
                        translationX = panelOffset
                        val width = size.width.coerceAtLeast(1f)
                        val pressScale = lerp(
                            1f,
                            1f + 16.dp.toPx() / width,
                            dampedDragAnimation.pressProgress,
                        )
                        scaleX = pressScale
                        scaleY = pressScale
                    }
                    .clip(ContinuousCapsule)
                    .then(interactiveHighlight.modifier)
                    .height(height)
                    .fillMaxWidth()
                    .padding(4.dp),
                verticalAlignment = Alignment.CenterVertically,
                content = content,
            )

            // Compose the sampled tinted tab row only while pressed (Convx press-only glass).
            // Keep this layer strictly to the tinted tab icons/labels (no inner drawBackdrop capsule)
            // so the magnified puck lens doesn't refract a second oval border or double-blur appBackdrop.
            if (pressed) {
                Row(
                    Modifier
                        .clearAndSetSemantics {}
                        .alpha(0f)
                        .layerBackdrop(tabsBackdrop)
                        .graphicsLayer {
                            translationX = panelOffset
                            val width = size.width.coerceAtLeast(1f)
                            val pressScale = lerp(
                                1f,
                                1f + 16.dp.toPx() / width,
                                dampedDragAnimation.pressProgress,
                            )
                            scaleX = pressScale
                            scaleY = pressScale
                        }
                        .height(height)
                        .fillMaxWidth()
                        .padding(4.dp)
                        .graphicsLayer(colorFilter = ColorFilter.tint(accentColor)),
                    verticalAlignment = Alignment.CenterVertically,
                    content = content,
                )
            }
        }

        val indicatorAlpha by animateFloatAsState(
            targetValue = if (indicatorVisible) 1f else 0f,
            animationSpec = tween(220),
            label = "indicatorAlpha",
        )
        val pressedBackdrop = remember(backdrop, surfaceBackdrop, dampedDragAnimation) {
            object : Backdrop {
                private val surfacePaint = Paint()
                override val isCoordinatesDependent = true
                override fun DrawScope.drawBackdrop(
                    density: Density,
                    coordinates: LayoutCoordinates?,
                    layerBlock: (GraphicsLayerScope.() -> Unit)?,
                ) {
                    with(backdrop) { drawBackdrop(density, coordinates, layerBlock) }
                    val progress = dampedDragAnimation.pressProgress.coerceIn(0f, 1f)
                    // Converge surfaceBackdrop alpha to 1f as progress -> 0f so releasing
                    // blends seamlessly into the resting bar without flashing darker appBackdrop.
                    val surfaceAlpha = lerp(1f, 0.72f, progress)
                    surfacePaint.alpha = surfaceAlpha
                    val canvas = drawContext.canvas
                    canvas.saveLayer(Rect(0f, 0f, size.width, size.height), surfacePaint)
                    try {
                        with(surfaceBackdrop) { drawBackdrop(density, coordinates, layerBlock) }
                    } finally {
                        canvas.restore()
                    }
                }
            }
        }
        val combinedBackdrop = rememberCombinedBackdrop(pressedBackdrop, tabsBackdrop)

        // Draggable selection puck: draw-phase jello scale + velocity squash (zero relayout per frame),
        // flat translucent capsule at rest, full refractive lens + chromatic aberration while pressed.
        Box(
            Modifier
                .padding(horizontal = 4.dp)
                .graphicsLayer {
                    alpha = indicatorAlpha
                    translationX =
                        if (isLtr) dampedDragAnimation.value * tabWidth() + panelOffset
                        else size.width - (dampedDragAnimation.value + 1f) * tabWidth() + panelOffset
                }
                .then(interactiveHighlight.gestureModifier)
                .then(dampedDragAnimation.modifier)
                .height(height - 8.dp)
                .fillMaxWidth(1f / tabsCount)
                .then(
                    if (pressed) {
                        Modifier.drawBackdrop(
                            backdrop = combinedBackdrop,
                            shape = { ContinuousCapsule },
                            effects = {
                                val progress = dampedDragAnimation.pressProgress
                                lens(
                                    refractionHeight = 10.dp.toPx() * progress,
                                    refractionAmount = 14.dp.toPx() * progress,
                                    depthEffect = true,
                                    chromaticAberration = true,
                                    chromaticAberrationAmount = 0.5f,
                                )
                            },
                            highlight = {
                                Highlight(width = 1.dp, alpha = dampedDragAnimation.pressProgress)
                            },
                            shadow = null,
                            innerShadow = {
                                val progress = dampedDragAnimation.pressProgress
                                if (progress > 0f) {
                                    InnerShadow(
                                        radius = 8.dp * progress,
                                        color = Color.Black.copy(alpha = if (isLightTheme) 0.08f else 0.15f),
                                        alpha = progress,
                                    )
                                } else {
                                    null
                                }
                            },
                            layerBlock = {
                                scaleX = dampedDragAnimation.scaleX
                                scaleY = dampedDragAnimation.scaleY
                                val velocity = dampedDragAnimation.velocity / 10f
                                scaleX /= 1f - (velocity * 0.75f).fastCoerceIn(-0.2f, 0.2f)
                                scaleY *= 1f - (velocity * 0.25f).fastCoerceIn(-0.2f, 0.2f)
                            },
                            onDrawSurface = {
                                val progress = dampedDragAnimation.pressProgress
                                drawRect(
                                    if (isLightTheme) Color.Black.copy(alpha = 0.1f) else Color.White.copy(alpha = 0.1f),
                                    alpha = 1f - progress,
                                )
                                drawRect(Color.Black.copy(alpha = 0.03f * progress))
                            },
                        )
                    } else {
                        Modifier
                            .graphicsLayer {
                                scaleX = dampedDragAnimation.scaleX
                                scaleY = dampedDragAnimation.scaleY
                                val velocity = dampedDragAnimation.velocity / 10f
                                scaleX /= 1f - (velocity * 0.75f).fastCoerceIn(-0.2f, 0.2f)
                                scaleY *= 1f - (velocity * 0.25f).fastCoerceIn(-0.2f, 0.2f)
                            }
                            .drawWithCache {
                                val outline = ContinuousCapsule.createOutline(size, layoutDirection, this)
                                val wash = if (isLightTheme) Color.Black.copy(alpha = 0.1f) else Color.White.copy(alpha = 0.1f)
                                onDrawBehind {
                                    val progress = dampedDragAnimation.pressProgress
                                    drawOutline(outline, color = wash, alpha = 1f - progress)
                                    drawOutline(outline, color = Color.Black.copy(alpha = 0.03f * progress))
                                }
                            }
                    }
                )
        )
    }
}

@Composable
internal fun RowScope.FoldingTabCell(
    onClick: () -> Unit,
    onLongClick: ((Rect) -> Unit)?,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    val scale = LocalLiquidBottomTabScale.current
    var bounds by remember { mutableStateOf(Rect.Zero) }
    androidx.compose.foundation.layout.Column(
        Modifier
            .clip(ContinuousCapsule)
            .onGloballyPositioned { bounds = it.boundsInWindow() }
            .combinedClickable(
                interactionSource = null,
                indication = null,
                role = Role.Tab,
                onClick = onClick,
                onLongClick = onLongClick?.let { { it(bounds) } },
            )
            .fillMaxHeight()
            .weight(1f)
            .graphicsLayer {
                val s = scale()
                scaleX = s
                scaleY = s
            },
        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
        content = content,
    )
}
