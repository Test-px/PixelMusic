package com.saurav.pixelmusic.presentation.components.player

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.background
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.saurav.pixelmusic.data.model.Song
import com.saurav.pixelmusic.presentation.components.LocalMaterialTheme
import com.saurav.pixelmusic.presentation.viewmodel.PlaybackAudioMetadata
import java.util.Locale

private data class SignalPathDetail(
    val label: String,
    val value: String
)

private data class SignalPathNode(
    val symbol: String,
    val title: String,
    val primaryLines: List<String>,
    val subDetails: List<SignalPathDetail> = emptyList(),
    val highlightPrimaryFirstLine: Boolean = false
)

private data class LiveAudioHardwareInfo(
    val outputSampleRateHz: Int,
    val framesPerBuffer: Int,
    val volumePercent: Int,
    val activeRouteName: String,
    val activeDeviceLabel: String,
    val isExternalDevice: Boolean
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AudioStreamDetailsBottomSheet(
    song: Song,
    playbackAudioMetadata: PlaybackAudioMetadata,
    audioMetaLabel: String?,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val themeColors = LocalMaterialTheme.current

    val isMetadataForCurrent = playbackAudioMetadata.mediaId == null || playbackAudioMetadata.mediaId == song.id
    val mimeType = (if (isMetadataForCurrent) playbackAudioMetadata.mimeType else null) ?: song.mimeType
    val bitrate = (if (isMetadataForCurrent) playbackAudioMetadata.bitrate else null) ?: song.bitrate
    val sampleRate = (if (isMetadataForCurrent) playbackAudioMetadata.addonSampleRate ?: playbackAudioMetadata.sampleRate else null)
        ?: song.sampleRate
    val bitDepth = if (isMetadataForCurrent) playbackAudioMetadata.addonBitDepth ?: playbackAudioMetadata.bitDepth else null
    val channelCount = if (isMetadataForCurrent) playbackAudioMetadata.channelCount else null
    val addonFormat = if (isMetadataForCurrent) playbackAudioMetadata.addonFormat else null
    val addonSourceName = if (isMetadataForCurrent) playbackAudioMetadata.addonSourceName else null
    val streamUri = if (isMetadataForCurrent) playbackAudioMetadata.streamUri else null

    val hardwareInfo = remember(context) { queryLiveAudioHardwareInfo(context) }

    val codecLabel = remember(addonFormat, mimeType) { resolveCodecLabel(addonFormat, mimeType) }
    val isLossless = remember(codecLabel) {
        codecLabel.contains("FLAC", ignoreCase = true) ||
            codecLabel.contains("ALAC", ignoreCase = true) ||
            codecLabel.contains("WAV", ignoreCase = true) ||
            codecLabel.contains("LOSSLESS", ignoreCase = true)
    }

    val providerSummary = remember(song.id, song.contentUriString, song.path, addonSourceName, streamUri) {
        resolveProviderSummary(song, addonSourceName, streamUri)
    }

    val signalNodes = remember(
        codecLabel,
        isLossless,
        sampleRate,
        bitDepth,
        bitrate,
        channelCount,
        mimeType,
        providerSummary,
        hardwareInfo
    ) {
        buildSignalPathNodes(
            codecLabel = codecLabel,
            isLossless = isLossless,
            sampleRate = sampleRate,
            bitDepth = bitDepth,
            bitrate = bitrate,
            channelCount = channelCount,
            mimeType = mimeType,
            providerSummary = providerSummary,
            hardwareInfo = hardwareInfo
        )
    }

    val qualityTier = remember(isLossless, bitDepth, sampleRate, bitrate) {
        when {
            isLossless && ((bitDepth ?: 0) >= 24 || (sampleRate ?: 0) > 48_000) -> "Hi-Res"
            isLossless -> "Lossless"
            (bitrate ?: 0) >= 256_000 -> "High"
            (bitrate ?: 0) >= 128_000 -> "Standard"
            else -> "Stream"
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = themeColors.surfaceContainerLow,
        contentColor = themeColors.onSurface,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        MaterialTheme(
            colorScheme = themeColors,
            typography = MaterialTheme.typography,
            shapes = MaterialTheme.shapes
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = "Signal path",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = themeColors.onSurface
                        )
                        Text(
                            text = "${song.title} • ${song.displayArtist}",
                            style = MaterialTheme.typography.bodySmall,
                            color = themeColors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    if (!audioMetaLabel.isNullOrBlank()) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = themeColors.surfaceContainerHighest,
                            contentColor = themeColors.onSurface
                        ) {
                            Text(
                                text = audioMetaLabel,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }
                }

                // Vertical Signal Path Pipeline
                Column(modifier = Modifier.fillMaxWidth()) {
                    signalNodes.forEachIndexed { index, node ->
                        SignalPathNodeRow(
                            node = node,
                            isLast = index == signalNodes.lastIndex,
                            nodeBg = themeColors.surfaceContainerHigh,
                            nodeFg = themeColors.primary,
                            lineColor = themeColors.outlineVariant.copy(alpha = 0.7f),
                            titleColor = themeColors.onSurface,
                            primaryColor = themeColors.onSurface,
                            accentColor = themeColors.primary,
                            mutedColor = themeColors.onSurfaceVariant
                        )
                    }
                }

                // Summary Metric Card (Quality + Output Rate)
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    color = themeColors.surfaceContainerHigh
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = "Quality",
                                style = MaterialTheme.typography.labelMedium,
                                color = themeColors.onSurfaceVariant
                            )
                            Text(
                                text = qualityTier,
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold,
                                color = themeColors.onSurface
                            )
                        }

                        Box(
                            modifier = Modifier
                                .width(1.dp)
                                .height(36.dp)
                                .background(themeColors.outlineVariant.copy(alpha = 0.5f))
                        )

                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = "Pipeline",
                                style = MaterialTheme.typography.labelMedium,
                                color = themeColors.onSurfaceVariant
                            )
                            Text(
                                text = formatSampleRateKhz(sampleRate ?: hardwareInfo.outputSampleRateHz),
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold,
                                color = themeColors.onSurface
                            )
                        }
                    }
                }

                // Source & Stream Info Footer Table
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Stream details",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = themeColors.primary
                    )

                    FooterKeyValueRow("Provider", providerSummary.streamProvider, themeColors.onSurfaceVariant, themeColors.onSurface)
                    FooterKeyValueRow("Source type", providerSummary.sourceType, themeColors.onSurfaceVariant, themeColors.onSurface)
                    FooterKeyValueRow("Track origin", providerSummary.trackOrigin, themeColors.onSurfaceVariant, themeColors.onSurface)
                    if (!providerSummary.hostOrFile.isNullOrBlank()) {
                        FooterKeyValueRow(
                            if (providerSummary.isLocal) "File" else "Host",
                            providerSummary.hostOrFile,
                            themeColors.onSurfaceVariant,
                            themeColors.onSurface
                        )
                    }
                    if (!mimeType.isNullOrBlank()) {
                        FooterKeyValueRow("MIME type", mimeType, themeColors.onSurfaceVariant, themeColors.onSurface)
                    }
                    FooterKeyValueRow("Route", hardwareInfo.activeRouteName, themeColors.onSurfaceVariant, themeColors.onSurface)
                }

                HorizontalDivider(color = themeColors.outlineVariant.copy(alpha = 0.35f))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onDismiss) {
                        Text(
                            text = "Close",
                            fontWeight = FontWeight.SemiBold,
                            color = themeColors.primary
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SignalPathNodeRow(
    node: SignalPathNode,
    isLast: Boolean,
    nodeBg: Color,
    nodeFg: Color,
    lineColor: Color,
    titleColor: Color,
    primaryColor: Color,
    accentColor: Color,
    mutedColor: Color
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Left timeline column (node badge + vertical connector + arrow)
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .width(34.dp)
                .fillMaxHeight()
        ) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(nodeBg),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = node.symbol,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = nodeFg
                )
            }
            if (!isLast) {
                Box(
                    modifier = Modifier
                        .width(1.5.dp)
                        .weight(1f)
                        .background(lineColor)
                )
                Text(
                    text = "↓",
                    fontSize = 11.sp,
                    color = mutedColor,
                    lineHeight = 12.sp
                )
                Box(
                    modifier = Modifier
                        .width(1.5.dp)
                        .height(10.dp)
                        .background(lineColor)
                )
            }
        }

        // Right node content
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(bottom = if (isLast) 4.dp else 18.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = node.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                textDecoration = TextDecoration.Underline,
                color = titleColor
            )
            node.primaryLines.forEachIndexed { idx, line ->
                Text(
                    text = line,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (idx == 0) FontWeight.Medium else FontWeight.Normal,
                    color = if (idx == 0 && node.highlightPrimaryFirstLine) accentColor else primaryColor,
                    textDecoration = if (idx == 0 && node.highlightPrimaryFirstLine) TextDecoration.Underline else TextDecoration.None
                )
            }
            if (node.subDetails.isNotEmpty()) {
                Spacer(modifier = Modifier.height(4.dp))
                node.subDetails.forEach { detail ->
                    Text(
                        text = detail.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = mutedColor
                    )
                    Text(
                        text = detail.value,
                        style = MaterialTheme.typography.bodySmall,
                        color = primaryColor,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(bottom = 3.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun FooterKeyValueRow(
    label: String,
    value: String,
    labelColor: Color,
    valueColor: Color
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = labelColor,
            modifier = Modifier.padding(end = 12.dp)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = valueColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private data class ProviderSummary(
    val streamProvider: String,
    val sourceType: String,
    val trackOrigin: String,
    val hostOrFile: String?,
    val isLocal: Boolean
)

private fun resolveProviderSummary(
    song: Song,
    addonSourceName: String?,
    streamUri: String?
): ProviderSummary {
    val contentUri = song.contentUriString
    val lowerContent = contentUri.lowercase(Locale.US)
    val lowerStream = streamUri?.lowercase(Locale.US).orEmpty()

    val isLocalFile = !lowerContent.startsWith("youtube://") &&
        !lowerContent.startsWith("mornye://") &&
        !lowerContent.startsWith("addon://") &&
        !lowerContent.startsWith("http://") &&
        !lowerContent.startsWith("https://")

    val streamProvider = when {
        !addonSourceName.isNullOrBlank() -> addonSourceName
        lowerStream.contains("saavncdn.com") || lowerStream.contains("jiosaavn") -> "JioSaavn"
        lowerStream.contains("googlevideo.com") || lowerStream.contains("youtube") -> "YouTube Music"
        isLocalFile -> "Local Storage"
        lowerContent.startsWith("mornye://") -> "Extension Source"
        lowerContent.startsWith("addon://") -> "Add-on Source"
        lowerContent.startsWith("youtube://") -> "YouTube Music"
        else -> "Direct Stream"
    }

    val sourceType = when {
        !addonSourceName.isNullOrBlank() && lowerContent.startsWith("mornye://") -> "Mornye Extension"
        !addonSourceName.isNullOrBlank() && lowerContent.startsWith("addon://") -> "Add-on"
        !addonSourceName.isNullOrBlank() -> "Extension / Add-on"
        isLocalFile -> "Offline File"
        lowerStream.contains("saavncdn.com") -> "Fallback Stream"
        else -> "Online Stream"
    }

    val trackOrigin = when {
        lowerContent.startsWith("mornye://") -> "Extension Search"
        lowerContent.startsWith("addon://") -> "Add-on Search"
        lowerContent.startsWith("youtube://") || song.id.startsWith("youtube_") -> "YouTube Music"
        isLocalFile -> "Device Library"
        else -> "External URL"
    }

    val hostOrFile = if (isLocalFile) {
        song.path.substringAfterLast('/').takeIf { it.isNotBlank() }
    } else {
        runCatching { streamUri?.let { Uri.parse(it).host } }.getOrNull()
    }

    return ProviderSummary(
        streamProvider = streamProvider,
        sourceType = sourceType,
        trackOrigin = trackOrigin,
        hostOrFile = hostOrFile,
        isLocal = isLocalFile
    )
}

private fun resolveCodecLabel(addonFormat: String?, mimeType: String?): String {
    if (!addonFormat.isNullOrBlank()) return addonFormat.uppercase(Locale.US)
    return when (mimeType?.lowercase(Locale.US)) {
        "audio/flac", "audio/x-flac" -> "FLAC"
        "audio/alac" -> "ALAC"
        "audio/wav", "audio/x-wav", "audio/raw" -> "WAV"
        "audio/opus" -> "Opus"
        "audio/mp4a-latm", "audio/mp4", "audio/aac" -> "AAC"
        "audio/mpeg" -> "MP3"
        "audio/vorbis", "audio/ogg" -> "Vorbis"
        else -> mimeType?.substringAfter('/')?.uppercase(Locale.US) ?: "Audio"
    }
}

private fun formatSampleRateKhz(sampleRateHz: Int): String {
    if (sampleRateHz <= 0) return "48 kHz"
    return if (sampleRateHz % 1000 == 0) {
        "${sampleRateHz / 1000} kHz"
    } else {
        String.format(Locale.US, "%.1f kHz", sampleRateHz / 1000.0)
    }
}

private fun buildSignalPathNodes(
    codecLabel: String,
    isLossless: Boolean,
    sampleRate: Int?,
    bitDepth: Int?,
    bitrate: Int?,
    channelCount: Int?,
    mimeType: String?,
    providerSummary: ProviderSummary,
    hardwareInfo: LiveAudioHardwareInfo
): List<SignalPathNode> {
    val sourcePrimary = buildList {
        add(codecLabel)
        if (sampleRate != null && sampleRate > 0) add(formatSampleRateKhz(sampleRate))
        if (bitDepth != null && bitDepth > 0) {
            add("$bitDepth bit")
        } else if (bitrate != null && bitrate > 0) {
            add("${(bitrate / 1000).coerceAtLeast(1)} kbps")
        } else if (isLossless) {
            add("Lossless")
        }
    }
    val sourceSubs = buildList {
        add(SignalPathDetail("Provider", "${providerSummary.streamProvider} (${providerSummary.sourceType})"))
        if (bitrate != null && bitrate > 0 && bitDepth != null && bitDepth > 0) {
            add(SignalPathDetail("Bitrate", "${(bitrate / 1000).coerceAtLeast(1)} kbps"))
        }
        if (channelCount != null && channelCount > 0) {
            val ch = when (channelCount) {
                1 -> "Mono (1 ch)"
                2 -> "Stereo (2 ch)"
                else -> "$channelCount channels"
            }
            add(SignalPathDetail("Channels", ch))
        }
        if (!mimeType.isNullOrBlank()) {
            add(SignalPathDetail("Container / MIME", mimeType))
        }
    }

    val dspSampleRate = formatSampleRateKhz(sampleRate ?: hardwareInfo.outputSampleRateHz)
    val dspSubs = buildList {
        add(SignalPathDetail("Engine", "Media3 / ExoPlayer • Float32 pipeline"))
        if (hardwareInfo.framesPerBuffer > 0) {
            val bufferMs = (hardwareInfo.framesPerBuffer * 1000L) / hardwareInfo.outputSampleRateHz.coerceAtLeast(1)
            add(SignalPathDetail("Buffer", "${hardwareInfo.framesPerBuffer} frames (~${bufferMs} ms)"))
        }
    }

    val outputPrimary = listOf(
        "Android AudioTrack",
        formatSampleRateKhz(hardwareInfo.outputSampleRateHz),
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) "32-bit float / PCM" else "16-bit PCM"
    )
    val outputSubs = buildList {
        val resampling = if (sampleRate != null && sampleRate > 0 && sampleRate != hardwareInfo.outputSampleRateHz) {
            "Resampled (${formatSampleRateKhz(sampleRate)} → ${formatSampleRateKhz(hardwareInfo.outputSampleRateHz)})"
        } else {
            "Native sample rate match"
        }
        add(SignalPathDetail("Mixer", resampling))
    }

    val devicePrimary = listOf(
        hardwareInfo.activeDeviceLabel,
        formatSampleRateKhz(hardwareInfo.outputSampleRateHz)
    )

    return listOf(
        SignalPathNode(
            symbol = "♪",
            title = "Source",
            primaryLines = sourcePrimary,
            subDetails = sourceSubs
        ),
        SignalPathNode(
            symbol = "≈",
            title = "DSP",
            primaryLines = listOf(dspSampleRate),
            subDetails = dspSubs
        ),
        SignalPathNode(
            symbol = "◎",
            title = "Volume Control",
            primaryLines = listOf("System Volume", "${hardwareInfo.volumePercent}%"),
            subDetails = listOf(SignalPathDetail("Stream", "STREAM_MUSIC"))
        ),
        SignalPathNode(
            symbol = "ψ",
            title = "Output",
            primaryLines = outputPrimary,
            subDetails = outputSubs,
            highlightPrimaryFirstLine = true
        ),
        SignalPathNode(
            symbol = "◉",
            title = "Output Device",
            primaryLines = devicePrimary,
            subDetails = listOf(SignalPathDetail("Route", hardwareInfo.activeRouteName))
        )
    )
}

private fun queryLiveAudioHardwareInfo(context: Context): LiveAudioHardwareInfo {
    val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    val sampleRate = audioManager
        ?.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)
        ?.toIntOrNull()
        ?.takeIf { it > 0 }
        ?: 48_000
    val framesPerBuffer = audioManager
        ?.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)
        ?.toIntOrNull()
        ?.takeIf { it > 0 }
        ?: 0

    val volumePercent = if (audioManager != null) {
        val cur = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        ((cur * 100f) / max).toInt().coerceIn(0, 100)
    } else 100

    val outputs = audioManager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)?.toList().orEmpty()
    val preferredExternal = outputs.firstOrNull { device ->
        device.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
            device.type == AudioDeviceInfo.TYPE_USB_DEVICE ||
            device.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
            device.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
            device.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && device.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
    }

    val (deviceLabel, routeName, isExternal) = if (preferredExternal != null) {
        val typeLabel = when (preferredExternal.type) {
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE -> "USB Audio DAC / Headset"
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Wired Headphones"
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "Bluetooth Audio"
            else -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && preferredExternal.type == AudioDeviceInfo.TYPE_BLE_HEADSET) {
                "Bluetooth LE Audio"
            } else {
                "External Output"
            }
        }
        val product = preferredExternal.productName?.toString()?.trim().orEmpty()
        val route = if (product.isNotBlank() && !product.equals(Build.MODEL, ignoreCase = true)) {
            "$typeLabel • $product"
        } else {
            typeLabel
        }
        Triple(typeLabel, route, true)
    } else {
        Triple("Android Default Output", "Speaker • ${Build.MODEL}", false)
    }

    return LiveAudioHardwareInfo(
        outputSampleRateHz = sampleRate,
        framesPerBuffer = framesPerBuffer,
        volumePercent = volumePercent,
        activeRouteName = routeName,
        activeDeviceLabel = deviceLabel,
        isExternalDevice = isExternal
    )
}
