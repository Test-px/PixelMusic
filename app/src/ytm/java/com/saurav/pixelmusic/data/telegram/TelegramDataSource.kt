package com.saurav.pixelmusic.data.telegram

import android.net.Uri
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import org.drinkless.tdlib.TdApi
import timber.log.Timber
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/**
 * Streaming Media3 DataSource backed by TDLib partial file downloads (`tg://stream?...`).
 * Requests chunks on demand from TDLib so playback starts quickly and seeking works inside
 * large lossless FLAC/ALAC files without waiting for the entire file to download first.
 */
@UnstableApi
class TelegramDataSource(
    private val clientManager: TelegramClientManager
) : BaseDataSource(/* isNetwork = */ true) {

    class Factory(
        private val clientManager: TelegramClientManager
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource = TelegramDataSource(clientManager)
    }

    private var currentUri: Uri? = null
    private var fileId: Int = 0
    private var totalFileSize: Long = C.LENGTH_UNSET.toLong()
    private var readPosition: Long = 0L
    private var bytesRemaining: Long = C.LENGTH_UNSET.toLong()
    private var localPath: String? = null
    private var rafPath: String? = null
    private var raf: RandomAccessFile? = null
    private var opened = false
    private var cachedLocalStart: Long = 0L
    private var cachedLocalEnd: Long = 0L
    private var cachedCompleted: Boolean = false
    private var lastPrefetchOffset: Long = -1L

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        val uri = dataSpec.uri
        currentUri = uri

        if (!clientManager.isReady()) {
            throw IOException("Telegram session is not active")
        }

        val chatId = uri.getQueryParameter("chatId")?.toLongOrNull() ?: 0L
        val msgId = uri.getQueryParameter("msgId")?.toLongOrNull() ?: 0L
        val remoteId = uri.getQueryParameter("remoteId").orEmpty()
        var resolvedFileId = uri.getQueryParameter("fileId")?.toIntOrNull() ?: 0
        var resolvedSize = uri.getQueryParameter("size")?.toLongOrNull() ?: 0L

        var tdFile = fetchTdFile(resolvedFileId)?.takeIf(::isUsableTdFile)
        if (tdFile == null && chatId != 0L && msgId != 0L) {
            // Re-resolve fileId from message (loading the chat first if TDLib hasn't opened it yet)
            val refreshed = refreshFileFromMessage(chatId, msgId)?.takeIf(::isUsableTdFile)
            if (refreshed != null) {
                tdFile = refreshed
                resolvedFileId = refreshed.id
            }
        }
        if (tdFile == null && remoteId.isNotBlank()) {
            val remote = fetchRemoteFile(remoteId)?.takeIf(::isUsableTdFile)
            if (remote != null) {
                tdFile = remote
                resolvedFileId = remote.id
            }
        }

        if (tdFile == null || resolvedFileId <= 0) {
            Log.w(TAG, "Telegram file unavailable for chatId=$chatId msgId=$msgId fileId=$resolvedFileId hasRemote=${remoteId.isNotBlank()}")
            throw IOException("Telegram file unavailable for $uri")
        }

        fileId = resolvedFileId
        val tdSize = tdFile.size.takeIf { it > 0L } ?: tdFile.expectedSize
        if (tdSize > 0L) resolvedSize = tdSize
        totalFileSize = if (resolvedSize > 0L) resolvedSize else C.LENGTH_UNSET.toLong()

        readPosition = dataSpec.position
        if (totalFileSize != C.LENGTH_UNSET.toLong() && readPosition > totalFileSize) {
            throw IOException("Requested offset $readPosition beyond file size $totalFileSize")
        }

        bytesRemaining = when {
            dataSpec.length != C.LENGTH_UNSET.toLong() -> dataSpec.length
            totalFileSize != C.LENGTH_UNSET.toLong() -> (totalFileSize - readPosition).coerceAtLeast(0L)
            else -> C.LENGTH_UNSET.toLong()
        }

        cachedLocalStart = 0L
        cachedLocalEnd = 0L
        cachedCompleted = false
        lastPrefetchOffset = -1L
        updateLocalCache(tdFile)

        // Kick off initial chunk download at requested seek offset if not already downloaded
        if (!cachedCompleted && (readPosition < cachedLocalStart || readPosition >= cachedLocalEnd)) {
            requestChunk(readPosition, CHUNK_WINDOW_BYTES)
            lastPrefetchOffset = readPosition
        }

        opened = true
        transferStarted(dataSpec)
        return bytesRemaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT

        val maxToRead = if (bytesRemaining != C.LENGTH_UNSET.toLong()) {
            minOf(length.toLong(), bytesRemaining).toInt()
        } else {
            length
        }

        val cachedAvailable = if (localPath != null && readPosition in cachedLocalStart until cachedLocalEnd) {
            cachedLocalEnd - readPosition
        } else {
            0L
        }
        val available = if (cachedAvailable > 0L) cachedAvailable else waitForBytesAt(readPosition)
        if (available <= 0L) {
            return C.RESULT_END_OF_INPUT
        }

        var fileReader = ensureRafOpen()
        var toRead = minOf(maxToRead.toLong(), available).toInt().coerceAtLeast(1)
        fileReader.seek(readPosition)
        var actuallyRead = fileReader.read(buffer, offset, toRead)
        if (actuallyRead <= 0 && (totalFileSize == C.LENGTH_UNSET.toLong() || readPosition < totalFileSize)) {
            // Disk file wasn't flushed or was evicted; invalidate local range and wait for TDLib bytes.
            cachedCompleted = false
            cachedLocalStart = 0L
            cachedLocalEnd = 0L
            val retryAvailable = waitForBytesAt(readPosition)
            if (retryAvailable <= 0L) {
                return C.RESULT_END_OF_INPUT
            }
            fileReader = ensureRafOpen()
            toRead = minOf(maxToRead.toLong(), retryAvailable).toInt().coerceAtLeast(1)
            fileReader.seek(readPosition)
            actuallyRead = fileReader.read(buffer, offset, toRead)
        }
        if (actuallyRead <= 0) {
            return C.RESULT_END_OF_INPUT
        }

        readPosition += actuallyRead
        if (bytesRemaining != C.LENGTH_UNSET.toLong()) {
            bytesRemaining -= actuallyRead
        }
        bytesTransferred(actuallyRead)

        // Proactively keep the sliding window ahead of the read head without spamming TDLib
        val remainingCached = cachedLocalEnd - readPosition
        if (!cachedCompleted && bytesRemaining != 0L && remainingCached < PREFETCH_TRIGGER_BYTES &&
            (lastPrefetchOffset < 0L || readPosition - lastPrefetchOffset >= PREFETCH_TRIGGER_BYTES)
        ) {
            lastPrefetchOffset = readPosition
            requestChunk(readPosition, CHUNK_WINDOW_BYTES)
        }

        return actuallyRead
    }

    override fun getUri(): Uri? = currentUri

    override fun close() {
        val finishedFileId = fileId
        try {
            raf?.close()
        } catch (_: IOException) {
        } finally {
            raf = null
            rafPath = null
            localPath = null
            currentUri = null
            cachedLocalStart = 0L
            cachedLocalEnd = 0L
            cachedCompleted = false
            lastPrefetchOffset = -1L
            if (opened) {
                opened = false
                transferEnded()
                if (finishedFileId > 0) {
                    clientManager.recordStreamedFile(finishedFileId)
                }
            }
        }
    }

    private fun ensureRafOpen(): RandomAccessFile {
        val path = localPath ?: throw IOException("TDLib local file path is not ready")
        val existing = raf
        if (existing != null && rafPath == path) return existing
        try {
            existing?.close()
        } catch (_: IOException) {
        }
        raf = null
        rafPath = null
        val f = File(path)
        if (!f.exists()) throw IOException("TDLib partial file does not exist yet: $path")
        return RandomAccessFile(f, "r").also {
            raf = it
            rafPath = path
        }
    }

    private fun waitForBytesAt(position: Long): Long {
        val deadline = System.currentTimeMillis() + READ_TIMEOUT_MS
        var requestedForPos = false

        while (System.currentTimeMillis() < deadline) {
            val tdFile = fetchTdFile(fileId)
                ?: throw IOException("Lost TDLib file handle for fileId=$fileId")

            val size = tdFile.size.takeIf { it > 0L } ?: tdFile.expectedSize
            if (size > 0L && totalFileSize == C.LENGTH_UNSET.toLong()) {
                totalFileSize = size
            }
            if (size > 0L && position >= size) {
                return 0L
            }

            updateLocalCache(tdFile)
            val local = tdFile.local
            if (local != null && local.path.isNotBlank()) {
                val available = availableBytesFromLocal(local, position, size)
                if (available > 0L) {
                    return available
                }
            }

            if (!requestedForPos || local?.isDownloadingActive != true) {
                requestChunk(position, CHUNK_WINDOW_BYTES)
                requestedForPos = true
            }

            // Await the next UpdateFile for this fileId (or poll every 350ms)
            runBlocking(Dispatchers.IO) {
                withTimeoutOrNull(350L) {
                    clientManager.fileUpdates
                        .filter { it.id == fileId }
                        .first()
                }
            }
        }

        throw IOException("Timed out waiting for Telegram stream bytes at offset=$position")
    }

    private fun updateLocalCache(tdFile: TdApi.File) {
        val local = tdFile.local ?: return
        if (local.path.isBlank()) return
        localPath = local.path
        val f = File(local.path)
        val diskLen = if (f.exists()) f.length() else 0L
        if (local.isDownloadingCompleted && diskLen > 0L) {
            cachedCompleted = true
            cachedLocalStart = 0L
            cachedLocalEnd = diskLen
        } else {
            cachedCompleted = false
            cachedLocalStart = local.downloadOffset
            val reportedEnd = local.downloadOffset + local.downloadedPrefixSize
            cachedLocalEnd = minOf(reportedEnd, diskLen).coerceAtLeast(cachedLocalStart)
        }
    }

    private fun availableBytesFromLocal(local: TdApi.LocalFile, position: Long, totalSize: Long): Long {
        val f = File(local.path)
        if (!f.exists()) return 0L
        val diskLen = f.length()
        if (diskLen <= position) return 0L
        if (local.isDownloadingCompleted) {
            return (diskLen - position).coerceAtLeast(0L)
        }
        val start = local.downloadOffset
        val end = minOf(start + local.downloadedPrefixSize, diskLen)
        return if (position in start until end) {
            (end - position).coerceAtLeast(0L)
        } else {
            0L
        }
    }

    private fun isUsableTdFile(tdFile: TdApi.File): Boolean {
        if (tdFile.id <= 0) return false
        val local = tdFile.local
        if (local != null) {
            if (local.isDownloadingCompleted && local.path.isNotBlank()) {
                val f = File(local.path)
                if (f.exists() && f.length() > 0L) return true
            }
            if (local.canBeDownloaded) return true
        }
        return !tdFile.remote?.id.isNullOrBlank()
    }

    private fun requestChunk(offset: Long, limit: Long) {
        try {
            runBlocking(Dispatchers.IO) {
                clientManager.downloadSemaphore.withPermit {
                    clientManager.send(
                        TdApi.DownloadFile(fileId, 32, offset, limit, false),
                        timeoutMs = 5_000L
                    )
                }
            }
        } catch (t: Throwable) {
            Timber.tag(TAG).w("DownloadFile request failed fileId=%d offset=%d: %s", fileId, offset, t.message)
        }
    }

    private fun fetchTdFile(id: Int): TdApi.File? {
        if (id <= 0) return null
        return runCatching {
            runBlocking(Dispatchers.IO) {
                clientManager.send(TdApi.GetFile(id), timeoutMs = 5_000L) as? TdApi.File
            }
        }.onFailure { err ->
            Log.w(TAG, "GetFile($id) failed: ${err.message}")
        }.getOrNull()
    }

    private fun fetchRemoteFile(remoteId: String): TdApi.File? {
        if (remoteId.isBlank()) return null
        return runCatching {
            runBlocking(Dispatchers.IO) {
                clientManager.send(TdApi.GetRemoteFile(remoteId, null), timeoutMs = 6_000L) as? TdApi.File
            }
        }.onFailure { err ->
            Log.w(TAG, "GetRemoteFile failed: ${err.message}")
        }.getOrNull()
    }

    private fun refreshFileFromMessage(chatId: Long, msgId: Long): TdApi.File? {
        return runCatching {
            val msg = runBlocking(Dispatchers.IO) {
                runCatching {
                    clientManager.send(TdApi.GetMessage(chatId, msgId), timeoutMs = 5_000L) as? TdApi.Message
                }.getOrNull() ?: if (clientManager.ensureChatLoaded(chatId)) {
                    clientManager.send(TdApi.GetMessage(chatId, msgId), timeoutMs = 6_000L) as? TdApi.Message
                } else {
                    null
                }
            } ?: return null
            when (val c = msg.content) {
                is TdApi.MessageAudio -> c.audio.audio
                is TdApi.MessageDocument -> c.document.document
                else -> null
            }
        }.onFailure { err ->
            Log.w(TAG, "GetMessage(chatId=$chatId, msgId=$msgId) failed: ${err.message}")
        }.getOrNull()
    }

    companion object {
        private const val TAG = "TelegramDataSource"
        private const val CHUNK_WINDOW_BYTES = 2L * 1024L * 1024L // 2 MB sliding chunk
        private const val PREFETCH_TRIGGER_BYTES = 768L * 1024L
        private const val READ_TIMEOUT_MS = 20_000L
    }
}
