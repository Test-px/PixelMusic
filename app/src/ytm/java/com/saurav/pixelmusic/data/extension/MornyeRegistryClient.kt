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
            root.optJSONArray("extensions") ?: JSONArray()
        }

        return buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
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
                            .takeIf { it.isNotBlank() }
                    )
                )
            }
        }
    }
}
