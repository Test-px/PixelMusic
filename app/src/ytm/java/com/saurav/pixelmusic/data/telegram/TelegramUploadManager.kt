package com.saurav.pixelmusic.data.telegram

import android.content.Context
import android.net.Uri
import com.saurav.pixelmusic.data.addon.AddonStreamResult
import com.saurav.pixelmusic.data.model.Lyrics
import com.saurav.pixelmusic.data.model.LyricsSourcePreference
import com.saurav.pixelmusic.data.model.Song
import com.saurav.pixelmusic.data.notifications.NotificationTransferHub
import com.saurav.pixelmusic.data.notifications.NotificationTransferItem
import com.saurav.pixelmusic.data.notifications.TransferStage
import com.saurav.pixelmusic.data.repository.LyricsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import org.drinkless.tdlib.TdApi
import timber.log.Timber
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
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
    val fileSizeBytes: Long? = null
)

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

@Singleton
class TelegramUploadManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val clientManager: TelegramClientManager,
    private val musicResolver: TelegramMusicResolver,
    private val prefsStore: TelegramPreferencesStore,
    private val lyricsRepository: LyricsRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val uploadMutex = Mutex()
    private val dismissedIds = ConcurrentHashMap.newKeySet<String>()
    private val uploadedIds = ConcurrentHashMap.newKeySet<String>()

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .followRedirects(true)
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
            if (_uiState.value !is TelegramUploadUiState.Downloading &&
                _uiState.value !is TelegramUploadUiState.Uploading
            ) {
                startUpload(candidate)
            }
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

    fun startUpload(
        candidate: TelegramBackupCandidate,
        preloadedLyrics: Lyrics? = null
    ) {
        val cleanId = candidate.youtubeId.removePrefix("youtube://").removePrefix("youtube_")
        inFlightUploadIds.add(cleanId)
        _suggestedBySongId.value = _suggestedBySongId.value - cleanId
        if ((_uiState.value as? TelegramUploadUiState.Suggested)?.candidate?.youtubeId == cleanId) {
            _uiState.value = TelegramUploadUiState.Idle
        }
        scope.launch {
            try {
                uploadMutex.withLock {
                    performUpload(candidate, preloadedLyrics)
                }
            } finally {
                inFlightUploadIds.remove(cleanId)
            }
        }
    }

    private suspend fun performUpload(
        candidate: TelegramBackupCandidate,
        preloadedLyrics: Lyrics?
    ) = withContext(Dispatchers.IO) {
        val transferId = "tg_${candidate.youtubeId}"
        val targetTitle = resolveTargetChatTitle()

        fun publishTransfer(
            stage: TransferStage,
            progress: Float,
            transferredBytes: Long = 0L,
            totalBytes: Long = candidate.fileSizeBytes ?: 0L,
            speedBytesPerSec: Long = 0L,
            hasLyricsEmbedded: Boolean = false,
            errorMessage: String? = null
        ) {
            NotificationTransferHub.upsert(
                NotificationTransferItem(
                    id = transferId,
                    title = candidate.title,
                    artist = candidate.artist,
                    targetLabel = targetTitle,
                    formatBadge = candidate.formatLabel,
                    stage = stage,
                    progress = progress,
                    transferredBytes = transferredBytes,
                    totalBytes = totalBytes,
                    speedBytesPerSec = speedBytesPerSec,
                    hasLyricsEmbedded = hasLyricsEmbedded,
                    errorMessage = errorMessage,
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

        val targetChatId = resolveTargetChatId()
        if (targetChatId == 0L) {
            val msg = "No Telegram upload chat selected"
            _uiState.value = TelegramUploadUiState.Error(candidate, msg)
            publishTransfer(TransferStage.FAILED, 0f, errorMessage = msg)
            return@withContext
        }
        val tempDir = File(context.cacheDir, "tg_uploads").apply { mkdirs() }
        val safeBase = "${candidate.artist} - ${candidate.title}"
            .replace(Regex("[^\\p{L}\\p{N}\\s._-]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(80)
            .ifBlank { candidate.youtubeId }
        val ext = extForFormat(candidate.formatLabel)
        val tempFile = File(tempDir, "$safeBase.$ext")

        try {
            // Step 1: Download lossless audio from the active add-on URL (throttled smooth progress)
            _uiState.value = TelegramUploadUiState.Downloading(candidate, 0f)
            publishTransfer(TransferStage.DOWNLOADING, 0f)
            downloadStreamToFile(candidate, tempFile) { copied, total, speed ->
                val frac = if (total > 0L) (copied.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
                _uiState.value = TelegramUploadUiState.Downloading(candidate, frac)
                publishTransfer(
                    stage = TransferStage.DOWNLOADING,
                    progress = frac,
                    transferredBytes = copied,
                    totalBytes = total.takeIf { it > 0L } ?: (candidate.fileSizeBytes ?: 0L),
                    speedBytesPerSec = speed
                )
            }

            if (!tempFile.isFile || tempFile.length() < MIN_VALID_AUDIO_BYTES) {
                throw IllegalStateException("Downloaded audio file was empty or incomplete")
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

            // Step 2: Send to Telegram via TDLib InputMessageAudio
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
            val pendingFileId = (pendingMsg.content as? TdApi.MessageAudio)?.audio?.audio?.id ?: 0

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
            }

            // Step 3: Index & cache immediately so replays stream from Telegram with 0 search calls
            val uploadedAudio = (finalMessage.content as? TdApi.MessageAudio)?.audio
            val uploadedFile = uploadedAudio?.audio
            if (uploadedFile != null && uploadedFile.id > 0) {
                val finalSize = uploadedFile.size.takeIf { it > 0L } ?: tempFile.length()
                prefsStore.addIndexedTrack(
                    TelegramIndexedTrack(
                        chatId = finalMessage.chatId,
                        messageId = finalMessage.id,
                        fileId = uploadedFile.id,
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
                        chatId = finalMessage.chatId,
                        messageId = finalMessage.id,
                        fileId = uploadedFile.id,
                        fileSize = finalSize,
                        mimeType = candidate.mimeType,
                        formatLabel = candidate.formatLabel,
                        title = candidate.title,
                        performer = candidate.artist,
                        durationSec = candidate.durationSec,
                        cachedAtMs = System.currentTimeMillis()
                    )
                )
                // Ensure the upload target chat is included in selected search chats if user selected specific chats.
                val selected = prefsStore.selectedChatIds.value
                if (selected.isNotEmpty() && finalMessage.chatId !in selected) {
                    prefsStore.setSelectedChatIds(selected + finalMessage.chatId)
                }
            }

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
            runCatching { if (tempFile.exists()) tempFile.delete() }
        }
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
        return runCatching {
            val reqBuilder = Request.Builder()
                .url(candidate.downloadUrl)
                .head()
            candidate.headers.forEach { (k, v) -> reqBuilder.header(k, v) }
            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                resp.header("Content-Length")?.toLongOrNull()?.takeIf { it > 0L }
            }
        }.getOrNull()
    }

    private fun downloadStreamToFile(
        candidate: TelegramBackupCandidate,
        dest: File,
        onProgress: (copiedBytes: Long, totalBytes: Long, speedBytesPerSec: Long) -> Unit
    ) {
        val reqBuilder = Request.Builder().url(candidate.downloadUrl)
        candidate.headers.forEach { (k, v) -> reqBuilder.header(k, v) }
        httpClient.newCall(reqBuilder.build()).execute().use { response ->
            if (!response.isSuccessful) {
                throw IllegalStateException("Stream download failed (HTTP ${response.code})")
            }
            val body = response.body
            val totalBytes = body.contentLength()
            var copied = 0L
            var checkedHeader = false
            var lastEmitMs = System.currentTimeMillis()
            var lastEmitBytes = 0L
            var speedBps = 0L
            val buffer = ByteArray(64 * 1024)
            body.byteStream().use { input ->
                FileOutputStream(dest).use { output ->
                    while (true) {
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
                        val now = System.currentTimeMillis()
                        val elapsed = now - lastEmitMs
                        if (elapsed >= PROGRESS_EMIT_INTERVAL_MS) {
                            val deltaBytes = copied - lastEmitBytes
                            speedBps = (deltaBytes * 1000L) / elapsed.coerceAtLeast(1L)
                            lastEmitMs = now
                            lastEmitBytes = copied
                            onProgress(copied, totalBytes, speedBps)
                        }
                    }
                }
            }
            onProgress(copied, totalBytes.takeIf { it > 0L } ?: copied, speedBps)
        }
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

    fun resolveTargetChatId(): Long {
        val configured = prefsStore.uploadTargetChatId.value
        return if (configured != 0L) configured else clientManager.currentSavedMessagesChatId()
    }

    fun resolveTargetChatTitle(): String {
        val targetId = resolveTargetChatId()
        val savedId = clientManager.currentSavedMessagesChatId()
        if (targetId == 0L || targetId == savedId) return "Saved Messages"
        return clientManager.availableChats.value.firstOrNull { it.chatId == targetId }?.title
            ?: "Telegram Chat"
    }

    private fun detectLosslessFormat(format: String?, mimeType: String?): String? {
        val combined = "${format.orEmpty()} ${mimeType.orEmpty()}".uppercase(Locale.ROOT)
        return when {
            combined.contains("FLAC") -> "FLAC"
            combined.contains("ALAC") -> "ALAC"
            combined.contains("WAV") -> "WAV"
            combined.contains("AIFF") -> "AIFF"
            else -> null
        }
    }

    private fun extForFormat(formatLabel: String): String = when (formatLabel) {
        "FLAC" -> "flac"
        "ALAC" -> "m4a"
        "WAV" -> "wav"
        "AIFF" -> "aiff"
        else -> "flac"
    }

    private fun mimeForFormat(formatLabel: String): String = when (formatLabel) {
        "FLAC" -> "audio/flac"
        "ALAC" -> "audio/alac"
        "WAV" -> "audio/wav"
        "AIFF" -> "audio/aiff"
        else -> "audio/flac"
    }

    companion object {
        private const val TAG = "TelegramUploadManager"
        private const val MIN_VALID_AUDIO_BYTES = 64L * 1024L
        private const val UPLOAD_TIMEOUT_MS = 5L * 60L * 1000L
        private const val PROGRESS_EMIT_INTERVAL_MS = 240L
        private val BASE_URL_RE = Regex("<BaseURL>(.*?)</BaseURL>", RegexOption.IGNORE_CASE)
    }
}
