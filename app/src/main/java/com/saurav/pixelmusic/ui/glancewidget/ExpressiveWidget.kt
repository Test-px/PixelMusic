package com.saurav.pixelmusic.ui.glancewidget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import androidx.annotation.DrawableRes
import androidx.compose.runtime.Composable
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
import kotlin.math.cos
import kotlin.math.sin

/** Material 3 Expressive widget: hero layout when tall, compact layout when short. */
class ExpressiveWidget : GlanceAppWidget() {

    override val sizeMode = SizeMode.Exact
    override val stateDefinition = PlayerInfoStateDefinition

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        provideContent {
            val playerInfo = currentState<PlayerInfo>()
            GlanceTheme {
                Content(playerInfo, context)
            }
        }
    }

    @Composable
    private fun Content(info: PlayerInfo, context: Context) {
        val size = LocalSize.current
        val hero = size.height >= 290.dp
        val colors = info.getWidgetColors()
        val background = if (hero) colors.playPauseBackground else colors.prevNextBackground
        val content = if (hero) colors.playPauseIcon else colors.prevNextIcon
        val title = info.songTitle.ifEmpty { "PixelMusic" }
        val artist = info.artistName.ifEmpty { context.getString(R.string.widget_tap_to_open) }

        Box(
            modifier = GlanceModifier
                .fillMaxSize()
                .clickable(actionStartActivity<MainActivity>())
        ) {
            Shape(R.drawable.widget_expr_bg, background)

            if (hero) {
                val artSize = minOf(size.height - 198.dp, size.width - 124.dp)
                Column(modifier = GlanceModifier.fillMaxSize().padding(20.dp)) {
                    Row(modifier = GlanceModifier.fillMaxWidth()) {
                        CookieArt(info, context, artSize)
                        Spacer(GlanceModifier.defaultWeight())
                        ShapedButton(
                            modifier = GlanceModifier.size(72.dp),
                            shape = R.drawable.widget_expr_heart,
                            background = colors.prevNextBackground,
                            tint = colors.prevNextIcon,
                            icon = if (info.isFavorite) R.drawable.round_favorite_24 else R.drawable.rounded_favorite_24,
                            description = context.getString(R.string.cd_favorite),
                            action = PlayerActions.FAVORITE,
                            iconSize = 32.dp
                        )
                    }
                    Spacer(GlanceModifier.defaultWeight())
                    Text(
                        text = title,
                        style = TextStyle(fontSize = 30.sp, fontWeight = FontWeight.Bold, color = content),
                        maxLines = 1
                    )
                    Text(
                        text = artist,
                        style = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Medium, color = content),
                        maxLines = 1
                    )
                    Spacer(GlanceModifier.defaultWeight())
                    Row(modifier = GlanceModifier.fillMaxWidth().height(80.dp)) {
                        ShapedButton(
                            modifier = GlanceModifier.width(68.dp).fillMaxHeight(),
                            shape = R.drawable.widget_expr_prev,
                            background = colors.prevNextBackground,
                            tint = colors.prevNextIcon,
                            icon = R.drawable.rounded_skip_previous_filled_24,
                            description = context.getString(R.string.previous_track),
                            action = PlayerActions.PREVIOUS,
                            iconSize = 30.dp
                        )
                        Spacer(GlanceModifier.width(6.dp))
                        PlayButton(
                            GlanceModifier.defaultWeight().fillMaxHeight(),
                            info.isPlaying, colors.surface, colors.onSurface, context, 44.dp
                        )
                        Spacer(GlanceModifier.width(6.dp))
                        ShapedButton(
                            modifier = GlanceModifier.width(68.dp).fillMaxHeight(),
                            shape = R.drawable.widget_expr_next,
                            background = colors.prevNextBackground,
                            tint = colors.prevNextIcon,
                            icon = R.drawable.rounded_skip_next_filled_24,
                            description = context.getString(R.string.next_track),
                            action = PlayerActions.NEXT,
                            iconSize = 30.dp
                        )
                    }
                }
            } else {
                val artSize = minOf(size.height - 24.dp, size.width * 0.42f)
                val buttonHeight = if (size.height >= 170.dp) 68.dp else 48.dp
                Row(
                    modifier = GlanceModifier.fillMaxSize().padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CookieArt(info, context, artSize)
                    Spacer(GlanceModifier.width(12.dp))
                    Column(modifier = GlanceModifier.defaultWeight().fillMaxHeight()) {
                        Text(
                            text = title,
                            style = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.Bold, color = content),
                            maxLines = if (size.height >= 170.dp) 2 else 1
                        )
                        Text(
                            text = artist,
                            style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium, color = content),
                            maxLines = 1
                        )
                        Spacer(GlanceModifier.defaultWeight())
                        Row(modifier = GlanceModifier.fillMaxWidth().height(buttonHeight)) {
                            PlayButton(
                                GlanceModifier.defaultWeight().fillMaxHeight(),
                                info.isPlaying, colors.playPauseBackground, colors.playPauseIcon, context, 32.dp
                            )
                            Spacer(GlanceModifier.width(6.dp))
                            ShapedButton(
                                modifier = GlanceModifier.width(56.dp).fillMaxHeight(),
                                shape = R.drawable.widget_expr_next,
                                background = colors.surface,
                                tint = colors.onSurface,
                                icon = R.drawable.rounded_skip_next_filled_24,
                                description = context.getString(R.string.next_track),
                                action = PlayerActions.NEXT,
                                iconSize = 26.dp
                            )
                        }
                    }
                }
            }
        }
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
    private fun PlayButton(
        modifier: GlanceModifier,
        isPlaying: Boolean,
        background: ColorProvider,
        tint: ColorProvider,
        context: Context,
        iconSize: Dp
    ) {
        ShapedButton(
            modifier = modifier,
            shape = if (isPlaying) R.drawable.widget_expr_play_playing else R.drawable.widget_expr_play_paused,
            background = background,
            tint = tint,
            icon = if (isPlaying) R.drawable.rounded_pause_filled_24 else R.drawable.rounded_play_arrow_filled_24,
            description = context.getString(if (isPlaying) R.string.cd_pause else R.string.cd_play),
            action = PlayerActions.PLAY_PAUSE,
            iconSize = iconSize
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
    private fun CookieArt(info: PlayerInfo, context: Context, size: Dp) {
        val px = (size.value * context.resources.displayMetrics.density).toInt().coerceIn(64, 480)
        val art = cookieArtwork(context, info, px)
        Box(modifier = GlanceModifier.size(size), contentAlignment = Alignment.Center) {
            if (art != null) {
                Image(
                    provider = ImageProvider(art),
                    contentDescription = context.getString(R.string.widget_album_art),
                    modifier = GlanceModifier.fillMaxSize()
                )
            } else {
                Image(
                    provider = ImageProvider(cookieMask(px)),
                    contentDescription = context.getString(R.string.widget_album_art_placeholder),
                    modifier = GlanceModifier.fillMaxSize(),
                    colorFilter = ColorFilter.tint(GlanceTheme.colors.surfaceVariant)
                )
                Image(
                    provider = ImageProvider(R.drawable.ic_music_placeholder),
                    contentDescription = null,
                    modifier = GlanceModifier.size(size * 0.5f),
                    colorFilter = ColorFilter.tint(GlanceTheme.colors.onSurfaceVariant)
                )
            }
        }
    }
}

private fun cookiePath(px: Int): Path {
    val center = px / 2f
    val base = center * 0.933f
    val depth = center * 0.067f
    return Path().apply {
        for (i in 0..180) {
            val angle = i / 180f * 2f * Math.PI.toFloat()
            val radius = base + depth * cos(angle * 9f)
            val x = center + radius * cos(angle)
            val y = center + radius * sin(angle)
            if (i == 0) moveTo(x, y) else lineTo(x, y)
        }
        close()
    }
}

private fun cookieMask(px: Int): Bitmap {
    val output = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE }
    Canvas(output).drawPath(cookiePath(px), paint)
    return output
}

private fun cookieArtwork(context: Context, info: PlayerInfo, px: Int): Bitmap? {
    val data = info.albumArtBitmapData
    val key = when {
        data != null -> "cookie:${AlbumArtBitmapCache.getKey(data)}_$px"
        info.albumArtUri != null -> "cookie:${info.albumArtUri}_$px"
        else -> return null
    }
    AlbumArtBitmapCache.getBitmap(key)?.let { return it }

    val source = runCatching {
        if (data != null) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
            var sample = 1
            while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= px) sample *= 2
            BitmapFactory.decodeByteArray(data, 0, data.size, BitmapFactory.Options().apply { inSampleSize = sample })
        } else {
            info.albumArtUri?.let { decodeWidgetAlbumArtBitmap(context, it, px, px) }
        }
    }.getOrNull() ?: return null

    val square = centerCropAndRoundBitmap(source, px, px, 0f)
    val output = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = BitmapShader(square, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
    }
    Canvas(output).drawPath(cookiePath(px), paint)
    AlbumArtBitmapCache.putBitmap(key, output)
    return output
}
