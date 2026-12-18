package com.saurav.pixelmusic.presentation.components.player

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.saurav.pixelmusic.R
import com.saurav.pixelmusic.ui.theme.GoogleSansRounded
import java.util.Locale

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

@Composable
fun AudioQualityBadge(
    label: String,
    contentColor: Color,
    modifier: Modifier = Modifier,
    containerColor: Color? = null,
) {
    val tier = remember(label) { detectAudioQualityTier(label) }

    if (tier == AudioQualityTier.HI_RES || tier == AudioQualityTier.LOSSLESS) {
        Surface(
            modifier = modifier
                .height(24.dp)
                .defaultMinSize(minWidth = 84.dp)
                .semantics { contentDescription = "Lossless" },
            shape = RoundedCornerShape(4.dp),
            color = Color.Transparent,
            contentColor = contentColor,
            border = BorderStroke(1.5.dp, contentColor),
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
        ) {
            Box(
                modifier = Modifier.padding(horizontal = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "LOSSLESS",
                    color = contentColor,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = FontFamily.SansSerif,
                        fontWeight = FontWeight.Bold,
                        fontSize = 10.5.sp,
                        letterSpacing = 0.84.sp,
                        lineHeight = 12.sp,
                    ),
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
        return
    }

    val colorScheme = MaterialTheme.colorScheme
    val (resolvedBg, resolvedFg) = if (containerColor != null) {
        containerColor to contentColor
    } else {
        when (tier) {
            AudioQualityTier.HIGH -> colorScheme.secondaryContainer to colorScheme.onSecondaryContainer
            else -> colorScheme.surfaceContainerHighest to colorScheme.onSurfaceVariant
        }
    }

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(999.dp),
        color = resolvedBg,
        contentColor = resolvedFg,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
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
