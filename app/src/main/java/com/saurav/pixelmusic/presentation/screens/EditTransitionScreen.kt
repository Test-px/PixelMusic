package com.saurav.pixelmusic.presentation.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.saurav.pixelmusic.R
import com.saurav.pixelmusic.audiolab.CrossfadeDurationKey
import com.saurav.pixelmusic.audiolab.CrossfadeEnabledKey
import com.saurav.pixelmusic.audiolab.CrossfadeGaplessKey
import com.saurav.pixelmusic.audiolab.CrossmixAlwaysMixKey
import com.saurav.pixelmusic.audiolab.CrossmixLength
import com.saurav.pixelmusic.audiolab.CrossmixLengthKey
import com.saurav.pixelmusic.audiolab.CrossmixMode
import com.saurav.pixelmusic.audiolab.CrossmixModeKey
import com.saurav.pixelmusic.audiolab.CrossmixStuntsKey
import com.saurav.pixelmusic.audiolab.CrossmixStyleAuto
import com.saurav.pixelmusic.audiolab.CrossmixStyleKey
import com.saurav.pixelmusic.audiolab.CrossmixTempoMatch
import com.saurav.pixelmusic.audiolab.CrossmixTempoMatchKey
import com.saurav.pixelmusic.audiolab.DefaultTransitionMode
import com.saurav.pixelmusic.audiolab.SkipBlendAheadKey
import com.saurav.pixelmusic.audiolab.SkipBlendAheadMax
import com.saurav.pixelmusic.audiolab.SkipBlendKey
import com.saurav.pixelmusic.audiolab.TransportEffect
import com.saurav.pixelmusic.audiolab.TransportEffectKey
import com.saurav.pixelmusic.audiolab.TransportFadeDefaultSeconds
import com.saurav.pixelmusic.audiolab.TransportFadeEnabledKey
import com.saurav.pixelmusic.audiolab.TransportFadeMaxSeconds
import com.saurav.pixelmusic.audiolab.TransportFadeMinSeconds
import com.saurav.pixelmusic.audiolab.TransportFadeSecondsKey
import com.saurav.pixelmusic.audiolab.crossmix.CrossmixStyle
import com.saurav.pixelmusic.audiolab.rememberEnumPreference
import com.saurav.pixelmusic.audiolab.rememberPreference
import com.saurav.pixelmusic.data.model.TransitionMode
import com.saurav.pixelmusic.presentation.screens.audiolab.AudioLabPage
import com.saurav.pixelmusic.presentation.screens.audiolab.InterFontFamily
import com.saurav.pixelmusic.presentation.screens.audiolab.LabCard
import com.saurav.pixelmusic.presentation.screens.audiolab.LabCollapsible
import com.saurav.pixelmusic.presentation.screens.audiolab.LabColors
import com.saurav.pixelmusic.presentation.screens.audiolab.LabPanel
import com.saurav.pixelmusic.presentation.screens.audiolab.LabSegmented
import com.saurav.pixelmusic.presentation.screens.audiolab.LabSelect
import com.saurav.pixelmusic.presentation.screens.audiolab.LabSheetTitle
import com.saurav.pixelmusic.presentation.screens.audiolab.LabSlider
import com.saurav.pixelmusic.presentation.screens.audiolab.LabTitle
import com.saurav.pixelmusic.presentation.screens.audiolab.LabToggleRow
import com.saurav.pixelmusic.presentation.screens.audiolab.ListenToAudio
import com.saurav.pixelmusic.presentation.viewmodel.TransitionViewModel
import kotlin.math.roundToInt

@Composable
fun EditTransitionScreen(
    navController: NavController,
    viewModel: TransitionViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val (mode, setMode) = rememberEnumPreference(CrossmixModeKey, defaultValue = DefaultTransitionMode)
    val (_, setLegacyCrossfade) = rememberPreference(CrossfadeEnabledKey, defaultValue = true)
    val (duration, setDuration) = rememberPreference(CrossfadeDurationKey, defaultValue = 4f)
    val (gapless, setGapless) = rememberPreference(CrossfadeGaplessKey, defaultValue = true)
    val (styleRaw, setStyleRaw) = rememberPreference(CrossmixStyleKey, defaultValue = CrossmixStyleAuto)
    val (length, setLength) = rememberEnumPreference(CrossmixLengthKey, defaultValue = CrossmixLength.MEDIUM)
    val (tempoMatch, setTempoMatch) = rememberEnumPreference(CrossmixTempoMatchKey, defaultValue = CrossmixTempoMatch.GENTLE)
    val (stunts, setStunts) = rememberPreference(CrossmixStuntsKey, defaultValue = true)
    val (alwaysMix, setAlwaysMix) = rememberPreference(CrossmixAlwaysMixKey, defaultValue = false)

    val (transportFade, setTransportFade) = rememberPreference(TransportFadeEnabledKey, defaultValue = false)
    val (transportSeconds, setTransportSeconds) = rememberPreference(TransportFadeSecondsKey, defaultValue = TransportFadeDefaultSeconds)
    val (transportEffect, setTransportEffect) = rememberEnumPreference(TransportEffectKey, defaultValue = TransportEffect.OFF)
    val (skipBlend, setSkipBlend) = rememberPreference(SkipBlendKey, defaultValue = false)
    val (skipAhead, setSkipAhead) = rememberPreference(SkipBlendAheadKey, defaultValue = 1)

    val pickMode: (CrossmixMode) -> Unit = { picked ->
        setMode(picked)
        setLegacyCrossfade(picked != CrossmixMode.OFF)
        viewModel.updateMode(if (picked == CrossmixMode.OFF) TransitionMode.NONE else TransitionMode.OVERLAP)
        viewModel.saveSettings()
    }

    ListenToAudio()

    AudioLabPage(
        title = LabTitle(stringResource(R.string.lab_transition), ""),
        onBack = { navController.navigateUp() },
        subtitle = if (uiState.playlistId != null) {
            stringResource(R.string.presentation_batch_d_transition_title_playlist_rules)
        } else {
            stringResource(R.string.transition_subtitle)
        },
    ) {
        LabSheetTitle(stringResource(R.string.transition_subtitle))

        LabCard(padding = 10.dp) {
            LabToggleRow(
                title = stringResource(R.string.transition_off_fun),
                subtitle = null,
                checked = mode == CrossmixMode.OFF,
                onCheckedChange = { isOff ->
                    pickMode(if (isOff) CrossmixMode.OFF else DefaultTransitionMode)
                },
            )
        }

        Spacer(Modifier.height(12.dp))

        val autoOverlap = 0.55f
        val manualOverlap = ((duration - 1f) / 11f).coerceIn(0.25f, 0.95f)
        val crossmixOverlap = when (length) {
            CrossmixLength.SHORT -> 0.42f
            CrossmixLength.MEDIUM -> 0.68f
            CrossmixLength.LONG -> 0.92f
        }

        TransitionModeGrid(selected = mode) { cardMode, opened ->
            when (cardMode) {
                CrossmixMode.AUTO_CROSSFADE -> TransitionModeCard(
                    title = stringResource(R.string.transition_mode_auto),
                    selected = mode == CrossmixMode.AUTO_CROSSFADE,
                    opened = opened,
                    onSelect = { pickMode(CrossmixMode.AUTO_CROSSFADE) },
                    picture = {
                        TransitionPicture(
                            style = TransitionStyle.Auto,
                            overlap = autoOverlap,
                            active = mode == CrossmixMode.AUTO_CROSSFADE,
                        )
                    },
                ) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = stringResource(R.string.transition_auto_desc),
                        fontFamily = InterFontFamily,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        color = LabColors.Secondary,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }

                CrossmixMode.MANUAL_CROSSFADE -> TransitionModeCard(
                    title = stringResource(R.string.transition_mode_manual),
                    selected = mode == CrossmixMode.MANUAL_CROSSFADE,
                    opened = opened,
                    onSelect = { pickMode(CrossmixMode.MANUAL_CROSSFADE) },
                    picture = {
                        TransitionPicture(
                            style = TransitionStyle.Manual,
                            overlap = manualOverlap,
                            active = mode == CrossmixMode.MANUAL_CROSSFADE,
                        )
                    },
                ) {
                    Spacer(Modifier.height(14.dp))
                    LabPanel {
                        LabSlider(
                            label = stringResource(R.string.transition_duration_label),
                            valueText = stringResource(R.string.transition_seconds_value, duration.roundToInt()),
                            value = duration,
                            onValueChange = { secs ->
                                val rounded = secs.roundToInt().toFloat().coerceIn(1f, 12f)
                                setDuration(rounded)
                                viewModel.updateDuration((rounded * 1000f).toInt())
                                viewModel.saveSettings()
                            },
                            valueRange = 1f..12f,
                            steps = 10,
                        )
                        LabToggleRow(
                            title = stringResource(R.string.transition_gapless),
                            subtitle = stringResource(R.string.transition_gapless_desc),
                            checked = gapless,
                            onCheckedChange = setGapless,
                        )
                    }
                }

                CrossmixMode.CROSSMIX -> TransitionModeCard(
                    title = stringResource(R.string.lab_transition_crossmix),
                    selected = mode == CrossmixMode.CROSSMIX,
                    opened = opened,
                    onSelect = { pickMode(CrossmixMode.CROSSMIX) },
                    picture = {
                        TransitionPicture(
                            style = TransitionStyle.CrossMix,
                            overlap = crossmixOverlap,
                            active = mode == CrossmixMode.CROSSMIX,
                        )
                    },
                ) {
                    Spacer(Modifier.height(14.dp))
                    val styles = remember { CrossmixStyle.entries }
                    val autoLabel = stringResource(R.string.transition_let_pixel_music_choose)
                    val styleOptions = remember(autoLabel) { listOf(autoLabel) + styles.map { it.label } }
                    val pickedStyleIndex = remember(styleRaw, styles) {
                        if (styleRaw == CrossmixStyleAuto) 0
                        else (styles.indexOfFirst { it.name == styleRaw }.takeIf { it >= 0 }?.plus(1)) ?: 0
                    }

                    Column(Modifier.padding(horizontal = 4.dp)) {
                        Text(
                            text = stringResource(R.string.lab_transition),
                            fontFamily = InterFontFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                            color = LabColors.Primary,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = stringResource(R.string.transition_crossmix_style_desc),
                            fontFamily = InterFontFamily,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            color = LabColors.Secondary,
                        )
                        Spacer(Modifier.height(10.dp))
                        LabSelect(
                            options = styleOptions,
                            selectedIndex = pickedStyleIndex,
                            onSelect = { idx ->
                                setStyleRaw(if (idx == 0) CrossmixStyleAuto else styles[idx - 1].name)
                            },
                            contentDescription = stringResource(R.string.lab_transition),
                        )

                        Spacer(Modifier.height(16.dp))
                        Text(
                            text = stringResource(R.string.transition_length_label),
                            fontFamily = InterFontFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                            color = LabColors.Primary,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = stringResource(R.string.transition_length_desc),
                            fontFamily = InterFontFamily,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            color = LabColors.Secondary,
                        )
                        Spacer(Modifier.height(10.dp))
                        LabSegmented(
                            options = listOf(
                                stringResource(R.string.transition_length_short),
                                stringResource(R.string.transition_length_medium),
                                stringResource(R.string.transition_length_long),
                            ),
                            selectedIndex = CrossmixLength.entries.indexOf(length).coerceAtLeast(1),
                            onSelect = { setLength(CrossmixLength.entries[it]) },
                        )

                        Spacer(Modifier.height(16.dp))
                        Text(
                            text = stringResource(R.string.transition_tempo_label),
                            fontFamily = InterFontFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                            color = LabColors.Primary,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = stringResource(R.string.transition_tempo_desc),
                            fontFamily = InterFontFamily,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            color = LabColors.Secondary,
                        )
                        Spacer(Modifier.height(10.dp))
                        LabSegmented(
                            options = listOf(
                                stringResource(R.string.lab_status_off),
                                stringResource(R.string.transition_tempo_gentle),
                                stringResource(R.string.transition_tempo_full),
                            ),
                            selectedIndex = CrossmixTempoMatch.entries.indexOf(tempoMatch).coerceAtLeast(1),
                            onSelect = { setTempoMatch(CrossmixTempoMatch.entries[it]) },
                        )
                    }

                    Spacer(Modifier.height(10.dp))
                    LabToggleRow(
                        title = stringResource(R.string.transition_stunts),
                        subtitle = stringResource(R.string.transition_stunts_desc),
                        checked = stunts,
                        onCheckedChange = setStunts,
                    )
                    LabToggleRow(
                        title = stringResource(R.string.transition_always_mix),
                        subtitle = stringResource(R.string.transition_always_mix_desc),
                        checked = alwaysMix,
                        onCheckedChange = setAlwaysMix,
                    )
                }

                CrossmixMode.OFF -> Unit
            }
        }

        Spacer(Modifier.height(20.dp))
        LabSheetTitle(stringResource(R.string.transition_transport_title))
        LabCard(padding = 10.dp) {
            LabToggleRow(
                title = stringResource(R.string.transition_transport_fade),
                subtitle = stringResource(R.string.transition_transport_fade_desc),
                checked = transportFade,
                onCheckedChange = setTransportFade,
            )
            LabCollapsible(transportFade) {
                Spacer(Modifier.height(6.dp))
                LabPanel {
                    LabSlider(
                        label = stringResource(R.string.transition_duration_label),
                        valueText = String.format(java.util.Locale.US, "%.1fs", transportSeconds),
                        value = transportSeconds,
                        onValueChange = setTransportSeconds,
                        valueRange = TransportFadeMinSeconds..TransportFadeMaxSeconds,
                    )
                    val effects = remember { TransportEffect.entries }
                    LabSelect(
                        options = effects.map { it.label },
                        selectedIndex = effects.indexOf(transportEffect).coerceAtLeast(0),
                        onSelect = { setTransportEffect(effects[it]) },
                        contentDescription = stringResource(R.string.transition_transport_title),
                    )
                }
            }
            LabToggleRow(
                title = stringResource(R.string.transition_skip_blend),
                subtitle = stringResource(R.string.transition_skip_blend_desc),
                checked = skipBlend,
                onCheckedChange = setSkipBlend,
            )
            LabCollapsible(skipBlend) {
                Spacer(Modifier.height(6.dp))
                LabPanel {
                    LabSlider(
                        label = stringResource(R.string.transition_skip_ahead),
                        valueText = "$skipAhead",
                        value = skipAhead.toFloat(),
                        onValueChange = { setSkipAhead(it.roundToInt().coerceIn(1, SkipBlendAheadMax)) },
                        valueRange = 1f..SkipBlendAheadMax.toFloat(),
                        steps = (SkipBlendAheadMax - 2).coerceAtLeast(0),
                    )
                }
            }
        }
    }
}
