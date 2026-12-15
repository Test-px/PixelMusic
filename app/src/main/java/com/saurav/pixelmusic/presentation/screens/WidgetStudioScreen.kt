package com.saurav.pixelmusic.presentation.screens

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import com.saurav.pixelmusic.ui.glancewidget.studioArtStyles
import com.saurav.pixelmusic.ui.glancewidget.studioStyleArt
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.saurav.pixelmusic.ui.glancewidget.studioPath
import com.saurav.pixelmusic.ui.glancewidget.studioShapes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.saurav.pixelmusic.R
import com.saurav.pixelmusic.data.model.WidgetStudioConfig
import com.saurav.pixelmusic.ui.glancewidget.ExpressiveWidgetReceiver
import com.saurav.pixelmusic.ui.glancewidget.StudioPalette
import com.saurav.pixelmusic.ui.glancewidget.WidgetStudioStore
import kotlinx.coroutines.launch

private class PreviewSize(val width: Dp, val height: Dp)

private val LocalArtTap = compositionLocalOf<() -> Unit> { {} }

@Composable
private fun morphShape(target: String): Shape {
    var from by remember { mutableStateOf(target) }
    var to by remember { mutableStateOf(target) }
    val t = remember { Animatable(1f) }
    LaunchedEffect(target) {
        if (target != to) {
            from = to
            to = target
            t.snapTo(0f)
            t.animateTo(1f, spring(dampingRatio = 0.65f, stiffness = 90f))
        }
    }
    val progress = t.value
    if (to == "ROUNDED" && progress == 1f) return RoundedCornerShape(40.dp)
    val a = from
    val b = to
    return GenericShape { s, _ -> addPath(studioPath(a, b, progress, s.width, s.height).asComposePath()) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WidgetStudioScreen(onBackClick: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var config by remember { mutableStateOf(WidgetStudioStore.load(context)) }
    var target by remember { mutableStateOf<Int?>(null) }
    var ids by remember { mutableStateOf(emptyList<Int>()) }
    var wide by remember { mutableFloatStateOf(320f) }
    var high by remember { mutableFloatStateOf(320f) }
    LifecycleResumeEffect(Unit) {
        ids = WidgetStudioStore.widgetIds(context)
        ids.forEach { WidgetStudioStore.load(context, it) }
        onPauseOrDispose {}
    }

    fun update(next: WidgetStudioConfig) {
        config = next
        WidgetStudioStore.save(context, next, target)
        scope.launch { WidgetStudioStore.apply(context) }
    }

    val scroll = androidx.compose.material3.TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            androidx.compose.material3.LargeTopAppBar(
                scrollBehavior = scroll,
                title = { Text("Widget Studio", fontFamily = com.saurav.pixelmusic.ui.theme.GoogleSansRounded, fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBackClick) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Choices(
                "Editing",
                listOf("NEW" to "+ New widget") + ids.mapIndexed { i, id -> id.toString() to "Widget ${i + 1}" },
                target?.toString() ?: "NEW"
            ) {
                target = it.toIntOrNull()
                config = WidgetStudioStore.load(context, target)
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Tap the album art to change its shape", "Drag the corner dot to resize the preview", "Pick a widget above to edit only that one", "On Home, long-press a widget to resize it").forEach {
                    Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = CircleShape) {
                        Text(it, Modifier.padding(horizontal = 14.dp, vertical = 8.dp), style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                shape = RoundedCornerShape(28.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                BoxWithConstraints(Modifier.height(392.dp).padding(16.dp), contentAlignment = Alignment.Center) {
                    val limit = maxWidth.value
                    val density = LocalDensity.current.density
                    val w = minOf(wide, limit).dp
                    val h = high.dp
                    Box {
                        CompositionLocalProvider(LocalArtTap provides {
                            update(config.copy(shape = studioShapes[(studioShapes.indexOf(config.shape) + 1) % studioShapes.size]))
                        }) { WidgetPreview(config, PreviewSize(w, h)) }
                        Box(
                            Modifier.align(Alignment.BottomEnd).offset(10.dp, 10.dp).size(36.dp)
                                .background(MaterialTheme.colorScheme.tertiary, CircleShape)
                                .pointerInput(limit) {
                                    detectDragGestures { change, drag ->
                                        change.consume()
                                        // The preview is centred, so each edge moves half the change.
                                        wide = (wide.coerceAtMost(limit) + drag.x * 2 / density).coerceIn(80f, limit)
                                        high = (high + drag.y * 2 / density).coerceIn(76f, 340f)
                                    }
                                }
                        )
                    }
                }
            }

            Choices(
                "Style",
                listOf("HERO" to "Expressive", "LYRICS" to "Lyrics focus", "BIG_TYPE" to "Big type", "GIANT_PLAY" to "Giant play", "SPOTLIGHT" to "Spotlight", "VINYL" to "Vinyl", "CASSETTE" to "Cassette", "WAVEFORM" to "Waveform", "ARCH_WINDOW" to "Arch window", "STICKERS" to "Stickers", "DIAL" to "Round dial", "FLOATING" to "Floating shapes", "BENTO" to "Bento", "FULL_ART" to "Full art", "POLAROID" to "Polaroid", "ORBIT" to "Orbit", "SUNBURST" to "Sunburst"),
                config.layout
            ) { update(config.copy(layout = it)) }
            Choices(
                "Base shape",
                listOf("ROUNDED" to "Rounded", "SQUIRCLE" to "Squircle", "CIRCLE" to "Oval", "COOKIE" to "Cookie", "CLOVER" to "Clover", "FLOWER" to "Flower", "ARCH" to "Arch", "HEXAGON" to "Hexagon"),
                config.base
            ) { update(config.copy(base = it)) }
            Choices(
                "Colours",
                listOf("ALBUM" to "Album art", "VIOLET" to "Violet", "GREEN" to "Green", "CORAL" to "Coral", "BLACK" to "AMOLED"),
                config.palette
            ) { update(config.copy(palette = it)) }

            Toggle("Live lyrics", "Starts on the next play, pause or song change", config.showLyrics) {
                update(config.copy(showLyrics = it))
            }
            Toggle("No background", "Best on dark wallpapers", config.transparent) {
                update(config.copy(transparent = it))
            }

            if (target == null) Button(
                onClick = {
                    val manager = AppWidgetManager.getInstance(context)
                    if (manager.isRequestPinAppWidgetSupported) {
                        manager.requestPinAppWidget(
                            ComponentName(context, ExpressiveWidgetReceiver::class.java), null, null
                        )
                    } else {
                        Toast.makeText(context, "Add it from your launcher's widget list", Toast.LENGTH_LONG).show()
                    }
                },
                modifier = Modifier.fillMaxWidth().height(56.dp)
            ) {
                Text("Add to Home Screen")
            }
            Spacer(Modifier.height(160.dp))
        }
    }
}

@Composable
private fun Choices(title: String, options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontFamily = com.saurav.pixelmusic.ui.theme.GoogleSansRounded, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            options.forEach { (key, label) ->
                FilterChip(selected = key == selected, onClick = { onSelect(key) }, label = { Text(label) })
            }
        }
    }
}

@Composable
private fun Toggle(title: String, description: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.surfaceContainer).clickable { onChange(!checked) }.padding(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(description, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun WidgetPreview(config: WidgetStudioConfig, size: PreviewSize) {
    val fixed = StudioPalette.of(config.palette)
    val theme = MaterialTheme.colorScheme
    val background = fixed?.let { Color(it.background) } ?: theme.primary
    val onBackground = if (config.transparent) theme.onSurface
        else fixed?.let { Color(it.onBackground) } ?: theme.onPrimary
    val accent = fixed?.let { Color(it.accent) } ?: theme.surface
    val onAccent = fixed?.let { Color(it.onAccent) } ?: theme.onSurface

    val w = size.width
    val h = size.height
    val title = "Song title"
    val subtitle = if (config.showLyrics) "The current lyric line shows here" else "Artist"
    val small = h < 100.dp || w < 220.dp
    val tall = h >= 180.dp

    Box(
        modifier = Modifier
            .size(w, h)
            .clip(morphShape(config.base))
            .background(if (config.transparent) Color.Transparent else background)
            .padding(
                horizontal = (if (small) 8.dp else 16.dp) + if (config.base == "ROUNDED") 0.dp else w * 0.07f,
                vertical = (if (small) 8.dp else 16.dp) + if (config.base == "ROUNDED") 0.dp else h * 0.07f
            )
            .fadeOnChange("${config.layout}${w < 150.dp}${w < 220.dp}${h < 100.dp}$tall"),
        contentAlignment = Alignment.Center
    ) {
        when {
            w < 150.dp && h < 190.dp -> Box(contentAlignment = Alignment.BottomEnd) {
                PreviewArt(config.shape, minOf(w, h) - 16.dp)
                PreviewButton(accent, onAccent, Modifier.size(32.dp))
            }
            h < 100.dp -> Row(verticalAlignment = Alignment.CenterVertically) {
                PreviewArt(config.shape, h - 16.dp)
                Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                    PreviewText(title, 14, onBackground, FontWeight.Bold)
                    PreviewText(subtitle, 12, onBackground)
                }
                PreviewButton(accent, onAccent, Modifier.size(48.dp))
            }
            w < 220.dp -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                PreviewArt(config.shape, minOf(w - 40.dp, h - 110.dp).coerceAtLeast(48.dp))
                PreviewText(title, 14, onBackground, FontWeight.Bold)
                PreviewText(subtitle, 11, onBackground)
                PreviewButton(accent, onAccent, Modifier.fillMaxWidth().height(44.dp))
            }
            !tall -> Row(verticalAlignment = Alignment.CenterVertically) {
                PreviewArt(config.shape, h - 32.dp)
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    PreviewText(title, 17, onBackground, FontWeight.Bold)
                    PreviewText(subtitle, 12, onBackground)
                    Spacer(Modifier.height(16.dp))
                    PreviewButton(accent, onAccent, Modifier.fillMaxWidth().height(48.dp))
                }
            }
            config.layout == "GIANT_PLAY" -> Column(Modifier.fillMaxSize()) {
                PreviewText(title, 20, onBackground, FontWeight.Bold)
                PreviewText(subtitle, 13, onBackground)
                Spacer(Modifier.height(10.dp))
                PreviewButton(accent, onAccent, Modifier.fillMaxWidth().weight(1f))
            }
            config.layout == "SPOTLIGHT" || config.layout in studioArtStyles -> Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceBetween) {
                val side = minOf(w - 48.dp, h - 160.dp).coerceAtLeast(48.dp)
                if (config.layout == "SPOTLIGHT") PreviewArt(config.shape, side)
                else {
                    val tint = accent.toArgb()
                    val bitmap = remember(config.layout, tint) { studioStyleArt(config.layout, null, tint, 480).asImageBitmap() }
                    androidx.compose.foundation.Image(bitmap, null, Modifier.size(side))
                }
                PreviewText(title, 17, onBackground, FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SkipButton(accent, onAccent, R.drawable.rounded_skip_previous_filled_24)
                    PreviewButton(accent, onAccent, Modifier.weight(1f).height(52.dp))
                    SkipButton(accent, onAccent, R.drawable.rounded_skip_next_filled_24)
                }
            }
            else -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
                if (config.layout == "HERO") {
                    PreviewArt(config.shape, (h - 190.dp).coerceAtLeast(56.dp))
                } else {
                    PreviewArt(config.shape, 48.dp)
                }
                Column {
                    val big = when (config.layout) {
                        "BIG_TYPE" -> 40
                        "LYRICS" -> 22
                        else -> 24
                    }
                    PreviewText(if (config.layout == "LYRICS") subtitle else title, big, onBackground, FontWeight.Bold)
                    PreviewText(if (config.layout == "LYRICS") title else subtitle, 14, onBackground)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SkipButton(accent, onAccent, R.drawable.rounded_skip_previous_filled_24)
                    PreviewButton(accent, onAccent, Modifier.weight(1f).height(56.dp))
                    SkipButton(accent, onAccent, R.drawable.rounded_skip_next_filled_24)
                }
            }
        }
    }
}

@Composable
private fun Modifier.fadeOnChange(key: String): Modifier {
    val a = remember(key) { Animatable(0f) }
    LaunchedEffect(key) { a.animateTo(1f, tween(450)) }
    return graphicsLayer {
        alpha = a.value
        scaleX = 0.92f + 0.08f * a.value
        scaleY = scaleX
    }
}

@Composable
private fun SkipButton(color: Color, tint: Color, icon: Int) {
    Box(Modifier.size(52.dp).clip(CircleShape).background(color.copy(alpha = 0.7f)), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), contentDescription = null, tint = tint)
    }
}

@Composable
private fun PreviewText(text: String, size: Int, color: Color, weight: FontWeight = FontWeight.Medium) {
    Text(text, fontSize = size.sp, color = color, fontWeight = weight, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun PreviewArt(shape: String, size: Dp) {
    val clip = morphShape(shape)
    val onTap = LocalArtTap.current
    Box(
        Modifier
            .size(size)
            .clip(clip)
            .clickable(onClick = onTap)
            .background(Brush.linearGradient(listOf(Color(0xFFEFB8C8), Color(0xFF7D5FC2), Color(0xFF21005D))))
    )
}

@Composable
private fun PreviewButton(color: Color, tint: Color, modifier: Modifier) {
    Box(
        modifier = modifier.clip(RoundedCornerShape(20.dp)).background(color),
        contentAlignment = Alignment.Center
    ) {
        Icon(painterResource(R.drawable.rounded_play_arrow_filled_24), contentDescription = null, tint = tint)
    }
}

/** Settings row that opens Widget Studio. */
@Composable
fun WidgetStudioEntryCard(onClick: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(16.dp)) {
            Icon(
                painterResource(R.drawable.rounded_grid_view_24),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.padding(end = 16.dp).size(24.dp)
            )
            Column(Modifier.weight(1f)) {
                Text("Widget Studio", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Styles, shapes, colours and live lyrics",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
