package com.saurav.pixelmusic.presentation.screens

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.graphics.Bitmap
import androidx.annotation.OptIn
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import com.saurav.pixelmusic.R
import com.saurav.pixelmusic.data.model.WidgetStudioConfig
import com.saurav.pixelmusic.data.service.wallpaper.MusicLiveWallpaperStateHolder
import com.saurav.pixelmusic.presentation.components.CollapsibleCommonTopBar
import com.saurav.pixelmusic.presentation.components.MiniPlayerHeight
import com.saurav.pixelmusic.presentation.components.PixelToast as Toast
import com.saurav.pixelmusic.presentation.viewmodel.PlayerViewModel
import com.saurav.pixelmusic.ui.glancewidget.ExpressiveWidgetReceiver
import com.saurav.pixelmusic.ui.glancewidget.StudioPalette
import com.saurav.pixelmusic.ui.glancewidget.WidgetStudioStore
import com.saurav.pixelmusic.ui.glancewidget.studioArtStyles
import com.saurav.pixelmusic.ui.glancewidget.studioPath
import com.saurav.pixelmusic.ui.glancewidget.studioShapes
import com.saurav.pixelmusic.ui.glancewidget.studioStyleArt
import com.saurav.pixelmusic.ui.modifiers.scrollMotionBlur
import com.saurav.pixelmusic.ui.theme.GoogleSansRounded
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private sealed interface StudioTarget {
    data object All : StudioTarget
    data object NewDraft : StudioTarget
    data class Single(val widgetId: Int) : StudioTarget
}

private data class GridSizePreset(val label: String, val widthDp: Float, val heightDp: Float)

private val studioGridPresets = listOf(
    GridSizePreset("4×1", 316f, 82f),
    GridSizePreset("2×2", 168f, 168f),
    GridSizePreset("4×2", 316f, 148f),
    GridSizePreset("4×3", 316f, 236f),
    GridSizePreset("4×4", 316f, 316f)
)

private val studioStyleOptions = listOf(
    "HERO" to "Expressive",
    "LYRICS" to "Lyrics focus",
    "BIG_TYPE" to "Big type",
    "GIANT_PLAY" to "Giant play",
    "SPOTLIGHT" to "Spotlight",
    "VINYL" to "Vinyl",
    "CASSETTE" to "Cassette",
    "WAVEFORM" to "Waveform",
    "ARCH_WINDOW" to "Arch window",
    "STICKERS" to "Stickers",
    "DIAL" to "Round dial",
    "FLOATING" to "Floating",
    "BENTO" to "Bento",
    "FULL_ART" to "Full art",
    "POLAROID" to "Polaroid",
    "ORBIT" to "Orbit",
    "SUNBURST" to "Sunburst"
)

private val studioShapeLabels = listOf(
    "COOKIE" to "Cookie",
    "CIRCLE" to "Circle",
    "SQUIRCLE" to "Squircle",
    "CLOVER" to "Clover",
    "ARCH" to "Arch",
    "FLOWER" to "Flower",
    "SUNNY" to "Sunny",
    "BURST" to "Burst",
    "COOKIE4" to "4-Lobe",
    "PENTAGON" to "Pentagon",
    "HEXAGON" to "Hexagon",
    "DIAMOND" to "Diamond"
)

private val studioBaseOptions = listOf(
    "ROUNDED" to "Rounded",
    "SQUIRCLE" to "Squircle",
    "CIRCLE" to "Oval",
    "COOKIE" to "Cookie",
    "CLOVER" to "Clover",
    "FLOWER" to "Flower",
    "ARCH" to "Arch",
    "HEXAGON" to "Hexagon"
)

private data class PaletteChoice(
    val key: String,
    val label: String,
    val primaryColor: Color?,
    val accentColor: Color?
)

private val studioPaletteOptions = listOf(
    PaletteChoice("ALBUM", "Album art", null, null),
    PaletteChoice("VIOLET", "Violet", Color(0xFF4F378B), Color(0xFFEADDFF)),
    PaletteChoice("GREEN", "Sage", Color(0xFF205023), Color(0xFFCDE8C4)),
    PaletteChoice("CORAL", "Coral", Color(0xFF8C2F1B), Color(0xFFFFDAD2)),
    PaletteChoice("OCEAN", "Ocean", Color(0xFF0E4A6F), Color(0xFFCDE5FF)),
    PaletteChoice("AMBER", "Amber", Color(0xFF6E4700), Color(0xFFFFDDB0)),
    PaletteChoice("BLACK", "AMOLED", Color(0xFF000000), Color(0xFFD0BCFF))
)

private val LocalArtTap = compositionLocalOf<() -> Unit> { {} }

@Composable
private fun morphShape(target: String, roundedCorner: Dp = 28.dp): Shape {
    var from by remember { mutableStateOf(target) }
    var to by remember { mutableStateOf(target) }
    val t = remember { Animatable(1f) }
    LaunchedEffect(target) {
        if (target != to) {
            from = to
            to = target
            t.snapTo(0f)
            t.animateTo(1f, spring(dampingRatio = 0.72f, stiffness = 120f))
        }
    }
    val progress = t.value
    if (to == "ROUNDED" && progress == 1f) return RoundedCornerShape(roundedCorner)
    val a = from
    val b = to
    return GenericShape { s, _ ->
        addPath(studioPath(a, b, progress, s.width, s.height).asComposePath())
    }
}

@OptIn(UnstableApi::class)
@Composable
fun WidgetStudioScreen(
    playerViewModel: PlayerViewModel,
    onBackClick: () -> Unit
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val lazyListState = rememberLazyListState()

    val playerState by playerViewModel.stablePlayerState.collectAsStateWithLifecycle()
    val currentSong = playerState.currentSong
    val previewTitle = currentSong?.title?.takeIf { it.isNotBlank() } ?: "Midnight Horizon"
    val previewArtist = currentSong?.displayArtist?.takeIf { it.isNotBlank() }
        ?: currentSong?.artist?.takeIf { it.isNotBlank() }
        ?: "PixelMusic"

    var cachedAlbumArt by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(currentSong?.albumArtUriString) {
        val uri = currentSong?.albumArtUriString
        cachedAlbumArt = if (!uri.isNullOrBlank()) {
            MusicLiveWallpaperStateHolder.loadCachedAlbumArtBitmap(context, uri)
        } else {
            null
        }
    }

    var ids by remember { mutableStateOf(WidgetStudioStore.widgetIds(context)) }
    var target by remember {
        mutableStateOf<StudioTarget>(
            if (ids.isNotEmpty()) StudioTarget.All else StudioTarget.NewDraft
        )
    }
    var config by remember {
        mutableStateOf(
            if (ids.isNotEmpty()) WidgetStudioStore.load(context, ids.first())
            else WidgetStudioStore.load(context)
        )
    }
    var applyJob by remember { mutableStateOf<Job?>(null) }

    var wide by remember { mutableFloatStateOf(316f) }
    var high by remember { mutableFloatStateOf(236f) }

    LifecycleResumeEffect(Unit) {
        val currentIds = WidgetStudioStore.widgetIds(context)
        ids = currentIds
        currentIds.forEach { WidgetStudioStore.load(context, it) }
        val activeTarget = target
        if (activeTarget is StudioTarget.Single && activeTarget.widgetId !in currentIds) {
            target = if (currentIds.isNotEmpty()) StudioTarget.All else StudioTarget.NewDraft
        } else if (activeTarget is StudioTarget.NewDraft && currentIds.isNotEmpty()) {
            target = StudioTarget.All
        }
        config = when (val t = target) {
            StudioTarget.All -> currentIds.firstOrNull()?.let { WidgetStudioStore.load(context, it) }
                ?: WidgetStudioStore.load(context)
            StudioTarget.NewDraft -> WidgetStudioStore.load(context)
            is StudioTarget.Single -> WidgetStudioStore.load(context, t.widgetId)
        }
        onPauseOrDispose {}
    }

    fun update(next: WidgetStudioConfig) {
        config = next
        when (val t = target) {
            StudioTarget.All -> WidgetStudioStore.saveAll(context, next)
            StudioTarget.NewDraft -> WidgetStudioStore.save(context, next, null)
            is StudioTarget.Single -> WidgetStudioStore.save(context, next, t.widgetId)
        }
        applyJob?.cancel()
        applyJob = scope.launch {
            WidgetStudioStore.apply(context)
        }
    }

    // Collapsible Expressive Top Bar (matches MusicLiveWallpaperScreen & ArtistSettingsScreen)
    val statusBarHeight = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val minTopBarHeight = 64.dp + statusBarHeight
    val maxTopBarHeight = 164.dp + statusBarHeight
    val minTopBarHeightPx = with(density) { minTopBarHeight.toPx() }
    val maxTopBarHeightPx = with(density) { maxTopBarHeight.toPx() }
    val topBarHeight = remember { Animatable(maxTopBarHeightPx) }
    var collapseFraction by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(topBarHeight.value) {
        collapseFraction = 1f - ((topBarHeight.value - minTopBarHeightPx) / (maxTopBarHeightPx - minTopBarHeightPx)).coerceIn(0f, 1f)
    }

    val nestedScrollConnection = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                val delta = available.y
                val isScrollingDown = delta < 0
                if (!isScrollingDown && (lazyListState.firstVisibleItemIndex > 0 || lazyListState.firstVisibleItemScrollOffset > 0)) {
                    return Offset.Zero
                }
                val previousHeight = topBarHeight.value
                val newHeight = (previousHeight + delta).coerceIn(minTopBarHeightPx, maxTopBarHeightPx)
                val consumed = newHeight - previousHeight
                if (consumed.roundToInt() != 0) {
                    scope.launch { topBarHeight.snapTo(newHeight) }
                }
                val canConsumeScroll = !(isScrollingDown && newHeight == minTopBarHeightPx)
                return if (canConsumeScroll) Offset(0f, consumed) else Offset.Zero
            }
        }
    }

    LaunchedEffect(lazyListState.isScrollInProgress) {
        if (!lazyListState.isScrollInProgress) {
            val shouldExpand = topBarHeight.value > (minTopBarHeightPx + maxTopBarHeightPx) / 2f
            val canExpand = lazyListState.firstVisibleItemIndex == 0 && lazyListState.firstVisibleItemScrollOffset == 0
            val targetHeight = if (shouldExpand && canExpand) maxTopBarHeightPx else minTopBarHeightPx
            if (topBarHeight.value != targetHeight) {
                scope.launch {
                    topBarHeight.animateTo(targetHeight, spring(stiffness = Spring.StiffnessMedium))
                }
            }
        }
    }

    Box(
        modifier = Modifier
            .nestedScroll(nestedScrollConnection)
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        val currentTopBarHeightDp = with(density) { topBarHeight.value.toDp() }

        LazyColumn(
            state = lazyListState,
            contentPadding = PaddingValues(
                top = currentTopBarHeightDp + 4.dp,
                bottom = MiniPlayerHeight + 48.dp
            ),
            modifier = Modifier
                .fillMaxSize()
                .scrollMotionBlur(lazyListState)
        ) {
            // 1. LIVE PREVIEW STAGE
            item(key = "preview_stage") {
                SettingsSection(
                    title = "Live Preview",
                    icon = {
                        Icon(
                            painter = painterResource(R.drawable.rounded_grid_view_24),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = RoundedCornerShape(28.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            // Top status row: live sync badge + current preview dimensions
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                val targetSummary = when (val t = target) {
                                    StudioTarget.All -> if (ids.isEmpty()) "Draft for new widgets" else "Live on ${ids.size} home widget${if (ids.size > 1) "s" else ""}"
                                    StudioTarget.NewDraft -> "Draft for next widget"
                                    is StudioTarget.Single -> {
                                        val idx = ids.indexOf(t.widgetId)
                                        "Editing Widget ${if (idx >= 0) idx + 1 else 1} only"
                                    }
                                }
                                Surface(
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    shape = CircleShape
                                ) {
                                    Text(
                                        text = targetSummary,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                    )
                                }

                                val cols = (wide / 78f).roundToInt().coerceIn(1, 4)
                                val rows = (high / 78f).roundToInt().coerceIn(1, 4)
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                                    shape = CircleShape
                                ) {
                                    Text(
                                        text = "${cols}×${rows}",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                    )
                                }
                            }

                            // Interactive Widget Stage
                            val stageBgModifier = if (config.transparent) {
                                Modifier.background(
                                    Brush.linearGradient(
                                        listOf(
                                            Color(0xFF1A1625),
                                            Color(0xFF2B223C),
                                            Color(0xFF151924)
                                        )
                                    )
                                )
                            } else {
                                Modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest)
                            }

                            BoxWithConstraints(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(356.dp)
                                    .clip(RoundedCornerShape(22.dp))
                                    .then(stageBgModifier)
                                    .padding(14.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                val limit = maxWidth.value
                                val clampedW by animateDpAsState(
                                    targetValue = minOf(wide, limit).dp,
                                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                    label = "previewWidth"
                                )
                                val clampedH by animateDpAsState(
                                    targetValue = high.coerceIn(76f, 326f).dp,
                                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                    label = "previewHeight"
                                )
                                Box {
                                    CompositionLocalProvider(
                                        LocalArtTap provides {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            val nextShape = studioShapes[(studioShapes.indexOf(config.shape) + 1) % studioShapes.size]
                                            update(config.copy(shape = nextShape))
                                        }
                                    ) {
                                        WidgetPreview(
                                            config = config,
                                            width = clampedW,
                                            height = clampedH,
                                            songTitle = previewTitle,
                                            artistName = previewArtist,
                                            isPlaying = playerState.isPlaying,
                                            albumArt = cachedAlbumArt
                                        )
                                    }

                                    // Crisp corner drag resize handle
                                    Surface(
                                        color = MaterialTheme.colorScheme.primaryContainer,
                                        shape = CircleShape,
                                        tonalElevation = 4.dp,
                                        shadowElevation = 3.dp,
                                        modifier = Modifier
                                            .align(Alignment.BottomEnd)
                                            .offset(10.dp, 10.dp)
                                            .size(34.dp)
                                            .pointerInput(limit) {
                                                detectDragGestures { change, drag ->
                                                    change.consume()
                                                    wide = (wide.coerceAtMost(limit) + drag.x * 2f / density.density)
                                                        .coerceIn(96f, limit)
                                                    high = (high + drag.y * 2f / density.density)
                                                        .coerceIn(76f, 326f)
                                                }
                                            }
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                painter = painterResource(R.drawable.rounded_drag_indicator_24),
                                                contentDescription = "Drag to resize preview",
                                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                            }

                            // Quick Launcher Grid Size Presets
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.7f))
                                    .padding(4.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                studioGridPresets.forEach { preset ->
                                    val selected = kotlin.math.abs(wide - preset.widthDp) < 26f &&
                                        kotlin.math.abs(high - preset.heightDp) < 26f
                                    val chipBg by animateColorAsState(
                                        targetValue = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
                                        label = "presetBg"
                                    )
                                    val chipText by animateColorAsState(
                                        targetValue = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        label = "presetText"
                                    )
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(chipBg)
                                            .clickable {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                wide = preset.widthDp
                                                high = preset.heightDp
                                            }
                                            .padding(vertical = 8.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = preset.label,
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                            color = chipText
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 2. TARGET WIDGET SELECTOR (only shown when user has placed widgets)
            if (ids.isNotEmpty()) {
                item(key = "editing_target") {
                    SettingsSection(
                        title = "Apply To",
                        icon = {
                            Icon(
                                painter = painterResource(R.drawable.rounded_grid_view_24),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    ) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            shape = RoundedCornerShape(24.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .horizontalScroll(rememberScrollState())
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                ExpressiveStudioPill(
                                    label = "All widgets (${ids.size})",
                                    selected = target is StudioTarget.All,
                                    onClick = {
                                        target = StudioTarget.All
                                        config = WidgetStudioStore.load(context, ids.first())
                                    }
                                )
                                ids.forEachIndexed { index, widgetId ->
                                    ExpressiveStudioPill(
                                        label = "Widget ${index + 1}",
                                        selected = (target as? StudioTarget.Single)?.widgetId == widgetId,
                                        onClick = {
                                            target = StudioTarget.Single(widgetId)
                                            config = WidgetStudioStore.load(context, widgetId)
                                        }
                                    )
                                }
                                ExpressiveStudioPill(
                                    label = "New draft",
                                    selected = target is StudioTarget.NewDraft,
                                    onClick = {
                                        target = StudioTarget.NewDraft
                                        config = WidgetStudioStore.load(context, null)
                                    }
                                )
                            }
                        }
                    }
                }
            }

            // 3. STYLE PRESETS
            item(key = "style_section") {
                SettingsSection(
                    title = "Widget Style",
                    icon = {
                        Icon(
                            painter = painterResource(R.drawable.rounded_style_24),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = RoundedCornerShape(24.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            val half = (studioStyleOptions.size + 1) / 2
                            listOf(
                                studioStyleOptions.take(half),
                                studioStyleOptions.drop(half)
                            ).forEach { rowItems ->
                                Row(
                                    modifier = Modifier
                                        .horizontalScroll(rememberScrollState())
                                        .padding(horizontal = 14.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    rowItems.forEach { (key, label) ->
                                        ExpressiveStudioPill(
                                            label = label,
                                            selected = config.layout == key,
                                            onClick = {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                update(config.copy(layout = key))
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 4. ALBUM ART SHAPE (direct visual picker + tap-on-art also works)
            item(key = "art_shape_section") {
                SettingsSection(
                    title = "Album Art Shape",
                    icon = {
                        Icon(
                            painter = painterResource(R.drawable.rounded_auto_awesome_24),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = RoundedCornerShape(24.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            studioShapeLabels.forEach { (key, label) ->
                                ShapeChoicePill(
                                    shapeKey = key,
                                    label = label,
                                    selected = config.shape == key,
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        update(config.copy(shape = key))
                                    }
                                )
                            }
                        }
                    }
                }
            }

            // 5. WIDGET BASE SHAPE
            item(key = "base_shape_section") {
                SettingsSection(
                    title = "Widget Frame Shape",
                    icon = {
                        Icon(
                            painter = painterResource(R.drawable.rounded_wallpaper_24),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = RoundedCornerShape(24.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            studioBaseOptions.forEach { (key, label) ->
                                ShapeChoicePill(
                                    shapeKey = key,
                                    label = label,
                                    selected = config.base == key,
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        update(config.copy(base = key))
                                    }
                                )
                            }
                        }
                    }
                }
            }

            // 6. COLOR PALETTE
            item(key = "color_section") {
                SettingsSection(
                    title = "Color Theme",
                    icon = {
                        Icon(
                            painter = painterResource(R.drawable.rounded_palette_24),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = RoundedCornerShape(24.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            studioPaletteOptions.forEach { choice ->
                                PaletteChoicePill(
                                    choice = choice,
                                    selected = config.palette == choice.key,
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        update(config.copy(palette = choice.key))
                                    }
                                )
                            }
                        }
                    }
                }
            }

            // 7. BEHAVIOR & DISPLAY TOGGLES (Grouped Expressive Settings Card)
            item(key = "options_section") {
                SettingsSection(
                    title = "Display Options",
                    icon = {
                        Icon(
                            painter = painterResource(R.drawable.rounded_lyrics_24),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                ) {
                    Column(
                        modifier = Modifier.clip(RoundedCornerShape(24.dp)),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        SwitchSettingItem(
                            title = "Live lyrics",
                            subtitle = "Show synced lyrics on the widget while music plays",
                            checked = config.showLyrics,
                            onCheckedChange = { update(config.copy(showLyrics = it)) },
                            leadingIcon = {
                                Icon(
                                    painter = painterResource(R.drawable.rounded_lyrics_24),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.secondary
                                )
                            }
                        )
                        SwitchSettingItem(
                            title = "No background",
                            subtitle = "Transparent widget surface — best on dark wallpapers",
                            checked = config.transparent,
                            onCheckedChange = { update(config.copy(transparent = it)) },
                            leadingIcon = {
                                Icon(
                                    painter = painterResource(
                                        if (config.transparent) R.drawable.rounded_visibility_off_24
                                        else R.drawable.rounded_visibility_24
                                    ),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.secondary
                                )
                            }
                        )
                    }
                }
            }

            // 8. ADD TO HOME SCREEN ACTION
            item(key = "add_widget_action") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Button(
                        onClick = {
                            // Make sure the newly pinned widget inherits the exact design on screen
                            WidgetStudioStore.save(context, config, null)
                            val manager = AppWidgetManager.getInstance(context)
                            if (manager.isRequestPinAppWidgetSupported) {
                                manager.requestPinAppWidget(
                                    ComponentName(context, ExpressiveWidgetReceiver::class.java),
                                    null,
                                    null
                                )
                            } else {
                                Toast.makeText(
                                    context,
                                    "Add Expressive Widget from your launcher's widget picker",
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        },
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (ids.isEmpty()) "Add Widget to Home Screen" else "Add Another Widget",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            // 9. INSTRUCTIONS & TIPS CARD (Matches ArtistSettingsScreen ExamplesCard style)
            item(key = "tips_card") {
                WidgetStudioInstructionsCard()
            }
        }

        // Collapsible Expressive Top Bar with Reset action
        CollapsibleCommonTopBar(
            title = "Widget Studio",
            collapseFraction = collapseFraction,
            headerHeight = currentTopBarHeightDp,
            onBackClick = onBackClick,
            actions = {
                Box(
                    modifier = Modifier
                        .height(48.dp)
                        .padding(end = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    FilledIconButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            update(WidgetStudioConfig())
                            Toast.makeText(context, "Widget style reset to default", Toast.LENGTH_SHORT).show()
                        },
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            contentColor = MaterialTheme.colorScheme.onSurface
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Reset widget style"
                        )
                    }
                }
            }
        )
    }
}

@Composable
private fun WidgetStudioInstructionsCard() {
    val tips = listOf(
        "Tap the album art" to "cycle through 12 expressive shapes right on the preview.",
        "Resize the preview" to "use the grid presets (4×1 to 4×4) or drag the corner handle to test any layout.",
        "Edit all or one" to "pick All widgets to update every placed widget at once, or select one to style it solo.",
        "Resize on Home" to "long-press the widget on your launcher to stretch it from a compact bar to a full 4×4 player."
    )

    Surface(
        color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.35f),
        shape = RoundedCornerShape(24.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painter = painterResource(R.drawable.rounded_lightbulb_24),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = "Tips & Instructions",
                    style = MaterialTheme.typography.titleSmall,
                    fontFamily = GoogleSansRounded,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                tips.forEach { (lead, body) ->
                    Row(verticalAlignment = Alignment.Top) {
                        Text(
                            text = "•",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.padding(end = 8.dp)
                        )
                        Column {
                            Text(
                                text = lead,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = body,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExpressiveStudioPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val containerColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest,
        label = "pillBg"
    )
    val contentColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
        label = "pillText"
    )
    val cornerRadius by animateDpAsState(
        targetValue = if (selected) 22.dp else 14.dp,
        animationSpec = tween(220),
        label = "pillCorner"
    )
    Surface(
        color = containerColor,
        shape = RoundedCornerShape(cornerRadius),
        modifier = Modifier
            .clip(RoundedCornerShape(cornerRadius))
            .clickable(onClick = onClick)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = contentColor,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
        )
    }
}

@Composable
private fun ShapeChoicePill(
    shapeKey: String,
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val containerColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest,
        label = "shapePillBg"
    )
    val contentColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
        label = "shapePillText"
    )
    val cornerRadius by animateDpAsState(
        targetValue = if (selected) 22.dp else 14.dp,
        animationSpec = tween(220),
        label = "shapePillCorner"
    )
    Surface(
        color = containerColor,
        shape = RoundedCornerShape(cornerRadius),
        modifier = Modifier
            .clip(RoundedCornerShape(cornerRadius))
            .clickable(onClick = onClick)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
        ) {
            Canvas(modifier = Modifier.size(16.dp)) {
                val path = studioPath(shapeKey, shapeKey, 1f, size.width, size.height).asComposePath()
                drawPath(path = path, color = contentColor)
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = contentColor
            )
        }
    }
}

@Composable
private fun PaletteChoicePill(
    choice: PaletteChoice,
    selected: Boolean,
    onClick: () -> Unit
) {
    val containerColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest,
        label = "palettePillBg"
    )
    val contentColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
        label = "palettePillText"
    )
    val cornerRadius by animateDpAsState(
        targetValue = if (selected) 22.dp else 14.dp,
        animationSpec = tween(220),
        label = "palettePillCorner"
    )
    val primarySwatch = choice.primaryColor ?: MaterialTheme.colorScheme.primary
    val accentSwatch = choice.accentColor ?: MaterialTheme.colorScheme.tertiary

    Surface(
        color = containerColor,
        shape = RoundedCornerShape(cornerRadius),
        modifier = Modifier
            .clip(RoundedCornerShape(cornerRadius))
            .clickable(onClick = onClick)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(16.dp)
                    .clip(CircleShape)
                    .background(Brush.linearGradient(listOf(primarySwatch, accentSwatch)))
            )
            Text(
                text = choice.label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = contentColor
            )
        }
    }
}

@Composable
private fun WidgetPreview(
    config: WidgetStudioConfig,
    width: Dp,
    height: Dp,
    songTitle: String,
    artistName: String,
    isPlaying: Boolean,
    albumArt: Bitmap?
) {
    val fixed = StudioPalette.of(config.palette)
    val theme = MaterialTheme.colorScheme
    val background = fixed?.let { Color(it.background) } ?: theme.primary
    val onBackground = if (config.transparent) Color.White
        else fixed?.let { Color(it.onBackground) } ?: theme.onPrimary
    val accent = fixed?.let { Color(it.accent) } ?: theme.surface
    val onAccent = fixed?.let { Color(it.onAccent) } ?: theme.onSurface
    val container = fixed?.let { Color(it.container) } ?: theme.primaryContainer
    val onContainer = fixed?.let { Color(it.onContainer) } ?: theme.onPrimaryContainer

    val rounded = config.base == "ROUNDED" || config.transparent
    val insetX = if (rounded) 0.dp else width * 0.07f
    val insetY = if (rounded) 0.dp else height * 0.07f
    val w = (width - insetX * 2).coerceAtLeast(64.dp)
    val h = (height - insetY * 2).coerceAtLeast(56.dp)

    val lyricLine = if (config.showLyrics) "Dancing through the midnight glow" else ""
    val nextLyricLine = if (config.showLyrics) "Every melody feels right at home" else ""
    val subtitle = lyricLine.ifEmpty { artistName }
    val baseCorner = minOf(28.dp, height * 0.32f)

    Box(
        modifier = Modifier
            .size(width, height)
            .clip(morphShape(config.base, roundedCorner = baseCorner))
            .background(if (config.transparent) Color.Transparent else background)
            .padding(horizontal = insetX, vertical = insetY)
            .fadeOnChange("${config.layout}_${w < 150.dp}_${w < 220.dp}_${h < 100.dp}_${h < 180.dp}_${h >= 270.dp}"),
        contentAlignment = Alignment.Center
    ) {
        when {
            // 4x1 Bar
            h < 100.dp && w >= 180.dp -> {
                val artSize = minOf(h - 12.dp, 68.dp).coerceAtLeast(36.dp)
                val btnSize = minOf(h - 12.dp, 52.dp).coerceAtLeast(34.dp)
                Row(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    PreviewWidgetArt(config, artSize, accent, albumArt)
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        when (config.layout) {
                            "LYRICS" -> {
                                PreviewText(lyricLine.ifEmpty { songTitle }, 13, onBackground, FontWeight.Bold)
                                if (h >= 56.dp) PreviewText(songTitle, 11, onBackground.copy(alpha = 0.85f))
                            }
                            "BIG_TYPE" -> {
                                PreviewText(songTitle, 17, onBackground, FontWeight.Bold)
                            }
                            else -> {
                                PreviewText(songTitle, 14, onBackground, FontWeight.Bold)
                                if (h >= 56.dp) PreviewText(subtitle, 11, onBackground.copy(alpha = 0.85f))
                            }
                        }
                    }
                    val playMod = if (config.layout == "GIANT_PLAY") Modifier.width(76.dp).height(btnSize) else Modifier.size(btnSize)
                    PreviewPlayButton(accent, onAccent, isPlaying, playMod)
                    if (w >= 260.dp && config.layout != "GIANT_PLAY") {
                        Spacer(Modifier.width(4.dp))
                        PreviewSkipButton(container, onContainer, R.drawable.rounded_skip_next_filled_24, Modifier.width(40.dp).height(btnSize))
                    }
                }
            }

            // Tiny / 2x2
            (w < 150.dp && h < 190.dp) || (w < 220.dp && h < 150.dp) -> {
                if (config.layout == "GIANT_PLAY") {
                    Box(Modifier.fillMaxSize().padding(10.dp), contentAlignment = Alignment.Center) {
                        PreviewPlayButton(accent, onAccent, isPlaying, Modifier.fillMaxSize())
                    }
                } else {
                    val artSize = (minOf(w, h) - 16.dp).coerceAtLeast(48.dp)
                    Box(Modifier.size(artSize), contentAlignment = Alignment.BottomEnd) {
                        PreviewWidgetArt(config, artSize, accent, albumArt)
                        PreviewPlayButton(accent, onAccent, isPlaying, Modifier.size(if (artSize >= 100.dp) 46.dp else 36.dp))
                    }
                }
            }

            // Tower (narrow & tall)
            w < 220.dp -> {
                when (config.layout) {
                    "GIANT_PLAY" -> Column(Modifier.fillMaxSize().padding(12.dp)) {
                        PreviewText(songTitle, 16, onBackground, FontWeight.Bold)
                        PreviewText(subtitle, 11, onBackground.copy(alpha = 0.85f))
                        Spacer(Modifier.height(8.dp))
                        PreviewPlayButton(accent, onAccent, isPlaying, Modifier.fillMaxWidth().weight(1f))
                    }
                    "LYRICS" -> Column(Modifier.fillMaxSize().padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            PreviewArt(config.shape, 34.dp, albumArt)
                            Spacer(Modifier.width(8.dp))
                            PreviewText(songTitle, 13, onBackground, FontWeight.Bold)
                        }
                        Spacer(Modifier.weight(1f))
                        PreviewText(lyricLine.ifEmpty { subtitle }, 17, onBackground, FontWeight.Bold, maxLines = 3)
                        Spacer(Modifier.weight(1f))
                        PreviewPlayButton(accent, onAccent, isPlaying, Modifier.fillMaxWidth().height(46.dp))
                    }
                    "BIG_TYPE" -> Column(Modifier.fillMaxSize().padding(12.dp)) {
                        PreviewArt(config.shape, 38.dp, albumArt)
                        Spacer(Modifier.weight(1f))
                        PreviewText(songTitle, 23, onBackground, FontWeight.Bold, maxLines = 2)
                        PreviewText(subtitle, 11, onBackground.copy(alpha = 0.85f))
                        Spacer(Modifier.weight(1f))
                        PreviewPlayButton(accent, onAccent, isPlaying, Modifier.fillMaxWidth().height(46.dp))
                    }
                    else -> {
                        val artSize = minOf(w - 24.dp, h - 116.dp).coerceAtLeast(48.dp)
                        Column(
                            Modifier.fillMaxSize().padding(12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            PreviewWidgetArt(config, artSize, accent, albumArt)
                            Spacer(Modifier.weight(1f))
                            PreviewText(songTitle, 14, onBackground, FontWeight.Bold)
                            PreviewText(subtitle, 11, onBackground.copy(alpha = 0.85f))
                            Spacer(Modifier.weight(1f))
                            PreviewPlayButton(accent, onAccent, isPlaying, Modifier.fillMaxWidth().height(46.dp))
                        }
                    }
                }
            }

            // Compact (4x2)
            h < 180.dp -> {
                when (config.layout) {
                    "GIANT_PLAY" -> Row(
                        Modifier.fillMaxSize().padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            PreviewText(songTitle, 18, onBackground, FontWeight.Bold, maxLines = 2)
                            PreviewText(subtitle, 12, onBackground.copy(alpha = 0.85f))
                        }
                        Spacer(Modifier.width(12.dp))
                        PreviewPlayButton(accent, onAccent, isPlaying, Modifier.width((w * 0.42f).coerceAtLeast(92.dp)).fillMaxHeight())
                    }
                    "LYRICS" -> Column(Modifier.fillMaxSize().padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            PreviewArt(config.shape, 34.dp, albumArt)
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                PreviewText(songTitle, 13, onBackground, FontWeight.Bold)
                                PreviewText(artistName, 11, onBackground.copy(alpha = 0.85f))
                            }
                            PreviewPlayButton(accent, onAccent, isPlaying, Modifier.size(38.dp))
                            Spacer(Modifier.width(4.dp))
                            PreviewSkipButton(container, onContainer, R.drawable.rounded_skip_next_filled_24, Modifier.size(38.dp))
                        }
                        Spacer(Modifier.weight(1f))
                        PreviewText(lyricLine.ifEmpty { "♪ $songTitle" }, 17, onBackground, FontWeight.Bold, maxLines = 2)
                    }
                    "BIG_TYPE" -> Row(
                        Modifier.fillMaxSize().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            PreviewText(songTitle, 24, onBackground, FontWeight.Bold, maxLines = 2)
                            PreviewText(subtitle, 12, onBackground.copy(alpha = 0.85f))
                        }
                        Spacer(Modifier.width(10.dp))
                        PreviewPlayButton(accent, onAccent, isPlaying, Modifier.size(52.dp))
                        Spacer(Modifier.width(6.dp))
                        PreviewSkipButton(container, onContainer, R.drawable.rounded_skip_next_filled_24, Modifier.width(42.dp).height(52.dp))
                    }
                    else -> {
                        val artSize = minOf(h - 24.dp, w * 0.4f).coerceAtLeast(48.dp)
                        Row(
                            Modifier.fillMaxSize().padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            PreviewWidgetArt(config, artSize, accent, albumArt)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f).fillMaxHeight()) {
                                PreviewText(songTitle, 16, onBackground, FontWeight.Bold)
                                PreviewText(subtitle, 12, onBackground.copy(alpha = 0.85f), maxLines = if (h >= 150.dp) 2 else 1)
                                Spacer(Modifier.weight(1f))
                                Row(Modifier.fillMaxWidth().height(if (h >= 150.dp) 52.dp else 44.dp)) {
                                    PreviewPlayButton(accent, onAccent, isPlaying, Modifier.weight(1f).fillMaxHeight())
                                    Spacer(Modifier.width(6.dp))
                                    PreviewSkipButton(container, onContainer, R.drawable.rounded_skip_next_filled_24, Modifier.width(48.dp).fillMaxHeight())
                                }
                            }
                        }
                    }
                }
            }

            // Full / Tall styles
            config.layout == "LYRICS" -> Column(Modifier.fillMaxSize().padding(16.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    PreviewArt(config.shape, 44.dp, albumArt)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        PreviewText(songTitle, 14, onBackground, FontWeight.Bold)
                        PreviewText(artistName, 12, onBackground.copy(alpha = 0.85f))
                    }
                }
                Spacer(Modifier.weight(1f))
                PreviewText(lyricLine.ifEmpty { "♪" }, if (h >= 260.dp) 24 else 19, onBackground, FontWeight.Bold, maxLines = 2)
                if (h >= 240.dp && nextLyricLine.isNotEmpty()) {
                    PreviewText(nextLyricLine, 14, onBackground.copy(alpha = 0.72f), FontWeight.Normal, maxLines = 1)
                }
                Spacer(Modifier.weight(1f))
                PreviewControlsRow(accent, onAccent, container, onContainer, isPlaying, if (h >= 260.dp) 56.dp else 46.dp)
            }

            config.layout == "BIG_TYPE" -> Column(Modifier.fillMaxSize().padding(16.dp)) {
                if (h >= 240.dp) {
                    PreviewArt(config.shape, 50.dp, albumArt)
                }
                Spacer(Modifier.weight(1f))
                PreviewText(songTitle, if (h >= 260.dp) 36 else 28, onBackground, FontWeight.Bold, maxLines = 2)
                PreviewText(subtitle, 14, onBackground.copy(alpha = 0.85f))
                Spacer(Modifier.weight(1f))
                PreviewControlsRow(accent, onAccent, container, onContainer, isPlaying, if (h >= 260.dp) 56.dp else 46.dp)
            }

            config.layout == "GIANT_PLAY" -> Column(Modifier.fillMaxSize().padding(16.dp)) {
                PreviewText(songTitle, 19, onBackground, FontWeight.Bold)
                PreviewText(subtitle, 13, onBackground.copy(alpha = 0.85f))
                Spacer(Modifier.height(10.dp))
                PreviewPlayButton(accent, onAccent, isPlaying, Modifier.fillMaxWidth().weight(1f))
            }

            config.layout == "SPOTLIGHT" || config.layout in studioArtStyles -> Column(
                Modifier.fillMaxSize().padding(14.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                val side = minOf(w - 40.dp, h - 134.dp).coerceAtLeast(48.dp)
                PreviewWidgetArt(config, side, accent, albumArt)
                Spacer(Modifier.weight(1f))
                PreviewText(songTitle, 17, onBackground, FontWeight.Bold)
                if (config.layout in studioArtStyles) {
                    PreviewText(subtitle, 12, onBackground.copy(alpha = 0.85f))
                }
                Spacer(Modifier.weight(1f))
                PreviewControlsRow(accent, onAccent, container, onContainer, isPlaying, 50.dp)
            }

            // Default HERO
            else -> Column(Modifier.fillMaxSize().padding(16.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                    val artSide = minOf(h - 170.dp, w - 104.dp).coerceAtLeast(56.dp)
                    PreviewArt(config.shape, artSide, albumArt)
                    Spacer(Modifier.weight(1f))
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(container),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.round_favorite_24),
                            contentDescription = null,
                            tint = onContainer,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
                Spacer(Modifier.weight(1f))
                PreviewText(songTitle, if (h >= 260.dp) 24 else 20, onBackground, FontWeight.Bold)
                PreviewText(subtitle, 14, onBackground.copy(alpha = 0.85f))
                Spacer(Modifier.weight(1f))
                PreviewControlsRow(accent, onAccent, container, onContainer, isPlaying, if (h >= 260.dp) 60.dp else 50.dp)
            }
        }
    }
}

@Composable
private fun PreviewWidgetArt(
    config: WidgetStudioConfig,
    size: Dp,
    accent: Color,
    albumArt: Bitmap?
) {
    if (config.layout in studioArtStyles) {
        val onTap = LocalArtTap.current
        val tint = accent.toArgb()
        val artHash = albumArt?.hashCode() ?: 0
        val bitmap = remember(config.layout, tint, artHash) {
            studioStyleArt(config.layout, albumArt, tint, 420).asImageBitmap()
        }
        Image(
            bitmap = bitmap,
            contentDescription = null,
            modifier = Modifier
                .size(size)
                .clickable(onClick = onTap)
        )
    } else {
        PreviewArt(config.shape, size, albumArt)
    }
}

@Composable
private fun PreviewControlsRow(
    accent: Color,
    onAccent: Color,
    container: Color,
    onContainer: Color,
    isPlaying: Boolean,
    height: Dp
) {
    Row(
        modifier = Modifier.fillMaxWidth().height(height),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        PreviewSkipButton(container, onContainer, R.drawable.rounded_skip_previous_filled_24, Modifier.width(52.dp).fillMaxHeight())
        PreviewPlayButton(accent, onAccent, isPlaying, Modifier.weight(1f).fillMaxHeight())
        PreviewSkipButton(container, onContainer, R.drawable.rounded_skip_next_filled_24, Modifier.width(52.dp).fillMaxHeight())
    }
}

@Composable
private fun Modifier.fadeOnChange(key: String): Modifier {
    val a = remember(key) { Animatable(0f) }
    LaunchedEffect(key) { a.animateTo(1f, tween(320)) }
    return graphicsLayer {
        alpha = a.value
        scaleX = 0.94f + 0.06f * a.value
        scaleY = scaleX
    }
}

@Composable
private fun PreviewSkipButton(color: Color, tint: Color, icon: Int, modifier: Modifier) {
    Box(
        modifier = modifier.clip(CircleShape).background(color),
        contentAlignment = Alignment.Center
    ) {
        Icon(painterResource(icon), contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
    }
}

@Composable
private fun PreviewText(
    text: String,
    size: Int,
    color: Color,
    weight: FontWeight = FontWeight.Medium,
    maxLines: Int = 1
) {
    Text(
        text = text,
        fontSize = size.sp,
        lineHeight = (size + 4).sp,
        color = color,
        fontWeight = weight,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis
    )
}

@Composable
private fun PreviewArt(shape: String, size: Dp, albumArt: Bitmap?) {
    val clip = morphShape(shape)
    val onTap = LocalArtTap.current
    Box(
        modifier = Modifier
            .size(size)
            .clip(clip)
            .clickable(onClick = onTap)
            .background(Brush.linearGradient(listOf(Color(0xFFEFB8C8), Color(0xFF7D5FC2), Color(0xFF21005D)))),
        contentAlignment = Alignment.Center
    ) {
        if (albumArt != null && !albumArt.isRecycled) {
            Image(
                bitmap = albumArt.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

@Composable
private fun PreviewPlayButton(color: Color, tint: Color, isPlaying: Boolean, modifier: Modifier) {
    Box(
        modifier = modifier.clip(RoundedCornerShape(20.dp)).background(color),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            painter = painterResource(
                if (isPlaying) R.drawable.rounded_pause_filled_24 else R.drawable.rounded_play_arrow_filled_24
            ),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(26.dp)
        )
    }
}

/** Settings row that opens Widget Studio. */
@Composable
fun WidgetStudioEntryCard(onClick: () -> Unit) {
    SettingsItem(
        title = "Widget Studio",
        subtitle = "Styles, shapes, colors and live lyrics",
        leadingIcon = {
            Icon(
                painter = painterResource(R.drawable.rounded_grid_view_24),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.secondary
            )
        },
        onClick = onClick
    )
}
