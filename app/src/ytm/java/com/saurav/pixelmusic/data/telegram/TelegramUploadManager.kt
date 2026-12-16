package com.saurav.pixelmusic.data.telegram

import android.content.Context
import android.net.Uri
import com.saurav.pixelmusic.data.addon.AddonStreamResult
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
    val sourceName: String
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
    private val prefsStore: TelegramPreferencesStore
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
        addonStream: AddonStreamResult
    ) {
        if (youtubeId.isBlank() || title.isBlank()) return
        if (!clientManager.isReady()) return
        if (!prefsStore.suggestUploadEnabled.value && !prefsStore.autoUploadEnabled.value) return
        if (youtubeId in uploadedIds) return

        val formatLabel = detectLosslessFormat(addonStream.format, addonStream.mimeType) ?: return
        val downloadUrl = resolveDirectDownloadUrl(addonStream) ?: return

        if (musicResolver.isTrackInLocalIndex(youtubeId, title, artist, (durationMs / 1000L).toInt().takeIf { it > 0 })) {
            return
        }

        val candidate = TelegramBackupCandidate(
            youtubeId = youtubeId,
            title = title.trim(),
            artist = artist.trim().ifBlank { "Unknown Artist" },
            album = album.trim(),
            durationSec = (durationMs / 1000L).toInt().coerceAtLeast(0),
            downloadUrl = downloadUrl,
            headers = addonStream.headers,
            formatLabel = formatLabel,
            mimeType = addonStream.mimeType?.takeIf { it.isNotBlank() } ?: mimeForFormat(formatLabel),
            sourceName = addonStream.sourceName
        )

        if (prefsStore.autoUploadEnabled.value) {
            if (_uiState.value !is TelegramUploadUiState.Downloading &&
                _uiState.value !is TelegramUploadUiState.Uploading
            ) {
                startUpload(candidate)
            }
            return
        }

        if (youtubeId in dismissedIds) return

        // Don't interrupt an active download/upload for another song.
        val current = _uiState.value
        if (current is TelegramUploadUiState.Downloading || current is TelegramUploadUiState.Uploading) {
            return
        }

        _uiState.value = TelegramUploadUiState.Suggested(
            candidate = candidate,
            targetChatTitle = resolveTargetChatTitle()
        )
    }

    fun dismissSuggestion() {
        val current = _uiState.value
        if (current is TelegramUploadUiState.Suggested) {
            dismissedIds.add(current.candidate.youtubeId)
        }
        if (current !is TelegramUploadUiState.Downloading && current !is TelegramUploadUiState.Uploading) {
            _uiState.value = TelegramUploadUiState.Idle
        }
    }

    fun startUpload(candidate: TelegramBackupCandidate) {
        scope.launch {
            uploadMutex.withLock {
                performUpload(candidate)
            }
        }
    }

    private suspend fun performUpload(candidate: TelegramBackupCandidate) = withContext(Dispatchers.IO) {
        if (!clientManager.isReady()) {
            _uiState.value = TelegramUploadUiState.Error(candidate, "Telegram is not connected")
            return@withContext
        }
        if (clientManager.isFloodLimited()) {
            _uiState.value = TelegramUploadUiState.Error(
                candidate,
                "Rate limited by Telegram (${clientManager.floodWaitRemainingSec()}s)"
            )
            return@withContext
        }

        val targetChatId = resolveTargetChatId()
        if (targetChatId == 0L) {
            _uiState.value = TelegramUploadUiState.Error(candidate, "No Telegram upload chat selected")
            return@withContext
        }
        val targetTitle = resolveTargetChatTitle()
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
            // Step 1: Download lossless audio from the active add-on URL
            _uiState.value = TelegramUploadUiState.Downloading(candidate, 0f)
            downloadStreamToFile(candidate, tempFile) { progress ->
                _uiState.value = TelegramUploadUiState.Downloading(candidate, progress)
            }

            if (!tempFile.isFile || tempFile.length() < MIN_VALID_AUDIO_BYTES) {
                throw IllegalStateException("Downloaded audio file was empty or incomplete")
            }

            // Step 2: Send to Telegram via TDLib InputMessageAudio
            _uiState.value = TelegramUploadUiState.Uploading(candidate, 0f, targetTitle)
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
            val totalSize = tempFile.length().coerceAtLeast(1L)

            val progressJob = if (pendingFileId > 0) {
                scope.launch {
                    clientManager.fileUpdates.collect { file ->
                        if (file.id == pendingFileId) {
                            val uploaded = file.remote?.uploadedSize ?: 0L
                            val expected = file.size.takeIf { it > 0L } ?: totalSize
                            val frac = (uploaded.toFloat() / expected.toFloat()).coerceIn(0f, 0.99f)
                            _uiState.value = TelegramUploadUiState.Uploading(candidate, frac, targetTitle)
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
            _uiState.value = TelegramUploadUiState.Completed(candidate, targetTitle)
            delay(3_200L)
            if ((_uiState.value as? TelegramUploadUiState.Completed)?.candidate?.youtubeId == candidate.youtubeId) {
                _uiState.value = TelegramUploadUiState.Idle
            }
        } catch (e: Exception) {
            Timber.tag(TAG).w(e, "Telegram lossless backup failed for %s", candidate.title)
            _uiState.value = TelegramUploadUiState.Error(
                candidate,
                e.message ?: "Upload failed"
            )
        } finally {
            runCatching { if (tempFile.exists()) tempFile.delete() }
        }
    }

    private fun downloadStreamToFile(
        candidate: TelegramBackupCandidate,
        dest: File,
        onProgress: (Float) -> Unit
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
                        if (totalBytes > 0L) {
                            onProgress((copied.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f))
                        }
                    }
                }
            }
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
        private val BASE_URL_RE = Regex("<BaseURL>(.*?)</BaseURL>", RegexOption.IGNORE_CASE)
    }
}
