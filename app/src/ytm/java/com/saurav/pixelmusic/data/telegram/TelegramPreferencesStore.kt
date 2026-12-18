package com.saurav.pixelmusic.data.telegram

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

data class TelegramCachedMatch(
    val chatId: Long,
    val messageId: Long,
    val fileId: Int,
    val fileSize: Long,
    val mimeType: String,
    val formatLabel: String,
    val title: String,
    val performer: String,
    val durationSec: Int,
    val cachedAtMs: Long,
    val remoteId: String = ""
)

data class TelegramIndexedTrack(
    val chatId: Long,
    val messageId: Long,
    val fileId: Int,
    val fileSize: Long,
    val title: String,
    val performer: String,
    val fileName: String,
    val caption: String,
    val mimeType: String,
    val formatLabel: String,
    val durationSec: Int,
    val remoteId: String = ""
)

@Singleton
class TelegramPreferencesStore @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val cachePrefs = context.getSharedPreferences(CACHE_PREFS_NAME, Context.MODE_PRIVATE)
    private val indexFile: File get() = File(context.filesDir, "tdlib_channel_index.json")

    private val _streamingEnabled = MutableStateFlow(prefs.getBoolean(KEY_STREAMING_ENABLED, true))
    val streamingEnabled: StateFlow<Boolean> = _streamingEnabled.asStateFlow()

    private val _globalSearchEnabled = MutableStateFlow(prefs.getBoolean(KEY_GLOBAL_SEARCH, false))
    val globalSearchEnabled: StateFlow<Boolean> = _globalSearchEnabled.asStateFlow()

    private val _selectedChatIds = MutableStateFlow(readSelectedChatIds())
    val selectedChatIds: StateFlow<Set<Long>> = _selectedChatIds.asStateFlow()

    private val _uploadTargetChatId = MutableStateFlow(prefs.getLong(KEY_UPLOAD_TARGET_CHAT, 0L))
    val uploadTargetChatId: StateFlow<Long> = _uploadTargetChatId.asStateFlow()

    private val _suggestUploadEnabled = MutableStateFlow(prefs.getBoolean(KEY_SUGGEST_UPLOAD, true))
    val suggestUploadEnabled: StateFlow<Boolean> = _suggestUploadEnabled.asStateFlow()

    private val _autoUploadEnabled = MutableStateFlow(prefs.getBoolean(KEY_AUTO_UPLOAD, false))
    val autoUploadEnabled: StateFlow<Boolean> = _autoUploadEnabled.asStateFlow()

    private val _contributeToCommunityChannel = MutableStateFlow(
        prefs.getBoolean(KEY_CONTRIBUTE_COMMUNITY, true)
    )
    val contributeToCommunityChannel: StateFlow<Boolean> = _contributeToCommunityChannel.asStateFlow()

    private val _installedTdlibVersion = MutableStateFlow(prefs.getString(KEY_TDLIB_VERSION, "") ?: "")
    val installedTdlibVersion: StateFlow<String> = _installedTdlibVersion.asStateFlow()

    @Volatile
    private var cachedIndex: List<TelegramIndexedTrack>? = null

    private val _indexedTrackCount = MutableStateFlow(prefs.getInt(KEY_INDEXED_COUNT, 0))
    val indexedTrackCount: StateFlow<Int> = _indexedTrackCount.asStateFlow()

    fun setStreamingEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_STREAMING_ENABLED, enabled).apply()
        _streamingEnabled.value = enabled
    }

    fun setGlobalSearchEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_GLOBAL_SEARCH, enabled).apply()
        _globalSearchEnabled.value = enabled
    }

    fun toggleChatSelected(chatId: Long) {
        val updated = _selectedChatIds.value.toMutableSet()
        if (!updated.add(chatId)) {
            updated.remove(chatId)
        }
        setSelectedChatIds(updated)
    }

    fun setSelectedChatIds(ids: Set<Long>) {
        val arr = JSONArray()
        ids.forEach { arr.put(it) }
        prefs.edit().putString(KEY_SELECTED_CHATS, arr.toString()).apply()
        _selectedChatIds.value = ids
    }

    fun setUploadTargetChatId(chatId: Long) {
        prefs.edit().putLong(KEY_UPLOAD_TARGET_CHAT, chatId).apply()
        _uploadTargetChatId.value = chatId
    }

    fun setSuggestUploadEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SUGGEST_UPLOAD, enabled).apply()
        _suggestUploadEnabled.value = enabled
    }

    fun setAutoUploadEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_UPLOAD, enabled).apply()
        _autoUploadEnabled.value = enabled
    }

    fun setContributeToCommunityChannel(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_CONTRIBUTE_COMMUNITY, enabled).apply()
        _contributeToCommunityChannel.value = enabled
    }

    fun setInstalledTdlibVersion(version: String) {
        prefs.edit().putString(KEY_TDLIB_VERSION, version).apply()
        _installedTdlibVersion.value = version
    }

    @Synchronized
    fun getIndexedTracks(): List<TelegramIndexedTrack> {
        cachedIndex?.let { return it }
        if (!indexFile.isFile) {
            cachedIndex = emptyList()
            return emptyList()
        }
        val parsed = runCatching {
            val arr = JSONArray(indexFile.readText(Charsets.UTF_8))
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        TelegramIndexedTrack(
                            chatId = o.getLong("c"),
                            messageId = o.getLong("m"),
                            fileId = o.getInt("f"),
                            fileSize = o.optLong("s", 0L),
                            title = o.optString("t", ""),
                            performer = o.optString("p", ""),
                            fileName = o.optString("n", ""),
                            caption = o.optString("cap", ""),
                            mimeType = o.optString("mt", "audio/flac"),
                            formatLabel = o.optString("fl", "FLAC"),
                            durationSec = o.optInt("d", 0),
                            remoteId = o.optString("rid", "")
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
        cachedIndex = parsed
        _indexedTrackCount.value = parsed.size
        return parsed
    }

    @Synchronized
    fun saveIndexedTracks(tracks: List<TelegramIndexedTrack>) {
        val deduped = tracks.distinctBy { it.chatId to it.messageId }
        val arr = JSONArray()
        for (t in deduped) {
            arr.put(
                JSONObject().apply {
                    put("c", t.chatId)
                    put("m", t.messageId)
                    put("f", t.fileId)
                    put("s", t.fileSize)
                    put("t", t.title)
                    put("p", t.performer)
                    put("n", t.fileName)
                    put("cap", t.caption)
                    put("mt", t.mimeType)
                    put("fl", t.formatLabel)
                    put("d", t.durationSec)
                    if (t.remoteId.isNotBlank()) put("rid", t.remoteId)
                }
            )
        }
        runCatching { indexFile.writeText(arr.toString(), Charsets.UTF_8) }
        cachedIndex = deduped
        prefs.edit().putInt(KEY_INDEXED_COUNT, deduped.size).apply()
        _indexedTrackCount.value = deduped.size
    }

    @Synchronized
    fun addIndexedTrack(track: TelegramIndexedTrack) {
        val current = getIndexedTracks().toMutableList()
        current.removeAll { it.chatId == track.chatId && it.messageId == track.messageId }
        current.add(0, track)
        saveIndexedTracks(current)
    }

    @Synchronized
    fun clearIndexedTracks() {
        runCatching { if (indexFile.exists()) indexFile.delete() }
        cachedIndex = emptyList()
        prefs.edit().putInt(KEY_INDEXED_COUNT, 0).apply()
        _indexedTrackCount.value = 0
    }

    fun getCachedMatch(youtubeId: String): TelegramCachedMatch? {
        val raw = cachePrefs.getString("m_$youtubeId", null) ?: return null
        return runCatching {
            val obj = JSONObject(raw)
            TelegramCachedMatch(
                chatId = obj.getLong("chatId"),
                messageId = obj.getLong("messageId"),
                fileId = obj.getInt("fileId"),
                fileSize = obj.optLong("fileSize", 0L),
                mimeType = obj.optString("mimeType", "audio/flac"),
                formatLabel = obj.optString("formatLabel", "FLAC"),
                title = obj.optString("title", ""),
                performer = obj.optString("performer", ""),
                durationSec = obj.optInt("durationSec", 0),
                cachedAtMs = obj.optLong("cachedAtMs", 0L),
                remoteId = obj.optString("remoteId", "")
            )
        }.getOrNull()
    }

    fun putCachedMatch(youtubeId: String, match: TelegramCachedMatch) {
        val obj = JSONObject().apply {
            put("chatId", match.chatId)
            put("messageId", match.messageId)
            put("fileId", match.fileId)
            put("fileSize", match.fileSize)
            put("mimeType", match.mimeType)
            put("formatLabel", match.formatLabel)
            put("title", match.title)
            put("performer", match.performer)
            put("durationSec", match.durationSec)
            put("cachedAtMs", match.cachedAtMs)
            if (match.remoteId.isNotBlank()) put("remoteId", match.remoteId)
        }
        cachePrefs.edit()
            .putString("m_$youtubeId", obj.toString())
            .remove("miss_$youtubeId")
            .apply()
    }

    fun isRecentlyMissed(youtubeId: String): Boolean {
        val missedAt = cachePrefs.getLong("miss_$youtubeId", 0L)
        if (missedAt <= 0L) return false
        return (System.currentTimeMillis() - missedAt) < MISS_TTL_MS
    }

    fun markMissed(youtubeId: String) {
        cachePrefs.edit().putLong("miss_$youtubeId", System.currentTimeMillis()).apply()
    }

    fun invalidateMatch(youtubeId: String) {
        cachePrefs.edit()
            .remove("m_$youtubeId")
            .remove("miss_$youtubeId")
            .apply()
    }

    fun clearMatchCache() {
        cachePrefs.edit().clear().apply()
    }

    private fun readSelectedChatIds(): Set<Long> {
        val raw = prefs.getString(KEY_SELECTED_CHATS, null) ?: return emptySet()
        return runCatching {
            val arr = JSONArray(raw)
            buildSet {
                for (i in 0 until arr.length()) {
                    add(arr.getLong(i))
                }
            }
        }.getOrDefault(emptySet())
    }

    companion object {
        private const val PREFS_NAME = "telegram_streaming_prefs"
        private const val CACHE_PREFS_NAME = "telegram_match_cache"
        private const val KEY_STREAMING_ENABLED = "streaming_enabled"
        private const val KEY_GLOBAL_SEARCH = "global_search_enabled"
        private const val KEY_SELECTED_CHATS = "selected_chat_ids"
        private const val KEY_UPLOAD_TARGET_CHAT = "upload_target_chat_id"
        private const val KEY_SUGGEST_UPLOAD = "suggest_upload_enabled"
        private const val KEY_AUTO_UPLOAD = "auto_upload_enabled"
        private const val KEY_CONTRIBUTE_COMMUNITY = "contribute_community_lossless"
        private const val KEY_TDLIB_VERSION = "tdlib_installed_version"
        const val COMMUNITY_BOT_USERNAME = "PixelMusicAppBot"
        const val COMMUNITY_LOSSLESS_CHANNEL_ID = -1005952472796L
        private const val KEY_INDEXED_COUNT = "indexed_track_count"
        private const val MISS_TTL_MS = 12L * 60L * 60L * 1000L
    }
}
