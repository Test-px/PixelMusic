package com.saurav.pixelmusic.presentation.components

import android.graphics.Paint
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.zIndex
import com.saurav.pixelmusic.presentation.components.lyrics.pixelmusic.asAgslPaintShader
import com.saurav.pixelmusic.presentation.components.lyrics.pixelmusic.createAgslShader
import com.saurav.pixelmusic.presentation.components.lyrics.pixelmusic.setAgslColorUniform
import com.saurav.pixelmusic.presentation.components.lyrics.pixelmusic.setAgslUniform
import com.saurav.pixelmusic.utils.AndroidVersionCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
        isUpload: Boolean = false,
        force: Boolean = false
    ) {
        if (!AndroidVersionCompat.supportsSourceSyncAnimation || !isEnabled) return
        val cleanTitle = title.trim()
        if (cleanTitle.isEmpty()) return
        val cleanSubtitle = subtitle?.trim()?.takeIf { it.isNotEmpty() }

        val now = System.currentTimeMillis()
        val dedupeKey = "${source.name}|$cleanTitle|${cleanSubtitle.orEmpty()}|$isUpload"
        if (!force && dedupeKey == lastEmitKey && (now - lastEmitMs) < 1200L) return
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
uniform float uReverse;
layout(color) uniform half4 uColor;

float waveBand(float dist, float radius, float width) {
    float d = (dist - radius) / width;
    return exp(-d * d);
}

half4 main(float2 fragCoord) {
    float2 uv = fragCoord / max(uResolution, float2(1.0));
    float aspect = uResolution.x / max(uResolution.y, 1.0);
    float2 origin = float2(0.5, 0.0);

    // Wide elliptical projection so the pulse spans generously across the top of the screen
    float2 delta = float2((uv.x - origin.x) * aspect * 0.42, uv.y - origin.y);
    float dist = length(delta);

    // Directional flow:
    // Download (uReverse == 0): flows outward from just below the camera cutout into the screen
    // Upload   (uReverse == 1): flows inward from the screen back up into the camera cutout
    float dir = mix(uProgress, 1.0 - uProgress, step(0.5, uReverse));

    // Three staggered, overlapping continuous wavefronts starting already clear of the cutout
    float r1 = mix(0.14, 1.32, dir);
    float r2 = mix(-0.08, 1.06, dir);
    float r3 = mix(-0.30, 0.80, dir);

    float w1 = waveBand(dist, r1, 0.13) * 0.88;
    float w2 = waveBand(dist, r2, 0.14) * 0.66;
    float w3 = waveBand(dist, r3, 0.15) * 0.44;

    // Smooth cutout crown glow that peaks at start (download) or end (upload)
    float crownPulse = mix(1.0 - smoothstep(0.0, 0.72, uProgress), smoothstep(0.28, 0.96, uProgress), step(0.5, uReverse));
    float crown = exp(-dist * 4.5) * crownPulse * 0.58;

    // Immediate entrance (no idle delay) + silky tail fade
    float envelope = smoothstep(0.0, 0.03, uProgress) * (1.0 - smoothstep(0.76, 1.0, uProgress));
    float spatialMask = (1.0 - smoothstep(0.52, 1.0, uv.y)) * (1.0 - smoothstep(0.38, 0.50, abs(uv.x - 0.5)));

    float waveSum = w1 + w2 + w3;
    float intensity = clamp((waveSum + crown) * envelope * spatialMask, 0.0, 0.88);

    // Clean single-hue Material You luminous glow with a subtle white specular core on wave crests
    half3 crestColor = mix(uColor.rgb, half3(1.0), clamp(waveSum * 0.35, 0.0, 0.42));
    return half4(crestColor * intensity, intensity);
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
    val haptic = LocalHapticFeedback.current
    val primaryColor = MaterialTheme.colorScheme.primary
    val progress = remember { Animatable(0f) }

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
        progress.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 1350, easing = LinearEasing)
        )
        onFinished()
    }

    if (agslShader != null) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(300.dp)
        ) {
            agslShader.setAgslUniform("uResolution", size.width, size.height)
            agslShader.setAgslUniform("uProgress", progress.value)
            agslShader.setAgslUniform("uReverse", if (event.isUpload) 1f else 0f)
            agslShader.setAgslColorUniform("uColor", primaryColor.toArgb())
            nativePaint.shader = agslShader.asAgslPaintShader()
            drawIntoCanvas { canvas ->
                canvas.nativeCanvas.drawRect(0f, 0f, size.width, size.height, nativePaint)
            }
        }
    }
}
