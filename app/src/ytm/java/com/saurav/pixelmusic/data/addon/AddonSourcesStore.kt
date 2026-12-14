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
        private const val BUILTIN_MONOCHROME_STORAGE_KEY = "builtin::monochrome"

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
    fun addOrUpdateSource(manifest: AddonManifest, rootUrl: String): AddonSource {
        val storageKey = computeStorageKey(manifest.id, rootUrl)
        val existing = _sourcesFlow.value.toMutableList()
        val existingIndex = existing.indexOfFirst { it.storageKey == storageKey || it.rootUrl == rootUrl }
        val entry = AddonSource(
            storageKey = storageKey,
            id = manifest.id,
            name = manifest.name,
            version = manifest.version,
            resources = manifest.resources,
            rootUrl = rootUrl,
            defaultSettings = manifest.defaultSettings,
            enabled = if (existingIndex >= 0) existing[existingIndex].enabled else true,
            addedAtMs = if (existingIndex >= 0) existing[existingIndex].addedAtMs else System.currentTimeMillis()
        )
        if (existingIndex >= 0) {
            existing[existingIndex] = entry
        } else {
            existing.add(entry)
        }
        persistSources(existing)
        return entry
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
    fun removeSource(storageKey: String) {
        if (storageKey == BUILTIN_MONOCHROME_STORAGE_KEY) return
        val updated = _sourcesFlow.value.filterNot { it.storageKey == storageKey }
        persistSources(updated)
        matchStore.removeMatchesForSource(storageKey)
    }

    @Synchronized
    fun clear() {
        val existingKeys = _sourcesFlow.value.map { it.storageKey }
        prefs.edit().remove(KEY_SOURCES_JSON).apply()
        _sourcesFlow.value = listOf(createBuiltInMonochromeSource())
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
        val hasSavedBuiltIn = saved.any { it.storageKey == BUILTIN_MONOCHROME_STORAGE_KEY }
        return buildList {
            if (!hasSavedBuiltIn) {
                add(createBuiltInMonochromeSource(enabled = true))
            }
            for (item in saved) {
                if (item.storageKey == BUILTIN_MONOCHROME_STORAGE_KEY) {
                    add(createBuiltInMonochromeSource(enabled = item.enabled))
                } else {
                    add(item)
                }
            }
        }
    }
}
