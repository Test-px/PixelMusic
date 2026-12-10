package com.saurav.pixelmusic.data.extension

import android.content.Context
import android.net.Uri
import com.saurav.pixelmusic.data.addon.AddonSource
import com.saurav.pixelmusic.data.addon.AddonSourcesStore
import com.saurav.pixelmusic.data.addon.AddonStreamResult
import com.saurav.pixelmusic.data.addon.LastWaveAddonClient
import com.saurav.pixelmusic.data.model.SearchFilterType
import com.saurav.pixelmusic.data.model.SearchResultItem
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.zip.ZipInputStream
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MornyeExtensionManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val addonSourcesStore: AddonSourcesStore,
    private val lastWaveAddonClient: LastWaveAddonClient,
    private val extensionStore: MornyeExtensionStore,
    private val registryClient: MornyeRegistryClient,
    private val jsRuntime: MornyeJsRuntime
) {
    companion object {
        private const val TAG = "MornyeExtensionManager"
        private const val MAX_UNCOMPRESSED_BYTES = 10 * 1024 * 1024 // 10 MB
        private const val UNIFIED_RESOLUTION_BUDGET_MS = 9_000L
    }

    val unifiedSourcesFlow: Flow<List<UnifiedSourceItem>> = combine(
        addonSourcesStore.sourcesFlow,
        extensionStore.extensionsFlow,
        extensionStore.priorityOrderFlow
    ) { addons, extensions, priorityOrder ->
        buildUnifiedList(addons, extensions, priorityOrder)
    }

    fun getUnifiedSourcesSnapshot(): List<UnifiedSourceItem> = buildUnifiedList(
        addonSourcesStore.getSources(),
        extensionStore.getExtensions(),
        extensionStore.getPriorityOrder()
    )

    private fun buildUnifiedList(
        addons: List<AddonSource>,
        extensions: List<InstalledMornyeExtension>,
        priorityOrder: List<String>
    ): List<UnifiedSourceItem> {
        val raw = buildList {
            addons.forEach { addon ->
                val key = MornyeExtensionStore.addonKey(addon.storageKey)
                val caps = addon.resources.ifEmpty { listOf("stream") }
                add(
                    UnifiedSourceItem(
                        key = key,
                        kind = UnifiedSourceKind.ADDON,
                        id = addon.id,
                        name = addon.name,
                        version = addon.version,
                        subtitle = AddonSourcesStore.maskUrlForDisplay(addon.rootUrl),
                        capabilities = caps,
                        enabled = addon.enabled,
                        priorityIndex = Int.MAX_VALUE,
                        addonSource = addon
                    )
                )
            }
            extensions.forEach { ext ->
                val key = MornyeExtensionStore.extensionKey(ext.id)
                add(
                    UnifiedSourceItem(
                        key = key,
                        kind = UnifiedSourceKind.EXTENSION,
                        id = ext.id,
                        name = ext.manifest.displayName,
                        version = ext.manifest.version,
                        subtitle = ext.manifest.description
                            ?: ext.manifest.author?.let { "by $it" }
                            ?: ext.id,
                        capabilities = ext.capabilities(),
                        enabled = ext.enabled,
                        priorityIndex = Int.MAX_VALUE,
                        extension = ext
                    )
                )
            }
        }

        val orderMap = priorityOrder.withIndex().associate { (idx, k) -> k to idx }
        return raw
            .sortedWith(
                compareBy<UnifiedSourceItem> { orderMap[it.key] ?: Int.MAX_VALUE }
                    .thenBy { it.addonSource?.addedAtMs ?: it.extension?.addedAtMs ?: Long.MAX_VALUE }
            )
            .mapIndexed { idx, item -> item.copy(priorityIndex = idx) }
    }

    fun moveSourceUp(key: String) {
        val keys = getUnifiedSourcesSnapshot().map { it.key }
        extensionStore.moveSource(key, -1, keys)
    }

    fun moveSourceDown(key: String) {
        val keys = getUnifiedSourcesSnapshot().map { it.key }
        extensionStore.moveSource(key, +1, keys)
    }

    fun setSourceEnabled(item: UnifiedSourceItem, enabled: Boolean) {
        when (item.kind) {
            UnifiedSourceKind.ADDON -> item.addonSource?.let {
                addonSourcesStore.setSourceEnabled(it.storageKey, enabled)
            }
            UnifiedSourceKind.EXTENSION -> item.extension?.let {
                extensionStore.setExtensionEnabled(it.id, enabled)
            }
        }
    }

    fun removeSource(item: UnifiedSourceItem) {
        when (item.kind) {
            UnifiedSourceKind.ADDON -> {
                item.addonSource?.let { addonSourcesStore.removeSource(it.storageKey) }
                extensionStore.removeKeyFromPriority(item.key)
            }
            UnifiedSourceKind.EXTENSION -> {
                item.extension?.let { extensionStore.removeExtension(it.id) }
            }
        }
    }

    /**
     * Unified auto-detecting add flow for pasted URLs:
     * - Direct .sflx URLs (or ZIP payload starting with PK) -> Extension installer
     * - Otherwise -> Add-on manifest.json check
     */
    suspend fun addSourceFromUrl(rawUrl: String): Result<UnifiedSourceItem> {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) {
            return Result.failure(IllegalArgumentException("Enter a source URL"))
        }
        val lower = trimmed.lowercase(Locale.US)
        val looksLikeSflx = lower.endsWith(".sflx") || lower.contains(".sflx?") || lower.endsWith(".zip")
        if (looksLikeSflx) {
            return installFromUrl(trimmed).map { ext ->
                UnifiedSourceItem(
                    key = MornyeExtensionStore.extensionKey(ext.id),
                    kind = UnifiedSourceKind.EXTENSION,
                    id = ext.id,
                    name = ext.manifest.displayName,
                    version = ext.manifest.version,
                    subtitle = ext.manifest.description ?: ext.id,
                    capabilities = ext.capabilities(),
                    enabled = ext.enabled,
                    priorityIndex = 0,
                    extension = ext
                )
            }
        }

        val addonRes = lastWaveAddonClient.testAndAddSource(trimmed)
        if (addonRes.isSuccess) {
            val added = addonRes.getOrThrow()
            val key = MornyeExtensionStore.addonKey(added.storageKey)
            extensionStore.appendKeyToPriorityIfMissing(key)
            return Result.success(
                UnifiedSourceItem(
                    key = key,
                    kind = UnifiedSourceKind.ADDON,
                    id = added.id,
                    name = added.name,
                    version = added.version,
                    subtitle = AddonSourcesStore.maskUrlForDisplay(added.rootUrl),
                    capabilities = added.resources,
                    enabled = added.enabled,
                    priorityIndex = 0,
                    addonSource = added
                )
            )
        }

        // Fallback check: if the URL itself returns a ZIP (.sflx) archive directly
        val maybeZip = registryClient.downloadExtensionBytes(trimmed, null)
        if (maybeZip.isSuccess) {
            val bytes = maybeZip.getOrThrow()
            if (bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte()) {
                return installFromBytes(bytes, trimmed).map { ext ->
                    UnifiedSourceItem(
                        key = MornyeExtensionStore.extensionKey(ext.id),
                        kind = UnifiedSourceKind.EXTENSION,
                        id = ext.id,
                        name = ext.manifest.displayName,
                        version = ext.manifest.version,
                        subtitle = ext.manifest.description ?: ext.id,
                        capabilities = ext.capabilities(),
                        enabled = ext.enabled,
                        priorityIndex = 0,
                        extension = ext
                    )
                }
            }
        }

        return Result.failure(addonRes.exceptionOrNull() ?: IllegalStateException("Could not add source"))
    }

    suspend fun installFromUri(uri: Uri): Result<InstalledMornyeExtension> = withContext(Dispatchers.IO) {
        runCatching {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: error("Could not read selected .sflx file")
            installFromBytes(bytes, uri.toString()).getOrThrow()
        }
    }

    suspend fun installFromUrl(
        url: String,
        expectedSha256: String? = null
    ): Result<InstalledMornyeExtension> = withContext(Dispatchers.IO) {
        val bytesRes = registryClient.downloadExtensionBytes(url, expectedSha256)
        bytesRes.fold(
            onSuccess = { bytes -> installFromBytes(bytes, url) },
            onFailure = { err -> Result.failure(err) }
        )
    }

    suspend fun installFromBytes(
        bytes: ByteArray,
        sourceUrl: String
    ): Result<InstalledMornyeExtension> = withContext(Dispatchers.IO) {
        runCatching {
            if (bytes.isEmpty()) error("Empty extension package")
            var manifestJson: String? = null
            var indexJs: String? = null
            var iconBytes: ByteArray? = null
            var totalUncompressed = 0L

            ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory) {
                        val name = entry.name.replace('\\', '/')
                        if (name.contains("..")) error("Invalid archive entry path: $name")
                        val fileName = name.substringAfterLast('/')
                        val entryBytes = readZipEntryBounded(zis, MAX_UNCOMPRESSED_BYTES - totalUncompressed)
                        totalUncompressed += entryBytes.size
                        when (fileName.lowercase(Locale.US)) {
                            "manifest.json" -> manifestJson = String(entryBytes, Charsets.UTF_8)
                            "index.js" -> indexJs = String(entryBytes, Charsets.UTF_8)
                            "icon.png", "icon.jpg", "icon.jpeg", "icon.webp" -> {
                                if (iconBytes == null) iconBytes = entryBytes
                            }
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }

            val rawManifest = manifestJson?.takeIf { it.isNotBlank() }
                ?: error("Invalid .sflx package: missing manifest.json")
            val rawIndexJs = indexJs?.takeIf { it.isNotBlank() }
                ?: error("Invalid .sflx package: missing index.js")

            val manifest = MornyeManifest.parse(rawManifest)
            val missingFeatures = ExtensionRuntimeFeatures.missingFeatures(manifest.requiredRuntimeFeatures)
            if (missingFeatures.isNotEmpty()) {
                throw UnsupportedRuntimeFeaturesException(missingFeatures)
            }

            val installed = extensionStore.saveExtension(
                manifestJson = rawManifest,
                manifest = manifest,
                indexJs = rawIndexJs,
                iconBytes = iconBytes,
                sourceUrl = sourceUrl
            )

            val hasRequiredEmpty = manifest.settings.any { def ->
                def.required && (extensionStore.getExtensionSettings(installed.id)[def.key]?.toString().isNullOrBlank())
            }
            if (!hasRequiredEmpty) {
                jsRuntime.initializeExtension(installed, extensionStore.getExtensionSettings(installed.id))
            }

            installed
        }
    }

    private fun readZipEntryBounded(zis: ZipInputStream, remainingBudget: Long): ByteArray {
        val baos = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var read: Int
        var total = 0L
        while (zis.read(buf).also { read = it } != -1) {
            total += read
            if (total > remainingBudget) {
                error("Extension archive exceeds 10 MB uncompressed limit")
            }
            baos.write(buf, 0, read)
        }
        return baos.toByteArray()
    }

    suspend fun resolveStreamForTrack(
        youtubeId: String,
        title: String,
        artist: String,
        durationMs: Long = 0L,
        explicitExtensionId: String? = null,
        explicitTrackId: String? = null
    ): AddonStreamResult? = withContext(Dispatchers.IO) {
        if (lastWaveAddonClient.isTrackInFailedCooldown(youtubeId)) return@withContext null
        lastWaveAddonClient.getCachedStreamIfValid(youtubeId)?.let { return@withContext it }

        val enabledItems = getUnifiedSourcesSnapshot().filter { it.enabled }
        if (enabledItems.isEmpty() && explicitExtensionId == null) return@withContext null

        withTimeoutOrNull(UNIFIED_RESOLUTION_BUDGET_MS) {
            // If playback was triggered directly from an extension search result, try that extension first
            if (!explicitExtensionId.isNullOrBlank() && !explicitTrackId.isNullOrBlank()) {
                val targetExt = extensionStore.getExtension(explicitExtensionId)
                if (targetExt != null && targetExt.enabled && targetExt.providesStream) {
                    val settings = extensionStore.getExtensionSettings(targetExt.id)
                    val direct = jsRuntime.resolveStream(
                        ext = targetExt,
                        settings = settings,
                        title = title,
                        artist = artist,
                        durationMs = durationMs,
                        preferredQualityId = targetExt.selectedQualityId,
                        explicitTrackId = explicitTrackId
                    )
                    if (direct != null) {
                        lastWaveAddonClient.registerActiveMetadataPublic(youtubeId, direct)
                        return@withTimeoutOrNull direct
                    }
                }
            }

            for (item in enabledItems) {
                val result = when (item.kind) {
                    UnifiedSourceKind.ADDON -> {
                        val src = item.addonSource ?: continue
                        lastWaveAddonClient.resolveStreamFromSingleSource(src, youtubeId, title, artist)
                    }
                    UnifiedSourceKind.EXTENSION -> {
                        val ext = item.extension ?: continue
                        if (!ext.providesStream) continue
                        val settings = extensionStore.getExtensionSettings(ext.id)
                        jsRuntime.resolveStream(
                            ext = ext,
                            settings = settings,
                            title = title,
                            artist = artist,
                            durationMs = durationMs,
                            preferredQualityId = ext.selectedQualityId
                        )
                    }
                }
                if (result != null) {
                    lastWaveAddonClient.registerActiveMetadataPublic(youtubeId, result)
                    return@withTimeoutOrNull result
                }
            }
            null
        }
    }

    fun getSearchableExtensionsOrdered(): List<InstalledMornyeExtension> =
        getUnifiedSourcesSnapshot()
            .filter { it.enabled && it.kind == UnifiedSourceKind.EXTENSION }
            .mapNotNull { it.extension }
            .filter { it.providesSearch }

    suspend fun searchWithExtension(
        extId: String,
        query: String,
        filter: SearchFilterType,
        limit: Int = 20
    ): List<SearchResultItem> {
        val ext = extensionStore.getExtension(extId) ?: return emptyList()
        if (!ext.enabled || !ext.providesSearch) return emptyList()
        val settings = extensionStore.getExtensionSettings(ext.id)
        return jsRuntime.search(ext, settings, query, filter, limit)
    }

    suspend fun handleUrl(url: String): MornyeUrlResult? {
        val enabledExtensions = getUnifiedSourcesSnapshot()
            .filter { it.enabled && it.kind == UnifiedSourceKind.EXTENSION }
            .mapNotNull { it.extension }
            .filter { it.providesUrlHandler }

        for (ext in enabledExtensions) {
            if (!matchesPatterns(url, ext.manifest.urlHandler.patterns)) continue
            val settings = extensionStore.getExtensionSettings(ext.id)
            val result = jsRuntime.handleUrl(ext, settings, url)
            if (result != null) return result
        }
        return null
    }

    private fun matchesPatterns(url: String, patterns: List<String>): Boolean {
        val lowerUrl = url.lowercase(Locale.US)
        return patterns.any { raw ->
            val p = raw.trim().lowercase(Locale.US)
            if (p.isBlank()) return@any false
            if (p.contains("*")) {
                val regexStr = Regex.escape(p).replace("\\*", ".*")
                runCatching { Regex(regexStr, RegexOption.IGNORE_CASE).containsMatchIn(lowerUrl) }
                    .getOrDefault(false)
            } else {
                lowerUrl.contains(p)
            }
        }
    }
}
