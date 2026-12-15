package com.saurav.pixelmusic.presentation.components.player.info

import android.os.Build
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.media3.common.util.UnstableApi
import com.saurav.pixelmusic.R
import com.saurav.pixelmusic.audiolab.AudioOutputs
import com.saurav.pixelmusic.audiolab.AudioPassMode
import com.saurav.pixelmusic.audiolab.AudioPassModeKey
import com.saurav.pixelmusic.audiolab.SignalPathKey
import com.saurav.pixelmusic.audiolab.UsbPassthroughKey
import com.saurav.pixelmusic.audiolab.audio.pass.AudioPass
import com.saurav.pixelmusic.audiolab.audio.pass.AudioPassController
import com.saurav.pixelmusic.audiolab.rememberEnumPreference
import com.saurav.pixelmusic.audiolab.rememberPreference
import com.saurav.pixelmusic.presentation.screens.audiolab.androidName
import com.saurav.pixelmusic.presentation.screens.audiolab.label
import com.saurav.pixelmusic.presentation.screens.audiolab.statusLine
import com.saurav.pixelmusic.presentation.viewmodel.AudioPassViewModel

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun PassthroughStat(
    songId: String,
    viewModel: AudioPassViewModel = hiltViewModel(),
) {
    val (signalPathEnabled) = rememberPreference(SignalPathKey, defaultValue = true)
    if (!signalPathEnabled) return
    val currentMediaId by viewModel.currentMediaId.collectAsState()
    if (currentMediaId != songId) return
    val input = rememberStatsInput(viewModel.controller, viewModel.audioLabStore)
    val pass = rememberPassFacts(viewModel.controller)
    if (!showsSignalPath(input, pass)) return
    val levels by viewModel.audioPass.levels.collectAsState()
    Spacer(Modifier.height(10.dp))
    SignalPathSection(input = input, pass = pass, levels = levels)
}

@Composable
fun rememberPassthroughStat(controller: AudioPassController, device: AudioOutputs.Device?): Pair<String, String>? {
    val (on) = rememberPreference(UsbPassthroughKey, defaultValue = false)
    val (mode) = rememberEnumPreference(AudioPassModeKey, defaultValue = AudioPassMode.Default)
    val status by controller.audioPass.status.collectAsState()
    val skip by controller.audioPass.skip.collectAsState()
    val blockers by controller.passBlockers.collectAsState()
    if (!on && device?.kind != AudioOutputs.Kind.USB) return null
    val resources = LocalContext.current.resources
    val value = when {
        !on -> stringResource(R.string.audiopass_stat_off)
        !mode.exclusive -> stringResource(R.string.audiopass_stat_song_rate)
        Build.VERSION.SDK_INT < mode.minSdk -> stringResource(R.string.audiopass_stat_old_android, androidName(mode.minSdk))
        blockers.isNotEmpty() -> stringResource(
            R.string.audiopass_stat_blocked,
            blockers.joinToString(", ") { resources.getString(it.label) },
        )
        status is AudioPass.Status.Playing || status is AudioPass.Status.Fell -> statusLine(status, controller).orEmpty()
        else -> stringResource(skip?.message ?: R.string.audiopass_stat_unknown)
    }
    return stringResource(R.string.audiopass_stat_label) to value
}

private val AudioPass.Skip.message: Int
    get() = when (this) {
        AudioPass.Skip.Busy -> R.string.audiopass_stat_skip_busy
        AudioPass.Skip.Format -> R.string.audiopass_stat_skip_format
        AudioPass.Skip.Lossy -> R.string.audiopass_stat_skip_lossy
        AudioPass.Skip.Decoded16 -> R.string.audiopass_stat_skip_decoded_16
        AudioPass.Skip.FellBefore -> R.string.audiopass_stat_skip_fell
        AudioPass.Skip.NoDac -> R.string.audiopass_stat_skip_no_dac
        AudioPass.Skip.NoUsbAccess -> R.string.audiopass_stat_skip_no_access
        AudioPass.Skip.DacCantPlay -> R.string.audiopass_stat_skip_dac_cant
    }
