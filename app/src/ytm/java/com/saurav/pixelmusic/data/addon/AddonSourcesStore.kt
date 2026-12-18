package com.saurav.pixelmusic.data.addon

import android.content.Context
import android.content.SharedPreferences
import androidx.core.net.toUri
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber
import java.security.MessageDigest
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AddonSourcesStore @Inject constructor(
    @ApplicationContext private val context: Context,
    private val matchStore: AddonMatchStore
) {
    companion object {
        private const val PREFS_NAME = "addon_sources_secure"
        private const val FALLBACK_PREFS_NAME = "addon_sources_fallback"
        private const val KEY_SOURCES_JSON = "sources_json"
        const val BUILTIN_MONOCHROME_STORAGE_KEY = "builtin::monochrome"
        const val BUILTIN_TELEGRAM_STORAGE_KEY = "builtin::telegram"
        const val TELEGRAM_SOURCE_ID = "telegram-cloud"
        const val MUZO_DATA_API_SOURCE_ID = "muzo-data-api"
        const val MUZO_DATA_API_STORAGE_KEY = "direct::muzo-data-api"
        const val MUZO_DATA_API_ROOT_URL = "https://data.kouzu.in"

        private fun normalizedHost(rootUrl: String): String {
            return runCatching {
                val uri = rootUrl.toUri()
                val host = uri.host?.lowercase(Locale.US).orEmpty()
                val port = if (uri.port != -1) ":${uri.port}" else ""
                "$host$port"
            }.getOrDefault("")
        }

        private fun canonicalIdentityKey(source: AddonSource): String {
            if (source.storageKey == BUILTIN_TELEGRAM_STORAGE_KEY ||
                source.id.equals(TELEGRAM_SOURCE_ID, ignoreCase = true)
            ) {
                return BUILTIN_TELEGRAM_STORAGE_KEY
            }
            if (source.storageKey == BUILTIN_MONOCHROME_STORAGE_KEY ||
                source.id.equals("monochrome-tracks", ignoreCase = true)
            ) {
                return BUILTIN_MONOCHROME_STORAGE_KEY
            }
            if (source.id.equals(MUZO_DATA_API_SOURCE_ID, ignoreCase = true)) {
                return MUZO_DATA_API_STORAGE_KEY
            }
            val host = normalizedHost(source.rootUrl)
            return "${source.id.lowercase(Locale.US)}::$host"
        }

        private fun createBuiltInMonochromeSource(enabled: Boolean = true) = AddonSource(
            storageKey = BUILTIN_MONOCHROME_STORAGE_KEY,
            id = "monochrome-tracks",
            name = "Monochrome",
            version = "Built-in",
            resources = listOf("FLAC", "CD lossless"),
            rootUrl = "https://tracks.monochrome.st",
            enabled = enabled,
            isBuiltIn = true
        )

        private fun createBuiltInTelegramSource(enabled: Boolean = true) = AddonSource(
            storageKey = BUILTIN_TELEGRAM_STORAGE_KEY,
            id = TELEGRAM_SOURCE_ID,
            name = "Telegram",
            version = "Built-in",
            resources = listOf("FLAC", "ALAC", "Cloud Library"),
            rootUrl = "tg://cloud",
            enabled = enabled,
            isBuiltIn = true
        )

        fun computeStorageKey(manifestId: String, rootUrl: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(rootUrl.toByteArray(Charsets.UTF_8))
                .take(8)
                .joinToString("") { "%02x".format(it) }
            return "$manifestId::$digest"
        }

        fun maskUrlForDisplay(rootUrl: String): String {
            return runCatching {
                val uri = rootUrl.toUri()
                val scheme = uri.scheme ?: "https"
                val host = uri.host ?: return@runCatching "••••"
                val port = if (uri.port != -1) ":${uri.port}" else ""
                val hasExtra = !uri.path.isNullOrBlank() && uri.path != "/" || !uri.query.isNullOrBlank()
                if (hasExtra) "$scheme://$host$port/••••" else "$scheme://$host$port"
            }.getOrDefault("••••")
        }
    }

    @Suppress("DEPRECATION")
    private val prefs: SharedPreferences by lazy {
        runCatching {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                context,
                PREFS_NAME,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        }.getOrElse { error ->
            Timber.e(error, "Failed to open EncryptedSharedPreferences for AddonSources; falling back to private prefs")
            context.getSharedPreferences(FALLBACK_PREFS_NAME, Context.MODE_PRIVATE)
        }
    }

    private val _sourcesFlow = MutableStateFlow(loadSources())
    val sourcesFlow: StateFlow<List<AddonSource>> = _sourcesFlow.asStateFlow()

    @Synchronized
    fun getSources(): List<AddonSource> = _sourcesFlow.value

    @Synchronized
    fun getEnabledSources(): List<AddonSource> = _sourcesFlow.value.filter { it.enabled }

    @Synchronized
    fun getEnabledAddonSources(): List<AddonSource> =
        _sourcesFlow.value.filter { it.enabled && it.storageKey != BUILTIN_TELEGRAM_STORAGE_KEY }

    @Synchronized
    fun addOrUpdateSource(manifest: AddonManifest, rootUrl: String): AddSourceOutcome {
        val storageKey = computeStorageKey(manifest.id, rootUrl)
        val existing = _sourcesFlow.value.toMutableList()

        val exactIndex = existing.indexOfFirst {
            !it.isBuiltIn && (it.storageKey == storageKey || it.rootUrl.equals(rootUrl, ignoreCase = true))
        }
        if (exactIndex >= 0) {
            return AddSourceOutcome(
                source = existing[exactIndex],
                status = AddSourceStatus.ALREADY_ADDED
            )
        }

        val incomingHost = normalizedHost(rootUrl)
        val sameAddonIndex = existing.indexOfFirst {
            !it.isBuiltIn &&
                !it.id.equals(MUZO_DATA_API_SOURCE_ID, ignoreCase = true) &&
                it.id.equals(manifest.id, ignoreCase = true) &&
                normalizedHost(it.rootUrl) == incomingHost &&
                incomingHost.isNotBlank()
        }

        val entry = AddonSource(
            storageKey = storageKey,
            id = manifest.id,
            name = manifest.name,
            version = manifest.version,
            resources = manifest.resources,
            rootUrl = rootUrl,
            defaultSettings = manifest.defaultSettings,
            enabled = if (sameAddonIndex >= 0) existing[sameAddonIndex].enabled else true,
            addedAtMs = if (sameAddonIndex >= 0) existing[sameAddonIndex].addedAtMs else System.currentTimeMillis()
        )
        val status = if (sameAddonIndex >= 0) {
            val oldKey = existing[sameAddonIndex].storageKey
            existing[sameAddonIndex] = entry
            if (oldKey != entry.storageKey) {
                matchStore.removeMatchesForSource(oldKey)
            }
            AddSourceStatus.UPDATED
        } else {
            existing.add(entry)
            AddSourceStatus.ADDED
        }
        persistSources(existing)
        return AddSourceOutcome(source = entry, status = status)
    }

    @Synchronized
    fun addOrUpdateMuzoApiKey(apiKey: String, detail: String? = null): AddSourceOutcome {
        val trimmedKey = apiKey.trim()
        val existing = _sourcesFlow.value.toMutableList()
        val existingIndex = existing.indexOfFirst {
            it.storageKey == MUZO_DATA_API_STORAGE_KEY ||
                it.id.equals(MUZO_DATA_API_SOURCE_ID, ignoreCase = true)
        }
        if (existingIndex >= 0 && existing[existingIndex].defaultSettings["apiKey"] == trimmedKey) {
            return AddSourceOutcome(
                source = existing[existingIndex],
                status = AddSourceStatus.ALREADY_ADDED,
                detail = detail
            )
        }

        val entry = AddonSource(
            storageKey = MUZO_DATA_API_STORAGE_KEY,
            id = MUZO_DATA_API_SOURCE_ID,
            name = "Muzo Data",
            version = "API",
            resources = listOf("FLAC", "Direct API"),
            rootUrl = MUZO_DATA_API_ROOT_URL,
            defaultSettings = mapOf("apiKey" to trimmedKey),
            enabled = if (existingIndex >= 0) existing[existingIndex].enabled else true,
            addedAtMs = if (existingIndex >= 0) existing[existingIndex].addedAtMs else System.currentTimeMillis(),
            isBuiltIn = false
        )
        val status = if (existingIndex >= 0) {
            existing[existingIndex] = entry
            AddSourceStatus.UPDATED
        } else {
            existing.add(entry)
            AddSourceStatus.ADDED
        }
        persistSources(existing)
        return AddSourceOutcome(source = entry, status = status, detail = detail)
    }

    @Synchronized
    fun setSourceEnabled(storageKey: String, enabled: Boolean) {
        val updated = _sourcesFlow.value.map {
            if (it.storageKey == storageKey) it.copy(enabled = enabled) else it
        }
        persistSources(updated)
    }

    @Synchronized
    fun moveSourceUp(storageKey: String) {
        val current = _sourcesFlow.value.toMutableList()
        val index = current.indexOfFirst { it.storageKey == storageKey }
        if (index <= 0) return
        val item = current.removeAt(index)
        current.add(index - 1, item)
        persistSources(current)
    }

    @Synchronized
    fun moveSourceDown(storageKey: String) {
        val current = _sourcesFlow.value.toMutableList()
        val index = current.indexOfFirst { it.storageKey == storageKey }
        if (index < 0 || index >= current.lastIndex) return
        val item = current.removeAt(index)
        current.add(index + 1, item)
        persistSources(current)
    }

    @Synchronized
    fun reorderSources(orderedStorageKeys: List<String>) {
        if (orderedStorageKeys.isEmpty()) return
        val current = _sourcesFlow.value
        val byKey = current.associateBy { it.storageKey }
        val orderedSet = orderedStorageKeys.toSet()
        val reorderedSubset = orderedStorageKeys.mapNotNull { byKey[it] }
        if (reorderedSubset.size <= 1) return

        val result = ArrayList<AddonSource>(current.size)
        var subsetIdx = 0
        for (item in current) {
            if (item.storageKey in orderedSet) {
                result.add(reorderedSubset[subsetIdx++])
            } else {
                result.add(item)
            }
        }
        persistSources(result)
    }

    @Synchronized
    fun removeSource(storageKey: String) {
        if (storageKey == BUILTIN_MONOCHROME_STORAGE_KEY ||
            storageKey == BUILTIN_TELEGRAM_STORAGE_KEY
        ) return
        val updated = _sourcesFlow.value.filterNot { it.storageKey == storageKey }
        persistSources(updated)
        matchStore.removeMatchesForSource(storageKey)
    }

    @Synchronized
    fun clear() {
        val existingKeys = _sourcesFlow.value.map { it.storageKey }
        prefs.edit().remove(KEY_SOURCES_JSON).apply()
        _sourcesFlow.value = listOf(
            createBuiltInTelegramSource(),
            createBuiltInMonochromeSource()
        )
        existingKeys.forEach { matchStore.removeMatchesForSource(it) }
        matchStore.clearAll()
    }

    private fun persistSources(sources: List<AddonSource>) {
        val array = JSONArray()
        sources.forEach { source ->
            val obj = JSONObject().apply {
                put("storageKey", source.storageKey)
                put("id", source.id)
                put("name", source.name)
                put("version", source.version)
                put("resources", JSONArray(source.resources))
                put("rootUrl", source.rootUrl)
                if (source.defaultSettings.isNotEmpty()) {
                    put("defaultSettings", JSONObject(source.defaultSettings))
                }
                put("enabled", source.enabled)
                put("addedAtMs", source.addedAtMs)
            }
            array.put(obj)
        }
        prefs.edit().putString(KEY_SOURCES_JSON, array.toString()).apply()
        _sourcesFlow.value = sources
    }

    private fun loadSources(): List<AddonSource> {
        val raw = prefs.getString(KEY_SOURCES_JSON, null)
        val saved = if (raw.isNullOrBlank()) emptyList() else runCatching {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val id = obj.optString("id").trim()
                    val rootUrl = obj.optString("rootUrl").trim()
                    if (id.isBlank() || rootUrl.isBlank()) continue
                    val resourcesArr = obj.optJSONArray("resources")
                    val resources = buildList {
                        if (resourcesArr != null) {
                            for (r in 0 until resourcesArr.length()) {
                                val res = resourcesArr.optString(r).trim()
                                if (res.isNotBlank()) add(res)
                            }
                        }
                    }
                    val storageKey = obj.optString("storageKey").takeIf { it.isNotBlank() }
                        ?: computeStorageKey(id, rootUrl)
                    val settingsObj = obj.optJSONObject("defaultSettings")
                    val defaultSettings = buildMap {
                        if (settingsObj != null) {
                            val keys = settingsObj.keys()
                            while (keys.hasNext()) {
                                val k = keys.next()
                                val v = settingsObj.optString(k).trim()
                                if (k.isNotBlank() && v.isNotBlank()) put(k, v)
                            }
                        }
                    }
                    add(
                        AddonSource(
                            storageKey = storageKey,
                            id = id,
                            name = obj.optString("name").ifBlank { id },
                            version = obj.optString("version").ifBlank { "1.0.0" },
                            resources = resources,
                            rootUrl = rootUrl,
                            defaultSettings = defaultSettings,
                            enabled = obj.optBoolean("enabled", true),
                            addedAtMs = obj.optLong("addedAtMs", System.currentTimeMillis())
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
        val hasSavedTelegram = saved.any {
            it.storageKey == BUILTIN_TELEGRAM_STORAGE_KEY ||
                it.id.equals(TELEGRAM_SOURCE_ID, ignoreCase = true)
        }
        val hasSavedMonochrome = saved.any {
            it.storageKey == BUILTIN_MONOCHROME_STORAGE_KEY ||
                it.id.equals("monochrome-tracks", ignoreCase = true)
        }
        val deduped = LinkedHashMap<String, AddonSource>()
        if (!hasSavedTelegram) {
            deduped[BUILTIN_TELEGRAM_STORAGE_KEY] = createBuiltInTelegramSource(enabled = true)
        }
        if (!hasSavedMonochrome) {
            deduped[BUILTIN_MONOCHROME_STORAGE_KEY] = createBuiltInMonochromeSource(enabled = true)
        }
        var removedDuplicates = false
        for (item in saved) {
            val normalized = when {
                item.storageKey == BUILTIN_TELEGRAM_STORAGE_KEY ||
                    item.id.equals(TELEGRAM_SOURCE_ID, ignoreCase = true) ->
                    createBuiltInTelegramSource(enabled = item.enabled)
                item.storageKey == BUILTIN_MONOCHROME_STORAGE_KEY ||
                    item.id.equals("monochrome-tracks", ignoreCase = true) ->
                    createBuiltInMonochromeSource(enabled = item.enabled)
                else -> item
            }
            val identityKey = canonicalIdentityKey(normalized)
            val prev = deduped[identityKey]
            if (prev == null) {
                deduped[identityKey] = normalized
            } else {
                removedDuplicates = true
                // Keep the enabled entry if the earlier duplicate was disabled
                if (!prev.enabled && normalized.enabled) {
                    deduped[identityKey] = normalized
                }
            }
        }
        val result = deduped.values.toList()
        if (removedDuplicates) {
            runCatching {
                val array = JSONArray()
                result.forEach { source ->
                    val obj = JSONObject().apply {
                        put("storageKey", source.storageKey)
                        put("id", source.id)
                        put("name", source.name)
                        put("version", source.version)
                        put("resources", JSONArray(source.resources))
                        put("rootUrl", source.rootUrl)
                        if (source.defaultSettings.isNotEmpty()) {
                            put("defaultSettings", JSONObject(source.defaultSettings))
                        }
                        put("enabled", source.enabled)
                        put("addedAtMs", source.addedAtMs)
                    }
                    array.put(obj)
                }
                prefs.edit().putString(KEY_SOURCES_JSON, array.toString()).apply()
            }
        }
        return result
    }
}
