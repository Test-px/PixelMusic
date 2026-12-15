package com.saurav.pixelmusic.presentation.screens

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.widget.Toast
import androidx.compose.foundation.background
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
import com.saurav.pixelmusic.ui.glancewidget.studioArtPath
import kotlinx.coroutines.launch

private data class PreviewSize(val label: String, val width: Dp, val height: Dp)

private val previewSizes = listOf(
    PreviewSize("1×1", 80.dp, 80.dp),
    PreviewSize("4×1", 320.dp, 76.dp),
    PreviewSize("2×2", 160.dp, 160.dp),
    PreviewSize("2×4", 160.dp, 320.dp),
    PreviewSize("4×2", 320.dp, 160.dp),
    PreviewSize("4×4", 320.dp, 320.dp),
    PreviewSize("5×3", 356.dp, 240.dp)
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WidgetStudioScreen(onBackClick: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var config by remember { mutableStateOf(WidgetStudioStore.load(context)) }
    var size by remember { mutableStateOf(previewSizes[5]) }

    fun update(next: WidgetStudioConfig) {
        config = next
        WidgetStudioStore.save(context, next)
        scope.launch { WidgetStudioStore.apply(context) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Widget Studio") },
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
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                shape = RoundedCornerShape(28.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    modifier = Modifier.height(356.dp).horizontalScroll(rememberScrollState()).padding(16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    WidgetPreview(config, size)
                }
            }

            Choices("Size preview", previewSizes.map { it.label to it.label }, size.label) { picked ->
                size = previewSizes.first { it.label == picked }
            }
            Choices(
                "Style",
                listOf("HERO" to "Expressive", "LYRICS" to "Lyrics focus", "BIG_TYPE" to "Big type"),
                config.layout
            ) { update(config.copy(layout = it)) }
            Choices(
                "Cover shape",
                listOf("COOKIE" to "Cookie", "CIRCLE" to "Circle", "SQUIRCLE" to "Squircle", "CLOVER" to "Clover", "ARCH" to "Arch"),
                config.shape
            ) { update(config.copy(shape = it)) }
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

            Button(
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
    Column {
        Text(title, style = MaterialTheme.typography.titleMedium)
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
        modifier = Modifier.fillMaxWidth().clickable { onChange(!checked) },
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
            .clip(RoundedCornerShape(if (h < 100.dp) 36.dp else 40.dp))
            .background(if (config.transparent) Color.Transparent else background)
            .padding(if (small) 8.dp else 16.dp),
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
                    Box(Modifier.width(56.dp).height(56.dp).clip(RoundedCornerShape(28.dp)).background(accent.copy(alpha = 0.6f)))
                    PreviewButton(accent, onAccent, Modifier.weight(1f).height(56.dp))
                    Box(Modifier.width(56.dp).height(56.dp).clip(RoundedCornerShape(28.dp)).background(accent.copy(alpha = 0.6f)))
                }
            }
        }
    }
}

@Composable
private fun PreviewText(text: String, size: Int, color: Color, weight: FontWeight = FontWeight.Medium) {
    Text(text, fontSize = size.sp, color = color, fontWeight = weight, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun PreviewArt(shape: String, size: Dp) {
    val clip = remember(shape) {
        GenericShape { bounds, _ -> addPath(studioArtPath(shape, minOf(bounds.width, bounds.height).toInt()).asComposePath()) }
    }
    Box(
        Modifier
            .size(size)
            .clip(clip)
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
