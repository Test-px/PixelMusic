package com.saurav.pixelmusic.presentation.components

import android.graphics.Paint
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.zIndex
import com.saurav.pixelmusic.R
import com.saurav.pixelmusic.presentation.components.lyrics.pixelmusic.asAgslPaintShader
import com.saurav.pixelmusic.presentation.components.lyrics.pixelmusic.createAgslShader
import com.saurav.pixelmusic.presentation.components.lyrics.pixelmusic.setAgslColorUniform
import com.saurav.pixelmusic.presentation.components.lyrics.pixelmusic.setAgslUniform
import com.saurav.pixelmusic.utils.AndroidVersionCompat
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

enum class SyncSourceType {
    YOUTUBE,
    LASTFM,
    AI_MIX,
    SPOTIFY,
    SHAZAM
}

data class SourceSyncEvent(
    val id: Long,
    val source: SyncSourceType,
    val title: String,
    val subtitle: String? = null,
    val isUpload: Boolean = false
)

/**
 * Global AirDrop-inspired top-of-screen AGSL beacon for major online data syncs
 * (YouTube uploads/fetches, Last.fm mixes/searches, AI Mix generation, and imports).
 * Capped to Android 15+ (API 35+) and the online YTM edition.
 */
object SourceSyncBeacon {
    @Volatile
    var isEnabled: Boolean = true

    private val idCounter = AtomicLong(1L)
    private val hostIdCounter = AtomicLong(1L)
    private val _currentEvent = MutableStateFlow<SourceSyncEvent?>(null)
    val currentEvent: StateFlow<SourceSyncEvent?> = _currentEvent.asStateFlow()

    internal val activeHostIds = mutableStateListOf<Long>()

    @Volatile
    private var lastEmitKey: String = ""

    @Volatile
    private var lastEmitMs: Long = 0L

    internal fun allocateHostId(): Long = hostIdCounter.getAndIncrement()

    internal fun registerHost(hostId: Long) {
        if (!activeHostIds.contains(hostId)) {
            activeHostIds.add(hostId)
        }
    }

    internal fun unregisterHost(hostId: Long) {
        activeHostIds.remove(hostId)
    }

    fun emit(
        source: SyncSourceType,
        title: String,
        subtitle: String? = null,
        isUpload: Boolean = false
    ) {
        if (!AndroidVersionCompat.supportsSourceSyncAnimation || !isEnabled) return
        val cleanTitle = title.trim()
        if (cleanTitle.isEmpty()) return
        val cleanSubtitle = subtitle?.trim()?.takeIf { it.isNotEmpty() }

        val now = System.currentTimeMillis()
        val dedupeKey = "${source.name}|$cleanTitle|${cleanSubtitle.orEmpty()}|$isUpload"
        if (dedupeKey == lastEmitKey && (now - lastEmitMs) < 1200L) return
        lastEmitKey = dedupeKey
        lastEmitMs = now

        _currentEvent.value = SourceSyncEvent(
            id = idCounter.getAndIncrement(),
            source = source,
            title = cleanTitle,
            subtitle = cleanSubtitle,
            isUpload = isUpload
        )
    }

    internal fun dismissIfMatches(id: Long) {
        if (_currentEvent.value?.id == id) {
            _currentEvent.value = null
        }
    }
}

private const val AirDropTopWaveAgsl = """
uniform float2 uResolution;
uniform float uProgress;
uniform float uAlpha;
layout(color) uniform half4 uPrimaryColor;
layout(color) uniform half4 uSecondaryColor;

half4 main(float2 fragCoord) {
    float2 uv = fragCoord / max(uResolution, float2(1.0));
    float aspect = uResolution.x / max(uResolution.y, 1.0);
    float2 origin = float2(0.5, 0.0);
    float2 delta = float2((uv.x - origin.x) * aspect * 0.52, uv.y - origin.y);
    float dist = length(delta);

    // Expanding AirDrop-like energy pulse from top-center cutout
    float waveRadius = mix(0.02, 1.15, uProgress);
    float ring1 = exp(-pow((dist - waveRadius) * 7.5, 2.0));
    float ring2 = exp(-pow((dist - (waveRadius * 0.62)) * 9.0, 2.0)) * 0.65;

    // Soft top-edge radial aura
    float coreGlow = exp(-dist * 3.8) * (1.0 - smoothstep(0.55, 1.0, uProgress));
    float edgeFade = (1.0 - smoothstep(0.35, 1.0, uv.y)) * (1.0 - smoothstep(0.32, 0.50, abs(uv.x - 0.5)));

    float intensity = clamp((ring1 * 0.72 + ring2 * 0.45 + coreGlow * 0.60) * edgeFade * uAlpha, 0.0, 0.85);
    half3 color = mix(uPrimaryColor.rgb, uSecondaryColor.rgb, clamp(dist * 1.4, 0.0, 1.0));
    return half4(color * intensity, intensity);
}
"""

@Composable
fun SourceSyncBeaconHost(
    modifier: Modifier = Modifier,
    usePopup: Boolean = false
) {
    if (!AndroidVersionCompat.supportsSourceSyncAnimation) return

    val hostId = remember { SourceSyncBeacon.allocateHostId() }
    DisposableEffect(hostId) {
        SourceSyncBeacon.registerHost(hostId)
        onDispose {
            SourceSyncBeacon.unregisterHost(hostId)
        }
    }

    val isTopmostHost = SourceSyncBeacon.activeHostIds.lastOrNull() == hostId
    val activeEvent by SourceSyncBeacon.currentEvent.collectAsState()

    if (!isTopmostHost) return

    if (usePopup) {
        val current = activeEvent ?: return
        val positionProvider = remember {
            object : PopupPositionProvider {
                override fun calculatePosition(
                    anchorBounds: IntRect,
                    windowSize: IntSize,
                    layoutDirection: LayoutDirection,
                    popupContentSize: IntSize
                ): IntOffset = IntOffset(0, 0)
            }
        }
        Popup(
            popupPositionProvider = positionProvider,
            properties = PopupProperties(
                focusable = false,
                dismissOnBackPress = false,
                dismissOnClickOutside = false,
                clippingEnabled = false
            )
        ) {
            Box(
                modifier = modifier
                    .fillMaxWidth()
                    .zIndex(Float.MAX_VALUE - 1f),
                contentAlignment = Alignment.TopCenter
            ) {
                key(current.id) {
                    SourceSyncBeaconOverlay(
                        event = current,
                        onFinished = { SourceSyncBeacon.dismissIfMatches(current.id) }
                    )
                }
            }
        }
    } else {
        Box(
            modifier = modifier
                .fillMaxSize()
                .zIndex(Float.MAX_VALUE - 1f),
            contentAlignment = Alignment.TopCenter
        ) {
            val current = activeEvent
            if (current != null) {
                key(current.id) {
                    SourceSyncBeaconOverlay(
                        event = current,
                        onFinished = { SourceSyncBeacon.dismissIfMatches(current.id) }
                    )
                }
            }
        }
    }
}

@Composable
private fun SourceSyncBeaconOverlay(
    event: SourceSyncEvent,
    onFinished: () -> Unit
) {
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val colorScheme = MaterialTheme.colorScheme

    val startOffsetPx = remember(density) { with(density) { -88.dp.toPx() } }
    val offsetY = remember { Animatable(startOffsetPx) }
    val pillScale = remember { Animatable(0.72f) }
    val pillAlpha = remember { Animatable(0f) }
    val waveProgress = remember { Animatable(0f) }
    val waveAlpha = remember { Animatable(0f) }
    val checkScale = remember { Animatable(0f) }
    var isDismissing by remember { mutableStateOf(false) }

    val (accentColor, secondaryColor, badgeContainer, badgeContent) = remember(event.source, colorScheme) {
        when (event.source) {
            SyncSourceType.YOUTUBE -> Quadruple(
                colorScheme.primary,
                colorScheme.tertiary,
                colorScheme.primaryContainer,
                colorScheme.onPrimaryContainer
            )
            SyncSourceType.LASTFM -> Quadruple(
                colorScheme.error,
                colorScheme.tertiary,
                colorScheme.errorContainer,
                colorScheme.onErrorContainer
            )
            SyncSourceType.AI_MIX -> Quadruple(
                colorScheme.tertiary,
                colorScheme.primary,
                colorScheme.tertiaryContainer,
                colorScheme.onTertiaryContainer
            )
            SyncSourceType.SPOTIFY -> Quadruple(
                colorScheme.secondary,
                colorScheme.primary,
                colorScheme.secondaryContainer,
                colorScheme.onSecondaryContainer
            )
            SyncSourceType.SHAZAM -> Quadruple(
                colorScheme.primary,
                colorScheme.secondary,
                colorScheme.primaryContainer,
                colorScheme.onPrimaryContainer
            )
        }
    }

    val agslShader = remember {
        if (Build.VERSION.SDK_INT >= 35 && AndroidVersionCompat.supportsAgsl) {
            runCatching { createAgslShader(AirDropTopWaveAgsl) }.getOrNull()
        } else {
            null
        }
    }
    val nativePaint = remember { Paint().apply { isAntiAlias = true } }

    LaunchedEffect(event.id) {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        val enterJob = launch {
            launch {
                offsetY.animateTo(
                    targetValue = 0f,
                    animationSpec = spring(
                        dampingRatio = 0.68f,
                        stiffness = Spring.StiffnessMediumLow
                    )
                )
            }
            launch {
                pillScale.animateTo(
                    targetValue = 1f,
                    animationSpec = spring(
                        dampingRatio = 0.65f,
                        stiffness = Spring.StiffnessMedium
                    )
                )
            }
            launch {
                pillAlpha.animateTo(1f, tween(durationMillis = 200, easing = FastOutSlowInEasing))
            }
            launch {
                waveAlpha.animateTo(1f, tween(durationMillis = 160))
                waveProgress.animateTo(1f, tween(durationMillis = 950, easing = FastOutSlowInEasing))
                waveAlpha.animateTo(0f, tween(durationMillis = 320, easing = LinearEasing))
            }
            launch {
                delay(220L)
                checkScale.animateTo(
                    targetValue = 1f,
                    animationSpec = spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMedium)
                )
            }
        }
        enterJob.join()
        delay(1350L)
        if (!isDismissing) {
            isDismissing = true
            val exitJob = launch {
                launch {
                    offsetY.animateTo(startOffsetPx, tween(durationMillis = 260, easing = FastOutSlowInEasing))
                }
                launch {
                    pillScale.animateTo(0.84f, tween(durationMillis = 240, easing = FastOutSlowInEasing))
                }
                launch {
                    pillAlpha.animateTo(0f, tween(durationMillis = 210, easing = LinearEasing))
                }
            }
            exitJob.join()
            onFinished()
        }
    }

    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = Alignment.TopCenter
    ) {
        if (agslShader != null && waveAlpha.value > 0.01f) {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(152.dp)
            ) {
                agslShader.setAgslUniform("uResolution", size.width, size.height)
                agslShader.setAgslUniform("uProgress", waveProgress.value)
                agslShader.setAgslUniform("uAlpha", waveAlpha.value)
                agslShader.setAgslColorUniform("uPrimaryColor", accentColor.toArgb())
                agslShader.setAgslColorUniform("uSecondaryColor", secondaryColor.toArgb())
                nativePaint.shader = agslShader.asAgslPaintShader()
                drawIntoCanvas { canvas ->
                    canvas.nativeCanvas.drawRect(0f, 0f, size.width, size.height, nativePaint)
                }
            }
        }

        Surface(
            modifier = Modifier
                .statusBarsPadding()
                .padding(top = 8.dp, start = 16.dp, end = 16.dp)
                .widthIn(min = 180.dp, max = 340.dp)
                .graphicsLayer {
                    translationY = offsetY.value
                    scaleX = pillScale.value
                    scaleY = pillScale.value
                    alpha = pillAlpha.value
                },
            shape = CircleShape,
            color = colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
            shadowElevation = 10.dp
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    modifier = Modifier.size(30.dp),
                    shape = CircleShape,
                    color = badgeContainer
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        val iconRes = when {
                            event.isUpload -> R.drawable.rounded_playlist_add_24
                            event.source == SyncSourceType.AI_MIX -> R.drawable.rounded_auto_awesome_24
                            event.source == SyncSourceType.LASTFM -> R.drawable.rounded_trending_up_24
                            event.source == SyncSourceType.YOUTUBE -> R.drawable.rounded_play_circle_24
                            else -> R.drawable.rounded_music_note_24
                        }
                        Icon(
                            painter = painterResource(iconRes),
                            contentDescription = null,
                            tint = badgeContent,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f, fill = false),
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = event.title,
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!event.subtitle.isNullOrBlank()) {
                        Text(
                            text = event.subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier
                        .size(18.dp)
                        .graphicsLayer {
                            scaleX = checkScale.value
                            scaleY = checkScale.value
                            alpha = checkScale.value
                        }
                )
            }
        }
    }
}

private data class Quadruple<A, B, C, D>(
    val first: A,
    val second: B,
    val third: C,
    val fourth: D
)
