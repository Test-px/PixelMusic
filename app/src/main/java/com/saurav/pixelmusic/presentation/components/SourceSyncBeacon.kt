package com.saurav.pixelmusic.presentation.components

import android.graphics.Paint
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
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
import com.saurav.pixelmusic.presentation.components.lyrics.pixelmusic.agslRenderEffect
import com.saurav.pixelmusic.presentation.components.lyrics.pixelmusic.asAgslPaintShader
import com.saurav.pixelmusic.presentation.components.lyrics.pixelmusic.createAgslShader
import com.saurav.pixelmusic.presentation.components.lyrics.pixelmusic.setAgslColorUniform
import com.saurav.pixelmusic.presentation.components.lyrics.pixelmusic.setAgslUniform
import com.saurav.pixelmusic.utils.AndroidVersionCompat
import kotlinx.coroutines.coroutineScope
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
 * Global iOS AirDrop / NameDrop-inspired top-of-screen AGSL beacon for major online data syncs
 * (YouTube uploads/fetches, Last.fm mixes/searches, AI Mix generation, and imports).
 * Combines:
 * 1. Full-screen AGSL RuntimeShader RenderEffect (liquid shockwave refraction + RGB chromatic aberration).
 * 2. Top-center bezel AGSL aurora crown glow (multi-layered radial light dispersion with dithering).
 * 3. Spring-driven screen bulge/lift via graphicsLayer.
 * 4. Synchronized haptic feedback pulse.
 */
object SourceSyncBeacon {
    @Volatile
    var isEnabled: Boolean = true

    private val idCounter = AtomicLong(1L)
    private val hostIdCounter = AtomicLong(1L)
    private val _currentEvent = MutableStateFlow<SourceSyncEvent?>(null)
    val currentEvent: StateFlow<SourceSyncEvent?> = _currentEvent.asStateFlow()

    internal val activeHostIds = mutableStateListOf<Long>()

    // Live frame-by-frame animation state read inside graphicsLayer (draw/layer phase only, zero recomposition).
    internal var liveEventId by mutableLongStateOf(0L)
    internal var liveActive by mutableStateOf(false)
    internal var liveProgress by mutableFloatStateOf(0f)
    internal var liveIsUpload by mutableStateOf(false)
    internal var liveContentScale by mutableFloatStateOf(1f)
    internal var liveContentTranslationYDp by mutableFloatStateOf(0f)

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

    internal fun beginLiveState(event: SourceSyncEvent) {
        liveEventId = event.id
        liveIsUpload = event.isUpload
        liveProgress = 0f
        liveContentScale = 1f
        liveContentTranslationYDp = 0f
        liveActive = true
    }

    internal fun resetLiveStateIfMatches(eventId: Long) {
        if (liveEventId == eventId) {
            liveActive = false
            liveProgress = 0f
            liveContentScale = 1f
            liveContentTranslationYDp = 0f
        }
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
        resetLiveStateIfMatches(id)
        if (_currentEvent.value?.id == id) {
            _currentEvent.value = null
        }
    }
}

/**
 * Layer 1: Full-screen AGSL RuntimeShader RenderEffect.
 * Samples the live underlying Compose UI and applies a liquid-edged semicircular shockwave
 * originating from the top-center bezel (0.5, 0.0) with optical RGB chromatic aberration
 * (cyan/blue outer dispersion, magenta/violet inner fringe) and radial lens bulge.
 */
private const val AirDropShockwaveRenderAgsl = """
uniform shader composable;
uniform float2 iResolution;
uniform float iTime;
uniform float iReverse;
layout(color) uniform half4 iTint;

half4 main(float2 fragCoord) {
    float2 res = max(iResolution, float2(1.0));
    float2 uv = fragCoord / res;
    float aspect = res.x / res.y;

    // Exact top-center bezel origin (0.5, 0.0)
    float2 center = float2(0.5, 0.0);
    float2 diff = uv - center;
    float2 scaledDiff = float2(diff.x * aspect, diff.y);
    float dist = length(scaledDiff);
    float angle = atan(scaledDiff.y, scaledDiff.x);

    // Organic fluid edge warping so the shockwave stretches like liquid glass
    float liquidWarp = (
        sin(angle * 3.0 + iTime * 4.5) * 0.014 +
        sin(angle * 5.0 - iTime * 3.2) * 0.008 +
        cos(angle * 2.0 + iTime * 2.6) * 0.006
    ) * smoothstep(0.0, 0.16, dist);
    float organicDist = dist + liquidWarp;

    // Download (iReverse == 0): expands outward from top bezel into screen
    // Upload   (iReverse == 1): converges inward from screen back into top bezel
    float flow = mix(iTime, 1.0 - iTime, step(0.5, iReverse));

    // Primary leading shockwave + subtle trailing harmonic ripple
    float radius = flow * 1.48;
    float band = smoothstep(radius - 0.18, radius, organicDist)
               - smoothstep(radius, radius + 0.09, organicDist);

    float radius2 = max(0.0, radius - 0.22);
    float band2 = (smoothstep(radius2 - 0.12, radius2, organicDist)
                 - smoothstep(radius2, radius2 + 0.07, organicDist)) * 0.40;

    // Smooth entry and silky tail decay
    float env = smoothstep(0.0, 0.06, iTime) * (1.0 - smoothstep(0.72, 1.0, iTime));

    // Radial displacement vector in aspect-corrected UV space
    float2 dir = normalize(scaledDiff + float2(0.0, 0.0001));
    float2 uvDir = float2(dir.x / max(aspect, 0.001), dir.y);

    float waveDisp = (band + band2 * 0.55) * 0.036 * env;
    // Gentle magnifying lens bulge just behind the wavefront
    float wakeBulge = smoothstep(radius, radius - 0.26, organicDist)
                    * (1.0 - smoothstep(radius - 0.26, radius - 0.56, organicDist))
                    * 0.011 * env;

    // Chromatic aberration: sample R, G, B at staggered refractive offsets
    float2 uvR = clamp(uv - uvDir * (waveDisp * 1.38 + wakeBulge), float2(0.0), float2(1.0));
    float2 uvG = clamp(uv - uvDir * (waveDisp * 1.00 + wakeBulge), float2(0.0), float2(1.0));
    float2 uvB = clamp(uv - uvDir * (waveDisp * 0.62 + wakeBulge), float2(0.0), float2(1.0));

    half r = composable.eval(uvR * res).r;
    half g = composable.eval(uvG * res).g;
    half b = composable.eval(uvB * res).b;
    half a = composable.eval(uv * res).a;

    // Refractive prism light splitting along leading (cyan/ice) and trailing (violet/magenta) edges
    float leadFringe = smoothstep(radius - 0.02, radius + 0.025, organicDist)
                     * (1.0 - smoothstep(radius + 0.025, radius + 0.095, organicDist));
    float trailFringe = smoothstep(radius - 0.16, radius - 0.045, organicDist)
                      * (1.0 - smoothstep(radius - 0.045, radius + 0.015, organicDist));

    half3 cyanFringe = half3(0.54, 0.91, 1.0) * half(leadFringe * 0.42);
    half3 magentaFringe = half3(0.84, 0.58, 1.0) * half(trailFringe * 0.26);
    half3 coreGlow = mix(half3(0.84, 0.93, 1.0), iTint.rgb, half(0.24)) * half((band * 0.44 + band2 * 0.18));

    half3 rgb = clamp(half3(r, g, b) + (cyanFringe + magentaFringe + coreGlow) * half(env), half3(0.0), half3(1.0));
    return half4(rgb, a);
}
"""

/**
 * Layer 2: Top-edge aurora glow AGSL shader.
 * Renders smooth, multi-layered radial light dispersion with subtle organic shimmer
 * and 8-bit dithering (zero banding) anchored to the exact top-center bezel.
 */
private const val AirDropTopAuroraAgsl = """
uniform float2 uResolution;
uniform float uProgress;
uniform float uReverse;
layout(color) uniform half4 uColor;

float hash12(float2 p) {
    float3 p3 = fract(float3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}

half4 main(float2 fragCoord) {
    float2 res = max(uResolution, float2(1.0));
    float2 uv = fragCoord / res;
    float aspect = res.x / res.y;
    float2 origin = float2(0.5, 0.0);

    // Wide elliptical dome spanning cleanly across the top bezel
    float2 delta = float2((uv.x - origin.x) * aspect * 0.48, uv.y - origin.y);
    float dist = length(delta);
    float angle = atan(delta.y, delta.x);

    // Subtle living aurora shimmer
    float shimmer = 0.045 * sin(angle * 4.0 + uProgress * 6.0)
                  + 0.025 * cos(angle * 7.0 - uProgress * 4.2);
    float d = max(0.0, dist + shimmer * smoothstep(0.0, 0.25, dist));

    float isUpload = step(0.5, uReverse);
    // Download blooms immediately at bezel and melts out; upload gathers and peaks at bezel
    float crownCurve = mix(
        smoothstep(0.0, 0.14, uProgress) * (1.0 - smoothstep(0.32, 0.92, uProgress)),
        smoothstep(0.18, 0.78, uProgress) * (1.0 - smoothstep(0.84, 1.0, uProgress)),
        isUpload
    );

    // Three layered radial fields: white-hot core, cyan-blue halo, soft magenta/accent outer aurora
    float core = exp(-d * 9.5) * 0.95;
    float innerHalo = exp(-d * 4.4) * 0.72;
    float outerAurora = exp(-d * 2.2) * 0.48;

    // Chromatic rim wave detaching from the top bezel
    float flow = mix(uProgress, 1.0 - uProgress, isUpload);
    float rimR = mix(0.06, 1.18, flow);
    float rim = exp(-pow((d - rimR) / 0.11, 2.0)) * 0.52;

    float edgeFade = (1.0 - smoothstep(0.55, 1.0, uv.y)) * (1.0 - smoothstep(0.40, 0.50, abs(uv.x - 0.5)));
    float env = smoothstep(0.0, 0.05, uProgress) * (1.0 - smoothstep(0.78, 1.0, uProgress));

    half3 whiteCore = half3(1.0, 1.0, 1.0);
    half3 cyanTone = half3(0.52, 0.90, 1.0);
    half3 violetTone = mix(half3(0.76, 0.56, 1.0), uColor.rgb, half(0.42));

    half3 auroraColor = whiteCore * half(core * crownCurve)
                      + cyanTone * half((innerHalo * crownCurve + rim * 0.65))
                      + violetTone * half((outerAurora * crownCurve + rim * 0.45));

    float alpha = clamp((core * 0.75 + innerHalo * 0.55 + outerAurora * 0.35) * crownCurve + rim * 0.45, 0.0, 0.88);
    alpha *= edgeFade * env;

    // Subtle dither to eliminate gradient banding on OLED displays
    float dither = (hash12(fragCoord) - 0.5) / 255.0;
    half3 finalRgb = clamp(auroraColor * half(edgeFade * env) + half3(dither), half3(0.0), half3(1.0));
    return half4(finalRgb, half(clamp(alpha, 0.0, 1.0)));
}
"""

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun createComposeAgslRenderEffect(
    shader: Any,
    inputName: String
): RenderEffect = agslRenderEffect(shader, inputName).asComposeRenderEffect()

/**
 * Applies the iOS AirDrop / NameDrop full-screen refractive shockwave RenderEffect
 * and spring-driven content bulge/lift to the root UI container.
 * Updates uniforms strictly inside graphicsLayer so Compose skips recomposition.
 */
fun Modifier.sourceSyncAirDropEffect(): Modifier = composed {
    if (!AndroidVersionCompat.supportsSourceSyncAnimation) return@composed this

    val primaryColor = MaterialTheme.colorScheme.primary
    val shockwaveShader = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && AndroidVersionCompat.supportsAgsl) {
            runCatching { createAgslShader(AirDropShockwaveRenderAgsl) }.getOrNull()
        } else {
            null
        }
    }

    this.graphicsLayer {
        if (!SourceSyncBeacon.liveActive) {
            renderEffect = null
            scaleX = 1f
            scaleY = 1f
            translationY = 0f
            return@graphicsLayer
        }

        val progress = SourceSyncBeacon.liveProgress.coerceIn(0f, 1f)
        val isUpload = SourceSyncBeacon.liveIsUpload
        val contentScale = SourceSyncBeacon.liveContentScale
        val contentTranslateY = SourceSyncBeacon.liveContentTranslationYDp.dp.toPx()

        transformOrigin = TransformOrigin(0.5f, 0.12f)
        scaleX = contentScale
        scaleY = contentScale
        translationY = contentTranslateY

        if (
            shockwaveShader != null &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            size.width > 1f &&
            size.height > 1f &&
            progress > 0.001f &&
            progress < 0.999f
        ) {
            shockwaveShader.setAgslUniform("iResolution", size.width, size.height)
            shockwaveShader.setAgslUniform("iTime", progress)
            shockwaveShader.setAgslUniform("iReverse", if (isUpload) 1f else 0f)
            shockwaveShader.setAgslColorUniform("iTint", primaryColor.toArgb())
            renderEffect = createComposeAgslRenderEffect(shockwaveShader, "composable")
        } else {
            renderEffect = null
        }
    }
}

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
    val scaleAnim = remember { Animatable(1f) }
    val translationYAnim = remember { Animatable(0f) }

    val auroraShader = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && AndroidVersionCompat.supportsAgsl) {
            runCatching { createAgslShader(AirDropTopAuroraAgsl) }.getOrNull()
        } else {
            null
        }
    }
    val nativePaint = remember { Paint().apply { isAntiAlias = true } }

    DisposableEffect(event.id) {
        onDispose {
            SourceSyncBeacon.resetLiveStateIfMatches(event.id)
        }
    }

    LaunchedEffect(event.id) {
        SourceSyncBeacon.beginLiveState(event)

        coroutineScope {
            // 1. Primary refractive shockwave + top-edge aurora timeline
            launch {
                progress.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(
                        durationMillis = 1000,
                        easing = FastOutSlowInEasing
                    )
                ) {
                    SourceSyncBeacon.liveProgress = value
                }
            }

            // 2. Spring-driven screen bulge & lift (damped spring physics)
            launch {
                if (event.isUpload) {
                    // Pull screen subtly upward toward the top bezel, then spring back with a crisp pop
                    scaleAnim.animateTo(
                        targetValue = 0.972f,
                        animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing)
                    ) {
                        SourceSyncBeacon.liveContentScale = value
                    }
                    scaleAnim.animateTo(
                        targetValue = 1f,
                        animationSpec = spring(dampingRatio = 0.65f, stiffness = 300f)
                    ) {
                        SourceSyncBeacon.liveContentScale = value
                    }
                } else {
                    // Brief outward bulge as the incoming wave washes over the UI, then damped spring return
                    scaleAnim.animateTo(
                        targetValue = 1.026f,
                        animationSpec = tween(durationMillis = 160, easing = FastOutSlowInEasing)
                    ) {
                        SourceSyncBeacon.liveContentScale = value
                    }
                    scaleAnim.animateTo(
                        targetValue = 1f,
                        animationSpec = spring(dampingRatio = 0.62f, stiffness = 280f)
                    ) {
                        SourceSyncBeacon.liveContentScale = value
                    }
                }
            }

            launch {
                if (event.isUpload) {
                    translationYAnim.animateTo(
                        targetValue = -14f,
                        animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing)
                    ) {
                        SourceSyncBeacon.liveContentTranslationYDp = value
                    }
                    translationYAnim.animateTo(
                        targetValue = 0f,
                        animationSpec = spring(dampingRatio = 0.65f, stiffness = 300f)
                    ) {
                        SourceSyncBeacon.liveContentTranslationYDp = value
                    }
                } else {
                    translationYAnim.animateTo(
                        targetValue = 10f,
                        animationSpec = tween(durationMillis = 160, easing = FastOutSlowInEasing)
                    ) {
                        SourceSyncBeacon.liveContentTranslationYDp = value
                    }
                    translationYAnim.animateTo(
                        targetValue = 0f,
                        animationSpec = spring(dampingRatio = 0.62f, stiffness = 280f)
                    ) {
                        SourceSyncBeacon.liveContentTranslationYDp = value
                    }
                }
            }

            // 3. Synchronized haptic pulse matching the wave peak
            launch {
                if (event.isUpload) {
                    delay(70L)
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    delay(170L)
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    delay(260L)
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                } else {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    delay(115L)
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                }
            }
        }

        onFinished()
    }

    if (auroraShader != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(340.dp)
        ) {
            auroraShader.setAgslUniform("uResolution", size.width, size.height)
            auroraShader.setAgslUniform("uProgress", progress.value)
            auroraShader.setAgslUniform("uReverse", if (event.isUpload) 1f else 0f)
            auroraShader.setAgslColorUniform("uColor", primaryColor.toArgb())
            nativePaint.shader = auroraShader.asAgslPaintShader()
            drawIntoCanvas { canvas ->
                canvas.nativeCanvas.drawRect(0f, 0f, size.width, size.height, nativePaint)
            }
        }
    } else {
        // Radial gradient pulse fallback for devices without AGSL RuntimeShader support
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(280.dp)
        ) {
            val t = progress.value
            val flow = if (event.isUpload) 1f - t else t
            val alpha = ((1f - t) * (t * 6f).coerceAtMost(1f)).coerceIn(0f, 0.72f)
            val radius = (size.width * (0.25f + flow * 0.95f)).coerceAtLeast(1f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color.White.copy(alpha = alpha * 0.9f),
                        Color(0xFF85E6FF).copy(alpha = alpha * 0.55f),
                        primaryColor.copy(alpha = alpha * 0.25f),
                        Color.Transparent
                    ),
                    center = Offset(size.width * 0.5f, 0f),
                    radius = radius
                ),
                radius = radius,
                center = Offset(size.width * 0.5f, 0f)
            )
        }
    }
}
