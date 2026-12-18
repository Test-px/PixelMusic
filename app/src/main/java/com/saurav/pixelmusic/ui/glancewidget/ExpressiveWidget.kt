package com.saurav.pixelmusic.ui.glancewidget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Shader
import androidx.annotation.DrawableRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.action.actionParametersOf
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.provideContent
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.saurav.pixelmusic.MainActivity
import com.saurav.pixelmusic.R
import com.saurav.pixelmusic.data.model.PlayerInfo
import com.saurav.pixelmusic.data.model.WidgetStudioConfig

private data class Scheme(
    val background: ColorProvider,
    val onBackground: ColorProvider,
    val accent: ColorProvider,
    val onAccent: ColorProvider,
    val container: ColorProvider,
    val onContainer: ColorProvider
)

private class Ui(
    val info: PlayerInfo,
    val context: Context,
    val config: WidgetStudioConfig,
    val colors: Scheme
) {
    val title: String = info.songTitle.ifEmpty { "PixelMusic" }
    val lyric: String = if (config.showLyrics) info.lyricLine else ""
    val subtitle: String = lyric.ifEmpty {
        info.artistName.ifEmpty { context.getString(R.string.widget_tap_to_open) }
    }
}

/** Material 3 Expressive widget that picks a layout for whatever size the launcher gives it. */
class ExpressiveWidget : GlanceAppWidget() {

    override val sizeMode = SizeMode.Exact
    override val stateDefinition = PlayerInfoStateDefinition

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val widgetId = androidx.glance.appwidget.GlanceAppWidgetManager(context).getAppWidgetId(id)
        provideContent {
            val info = currentState<PlayerInfo>()
            GlanceTheme {
                val config = WidgetStudioStore.load(context, widgetId)
                Content(Ui(info, context, config, scheme(info, config)))
            }
        }
    }

    @Composable
    private fun scheme(info: PlayerInfo, config: WidgetStudioConfig): Scheme {
        val fixed = StudioPalette.of(config.palette)
        val base = if (fixed != null) {
            Scheme(
                ColorProvider(Color(fixed.background)), ColorProvider(Color(fixed.onBackground)),
                ColorProvider(Color(fixed.accent)), ColorProvider(Color(fixed.onAccent)),
                ColorProvider(Color(fixed.container)), ColorProvider(Color(fixed.onContainer))
            )
        } else {
            val c = info.getWidgetColors()
            Scheme(
                c.playPauseBackground, c.playPauseIcon,
                c.surface, c.onSurface,
                c.prevNextBackground, c.prevNextIcon
            )
        }
        return if (config.transparent) base.copy(onBackground = ColorProvider(Color.White)) else base
    }

    @Composable
    private fun Content(ui: Ui) {
        val size = LocalSize.current
        val rounded = ui.config.base == "ROUNDED" || ui.config.transparent
        val insetX = if (rounded) 0.dp else size.width * 0.07f
        val insetY = if (rounded) 0.dp else size.height * 0.07f
        val w = size.width - insetX * 2
        val h = size.height - insetY * 2
        Box(
            modifier = GlanceModifier
                .fillMaxSize()
                .clickable(actionStartActivity<MainActivity>()),
            contentAlignment = Alignment.Center
        ) {
            if (!ui.config.transparent) {
                if (rounded) Shape(R.drawable.widget_expr_bg, ui.colors.background)
                else {
                    val scale = minOf(ui.context.resources.displayMetrics.density, 400f / maxOf(size.width.value, size.height.value))
                    val bw = (size.width.value * scale).toInt().coerceAtLeast(1)
                    val bh = (size.height.value * scale).toInt().coerceAtLeast(1)
                    val bitmap = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
                    Canvas(bitmap).drawPath(studioPath(ui.config.base, ui.config.base, 1f, bw.toFloat(), bh.toFloat()), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE })
                    Image(ImageProvider(bitmap), null, GlanceModifier.fillMaxSize(), ContentScale.FillBounds, colorFilter = ColorFilter.tint(ui.colors.background))
                }
            }
            Box(GlanceModifier.fillMaxSize().padding(horizontal = insetX, vertical = insetY), contentAlignment = Alignment.Center) {
            when {
                h < 100.dp && w >= 180.dp -> Bar(ui, w, h)
                w < 150.dp && h < 190.dp -> Tiny(ui, w, h)
                w < 220.dp && h < 150.dp -> Tiny(ui, w, h)
                w < 220.dp -> Tower(ui, w, h)
                h < 180.dp -> Compact(ui, w, h)
                ui.config.layout == "LYRICS" -> LyricsFocus(ui, h)
                ui.config.layout == "BIG_TYPE" -> BigType(ui, h)
                ui.config.layout == "GIANT_PLAY" -> GiantPlay(ui)
                ui.config.layout == "SPOTLIGHT" -> Spotlight(ui, w, h)
                ui.config.layout in studioArtStyles -> ArtStyle(ui, w, h)
                w >= 340.dp && w > h * 1.35f -> Wide(ui, w, h)
                h >= 270.dp -> Hero(ui, w, h)
                else -> Compact(ui, w, h)
            }
            }
        }
    }

    @Composable
    private fun WidgetArt(ui: Ui, size: Dp) {
        if (ui.config.layout in studioArtStyles) {
            val px = (size.value * ui.context.resources.displayMetrics.density).toInt().coerceIn(64, 400)
            val accentArgb = ui.colors.accent.getColor(ui.context).toArgb()
            val progress = if (ui.info.totalDurationMs > 0L) {
                (ui.info.currentPositionMs.toFloat() / ui.info.totalDurationMs.toFloat()).coerceIn(0f, 1f)
            } else {
                0f
            }
            val progressBucket = (progress * 50f).toInt()
            val rawArt = loadSquareWidgetArtwork(ui.context, ui.info, px)
            val bitmap = if (rawArt != null) {
                val artKey = when {
                    ui.info.albumArtBitmapData != null -> AlbumArtBitmapCache.getKey(ui.info.albumArtBitmapData)
                    ui.info.albumArtUri != null -> ui.info.albumArtUri
                    else -> "local_fallback"
                }
                val cacheKey = "style:${ui.config.layout}:$artKey:$accentArgb:$px:$progressBucket"
                AlbumArtBitmapCache.getBitmap(cacheKey) ?: studioStyleArt(
                    style = ui.config.layout,
                    art = rawArt,
                    accent = accentArgb,
                    px = px,
                    progress = progress
                ).also { AlbumArtBitmapCache.putBitmap(cacheKey, it) }
            } else {
                // Never cache the missing-art fallback so real artwork appears as soon as it's ready
                studioStyleArt(
                    style = ui.config.layout,
                    art = null,
                    accent = accentArgb,
                    px = px,
                    progress = progress
                )
            }
            Image(
                provider = ImageProvider(bitmap),
                contentDescription = ui.context.getString(R.string.widget_album_art),
                modifier = GlanceModifier.size(size)
            )
        } else {
            Art(ui, size)
        }
    }

    @Composable
    private fun Tiny(ui: Ui, w: Dp, h: Dp) {
        if (ui.config.layout == "GIANT_PLAY") {
            Box(modifier = GlanceModifier.fillMaxSize().padding(10.dp), contentAlignment = Alignment.Center) {
                PlayButton(ui, GlanceModifier.fillMaxSize(), 40.dp)
            }
            return
        }
        val art = (minOf(w, h) - 12.dp).coerceAtLeast(48.dp)
        Box(modifier = GlanceModifier.size(art), contentAlignment = Alignment.BottomEnd) {
            WidgetArt(ui, art)
            PlayButton(ui, GlanceModifier.size(if (art >= 100.dp) 48.dp else 36.dp), 24.dp)
        }
    }

    @Composable
    private fun Bar(ui: Ui, w: Dp, h: Dp) {
        val art = minOf(h - 12.dp, 72.dp).coerceAtLeast(36.dp)
        val button = minOf(h - 12.dp, 56.dp).coerceAtLeast(36.dp)
        Row(
            modifier = GlanceModifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            WidgetArt(ui, art)
            Spacer(GlanceModifier.width(8.dp))
            Column(modifier = GlanceModifier.defaultWeight()) {
                when (ui.config.layout) {
                    "LYRICS" -> {
                        Label(ui.lyric.ifEmpty { ui.title }, 14, ui.colors.onBackground, FontWeight.Bold)
                        if (h >= 56.dp) Label(ui.title, 11, ui.colors.onBackground, FontWeight.Medium)
                    }
                    "BIG_TYPE" -> {
                        Label(ui.title, 17, ui.colors.onBackground, FontWeight.Bold)
                    }
                    else -> {
                        Label(ui.title, 14, ui.colors.onBackground, FontWeight.Bold)
                        if (h >= 56.dp) Label(ui.subtitle, 12, ui.colors.onBackground, FontWeight.Medium)
                    }
                }
            }
            val playMod = if (ui.config.layout == "GIANT_PLAY") GlanceModifier.width(82.dp).height(button) else GlanceModifier.size(button)
            PlayButton(ui, playMod, 24.dp)
            if (w >= 270.dp && ui.config.layout != "GIANT_PLAY") {
                Spacer(GlanceModifier.width(4.dp))
                NextButton(ui, GlanceModifier.width(44.dp).height(button))
            }
        }
    }

    @Composable
    private fun Tower(ui: Ui, w: Dp, h: Dp) {
        when (ui.config.layout) {
            "GIANT_PLAY" -> {
                Column(modifier = GlanceModifier.fillMaxSize().padding(12.dp)) {
                    Label(ui.title, 16, ui.colors.onBackground, FontWeight.Bold)
                    Label(ui.subtitle, 12, ui.colors.onBackground, FontWeight.Medium)
                    Spacer(GlanceModifier.height(8.dp))
                    PlayButton(ui, GlanceModifier.fillMaxWidth().defaultWeight(), 48.dp)
                }
            }
            "LYRICS" -> {
                Column(modifier = GlanceModifier.fillMaxSize().padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Art(ui, 36.dp)
                        Spacer(GlanceModifier.width(8.dp))
                        Label(ui.title, 13, ui.colors.onBackground, FontWeight.Bold)
                    }
                    Spacer(GlanceModifier.defaultWeight())
                    Label(ui.lyric.ifEmpty { ui.subtitle }, 18, ui.colors.onBackground, FontWeight.Bold, 3)
                    Spacer(GlanceModifier.defaultWeight())
                    PlayButton(ui, GlanceModifier.fillMaxWidth().height(48.dp), 26.dp)
                }
            }
            "BIG_TYPE" -> {
                Column(modifier = GlanceModifier.fillMaxSize().padding(12.dp)) {
                    Art(ui, 40.dp)
                    Spacer(GlanceModifier.defaultWeight())
                    Label(ui.title, 24, ui.colors.onBackground, FontWeight.Bold, 2)
                    Label(ui.subtitle, 12, ui.colors.onBackground, FontWeight.Medium)
                    Spacer(GlanceModifier.defaultWeight())
                    PlayButton(ui, GlanceModifier.fillMaxWidth().height(48.dp), 26.dp)
                }
            }
            else -> {
                val art = minOf(w - 24.dp, h - 132.dp).coerceAtLeast(48.dp)
                Column(
                    modifier = GlanceModifier.fillMaxSize().padding(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    WidgetArt(ui, art)
                    Spacer(GlanceModifier.defaultWeight())
                    Label(ui.title, 15, ui.colors.onBackground, FontWeight.Bold)
                    Label(ui.subtitle, 12, ui.colors.onBackground, FontWeight.Medium, if (h >= 260.dp) 3 else 1)
                    Spacer(GlanceModifier.defaultWeight())
                    PlayButton(ui, GlanceModifier.fillMaxWidth().height(52.dp), 28.dp)
                }
            }
        }
    }

    @Composable
    private fun Compact(ui: Ui, w: Dp, h: Dp) {
        when (ui.config.layout) {
            "GIANT_PLAY" -> {
                Row(
                    modifier = GlanceModifier.fillMaxSize().padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = GlanceModifier.defaultWeight()) {
                        Label(ui.title, 18, ui.colors.onBackground, FontWeight.Bold, 2)
                        Label(ui.subtitle, 12, ui.colors.onBackground, FontWeight.Medium)
                    }
                    Spacer(GlanceModifier.width(12.dp))
                    PlayButton(ui, GlanceModifier.width((w * 0.42f).coerceAtLeast(96.dp)).fillMaxHeight(), 44.dp)
                }
            }
            "LYRICS" -> {
                Column(modifier = GlanceModifier.fillMaxSize().padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Art(ui, 34.dp)
                        Spacer(GlanceModifier.width(8.dp))
                        Column(modifier = GlanceModifier.defaultWeight()) {
                            Label(ui.title, 13, ui.colors.onBackground, FontWeight.Bold)
                            Label(ui.info.artistName, 11, ui.colors.onBackground, FontWeight.Medium)
                        }
                        PlayButton(ui, GlanceModifier.size(40.dp), 22.dp)
                        Spacer(GlanceModifier.width(4.dp))
                        NextButton(ui, GlanceModifier.size(40.dp))
                    }
                    Spacer(GlanceModifier.defaultWeight())
                    Label(ui.lyric.ifEmpty { "♪ ${ui.title}" }, 18, ui.colors.onBackground, FontWeight.Bold, 2)
                }
            }
            "BIG_TYPE" -> {
                Row(
                    modifier = GlanceModifier.fillMaxSize().padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = GlanceModifier.defaultWeight()) {
                        Label(ui.title, 26, ui.colors.onBackground, FontWeight.Bold, 2)
                        Label(ui.subtitle, 13, ui.colors.onBackground, FontWeight.Medium)
                    }
                    Spacer(GlanceModifier.width(10.dp))
                    PlayButton(ui, GlanceModifier.size(56.dp), 28.dp)
                    Spacer(GlanceModifier.width(6.dp))
                    NextButton(ui, GlanceModifier.width(44.dp).height(56.dp))
                }
            }
            else -> {
                val art = minOf(h - 24.dp, w * 0.4f).coerceAtLeast(48.dp)
                Row(
                    modifier = GlanceModifier.fillMaxSize().padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    WidgetArt(ui, art)
                    Spacer(GlanceModifier.width(12.dp))
                    Column(modifier = GlanceModifier.defaultWeight().fillMaxHeight()) {
                        Label(ui.title, 17, ui.colors.onBackground, FontWeight.Bold)
                        Label(ui.subtitle, 13, ui.colors.onBackground, FontWeight.Medium, if (h >= 160.dp) 2 else 1)
                        Spacer(GlanceModifier.defaultWeight())
                        Row(modifier = GlanceModifier.fillMaxWidth().height(if (h >= 160.dp) 60.dp else 46.dp)) {
                            PlayButton(ui, GlanceModifier.defaultWeight().fillMaxHeight(), 30.dp)
                            Spacer(GlanceModifier.width(6.dp))
                            NextButton(ui, GlanceModifier.width(52.dp).fillMaxHeight())
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun Wide(ui: Ui, w: Dp, h: Dp) {
        val art = minOf(h - 32.dp, w * 0.42f)
        Row(
            modifier = GlanceModifier.fillMaxSize().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Art(ui, art)
            Spacer(GlanceModifier.width(16.dp))
            Column(modifier = GlanceModifier.defaultWeight().fillMaxHeight()) {
                Label(ui.title, 22, ui.colors.onBackground, FontWeight.Bold)
                Label(ui.info.artistName, 14, ui.colors.onBackground, FontWeight.Medium)
                Spacer(GlanceModifier.defaultWeight())
                if (ui.lyric.isNotEmpty()) {
                    Label(ui.lyric, 18, ui.colors.onBackground, FontWeight.Bold, 2)
                    Spacer(GlanceModifier.defaultWeight())
                }
                Controls(ui, 56.dp)
            }
        }
    }

    @Composable
    private fun Hero(ui: Ui, w: Dp, h: Dp) {
        val art = minOf(h - 198.dp, w - 124.dp)
        Column(modifier = GlanceModifier.fillMaxSize().padding(20.dp)) {
            Row(modifier = GlanceModifier.fillMaxWidth()) {
                Art(ui, art)
                Spacer(GlanceModifier.defaultWeight())
                FavoriteButton(ui, GlanceModifier.size(64.dp))
            }
            Spacer(GlanceModifier.defaultWeight())
            Label(ui.title, 28, ui.colors.onBackground, FontWeight.Bold)
            Label(ui.subtitle, 16, ui.colors.onBackground, FontWeight.Medium)
            Spacer(GlanceModifier.defaultWeight())
            Controls(ui, 76.dp)
        }
    }

    @Composable
    private fun LyricsFocus(ui: Ui, h: Dp) {
        Column(modifier = GlanceModifier.fillMaxSize().padding(18.dp)) {
            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Art(ui, 48.dp)
                Spacer(GlanceModifier.width(10.dp))
                Column(modifier = GlanceModifier.defaultWeight()) {
                    Label(ui.title, 15, ui.colors.onBackground, FontWeight.Bold)
                    Label(ui.info.artistName, 12, ui.colors.onBackground, FontWeight.Medium)
                }
            }
            Spacer(GlanceModifier.defaultWeight())
            Label(
                ui.lyric.ifEmpty { "♪" },
                if (h >= 270.dp) 26 else 20,
                ui.colors.onBackground,
                FontWeight.Bold,
                if (h >= 270.dp) 3 else 2
            )
            if (h >= 250.dp && ui.config.showLyrics) {
                Label(ui.info.nextLyricLine, 15, ui.colors.onBackground, FontWeight.Normal, 2)
            }
            Spacer(GlanceModifier.defaultWeight())
            Controls(ui, if (h >= 270.dp) 64.dp else 48.dp)
        }
    }

    @Composable
    private fun BigType(ui: Ui, h: Dp) {
        Column(modifier = GlanceModifier.fillMaxSize().padding(20.dp)) {
            if (h >= 250.dp) {
                Art(ui, 56.dp)
            }
            Spacer(GlanceModifier.defaultWeight())
            Label(ui.title, if (h >= 270.dp) 44 else 30, ui.colors.onBackground, FontWeight.Bold, 2)
            Label(ui.subtitle, 15, ui.colors.onBackground, FontWeight.Medium)
            Spacer(GlanceModifier.defaultWeight())
            Controls(ui, if (h >= 270.dp) 60.dp else 48.dp)
        }
    }

    @Composable
    private fun ArtStyle(ui: Ui, w: Dp, h: Dp) {
        val size = minOf(w - 32.dp, h - 150.dp).coerceAtLeast(48.dp)
        Column(modifier = GlanceModifier.fillMaxSize().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            WidgetArt(ui, size)
            Spacer(GlanceModifier.defaultWeight())
            Label(ui.title, 17, ui.colors.onBackground, FontWeight.Bold)
            Label(ui.subtitle, 12, ui.colors.onBackground, FontWeight.Medium)
            Spacer(GlanceModifier.defaultWeight())
            Controls(ui, 52.dp)
        }
    }

    @Composable
    private fun GiantPlay(ui: Ui) {
        Column(modifier = GlanceModifier.fillMaxSize().padding(16.dp)) {
            Label(ui.title, 20, ui.colors.onBackground, FontWeight.Bold)
            Label(ui.subtitle, 13, ui.colors.onBackground, FontWeight.Medium)
            Spacer(GlanceModifier.height(10.dp))
            PlayButton(ui, GlanceModifier.fillMaxWidth().defaultWeight(), 72.dp)
        }
    }

    @Composable
    private fun Spotlight(ui: Ui, w: Dp, h: Dp) {
        Column(modifier = GlanceModifier.fillMaxSize().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Art(ui, minOf(w - 48.dp, h - 150.dp).coerceAtLeast(48.dp))
            Spacer(GlanceModifier.defaultWeight())
            Label(ui.title, 18, ui.colors.onBackground, FontWeight.Bold)
            Spacer(GlanceModifier.defaultWeight())
            Controls(ui, 56.dp)
        }
    }

    @Composable
    private fun Label(text: String, size: Int, color: ColorProvider, weight: FontWeight, lines: Int = 1) {
        Text(
            text = text,
            style = TextStyle(fontSize = size.sp, fontWeight = weight, color = color),
            maxLines = lines
        )
    }

    @Composable
    private fun Controls(ui: Ui, height: Dp) {
        Row(modifier = GlanceModifier.fillMaxWidth().height(height)) {
            ShapedButton(
                modifier = GlanceModifier.width(60.dp).fillMaxHeight(),
                shape = R.drawable.widget_expr_prev,
                background = ui.colors.container,
                tint = ui.colors.onContainer,
                icon = R.drawable.rounded_skip_previous_filled_24,
                description = ui.context.getString(R.string.previous_track),
                action = PlayerActions.PREVIOUS,
                iconSize = 28.dp
            )
            Spacer(GlanceModifier.width(6.dp))
            PlayButton(ui, GlanceModifier.defaultWeight().fillMaxHeight(), 36.dp)
            Spacer(GlanceModifier.width(6.dp))
            NextButton(ui, GlanceModifier.width(60.dp).fillMaxHeight())
        }
    }

    @Composable
    private fun NextButton(ui: Ui, modifier: GlanceModifier) {
        ShapedButton(
            modifier = modifier,
            shape = R.drawable.widget_expr_next,
            background = ui.colors.container,
            tint = ui.colors.onContainer,
            icon = R.drawable.rounded_skip_next_filled_24,
            description = ui.context.getString(R.string.next_track),
            action = PlayerActions.NEXT,
            iconSize = 26.dp
        )
    }

    @Composable
    private fun FavoriteButton(ui: Ui, modifier: GlanceModifier) {
        ShapedButton(
            modifier = modifier,
            shape = R.drawable.widget_expr_heart,
            background = ui.colors.container,
            tint = ui.colors.onContainer,
            icon = if (ui.info.isFavorite) R.drawable.round_favorite_24 else R.drawable.rounded_favorite_24,
            description = ui.context.getString(R.string.cd_favorite),
            action = PlayerActions.FAVORITE,
            iconSize = 30.dp
        )
    }

    @Composable
    private fun PlayButton(ui: Ui, modifier: GlanceModifier, iconSize: Dp) {
        val playing = ui.info.isPlaying
        ShapedButton(
            modifier = modifier,
            shape = if (playing) R.drawable.widget_expr_play_playing else R.drawable.widget_expr_play_paused,
            background = ui.colors.accent,
            tint = ui.colors.onAccent,
            icon = if (playing) R.drawable.rounded_pause_filled_24 else R.drawable.rounded_play_arrow_filled_24,
            description = ui.context.getString(if (playing) R.string.cd_pause else R.string.cd_play),
            action = PlayerActions.PLAY_PAUSE,
            iconSize = iconSize
        )
    }

    @Composable
    private fun Shape(@DrawableRes shape: Int, color: ColorProvider) {
        Image(
            provider = ImageProvider(shape),
            contentDescription = null,
            modifier = GlanceModifier.fillMaxSize(),
            contentScale = ContentScale.FillBounds,
            colorFilter = ColorFilter.tint(color)
        )
    }

    @Composable
    private fun ShapedButton(
        modifier: GlanceModifier,
        @DrawableRes shape: Int,
        background: ColorProvider,
        tint: ColorProvider,
        @DrawableRes icon: Int,
        description: String,
        action: String,
        iconSize: Dp
    ) {
        Box(
            modifier = modifier.clickable(
                actionRunCallback<PlayerControlActionCallback>(
                    actionParametersOf(PlayerActions.key to action)
                )
            ),
            contentAlignment = Alignment.Center
        ) {
            Shape(shape, background)
            Image(
                provider = ImageProvider(icon),
                contentDescription = description,
                modifier = GlanceModifier.size(iconSize),
                colorFilter = ColorFilter.tint(tint)
            )
        }
    }

    @Composable
    private fun Art(ui: Ui, size: Dp) {
        val px = (size.value * ui.context.resources.displayMetrics.density).toInt().coerceIn(64, 480)
        val art = shapedArtwork(ui.context, ui.info, ui.config.shape, px)
        Box(modifier = GlanceModifier.size(size), contentAlignment = Alignment.Center) {
            if (art != null) {
                Image(
                    provider = ImageProvider(art),
                    contentDescription = ui.context.getString(R.string.widget_album_art),
                    modifier = GlanceModifier.fillMaxSize()
                )
            } else {
                Image(
                    provider = ImageProvider(shapeMask(ui.config.shape, px)),
                    contentDescription = ui.context.getString(R.string.widget_album_art_placeholder),
                    modifier = GlanceModifier.fillMaxSize(),
                    colorFilter = ColorFilter.tint(ui.colors.container)
                )
                Image(
                    provider = ImageProvider(R.drawable.ic_music_placeholder),
                    contentDescription = null,
                    modifier = GlanceModifier.size(size * 0.5f),
                    colorFilter = ColorFilter.tint(ui.colors.onContainer)
                )
            }
        }
    }
}

private fun shapeMask(shape: String, px: Int): Bitmap {
    val output = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE }
    Canvas(output).drawPath(studioArtPath(shape, px), paint)
    return output
}

private fun decodeLatestPersistedWidgetArt(context: Context, px: Int): Bitmap? {
    val latestFile = context.filesDir.listFiles { f ->
        f.name.startsWith("widget_art_") && f.name.endsWith(".jpg") && f.length() > 0L
    }?.maxByOrNull { it.lastModified() } ?: return null
    return runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(latestFile.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= px) sample *= 2
        BitmapFactory.decodeFile(
            latestFile.absolutePath,
            BitmapFactory.Options().apply { inSampleSize = sample }
        )
    }.getOrNull()
}

private fun loadSquareWidgetArtwork(context: Context, info: PlayerInfo, px: Int): Bitmap? {
    val data = info.albumArtBitmapData
    val source = runCatching {
        if (data != null && data.isNotEmpty()) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
            var sample = 1
            while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= px) sample *= 2
            BitmapFactory.decodeByteArray(data, 0, data.size, BitmapFactory.Options().apply { inSampleSize = sample })
        } else {
            info.albumArtUri?.let { decodeWidgetAlbumArtBitmap(context, it, px, px) }
                ?: if (info.songTitle.isNotEmpty()) decodeLatestPersistedWidgetArt(context, px) else null
        }
    }.getOrNull() ?: return null
    return centerCropAndRoundBitmap(source, px, px, 0f)
}

private fun shapedArtwork(context: Context, info: PlayerInfo, shape: String, px: Int): Bitmap? {
    val data = info.albumArtBitmapData
    val key = when {
        data != null -> "$shape:${AlbumArtBitmapCache.getKey(data)}_$px"
        info.albumArtUri != null -> "$shape:${info.albumArtUri}_$px"
        else -> null
    }
    if (key != null) {
        AlbumArtBitmapCache.getBitmap(key)?.let { return it }
    }

    val square = loadSquareWidgetArtwork(context, info, px) ?: return null
    val output = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = BitmapShader(square, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
    }
    Canvas(output).drawPath(studioArtPath(shape, px), paint)
    if (key != null) {
        AlbumArtBitmapCache.putBitmap(key, output)
    }
    return output
}
