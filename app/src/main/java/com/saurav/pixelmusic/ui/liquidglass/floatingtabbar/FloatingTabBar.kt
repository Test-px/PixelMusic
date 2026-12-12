/**
 * Convx Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.saurav.pixelmusic.ui.liquidglass.floatingtabbar

import androidx.compose.foundation.Indication
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs

internal const val DIAG_SLOWDOWN = 1

internal const val CollapseMs = 317 * DIAG_SLOWDOWN
internal const val ExpandMs = 251 * DIAG_SLOWDOWN
internal const val CollapseMorphMs = 560 * DIAG_SLOWDOWN
internal const val ExpandMorphMs = 470 * DIAG_SLOWDOWN

/** Keeps the backdrop frozen briefly after scrolling stops. */
internal const val ScrollFreezeTailNs = 120_000_000L

// EMA weight for the scroll-velocity estimate. Plain value, no recomposition.
internal const val MomentumVelocityEmaAlpha = 0.35f

/** Draw-phase flag that reuses glass captures during bar transitions, scrolling, and artwork morphs. */
internal val LocalTabBarBackdropFrozen = staticCompositionLocalOf<() -> Boolean> { { false } }

/** Tracks nested scroll and switches the bar between inline and expanded states. */
class FloatingTabBarScrollConnection(
    initialIsInline: Boolean = false,
    private val scrollThresholdPx: Float,
    private val expandThresholdPx: Float = scrollThresholdPx,
    private val inlineBehavior: FloatingTabBarInlineBehavior = FloatingTabBarInlineBehavior.OnScrollDown
) : NestedScrollConnection {
    var isInline by mutableStateOf(initialIsInline)
        private set

    private var accumulatedScroll = 0f

    // Plain arrays are read during drawing; snapshot state would invalidate every frame.
    private val scrollClockNs = longArrayOf(0L)

    // Keep scroll velocity outside snapshot state; only graphics and transition code reads it.
    private val smoothedVelocityPx = floatArrayOf(0f)
    private val lastDeltaClockNs = longArrayOf(0L)

    fun scrollSpeed(): Float = abs(smoothedVelocityPx[0])

    /** True during scrolling and briefly afterward, so glass can reuse its last capture. */
    fun isScrolling(): Boolean {
        val last = scrollClockNs[0]
        return last != 0L && System.nanoTime() - last < ScrollFreezeTailNs
    }

    private fun markScrolled() {
        scrollClockNs[0] = System.nanoTime()
    }

    fun expand() {
        isInline = false
        accumulatedScroll = 0f
    }

    fun inline() {
        isInline = true
        accumulatedScroll = 0f
    }

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (inlineBehavior == FloatingTabBarInlineBehavior.Never) {
            markScrolled()
            return Offset.Zero
        }

        markScrolled()
        smoothedVelocityPx[0] = smoothedVelocityPx[0] * (1f - MomentumVelocityEmaAlpha) +
            available.y * MomentumVelocityEmaAlpha
        lastDeltaClockNs[0] = System.nanoTime()

        val scrollDelta = available.y

        if ((accumulatedScroll > 0 && scrollDelta < 0) || (accumulatedScroll < 0 && scrollDelta > 0)) {
            accumulatedScroll = 0f
        }

        accumulatedScroll += scrollDelta

        when (inlineBehavior) {
            FloatingTabBarInlineBehavior.OnScrollDown -> {
                if (accumulatedScroll <= -scrollThresholdPx && !isInline) {
                    isInline = true
                    accumulatedScroll = 0f
                } else if (accumulatedScroll >= expandThresholdPx && isInline) {
                    isInline = false
                    accumulatedScroll = 0f
                }
            }

            FloatingTabBarInlineBehavior.OnScrollUp -> {
                if (accumulatedScroll >= scrollThresholdPx && !isInline) {
                    isInline = true
                    accumulatedScroll = 0f
                } else if (accumulatedScroll <= -scrollThresholdPx && isInline) {
                    isInline = false
                    accumulatedScroll = 0f
                }
            }

            FloatingTabBarInlineBehavior.ExpandedAtTopOnly -> {
            }

            FloatingTabBarInlineBehavior.Never -> {
            }
        }

        return Offset.Zero
    }

    override fun onPostScroll(
        consumed: Offset,
        available: Offset,
        source: NestedScrollSource,
    ): Offset {
        if (inlineBehavior != FloatingTabBarInlineBehavior.ExpandedAtTopOnly) return Offset.Zero

        if (available.y > AtTopSlopPx) {
            if (isInline) {
                isInline = false
                accumulatedScroll = 0f
            }
        } else if (abs(consumed.y) > AtTopSlopPx && !isInline) {
            isInline = true
            accumulatedScroll = 0f
        }
        return Offset.Zero
    }
}

internal const val AtTopSlopPx = 0.5f

@Composable
fun rememberFloatingTabBarScrollConnection(
    initialIsInline: Boolean = false,
    scrollThreshold: Dp = 50.dp,
    expandThreshold: Dp = 8.dp,
    inlineBehavior: FloatingTabBarInlineBehavior = FloatingTabBarInlineBehavior.OnScrollDown
): FloatingTabBarScrollConnection = with(LocalDensity.current) {
    val scrollThresholdPx = scrollThreshold.toPx()
    val expandThresholdPx = expandThreshold.toPx()
    remember(scrollThresholdPx, expandThresholdPx, inlineBehavior, initialIsInline) {
        FloatingTabBarScrollConnection(
            initialIsInline,
            scrollThresholdPx,
            expandThresholdPx,
            inlineBehavior,
        )
    }
}

enum class FloatingTabBarInlineBehavior {
    Never,
    OnScrollDown,
    OnScrollUp,
    ExpandedAtTopOnly
}

interface FloatingTabBarScope {
    fun tab(
        key: Any,
        title: @Composable () -> Unit,
        icon: @Composable () -> Unit,
        onClick: () -> Unit,
        indication: (@Composable () -> Indication)? = { LocalIndication.current },
        onLongClick: ((Rect) -> Unit)? = null
    )

    fun standaloneTab(
        key: Any,
        icon: @Composable () -> Unit,
        onClick: () -> Unit,
        indication: (@Composable () -> Indication)? = { LocalIndication.current },
        title: @Composable () -> Unit = {},
        onLongClick: ((Rect) -> Unit)? = null
    )
}

@Composable
internal fun Modifier.tapClickable(
    indication: Indication?,
    onClick: () -> Unit,
    onLongClick: ((Rect) -> Unit)? = null,
): Modifier {
    val interactionSource = remember { MutableInteractionSource() }
    if (onLongClick == null) {
        return clickable(
            onClick = onClick,
            indication = indication,
            interactionSource = interactionSource
        )
    }
    val bounds = remember { arrayOf(Rect.Zero) }
    return onGloballyPositioned { bounds[0] = it.boundsInWindow() }
        .combinedClickable(
            onClick = onClick,
            onLongClick = { onLongClick(bounds[0]) },
            indication = indication,
            interactionSource = interactionSource
        )
}
