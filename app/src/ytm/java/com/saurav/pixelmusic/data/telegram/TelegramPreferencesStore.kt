package com.saurav.pixelmusic.data.telegram

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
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
    val cachedAtMs: Long
)

@Singleton
class TelegramPreferencesStore @Inject constructor(
    @ApplicationContext context: Context
) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val cachePrefs = context.getSharedPreferences(CACHE_PREFS_NAME, Context.MODE_PRIVATE)

    private val _streamingEnabled = MutableStateFlow(prefs.getBoolean(KEY_STREAMING_ENABLED, true))
    val streamingEnabled: StateFlow<Boolean> = _streamingEnabled.asStateFlow()

    private val _globalSearchEnabled = MutableStateFlow(prefs.getBoolean(KEY_GLOBAL_SEARCH, false))
    val globalSearchEnabled: StateFlow<Boolean> = _globalSearchEnabled.asStateFlow()

    private val _selectedChatIds = MutableStateFlow(readSelectedChatIds())
    val selectedChatIds: StateFlow<Set<Long>> = _selectedChatIds.asStateFlow()

    private val _installedTdlibVersion = MutableStateFlow(prefs.getString(KEY_TDLIB_VERSION, "") ?: "")
    val installedTdlibVersion: StateFlow<String> = _installedTdlibVersion.asStateFlow()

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

    fun setInstalledTdlibVersion(version: String) {
        prefs.edit().putString(KEY_TDLIB_VERSION, version).apply()
        _installedTdlibVersion.value = version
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
                cachedAtMs = obj.optLong("cachedAtMs", 0L)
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
        private const val KEY_TDLIB_VERSION = "tdlib_installed_version"
        private const val MISS_TTL_MS = 12L * 60L * 60L * 1000L
    }
}
