package com.saurav.pixelmusic.presentation.components.player

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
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
    val resolvedBg = containerColor ?: when (tier) {
        AudioQualityTier.HI_RES -> Color(0xFFD4A017).copy(alpha = 0.22f)
        AudioQualityTier.LOSSLESS -> contentColor.copy(alpha = 0.18f)
        AudioQualityTier.HIGH -> contentColor.copy(alpha = 0.15f)
        AudioQualityTier.STANDARD -> contentColor.copy(alpha = 0.12f)
    }
    val resolvedBorder = when (tier) {
        AudioQualityTier.HI_RES -> Color(0xFFE5B84B).copy(alpha = 0.55f)
        AudioQualityTier.LOSSLESS -> contentColor.copy(alpha = 0.30f)
        AudioQualityTier.HIGH -> contentColor.copy(alpha = 0.20f)
        AudioQualityTier.STANDARD -> contentColor.copy(alpha = 0.16f)
    }
    val resolvedFg = when (tier) {
        AudioQualityTier.HI_RES -> contentColor
        else -> contentColor.copy(alpha = 0.96f)
    }
    val iconTint = when (tier) {
        AudioQualityTier.HI_RES -> Color(0xFFF2C94C)
        else -> resolvedFg.copy(alpha = 0.88f)
    }
    val iconRes = when (tier) {
        AudioQualityTier.HI_RES -> R.drawable.rounded_auto_awesome_24
        AudioQualityTier.LOSSLESS, AudioQualityTier.HIGH, AudioQualityTier.STANDARD -> R.drawable.rounded_graphic_eq_24
    }

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(999.dp),
        color = resolvedBg,
        contentColor = resolvedFg,
        border = BorderStroke(0.75.dp, resolvedBorder),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = iconTint,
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
