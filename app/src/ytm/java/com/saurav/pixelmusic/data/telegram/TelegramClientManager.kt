package com.saurav.pixelmusic.data.telegram

import android.content.Context
import android.os.Build
import com.saurav.pixelmusic.BuildConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.drinkless.tdlib.Client
import org.drinkless.tdlib.TdApi
import timber.log.Timber
import java.io.File
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class TelegramUserInfo(
    val userId: Long,
    val displayName: String,
    val username: String?
)

data class TelegramChatItem(
    val chatId: Long,
    val title: String,
    val isSavedMessages: Boolean = false,
    val isChannel: Boolean = false
)

sealed class TelegramAuthState {
    data object Idle : TelegramAuthState()
    data object Initializing : TelegramAuthState()
    data object WaitPhoneNumber : TelegramAuthState()
    data object WaitCode : TelegramAuthState()
    data class WaitPassword(val hint: String = "") : TelegramAuthState()
    data class Ready(val user: TelegramUserInfo) : TelegramAuthState()
    data object LoggingOut : TelegramAuthState()
    data class Error(val message: String) : TelegramAuthState()
}

sealed class TelegramMessageSendEvent {
    data class Succeeded(val oldMessageId: Long, val message: TdApi.Message) : TelegramMessageSendEvent()
    data class Failed(val oldMessageId: Long, val code: Int, val message: String) : TelegramMessageSendEvent()
}

@Singleton
class TelegramClientManager @Inject constructor(
    @ApplicationContext private val context: Context,
    val nativeLoader: TelegramNativeLoader,
    val prefsStore: TelegramPreferencesStore
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val initMutex = Mutex()
    private val historyMutex = Mutex()

    /** Limits concurrent TDLib chunk downloads (matches PixelPlay's Semaphore(4) throttling). */
    val downloadSemaphore = Semaphore(4)

    private val audioFileHistory = ArrayDeque<Int>()

    @Volatile
    private var floodWaitUntilMs: Long = 0L

    @Volatile
    private var client: Client? = null

    private val _authState = MutableStateFlow<TelegramAuthState>(TelegramAuthState.Idle)
    val authState: StateFlow<TelegramAuthState> = _authState.asStateFlow()

    private val _availableChats = MutableStateFlow<List<TelegramChatItem>>(emptyList())
    val availableChats: StateFlow<List<TelegramChatItem>> = _availableChats.asStateFlow()

    private val _fileUpdates = MutableSharedFlow<TdApi.File>(
        replay = 0,
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val fileUpdates: SharedFlow<TdApi.File> = _fileUpdates.asSharedFlow()

    private val _messageSendEvents = MutableSharedFlow<TelegramMessageSendEvent>(
        replay = 0,
        extraBufferCapacity = 32,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val messageSendEvents: SharedFlow<TelegramMessageSendEvent> = _messageSendEvents.asSharedFlow()

    @Volatile
    private var currentUserId: Long = 0L

    private val dbDir: File get() = File(context.filesDir, "tdlib_db")
    private val filesDir: File get() = File(context.filesDir, "tdlib_files")

    init {
        if (hasPersistedSession() && nativeLoader.isInstalled() && hasApiCredentials()) {
            scope.launch {
                runCatching { ensureStarted() }
            }
        }
    }

    fun hasApiCredentials(): Boolean =
        BuildConfig.TELEGRAM_API_ID > 0 && BuildConfig.TELEGRAM_API_HASH.isNotBlank()

    fun hasPersistedSession(): Boolean =
        dbDir.isDirectory && (dbDir.listFiles()?.isNotEmpty() == true)

    fun isReady(): Boolean = _authState.value is TelegramAuthState.Ready && client != null

    fun currentSavedMessagesChatId(): Long = currentUserId

    /**
     * Ensures TDLib has loaded [chatId] into the current session before calling chat-scoped APIs
     * like [TdApi.GetMessage]. For supergroups/channels (`-100<id>`), falls back to
     * [TdApi.CreateSupergroupChat] when [TdApi.GetChat] reports Chat not found.
     */
    suspend fun ensureChatLoaded(chatId: Long): Boolean {
        if (!isReady() || chatId == 0L) return false
        val existing = runCatching {
            send(TdApi.GetChat(chatId), timeoutMs = 4_000L) as? TdApi.Chat
        }.getOrNull()
        if (existing != null) return true

        if (chatId < -1_000_000_000_000L) {
            val supergroupId = -chatId - 1_000_000_000_000L
            if (supergroupId > 0L) {
                val created = runCatching {
                    send(TdApi.CreateSupergroupChat(supergroupId, false), timeoutMs = 5_000L) as? TdApi.Chat
                }.getOrNull()
                if (created != null) return true
            }
        }
        return false
    }

    fun isFloodLimited(): Boolean = System.currentTimeMillis() < floodWaitUntilMs

    fun floodWaitRemainingSec(): Long =
        ((floodWaitUntilMs - System.currentTimeMillis()) / 1000L).coerceAtLeast(0L)

    /**
     * Tracks recently streamed audio files and keeps only the last [HISTORY_CACHE_LIMIT] files
     * on disk (evicting older ones after a 2-second grace delay so disk usage stays bounded).
     */
    fun recordStreamedFile(fileId: Int) {
        if (fileId <= 0) return
        scope.launch {
            val evicted = historyMutex.withLock {
                audioFileHistory.remove(fileId)
                audioFileHistory.addLast(fileId)
                buildList {
                    while (audioFileHistory.size > HISTORY_CACHE_LIMIT) {
                        add(audioFileHistory.removeFirst())
                    }
                }
            }
            if (evicted.isNotEmpty()) {
                delay(2_000L)
                for (oldId in evicted) {
                    runCatching { send(TdApi.DeleteFile(oldId), timeoutMs = 5_000L) }
                }
            }
        }
    }

    suspend fun ensureStarted(): Result<Unit> = initMutex.withLock {
        if (client != null && _authState.value !is TelegramAuthState.Idle && _authState.value !is TelegramAuthState.Error) {
            return@withLock Result.success(Unit)
        }

        if (!hasApiCredentials()) {
            val err = IllegalStateException("Telegram API credentials are not configured in this build.")
            _authState.value = TelegramAuthState.Error(err.message ?: "Missing API credentials")
            return@withLock Result.failure(err)
        }

        _authState.value = TelegramAuthState.Initializing
        val loadRes = nativeLoader.ensureLoaded()
        if (loadRes.isFailure) {
            val msg = loadRes.exceptionOrNull()?.message ?: "Failed to load Telegram engine"
            _authState.value = TelegramAuthState.Error(msg)
            return@withLock Result.failure(loadRes.exceptionOrNull() ?: IllegalStateException(msg))
        }

        return@withLock runCatching {
            withContext(Dispatchers.IO) {
                dbDir.mkdirs()
                filesDir.mkdirs()
                runCatching { Client.execute(TdApi.SetLogVerbosityLevel(1)) }
                client = Client.create(
                    { obj -> handleUpdate(obj) },
                    { e -> Timber.tag(TAG).w(e, "TDLib update exception") },
                    { e -> Timber.tag(TAG).w(e, "TDLib default exception") }
                )
            }
        }.onFailure { err ->
            Timber.tag(TAG).e(err, "Failed to create TDLib client")
            _authState.value = TelegramAuthState.Error(err.message ?: "Failed to start Telegram client")
        }
    }

    private fun handleUpdate(obj: TdApi.Object) {
        when (obj) {
            is TdApi.UpdateAuthorizationState -> handleAuthState(obj.authorizationState)
            is TdApi.UpdateFile -> {
                _fileUpdates.tryEmit(obj.file)
            }
            is TdApi.UpdateMessageSendSucceeded -> {
                _messageSendEvents.tryEmit(
                    TelegramMessageSendEvent.Succeeded(
                        oldMessageId = obj.oldMessageId,
                        message = obj.message
                    )
                )
            }
            is TdApi.UpdateMessageSendFailed -> {
                _messageSendEvents.tryEmit(
                    TelegramMessageSendEvent.Failed(
                        oldMessageId = obj.oldMessageId,
                        code = obj.error?.code ?: 0,
                        message = obj.error?.message ?: "Upload failed"
                    )
                )
            }
        }
    }

    private fun handleAuthState(state: TdApi.AuthorizationState) {
        when (state) {
            is TdApi.AuthorizationStateWaitTdlibParameters -> {
                val params = TdApi.SetTdlibParameters(
                    false,
                    dbDir.absolutePath,
                    filesDir.absolutePath,
                    ByteArray(0),
                    true,
                    true,
                    true,
                    false,
                    BuildConfig.TELEGRAM_API_ID,
                    BuildConfig.TELEGRAM_API_HASH,
                    Locale.getDefault().language.ifBlank { "en" },
                    Build.MODEL.ifBlank { "Android" },
                    "Android ${Build.VERSION.RELEASE}",
                    BuildConfig.VERSION_NAME
                )
                client?.send(params) { res ->
                    if (res is TdApi.Error) {
                        Timber.tag(TAG).e("SetTdlibParameters failed: %s %s", res.code, res.message)
                        _authState.value = TelegramAuthState.Error(res.message)
                    }
                }
            }
            is TdApi.AuthorizationStateWaitPhoneNumber -> {
                _authState.value = TelegramAuthState.WaitPhoneNumber
            }
            is TdApi.AuthorizationStateWaitCode -> {
                _authState.value = TelegramAuthState.WaitCode
            }
            is TdApi.AuthorizationStateWaitPassword -> {
                _authState.value = TelegramAuthState.WaitPassword(state.passwordHint.orEmpty())
            }
            is TdApi.AuthorizationStateReady -> {
                scope.launch {
                    val user = fetchCurrentUser()
                    _authState.value = TelegramAuthState.Ready(user)
                    refreshChats()
                }
            }
            is TdApi.AuthorizationStateLoggingOut -> {
                _authState.value = TelegramAuthState.LoggingOut
            }
            is TdApi.AuthorizationStateClosed -> {
                client = null
                currentUserId = 0L
                _availableChats.value = emptyList()
                _authState.value = TelegramAuthState.Idle
            }
        }
    }

    private suspend fun fetchCurrentUser(): TelegramUserInfo {
        val me = runCatching { send(TdApi.GetMe()) as? TdApi.User }.getOrNull()
        if (me == null) {
            return TelegramUserInfo(0L, "Telegram Account", null)
        }
        currentUserId = me.id
        val name = listOf(me.firstName, me.lastName)
            .filter { !it.isNullOrBlank() }
            .joinToString(" ")
            .ifBlank { "Telegram Account" }
        val username = me.usernames?.editableUsername?.takeIf { it.isNotBlank() }
            ?: me.usernames?.activeUsernames?.firstOrNull()?.takeIf { it.isNotBlank() }
        return TelegramUserInfo(me.id, name, username)
    }

    suspend fun submitPhoneNumber(phone: String): Result<Unit> {
        val trimmed = phone.trim()
        if (trimmed.isBlank()) return Result.failure(IllegalArgumentException("Enter a phone number with country code"))
        return runCatching {
            send(TdApi.SetAuthenticationPhoneNumber(trimmed, null))
        }.map { }
    }

    suspend fun submitAuthCode(code: String): Result<Unit> {
        val trimmed = code.trim()
        if (trimmed.isBlank()) return Result.failure(IllegalArgumentException("Enter the verification code"))
        return runCatching {
            send(TdApi.CheckAuthenticationCode(trimmed))
        }.map { }
    }

    suspend fun submitPassword(password: String): Result<Unit> {
        if (password.isEmpty()) return Result.failure(IllegalArgumentException("Enter your 2FA password"))
        return runCatching {
            send(TdApi.CheckAuthenticationPassword(password))
        }.map { }
    }

    suspend fun refreshChats(limit: Int = 80): List<TelegramChatItem> = withContext(Dispatchers.IO) {
        if (!isReady()) return@withContext emptyList()
        val result = mutableListOf<TelegramChatItem>()
        if (currentUserId != 0L) {
            result += TelegramChatItem(
                chatId = currentUserId,
                title = "Saved Messages",
                isSavedMessages = true,
                isChannel = false
            )
        }
        val chats = runCatching {
            send(TdApi.GetChats(TdApi.ChatListMain(), limit)) as? TdApi.Chats
        }.getOrNull()

        chats?.chatIds?.forEach { chatId ->
            if (chatId == currentUserId) return@forEach
            val chat = runCatching { send(TdApi.GetChat(chatId)) as? TdApi.Chat }.getOrNull() ?: return@forEach
            val isChannelOrGroup = chat.type is TdApi.ChatTypeSupergroup || chat.type is TdApi.ChatTypeBasicGroup
            if (isChannelOrGroup) {
                val isChannel = (chat.type as? TdApi.ChatTypeSupergroup)?.isChannel == true
                result += TelegramChatItem(
                    chatId = chat.id,
                    title = chat.title.ifBlank { "Chat ${chat.id}" },
                    isSavedMessages = false,
                    isChannel = isChannel
                )
            }
        }
        _availableChats.value = result
        result
    }

    suspend fun logout(): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            if (client != null) {
                runCatching { send(TdApi.LogOut(), timeoutMs = 10_000L) }
            }
            prefsStore.clearMatchCache()
            prefsStore.clearIndexedTracks()
            prefsStore.setSelectedChatIds(emptySet())
            prefsStore.setUploadTargetChatId(0L)
            dbDir.deleteRecursively()
            filesDir.deleteRecursively()
            client = null
            currentUserId = 0L
            floodWaitUntilMs = 0L
            _availableChats.value = emptyList()
            _authState.value = TelegramAuthState.Idle
        }
    }

    suspend fun getCacheSizeBytes(): Long = withContext(Dispatchers.IO) {
        calculateDirSize(filesDir)
    }

    suspend fun clearFileCache(): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            if (isReady()) {
                runCatching {
                    send(TdApi.OptimizeStorage(0L, 0, 0, 0, null, null, null, false, 100), timeoutMs = 10_000L)
                }
            }
            filesDir.listFiles()?.forEach { child ->
                runCatching { child.deleteRecursively() }
            }
            historyMutex.withLock { audioFileHistory.clear() }
            prefsStore.clearMatchCache()
        }
    }

    suspend fun <T : TdApi.Object> send(
        query: TdApi.Function<T>,
        timeoutMs: Long = 15_000L
    ): TdApi.Object {
        val activeClient = client ?: throw IllegalStateException("TDLib client not started")
        return withTimeout(timeoutMs) {
            suspendCancellableCoroutine { cont ->
                activeClient.send(query) { result ->
                    if (!cont.isActive) return@send
                    if (result is TdApi.Error) {
                        recordFloodWaitIfNeeded(result.code, result.message)
                        cont.resumeWithException(TdlibException(result.code, result.message))
                    } else {
                        cont.resume(result)
                    }
                }
            }
        }
    }

    private fun recordFloodWaitIfNeeded(code: Int, message: String) {
        if (code != 420 && code != 429 && !message.contains("FLOOD_WAIT", ignoreCase = true)) return
        val match = FLOOD_SECONDS_RE.find(message)
        val waitSec = match?.groupValues?.getOrNull(1)?.toLongOrNull()?.coerceIn(5L, 600L) ?: 30L
        val until = System.currentTimeMillis() + (waitSec * 1000L)
        if (until > floodWaitUntilMs) {
            floodWaitUntilMs = until
            Timber.tag(TAG).w("Telegram FLOOD_WAIT triggered: pausing API searches for %ds", waitSec)
        }
    }

    private fun calculateDirSize(dir: File): Long {
        if (!dir.exists()) return 0L
        var total = 0L
        dir.walkTopDown().forEach { f ->
            if (f.isFile) total += f.length()
        }
        return total
    }

    companion object {
        private const val TAG = "TelegramClientManager"
        private const val HISTORY_CACHE_LIMIT = 5
        private val FLOOD_SECONDS_RE = Regex("(?:FLOOD_WAIT_|retry after\\s+)(\\d+)", RegexOption.IGNORE_CASE)
    }
}

class TdlibException(val code: Int, override val message: String) : Exception("TDLib($code): $message")
