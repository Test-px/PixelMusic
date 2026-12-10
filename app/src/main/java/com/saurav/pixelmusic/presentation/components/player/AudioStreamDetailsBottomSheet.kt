@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.saurav.pixelmusic.data.model.Song
import com.saurav.pixelmusic.presentation.components.LocalMaterialTheme
import com.saurav.pixelmusic.presentation.components.SmoothModalBottomSheet
import com.saurav.pixelmusic.presentation.viewmodel.PlaybackAudioMetadata
import com.saurav.pixelmusic.ui.theme.GoogleSansRounded
import java.util.Locale

private data class AudioDetailRow(
    val label: String,
    val value: String
)

private data class ProviderSummary(
    val streamProvider: String,
    val sourceType: String,
    val trackOrigin: String,
    val hostOrFile: String?,
    val isLocal: Boolean
)

private data class LiveAudioHardwareInfo(
    val outputSampleRateHz: Int,
    val framesPerBuffer: Int,
    val volumePercent: Int,
    val activeRouteName: String,
    val activeDeviceLabel: String
)

@Composable
internal fun AudioStreamDetailsBottomSheet(
    song: Song,
    playbackAudioMetadata: PlaybackAudioMetadata,
    audioMetaLabel: String?,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val themeColors = LocalMaterialTheme.current
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
    )
    val sheetShape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp)

    val isMetadataForCurrent = playbackAudioMetadata.mediaId == null || playbackAudioMetadata.mediaId == song.id
    val mimeType = (if (isMetadataForCurrent) playbackAudioMetadata.mimeType else null) ?: song.mimeType
    val bitrate = (if (isMetadataForCurrent) playbackAudioMetadata.bitrate else null) ?: song.bitrate
    val sampleRate = (if (isMetadataForCurrent) playbackAudioMetadata.addonSampleRate ?: playbackAudioMetadata.sampleRate else null)
        ?: song.sampleRate
    val bitDepth = if (isMetadataForCurrent) playbackAudioMetadata.addonBitDepth ?: playbackAudioMetadata.bitDepth else null
    val channelCount = if (isMetadataForCurrent) playbackAudioMetadata.channelCount else null
    val addonFormat = if (isMetadataForCurrent) playbackAudioMetadata.addonFormat else null
    val addonSourceName = if (isMetadataForCurrent) playbackAudioMetadata.addonSourceName else null
    val addonSourceKind = if (isMetadataForCurrent) playbackAudioMetadata.addonSourceKind else null
    val streamUri = if (isMetadataForCurrent) playbackAudioMetadata.streamUri else null

    val hardwareInfo = remember(context) { queryLiveAudioHardwareInfo(context) }
    val codecLabel = remember(addonFormat, mimeType) { resolveCodecLabel(addonFormat, mimeType) }
    val isLossless = remember(codecLabel) {
        codecLabel.contains("FLAC", ignoreCase = true) ||
            codecLabel.contains("ALAC", ignoreCase = true) ||
            codecLabel.contains("WAV", ignoreCase = true) ||
            codecLabel.contains("LOSSLESS", ignoreCase = true)
    }
    val qualityTier = remember(isLossless, bitDepth, sampleRate, bitrate) {
        when {
            isLossless && ((bitDepth ?: 0) >= 24 || (sampleRate ?: 0) > 48_000) -> "Hi-Res Lossless"
            isLossless -> "Lossless"
            (bitrate ?: 0) >= 256_000 -> "High Quality"
            (bitrate ?: 0) >= 128_000 -> "Standard"
            else -> "Stream"
        }
    }

    val providerSummary = remember(song.id, song.contentUriString, song.path, addonSourceName, addonSourceKind, streamUri, isLossless) {
        resolveProviderSummary(song, addonSourceName, addonSourceKind, streamUri, isLossless)
    }

    val quickChips = remember(codecLabel, sampleRate, bitDepth, bitrate, channelCount) {
        buildList {
            add(codecLabel)
            if (sampleRate != null && sampleRate > 0) add(formatSampleRateKhz(sampleRate))
            if (bitDepth != null && bitDepth > 0) add("$bitDepth-bit")
            if (bitrate != null && bitrate > 0) add("${(bitrate / 1000).coerceAtLeast(1)} kbps")
            if (channelCount != null && channelCount > 0) {
                add(if (channelCount == 2) "Stereo" else if (channelCount == 1) "Mono" else "${channelCount}ch")
            }
        }
    }

    val sourceRows = remember(providerSummary) {
        buildList {
            add(AudioDetailRow("Stream Provider", providerSummary.streamProvider))
            add(AudioDetailRow("Source Type", providerSummary.sourceType))
            add(AudioDetailRow("Track Origin", providerSummary.trackOrigin))
            if (!providerSummary.hostOrFile.isNullOrBlank()) {
                add(AudioDetailRow(if (providerSummary.isLocal) "File" else "Stream Host", providerSummary.hostOrFile))
            }
        }
    }

    val formatRows = remember(codecLabel, qualityTier, sampleRate, bitDepth, bitrate, channelCount, mimeType, isLossless) {
        buildList {
            add(AudioDetailRow("Codec", codecLabel))
            add(AudioDetailRow("Quality Tier", qualityTier))
            if (sampleRate != null && sampleRate > 0) {
                add(AudioDetailRow("Sample Rate", formatSampleRateKhz(sampleRate)))
            }
            if (bitDepth != null && bitDepth > 0) {
                add(AudioDetailRow("Bit Depth", "$bitDepth-bit"))
            }
            if (bitrate != null && bitrate > 0) {
                add(AudioDetailRow("Bitrate", "${(bitrate / 1000).coerceAtLeast(1)} kbps"))
            } else if (isLossless) {
                add(AudioDetailRow("Bitrate", "Variable (Lossless)"))
            }
            if (channelCount != null && channelCount > 0) {
                val chLabel = when (channelCount) {
                    1 -> "Mono (1 ch)"
                    2 -> "Stereo (2 ch)"
                    else -> "$channelCount channels"
                }
                add(AudioDetailRow("Channels", chLabel))
            }
            if (!mimeType.isNullOrBlank()) {
                add(AudioDetailRow("MIME Type", mimeType))
            }
        }
    }

    val outputRows = remember(sampleRate, hardwareInfo) {
        val resamplingLabel = if (sampleRate != null && sampleRate > 0 && sampleRate != hardwareInfo.outputSampleRateHz) {
            "Resampled (${formatSampleRateKhz(sampleRate)} → ${formatSampleRateKhz(hardwareInfo.outputSampleRateHz)})"
        } else {
            "Native match (${formatSampleRateKhz(hardwareInfo.outputSampleRateHz)})"
        }
        buildList {
            add(AudioDetailRow("DSP Engine", "Media3 / ExoPlayer • Float32"))
            add(AudioDetailRow("Output", "Android AudioTrack • ${formatSampleRateKhz(hardwareInfo.outputSampleRateHz)}"))
            add(AudioDetailRow("Mixer", resamplingLabel))
            if (hardwareInfo.framesPerBuffer > 0) {
                val bufferMs = (hardwareInfo.framesPerBuffer * 1000L) / hardwareInfo.outputSampleRateHz.coerceAtLeast(1)
                add(AudioDetailRow("Buffer", "${hardwareInfo.framesPerBuffer} frames (~${bufferMs} ms)"))
            }
            add(AudioDetailRow("System Volume", "${hardwareInfo.volumePercent}%"))
            add(AudioDetailRow("Output Device", hardwareInfo.activeRouteName))
        }
    }

    SmoothModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        dragHandle = null,
        containerColor = Color.Transparent,
        shape = sheetShape,
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) }
    ) {
        MaterialTheme(
            colorScheme = themeColors,
            typography = MaterialTheme.typography,
            shapes = MaterialTheme.shapes
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(sheetShape)
                    .background(themeColors.surfaceContainerHigh)
                    .navigationBarsPadding()
                    .padding(bottom = 16.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // PixelMusic drag handle pill
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 12.dp, bottom = 2.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .width(36.dp)
                                .height(4.dp)
                                .clip(CircleShape)
                                .background(themeColors.onSurfaceVariant.copy(alpha = 0.35f))
                        )
                    }

                    // Compact header (fixed above scroll area)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = "Audio & Signal Details",
                                style = MaterialTheme.typography.titleLarge,
                                fontFamily = GoogleSansRounded,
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

                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = themeColors.primaryContainer,
                            contentColor = themeColors.onPrimaryContainer
                        ) {
                            Text(
                                text = qualityTier,
                                style = MaterialTheme.typography.labelMedium,
                                fontFamily = GoogleSansRounded,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }

                    // Compact scrollable body (capped height so it never opens full-page)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 430.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        // Quick spec pills + Signal chain strip card
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(22.dp),
                            color = themeColors.surfaceContainerLowest
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    quickChips.forEach { chip ->
                                        Surface(
                                            shape = RoundedCornerShape(999.dp),
                                            color = themeColors.secondaryContainer.copy(alpha = 0.75f),
                                            contentColor = themeColors.onSecondaryContainer
                                        ) {
                                            Text(
                                                text = chip,
                                                style = MaterialTheme.typography.labelSmall,
                                                fontFamily = GoogleSansRounded,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                            )
                                        }
                                    }
                                }

                                // Compact horizontal signal flow strip
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(14.dp),
                                    color = themeColors.surfaceContainerHigh.copy(alpha = 0.75f)
                                ) {
                                    Text(
                                        text = "$codecLabel → Media3 DSP → AudioTrack (${formatSampleRateKhz(hardwareInfo.outputSampleRateHz)}) → ${hardwareInfo.activeDeviceLabel}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = themeColors.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                    )
                                }
                            }
                        }

                        // Grouped Expressive Section Cards
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(22.dp)),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            ExpressiveDetailsCard(
                                title = "Source & Provider",
                                badgeText = "SRC",
                                badgeBg = themeColors.primaryContainer,
                                badgeFg = themeColors.onPrimaryContainer,
                                rows = sourceRows,
                                shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp, bottomStart = 6.dp, bottomEnd = 6.dp),
                                cardColor = themeColors.surfaceContainerLowest,
                                titleColor = themeColors.onSurface,
                                labelColor = themeColors.onSurfaceVariant,
                                valueColor = themeColors.onSurface,
                                dividerColor = themeColors.outlineVariant.copy(alpha = 0.35f)
                            )

                            ExpressiveDetailsCard(
                                title = "Audio Format",
                                badgeText = "FMT",
                                badgeBg = themeColors.secondaryContainer,
                                badgeFg = themeColors.onSecondaryContainer,
                                rows = formatRows,
                                shape = RoundedCornerShape(6.dp),
                                cardColor = themeColors.surfaceContainerLowest,
                                titleColor = themeColors.onSurface,
                                labelColor = themeColors.onSurfaceVariant,
                                valueColor = themeColors.onSurface,
                                dividerColor = themeColors.outlineVariant.copy(alpha = 0.35f)
                            )

                            ExpressiveDetailsCard(
                                title = "Output & Signal Path",
                                badgeText = "OUT",
                                badgeBg = themeColors.tertiaryContainer,
                                badgeFg = themeColors.onTertiaryContainer,
                                rows = outputRows,
                                shape = RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp, bottomStart = 22.dp, bottomEnd = 22.dp),
                                cardColor = themeColors.surfaceContainerLowest,
                                titleColor = themeColors.onSurface,
                                labelColor = themeColors.onSurfaceVariant,
                                valueColor = themeColors.onSurface,
                                dividerColor = themeColors.outlineVariant.copy(alpha = 0.35f)
                            )
                        }

                        Spacer(modifier = Modifier.height(4.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun ExpressiveDetailsCard(
    title: String,
    badgeText: String,
    badgeBg: Color,
    badgeFg: Color,
    rows: List<AudioDetailRow>,
    shape: RoundedCornerShape,
    cardColor: Color,
    titleColor: Color,
    labelColor: Color,
    valueColor: Color,
    dividerColor: Color
) {
    if (rows.isEmpty()) return
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = shape,
        color = cardColor
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(badgeBg)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = badgeText,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = GoogleSansRounded,
                        fontWeight = FontWeight.Bold,
                        color = badgeFg
                    )
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontFamily = GoogleSansRounded,
                    fontWeight = FontWeight.Bold,
                    color = titleColor
                )
            }

            rows.forEachIndexed { index, row ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = row.label,
                        style = MaterialTheme.typography.bodySmall,
                        color = labelColor,
                        modifier = Modifier.padding(end = 12.dp)
                    )
                    Text(
                        text = row.value,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = valueColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (index < rows.lastIndex) {
                    HorizontalDivider(color = dividerColor)
                }
            }
        }
    }
}

private fun resolveProviderSummary(
    song: Song,
    addonSourceName: String?,
    addonSourceKind: String?,
    streamUri: String?,
    isLossless: Boolean
): ProviderSummary {
    val contentUri = song.contentUriString
    val lowerContent = contentUri.lowercase(Locale.US)
    val lowerStream = streamUri?.lowercase(Locale.US).orEmpty()

    val isLocalFile = !lowerContent.startsWith("youtube://") &&
        !lowerContent.startsWith("mornye://") &&
        !lowerContent.startsWith("addon://") &&
        !lowerContent.startsWith("http://") &&
        !lowerContent.startsWith("https://")

    val isHttpStream = lowerStream.startsWith("http://") || lowerStream.startsWith("https://")

    val streamProvider = when {
        !addonSourceName.isNullOrBlank() -> addonSourceName
        lowerStream.contains("saavncdn.com") || lowerStream.contains("jiosaavn") -> "JioSaavn"
        lowerStream.contains("googlevideo.com") -> "YouTube Music"
        isLocalFile -> "Local Storage"
        // YouTube Music never serves FLAC/ALAC/WAV; lossless without active metadata is a cached external stream
        isLossless -> "External Source (Cached)"
        lowerContent.startsWith("mornye://") -> "Extension Source"
        lowerContent.startsWith("addon://") -> "Add-on Source"
        lowerContent.startsWith("youtube://") -> "YouTube Music"
        else -> "Direct Stream"
    }

    val sourceType = when {
        !addonSourceKind.isNullOrBlank() -> addonSourceKind
        !addonSourceName.isNullOrBlank() && lowerContent.startsWith("mornye://") -> "Mornye Extension"
        !addonSourceName.isNullOrBlank() && lowerContent.startsWith("addon://") -> "Add-on"
        !addonSourceName.isNullOrBlank() -> "Extension / Add-on"
        isLocalFile -> "Offline File"
        isLossless -> "Cached Lossless Stream"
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
    } else if (isHttpStream) {
        runCatching { streamUri?.let { Uri.parse(it).host }?.takeIf { it.isNotBlank() } }.getOrNull()
    } else {
        null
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

    val (deviceLabel, routeName) = if (preferredExternal != null) {
        val typeLabel = when (preferredExternal.type) {
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE -> "USB Audio DAC"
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
        typeLabel to route
    } else {
        "Speaker" to "Speaker • ${Build.MODEL}"
    }

    return LiveAudioHardwareInfo(
        outputSampleRateHz = sampleRate,
        framesPerBuffer = framesPerBuffer,
        volumePercent = volumePercent,
        activeRouteName = routeName,
        activeDeviceLabel = deviceLabel
    )
}
