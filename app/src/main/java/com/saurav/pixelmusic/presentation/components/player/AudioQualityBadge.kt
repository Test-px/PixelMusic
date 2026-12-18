package com.saurav.pixelmusic.presentation.components.player

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.saurav.pixelmusic.R
import com.saurav.pixelmusic.presentation.components.SmoothModalBottomSheet
import com.saurav.pixelmusic.ui.theme.GoogleSansRounded
import java.util.Locale

data class AudioQualityDetails(
    val label: String,
    val providerName: String? = null,
    val codec: String? = null,
    val bitrateKbps: Int? = null,
    val sampleRateHz: Int? = null,
    val bitDepth: Int? = null,
    val channelCount: Int? = null,
)

val LocalAudioQualityDetails = staticCompositionLocalOf<AudioQualityDetails?> { null }

private enum class AudioQualityTier { HI_RES, LOSSLESS, HIGH, STANDARD }

private fun detectAudioQualityTier(label: String): AudioQualityTier {
    val upper = label.uppercase(Locale.US)
    val isLosslessCodec = upper.contains("FLAC") ||
        upper.contains("ALAC") ||
        upper.contains("WAV") ||
        upper.contains("AIFF") ||
        upper.contains("APE") ||
        upper.contains("DSD") ||
        upper.contains("PCM") ||
        upper.contains("LOSSLESS")
    val isHiResSpec = upper.contains("24-BIT") ||
        upper.contains("32-BIT") ||
        upper.contains("88.2 KHZ") ||
        upper.contains("96 KHZ") ||
        upper.contains("96.0 KHZ") ||
        upper.contains("176.4 KHZ") ||
        upper.contains("192 KHZ") ||
        upper.contains("192.0 KHZ")
    return when {
        isLosslessCodec && isHiResSpec -> AudioQualityTier.HI_RES
        isLosslessCodec -> AudioQualityTier.LOSSLESS
        upper.contains("320 KBPS") || upper.contains("256 KBPS") -> AudioQualityTier.HIGH
        else -> AudioQualityTier.STANDARD
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun AudioQualityBadge(
    label: String,
    contentColor: Color,
    modifier: Modifier = Modifier,
    containerColor: Color? = null,
) {
    val tier = remember(label) { detectAudioQualityTier(label) }
    val isLossless = tier == AudioQualityTier.HI_RES || tier == AudioQualityTier.LOSSLESS
    val haptics = LocalHapticFeedback.current
    val details = LocalAudioQualityDetails.current
    var showDetailsSheet by remember { mutableStateOf(false) }

    val colorScheme = MaterialTheme.colorScheme
    val (resolvedBg, resolvedFg) = if (containerColor != null) {
        containerColor to contentColor
    } else if (isLossless) {
        contentColor.copy(alpha = 0.11f) to contentColor
    } else {
        when (tier) {
            AudioQualityTier.HIGH -> colorScheme.secondaryContainer to colorScheme.onSecondaryContainer
            else -> colorScheme.surfaceContainerHighest to colorScheme.onSurfaceVariant
        }
    }

    val pillShape = RoundedCornerShape(999.dp)
    Surface(
        modifier = modifier
            .clip(pillShape)
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {},
                onLongClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    showDetailsSheet = true
                },
            )
            .semantics {
                contentDescription = if (isLossless) "Lossless audio. Long press for details" else "$label. Long press for details"
            },
        shape = pillShape,
        color = resolvedBg,
        contentColor = resolvedFg,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (isLossless) {
                Icon(
                    painter = painterResource(R.drawable.ic_lossless_wave),
                    contentDescription = null,
                    tint = resolvedFg,
                    modifier = Modifier.size(width = 16.dp, height = 12.dp),
                )
                Text(
                    text = "Lossless",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = GoogleSansRounded,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 11.sp,
                        letterSpacing = 0.15.sp,
                    ),
                    maxLines = 1,
                    softWrap = false,
                )
            } else {
                Icon(
                    painter = painterResource(R.drawable.rounded_graphic_eq_24),
                    contentDescription = null,
                    tint = resolvedFg,
                    modifier = Modifier.size(12.dp),
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = GoogleSansRounded,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 10.5.sp,
                        letterSpacing = 0.25.sp,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }

    if (showDetailsSheet) {
        AudioQualityDetailsSheet(
            label = label,
            tier = tier,
            details = details,
            onDismiss = { showDetailsSheet = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AudioQualityDetailsSheet(
    label: String,
    tier: AudioQualityTier,
    details: AudioQualityDetails?,
    onDismiss: () -> Unit,
) {
    val isLossless = tier == AudioQualityTier.HI_RES || tier == AudioQualityTier.LOSSLESS
    val isHiRes = tier == AudioQualityTier.HI_RES ||
        (details?.bitDepth != null && details.bitDepth >= 24) ||
        (details?.sampleRateHz != null && details.sampleRateHz >= 88_200)

    val title = when {
        isHiRes && isLossless -> "Hi-Res Lossless"
        isLossless -> "Lossless Audio"
        else -> "Audio Quality"
    }

    val qualityTierLabel = when {
        isHiRes && isLossless -> "Hi-Res Lossless"
        isLossless && details?.bitDepth == 16 && details.sampleRateHz == 44_100 -> "CD Quality Lossless"
        isLossless -> "Lossless"
        tier == AudioQualityTier.HIGH -> "High"
        else -> "Standard"
    }

    val codecValue = details?.codec?.takeIf { it.isNotBlank() }
        ?: label.substringBefore("·").trim().takeIf { it.isNotBlank() }

    val resolutionValue = remember(details?.bitDepth, details?.sampleRateHz) {
        val parts = buildList {
            details?.bitDepth?.takeIf { it > 0 }?.let { add("$it-bit") }
            details?.sampleRateHz?.takeIf { it > 0 }?.let { hz ->
                val khz = hz / 1000.0
                val formatted = if (hz % 1000 == 0) {
                    String.format(Locale.US, "%.0f kHz", khz)
                } else {
                    String.format(Locale.US, "%.1f kHz", khz)
                }
                add(formatted)
            }
        }
        parts.joinToString(" · ").takeIf { it.isNotBlank() }
    }

    val bitrateValue = details?.bitrateKbps?.takeIf { it > 0 }?.let { "$it kbps" }
    val channelsValue = when (details?.channelCount) {
        1 -> "Mono"
        2 -> "Stereo"
        null, 0 -> null
        else -> "${details.channelCount} channels"
    }

    val rows = remember(details, qualityTierLabel, codecValue, resolutionValue, bitrateValue, channelsValue) {
        buildList {
            details?.providerName?.takeIf { it.isNotBlank() }?.let { add("Provider" to it) }
            add("Quality" to qualityTierLabel)
            codecValue?.let { add("Format" to it) }
            resolutionValue?.let { add("Resolution" to it) }
            bitrateValue?.let { add("Bitrate" to it) }
            channelsValue?.let { add("Channels" to it) }
        }
    }

    SmoothModalBottomSheet(
        onDismissRequest = onDismiss,
        slowAndSmooth = true,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        painter = painterResource(
                            if (isLossless) R.drawable.ic_lossless_wave else R.drawable.rounded_graphic_eq_24
                        ),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = if (isLossless) {
                            Modifier.size(width = 24.dp, height = 18.dp)
                        } else {
                            Modifier.size(20.dp)
                        },
                    )
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontFamily = GoogleSansRounded,
                            fontWeight = FontWeight.SemiBold,
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }

                if (!codecValue.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                    ) {
                        Text(
                            text = codecValue,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = GoogleSansRounded,
                                fontWeight = FontWeight.SemiBold,
                            ),
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    rows.forEachIndexed { idx, (key, value) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 13.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = key,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = value,
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontFamily = GoogleSansRounded,
                                    fontWeight = FontWeight.SemiBold,
                                ),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (idx < rows.lastIndex) {
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 16.dp),
                                thickness = 0.5.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(2.dp))
        }
    }
}
