package com.saurav.pixelmusic.data.telegram

import android.content.Context
import android.os.Build
import com.saurav.pixelmusic.BuildConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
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

@Singleton
class TelegramClientManager @Inject constructor(
    @ApplicationContext private val context: Context,
    val nativeLoader: TelegramNativeLoader,
    val prefsStore: TelegramPreferencesStore
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val initMutex = Mutex()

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

    @Volatile
    private var currentUserId: Long = 0L

    private val dbDir: File get() = File(context.filesDir, "tdlib_db")
    private val filesDir: File get() = File(context.filesDir, "tdlib_files")

    init {
        // Auto-resume an existing Telegram session silently if the native engine is already installed.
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
            Unit
        }
    }

    suspend fun submitAuthCode(code: String): Result<Unit> {
        val trimmed = code.trim()
        if (trimmed.isBlank()) return Result.failure(IllegalArgumentException("Enter the verification code"))
        return runCatching {
            send(TdApi.CheckAuthenticationCode(trimmed))
            Unit
        }
    }

    suspend fun submitPassword(password: String): Result<Unit> {
        if (password.isEmpty()) return Result.failure(IllegalArgumentException("Enter your 2FA password"))
        return runCatching {
            send(TdApi.CheckAuthenticationPassword(password))
            Unit
        }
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
            prefsStore.setSelectedChatIds(emptySet())
            dbDir.deleteRecursively()
            filesDir.deleteRecursively()
            client = null
            currentUserId = 0L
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
                        cont.resumeWithException(TdlibException(result.code, result.message))
                    } else {
                        cont.resume(result)
                    }
                }
            }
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
    }
}

class TdlibException(val code: Int, override val message: String) : Exception("TDLib($code): $message")
