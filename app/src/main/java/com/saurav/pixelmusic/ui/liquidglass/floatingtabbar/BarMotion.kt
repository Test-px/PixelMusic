/**
 * Convx Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.saurav.pixelmusic.ui.liquidglass.floatingtabbar

import androidx.compose.animation.core.AnimationVector
import androidx.compose.animation.core.AnimationVector4D
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.TwoWayConverter
import androidx.compose.animation.core.VectorizedFiniteAnimationSpec
import androidx.compose.ui.geometry.Rect

internal class SpringEasing(private val zeta: Float, private val omegaT: Float = 7.8f) : Easing {
    private val root = kotlin.math.sqrt(1f - zeta * zeta)
    private val end = raw(1f)

    private fun raw(t: Float): Float {
        val wd = omegaT * root * t
        return 1f - kotlin.math.exp(-zeta * omegaT * t) *
            (kotlin.math.cos(wd) + zeta / root * kotlin.math.sin(wd))
    }

    override fun transform(fraction: Float): Float =
        if (fraction >= 1f) 1f else raw(fraction) + (1f - end) * fraction
}

internal class CriticalEasing(private val omegaT: Float = 7.8f) : Easing {
    private val end = raw(1f)

    private fun raw(t: Float): Float {
        val wt = omegaT * t
        return 1f - (1f + wt) * kotlin.math.exp(-wt)
    }

    override fun transform(fraction: Float): Float =
        if (fraction >= 1f) 1f else raw(fraction) + (1f - end) * fraction
}

internal class AxisCurve(
    val delayMs: Int,
    val durationMs: Int,
    val easing: Easing,
    val sizeEasing: Easing = easing,
) {
    val endMs: Int get() = delayMs + durationMs

    private fun fraction(playMs: Float) = ((playMs - delayMs) / durationMs).coerceIn(0f, 1f)

    fun progress(playMs: Float): Float = easing.transform(fraction(playMs))

    fun sizeProgress(playMs: Float): Float = sizeEasing.transform(fraction(playMs))

    fun edges(playMs: Float, fromStart: Float, fromEnd: Float, toStart: Float, toEnd: Float): Pair<Float, Float> {
        val p = progress(playMs)
        val sp = sizeProgress(playMs)
        val fromCenter = (fromStart + fromEnd) / 2f
        val center = fromCenter + ((toStart + toEnd) / 2f - fromCenter) * p
        val fromSize = fromEnd - fromStart
        val half = (fromSize + ((toEnd - toStart) - fromSize) * sp) / 2f
        return (center - half) to (center + half)
    }
}

internal class AxisStaggerSpec(
    private val x: AxisCurve,
    private val y: AxisCurve,
) : FiniteAnimationSpec<Rect> {

    override fun <V : AnimationVector> vectorize(
        converter: TwoWayConverter<Rect, V>,
    ): VectorizedFiniteAnimationSpec<V> = Vectorized(x, y)

    val durationMs: Int get() = maxOf(x.endMs, y.endMs)

    fun rectAt(playMs: Float, from: Rect, to: Rect): Rect {
        val (l, r) = x.edges(playMs, from.left, from.right, to.left, to.right)
        val (t, b) = y.edges(playMs, from.top, from.bottom, to.top, to.bottom)
        return Rect(l, t, r, b)
    }

    @Suppress("UNCHECKED_CAST")
    private class Vectorized<V : AnimationVector>(
        private val x: AxisCurve,
        private val y: AxisCurve,
    ) : VectorizedFiniteAnimationSpec<V> {

        override fun getValueFromNanos(
            playTimeNanos: Long,
            initialValue: V,
            targetValue: V,
            initialVelocity: V,
        ): V {
            val from = initialValue as AnimationVector4D
            val to = targetValue as AnimationVector4D
            val ms = playTimeNanos / 1_000_000f
            val (l, r) = x.edges(ms, from.v1, from.v3, to.v1, to.v3)
            val (t, b) = y.edges(ms, from.v2, from.v4, to.v2, to.v4)
            return AnimationVector4D(l, t, r, b) as V
        }

        override fun getVelocityFromNanos(
            playTimeNanos: Long,
            initialValue: V,
            targetValue: V,
            initialVelocity: V,
        ): V {
            val window = 2_000_000L
            val before = getValueFromNanos((playTimeNanos - window).coerceAtLeast(0L), initialValue, targetValue, initialVelocity) as AnimationVector4D
            val after = getValueFromNanos(playTimeNanos + window, initialValue, targetValue, initialVelocity) as AnimationVector4D
            val perSecond = 1_000_000_000f / (playTimeNanos + window - (playTimeNanos - window).coerceAtLeast(0L))
            return AnimationVector4D(
                (after.v1 - before.v1) * perSecond,
                (after.v2 - before.v2) * perSecond,
                (after.v3 - before.v3) * perSecond,
                (after.v4 - before.v4) * perSecond,
            ) as V
        }

        override fun getDurationNanos(initialValue: V, targetValue: V, initialVelocity: V): Long =
            maxOf(x.endMs, y.endMs) * 1_000_000L
    }
}

internal object BarMotion {
    const val CollapseYDelayMs = 67

    val CollapseSpring = SpringEasing(zeta = 0.62f)
    val ExpandSpring = SpringEasing(zeta = 0.58f)

    val BarSurfaceCollapseSpring = CriticalEasing()
    val BarSurfaceExpandSpring = SpringEasing(zeta = 0.74f)

    val BarSurfaceExpandWidthSpring = SpringEasing(zeta = 0.40f)

    val AccessoryCollapseXSpring = SpringEasing(zeta = 0.56f, omegaT = 9f)
    val AccessoryExpandXSpring = SpringEasing(zeta = 0.34f, omegaT = 9f)

    val Travel = CriticalEasing()

    val CollapseAccessory = AxisStaggerSpec(
        x = AxisCurve(0, 560, Travel, sizeEasing = AccessoryCollapseXSpring),
        y = AxisCurve(CollapseYDelayMs, 560, Travel, sizeEasing = CollapseSpring),
    )

    val ExpandAccessory = AxisStaggerSpec(
        y = AxisCurve(0, 470, Travel, sizeEasing = ExpandSpring),
        x = AxisCurve(33, 450, Travel, sizeEasing = AccessoryExpandXSpring),
    )

    fun surface(durationMs: Int, sizeSpring: Easing, widthSpring: Easing = sizeSpring) = AxisStaggerSpec(
        x = AxisCurve(0, durationMs, Travel, sizeEasing = widthSpring),
        y = AxisCurve(0, durationMs, Travel, sizeEasing = sizeSpring),
    )
}
