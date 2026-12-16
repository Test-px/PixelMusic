package com.saurav.pixelmusic.presentation.components.player

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.saurav.pixelmusic.R
import com.saurav.pixelmusic.data.model.Lyrics
import com.saurav.pixelmusic.data.notifications.NotificationTransferHub
import com.saurav.pixelmusic.data.telegram.TelegramUploadManager
import kotlinx.coroutines.launch
import racra.compose.smooth_corner_rect_library.AbsoluteSmoothCornerShape

/**
 * Unified Now Playing top-left close button (↓) that smoothly morphs itself into a persistent
 * Telegram FLAC upload pill when the currently loaded track has a lossless backup available,
 * and morphs smoothly from its top-left anchor into a Material You Expressive menu when tapped.
 *
 * Strictly gated to the currently loaded song ID so prefetched next tracks never overwrite
 * or prematurely vanish the current song's pill.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun NowPlayingTelegramUploadPill(
    uploadManager: TelegramUploadManager,
    currentSongId: String?,
    currentLyrics: Lyrics?,
    topBarButtonBg: Color,
    topBarIconColor: Color,
    onCollapse: () -> Unit,
    showDefaultCollapseButton: Boolean = true,
    enabled: Boolean = true,
    modifier: Modifier = Modifier
) {
    val suggestedBySongId by uploadManager.suggestedBySongId.collectAsStateWithLifecycle()
    val cleanCurrentId = remember(currentSongId) {
        currentSongId?.removePrefix("youtube://")?.removePrefix("youtube_")?.takeIf { it.isNotBlank() }
    }
    val suggested = remember(suggestedBySongId, cleanCurrentId) {
        cleanCurrentId?.let { suggestedBySongId[it] }
    }

    // Menu expansion state resets cleanly per song; never auto-dismisses the pill
    var menuExpanded by remember(cleanCurrentId) { mutableStateOf(false) }
    val showMorphingPill = suggested != null

    if (!showDefaultCollapseButton && !showMorphingPill) {
        return
    }

    val scope = rememberCoroutineScope()
    val collapseIconOffsetY = remember { Animatable(0f) }
    val collapseIconScale = remember { Animatable(1f) }
    val triggerCollapse: () -> Unit = {
        scope.launch {
            collapseIconOffsetY.snapTo(8f)
            collapseIconScale.snapTo(1.18f)
            launch {
                collapseIconOffsetY.animateTo(
                    0f,
                    spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow)
                )
            }
            launch {
                collapseIconScale.animateTo(
                    1f,
                    spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow)
                )
            }
        }
        onCollapse()
    }

    val cookieShape = MaterialShapes.Cookie9Sided.toShape()
    val cornerRadius by animateDpAsState(
        targetValue = if (menuExpanded && showMorphingPill) 28.dp else 22.dp,
        animationSpec = spring(
            dampingRatio = 0.80f,
            stiffness = 380f
        ),
        label = "tg_circle_morph_corner"
    )
    val badgeRotation by animateFloatAsState(
        targetValue = if (menuExpanded && showMorphingPill) 16f else 0f,
        animationSpec = spring(
            dampingRatio = 0.70f,
            stiffness = Spring.StiffnessLow
        ),
        label = "tg_circle_morph_badge_rot"
    )

    val containerShape = AbsoluteSmoothCornerShape(cornerRadius, 60)
    val sizeText = suggested?.candidate?.fileSizeBytes
        ?.takeIf { it > 0L }
        ?.let { NotificationTransferHub.formatBytes(it) }

    Surface(
        shape = containerShape,
        color = if (menuExpanded && showMorphingPill) {
            MaterialTheme.colorScheme.surfaceContainerHigh
        } else {
            topBarButtonBg
        },
        tonalElevation = if (menuExpanded && showMorphingPill) 8.dp else 0.dp,
        shadowElevation = if (menuExpanded && showMorphingPill) 14.dp else 0.dp,
        modifier = modifier
            .then(if (menuExpanded && showMorphingPill) Modifier.fillMaxWidth() else Modifier)
            .animateContentSize(
                animationSpec = spring(
                    dampingRatio = 0.80f,
                    stiffness = 360f
                ),
                alignment = Alignment.TopStart
            )
    ) {
        AnimatedContent(
            targetState = menuExpanded && showMorphingPill,
            transitionSpec = {
                (fadeIn(tween(180)) + scaleIn(
                    initialScale = 0.88f,
                    transformOrigin = TransformOrigin(0f, 0f),
                    animationSpec = spring(dampingRatio = 0.82f, stiffness = 380f)
                )).togetherWith(
                    fadeOut(tween(130)) + scaleOut(
                        targetScale = 0.90f,
                        transformOrigin = TransformOrigin(0f, 0f)
                    )
                )
            },
            label = "tg_down_button_to_menu_morph"
        ) { isMenuOpen ->
            if (!isMenuOpen) {
                // Single unified container: pure 44dp ↓ circle that smoothly expands into a pill
                Row(
                    modifier = Modifier.height(44.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Original ↓ player close button on the left (always functional)
                    if (showDefaultCollapseButton) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .clickable(enabled = enabled) { triggerCollapse() },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.rounded_keyboard_arrow_down_24),
                                contentDescription = stringResource(R.string.presentation_batch_g_player_cd_collapse),
                                tint = topBarIconColor,
                                modifier = Modifier.graphicsLayer {
                                    translationY = collapseIconOffsetY.value
                                    scaleX = collapseIconScale.value
                                    scaleY = collapseIconScale.value
                                }
                            )
                        }
                    }

                    // Smooth horizontal morph extension right out of the ↓ circle
                    AnimatedVisibility(
                        visible = showMorphingPill,
                        enter = expandHorizontally(
                            expandFrom = Alignment.Start,
                            animationSpec = spring(dampingRatio = 0.80f, stiffness = 340f)
                        ) + fadeIn(tween(200)),
                        exit = shrinkHorizontally(
                            shrinkTowards = Alignment.Start,
                            animationSpec = spring(dampingRatio = 0.85f, stiffness = 380f)
                        ) + fadeOut(tween(150))
                    ) {
                        val state = suggested ?: return@AnimatedVisibility
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(end = 6.dp)
                        ) {
                            if (showDefaultCollapseButton) {
                                Box(
                                    modifier = Modifier
                                        .width(1.dp)
                                        .height(18.dp)
                                        .background(topBarIconColor.copy(alpha = 0.18f))
                                )
                            }

                            Row(
                                modifier = Modifier
                                    .height(44.dp)
                                    .clip(CircleShape)
                                    .clickable(enabled = enabled) { menuExpanded = true }
                                    .padding(
                                        start = if (showDefaultCollapseButton) 10.dp else 14.dp,
                                        end = 6.dp
                                    ),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.Send,
                                    contentDescription = "Upload to Telegram",
                                    tint = topBarIconColor,
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    text = if (sizeText != null) {
                                        "${state.candidate.formatLabel} • $sizeText"
                                    } else {
                                        state.candidate.formatLabel
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = topBarIconColor,
                                    maxLines = 1
                                )
                            }

                            // Explicit dismiss (X) button — pill stays until tapped
                            Box(
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .clickable(enabled = enabled) {
                                        menuExpanded = false
                                        uploadManager.dismissSuggestion(state.candidate.youtubeId)
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Dismiss upload suggestion",
                                    tint = topBarIconColor.copy(alpha = 0.72f),
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        }
                    }
                }
            } else {
                // Anchored Material You Expressive Upload Menu morphing smoothly out of the pill
                val state = suggested ?: return@AnimatedContent
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Surface(
                            shape = cookieShape,
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier
                                .size(46.dp)
                                .graphicsLayer { rotationZ = badgeRotation }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.Send,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier
                                        .size(20.dp)
                                        .graphicsLayer { rotationZ = -badgeRotation }
                                )
                            }
                        }

                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = "Upload ${state.candidate.formatLabel} to Telegram",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = buildString {
                                    append(state.targetChatTitle)
                                    if (sizeText != null) {
                                        append(" • ")
                                        append(sizeText)
                                    }
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        IconButton(
                            onClick = { menuExpanded = false },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.KeyboardArrowUp,
                                contentDescription = "Collapse",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        IconButton(
                            onClick = {
                                menuExpanded = false
                                uploadManager.dismissSuggestion(state.candidate.youtubeId)
                            },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Dismiss",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Info,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = if (currentLyrics != null) {
                                    "Best matched lyrics will be embedded"
                                } else {
                                    "Embeds best lyrics • Progress in Notifications"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        FilledTonalButton(
                            onClick = {
                                menuExpanded = false
                                uploadManager.startUpload(
                                    candidate = state.candidate,
                                    preloadedLyrics = currentLyrics
                                )
                            },
                            shape = AbsoluteSmoothCornerShape(16.dp, 60),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            modifier = Modifier.height(38.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.Send,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (sizeText != null) "Upload ($sizeText)" else "Upload",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }
    }
}
