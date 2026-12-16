package com.saurav.pixelmusic.presentation.screens

import android.text.format.Formatter
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.saurav.pixelmusic.data.telegram.TdlibDownloadState
import com.saurav.pixelmusic.data.telegram.TelegramAuthState
import com.saurav.pixelmusic.data.telegram.TelegramChatItem
import com.saurav.pixelmusic.data.telegram.TelegramClientManager
import com.saurav.pixelmusic.data.telegram.TelegramPreferencesStore
import com.saurav.pixelmusic.presentation.components.PixelToast as Toast
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class TelegramAccountViewModel @Inject constructor(
    private val clientManager: TelegramClientManager,
    private val prefsStore: TelegramPreferencesStore
) : ViewModel() {

    val authState: StateFlow<TelegramAuthState> = clientManager.authState
    val downloadState: StateFlow<TdlibDownloadState> = clientManager.nativeLoader.downloadState
    val availableChats: StateFlow<List<TelegramChatItem>> = clientManager.availableChats
    val streamingEnabled: StateFlow<Boolean> = prefsStore.streamingEnabled
    val globalSearchEnabled: StateFlow<Boolean> = prefsStore.globalSearchEnabled
    val selectedChatIds: StateFlow<Set<Long>> = prefsStore.selectedChatIds

    private val _cacheSizeBytes = MutableStateFlow(0L)
    val cacheSizeBytes: StateFlow<Long> = _cacheSizeBytes.asStateFlow()

    private val _actionError = MutableStateFlow<String?>(null)
    val actionError: StateFlow<String?> = _actionError.asStateFlow()

    private val _isSubmitting = MutableStateFlow(false)
    val isSubmitting: StateFlow<Boolean> = _isSubmitting.asStateFlow()

    private val _isRefreshingChats = MutableStateFlow(false)
    val isRefreshingChats: StateFlow<Boolean> = _isRefreshingChats.asStateFlow()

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
    fun toggleChat(chatId: Long) = prefsStore.toggleChatSelected(chatId)

    fun refreshChats() {
        if (_isRefreshingChats.value) return
        _isRefreshingChats.value = true
        viewModelScope.launch {
            runCatching { clientManager.refreshChats() }
            _isRefreshingChats.value = false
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TelegramAccountCard(
    viewModel: TelegramAccountViewModel = hiltViewModel()
) {
    val context = LocalContext.current
    val authState by viewModel.authState.collectAsStateWithLifecycle()
    val downloadState by viewModel.downloadState.collectAsStateWithLifecycle()
    val streamingEnabled by viewModel.streamingEnabled.collectAsStateWithLifecycle()
    val globalSearchEnabled by viewModel.globalSearchEnabled.collectAsStateWithLifecycle()
    val selectedChatIds by viewModel.selectedChatIds.collectAsStateWithLifecycle()
    val availableChats by viewModel.availableChats.collectAsStateWithLifecycle()
    val cacheSizeBytes by viewModel.cacheSizeBytes.collectAsStateWithLifecycle()
    val actionError by viewModel.actionError.collectAsStateWithLifecycle()
    val isSubmitting by viewModel.isSubmitting.collectAsStateWithLifecycle()
    val isRefreshingChats by viewModel.isRefreshingChats.collectAsStateWithLifecycle()

    var showAuthSheet by remember { mutableStateOf(false) }
    var showChatsSheet by remember { mutableStateOf(false) }

    val readyState = authState as? TelegramAuthState.Ready

    LaunchedEffect(readyState) {
        if (readyState != null) {
            showAuthSheet = false
            viewModel.refreshCacheSize()
        }
    }

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Send,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Spacer(modifier = Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "Telegram",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        if (readyState != null) {
                            Spacer(modifier = Modifier.width(6.dp))
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = "Connected",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                    val subtitle = when {
                        readyState != null -> {
                            val handle = readyState.user.username?.let { " • @$it" }.orEmpty()
                            "${readyState.user.displayName}$handle"
                        }
                        downloadState is TdlibDownloadState.Downloading -> {
                            val d = downloadState as TdlibDownloadState.Downloading
                            val pct = (d.progress * 100).toInt()
                            "Downloading Telegram engine ($pct%)…"
                        }
                        downloadState is TdlibDownloadState.VerifyingAndExtracting ->
                            "Verifying & preparing Telegram engine…"
                        authState is TelegramAuthState.Initializing ->
                            "Starting Telegram engine…"
                        else ->
                            "Stream lossless FLAC/ALAC from Saved Messages & channels"
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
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
                Button(
                    onClick = {
                        showAuthSheet = true
                        viewModel.startConnectFlow()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Send,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Connect Telegram Account")
                }
            } else {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Use for Lossless Streaming",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Resolve tracks from Telegram when quality is set to Lossless",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = streamingEnabled,
                        onCheckedChange = { viewModel.setStreamingEnabled(it) }
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Global Search",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Also search across all joined Telegram chats & channels",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = globalSearchEnabled,
                        onCheckedChange = { viewModel.setGlobalSearchEnabled(it) }
                    )
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    FilledTonalButton(
                        onClick = {
                            viewModel.refreshChats()
                            showChatsSheet = true
                        },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        val countLabel = if (selectedChatIds.isEmpty()) "Saved Msgs" else "${selectedChatIds.size} Chats"
                        Text(countLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }

                    OutlinedButton(
                        onClick = {
                            viewModel.clearCache {
                                Toast.makeText(context, "Telegram cache cleared", Toast.LENGTH_SHORT).show()
                            }
                        },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Delete,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Cache ${Formatter.formatShortFileSize(context, cacheSizeBytes)}",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                TextButton(
                    onClick = {
                        viewModel.logout {
                            Toast.makeText(context, "Logged out from Telegram", Toast.LENGTH_SHORT).show()
                        }
                    },
                    modifier = Modifier.align(Alignment.End)
                ) {
                    Text(
                        text = "Log Out",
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
            onDismiss = { showChatsSheet = false }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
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
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var phoneInput by remember { mutableStateOf("") }
    var codeInput by remember { mutableStateOf("") }
    var passwordInput by remember { mutableStateOf("") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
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

            when (authState) {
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
                        text = "Enter your Telegram phone number with country code (e.g., +91 9876543210). Telegram will send an instant in-app code.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = phoneInput,
                        onValueChange = { phoneInput = it },
                        label = { Text("Phone number") },
                        placeholder = { Text("+91...") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = { onSubmitPhone(phoneInput) },
                        enabled = !isSubmitting && phoneInput.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        if (isSubmitting) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else {
                            Text("Send Code")
                        }
                    }
                }

                is TelegramAuthState.WaitCode -> {
                    Text(
                        text = "Enter the 5-digit verification code sent to your Telegram app or SMS.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = codeInput,
                        onValueChange = { codeInput = it.filter { ch -> ch.isDigit() } },
                        label = { Text("Verification code") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = { onSubmitCode(codeInput) },
                        enabled = !isSubmitting && codeInput.length >= 4,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        if (isSubmitting) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else {
                            Text("Verify Code")
                        }
                    }
                }

                is TelegramAuthState.WaitPassword -> {
                    val hintSuffix = authState.hint.takeIf { it.isNotBlank() }?.let { " (Hint: $it)" }.orEmpty()
                    Text(
                        text = "Your account has 2-Step Verification enabled. Enter your cloud password$hintSuffix.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = passwordInput,
                        onValueChange = { passwordInput = it },
                        label = { Text("2FA Password") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = { onSubmitPassword(passwordInput) },
                        enabled = !isSubmitting && passwordInput.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        if (isSubmitting) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else {
                            Text("Sign In")
                        }
                    }
                }

                is TelegramAuthState.Error -> {
                    Text(
                        text = authState.message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                    Button(
                        onClick = onRetryInit,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text("Retry")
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TelegramChatsPickerSheet(
    chats: List<TelegramChatItem>,
    selectedIds: Set<Long>,
    isRefreshing: Boolean,
    onToggle: (Long) -> Unit,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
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
                        text = "Pick where PixelMusic searches for lossless audio. Leave empty to use Saved Messages.",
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
                            .clip(RoundedCornerShape(14.dp))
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
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp)
            ) {
                Text("Done")
            }

            Spacer(modifier = Modifier.height(6.dp))
        }
    }
}
