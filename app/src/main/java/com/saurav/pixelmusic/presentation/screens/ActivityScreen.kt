package com.saurav.pixelmusic.presentation.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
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
import com.saurav.pixelmusic.presentation.model.SettingsCategory
import com.saurav.pixelmusic.edition.ActivityCategory
import com.saurav.pixelmusic.edition.ActivityFeedItem
import com.saurav.pixelmusic.edition.ActivityTargetType
import com.saurav.pixelmusic.edition.EditionHooksRegistry
import com.saurav.pixelmusic.edition.MuzoQuotaStatus
import com.saurav.pixelmusic.edition.SuggestedArtistItem
import com.saurav.pixelmusic.presentation.components.SmartImage
import com.saurav.pixelmusic.presentation.navigation.Screen
import com.saurav.pixelmusic.presentation.navigation.navigateSafely
import com.saurav.pixelmusic.presentation.viewmodel.ActivityViewModel
import com.saurav.pixelmusic.presentation.viewmodel.PlayerViewModel
import com.saurav.pixelmusic.ui.theme.GoogleSansRounded
import com.saurav.pixelmusic.utils.InAppUpdater
import com.saurav.pixelmusic.utils.UpdateState
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ActivityScreen(
    navController: NavHostController,
    playerViewModel: PlayerViewModel,
    viewModel: ActivityViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    val showSystemAlerts = uiState.selectedCategory == ActivityCategory.ALL ||
        uiState.selectedCategory == ActivityCategory.SYSTEM

    val filteredNewItems = uiState.newItems.filter { item ->
        uiState.selectedCategory == ActivityCategory.ALL || item.category == uiState.selectedCategory
    }
    val filteredEarlierItems = uiState.earlierItems.filter { item ->
        uiState.selectedCategory == ActivityCategory.ALL || item.category == uiState.selectedCategory
    }
    val showSuggestedArtists = uiState.suggestedArtists.isNotEmpty() &&
        (uiState.selectedCategory == ActivityCategory.ALL || uiState.selectedCategory == ActivityCategory.RECOMMENDED)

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

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { navController.popBackStack() }) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back",
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Activity",
                    fontFamily = GoogleSansRounded,
                    fontWeight = FontWeight.Bold,
                    fontSize = 24.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = { viewModel.refresh(initial = false) },
                    enabled = !uiState.isRefreshing
                ) {
                    if (uiState.isRefreshing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Refresh activity",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                IconButton(onClick = { navController.navigateSafely(Screen.Settings.route) }) {
                    Icon(
                        imageVector = Icons.Rounded.Settings,
                        contentDescription = "Settings",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .navigationBarsPadding(),
            contentPadding = PaddingValues(bottom = 112.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Category filter chips
            item(key = "filter_chips") {
                val categories = listOf(
                    ActivityCategory.ALL to "All",
                    ActivityCategory.SYSTEM to "Alerts",
                    ActivityCategory.RELEASES to "Releases",
                    ActivityCategory.TRENDING to "Trending",
                    ActivityCategory.RECOMMENDED to "For you"
                )
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(categories, key = { it.first.name }) { (cat, label) ->
                        val selected = uiState.selectedCategory == cat
                        FilterChip(
                            selected = selected,
                            onClick = { viewModel.selectCategory(cat) },
                            label = {
                                Text(
                                    text = label,
                                    fontFamily = GoogleSansRounded,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                                )
                            },
                            shape = RoundedCornerShape(50),
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        )
                    }
                }
            }

            // System & Quota Alerts
            if (showSystemAlerts) {
                val quota = uiState.muzoQuota
                if (quota != null) {
                    item(key = "muzo_quota_card") {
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

                if (uiState.hasNewerAppUpdate) {
                    val available = uiState.updateState as? UpdateState.Available
                    if (available != null) {
                        item(key = "app_update_card") {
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

                val backup = uiState.backupStatus
                if (backup.lastError != null || (uiState.selectedCategory == ActivityCategory.SYSTEM && backup.enabled)) {
                    item(key = "backup_status_card") {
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

            if (uiState.isLoading) {
                item(key = "loading_state") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 48.dp),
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
                    items(filteredNewItems, key = { it.id }) { item ->
                        ActivityNotificationRow(
                            item = item,
                            onClick = { handleItemClick(item) }
                        )
                    }
                }

                // "Earlier" section
                if (filteredEarlierItems.isNotEmpty()) {
                    item(key = "header_earlier") {
                        ActivitySectionHeader(title = "Earlier")
                    }
                    items(filteredEarlierItems, key = { it.id }) { item ->
                        ActivityNotificationRow(
                            item = item,
                            onClick = { handleItemClick(item) }
                        )
                    }
                }

                // "Suggested for you" artists section
                if (showSuggestedArtists) {
                    item(key = "header_suggested") {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "Suggested for you",
                            fontFamily = GoogleSansRounded,
                            fontWeight = FontWeight.Bold,
                            fontSize = 22.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                        )
                    }
                    items(uiState.suggestedArtists, key = { "artist_${it.id}" }) { artist ->
                        SuggestedArtistRow(
                            artist = artist,
                            isUpdating = artist.id in uiState.subscribingArtistIds,
                            onArtistClick = {
                                navController.navigateSafely(Screen.ArtistDetail.createRoute(artist.id))
                            },
                            onSubscribeClick = { viewModel.toggleSubscribeArtist(artist) }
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
                                text = "New releases, trending tracks, quota alerts, and app updates will appear here.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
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
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 2.dp)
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
    val progress = (quota.usageToday.toFloat() / quota.dailyLimit.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)

    Surface(
        shape = RoundedCornerShape(22.dp),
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
                progress = { progress },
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
        shape = RoundedCornerShape(22.dp),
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
        shape = RoundedCornerShape(20.dp),
        color = containerColor,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(20.dp))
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
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Leading circular avatar
        if (!item.leadingAvatarUrl.isNullOrBlank()) {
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
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(44.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.Notifications,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        // Middle text block matching YouTube Music Activity style
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                text = buildAnnotatedString {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)) {
                        append(item.highlight)
                    }
                    if (item.title.isNotBlank()) {
                        append(" ")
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
                    .size(54.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            )
        }
    }
}

@Composable
private fun SuggestedArtistRow(
    artist: SuggestedArtistItem,
    isUpdating: Boolean,
    onArtistClick: () -> Unit,
    onSubscribeClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onArtistClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        SmartImage(
            model = artist.thumbnailUrl,
            contentDescription = artist.name,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(54.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
        )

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

        if (artist.isSubscribed) {
            OutlinedButton(
                onClick = onSubscribeClick,
                enabled = !isUpdating,
                shape = RoundedCornerShape(50),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "Subscribed",
                    fontFamily = GoogleSansRounded,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp
                )
            }
        } else {
            Button(
                onClick = onSubscribeClick,
                enabled = !isUpdating,
                shape = RoundedCornerShape(50),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.onSurface,
                    contentColor = MaterialTheme.colorScheme.surface
                ),
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 6.dp)
            ) {
                Text(
                    text = if (isUpdating) "..." else "Subscribe",
                    fontFamily = GoogleSansRounded,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp
                )
            }
        }
    }
}
