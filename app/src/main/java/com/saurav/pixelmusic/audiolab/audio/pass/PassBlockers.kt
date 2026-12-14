// PassBlockers.kt

package com.saurav.pixelmusic.audiolab.audio.pass

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import com.saurav.pixelmusic.audiolab.AudioLabStore
import com.saurav.pixelmusic.audiolab.AudioNormalizationKey
import com.saurav.pixelmusic.audiolab.CrossfadeEnabledKey
import com.saurav.pixelmusic.audiolab.CrossmixMode
import com.saurav.pixelmusic.audiolab.CrossmixModeKey
import com.saurav.pixelmusic.audiolab.EqSettings
import com.saurav.pixelmusic.audiolab.LoudnessSettings
import com.saurav.pixelmusic.audiolab.MusicHapticsEnabledKey
import com.saurav.pixelmusic.audiolab.PlaybackSettings
import com.saurav.pixelmusic.audiolab.ReverbSettings
import com.saurav.pixelmusic.audiolab.SkipSilenceKey
import com.saurav.pixelmusic.audiolab.SpatialSettings
import com.saurav.pixelmusic.audiolab.TransportEffect
import com.saurav.pixelmusic.audiolab.TransportEffectKey
import com.saurav.pixelmusic.audiolab.VolumeSettings
import com.saurav.pixelmusic.audiolab.toEnum
import com.saurav.pixelmusic.audiolab.transitionModeOf
import kotlinx.serialization.Serializable

enum class PassBlocker { EQUALIZER, AUDIO_FX, VOLUME, NORMALIZATION, SPEED, TRANSITIONS, PLAYLIST_MIX_IT, SILENCE_OR_HAPTICS }

data class LabSound(
    val eq: EqSettings,
    val reverb: ReverbSettings,
    val loudness: LoudnessSettings,
    val spatial: SpatialSettings,
    val playback: PlaybackSettings,
    val volume: VolumeSettings,
    val stage: Boolean = false,
    val mixer: Boolean = false,
    val normalize: Boolean = false,
)

fun passBlockersOf(prefs: Preferences, lab: LabSound, playerVolume: Float): Set<PassBlocker> = buildSet {
    if (lab.eq.enabled) add(PassBlocker.EQUALIZER)
    if (lab.reverb.enabled || lab.loudness.enabled || lab.spatial.enabled || lab.spatial.mono || lab.stage || lab.mixer) add(PassBlocker.AUDIO_FX)
    if (playerVolume < 0.999f || (lab.volume.enabled && lab.volume.limit < 0.999f)) add(PassBlocker.VOLUME)
    if (lab.normalize || (prefs[AudioNormalizationKey] ?: false)) add(PassBlocker.NORMALIZATION)
    if (!lab.playback.isNormal) add(PassBlocker.SPEED)
    if (transitionModeOf(prefs) != CrossmixMode.OFF || prefs[TransportEffectKey].toEnum(TransportEffect.OFF) != TransportEffect.OFF) {
        add(PassBlocker.TRANSITIONS)
    }
    if ((prefs[SkipSilenceKey] ?: false) || (prefs[MusicHapticsEnabledKey] ?: false)) add(PassBlocker.SILENCE_OR_HAPTICS)
}

@Serializable
data class PassBlockersBefore(
    val normalization: Boolean?,
    val crossmixMode: String?,
    val crossfade: Boolean?,
    val transportEffect: String?,
    val skipSilence: Boolean?,
    val haptics: Boolean?,
    val eq: Boolean,
    val reverb: Boolean,
    val loudness: Boolean,
    val spatial: Boolean,
    val mono: Boolean,
    val playback: PlaybackSettings,
    val volumeLimit: Float,
    val playerVolume: Float,
    val stage: Boolean = false,
    val mixer: Boolean = false,
) {
    companion object {
        fun of(prefs: Preferences, store: AudioLabStore, playerVolume: Float) = PassBlockersBefore(
            normalization = store.normalizeEnabled.value,
            crossmixMode = prefs[CrossmixModeKey],
            crossfade = prefs[CrossfadeEnabledKey],
            transportEffect = prefs[TransportEffectKey],
            skipSilence = prefs[SkipSilenceKey],
            haptics = prefs[MusicHapticsEnabledKey],
            eq = store.eq.value.enabled,
            reverb = store.reverb.value.enabled,
            loudness = store.loudness.value.enabled,
            spatial = store.spatial.value.enabled,
            mono = store.spatial.value.mono,
            playback = store.playback.value,
            volumeLimit = store.volume.value.limit,
            playerVolume = playerVolume,
            stage = store.stage.value.enabled,
            mixer = false,
        )
    }
}

fun MutablePreferences.restorePassBlockers(before: PassBlockersBefore) {
    fun <T> put(key: Preferences.Key<T>, value: T?) {
        if (value == null) remove(key) else this[key] = value
    }
    put(AudioNormalizationKey, before.normalization)
    put(CrossmixModeKey, before.crossmixMode)
    put(CrossfadeEnabledKey, before.crossfade)
    put(TransportEffectKey, before.transportEffect)
    put(SkipSilenceKey, before.skipSilence)
    put(MusicHapticsEnabledKey, before.haptics)
}

fun AudioLabStore.restorePassBlockers(before: PassBlockersBefore) {
    updateEq { it.copy(enabled = before.eq) }
    updateReverb { it.copy(enabled = before.reverb) }
    updateLoudness { it.copy(enabled = before.loudness) }
    updateSpatial { it.copy(enabled = before.spatial, mono = before.mono) }
    updateStage { it.copy(enabled = before.stage) }
    updatePlayback { before.playback }
    updateVolume { it.copy(limit = before.volumeLimit) }
}

fun MutablePreferences.clearPassBlockers() {
    this[AudioNormalizationKey] = false
    this[CrossmixModeKey] = CrossmixMode.OFF.name
    this[CrossfadeEnabledKey] = false
    this[TransportEffectKey] = TransportEffect.OFF.name
    this[SkipSilenceKey] = false
    this[MusicHapticsEnabledKey] = false
}

fun AudioLabStore.clearPassBlockers() {
    updateEq { it.copy(enabled = false) }
    updateReverb { it.copy(enabled = false) }
    updateLoudness { it.copy(enabled = false) }
    updateSpatial { it.copy(enabled = false, mono = false) }
    updateStage { it.copy(enabled = false) }
    updatePlayback { PlaybackSettings() }
    updateVolume { it.copy(limit = 1f) }
}
