package com.saurav.pixelmusic.data.extension

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MornyeRegistryClient @Inject constructor() {

    companion object {
        const val DEFAULT_REGISTRY_URL =
            "https://raw.githubusercontent.com/mornyeapp/Mornye-Extension/main/registry.json"
        private const val MAX_EXTENSION_BYTES = 15 * 1024 * 1024 // 15 MB
    }

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(25, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    fun resolveGitHubRegistryCandidates(rawUrl: String): List<String> {
        val normalized = normalizeUrl(rawUrl)
        val uri = runCatching { android.net.Uri.parse(normalized) }.getOrNull() ?: return emptyList()
        val host = uri.host?.lowercase(Locale.US).orEmpty()
        val path = uri.path.orEmpty().trim('/')
        val isManifestJson = path.equals("manifest.json", ignoreCase = true) ||
            path.endsWith("/manifest.json", ignoreCase = true)
        if (isManifestJson) return emptyList()
        if (host == "raw.githubusercontent.com") {
            return if (path.endsWith(".json", ignoreCase = true)) listOf(normalized) else emptyList()
        }
        if (host != "github.com" && host != "www.github.com") {
            return if (path.endsWith(".json", ignoreCase = true)) listOf(normalized) else emptyList()
        }
        val segments = path.split('/').filter { it.isNotBlank() }
        if (segments.size < 2) return emptyList()
        val owner = segments[0]
        val repo = segments[1].removeSuffix(".git")
        if (segments.size >= 4 && segments[2] == "blob") {
            val branch = segments[3]
            val rest = segments.drop(4).joinToString("/")
            if (rest.endsWith(".json", ignoreCase = true)) {
                return listOf("https://raw.githubusercontent.com/$owner/$repo/$branch/$rest")
            }
            return emptyList()
        }
        if (segments.size >= 4 && segments[2] == "tree") {
            val branch = segments[3]
            return listOf("https://raw.githubusercontent.com/$owner/$repo/$branch/registry.json")
        }
        return listOf(
            "https://raw.githubusercontent.com/$owner/$repo/main/registry.json",
            "https://raw.githubusercontent.com/$owner/$repo/master/registry.json"
        )
    }

    fun normalizeUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        return if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            trimmed
        } else {
            "https://$trimmed"
        }
    }

    suspend fun fetchRegistry(
        registryUrl: String = DEFAULT_REGISTRY_URL
    ): Result<List<MornyeRegistryEntry>> = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder()
                .url(registryUrl)
                .header("Accept", "application/json")
                .get()
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    error("Registry returned HTTP ${response.code}")
                }
                val body = response.body?.string()?.trim().orEmpty()
                if (body.isBlank()) error("Empty registry response")
                parseRegistry(body)
            }
        }
    }

    suspend fun downloadExtensionBytes(
        url: String,
        expectedSha256: String? = null
    ): Result<ByteArray> = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder()
                .url(url)
                .get()
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    error("Download failed with HTTP ${response.code}")
                }
                val body = response.body ?: error("Empty download body")
                val contentLength = body.contentLength()
                if (contentLength > MAX_EXTENSION_BYTES) {
                    error("Extension package exceeds 15 MB limit")
                }
                val bytes = body.bytes()
                if (bytes.size > MAX_EXTENSION_BYTES) {
                    error("Extension package exceeds 15 MB limit")
                }
                if (bytes.isEmpty()) {
                    error("Downloaded file is empty")
                }
                if (!expectedSha256.isNullOrBlank()) {
                    val actual = sha256Hex(bytes)
                    if (!actual.equals(expectedSha256.trim(), ignoreCase = true)) {
                        error("SHA-256 verification failed (expected ${expectedSha256.take(12)}…, got ${actual.take(12)}…)")
                    }
                }
                bytes
            }
        }
    }

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(Locale.US, it) }

    private fun parseRegistry(raw: String): List<MornyeRegistryEntry> {
        val arr: JSONArray = if (raw.startsWith("[")) {
            JSONArray(raw)
        } else {
            val root = JSONObject(raw)
            root.optJSONArray("extensions")
                ?: error("URL is not an extension registry (missing 'extensions' array)")
        }

        return buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val runtime = obj.optString("runtime").trim().takeIf { it.isNotBlank() }
                if (runtime != null && runtime.equals("python", ignoreCase = true)) continue
                val id = obj.optString("id").trim().ifBlank { obj.optString("name").trim() }
                val name = obj.optString("name").trim().ifBlank { id }
                val downloadUrl = obj.optString("download_url").trim()
                    .ifBlank { obj.optString("downloadUrl").trim() }
                if (name.isBlank() || downloadUrl.isBlank()) continue

                val displayName = obj.optString("display_name").trim()
                    .ifBlank { obj.optString("displayName").trim() }
                    .ifBlank { name }
                val tags = buildList {
                    val tArr = obj.optJSONArray("tags")
                    if (tArr != null) {
                        for (t in 0 until tArr.length()) {
                            val tag = tArr.optString(t).trim()
                            if (tag.isNotBlank()) add(tag)
                        }
                    }
                }
                add(
                    MornyeRegistryEntry(
                        id = id,
                        name = name,
                        displayName = displayName,
                        version = obj.optString("version").trim().ifBlank { "1.0.0" },
                        description = obj.optString("description").trim(),
                        downloadUrl = downloadUrl,
                        sha256 = obj.optString("sha256").trim().takeIf { it.isNotBlank() },
                        iconUrl = obj.optString("icon_url").trim()
                            .ifBlank { obj.optString("iconUrl").trim() }
                            .takeIf { it.isNotBlank() },
                        category = obj.optString("category").trim().takeIf { it.isNotBlank() },
                        tags = tags,
                        minAppVersion = obj.optString("min_app_version").trim()
                            .ifBlank { obj.optString("minAppVersion").trim() }
                            .takeIf { it.isNotBlank() },
                        updatedAt = obj.optString("updated_at").trim()
                            .ifBlank { obj.optString("updatedAt").trim() }
                            .takeIf { it.isNotBlank() },
                        runtime = runtime
                    )
                )
            }
        }
    }
}
