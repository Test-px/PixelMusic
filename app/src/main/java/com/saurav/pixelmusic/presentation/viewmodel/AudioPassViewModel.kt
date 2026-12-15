package com.saurav.pixelmusic.presentation.viewmodel

import androidx.lifecycle.ViewModel
import androidx.media3.common.util.UnstableApi
import com.saurav.pixelmusic.audiolab.AudioLabStore
import com.saurav.pixelmusic.audiolab.AudioOutputs
import com.saurav.pixelmusic.audiolab.audio.StreamInspector
import com.saurav.pixelmusic.audiolab.audio.pass.AudioPass
import com.saurav.pixelmusic.audiolab.audio.pass.AudioPassController
import com.saurav.pixelmusic.audiolab.audio.pass.PassBlocker
import com.saurav.pixelmusic.audiolab.audio.pass.PlaybackSignalStats
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

@androidx.annotation.OptIn(UnstableApi::class)
@HiltViewModel
class AudioPassViewModel @Inject constructor(
    val controller: AudioPassController,
    val audioOutputs: AudioOutputs,
    val audioLabStore: AudioLabStore,
) : ViewModel() {
    val audioPass: AudioPass get() = controller.audioPass
    val streamInspector: StreamInspector get() = controller.streamInspector
    val passBlockers: StateFlow<Set<PassBlocker>> get() = controller.passBlockers
    val canRestorePassBlockers: StateFlow<Boolean> get() = controller.canRestorePassBlockers
    val playbackStats: StateFlow<PlaybackSignalStats> get() = controller.playbackStats
    val currentMediaId: StateFlow<String?> get() = controller.currentMediaId
    val currentDurationMs: StateFlow<Long> get() = controller.currentDurationMs

    fun clearPassBlockers() = controller.clearPassBlockers()
    fun restorePassBlockers() = controller.restorePassBlockers()
    fun requestUsbPermission() = audioPass.requestUsbPermission()
    fun setDacVolume(db: Double) = audioPass.setDacVolume(db)
}
