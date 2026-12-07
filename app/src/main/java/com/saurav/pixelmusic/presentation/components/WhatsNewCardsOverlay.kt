@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.saurav.pixelmusic.presentation.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.saurav.pixelmusic.BuildConfig
import com.saurav.pixelmusic.ui.theme.GoogleSansRounded
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import racra.compose.smooth_corner_rect_library.AbsoluteSmoothCornerShape
import kotlin.math.abs
import kotlin.math.hypot

enum class WhatsNewIconType {
    WRAPPED,
    SPARKLES,
    MUSIC_NOTE,
    WAVEFORM,
    PALETTE,
    ROCKET
}

data class WhatsNewFeatureCard(
    val id: String,
    val pillLabel: String,
    val title: String,
    val description: String,
    val imageUrl: String? = null,
    val iconType: WhatsNewIconType = WhatsNewIconType.SPARKLES,
    val accentIndex: Int = 0
)

data class WhatsNewOverlayState(
    val isVisible: Boolean = false,
    val versionName: String = BuildConfig.VERSION_NAME,
    val cards: List<WhatsNewFeatureCard> = emptyList()
)

object WhatsNewOverlayController {
    private val _state = MutableStateFlow(WhatsNewOverlayState())
    val state: StateFlow<WhatsNewOverlayState> = _state.asStateFlow()

    fun show(versionName: String, rawChangelog: String?) {
        val effectiveChangelog = rawChangelog
            ?.takeIf { it.isNotBlank() && !it.startsWith("Welcome to the latest version", ignoreCase = true) }
            ?: BuildConfig.LOCAL_WHATS_NEW
        val cards = buildWhatsNewCards(versionName, effectiveChangelog)
        _state.value = WhatsNewOverlayState(
            isVisible = true,
            versionName = versionName,
            cards = cards
        )
    }

    fun dismiss() {
        _state.value = _state.value.copy(isVisible = false)
    }
}

private fun buildWhatsNewCards(versionName: String, rawChangelog: String?): List<WhatsNewFeatureCard> {
    val parsed = parseChangelogToCards(versionName, rawChangelog)
    if (parsed.isNotEmpty()) return parsed

    return if (BuildConfig.IS_OFFLINE_EDITION) {
        listOf(
            WhatsNewFeatureCard(
                id = "offline_wrapped",
                pillLabel = "NEW IN v$versionName",
                title = "Pixel Wrapped",
                description = "Relive your top tracks, favorite artists, and listening persona right inside the Offline edition.",
                iconType = WhatsNewIconType.WRAPPED,
                accentIndex = 0
            ),
            WhatsNewFeatureCard(
                id = "offline_ringtone",
                pillLabel = "AUDIO TOOLS",
                title = "Ringtone Trimmer",
                description = "Trim any local track with precision waveform handles and set it directly as your ringtone.",
                iconType = WhatsNewIconType.WAVEFORM,
                accentIndex = 1
            ),
            WhatsNewFeatureCard(
                id = "offline_art",
                pillLabel = "LIBRARY",
                title = "Online Cover Art Fetcher",
                description = "Missing album art? Fetch crisp artwork for your local songs straight from the song editor.",
                iconType = WhatsNewIconType.PALETTE,
                accentIndex = 2
            )
        )
    } else {
        listOf(
            WhatsNewFeatureCard(
                id = "ytm_wrapped",
                pillLabel = "NEW IN v$versionName",
                title = "Pixel Wrapped",
                description = "Your offline and YouTube Music plays come together in a rich, animated year-in-review story.",
                iconType = WhatsNewIconType.WRAPPED,
                accentIndex = 0
            ),
            WhatsNewFeatureCard(
                id = "ytm_sync",
                pillLabel = "LIBRARY & SYNC",
                title = "Seamless Sync",
                description = "Pull-to-refresh your library for instant background YouTube Music syncing and smoother playback.",
                iconType = WhatsNewIconType.MUSIC_NOTE,
                accentIndex = 1
            ),
            WhatsNewFeatureCard(
                id = "ytm_expressive",
                pillLabel = "DESIGN",
                title = "Material Expressive",
                description = "Refined animations, tonal surfaces, and smoother transitions across every screen.",
                iconType = WhatsNewIconType.PALETTE,
                accentIndex = 2
            )
        )
    }
}

private fun parseChangelogToCards(versionName: String, rawChangelog: String?): List<WhatsNewFeatureCard> {
    if (rawChangelog.isNullOrBlank()) return emptyList()
    val cards = mutableListOf<WhatsNewFeatureCard>()
    var pendingImageUrl: String? = null
    val iconCycle = WhatsNewIconType.entries

    val lines = rawChangelog.lines()
    for (rawLine in lines) {
        val line = rawLine.trim()
        if (line.isEmpty() || line.matches(Regex("^-{3,}|_{3,}|\\*{3,}$"))) continue

        val lower = line.lowercase()
        if (lower.contains("pixelmusic.pages.dev") || lower.contains("download page") || lower.contains("apk page")) {
            continue
        }

        val mdImg = Regex("""^!\[.*?\]\((https?://[^\s)]+)\)""").find(line)?.groupValues?.getOrNull(1)
        val htmlImg = Regex("""^<img\s+[^>]*src=["'](https?://[^"']+)["'][^>]*>""", RegexOption.IGNORE_CASE).find(line)?.groupValues?.getOrNull(1)
        val directImg = Regex("""^(https?://[^\s]+?\.(?:png|jpg|jpeg|webp|gif|svg)(?:\?[^\s]*)?)$""", RegexOption.IGNORE_CASE).find(line)?.groupValues?.getOrNull(1)
        val mediaUrl = mdImg ?: htmlImg ?: directImg
        if (mediaUrl != null) {
            if (cards.isNotEmpty() && cards.last().imageUrl == null) {
                cards[cards.lastIndex] = cards.last().copy(imageUrl = mediaUrl)
            } else {
                pendingImageUrl = mediaUrl
            }
            continue
        }

        // Skip version title lines like "## v4.5.4" or "What's new"
        if (line.startsWith("#") && line.length < 40 && (line.contains("v", ignoreCase = true) || line.contains("what's new", ignoreCase = true))) {
            continue
        }

        val cleaned = line
            .removePrefix("- ")
            .removePrefix("* ")
            .removePrefix("• ")
            .replace(Regex("^#+\\s*"), "")
            .trim()
        if (cleaned.length < 6) continue

        // Split "**Title:** Description" or "Title: Description"
        val boldColonSplit = Regex("""^(?:[^\p{L}\p{N}]+\s*)?\*\*(.+?)\*\*\s*(.+)$""").find(cleaned)
        val colonSplit = Regex("""^([^:]{3,44}):\s+(.+)$""").find(cleaned.replace("**", ""))

        val (rawTitle, rawDesc) = when {
            boldColonSplit != null -> {
                val t = boldColonSplit.groupValues[1].trim().trimEnd(':', '-', '–', '—')
                val d = boldColonSplit.groupValues[2].trim().trimStart(':', '-', '–', '—', ' ')
                t to d
            }
            colonSplit != null -> colonSplit.groupValues[1].trim() to colonSplit.groupValues[2].trim()
            else -> {
                val plain = cleaned.replace("**", "")
                val words = plain.split(" ")
                if (words.size > 5) {
                    words.take(3).joinToString(" ") to plain
                } else {
                    plain to "Included in PixelMusic $versionName."
                }
            }
        }

        val idx = cards.size
        cards.add(
            WhatsNewFeatureCard(
                id = "changelog_$idx",
                pillLabel = if (idx == 0) "NEW IN $versionName" else "WHAT'S NEW",
                title = rawTitle,
                description = rawDesc,
                imageUrl = pendingImageUrl,
                iconType = iconCycle[idx % iconCycle.size],
                accentIndex = idx
            )
        )
        pendingImageUrl = null
        if (cards.size >= 12) break
    }
    return cards
}

@Composable
fun WhatsNewCardsOverlayHost() {
    val state by WhatsNewOverlayController.state.collectAsStateWithLifecycle()
    if (!state.isVisible || state.cards.isEmpty()) return

    WhatsNewCardsOverlay(
        cards = state.cards,
        onDismiss = { WhatsNewOverlayController.dismiss() }
    )
}

@Composable
private fun WhatsNewCardsOverlay(
    cards: List<WhatsNewFeatureCard>,
    onDismiss: () -> Unit
) {
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    var currentIndex by remember(cards) { mutableIntStateOf(0) }
    var isClosing by remember { mutableStateOf(false) }

    // MusicRecognitionOverlay-inspired spring entrance & exit
    val offscreenStartY = with(density) { -180.dp.toPx() }
    val cardDropOffsetY = remember { Animatable(offscreenStartY) }
    val cardScale = remember { Animatable(0.76f) }
    val cardAlpha = remember { Animatable(0f) }
    val rootAlpha = remember { Animatable(0f) }

    val triggerDismiss: () -> Unit = {
        if (!isClosing) {
            isClosing = true
        }
    }

    BackHandler(enabled = !isClosing) {
        triggerDismiss()
    }

    LaunchedEffect(Unit) {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        launch {
            rootAlpha.animateTo(1f, animationSpec = tween(durationMillis = 300))
        }
        launch {
            cardDropOffsetY.animateTo(
                targetValue = 0f,
                animationSpec = spring(dampingRatio = 0.78f, stiffness = 220f)
            )
        }
        launch {
            cardScale.animateTo(
                targetValue = 1f,
                animationSpec = spring(dampingRatio = 0.78f, stiffness = 220f)
            )
        }
        launch {
            cardAlpha.animateTo(1f, animationSpec = tween(durationMillis = 320))
        }
    }

    LaunchedEffect(isClosing) {
        if (isClosing) {
            launch { rootAlpha.animateTo(0f, animationSpec = tween(durationMillis = 250)) }
            launch {
                cardDropOffsetY.animateTo(
                    targetValue = offscreenStartY * 0.6f,
                    animationSpec = spring(dampingRatio = 0.85f, stiffness = 260f)
                )
            }
            launch {
                cardScale.animateTo(0.84f, animationSpec = tween(durationMillis = 230, easing = FastOutSlowInEasing))
            }
            cardAlpha.animateTo(0f, animationSpec = tween(durationMillis = 220))
            onDismiss()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(50f)
            .graphicsLayer { alpha = rootAlpha.value }
            .background(Color.Black.copy(alpha = 0.60f)),
        contentAlignment = Alignment.Center
    ) {
        // Card stack centered on screen
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .graphicsLayer {
                    translationY = cardDropOffsetY.value
                    scaleX = cardScale.value
                    scaleY = cardScale.value
                    alpha = cardAlpha.value
                },
            contentAlignment = Alignment.Center
        ) {
            val visibleCards = cards.drop(currentIndex).take(3)
            visibleCards.asReversed().forEachIndexed { reversedIdx, card ->
                val stackPos = visibleCards.size - 1 - reversedIdx
                key(card.id) {
                    val dragX = remember { Animatable(0f) }
                    val dragY = remember { Animatable(0f) }
                    var isDismissingCard by remember { mutableStateOf(false) }

                    val dismissThresholdPx = with(density) { 110.dp.toPx() }
                    val dragFraction = (hypot(dragX.value, dragY.value) / dismissThresholdPx).coerceIn(0f, 1f)

                    val targetScale = when (stackPos) {
                        0 -> 1f
                        1 -> 0.94f + (0.06f * dragFraction)
                        else -> 0.88f + (0.06f * dragFraction)
                    }
                    val targetOffsetY = with(density) {
                        when (stackPos) {
                            0 -> 0.dp.toPx()
                            1 -> 14.dp.toPx() * (1f - dragFraction * 0.5f)
                            else -> 28.dp.toPx() * (1f - dragFraction * 0.3f)
                        }
                    }
                    val targetAlpha = when (stackPos) {
                        0 -> 1f - (dragFraction * 0.18f)
                        1 -> 0.94f
                        else -> 0.78f
                    }

                    val cardModifier = Modifier
                        .widthIn(max = 348.dp)
                        .fillMaxWidth()
                        .zIndex((10 - stackPos).toFloat())
                        .graphicsLayer {
                            translationX = if (stackPos == 0) dragX.value else 0f
                            translationY = (if (stackPos == 0) dragY.value else 0f) + targetOffsetY
                            rotationZ = if (stackPos == 0) (dragX.value / 26f).coerceIn(-12f, 12f) else 0f
                            scaleX = targetScale
                            scaleY = targetScale
                            alpha = targetAlpha
                        }
                        .then(
                            if (stackPos == 0 && !isDismissingCard && !isClosing) {
                                Modifier.pointerInput(card.id) {
                                    detectDragGestures(
                                        onDragEnd = {
                                            scope.launch {
                                                val dist = hypot(dragX.value, dragY.value)
                                                if (dist > dismissThresholdPx) {
                                                    isDismissingCard = true
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    val flyX = if (abs(dragX.value) > 20f) {
                                                        if (dragX.value > 0) 1100f else -1100f
                                                    } else 0f
                                                    val flyY = if (abs(dragY.value) > abs(dragX.value)) {
                                                        if (dragY.value > 0) 900f else -900f
                                                    } else dragY.value * 1.4f
                                                    launch {
                                                        dragX.animateTo(flyX, tween(220, easing = FastOutSlowInEasing))
                                                    }
                                                    dragY.animateTo(flyY, tween(220, easing = FastOutSlowInEasing))
                                                    if (currentIndex + 1 >= cards.size) {
                                                        triggerDismiss()
                                                    } else {
                                                        currentIndex += 1
                                                    }
                                                } else {
                                                    launch { dragX.animateTo(0f, spring(dampingRatio = 0.72f, stiffness = 360f)) }
                                                    dragY.animateTo(0f, spring(dampingRatio = 0.72f, stiffness = 360f))
                                                }
                                            }
                                        },
                                        onDragCancel = {
                                            scope.launch {
                                                launch { dragX.animateTo(0f, spring(dampingRatio = 0.72f, stiffness = 360f)) }
                                                dragY.animateTo(0f, spring(dampingRatio = 0.72f, stiffness = 360f))
                                            }
                                        },
                                        onDrag = { change, dragAmount ->
                                            change.consume()
                                            scope.launch {
                                                dragX.snapTo(dragX.value + dragAmount.x)
                                                dragY.snapTo(dragY.value + dragAmount.y)
                                            }
                                        }
                                    )
                                }
                            } else Modifier
                        )

                    WhatsNewExpressiveCard(
                        card = card,
                        index = currentIndex + stackPos,
                        totalCount = cards.size,
                        modifier = cardModifier
                    )
                }
            }
        }

        // Bottom Skip All pill + card counter
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 28.dp)
                .graphicsLayer { alpha = cardAlpha.value },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                cards.forEachIndexed { idx, _ ->
                    val isActive = idx == currentIndex
                    Box(
                        modifier = Modifier
                            .height(6.dp)
                            .width(if (isActive) 22.dp else 6.dp)
                            .clip(CircleShape)
                            .background(
                                if (isActive) MaterialTheme.colorScheme.primaryContainer
                                else Color.White.copy(alpha = 0.38f)
                            )
                    )
                }
            }

            FilledTonalButton(
                onClick = triggerDismiss,
                shape = CircleShape,
                contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurface
                )
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Skip",
                    fontFamily = GoogleSansRounded,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp
                )
            }
        }
    }
}

@Composable
private fun WhatsNewExpressiveCard(
    card: WhatsNewFeatureCard,
    index: Int,
    totalCount: Int,
    modifier: Modifier = Modifier
) {
    val containerColor: Color
    val onContainerColor: Color
    val pillBgColor: Color
    val pillTextColor: Color
    val heroShape: Shape

    when (card.accentIndex % 3) {
        0 -> {
            containerColor = MaterialTheme.colorScheme.primaryContainer
            onContainerColor = MaterialTheme.colorScheme.onPrimaryContainer
            pillBgColor = MaterialTheme.colorScheme.primary
            pillTextColor = MaterialTheme.colorScheme.onPrimary
            heroShape = MaterialShapes.Cookie9Sided.toShape()
        }
        1 -> {
            containerColor = MaterialTheme.colorScheme.tertiaryContainer
            onContainerColor = MaterialTheme.colorScheme.onTertiaryContainer
            pillBgColor = MaterialTheme.colorScheme.tertiary
            pillTextColor = MaterialTheme.colorScheme.onTertiary
            heroShape = MaterialShapes.Sunny.toShape()
        }
        else -> {
            containerColor = MaterialTheme.colorScheme.secondaryContainer
            onContainerColor = MaterialTheme.colorScheme.onSecondaryContainer
            pillBgColor = MaterialTheme.colorScheme.secondary
            pillTextColor = MaterialTheme.colorScheme.onSecondary
            heroShape = MaterialShapes.Clover4Leaf.toShape()
        }
    }

    val infiniteTransition = rememberInfiniteTransition(label = "whats_new_hero_spin")
    val slowRotate by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 22000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "whats_new_shape_rotate"
    )

    val cardShape = AbsoluteSmoothCornerShape(
        cornerRadiusTL = 32.dp,
        smoothnessAsPercentTR = 60,
        cornerRadiusTR = 32.dp,
        smoothnessAsPercentTL = 60,
        cornerRadiusBL = 32.dp,
        smoothnessAsPercentBR = 60,
        cornerRadiusBR = 32.dp,
        smoothnessAsPercentBL = 60
    )

    Surface(
        modifier = modifier,
        shape = cardShape,
        color = containerColor,
        tonalElevation = 8.dp,
        shadowElevation = 14.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            // Top row: Feature Pill + Card Index Pill
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = CircleShape,
                    color = pillBgColor
                ) {
                    Text(
                        text = card.pillLabel.uppercase(),
                        fontFamily = GoogleSansRounded,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp,
                        letterSpacing = 0.8.sp,
                        color = pillTextColor,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }

                Surface(
                    shape = CircleShape,
                    color = onContainerColor.copy(alpha = 0.12f)
                ) {
                    Text(
                        text = "${index + 1} / $totalCount",
                        fontFamily = GoogleSansRounded,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 12.sp,
                        color = onContainerColor,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }

            // Expressive Hero Media or Material Shape Artwork
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(150.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(onContainerColor.copy(alpha = 0.08f)),
                contentAlignment = Alignment.Center
            ) {
                if (!card.imageUrl.isNullOrBlank()) {
                    SmartImage(
                        model = card.imageUrl,
                        contentDescription = card.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(104.dp)
                            .graphicsLayer { rotationZ = slowRotate }
                            .clip(heroShape)
                            .background(pillBgColor.copy(alpha = 0.22f))
                    )
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .clip(CircleShape)
                            .background(pillBgColor),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = iconForWhatsNewType(card.iconType),
                            contentDescription = null,
                            tint = pillTextColor,
                            modifier = Modifier.size(32.dp)
                        )
                    }
                }
            }

            // Big Expressive Header + Description
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = card.title,
                    fontFamily = GoogleSansRounded,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 26.sp,
                    lineHeight = 30.sp,
                    color = onContainerColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = card.description,
                    style = MaterialTheme.typography.bodyMedium,
                    fontSize = 15.sp,
                    lineHeight = 22.sp,
                    color = onContainerColor.copy(alpha = 0.86f),
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Subtle swipe hint pill
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    tint = onContainerColor.copy(alpha = 0.55f),
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = "Swipe card to continue",
                    fontFamily = GoogleSansRounded,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = onContainerColor.copy(alpha = 0.58f)
                )
            }
        }
    }
}

private fun iconForWhatsNewType(type: WhatsNewIconType): ImageVector = when (type) {
    WhatsNewIconType.WRAPPED -> Icons.Rounded.Star
    WhatsNewIconType.SPARKLES -> Icons.Rounded.Star
    WhatsNewIconType.MUSIC_NOTE -> Icons.Rounded.PlayArrow
    WhatsNewIconType.WAVEFORM -> Icons.Rounded.Favorite
    WhatsNewIconType.PALETTE -> Icons.Rounded.Refresh
    WhatsNewIconType.ROCKET -> Icons.Rounded.Share
}
