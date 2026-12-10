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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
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
        private const val UNIFIED_RESOLUTION_BUDGET_MS = 14_000L
        private const val PER_SOURCE_RESOLUTION_BUDGET_MS = 9_500L
        private const val SIGNED_SOURCE_RESOLUTION_BUDGET_MS = 11_000L
        private const val ADDON_RESOLUTION_BUDGET_MS = 6_000L
        private const val FAILED_TRACK_COOLDOWN_MS = 45_000L
        private const val CIRCUIT_FAILURE_THRESHOLD = 4
        private const val CIRCUIT_COOLDOWN_MS = 2 * 60 * 1000L
    }

    private val inFlightResolutions = ConcurrentHashMap<String, CompletableDeferred<AddonStreamResult?>>()
    private val failedTrackCooldowns = ConcurrentHashMap<String, Long>()
    private val _sourceHealthFlow = MutableStateFlow<Map<String, SourceHealthSnapshot>>(emptyMap())
    val sourceHealthFlow: StateFlow<Map<String, SourceHealthSnapshot>> = _sourceHealthFlow.asStateFlow()

    val savedRepositoriesFlow: StateFlow<List<SavedExtensionRepository>> =
        extensionStore.savedRepositoriesFlow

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

    fun setSourceOrder(orderedKeys: List<String>) {
        extensionStore.setPriorityOrder(orderedKeys)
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
        _sourceHealthFlow.update { it - item.key }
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

    fun removeRepository(url: String) {
        extensionStore.removeRepository(url)
    }

    suspend fun loadRepository(repo: SavedExtensionRepository): Result<AddSourceOutcome.LoadedRegistry> {
        return registryClient.fetchRegistry(repo.url).map { entries ->
            AddSourceOutcome.LoadedRegistry(
                registryUrl = repo.url,
                title = repo.title,
                entries = entries
            )
        }
    }

    suspend fun runExtensionAction(
        ext: InstalledMornyeExtension,
        actionName: String
    ): ExtensionActionResult {
        val settings = extensionStore.getExtensionSettings(ext.id)
        return jsRuntime.runAction(ext, settings, actionName)
    }

    suspend fun testSource(item: UnifiedSourceItem): Result<String> = withContext(Dispatchers.IO) {
        val startMs = System.currentTimeMillis()
        when (item.kind) {
            UnifiedSourceKind.ADDON -> {
                val addon = item.addonSource
                    ?: return@withContext Result.failure(IllegalStateException("Missing add-on config"))
                val res = lastWaveAddonClient.fetchManifest(addon.rootUrl)
                val latency = System.currentTimeMillis() - startMs
                res.fold(
                    onSuccess = { (manifest, _) ->
                        recordSourceSuccess(item.key, latency)
                        Result.success("${manifest.name} v${manifest.version} reachable (${latency} ms)")
                    },
                    onFailure = { err ->
                        recordSourceFailure(item.key, latency, err.message ?: "Unreachable")
                        Result.failure(err)
                    }
                )
            }
            UnifiedSourceKind.EXTENSION -> {
                val ext = item.extension
                    ?: return@withContext Result.failure(IllegalStateException("Missing extension"))
                val settings = extensionStore.getExtensionSettings(ext.id)
                val missingReq = ext.manifest.settings.filter { def ->
                    def.required && settings[def.key]?.toString().isNullOrBlank()
                }
                if (missingReq.isNotEmpty()) {
                    val msg = "Missing required settings: ${missingReq.joinToString { it.label }}"
                    recordSourceFailure(item.key, 0L, msg)
                    return@withContext Result.failure(IllegalStateException(msg))
                }
                val res = jsRuntime.initializeExtension(ext, settings)
                val latency = System.currentTimeMillis() - startMs
                res.fold(
                    onSuccess = {
                        recordSourceSuccess(item.key, latency)
                        Result.success("${ext.manifest.displayName} initialized (${latency} ms)")
                    },
                    onFailure = { err ->
                        recordSourceFailure(item.key, latency, err.message ?: "Init failed")
                        Result.failure(err)
                    }
                )
            }
        }
    }

    private fun recordSourceSuccess(key: String, latencyMs: Long) {
        _sourceHealthFlow.update { map ->
            val prev = map[key] ?: SourceHealthSnapshot(key)
            map + (key to prev.copy(
                successCount = prev.successCount + 1,
                consecutiveFailures = 0,
                lastLatencyMs = latencyMs,
                lastError = null,
                circuitOpenUntilMs = 0L
            ))
        }
    }

    private fun recordSourceFailure(key: String, latencyMs: Long, error: String?) {
        val now = System.currentTimeMillis()
        _sourceHealthFlow.update { map ->
            val prev = map[key] ?: SourceHealthSnapshot(key)
            val nextConsecutive = prev.consecutiveFailures + 1
            val openUntil = if (nextConsecutive >= CIRCUIT_FAILURE_THRESHOLD) {
                now + CIRCUIT_COOLDOWN_MS
            } else {
                prev.circuitOpenUntilMs
            }
            map + (key to prev.copy(
                failureCount = prev.failureCount + 1,
                consecutiveFailures = nextConsecutive,
                lastLatencyMs = latencyMs,
                lastError = error,
                circuitOpenUntilMs = openUntil
            ))
        }
    }

    sealed interface AddSourceOutcome {
        data class AddedSource(val item: UnifiedSourceItem) : AddSourceOutcome
        data class LoadedRegistry(
            val registryUrl: String,
            val title: String,
            val entries: List<MornyeRegistryEntry>
        ) : AddSourceOutcome
    }

    /**
     * Unified auto-detecting add flow for pasted URLs:
     * - GitHub repo / registry.json URLs -> fetches registry and returns Available Extensions
     * - Direct .sflx URLs (or ZIP payload starting with PK) -> Extension installer
     * - Otherwise -> Add-on manifest.json check
     */
    suspend fun addSourceFromUrl(rawUrl: String): Result<AddSourceOutcome> {
        val raw = rawUrl.trim()
        if (raw.isBlank()) {
            return Result.failure(IllegalArgumentException("Enter a source URL"))
        }
        val normalized = registryClient.normalizeUrl(raw)
        val lower = normalized.lowercase(Locale.US)

        // Convert GitHub blob URL for .sflx to raw URL
        val effectiveUrl = if (lower.contains("github.com/") && lower.contains("/blob/")) {
            normalized
                .replace("://github.com/", "://raw.githubusercontent.com/")
                .replace("://www.github.com/", "://raw.githubusercontent.com/")
                .replace("/blob/", "/")
        } else {
            normalized
        }

        val effectiveLower = effectiveUrl.lowercase(Locale.US)
        val looksLikeSflx = effectiveLower.endsWith(".sflx") ||
            effectiveLower.contains(".sflx?") ||
            effectiveLower.endsWith(".zip")
        if (looksLikeSflx) {
            return installFromUrl(effectiveUrl).map { ext ->
                AddSourceOutcome.AddedSource(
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
                )
            }
        }

        // Check if it's a GitHub repository or direct registry.json URL
        val registryCandidates = registryClient.resolveGitHubRegistryCandidates(normalized)
        if (registryCandidates.isNotEmpty()) {
            var lastError: Throwable? = null
            for (candidate in registryCandidates) {
                val res = registryClient.fetchRegistry(candidate)
                if (res.isSuccess) {
                    val entries = res.getOrThrow()
                    val title = android.net.Uri.parse(normalized).path
                        ?.trim('/')
                        ?.split('/')
                        ?.take(2)
                        ?.joinToString("/")
                        ?.takeIf { it.isNotBlank() }
                        ?: "Extension Repository"
                    extensionStore.saveRepository(candidate, title)
                    return Result.success(
                        AddSourceOutcome.LoadedRegistry(
                            registryUrl = candidate,
                            title = title,
                            entries = entries
                        )
                    )
                } else {
                    lastError = res.exceptionOrNull()
                }
            }
            val isGitHubHost = lower.contains("github.com/") || lower.contains("raw.githubusercontent.com/")
            if (isGitHubHost) {
                return Result.failure(lastError ?: IllegalStateException("Could not load extension registry"))
            }
            // Non-GitHub .json URL didn't parse as an extension registry; fall through to Add-on check.
        }

        val addonRes = lastWaveAddonClient.testAndAddSource(effectiveUrl)
        if (addonRes.isSuccess) {
            val added = addonRes.getOrThrow()
            val key = MornyeExtensionStore.addonKey(added.storageKey)
            extensionStore.appendKeyToPriorityIfMissing(key)
            return Result.success(
                AddSourceOutcome.AddedSource(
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
            )
        }

        // Fallback check: if the URL itself returns a ZIP (.sflx) archive directly
        val maybeZip = registryClient.downloadExtensionBytes(effectiveUrl, null)
        if (maybeZip.isSuccess) {
            val bytes = maybeZip.getOrThrow()
            if (bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte()) {
                return installFromBytes(bytes, effectiveUrl).map { ext ->
                    AddSourceOutcome.AddedSource(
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
                Timber.tag(TAG).w(
                    "Extension %s declares unrecognized/optional runtime features %s; installing in compatibility mode",
                    manifest.name,
                    missingFeatures.joinToString(", ")
                )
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

    private fun isLosslessStream(result: AddonStreamResult): Boolean {
        val fmt = result.format?.uppercase(Locale.US).orEmpty()
        val mime = result.mimeType?.lowercase(Locale.US).orEmpty()
        val uri = result.playableUri.lowercase(Locale.US)
        return fmt.contains("FLAC") ||
            fmt.contains("ALAC") ||
            fmt.contains("WAV") ||
            fmt.contains("PCM") ||
            fmt.contains("LOSSLESS") ||
            fmt.contains("HI_RES") ||
            fmt.contains("HIRES") ||
            mime.contains("flac") ||
            mime.contains("alac") ||
            mime.contains("wav") ||
            uri.contains(".flac") ||
            (result.bitDepth != null && result.bitDepth >= 16)
    }

    suspend fun resolveStreamForTrack(
        youtubeId: String,
        title: String,
        artist: String,
        durationMs: Long = 0L,
        explicitExtensionId: String? = null,
        explicitTrackId: String? = null,
        preferLossless: Boolean = false
    ): AddonStreamResult? = withContext(Dispatchers.IO) {
        val cooldownUntil = failedTrackCooldowns[youtubeId]
        if (cooldownUntil != null && System.currentTimeMillis() < cooldownUntil) {
            return@withContext null
        }
        if (lastWaveAddonClient.isTrackInFailedCooldown(youtubeId)) return@withContext null
        lastWaveAddonClient.getCachedStreamIfValid(youtubeId)?.let { return@withContext it }

        val dedupKey = "${youtubeId}_${preferLossless}"
        val newDeferred = CompletableDeferred<AddonStreamResult?>()
        val existing = inFlightResolutions.putIfAbsent(dedupKey, newDeferred)
        if (existing != null) {
            return@withContext runCatching { existing.await() }.getOrNull()
        }

        try {
            val resolved = resolveStreamForTrackInternal(
                youtubeId = youtubeId,
                title = title,
                artist = artist,
                durationMs = durationMs,
                explicitExtensionId = explicitExtensionId,
                explicitTrackId = explicitTrackId,
                preferLossless = preferLossless
            )
            if (resolved == null) {
                failedTrackCooldowns[youtubeId] = System.currentTimeMillis() + FAILED_TRACK_COOLDOWN_MS
            } else {
                failedTrackCooldowns.remove(youtubeId)
            }
            newDeferred.complete(resolved)
            resolved
        } catch (t: Throwable) {
            newDeferred.complete(null)
            throw t
        } finally {
            inFlightResolutions.remove(dedupKey, newDeferred)
        }
    }

    private suspend fun resolveStreamForTrackInternal(
        youtubeId: String,
        title: String,
        artist: String,
        durationMs: Long,
        explicitExtensionId: String?,
        explicitTrackId: String?,
        preferLossless: Boolean
    ): AddonStreamResult? {
        val resolvedExtRef = if (!explicitExtensionId.isNullOrBlank() && !explicitTrackId.isNullOrBlank()) {
            explicitExtensionId to explicitTrackId
        } else {
            jsRuntime.lookupTrackRef(youtubeId)
        }
        val resolvedAddonRef = lastWaveAddonClient.lookupAddonTrack(youtubeId)

        val enabledItems = getUnifiedSourcesSnapshot().filter { it.enabled }
        if (enabledItems.isEmpty() && resolvedExtRef == null && resolvedAddonRef == null) return null

        return withTimeoutOrNull(UNIFIED_RESOLUTION_BUDGET_MS) {
            // If playback was triggered directly from an extension search result, try that extension first
            if (resolvedExtRef != null) {
                val (targetExtId, targetTrackId) = resolvedExtRef
                val targetExt = extensionStore.getExtension(targetExtId)
                if (targetExt != null && targetExt.enabled && targetExt.providesStream) {
                    val settings = extensionStore.getExtensionSettings(targetExt.id)
                    val direct = jsRuntime.resolveStream(
                        ext = targetExt,
                        settings = settings,
                        title = title,
                        artist = artist,
                        durationMs = durationMs,
                        preferredQualityId = targetExt.selectedQualityId,
                        explicitTrackId = targetTrackId
                    )
                    if (direct != null) {
                        lastWaveAddonClient.registerActiveMetadataPublic(youtubeId, direct)
                        return@withTimeoutOrNull direct
                    }
                }
            }

            // If playback was triggered directly from an add-on search result, try that add-on first
            if (resolvedAddonRef != null) {
                val (storageKey, targetTrackId) = resolvedAddonRef
                val targetAddon = addonSourcesStore.getSources().firstOrNull { it.storageKey == storageKey }
                if (targetAddon != null && targetAddon.enabled) {
                    val direct = lastWaveAddonClient.resolveStreamByTrackId(targetAddon, youtubeId, targetTrackId)
                    if (direct != null) {
                        lastWaveAddonClient.registerActiveMetadataPublic(youtubeId, direct)
                        return@withTimeoutOrNull direct
                    }
                }
            }

            val now = System.currentTimeMillis()
            val health = _sourceHealthFlow.value
            val nonCircuitItems = enabledItems.filterNot { health[it.key]?.isCircuitOpen(now) == true }
            val candidates = nonCircuitItems.ifEmpty { enabledItems }

            coroutineScope {
                val resultsChannel = Channel<Pair<Int, AddonStreamResult?>>(candidates.size)
                val jobs = candidates.mapIndexed { index, item ->
                    launch(Dispatchers.IO) {
                        val startMs = System.currentTimeMillis()
                        val sourceBudgetMs = when {
                            item.kind == UnifiedSourceKind.ADDON -> ADDON_RESOLUTION_BUDGET_MS
                            item.extension?.manifest?.signedSession != null -> SIGNED_SOURCE_RESOLUTION_BUDGET_MS
                            else -> PER_SOURCE_RESOLUTION_BUDGET_MS
                        }
                        val result = withTimeoutOrNull(sourceBudgetMs) {
                            runCatching {
                                when (item.kind) {
                                    UnifiedSourceKind.ADDON -> {
                                        val src = item.addonSource ?: return@runCatching null
                                        lastWaveAddonClient.resolveStreamFromSingleSource(src, youtubeId, title, artist)
                                    }
                                    UnifiedSourceKind.EXTENSION -> {
                                        val ext = item.extension ?: return@runCatching null
                                        if (!ext.providesStream) return@runCatching null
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
                            }.onFailure { err ->
                                if (err !is kotlinx.coroutines.CancellationException) {
                                    recordSourceFailure(item.key, System.currentTimeMillis() - startMs, err.message)
                                }
                            }.getOrNull()
                        }
                        if (result != null) {
                            recordSourceSuccess(item.key, System.currentTimeMillis() - startMs)
                        }
                        resultsChannel.trySend(index to result)
                    }
                }

                var lossyFallbackIndex = Int.MAX_VALUE
                var lossyFallback: AddonStreamResult? = null
                var winner: AddonStreamResult? = null

                repeat(candidates.size) {
                    val (idx, result) = resultsChannel.receive()
                    if (result != null) {
                        if (!preferLossless || isLosslessStream(result)) {
                            winner = result
                            jobs.forEach { it.cancel() }
                            resultsChannel.close()
                            lastWaveAddonClient.registerActiveMetadataPublic(youtubeId, result)
                            return@coroutineScope result
                        } else if (idx < lossyFallbackIndex) {
                            lossyFallbackIndex = idx
                            lossyFallback = result
                        }
                    }
                }
                resultsChannel.close()
                val finalResult = winner ?: lossyFallback
                if (finalResult != null) {
                    lastWaveAddonClient.registerActiveMetadataPublic(youtubeId, finalResult)
                }
                finalResult
            }
        }
    }

    fun hasEnabledSources(): Boolean =
        getUnifiedSourcesSnapshot().any { it.enabled }

    fun getSearchableExtensionsOrdered(): List<InstalledMornyeExtension> =
        getUnifiedSourcesSnapshot()
            .filter { it.enabled && it.kind == UnifiedSourceKind.EXTENSION }
            .mapNotNull { it.extension }
            .filter { it.providesSearch }

    suspend fun searchWithAddon(
        storageKey: String,
        query: String,
        limit: Int = 20
    ): List<SearchResultItem> {
        val addon = addonSourcesStore.getSources().firstOrNull { it.storageKey == storageKey }
            ?: return emptyList()
        if (!addon.enabled) return emptyList()
        return lastWaveAddonClient.searchSongs(addon, query, limit)
    }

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
