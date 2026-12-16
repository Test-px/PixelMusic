package com.saurav.pixelmusic.presentation.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import com.saurav.pixelmusic.data.notifications.NotificationSheetController
import com.saurav.pixelmusic.data.notifications.NotificationTransferHub
import com.saurav.pixelmusic.data.notifications.NotificationTransferItem
import com.saurav.pixelmusic.data.notifications.TransferStage
import com.saurav.pixelmusic.edition.ActivityCategory
import com.saurav.pixelmusic.edition.ActivityFeedItem
import com.saurav.pixelmusic.edition.ActivityTargetType
import com.saurav.pixelmusic.edition.EditionHooksRegistry
import com.saurav.pixelmusic.edition.SuggestedArtistItem
import com.saurav.pixelmusic.presentation.model.SettingsCategory
import com.saurav.pixelmusic.presentation.navigation.Screen
import com.saurav.pixelmusic.presentation.navigation.navigateSafely
import com.saurav.pixelmusic.presentation.viewmodel.ActivityViewModel
import com.saurav.pixelmusic.presentation.viewmodel.PlayerViewModel
import com.saurav.pixelmusic.ui.theme.GoogleSansRounded
import com.saurav.pixelmusic.utils.InAppUpdater
import com.saurav.pixelmusic.utils.UpdateState
import kotlinx.coroutines.launch
import racra.compose.smooth_corner_rect_library.AbsoluteSmoothCornerShape

@Composable
fun NotificationTopSheetHost(
    navController: NavHostController,
    playerViewModel: PlayerViewModel,
    activityViewModel: ActivityViewModel
) {
    val isOpen by NotificationSheetController.isOpen.collectAsStateWithLifecycle()
    var renderOverlay by remember { mutableStateOf(false) }

    LaunchedEffect(isOpen) {
        if (isOpen) {
            renderOverlay = true
        }
    }

    if (renderOverlay) {
        NotificationTopSheet(
            visible = isOpen,
            navController = navController,
            playerViewModel = playerViewModel,
            activityViewModel = activityViewModel,
            onDismissFinished = {
                NotificationSheetController.close()
                renderOverlay = false
            }
        )
    }
}

@Composable
private fun NotificationTopSheet(
    visible: Boolean,
    navController: NavHostController,
    playerViewModel: PlayerViewModel,
    activityViewModel: ActivityViewModel,
    onDismissFinished: () -> Unit
) {
    val uiState by activityViewModel.uiState.collectAsStateWithLifecycle()
    val transfers by NotificationTransferHub.transfers.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val screenHeightDp = LocalConfiguration.current.screenHeightDp.dp
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    val halfHeightDp = (screenHeightDp * 0.56f).coerceIn(360.dp, 540.dp)
    val fullHeightDp = (screenHeightDp * 0.88f).coerceAtLeast(halfHeightDp + 120.dp)
    val halfHeightPx = with(density) { halfHeightDp.toPx() }
    val fullHeightPx = with(density) { fullHeightDp.toPx() }

    // 0f = hidden above top edge, 1f = half-screen resting shade, >1f = expanded toward full height
    val sheetHeightPx = remember { Animatable(0f) }
    var isExpanded by remember { mutableStateOf(false) }
    var isDismissing by remember { mutableStateOf(false) }
    var stackExpanded by remember { mutableStateOf(false) }

    // Track whether the user interacted with any recommendation/new-release notification during this open
    var didReactToFeed by remember { mutableStateOf(false) }
    val initialFeedSnapshot = remember { mutableStateOf<Pair<Set<String>, Set<String>>>(emptySet<String>() to emptySet()) }

    LaunchedEffect(visible) {
        if (visible) {
            isDismissing = false
            didReactToFeed = false
            val feedIds = (uiState.newItems + uiState.earlierItems)
                .filter { it.category == ActivityCategory.RELEASES || it.category == ActivityCategory.RECOMMENDED }
                .map { it.id }
                .toSet()
            val artistIds = uiState.suggestedArtists.map { it.id }.toSet()
            initialFeedSnapshot.value = feedIds to artistIds

            sheetHeightPx.animateTo(
                targetValue = halfHeightPx,
                animationSpec = spring(
                    dampingRatio = 0.86f,
                    stiffness = Spring.StiffnessMediumLow
                )
            )
        } else if (!isDismissing) {
            isDismissing = true
            sheetHeightPx.animateTo(
                targetValue = 0f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMedium
                )
            )
            onDismissFinished()
        }
    }

    // Also update snapshot if background pre-fetch finishes right while the sheet is open
    LaunchedEffect(uiState.newItems, uiState.earlierItems, uiState.suggestedArtists) {
        if (visible && initialFeedSnapshot.value.first.isEmpty() && initialFeedSnapshot.value.second.isEmpty()) {
            val feedIds = (uiState.newItems + uiState.earlierItems)
                .filter { it.category == ActivityCategory.RELEASES || it.category == ActivityCategory.RECOMMENDED }
                .map { it.id }
                .toSet()
            val artistIds = uiState.suggestedArtists.map { it.id }.toSet()
            if (feedIds.isNotEmpty() || artistIds.isNotEmpty()) {
                initialFeedSnapshot.value = feedIds to artistIds
            }
        }
    }

    fun closeSheet() {
        if (isDismissing) return
        isDismissing = true
        if (!didReactToFeed) {
            val (feedIds, artistIds) = initialFeedSnapshot.value
            if (feedIds.isNotEmpty() || artistIds.isNotEmpty()) {
                activityViewModel.markUnreactedFeedItemsCleared(feedIds, artistIds)
            }
        }
        NotificationSheetController.close()
        scope.launch {
            sheetHeightPx.animateTo(
                targetValue = 0f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMedium
                )
            )
            onDismissFinished()
        }
    }

    BackHandler(enabled = visible && !isDismissing) {
        closeSheet()
    }

    val openProgress = (sheetHeightPx.value / halfHeightPx).coerceIn(0f, 1f)
    val scrimAlpha = 0.44f * openProgress
    val currentHeightDp = with(density) { sheetHeightPx.value.coerceAtLeast(0f).toDp() }

    val refreshTransition = rememberInfiniteTransition(label = "top_sheet_refresh_spin")
    val refreshRotation by refreshTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 850, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "top_sheet_refresh_rot"
    )

    val handleItemClick: (ActivityFeedItem) -> Unit = { item ->
        didReactToFeed = true
        closeSheet()
        when (item.targetType) {
            ActivityTargetType.ALBUM -> {
                if (item.targetId.isNotBlank()) {
                    navController.navigateSafely(Screen.AlbumDetail.createRoute(item.targetId))
                }
            }
            ActivityTargetType.PLAYLIST -> {
                if (item.targetId.isNotBlank()) {
                    navController.navigateSafely(Screen.PlaylistDetail.createRoute(item.targetId))
                }
            }
            ActivityTargetType.ARTIST -> {
                if (item.targetId.isNotBlank()) {
                    navController.navigateSafely(Screen.ArtistDetail.createRoute(item.targetId))
                }
            }
            ActivityTargetType.SONG -> {
                if (item.targetId.isNotBlank()) {
                    scope.launch {
                        val song = EditionHooksRegistry.instance?.getYoutubePlayableSong(item.targetId)
                        if (song != null) {
                            playerViewModel.playWithArchiveTuneQueueBuilder(
                                song = song,
                                queueName = "Notifications"
                            )
                        }
                    }
                }
            }
            ActivityTargetType.SETTINGS_SOURCES -> {
                navController.navigateSafely(Screen.SettingsCategory.createRoute(SettingsCategory.LIBRARY.id))
            }
            ActivityTargetType.SETTINGS_BACKUP -> {
                navController.navigateSafely(Screen.SettingsCategory.createRoute(SettingsCategory.BACKUP_RESTORE.id))
            }
            ActivityTargetType.APP_UPDATE -> {
                InAppUpdater.requestOpenUpdateSheet()
            }
        }
    }

    val allFeedItems = remember(uiState.newItems, uiState.earlierItems) {
        uiState.newItems + uiState.earlierItems
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // Dimmed backdrop scrim (OriginOS / OxygenOS shade)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = scrimAlpha))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) {
                    closeSheet()
                }
        )

        // Inverted Top Notification Sheet
        if (currentHeightDp > 1.dp) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(currentHeightDp)
                    .align(Alignment.TopCenter),
                shape = RoundedCornerShape(bottomStart = 32.dp, bottomEnd = 32.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                tonalElevation = 8.dp,
                shadowElevation = 16.dp
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = statusBarTop + 8.dp)
                ) {
                    // Header row (OriginOS / OxygenOS style)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Notifications",
                            fontFamily = GoogleSansRounded,
                            fontWeight = FontWeight.Bold,
                            fontSize = 22.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )

                        if (allFeedItems.isNotEmpty() || uiState.suggestedArtists.isNotEmpty() || transfers.any { !it.isOngoing }) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable {
                                        didReactToFeed = true
                                        activityViewModel.clearAllFeedNotifications()
                                        NotificationTransferHub.clearFinished()
                                    }
                            ) {
                                Text(
                                    text = "Clear",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                                )
                            }
                        }

                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .clickable(enabled = !uiState.isRefreshing) {
                                    activityViewModel.refresh(initial = false, silent = false)
                                }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = "Refresh",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier
                                        .size(18.dp)
                                        .graphicsLayer {
                                            rotationZ = if (uiState.isRefreshing) refreshRotation else 0f
                                        }
                                )
                            }
                        }
                    }

                    // Stacked notification cards list
                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        // 1. Live Transfer Progress Notification Cards (Telegram FLAC backup, etc.)
                        items(
                            items = transfers,
                            key = { "transfer_${it.id}" }
                        ) { transfer ->
                            TransferProgressNotificationCard(
                                item = transfer,
                                modifier = Modifier.animateItem(
                                    fadeInSpec = tween(220),
                                    placementSpec = spring(
                                        dampingRatio = 0.84f,
                                        stiffness = Spring.StiffnessMediumLow
                                    )
                                )
                            )
                        }

                        // 2. App Update Alert Card
                        if (uiState.hasNewerAppUpdate) {
                            val available = uiState.updateState as? UpdateState.Available
                            if (available != null) {
                                item(key = "top_sheet_update") {
                                    TopSheetAlertCard(
                                        title = "PixelMusic ${available.versionName} available",
                                        subtitle = available.changelog?.lines()?.firstOrNull { it.isNotBlank() }
                                            ?: "Tap to view release notes and update",
                                        actionLabel = "Update",
                                        isWarning = false,
                                        onClick = {
                                            didReactToFeed = true
                                            closeSheet()
                                            InAppUpdater.requestOpenUpdateSheet()
                                        }
                                    )
                                }
                            }
                        }

                        // 3. Muzo Quota Alert Card
                        val quota = uiState.muzoQuota
                        if (quota != null && quota.remainingToday <= 5) {
                            item(key = "top_sheet_quota") {
                                TopSheetAlertCard(
                                    title = if (quota.remainingToday <= 0) "Muzo Data quota reached" else "Muzo Data quota low",
                                    subtitle = "${quota.remainingToday} of ${quota.dailyLimit} requests remaining",
                                    actionLabel = "Sources",
                                    isWarning = quota.remainingToday <= 0,
                                    onClick = {
                                        didReactToFeed = true
                                        closeSheet()
                                        navController.navigateSafely(
                                            Screen.SettingsCategory.createRoute(SettingsCategory.LIBRARY.id)
                                        )
                                    }
                                )
                            }
                        }

                        // 4. Stacked Notification Deck for New Releases & Recommendations
                        if (allFeedItems.isNotEmpty()) {
                            item(key = "stacked_feed_deck") {
                                StackedNotificationDeck(
                                    items = allFeedItems,
                                    expanded = stackExpanded,
                                    onToggleExpand = {
                                        stackExpanded = !stackExpanded
                                        if (stackExpanded && !isExpanded) {
                                            isExpanded = true
                                            scope.launch {
                                                sheetHeightPx.animateTo(
                                                    fullHeightPx,
                                                    spring(dampingRatio = 0.84f, stiffness = Spring.StiffnessMediumLow)
                                                )
                                            }
                                        }
                                    },
                                    onItemClick = handleItemClick,
                                    onDismissItem = { item ->
                                        didReactToFeed = true
                                        activityViewModel.deleteNotification(item)
                                    }
                                )
                            }
                        }

                        // 5. Suggested Artists Card (compact)
                        if (uiState.suggestedArtists.isNotEmpty()) {
                            item(key = "suggested_artists_stack") {
                                SuggestedArtistsNotificationCard(
                                    artists = uiState.suggestedArtists.take(4),
                                    subscribingIds = uiState.subscribingArtistIds,
                                    onArtistClick = { artist ->
                                        didReactToFeed = true
                                        closeSheet()
                                        navController.navigateSafely(Screen.ArtistDetail.createRoute(artist.id))
                                    },
                                    onSubscribeClick = { artist ->
                                        didReactToFeed = true
                                        activityViewModel.toggleSubscribeArtist(artist)
                                    }
                                )
                            }
                        }

                        // Empty state
                        val nothingVisible = transfers.isEmpty() &&
                            allFeedItems.isEmpty() &&
                            uiState.suggestedArtists.isEmpty() &&
                            !uiState.hasNewerAppUpdate &&
                            (quota == null || quota.remainingToday > 5)

                        if (nothingVisible) {
                            item(key = "top_sheet_empty") {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 36.dp, horizontal = 24.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                        modifier = Modifier.size(54.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = Icons.Rounded.Notifications,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(26.dp)
                                            )
                                        }
                                    }
                                    Text(
                                        text = "All caught up",
                                        fontFamily = GoogleSansRounded,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 17.sp,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "Active uploads, new releases, and alerts will appear here.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }

                    // Bottom OriginOS / OxygenOS Pill Drag Handle
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .pointerInput(halfHeightPx, fullHeightPx) {
                                val velocityTracker = VelocityTracker()
                                detectVerticalDragGestures(
                                    onDragStart = {
                                        velocityTracker.resetTracking()
                                    },
                                    onVerticalDrag = { change, dragAmount ->
                                        change.consume()
                                        velocityTracker.addPosition(change.uptimeMillis, change.position)
                                        val next = (sheetHeightPx.value + dragAmount)
                                            .coerceIn(0f, fullHeightPx * 1.04f)
                                        scope.launch {
                                            sheetHeightPx.snapTo(next)
                                        }
                                    },
                                    onDragEnd = {
                                        val velocityY = velocityTracker.calculateVelocity().y
                                        val current = sheetHeightPx.value
                                        when {
                                            velocityY < -750f || current < halfHeightPx * 0.62f -> {
                                                closeSheet()
                                            }
                                            velocityY > 650f || current > (halfHeightPx + fullHeightPx) * 0.5f -> {
                                                isExpanded = true
                                                scope.launch {
                                                    sheetHeightPx.animateTo(
                                                        fullHeightPx,
                                                        spring(
                                                            dampingRatio = 0.84f,
                                                            stiffness = Spring.StiffnessMediumLow
                                                        )
                                                    )
                                                }
                                            }
                                            else -> {
                                                isExpanded = false
                                                scope.launch {
                                                    sheetHeightPx.animateTo(
                                                        halfHeightPx,
                                                        spring(
                                                            dampingRatio = 0.84f,
                                                            stiffness = Spring.StiffnessMediumLow
                                                        )
                                                    )
                                                }
                                            }
                                        }
                                    },
                                    onDragCancel = {
                                        scope.launch {
                                            sheetHeightPx.animateTo(
                                                if (isExpanded) fullHeightPx else halfHeightPx,
                                                spring(dampingRatio = 0.84f, stiffness = Spring.StiffnessMediumLow)
                                            )
                                        }
                                    }
                                )
                            }
                            .padding(top = 8.dp, bottom = 14.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .width(44.dp)
                                .height(4.5.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.36f))
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TransferProgressNotificationCard(
    item: NotificationTransferItem,
    modifier: Modifier = Modifier
) {
    val smoothProgress by animateFloatAsState(
        targetValue = item.progress.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing),
        label = "transfer_smooth_progress_${item.id}"
    )

    val stageLabel = when (item.stage) {
        TransferStage.PREPARING -> "Preparing ${item.formatBadge}…"
        TransferStage.DOWNLOADING -> "Downloading ${item.formatBadge}…"
        TransferStage.EMBEDDING_LYRICS -> "Embedding best matched lyrics…"
        TransferStage.UPLOADING -> "Uploading to ${item.targetLabel}…"
        TransferStage.COMPLETED -> "Saved to ${item.targetLabel}"
        TransferStage.FAILED -> item.errorMessage ?: "Transfer failed"
    }

    val sizeDetail = remember(item.transferredBytes, item.totalBytes, item.speedBytesPerSec, item.stage) {
        buildString {
            when {
                item.stage == TransferStage.COMPLETED && item.totalBytes > 0L -> {
                    append(NotificationTransferHub.formatBytes(item.totalBytes))
                }
                item.totalBytes > 0L && item.transferredBytes > 0L -> {
                    append(NotificationTransferHub.formatBytes(item.transferredBytes))
                    append(" / ")
                    append(NotificationTransferHub.formatBytes(item.totalBytes))
                }
                item.totalBytes > 0L -> {
                    append(NotificationTransferHub.formatBytes(item.totalBytes))
                }
            }
            if (item.isOngoing && item.progress > 0f && item.stage != TransferStage.EMBEDDING_LYRICS) {
                if (isNotEmpty()) append(" • ")
                append("${(item.progress * 100).toInt()}%")
            }
            if (item.isOngoing && item.speedBytesPerSec > 8_192L) {
                if (isNotEmpty()) append(" • ")
                append("${NotificationTransferHub.formatBytes(item.speedBytesPerSec)}/s")
            }
        }
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize(
                animationSpec = spring(
                    dampingRatio = 0.85f,
                    stiffness = Spring.StiffnessMediumLow
                )
            ),
        shape = AbsoluteSmoothCornerShape(24.dp, 60),
        color = when (item.stage) {
            TransferStage.FAILED -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f)
            TransferStage.COMPLETED -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
            else -> MaterialTheme.colorScheme.surfaceContainerHigh
        },
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f)
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = AbsoluteSmoothCornerShape(14.dp, 60),
                    color = when (item.stage) {
                        TransferStage.FAILED -> MaterialTheme.colorScheme.error
                        TransferStage.COMPLETED -> MaterialTheme.colorScheme.primary
                        else -> MaterialTheme.colorScheme.primaryContainer
                    },
                    modifier = Modifier.size(38.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = when (item.stage) {
                                TransferStage.FAILED -> Icons.Rounded.Warning
                                TransferStage.COMPLETED -> Icons.Rounded.CheckCircle
                                TransferStage.EMBEDDING_LYRICS -> Icons.Rounded.Info
                                else -> Icons.AutoMirrored.Rounded.Send
                            },
                            contentDescription = null,
                            tint = when (item.stage) {
                                TransferStage.FAILED -> MaterialTheme.colorScheme.onError
                                TransferStage.COMPLETED -> MaterialTheme.colorScheme.onPrimary
                                else -> MaterialTheme.colorScheme.onPrimaryContainer
                            },
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = item.title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.secondaryContainer
                        ) {
                            Text(
                                text = item.formatBadge,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                        if (item.hasLyricsEmbedded) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.tertiaryContainer
                            ) {
                                Text(
                                    text = "Lyrics",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }

                    Text(
                        text = stageLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (item.stage == TransferStage.FAILED) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (item.stage == TransferStage.FAILED && item.onRetry != null) {
                    FilledTonalButton(
                        onClick = { item.onRetry.invoke() },
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        modifier = Modifier.height(32.dp)
                    ) {
                        Text("Retry", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                    }
                }

                if (!item.isOngoing) {
                    IconButton(
                        onClick = {
                            item.onDismiss?.invoke()
                            NotificationTransferHub.remove(item.id)
                        },
                        modifier = Modifier.size(30.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Dismiss",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            if (item.isOngoing) {
                if (item.stage == TransferStage.PREPARING || item.stage == TransferStage.EMBEDDING_LYRICS || item.progress <= 0f) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(CircleShape),
                        strokeCap = StrokeCap.Round
                    )
                } else {
                    LinearProgressIndicator(
                        progress = { smoothProgress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(CircleShape),
                        strokeCap = StrokeCap.Round
                    )
                }
            }

            if (sizeDetail.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = item.artist,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = sizeDetail,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }
}

@Composable
private fun StackedNotificationDeck(
    items: List<ActivityFeedItem>,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onItemClick: (ActivityFeedItem) -> Unit,
    onDismissItem: (ActivityFeedItem) -> Unit
) {
    val lead = items.first()
    val extraCount = (items.size - 1).coerceAtLeast(0)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(
                animationSpec = spring(
                    dampingRatio = 0.82f,
                    stiffness = Spring.StiffnessMediumLow
                )
            ),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (!expanded && extraCount > 0) {
            // OriginOS / OxygenOS stacked card deck with layered peeking cards underneath
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onToggleExpand() }
            ) {
                if (extraCount >= 2) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp)
                            .padding(top = 14.dp)
                            .height(74.dp),
                        shape = AbsoluteSmoothCornerShape(22.dp, 60),
                        color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.45f)
                    ) {}
                }
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 9.dp)
                        .padding(top = 7.dp)
                        .height(78.dp),
                    shape = AbsoluteSmoothCornerShape(23.dp, 60),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.75f)
                ) {}

                NotificationStackItemCard(
                    item = lead,
                    stackCountBadge = "+$extraCount more",
                    onClick = onToggleExpand,
                    onDismiss = null
                )
            }
        } else {
            if (extraCount > 0) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Releases & Recommendations (${items.size})",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable { onToggleExpand() }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = "Stack",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Icon(
                                imageVector = Icons.Rounded.KeyboardArrowUp,
                                contentDescription = "Collapse stack",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }

            items.forEach { item ->
                NotificationStackItemCard(
                    item = item,
                    stackCountBadge = null,
                    onClick = { onItemClick(item) },
                    onDismiss = item.deleteToken?.let { { onDismissItem(item) } }
                )
            }
        }
    }
}

@Composable
private fun NotificationStackItemCard(
    item: ActivityFeedItem,
    stackCountBadge: String?,
    onClick: () -> Unit,
    onDismiss: (() -> Unit)?
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(AbsoluteSmoothCornerShape(24.dp, 60))
            .clickable(onClick = onClick),
        shape = AbsoluteSmoothCornerShape(24.dp, 60),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.24f)
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            SmartImage(
                model = item.trailingThumbUrl ?: item.leadingAvatarUrl,
                contentDescription = item.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(48.dp)
                    .clip(AbsoluteSmoothCornerShape(14.dp, 60))
            )

            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (item.subtitle.isNotBlank()) {
                    Text(
                        text = item.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (item.timestampLabel.isNotBlank()) {
                    Text(
                        text = item.timestampLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                        maxLines = 1
                    )
                }
            }

            if (stackCountBadge != null) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = stackCountBadge,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowDown,
                            contentDescription = "Expand stack",
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
            } else if (onDismiss != null) {
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(30.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Dismiss",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun TopSheetAlertCard(
    title: String,
    subtitle: String,
    actionLabel: String,
    isWarning: Boolean,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(AbsoluteSmoothCornerShape(24.dp, 60))
            .clickable(onClick = onClick),
        shape = AbsoluteSmoothCornerShape(24.dp, 60),
        color = if (isWarning) {
            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f)
        } else {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
        }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            FilledTonalButton(
                onClick = onClick,
                shape = CircleShape,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                modifier = Modifier.height(34.dp)
            ) {
                Text(actionLabel, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun SuggestedArtistsNotificationCard(
    artists: List<SuggestedArtistItem>,
    subscribingIds: Set<String>,
    onArtistClick: (SuggestedArtistItem) -> Unit,
    onSubscribeClick: (SuggestedArtistItem) -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = AbsoluteSmoothCornerShape(24.dp, 60),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.24f)
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Suggested artists",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary
            )
            artists.forEach { artist ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(AbsoluteSmoothCornerShape(14.dp, 60))
                        .clickable { onArtistClick(artist) },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    SmartImage(
                        model = artist.thumbnailUrl,
                        contentDescription = artist.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = artist.name,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (artist.subtitle.isNotBlank()) {
                            Text(
                                text = artist.subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    FilledTonalButton(
                        onClick = { onSubscribeClick(artist) },
                        enabled = artist.id !in subscribingIds,
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = if (artist.isSubscribed) {
                                MaterialTheme.colorScheme.surfaceContainerHighest
                            } else {
                                MaterialTheme.colorScheme.primaryContainer
                            }
                        ),
                        modifier = Modifier.height(32.dp)
                    ) {
                        Text(
                            text = if (artist.isSubscribed) "Subscribed" else "Subscribe",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}
