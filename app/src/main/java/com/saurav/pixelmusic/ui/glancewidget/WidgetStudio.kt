package com.saurav.pixelmusic.ui.glancewidget

import android.content.Context
import android.graphics.Path
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.updateAppWidgetState
import com.saurav.pixelmusic.data.model.WidgetStudioConfig
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.math.cos
import kotlin.math.sin

@Serializable
data class WidgetPreset(
    val id: String,
    val name: String,
    val config: WidgetStudioConfig
)

object WidgetStudioStore {
    private const val PREFS = "widget_studio"
    private const val KEY_PRESETS = "saved_presets_v1"
    private const val KEY_PRESETS_SEEDED = "saved_presets_seeded_v1"

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun widgetIds(context: Context): List<Int> = android.appwidget.AppWidgetManager.getInstance(context)
        .getAppWidgetIds(android.content.ComponentName(context, ExpressiveWidgetReceiver::class.java)).toList()

    fun anyLyrics(context: Context): Boolean {
        val ids = widgetIds(context)
        return if (ids.isEmpty()) load(context).showLyrics else ids.any { load(context, it).showLyrics }
    }

    /** Custom display name for a placed home widget (falls back to "Widget N"). */
    fun getWidgetName(context: Context, id: Int, fallbackIndex: Int = 0): String {
        val saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString("name_$id", null)
            ?.trim()
        return if (!saved.isNullOrEmpty()) saved else "Widget ${fallbackIndex + 1}"
    }

    fun setWidgetName(context: Context, id: Int, name: String) {
        val cleaned = name.trim()
        val editor = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        if (cleaned.isEmpty()) editor.remove("name_$id") else editor.putString("name_$id", cleaned)
        editor.apply()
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

    /** Saves config to both the new-widget draft and every currently placed ExpressiveWidget. */
    fun saveAll(context: Context, config: WidgetStudioConfig) {
        val editor = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        val suffixes = listOf("") + widgetIds(context).map { "_$it" }
        suffixes.forEach { s ->
            editor
                .putString("layout$s", config.layout)
                .putString("shape$s", config.shape)
                .putString("palette$s", config.palette)
                .putString("base$s", config.base)
                .putBoolean("lyrics$s", config.showLyrics)
                .putBoolean("transparent$s", config.transparent)
        }
        editor.apply()
    }

    /** Cleans up stored per-widget overrides when a widget is removed from the home screen. */
    fun delete(context: Context, id: Int) {
        val s = "_$id"
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove("layout$s")
            .remove("shape$s")
            .remove("palette$s")
            .remove("base$s")
            .remove("lyrics$s")
            .remove("transparent$s")
            .remove("name$s")
            .apply()
    }

    /** Saved named presets inside Widget Studio. Seeds 3 starter presets on first use. */
    fun loadPresets(context: Context): List<WidgetPreset> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_PRESETS_SEEDED, false)) {
            val starters = listOf(
                WidgetPreset(
                    id = "starter_expressive",
                    name = "Expressive Cookie",
                    config = WidgetStudioConfig(layout = "HERO", shape = "COOKIE", palette = "ALBUM", showLyrics = true)
                ),
                WidgetPreset(
                    id = "starter_amoled_dial",
                    name = "AMOLED Dial",
                    config = WidgetStudioConfig(layout = "DIAL", shape = "CIRCLE", palette = "BLACK", showLyrics = false)
                ),
                WidgetPreset(
                    id = "starter_lyrics_stage",
                    name = "Lyrics Stage",
                    config = WidgetStudioConfig(layout = "LYRICS", shape = "SQUIRCLE", palette = "VIOLET", showLyrics = true)
                )
            )
            savePresetsList(context, starters)
            prefs.edit().putBoolean(KEY_PRESETS_SEEDED, true).apply()
            return starters
        }
        val raw = prefs.getString(KEY_PRESETS, null) ?: return emptyList()
        return runCatching { json.decodeFromString<List<WidgetPreset>>(raw) }.getOrDefault(emptyList())
    }

    private fun savePresetsList(context: Context, presets: List<WidgetPreset>) {
        val raw = json.encodeToString(presets)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_PRESETS, raw)
            .apply()
    }

    fun savePreset(context: Context, name: String, config: WidgetStudioConfig): WidgetPreset {
        val cleaned = name.trim().ifEmpty { "My Preset" }
        val current = loadPresets(context).toMutableList()
        val preset = WidgetPreset(
            id = "preset_${System.currentTimeMillis()}",
            name = cleaned,
            config = config
        )
        current.add(0, preset)
        savePresetsList(context, current)
        return preset
    }

    fun renamePreset(context: Context, presetId: String, newName: String) {
        val cleaned = newName.trim()
        if (cleaned.isEmpty()) return
        val updated = loadPresets(context).map { if (it.id == presetId) it.copy(name = cleaned) else it }
        savePresetsList(context, updated)
    }

    fun deletePreset(context: Context, presetId: String) {
        val updated = loadPresets(context).filterNot { it.id == presetId }
        savePresetsList(context, updated)
    }

    /** Pushes the saved choices to every placed widget. */
    suspend fun apply(context: Context) {
        val manager = GlanceAppWidgetManager(context)
        manager.getGlanceIds(ExpressiveWidget::class.java).forEach { id ->
            runCatching {
                val appWidgetId = manager.getAppWidgetId(id)
                val config = load(context, appWidgetId)
                updateAppWidgetState(context, PlayerInfoStateDefinition, id) { it.copy(studio = config) }
                ExpressiveWidget().update(context, id)
            }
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
            "OCEAN" -> StudioPalette(0xFF0E4A6F, 0xFFFFFFFF, 0xFFEAF6FF, 0xFF002033, 0xFFCDE5FF, 0xFF001D32)
            "AMBER" -> StudioPalette(0xFF6E4700, 0xFFFFFFFF, 0xFFFFF3DC, 0xFF281800, 0xFFFFDDB0, 0xFF281800)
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
