package com.saurav.pixelmusic.audiolab

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.saurav.pixelmusic.data.preferences.dataStore
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

// Audio Pass & USB DAC preferences
val PreferUsbDacKey = booleanPreferencesKey("preferUsbDac")
val UsbPassthroughKey = booleanPreferencesKey("usbDacPassthrough")
val HiResOutputKey = booleanPreferencesKey("hiResFloatOutput")
val HiFiResamplerKey = booleanPreferencesKey("hiFiResampler")
val AudioPassModeKey = stringPreferencesKey("audioPassMode")
val AudioPassFixedVolumeKey = booleanPreferencesKey("audioPassFixedVolume")
val UsbDriverKey = stringPreferencesKey("usbDriver")
val AudioPassEveryRateKey = booleanPreferencesKey("audioPassEveryRate")
val AudioPassRestoreKey = stringPreferencesKey("audioPassRestore")
val SignalPathKey = booleanPreferencesKey("signalPath")

// CrossMix & Transition preferences
val CrossfadeEnabledKey = booleanPreferencesKey("crossfadeEnabled")
val CrossfadeDurationKey = floatPreferencesKey("crossfadeDuration")
val CrossfadeGaplessKey = booleanPreferencesKey("crossfadeGapless")
val CrossmixModeKey = stringPreferencesKey("crossmixMode")
val CrossmixDefaultMovedKey = booleanPreferencesKey("crossmixDefaultMoved")
val CrossmixLengthKey = stringPreferencesKey("crossmixLength")
val CrossmixTempoMatchKey = stringPreferencesKey("crossmixTempoMatch")
val CrossmixStyleKey = stringPreferencesKey("crossmixStyle")
const val CrossmixStyleAuto = "AUTO"
val CrossmixStuntsKey = booleanPreferencesKey("crossmixStunts")
val CrossmixAlwaysMixKey = booleanPreferencesKey("crossmixAlwaysMix")
val CrossmixStartLatencyKey = floatPreferencesKey("crossmixStartLatencyMs")
val CrossmixTestToolsKey = booleanPreferencesKey("crossmixTestTools")

// Transport fades & skip-blend preferences
val TransportFadeEnabledKey = booleanPreferencesKey("transportFadeEnabled")
val TransportFadeSecondsKey = floatPreferencesKey("transportFadeSeconds")
val TransportEffectKey = stringPreferencesKey("transportEffect")
val SkipBlendKey = booleanPreferencesKey("skipBlend")
val SkipBlendAheadKey = intPreferencesKey("skipBlendAhead")
const val SkipBlendAheadMax = 4

const val TransportFadeDefaultSeconds = 2f
const val TransportFadeMinSeconds = 0.5f
const val TransportFadeMaxSeconds = 10f

// Audio Lab / playback blockers
val AudioNormalizationKey = booleanPreferencesKey("audioNormalization")
val SkipSilenceKey = booleanPreferencesKey("skipSilence")
val MusicHapticsEnabledKey = booleanPreferencesKey("musicHapticsEnabled")
val MusicHapticsSensitivityKey = stringPreferencesKey("musicHapticsSensitivity")
val HapticFocusKey = stringPreferencesKey("hapticFocus")

enum class AudioPassMode(val minSdk: Int) {
    NATIVE(24),
    SONG_RATE(34),
    BIT_PERFECT(34),
    DIRECT_USB(24),
    EXCLUSIVE_USB(27),
    EXCLUSIVE_DAC(27),
    ;

    val exclusive: Boolean get() = this != SONG_RATE

    companion object {
        val Default: AudioPassMode
            get() = if (Build.VERSION.SDK_INT >= 34) SONG_RATE else DIRECT_USB
    }
}

enum class CrossmixMode {
    AUTO_CROSSFADE,
    OFF,
    MANUAL_CROSSFADE,
    CROSSMIX,
}

val DefaultTransitionMode = CrossmixMode.CROSSMIX

fun transitionModeOf(prefs: Preferences): CrossmixMode =
    prefs[CrossmixModeKey]?.let { saved -> runCatching { CrossmixMode.valueOf(saved) }.getOrNull() }
        ?: if (prefs[CrossfadeEnabledKey] == true) CrossmixMode.MANUAL_CROSSFADE else DefaultTransitionMode

enum class CrossmixLength(val scale: Float) {
    SHORT(0.6f),
    MEDIUM(1f),
    LONG(1.5f),
}

enum class CrossmixTempoMatch(val maxSpeedUp: Float) {
    OFF(0.006f),
    GENTLE(0.04f),
    FULL(0.10f),
}

enum class TransportEffect(val label: String) {
    OFF("None"),
    ECHO("Echo"),
    REWIND("Rewind"),
    TAPE_STOP("Tape stop"),
    FAR_AWAY("Fade to far"),
    REVERB("Reverb wash"),
    FILTER("Filter sweep"),
}

enum class HapticFocus {
    BALANCE,
    BASS,
    VOCAL,
    VIBE,
}

enum class HapticSensitivity {
    HIGH,
    MEDIUM,
    LOW,
}

inline fun <reified T : Enum<T>> String?.toEnum(defaultValue: T): T =
    if (this == null) defaultValue else runCatching { enumValueOf<T>(this) }.getOrDefault(defaultValue)

@Composable
fun <T> rememberPreference(
    key: Preferences.Key<T>,
    defaultValue: T,
): Pair<T, (T) -> Unit> {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state: State<T> = remember(key, defaultValue) {
        context.dataStore.data.map { it[key] ?: defaultValue }
    }.collectAsState(initial = defaultValue)
    return state.value to { newValue ->
        scope.launch {
            context.dataStore.edit { it[key] = newValue }
        }
    }
}

@Composable
inline fun <reified T : Enum<T>> rememberEnumPreference(
    key: Preferences.Key<String>,
    defaultValue: T,
): Pair<T, (T) -> Unit> {
    val (raw, setRaw) = rememberPreference(key, defaultValue.name)
    val value = raw.toEnum(defaultValue)
    return value to { newValue -> setRaw(newValue.name) }
}
