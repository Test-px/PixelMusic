package com.saurav.pixelmusic.presentation.components.player

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.saurav.pixelmusic.R
import com.saurav.pixelmusic.data.service.player.LosslessUpgradeStatus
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
    val decoderName: String? = null,
    val decoderIsHardware: Boolean? = null,
    val audioSessionId: Int = 0,
    val outputRouteName: String? = null,
    val losslessSearchStatus: LosslessUpgradeStatus = LosslessUpgradeStatus.IDLE,
    val losslessSearchSource: String? = null,
    val losslessSearchFormat: String? = null,
)

val LocalAudioQualityDetails = staticCompositionLocalOf<AudioQualityDetails?> { null }

private enum class AudioQualityTier { HI_RES, LOSSLESS, HIGH, STANDARD }

private fun detectAudioQualityTier(label: String, bitrateKbps: Int? = null): AudioQualityTier {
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
    val extractedKbps = bitrateKbps
        ?: Regex("""(\d{2,4})\s*KBPS""").find(upper)?.groupValues?.getOrNull(1)?.toIntOrNull()
    return when {
        isLosslessCodec && isHiResSpec -> AudioQualityTier.HI_RES
        isLosslessCodec -> AudioQualityTier.LOSSLESS
        extractedKbps != null && extractedKbps >= 250 -> AudioQualityTier.HIGH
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
    val details = LocalAudioQualityDetails.current
    val tier = remember(label, details?.bitrateKbps) {
        detectAudioQualityTier(label, details?.bitrateKbps)
    }
    val isLossless = tier == AudioQualityTier.HI_RES || tier == AudioQualityTier.LOSSLESS
    val isSearchingLossless = !isLossless && (
        details?.losslessSearchStatus == LosslessUpgradeStatus.SEARCHING ||
            details?.losslessSearchStatus == LosslessUpgradeStatus.BUFFERING
        )
    val haptics = LocalHapticFeedback.current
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
                if (isSearchingLossless) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(10.dp),
                        strokeWidth = 1.5.dp,
                        color = resolvedFg,
                    )
                } else {
                    Icon(
                        painter = painterResource(R.drawable.rounded_graphic_eq_24),
                        contentDescription = null,
                        tint = resolvedFg,
                        modifier = Modifier.size(12.dp),
                    )
                }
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

private data class OutputHardwareInfo(
    val sampleRateHz: Int?,
    val framesPerBuffer: Int?,
    val deviceName: String,
)

private fun readOutputHardwareInfo(context: Context, routeOverride: String?): OutputHardwareInfo {
    val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    val outputRate = am?.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull()?.takeIf { it > 0 }
    val outputFrames = am?.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)?.toIntOrNull()?.takeIf { it > 0 }

    val deviceLabel = routeOverride?.takeIf { it.isNotBlank() } ?: run {
        val devices = am?.getDevices(AudioManager.GET_DEVICES_OUTPUTS).orEmpty()
        val active = devices.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_USB_DEVICE ||
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && it.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
        }
        when (active?.type) {
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE ->
                active.productName?.toString()?.takeIf { it.isNotBlank() }?.let { "USB DAC · $it" } ?: "USB Audio"
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Wired Headphones"
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ->
                active.productName?.toString()?.takeIf { it.isNotBlank() }?.let { "Bluetooth · $it" } ?: "Bluetooth Audio"
            else -> "Speaker · ${Build.MODEL}"
        }
    }
    return OutputHardwareInfo(outputRate, outputFrames, deviceLabel)
}

private fun formatKhz(hz: Int): String {
    val khz = hz / 1000.0
    return if (hz % 1000 == 0) {
        String.format(Locale.US, "%.0f kHz", khz)
    } else {
        String.format(Locale.US, "%.1f kHz", khz)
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
    val context = LocalContext.current
    val outputHw = remember(context, details?.outputRouteName) {
        readOutputHardwareInfo(context, details?.outputRouteName)
    }

    val isLossless = tier == AudioQualityTier.HI_RES || tier == AudioQualityTier.LOSSLESS
    val isHiRes = tier == AudioQualityTier.HI_RES ||
        (details?.bitDepth != null && details.bitDepth >= 24) ||
        (details?.sampleRateHz != null && details.sampleRateHz >= 88_200)

    val title = when {
        isHiRes && isLossless -> "Hi-Res Lossless"
        isLossless -> "Lossless Audio"
        else -> "Signal Path & Quality"
    }

    val qualityTierLabel = when {
        isHiRes && isLossless -> "Hi-Res Lossless"
        isLossless && details?.bitDepth == 16 && details.sampleRateHz == 44_100 -> "CD Quality Lossless"
        isLossless -> "Lossless"
        tier == AudioQualityTier.HIGH -> "High"
        else -> "Standard"
    }

    val searchStatusText = if (!isLossless) {
        when (details?.losslessSearchStatus) {
            LosslessUpgradeStatus.SEARCHING -> "Searching for lossless…"
            LosslessUpgradeStatus.BUFFERING -> {
                val fmt = details.losslessSearchFormat?.takeIf { it.isNotBlank() } ?: "FLAC"
                val src = details.losslessSearchSource?.takeIf { it.isNotBlank() }
                if (src != null) "Buffering $fmt ($src)…" else "Buffering $fmt…"
            }
            else -> null
        }
    } else {
        null
    }

    val codecValue = details?.codec?.takeIf { it.isNotBlank() }
        ?: label.substringBefore("·").trim().takeIf { it.isNotBlank() }

    val resolutionValue = remember(details?.bitDepth, details?.sampleRateHz) {
        val parts = buildList {
            details?.bitDepth?.takeIf { it > 0 }?.let { add("$it-bit") }
            details?.sampleRateHz?.takeIf { it > 0 }?.let { add(formatKhz(it)) }
        }
        parts.joinToString(" · ").takeIf { it.isNotBlank() }
    }

    val bitrateValue = details?.bitrateKbps?.takeIf { it > 0 }?.let { "$it kbps" }
    val channelsValue = when (details?.channelCount) {
        1 -> "Mono"
        2 -> "Stereo"
        null, 0 -> null
        else -> "${details.channelCount} ch"
    }

    val sourceLines = remember(details?.providerName, codecValue, resolutionValue, bitrateValue, channelsValue) {
        buildList {
            val top = listOfNotNull(codecValue, resolutionValue, bitrateValue).joinToString(" · ")
            if (top.isNotBlank()) add(top)
            val sub = listOfNotNull(details?.providerName, channelsValue).joinToString(" · ")
            if (sub.isNotBlank()) add(sub)
        }
    }

    val decoderLines = remember(details?.decoderName, details?.decoderIsHardware, details?.audioSessionId) {
        buildList {
            val dec = details?.decoderName?.takeIf { it.isNotBlank() }
            if (dec != null) {
                val mode = if (details.decoderIsHardware == true) "Hardware" else "Software"
                add("$dec ($mode)")
            } else {
                add("ExoPlayer Media3 Audio Pipeline")
            }
            if ((details?.audioSessionId ?: 0) > 0) {
                add("Session #${details?.audioSessionId} · Float32 DSP")
            }
        }
    }

    val outputLines = remember(outputHw, details?.sampleRateHz) {
        buildList {
            val rateStr = outputHw.sampleRateHz?.let { formatKhz(it) }
            val framesStr = outputHw.framesPerBuffer?.let { "$it frames" }
            val engineLine = listOfNotNull("Android AudioTrack", rateStr, framesStr).joinToString(" · ")
            add(engineLine)
            val srcRate = details?.sampleRateHz
            val dstRate = outputHw.sampleRateHz
            val matchNote = when {
                srcRate != null && dstRate != null && srcRate == dstRate -> "Bit-matched sample rate"
                srcRate != null && dstRate != null -> "Resampled ${formatKhz(srcRate)} → ${formatKhz(dstRate)}"
                else -> null
            }
            add(listOfNotNull(outputHw.deviceName, matchNote).joinToString(" · "))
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
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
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

            // Compact Stream Summary Card
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    details?.providerName?.takeIf { it.isNotBlank() }?.let { provider ->
                        InfoKeyValueRow(label = "Provider", value = provider)
                        SheetHairlineDivider()
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "Quality",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (searchStatusText != null) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(13.dp),
                                    strokeWidth = 1.8.dp,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                Text(
                                    text = searchStatusText,
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        fontFamily = GoogleSansRounded,
                                        fontWeight = FontWeight.SemiBold,
                                    ),
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        } else {
                            Text(
                                text = qualityTierLabel,
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontFamily = GoogleSansRounded,
                                    fontWeight = FontWeight.SemiBold,
                                ),
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }

            // Signal Path Card
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                ) {
                    Text(
                        text = "Signal Path",
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontFamily = GoogleSansRounded,
                            fontWeight = FontWeight.SemiBold,
                        ),
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(bottom = 10.dp),
                    )
                    SignalPathNode(
                        title = "Source",
                        lines = sourceLines,
                        isLast = false,
                    )
                    SignalPathNode(
                        title = "Decoder & DSP",
                        lines = decoderLines,
                        isLast = false,
                    )
                    SignalPathNode(
                        title = "Output",
                        lines = outputLines,
                        isLast = true,
                    )
                }
            }

            Spacer(modifier = Modifier.height(2.dp))
        }
    }
}

@Composable
private fun InfoKeyValueRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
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
}

@Composable
private fun SheetHairlineDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 16.dp),
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
    )
}

@Composable
private fun SignalPathNode(
    title: String,
    lines: List<String>,
    isLast: Boolean,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxHeight(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .padding(top = 5.dp)
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary)
            )
            if (!isLast) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .width(1.5.dp)
                        .padding(vertical = 3.dp)
                        .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                )
            }
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(bottom = if (isLast) 0.dp else 14.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontFamily = GoogleSansRounded,
                    fontWeight = FontWeight.SemiBold,
                ),
                color = MaterialTheme.colorScheme.onSurface,
            )
            lines.forEach { line ->
                Text(
                    text = line,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
