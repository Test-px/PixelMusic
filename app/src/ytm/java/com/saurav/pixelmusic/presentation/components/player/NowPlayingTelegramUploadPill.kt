@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalSharedTransitionApi::class)

package com.saurav.pixelmusic.presentation.components.player

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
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
import androidx.compose.material3.TextButton
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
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
import com.saurav.pixelmusic.presentation.components.SmartImage
import com.saurav.pixelmusic.ui.theme.GoogleSansRounded
import kotlinx.coroutines.launch
import racra.compose.smooth_corner_rect_library.AbsoluteSmoothCornerShape

private val ContainerTransformEasing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

/**
 * Top-left Now Playing control powered by Material 3 Container Transform
 * (`SharedTransitionLayout` + `Modifier.sharedBounds()`):
 *
 * - When NO lossless FLAC is available for the current song: renders the standard 44dp circular
 *   Now Playing close button (↓).
 * - When a lossless FLAC IS available for the current song: transforms into a Material You
 *   Expressive rounded-rectangular card showing album art, metadata, file size, lyrics status,
 *   and Telegram upload action.
 * - Tapping outside the rounded-rectangular card (or pressing Back) container-transforms it back
 *   into a 44dp circular Telegram FLAC button (not the ↓ close button) so tapping it anytime
 *   re-opens the same rounded-rectangular upload card.
 * - Explicitly dismissing or starting the upload returns the slot to the normal ↓ close button.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NowPlayingTelegramUploadPill(
    uploadManager: TelegramUploadManager,
    currentSongId: String?,
    currentLyrics: Lyrics?,
    currentAlbumArtUri: String? = null,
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

    val isFlacAvailable = suggested != null
    if (!showDefaultCollapseButton && !isFlacAvailable) {
        return
    }

    // Track whether the rounded-rectangular FLAC card is currently expanded.
    // Auto-opens once via container transform when FLAC becomes available for this song.
    var isCardExpanded by remember(cleanCurrentId) { mutableStateOf(false) }
    var hasAutoOpened by remember(cleanCurrentId) { mutableStateOf(false) }

    LaunchedEffect(suggested?.candidate?.youtubeId) {
        if (suggested != null && !hasAutoOpened) {
            hasAutoOpened = true
            isCardExpanded = true
        } else if (suggested == null) {
            isCardExpanded = false
        }
    }

    BackHandler(enabled = isFlacAvailable && isCardExpanded) {
        isCardExpanded = false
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

    val sizeText = suggested?.candidate?.fileSizeBytes
        ?.takeIf { it > 0L }
        ?.let { NotificationTransferHub.formatBytes(it) }

    val lyricsLabel = remember(currentLyrics) {
        when {
            currentLyrics?.synced?.isNotEmpty() == true -> "Synced lyrics"
            currentLyrics?.plain?.isNotEmpty() == true -> "Lyrics ready"
            else -> "Auto-embeds lyrics"
        }
    }

    val containerBoundsTransform = remember {
        BoundsTransform { _, _ ->
            tween(durationMillis = 440, easing = ContainerTransformEasing)
        }
    }
    val cookieShape = MaterialShapes.Cookie9Sided.toShape()
    val expandedCardShape = remember { AbsoluteSmoothCornerShape(28.dp, 60) }

    Box(modifier = modifier.fillMaxSize()) {
        // Outside-tap scrim: tapping anywhere outside the expanded card transforms it back to the circle button
        AnimatedVisibility(
            visible = isFlacAvailable && isCardExpanded,
            enter = fadeIn(tween(260)),
            exit = fadeOut(tween(220))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.28f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        isCardExpanded = false
                    }
            )
        }

        // Material 3 Container Transform host anchored to the top-left button position
        SharedTransitionLayout(
            modifier = Modifier
                .align(Alignment.TopStart)
                .statusBarsPadding()
                .padding(start = 16.dp, end = 16.dp, top = 10.dp)
        ) {
            val sharedState = rememberSharedContentState(key = "now_playing_flac_container_transform")

            AnimatedContent(
                targetState = isFlacAvailable && isCardExpanded,
                transitionSpec = {
                    fadeIn(tween(280, easing = ContainerTransformEasing))
                        .togetherWith(fadeOut(tween(180)))
                },
                label = "flac_container_transform"
            ) { expanded ->
                if (!expanded) {
                    // Collapsed 44dp circular button:
                    // - Normal ↓ close button when NO FLAC is available
                    // - Telegram FLAC trigger button when FLAC IS available (re-opens the rounded-rect card)
                    Surface(
                        shape = CircleShape,
                        color = if (isFlacAvailable) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            topBarButtonBg
                        },
                        tonalElevation = if (isFlacAvailable) 4.dp else 0.dp,
                        shadowElevation = if (isFlacAvailable) 4.dp else 0.dp,
                        modifier = Modifier
                            .sharedBounds(
                                sharedContentState = sharedState,
                                animatedVisibilityScope = this@AnimatedContent,
                                boundsTransform = containerBoundsTransform,
                                resizeMode = SharedTransitionScope.ResizeMode.RemeasureToBounds,
                                clipInOverlayDuringTransition = OverlayClip(CircleShape)
                            )
                            .size(44.dp)
                            .clip(CircleShape)
                            .clickable(enabled = enabled) {
                                if (isFlacAvailable) {
                                    isCardExpanded = true
                                } else {
                                    triggerCollapse()
                                }
                            }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            if (isFlacAvailable) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.Send,
                                    contentDescription = "Open FLAC upload info",
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(19.dp)
                                )
                            } else {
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
                    }
                } else {
                    // Expanded Material You Expressive rounded-rectangular FLAC info & upload card
                    val state = suggested ?: return@AnimatedContent
                    Surface(
                        shape = expandedCardShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        tonalElevation = 8.dp,
                        shadowElevation = 16.dp,
                        modifier = Modifier
                            .sharedBounds(
                                sharedContentState = sharedState,
                                animatedVisibilityScope = this@AnimatedContent,
                                boundsTransform = containerBoundsTransform,
                                resizeMode = SharedTransitionScope.ResizeMode.RemeasureToBounds,
                                clipInOverlayDuringTransition = OverlayClip(expandedCardShape)
                            )
                            .fillMaxWidth()
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { /* consume taps inside card */ }
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            // Top metadata row: Album Art + Track Title / Artist / Album + Collapse button
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                if (!currentAlbumArtUri.isNullOrBlank()) {
                                    SmartImage(
                                        model = currentAlbumArtUri,
                                        contentDescription = state.candidate.title,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .size(56.dp)
                                            .clip(AbsoluteSmoothCornerShape(16.dp, 60))
                                    )
                                } else {
                                    Surface(
                                        shape = cookieShape,
                                        color = MaterialTheme.colorScheme.primaryContainer,
                                        modifier = Modifier.size(52.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Rounded.Send,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                                modifier = Modifier.size(22.dp)
                                            )
                                        }
                                    }
                                }

                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = state.candidate.title,
                                        fontFamily = GoogleSansRounded,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = buildString {
                                            append(state.candidate.artist)
                                            if (state.candidate.album.isNotBlank()) {
                                                append(" • ")
                                                append(state.candidate.album)
                                            }
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                IconButton(
                                    onClick = { isCardExpanded = false },
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.KeyboardArrowUp,
                                        contentDescription = "Minimize to circle button",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            }

                            // Expressive info chips: Format + File Size, Lyrics availability, Telegram target
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.primaryContainer
                                ) {
                                    Text(
                                        text = if (sizeText != null) {
                                            "${state.candidate.formatLabel} • $sizeText"
                                        } else {
                                            state.candidate.formatLabel
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp)
                                    )
                                }

                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.tertiaryContainer
                                ) {
                                    Text(
                                        text = lyricsLabel,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp)
                                    )
                                }

                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.secondaryContainer
                                ) {
                                    Text(
                                        text = state.targetChatTitle,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp)
                                    )
                                }
                            }

                            // Action row: Dismiss (reverts to ↓ close button) + Upload to Telegram
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.End
                            ) {
                                TextButton(
                                    onClick = {
                                        isCardExpanded = false
                                        uploadManager.dismissSuggestion(state.candidate.youtubeId)
                                    }
                                ) {
                                    Text(
                                        text = "Dismiss",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }

                                Spacer(modifier = Modifier.width(8.dp))

                                FilledTonalButton(
                                    onClick = {
                                        isCardExpanded = false
                                        uploadManager.startUpload(
                                            candidate = state.candidate,
                                            preloadedLyrics = currentLyrics
                                        )
                                    },
                                    shape = AbsoluteSmoothCornerShape(18.dp, 60),
                                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
                                    colors = ButtonDefaults.filledTonalButtonColors(
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        contentColor = MaterialTheme.colorScheme.onPrimary
                                    ),
                                    modifier = Modifier.height(40.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.Send,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "Upload to Telegram",
                                        style = MaterialTheme.typography.labelLarge,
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
}
