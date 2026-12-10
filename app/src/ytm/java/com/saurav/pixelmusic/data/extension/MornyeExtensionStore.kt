package com.saurav.pixelmusic.data.extension

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MornyeExtensionStore @Inject constructor(
    @ApplicationContext private val context: Context
) {
    companion object {
        private const val PREFS_NAME = "mornye_extensions_secure"
        private const val FALLBACK_PREFS_NAME = "mornye_extensions_fallback"
        private const val KEY_EXTENSIONS_JSON = "extensions_json"
        private const val KEY_PRIORITY_ORDER = "unified_priority_order_json"
        private const val KEY_REPOSITORIES_JSON = "saved_repositories_json"
        private const val KEY_SETTINGS_PREFIX = "ext_settings_"
        private const val KEY_KV_PREFIX = "ext_kv_"
        private const val DIR_EXTENSIONS = "mornye_extensions"

        fun addonKey(storageKey: String): String = "addon::$storageKey"
        fun extensionKey(extId: String): String = "ext::$extId"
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
            Timber.e(error, "Failed to open EncryptedSharedPreferences for Mornye extensions; using private prefs")
            context.getSharedPreferences(FALLBACK_PREFS_NAME, Context.MODE_PRIVATE)
        }
    }

    private val extensionsRootDir: File by lazy {
        File(context.filesDir, DIR_EXTENSIONS).apply { mkdirs() }
    }

    private val _extensionsFlow = MutableStateFlow(loadExtensions())
    val extensionsFlow: StateFlow<List<InstalledMornyeExtension>> = _extensionsFlow.asStateFlow()

    private val _priorityOrderFlow = MutableStateFlow(loadPriorityOrder())
    val priorityOrderFlow: StateFlow<List<String>> = _priorityOrderFlow.asStateFlow()

    private val _savedRepositoriesFlow = MutableStateFlow(loadSavedRepositories())
    val savedRepositoriesFlow: StateFlow<List<SavedExtensionRepository>> = _savedRepositoriesFlow.asStateFlow()

    @Synchronized
    fun getSavedRepositories(): List<SavedExtensionRepository> = _savedRepositoriesFlow.value

    @Synchronized
    fun saveRepository(url: String, title: String) {
        val cleanUrl = url.trim()
        if (cleanUrl.isBlank()) return
        val current = _savedRepositoriesFlow.value.toMutableList()
        val existingIdx = current.indexOfFirst { it.url.equals(cleanUrl, ignoreCase = true) }
        val entry = SavedExtensionRepository(
            url = cleanUrl,
            title = title.ifBlank { "Extension Repository" },
            addedAtMs = if (existingIdx >= 0) current[existingIdx].addedAtMs else System.currentTimeMillis()
        )
        if (existingIdx >= 0) current[existingIdx] = entry else current.add(entry)
        persistSavedRepositories(current)
    }

    @Synchronized
    fun removeRepository(url: String) {
        val updated = _savedRepositoriesFlow.value.filterNot { it.url.equals(url, ignoreCase = true) }
        persistSavedRepositories(updated)
    }

    fun getSandboxDir(extId: String): File =
        File(extensionDir(extId), "sandbox").apply { mkdirs() }

    fun getIconFile(extId: String): File? =
        File(extensionDir(extId), "icon.png").takeIf { it.exists() && it.length() > 0L }

    @Synchronized
    fun getExtensions(): List<InstalledMornyeExtension> = _extensionsFlow.value

    @Synchronized
    fun getEnabledExtensions(): List<InstalledMornyeExtension> = _extensionsFlow.value.filter { it.enabled }

    @Synchronized
    fun getExtension(extId: String): InstalledMornyeExtension? =
        _extensionsFlow.value.firstOrNull { it.id == extId }

    fun getIndexJs(extId: String): String? = runCatching {
        val file = File(extensionDir(extId), "index.js")
        if (file.exists()) file.readText(Charsets.UTF_8) else null
    }.getOrNull()

    @Synchronized
    fun saveExtension(
        manifestJson: String,
        manifest: MornyeManifest,
        indexJs: String,
        iconBytes: ByteArray?,
        sourceUrl: String
    ): InstalledMornyeExtension {
        val dir = extensionDir(manifest.name).apply { mkdirs() }
        File(dir, "manifest.json").writeText(manifestJson, Charsets.UTF_8)
        File(dir, "index.js").writeText(indexJs, Charsets.UTF_8)
        if (iconBytes != null && iconBytes.isNotEmpty()) {
            File(dir, "icon.png").writeBytes(iconBytes)
        }

        val current = _extensionsFlow.value.toMutableList()
        val existingIdx = current.indexOfFirst { it.id == manifest.name }
        val existing = if (existingIdx >= 0) current[existingIdx] else null
        val defaultQuality = manifest.qualityOptions.firstOrNull()?.id

        val installed = InstalledMornyeExtension(
            id = manifest.name,
            manifest = manifest,
            sourceUrl = sourceUrl,
            enabled = existing?.enabled ?: true,
            selectedQualityId = existing?.selectedQualityId ?: defaultQuality,
            addedAtMs = existing?.addedAtMs ?: System.currentTimeMillis()
        )
        if (existingIdx >= 0) {
            current[existingIdx] = installed
        } else {
            current.add(installed)
        }
        persistExtensions(current)
        appendKeyToPriorityIfMissing(extensionKey(manifest.name))
        return installed
    }

    @Synchronized
    fun setExtensionEnabled(extId: String, enabled: Boolean) {
        val updated = _extensionsFlow.value.map {
            if (it.id == extId) it.copy(enabled = enabled) else it
        }
        persistExtensions(updated)
    }

    @Synchronized
    fun setSelectedQuality(extId: String, qualityId: String?) {
        val updated = _extensionsFlow.value.map {
            if (it.id == extId) it.copy(selectedQualityId = qualityId) else it
        }
        persistExtensions(updated)
    }

    @Synchronized
    fun removeExtension(extId: String) {
        val updated = _extensionsFlow.value.filterNot { it.id == extId }
        persistExtensions(updated)
        runCatching { extensionDir(extId).deleteRecursively() }
        prefs.edit()
            .remove(KEY_SETTINGS_PREFIX + extId)
            .remove(KEY_KV_PREFIX + extId)
            .apply()
        removeKeyFromPriority(extensionKey(extId))
    }

    @Synchronized
    fun getExtensionSettings(extId: String): Map<String, Any?> {
        val ext = getExtension(extId)
        val raw = prefs.getString(KEY_SETTINGS_PREFIX + extId, null)
        val stored = if (!raw.isNullOrBlank()) {
            runCatching { JSONObject(raw) }.getOrNull()
        } else null

        val result = linkedMapOf<String, Any?>()
        ext?.manifest?.settings?.forEach { def ->
            val rawVal = if (stored != null && stored.has(def.key)) {
                stored.opt(def.key)
            } else {
                def.defaultValue
            }
            if (rawVal != null && rawVal != JSONObject.NULL) {
                result[def.key] = when (def.type) {
                    ExtensionSettingType.BOOLEAN -> rawVal.toString().toBooleanStrictOrNull() ?: false
                    ExtensionSettingType.NUMBER -> {
                        val str = rawVal.toString()
                        str.toLongOrNull() ?: str.toDoubleOrNull() ?: 0
                    }
                    else -> rawVal.toString()
                }
            }
        }
        if (stored != null) {
            val keys = stored.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                if (!result.containsKey(k)) {
                    result[k] = stored.opt(k)
                }
            }
        }
        return result
    }

    @Synchronized
    fun saveExtensionSettings(extId: String, values: Map<String, Any?>) {
        val obj = JSONObject()
        values.forEach { (k, v) ->
            if (v != null) obj.put(k, v)
        }
        prefs.edit().putString(KEY_SETTINGS_PREFIX + extId, obj.toString()).apply()
    }

    // Per-extension isolated KV storage
    @Synchronized
    fun getKvValue(extId: String, key: String): String? {
        val obj = loadKvObject(extId)
        return if (obj.has(key) && !obj.isNull(key)) obj.optString(key) else null
    }

    @Synchronized
    fun setKvValue(extId: String, key: String, value: String) {
        val obj = loadKvObject(extId)
        obj.put(key, value)
        prefs.edit().putString(KEY_KV_PREFIX + extId, obj.toString()).apply()
    }

    @Synchronized
    fun removeKvValue(extId: String, key: String) {
        val obj = loadKvObject(extId)
        obj.remove(key)
        prefs.edit().putString(KEY_KV_PREFIX + extId, obj.toString()).apply()
    }

    @Synchronized
    fun clearKv(extId: String) {
        prefs.edit().remove(KEY_KV_PREFIX + extId).apply()
    }

    @Synchronized
    fun getKvKeys(extId: String): List<String> {
        val obj = loadKvObject(extId)
        return buildList {
            val keys = obj.keys()
            while (keys.hasNext()) add(keys.next())
        }
    }

    private fun loadKvObject(extId: String): JSONObject {
        val raw = prefs.getString(KEY_KV_PREFIX + extId, null) ?: return JSONObject()
        return runCatching { JSONObject(raw) }.getOrElse { JSONObject() }
    }

    // Shared unified priority order across Add-ons and Extensions
    @Synchronized
    fun getPriorityOrder(): List<String> = _priorityOrderFlow.value

    @Synchronized
    fun appendKeyToPriorityIfMissing(key: String) {
        val current = _priorityOrderFlow.value.toMutableList()
        if (key !in current) {
            current.add(key)
            persistPriorityOrder(current)
        }
    }

    @Synchronized
    fun removeKeyFromPriority(key: String) {
        val current = _priorityOrderFlow.value.filterNot { it == key }
        persistPriorityOrder(current)
    }

    @Synchronized
    fun moveSource(key: String, delta: Int, currentOrderedKeys: List<String>) {
        val list = currentOrderedKeys.toMutableList()
        val idx = list.indexOf(key)
        if (idx < 0) return
        val target = (idx + delta).coerceIn(0, list.lastIndex)
        if (target == idx) return
        val moved = list.removeAt(idx)
        list.add(target, moved)
        persistPriorityOrder(list)
    }

    @Synchronized
    fun setPriorityOrder(orderedKeys: List<String>) {
        persistPriorityOrder(orderedKeys.distinct())
    }

    private fun extensionDir(extId: String): File {
        val safeName = extId.replace(Regex("""[^a-zA-Z0-9._-]"""), "_")
        return File(extensionsRootDir, safeName)
    }

    private fun persistExtensions(list: List<InstalledMornyeExtension>) {
        val array = JSONArray()
        list.forEach { ext ->
            val dir = extensionDir(ext.id)
            val manifestFile = File(dir, "manifest.json")
            val manifestJson = if (manifestFile.exists()) manifestFile.readText(Charsets.UTF_8) else ""
            val obj = JSONObject().apply {
                put("id", ext.id)
                put("sourceUrl", ext.sourceUrl)
                put("enabled", ext.enabled)
                put("selectedQualityId", ext.selectedQualityId ?: JSONObject.NULL)
                put("addedAtMs", ext.addedAtMs)
                put("manifestJson", manifestJson)
            }
            array.put(obj)
        }
        prefs.edit().putString(KEY_EXTENSIONS_JSON, array.toString()).apply()
        _extensionsFlow.value = list
    }

    private fun loadExtensions(): List<InstalledMornyeExtension> {
        val raw = prefs.getString(KEY_EXTENSIONS_JSON, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val id = obj.optString("id").trim()
                    if (id.isBlank()) continue
                    val manifestFile = File(extensionDir(id), "manifest.json")
                    val manifestJson = if (manifestFile.exists()) {
                        manifestFile.readText(Charsets.UTF_8)
                    } else {
                        obj.optString("manifestJson")
                    }
                    if (manifestJson.isBlank()) continue
                    val manifest = runCatching { MornyeManifest.parse(manifestJson) }.getOrNull() ?: continue
                    val selectedQuality = if (obj.has("selectedQualityId") && !obj.isNull("selectedQualityId")) {
                        obj.optString("selectedQualityId").takeIf { it.isNotBlank() }
                    } else null
                    add(
                        InstalledMornyeExtension(
                            id = id,
                            manifest = manifest,
                            sourceUrl = obj.optString("sourceUrl"),
                            enabled = obj.optBoolean("enabled", true),
                            selectedQualityId = selectedQuality,
                            addedAtMs = obj.optLong("addedAtMs", System.currentTimeMillis())
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun persistPriorityOrder(order: List<String>) {
        val arr = JSONArray(order)
        prefs.edit().putString(KEY_PRIORITY_ORDER, arr.toString()).apply()
        _priorityOrderFlow.value = order
    }

    private fun loadPriorityOrder(): List<String> {
        val raw = prefs.getString(KEY_PRIORITY_ORDER, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val v = arr.optString(i).trim()
                    if (v.isNotBlank()) add(v)
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun persistSavedRepositories(repos: List<SavedExtensionRepository>) {
        val arr = JSONArray()
        repos.forEach { repo ->
            arr.put(
                JSONObject()
                    .put("url", repo.url)
                    .put("title", repo.title)
                    .put("addedAtMs", repo.addedAtMs)
            )
        }
        prefs.edit().putString(KEY_REPOSITORIES_JSON, arr.toString()).apply()
        _savedRepositoriesFlow.value = repos
    }

    private fun loadSavedRepositories(): List<SavedExtensionRepository> {
        val raw = prefs.getString(KEY_REPOSITORIES_JSON, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val url = obj.optString("url").trim()
                    if (url.isBlank()) continue
                    val lowerUrl = url.lowercase()
                    if ((lowerUrl.endsWith("/manifest.json") || lowerUrl.contains("/manifest.json?")) &&
                        !lowerUrl.contains("github.com/") &&
                        !lowerUrl.contains("githubusercontent.com/")
                    ) {
                        continue
                    }
                    add(
                        SavedExtensionRepository(
                            url = url,
                            title = obj.optString("title").ifBlank { "Extension Repository" },
                            addedAtMs = obj.optLong("addedAtMs", System.currentTimeMillis())
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }
}
