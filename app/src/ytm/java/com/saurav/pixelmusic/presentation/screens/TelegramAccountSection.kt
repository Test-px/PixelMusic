package com.saurav.pixelmusic.presentation.screens

import android.text.format.Formatter
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Phone
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.saurav.pixelmusic.R
import com.saurav.pixelmusic.data.telegram.TdlibDownloadState
import com.saurav.pixelmusic.data.telegram.TelegramAuthState
import com.saurav.pixelmusic.data.telegram.TelegramChatItem
import com.saurav.pixelmusic.data.telegram.TelegramClientManager
import com.saurav.pixelmusic.data.telegram.TelegramMusicResolver
import com.saurav.pixelmusic.data.telegram.TelegramPreferencesStore
import com.saurav.pixelmusic.presentation.components.PixelToast as Toast
import com.saurav.pixelmusic.presentation.components.SmoothModalBottomSheet
import com.saurav.pixelmusic.ui.liquidglass.LiquidGlassSwitch
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import racra.compose.smooth_corner_rect_library.AbsoluteSmoothCornerShape
import javax.inject.Inject

@HiltViewModel
class TelegramAccountViewModel @Inject constructor(
    private val clientManager: TelegramClientManager,
    private val musicResolver: TelegramMusicResolver,
    private val prefsStore: TelegramPreferencesStore
) : ViewModel() {

    val authState: StateFlow<TelegramAuthState> = clientManager.authState
    val downloadState: StateFlow<TdlibDownloadState> = clientManager.nativeLoader.downloadState
    val availableChats: StateFlow<List<TelegramChatItem>> = clientManager.availableChats
    val streamingEnabled: StateFlow<Boolean> = prefsStore.streamingEnabled
    val globalSearchEnabled: StateFlow<Boolean> = prefsStore.globalSearchEnabled
    val selectedChatIds: StateFlow<Set<Long>> = prefsStore.selectedChatIds
    val uploadTargetChatId: StateFlow<Long> = prefsStore.uploadTargetChatId
    val suggestUploadEnabled: StateFlow<Boolean> = prefsStore.suggestUploadEnabled
    val autoUploadEnabled: StateFlow<Boolean> = prefsStore.autoUploadEnabled
    val contributeToCommunityChannel: StateFlow<Boolean> = prefsStore.contributeToCommunityChannel
    val indexedTrackCount: StateFlow<Int> = prefsStore.indexedTrackCount

    private val _cacheSizeBytes = MutableStateFlow(0L)
    val cacheSizeBytes: StateFlow<Long> = _cacheSizeBytes.asStateFlow()

    private val _actionError = MutableStateFlow<String?>(null)
    val actionError: StateFlow<String?> = _actionError.asStateFlow()

    private val _isSubmitting = MutableStateFlow(false)
    val isSubmitting: StateFlow<Boolean> = _isSubmitting.asStateFlow()

    private val _isRefreshingChats = MutableStateFlow(false)
    val isRefreshingChats: StateFlow<Boolean> = _isRefreshingChats.asStateFlow()

    private val _isSyncingChannels = MutableStateFlow(false)
    val isSyncingChannels: StateFlow<Boolean> = _isSyncingChannels.asStateFlow()

    fun refreshCacheSize() {
        viewModelScope.launch {
            _cacheSizeBytes.value = clientManager.getCacheSizeBytes()
        }
    }

    fun startConnectFlow() {
        _actionError.value = null
        viewModelScope.launch {
            val res = clientManager.ensureStarted()
            if (res.isFailure) {
                _actionError.value = res.exceptionOrNull()?.message ?: "Could not start Telegram engine"
            }
        }
    }

    fun submitPhone(phone: String) {
        _actionError.value = null
        _isSubmitting.value = true
        viewModelScope.launch {
            val res = clientManager.submitPhoneNumber(phone)
            _isSubmitting.value = false
            if (res.isFailure) {
                _actionError.value = res.exceptionOrNull()?.message ?: "Invalid phone number"
            }
        }
    }

    fun submitCode(code: String) {
        _actionError.value = null
        _isSubmitting.value = true
        viewModelScope.launch {
            val res = clientManager.submitAuthCode(code)
            _isSubmitting.value = false
            if (res.isFailure) {
                _actionError.value = res.exceptionOrNull()?.message ?: "Invalid verification code"
            }
        }
    }

    fun submitPassword(password: String) {
        _actionError.value = null
        _isSubmitting.value = true
        viewModelScope.launch {
            val res = clientManager.submitPassword(password)
            _isSubmitting.value = false
            if (res.isFailure) {
                _actionError.value = res.exceptionOrNull()?.message ?: "Incorrect 2FA password"
            }
        }
    }

    fun setStreamingEnabled(enabled: Boolean) = prefsStore.setStreamingEnabled(enabled)
    fun setGlobalSearchEnabled(enabled: Boolean) = prefsStore.setGlobalSearchEnabled(enabled)
    fun setSuggestUploadEnabled(enabled: Boolean) = prefsStore.setSuggestUploadEnabled(enabled)
    fun setAutoUploadEnabled(enabled: Boolean) = prefsStore.setAutoUploadEnabled(enabled)
    fun setContributeToCommunityChannel(enabled: Boolean) =
        prefsStore.setContributeToCommunityChannel(enabled)
    fun setUploadTargetChatId(chatId: Long) = prefsStore.setUploadTargetChatId(chatId)
    fun toggleChat(chatId: Long) = prefsStore.toggleChatSelected(chatId)

    fun refreshChats() {
        if (_isRefreshingChats.value) return
        _isRefreshingChats.value = true
        viewModelScope.launch {
            runCatching { clientManager.refreshChats() }
            _isRefreshingChats.value = false
        }
    }

    fun syncChannels(onDone: ((Result<Int>) -> Unit)? = null) {
        if (_isSyncingChannels.value) return
        _isSyncingChannels.value = true
        viewModelScope.launch {
            val res = musicResolver.syncSelectedChannels()
            _isSyncingChannels.value = false
            onDone?.invoke(res)
        }
    }

    fun clearCache(onDone: () -> Unit) {
        viewModelScope.launch {
            clientManager.clearFileCache()
            _cacheSizeBytes.value = clientManager.getCacheSizeBytes()
            onDone()
        }
    }

    fun logout(onDone: () -> Unit) {
        viewModelScope.launch {
            clientManager.logout()
            _cacheSizeBytes.value = 0L
            onDone()
        }
    }

    fun clearError() {
        _actionError.value = null
    }
}

@Composable
fun TelegramAccountCard(
    viewModel: TelegramAccountViewModel = hiltViewModel()
) {
    val context = LocalContext.current
    val authState by viewModel.authState.collectAsStateWithLifecycle()
    val downloadState by viewModel.downloadState.collectAsStateWithLifecycle()
    val streamingEnabled by viewModel.streamingEnabled.collectAsStateWithLifecycle()
    val globalSearchEnabled by viewModel.globalSearchEnabled.collectAsStateWithLifecycle()
    val suggestUploadEnabled by viewModel.suggestUploadEnabled.collectAsStateWithLifecycle()
    val autoUploadEnabled by viewModel.autoUploadEnabled.collectAsStateWithLifecycle()
    val contributeToCommunityChannel by viewModel.contributeToCommunityChannel.collectAsStateWithLifecycle()
    val selectedChatIds by viewModel.selectedChatIds.collectAsStateWithLifecycle()
    val uploadTargetChatId by viewModel.uploadTargetChatId.collectAsStateWithLifecycle()
    val availableChats by viewModel.availableChats.collectAsStateWithLifecycle()
    val indexedTrackCount by viewModel.indexedTrackCount.collectAsStateWithLifecycle()
    val cacheSizeBytes by viewModel.cacheSizeBytes.collectAsStateWithLifecycle()
    val actionError by viewModel.actionError.collectAsStateWithLifecycle()
    val isSubmitting by viewModel.isSubmitting.collectAsStateWithLifecycle()
    val isRefreshingChats by viewModel.isRefreshingChats.collectAsStateWithLifecycle()
    val isSyncingChannels by viewModel.isSyncingChannels.collectAsStateWithLifecycle()

    var showAuthSheet by remember { mutableStateOf(false) }
    var showChatsSheet by remember { mutableStateOf(false) }
    var showUploadTargetSheet by remember { mutableStateOf(false) }
    var chatsSnapshotBeforePicker by remember { mutableStateOf<Set<Long>>(emptySet()) }

    val readyState = authState as? TelegramAuthState.Ready

    LaunchedEffect(readyState) {
        if (readyState != null) {
            showAuthSheet = false
            viewModel.refreshCacheSize()
        }
    }

    val cardShape = AbsoluteSmoothCornerShape(28.dp, 60)
    val telegramBlue = Color(0xFF229ED9)
    val iconContainer = MaterialTheme.colorScheme.secondaryContainer
    val iconTint = MaterialTheme.colorScheme.onSecondaryContainer

    val uploadTargetTitle = remember(uploadTargetChatId, availableChats, readyState) {
        val savedId = readyState?.user?.userId ?: 0L
        if (uploadTargetChatId == 0L || uploadTargetChatId == savedId) {
            "Saved Messages"
        } else {
            availableChats.firstOrNull { it.chatId == uploadTargetChatId }?.title ?: "Selected Chat"
        }
    }

    Card(
        shape = cardShape,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Surface(
                    shape = AbsoluteSmoothCornerShape(16.dp, 60),
                    color = iconContainer
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Send,
                        contentDescription = null,
                        tint = iconTint,
                        modifier = Modifier
                            .padding(10.dp)
                            .size(20.dp)
                    )
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Telegram",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    val subtitle = when {
                        readyState != null -> {
                            val handle = readyState.user.username?.let { " • @$it" }.orEmpty()
                            "${readyState.user.displayName}$handle"
                        }
                        downloadState is TdlibDownloadState.Downloading -> {
                            val d = downloadState as TdlibDownloadState.Downloading
                            val pct = (d.progress * 100).toInt()
                            "Downloading engine ($pct%)…"
                        }
                        downloadState is TdlibDownloadState.VerifyingAndExtracting ->
                            "Preparing Telegram engine…"
                        authState is TelegramAuthState.Initializing ->
                            "Starting Telegram engine…"
                        else ->
                            "Lossless FLAC/ALAC from your chats & channels"
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (readyState != null) {
                    Surface(
                        shape = AbsoluteSmoothCornerShape(12.dp, 60),
                        color = telegramBlue.copy(alpha = 0.16f)
                    ) {
                        Text(
                            text = "Connected",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            if (downloadState is TdlibDownloadState.Downloading) {
                val d = downloadState as TdlibDownloadState.Downloading
                LinearProgressIndicator(
                    progress = { d.progress },
                    modifier = Modifier.fillMaxWidth()
                )
            } else if (downloadState is TdlibDownloadState.CheckingManifest ||
                downloadState is TdlibDownloadState.VerifyingAndExtracting
            ) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            if (readyState == null) {
                FilledTonalButton(
                    onClick = {
                        showAuthSheet = true
                        viewModel.startConnectFlow()
                    },
                    shape = AbsoluteSmoothCornerShape(18.dp, 60),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Send,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Connect Telegram", fontWeight = FontWeight.SemiBold)
                }
            } else {
                // Status pill matching ConnectedAccountCard
                Surface(
                    shape = AbsoluteSmoothCornerShape(14.dp, 60),
                    color = MaterialTheme.colorScheme.surfaceContainerLow
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.rounded_sync_24),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        val scopeText = if (selectedChatIds.isEmpty()) "Saved Messages" else "${selectedChatIds.size} selected chats"
                        Text(
                            text = "$indexedTrackCount synced tracks • $scopeText",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                // Toggles container with LiquidGlassSwitch
                Surface(
                    shape = AbsoluteSmoothCornerShape(20.dp, 60),
                    color = MaterialTheme.colorScheme.surfaceContainerLow
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        TelegramToggleRow(
                            title = "Lossless Streaming",
                            subtitle = "Use Telegram when streaming quality is Lossless",
                            checked = streamingEnabled,
                            onCheckedChange = { viewModel.setStreamingEnabled(it) }
                        )

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f))

                        TelegramToggleRow(
                            title = "Global Search Fallback",
                            subtitle = "Search all joined chats if not in synced index",
                            checked = globalSearchEnabled,
                            onCheckedChange = { viewModel.setGlobalSearchEnabled(it) }
                        )

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f))

                        TelegramToggleRow(
                            title = "Suggest FLAC Backup",
                            subtitle = "Prompt to upload add-on FLACs missing from Telegram",
                            checked = suggestUploadEnabled,
                            onCheckedChange = { viewModel.setSuggestUploadEnabled(it) }
                        )

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f))

                        TelegramToggleRow(
                            title = "Auto-Upload Lossless",
                            subtitle = "Automatically back up played add-on lossless tracks",
                            checked = autoUploadEnabled,
                            onCheckedChange = { viewModel.setAutoUploadEnabled(it) }
                        )

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f))

                        TelegramToggleRow(
                            title = "Contribute to Community Lossless",
                            subtitle = "Uploads once via @PixelMusicAppBot and mirrors to your chat with 0 extra data. Turn off for owner direct upload.",
                            checked = contributeToCommunityChannel,
                            onCheckedChange = { viewModel.setContributeToCommunityChannel(it) }
                        )

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f))

                        val effectiveUploadTargetLabel = when {
                            uploadTargetChatId == TelegramPreferencesStore.COMMUNITY_LOSSLESS_CHANNEL_ID ->
                                "$uploadTargetTitle (Direct)"
                            contributeToCommunityChannel ->
                                "Community Lossless + $uploadTargetTitle"
                            else -> uploadTargetTitle
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(AbsoluteSmoothCornerShape(12.dp, 60))
                                .clickable {
                                    viewModel.refreshChats()
                                    showUploadTargetSheet = true
                                }
                                .padding(vertical = 4.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Upload Target",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = effectiveUploadTargetLabel,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                contentDescription = "Choose upload target",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }

                FilledTonalButton(
                    onClick = {
                        viewModel.syncChannels { res ->
                            val msg = res.fold(
                                onSuccess = { count -> "Synced $count Telegram audio tracks" },
                                onFailure = { it.message ?: "Channel sync failed" }
                            )
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        }
                    },
                    enabled = !isSyncingChannels,
                    shape = AbsoluteSmoothCornerShape(18.dp, 60),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                ) {
                    if (isSyncingChannels) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Syncing Channels…", fontWeight = FontWeight.SemiBold)
                    } else {
                        Icon(
                            painter = painterResource(R.drawable.rounded_sync_24),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Sync Channels Now", fontWeight = FontWeight.SemiBold)
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    FilledTonalButton(
                        onClick = {
                            chatsSnapshotBeforePicker = selectedChatIds
                            viewModel.refreshChats()
                            showChatsSheet = true
                        },
                        shape = AbsoluteSmoothCornerShape(18.dp, 60),
                        modifier = Modifier
                            .weight(1f)
                            .height(46.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Chats", fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }

                    OutlinedButton(
                        onClick = {
                            viewModel.clearCache {
                                Toast.makeText(context, "Telegram cache cleared", Toast.LENGTH_SHORT).show()
                            }
                        },
                        shape = AbsoluteSmoothCornerShape(18.dp, 60),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                        modifier = Modifier
                            .weight(1f)
                            .height(46.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Delete,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = Formatter.formatShortFileSize(context, cacheSizeBytes),
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                OutlinedButton(
                    onClick = {
                        viewModel.logout {
                            Toast.makeText(context, "Logged out from Telegram", Toast.LENGTH_SHORT).show()
                        }
                    },
                    shape = AbsoluteSmoothCornerShape(18.dp, 60),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp)
                ) {
                    Text(
                        text = "Disconnect Account",
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }

    if (showAuthSheet) {
        TelegramLoginSheet(
            authState = authState,
            downloadState = downloadState,
            isSubmitting = isSubmitting,
            actionError = actionError,
            onRetryInit = { viewModel.startConnectFlow() },
            onSubmitPhone = { viewModel.submitPhone(it) },
            onSubmitCode = { viewModel.submitCode(it) },
            onSubmitPassword = { viewModel.submitPassword(it) },
            onDismiss = {
                viewModel.clearError()
                showAuthSheet = false
            }
        )
    }

    if (showChatsSheet) {
        TelegramChatsPickerSheet(
            chats = availableChats,
            selectedIds = selectedChatIds,
            isRefreshing = isRefreshingChats,
            onToggle = { viewModel.toggleChat(it) },
            onRefresh = { viewModel.refreshChats() },
            onDismiss = {
                showChatsSheet = false
                if (selectedChatIds != chatsSnapshotBeforePicker) {
                    viewModel.syncChannels()
                }
            }
        )
    }

    if (showUploadTargetSheet) {
        TelegramUploadTargetSheet(
            chats = availableChats,
            selectedTargetId = uploadTargetChatId.takeIf { it != 0L } ?: (readyState?.user?.userId ?: 0L),
            isRefreshing = isRefreshingChats,
            onSelect = { chatId ->
                viewModel.setUploadTargetChatId(chatId)
                showUploadTargetSheet = false
            },
            onRefresh = { viewModel.refreshChats() },
            onDismiss = { showUploadTargetSheet = false }
        )
    }
}

@Composable
private fun TelegramToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        LiquidGlassSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
    }
}

@Composable
private fun TelegramLoginSheet(
    authState: TelegramAuthState,
    downloadState: TdlibDownloadState,
    isSubmitting: Boolean,
    actionError: String?,
    onRetryInit: () -> Unit,
    onSubmitPhone: (String) -> Unit,
    onSubmitCode: (String) -> Unit,
    onSubmitPassword: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var phoneInput by remember { mutableStateOf("") }
    var codeInput by remember { mutableStateOf("") }
    var passwordInput by remember { mutableStateOf("") }

    val inputShape = AbsoluteSmoothCornerShape(18.dp, 60)
    val inputColors = TextFieldDefaults.colors(
        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
        disabledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
        focusedIndicatorColor = Color.Transparent,
        unfocusedIndicatorColor = Color.Transparent,
        disabledIndicatorColor = Color.Transparent,
        cursorColor = MaterialTheme.colorScheme.primary
    )

    SmoothModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = "Sign in to Telegram",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )

            AnimatedContent(
                targetState = authState,
                transitionSpec = {
                    (fadeIn(tween(220)) + slideInVertically(tween(220)) { it / 6 })
                        .togetherWith(fadeOut(tween(150)) + slideOutVertically(tween(150)) { -it / 8 })
                },
                label = "telegram_auth_step"
            ) { step ->
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    when (step) {
                        is TelegramAuthState.Idle,
                        is TelegramAuthState.Initializing -> {
                            val statusText = when (downloadState) {
                                is TdlibDownloadState.CheckingManifest -> "Checking Telegram engine version…"
                                is TdlibDownloadState.Downloading -> {
                                    val mbRead = downloadState.bytesRead / (1024f * 1024f)
                                    val mbTotal = downloadState.totalBytes / (1024f * 1024f)
                                    if (downloadState.totalBytes > 0L) {
                                        "Downloading Telegram engine (%.1f / %.1f MB)…".format(mbRead, mbTotal)
                                    } else {
                                        "Downloading Telegram engine (%.1f MB)…".format(mbRead)
                                    }
                                }
                                is TdlibDownloadState.VerifyingAndExtracting -> "Verifying checksum & unpacking…"
                                else -> "Initializing Telegram session…"
                            }
                            Text(
                                text = statusText,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (downloadState is TdlibDownloadState.Downloading && downloadState.totalBytes > 0L) {
                                LinearProgressIndicator(
                                    progress = { downloadState.progress },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            } else {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            }
                        }

                        is TelegramAuthState.WaitPhoneNumber -> {
                            Text(
                                text = "Enter your Telegram phone number with country code (e.g., +91 9876543210). Telegram sends an instant in-app code.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            TextField(
                                value = phoneInput,
                                onValueChange = { phoneInput = it },
                                placeholder = { Text("+91 9876543210") },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Rounded.Phone,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                },
                                singleLine = true,
                                shape = inputShape,
                                colors = inputColors,
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Phone,
                                    imeAction = ImeAction.Done
                                ),
                                keyboardActions = KeyboardActions(
                                    onDone = {
                                        if (!isSubmitting && phoneInput.isNotBlank()) onSubmitPhone(phoneInput)
                                    }
                                ),
                                modifier = Modifier.fillMaxWidth()
                            )
                            Button(
                                onClick = { onSubmitPhone(phoneInput) },
                                enabled = !isSubmitting && phoneInput.isNotBlank(),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp),
                                shape = AbsoluteSmoothCornerShape(18.dp, 60)
                            ) {
                                if (isSubmitting) {
                                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                } else {
                                    Text("Send Code", fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }

                        is TelegramAuthState.WaitCode -> {
                            Text(
                                text = "Enter the 5-digit verification code sent to your Telegram app or SMS.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            TextField(
                                value = codeInput,
                                onValueChange = { codeInput = it.filter { ch -> ch.isDigit() } },
                                placeholder = { Text("5-digit verification code") },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                },
                                singleLine = true,
                                shape = inputShape,
                                colors = inputColors,
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Number,
                                    imeAction = ImeAction.Done
                                ),
                                keyboardActions = KeyboardActions(
                                    onDone = {
                                        if (!isSubmitting && codeInput.length >= 4) onSubmitCode(codeInput)
                                    }
                                ),
                                modifier = Modifier.fillMaxWidth()
                            )
                            Button(
                                onClick = { onSubmitCode(codeInput) },
                                enabled = !isSubmitting && codeInput.length >= 4,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp),
                                shape = AbsoluteSmoothCornerShape(18.dp, 60)
                            ) {
                                if (isSubmitting) {
                                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                } else {
                                    Text("Verify Code", fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }

                        is TelegramAuthState.WaitPassword -> {
                            val hintSuffix = step.hint.takeIf { it.isNotBlank() }?.let { " (Hint: $it)" }.orEmpty()
                            Text(
                                text = "Your account has 2-Step Verification enabled. Enter your cloud password$hintSuffix.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            TextField(
                                value = passwordInput,
                                onValueChange = { passwordInput = it },
                                placeholder = { Text("2FA Cloud Password") },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Rounded.Lock,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                },
                                singleLine = true,
                                shape = inputShape,
                                colors = inputColors,
                                visualTransformation = PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Password,
                                    imeAction = ImeAction.Done
                                ),
                                keyboardActions = KeyboardActions(
                                    onDone = {
                                        if (!isSubmitting && passwordInput.isNotEmpty()) onSubmitPassword(passwordInput)
                                    }
                                ),
                                modifier = Modifier.fillMaxWidth()
                            )
                            Button(
                                onClick = { onSubmitPassword(passwordInput) },
                                enabled = !isSubmitting && passwordInput.isNotEmpty(),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp),
                                shape = AbsoluteSmoothCornerShape(18.dp, 60)
                            ) {
                                if (isSubmitting) {
                                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                } else {
                                    Text("Sign In", fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }

                        is TelegramAuthState.Error -> {
                            Text(
                                text = step.message,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error
                            )
                            Button(
                                onClick = onRetryInit,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp),
                                shape = AbsoluteSmoothCornerShape(18.dp, 60)
                            ) {
                                Text("Retry", fontWeight = FontWeight.SemiBold)
                            }
                        }

                        is TelegramAuthState.Ready,
                        is TelegramAuthState.LoggingOut -> {
                            Text(
                                text = "Connected!",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }

            if (!actionError.isNullOrBlank() && authState !is TelegramAuthState.Error) {
                Text(
                    text = actionError,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

@Composable
private fun TelegramChatsPickerSheet(
    chats: List<TelegramChatItem>,
    selectedIds: Set<Long>,
    isRefreshing: Boolean,
    onToggle: (Long) -> Unit,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit
) {
    SmoothModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Search Channels & Chats",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Pick where PixelMusic syncs & searches for lossless audio. Leave empty to use Saved Messages.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = onRefresh, enabled = !isRefreshing) {
                    if (isRefreshing) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Refresh chats")
                    }
                }
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                items(chats, key = { it.chatId }) { chat ->
                    val checked = chat.chatId in selectedIds
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(AbsoluteSmoothCornerShape(14.dp, 60))
                            .clickable { onToggle(chat.chatId) }
                            .padding(horizontal = 8.dp, vertical = 10.dp)
                    ) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = { onToggle(chat.chatId) }
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = chat.title,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = if (chat.isSavedMessages) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = when {
                                    chat.isSavedMessages -> "Your private cloud storage"
                                    chat.isChannel -> "Channel"
                                    else -> "Group"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            Button(
                onClick = onDismiss,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                shape = AbsoluteSmoothCornerShape(18.dp, 60)
            ) {
                Text("Done & Sync", fontWeight = FontWeight.SemiBold)
            }

            Spacer(modifier = Modifier.height(6.dp))
        }
    }
}

@Composable
private fun TelegramUploadTargetSheet(
    chats: List<TelegramChatItem>,
    selectedTargetId: Long,
    isRefreshing: Boolean,
    onSelect: (Long) -> Unit,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit
) {
    SmoothModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "FLAC Upload Target",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Choose where backed-up lossless tracks from add-ons are uploaded. You must have permission to post there.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = onRefresh, enabled = !isRefreshing) {
                    if (isRefreshing) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Refresh chats")
                    }
                }
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                items(chats, key = { it.chatId }) { chat ->
                    val selected = chat.chatId == selectedTargetId
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(AbsoluteSmoothCornerShape(14.dp, 60))
                            .clickable { onSelect(chat.chatId) }
                            .padding(horizontal = 8.dp, vertical = 10.dp)
                    ) {
                        RadioButton(
                            selected = selected,
                            onClick = { onSelect(chat.chatId) }
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = chat.title,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = if (selected || chat.isSavedMessages) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = when {
                                    chat.isSavedMessages -> "Your private cloud storage (recommended)"
                                    chat.isChannel -> "Channel (admin post access required)"
                                    else -> "Group"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}
