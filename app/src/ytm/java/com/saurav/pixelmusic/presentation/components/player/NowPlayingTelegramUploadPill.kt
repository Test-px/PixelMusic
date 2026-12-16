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
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.graphics.StrokeCap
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
import com.saurav.pixelmusic.data.notifications.NotificationTransferItem
import com.saurav.pixelmusic.data.notifications.TransferStage
import com.saurav.pixelmusic.data.telegram.TelegramUploadManager
import com.saurav.pixelmusic.presentation.components.SmartImage
import com.saurav.pixelmusic.ui.theme.GoogleSansRounded
import kotlinx.coroutines.launch
import racra.compose.smooth_corner_rect_library.AbsoluteSmoothCornerShape

private val EmphasizedDecelerateEasing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

/**
 * Top-left Now Playing control powered by Material 3 Container Transform
 * (`SharedTransitionLayout` + `Modifier.sharedBounds()`):
 *
 * - When NO lossless track is available or transferring: renders the standard 44dp circular
 *   Now Playing close button (↓).
 * - When a lossless track IS available: smoothly expands into a Material You Expressive
 *   rounded-rectangular card showing album art, metadata, format & exact file size, lyrics
 *   readiness, target chat, and Upload/Dismiss actions.
 * - Tapping Upload smoothly container-transforms the card back into the same 44dp circular
 *   Telegram button (never vanishing) and keeps that button active with a live progress ring
 *   until download + upload complete; tapping it anytime re-opens the card with live status
 *   and Pause/Resume/Cancel controls.
 * - Once the transfer finishes (or is dismissed/cancelled), it reverts to the ↓ close button.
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
    val transfers by NotificationTransferHub.transfers.collectAsStateWithLifecycle()

    val cleanCurrentId = remember(currentSongId) {
        currentSongId?.removePrefix("youtube://")?.removePrefix("youtube_")?.takeIf { it.isNotBlank() }
    }
    val suggested = remember(suggestedBySongId, cleanCurrentId) {
        cleanCurrentId?.let { suggestedBySongId[it] }
    }
    val activeTransfer = remember(transfers, cleanCurrentId) {
        val transferId = cleanCurrentId?.let { "tg_$it" } ?: return@remember null
        transfers.firstOrNull { item ->
            item.id == transferId && (item.isOngoing || item.stage == TransferStage.FAILED)
        }
    }

    val hasLosslessControl = suggested != null || activeTransfer != null
    if (!showDefaultCollapseButton && !hasLosslessControl) {
        return
    }

    // Auto-open once via container transform when lossless becomes available for this song.
    var isCardExpanded by remember(cleanCurrentId) { mutableStateOf(false) }
    var hasAutoOpened by remember(cleanCurrentId) { mutableStateOf(false) }

    LaunchedEffect(suggested?.candidate?.youtubeId, hasLosslessControl) {
        if (suggested != null && !hasAutoOpened) {
            hasAutoOpened = true
            isCardExpanded = true
        } else if (!hasLosslessControl) {
            isCardExpanded = false
        }
    }

    BackHandler(enabled = hasLosslessControl && isCardExpanded) {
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

    val displayBytes = activeTransfer?.totalBytes?.takeIf { it > 0L }
        ?: suggested?.candidate?.fileSizeBytes?.takeIf { it > 0L }
    val sizeText = displayBytes?.let { NotificationTransferHub.formatBytes(it) }

    val lyricsLabel = remember(currentLyrics, activeTransfer?.hasLyricsEmbedded) {
        when {
            activeTransfer?.hasLyricsEmbedded == true -> "Lyrics embedded"
            currentLyrics?.synced?.isNotEmpty() == true -> "Synced lyrics"
            currentLyrics?.plain?.isNotEmpty() == true -> "Lyrics ready"
            else -> "Auto-embeds lyrics"
        }
    }

    val containerBoundsTransform = remember {
        BoundsTransform { _, _ ->
            tween(durationMillis = 480, easing = EmphasizedDecelerateEasing)
        }
    }
    val cookieShape = MaterialShapes.Cookie9Sided.toShape()
    val expandedCardShape = remember { AbsoluteSmoothCornerShape(28.dp, 60) }

    val smoothTransferProgress by animateFloatAsState(
        targetValue = (activeTransfer?.progress ?: 0f).coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 220, easing = LinearOutSlowInEasing),
        label = "lossless_transfer_progress"
    )

    Box(modifier = modifier.fillMaxSize()) {
        // Outside-tap scrim: tapping anywhere outside the expanded card glides it back into the circle button
        AnimatedVisibility(
            visible = hasLosslessControl && isCardExpanded,
            enter = fadeIn(tween(280, easing = LinearOutSlowInEasing)),
            exit = fadeOut(tween(200, easing = FastOutLinearInEasing))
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
                targetState = hasLosslessControl && isCardExpanded,
                transitionSpec = {
                    if (targetState) {
                        fadeIn(tween(durationMillis = 240, delayMillis = 120, easing = LinearOutSlowInEasing))
                            .togetherWith(fadeOut(tween(durationMillis = 120, easing = FastOutLinearInEasing)))
                    } else {
                        fadeIn(tween(durationMillis = 200, delayMillis = 110, easing = LinearOutSlowInEasing))
                            .togetherWith(fadeOut(tween(durationMillis = 120, easing = FastOutLinearInEasing)))
                    }
                },
                label = "flac_container_transform"
            ) { expanded ->
                if (!expanded) {
                    // Collapsed 44dp circular button:
                    // - Normal ↓ close button when NO lossless is available or transferring
                    // - Telegram lossless button (with live progress ring while active) that re-opens the card
                    Surface(
                        shape = CircleShape,
                        color = if (hasLosslessControl) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            topBarButtonBg
                        },
                        tonalElevation = if (hasLosslessControl) 4.dp else 0.dp,
                        shadowElevation = if (hasLosslessControl) 4.dp else 0.dp,
                        modifier = Modifier
                            .sharedBounds(
                                sharedContentState = sharedState,
                                animatedVisibilityScope = this@AnimatedContent,
                                boundsTransform = containerBoundsTransform,
                                enter = fadeIn(tween(200, delayMillis = 100, easing = LinearOutSlowInEasing)),
                                exit = fadeOut(tween(110, easing = FastOutLinearInEasing)),
                                resizeMode = SharedTransitionScope.ResizeMode.scaleToBounds(
                                    ContentScale.Crop,
                                    Alignment.TopStart
                                ),
                                clipInOverlayDuringTransition = OverlayClip(CircleShape)
                            )
                            .size(44.dp)
                            .clip(CircleShape)
                            .clickable(enabled = enabled) {
                                if (hasLosslessControl) {
                                    isCardExpanded = true
                                } else {
                                    triggerCollapse()
                                }
                            }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            if (activeTransfer != null) {
                                // Live circular progress ring while download + upload are running
                                if (activeTransfer.stage == TransferStage.QUEUED ||
                                    activeTransfer.stage == TransferStage.EMBEDDING_LYRICS ||
                                    (activeTransfer.isActivelyTransferring && smoothTransferProgress <= 0.01f)
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(38.dp),
                                        strokeWidth = 2.6.dp,
                                        color = MaterialTheme.colorScheme.primary,
                                        trackColor = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.14f)
                                    )
                                } else {
                                    CircularProgressIndicator(
                                        progress = { smoothTransferProgress },
                                        modifier = Modifier.size(38.dp),
                                        strokeWidth = 2.6.dp,
                                        strokeCap = StrokeCap.Round,
                                        color = if (activeTransfer.stage == TransferStage.FAILED) {
                                            MaterialTheme.colorScheme.error
                                        } else {
                                            MaterialTheme.colorScheme.primary
                                        },
                                        trackColor = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.14f)
                                    )
                                }
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.Send,
                                    contentDescription = "Open lossless transfer status",
                                    tint = if (activeTransfer.stage == TransferStage.FAILED) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    },
                                    modifier = Modifier.size(16.dp)
                                )
                            } else if (hasLosslessControl) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.Send,
                                    contentDescription = "Open lossless upload info",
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
                    // Expanded Material You Expressive rounded-rectangular lossless info / live transfer card
                    val title = activeTransfer?.title ?: suggested?.candidate?.title ?: return@AnimatedContent
                    val artist = activeTransfer?.artist ?: suggested?.candidate?.artist.orEmpty()
                    val album = suggested?.candidate?.album.orEmpty()
                    val formatBadge = activeTransfer?.formatBadge ?: suggested?.candidate?.formatLabel ?: "FLAC"
                    val targetLabel = activeTransfer?.targetLabel ?: suggested?.targetChatTitle ?: "Telegram"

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
                                enter = fadeIn(tween(240, delayMillis = 120, easing = LinearOutSlowInEasing)),
                                exit = fadeOut(tween(120, easing = FastOutLinearInEasing)),
                                resizeMode = SharedTransitionScope.ResizeMode.scaleToBounds(
                                    ContentScale.Crop,
                                    Alignment.TopStart
                                ),
                                clipInOverlayDuringTransition = OverlayClip(expandedCardShape)
                            )
                            .fillMaxWidth()
                            .clip(expandedCardShape)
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
                                        contentDescription = title,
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
                                        text = title,
                                        fontFamily = GoogleSansRounded,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = buildString {
                                            append(artist)
                                            if (album.isNotBlank()) {
                                                append(" • ")
                                                append(album)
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
                                            "$formatBadge • $sizeText"
                                        } else {
                                            "$formatBadge • Checking size…"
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
                                        text = targetLabel,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp)
                                    )
                                }
                            }

                            if (activeTransfer != null) {
                                // Live transfer progress & controls inside the re-opened card
                                ActiveTransferSection(
                                    item = activeTransfer,
                                    smoothProgress = smoothTransferProgress,
                                    onDismissAndCollapse = {
                                        isCardExpanded = false
                                        activeTransfer.onDismiss?.invoke()
                                    },
                                    onCancelAndCollapse = {
                                        isCardExpanded = false
                                        activeTransfer.onCancel?.invoke()
                                    }
                                )
                            } else if (suggested != null) {
                                // Ready-to-upload action row:
                                // - Dismiss reverts to ↓ close button
                                // - Upload smoothly collapses into the same circle button and keeps it active
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.End
                                ) {
                                    TextButton(
                                        onClick = {
                                            isCardExpanded = false
                                            uploadManager.dismissSuggestion(suggested.candidate.youtubeId)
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
                                            // Start upload first so NotificationTransferHub immediately has the
                                            // QUEUED item before collapsing smoothly into the circle button.
                                            uploadManager.startUpload(
                                                candidate = suggested.candidate,
                                                preloadedLyrics = currentLyrics
                                            )
                                            isCardExpanded = false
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
                                            text = if (suggested.candidate.isTelegramRemoteContribute) {
                                                "Contribute to PixelMusic Lossless"
                                            } else {
                                                "Upload to Telegram"
                                            },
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
}

@Composable
private fun ActiveTransferSection(
    item: NotificationTransferItem,
    smoothProgress: Float,
    onDismissAndCollapse: () -> Unit,
    onCancelAndCollapse: () -> Unit
) {
    val pct = (smoothProgress * 100f).toInt().coerceIn(0, 100)
    val stageText = when (item.stage) {
        TransferStage.QUEUED -> item.statusMessage ?: "Queued • Waiting for slot"
        TransferStage.PREPARING -> "Preparing lossless stream…"
        TransferStage.DOWNLOADING -> buildString {
            append("Downloading $pct%")
            if (item.speedBytesPerSec > 0L) {
                append(" • ")
                append(NotificationTransferHub.formatBytes(item.speedBytesPerSec))
                append("/s")
            }
        }
        TransferStage.EMBEDDING_LYRICS -> "Embedding lyrics & metadata…"
        TransferStage.UPLOADING -> buildString {
            append("Uploading to Telegram $pct%")
            if (item.speedBytesPerSec > 0L) {
                append(" • ")
                append(NotificationTransferHub.formatBytes(item.speedBytesPerSec))
                append("/s")
            }
        }
        TransferStage.PAUSED -> item.statusMessage ?: "Paused ($pct%)"
        TransferStage.FAILED -> item.errorMessage ?: "Upload failed"
        TransferStage.COMPLETED -> "Upload complete"
    }

    val bytesSummary = if (item.totalBytes > 0L && item.stage != TransferStage.FAILED) {
        "${NotificationTransferHub.formatBytes(item.transferredBytes)} / ${NotificationTransferHub.formatBytes(item.totalBytes)}"
    } else null

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = stageText,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (item.stage == TransferStage.FAILED) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (bytesSummary != null) {
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = bytesSummary,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (item.stage != TransferStage.FAILED) {
            if (item.stage == TransferStage.QUEUED || item.stage == TransferStage.EMBEDDING_LYRICS) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(CircleShape),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                )
            } else {
                LinearProgressIndicator(
                    progress = { smoothProgress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(CircleShape),
                    strokeCap = StrokeCap.Round,
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End
        ) {
            if (item.stage == TransferStage.FAILED) {
                TextButton(onClick = onDismissAndCollapse) {
                    Text(
                        text = "Dismiss",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (item.onRetry != null) {
                    Spacer(modifier = Modifier.width(8.dp))
                    FilledTonalButton(
                        onClick = { item.onRetry.invoke() },
                        shape = AbsoluteSmoothCornerShape(18.dp, 60),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        modifier = Modifier.height(38.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Retry", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                    }
                }
            } else {
                if (item.onCancel != null) {
                    TextButton(onClick = onCancelAndCollapse) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.error
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "Cancel",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
                if (item.onPause != null) {
                    Spacer(modifier = Modifier.width(8.dp))
                    FilledTonalButton(
                        onClick = { item.onPause.invoke() },
                        shape = AbsoluteSmoothCornerShape(18.dp, 60),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        modifier = Modifier.height(38.dp)
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.rounded_pause_filled_24),
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Pause", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                    }
                } else if (item.onResume != null) {
                    Spacer(modifier = Modifier.width(8.dp))
                    FilledTonalButton(
                        onClick = { item.onResume.invoke() },
                        shape = AbsoluteSmoothCornerShape(18.dp, 60),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        modifier = Modifier.height(38.dp)
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.rounded_play_arrow_filled_24),
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Resume", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}
