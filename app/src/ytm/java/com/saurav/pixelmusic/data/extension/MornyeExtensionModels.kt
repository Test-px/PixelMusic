package com.saurav.pixelmusic.data.extension

import com.saurav.pixelmusic.data.addon.AddonSource
import com.saurav.pixelmusic.data.model.Song
import org.json.JSONArray
import org.json.JSONObject

enum class ExtensionSettingType {
    STRING,
    NUMBER,
    BOOLEAN,
    SELECT,
    BUTTON;

    companion object {
        fun fromRaw(raw: String): ExtensionSettingType = when (raw.lowercase().trim()) {
            "number", "int", "integer", "float" -> NUMBER
            "boolean", "bool", "switch", "toggle" -> BOOLEAN
            "select", "dropdown", "enum" -> SELECT
            "button", "action" -> BUTTON
            else -> STRING
        }
    }
}

data class ExtensionSettingOption(
    val value: String,
    val label: String
)

data class ExtensionSettingDef(
    val key: String,
    val label: String,
    val type: ExtensionSettingType,
    val description: String? = null,
    val required: Boolean = false,
    val secret: Boolean = false,
    val defaultValue: String? = null,
    val options: List<ExtensionSettingOption> = emptyList(),
    val action: String? = null,
    val grantsNetwork: Boolean = false
)

data class SignedSessionConfig(
    val baseUrl: String,
    val callbackUrl: String = "pixelmusic://session-grant",
    val headerPrefix: String = "X-Session-",
    val bootstrapPath: String = "/bootstrap",
    val challengePath: String = "/challenge",
    val exchangePath: String = "/exchange",
    val refreshPath: String = "/refresh",
    val clientId: String? = null,
    val appVersion: String? = null
)

data class ExtensionQualityOption(
    val id: String,
    val label: String,
    val description: String? = null,
    val settings: Map<String, String> = emptyMap()
)

data class ExtensionSearchBehavior(
    val enabled: Boolean = false,
    val placeholder: String? = null,
    val primary: Boolean = false,
    val icon: String? = null,
    val thumbnailRatio: String = "square",
    val thumbnailWidth: Int? = null,
    val thumbnailHeight: Int? = null,
    val filters: List<String> = emptyList()
)

data class ExtensionUrlHandler(
    val enabled: Boolean = false,
    val patterns: List<String> = emptyList()
)

data class MornyeManifest(
    val name: String,
    val displayName: String,
    val version: String,
    val description: String? = null,
    val author: String? = null,
    val homepage: String? = null,
    val icon: String? = null,
    val type: List<String> = emptyList(),
    val permissionsNetwork: List<String> = emptyList(),
    val permissionsStorage: Boolean = false,
    val permissionsFile: Boolean = false,
    val qualityOptions: List<ExtensionQualityOption> = emptyList(),
    val settings: List<ExtensionSettingDef> = emptyList(),
    val searchBehavior: ExtensionSearchBehavior = ExtensionSearchBehavior(),
    val urlHandler: ExtensionUrlHandler = ExtensionUrlHandler(),
    val requiredRuntimeFeatures: List<String> = emptyList(),
    val signedSession: SignedSessionConfig? = null
) {
    companion object {
        fun parse(jsonString: String): MornyeManifest {
            val json = JSONObject(jsonString)
            val name = json.optString("name").trim()
            if (name.isBlank()) {
                error("Extension manifest missing required 'name' field")
            }
            val displayName = json.optString("displayName").trim().ifBlank {
                json.optString("display_name").trim().ifBlank { name }
            }
            val version = json.optString("version").trim().ifBlank { "1.0.0" }
            val description = json.optString("description").trim().takeIf { it.isNotBlank() }
            val author = json.optString("author").trim().takeIf { it.isNotBlank() }
            val homepage = json.optString("homepage").trim().takeIf { it.isNotBlank() }
            val icon = json.optString("icon").trim().takeIf { it.isNotBlank() }

            val types = parseStringList(json.opt("type"))
            val permsObj = json.optJSONObject("permissions")
            val permissionsNetwork = if (permsObj != null) {
                parseStringList(permsObj.opt("network"))
            } else {
                emptyList()
            }
            val permissionsStorage = permsObj?.optBoolean("storage", false) ?: false
            val permissionsFile = permsObj?.optBoolean("file", false) ?: false

            val qualityOptions = buildList {
                val arr = json.optJSONArray("qualityOptions")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val id = obj.optString("id").trim()
                        if (id.isBlank()) continue
                        val label = obj.optString("label").trim().ifBlank { id }
                        val desc = obj.optString("description").trim().takeIf { it.isNotBlank() }
                        val extraSettings = buildMap {
                            val sObj = obj.optJSONObject("settings")
                            if (sObj != null) {
                                val keys = sObj.keys()
                                while (keys.hasNext()) {
                                    val k = keys.next()
                                    val v = sObj.opt(k)?.toString().orEmpty()
                                    if (k.isNotBlank()) put(k, v)
                                }
                            }
                        }
                        add(ExtensionQualityOption(id, label, desc, extraSettings))
                    }
                }
            }

            val settings = buildList {
                val arr = json.optJSONArray("settings")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val key = obj.optString("key").trim()
                        if (key.isBlank()) continue
                        val label = obj.optString("label").trim().ifBlank { key }
                        val type = ExtensionSettingType.fromRaw(obj.optString("type", "string"))
                        val desc = obj.optString("description").trim().takeIf { it.isNotBlank() }
                        val required = obj.optBoolean("required", false)
                        val secret = obj.optBoolean("secret", false)
                        val defaultVal = if (obj.has("default") && !obj.isNull("default")) {
                            obj.opt("default")?.toString()
                        } else null
                        val action = obj.optString("action").trim().takeIf { it.isNotBlank() }
                        val grantsNetwork = obj.optBoolean("grantsNetwork", false) ||
                            obj.optBoolean("grants_network", false)
                        val opts = buildList {
                            val optsArr = obj.optJSONArray("options")
                            if (optsArr != null) {
                                for (o in 0 until optsArr.length()) {
                                    val entry = optsArr.opt(o)
                                    when (entry) {
                                        is JSONObject -> {
                                            val v = entry.optString("value").ifBlank { entry.optString("id") }
                                            val l = entry.optString("label").ifBlank { v }
                                            if (v.isNotBlank()) add(ExtensionSettingOption(v, l))
                                        }
                                        else -> {
                                            val s = entry?.toString()?.trim().orEmpty()
                                            if (s.isNotBlank()) add(ExtensionSettingOption(s, s))
                                        }
                                    }
                                }
                            }
                        }
                        add(
                            ExtensionSettingDef(
                                key = key,
                                label = label,
                                type = type,
                                description = desc,
                                required = required,
                                secret = secret,
                                defaultValue = defaultVal,
                                options = opts,
                                action = action,
                                grantsNetwork = grantsNetwork
                            )
                        )
                    }
                }
            }

            val sbObj = json.optJSONObject("searchBehavior")
            val searchBehavior = if (sbObj != null) {
                ExtensionSearchBehavior(
                    enabled = sbObj.optBoolean("enabled", false),
                    placeholder = sbObj.optString("placeholder").trim().takeIf { it.isNotBlank() },
                    primary = sbObj.optBoolean("primary", false),
                    icon = sbObj.optString("icon").trim().takeIf { it.isNotBlank() },
                    thumbnailRatio = sbObj.optString("thumbnailRatio", "square").ifBlank { "square" },
                    thumbnailWidth = sbObj.optInt("thumbnailWidth", -1).takeIf { it > 0 },
                    thumbnailHeight = sbObj.optInt("thumbnailHeight", -1).takeIf { it > 0 },
                    filters = parseStringList(sbObj.opt("filters"))
                )
            } else {
                ExtensionSearchBehavior()
            }

            val uhObj = json.optJSONObject("urlHandler")
            val urlHandler = if (uhObj != null) {
                ExtensionUrlHandler(
                    enabled = uhObj.optBoolean("enabled", false),
                    patterns = parseStringList(uhObj.opt("patterns"))
                )
            } else {
                ExtensionUrlHandler()
            }

            val requiredRuntimeFeatures = parseStringList(json.opt("requiredRuntimeFeatures"))
            val ssObj = json.optJSONObject("signedSession") ?: json.optJSONObject("signed_session")
            val signedSession = if (ssObj != null) {
                val baseUrl = ssObj.optString("baseUrl").trim()
                    .ifBlank { ssObj.optString("base_url").trim() }
                if (baseUrl.isNotBlank()) {
                    val endpoints = ssObj.optJSONObject("endpoints")
                    fun ep(vararg keys: String, fallback: String): String {
                        for (k in keys) {
                            val v = ssObj.optString(k).trim().ifBlank { endpoints?.optString(k)?.trim().orEmpty() }
                            if (v.isNotBlank()) return v
                        }
                        return fallback
                    }
                    SignedSessionConfig(
                        baseUrl = baseUrl.trimEnd('/'),
                        callbackUrl = ssObj.optString("callbackUrl").trim()
                            .ifBlank { ssObj.optString("callback_url").trim() }
                            .ifBlank { "pixelmusic://session-grant" },
                        headerPrefix = ssObj.optString("headerPrefix").trim()
                            .ifBlank { ssObj.optString("header_prefix").trim() }
                            .ifBlank { "X-Session-" },
                        bootstrapPath = ep("bootstrapPath", "bootstrap_path", "bootstrap", fallback = "/bootstrap"),
                        challengePath = ep("challengePath", "challenge_path", "challenge", fallback = "/challenge"),
                        exchangePath = ep("exchangePath", "exchange_path", "exchange", fallback = "/exchange"),
                        refreshPath = ep("refreshPath", "refresh_path", "refresh", fallback = "/refresh"),
                        clientId = ssObj.optString("clientId").trim()
                            .ifBlank { ssObj.optString("client_id").trim() }
                            .takeIf { it.isNotBlank() },
                        appVersion = ssObj.optString("appVersion").trim()
                            .ifBlank { ssObj.optString("app_version").trim() }
                            .takeIf { it.isNotBlank() }
                    )
                } else null
            } else null

            return MornyeManifest(
                name = name,
                displayName = displayName,
                version = version,
                description = description,
                author = author,
                homepage = homepage,
                icon = icon,
                type = types,
                permissionsNetwork = permissionsNetwork,
                permissionsStorage = permissionsStorage,
                permissionsFile = permissionsFile,
                qualityOptions = qualityOptions,
                settings = settings,
                searchBehavior = searchBehavior,
                urlHandler = urlHandler,
                requiredRuntimeFeatures = requiredRuntimeFeatures,
                signedSession = signedSession
            )
        }

        private fun parseStringList(raw: Any?): List<String> = when (raw) {
            is JSONArray -> buildList {
                for (i in 0 until raw.length()) {
                    val v = raw.optString(i).trim()
                    if (v.isNotBlank()) add(v)
                }
            }
            is String -> raw.trim().takeIf { it.isNotBlank() }?.let { listOf(it) } ?: emptyList()
            else -> emptyList()
        }
    }
}

data class MornyeRegistryEntry(
    val id: String,
    val name: String,
    val displayName: String,
    val version: String,
    val description: String,
    val downloadUrl: String,
    val sha256: String?,
    val iconUrl: String?,
    val category: String?,
    val tags: List<String>,
    val minAppVersion: String?,
    val updatedAt: String?,
    val runtime: String? = null
)

data class SavedExtensionRepository(
    val url: String,
    val title: String,
    val addedAtMs: Long = System.currentTimeMillis()
)

data class SourceHealthSnapshot(
    val sourceKey: String,
    val successCount: Int = 0,
    val failureCount: Int = 0,
    val consecutiveFailures: Int = 0,
    val lastLatencyMs: Long? = null,
    val lastError: String? = null,
    val circuitOpenUntilMs: Long = 0L
) {
    fun isCircuitOpen(nowMs: Long = System.currentTimeMillis()): Boolean =
        circuitOpenUntilMs > nowMs
}

data class ExtensionActionResult(
    val success: Boolean,
    val message: String? = null,
    val error: String? = null
)

data class InstalledMornyeExtension(
    val id: String,
    val manifest: MornyeManifest,
    val sourceUrl: String,
    val enabled: Boolean = true,
    val selectedQualityId: String? = null,
    val addedAtMs: Long = System.currentTimeMillis()
) {
    val providesSearch: Boolean
        get() = manifest.searchBehavior.enabled ||
            manifest.type.any {
                it.equals("metadata_provider", ignoreCase = true) ||
                    it.equals("search_provider", ignoreCase = true)
            }

    val providesStream: Boolean
        get() = manifest.type.any {
            it.equals("download_provider", ignoreCase = true) ||
                it.equals("stream_provider", ignoreCase = true) ||
                it.equals("stream", ignoreCase = true)
        } || manifest.qualityOptions.isNotEmpty()

    val providesDownload: Boolean
        get() = manifest.type.any { it.equals("download_provider", ignoreCase = true) }

    val providesUrlHandler: Boolean
        get() = manifest.urlHandler.enabled && manifest.urlHandler.patterns.isNotEmpty()

    fun capabilities(): List<String> = buildList {
        if (providesSearch) add("search")
        if (providesStream) add("stream")
        if (providesDownload) add("downloads")
        if (providesUrlHandler) add("links")
    }
}

object ExtensionRuntimeFeatures {
    val SUPPORTED: Set<String> = setOf(
        "fetch@1",
        "settings@1",
        "streamResolution@1",
        "qualityOptions@1",
        "songContext@1",
        "preparedContext@1",
        "downloadSegments@1",
        "storage@1",
        "crypto@1",
        "credentials@1",
        "fileSandbox@1",
        "buttonActions@1",
        "signedSession@1",
        "signedSession@2",
        "signedSession@3",
        "sessionGrant@1",
        "grantsNetwork@1",
        "deferredPreview@1",
        "lyrics@1",
        "homeFeed@1",
        "artistSupport@1",
        "enrichTrack@1",
        "customMatching@1",
        "postProcessing@1",
        "customSearch@1",
        "urlHandler@1",
        "localNetwork@1",
        "http@1"
    )

    fun missingFeatures(required: List<String>): List<String> =
        required.map { it.trim() }
            .filter { it.isNotBlank() && it !in SUPPORTED }
            .distinct()
}

class UnsupportedRuntimeFeaturesException(
    val missingFeatures: List<String>
) : IllegalStateException(
    "This extension requires runtime features PixelMusic doesn't support yet: ${missingFeatures.joinToString(", ")}"
)

enum class UnifiedSourceKind {
    ADDON,
    EXTENSION
}

data class UnifiedSourceItem(
    val key: String,
    val kind: UnifiedSourceKind,
    val id: String,
    val name: String,
    val version: String,
    val subtitle: String,
    val capabilities: List<String>,
    val enabled: Boolean,
    val priorityIndex: Int,
    val addonSource: AddonSource? = null,
    val extension: InstalledMornyeExtension? = null
)

sealed interface MornyeUrlResult {
    data class Track(val song: Song) : MornyeUrlResult
    data class Album(
        val title: String,
        val artist: String,
        val externalId: String?,
        val songs: List<Song>
    ) : MornyeUrlResult
    data class Artist(
        val name: String,
        val externalId: String?
    ) : MornyeUrlResult
}
