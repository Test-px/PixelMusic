package com.saurav.pixelmusic.presentation.components.player.info

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.saurav.pixelmusic.R
import com.saurav.pixelmusic.audiolab.audio.pass.AudioPass
import com.saurav.pixelmusic.presentation.screens.audiolab.LabColors

private val NodeSize = 40.dp
private val NodeTop = 12.dp
private val StageGap = 14.dp

@Composable
internal fun SignalPathSection(input: StatsInput, pass: PassFacts, levels: AudioPass.Levels?) {
    val context = LocalContext.current
    val stages = remember(input, pass) { buildSignalStages(context, input, pass) }
    val verdict = remember(input, pass, levels) { findSignal(input, pass, levels) }
    val checks = remember(verdict, input) { describeSignal(context, verdict, input) }
    val ink = LabColors.Primary
    val muted = LabColors.Secondary
    Column {
        stages.forEachIndexed { index, stage -> StageRow(stage, first = index == 0, last = index == stages.lastIndex, ink = ink, muted = muted) }
        Spacer(Modifier.height(16.dp))
        SignalInfoCard(modifier = Modifier.animateContentSize(spring(stiffness = 500f))) {
            SignalIntegrityContent(verdict.score, checks, ink = ink, muted = muted)
        }
    }
}

@Composable
private fun SignalInfoCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(LabColors.Card)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        content = content,
    )
}

@Composable
private fun StageRow(stage: SignalStage, first: Boolean, last: Boolean, ink: Color, muted: Color) {
    val rail = MaterialTheme.colorScheme.surfaceContainerHighest
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .drawBehind {
                val x = NodeSize.toPx() / 2
                val nodeMiddle = (NodeTop + NodeSize / 2).toPx()
                drawLine(
                    color = rail,
                    start = Offset(x, if (first) nodeMiddle else 0f),
                    end = Offset(x, if (last) nodeMiddle else size.height),
                    strokeWidth = 3.dp.toPx(),
                )
            },
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .padding(top = NodeTop)
                .size(NodeSize)
                .clip(CircleShape)
                .background(rail),
        ) {
            Icon(painterResource(stage.icon), contentDescription = null, tint = ink, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            SignalInfoCard(modifier = Modifier.animateContentSize(spring(stiffness = 500f))) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stage.title,
                        color = ink,
                        fontSize = 17.sp,
                        lineHeight = 21.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.02).em,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(10.dp))
                    stage.badge?.let { Badge(it) }
                }
                if (stage.lines.isNotEmpty()) Spacer(Modifier.height(8.dp))
                stage.lines.forEach { (label, value) ->
                    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                        Text(label, color = muted, fontSize = 12.sp, modifier = Modifier.weight(0.45f))
                        Text(value, color = ink, fontSize = 12.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.End, modifier = Modifier.weight(0.55f))
                    }
                }
            }
            if (!last) Spacer(Modifier.height(StageGap))
        }
    }
}

@Composable
private fun Badge(badge: SignalBadge) {
    val color = toneColor(badge.tone)
    Text(
        text = badge.text.uppercase(),
        color = color,
        fontSize = 10.sp,
        lineHeight = 12.sp,
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.1.em,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(color.copy(alpha = 0.14f))
            .padding(horizontal = 9.dp, vertical = 5.dp),
    )
}

@Composable
internal fun SignalIntegrityContent(score: Int, checks: List<SignalCheck>, ink: Color = LabColors.Primary, muted: Color = LabColors.Secondary) {
    val scoreColor = toneColor(
        when {
            score >= 95 -> SignalTone.GOOD
            score >= 70 -> SignalTone.WARN
            else -> SignalTone.BAD
        },
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = stringResource(R.string.signal_integrity),
            color = ink,
            fontSize = 19.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.02).em,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = stringResource(R.string.signal_score, score),
            color = scoreColor,
            fontSize = 26.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.02).em,
        )
    }
    Spacer(Modifier.height(12.dp))
    val track = ink.copy(alpha = 0.10f)
    Box(
        Modifier
            .fillMaxWidth()
            .height(6.dp)
            .drawBehind {
                val radius = CornerRadius(size.height / 2)
                drawRoundRect(color = track, cornerRadius = radius)
                drawRoundRect(color = scoreColor, size = Size(size.width * score / 100f, size.height), cornerRadius = radius)
            },
    )
    Spacer(Modifier.height(14.dp))
    checks.forEach { CheckRow(it, ink, muted) }
}

@Composable
private fun CheckRow(check: SignalCheck, ink: Color, muted: Color) {
    val tone = toneColor(check.tone)
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
        Text(
            text = check.label,
            color = muted,
            fontSize = 13.sp,
            lineHeight = 17.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(0.4f).padding(end = 10.dp),
        )
        Text(
            text = check.value,
            color = if (check.tone == SignalTone.WARN || check.tone == SignalTone.BAD) tone else ink,
            fontSize = 13.sp,
            lineHeight = 17.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(0.6f),
        )
        Spacer(Modifier.width(8.dp))
        Icon(painterResource(iconFor(check.tone)), contentDescription = null, tint = tone, modifier = Modifier.size(16.dp))
    }
}

private fun iconFor(tone: SignalTone): Int = when (tone) {
    SignalTone.GOOD -> R.drawable.ic_lab_check
    SignalTone.NEUTRAL -> R.drawable.rounded_error_outline_24
    SignalTone.WARN -> R.drawable.rounded_error_outline_24
    SignalTone.BAD -> R.drawable.rounded_error_outline_24
}

internal fun toneColor(tone: SignalTone): Color = when (tone) {
    SignalTone.GOOD -> Color(0xFF4CAF50)
    SignalTone.NEUTRAL -> Color(0xFF8E8E93)
    SignalTone.WARN -> Color(0xFFE5A93B)
    SignalTone.BAD -> Color(0xFFE56B62)
}
