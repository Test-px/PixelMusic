package com.saurav.pixelmusic.presentation.components.player.info

import android.content.Context
import android.database.ContentObserver
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import com.saurav.pixelmusic.R
import com.saurav.pixelmusic.audiolab.AudioLabStore
import com.saurav.pixelmusic.audiolab.AudioNormalizationKey
import com.saurav.pixelmusic.audiolab.AudioOutputs
import com.saurav.pixelmusic.audiolab.CrossmixMode
import com.saurav.pixelmusic.audiolab.CrossmixModeKey
import com.saurav.pixelmusic.audiolab.MusicHapticsEnabledKey
import com.saurav.pixelmusic.audiolab.SkipSilenceKey
import com.saurav.pixelmusic.audiolab.audio.StreamDetails
import com.saurav.pixelmusic.audiolab.audio.StreamFacts
import com.saurav.pixelmusic.audiolab.audio.UsbDacReader
import com.saurav.pixelmusic.audiolab.audio.pass.AudioPassController
import com.saurav.pixelmusic.audiolab.rememberPreference
import com.saurav.pixelmusic.audiolab.toEnum
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

internal val LosslessCodecs = setOf("FLAC", "ALAC", "PCM", "WAV", "AIFF", "DSD")

internal data class AudioEffectsSummary(
    val equalizerBands: Int? = null,
    val spatial: Boolean = false,
    val mono: Boolean = false,
    val reverb: Boolean = false,
    val loudness: Boolean = false,
    val volumeCurve: Boolean = false,
    val transitions: String? = null,
    val skipSilence: Boolean = false,
    val haptics: Boolean = false,
    val normalize: Boolean = false,
    val speed: Float = 1f,
    val pitch: Float = 1f,
)

internal data class MixerInfo(
    val bitPerfect: Boolean = false,
    val sampleRate: Int? = null,
)

internal data class StatsInput(
    val details: StreamDetails,
    val effects: AudioEffectsSummary,
    val facts: StreamFacts? = null,
    val youtubeFormat: StreamFacts? = null,
    val device: AudioOutputs.Device? = null,
    val mixer: MixerInfo? = null,
    val passthrough: Pair<String, String>? = null,
    val decoderName: String? = null,
    val decoderHardware: Boolean? = null,
    val decoderInitMs: Long? = null,
    val outputSampleRate: Int? = null,
    val underruns: Int = 0,
    val bufferMs: Int? = null,
    val playerVolume: Float = 1f,
    val castingTo: String? = null,
    val bitrateBps: Int? = null,
    val fileSizeBytes: Long? = null,
)

internal fun Context.t(@StringRes id: Int, vararg args: Any): String =
    if (args.isEmpty()) getString(id) else getString(id, *args)

internal fun kHz(rate: Int): String =
    if (rate % 1000 == 0) "${rate / 1000} kHz" else String.format(Locale.US, "%.1f kHz", rate / 1000.0)

internal fun mixerOutRate(input: StatsInput): Int? = input.mixer?.sampleRate ?: input.outputSampleRate

internal fun effectsChain(c: Context, e: AudioEffectsSummary): List<String> = buildList {
    if (e.equalizerBands != null) add(c.t(R.string.lab_equalizer))
    if (e.spatial) add(c.t(R.string.lab_effect_spatial))
    if (e.mono) add(c.t(R.string.lab_effect_mono))
    if (e.reverb) add(c.t(R.string.lab_effect_reverb))
    if (e.loudness) add(c.t(R.string.lab_effect_loudness))
    if (e.volumeCurve) add(c.t(R.string.lab_effect_volume))
    if (e.transitions != null) add(e.transitions)
    if (e.skipSilence) add(c.t(R.string.audiopass_blocker_silence))
    if (e.haptics) add(c.t(R.string.audiopass_blocker_haptics))
}

internal fun deviceName(c: Context, device: AudioOutputs.Device): String =
    device.name.takeIf { it.isNotBlank() } ?: routeName(c, device.kind)

internal fun routeName(c: Context, kind: AudioOutputs.Kind): String = when (kind) {
    AudioOutputs.Kind.USB -> c.t(R.string.audiopass_kind_usb)
    AudioOutputs.Kind.BLUETOOTH -> c.t(R.string.audiopass_status_bluetooth)
    AudioOutputs.Kind.WIRED -> c.t(R.string.audiopass_value_jack)
    AudioOutputs.Kind.HDMI -> c.t(R.string.stage_output_hdmi)
    AudioOutputs.Kind.PHONE -> c.t(R.string.audiopass_status_none)
}

internal fun pcmName(c: Context, encoding: Int): String = when (encoding) {
    C.ENCODING_PCM_16BIT -> c.t(R.string.signal_pcm_16)
    C.ENCODING_PCM_24BIT -> c.t(R.string.signal_pcm_24)
    C.ENCODING_PCM_32BIT -> c.t(R.string.signal_pcm_32)
    C.ENCODING_PCM_FLOAT -> c.t(R.string.signal_pcm_float)
    else -> c.t(R.string.signal_pcm_other)
}

internal fun channelName(c: Context, channels: Int): String = when (channels) {
    1 -> c.t(R.string.signal_channels_mono)
    2 -> c.t(R.string.signal_channels_stereo)
    6 -> c.t(R.string.signal_channels_51)
    8 -> c.t(R.string.signal_channels_71)
    else -> c.t(R.string.signal_channels_n, channels)
}

internal fun bitrateLine(c: Context, input: StatsInput): Pair<String, String>? =
    input.bitrateBps?.takeIf { it > 0 }?.let { bps ->
        c.t(R.string.pc_stat_bitrate) to "${bps / 1000} kbps"
    }

internal fun fileSizeOf(input: StatsInput): Long? = input.fileSizeBytes?.takeIf { it > 0L }

internal fun megabytes(bytes: Long): String =
    String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))

internal fun mixerLine(c: Context, input: StatsInput): Pair<String, String>? =
    mixerOutRate(input)?.let { rate ->
        c.t(R.string.audiopass_info_mixer) to kHz(rate)
    }

internal fun audioTrackLine(c: Context, details: StreamDetails): Pair<String, String>? {
    val enc = details.decodedEncoding.takeIf { it != C.ENCODING_INVALID } ?: return null
    val rate = details.decodedSampleRate ?: details.sampleRate ?: return null
    return c.t(R.string.signal_line_stream) to "${kHz(rate)} · ${pcmName(c, enc)}"
}

@Composable
internal fun rememberMusicVolume(listening: Boolean = true): Float {
    val context = LocalContext.current
    val audioManager = remember(context) { context.getSystemService(AudioManager::class.java) }
    fun readVolume(): Float {
        if (audioManager == null) return 1f
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        return (audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max).coerceIn(0f, 1f)
    }
    var volume by remember { mutableFloatStateOf(readVolume()) }
    DisposableEffect(context, listening) {
        if (!listening) return@DisposableEffect onDispose {}
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                volume = readVolume()
            }
        }
        runCatching {
            context.contentResolver.registerContentObserver(Settings.System.CONTENT_URI, true, observer)
        }
        onDispose {
            runCatching { context.contentResolver.unregisterContentObserver(observer) }
        }
    }
    return volume
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
internal fun rememberPassFacts(controller: AudioPassController): PassFacts {
    val status by controller.audioPass.status.collectAsState()
    val dacVolume by controller.audioPass.dacVolume.collectAsState()
    val androidVolume = rememberMusicVolume(listening = true)
    return remember(status, dacVolume, androidVolume) {
        PassFacts(
            status = status,
            androidVolume = androidVolume,
            dacVolumeDb = dacVolume?.currentDb,
        )
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
internal fun rememberStatsInput(
    controller: AudioPassController,
    audioLabStore: AudioLabStore,
): StatsInput {
    val details by controller.streamInspector.details.collectAsState()
    val stats by controller.playbackStats.collectAsState()
    val devices by controller.audioOutputs.devices.collectAsState()
    val eq by audioLabStore.eq.collectAsState()
    val reverb by audioLabStore.reverb.collectAsState()
    val loudness by audioLabStore.loudness.collectAsState()
    val spatial by audioLabStore.spatial.collectAsState()
    val volume by audioLabStore.volume.collectAsState()
    val playback by audioLabStore.playback.collectAsState()
    val stage by audioLabStore.stage.collectAsState()
    val (normalize) = rememberPreference(AudioNormalizationKey, defaultValue = true)
    val (skipSilence) = rememberPreference(SkipSilenceKey, defaultValue = false)
    val (haptics) = rememberPreference(MusicHapticsEnabledKey, defaultValue = false)
    val (crossmixRaw) = rememberPreference(CrossmixModeKey, defaultValue = CrossmixMode.CROSSMIX.name)
    val crossmixMode = crossmixRaw.toEnum(CrossmixMode.CROSSMIX)

    val activeDevice = remember(devices) { devices.firstOrNull { it.isActive } ?: devices.firstOrNull() }
    val mixerRate = androidx.compose.runtime.produceState<Int?>(initialValue = null, devices) {
        value = withContext(Dispatchers.IO) { UsbDacReader.mixerRate() }
    }.value

    val passthroughStat = rememberPassthroughStat(controller, activeDevice)

    val effects = remember(
        eq, reverb, loudness, spatial, volume, playback, stage,
        normalize, skipSilence, haptics, crossmixMode,
    ) {
        AudioEffectsSummary(
            equalizerBands = eq.nodes.count { it.enabled }.takeIf { eq.enabled && it > 0 },
            spatial = spatial.enabled || stage.enabled,
            mono = spatial.mono,
            reverb = reverb.enabled,
            loudness = loudness.enabled,
            volumeCurve = volume.enabled && volume.limit < 0.999f,
            transitions = if (crossmixMode != CrossmixMode.OFF) crossmixMode.name else null,
            skipSilence = skipSilence,
            haptics = haptics,
            normalize = normalize,
            speed = playback.speed,
            pitch = playback.pitch,
        )
    }

    return remember(details, stats, activeDevice, mixerRate, passthroughStat, effects) {
        StatsInput(
            details = details,
            effects = effects,
            device = activeDevice,
            mixer = mixerRate?.let { MixerInfo(bitPerfect = false, sampleRate = it) },
            passthrough = passthroughStat,
            decoderName = stats.decoderName,
            decoderHardware = stats.decoderHardware,
            outputSampleRate = stats.outputSampleRate ?: mixerRate,
            underruns = stats.underruns,
            bufferMs = stats.bufferMs,
            playerVolume = stats.playerVolume,
            castingTo = stats.castingTo,
        )
    }
}
