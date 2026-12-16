package com.saurav.pixelmusic.data.telegram

import android.net.Uri
import android.util.LruCache
import com.saurav.pixelmusic.edition.AddonStreamQualityInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.drinkless.tdlib.TdApi
import timber.log.Timber
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

data class TelegramResolvedStream(
    val playableUri: String,
    val formatLabel: String,
    val mimeType: String,
    val fileSize: Long,
    val qualityInfo: AddonStreamQualityInfo
)

@Singleton
class TelegramMusicResolver @Inject constructor(
    private val clientManager: TelegramClientManager,
    private val prefsStore: TelegramPreferencesStore
) {
    private val qualityByUri = LruCache<String, AddonStreamQualityInfo>(128)
    private val qualityByMediaId = LruCache<String, AddonStreamQualityInfo>(128)

    fun isTelegramStreamUri(uri: String?): Boolean =
        !uri.isNullOrBlank() && uri.startsWith("tg://", ignoreCase = true)

    fun getCachedQuality(key: String?): AddonStreamQualityInfo? {
        if (key.isNullOrBlank()) return null
        return qualityByUri.get(key) ?: qualityByMediaId.get(key)
    }

    fun clearRuntimeCaches() {
        qualityByUri.evictAll()
        qualityByMediaId.evictAll()
    }

    suspend fun resolveTrack(
        youtubeId: String,
        title: String,
        artist: String,
        durationSec: Int? = null
    ): TelegramResolvedStream? = withContext(Dispatchers.IO) {
        if (!prefsStore.streamingEnabled.value) return@withContext null
        if (!clientManager.isReady()) return@withContext null
        if (title.isBlank()) return@withContext null

        // 1. Check persistent match cache first to skip search quota & FLOOD_WAIT.
        val cached = prefsStore.getCachedMatch(youtubeId)
        if (cached != null) {
            val refreshed = refreshMessageFile(cached.chatId, cached.messageId)
            val effectiveFileId = refreshed?.first ?: cached.fileId
            val effectiveSize = refreshed?.second?.takeIf { it > 0L } ?: cached.fileSize
            if (effectiveFileId > 0) {
                val resolved = buildResolvedStream(
                    youtubeId = youtubeId,
                    chatId = cached.chatId,
                    messageId = cached.messageId,
                    fileId = effectiveFileId,
                    fileSize = effectiveSize,
                    mimeType = cached.mimeType,
                    formatLabel = cached.formatLabel
                )
                return@withContext resolved
            } else {
                prefsStore.invalidateMatch(youtubeId)
            }
        }

        if (prefsStore.isRecentlyMissed(youtubeId)) {
            return@withContext null
        }

        // 2. Build scoped chat list (selected chats, or Saved Messages by default).
        val selectedChats = prefsStore.selectedChatIds.value.toMutableList()
        if (selectedChats.isEmpty()) {
            val savedId = clientManager.currentSavedMessagesChatId()
            if (savedId != 0L) selectedChats += savedId
        }

        val cleanTitle = normalizeQueryTerm(title)
        val cleanArtist = normalizeQueryTerm(artist.substringBefore(",").substringBefore("&").substringBefore("feat."))
        val queries = buildList {
            if (cleanArtist.isNotBlank()) add("$cleanArtist $cleanTitle")
            if (cleanTitle.isNotBlank()) add(cleanTitle)
        }.distinct()

        var bestCandidate: ScoredCandidate? = null

        for (query in queries) {
            val candidates = mutableListOf<TdApi.Message>()

            // Search each selected chat (audio + document filters)
            for (chatId in selectedChats.take(10)) {
                candidates += searchInChat(chatId, query, TdApi.SearchMessagesFilterAudio())
                candidates += searchInChat(chatId, query, TdApi.SearchMessagesFilterDocument())
            }

            // Optional global search across all user chats/channels
            if (prefsStore.globalSearchEnabled.value) {
                candidates += searchGlobal(query, TdApi.SearchMessagesFilterAudio())
                candidates += searchGlobal(query, TdApi.SearchMessagesFilterDocument())
            }

            for (msg in candidates) {
                val scored = scoreMessage(msg, title, artist, durationSec) ?: continue
                if (bestCandidate == null || scored.score > bestCandidate.score) {
                    bestCandidate = scored
                }
            }

            // Stop early if we already found a strong lossless match
            if (bestCandidate != null && bestCandidate.score >= 85) break
        }

        val winner = bestCandidate
        if (winner == null || winner.score < 35) {
            prefsStore.markMissed(youtubeId)
            return@withContext null
        }

        prefsStore.putCachedMatch(
            youtubeId,
            TelegramCachedMatch(
                chatId = winner.chatId,
                messageId = winner.messageId,
                fileId = winner.fileId,
                fileSize = winner.fileSize,
                mimeType = winner.mimeType,
                formatLabel = winner.formatLabel,
                title = winner.trackTitle,
                performer = winner.performer,
                durationSec = winner.durationSec,
                cachedAtMs = System.currentTimeMillis()
            )
        )

        Timber.tag(TAG).i(
            "Matched Telegram track: ytId=%s format=%s score=%d chatId=%d",
            youtubeId, winner.formatLabel, winner.score, winner.chatId
        )

        buildResolvedStream(
            youtubeId = youtubeId,
            chatId = winner.chatId,
            messageId = winner.messageId,
            fileId = winner.fileId,
            fileSize = winner.fileSize,
            mimeType = winner.mimeType,
            formatLabel = winner.formatLabel
        )
    }

    private suspend fun refreshMessageFile(chatId: Long, messageId: Long): Pair<Int, Long>? {
        val msg = runCatching {
            clientManager.send(TdApi.GetMessage(chatId, messageId), timeoutMs = 8_000L) as? TdApi.Message
        }.getOrNull() ?: return null
        val file = when (val c = msg.content) {
            is TdApi.MessageAudio -> c.audio.audio
            is TdApi.MessageDocument -> c.document.document
            else -> null
        } ?: return null
        val size = file.size.takeIf { it > 0L } ?: file.expectedSize
        return file.id to size
    }

    private suspend fun searchInChat(
        chatId: Long,
        query: String,
        filter: TdApi.SearchMessagesFilter
    ): List<TdApi.Message> {
        return runCatching {
            val res = clientManager.send(
                TdApi.SearchChatMessages(chatId, null, query, null, 0L, 0, 12, filter),
                timeoutMs = 8_000L
            )
            (res as? TdApi.FoundChatMessages)?.messages?.toList().orEmpty()
        }.onFailure {
            Timber.tag(TAG).w("Chat search failed chatId=%d: %s", chatId, it.message)
        }.getOrDefault(emptyList())
    }

    private suspend fun searchGlobal(
        query: String,
        filter: TdApi.SearchMessagesFilter
    ): List<TdApi.Message> {
        return runCatching {
            val res = clientManager.send(
                TdApi.SearchMessages(null, query, "", 15, filter, null, 0, 0),
                timeoutMs = 8_000L
            )
            (res as? TdApi.FoundMessages)?.messages?.toList().orEmpty()
        }.onFailure {
            Timber.tag(TAG).w("Global search failed: %s", it.message)
        }.getOrDefault(emptyList())
    }

    private data class ScoredCandidate(
        val chatId: Long,
        val messageId: Long,
        val fileId: Int,
        val fileSize: Long,
        val mimeType: String,
        val formatLabel: String,
        val trackTitle: String,
        val performer: String,
        val durationSec: Int,
        val score: Int
    )

    private fun scoreMessage(
        msg: TdApi.Message,
        targetTitle: String,
        targetArtist: String,
        targetDurationSec: Int?
    ): ScoredCandidate? {
        val fileName: String
        val mimeType: String
        val file: TdApi.File
        val audioTitle: String
        val performer: String
        val durationSec: Int
        val caption: String

        when (val content = msg.content) {
            is TdApi.MessageAudio -> {
                fileName = content.audio.fileName.orEmpty()
                mimeType = content.audio.mimeType.orEmpty()
                file = content.audio.audio ?: return null
                audioTitle = content.audio.title.orEmpty()
                performer = content.audio.performer.orEmpty()
                durationSec = content.audio.duration
                caption = content.caption?.text.orEmpty()
            }
            is TdApi.MessageDocument -> {
                fileName = content.document.fileName.orEmpty()
                mimeType = content.document.mimeType.orEmpty()
                file = content.document.document ?: return null
                audioTitle = fileName.substringBeforeLast('.')
                performer = ""
                durationSec = 0
                caption = content.caption?.text.orEmpty()
            }
            else -> return null
        }

        val formatLabel = detectAudioFormat(fileName, mimeType) ?: return null
        val fileSize = file.size.takeIf { it > 0L } ?: file.expectedSize
        if (file.id <= 0) return null

        val haystack = "$audioTitle $performer $fileName $caption".lowercase(Locale.ROOT)
        val titleTokens = tokenize(targetTitle)
        val artistTokens = tokenize(targetArtist)

        if (titleTokens.isEmpty()) return null
        val matchedTitleTokens = titleTokens.count { haystack.contains(it) }
        val titleRatio = matchedTitleTokens.toFloat() / titleTokens.size.toFloat()
        if (titleRatio < 0.5f) return null

        var score = (titleRatio * 45f).toInt()

        if (artistTokens.isNotEmpty()) {
            val matchedArtistTokens = artistTokens.count { haystack.contains(it) }
            val artistRatio = matchedArtistTokens.toFloat() / artistTokens.size.toFloat()
            score += (artistRatio * 25f).toInt()
        }

        // Lossless codec preference
        score += when (formatLabel) {
            "FLAC", "ALAC", "WAV", "AIFF" -> 30
            "OPUS", "M4A", "AAC" -> 10
            else -> 5
        }

        // Duration sanity check when available
        if (targetDurationSec != null && targetDurationSec > 0 && durationSec > 0) {
            val diff = abs(durationSec - targetDurationSec)
            when {
                diff <= 5 -> score += 15
                diff <= 10 -> score += 8
                diff > 30 -> score -= 30
            }
        }

        val resolvedMime = mimeType.ifBlank { mimeForFormat(formatLabel) }

        return ScoredCandidate(
            chatId = msg.chatId,
            messageId = msg.id,
            fileId = file.id,
            fileSize = fileSize,
            mimeType = resolvedMime,
            formatLabel = formatLabel,
            trackTitle = audioTitle.ifBlank { fileName },
            performer = performer,
            durationSec = durationSec,
            score = score
        )
    }

    private fun buildResolvedStream(
        youtubeId: String,
        chatId: Long,
        messageId: Long,
        fileId: Int,
        fileSize: Long,
        mimeType: String,
        formatLabel: String
    ): TelegramResolvedStream {
        val uri = Uri.Builder()
            .scheme("tg")
            .authority("stream")
            .appendQueryParameter("chatId", chatId.toString())
            .appendQueryParameter("msgId", messageId.toString())
            .appendQueryParameter("fileId", fileId.toString())
            .appendQueryParameter("size", fileSize.toString())
            .appendQueryParameter("mime", mimeType)
            .build()
            .toString()

        val qualityInfo = AddonStreamQualityInfo(
            format = formatLabel,
            sourceName = "Telegram"
        )
        qualityByUri.put(uri, qualityInfo)
        qualityByMediaId.put(youtubeId, qualityInfo)

        return TelegramResolvedStream(
            playableUri = uri,
            formatLabel = formatLabel,
            mimeType = mimeType,
            fileSize = fileSize,
            qualityInfo = qualityInfo
        )
    }

    private fun detectAudioFormat(fileName: String, mimeType: String): String? {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val mime = mimeType.lowercase(Locale.ROOT)
        return when {
            ext == "flac" || mime.contains("flac") -> "FLAC"
            ext == "alac" || mime.contains("alac") -> "ALAC"
            ext == "wav" || mime.contains("wav") -> "WAV"
            ext == "aiff" || ext == "aif" || mime.contains("aiff") -> "AIFF"
            ext == "m4a" || ext == "mp4" || mime == "audio/mp4" || mime == "audio/aac" -> "M4A"
            ext == "opus" || ext == "ogg" || mime.contains("opus") || mime.contains("ogg") -> "OPUS"
            ext == "mp3" || mime.contains("mpeg") -> "MP3"
            else -> null
        }
    }

    private fun mimeForFormat(formatLabel: String): String = when (formatLabel) {
        "FLAC" -> "audio/flac"
        "ALAC" -> "audio/alac"
        "WAV" -> "audio/wav"
        "AIFF" -> "audio/aiff"
        "M4A" -> "audio/mp4"
        "OPUS" -> "audio/ogg"
        else -> "audio/mpeg"
    }

    private fun normalizeQueryTerm(raw: String): String =
        raw.replace(Regex("\\([^)]*\\)|\\[[^]]*]"), " ")
            .replace(Regex("[^\\p{L}\\p{N}\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun tokenize(raw: String): List<String> =
        normalizeQueryTerm(raw)
            .lowercase(Locale.ROOT)
            .split(' ')
            .filter { it.length >= 2 }
            .distinct()

    companion object {
        private const val TAG = "TelegramMusicResolver"
    }
}
