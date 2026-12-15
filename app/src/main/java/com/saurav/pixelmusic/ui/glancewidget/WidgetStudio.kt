package com.saurav.pixelmusic.ui.glancewidget

import android.content.Context
import android.graphics.Path
import android.graphics.RectF
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.updateAppWidgetState
import com.saurav.pixelmusic.data.model.WidgetStudioConfig
import kotlin.math.cos
import kotlin.math.sin

object WidgetStudioStore {
    private const val PREFS = "widget_studio"

    fun load(context: Context): WidgetStudioConfig {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val default = WidgetStudioConfig()
        return WidgetStudioConfig(
            layout = prefs.getString("layout", null) ?: default.layout,
            shape = prefs.getString("shape", null) ?: default.shape,
            palette = prefs.getString("palette", null) ?: default.palette,
            showLyrics = prefs.getBoolean("lyrics", default.showLyrics),
            transparent = prefs.getBoolean("transparent", default.transparent)
        )
    }

    fun save(context: Context, config: WidgetStudioConfig) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("layout", config.layout)
            .putString("shape", config.shape)
            .putString("palette", config.palette)
            .putBoolean("lyrics", config.showLyrics)
            .putBoolean("transparent", config.transparent)
            .apply()
    }

    /** Pushes the saved choices to every placed widget. */
    suspend fun apply(context: Context) {
        val config = load(context)
        GlanceAppWidgetManager(context).getGlanceIds(ExpressiveWidget::class.java).forEach { id ->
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

fun studioArtPath(shape: String, px: Int): Path {
    val size = px.toFloat()
    val center = size / 2f
    return Path().apply {
        when (shape) {
            "CIRCLE" -> addCircle(center, center, center, Path.Direction.CW)
            "SQUIRCLE" -> addRoundRect(RectF(0f, 0f, size, size), size * 0.28f, size * 0.28f, Path.Direction.CW)
            "ARCH" -> addRoundRect(
                RectF(0f, 0f, size, size),
                floatArrayOf(center, center, center, center, size * 0.12f, size * 0.12f, size * 0.12f, size * 0.12f),
                Path.Direction.CW
            )
            else -> {
                val lobes = if (shape == "CLOVER") 4 else 9
                val depth = if (shape == "CLOVER") 0.14f else 0.067f
                for (i in 0..180) {
                    val angle = i / 180f * 2f * Math.PI.toFloat()
                    val radius = center * (1f - depth) + center * depth * cos(angle * lobes)
                    val x = center + radius * cos(angle)
                    val y = center + radius * sin(angle)
                    if (i == 0) moveTo(x, y) else lineTo(x, y)
                }
                close()
            }
        }
    }
}
