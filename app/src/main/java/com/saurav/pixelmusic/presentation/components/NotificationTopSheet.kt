package com.saurav.pixelmusic.presentation.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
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
import com.saurav.pixelmusic.edition.ActivityFeedItem
import com.saurav.pixelmusic.edition.ActivityTargetType
import com.saurav.pixelmusic.edition.EditionHooksRegistry
import com.saurav.pixelmusic.presentation.model.SettingsCategory
import com.saurav.pixelmusic.presentation.navigation.Screen
import com.saurav.pixelmusic.presentation.navigation.navigateSafely
import com.saurav.pixelmusic.presentation.viewmodel.ActivityViewModel
import com.saurav.pixelmusic.presentation.viewmodel.PlayerViewModel
import com.saurav.pixelmusic.ui.theme.GoogleSansRounded
import com.saurav.pixelmusic.utils.InAppUpdater
import com.saurav.pixelmusic.utils.UpdateState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import racra.compose.smooth_corner_rect_library.AbsoluteSmoothCornerShape

private val TopSheetSlowGlideEasing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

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

    val halfHeightDp = (screenHeightDp * 0.60f).coerceIn(380.dp, 560.dp)
    val fullHeightDp = (screenHeightDp * 0.88f).coerceAtLeast(halfHeightDp + 120.dp)
    val halfHeightPx = with(density) { halfHeightDp.toPx() }
    val fullHeightPx = with(density) { fullHeightDp.toPx() }

    // Slow, silky modal glide progress: 0f = fully tucked above top edge, 1f = resting open
    val openProgress = remember { Animatable(0f) }
    val sheetHeightPx = remember { Animatable(halfHeightPx) }
    var isExpanded by remember { mutableStateOf(false) }
    var isDismissing by remember { mutableStateOf(false) }

    val listState = rememberLazyListState()
    val expandedIds = remember { mutableStateMapOf<String, Boolean>() }
    val dismissingIds = remember { mutableStateMapOf<String, Boolean>() }
    var isClearingAll by remember { mutableStateOf(false) }

    val allFeedItems = remember(uiState.newItems, uiState.earlierItems) {
        uiState.newItems + uiState.earlierItems
    }

    LaunchedEffect(visible) {
        if (visible) {
            isDismissing = false
            isExpanded = false
            sheetHeightPx.snapTo(halfHeightPx)
            openProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = 480,
                    easing = TopSheetSlowGlideEasing
                )
            )
        } else if (!isDismissing) {
            isDismissing = true
            openProgress.animateTo(
                targetValue = 0f,
                animationSpec = tween(
                    durationMillis = 400,
                    easing = FastOutSlowInEasing
                )
            )
            onDismissFinished()
        }
    }

    fun closeSheet() {
        if (isDismissing) return
        isDismissing = true
        NotificationSheetController.close()
        scope.launch {
            openProgress.animateTo(
                targetValue = 0f,
                animationSpec = tween(
                    durationMillis = 400,
                    easing = FastOutSlowInEasing
                )
            )
            onDismissFinished()
        }
    }

    fun triggerCascadingClearAll() {
        if (isClearingAll) return
        isClearingAll = true
        scope.launch {
            val currentItems = allFeedItems.toList()
            currentItems.forEachIndexed { index, item ->
                dismissingIds[item.id] = true
                if (index < 8) delay(35L)
            }
            delay(260L)
            activityViewModel.clearAllFeedNotifications()
            NotificationTransferHub.clearFinished()
            dismissingIds.clear()
            expandedIds.clear()
            isClearingAll = false
        }
    }

    BackHandler(enabled = visible && !isDismissing) {
        closeSheet()
    }

    val scrimAlpha = 0.44f * openProgress.value.coerceIn(0f, 1f)
    val currentHeightDp = with(density) { sheetHeightPx.value.coerceAtLeast(halfHeightPx * 0.5f).toDp() }
    val slideOffsetPx = -(sheetHeightPx.value * (1f - openProgress.value))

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

    val quota = uiState.muzoQuota
    val showQuotaCard = quota != null && quota.remainingToday <= 5
    val activeCount = transfers.size +
        allFeedItems.size +
        (if (uiState.hasNewerAppUpdate) 1 else 0) +
        (if (showQuotaCard) 1 else 0)

    val stackZonePx = with(density) { 165.dp.toPx() }
    val sheetShape = remember {
        RoundedCornerShape(bottomStart = 32.dp, bottomEnd = 32.dp)
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // Dimmed backdrop scrim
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

        // Inverted Modal Top Sheet using PixelMusic's Material 3 Expressive theme
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .height(currentHeightDp)
                .align(Alignment.TopCenter)
                .graphicsLayer {
                    translationY = slideOffsetPx
                },
            shape = sheetShape,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            tonalElevation = 6.dp,
            shadowElevation = 14.dp,
            border = BorderStroke(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.22f)
            )
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = statusBarTop + 8.dp)
                ) {
                    // Header row
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Notifications",
                                fontFamily = GoogleSansRounded,
                                fontWeight = FontWeight.Bold,
                                fontSize = 23.sp,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            if (activeCount > 0) {
                                Text(
                                    text = "$activeCount active",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier
                                .size(38.dp)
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

                    // Scrollable OriginOS / OxygenOS Stacked Notification List
                    if (activeCount == 0) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(horizontal = 32.dp)
                            ) {
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    modifier = Modifier.size(56.dp)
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
                                    text = "No notifications",
                                    fontFamily = GoogleSansRounded,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 17.sp,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Active transfers, new releases, and alerts will appear here.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    } else {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            contentPadding = PaddingValues(
                                start = 16.dp,
                                end = 16.dp,
                                top = 6.dp,
                                bottom = 92.dp
                            ),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            // 1. Live Transfer Progress Cards (Telegram FLAC backup, etc.)
                            items(
                                items = transfers,
                                key = { "transfer_${it.id}" }
                            ) { transfer ->
                                val itemKey = "transfer_${transfer.id}"
                                Box(
                                    modifier = Modifier
                                        .animateItem(
                                            fadeInSpec = tween(250),
                                            fadeOutSpec = tween(200),
                                            placementSpec = spring(
                                                dampingRatio = Spring.DampingRatioLowBouncy,
                                                stiffness = Spring.StiffnessMediumLow
                                            )
                                        )
                                        .stackScrollEffect(
                                            listState = listState,
                                            itemKey = itemKey,
                                            stackZoneHeightPx = stackZonePx
                                        )
                                ) {
                                    TransferProgressNotificationCard(item = transfer)
                                }
                            }

                            // 2. App Update Alert Card
                            if (uiState.hasNewerAppUpdate) {
                                val available = uiState.updateState as? UpdateState.Available
                                if (available != null) {
                                    item(key = "top_sheet_update") {
                                        Box(
                                            modifier = Modifier
                                                .animateItem(fadeInSpec = tween(240))
                                                .stackScrollEffect(
                                                    listState = listState,
                                                    itemKey = "top_sheet_update",
                                                    stackZoneHeightPx = stackZonePx
                                                )
                                        ) {
                                            TopSheetAlertCard(
                                                title = "PixelMusic ${available.versionName} available",
                                                subtitle = available.changelog?.lines()?.firstOrNull { it.isNotBlank() }
                                                    ?: "Tap to view release notes and update",
                                                actionLabel = "Update",
                                                isWarning = false,
                                                onClick = {
                                                    closeSheet()
                                                    InAppUpdater.requestOpenUpdateSheet()
                                                }
                                            )
                                        }
                                    }
                                }
                            }

                            // 3. Muzo Quota Alert Card
                            if (showQuotaCard && quota != null) {
                                item(key = "top_sheet_quota") {
                                    Box(
                                        modifier = Modifier
                                            .animateItem(fadeInSpec = tween(240))
                                            .stackScrollEffect(
                                                listState = listState,
                                                itemKey = "top_sheet_quota",
                                                stackZoneHeightPx = stackZonePx
                                            )
                                    ) {
                                        TopSheetAlertCard(
                                            title = if (quota.remainingToday <= 0) "Muzo Data quota reached" else "Muzo Data quota low",
                                            subtitle = "${quota.remainingToday} of ${quota.dailyLimit} requests remaining",
                                            actionLabel = "Sources",
                                            isWarning = quota.remainingToday <= 0,
                                            onClick = {
                                                closeSheet()
                                                navController.navigateSafely(
                                                    Screen.SettingsCategory.createRoute(SettingsCategory.LIBRARY.id)
                                                )
                                            }
                                        )
                                    }
                                }
                            }

                            // 4. Stacked Notification Cards with OriginOS/OxygenOS Bottom Stack + Swipe-to-Dismiss + Expand
                            itemsIndexed(
                                items = allFeedItems,
                                key = { _, item -> item.id }
                            ) { _, item ->
                                val isCardExpanded = expandedIds[item.id] == true
                                val isCascadingOut = dismissingIds[item.id] == true

                                val cascadeScale by animateFloatAsState(
                                    targetValue = if (isCascadingOut) 0.78f else 1f,
                                    animationSpec = tween(240, easing = FastOutSlowInEasing),
                                    label = "cascadeScale_${item.id}"
                                )
                                val cascadeAlpha by animateFloatAsState(
                                    targetValue = if (isCascadingOut) 0f else 1f,
                                    animationSpec = tween(220),
                                    label = "cascadeAlpha_${item.id}"
                                )
                                val cascadeTranslationX by animateFloatAsState(
                                    targetValue = if (isCascadingOut) 320f else 0f,
                                    animationSpec = tween(240, easing = FastOutSlowInEasing),
                                    label = "cascadeSlide_${item.id}"
                                )

                                Box(
                                    modifier = Modifier
                                        .animateItem(
                                            fadeInSpec = tween(250),
                                            fadeOutSpec = tween(200),
                                            placementSpec = spring(
                                                dampingRatio = Spring.DampingRatioLowBouncy,
                                                stiffness = Spring.StiffnessMediumLow
                                            )
                                        )
                                        .stackScrollEffect(
                                            listState = listState,
                                            itemKey = item.id,
                                            stackZoneHeightPx = stackZonePx
                                        )
                                        .graphicsLayer {
                                            scaleX = cascadeScale
                                            scaleY = cascadeScale
                                            alpha *= cascadeAlpha
                                            translationX = cascadeTranslationX
                                        }
                                ) {
                                    SwipeDismissNotificationWrapper(
                                        onDismiss = {
                                            expandedIds.remove(item.id)
                                            activityViewModel.dismissFeedNotificationLocally(item)
                                        }
                                    ) {
                                        StackedFeedNotificationCard(
                                            item = item,
                                            isExpanded = isCardExpanded,
                                            onToggleExpand = {
                                                expandedIds[item.id] = !isCardExpanded
                                            },
                                            onOpenClick = { handleItemClick(item) },
                                            onDismissClick = {
                                                expandedIds.remove(item.id)
                                                activityViewModel.dismissFeedNotificationLocally(item)
                                            }
                                        )
                                    }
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
                                        scope.launch {
                                            if (dragAmount < 0f && sheetHeightPx.value <= halfHeightPx + 4f) {
                                                // Dragging up from half-sheet smoothly glides sheet upward
                                                val nextProgress = (openProgress.value + (dragAmount / halfHeightPx))
                                                    .coerceIn(0f, 1f)
                                                openProgress.snapTo(nextProgress)
                                            } else {
                                                if (openProgress.value < 1f) {
                                                    val nextProgress = (openProgress.value + (dragAmount / halfHeightPx))
                                                        .coerceIn(0f, 1f)
                                                    openProgress.snapTo(nextProgress)
                                                } else {
                                                    val nextH = (sheetHeightPx.value + dragAmount)
                                                        .coerceIn(halfHeightPx, fullHeightPx * 1.03f)
                                                    sheetHeightPx.snapTo(nextH)
                                                }
                                            }
                                        }
                                    },
                                    onDragEnd = {
                                        val velocityY = velocityTracker.calculateVelocity().y
                                        when {
                                            velocityY < -650f || openProgress.value < 0.72f -> {
                                                closeSheet()
                                            }
                                            velocityY > 600f || sheetHeightPx.value > (halfHeightPx + fullHeightPx) * 0.5f -> {
                                                isExpanded = true
                                                scope.launch {
                                                    launch {
                                                        openProgress.animateTo(
                                                            1f,
                                                            tween(320, easing = TopSheetSlowGlideEasing)
                                                        )
                                                    }
                                                    launch {
                                                        sheetHeightPx.animateTo(
                                                            fullHeightPx,
                                                            spring(dampingRatio = 0.88f, stiffness = 260f)
                                                        )
                                                    }
                                                }
                                            }
                                            else -> {
                                                isExpanded = false
                                                scope.launch {
                                                    launch {
                                                        openProgress.animateTo(
                                                            1f,
                                                            tween(320, easing = TopSheetSlowGlideEasing)
                                                        )
                                                    }
                                                    launch {
                                                        sheetHeightPx.animateTo(
                                                            halfHeightPx,
                                                            spring(dampingRatio = 0.88f, stiffness = 260f)
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    },
                                    onDragCancel = {
                                        scope.launch {
                                            openProgress.animateTo(1f, tween(320, easing = TopSheetSlowGlideEasing))
                                            sheetHeightPx.animateTo(
                                                if (isExpanded) fullHeightPx else halfHeightPx,
                                                spring(dampingRatio = 0.88f, stiffness = 260f)
                                            )
                                        }
                                    }
                                )
                            }
                            .padding(top = 6.dp, bottom = 14.dp),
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

                // Floating "Clear all" Pill (OriginOS / OxygenOS Style, PixelMusic M3E colors)
                AnimatedVisibility(
                    visible = allFeedItems.isNotEmpty() || transfers.any { !it.isOngoing },
                    enter = scaleIn(spring(dampingRatio = 0.72f)) + fadeIn(),
                    exit = scaleOut() + fadeOut(),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 32.dp)
                ) {
                    Surface(
                        onClick = { triggerCascadingClearAll() },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        tonalElevation = 6.dp,
                        shadowElevation = 8.dp
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Delete,
                                contentDescription = "Clear all",
                                modifier = Modifier.size(17.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Clear all",
                                fontFamily = GoogleSansRounded,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Zero-recomposition OriginOS / OxygenOS bottom stack collapse effect.
 * Cards entering the bottom `stackZoneHeightPx` compress upward, scale down, and fade smoothly.
 */
private fun Modifier.stackScrollEffect(
    listState: LazyListState,
    itemKey: Any,
    stackZoneHeightPx: Float
): Modifier = this.graphicsLayer {
    val layoutInfo = listState.layoutInfo
    val itemInfo = layoutInfo.visibleItemsInfo.find { it.key == itemKey } ?: return@graphicsLayer
    val viewportBottom = layoutInfo.viewportEndOffset.toFloat()
    val stackStartY = viewportBottom - stackZoneHeightPx
    val itemTop = itemInfo.offset.toFloat()
    val itemHeight = itemInfo.size.toFloat()

    if (itemTop > stackStartY && stackZoneHeightPx > 0f) {
        val progress = ((itemTop - stackStartY) / stackZoneHeightPx).coerceIn(0f, 1f)
        val targetScale = 1f - (0.14f * progress)
        scaleX = targetScale
        scaleY = targetScale
        transformOrigin = TransformOrigin(0.5f, 0f)
        translationY = -(itemHeight * 0.62f * progress)
        alpha = (1f - (progress * 0.72f)).coerceIn(0f, 1f)
    }

    if (itemTop < 0f && itemHeight > 0f) {
        val topProgress = (-itemTop / itemHeight).coerceIn(0f, 1f)
        val topScale = 1f - (0.06f * topProgress)
        scaleX = topScale
        scaleY = topScale
        alpha = (1f - (0.45f * topProgress)).coerceIn(0f, 1f)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SwipeDismissNotificationWrapper(
    onDismiss: () -> Unit,
    content: @Composable () -> Unit
) {
    val dismissState = rememberSwipeToDismissBoxState(
        confirmValueChange = { value ->
            if (value == SwipeToDismissBoxValue.StartToEnd ||
                value == SwipeToDismissBoxValue.EndToStart
            ) {
                onDismiss()
                true
            } else {
                false
            }
        },
        positionalThreshold = { totalDistance -> totalDistance * 0.38f }
    )
    SwipeToDismissBox(
        state = dismissState,
        backgroundContent = {
            val progress = dismissState.progress
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 20.dp),
                contentAlignment = if (dismissState.dismissDirection == SwipeToDismissBoxValue.StartToEnd) {
                    Alignment.CenterStart
                } else {
                    Alignment.CenterEnd
                }
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Dismiss",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(
                        alpha = (progress * 0.85f).coerceIn(0f, 0.85f)
                    )
                )
            }
        }
    ) {
        content()
    }
}

@Composable
private fun StackedFeedNotificationCard(
    item: ActivityFeedItem,
    isExpanded: Boolean,
    onToggleExpand: () -> Unit,
    onOpenClick: () -> Unit,
    onDismissClick: () -> Unit
) {
    val chevronRotation by animateFloatAsState(
        targetValue = if (isExpanded) 180f else 0f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "notif_chevron_${item.id}"
    )
    val cardShape = remember { AbsoluteSmoothCornerShape(24.dp, 60) }

    Surface(
        shape = cardShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 2.dp,
        shadowElevation = 2.dp,
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.22f)
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                onClick = onToggleExpand
            )
            .animateContentSize(
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMedium
                )
            )
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                SmartImage(
                    model = item.trailingThumbUrl ?: item.leadingAvatarUrl,
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(AbsoluteSmoothCornerShape(14.dp, 60))
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = item.badgeText?.takeIf { it.isNotBlank() } ?: "PixelMusic",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1
                        )
                        if (item.timestampLabel.isNotBlank()) {
                            Text(
                                text = "• ${item.timestampLabel}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                                maxLines = 1
                            )
                        }
                    }
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = if (isExpanded) 3 else 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (item.subtitle.isNotBlank()) {
                        Text(
                            text = item.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = if (isExpanded) 4 else 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Spacer(modifier = Modifier.width(4.dp))
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = if (isExpanded) "Collapse" else "Expand",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .size(22.dp)
                        .graphicsLayer { rotationZ = chevronRotation }
                )
            }

            if (isExpanded) {
                Spacer(modifier = Modifier.height(10.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f))
                if (item.highlight.isNotBlank() && item.highlight != item.title) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = item.highlight,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = onDismissClick) {
                        Text(
                            text = "Dismiss",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    FilledTonalButton(
                        onClick = onOpenClick,
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                        modifier = Modifier.height(34.dp)
                    ) {
                        Text(
                            text = "Open",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold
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
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)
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
private fun TopSheetAlertCard(
    title: String,
    subtitle: String,
    actionLabel: String,
    isWarning: Boolean,
    onClick: () -> Unit
) {
    val shape = remember { AbsoluteSmoothCornerShape(24.dp, 60) }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .clickable(onClick = onClick),
        shape = shape,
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
