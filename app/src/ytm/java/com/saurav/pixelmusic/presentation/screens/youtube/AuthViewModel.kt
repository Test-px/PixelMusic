package com.saurav.pixelmusic.presentation.screens.youtube

import android.webkit.CookieManager
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.saurav.pixelmusic.data.remote.youtube.Constants
import com.saurav.pixelmusic.data.remote.youtube.DatastoreRepository
import com.saurav.pixelmusic.data.remote.youtube.MAX_YT_ACCOUNTS
import com.saurav.pixelmusic.data.model.youtube.Cookies
import com.saurav.pixelmusic.data.worker.SyncManager
import com.saurav.pixelmusic.data.worker.YouTubeLibrarySyncManager
import saurav.shru.pixelmusic.innertube.YouTube
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.first


@HiltViewModel
class AuthViewModel @Inject constructor(
    private val datastoreRepository: DatastoreRepository,
    private val syncManager: SyncManager,
    private val youtubeLibrarySyncManager: YouTubeLibrarySyncManager
) : ViewModel() {
    private val _uiState = MutableStateFlow(SettingsState())
    //  val uiState = _uiState.asStateFlow()

    private val _eventsChannel = MutableSharedFlow<ScreenEvent.Out>(extraBufferCapacity = 4)
    val eventFlow = _eventsChannel.asSharedFlow()

    @Volatile
    private var pendingWebViewDataSyncId: String? = null

    @Volatile
    private var pendingWebViewVisitorData: String? = null

    fun onPageFinished(
        url: String?,
        extractedDataSyncId: String? = null,
        extractedVisitorData: String? = null,
    ) {
        extractedDataSyncId?.takeIf { it.isNotBlank() }?.let { pendingWebViewDataSyncId = it }
        extractedVisitorData?.takeIf { it.isNotBlank() }?.let { pendingWebViewVisitorData = it }

        viewModelScope.launch {
            if (url?.contains(Constants.Auth.END_URL) == true && !_uiState.value.isLoggedIn) {
                val cookies = CookieManager.getInstance().getCookie(url).orEmpty()
                // First login goes to slot 1; "Add another account" goes to slot 2
                // and becomes active atomically (no guest-state flicker).
                val slot = if (datastoreRepository.ytAccountCount() >= 1) 2 else 1
                _uiState.update { it.copy(isLoggedIn = true) }
                // Guard: the WebView may still carry an already-added account's
                // session — never store the same session twice.
                if (slot == 2 && isDuplicateSession(cookies, excludeSlot = 2)) {
                    _eventsChannel.emit(ScreenEvent.Out.LoginDuplicate)
                    return@launch
                }
                val capturedDataSyncId = (extractedDataSyncId ?: pendingWebViewDataSyncId)?.takeIf { it.isNotBlank() }
                val capturedVisitorData = (extractedVisitorData ?: pendingWebViewVisitorData)?.takeIf { it.isNotBlank() }
                pendingWebViewDataSyncId = null
                pendingWebViewVisitorData = null

                datastoreRepository.saveYtAccountSession(slot, Cookies(cookies), capturedDataSyncId, "", "", "")
                if (capturedVisitorData != null) {
                    datastoreRepository.saveVisitorData(capturedVisitorData, slot = slot)
                }
                YouTube.cookie = cookies
                YouTube.dataSyncId = capturedDataSyncId
                YouTube.visitorData = capturedVisitorData
                YouTube.snapshotAccountAuth(
                    cookie = cookies,
                    visitorData = capturedVisitorData,
                    dataSyncId = capturedDataSyncId,
                )
                com.saurav.pixelmusic.utils.InnerTubeXPlayer.onAccountSessionChanged()
                fetchAndStoreProfile(slot, capturedDataSyncId == null || capturedVisitorData == null)
                _eventsChannel.emit(ScreenEvent.Out.LoginCompleted)
                // Immediately sync YouTube library (songs, likes, albums, artists, playlists)
                kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO).launch {
                    runCatching { youtubeLibrarySyncManager.syncNow() }
                }
                syncManager.fullSync()
            }
        }
    }

    fun onDataSyncIdFound(dataSyncId: String) {
        val clean = dataSyncId.trim().takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) } ?: return
        pendingWebViewDataSyncId = clean
        viewModelScope.launch {
            datastoreRepository.saveDataSyncId(clean)
            YouTube.dataSyncId = clean
            if (!YouTube.cookie.isNullOrBlank()) {
                YouTube.snapshotAccountAuth()
            }
        }
    }

    fun saveManualCookie(tokenString: String) {
        viewModelScope.launch {
            var cookieStr = ""
            var dataSyncId = ""
            var visitorData = ""
            var accountName = ""
            var accountHandle = ""

            // 1. Check if it's the formatted token string
            if (tokenString.contains("***INNERTUBE COOKIE***")) {
                fun extractBlock(key: String): String {
                    val header = "***$key***"
                    val startIdx = tokenString.indexOf(header)
                    if (startIdx == -1) return ""
                    val equalsIdx = tokenString.indexOf("=", startIdx + header.length)
                    if (equalsIdx == -1) return ""
                    val nextHeaderIdx = tokenString.indexOf("***", equalsIdx)
                    return if (nextHeaderIdx != -1) {
                        tokenString.substring(equalsIdx + 1, nextHeaderIdx)
                    } else {
                        tokenString.substring(equalsIdx + 1)
                    }.trim()
                }

                cookieStr = extractBlock("INNERTUBE COOKIE")
                dataSyncId = extractBlock("DATASYNC ID")
                visitorData = extractBlock("VISITOR DATA")
                accountName = extractBlock("ACCOUNT NAME")
                accountHandle = extractBlock("ACCOUNT CHANNEL HANDLE")
            } else {
                cookieStr = tokenString.trim()
            }

            if (cookieStr.isBlank()) {
                _eventsChannel.emit(ScreenEvent.Out.LoginFailed("Invalid or empty cookie token"))
                return@launch
            }

            val activeSlot = datastoreRepository.activeYtAccount.first()
            val normalizedNew = normalizeCookies(cookieStr)
            val normalizedActive = normalizeCookies(datastoreRepository.ytRawCookies(activeSlot))
            val targetSlot = when {
                normalizedActive.isEmpty() -> activeSlot
                normalizedActive == normalizedNew -> activeSlot // Updating/refreshing active account token
                datastoreRepository.ytAccountCount() >= 1 -> {
                    val otherSlot = if (activeSlot == 1) 2 else 1
                    if (isDuplicateSession(cookieStr, excludeSlot = otherSlot)) {
                        _eventsChannel.emit(ScreenEvent.Out.LoginDuplicate)
                        return@launch
                    }
                    otherSlot
                }
                else -> 1
            }

            val cleanDataSyncId = dataSyncId.ifEmpty { null }
            val cleanVisitorData = visitorData.ifEmpty { null }
            datastoreRepository.saveYtAccountSession(
                slot = targetSlot,
                cookies = Cookies(cookieStr),
                dataSyncId = cleanDataSyncId,
                name = accountName,
                handle = accountHandle,
                avatarUrl = "",
            )
            if (cleanVisitorData != null) {
                datastoreRepository.saveVisitorData(cleanVisitorData, slot = targetSlot)
            }
            YouTube.cookie = cookieStr
            YouTube.dataSyncId = cleanDataSyncId
            YouTube.visitorData = cleanVisitorData
            YouTube.snapshotAccountAuth(
                cookie = cookieStr,
                visitorData = cleanVisitorData,
                dataSyncId = cleanDataSyncId,
            )
            com.saurav.pixelmusic.utils.InnerTubeXPlayer.onAccountSessionChanged()
            if (accountName.isBlank() || cleanDataSyncId == null || cleanVisitorData == null) {
                fetchAndStoreProfile(targetSlot, cleanDataSyncId == null || cleanVisitorData == null)
            }

            // Complete login and immediately sync YouTube library
            _uiState.update { it.copy(isLoggedIn = true) }
            _eventsChannel.emit(ScreenEvent.Out.LoginCompleted)
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO).launch {
                runCatching { youtubeLibrarySyncManager.syncNow() }
            }
            syncManager.fullSync()
        }
    }

    /**
     * Best-effort fetch of YouTube account profile (name, handle, avatar) via InnerTube.
     * Never fails login if the network call errors — startup backfill will retry on next launch.
     */
    private suspend fun fetchAndStoreProfile(slot: Int, backfillSessionMeta: Boolean = true) {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                if (backfillSessionMeta) {
                    val (visitor, datasync) = YouTube.fetchAuthenticatedSessionMetadata()
                    if (!datasync.isNullOrBlank() && YouTube.dataSyncId.isNullOrBlank()) {
                        datastoreRepository.saveDataSyncId(datasync, slot = slot)
                        YouTube.dataSyncId = datasync
                    }
                    if (!visitor.isNullOrBlank() && YouTube.visitorData.isNullOrBlank()) {
                        datastoreRepository.saveVisitorData(visitor, slot = slot)
                        YouTube.visitorData = visitor
                    }
                    if (!YouTube.cookie.isNullOrBlank()) {
                        YouTube.snapshotAccountAuth()
                    }
                }
                val info = YouTube.accountInfo().getOrNull() ?: return@runCatching
                if (info.name.isNotBlank()) {
                    datastoreRepository.updateYtAccountProfile(
                        slot = slot,
                        name = info.name,
                        handle = info.channelHandle.orEmpty(),
                        avatarUrl = info.thumbnailUrl.orEmpty()
                    )
                }
            }
        }
    }

    fun getFullTokenString(): Flow<String> = kotlinx.coroutines.flow.flow {
        val cookies = datastoreRepository.cookies.first().toRawCookie()
        val settings = datastoreRepository.settings.first()
        val name = datastoreRepository.ytUsername.first()
        val handle = datastoreRepository.ytHandle.first()

        val token = buildString {
            if (cookies.isNotEmpty()) {
                append("***INNERTUBE COOKIE*** =\n")
                append(cookies)
                append("\n")
            }
            if (settings.dataSyncId.isNotEmpty()) {
                append("***DATASYNC ID*** =\n")
                append(settings.dataSyncId)
                append("\n")
            }
            if (name.isNotEmpty()) {
                append("***ACCOUNT NAME*** =\n")
                append(name)
                append("\n")
            }
            if (handle.isNotEmpty()) {
                append("***ACCOUNT CHANNEL HANDLE*** =\n")
                append(handle)
                append("\n")
            }
        }.trim()
        
        emit(token)
    }

    /**
     * True when [cookies] matches an already-stored account's session
     * (cookie order-insensitive), so the same account is never added twice.
     */
    private suspend fun isDuplicateSession(cookies: String, excludeSlot: Int): Boolean {
        val normalized = normalizeCookies(cookies)
        if (normalized.isEmpty()) return false
        for (slot in 1..MAX_YT_ACCOUNTS) {
            if (slot == excludeSlot) continue
            val existing = normalizeCookies(datastoreRepository.ytRawCookies(slot))
            if (existing.isNotEmpty() && existing == normalized) return true
        }
        return false
    }

    private fun normalizeCookies(raw: String): String =
        raw.split(";").map { it.trim() }.filter { it.isNotEmpty() }.sorted().joinToString(";")

    sealed interface ScreenEvent {
        sealed class Out {
            object LoginCompleted : Out()
            /** Tried to add an account whose session is already stored. */
            object LoginDuplicate : Out()
            data class LoginFailed(val message: String) : Out()
        }
    }
}
