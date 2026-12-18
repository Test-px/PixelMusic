package com.saurav.pixelmusic.data.telegram

import android.net.Uri
import android.util.LruCache
import com.saurav.pixelmusic.edition.AddonStreamQualityInfo
import com.saurav.pixelmusic.utils.extractArtistsFromTitle
import com.saurav.pixelmusic.utils.splitArtistsByDelimiters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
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
    val qualityInfo: AddonStreamQualityInfo,
    val sourceChatId: Long = 0L,
    val sourceMessageId: Long = 0L,
    val sourceFileId: Int = 0
)

@Singleton
class TelegramMusicResolver @Inject constructor(
    private val clientManager: TelegramClientManager,
    private val prefsStore: TelegramPreferencesStore,
    private val userPreferencesRepository: com.saurav.pixelmusic.data.preferences.UserPreferencesRepository
) {
    @Volatile
    private var activeCharDelimiters: List<String> =
        com.saurav.pixelmusic.data.preferences.UserPreferencesRepository.DEFAULT_ARTIST_DELIMITERS

    @Volatile
    private var activeWordDelimiters: List<String> =
        com.saurav.pixelmusic.data.preferences.UserPreferencesRepository.DEFAULT_ARTIST_WORD_DELIMITERS

    private suspend fun refreshActiveDelimiters() {
        runCatching {
            activeCharDelimiters = userPreferencesRepository.artistDelimitersFlow.first()
            activeWordDelimiters = userPreferencesRepository.artistWordDelimitersFlow.first()
        }
    }
    private val qualityByUri = LruCache<String, AddonStreamQualityInfo>(128)
    private val qualityByMediaId = LruCache<String, AddonStreamQualityInfo>(128)

    fun isTelegramStreamUri(uri: String?): Boolean =
        !uri.isNullOrBlank() && uri.startsWith("tg://", ignoreCase = true)

    fun getCachedQuality(key: String?): AddonStreamQualityInfo? {
        if (key.isNullOrBlank()) return null
        return qualityByUri.get(key) ?: qualityByMediaId.get(key)
    }

    fun evictCachedQuality(key: String?) {
        if (key.isNullOrBlank()) return
        val cleanId = key.removePrefix("youtube://").removePrefix("youtube_")
        qualityByMediaId.remove(key)
        qualityByMediaId.remove(cleanId)
        qualityByUri.remove(key)
    }

    fun clearRuntimeCaches() {
        qualityByUri.evictAll()
        qualityByMediaId.evictAll()
    }

    /**
     * Zero-API-call check for whether a track already exists in the persistent match cache
     * or local synced Telegram channel index.
     */
    fun isTrackInLocalIndex(
        youtubeId: String,
        title: String,
        artist: String,
        durationSec: Int? = null
    ): Boolean {
        if (youtubeId.isNotBlank() && prefsStore.getCachedMatch(youtubeId) != null) return true
        val indexed = prefsStore.getIndexedTracks()
        if (indexed.isEmpty() || title.isBlank()) return false
        for (track in indexed) {
            val scored = scoreFields(
                chatId = track.chatId,
                messageId = track.messageId,
                fileId = track.fileId,
                fileSize = track.fileSize,
                fileName = track.fileName,
                mimeType = track.mimeType,
                audioTitle = track.title,
                performer = track.performer,
                durationSec = track.durationSec,
                caption = track.caption,
                targetTitle = title,
                targetArtist = artist,
                targetDurationSec = durationSec
            ) ?: continue
            if (scored.score >= 45) return true
        }
        return false
    }

    /**
     * Syncs audio/lossless messages from the user's selected channels (or Saved Messages) in
     * paginated batches (limit = 100 with pacing delays, matching PixelPlay's anti-FLOOD_WAIT sync)
     * into a local index so playback matching makes zero Telegram search API calls.
     */
    suspend fun syncSelectedChannels(
        maxPagesPerChat: Int = 5,
        onProgress: ((Int) -> Unit)? = null
    ): Result<Int> = withContext(Dispatchers.IO) {
        if (!clientManager.isReady()) {
            return@withContext Result.failure(IllegalStateException("Telegram is not connected"))
        }
        if (clientManager.isFloodLimited()) {
            return@withContext Result.failure(
                IllegalStateException("Rate limited by Telegram. Try again in ${clientManager.floodWaitRemainingSec()}s.")
            )
        }

        val targetChats = prefsStore.selectedChatIds.value.toMutableList()
        if (targetChats.isEmpty()) {
            val savedId = clientManager.currentSavedMessagesChatId()
            if (savedId != 0L) targetChats += savedId
        }

        val collected = mutableListOf<TelegramIndexedTrack>()

        for (chatId in targetChats.take(15)) {
            if (clientManager.isFloodLimited()) break
            for (filter in listOf(TdApi.SearchMessagesFilterAudio(), TdApi.SearchMessagesFilterDocument())) {
                var fromMessageId = 0L
                repeat(maxPagesPerChat) {
                    if (clientManager.isFloodLimited()) return@repeat
                    val res = runCatching {
                        clientManager.send(
                            TdApi.SearchChatMessages(chatId, null, "", null, fromMessageId, 0, 100, filter),
                            timeoutMs = 12_000L
                        ) as? TdApi.FoundChatMessages
                    }.getOrNull() ?: return@repeat

                    val msgs = res.messages ?: return@repeat
                    if (msgs.isEmpty()) return@repeat

                    for (msg in msgs) {
                        extractIndexedTrack(msg)?.let { collected += it }
                    }
                    onProgress?.invoke(collected.size)

                    val nextId = res.nextFromMessageId
                    if (nextId == 0L || nextId == fromMessageId) return@repeat
                    fromMessageId = nextId
                    delay(250L)
                }
            }
        }

        prefsStore.saveIndexedTracks(collected)
        prefsStore.clearMatchCache()
        Result.success(prefsStore.indexedTrackCount.value)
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

        // 1. Check persistent match cache first, verifying the TDLib file is actually reachable.
        val cached = prefsStore.getCachedMatch(youtubeId)
        if (cached != null) {
            val verified = verifyOrResolveFile(
                chatId = cached.chatId,
                messageId = cached.messageId,
                fileId = cached.fileId,
                remoteId = cached.remoteId
            )
            if (verified != null && verified.fileId > 0) {
                val effectiveSize = verified.fileSize.takeIf { it > 0L } ?: cached.fileSize
                val effectiveRemoteId = verified.remoteId.ifBlank { cached.remoteId }
                if (verified.fileId != cached.fileId || effectiveRemoteId != cached.remoteId) {
                    prefsStore.putCachedMatch(
                        youtubeId,
                        cached.copy(
                            fileId = verified.fileId,
                            fileSize = effectiveSize,
                            remoteId = effectiveRemoteId
                        )
                    )
                }
                return@withContext buildResolvedStream(
                    youtubeId = youtubeId,
                    chatId = cached.chatId,
                    messageId = cached.messageId,
                    fileId = verified.fileId,
                    fileSize = effectiveSize,
                    mimeType = cached.mimeType,
                    formatLabel = cached.formatLabel,
                    remoteId = effectiveRemoteId
                )
            } else {
                Timber.tag(TAG).w(
                    "Invalidating unreachable cached Telegram match for %s (chatId=%d msgId=%d fileId=%d)",
                    youtubeId, cached.chatId, cached.messageId, cached.fileId
                )
                prefsStore.invalidateMatch(youtubeId)
            }
        }

        // 2. Search local synced channel index first (zero Telegram API search calls!).
        val indexed = prefsStore.getIndexedTracks()
        if (indexed.isNotEmpty()) {
            var localBest: ScoredCandidate? = null
            for (track in indexed) {
                val scored = scoreFields(
                    chatId = track.chatId,
                    messageId = track.messageId,
                    fileId = track.fileId,
                    fileSize = track.fileSize,
                    fileName = track.fileName,
                    mimeType = track.mimeType,
                    audioTitle = track.title,
                    performer = track.performer,
                    durationSec = track.durationSec,
                    caption = track.caption,
                    targetTitle = title,
                    targetArtist = artist,
                    targetDurationSec = durationSec,
                    remoteId = track.remoteId
                ) ?: continue
                if (localBest == null || scored.score > localBest.score) {
                    localBest = scored
                }
            }
            if (localBest != null && localBest.score >= 45) {
                val verified = verifyOrResolveFile(
                    chatId = localBest.chatId,
                    messageId = localBest.messageId,
                    fileId = localBest.fileId,
                    remoteId = localBest.remoteId
                )
                if (verified != null && verified.fileId > 0) {
                    val finalSize = verified.fileSize.takeIf { it > 0L } ?: localBest.fileSize
                    val finalRemoteId = verified.remoteId.ifBlank { localBest.remoteId }
                    return@withContext cacheAndBuild(
                        youtubeId,
                        localBest.copy(
                            fileId = verified.fileId,
                            fileSize = finalSize,
                            remoteId = finalRemoteId
                        )
                    )
                } else {
                    Timber.tag(TAG).w(
                        "Skipping unreachable indexed Telegram track for %s (chatId=%d msgId=%d fileId=%d)",
                        youtubeId, localBest.chatId, localBest.messageId, localBest.fileId
                    )
                }
            }
        }

        // 3. Respect FLOOD_WAIT cooldown & 12h miss cache before issuing live Telegram search.
        if (clientManager.isFloodLimited() || prefsStore.isRecentlyMissed(youtubeId)) {
            return@withContext null
        }

        val selectedChats = prefsStore.selectedChatIds.value.toMutableList()
        if (selectedChats.isEmpty()) {
            val savedId = clientManager.currentSavedMessagesChatId()
            if (savedId != 0L) selectedChats += savedId
        }

        refreshActiveDelimiters()
        val (delimTitle, _) = title.extractArtistsFromTitle(
            activeCharDelimiters,
            activeWordDelimiters
        )
        val primaryArtist = artist.splitArtistsByDelimiters(
            activeCharDelimiters,
            activeWordDelimiters
        ).firstOrNull()?.takeIf { it.isNotBlank() } ?: artist
        val cleanTitle = normalizeQueryTerm(delimTitle.ifBlank { title })
        val cleanArtist = normalizeQueryTerm(primaryArtist)
        val queries = buildList {
            if (cleanArtist.isNotBlank()) add("$cleanArtist $cleanTitle")
            if (cleanTitle.isNotBlank()) add(cleanTitle)
        }.distinct()

        var bestCandidate: ScoredCandidate? = null
        var searchCompletedNormally = false

        withTimeoutOrNull(LIVE_SEARCH_BUDGET_MS) {
            for (query in queries) {
                if (clientManager.isFloodLimited()) break
                val candidates = coroutineScope {
                    val jobs = buildList {
                        for (chatId in selectedChats.take(10)) {
                            add(async { searchInChat(chatId, query, TdApi.SearchMessagesFilterAudio()) })
                            add(async { searchInChat(chatId, query, TdApi.SearchMessagesFilterDocument()) })
                        }
                        if (prefsStore.globalSearchEnabled.value && !clientManager.isFloodLimited()) {
                            add(async { searchGlobal(query, TdApi.SearchMessagesFilterAudio()) })
                            add(async { searchGlobal(query, TdApi.SearchMessagesFilterDocument()) })
                        }
                    }
                    jobs.awaitAll().flatten()
                }

                for (msg in candidates) {
                    val scored = scoreMessage(msg, title, artist, durationSec) ?: continue
                    val currentBest = bestCandidate
                    if (currentBest == null || scored.score > currentBest.score) {
                        bestCandidate = scored
                    }
                }

                if ((bestCandidate?.score ?: 0) >= 85) break
            }
            searchCompletedNormally = true
        }

        val winner = bestCandidate
        if (winner == null || winner.score < 65) {
            // Only cache a 12h miss when search actually finished (not on cold-start timeout)
            if (searchCompletedNormally) {
                prefsStore.markMissed(youtubeId)
            }
            return@withContext null
        }

        cacheAndBuild(youtubeId, winner)
    }

    private fun cacheAndBuild(youtubeId: String, winner: ScoredCandidate): TelegramResolvedStream {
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
                cachedAtMs = System.currentTimeMillis(),
                remoteId = winner.remoteId
            )
        )
        Timber.tag(TAG).i(
            "Matched Telegram track: ytId=%s format=%s score=%d chatId=%d",
            youtubeId, winner.formatLabel, winner.score, winner.chatId
        )
        return buildResolvedStream(
            youtubeId = youtubeId,
            chatId = winner.chatId,
            messageId = winner.messageId,
            fileId = winner.fileId,
            fileSize = winner.fileSize,
            mimeType = winner.mimeType,
            formatLabel = winner.formatLabel,
            remoteId = winner.remoteId
        )
    }

    private fun extractIndexedTrack(msg: TdApi.Message): TelegramIndexedTrack? {
        return when (val content = msg.content) {
            is TdApi.MessageAudio -> {
                val file = content.audio.audio ?: return null
                val fileName = content.audio.fileName.orEmpty()
                val mimeType = content.audio.mimeType.orEmpty()
                val formatLabel = detectAudioFormat(fileName, mimeType) ?: return null
                TelegramIndexedTrack(
                    chatId = msg.chatId,
                    messageId = msg.id,
                    fileId = file.id,
                    fileSize = file.size.takeIf { it > 0L } ?: file.expectedSize,
                    title = content.audio.title.orEmpty(),
                    performer = content.audio.performer.orEmpty(),
                    fileName = fileName,
                    caption = content.caption?.text.orEmpty(),
                    mimeType = mimeType.ifBlank { mimeForFormat(formatLabel) },
                    formatLabel = formatLabel,
                    durationSec = content.audio.duration,
                    remoteId = file.remote?.id.orEmpty()
                )
            }
            is TdApi.MessageDocument -> {
                val file = content.document.document ?: return null
                val fileName = content.document.fileName.orEmpty()
                val mimeType = content.document.mimeType.orEmpty()
                val formatLabel = detectAudioFormat(fileName, mimeType) ?: return null
                TelegramIndexedTrack(
                    chatId = msg.chatId,
                    messageId = msg.id,
                    fileId = file.id,
                    fileSize = file.size.takeIf { it > 0L } ?: file.expectedSize,
                    title = fileName.substringBeforeLast('.'),
                    performer = "",
                    fileName = fileName,
                    caption = content.caption?.text.orEmpty(),
                    mimeType = mimeType.ifBlank { mimeForFormat(formatLabel) },
                    formatLabel = formatLabel,
                    durationSec = 0,
                    remoteId = file.remote?.id.orEmpty()
                )
            }
            else -> null
        }
    }

    private data class VerifiedTdFile(
        val fileId: Int,
        val fileSize: Long,
        val remoteId: String
    )

    private suspend fun refreshMessageFile(chatId: Long, messageId: Long): VerifiedTdFile? {
        if (chatId == 0L || messageId == 0L) return null
        var msg = runCatching {
            clientManager.send(TdApi.GetMessage(chatId, messageId), timeoutMs = 2_500L) as? TdApi.Message
        }.getOrNull()
        if (msg == null && clientManager.ensureChatLoaded(chatId)) {
            msg = runCatching {
                clientManager.send(TdApi.GetMessage(chatId, messageId), timeoutMs = 3_500L) as? TdApi.Message
            }.getOrNull()
        }
        val file = when (val c = msg?.content) {
            is TdApi.MessageAudio -> c.audio.audio
            is TdApi.MessageDocument -> c.document.document
            else -> null
        } ?: return null
        val size = file.size.takeIf { it > 0L } ?: file.expectedSize
        return VerifiedTdFile(file.id, size, file.remote?.id.orEmpty())
    }

    private suspend fun verifyOrResolveFile(
        chatId: Long,
        messageId: Long,
        fileId: Int,
        remoteId: String
    ): VerifiedTdFile? {
        refreshMessageFile(chatId, messageId)?.let { return it }

        if (fileId > 0) {
            val tdFile = runCatching {
                clientManager.send(TdApi.GetFile(fileId), timeoutMs = 2_500L) as? TdApi.File
            }.getOrNull()
            if (tdFile != null && tdFile.id > 0 && isTdFilePlayable(tdFile)) {
                val size = tdFile.size.takeIf { it > 0L } ?: tdFile.expectedSize
                return VerifiedTdFile(tdFile.id, size, tdFile.remote?.id.orEmpty())
            }
        }

        if (remoteId.isNotBlank()) {
            val remoteFile = runCatching {
                clientManager.send(TdApi.GetRemoteFile(remoteId, null), timeoutMs = 3_000L) as? TdApi.File
            }.getOrNull()
            if (remoteFile != null && remoteFile.id > 0 && isTdFilePlayable(remoteFile)) {
                val size = remoteFile.size.takeIf { it > 0L } ?: remoteFile.expectedSize
                return VerifiedTdFile(remoteFile.id, size, remoteFile.remote?.id.orEmpty())
            }
        }

        return null
    }

    private fun isTdFilePlayable(file: TdApi.File): Boolean {
        val local = file.local
        if (local != null) {
            if (local.isDownloadingCompleted && local.path.isNotBlank()) return true
            if (local.canBeDownloaded) return true
        }
        return !file.remote?.id.isNullOrBlank()
    }

    private suspend fun searchInChat(
        chatId: Long,
        query: String,
        filter: TdApi.SearchMessagesFilter
    ): List<TdApi.Message> {
        return runCatching {
            val res = clientManager.send(
                TdApi.SearchChatMessages(chatId, null, query, null, 0L, 0, 12, filter),
                timeoutMs = 3_000L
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
                timeoutMs = 3_000L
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
        val score: Int,
        val remoteId: String = ""
    )

    private fun scoreMessage(
        msg: TdApi.Message,
        targetTitle: String,
        targetArtist: String,
        targetDurationSec: Int?
    ): ScoredCandidate? {
        val track = extractIndexedTrack(msg) ?: return null
        return scoreFields(
            chatId = track.chatId,
            messageId = track.messageId,
            fileId = track.fileId,
            fileSize = track.fileSize,
            fileName = track.fileName,
            mimeType = track.mimeType,
            audioTitle = track.title,
            performer = track.performer,
            durationSec = track.durationSec,
            caption = track.caption,
            targetTitle = targetTitle,
            targetArtist = targetArtist,
            targetDurationSec = targetDurationSec,
            remoteId = track.remoteId
        )
    }

    private fun scoreFields(
        chatId: Long,
        messageId: Long,
        fileId: Int,
        fileSize: Long,
        fileName: String,
        mimeType: String,
        audioTitle: String,
        performer: String,
        durationSec: Int,
        caption: String,
        targetTitle: String,
        targetArtist: String,
        targetDurationSec: Int?,
        remoteId: String = ""
    ): ScoredCandidate? {
        val formatLabel = detectAudioFormat(fileName, mimeType) ?: return null
        if (fileId <= 0) return null

        // Reject clear duration mismatches upfront so unrelated songs sharing a common word
        // (e.g. "Mere Jeevan Saathi" vs "Mere Mehboob") are never selected as matches.
        if (targetDurationSec != null && targetDurationSec > 0 && durationSec > 0) {
            val diff = abs(durationSec - targetDurationSec)
            if (diff > 8) return null
        }

        val haystackTokens = tokenize("$audioTitle $performer $fileName $caption").toSet()
        val (cleanedTargetTitle, _) = targetTitle.extractArtistsFromTitle(
            activeCharDelimiters,
            activeWordDelimiters
        )
        val titleTokens = tokenize(cleanedTargetTitle.ifBlank { targetTitle })
        val splitArtists = targetArtist.splitArtistsByDelimiters(
            activeCharDelimiters,
            activeWordDelimiters
        )
        val artistTokens = if (splitArtists.isNotEmpty()) {
            splitArtists.flatMap { tokenize(it) }.distinct()
        } else {
            tokenize(targetArtist)
        }

        if (titleTokens.isEmpty()) return null
        val matchedTitleTokens = titleTokens.count { haystackTokens.contains(it) }
        val titleRatio = matchedTitleTokens.toFloat() / titleTokens.size.toFloat()
        val minTitleRatio = if (titleTokens.size <= 1) 1.0f else 0.75f
        if (titleRatio < minTitleRatio) return null

        var artistRatio = 0f
        if (artistTokens.isNotEmpty()) {
            val matchedArtistTokens = artistTokens.count { haystackTokens.contains(it) }
            artistRatio = matchedArtistTokens.toFloat() / artistTokens.size.toFloat()
        }
        if (artistTokens.isNotEmpty() && artistRatio <= 0f && titleRatio < 1.0f) return null

        var score = (titleRatio * 45f).toInt()
        if (artistTokens.isNotEmpty()) {
            score += (artistRatio * 25f).toInt()
        }

        score += when (formatLabel) {
            "FLAC", "ALAC", "WAV", "AIFF" -> 30
            "OPUS", "M4A", "AAC" -> 10
            else -> 5
        }

        if (targetDurationSec != null && targetDurationSec > 0 && durationSec > 0) {
            val diff = abs(durationSec - targetDurationSec)
            when {
                diff <= 3 -> score += 15
                diff <= 8 -> score += 8
            }
        }

        val resolvedMime = mimeType.ifBlank { mimeForFormat(formatLabel) }

        return ScoredCandidate(
            chatId = chatId,
            messageId = messageId,
            fileId = fileId,
            fileSize = fileSize,
            mimeType = resolvedMime,
            formatLabel = formatLabel,
            trackTitle = audioTitle.ifBlank { fileName },
            performer = performer,
            durationSec = durationSec,
            score = score,
            remoteId = remoteId
        )
    }

    private fun buildResolvedStream(
        youtubeId: String,
        chatId: Long,
        messageId: Long,
        fileId: Int,
        fileSize: Long,
        mimeType: String,
        formatLabel: String,
        remoteId: String = ""
    ): TelegramResolvedStream {
        val uriBuilder = Uri.Builder()
            .scheme("tg")
            .authority("stream")
            .appendQueryParameter("chatId", chatId.toString())
            .appendQueryParameter("msgId", messageId.toString())
            .appendQueryParameter("fileId", fileId.toString())
            .appendQueryParameter("size", fileSize.toString())
            .appendQueryParameter("mime", mimeType)
        if (remoteId.isNotBlank()) {
            uriBuilder.appendQueryParameter("remoteId", remoteId)
        }
        val uri = uriBuilder.build().toString()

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
            qualityInfo = qualityInfo,
            sourceChatId = chatId,
            sourceMessageId = messageId,
            sourceFileId = fileId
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
        private const val LIVE_SEARCH_BUDGET_MS = 4_500L
    }
}
