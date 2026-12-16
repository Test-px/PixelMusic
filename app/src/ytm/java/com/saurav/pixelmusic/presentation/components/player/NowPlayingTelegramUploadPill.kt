package com.saurav.pixelmusic.presentation.components.player

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.saurav.pixelmusic.data.model.Lyrics
import com.saurav.pixelmusic.data.notifications.NotificationTransferHub
import com.saurav.pixelmusic.data.telegram.TelegramUploadManager
import com.saurav.pixelmusic.data.telegram.TelegramUploadUiState
import racra.compose.smooth_corner_rect_library.AbsoluteSmoothCornerShape

/**
 * Top-area Now Playing pill that smoothly morphs into a Material You Expressive card
 * when the current lossless track isn't backed up to Telegram yet.
 * Works consistently across all Now Playing screen styles.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun NowPlayingTelegramUploadPill(
    uploadManager: TelegramUploadManager,
    currentSongId: String?,
    currentLyrics: Lyrics?,
    topBarButtonBg: Color,
    topBarIconColor: Color,
    modifier: Modifier = Modifier
) {
    val uploadState by uploadManager.uiState.collectAsStateWithLifecycle()
    val suggested = uploadState as? TelegramUploadUiState.Suggested
    val matchesCurrentSong = suggested != null && (
        currentSongId.isNullOrBlank() ||
            currentSongId == suggested.candidate.youtubeId ||
            currentSongId.contains(suggested.candidate.youtubeId)
        )

    var expanded by remember(suggested?.candidate?.youtubeId) { mutableStateOf(false) }

    // Smoothly auto-morph open once when a new eligible FLAC suggestion arrives
    LaunchedEffect(suggested?.candidate?.youtubeId, matchesCurrentSong) {
        if (matchesCurrentSong) {
            expanded = true
        }
    }

    val cookieShape = MaterialShapes.Cookie9Sided.toShape()
    val cornerRadius by animateDpAsState(
        targetValue = if (expanded) 28.dp else 22.dp,
        animationSpec = spring(
            dampingRatio = 0.78f,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "tg_morph_corner"
    )
    val badgeRotation by animateFloatAsState(
        targetValue = if (expanded) 18f else 0f,
        animationSpec = spring(
            dampingRatio = 0.68f,
            stiffness = Spring.StiffnessLow
        ),
        label = "tg_morph_badge_rot"
    )

    AnimatedVisibility(
        visible = matchesCurrentSong && suggested != null,
        enter = fadeIn(tween(220)) + scaleIn(
            initialScale = 0.86f,
            animationSpec = spring(
                dampingRatio = 0.78f,
                stiffness = Spring.StiffnessMediumLow
            )
        ),
        exit = fadeOut(tween(180)) + scaleOut(targetScale = 0.88f),
        modifier = modifier
    ) {
        val state = suggested ?: return@AnimatedVisibility
        val sizeText = state.candidate.fileSizeBytes
            ?.takeIf { it > 0L }
            ?.let { NotificationTransferHub.formatBytes(it) }

        val shape = AbsoluteSmoothCornerShape(cornerRadius, 60)

        Surface(
            shape = shape,
            color = if (expanded) {
                MaterialTheme.colorScheme.surfaceContainerHigh
            } else {
                topBarButtonBg
            },
            tonalElevation = if (expanded) 8.dp else 0.dp,
            shadowElevation = if (expanded) 10.dp else 0.dp,
            border = if (expanded) {
                BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.28f))
            } else {
                null
            },
            modifier = Modifier
                .then(if (expanded) Modifier.fillMaxWidth() else Modifier)
                .animateContentSize(
                    animationSpec = spring(
                        dampingRatio = 0.78f,
                        stiffness = Spring.StiffnessMediumLow
                    )
                )
        ) {
            AnimatedContent(
                targetState = expanded,
                transitionSpec = {
                    (fadeIn(tween(200)) + scaleIn(initialScale = 0.94f))
                        .togetherWith(fadeOut(tween(140)) + scaleOut(targetScale = 0.94f))
                },
                label = "tg_now_playing_morph"
            ) { isExpanded ->
                if (!isExpanded) {
                    // Compact Material You pill sitting cleanly in the Now Playing top bar
                    Row(
                        modifier = Modifier
                            .height(44.dp)
                            .clip(shape)
                            .clickable { expanded = true }
                            .padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Send,
                            contentDescription = "Upload to Telegram",
                            tint = topBarIconColor,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = if (sizeText != null) "${state.candidate.formatLabel} • $sizeText" else state.candidate.formatLabel,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = topBarIconColor,
                            maxLines = 1
                        )
                    }
                } else {
                    // Expanded Material You Expressive card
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
                                onClick = { expanded = false },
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
                                onClick = { uploadManager.dismissSuggestion() },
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
                                    expanded = false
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
}
