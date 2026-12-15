package com.saurav.pixelmusic.ui.glancewidget

import android.content.Context
import android.graphics.Path
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.updateAppWidgetState
import com.saurav.pixelmusic.data.model.WidgetStudioConfig
import kotlin.math.cos
import kotlin.math.sin

object WidgetStudioStore {
    private const val PREFS = "widget_studio"

    fun widgetIds(context: Context): List<Int> = android.appwidget.AppWidgetManager.getInstance(context)
        .getAppWidgetIds(android.content.ComponentName(context, ExpressiveWidgetReceiver::class.java)).toList()

    fun anyLyrics(context: Context): Boolean {
        val ids = widgetIds(context)
        return if (ids.isEmpty()) load(context).showLyrics else ids.any { load(context, it).showLyrics }
    }

    /** id == null is the draft for new widgets. Each placed widget keeps its own copy. */
    fun load(context: Context, id: Int? = null): WidgetStudioConfig {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (id != null && !prefs.contains("layout_$id")) save(context, load(context), id)
        val s = if (id == null) "" else "_$id"
        val default = WidgetStudioConfig()
        return WidgetStudioConfig(
            layout = prefs.getString("layout$s", null) ?: default.layout,
            shape = prefs.getString("shape$s", null) ?: default.shape,
            palette = prefs.getString("palette$s", null) ?: default.palette,
            showLyrics = prefs.getBoolean("lyrics$s", default.showLyrics),
            transparent = prefs.getBoolean("transparent$s", default.transparent),
            base = prefs.getString("base$s", null) ?: default.base
        )
    }

    fun save(context: Context, config: WidgetStudioConfig, id: Int? = null) {
        val s = if (id == null) "" else "_$id"
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("layout$s", config.layout)
            .putString("shape$s", config.shape)
            .putString("palette$s", config.palette)
            .putString("base$s", config.base)
            .putBoolean("lyrics$s", config.showLyrics)
            .putBoolean("transparent$s", config.transparent)
            .apply()
    }

    /** Pushes the saved choices to every placed widget. */
    suspend fun apply(context: Context) {
        val manager = GlanceAppWidgetManager(context)
        manager.getGlanceIds(ExpressiveWidget::class.java).forEach { id ->
            val config = load(context, manager.getAppWidgetId(id))
            updateAppWidgetState(context, PlayerInfoStateDefinition, id) { it.copy(studio = config) }
            ExpressiveWidget().update(context, id)
        }
    }
}

/** Fixed colour sets, shared by the widget and the studio preview. */
data class StudioPalette(
    val background: Long,
    val onBackground: Long,
    val accent: Long,
    val onAccent: Long,
    val container: Long,
    val onContainer: Long
) {
    companion object {
        fun of(name: String): StudioPalette? = when (name) {
            "VIOLET" -> StudioPalette(0xFF4F378B, 0xFFFFFFFF, 0xFFF7F2FA, 0xFF1D1B20, 0xFFEADDFF, 0xFF21005D)
            "GREEN" -> StudioPalette(0xFF205023, 0xFFFFFFFF, 0xFFF2F8EC, 0xFF072100, 0xFFCDE8C4, 0xFF072100)
            "CORAL" -> StudioPalette(0xFF8C2F1B, 0xFFFFFFFF, 0xFFFFF4F1, 0xFF3B0900, 0xFFFFDAD2, 0xFF3B0900)
            "BLACK" -> StudioPalette(0xFF000000, 0xFFFFFFFF, 0xFFD0BCFF, 0xFF21005D, 0xFF211F26, 0xFFD0BCFF)
            else -> null
        }
    }
}

val studioShapes = listOf("COOKIE", "CIRCLE", "SQUIRCLE", "CLOVER", "ARCH", "FLOWER", "SUNNY", "BURST", "COOKIE4", "PENTAGON", "HEXAGON", "DIAMOND")

private fun shapeRadius(shape: String, a: Float): Float {
    val pi = Math.PI.toFloat()
    fun lobes(n: Int, d: Float) = 1f - d + d * cos(a * n)
    fun superellipse(k: Float) = Math.pow((Math.pow(kotlin.math.abs(cos(a)).toDouble(), k.toDouble()) + Math.pow(kotlin.math.abs(sin(a)).toDouble(), k.toDouble())), -1.0 / k).toFloat()
    fun polygon(n: Int): Float {
        val step = 2f * pi / n
        return 0.8f * cos(pi / n) / cos((a + pi / 2f).mod(step) - step / 2f) + 0.18f
    }
    return when (shape) {
        "CIRCLE" -> 1f
        "SQUIRCLE" -> superellipse(4f)
        "ROUNDED" -> superellipse(8f)
        "ARCH" -> if (sin(a) < 0f) 1f else superellipse(8f)
        "DIAMOND" -> superellipse(1.3f)
        "CLOVER" -> lobes(4, 0.14f)
        "COOKIE4" -> lobes(4, 0.07f)
        "FLOWER" -> lobes(8, 0.11f)
        "SUNNY" -> lobes(8, 0.05f)
        "BURST" -> lobes(14, 0.09f)
        "PENTAGON" -> polygon(5)
        "HEXAGON" -> polygon(6)
        else -> lobes(9, 0.067f)
    }
}

/** Outline morphed between two shapes; t runs 0..1. */
fun studioPath(from: String, to: String, t: Float, w: Float, h: Float): Path = Path().apply {
    for (i in 0..240) {
        val a = i / 240f * 2f * Math.PI.toFloat()
        val start = shapeRadius(from, a)
        val r = start + (shapeRadius(to, a) - start) * t
        val x = w / 2f * (1f + r * cos(a))
        val y = h / 2f * (1f + r * sin(a))
        if (i == 0) moveTo(x, y) else lineTo(x, y)
    }
    close()
}

fun studioArtPath(shape: String, px: Int): Path = studioPath(shape, shape, 1f, px.toFloat(), px.toFloat())
