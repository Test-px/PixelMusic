package com.saurav.pixelmusic.audiolab.audio.pass

import android.content.Context
import android.media.AudioManager
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.media3.common.util.UnstableApi
import com.saurav.pixelmusic.audiolab.AudioLabStore
import com.saurav.pixelmusic.audiolab.AudioNormalizationKey
import com.saurav.pixelmusic.audiolab.AudioOutputs
import com.saurav.pixelmusic.audiolab.AudioPassEveryRateKey
import com.saurav.pixelmusic.audiolab.AudioPassFixedVolumeKey
import com.saurav.pixelmusic.audiolab.AudioPassMode
import com.saurav.pixelmusic.audiolab.AudioPassModeKey
import com.saurav.pixelmusic.audiolab.AudioPassRestoreKey
import com.saurav.pixelmusic.audiolab.CrossfadeEnabledKey
import com.saurav.pixelmusic.audiolab.CrossmixMode
import com.saurav.pixelmusic.audiolab.CrossmixModeKey
import com.saurav.pixelmusic.audiolab.HiFiResamplerKey
import com.saurav.pixelmusic.audiolab.HiResOutputKey
import com.saurav.pixelmusic.audiolab.MusicHapticsEnabledKey
import com.saurav.pixelmusic.audiolab.PlaybackSettings
import com.saurav.pixelmusic.audiolab.PreferUsbDacKey
import com.saurav.pixelmusic.audiolab.SkipSilenceKey
import com.saurav.pixelmusic.audiolab.TransportEffect
import com.saurav.pixelmusic.audiolab.TransportEffectKey
import com.saurav.pixelmusic.audiolab.UsbDriverKey
import com.saurav.pixelmusic.audiolab.UsbPassthroughKey
import com.saurav.pixelmusic.audiolab.audio.StreamInspector
import com.saurav.pixelmusic.audiolab.toEnum
import com.saurav.pixelmusic.data.preferences.dataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

data class PlaybackSignalStats(
    val decoderName: String? = null,
    val decoderHardware: Boolean? = null,
    val outputSampleRate: Int? = null,
    val underruns: Int = 0,
    val bufferMs: Int? = null,
    val playerVolume: Float = 1f,
    val castingTo: String? = null,
)

@androidx.annotation.OptIn(UnstableApi::class)
@Singleton
class AudioPassController @Inject constructor(
    @param:ApplicationContext private val context: Context,
    val audioOutputs: AudioOutputs,
    private val audioLabStore: AudioLabStore,
    val streamInspector: StreamInspector,
) {
    private val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    val audioPass = AudioPass(context, audioOutputs)

    private val _playbackStats = MutableStateFlow(PlaybackSignalStats())
    val playbackStats: StateFlow<PlaybackSignalStats> = _playbackStats.asStateFlow()

    private val _currentMediaId = MutableStateFlow<String?>(null)
    val currentMediaId: StateFlow<String?> = _currentMediaId.asStateFlow()

    private val _currentDurationMs = MutableStateFlow(0L)
    val currentDurationMs: StateFlow<Long> = _currentDurationMs.asStateFlow()

    @Volatile
    private var nativeFlacEnabled = false

    @Volatile
    private var started = false

    @Volatile
    private var lastEnabled = false
    @Volatile
    private var lastMode = AudioPassMode.Default
    @Volatile
    private var lastBlocked = true
    @Volatile
    private var lastFixedVol = false
    @Volatile
    private var lastDriver = UsbDriver.PIXEL_MUSIC
    @Volatile
    private var lastEveryRate = false

    private val json = Json { ignoreUnknownKeys = true }

    private val labSoundFlow = combine(
        audioLabStore.eq,
        audioLabStore.reverb,
        audioLabStore.loudness,
        audioLabStore.spatial,
        audioLabStore.playback,
        audioLabStore.volume,
        audioLabStore.stage,
        audioLabStore.normalizeEnabled,
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        LabSound(
            eq = values[0] as com.saurav.pixelmusic.audiolab.EqSettings,
            reverb = values[1] as com.saurav.pixelmusic.audiolab.ReverbSettings,
            loudness = values[2] as com.saurav.pixelmusic.audiolab.LoudnessSettings,
            spatial = values[3] as com.saurav.pixelmusic.audiolab.SpatialSettings,
            playback = values[4] as PlaybackSettings,
            volume = values[5] as com.saurav.pixelmusic.audiolab.VolumeSettings,
            stage = (values[6] as com.saurav.pixelmusic.audiolab.stage.StageSettings).enabled,
            mixer = false,
            normalize = values[7] as Boolean,
        )
    }

    val passBlockers: StateFlow<Set<PassBlocker>> = combine(
        context.dataStore.data,
        labSoundFlow,
        _playbackStats,
    ) { prefs, lab, stats ->
        val blockers = passBlockersOf(prefs, lab, stats.playerVolume)
        lastBlocked = blockers.isNotEmpty()
        pushAudioPassUpdate()
        blockers
    }.stateIn(scope, SharingStarted.Eagerly, emptySet())

    val canRestorePassBlockers: StateFlow<Boolean> = context.dataStore.data
        .map { prefs -> !prefs[AudioPassRestoreKey].isNullOrBlank() }
        .stateIn(scope, SharingStarted.Eagerly, false)

    init {
        scope.launch {
            context.dataStore.data.collect { prefs ->
                syncFromPreferences(prefs)
            }
        }
    }

    fun start() {
        if (started) return
        started = true
        audioPass.start()
    }

    fun release() {
        if (!started) return
        started = false
        audioPass.release()
    }

    fun isNativeFlacEnabled(): Boolean = nativeFlacEnabled

    fun updateDecoder(name: String?, isHardware: Boolean?) {
        _playbackStats.update {
            it.copy(decoderName = name, decoderHardware = isHardware)
        }
    }

    fun updateOutputSampleRate(rate: Int?) {
        _playbackStats.update { it.copy(outputSampleRate = rate) }
    }

    fun recordUnderrun() {
        _playbackStats.update { it.copy(underruns = it.underruns + 1) }
    }

    fun updatePlayerVolume(volume: Float) {
        _playbackStats.update { it.copy(playerVolume = volume.coerceIn(0f, 1f)) }
    }

    fun updateCastingTo(deviceName: String?) {
        _playbackStats.update { it.copy(castingTo = deviceName) }
    }

    fun updateCurrentMedia(mediaId: String?, durationMs: Long) {
        _currentMediaId.value = mediaId
        _currentDurationMs.value = durationMs.coerceAtLeast(0L)
        _playbackStats.update { it.copy(underruns = 0) }
    }

    fun currentAndroidVolume(): Float {
        val am = context.getSystemService(AudioManager::class.java) ?: return 1f
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        return (cur.toFloat() / max.toFloat()).coerceIn(0f, 1f)
    }

    private fun syncFromPreferences(prefs: Preferences) {
        val preferUsb = prefs[PreferUsbDacKey] ?: false
        val passthrough = prefs[UsbPassthroughKey] ?: false
        val hiRes = prefs[HiResOutputKey] ?: false
        val resampler = prefs[HiFiResamplerKey] ?: false
        val mode = prefs[AudioPassModeKey].toEnum(AudioPassMode.Default)
        val fixedVol = prefs[AudioPassFixedVolumeKey] ?: false
        val driver = prefs[UsbDriverKey].toEnum(UsbDriver.PIXEL_MUSIC)
        val everyRate = prefs[AudioPassEveryRateKey] ?: false

        nativeFlacEnabled = passthrough && mode == AudioPassMode.NATIVE
        lastEnabled = passthrough
        lastMode = mode
        lastFixedVol = fixedVol
        lastDriver = driver
        lastEveryRate = everyRate
        pushAudioPassUpdate()

        audioOutputs.preferUsb = preferUsb
        audioOutputs.passthrough = passthrough
        audioOutputs.floatAllowed = hiRes
        audioOutputs.resampler = resampler
    }

    private fun pushAudioPassUpdate() {
        audioPass.update(
            enabled = lastEnabled,
            mode = lastMode,
            blocked = lastBlocked,
            allowFixedVolume = lastFixedVol,
            driver = lastDriver,
            everyRate = lastEveryRate,
        )
    }

    fun clearPassBlockers() {
        scope.launch {
            val prefs = context.dataStore.data.first()
            val snapshot = PassBlockersBefore.of(prefs, audioLabStore, _playbackStats.value.playerVolume)
            val encoded = runCatching { json.encodeToString(PassBlockersBefore.serializer(), snapshot) }.getOrNull()
            context.dataStore.edit { mutable ->
                if (encoded != null) mutable[AudioPassRestoreKey] = encoded
                mutable[AudioNormalizationKey] = false
                mutable[CrossmixModeKey] = CrossmixMode.OFF.name
                mutable[CrossfadeEnabledKey] = false
                mutable[TransportEffectKey] = TransportEffect.OFF.name
                mutable[SkipSilenceKey] = false
                mutable[MusicHapticsEnabledKey] = false
            }
            audioLabStore.updateEq { it.copy(enabled = false) }
            audioLabStore.updateReverb { it.copy(enabled = false) }
            audioLabStore.updateLoudness { it.copy(enabled = false) }
            audioLabStore.updateSpatial { it.copy(enabled = false, mono = false) }
            audioLabStore.updatePlayback { PlaybackSettings() }
            audioLabStore.updateVolume { it.copy(limit = 1f) }
            audioLabStore.updateStage { it.copy(enabled = false) }
            audioLabStore.setNormalizeEnabled(false)
        }
    }

    fun restorePassBlockers() {
        scope.launch {
            val prefs = context.dataStore.data.first()
            val raw = prefs[AudioPassRestoreKey] ?: return@launch
            val before = runCatching { json.decodeFromString(PassBlockersBefore.serializer(), raw) }.getOrNull() ?: return@launch
            context.dataStore.edit { mutable ->
                mutable.restorePassBlockers(before)
                mutable.remove(AudioPassRestoreKey)
            }
            audioLabStore.updateEq { it.copy(enabled = before.eq) }
            audioLabStore.updateReverb { it.copy(enabled = before.reverb) }
            audioLabStore.updateLoudness { it.copy(enabled = before.loudness) }
            audioLabStore.updateSpatial { it.copy(enabled = before.spatial, mono = before.mono) }
            audioLabStore.updatePlayback { before.playback }
            audioLabStore.updateVolume { it.copy(limit = before.volumeLimit) }
            audioLabStore.updateStage { it.copy(enabled = before.stage) }
            audioLabStore.setNormalizeEnabled(before.normalization ?: false)
        }
    }
}
