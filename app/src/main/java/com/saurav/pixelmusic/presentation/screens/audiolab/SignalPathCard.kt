package com.saurav.pixelmusic.presentation.screens.audiolab

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.saurav.pixelmusic.R
import com.saurav.pixelmusic.audiolab.SignalPathKey
import com.saurav.pixelmusic.audiolab.rememberPreference
import com.saurav.pixelmusic.presentation.components.player.info.SignalIntegrityContent
import com.saurav.pixelmusic.presentation.components.player.info.describeSignal
import com.saurav.pixelmusic.presentation.components.player.info.findSignal
import com.saurav.pixelmusic.presentation.components.player.info.rememberPassFacts
import com.saurav.pixelmusic.presentation.components.player.info.rememberStatsInput
import com.saurav.pixelmusic.presentation.viewmodel.AudioPassViewModel

@Composable
internal fun SignalPathCard(viewModel: AudioPassViewModel) {
    val (on, onChange) = rememberPreference(SignalPathKey, defaultValue = true)
    LabCard(padding = 10.dp) {
        LabToggleRow(
            title = stringResource(R.string.signal_path_option),
            subtitle = null,
            checked = on,
            onCheckedChange = onChange,
        )
        Text(
            text = stringResource(R.string.signal_path_option_desc),
            fontFamily = InterFontFamily,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            color = LabColors.Secondary,
            modifier = Modifier.padding(horizontal = 6.dp),
        )
        LabCollapsible(on) {
            Spacer(Modifier.height(10.dp))
            LiveIntegrity(viewModel)
        }
    }
}

@Composable
private fun LiveIntegrity(viewModel: AudioPassViewModel) {
    val mediaId by viewModel.currentMediaId.collectAsState()
    LabPanel {
        if (mediaId == null) {
            Text(
                text = stringResource(R.string.signal_path_idle),
                fontFamily = InterFontFamily,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                color = LabColors.Secondary,
            )
            return@LabPanel
        }
        val input = rememberStatsInput(viewModel.controller, viewModel.audioLabStore)
        val pass = rememberPassFacts(viewModel.controller)
        val levels by viewModel.audioPass.levels.collectAsState()
        val context = LocalContext.current
        val verdict = remember(input, pass, levels) { findSignal(input, pass, levels) }
        val checks = remember(verdict, input) { describeSignal(context, verdict, input) }
        Column {
            SignalIntegrityContent(verdict.score, checks, ink = LabColors.Primary, muted = LabColors.Secondary)
        }
    }
}
