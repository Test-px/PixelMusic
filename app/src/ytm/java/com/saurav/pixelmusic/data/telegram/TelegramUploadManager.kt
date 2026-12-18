package com.saurav.pixelmusic.data.telegram

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import com.saurav.pixelmusic.data.addon.AddonStreamResult
import com.saurav.pixelmusic.data.model.Lyrics
import com.saurav.pixelmusic.data.model.LyricsSourcePreference
import com.saurav.pixelmusic.data.model.Song
import com.saurav.pixelmusic.data.notifications.FlacTransferNotificationManager
import com.saurav.pixelmusic.data.notifications.NotificationTransferHub
import com.saurav.pixelmusic.data.notifications.NotificationTransferItem
import com.saurav.pixelmusic.data.notifications.TransferStage
import com.saurav.pixelmusic.data.repository.LyricsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Request
import org.drinkless.tdlib.TdApi
import timber.log.Timber
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

data class TelegramBackupCandidate(
    val youtubeId: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationSec: Int,
    val downloadUrl: String,
    val headers: Map<String, String>,
    val formatLabel: String,
    val mimeType: String,
    val sourceName: String,
    val fileSizeBytes: Long? = null,
    val telegramSourceChatId: Long = 0L,
    val telegramSourceMessageId: Long = 0L
) {
    val isTelegramRemoteContribute: Boolean
        get() = telegramSourceChatId != 0L && telegramSourceMessageId != 0L
}

data class TelegramSuggestedBackup(
    val candidate: TelegramBackupCandidate,
    val targetChatTitle: String
)

sealed class TelegramUploadUiState {
    data object Idle : TelegramUploadUiState()
    data class Suggested(
        val candidate: TelegramBackupCandidate,
        val targetChatTitle: String
    ) : TelegramUploadUiState()
    data class Downloading(
        val candidate: TelegramBackupCandidate,
        val progress: Float
    ) : TelegramUploadUiState()
    data class Uploading(
        val candidate: TelegramBackupCandidate,
        val progress: Float,
        val targetChatTitle: String
    ) : TelegramUploadUiState()
    data class Completed(
        val candidate: TelegramBackupCandidate,
        val targetChatTitle: String
    ) : TelegramUploadUiState()
    data class Error(
        val candidate: TelegramBackupCandidate,
        val message: String
    ) : TelegramUploadUiState()
}

private class TransferControl(
    val transferId: String
) {
    val isManuallyPaused = MutableStateFlow(false)
    val isCancelled = AtomicBoolean(false)
    @Volatile
    var job: Job? = null
    @Volatile
    var pendingChatId: Long = 0L
    @Volatile
    var pendingTempMsgId: Long = 0L
}

@Singleton
class TelegramUploadManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val clientManager: TelegramClientManager,
    private val musicResolver: TelegramMusicResolver,
    private val prefsStore: TelegramPreferencesStore,
    private val lyricsRepository: LyricsRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // Allow up to 2 simultaneous FLAC download/upload pipelines; additional songs visibly queue.
    private val transferSemaphore = Semaphore(MAX_CONCURRENT_TRANSFERS)
    private val dismissedIds = ConcurrentHashMap.newKeySet<String>()
    private val uploadedIds = ConcurrentHashMap.newKeySet<String>()
    private val activeControls = ConcurrentHashMap<String, TransferControl>()

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .dispatcher(Dispatcher().apply {
                maxRequests = 48
                maxRequestsPerHost = 16
            })
            .connectionPool(ConnectionPool(16, 2, TimeUnit.MINUTES))
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .retryOnConnectionFailure(true)
            .build()
    }

    private val _uiState = MutableStateFlow<TelegramUploadUiState>(TelegramUploadUiState.Idle)
    val uiState: StateFlow<TelegramUploadUiState> = _uiState.asStateFlow()

    /**
     * Per-song suggestion map keyed by clean youtubeId so pre-fetching Song B never
     * overwrites or dismisses Song A's active Now Playing upload pill, and Song B's pill
     * only appears once Song B is actually loaded in Now Playing.
     */
    private val _suggestedBySongId = MutableStateFlow<Map<String, TelegramSuggestedBackup>>(emptyMap())
    val suggestedBySongId: StateFlow<Map<String, TelegramSuggestedBackup>> = _suggestedBySongId.asStateFlow()

    private val inFlightUploadIds = ConcurrentHashMap.newKeySet<String>()

    @Volatile
    private var cachedCommunityBotChatId: Long = 0L

    init {
        FlacTransferNotificationManager.ensureInitialized(context)
    }

    /**
     * Called right after a lossless add-on (e.g. Monochrome) resolves a stream that was NOT
     * found in Telegram. Dynamically suggests or auto-uploads the FLAC to the user's chosen
     * Telegram backup chat/channel.
     */
    fun onAddonLosslessResolved(
        youtubeId: String,
        title: String,
        artist: String,
        album: String,
        durationMs: Long,
        addonStream: AddonStreamResult,
        isPrefetch: Boolean = false
    ) {
        val cleanId = youtubeId.removePrefix("youtube://").removePrefix("youtube_")
        if (cleanId.isBlank() || title.isBlank()) return
        if (!clientManager.isReady()) return
        if (!prefsStore.suggestUploadEnabled.value && !prefsStore.autoUploadEnabled.value) return
        if (cleanId in uploadedIds || cleanId in inFlightUploadIds) return

        val formatLabel = detectLosslessFormat(addonStream.format, addonStream.mimeType) ?: return
        val downloadUrl = resolveDirectDownloadUrl(addonStream) ?: return

        if (musicResolver.isTrackInLocalIndex(cleanId, title, artist, (durationMs / 1000L).toInt().takeIf { it > 0 })) {
            return
        }

        val existingSize = _suggestedBySongId.value[cleanId]?.candidate?.fileSizeBytes
        val candidate = TelegramBackupCandidate(
            youtubeId = cleanId,
            title = title.trim(),
            artist = artist.trim().ifBlank { "Unknown Artist" },
            album = album.trim(),
            durationSec = (durationMs / 1000L).toInt().coerceAtLeast(0),
            downloadUrl = downloadUrl,
            headers = addonStream.headers,
            formatLabel = formatLabel,
            mimeType = addonStream.mimeType?.takeIf { it.isNotBlank() } ?: mimeForFormat(formatLabel),
            sourceName = addonStream.sourceName,
            fileSizeBytes = existingSize
        )

        if (prefsStore.autoUploadEnabled.value && !isPrefetch) {
            startUpload(candidate)
            return
        }

        if (cleanId in dismissedIds) return

        val targetChatTitle = resolveTargetChatTitle()
        val entry = TelegramSuggestedBackup(candidate = candidate, targetChatTitle = targetChatTitle)
        _suggestedBySongId.value = _suggestedBySongId.value + (cleanId to entry)

        if (!isPrefetch) {
            val current = _uiState.value
            if (current !is TelegramUploadUiState.Downloading && current !is TelegramUploadUiState.Uploading) {
                _uiState.value = TelegramUploadUiState.Suggested(
                    candidate = candidate,
                    targetChatTitle = targetChatTitle
                )
            }
        }

        // Probe exact file size in background into this song's own entry
        if (existingSize == null) {
            scope.launch {
                val probedSize = probeContentLength(candidate)
                if (probedSize != null && probedSize > 0L) {
                    val map = _suggestedBySongId.value
                    val existing = map[cleanId]
                    if (existing != null) {
                        _suggestedBySongId.value = map + (
                            cleanId to existing.copy(
                                candidate = existing.candidate.copy(fileSizeBytes = probedSize)
                            )
                            )
                    }
                    val cur = _uiState.value
                    if (cur is TelegramUploadUiState.Suggested && cur.candidate.youtubeId == cleanId) {
                        _uiState.value = cur.copy(candidate = cur.candidate.copy(fileSizeBytes = probedSize))
                    }
                }
            }
        }
    }

    /**
     * Called when a lossless track streams from the user's own private Telegram chat/group/channel.
     * When Community Contribution is enabled, offers a 0-MB server-side contribution directly to
     * PixelMusic Lossless via @PixelMusicAppBot (skipping protected chats and tracks already in
     * PixelMusic Lossless).
     */
    fun onTelegramLosslessResolved(
        youtubeId: String,
        title: String,
        artist: String,
        album: String,
        durationMs: Long,
        tgStream: TelegramResolvedStream,
        isPrefetch: Boolean = false
    ) {
        val cleanId = youtubeId.removePrefix("youtube://").removePrefix("youtube_")
        if (cleanId.isBlank() || title.isBlank()) return
        if (!clientManager.isReady()) return
        if (!prefsStore.contributeToCommunityChannel.value || !prefsStore.suggestUploadEnabled.value) return
        if (cleanId in uploadedIds || cleanId in inFlightUploadIds || cleanId in dismissedIds) return
        if (tgStream.sourceChatId == 0L || tgStream.sourceMessageId == 0L) return
        if (tgStream.sourceChatId == TelegramPreferencesStore.COMMUNITY_LOSSLESS_CHANNEL_ID) return
        if (cachedCommunityBotChatId != 0L && tgStream.sourceChatId == cachedCommunityBotChatId) return

        val formatLabel = detectLosslessFormat(tgStream.formatLabel, tgStream.mimeType) ?: return

        scope.launch {
            val botId = resolveCommunityBotChatId()
            if (botId == 0L || tgStream.sourceChatId == botId) return@launch

            val msg = runCatching {
                clientManager.send(
                    TdApi.GetMessage(tgStream.sourceChatId, tgStream.sourceMessageId),
                    timeoutMs = 8_000L
                ) as? TdApi.Message
            }.getOrNull() ?: return@launch

            // Respect Telegram's "Restrict Saving Content" flag
            if (!msg.canBeSaved) return@launch

            val remoteId = when (val content = msg.content) {
                is TdApi.MessageAudio -> content.audio.audio?.remote?.id
                is TdApi.MessageDocument -> content.document.document?.remote?.id
                else -> null
            }
            if (remoteId.isNullOrBlank()) return@launch

            if (cleanId in uploadedIds || cleanId in inFlightUploadIds || cleanId in dismissedIds) return@launch

            val candidate = TelegramBackupCandidate(
                youtubeId = cleanId,
                title = title.trim(),
                artist = artist.trim().ifBlank { "Unknown Artist" },
                album = album.trim(),
                durationSec = (durationMs / 1000L).toInt().coerceAtLeast(0),
                downloadUrl = "",
                headers = emptyMap(),
                formatLabel = formatLabel,
                mimeType = tgStream.mimeType.takeIf { it.isNotBlank() } ?: mimeForFormat(formatLabel),
                sourceName = "Telegram",
                fileSizeBytes = tgStream.fileSize.takeIf { it > 0L },
                telegramSourceChatId = tgStream.sourceChatId,
                telegramSourceMessageId = tgStream.sourceMessageId
            )

            val entry = TelegramSuggestedBackup(
                candidate = candidate,
                targetChatTitle = "PixelMusic Lossless"
            )
            _suggestedBySongId.value = _suggestedBySongId.value + (cleanId to entry)

            if (!isPrefetch) {
                val current = _uiState.value
                if (current !is TelegramUploadUiState.Downloading && current !is TelegramUploadUiState.Uploading) {
                    _uiState.value = TelegramUploadUiState.Suggested(
                        candidate = candidate,
                        targetChatTitle = "PixelMusic Lossless"
                    )
                }
            }
        }
    }

    fun dismissSuggestion(youtubeId: String? = null) {
        val targetId = youtubeId?.removePrefix("youtube://")?.removePrefix("youtube_")
            ?: (_uiState.value as? TelegramUploadUiState.Suggested)?.candidate?.youtubeId
        if (!targetId.isNullOrBlank()) {
            dismissedIds.add(targetId)
            _suggestedBySongId.value = _suggestedBySongId.value - targetId
        }
        val current = _uiState.value
        if (current is TelegramUploadUiState.Suggested &&
            (targetId == null || current.candidate.youtubeId == targetId)
        ) {
            _uiState.value = TelegramUploadUiState.Idle
        }
    }

    fun pauseTransfer(transferId: String) {
        activeControls[transferId]?.isManuallyPaused?.value = true
    }

    fun resumeTransfer(transferId: String) {
        activeControls[transferId]?.isManuallyPaused?.value = false
    }

    fun cancelTransfer(transferId: String) {
        val control = activeControls.remove(transferId)
        if (control != null) {
            control.isCancelled.set(true)
            control.isManuallyPaused.value = false
            control.job?.cancel()
            val chatId = control.pendingChatId
            val tempMsgId = control.pendingTempMsgId
            if (chatId != 0L && tempMsgId != 0L) {
                scope.launch {
                    runCatching {
                        clientManager.send(
                            TdApi.DeleteMessages(chatId, longArrayOf(tempMsgId), true),
                            timeoutMs = 5_000L
                        )
                    }
                }
            }
        }
        val cleanId = transferId.removePrefix("tg_")
        inFlightUploadIds.remove(cleanId)
        NotificationTransferHub.remove(transferId)
    }

    fun startUpload(
        candidate: TelegramBackupCandidate,
        preloadedLyrics: Lyrics? = null
    ) {
        FlacTransferNotificationManager.ensureInitialized(context)
        val cleanId = candidate.youtubeId.removePrefix("youtube://").removePrefix("youtube_")
        if (!inFlightUploadIds.add(cleanId)) return

        _suggestedBySongId.value = _suggestedBySongId.value - cleanId
        if ((_uiState.value as? TelegramUploadUiState.Suggested)?.candidate?.youtubeId == cleanId) {
            _uiState.value = TelegramUploadUiState.Idle
        }

        val transferId = "tg_$cleanId"
        val targetTitle = if (candidate.isTelegramRemoteContribute) {
            "PixelMusic Lossless"
        } else {
            resolveTargetChatTitle()
        }
        val control = TransferControl(transferId)
        activeControls[transferId] = control

        // Immediately publish QUEUED state so queued tracks appear right away in both
        // the in-app NotificationTopSheet and Android notification panel.
        NotificationTransferHub.upsert(
            NotificationTransferItem(
                id = transferId,
                title = candidate.title,
                artist = candidate.artist,
                targetLabel = targetTitle,
                formatBadge = candidate.formatLabel,
                stage = TransferStage.QUEUED,
                progress = 0f,
                transferredBytes = 0L,
                totalBytes = candidate.fileSizeBytes ?: 0L,
                statusMessage = "Queued • Waiting for slot",
                onCancel = { cancelTransfer(transferId) },
                onDismiss = { cancelTransfer(transferId) }
            )
        )

        val job = scope.launch {
            try {
                transferSemaphore.withPermit {
                    if (control.isCancelled.get()) return@withPermit
                    performUpload(candidate, preloadedLyrics, control)
                }
            } catch (_: CancellationException) {
                NotificationTransferHub.remove(transferId)
            } finally {
                activeControls.remove(transferId)
                inFlightUploadIds.remove(cleanId)
            }
        }
        control.job = job
    }

    private suspend fun performUpload(
        candidate: TelegramBackupCandidate,
        preloadedLyrics: Lyrics?,
        control: TransferControl
    ) = withContext(Dispatchers.IO) {
        val transferId = control.transferId
        val targetTitle = if (candidate.isTelegramRemoteContribute) {
            "PixelMusic Lossless"
        } else {
            resolveTargetChatTitle()
        }

        fun publishTransfer(
            stage: TransferStage,
            progress: Float,
            transferredBytes: Long = 0L,
            totalBytes: Long = candidate.fileSizeBytes ?: 0L,
            speedBytesPerSec: Long = 0L,
            hasLyricsEmbedded: Boolean = false,
            statusMessage: String? = null,
            isAutoPaused: Boolean = false,
            errorMessage: String? = null
        ) {
            if (control.isCancelled.get()) return
            val canPause = stage == TransferStage.DOWNLOADING
            val canResume = stage == TransferStage.PAUSED
            NotificationTransferHub.upsert(
                NotificationTransferItem(
                    id = transferId,
                    title = candidate.title,
                    artist = candidate.artist,
                    targetLabel = targetTitle,
                    formatBadge = candidate.formatLabel,
                    stage = stage,
                    progress = progress.coerceIn(0f, 1f),
                    transferredBytes = transferredBytes,
                    totalBytes = totalBytes,
                    speedBytesPerSec = speedBytesPerSec,
                    hasLyricsEmbedded = hasLyricsEmbedded,
                    statusMessage = statusMessage,
                    isAutoPaused = isAutoPaused,
                    errorMessage = errorMessage,
                    onPause = if (canPause) {
                        { pauseTransfer(transferId) }
                    } else null,
                    onResume = if (canResume) {
                        { resumeTransfer(transferId) }
                    } else null,
                    onCancel = if (stage != TransferStage.COMPLETED && stage != TransferStage.FAILED) {
                        { cancelTransfer(transferId) }
                    } else null,
                    onRetry = if (stage == TransferStage.FAILED) {
                        { startUpload(candidate, preloadedLyrics) }
                    } else null,
                    onDismiss = { NotificationTransferHub.remove(transferId) }
                )
            )
        }

        if (!clientManager.isReady()) {
            val msg = "Telegram is not connected"
            _uiState.value = TelegramUploadUiState.Error(candidate, msg)
            publishTransfer(TransferStage.FAILED, 0f, errorMessage = msg)
            return@withContext
        }
        if (clientManager.isFloodLimited()) {
            val msg = "Rate limited by Telegram (${clientManager.floodWaitRemainingSec()}s)"
            _uiState.value = TelegramUploadUiState.Error(candidate, msg)
            publishTransfer(TransferStage.FAILED, 0f, errorMessage = msg)
            return@withContext
        }

        if (candidate.isTelegramRemoteContribute) {
            performRemoteCommunityContribute(
                candidate = candidate,
                control = control,
                publishTransfer = ::publishTransfer
            )
            return@withContext
        }

        val personalChatId = resolveTargetChatId()
        val useCommunityBot = shouldUseCommunityBot(personalChatId)
        val botChatId = if (useCommunityBot) resolveCommunityBotChatId() else 0L
        val targetChatId = if (useCommunityBot && botChatId != 0L) botChatId else personalChatId
        val shouldMirrorToPersonal = useCommunityBot &&
            botChatId != 0L &&
            personalChatId != 0L &&
            personalChatId != botChatId &&
            personalChatId != TelegramPreferencesStore.COMMUNITY_LOSSLESS_CHANNEL_ID

        if (targetChatId == 0L) {
            val msg = "No Telegram upload chat selected"
            _uiState.value = TelegramUploadUiState.Error(candidate, msg)
            publishTransfer(TransferStage.FAILED, 0f, errorMessage = msg)
            return@withContext
        }

        // Dedicated per-song folder so concurrent transfers never collide while Telegram still receives "Artist - Title.flac"
        val songTempDir = File(File(context.cacheDir, "tg_uploads"), candidate.youtubeId).apply { mkdirs() }
        val safeBase = "${candidate.artist} - ${candidate.title}"
            .replace(Regex("[^\\p{L}\\p{N}\\s._-]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(80)
            .ifBlank { candidate.youtubeId }
        val ext = extForFormat(candidate.formatLabel)
        val tempFile = File(songTempDir, "$safeBase.$ext")

        var shouldDeleteTempFile = false

        try {
            // Step 1: Resumable download with manual pause/resume and auto-pause on network hiccups
            _uiState.value = TelegramUploadUiState.Downloading(candidate, 0f)
            publishTransfer(
                stage = TransferStage.DOWNLOADING,
                progress = 0f,
                transferredBytes = if (tempFile.exists()) tempFile.length() else 0L,
                totalBytes = candidate.fileSizeBytes ?: 0L
            )

            downloadStreamResumable(
                candidate = candidate,
                dest = tempFile,
                control = control,
                onProgress = { copied, total, speed ->
                    val frac = if (total > 0L) (copied.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
                    _uiState.value = TelegramUploadUiState.Downloading(candidate, frac)
                    publishTransfer(
                        stage = TransferStage.DOWNLOADING,
                        progress = frac,
                        transferredBytes = copied,
                        totalBytes = total.takeIf { it > 0L } ?: (candidate.fileSizeBytes ?: 0L),
                        speedBytesPerSec = speed
                    )
                },
                onPaused = { copied, total, autoPaused, message ->
                    val frac = if (total > 0L) (copied.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
                    publishTransfer(
                        stage = TransferStage.PAUSED,
                        progress = frac,
                        transferredBytes = copied,
                        totalBytes = total.takeIf { it > 0L } ?: (candidate.fileSizeBytes ?: 0L),
                        speedBytesPerSec = 0L,
                        statusMessage = message,
                        isAutoPaused = autoPaused
                    )
                }
            )

            if (control.isCancelled.get()) {
                shouldDeleteTempFile = true
                throw CancellationException("Transfer cancelled")
            }

            if (!tempFile.isFile || tempFile.length() < MIN_VALID_AUDIO_BYTES) {
                shouldDeleteTempFile = true
                throw IllegalStateException("Downloaded audio file was empty or incomplete")
            }

            // Wait if user manually paused right as download finished
            waitWhileManuallyPaused(control) {
                publishTransfer(
                    stage = TransferStage.PAUSED,
                    progress = 1f,
                    transferredBytes = tempFile.length(),
                    totalBytes = tempFile.length(),
                    statusMessage = "Paused before upload",
                    isAutoPaused = false
                )
            }

            // Step 1.5: Embed the best matched lyrics from PixelMusic's lyrics system into FLAC Vorbis comments
            var lyricsEmbedded = false
            if (candidate.formatLabel == "FLAC") {
                publishTransfer(
                    stage = TransferStage.EMBEDDING_LYRICS,
                    progress = 0f,
                    transferredBytes = tempFile.length(),
                    totalBytes = tempFile.length()
                )
                val bestLyrics = preloadedLyrics ?: resolveBestLyrics(candidate)
                if (bestLyrics != null) {
                    lyricsEmbedded = FlacVorbisLyricsEmbedder.embedLyrics(
                        flacFile = tempFile,
                        title = candidate.title,
                        artist = candidate.artist,
                        album = candidate.album.takeIf { it.isNotBlank() },
                        lyrics = bestLyrics
                    )
                }
            }

            if (control.isCancelled.get()) {
                shouldDeleteTempFile = true
                throw CancellationException("Transfer cancelled")
            }

            // Step 2: Send to Telegram via TDLib InputMessageAudio (TDLib automatically resumes chunks on brief drops)
            val totalSize = tempFile.length().coerceAtLeast(1L)
            _uiState.value = TelegramUploadUiState.Uploading(candidate, 0f, targetTitle)
            publishTransfer(
                stage = TransferStage.UPLOADING,
                progress = 0f,
                transferredBytes = 0L,
                totalBytes = totalSize,
                hasLyricsEmbedded = lyricsEmbedded
            )
            val inputAudio = TdApi.InputAudio(
                TdApi.InputFileLocal(tempFile.absolutePath),
                null,
                candidate.durationSec,
                candidate.title.take(64),
                candidate.artist.take(64)
            )
            val captionText = "${candidate.artist} - ${candidate.title} [${candidate.formatLabel}]"
            val content = TdApi.InputMessageAudio(
                inputAudio,
                TdApi.FormattedText(captionText, emptyArray())
            )
            val pendingMsg = clientManager.send(
                TdApi.SendMessage(targetChatId, null, null, null, null, content),
                timeoutMs = 20_000L
            ) as? TdApi.Message ?: throw IllegalStateException("Telegram did not accept the upload")

            val tempMsgId = pendingMsg.id
            control.pendingChatId = targetChatId
            control.pendingTempMsgId = tempMsgId
            val pendingFileId = (pendingMsg.content as? TdApi.MessageAudio)?.audio?.audio?.id ?: 0

            val lastUploadBytesRef = AtomicLong(0L)
            val expectedUploadBytesRef = AtomicLong(totalSize)
            val lastUploadActivityMsRef = AtomicLong(System.currentTimeMillis())
            val uploadAutoPausedRef = AtomicBoolean(false)

            val progressJob = if (pendingFileId > 0) {
                scope.launch {
                    var lastEmitMs = 0L
                    var lastUploaded = 0L
                    var lastSpeed = 0L
                    clientManager.fileUpdates.collect { file ->
                        if (file.id == pendingFileId) {
                            val now = System.currentTimeMillis()
                            val uploaded = file.remote?.uploadedSize ?: 0L
                            val expected = file.size.takeIf { it > 0L } ?: totalSize
                            if (uploaded > lastUploadBytesRef.get()) {
                                lastUploadActivityMsRef.set(now)
                                uploadAutoPausedRef.set(false)
                            }
                            lastUploadBytesRef.set(uploaded)
                            expectedUploadBytesRef.set(expected)
                            val frac = (uploaded.toFloat() / expected.toFloat()).coerceIn(0f, 0.99f)
                            val elapsedMs = (now - lastEmitMs).coerceAtLeast(1L)
                            if (lastEmitMs == 0L || elapsedMs >= PROGRESS_EMIT_INTERVAL_MS || uploaded >= expected) {
                                if (lastEmitMs > 0L && uploaded > lastUploaded) {
                                    lastSpeed = ((uploaded - lastUploaded) * 1000L) / elapsedMs
                                }
                                lastEmitMs = now
                                lastUploaded = uploaded
                                _uiState.value = TelegramUploadUiState.Uploading(candidate, frac, targetTitle)
                                publishTransfer(
                                    stage = TransferStage.UPLOADING,
                                    progress = frac,
                                    transferredBytes = uploaded,
                                    totalBytes = expected,
                                    speedBytesPerSec = lastSpeed,
                                    hasLyricsEmbedded = lyricsEmbedded
                                )
                            }
                        }
                    }
                }
            } else {
                null
            }

            // Watchdog: if TDLib upload stalls due to a silent network drop, surface Auto-Paused
            // without restarting from 0; TDLib resumes seamlessly from the same byte when network returns.
            val uploadStallWatchdogJob = if (pendingFileId > 0) {
                scope.launch {
                    while (isActive && !control.isCancelled.get()) {
                        delay(1_200L)
                        val now = System.currentTimeMillis()
                        val stalledForMs = now - lastUploadActivityMsRef.get()
                        val uploaded = lastUploadBytesRef.get()
                        val expected = expectedUploadBytesRef.get().coerceAtLeast(1L)
                        if (stalledForMs >= UPLOAD_STALL_DETECT_MS && uploaded < expected && !uploadAutoPausedRef.get()) {
                            uploadAutoPausedRef.set(true)
                            val frac = (uploaded.toFloat() / expected.toFloat()).coerceIn(0f, 0.99f)
                            publishTransfer(
                                stage = TransferStage.PAUSED,
                                progress = frac,
                                transferredBytes = uploaded,
                                totalBytes = expected,
                                speedBytesPerSec = 0L,
                                hasLyricsEmbedded = lyricsEmbedded,
                                statusMessage = if (isNetworkAvailable()) {
                                    "Connection stalled — auto-resuming…"
                                } else {
                                    "Network lost — will auto-resume…"
                                },
                                isAutoPaused = true
                            )
                        }
                    }
                }
            } else {
                null
            }

            val finalMessage = try {
                withTimeout(UPLOAD_TIMEOUT_MS) {
                    val event = clientManager.messageSendEvents.first { ev ->
                        when (ev) {
                            is TelegramMessageSendEvent.Succeeded -> ev.oldMessageId == tempMsgId
                            is TelegramMessageSendEvent.Failed -> ev.oldMessageId == tempMsgId
                        }
                    }
                    when (event) {
                        is TelegramMessageSendEvent.Succeeded -> event.message
                        is TelegramMessageSendEvent.Failed -> {
                            val friendly = if (event.message.contains("RIGHT", ignoreCase = true) ||
                                event.message.contains("ADMIN", ignoreCase = true) ||
                                event.code == 403
                            ) {
                                "No permission to post in $targetTitle"
                            } else {
                                event.message
                            }
                            throw IllegalStateException(friendly)
                        }
                    }
                }
            } finally {
                progressJob?.cancel()
                uploadStallWatchdogJob?.cancel()
            }

            // Step 2.5: Zero-byte server-side mirror to user's personal chat / Saved Messages
            val uploadedAudio = (finalMessage.content as? TdApi.MessageAudio)?.audio
            val uploadedFile = uploadedAudio?.audio
            var indexMessage = finalMessage
            var indexFile = uploadedFile

            if (shouldMirrorToPersonal) {
                val remoteId = uploadedFile?.remote?.id?.takeIf { it.isNotBlank() }
                if (remoteId != null) {
                    runCatching {
                        val mirrorAudio = TdApi.InputAudio(
                            TdApi.InputFileRemote(remoteId),
                            null,
                            candidate.durationSec,
                            candidate.title.take(64),
                            candidate.artist.take(64)
                        )
                        val mirrorContent = TdApi.InputMessageAudio(
                            mirrorAudio,
                            TdApi.FormattedText(captionText, emptyArray())
                        )
                        val pendingMirror = clientManager.send(
                            TdApi.SendMessage(personalChatId, null, null, null, null, mirrorContent),
                            timeoutMs = 15_000L
                        ) as? TdApi.Message
                        if (pendingMirror != null) {
                            val mirrorResult = withTimeout(20_000L) {
                                clientManager.messageSendEvents.first { ev ->
                                    when (ev) {
                                        is TelegramMessageSendEvent.Succeeded -> ev.oldMessageId == pendingMirror.id
                                        is TelegramMessageSendEvent.Failed -> ev.oldMessageId == pendingMirror.id
                                    }
                                }
                            }
                            if (mirrorResult is TelegramMessageSendEvent.Succeeded) {
                                indexMessage = mirrorResult.message
                                indexFile = (mirrorResult.message.content as? TdApi.MessageAudio)?.audio?.audio
                                    ?: uploadedFile
                            }
                        }
                    }.onFailure { err ->
                        Timber.tag(TAG).w(err, "Personal 0-byte mirror failed for %s (community upload succeeded)", candidate.title)
                    }
                }
            }

            // Step 3: Index & cache immediately so replays stream from Telegram with 0 search calls
            if (indexFile != null && indexFile.id > 0) {
                val finalSize = indexFile.size.takeIf { it > 0L } ?: tempFile.length()
                prefsStore.addIndexedTrack(
                    TelegramIndexedTrack(
                        chatId = indexMessage.chatId,
                        messageId = indexMessage.id,
                        fileId = indexFile.id,
                        fileSize = finalSize,
                        title = candidate.title,
                        performer = candidate.artist,
                        fileName = tempFile.name,
                        caption = captionText,
                        mimeType = candidate.mimeType,
                        formatLabel = candidate.formatLabel,
                        durationSec = candidate.durationSec
                    )
                )
                prefsStore.putCachedMatch(
                    candidate.youtubeId,
                    TelegramCachedMatch(
                        chatId = indexMessage.chatId,
                        messageId = indexMessage.id,
                        fileId = indexFile.id,
                        fileSize = finalSize,
                        mimeType = candidate.mimeType,
                        formatLabel = candidate.formatLabel,
                        title = candidate.title,
                        performer = candidate.artist,
                        durationSec = candidate.durationSec,
                        cachedAtMs = System.currentTimeMillis()
                    )
                )
                // Ensure the indexed personal chat is included in selected search chats if user selected specific chats.
                val selected = prefsStore.selectedChatIds.value
                if (selected.isNotEmpty() && indexMessage.chatId !in selected && indexMessage.chatId != botChatId) {
                    prefsStore.setSelectedChatIds(selected + indexMessage.chatId)
                }
            }

            shouldDeleteTempFile = true
            uploadedIds.add(candidate.youtubeId)
            Timber.tag(TAG).i(
                "Backed up %s (%s) to Telegram chat %d",
                candidate.title, candidate.formatLabel, finalMessage.chatId
            )
            publishTransfer(
                stage = TransferStage.COMPLETED,
                progress = 1f,
                transferredBytes = totalSize,
                totalBytes = totalSize,
                hasLyricsEmbedded = lyricsEmbedded
            )
            _uiState.value = TelegramUploadUiState.Completed(candidate, targetTitle)
            delay(1_200L)
            if ((_uiState.value as? TelegramUploadUiState.Completed)?.candidate?.youtubeId == candidate.youtubeId) {
                _uiState.value = TelegramUploadUiState.Idle
            }
        } catch (ce: CancellationException) {
            shouldDeleteTempFile = true
            throw ce
        } catch (e: Exception) {
            Timber.tag(TAG).w(e, "Telegram lossless backup failed for %s", candidate.title)
            val errMsg = e.message ?: "Upload failed"
            publishTransfer(
                stage = TransferStage.FAILED,
                progress = 0f,
                errorMessage = errMsg
            )
            _uiState.value = TelegramUploadUiState.Error(candidate, errMsg)
        } finally {
            if (shouldDeleteTempFile) {
                runCatching { if (tempFile.exists()) tempFile.delete() }
                runCatching { if (songTempDir.exists() && songTempDir.listFiles().isNullOrEmpty()) songTempDir.delete() }
            }
        }
    }

    /**
     * Zero-byte server-side contribution: copies an already-uploaded lossless file from the user's
     * private Telegram chat/channel straight to @PixelMusicAppBot via InputFileRemote.
     */
    private suspend fun performRemoteCommunityContribute(
        candidate: TelegramBackupCandidate,
        control: TransferControl,
        publishTransfer: (
            stage: TransferStage,
            progress: Float,
            transferredBytes: Long,
            totalBytes: Long,
            speedBytesPerSec: Long,
            hasLyricsEmbedded: Boolean,
            statusMessage: String?,
            isAutoPaused: Boolean,
            errorMessage: String?
        ) -> Unit
    ) {
        val totalSize = candidate.fileSizeBytes ?: 0L
        try {
            val botChatId = resolveCommunityBotChatId()
            if (botChatId == 0L) {
                throw IllegalStateException("Could not reach @${TelegramPreferencesStore.COMMUNITY_BOT_USERNAME}")
            }

            _uiState.value = TelegramUploadUiState.Uploading(candidate, 0.35f, "PixelMusic Lossless")
            publishTransfer(
                TransferStage.UPLOADING,
                0.35f,
                0L,
                totalSize,
                0L,
                false,
                "Contributing to PixelMusic Lossless (0 MB)…",
                false,
                null
            )

            val sourceMsg = clientManager.send(
                TdApi.GetMessage(candidate.telegramSourceChatId, candidate.telegramSourceMessageId),
                timeoutMs = 10_000L
            ) as? TdApi.Message ?: throw IllegalStateException("Source Telegram message unavailable")

            if (!sourceMsg.canBeSaved) {
                throw IllegalStateException("Source chat restricts saving content")
            }

            val captionText = "${candidate.artist} - ${candidate.title} [${candidate.formatLabel}]"
            val inputContent: TdApi.InputMessageContent = when (val content = sourceMsg.content) {
                is TdApi.MessageAudio -> {
                    val remoteId = content.audio.audio?.remote?.id?.takeIf { it.isNotBlank() }
                        ?: throw IllegalStateException("Remote audio ID unavailable")
                    TdApi.InputMessageAudio(
                        TdApi.InputAudio(
                            TdApi.InputFileRemote(remoteId),
                            null,
                            content.audio.duration.takeIf { it > 0 } ?: candidate.durationSec,
                            content.audio.title.takeIf { it.isNotBlank() }?.take(64) ?: candidate.title.take(64),
                            content.audio.performer.takeIf { it.isNotBlank() }?.take(64) ?: candidate.artist.take(64)
                        ),
                        TdApi.FormattedText(captionText, emptyArray())
                    )
                }
                is TdApi.MessageDocument -> {
                    val remoteId = content.document.document?.remote?.id?.takeIf { it.isNotBlank() }
                        ?: throw IllegalStateException("Remote document ID unavailable")
                    TdApi.InputMessageDocument(
                        TdApi.InputDocument(
                            TdApi.InputFileRemote(remoteId),
                            null,
                            true
                        ),
                        TdApi.FormattedText(captionText, emptyArray())
                    )
                }
                else -> throw IllegalStateException("Unsupported Telegram audio message")
            }

            val pendingMsg = clientManager.send(
                TdApi.SendMessage(botChatId, null, null, null, null, inputContent),
                timeoutMs = 15_000L
            ) as? TdApi.Message ?: throw IllegalStateException("Telegram did not accept the contribution")

            control.pendingChatId = botChatId
            control.pendingTempMsgId = pendingMsg.id

            withTimeout(25_000L) {
                val ev = clientManager.messageSendEvents.first { event ->
                    when (event) {
                        is TelegramMessageSendEvent.Succeeded -> event.oldMessageId == pendingMsg.id
                        is TelegramMessageSendEvent.Failed -> event.oldMessageId == pendingMsg.id
                    }
                }
                if (ev is TelegramMessageSendEvent.Failed) {
                    throw IllegalStateException(ev.message)
                }
            }

            uploadedIds.add(candidate.youtubeId)
            Timber.tag(TAG).i("Contributed %s (%s) to PixelMusic Lossless (0 MB remote copy)", candidate.title, candidate.formatLabel)
            publishTransfer(
                TransferStage.COMPLETED,
                1f,
                totalSize,
                totalSize,
                0L,
                false,
                "Contributed to PixelMusic Lossless",
                false,
                null
            )
            _uiState.value = TelegramUploadUiState.Completed(candidate, "PixelMusic Lossless")
            delay(1_200L)
            if ((_uiState.value as? TelegramUploadUiState.Completed)?.candidate?.youtubeId == candidate.youtubeId) {
                _uiState.value = TelegramUploadUiState.Idle
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Timber.tag(TAG).w(e, "Remote contribution to PixelMusic Lossless failed for %s", candidate.title)
            val errMsg = e.message ?: "Contribution failed"
            publishTransfer(
                TransferStage.FAILED,
                0f,
                0L,
                totalSize,
                0L,
                false,
                null,
                false,
                errMsg
            )
            _uiState.value = TelegramUploadUiState.Error(candidate, errMsg)
        }
    }

    private suspend fun waitWhileManuallyPaused(
        control: TransferControl,
        onPausedOnce: () -> Unit
    ) {
        if (!control.isManuallyPaused.value) return
        onPausedOnce()
        while (control.isManuallyPaused.value && !control.isCancelled.get()) {
            delay(200L)
        }
        if (control.isCancelled.get()) throw CancellationException("Transfer cancelled")
    }

    private class ParallelRangeUnsupportedException(message: String) : IOException(message)

    private fun probeParallelRangeTotal(candidate: TelegramBackupCandidate): Long {
        return runCatching {
            val reqBuilder = Request.Builder()
                .url(candidate.downloadUrl)
                .header("Range", "bytes=0-0")
            candidate.headers.forEach { (k, v) -> reqBuilder.header(k, v) }
            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (resp.code == 206) {
                    parseContentRangeTotal(resp.header("Content-Range")) ?: -1L
                } else {
                    -1L
                }
            }
        }.getOrDefault(-1L)
    }

    /**
     * 8-connection parallel 1 MB segmented Range downloader writing directly by offset via
     * thread-safe FileChannel.write(ByteBuffer, position). Supports pause/resume, cancellation,
     * per-chunk retries, and automatic fallback to sequential download if the CDN rejects 206.
     */
    private suspend fun downloadStreamParallel(
        candidate: TelegramBackupCandidate,
        dest: File,
        totalBytes: Long,
        control: TransferControl,
        onProgress: (copiedBytes: Long, totalBytes: Long, speedBytesPerSec: Long) -> Unit,
        onPaused: (copiedBytes: Long, totalBytes: Long, isAutoPaused: Boolean, message: String) -> Unit
    ) {
        val chunkQueue = ConcurrentLinkedQueue<Pair<Long, Long>>()
        var offset = 0L
        while (offset < totalBytes) {
            val end = minOf(offset + PARALLEL_CHUNK_SIZE - 1L, totalBytes - 1L)
            chunkQueue.add(offset to end)
            offset = end + 1L
        }

        val workerCount = minOf(PARALLEL_CONNECTIONS, chunkQueue.size).coerceAtLeast(1)
        val copiedTotal = AtomicLong(0L)
        val lastEmitMsRef = AtomicLong(System.currentTimeMillis())
        val lastEmitBytesRef = AtomicLong(0L)
        val pausedNotified = AtomicBoolean(false)

        onProgress(0L, totalBytes, 0L)

        RandomAccessFile(dest, "rw").use { raf ->
            raf.setLength(totalBytes)
            val channel = raf.channel

            coroutineScope {
                val workers = List(workerCount) {
                    launch(Dispatchers.IO) {
                        val buf = ByteArray(64 * 1024)
                        while (isActive) {
                            if (control.isCancelled.get()) throw CancellationException("Transfer cancelled")
                            if (control.isManuallyPaused.value) {
                                if (pausedNotified.compareAndSet(false, true)) {
                                    onPaused(copiedTotal.get(), totalBytes, false, "Paused")
                                }
                                while (control.isManuallyPaused.value && !control.isCancelled.get()) {
                                    delay(200L)
                                }
                                pausedNotified.set(false)
                                if (control.isCancelled.get()) throw CancellationException("Transfer cancelled")
                            }

                            val range = chunkQueue.poll() ?: break
                            val chunkStart = range.first
                            val chunkEnd = range.second
                            val expectedLen = chunkEnd - chunkStart + 1L

                            var attempt = 0
                            var chunkDone = false
                            var lastErr: Exception? = null

                            while (attempt < MAX_PARALLEL_CHUNK_RETRIES && !chunkDone) {
                                if (control.isCancelled.get()) throw CancellationException("Transfer cancelled")
                                if (control.isManuallyPaused.value) {
                                    chunkQueue.add(range)
                                    chunkDone = true
                                    break
                                }

                                var writtenForAttempt = 0L
                                try {
                                    val reqBuilder = Request.Builder()
                                        .url(candidate.downloadUrl)
                                        .header("Range", "bytes=$chunkStart-$chunkEnd")
                                    candidate.headers.forEach { (k, v) -> reqBuilder.header(k, v) }

                                    httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                                        if (resp.code == 200 || resp.code == 429) {
                                            throw ParallelRangeUnsupportedException("HTTP ${resp.code} on Range chunk")
                                        }
                                        if (resp.code != 206) {
                                            throw IOException("Chunk HTTP ${resp.code}")
                                        }
                                        val input = resp.body.byteStream()
                                        var pos = chunkStart
                                        var checkedHeader = chunkStart != 0L
                                        while (true) {
                                            if (control.isCancelled.get()) throw CancellationException("Transfer cancelled")
                                            if (control.isManuallyPaused.value) {
                                                // Undo partial count and re-queue clean chunk so resume is exact
                                                if (writtenForAttempt > 0L) {
                                                    copiedTotal.addAndGet(-writtenForAttempt)
                                                    writtenForAttempt = 0L
                                                }
                                                chunkQueue.add(range)
                                                chunkDone = true
                                                break
                                            }
                                            val n = input.read(buf)
                                            if (n <= 0) break
                                            if (!checkedHeader) {
                                                checkedHeader = true
                                                if (candidate.formatLabel == "FLAC" && n >= 4) {
                                                    val isFlac = buf[0] == 'f'.code.toByte() &&
                                                        buf[1] == 'L'.code.toByte() &&
                                                        buf[2] == 'a'.code.toByte() &&
                                                        buf[3] == 'C'.code.toByte()
                                                    if (!isFlac) {
                                                        throw IllegalStateException("Stream is not a valid FLAC file")
                                                    }
                                                }
                                            }
                                            val bb = ByteBuffer.wrap(buf, 0, n)
                                            while (bb.hasRemaining()) {
                                                val w = channel.write(bb, pos)
                                                if (w <= 0) throw IOException("FileChannel wrote 0 bytes")
                                                pos += w
                                            }
                                            writtenForAttempt += n
                                            val totalNow = copiedTotal.addAndGet(n.toLong())

                                            val now = System.currentTimeMillis()
                                            val prevMs = lastEmitMsRef.get()
                                            val elapsed = now - prevMs
                                            if (elapsed >= PROGRESS_EMIT_INTERVAL_MS && lastEmitMsRef.compareAndSet(prevMs, now)) {
                                                val prevBytes = lastEmitBytesRef.getAndSet(totalNow)
                                                val speedBps = ((totalNow - prevBytes).coerceAtLeast(0L) * 1000L) / elapsed.coerceAtLeast(1L)
                                                onProgress(totalNow.coerceAtMost(totalBytes), totalBytes, speedBps)
                                            }
                                        }
                                    }

                                    if (!chunkDone) {
                                        if (writtenForAttempt < expectedLen) {
                                            throw IOException("Short chunk read: $writtenForAttempt / $expectedLen")
                                        }
                                        chunkDone = true
                                    }
                                } catch (ce: CancellationException) {
                                    throw ce
                                } catch (e: ParallelRangeUnsupportedException) {
                                    throw e
                                } catch (e: IllegalStateException) {
                                    throw e
                                } catch (e: Exception) {
                                    if (writtenForAttempt > 0L) {
                                        copiedTotal.addAndGet(-writtenForAttempt)
                                    }
                                    lastErr = e
                                    attempt++
                                    if (attempt < MAX_PARALLEL_CHUNK_RETRIES) {
                                        delay(400L * attempt)
                                    }
                                }
                            }

                            if (!chunkDone) {
                                throw lastErr ?: IOException("Parallel chunk failed at $chunkStart-$chunkEnd")
                            }
                        }
                    }
                }
                workers.forEach { it.join() }
            }
            channel.force(false)
        }

        val finalCopied = copiedTotal.get().coerceAtLeast(dest.length())
        onProgress(finalCopied.coerceAtMost(totalBytes), totalBytes, 0L)
    }

    /**
     * Resumable HTTP download with 8-connection parallel 1 MB Range acceleration and automatic
     * fallback to single-stream resumable download on servers without Range support.
     */
    private suspend fun downloadStreamResumable(
        candidate: TelegramBackupCandidate,
        dest: File,
        control: TransferControl,
        onProgress: (copiedBytes: Long, totalBytes: Long, speedBytesPerSec: Long) -> Unit,
        onPaused: (copiedBytes: Long, totalBytes: Long, isAutoPaused: Boolean, message: String) -> Unit
    ) {
        var knownTotalBytes = candidate.fileSizeBytes ?: -1L
        var consecutiveNetworkErrors = 0

        // Try 8-connection parallel 1 MB Range download first when starting fresh
        if (!dest.isFile || dest.length() == 0L) {
            val rangeTotal = probeParallelRangeTotal(candidate)
            if (rangeTotal >= MIN_PARALLEL_SIZE_BYTES) {
                try {
                    Timber.tag(TAG).i(
                        "Starting %d-connection parallel 1MB download for %s (%d bytes)",
                        PARALLEL_CONNECTIONS,
                        candidate.title,
                        rangeTotal
                    )
                    downloadStreamParallel(
                        candidate = candidate,
                        dest = dest,
                        totalBytes = rangeTotal,
                        control = control,
                        onProgress = onProgress,
                        onPaused = onPaused
                    )
                    return
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: ParallelRangeUnsupportedException) {
                    Timber.tag(TAG).w("Parallel Range rejected (%s); falling back to single-stream download", e.message)
                    runCatching { dest.delete() }
                } catch (e: IllegalStateException) {
                    runCatching { dest.delete() }
                    throw e
                } catch (e: Exception) {
                    Timber.tag(TAG).w(e, "Parallel download interrupted for %s; falling back to single-stream resumable", candidate.title)
                    runCatching { dest.delete() }
                }
            }
        }

        while (true) {
            if (control.isCancelled.get()) throw CancellationException("Transfer cancelled")

            var existingBytes = if (dest.isFile) dest.length() else 0L
            if (knownTotalBytes > 0L && existingBytes >= knownTotalBytes) {
                onProgress(existingBytes, knownTotalBytes, 0L)
                return
            }

            if (control.isManuallyPaused.value) {
                onPaused(existingBytes, knownTotalBytes.coerceAtLeast(0L), false, "Paused")
                while (control.isManuallyPaused.value && !control.isCancelled.get()) {
                    delay(200L)
                }
                if (control.isCancelled.get()) throw CancellationException("Transfer cancelled")
                existingBytes = if (dest.isFile) dest.length() else 0L
            }

            val reqBuilder = Request.Builder().url(candidate.downloadUrl)
            candidate.headers.forEach { (k, v) -> reqBuilder.header(k, v) }
            if (existingBytes > 0L) {
                reqBuilder.header("Range", "bytes=$existingBytes-")
            }

            try {
                var pausedMidStream = false
                httpClient.newCall(reqBuilder.build()).execute().use { response ->
                    if (response.code == 416 && existingBytes >= MIN_VALID_AUDIO_BYTES) {
                        // Server says requested range is at/past EOF -> already fully downloaded
                        onProgress(existingBytes, existingBytes, 0L)
                        return
                    }
                    if (!response.isSuccessful) {
                        throw IOException("Stream download failed (HTTP ${response.code})")
                    }

                    val body = response.body
                    val isPartial = response.code == 206 && existingBytes > 0L
                    val contentRangeTotal = parseContentRangeTotal(response.header("Content-Range"))
                    val bodyLen = body.contentLength()
                    val totalBytes = when {
                        contentRangeTotal != null && contentRangeTotal > 0L -> contentRangeTotal
                        isPartial && bodyLen > 0L -> existingBytes + bodyLen
                        !isPartial && bodyLen > 0L -> bodyLen
                        knownTotalBytes > 0L -> knownTotalBytes
                        else -> -1L
                    }
                    if (totalBytes > 0L) {
                        knownTotalBytes = totalBytes
                    }

                    var copied = if (isPartial) existingBytes else 0L
                    var checkedHeader = isPartial
                    var lastEmitMs = System.currentTimeMillis()
                    var lastEmitBytes = copied
                    var speedBps = 0L
                    val buffer = ByteArray(64 * 1024)

                    // Emit immediate progress at exact resume offset so UI shows continuity cleanly
                    onProgress(copied, knownTotalBytes.coerceAtLeast(0L), 0L)

                    body.byteStream().use { input ->
                        FileOutputStream(dest, isPartial).use { output ->
                            while (true) {
                                if (control.isCancelled.get()) {
                                    throw CancellationException("Transfer cancelled")
                                }
                                if (control.isManuallyPaused.value) {
                                    output.flush()
                                    pausedMidStream = true
                                    break
                                }
                                val n = input.read(buffer)
                                if (n <= 0) break
                                if (!checkedHeader) {
                                    checkedHeader = true
                                    if (candidate.formatLabel == "FLAC" && n >= 4) {
                                        val isFlac = buffer[0] == 'f'.code.toByte() &&
                                            buffer[1] == 'L'.code.toByte() &&
                                            buffer[2] == 'a'.code.toByte() &&
                                            buffer[3] == 'C'.code.toByte()
                                        if (!isFlac) {
                                            throw IllegalStateException("Stream is not a valid FLAC file")
                                        }
                                    }
                                }
                                output.write(buffer, 0, n)
                                copied += n
                                consecutiveNetworkErrors = 0

                                val now = System.currentTimeMillis()
                                val elapsed = now - lastEmitMs
                                if (elapsed >= PROGRESS_EMIT_INTERVAL_MS) {
                                    val deltaBytes = copied - lastEmitBytes
                                    speedBps = (deltaBytes * 1000L) / elapsed.coerceAtLeast(1L)
                                    lastEmitMs = now
                                    lastEmitBytes = copied
                                    onProgress(copied, knownTotalBytes.coerceAtLeast(0L), speedBps)
                                }
                            }
                            output.flush()
                        }
                    }

                    if (!pausedMidStream) {
                        if (knownTotalBytes <= 0L || copied >= knownTotalBytes) {
                            onProgress(copied, knownTotalBytes.takeIf { it > 0L } ?: copied, speedBps)
                            return
                        } else {
                            // Connection closed early before reaching Content-Length: treat as transient drop & resume!
                            throw IOException("Connection dropped at $copied / $knownTotalBytes bytes")
                        }
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (io: IOException) {
                if (control.isCancelled.get()) throw CancellationException("Transfer cancelled")
                consecutiveNetworkErrors++
                val currentBytes = if (dest.isFile) dest.length() else 0L
                Timber.tag(TAG).w(
                    io,
                    "Network hiccup during FLAC download for %s at %d bytes (attempt %d)",
                    candidate.title,
                    currentBytes,
                    consecutiveNetworkErrors
                )

                if (consecutiveNetworkErrors <= MAX_AUTO_RESUME_ATTEMPTS) {
                    val waitMsg = if (isNetworkAvailable()) {
                        "Network hiccup — auto-resuming…"
                    } else {
                        "Network lost — waiting to auto-resume…"
                    }
                    onPaused(currentBytes, knownTotalBytes.coerceAtLeast(0L), true, waitMsg)
                    // Wait 1.5–2 seconds (or until connectivity returns) before resuming from the exact byte offset
                    val waitMs = if (isNetworkAvailable()) AUTO_RESUME_DELAY_MS else 2_500L
                    var waited = 0L
                    while (waited < waitMs && !control.isCancelled.get()) {
                        delay(250L)
                        waited += 250L
                    }
                } else {
                    // Stay safely paused with all downloaded bytes intact so user can tap Resume whenever ready
                    control.isManuallyPaused.value = true
                    consecutiveNetworkErrors = 0
                    onPaused(
                        currentBytes,
                        knownTotalBytes.coerceAtLeast(0L),
                        false,
                        "Paused due to network — tap Resume"
                    )
                }
            }
        }
    }

    private fun parseContentRangeTotal(header: String?): Long? {
        if (header.isNullOrBlank()) return null
        val slash = header.lastIndexOf('/')
        if (slash < 0 || slash >= header.lastIndex) return null
        return header.substring(slash + 1).trim().toLongOrNull()
    }

    private fun isNetworkAvailable(): Boolean {
        return runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return@runCatching true
            val network = cm.activeNetwork ?: return@runCatching false
            val caps = cm.getNetworkCapabilities(network) ?: return@runCatching false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }.getOrDefault(true)
    }

    private suspend fun resolveBestLyrics(candidate: TelegramBackupCandidate): Lyrics? {
        return runCatching {
            val lookupSong = Song.emptySong().copy(
                id = candidate.youtubeId,
                title = candidate.title,
                artist = candidate.artist,
                album = candidate.album,
                duration = candidate.durationSec * 1000L,
                youtubeId = candidate.youtubeId
            )
            lyricsRepository.getStoredLyrics(lookupSong)?.first
                ?: lyricsRepository.getLyrics(
                    song = lookupSong,
                    sourcePreference = LyricsSourcePreference.API_FIRST,
                    forceRefresh = false
                )
        }.getOrNull()
    }

    private fun probeContentLength(candidate: TelegramBackupCandidate): Long? {
        // 1) Try lightweight HEAD first
        val fromHead = runCatching {
            val reqBuilder = Request.Builder()
                .url(candidate.downloadUrl)
                .head()
            candidate.headers.forEach { (k, v) -> reqBuilder.header(k, v) }
            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                resp.header("Content-Length")?.toLongOrNull()?.takeIf { it > 0L }
            }
        }.getOrNull()
        if (fromHead != null && fromHead > 0L) return fromHead

        // 2) Fallback: 1-byte Range GET (works on signed streaming CDNs that reject HEAD)
        return runCatching {
            val reqBuilder = Request.Builder()
                .url(candidate.downloadUrl)
                .get()
                .header("Range", "bytes=0-0")
            candidate.headers.forEach { (k, v) -> reqBuilder.header(k, v) }
            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                parseContentRangeTotal(resp.header("Content-Range"))
                    ?.takeIf { it > 0L }
                    ?: resp.header("Content-Length")?.toLongOrNull()?.takeIf { it > 1L }
            }
        }.getOrNull()
    }

    private fun resolveDirectDownloadUrl(stream: AddonStreamResult): String? {
        val uri = stream.playableUri
        if (!stream.isDashManifest) {
            return if (uri.startsWith("http://", ignoreCase = true) ||
                uri.startsWith("https://", ignoreCase = true)
            ) {
                uri
            } else {
                null
            }
        }
        // For local .mpd DASH manifests, allow upload only when the manifest wraps a single BaseURL stream.
        return runCatching {
            val path = Uri.parse(uri).path ?: return@runCatching null
            val xml = File(path).takeIf { it.isFile }?.readText(Charsets.UTF_8) ?: return@runCatching null
            if (xml.contains("<SegmentTemplate", ignoreCase = true) ||
                xml.contains("<SegmentList", ignoreCase = true)
            ) {
                return@runCatching null
            }
            val match = BASE_URL_RE.find(xml) ?: return@runCatching null
            val extracted = match.groupValues[1].trim().replace("&amp;", "&")
            if (extracted.startsWith("http://", ignoreCase = true) ||
                extracted.startsWith("https://", ignoreCase = true)
            ) {
                extracted
            } else {
                null
            }
        }.getOrNull()
    }

    private fun shouldUseCommunityBot(personalChatId: Long): Boolean {
        return prefsStore.contributeToCommunityChannel.value &&
            personalChatId != TelegramPreferencesStore.COMMUNITY_LOSSLESS_CHANNEL_ID
    }

    private suspend fun resolveCommunityBotChatId(): Long {
        val cached = cachedCommunityBotChatId
        if (cached != 0L) return cached
        return runCatching {
            val chat = clientManager.send(
                TdApi.SearchPublicChat(TelegramPreferencesStore.COMMUNITY_BOT_USERNAME),
                timeoutMs = 10_000L
            ) as? TdApi.Chat
            val id = chat?.id ?: 0L
            if (id != 0L) cachedCommunityBotChatId = id
            id
        }.getOrDefault(0L)
    }

    fun resolveTargetChatId(): Long {
        val configured = prefsStore.uploadTargetChatId.value
        return if (configured != 0L) configured else clientManager.currentSavedMessagesChatId()
    }

    fun resolveTargetChatTitle(): String {
        val targetId = resolveTargetChatId()
        val savedId = clientManager.currentSavedMessagesChatId()
        val personalTitle = if (targetId == 0L || targetId == savedId) {
            "Saved Messages"
        } else {
            clientManager.availableChats.value.firstOrNull { it.chatId == targetId }?.title
                ?: "Telegram Chat"
        }
        return if (shouldUseCommunityBot(targetId)) {
            "Community + $personalTitle"
        } else {
            personalTitle
        }
    }

    private fun detectLosslessFormat(format: String?, mimeType: String?): String? {
        val combined = "${format.orEmpty()} ${mimeType.orEmpty()}".uppercase(Locale.ROOT)
        return when {
            combined.contains("FLAC") -> "FLAC"
            combined.contains("ALAC") -> "ALAC"
            combined.contains("WAVPACK") || combined.contains("WV") -> "WV"
            combined.contains("WAV") -> "WAV"
            combined.contains("AIFF") || combined.contains("AIF") -> "AIFF"
            combined.contains("APE") || combined.contains("MONKEY") -> "APE"
            combined.contains("DSD") || combined.contains("DSF") || combined.contains("DFF") -> "DSD"
            else -> null
        }
    }

    private fun extForFormat(formatLabel: String): String = when (formatLabel) {
        "FLAC" -> "flac"
        "ALAC" -> "m4a"
        "WAV" -> "wav"
        "AIFF" -> "aiff"
        "WV" -> "wv"
        "APE" -> "ape"
        "DSD" -> "dsf"
        else -> "flac"
    }

    private fun mimeForFormat(formatLabel: String): String = when (formatLabel) {
        "FLAC" -> "audio/flac"
        "ALAC" -> "audio/alac"
        "WAV" -> "audio/wav"
        "AIFF" -> "audio/aiff"
        "WV" -> "audio/wavpack"
        "APE" -> "audio/ape"
        "DSD" -> "audio/dsf"
        else -> "audio/flac"
    }

    companion object {
        private const val TAG = "TelegramUploadManager"
        private const val MAX_CONCURRENT_TRANSFERS = 2
        private const val MIN_VALID_AUDIO_BYTES = 64L * 1024L
        private const val UPLOAD_TIMEOUT_MS = 15L * 60L * 1000L
        private const val PROGRESS_EMIT_INTERVAL_MS = 240L
        private const val AUTO_RESUME_DELAY_MS = 1_600L
        private const val MAX_AUTO_RESUME_ATTEMPTS = 12
        private const val UPLOAD_STALL_DETECT_MS = 3_500L
        private const val PARALLEL_CONNECTIONS = 8
        private const val PARALLEL_CHUNK_SIZE = 1024L * 1024L // 1 MB (2 x 512 KB)
        private const val MIN_PARALLEL_SIZE_BYTES = 2L * 1024L * 1024L
        private const val MAX_PARALLEL_CHUNK_RETRIES = 4
        private val BASE_URL_RE = Regex("<BaseURL>(.*?)</BaseURL>", RegexOption.IGNORE_CASE)
    }
}
