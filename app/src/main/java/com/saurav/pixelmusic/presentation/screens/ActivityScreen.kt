package com.saurav.pixelmusic.presentation.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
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
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import com.saurav.pixelmusic.data.backup.AutoBackupStatus
import com.saurav.pixelmusic.edition.ActivityCategory
import com.saurav.pixelmusic.edition.ActivityFeedItem
import com.saurav.pixelmusic.edition.ActivityTargetType
import com.saurav.pixelmusic.edition.EditionHooksRegistry
import com.saurav.pixelmusic.edition.MuzoQuotaStatus
import com.saurav.pixelmusic.edition.SuggestedArtistItem
import com.saurav.pixelmusic.presentation.components.ExpressiveGroupedCardSpacing
import com.saurav.pixelmusic.presentation.components.SmartImage
import com.saurav.pixelmusic.presentation.components.expressiveGroupedCardShape
import com.saurav.pixelmusic.presentation.components.expressiveListItemScrollAnimation
import com.saurav.pixelmusic.presentation.model.SettingsCategory
import com.saurav.pixelmusic.presentation.navigation.Screen
import com.saurav.pixelmusic.presentation.navigation.navigateSafely
import com.saurav.pixelmusic.presentation.viewmodel.ActivityViewModel
import com.saurav.pixelmusic.presentation.viewmodel.PlayerViewModel
import com.saurav.pixelmusic.ui.blur.ProgressiveStatusBarHeaderBackdrop
import com.saurav.pixelmusic.ui.theme.GoogleSansRounded
import com.saurav.pixelmusic.utils.InAppUpdater
import com.saurav.pixelmusic.utils.UpdateState
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

@Composable
fun ActivityScreen(
    navController: NavHostController,
    playerViewModel: PlayerViewModel,
    viewModel: ActivityViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    val statusBarHeight = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBarHeight = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    val isScrolled by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 12
        }
    }
    val topBackdropAlpha by animateFloatAsState(
        targetValue = if (isScrolled) 1f else 0f,
        animationSpec = tween(durationMillis = 240),
        label = "activity_top_backdrop_alpha"
    )

    val refreshTransition = rememberInfiniteTransition(label = "activity_refresh_spin")
    val refreshRotation by refreshTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 850, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "activity_refresh_rotation"
    )

    val handleItemClick: (ActivityFeedItem) -> Unit = { item ->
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
                                queueName = "Activity"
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
                navController.popBackStack()
            }
        }
    }

    val surfaceColor = MaterialTheme.colorScheme.surface
    val selectedCategory = uiState.selectedCategory
    val filterRowState = rememberLazyListState()
    val categories = remember {
        listOf(
            ActivityCategory.ALL to "All",
            ActivityCategory.RELEASES to "Releases",
            ActivityCategory.RECOMMENDED to "For you",
            ActivityCategory.SYSTEM to "Alerts"
        )
    }
    val showSystemAlerts = selectedCategory == ActivityCategory.ALL ||
        selectedCategory == ActivityCategory.SYSTEM
    val filteredNewItems = remember(uiState.newItems, selectedCategory) {
        if (selectedCategory == ActivityCategory.ALL) uiState.newItems
        else uiState.newItems.filter { it.category == selectedCategory }
    }
    val filteredEarlierItems = remember(uiState.earlierItems, selectedCategory) {
        if (selectedCategory == ActivityCategory.ALL) uiState.earlierItems
        else uiState.earlierItems.filter { it.category == selectedCategory }
    }
    val showSuggestedArtists = uiState.suggestedArtists.isNotEmpty() &&
        (selectedCategory == ActivityCategory.ALL || selectedCategory == ActivityCategory.RECOMMENDED)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(surfaceColor)
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                top = statusBarHeight + 74.dp,
                bottom = navBarHeight + 128.dp
            ),
            verticalArrangement = Arrangement.spacedBy(0.dp)
        ) {
            // Category filter pills
            item(key = "filter_chips") {
                LazyRow(
                    state = filterRowState,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                        items(categories, key = { it.first.name }) { (cat, label) ->
                            val selected = uiState.selectedCategory == cat
                            val bgColor by animateColorAsState(
                                targetValue = if (selected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHigh
                                },
                                animationSpec = tween(200),
                                label = "activity_chip_bg_${cat.name}"
                            )
                            val fgColor by animateColorAsState(
                                targetValue = if (selected) {
                                    MaterialTheme.colorScheme.onPrimary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                animationSpec = tween(200),
                                label = "activity_chip_fg_${cat.name}"
                            )
                            Surface(
                                shape = CircleShape,
                                color = bgColor,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable { viewModel.selectCategory(cat) }
                            ) {
                                Text(
                                    text = label,
                                    fontFamily = GoogleSansRounded,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    fontSize = 14.sp,
                                    color = fgColor,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp)
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                }

                // System & Quota Alerts
                if (showSystemAlerts) {
                    val quota = uiState.muzoQuota
                    if (quota != null) {
                        item(key = "muzo_quota_card") {
                            Box(
                                modifier = Modifier
                                    .animateItem(
                                        fadeInSpec = tween(240),
                                        placementSpec = spring(
                                            dampingRatio = 0.84f,
                                            stiffness = Spring.StiffnessMediumLow
                                        )
                                    )
                                    .padding(bottom = 8.dp)
                            ) {
                                MuzoQuotaAlertCard(
                                    quota = quota,
                                    onOpenSources = {
                                        navController.navigateSafely(
                                            Screen.SettingsCategory.createRoute(SettingsCategory.LIBRARY.id)
                                        )
                                    }
                                )
                            }
                        }
                    }

                    if (uiState.hasNewerAppUpdate) {
                        val available = uiState.updateState as? UpdateState.Available
                        if (available != null) {
                            item(key = "app_update_card") {
                                Box(
                                    modifier = Modifier
                                        .animateItem(fadeInSpec = tween(240))
                                        .padding(bottom = 8.dp)
                                ) {
                                    AppUpdateNotificationCard(
                                        versionName = available.versionName,
                                        changelog = available.changelog,
                                        onUpdateClick = {
                                            InAppUpdater.requestOpenUpdateSheet()
                                            navController.popBackStack()
                                        }
                                    )
                                }
                            }
                        }
                    }

                    val backup = uiState.backupStatus
                    if (backup.lastError != null || (selectedCategory == ActivityCategory.SYSTEM && backup.enabled)) {
                        item(key = "backup_status_card") {
                            Box(
                                modifier = Modifier
                                    .animateItem(fadeInSpec = tween(240))
                                    .padding(bottom = 8.dp)
                            ) {
                                BackupStatusNotificationCard(
                                    status = backup,
                                    onOpenBackup = {
                                        navController.navigateSafely(
                                            Screen.SettingsCategory.createRoute(SettingsCategory.BACKUP_RESTORE.id)
                                        )
                                    }
                                )
                            }
                        }
                    }
                }

                if (uiState.isLoading) {
                    item(key = "loading_state") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 56.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator()
                        }
                    }
                } else {
                    // "New" section
                    if (filteredNewItems.isNotEmpty()) {
                        item(key = "header_new") {
                            ActivitySectionHeader(title = "New")
                        }
                        itemsIndexed(
                            items = filteredNewItems,
                            key = { _, item -> item.id }
                        ) { index, item ->
                            ActivityNotificationRow(
                                item = item,
                                shape = expressiveGroupedCardShape(index, filteredNewItems.size),
                                onClick = { handleItemClick(item) },
                                onDelete = item.deleteToken?.let { { viewModel.deleteNotification(item) } },
                                modifier = Modifier
                                    .animateItem(
                                        fadeInSpec = tween(260),
                                        placementSpec = spring(
                                            dampingRatio = 0.84f,
                                            stiffness = Spring.StiffnessMediumLow
                                        )
                                    )
                                    .expressiveListItemScrollAnimation(listState)
                                    .padding(
                                        start = 16.dp,
                                        end = 16.dp,
                                        bottom = if (index < filteredNewItems.lastIndex) ExpressiveGroupedCardSpacing else 8.dp
                                    )
                            )
                        }
                    }

                    // "Earlier" section
                    if (filteredEarlierItems.isNotEmpty()) {
                        item(key = "header_earlier") {
                            ActivitySectionHeader(title = "Earlier")
                        }
                        itemsIndexed(
                            items = filteredEarlierItems,
                            key = { _, item -> item.id }
                        ) { index, item ->
                            ActivityNotificationRow(
                                item = item,
                                shape = expressiveGroupedCardShape(index, filteredEarlierItems.size),
                                onClick = { handleItemClick(item) },
                                onDelete = item.deleteToken?.let { { viewModel.deleteNotification(item) } },
                                modifier = Modifier
                                    .animateItem(
                                        fadeInSpec = tween(260),
                                        placementSpec = spring(
                                            dampingRatio = 0.84f,
                                            stiffness = Spring.StiffnessMediumLow
                                        )
                                    )
                                    .expressiveListItemScrollAnimation(listState)
                                    .padding(
                                        start = 16.dp,
                                        end = 16.dp,
                                        bottom = if (index < filteredEarlierItems.lastIndex) ExpressiveGroupedCardSpacing else 8.dp
                                    )
                            )
                        }
                    }

                    // "Suggested for you" artists section
                    if (showSuggestedArtists) {
                        item(key = "header_suggested") {
                            Text(
                                text = "Suggested for you",
                                fontFamily = GoogleSansRounded,
                                fontWeight = FontWeight.Bold,
                                fontSize = 21.sp,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 8.dp)
                            )
                        }
                        itemsIndexed(
                            items = uiState.suggestedArtists,
                            key = { _, artist -> "artist_${artist.id}" }
                        ) { index, artist ->
                            SuggestedArtistRow(
                                artist = artist,
                                shape = expressiveGroupedCardShape(index, uiState.suggestedArtists.size),
                                isUpdating = artist.id in uiState.subscribingArtistIds,
                                onArtistClick = {
                                    navController.navigateSafely(Screen.ArtistDetail.createRoute(artist.id))
                                },
                                onSubscribeClick = { viewModel.toggleSubscribeArtist(artist) },
                                modifier = Modifier
                                    .animateItem(
                                        fadeInSpec = tween(260),
                                        placementSpec = spring(
                                            dampingRatio = 0.84f,
                                            stiffness = Spring.StiffnessMediumLow
                                        )
                                    )
                                    .expressiveListItemScrollAnimation(listState)
                                    .padding(
                                        start = 16.dp,
                                        end = 16.dp,
                                        bottom = if (index < uiState.suggestedArtists.lastIndex) ExpressiveGroupedCardSpacing else 8.dp
                                    )
                            )
                        }
                    }

                    // Empty state
                    val nothingVisible = filteredNewItems.isEmpty() &&
                        filteredEarlierItems.isEmpty() &&
                        !showSuggestedArtists &&
                        !(showSystemAlerts && (uiState.muzoQuota != null || uiState.hasNewerAppUpdate || uiState.backupStatus.lastError != null))

                    if (nothingVisible) {
                        item(key = "empty_state") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 32.dp, vertical = 56.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    modifier = Modifier.size(64.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Rounded.Notifications,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(30.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = "You're all caught up",
                                    fontFamily = GoogleSansRounded,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 18.sp,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = if (!uiState.isSignedIn) {
                                        "Sign in to your YouTube account to see your YouTube notifications here."
                                    } else {
                                        "Your YouTube notifications, quota alerts, and app updates will appear here."
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
        }

        // Progressive edge-to-edge top backdrop (fades in smoothly as content scrolls under header)
        ProgressiveStatusBarHeaderBackdrop(
            extraHeight = 82.dp,
            alpha = topBackdropAlpha,
            modifier = Modifier.align(Alignment.TopCenter)
        )

        // Floating edge-to-edge top header controls
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f),
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .clickable { navController.popBackStack() }
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Text(
                text = "Activity",
                fontFamily = GoogleSansRounded,
                fontWeight = FontWeight.Bold,
                fontSize = 24.sp,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )

            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f),
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .clickable(enabled = !uiState.isRefreshing) {
                        viewModel.refresh(initial = false)
                    }
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "Refresh activity",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .size(20.dp)
                            .graphicsLayer {
                                rotationZ = if (uiState.isRefreshing) refreshRotation else 0f
                            }
                    )
                }
            }

            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f),
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .clickable { navController.navigateSafely(Screen.Settings.route) }
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.Settings,
                        contentDescription = "Settings",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        // Soft bottom edge-to-edge gradient fade behind mini-player
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(navBarHeight + 48.dp)
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color.Transparent,
                            surfaceColor.copy(alpha = 0.85f),
                            surfaceColor
                        )
                    )
                )
        )
    }
}

@Composable
private fun ActivitySectionHeader(title: String) {
    Text(
        text = title,
        fontFamily = GoogleSansRounded,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 6.dp)
    )
}

@Composable
private fun MuzoQuotaAlertCard(
    quota: MuzoQuotaStatus,
    onOpenSources: () -> Unit
) {
    val exhausted = quota.isExhausted
    val containerColor = if (exhausted) {
        MaterialTheme.colorScheme.errorContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val contentColor = if (exhausted) {
        MaterialTheme.colorScheme.onErrorContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    val rawProgress = (quota.usageToday.toFloat() / quota.dailyLimit.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
    val animatedProgress by animateFloatAsState(
        targetValue = rawProgress,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessLow),
        label = "muzo_quota_progress"
    )

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = containerColor,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = if (exhausted) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(40.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (exhausted) Icons.Rounded.Warning else Icons.Rounded.Info,
                            contentDescription = null,
                            tint = if (exhausted) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (exhausted) "Muzo Data daily limit reached" else "${quota.sourceName} daily quota",
                        fontFamily = GoogleSansRounded,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                        color = contentColor
                    )
                    Text(
                        text = if (exhausted) {
                            "All ${quota.dailyLimit} requests used today. Lossless playback will automatically fall back to other sources until UTC midnight."
                        } else {
                            val prefix = if (quota.isEstimated) "~" else ""
                            "$prefix${quota.usageToday} / ${quota.dailyLimit} requests used today • ${quota.remainingToday} remaining"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = contentColor.copy(alpha = 0.85f)
                    )
                }
            }

            LinearProgressIndicator(
                progress = { animatedProgress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(50)),
                color = if (exhausted) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                trackColor = contentColor.copy(alpha = 0.16f),
                strokeCap = StrokeCap.Round
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                if (exhausted) {
                    Button(
                        onClick = onOpenSources,
                        shape = RoundedCornerShape(50),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError
                        ),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = "Manage Sources",
                            fontFamily = GoogleSansRounded,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp
                        )
                    }
                } else {
                    OutlinedButton(
                        onClick = onOpenSources,
                        shape = RoundedCornerShape(50),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = "Sources",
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

@Composable
private fun AppUpdateNotificationCard(
    versionName: String,
    changelog: String?,
    onUpdateClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(40.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.Star,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "PixelMusic $versionName is ready",
                    fontFamily = GoogleSansRounded,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
                val preview = changelog?.lineSequence()?.firstOrNull { it.isNotBlank() }?.trim()
                    ?: "Tap to view release notes and install the latest build."
                Text(
                    text = preview,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Button(
                onClick = onUpdateClick,
                shape = RoundedCornerShape(50),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
            ) {
                Text(
                    text = "Update",
                    fontFamily = GoogleSansRounded,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp
                )
            }
        }
    }
}

@Composable
private fun BackupStatusNotificationCard(
    status: AutoBackupStatus,
    onOpenBackup: () -> Unit
) {
    val hasError = !status.lastError.isNullOrBlank()
    val containerColor = if (hasError) {
        MaterialTheme.colorScheme.errorContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val contentColor = if (hasError) {
        MaterialTheme.colorScheme.onErrorContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    val subtitle = when {
        hasError -> status.lastError.orEmpty()
        status.lastBackupTimeMs > 0L -> {
            val formatted = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                .format(Date(status.lastBackupTimeMs))
            "Last synced $formatted • ${status.locationLabel}"
        }
        else -> "Automatic backup is active in ${status.locationLabel}"
    }

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = containerColor,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(24.dp))
            .clickable(onClick = onOpenBackup)
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = if (hasError) Icons.Rounded.Warning else Icons.Rounded.CheckCircle,
                contentDescription = null,
                tint = if (hasError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(24.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (hasError) "Automatic backup needs attention" else "Automatic backup active",
                    fontFamily = GoogleSansRounded,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp,
                    color = contentColor
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = contentColor.copy(alpha = 0.8f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun ActivityNotificationRow(
    item: ActivityFeedItem,
    shape: Shape,
    onClick: () -> Unit,
    onDelete: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val hasDistinctLeadingAvatar = !item.leadingAvatarUrl.isNullOrBlank() &&
        item.leadingAvatarUrl != item.trailingThumbUrl

    Surface(
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Leading circular artist avatar or category icon badge
            if (hasDistinctLeadingAvatar) {
                SmartImage(
                    model = item.leadingAvatarUrl,
                    contentDescription = item.highlight,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                )
            } else {
                val (badgeBg, badgeTint, badgeIcon) = when (item.category) {
                    ActivityCategory.RELEASES -> Triple(
                        MaterialTheme.colorScheme.primaryContainer,
                        MaterialTheme.colorScheme.onPrimaryContainer,
                        Icons.Rounded.Star
                    )
                    ActivityCategory.TRENDING -> Triple(
                        MaterialTheme.colorScheme.tertiaryContainer,
                        MaterialTheme.colorScheme.onTertiaryContainer,
                        Icons.Rounded.PlayArrow
                    )
                    ActivityCategory.RECOMMENDED -> Triple(
                        MaterialTheme.colorScheme.secondaryContainer,
                        MaterialTheme.colorScheme.onSecondaryContainer,
                        Icons.Rounded.Favorite
                    )
                    else -> Triple(
                        MaterialTheme.colorScheme.primaryContainer,
                        MaterialTheme.colorScheme.onPrimaryContainer,
                        Icons.Rounded.Notifications
                    )
                }
                Surface(
                    shape = CircleShape,
                    color = badgeBg,
                    modifier = Modifier.size(44.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = badgeIcon,
                            contentDescription = null,
                            tint = badgeTint,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            // Middle text block
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = buildAnnotatedString {
                        if (item.highlight.isNotBlank()) {
                            withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)) {
                                append(item.highlight)
                            }
                        }
                        if (item.title.isNotBlank()) {
                            if (item.highlight.isNotBlank()) append(" ")
                            withStyle(SpanStyle(fontWeight = FontWeight.Normal, color = MaterialTheme.colorScheme.onSurface)) {
                                append(item.title)
                            }
                        }
                        if (item.subtitle.isNotBlank() && item.category == ActivityCategory.RELEASES) {
                            append(" ")
                            withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)) {
                                append(item.subtitle)
                            }
                        }
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )

                val metaLine = buildString {
                    if (item.subtitle.isNotBlank() && item.category != ActivityCategory.RELEASES) {
                        append(item.subtitle)
                        if (item.timestampLabel.isNotBlank()) append(" • ")
                    }
                    append(item.timestampLabel)
                }
                if (metaLine.isNotBlank()) {
                    Text(
                        text = metaLine,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Trailing rounded square artwork thumbnail
            if (!item.trailingThumbUrl.isNullOrBlank()) {
                SmartImage(
                    model = item.trailingThumbUrl,
                    contentDescription = item.subtitle.ifBlank { item.highlight },
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(52.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                )
            }

            // Dismiss / hide notification button (calls YouTube API)
            if (onDelete != null) {
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Hide notification",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun SuggestedArtistRow(
    artist: SuggestedArtistItem,
    shape: Shape,
    isUpdating: Boolean,
    onArtistClick: () -> Unit,
    onSubscribeClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val pillBg by animateColorAsState(
        targetValue = if (artist.isSubscribed) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.primary
        },
        animationSpec = tween(220),
        label = "subscribe_pill_bg_${artist.id}"
    )
    val pillFg by animateColorAsState(
        targetValue = if (artist.isSubscribed) {
            MaterialTheme.colorScheme.onSecondaryContainer
        } else {
            MaterialTheme.colorScheme.onPrimary
        },
        animationSpec = tween(220),
        label = "subscribe_pill_fg_${artist.id}"
    )

    Surface(
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .clickable(onClick = onArtistClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (!artist.thumbnailUrl.isNullOrBlank()) {
                SmartImage(
                    model = artist.thumbnailUrl,
                    contentDescription = artist.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(52.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                )
            } else {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(52.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = artist.name.trim().firstOrNull()?.uppercase() ?: "A",
                            fontFamily = GoogleSansRounded,
                            fontWeight = FontWeight.Bold,
                            fontSize = 20.sp,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = artist.name,
                    fontFamily = GoogleSansRounded,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (artist.subtitle.isNotBlank()) {
                    Text(
                        text = artist.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Surface(
                shape = CircleShape,
                color = pillBg,
                modifier = Modifier
                    .animateContentSize(
                        animationSpec = spring(
                            dampingRatio = 0.8f,
                            stiffness = Spring.StiffnessMedium
                        )
                    )
                    .clip(CircleShape)
                    .clickable(enabled = !isUpdating, onClick = onSubscribeClick)
            ) {
                AnimatedContent(
                    targetState = Triple(artist.isSubscribed, isUpdating, Unit),
                    transitionSpec = {
                        fadeIn(tween(180)) togetherWith fadeOut(tween(140))
                    },
                    label = "subscribe_pill_content_${artist.id}"
                ) { (subscribed, updating, _) ->
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (subscribed && !updating) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = null,
                                tint = pillFg,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        Text(
                            text = when {
                                updating -> "..."
                                subscribed -> "Subscribed"
                                else -> "Subscribe"
                            },
                            fontFamily = GoogleSansRounded,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                            color = pillFg
                        )
                    }
                }
            }
        }
    }
}
