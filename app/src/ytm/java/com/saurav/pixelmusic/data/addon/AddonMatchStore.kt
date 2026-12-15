package com.saurav.pixelmusic.data.addon

import android.content.Context
import android.content.SharedPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import org.json.JSONObject
import timber.log.Timber
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

sealed interface AddonMatchRecord {
    data class Matched(
        val trackId: String,
        val format: String? = null,
        val bitDepth: Int? = null,
        val sampleRate: Int? = null,
        val sourceName: String? = null,
        val matchedAtMs: Long = System.currentTimeMillis()
    ) : AddonMatchRecord

    data class NoMatch(
        val checkedAtMs: Long = System.currentTimeMillis()
    ) : AddonMatchRecord
}

@Singleton
class AddonMatchStore @Inject constructor(
    @ApplicationContext private val context: Context
) {
    companion object {
        private const val TAG = "AddonMatchStore"
        private const val INDEX_PREFS_NAME = "addon_match_sources_index"
        private const val KEY_SOURCE_KEYS = "source_keys"
        private const val TYPE_MATCH = "match"
        private const val TYPE_NO_MATCH = "no_match"
        // Provider catalogs and matching can recover quickly; do not suppress a track for a full day.
        const val NO_MATCH_RETRY_INTERVAL_MS = 10 * 60 * 1000L
    }

    private val indexPrefs: SharedPreferences by lazy {
        context.getSharedPreferences(INDEX_PREFS_NAME, Context.MODE_PRIVATE)
    }

    private fun prefsNameForSource(sourceStorageKey: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(sourceStorageKey.toByteArray(Charsets.UTF_8))
            .take(12)
            .joinToString("") { "%02x".format(it) }
        return "addon_matches_$digest"
    }

    private fun prefsForSource(sourceStorageKey: String): SharedPreferences =
        context.getSharedPreferences(prefsNameForSource(sourceStorageKey), Context.MODE_PRIVATE)

    private fun registerSourceKey(sourceStorageKey: String) {
        val existing = indexPrefs.getStringSet(KEY_SOURCE_KEYS, emptySet()).orEmpty()
        if (sourceStorageKey !in existing) {
            val updated = existing.toMutableSet().apply { add(sourceStorageKey) }
            indexPrefs.edit().putStringSet(KEY_SOURCE_KEYS, updated).apply()
        }
    }

    fun getMatch(sourceStorageKey: String, youtubeId: String): AddonMatchRecord? {
        val cleanId = cleanYoutubeId(youtubeId)
        if (cleanId.isBlank()) return null
        val raw = prefsForSource(sourceStorageKey).getString(cleanId, null) ?: return null
        return runCatching {
            val json = JSONObject(raw)
            when (json.optString("type")) {
                TYPE_MATCH -> {
                    val trackId = json.optString("trackId").trim()
                    if (trackId.isBlank()) null
                    else AddonMatchRecord.Matched(
                        trackId = trackId,
                        format = json.optString("format").trim().takeIf { it.isNotBlank() },
                        bitDepth = json.optInt("bitDepth", -1).takeIf { it > 0 },
                        sampleRate = json.optInt("sampleRate", -1).takeIf { it > 0 },
                        sourceName = json.optString("sourceName").trim().takeIf { it.isNotBlank() },
                        matchedAtMs = json.optLong("matchedAtMs", 0L)
                    )
                }
                TYPE_NO_MATCH -> AddonMatchRecord.NoMatch(
                    checkedAtMs = json.optLong("checkedAtMs", 0L)
                )
                else -> null
            }
        }.onFailure { err ->
            Timber.tag(TAG).w(err, "Failed to parse stored add-on match for %s", cleanId)
        }.getOrNull()
    }

    fun saveMatch(
        sourceStorageKey: String,
        youtubeId: String,
        match: AddonMatchRecord.Matched
    ) {
        val cleanId = cleanYoutubeId(youtubeId)
        if (cleanId.isBlank() || match.trackId.isBlank()) return
        registerSourceKey(sourceStorageKey)
        val json = JSONObject().apply {
            put("type", TYPE_MATCH)
            put("trackId", match.trackId)
            match.format?.let { put("format", it) }
            match.bitDepth?.let { put("bitDepth", it) }
            match.sampleRate?.let { put("sampleRate", it) }
            match.sourceName?.let { put("sourceName", it) }
            put("matchedAtMs", match.matchedAtMs)
        }
        prefsForSource(sourceStorageKey).edit().putString(cleanId, json.toString()).apply()
    }

    fun saveNoMatch(
        sourceStorageKey: String,
        youtubeId: String,
        checkedAtMs: Long = System.currentTimeMillis()
    ) {
        val cleanId = cleanYoutubeId(youtubeId)
        if (cleanId.isBlank()) return
        registerSourceKey(sourceStorageKey)
        val json = JSONObject().apply {
            put("type", TYPE_NO_MATCH)
            put("checkedAtMs", checkedAtMs)
        }
        prefsForSource(sourceStorageKey).edit().putString(cleanId, json.toString()).apply()
    }

    fun removeMatchesForSource(sourceStorageKey: String) {
        val prefsName = prefsNameForSource(sourceStorageKey)
        runCatching {
            context.getSharedPreferences(prefsName, Context.MODE_PRIVATE).edit().clear().apply()
            context.deleteSharedPreferences(prefsName)
        }.onFailure { err ->
            Timber.tag(TAG).w(err, "Failed to delete add-on match store for %s", sourceStorageKey)
        }
        val existing = indexPrefs.getStringSet(KEY_SOURCE_KEYS, emptySet()).orEmpty()
        if (sourceStorageKey in existing) {
            val updated = existing.toMutableSet().apply { remove(sourceStorageKey) }
            indexPrefs.edit().putStringSet(KEY_SOURCE_KEYS, updated).apply()
        }
    }

    fun clearAll() {
        val existing = indexPrefs.getStringSet(KEY_SOURCE_KEYS, emptySet()).orEmpty().toList()
        existing.forEach { removeMatchesForSource(it) }
        indexPrefs.edit().clear().apply()
    }

    private fun cleanYoutubeId(youtubeId: String): String =
        youtubeId.removePrefix("youtube://").removePrefix("youtube_").trim()
}
