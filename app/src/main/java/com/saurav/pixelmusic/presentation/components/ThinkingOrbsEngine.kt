package com.saurav.pixelmusic.presentation.components

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Kotlin / Jetpack Compose port of thinking-orbs (MIT © Jakub Antalik).
 * Pure-math 3D-projected dotted orb engine with 9 distinct animated states.
 */
enum class ThinkingOrbState(val label: String) {
    WORKING("Working…"),
    SEARCHING("Searching…"),
    SOLVING("Solving…"),
    LISTENING("Listening…"),
    CONNECTING("Connecting…"),
    WEAVING("Weaving…"),
    COMPOSING("Composing…"),
    BREATHING("Thinking…"),
    SHAPING("Shaping…")
}

enum class ThinkingOrbPresetSize(val px: Int) {
    PX_64(64),
    PX_20(20)
}

private enum class OrbModeKey {
    ORBITS,
    GLOBE,
    RUBIK,
    WAVE,
    WEB,
    BRAID,
    RIBBON,
    RING,
    MORPH
}

private data class OrbDot(
    val x: Float,
    val y: Float,
    val z: Float,
    var r: Float,
    val white: Float,
    val a: Float = 1f
)

private data class OrbLine(
    val x1: Float,
    val y1: Float,
    val x2: Float,
    val y2: Float,
    val white: Float,
    val a: Float = 1f,
    val w: Float
)

private data class OrbFrame(
    val dots: List<OrbDot>,
    val lines: List<OrbLine>
)

private data class OrbPreset(
    val speed: Double,
    val count: Double,
    val size: Double,
    val extra: Map<String, Double> = emptyMap()
)

private data class ResolvedOrbPreset(
    val mode: OrbModeKey,
    val speed: Double,
    val opts: Map<String, Double>
)

private val STATE_TO_MODE: Map<ThinkingOrbState, OrbModeKey> = mapOf(
    ThinkingOrbState.WORKING to OrbModeKey.ORBITS,
    ThinkingOrbState.SEARCHING to OrbModeKey.GLOBE,
    ThinkingOrbState.SOLVING to OrbModeKey.RUBIK,
    ThinkingOrbState.LISTENING to OrbModeKey.WAVE,
    ThinkingOrbState.CONNECTING to OrbModeKey.WEB,
    ThinkingOrbState.WEAVING to OrbModeKey.BRAID,
    ThinkingOrbState.COMPOSING to OrbModeKey.RIBBON,
    ThinkingOrbState.BREATHING to OrbModeKey.RING,
    ThinkingOrbState.SHAPING to OrbModeKey.MORPH
)

private val COUNT_PAIRS = listOf(
    "latRings" to "lonDensity",
    "rings" to "lonDensity",
    "lanes" to "segs"
)

private val COUNT_KEYS = listOf("orbitN", "ghostN", "nodeN", "strandN", "signals")
private val ICON_DENSITY_KEYS = listOf("iconD")
private val RADIUS_KEYS = listOf(
    "rBase",
    "rDepth",
    "rActive",
    "rDot",
    "ghostR",
    "partR",
    "partRDepth",
    "nodeR",
    "nodeRDepth"
)

private val BASE_PROFILES: Map<OrbModeKey, Map<String, Double>> = mapOf(
    OrbModeKey.GLOBE to mapOf(
        "latRings" to 17.0,
        "lonDensity" to 44.0,
        "rBase" to 0.6,
        "rDepth" to 1.7,
        "rBoost" to 1.0,
        "inkFar" to 0.62,
        "inkSpan" to 0.54,
        "rsPow" to 0.6,
        "rMin" to 0.3
    ),
    OrbModeKey.ORBITS to mapOf(
        "orbitN" to 12.0,
        "ghostN" to 40.0,
        "ghostR" to 0.9,
        "ghostA" to 0.5,
        "particles" to 3.0,
        "partR" to 1.2,
        "partRDepth" to 1.6,
        "rsPow" to 0.6,
        "rMin" to 0.3
    ),
    OrbModeKey.RUBIK to mapOf(
        "latRings" to 15.0,
        "lonDensity" to 40.0,
        "moveCount" to 14.0,
        "rBase" to 0.6,
        "rDepth" to 1.7,
        "rActive" to 0.3,
        "inkFar" to 0.62,
        "inkSpan" to 0.54,
        "rsPow" to 0.6,
        "rMin" to 0.3
    ),
    OrbModeKey.WAVE to mapOf(
        "rings" to 15.0,
        "lonDensity" to 40.0,
        "rBase" to 0.6,
        "rDepth" to 1.7,
        "rsPow" to 0.6,
        "rMin" to 0.3
    ),
    OrbModeKey.WEB to mapOf(
        "nodeN" to 30.0,
        "thr" to 0.72,
        "signals" to 5.0,
        "nodeR" to 1.4,
        "nodeRDepth" to 1.8,
        "lineW" to 0.8,
        "rsPow" to 0.6,
        "rMin" to 0.3
    ),
    OrbModeKey.BRAID to mapOf(
        "strandN" to 52.0,
        "turns" to 3.0,
        "ghostN" to 150.0,
        "rBase" to 1.2,
        "rDepth" to 1.8,
        "rsPow" to 0.6,
        "rMin" to 0.3
    ),
    OrbModeKey.RIBBON to mapOf(
        "lanes" to 5.0,
        "segs" to 88.0,
        "ghostN" to 150.0,
        "rBase" to 1.1,
        "rDepth" to 1.7,
        "rsPow" to 0.6,
        "rMin" to 0.3
    ),
    OrbModeKey.RING to mapOf(
        "lanes" to 5.0,
        "segs" to 88.0,
        "ghostN" to 0.0,
        "faceOn" to 1.0,
        "rBase" to 1.1,
        "rDepth" to 1.7,
        "rsPow" to 0.6,
        "rMin" to 0.3
    ),
    OrbModeKey.MORPH to mapOf(
        "rDot" to 0.021,
        "iconD" to 1.0,
        "rMin" to 0.25
    )
)

private val PRESETS: Map<OrbModeKey, Map<ThinkingOrbPresetSize, OrbPreset>> = mapOf(
    OrbModeKey.ORBITS to mapOf(
        ThinkingOrbPresetSize.PX_64 to OrbPreset(1.885, 1.0, 1.0),
        ThinkingOrbPresetSize.PX_20 to OrbPreset(3.9, 0.238, 2.4)
    ),
    OrbModeKey.GLOBE to mapOf(
        ThinkingOrbPresetSize.PX_64 to OrbPreset(2.015, 0.42, 1.15, mapOf("scanMul" to 4.08, "dimBase" to 0.45)),
        ThinkingOrbPresetSize.PX_20 to OrbPreset(2.665, 0.105, 1.75, mapOf("scanMul" to 4.335, "dimBase" to 0.45))
    ),
    OrbModeKey.RUBIK to mapOf(
        ThinkingOrbPresetSize.PX_64 to OrbPreset(1.82, 0.35, 1.05),
        ThinkingOrbPresetSize.PX_20 to OrbPreset(1.95, 0.088, 1.9)
    ),
    OrbModeKey.WAVE to mapOf(
        ThinkingOrbPresetSize.PX_64 to OrbPreset(4.388, 0.341, 1.0),
        ThinkingOrbPresetSize.PX_20 to OrbPreset(3.998, 0.105, 1.6)
    ),
    OrbModeKey.WEB to mapOf(
        ThinkingOrbPresetSize.PX_64 to OrbPreset(3.315, 1.35, 0.95),
        ThinkingOrbPresetSize.PX_20 to OrbPreset(6.63, 0.25, 1.52)
    ),
    OrbModeKey.BRAID to mapOf(
        ThinkingOrbPresetSize.PX_64 to OrbPreset(1.625, 0.5, 1.0),
        ThinkingOrbPresetSize.PX_20 to OrbPreset(2.75, 0.1125, 1.36)
    ),
    OrbModeKey.RIBBON to mapOf(
        ThinkingOrbPresetSize.PX_64 to OrbPreset(2.34, 0.25, 0.85, mapOf("spin" to 0.0, "bandMul" to 3.9, "wobMul" to 1.0)),
        ThinkingOrbPresetSize.PX_20 to OrbPreset(3.12, 0.051, 1.073, mapOf("spin" to 0.0, "bandMul" to 4.94, "wobMul" to 1.0))
    ),
    OrbModeKey.RING to mapOf(
        ThinkingOrbPresetSize.PX_64 to OrbPreset(3.24, 0.25, 0.956, mapOf("spin" to 0.0, "bandMul" to 3.627, "wobMul" to 0.368)),
        ThinkingOrbPresetSize.PX_20 to OrbPreset(3.78, 0.028, 1.622, mapOf("spin" to 0.0, "bandMul" to 3.968, "wobMul" to 0.565))
    ),
    OrbModeKey.MORPH to mapOf(
        ThinkingOrbPresetSize.PX_64 to OrbPreset(2.405, 0.702, 0.395, mapOf("spread" to 1.45)),
        ThinkingOrbPresetSize.PX_20 to OrbPreset(2.08, 0.53, 1.011, mapOf("spread" to 1.45))
    )
)

private val presetCache = HashMap<Pair<ThinkingOrbState, ThinkingOrbPresetSize>, ResolvedOrbPreset>()

private fun scaleCounts(opts: Map<String, Double>, scale: Double): Map<String, Double> {
    val out = opts.toMutableMap()
    val done = HashSet<String>()
    val rt = sqrt(scale)
    for ((a, b) in COUNT_PAIRS) {
        val va = out[a]
        val vb = out[b]
        if (va != null && vb != null && !done.contains(a) && !done.contains(b)) {
            out[a] = max(2, (va * rt).roundToInt()).toDouble()
            out[b] = max(2, (vb * rt).roundToInt()).toDouble()
            done.add(a)
            done.add(b)
        }
    }
    for (k in COUNT_KEYS) {
        val v = out[k]
        if (v != null && v != 0.0 && !done.contains(k)) {
            out[k] = max(1, (v * scale).roundToInt()).toDouble()
        }
    }
    for (k in ICON_DENSITY_KEYS) {
        val v = out[k]
        if (v != null) {
            out[k] = max(0.02, v * scale)
        }
    }
    return out
}

private fun scaleRadii(opts: Map<String, Double>, scale: Double): Map<String, Double> {
    val out = opts.toMutableMap()
    for (k in RADIUS_KEYS) {
        val v = out[k]
        if (v != null) out[k] = v * scale
    }
    out["rSizeMul"] = (out["rSizeMul"] ?: 1.0) * scale
    return out
}

private fun resolvePreset(state: ThinkingOrbState, size: ThinkingOrbPresetSize): ResolvedOrbPreset {
    val key = state to size
    presetCache[key]?.let { return it }

    val mode = STATE_TO_MODE.getValue(state)
    val preset = PRESETS.getValue(mode).getValue(size)
    var opts = BASE_PROFILES.getValue(mode)
    if (preset.count != 1.0) opts = scaleCounts(opts, preset.count)
    if (preset.size != 1.0) opts = scaleRadii(opts, preset.size)
    if (preset.extra.isNotEmpty()) {
        opts = opts.toMutableMap().apply { putAll(preset.extra) }
    }
    val resolved = ResolvedOrbPreset(mode = mode, speed = preset.speed, opts = opts)
    presetCache[key] = resolved
    return resolved
}

// --- Core math helpers -------------------------------------------------------------------------

private fun lerpD(a: Double, b: Double, f: Double): Double = a + (b - a) * f

private fun frac(x: Double): Double = x - floor(x)

private fun hashD(a: Double, b: Double): Double {
    val h = sin(a * 12.9898 + b * 78.233) * 43758.5453
    return h - floor(h)
}

private fun vnoise(x: Double, y: Double): Double {
    val xi = floor(x)
    val yi = floor(y)
    var fx = x - xi
    var fy = y - yi
    fx = fx * fx * (3.0 - 2.0 * fx)
    fy = fy * fy * (3.0 - 2.0 * fy)
    val a = hashD(xi, yi)
    val b = hashD(xi + 1.0, yi)
    val c = hashD(xi, yi + 1.0)
    val d = hashD(xi + 1.0, yi + 1.0)
    return a + (b - a) * fx + (c - a) * fy + (a - b - c + d) * fx * fy
}

private fun fibDir(i: Int, n: Int): Triple<Double, Double, Double> {
    val golden = PI * (3.0 - sqrt(5.0))
    val y = 1.0 - (2.0 * (i + 0.5)) / n
    val rad = sqrt(max(0.0, 1.0 - y * y))
    val a = i * golden
    return Triple(rad * cos(a), y, rad * sin(a))
}

private fun angleDelta(a: Double, b: Double): Double = atan2(sin(a - b), cos(a - b))

private class Projector(
    yaw: Double,
    tilt: Double,
    private val cx: Double,
    private val cy: Double,
    private val scale: Double
) {
    private val st = sin(tilt)
    private val ct = cos(tilt)
    private val sy = sin(yaw)
    private val cyw = cos(yaw)

    fun project(x: Double, y: Double, z: Double): Triple<Double, Double, Double> {
        val x1 = x * cyw + z * sy
        val z1 = -x * sy + z * cyw
        val y1 = y * ct - z1 * st
        val z2 = y * st + z1 * ct
        return Triple(cx + x1 * scale, cy - y1 * scale, z2)
    }
}

private fun radiusScale(size: Double, pow: Double): Double = (size / 300.0).pow(pow)

private fun finalizeFrame(
    dots: List<OrbDot>,
    lines: List<OrbLine>,
    rMin: Double = 0.3
): OrbFrame {
    val rMinF = rMin.toFloat()
    val visibleDots = ArrayList<OrbDot>(dots.size)
    for (d in dots) {
        if (d.a < 0.02f) continue
        d.r = max(rMinF, d.r)
        visibleDots.add(d)
    }
    visibleDots.sortBy { it.z }
    val visibleLines = if (lines.isEmpty()) emptyList() else lines.filter { it.a >= 0.02f }
    return OrbFrame(visibleDots, visibleLines)
}

// --- Mode builders -----------------------------------------------------------------------------

private fun frameOrbits(size: Double, t: Double, o: Map<String, Double>): OrbFrame {
    val cx = size / 2.0
    val cy = size / 2.0
    val rSphere = (size / 2.0) * 0.82
    val pt = Projector(t * 0.12, 0.3, cx, cy, 1.0)
    val rs = radiusScale(size, o["rsPow"] ?: 0.6)

    val dots = ArrayList<OrbDot>()
    val orbitN = (o["orbitN"] ?: 12.0).toInt()
    val ghostN = (o["ghostN"] ?: 40.0).toInt()
    val particles = (o["particles"] ?: 3.0).toInt()
    val ghostR = o["ghostR"] ?: 0.9
    val ghostA = o["ghostA"] ?: 0.5
    val partR = o["partR"] ?: 1.2
    val partRDepth = o["partRDepth"] ?: 1.6

    for (orb in 0 until orbitN) {
        val h1 = hashD(orb.toDouble(), 1.7)
        val h2 = hashD(orb.toDouble(), 5.2)
        val h3 = hashD(orb.toDouble(), 8.9)
        val ro = rSphere * (0.45 + 0.52 * h1)
        val th = h1 * 2.0 * PI
        val phi = acos(2.0 * h2 - 1.0)
        val nx = sin(phi) * cos(th)
        val ny = cos(phi)
        val nz = sin(phi) * sin(th)
        var ux = -ny
        var uy = nx
        val uz = 0.0
        val ul = max(1e-6, sqrt(ux * ux + uy * uy))
        ux /= ul
        uy /= ul
        val vx = ny * uz - nz * uy
        val vy = nz * ux - nx * uz
        val vz = nx * uy - ny * ux
        val speed = (0.25 + 0.55 * h3) * (if (h3 > 0.5) 1.0 else -1.0)

        for (k in 0 until ghostN) {
            val a = (k.toDouble() / ghostN) * 2.0 * PI
            val ca = cos(a)
            val sa = sin(a)
            val (px, py, z) = pt.project(
                (ux * ca + vx * sa) * ro,
                (uy * ca + vy * sa) * ro,
                (uz * ca + vz * sa) * ro
            )
            val depth = (z / ro + 1.0) / 2.0
            dots.add(
                OrbDot(
                    x = px.toFloat(),
                    y = py.toFloat(),
                    z = z.toFloat(),
                    r = (ghostR * rs).toFloat(),
                    white = 0.72f,
                    a = (ghostA * (0.4 + 0.6 * depth)).toFloat()
                )
            )
        }
        for (m in 0 until particles) {
            val a = t * speed + (m.toDouble() / particles) * 2.0 * PI + h2 * 6.0
            val ca = cos(a)
            val sa = sin(a)
            val (px, py, z) = pt.project(
                (ux * ca + vx * sa) * ro,
                (uy * ca + vy * sa) * ro,
                (uz * ca + vz * sa) * ro
            )
            val depth = (z / ro + 1.0) / 2.0
            dots.add(
                OrbDot(
                    x = px.toFloat(),
                    y = py.toFloat(),
                    z = z.toFloat(),
                    r = ((partR + partRDepth * depth) * rs).toFloat(),
                    white = (0.3 - 0.22 * depth).toFloat()
                )
            )
        }
    }
    return finalizeFrame(dots, emptyList(), o["rMin"] ?: 0.3)
}

private fun frameGlobe(size: Double, t: Double, o: Map<String, Double>): OrbFrame {
    val spin = 0.5
    val cx = size / 2.0
    val cy = size / 2.0
    val radius = (size / 2.0) * 0.82
    val tilt = 0.4 + 0.06 * sin(t * 0.35)
    val pt = Projector(t * spin, tilt, cx, cy, radius)
    val scan = t * (spin + (1.7 - spin) * (o["scanMul"] ?: 1.0))
    val rs = radiusScale(size, o["rsPow"] ?: 0.6)
    val dimBase = o["dimBase"] ?: 1.0
    val rBase = o["rBase"] ?: 0.6
    val rDepth = o["rDepth"] ?: 1.7
    val rBoost = o["rBoost"] ?: 1.0
    val inkFar = o["inkFar"] ?: 0.62
    val inkSpan = o["inkSpan"] ?: 0.54

    val dots = ArrayList<OrbDot>()
    val latRings = (o["latRings"] ?: 17.0).toInt()
    val lonDensity = o["lonDensity"] ?: 44.0
    for (li in 0..latRings) {
        val lat = -PI / 2.0 + (li.toDouble() / latRings) * PI
        val cosLat = cos(lat)
        val sinLat = sin(lat)
        val lonCount = max(1, (kotlin.math.abs(cosLat) * lonDensity).roundToInt())
        for (lj in 0 until lonCount) {
            val lon = (lj.toDouble() / lonCount) * 2.0 * PI
            val (px, py, z) = pt.project(cosLat * cos(lon), sinLat, cosLat * sin(lon))
            val depth = (z + 1.0) / 2.0
            val d = angleDelta(lon + t * spin, scan)
            val boost = exp(-(d * d) / 0.18) * max(0.0, z)
            dots.add(
                OrbDot(
                    x = px.toFloat(),
                    y = py.toFloat(),
                    z = z.toFloat(),
                    r = ((rBase + rDepth * depth + rBoost * boost) * rs).toFloat(),
                    white = (inkFar - inkSpan * depth).toFloat(),
                    a = (dimBase + (1.0 - dimBase) * min(1.0, boost)).toFloat()
                )
            )
        }
    }
    return finalizeFrame(dots, emptyList(), o["rMin"] ?: 0.3)
}

private data class RubikMove(val axis: Int, val lo: Double, val hi: Double, val ang: Double)

private fun makeRubikMoves(count: Int): List<RubikMove> {
    val moves = ArrayList<RubikMove>(count)
    for (i in 0 until count) {
        val axis = min(2, floor(hashD(i.toDouble(), 2.3) * 3.0).toInt())
        val lo = -1.0 + 0.5 * min(3, floor(hashD(i.toDouble(), 5.9) * 4.0).toInt())
        val dir = if (hashD(i.toDouble(), 7.7) < 0.5) 1.0 else -1.0
        moves.add(RubikMove(axis, lo, lo + 0.5, dir * PI / 2.0))
    }
    return moves
}

private fun frameRubik(size: Double, t: Double, o: Map<String, Double>): OrbFrame {
    val cx = size / 2.0
    val cy = size / 2.0
    val radius = (size / 2.0) * 0.82
    val pt = Projector(t * 0.55, 0.35 + 0.1 * sin(t * 0.9), cx, cy, radius)
    val rs = radiusScale(size, o["rsPow"] ?: 0.6)
    val moveCount = (o["moveCount"] ?: 14.0).toInt()
    val moves = makeRubikMoves(moveCount)

    val slotDur = 0.42
    val rest = 1.2
    val cyc = 2.0 * moveCount * slotDur + rest
    val tc = t % cyc
    val amount = DoubleArray(moveCount)
    var active = -1
    if (tc < 2.0 * moveCount * slotDur) {
        val slot = floor(tc / slotDur).toInt()
        val p = (tc - slot * slotDur) / slotDur
        val cl = min(1.0, p / 0.7)
        val ep = 1.0 - (1.0 - cl).pow(3.0)
        if (slot < moveCount) {
            for (i in 0 until slot) amount[i] = 1.0
            amount[slot] = ep
            active = slot
        } else {
            val u = 2 * moveCount - 1 - slot
            for (i in 0 until u) amount[i] = 1.0
            amount[u] = 1.0 - ep
            active = u
        }
    }

    val rBase = o["rBase"] ?: 0.6
    val rDepth = o["rDepth"] ?: 1.7
    val rActive = o["rActive"] ?: 0.3
    val inkFar = o["inkFar"] ?: 0.62
    val inkSpan = o["inkSpan"] ?: 0.54
    val latRings = (o["latRings"] ?: 15.0).toInt()
    val lonDensity = o["lonDensity"] ?: 40.0

    val dots = ArrayList<OrbDot>()
    for (li in 0..latRings) {
        val lat = -PI / 2.0 + (li.toDouble() / latRings) * PI
        val cosLat = cos(lat)
        val sinLat = sin(lat)
        val lonCount = max(1, (kotlin.math.abs(cosLat) * lonDensity).roundToInt())
        for (lj in 0 until lonCount) {
            val lon = (lj.toDouble() / lonCount) * 2.0 * PI
            var x = cosLat * cos(lon)
            var y = sinLat
            var z = cosLat * sin(lon)
            var inActive = false
            for (i in 0 until moveCount) {
                if (amount[i] <= 0.0) continue
                val mv = moves[i]
                val coord = when (mv.axis) {
                    0 -> x
                    1 -> y
                    else -> z
                }
                if (coord < mv.lo || coord >= mv.hi) continue
                if (i == active) inActive = true
                val a = mv.ang * amount[i]
                val ca = cos(a)
                val sa = sin(a)
                when (mv.axis) {
                    0 -> {
                        val y2 = y * ca - z * sa
                        z = y * sa + z * ca
                        y = y2
                    }
                    1 -> {
                        val x2 = x * ca + z * sa
                        z = -x * sa + z * ca
                        x = x2
                    }
                    else -> {
                        val x2 = x * ca - y * sa
                        y = x * sa + y * ca
                        x = x2
                    }
                }
            }
            val (px, py, zr) = pt.project(x, y, z)
            val depth = (zr + 1.0) / 2.0
            dots.add(
                OrbDot(
                    x = px.toFloat(),
                    y = py.toFloat(),
                    z = zr.toFloat(),
                    r = ((rBase + rDepth * depth + if (inActive) rActive else 0.0) * rs).toFloat(),
                    white = (inkFar - inkSpan * depth - if (inActive) 0.14 else 0.0).toFloat()
                )
            )
        }
    }
    return finalizeFrame(dots, emptyList(), o["rMin"] ?: 0.3)
}

private fun frameWave(size: Double, t: Double, o: Map<String, Double>): OrbFrame {
    val cx = size / 2.0
    val cy = size / 2.0
    val rSphere = (size / 2.0) * 0.874
    val pt = Projector(t * 0.18, 0.38, cx, cy, 1.0)
    val rs = radiusScale(size, o["rsPow"] ?: 0.6)
    val rBase = o["rBase"] ?: 0.6
    val rDepth = o["rDepth"] ?: 1.7
    val rings = (o["rings"] ?: 15.0).toInt()
    val lonDensity = o["lonDensity"] ?: 40.0

    val dots = ArrayList<OrbDot>()
    for (ri in 0..rings) {
        val lat = -PI / 2.0 + (ri.toDouble() / rings) * PI
        val cosLat = cos(lat)
        val sinLat = sin(lat)
        val w = 0.62 * sin(t * 2.1 - ri * 0.52) + 0.38 * sin(t * 1.27 + ri * 0.83)
        val rr = rSphere * (0.88 + 0.105 * w)
        val lonCount = max(1, (kotlin.math.abs(cosLat) * lonDensity).roundToInt())
        for (lj in 0 until lonCount) {
            val lon = (lj.toDouble() / lonCount) * 2.0 * PI
            val (px, py, z) = pt.project(cosLat * cos(lon) * rr, sinLat * rr, cosLat * sin(lon) * rr)
            val depth = (z / rSphere + 1.0) / 2.0
            val crest = max(0.0, w)
            dots.add(
                OrbDot(
                    x = px.toFloat(),
                    y = py.toFloat(),
                    z = z.toFloat(),
                    r = ((rBase + rDepth * depth) * (1.0 + 0.4 * crest) * rs).toFloat(),
                    white = (0.66 - 0.56 * depth - 0.1 * crest).toFloat()
                )
            )
        }
    }
    return finalizeFrame(dots, emptyList(), o["rMin"] ?: 0.3)
}

private fun frameBraid(size: Double, t: Double, o: Map<String, Double>): OrbFrame {
    val cx = size / 2.0
    val cy = size / 2.0
    val rSphere = (size / 2.0) * 0.76
    val pt = Projector(t * 0.4, 0.3, cx, cy, 1.0)
    val rs = radiusScale(size, o["rsPow"] ?: 0.6)
    val ghostN = (o["ghostN"] ?: 150.0).toInt()
    val strandN = (o["strandN"] ?: 52.0).toInt()
    val turns = o["turns"] ?: 3.0
    val rBase = o["rBase"] ?: 1.2
    val rDepth = o["rDepth"] ?: 1.8

    val dots = ArrayList<OrbDot>(ghostN + 3 * strandN)
    for (i in 0 until ghostN) {
        val (dx, dy, dz) = fibDir(i, ghostN)
        val (px, py, z) = pt.project(dx * rSphere, dy * rSphere, dz * rSphere)
        val depth = (z / rSphere + 1.0) / 2.0
        dots.add(
            OrbDot(
                x = px.toFloat(),
                y = py.toFloat(),
                z = z.toFloat(),
                r = (0.8 * rs).toFloat(),
                white = 0.78f,
                a = (0.1 + 0.22 * depth).toFloat()
            )
        )
    }

    for (s in 0 until 3) {
        val phase = (s / 3.0) * 2.0 * PI
        for (i in 0 until strandN) {
            val u = (frac(i.toDouble() / strandN + t * 0.045) * 2.0 - 1.0) * 0.96
            val surf = sqrt(max(0.0, 1.0 - u * u))
            val endFade = min(1.0, (1.0 - kotlin.math.abs(u)) / 0.1)
            val a = u * PI * turns + phase
            val weave = 1.0 + 0.075 * sin(u * PI * turns * 2.0 + phase * 2.0 + t * 0.8)
            val rr = surf * rSphere * weave
            val (px, py, zr) = pt.project(cos(a) * rr, u * rSphere * weave, sin(a) * rr)
            val depth = (zr / rSphere + 1.0) / 2.0
            dots.add(
                OrbDot(
                    x = px.toFloat(),
                    y = py.toFloat(),
                    z = zr.toFloat(),
                    r = ((rBase + rDepth * depth) * rs).toFloat(),
                    white = (0.55 - 0.45 * depth).toFloat(),
                    a = (endFade * (0.45 + 0.55 * depth)).toFloat()
                )
            )
        }
    }
    return finalizeFrame(dots, emptyList(), o["rMin"] ?: 0.3)
}

private fun frameRibbon(size: Double, t: Double, o: Map<String, Double>): OrbFrame {
    val cx = size / 2.0
    val cy = size / 2.0
    val rSphere = (size / 2.0) * 0.78
    val spin = o["spin"] ?: 1.0
    val camTilt = 0.3
    val pt = Projector(t * 0.1 * spin, camTilt, cx, cy, 1.0)
    val rs = radiusScale(size, o["rsPow"] ?: 0.6)
    val faceOn = (o["faceOn"] ?: 0.0) != 0.0

    val dots = ArrayList<OrbDot>()
    val ghostN = (o["ghostN"] ?: 150.0).toInt()
    for (i in 0 until ghostN) {
        val (dx, dy, dz) = fibDir(i, ghostN)
        val (px, py, z) = pt.project(dx * rSphere, dy * rSphere, dz * rSphere)
        val depth = (z / rSphere + 1.0) / 2.0
        dots.add(
            OrbDot(
                x = px.toFloat(),
                y = py.toFloat(),
                z = z.toFloat(),
                r = (0.8 * rs).toFloat(),
                white = 0.78f,
                a = (0.1 + 0.22 * depth).toFloat()
            )
        )
    }

    val ya = t * 0.24 * spin
    val ta = if (faceOn) -camTilt else 0.55 + 0.3 * sin(t * 0.18) * spin
    val ux = cos(ya)
    val uy = 0.0
    val uz = sin(ya)
    val vx = -uz * sin(ta)
    val vy = cos(ta)
    val vz = ux * sin(ta)
    val nx = uy * vz - uz * vy
    val ny = uz * vx - ux * vz
    val nz = ux * vy - uy * vx

    val wobMul = o["wobMul"] ?: 1.0
    val wobAmp = 0.23 * wobMul
    val baseR = if (faceOn) rSphere / (1.0 + 0.85 * wobAmp) else rSphere
    val baseLanes = o["lanes"] ?: 5.0
    val segs = (o["segs"] ?: 88.0).toInt()
    val lanes = max(1, (baseLanes * (o["bandMul"] ?: 1.0)).roundToInt())
    val rBase = o["rBase"] ?: 1.1
    val rDepth = o["rDepth"] ?: 1.7

    for (w in 0 until lanes) {
        val laneOff = (w - (lanes - 1) / 2.0) * 0.075
        val edge = kotlin.math.abs(w - (lanes - 1) / 2.0) / max(1.0, (lanes - 1) / 2.0)
        for (k in 0 until segs) {
            val a = (k.toDouble() / segs) * 2.0 * PI
            val wob = (0.16 * sin(a * 3.0 - t * 1.7 + w * 0.22) + 0.07 * sin(a * 5.0 + t * 1.1)) * wobMul
            val radial = if (faceOn) 1.0 + wob else 1.0
            val off = if (faceOn) laneOff else laneOff + wob
            val ca = cos(a)
            val sa = sin(a)
            val x = ux * ca + vx * sa + nx * off
            val y = uy * ca + vy * sa + ny * off
            val z = uz * ca + vz * sa + nz * off
            val l = sqrt(x * x + y * y + z * z)
            val rr = baseR * radial
            val (px, py, zr) = pt.project((x / l) * rr, (y / l) * rr, (z / l) * rr)
            val depth = (zr / rSphere + 1.0) / 2.0
            dots.add(
                OrbDot(
                    x = px.toFloat(),
                    y = py.toFloat(),
                    z = zr.toFloat(),
                    r = ((rBase + rDepth * depth) * (1.0 - 0.25 * edge) * rs).toFloat(),
                    white = (0.52 - 0.44 * depth + 0.18 * edge).toFloat(),
                    a = (0.4 + 0.6 * depth).toFloat()
                )
            )
        }
    }
    return finalizeFrame(dots, emptyList(), o["rMin"] ?: 0.3)
}

private fun frameWeb(size: Double, t: Double, o: Map<String, Double>): OrbFrame {
    val cx = size / 2.0
    val cy = size / 2.0
    val rSphere = (size / 2.0) * 0.8 * (o["spread"] ?: 1.0)
    val pt = Projector(t * 0.12, 0.32, cx, cy, rSphere)
    val rs = radiusScale(size, o["rsPow"] ?: 0.6)
    val nodeN = (o["nodeN"] ?: 30.0).toInt()
    val thr = o["thr"] ?: 0.72
    val nodeR = o["nodeR"] ?: 1.4
    val nodeRDepth = o["nodeRDepth"] ?: 1.8
    val lineW = o["lineW"] ?: 0.8

    val nodes = ArrayList<Triple<Double, Double, Double>>(nodeN)
    for (i in 0 until nodeN) {
        val (dx, dy, dz) = fibDir(i, nodeN)
        val x = dx + 0.3 * (vnoise(i * 0.31 + 9.0, t * 0.24) - 0.5) * 2.0
        val y = dy + 0.3 * (vnoise(i * 0.53 + 27.0, t * 0.21) - 0.5) * 2.0
        val z = dz + 0.3 * (vnoise(i * 0.77 + 55.0, t * 0.27) - 0.5) * 2.0
        val l = sqrt(x * x + y * y + z * z)
        nodes.add(Triple(x / l, y / l, z / l))
    }

    val lines = ArrayList<OrbLine>()
    val dots = ArrayList<OrbDot>()

    for (i in 0 until nodeN) {
        val ni = nodes[i]
        for (j in i + 1 until nodeN) {
            val nj = nodes[j]
            val dx = ni.first - nj.first
            val dy = ni.second - nj.second
            val dz = ni.third - nj.third
            val dist = sqrt(dx * dx + dy * dy + dz * dz)
            if (dist >= thr) continue
            val (x1, y1, z1) = pt.project(ni.first, ni.second, ni.third)
            val (x2, y2, z2) = pt.project(nj.first, nj.second, nj.third)
            val depth = ((z1 + z2) / 2.0 + 1.0) / 2.0
            lines.add(
                OrbLine(
                    x1 = x1.toFloat(),
                    y1 = y1.toFloat(),
                    x2 = x2.toFloat(),
                    y2 = y2.toFloat(),
                    white = 0.42f,
                    a = ((1.0 - dist / thr) * (0.3 + 0.55 * depth)).toFloat(),
                    w = max(0.6, lineW * rs).toFloat()
                )
            )
        }
    }

    for (i in 0 until nodeN) {
        val ni = nodes[i]
        val (px, py, z) = pt.project(ni.first, ni.second, ni.third)
        val depth = (z + 1.0) / 2.0
        val pulse = 1.0 + 0.25 * sin(t * 1.4 + i * 2.7)
        dots.add(
            OrbDot(
                x = px.toFloat(),
                y = py.toFloat(),
                z = z.toFloat(),
                r = ((nodeR + nodeRDepth * depth) * pulse * rs).toFloat(),
                white = (0.55 - 0.45 * depth).toFloat()
            )
        )
    }

    val signals = (o["signals"] ?: 5.0).toInt()
    for (s in 0 until signals) {
        val seg = floor(t * 0.55 + s * 7.31)
        val a = floor(hashD(seg, s * 3.1 + 1.7) * nodeN).toInt().coerceIn(0, nodeN - 1)
        val b = floor(hashD(seg, s * 5.7 + 4.2) * nodeN).toInt().coerceIn(0, nodeN - 1)
        if (a == b) continue
        val f = frac(t * 0.55 + s * 7.31)
        val na = nodes[a]
        val nb = nodes[b]
        val x = lerpD(na.first, nb.first, f)
        val y = lerpD(na.second, nb.second, f)
        val z = lerpD(na.third, nb.third, f)
        val l = max(1e-6, sqrt(x * x + y * y + z * z))
        val (px, py, zr) = pt.project(x / l, y / l, z / l)
        val depth = (zr + 1.0) / 2.0
        dots.add(
            OrbDot(
                x = px.toFloat(),
                y = py.toFloat(),
                z = zr.toFloat(),
                r = ((nodeR * 1.5 + nodeRDepth * depth) * rs).toFloat(),
                white = 0.05f,
                a = (0.5 + 0.5 * depth).toFloat()
            )
        )
    }

    return finalizeFrame(dots, lines, o["rMin"] ?: 0.3)
}

private typealias MorphPath = (Double) -> Pair<Double, Double>

private fun smoothE(x: Double): Double = x * x * (3.0 - 2.0 * x)

private fun polyPath(verts: List<Pair<Double, Double>>): MorphPath {
    val vCount = verts.size
    val lengths = DoubleArray(vCount)
    var total = 0.0
    for (i in 0 until vCount) {
        val a = verts[i]
        val b = verts[(i + 1) % vCount]
        val l = hypot(b.first - a.first, b.second - a.second)
        lengths[i] = l
        total += l
    }
    return { f ->
        var target = f * total
        var i = 0
        while (target > lengths[i] && i < vCount - 1) {
            target -= lengths[i]
            i++
        }
        val a = verts[i]
        val b = verts[(i + 1) % vCount]
        val ff = if (lengths[i] > 0.0) min(1.0, target / lengths[i]) else 0.0
        (a.first + (b.first - a.first) * ff) to (a.second + (b.second - a.second) * ff)
    }
}

private val MORPH_CIRCLE: MorphPath = { f ->
    val a = -PI / 2.0 + f * 2.0 * PI
    (cos(a) * 0.24) to (sin(a) * 0.24)
}

private val MORPH_TRIANGLE: MorphPath = polyPath(
    listOf(
        0.0 to -0.26,
        0.24 to 0.16,
        -0.24 to 0.16
    )
)

private val MORPH_SQUARE: MorphPath = polyPath(
    listOf(
        0.0 to -0.2,
        0.2 to -0.2,
        0.2 to 0.2,
        -0.2 to 0.2,
        -0.2 to -0.2
    )
)

private val MORPH_CYCLE = listOf(MORPH_CIRCLE, MORPH_TRIANGLE, MORPH_SQUARE)

private fun frameMorph(size: Double, t: Double, o: Map<String, Double>): OrbFrame {
    val hold = 1.4
    val morph = 0.9
    val segDur = hold + morph
    val kCount = MORPH_CYCLE.size
    val tc = t % (segDur * kCount)
    val k = floor(tc / segDur).toInt().coerceIn(0, kCount - 1)
    val local = tc - k * segDur
    val m = if (local > hold) smoothE((local - hold) / morph) else 0.0
    val sprd = o["spread"] ?: 1.0

    val pA = MORPH_CYCLE[k]
    val pB = MORPH_CYCLE[(k + 1) % kCount]
    val sampleCount = 160
    val pts = ArrayList<Pair<Double, Double>>(sampleCount)
    for (i in 0 until sampleCount) {
        val f = i.toDouble() / sampleCount
        val a = pA(f)
        val b = pB(f)
        pts.add(
            ((a.first + (b.first - a.first) * m) * sprd) to
                ((a.second + (b.second - a.second) * m) * sprd)
        )
    }

    val lengths = DoubleArray(sampleCount)
    var total = 0.0
    for (i in 0 until sampleCount) {
        val a = pts[i]
        val b = pts[(i + 1) % sampleCount]
        val l = hypot(b.first - a.first, b.second - a.second)
        lengths[i] = l
        total += l
    }

    val n = max(6, (34.0 * (o["iconD"] ?: 1.0)).roundToInt())
    val re = (o["rDot"] ?: 0.021) * 1.35 * sprd
    val pulse = 1.0 + 0.02 * sin(local * 3.1)

    val dots = ArrayList<OrbDot>(n)
    val c2 = size / 2.0
    var seg = 0
    var acc = 0.0
    for (k2 in 0 until n) {
        val target = (k2.toDouble() / n) * total
        while (acc + lengths[seg] < target && seg < sampleCount - 1) {
            acc += lengths[seg]
            seg++
        }
        val a = pts[seg]
        val b = pts[(seg + 1) % sampleCount]
        val f = if (lengths[seg] > 0.0) min(1.0, (target - acc) / lengths[seg]) else 0.0
        val x = (a.first + (b.first - a.first) * f) * pulse
        val y = (a.second + (b.second - a.second) * f) * pulse
        dots.add(
            OrbDot(
                x = (c2 + x * size).toFloat(),
                y = (c2 + y * size).toFloat(),
                z = 0f,
                r = max(0.35, re * size).toFloat(),
                white = 0.1f
            )
        )
    }
    return finalizeFrame(dots, emptyList(), o["rMin"] ?: 0.3)
}

private fun buildOrbFrame(mode: OrbModeKey, size: Double, t: Double, opts: Map<String, Double>): OrbFrame =
    when (mode) {
        OrbModeKey.ORBITS -> frameOrbits(size, t, opts)
        OrbModeKey.GLOBE -> frameGlobe(size, t, opts)
        OrbModeKey.RUBIK -> frameRubik(size, t, opts)
        OrbModeKey.WAVE -> frameWave(size, t, opts)
        OrbModeKey.WEB -> frameWeb(size, t, opts)
        OrbModeKey.BRAID -> frameBraid(size, t, opts)
        OrbModeKey.RIBBON -> frameRibbon(size, t, opts)
        OrbModeKey.RING -> frameRibbon(size, t, opts)
        OrbModeKey.MORPH -> frameMorph(size, t, opts)
    }

// --- Compose UI components ---------------------------------------------------------------------

@Composable
fun ThinkingOrb(
    state: ThinkingOrbState = ThinkingOrbState.WORKING,
    size: Dp = 180.dp,
    preset: ThinkingOrbPresetSize = ThinkingOrbPresetSize.PX_64,
    speed: Double = 1.0,
    paused: Boolean = false,
    inkColor: Color = MaterialTheme.colorScheme.onSurface,
    paperColor: Color = MaterialTheme.colorScheme.surface,
    modifier: Modifier = Modifier
) {
    val resolved = remember(state, preset) { resolvePreset(state, preset) }
    val effSpeed = resolved.speed * speed
    var tSec by remember { mutableDoubleStateOf(0.6) }

    LaunchedEffect(paused, effSpeed) {
        if (paused) return@LaunchedEffect
        var startNanos = -1L
        val baseT = tSec
        while (isActive) {
            withFrameNanos { frameNanos ->
                if (startNanos < 0L) startNanos = frameNanos
                val elapsed = (frameNanos - startNanos) / 1_000_000_000.0
                tSec = baseT + elapsed * effSpeed
            }
        }
    }

    val density = LocalDensity.current.density
    val logicalSize = size.value.toDouble().coerceAtLeast(16.0)

    Canvas(
        modifier = modifier
            .size(size)
            .semantics {
                role = Role.Image
                contentDescription = state.label
            }
    ) {
        val frame = buildOrbFrame(resolved.mode, logicalSize, tSec, resolved.opts)
        for (line in frame.lines) {
            val w = line.white.coerceIn(0f, 1f)
            val color = lerp(inkColor, paperColor, w).copy(alpha = line.a)
            drawLine(
                color = color,
                start = Offset(line.x1 * density, line.y1 * density),
                end = Offset(line.x2 * density, line.y2 * density),
                strokeWidth = line.w * density,
                cap = StrokeCap.Round
            )
        }
        for (dot in frame.dots) {
            val w = dot.white.coerceIn(0f, 1f)
            val color = lerp(inkColor, paperColor, w).copy(alpha = dot.a)
            drawCircle(
                color = color,
                radius = dot.r * density,
                center = Offset(dot.x * density, dot.y * density)
            )
        }
    }
}

private val GENERATING_ORB_CYCLE = listOf(
    ThinkingOrbState.SEARCHING,
    ThinkingOrbState.WEAVING,
    ThinkingOrbState.CONNECTING,
    ThinkingOrbState.COMPOSING,
    ThinkingOrbState.SOLVING
)

/**
 * Drop-in replacement stage for [AiLibraryIndicatorsAnimation] when the user
 * selects the "Thinking Orbs" style in Settings -> Appearance.
 */
@Composable
internal fun ThinkingOrbStage(
    isGenerating: Boolean,
    isSuccess: Boolean = false,
    externalSuccessProgress: (() -> Float)? = null,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    var cycleIdx by remember { mutableIntStateOf(0) }
    var idleTapIdx by remember { mutableIntStateOf(0) }

    LaunchedEffect(isGenerating, isSuccess) {
        if (isGenerating && !isSuccess) {
            while (true) {
                delay(3200L)
                cycleIdx = (cycleIdx + 1) % GENERATING_ORB_CYCLE.size
            }
        }
    }

    val internalSuccessProgress = remember { Animatable(0f) }
    LaunchedEffect(isSuccess, externalSuccessProgress == null) {
        if (externalSuccessProgress == null) {
            if (isSuccess) {
                internalSuccessProgress.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(1400, easing = LinearEasing)
                )
            } else {
                internalSuccessProgress.snapTo(0f)
            }
        }
    }

    val containerHeight by animateDpAsState(
        targetValue = if (isGenerating) 350.dp else 248.dp,
        animationSpec = tween(durationMillis = 520),
        label = "orb_stage_height"
    )
    val orbSize by animateDpAsState(
        targetValue = if (isGenerating) 216.dp else 164.dp,
        animationSpec = tween(durationMillis = 520),
        label = "orb_size"
    )

    val activeState = when {
        isSuccess -> ThinkingOrbState.BREATHING
        isGenerating -> GENERATING_ORB_CYCLE[cycleIdx]
        else -> ThinkingOrbState.entries[idleTapIdx]
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(containerHeight)
            .let { base ->
                if (!isGenerating && !isSuccess) {
                    base.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        idleTapIdx = (idleTapIdx + 1) % ThinkingOrbState.entries.size
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                } else {
                    base
                }
            }
            .graphicsLayer {
                val p = externalSuccessProgress?.invoke() ?: internalSuccessProgress.value
                if (isSuccess && p > 0f) {
                    val zoom = 1f + 0.55f * p
                    scaleX = zoom
                    scaleY = zoom
                    alpha = if (p > 0.52f) {
                        (1f - (p - 0.52f) / 0.34f).coerceIn(0f, 1f)
                    } else {
                        1f
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Crossfade(
            targetState = activeState,
            animationSpec = tween(durationMillis = 480),
            label = "thinking_orb_state_crossfade"
        ) { orbState ->
            ThinkingOrb(
                state = orbState,
                size = orbSize,
                preset = ThinkingOrbPresetSize.PX_64,
                inkColor = MaterialTheme.colorScheme.primary,
                paperColor = MaterialTheme.colorScheme.surface
            )
        }
    }
}
