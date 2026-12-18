package com.saurav.pixelmusic.data.addon

import android.content.Context
import android.net.Uri
import android.util.Base64
import android.util.LruCache
import androidx.media3.common.MimeTypes
import com.saurav.pixelmusic.edition.AddonStreamQualityInfo
import com.saurav.pixelmusic.edition.MuzoQuotaStatus
import com.saurav.pixelmusic.utils.extractArtistsFromTitle
import com.saurav.pixelmusic.utils.splitArtistsByDelimiters
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate
import java.time.ZoneOffset
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber
import java.io.File
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * PixelMusic external audio add-on client for resolving high-resolution stream sources.
 */
@Singleton
class PixelAddonClient @Inject constructor(
    @ApplicationContext private val context: Context,
    private val sourcesStore: AddonSourcesStore,
    private val matchStore: AddonMatchStore,
    private val monochromeSessionManager: MonochromeSessionManager,
    private val userPreferencesRepository: com.saurav.pixelmusic.data.preferences.UserPreferencesRepository
) {
    @Volatile
    private var activeCharDelimiters: List<String> =
        com.saurav.pixelmusic.data.preferences.UserPreferencesRepository.DEFAULT_ARTIST_DELIMITERS

    @Volatile
    private var activeWordDelimiters: List<String> =
        com.saurav.pixelmusic.data.preferences.UserPreferencesRepository.DEFAULT_ARTIST_WORD_DELIMITERS

    private suspend fun refreshActiveDelimiters() {
        runCatching {
            activeCharDelimiters = userPreferencesRepository.artistDelimitersFlow.first()
            activeWordDelimiters = userPreferencesRepository.artistWordDelimitersFlow.first()
        }
    }
    companion object {
        private const val TAG = "PixelAddonClient"
        private const val PIXELMUSIC_USER_AGENT = "PixelMusic/4.5 (Android)"
        private const val LASTWAVE_USER_AGENT = "LastWave-Player"

        private fun userAgentFor(rootUrl: String, sourceId: String? = null): String {
            val host = rootUrl.toHttpUrlOrNull()?.host?.lowercase(Locale.US).orEmpty()
            val isLastWave = sourceId.equals("com.lastwave.addon", ignoreCase = true) ||
                host == "addons.clashgram.org" || host == "lastwave.clashprojects.in" ||
                host.endsWith(".lastwave.clashprojects.in")
            return if (isLastWave) LASTWAVE_USER_AGENT else PIXELMUSIC_USER_AGENT
        }

        private fun safeHost(url: String): String =
            url.toHttpUrlOrNull()?.host?.lowercase(Locale.US) ?: "unknown-host"
        private const val MONOCHROME_SOURCE_ID = "monochrome-tracks"
        private const val MONOCHROME_API_ROOT = "https://apiv2.monochrome.st"
        private const val MUZO_DATA_API_SOURCE_ID = AddonSourcesStore.MUZO_DATA_API_SOURCE_ID
        private const val MUZO_DATA_API_ROOT = AddonSourcesStore.MUZO_DATA_API_ROOT_URL
        private const val STREAM_CACHE_TTL_MS = 30 * 60 * 1000L
        private const val FAILED_COOLDOWN_MS = 10 * 60 * 1000L
        private const val PLAYBACK_RESOLUTION_BUDGET_MS = 12_000L
        private const val PER_SOURCE_TIMEOUT_MS = 5_500L
        private const val HIGHER_PRIORITY_GRACE_MS = 1_200L
        private const val CIRCUIT_BREAKER_THRESHOLD = 3
        private const val CIRCUIT_BREAKER_COOLDOWN_MS = 5 * 60 * 1000L
        private const val MONOCHROME_PLAYBACK_SESSION_WAIT_MS = 3_500L
        private val LOSSLESS_TIER_QUALITY_VALUES = setOf(
            "hi_res_lossless", "hires_lossless", "hi_res", "hires",
            "lossless", "flac", "max"
        )
        private val ENCRYPTION_FIELD_NAMES = listOf(
            "encryption", "encryptionType", "encryptionKey", "contentKey",
            "decryptionKey", "cencKey", "key", "keyId", "cipher", "iv",
            "drm", "licenseUrl", "licenseServer", "widevine", "fairplay",
            "playready", "hybrid", "cenc"
        )
        private val PREFERRED_QUALITY_VALUES = listOf(
            "hi_res_lossless", "hires_lossless", "hi_res", "hires",
            "lossless", "flac", "max", "high"
        )

        /**
         * FLAC is a codec/container claim, not something that can be established from
         * a URL suffix or a provider-supplied MIME type. Require the native FLAC marker
         * before passing a stream advertised as FLAC to Media3.
         */
        internal fun declaresFlac(format: String?, mimeType: String?): Boolean {
            return sequenceOf(format, mimeType)
                .filterNotNull()
                .any { it.substringBefore(';').contains("flac", ignoreCase = true) }
        }

        internal fun hasFlacSignature(bytes: ByteArray, length: Int): Boolean {
            if (length >= 4 &&
                bytes[0] == 'f'.code.toByte() &&
                bytes[1] == 'L'.code.toByte() &&
                bytes[2] == 'a'.code.toByte() &&
                bytes[3] == 'C'.code.toByte()
            ) {
                return true
            }
            // Accept ISO BMFF / MP4-wrapped FLAC ("ftyp" container carrying "fLaC" or "dfLa" box),
            // while still rejecting lossy "mp4a"/AAC streams mislabeled as FLAC.
            if (length >= 16 &&
                bytes[4] == 'f'.code.toByte() &&
                bytes[5] == 't'.code.toByte() &&
                bytes[6] == 'y'.code.toByte() &&
                bytes[7] == 'p'.code.toByte()
            ) {
                var i = 8
                while (i + 4 <= length) {
                    val isFlacAtom = bytes[i] == 'f'.code.toByte() &&
                        bytes[i + 1] == 'L'.code.toByte() &&
                        bytes[i + 2] == 'a'.code.toByte() &&
                        bytes[i + 3] == 'C'.code.toByte()
                    val isDflaAtom = bytes[i] == 'd'.code.toByte() &&
                        bytes[i + 1] == 'f'.code.toByte() &&
                        bytes[i + 2] == 'L'.code.toByte() &&
                        bytes[i + 3] == 'a'.code.toByte()
                    if (isFlacAtom || isDflaAtom) return true
                    i++
                }
            }
            return false
        }

        private val TITLE_NOISE_REGEX = Regex(
            """(\s*[\(\[](?:official\s*(?:music\s*)?(?:video|audio|lyric\s*video|visualizer)|lyrics?|audio|hd|4k|hq|mv|explicit|clean\s*version)[\)\]])+""",
            RegexOption.IGNORE_CASE
        )
        private val FEAT_REGEX = Regex("""\s*[\(\[]?(?:feat\.?|ft\.?|featuring)\s+[^\)\]]+[\)\]]?""", RegexOption.IGNORE_CASE)
        private val NON_ALNUM_REGEX = Regex("""[^\p{L}\p{N}\s]""")
        private val MULTISPACE_REGEX = Regex("""\s+""")
        private val VERSION_MARKERS = listOf(
            "remix", "live", "acoustic", "instrumental", "karaoke",
            "cover", "sped up", "slowed", "reverb", "8d", "acapella", "a cappella"
        )
    }

    private data class CachedStreamEntry(
        val result: AddonStreamResult,
        val cachedAtMs: Long
    )

    private data class SourceCircuitState(
        val consecutiveFailures: Int = 0,
        val openUntilMs: Long = 0L
    )

    private data class LosslessStreamInfo(
        val format: String,
        val mimeType: String,
        val sampleRate: Int?,
        val bitDepth: Int?
    )

    private sealed interface LosslessProbeResult {
        data class Success(val info: LosslessStreamInfo) : LosslessProbeResult
        data object Unauthorized : LosslessProbeResult
        data object Failed : LosslessProbeResult
    }

    val monochromeSessionState = monochromeSessionManager.sessionState

    fun prewarmMonochromeSessionIfNeeded() {
        val monochromeEnabled = sourcesStore.getEnabledAddonSources().any { it.id == MONOCHROME_SOURCE_ID }
        if (!monochromeEnabled) return
        monochromeSessionManager.triggerBackgroundPrewarm()
    }

    suspend fun completeMonochromeVerification(token: String): Result<String> {
        val result = monochromeSessionManager.exchangeTurnstileToken(token)
        if (result.isSuccess) {
            clearCaches()
        }
        return result
    }



    private val playbackHttpClient: OkHttpClient by lazy {
        com.saurav.pixelmusic.data.network.NetworkProxyConfig.applyTo(OkHttpClient.Builder())
            .connectionPool(okhttp3.ConnectionPool(8, 3, TimeUnit.MINUTES))
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .fastFallback(true)
            .followRedirects(true)
            .retryOnConnectionFailure(true)
            .build()
    }

    private val testHttpClient: OkHttpClient by lazy {
        com.saurav.pixelmusic.data.network.NetworkProxyConfig.applyTo(OkHttpClient.Builder())
            .connectionPool(okhttp3.ConnectionPool(4, 2, TimeUnit.MINUTES))
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(18, TimeUnit.SECONDS)
            .fastFallback(true)
            .followRedirects(true)
            .retryOnConnectionFailure(true)
            .build()
    }

    private val streamCache = LruCache<String, CachedStreamEntry>(64)
    private val activeQualityById = ConcurrentHashMap<String, AddonStreamQualityInfo>()
    private val activeMimeById = ConcurrentHashMap<String, String>()
    private val activeHeadersByUri = ConcurrentHashMap<String, Map<String, String>>()
    private val activeAddonUris = ConcurrentHashMap.newKeySet<String>()
    private val failedTrackCooldown = ConcurrentHashMap<String, Long>()
    private val sourceCircuitStates = ConcurrentHashMap<String, SourceCircuitState>()
    @Volatile
    private var preferMonochromeTracksEndpointFirst: Boolean = false

    private val quotaPrefs by lazy {
        context.getSharedPreferences("pixelmusic_muzo_quota_prefs", Context.MODE_PRIVATE)
    }
    private val _muzoQuotaExhausted = MutableStateFlow(false)
    val muzoQuotaExhaustedFlow: StateFlow<Boolean> = _muzoQuotaExhausted.asStateFlow()

    private fun currentUtcDateKey(): String = LocalDate.now(ZoneOffset.UTC).toString()

    private fun isMuzoBackedSource(source: AddonSource): Boolean {
        if (source.id == MUZO_DATA_API_SOURCE_ID) return true
        val host = source.rootUrl.toHttpUrlOrNull()?.host?.lowercase(Locale.US).orEmpty()
        return host == "kouzu.in" || host.endsWith(".kouzu.in") ||
            host.contains("muzo") || source.name.contains("muzo", ignoreCase = true)
    }

    private fun ensureQuotaDateCurrent() {
        val today = currentUtcDateKey()
        if (quotaPrefs.getString("quota_utc_date", null) != today) {
            quotaPrefs.edit()
                .putString("quota_utc_date", today)
                .putInt("quota_used_today", 0)
                .putBoolean("quota_rate_limited", false)
                .apply()
            _muzoQuotaExhausted.value = false
        }
    }

    private fun recordMuzoRequest(source: AddonSource, rateLimited: Boolean) {
        if (!isMuzoBackedSource(source)) return
        ensureQuotaDateCurrent()
        val dailyLimit = quotaPrefs.getInt("quota_daily_limit", 100).coerceAtLeast(1)
        val currentUsed = quotaPrefs.getInt("quota_used_today", 0)
        val newUsed = if (rateLimited) maxOf(currentUsed, dailyLimit) else (currentUsed + 1)
        val exhausted = rateLimited || newUsed >= dailyLimit
        quotaPrefs.edit()
            .putString("quota_utc_date", currentUtcDateKey())
            .putInt("quota_used_today", newUsed)
            .putBoolean("quota_rate_limited", rateLimited || quotaPrefs.getBoolean("quota_rate_limited", false))
            .apply()
        _muzoQuotaExhausted.value = exhausted
    }

    suspend fun fetchMuzoQuotaStatus(): MuzoQuotaStatus? = withContext(Dispatchers.IO) {
        ensureQuotaDateCurrent()
        val enabledSources = sourcesStore.getEnabledAddonSources()
        val apiSource = enabledSources.firstOrNull { it.id == MUZO_DATA_API_SOURCE_ID }
        if (apiSource != null) {
            val apiKey = apiSource.defaultSettings["apiKey"]?.trim().orEmpty()
            if (apiKey.isNotBlank()) {
                val remoteStatus = runCatching {
                    val usageUrl = buildEndpointUrl(MUZO_DATA_API_ROOT, listOf("api", "v1", "user", "usage"))
                    val request = Request.Builder()
                        .url(usageUrl)
                        .header("Accept", "application/json")
                        .header("X-API-Key", apiKey)
                        .header("User-Agent", PIXELMUSIC_USER_AGENT)
                        .get()
                        .build()
                    testHttpClient.newCall(request).execute().use { response ->
                        if (response.code == 429) {
                            recordMuzoRequest(apiSource, rateLimited = true)
                            val limit = quotaPrefs.getInt("quota_daily_limit", 100).coerceAtLeast(1)
                            return@use MuzoQuotaStatus(
                                sourceName = apiSource.name,
                                usageToday = limit,
                                dailyLimit = limit,
                                remainingToday = 0,
                                isExhausted = true,
                                isEstimated = false,
                                isApiKeyBacked = true
                            )
                        }
                        if (!response.isSuccessful) return@use null
                        val body = response.body.string().trim()
                        if (body.isBlank()) return@use null
                        val json = JSONObject(body)
                        val dailyLimit = json.optInt("dailyLimit", 100).coerceAtLeast(1)
                        val usageToday = json.optInt("usageToday", -1)
                        val remainingRaw = json.optInt("remainingToday", -1)
                        val resolvedUsed = when {
                            usageToday >= 0 -> usageToday
                            remainingRaw >= 0 -> (dailyLimit - remainingRaw).coerceAtLeast(0)
                            else -> quotaPrefs.getInt("quota_used_today", 0)
                        }
                        val resolvedRemaining = if (remainingRaw >= 0) {
                            remainingRaw.coerceAtLeast(0)
                        } else {
                            (dailyLimit - resolvedUsed).coerceAtLeast(0)
                        }
                        val exhausted = resolvedRemaining <= 0
                        quotaPrefs.edit()
                            .putString("quota_utc_date", currentUtcDateKey())
                            .putInt("quota_daily_limit", dailyLimit)
                            .putInt("quota_used_today", resolvedUsed)
                            .putBoolean("quota_rate_limited", exhausted)
                            .apply()
                        _muzoQuotaExhausted.value = exhausted
                        MuzoQuotaStatus(
                            sourceName = apiSource.name,
                            usageToday = resolvedUsed,
                            dailyLimit = dailyLimit,
                            remainingToday = resolvedRemaining,
                            isExhausted = exhausted,
                            isEstimated = false,
                            isApiKeyBacked = true
                        )
                    }
                }.getOrNull()
                if (remoteStatus != null) return@withContext remoteStatus
            }
        }

        val muzoSource = apiSource ?: enabledSources.firstOrNull { isMuzoBackedSource(it) }
        if (muzoSource == null) {
            _muzoQuotaExhausted.value = false
            return@withContext null
        }

        val dailyLimit = quotaPrefs.getInt("quota_daily_limit", 100).coerceAtLeast(1)
        val used = quotaPrefs.getInt("quota_used_today", 0).coerceAtLeast(0)
        val rateLimited = quotaPrefs.getBoolean("quota_rate_limited", false)
        val remaining = if (rateLimited) 0 else (dailyLimit - used).coerceAtLeast(0)
        val exhausted = rateLimited || remaining <= 0
        _muzoQuotaExhausted.value = exhausted
        MuzoQuotaStatus(
            sourceName = muzoSource.name,
            usageToday = if (rateLimited) maxOf(used, dailyLimit) else used,
            dailyLimit = dailyLimit,
            remainingToday = remaining,
            isExhausted = exhausted,
            isEstimated = true,
            isApiKeyBacked = muzoSource.id == MUZO_DATA_API_SOURCE_ID
        )
    }

    private val providers: List<AudioSourceProvider> by lazy {
        listOf(
            object : AudioSourceProvider {
                override fun supports(source: AddonSource): Boolean = source.id == MONOCHROME_SOURCE_ID
                override suspend fun searchTracks(source: AddonSource, query: String): List<AddonSearchTrack>? =
                    searchMonochromeTracks(source, query)
                override suspend fun fetchStream(source: AddonSource, youtubeId: String, trackId: String): AddonStreamResult? =
                    fetchMonochromeStream(source, trackId)
                override suspend fun healthCheck(source: AddonSource): SourceHealthResult =
                    checkMonochromeHealth(source)
            },
            object : AudioSourceProvider {
                override fun supports(source: AddonSource): Boolean = source.id == MUZO_DATA_API_SOURCE_ID
                override suspend fun searchTracks(source: AddonSource, query: String): List<AddonSearchTrack>? =
                    emptyList()
                override suspend fun fetchStream(source: AddonSource, youtubeId: String, trackId: String): AddonStreamResult? =
                    fetchMuzoApiStream(source, youtubeId)
                override suspend fun healthCheck(source: AddonSource): SourceHealthResult =
                    checkMuzoApiHealth(source)
            },
            object : AudioSourceProvider {
                override fun supports(source: AddonSource): Boolean = true
                override suspend fun searchTracks(source: AddonSource, query: String): List<AddonSearchTrack>? =
                    searchGenericAddonTracks(source, query)
                override suspend fun fetchStream(source: AddonSource, youtubeId: String, trackId: String): AddonStreamResult? =
                    fetchGenericAddonStream(source, youtubeId, trackId)
                override suspend fun healthCheck(source: AddonSource): SourceHealthResult =
                    checkGenericAddonHealth(source)
            }
        )
    }

    private fun providerFor(source: AddonSource): AudioSourceProvider =
        providers.first { it.supports(source) }

    private fun isCircuitOpen(storageKey: String): Boolean {
        val state = sourceCircuitStates[storageKey] ?: return false
        if (state.openUntilMs <= 0L) return false
        if (System.currentTimeMillis() >= state.openUntilMs) {
            sourceCircuitStates.remove(storageKey)
            return false
        }
        return true
    }

    private fun recordSourceSuccess(storageKey: String) {
        sourceCircuitStates.remove(storageKey)
    }

    private fun recordSourceFailure(storageKey: String) {
        sourceCircuitStates.compute(storageKey) { _, prev ->
            val count = (prev?.consecutiveFailures ?: 0) + 1
            if (count >= CIRCUIT_BREAKER_THRESHOLD) {
                SourceCircuitState(
                    consecutiveFailures = count,
                    openUntilMs = System.currentTimeMillis() + CIRCUIT_BREAKER_COOLDOWN_MS
                )
            } else {
                SourceCircuitState(consecutiveFailures = count, openUntilMs = 0L)
            }
        }
    }

    fun resetCircuitBreaker(storageKey: String) {
        sourceCircuitStates.remove(storageKey)
    }

    fun clearMatchCacheForSource(storageKey: String) {
        matchStore.removeMatchesForSource(storageKey)
        clearCaches()
    }

    suspend fun testSource(source: AddonSource): SourceHealthResult = withContext(Dispatchers.IO) {
        val result = runCatching { providerFor(source).healthCheck(source) }.getOrElse { err ->
            SourceHealthResult(
                ok = false,
                latencyMs = 0L,
                message = err.message?.takeIf { it.isNotBlank() } ?: "Health check failed"
            )
        }
        if (result.ok) {
            resetCircuitBreaker(source.storageKey)
        }
        result
    }

    fun normalizeRootUrl(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return null
        val withScheme = if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            trimmed
        } else {
            "https://$trimmed"
        }
        val parsed = withScheme.toHttpUrlOrNull() ?: return null
        val pathSegments = parsed.pathSegments.toMutableList()
        while (pathSegments.isNotEmpty() && pathSegments.last().isEmpty()) {
            pathSegments.removeAt(pathSegments.lastIndex)
        }
        if (pathSegments.isNotEmpty() && pathSegments.last().equals("manifest.json", ignoreCase = true)) {
            pathSegments.removeAt(pathSegments.lastIndex)
        }
        val builder = parsed.newBuilder()
        val cleanPath = if (pathSegments.isEmpty()) "" else "/" + pathSegments.joinToString("/")
        builder.encodedPath(cleanPath.ifEmpty { "/" })
        val normalized = builder.build().toString()
        return if (normalized.endsWith("/")) normalized.dropLast(1) else normalized
    }

    suspend fun fetchManifest(rawUrl: String): Result<Pair<AddonManifest, String>> = withContext(Dispatchers.IO) {
        val rootUrl = normalizeRootUrl(rawUrl)
            ?: return@withContext Result.failure(IllegalArgumentException("Invalid add-on URL"))

        runCatching {
            val manifestUrl = buildEndpointUrl(rootUrl, listOf("manifest.json"))
            val request = Request.Builder()
                .url(manifestUrl)
                .header("Accept", "application/json")
                .header("User-Agent", userAgentFor(rootUrl))
                .get()
                .build()

            testHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    error("Server returned HTTP ${response.code}")
                }
                val body = response.body.string().trim()
                if (body.isBlank()) error("Empty manifest response")
                val json = JSONObject(body)
                if (json.optBoolean("bitchordAuth", false)) {
                    error("This add-on requires app-specific authentication and cannot be used in PixelMusic")
                }
                val id = json.optString("id").trim()
                val name = json.optString("name").trim().ifBlank { id }
                val version = json.optString("version").trim().ifBlank { "1.0.0" }
                if (id.isBlank()) error("Manifest missing required 'id' field")

                val resources = parseResources(json.optJSONArray("resources"))
                if (!resources.containsAll(listOf("search", "stream"))) {
                    error("Manifest must declare both 'search' and 'stream' resources")
                }
                val defaultSettings = parseManifestSettings(json.optJSONArray("settings"))

                AddonManifest(
                    id = id,
                    name = name,
                    version = version,
                    resources = resources,
                    defaultSettings = defaultSettings
                ) to rootUrl
            }
        }
    }

    internal fun isLikelyMuzoApiKey(rawInput: String): Boolean {
        val trimmed = rawInput.trim()
        if (trimmed.isBlank() || trimmed.any { it.isWhitespace() }) return false
        if (trimmed.startsWith("muzo_", ignoreCase = true)) return true
        if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            return false
        }
        return !trimmed.contains('.') && !trimmed.contains('/') && trimmed.length >= 16
    }

    private suspend fun validateMuzoApiKey(apiKey: String): Result<String?> = withContext(Dispatchers.IO) {
        runCatching {
            val usageUrl = buildEndpointUrl(MUZO_DATA_API_ROOT, listOf("api", "v1", "user", "usage"))
            val request = Request.Builder()
                .url(usageUrl)
                .header("Accept", "application/json")
                .header("X-API-Key", apiKey)
                .header("User-Agent", PIXELMUSIC_USER_AGENT)
                .get()
                .build()

            testHttpClient.newCall(request).execute().use { response ->
                if (response.code == 401 || response.code == 403) {
                    error("Invalid or revoked Muzo Data API key (HTTP ${response.code})")
                }
                if (!response.isSuccessful) {
                    error("Muzo Data returned HTTP ${response.code}")
                }
                val body = response.body.string().trim()
                if (body.isBlank()) return@use null
                val json = runCatching { JSONObject(body) }.getOrNull() ?: return@use null
                val remaining = json.optInt("remainingToday", -1)
                val dailyLimit = json.optInt("dailyLimit", -1)
                if (remaining >= 0 && dailyLimit > 0) {
                    "$remaining/$dailyLimit credits left today"
                } else {
                    null
                }
            }
        }
    }

    suspend fun testAndAddSource(rawInput: String): Result<AddSourceOutcome> {
        val trimmed = rawInput.trim()
        if (trimmed.isBlank()) {
            return Result.failure(IllegalArgumentException("Enter an add-on URL or Muzo Data API key"))
        }
        if (isLikelyMuzoApiKey(trimmed)) {
            return validateMuzoApiKey(trimmed).map { quotaDetail ->
                sourcesStore.addOrUpdateMuzoApiKey(trimmed, quotaDetail)
            }
        }
        val manifestResult = fetchManifest(trimmed)
        return manifestResult.map { (manifest, normalizedUrl) ->
            sourcesStore.addOrUpdateSource(manifest, normalizedUrl)
        }
    }

    /**
     * Instant O(1) lookup of a fresh cached lossless stream for [youtubeId], used so repeated
     * or prefetched plays start directly in lossless without a YouTube Music fast-start.
     */
    fun getCachedStreamForTrack(youtubeId: String): AddonStreamResult? {
        val enabledSources = sourcesStore.getEnabledAddonSources()
        if (enabledSources.isEmpty()) return null
        val cleanId = youtubeId.removePrefix("youtube://").removePrefix("youtube_")
        val enabledSourceIds = enabledSources.map { it.id }.toSet()
        val cached = streamCache.get(cleanId) ?: return null
        if (cached.result.sourceId !in enabledSourceIds) return null
        if ((System.currentTimeMillis() - cached.cachedAtMs) >= STREAM_CACHE_TTL_MS) return null
        if (cached.result.isDashManifest && !File(Uri.parse(cached.result.playableUri).path.orEmpty()).exists()) {
            return null
        }
        registerActiveMetadata(cleanId, cached.result)
        return cached.result
    }

    fun hasEnabledSources(): Boolean = sourcesStore.getEnabledAddonSources().isNotEmpty()

    fun evictCachedStream(youtubeId: String) {
        val cleanId = youtubeId.removePrefix("youtube://").removePrefix("youtube_")
        streamCache.remove(cleanId)
    }

    suspend fun resolveStreamFromSingleSource(
        source: AddonSource,
        youtubeId: String,
        title: String,
        artist: String,
        durationSec: Int? = null,
        album: String? = null
    ): AddonStreamResult? = withContext(Dispatchers.IO) {
        if (!source.enabled || source.storageKey == AddonSourcesStore.BUILTIN_TELEGRAM_STORAGE_KEY) {
            return@withContext null
        }
        val cleanId = youtubeId.removePrefix("youtube://").removePrefix("youtube_")
        val cached = streamCache.get(cleanId)
        if (cached != null &&
            cached.result.sourceId == source.id &&
            (System.currentTimeMillis() - cached.cachedAtMs) < STREAM_CACHE_TTL_MS &&
            (!cached.result.isDashManifest || File(Uri.parse(cached.result.playableUri).path.orEmpty()).exists())
        ) {
            registerActiveMetadata(cleanId, cached.result)
            return@withContext cached.result
        }

        refreshActiveDelimiters()
        val cleanTitle = cleanTitleForSearch(title)
        val cleanArtist = cleanArtistForSearch(artist)
        val searchQuery = listOf(cleanTitle, cleanArtist)
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .trim()

        val result = runCatching {
            withTimeoutOrNull(PER_SOURCE_TIMEOUT_MS) {
                resolveFromSource(
                    source = source,
                    youtubeId = cleanId,
                    searchQuery = searchQuery,
                    cleanTitle = cleanTitle,
                    cleanArtist = cleanArtist,
                    targetDurationSec = durationSec,
                    targetAlbum = album
                )
            }
        }.onFailure { err ->
            if (err is kotlinx.coroutines.CancellationException) throw err
            Timber.tag(TAG).w(
                "Add-on %s resolution failed (%s); continuing order",
                source.name,
                err.javaClass.simpleName
            )
        }.getOrNull()

        if (result != null) {
            Timber.tag(TAG).i(
                "Lossless resolved from %s: format=%s host=%s",
                result.sourceName,
                result.format,
                safeHost(result.playableUri)
            )
            streamCache.put(cleanId, CachedStreamEntry(result, System.currentTimeMillis()))
            registerActiveMetadata(cleanId, result)
        }
        result
    }

    suspend fun resolveStreamForTrack(
        youtubeId: String,
        title: String,
        artist: String,
        durationSec: Int? = null,
        album: String? = null,
        sequential: Boolean = false
    ): AddonStreamResult? = withContext(Dispatchers.IO) {
        val enabledSources = sourcesStore.getEnabledAddonSources()
        // Add-on roots may contain private per-user bearer tokens. Never log full URLs.
        Timber.tag(TAG).i(
            "Lossless resolution requested: title=%s, enabledSources=%s",
            title,
            enabledSources.map { "${it.name}:${it.enabled}:${safeHost(it.rootUrl)}" }
        )
        if (enabledSources.isEmpty()) {
            Timber.tag(TAG).w("Lossless resolution skipped: no enabled add-on sources")
            return@withContext null
        }

        val cleanId = youtubeId.removePrefix("youtube://").removePrefix("youtube_")
        val failedUntil = failedTrackCooldown[cleanId]
        if (failedUntil != null) {
            if (System.currentTimeMillis() < failedUntil) {
                return@withContext null
            } else {
                failedTrackCooldown.remove(cleanId)
            }
        }

        val enabledSourceIds = enabledSources.map { it.id }.toSet()
        val cached = streamCache.get(cleanId)
        if (cached != null &&
            cached.result.sourceId in enabledSourceIds &&
            (System.currentTimeMillis() - cached.cachedAtMs) < STREAM_CACHE_TTL_MS
        ) {
            if (!cached.result.isDashManifest || File(Uri.parse(cached.result.playableUri).path.orEmpty()).exists()) {
                registerActiveMetadata(cleanId, cached.result)
                return@withContext cached.result
            }
        }

        refreshActiveDelimiters()
        val cleanTitle = cleanTitleForSearch(title)
        val cleanArtist = cleanArtistForSearch(artist)
        val searchQuery = listOf(cleanTitle, cleanArtist)
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .trim()

        // Sequential mode (used during background fast-start upgrade so add-ons are checked
        // one by one in configured priority order without hammering all sources simultaneously).
        if (sequential) {
            for (source in enabledSources) {
                val result = runCatching {
                    withTimeoutOrNull(PER_SOURCE_TIMEOUT_MS) {
                        resolveFromSource(
                            source = source,
                            youtubeId = cleanId,
                            searchQuery = searchQuery,
                            cleanTitle = cleanTitle,
                            cleanArtist = cleanArtist,
                            targetDurationSec = durationSec,
                            targetAlbum = album
                        )
                    }
                }.onFailure { err ->
                    if (err is kotlinx.coroutines.CancellationException) throw err
                    Timber.tag(TAG).w(
                        "Add-on %s resolution failed (%s); trying next add-on",
                        source.name,
                        err.javaClass.simpleName
                    )
                }.getOrNull()
                if (result != null) {
                    Timber.tag(TAG).i(
                        "Lossless resolved sequentially: source=%s format=%s host=%s",
                        result.sourceName,
                        result.format,
                        safeHost(result.playableUri)
                    )
                    streamCache.put(cleanId, CachedStreamEntry(result, System.currentTimeMillis()))
                    registerActiveMetadata(cleanId, result)
                    return@withContext result
                }
            }
            Timber.tag(TAG).w("Lossless resolution failed for title=%s across %d enabled source(s)", title, enabledSources.size)
            return@withContext null
        }

        // Priority-aware parallel provider race (matching Mochy's ProviderRace):
        // Launch all enabled sources concurrently; if a lower-priority source succeeds first,
        // wait at most HIGHER_PRIORITY_GRACE_MS for any higher-ranked source before accepting it
        // and cancelling the rest.
        val winner: AddonStreamResult? = coroutineScope {
            val jobs: List<Pair<AddonSource, Deferred<AddonStreamResult?>>> = enabledSources.map { source ->
                source to async(Dispatchers.IO) {
                    runCatching {
                        withTimeoutOrNull(PER_SOURCE_TIMEOUT_MS) {
                            resolveFromSource(
                                source = source,
                                youtubeId = cleanId,
                                searchQuery = searchQuery,
                                cleanTitle = cleanTitle,
                                cleanArtist = cleanArtist,
                                targetDurationSec = durationSec,
                                targetAlbum = album
                            )
                        }
                    }.onFailure { err ->
                        if (err is kotlinx.coroutines.CancellationException) throw err
                        Timber.tag(TAG).w(
                            "Add-on %s resolution failed (%s); continuing fallback",
                            source.name,
                            err.javaClass.simpleName
                        )
                    }.getOrNull()
                }
            }

            try {
                val pending = jobs.toMutableList()
                var best: AddonStreamResult? = null
                val startedNs = System.nanoTime()
                fun elapsedMs(): Long = (System.nanoTime() - startedNs) / 1_000_000L
                var deadlineMs = PLAYBACK_RESOLUTION_BUDGET_MS

                while (pending.isNotEmpty()) {
                    val remaining = deadlineMs - elapsedMs()
                    if (remaining <= 0L) break
                    val completed = withTimeoutOrNull(remaining) {
                        select<Pair<Int, AddonStreamResult?>> {
                            pending.forEachIndexed { idx, (_, deferred) ->
                                deferred.onAwait { idx to it }
                            }
                        }
                    } ?: break

                    val (idx, result) = completed
                    pending.removeAt(idx)
                    if (result != null) {
                        best = result
                        // Cancel and drop all lower-priority sources; give higher-priority sources a short grace window.
                        if (idx < pending.size) {
                            pending.subList(idx, pending.size).forEach { it.second.cancel() }
                            pending.subList(idx, pending.size).clear()
                        }
                        if (pending.isEmpty()) break
                        deadlineMs = minOf(deadlineMs, elapsedMs() + HIGHER_PRIORITY_GRACE_MS)
                    }
                }
                best
            } finally {
                jobs.forEach { it.second.cancel() }
            }
        }

        if (winner != null) {
            Timber.tag(TAG).i(
                "Lossless resolved: source=%s format=%s host=%s",
                winner.sourceName,
                winner.format,
                safeHost(winner.playableUri)
            )
            streamCache.put(cleanId, CachedStreamEntry(winner, System.currentTimeMillis()))
            registerActiveMetadata(cleanId, winner)
            winner
        } else {
            Timber.tag(TAG).w("Lossless resolution failed for title=%s across %d enabled source(s)", title, enabledSources.size)
            null
        }
    }

    private suspend fun resolveFromSource(
        source: AddonSource,
        youtubeId: String,
        searchQuery: String,
        cleanTitle: String,
        cleanArtist: String,
        targetDurationSec: Int? = null,
        targetAlbum: String? = null
    ): AddonStreamResult? {
        if (source.id == MUZO_DATA_API_SOURCE_ID) {
            return fetchMuzoApiStream(source, youtubeId)
        }
        val now = System.currentTimeMillis()
        when (val stored = matchStore.getMatch(source.storageKey, youtubeId)) {
            is AddonMatchRecord.Matched -> {
                val directResult = runCatching {
                    fetchStream(source, youtubeId, stored.trackId)
                }.getOrNull()
                if (directResult != null) {
                    val merged = directResult.copy(
                        format = directResult.format ?: stored.format,
                        bitDepth = directResult.bitDepth ?: stored.bitDepth,
                        sampleRate = directResult.sampleRate ?: stored.sampleRate
                    )
                    if (merged.format != stored.format ||
                        merged.bitDepth != stored.bitDepth ||
                        merged.sampleRate != stored.sampleRate
                    ) {
                        matchStore.saveMatch(
                            source.storageKey,
                            youtubeId,
                            stored.copy(
                                format = merged.format,
                                bitDepth = merged.bitDepth,
                                sampleRate = merged.sampleRate,
                                sourceName = merged.sourceName
                            )
                        )
                    }
                    return merged
                }
                if (searchQuery.isBlank()) return null
                return searchAndFetchFromSource(
                    source, youtubeId, searchQuery, cleanTitle, cleanArtist, targetDurationSec, targetAlbum
                )
            }

            is AddonMatchRecord.NoMatch -> {
                if (now - stored.checkedAtMs < AddonMatchStore.NO_MATCH_RETRY_INTERVAL_MS) {
                    return null
                }
                if (searchQuery.isBlank()) return null
                return searchAndFetchFromSource(
                    source, youtubeId, searchQuery, cleanTitle, cleanArtist, targetDurationSec, targetAlbum
                )
            }

            null -> {
                if (searchQuery.isBlank()) return null
                return searchAndFetchFromSource(
                    source, youtubeId, searchQuery, cleanTitle, cleanArtist, targetDurationSec, targetAlbum
                )
            }
        }
    }

    private suspend fun searchAndFetchFromSource(
        source: AddonSource,
        youtubeId: String,
        searchQuery: String,
        cleanTitle: String,
        cleanArtist: String,
        targetDurationSec: Int? = null,
        targetAlbum: String? = null
    ): AddonStreamResult? {
        var candidates = searchTracks(source, searchQuery) ?: return null
        if (candidates.isEmpty() && cleanTitle.isNotBlank() && !cleanTitle.equals(searchQuery, ignoreCase = true)) {
            candidates = searchTracks(source, cleanTitle) ?: return null
        }
        if (candidates.isEmpty()) {
            matchStore.saveNoMatch(source.storageKey, youtubeId)
            return null
        }

        val bestMatch = findBestMatch(cleanTitle, cleanArtist, candidates, targetDurationSec, targetAlbum)
        if (bestMatch == null) {
            matchStore.saveNoMatch(source.storageKey, youtubeId)
            return null
        }

        val streamResult = fetchStream(source, youtubeId, bestMatch.id)
            ?: bestMatch.streamUrl?.takeIf { it.startsWith("http", ignoreCase = true) }?.let { directUrl ->
                if (!probePlayableAudioUrl(
                        directUrl,
                        emptyMap(),
                        expectedFormat = bestMatch.format
                    )
                ) return@let null
                AddonStreamResult(
                    playableUri = directUrl,
                    mimeType = inferMimeType(bestMatch.format, null, directUrl),
                    format = bestMatch.format?.uppercase(Locale.US),
                    bitDepth = null,
                    sampleRate = null,
                    bitrate = null,
                    headers = emptyMap(),
                    sourceId = source.id,
                    sourceName = source.name,
                    isDashManifest = false
                )
            }

        if (streamResult != null) {
            matchStore.saveMatch(
                source.storageKey,
                youtubeId,
                AddonMatchRecord.Matched(
                    trackId = bestMatch.id,
                    format = streamResult.format,
                    bitDepth = streamResult.bitDepth,
                    sampleRate = streamResult.sampleRate,
                    sourceName = streamResult.sourceName,
                    matchedAtMs = System.currentTimeMillis()
                )
            )
        }
        return streamResult
    }

    private fun effectiveLosslessQualityParam(source: AddonSource): String {
        val configured = source.defaultSettings["quality"]?.trim()
        return if (!configured.isNullOrBlank() && configured.lowercase(Locale.US) in LOSSLESS_TIER_QUALITY_VALUES) {
            configured
        } else {
            "lossless"
        }
    }

    private suspend fun searchTracks(source: AddonSource, query: String): List<AddonSearchTrack>? =
        providerFor(source).searchTracks(source, query)

    private fun searchGenericAddonTracks(source: AddonSource, query: String): List<AddonSearchTrack>? {
        val params = LinkedHashMap<String, String>(source.defaultSettings).apply {
            put("q", query)
            // Preserve Hi-Res / 24-bit quality if declared in manifest, while preventing
            // non-lossless defaults from silently downgrading PixelMusic's Lossless tier.
            put("quality", effectiveLosslessQualityParam(source))
            // Atmos is opt-in and is never requested by the stereo Lossless route.
            put("atmos", "none")
        }
        val searchUrl = buildEndpointUrl(
            rootUrl = source.rootUrl,
            extraPathSegments = listOf("search"),
            queryParams = params
        )
        val request = Request.Builder()
            .url(searchUrl)
            .header("Accept", "application/json")
            .header("User-Agent", userAgentFor(source.rootUrl, source.id))
            .get()
            .build()

        playbackHttpClient.newCall(request).execute().use { response ->
            if (response.code == 429 && isMuzoBackedSource(source)) {
                recordMuzoRequest(source, rateLimited = true)
                return null
            }
            if (!response.isSuccessful) return null
            val body = response.body.string().trim()
            if (body.isBlank()) return emptyList()

            val array: JSONArray = extractTrackArray(body) ?: return emptyList()

            return buildList {
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    val id = item.optString("id").trim().ifBlank { item.optString("trackId").trim() }
                    val title = item.optString("title").trim().ifBlank { item.optString("name").trim() }
                    if (id.isBlank() || title.isBlank()) continue

                    val artistRaw = item.opt("artist")
                    val artistStr = when (artistRaw) {
                        null -> null
                        is JSONObject -> artistRaw.optString("name").trim().ifBlank { artistRaw.optString("title").trim() }
                        is String -> artistRaw.trim()
                        else -> null
                    }?.takeIf { it.isNotBlank() }

                    val artistsArr = item.optJSONArray("artists")
                    val artistsList = buildList {
                        if (artistsArr != null) {
                            for (a in 0 until artistsArr.length()) {
                                val entry = artistsArr.opt(a)
                                val name = when (entry) {
                                    is JSONObject -> entry.optString("name").trim().ifBlank { entry.optString("title").trim() }
                                    else -> entry?.toString()?.trim().orEmpty()
                                }
                                if (name.isNotBlank()) add(name)
                            }
                        }
                    }

                    val albumRaw = item.opt("album")
                    val albumStr = when (albumRaw) {
                        null -> null
                        is JSONObject -> albumRaw.optString("title").trim().ifBlank { albumRaw.optString("name").trim() }
                        is String -> albumRaw.trim()
                        else -> null
                    }?.takeIf { it.isNotBlank() }

                    val rawDuration = item.optInt("duration", -1)
                        .takeIf { it > 0 }
                        ?: item.optInt("length", -1).takeIf { it > 0 }
                        ?: item.optInt("durationMs", -1).takeIf { it > 0 }?.div(1000)
                        ?: item.optInt("duration_ms", -1).takeIf { it > 0 }?.div(1000)
                    val durationSec = rawDuration?.let { if (it > 36_000) it / 1000 else it }

                    val format = item.optString("format").trim().takeIf { it.isNotBlank() }
                        ?: item.optString("codec").trim().takeIf { it.isNotBlank() }
                    val isrc = item.optString("isrc").trim().takeIf { it.isNotBlank() }
                    val rawInlineUrl = firstNonBlank(
                        item,
                        item,
                        "streamURL", "streamUrl", "url", "dataUrl", "directUrl",
                        "downloadUrl", "mediaUrl", "audioUrl"
                    )
                    val inlineUrl = rawInlineUrl?.let { resolveAbsoluteUrl(source.rootUrl, it) }

                    add(
                        AddonSearchTrack(
                            id = id,
                            title = title,
                            artist = artistStr,
                            artists = artistsList,
                            album = albumStr,
                            durationSec = durationSec,
                            format = format,
                            isrc = isrc,
                            streamUrl = inlineUrl
                        )
                    )
                }
            }
        }
    }

    private fun searchMonochromeTracks(source: AddonSource, query: String): List<AddonSearchTrack>? {
        val searchUrl = buildEndpointUrl(
            rootUrl = source.rootUrl,
            extraPathSegments = listOf("search", "tracks"),
            queryParams = mapOf("q" to query, "limit" to "15")
        )
        val request = Request.Builder()
            .url(searchUrl)
            .header("Accept", "application/json")
            .header("Origin", "https://monochrome.st")
            .header("Referer", "https://monochrome.st/")
            .header("User-Agent", monochromeSessionManager.effectiveUserAgent)
            .get()
            .build()

        playbackHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                Timber.tag(TAG).w("Monochrome search failed: HTTP %d url=%s", response.code, searchUrl)
                return null
            }
            val body = response.body.string().trim()
            if (body.isBlank()) return emptyList()
            val array = extractTrackArray(body) ?: return null

            return buildList {
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    if (item.has("playable") && !item.optBoolean("playable", true)) continue

                    val id = item.optString("trackId").trim().ifBlank { item.optString("id").trim() }
                    if (id.isBlank() || id.length > 24 || id.any { it !in '0'..'9' }) continue
                    val title = item.optString("title").trim().ifBlank { item.optString("name").trim() }
                    if (title.isBlank()) continue

                    val artistNames = buildList {
                        val names = item.optJSONArray("artistNames")
                        if (names != null) {
                            for (index in 0 until names.length()) {
                                names.optString(index).trim().takeIf { it.isNotBlank() }?.let(::add)
                            }
                        }
                        if (isEmpty()) {
                            val artists = item.optJSONArray("artists")
                            if (artists != null) {
                                for (index in 0 until artists.length()) {
                                    val entry = artists.opt(index)
                                    val name = when (entry) {
                                        is JSONObject -> entry.optString("name").trim().ifBlank { entry.optString("displayName").trim() }
                                        else -> entry?.toString()?.trim().orEmpty()
                                    }
                                    if (name.isNotBlank()) add(name)
                                }
                            }
                        }
                    }
                    val artist = artistNames.joinToString(", ").ifBlank {
                        item.optString("artist").trim().takeIf { it.isNotBlank() && it != "null" }.orEmpty()
                    }
                    val album = item.optString("albumTitle").trim()
                        .ifBlank { item.optString("releaseTitle").trim() }
                        .ifBlank {
                            when (val raw = item.opt("album")) {
                                null -> ""
                                is JSONObject -> raw.optString("title").trim().ifBlank { raw.optString("name").trim() }
                                is String -> raw.trim()
                                else -> ""
                            }
                        }
                    val durationMs = item.optLong("duration", -1L).takeIf { it >= 0L }
                        ?: item.optLong("durationMs", -1L).takeIf { it >= 0L }
                    val durationSec = durationMs?.div(1000L)?.coerceAtMost(Int.MAX_VALUE.toLong())?.toInt()
                    val isrc = item.optString("isrc").trim().takeIf { it.isNotBlank() && it != "null" }

                    add(
                        AddonSearchTrack(
                            id = id,
                            title = title,
                            artist = artist.takeIf { it.isNotBlank() },
                            artists = artistNames,
                            album = album.takeIf { it.isNotBlank() },
                            durationSec = durationSec,
                            format = "FLAC",
                            isrc = isrc
                        )
                    )
                }
            }
        }
    }

    private fun extractTrackArray(body: String): JSONArray? {
        if (body.startsWith("[")) return JSONArray(body)
        val obj = JSONObject(body)
        obj.optJSONArray("tracks")?.let { return it }
        obj.optJSONArray("results")?.let { return it }
        obj.optJSONArray("items")?.let { return it }
        obj.optJSONArray("songs")?.let { return it }
        obj.optJSONArray("data")?.let { return it }
        val dataObj = obj.optJSONObject("data")
        if (dataObj != null) {
            dataObj.optJSONArray("tracks")?.let { return it }
            dataObj.optJSONArray("results")?.let { return it }
            dataObj.optJSONArray("items")?.let { return it }
            dataObj.optJSONArray("songs")?.let { return it }
        }
        return null
    }

    private suspend fun fetchStream(
        source: AddonSource,
        youtubeId: String,
        trackId: String
    ): AddonStreamResult? = providerFor(source).fetchStream(source, youtubeId, trackId)

    private fun checkMonochromeHealth(source: AddonSource): SourceHealthResult {
        val start = System.currentTimeMillis()
        val searchUrl = buildEndpointUrl(
            rootUrl = source.rootUrl,
            extraPathSegments = listOf("search", "tracks"),
            queryParams = mapOf("q" to "test", "limit" to "1")
        )
        val request = Request.Builder()
            .url(searchUrl)
            .header("Accept", "application/json")
            .header("Origin", "https://monochrome.st")
            .header("Referer", "https://monochrome.st/")
            .header("User-Agent", monochromeSessionManager.effectiveUserAgent)
            .get()
            .build()
        return testHttpClient.newCall(request).execute().use { response ->
            val latency = System.currentTimeMillis() - start
            if (response.isSuccessful) {
                val sessionNote = if (monochromeSessionManager.hasFreshSession()) "session active" else "catalog OK"
                SourceHealthResult(ok = true, latencyMs = latency, message = "OK • ${latency}ms ($sessionNote)")
            } else {
                SourceHealthResult(ok = false, latencyMs = latency, message = "HTTP ${response.code}")
            }
        }
    }

    private fun checkMuzoApiHealth(source: AddonSource): SourceHealthResult {
        val apiKey = source.defaultSettings["apiKey"]?.trim().orEmpty()
        if (apiKey.isBlank()) {
            return SourceHealthResult(ok = false, latencyMs = 0L, message = "Missing API key")
        }
        val start = System.currentTimeMillis()
        val usageUrl = buildEndpointUrl(MUZO_DATA_API_ROOT, listOf("api", "v1", "user", "usage"))
        val request = Request.Builder()
            .url(usageUrl)
            .header("Accept", "application/json")
            .header("X-API-Key", apiKey)
            .header("User-Agent", PIXELMUSIC_USER_AGENT)
            .get()
            .build()
        return testHttpClient.newCall(request).execute().use { response ->
            val latency = System.currentTimeMillis() - start
            if (response.isSuccessful) {
                val body = response.body.string().trim()
                val json = runCatching { JSONObject(body) }.getOrNull()
                val remaining = json?.optInt("remainingToday", -1) ?: -1
                val dailyLimit = json?.optInt("dailyLimit", -1) ?: -1
                val quotaNote = if (remaining >= 0 && dailyLimit > 0) " • $remaining/$dailyLimit left" else ""
                SourceHealthResult(ok = true, latencyMs = latency, message = "OK • ${latency}ms$quotaNote")
            } else {
                SourceHealthResult(ok = false, latencyMs = latency, message = "HTTP ${response.code}")
            }
        }
    }

    private fun fetchMuzoApiStream(source: AddonSource, youtubeId: String): AddonStreamResult? {
        val apiKey = source.defaultSettings["apiKey"]?.trim().orEmpty()
        if (apiKey.isBlank() || youtubeId.isBlank()) return null

        val endpointUrl = buildEndpointUrl(
            rootUrl = MUZO_DATA_API_ROOT,
            extraPathSegments = listOf("api", "v1", "stream", "lossless"),
            queryParams = mapOf("id" to youtubeId)
        )
        val request = Request.Builder()
            .url(endpointUrl)
            .header("Accept", "application/json")
            .header("X-API-Key", apiKey)
            .header("User-Agent", PIXELMUSIC_USER_AGENT)
            .get()
            .build()

        val candidateUrls = LinkedHashSet<String>()
        playbackHttpClient.newCall(request).execute().use { response ->
            if (response.code == 429) {
                recordMuzoRequest(source, rateLimited = true)
                Timber.tag(TAG).w("Muzo Data API daily quota exhausted (HTTP 429)")
                return null
            }
            if (!response.isSuccessful) {
                Timber.tag(TAG).w("Muzo Data API lossless lookup failed: HTTP %d", response.code)
                return null
            }
            recordMuzoRequest(source, rateLimited = false)
            val body = response.body.string().trim()
            if (body.isBlank()) return null
            val json = runCatching { JSONObject(body) }.getOrNull() ?: return null
            json.optString("url").trim().takeIf { it.startsWith("http", ignoreCase = true) }?.let {
                candidateUrls.add(it)
            }
            val urlsArr = json.optJSONArray("urls")
            if (urlsArr != null) {
                for (i in 0 until urlsArr.length()) {
                    val u = urlsArr.optString(i).trim()
                    if (u.startsWith("http", ignoreCase = true)) {
                        candidateUrls.add(u)
                    }
                }
            }
        }

        if (candidateUrls.isEmpty()) return null

        val streamHeaders = linkedMapOf(
            "Authorization" to "Bearer $apiKey",
            "User-Agent" to PIXELMUSIC_USER_AGENT,
            "Accept" to "audio/flac, audio/alac, audio/wav, audio/aiff, application/octet-stream;q=0.9, */*;q=0.8"
        )

        for (candidateUrl in candidateUrls) {
            when (val probe = probeLosslessStream(candidateUrl, streamHeaders)) {
                is LosslessProbeResult.Success -> {
                    return AddonStreamResult(
                        playableUri = candidateUrl,
                        mimeType = probe.info.mimeType,
                        format = probe.info.format,
                        bitDepth = probe.info.bitDepth,
                        sampleRate = probe.info.sampleRate,
                        bitrate = null,
                        headers = streamHeaders,
                        sourceId = source.id,
                        sourceName = source.name,
                        isDashManifest = false
                    )
                }
                LosslessProbeResult.Unauthorized -> {
                    Timber.tag(TAG).w("Muzo Data CDN rejected API key (401)")
                    return null
                }
                LosslessProbeResult.Failed -> Unit
            }
        }
        return null
    }

    private fun checkGenericAddonHealth(source: AddonSource): SourceHealthResult {
        val start = System.currentTimeMillis()
        val manifestUrl = buildEndpointUrl(source.rootUrl, listOf("manifest.json"))
        val request = Request.Builder()
            .url(manifestUrl)
            .header("Accept", "application/json")
            .header("User-Agent", userAgentFor(source.rootUrl, source.id))
            .get()
            .build()
        return testHttpClient.newCall(request).execute().use { response ->
            val latency = System.currentTimeMillis() - start
            if (response.isSuccessful) {
                SourceHealthResult(ok = true, latencyMs = latency, message = "OK • ${latency}ms")
            } else {
                SourceHealthResult(ok = false, latencyMs = latency, message = "HTTP ${response.code}")
            }
        }
    }

    private suspend fun fetchGenericAddonStream(
        source: AddonSource,
        youtubeId: String,
        trackId: String
    ): AddonStreamResult? {
        val params = LinkedHashMap<String, String>(source.defaultSettings).apply {
            // Playback reached this method only after Lossless was selected.
            // Preserve Hi-Res / 24-bit if declared, otherwise enforce lossless.
            put("quality", effectiveLosslessQualityParam(source))
            put("atmos", "none")
        }
        val streamUrl = buildEndpointUrl(
            rootUrl = source.rootUrl,
            extraPathSegments = listOf("stream", trackId),
            queryParams = params
        )
        val request = Request.Builder()
            .url(streamUrl)
            .header("Accept", "application/json")
            .header("User-Agent", userAgentFor(source.rootUrl, source.id))
            .get()
            .build()

        playbackHttpClient.newCall(request).execute().use { response ->
            if (response.code == 429 && isMuzoBackedSource(source)) {
                recordMuzoRequest(source, rateLimited = true)
                return null
            }
            if (!response.isSuccessful) return null
            if (isMuzoBackedSource(source)) {
                recordMuzoRequest(source, rateLimited = false)
            }
            val body = response.body.string().trim()
            if (body.isBlank()) return null

            val rootJson = JSONObject(body)
            if (rootJson.optString("error").trim().isNotBlank() &&
                !rootJson.has("url") && !rootJson.has("streamURL") &&
                !rootJson.has("streamUrl") && !rootJson.has("directUrl") &&
                !rootJson.has("dataUrl") && !rootJson.has("downloadUrl") &&
                !rootJson.has("mediaUrl") && !rootJson.has("stream") &&
                !rootJson.has("streams") && !rootJson.has("data")
            ) {
                return null
            }

            val candidates = extractStreamPayloads(rootJson)
            for (payload in candidates) {
                val parsed = parseStreamPayload(source, youtubeId, trackId, payload, rootJson)
                if (parsed != null) return parsed
            }
            return null
        }
    }

    private suspend fun fetchMonochromeStream(source: AddonSource, trackId: String): AddonStreamResult? {
        if (trackId.isBlank() || trackId.length > 24 || trackId.any { it !in '0'..'9' }) return null
        val headers = mapOf(
            "User-Agent" to monochromeSessionManager.effectiveUserAgent,
            "Origin" to "https://monochrome.st",
            "Referer" to "https://monochrome.st/",
            "Accept" to "audio/flac, audio/alac, audio/wav, audio/aiff, application/octet-stream;q=0.9, */*;q=0.8"
        )

        var session = monochromeSessionManager.ensureSession(
            maxWaitMs = MONOCHROME_PLAYBACK_SESSION_WAIT_MS
        ) ?: return null
        var renewed = false

        while (true) {
            val listenParams = linkedMapOf("q" to "lossless").apply {
                if (session.isNotBlank()) put("s", session)
            }
            val listenUrl = buildEndpointUrl(MONOCHROME_API_ROOT, listOf("listen", trackId), listenParams)
            val trackParams = if (session.isNotBlank()) mapOf("s" to session) else emptyMap()
            val trackUrl = buildEndpointUrl(source.rootUrl, listOf("track", trackId), trackParams)

            // Adaptive endpoint ordering: try whichever Monochrome host succeeded most recently first.
            val candidateUrls = if (preferMonochromeTracksEndpointFirst) {
                listOf(trackUrl to true, listenUrl to false)
            } else {
                listOf(listenUrl to false, trackUrl to true)
            }

            var gotUnauthorized = false
            for ((streamUrl, isTracksEndpoint) in candidateUrls) {
                when (val probe = probeLosslessStream(streamUrl, headers)) {
                    is LosslessProbeResult.Success -> {
                        preferMonochromeTracksEndpointFirst = isTracksEndpoint
                        return AddonStreamResult(
                            playableUri = streamUrl,
                            mimeType = probe.info.mimeType,
                            format = probe.info.format,
                            bitDepth = probe.info.bitDepth,
                            sampleRate = probe.info.sampleRate,
                            bitrate = null,
                            headers = headers,
                            sourceId = source.id,
                            sourceName = source.name,
                            isDashManifest = false
                        )
                    }
                    LosslessProbeResult.Unauthorized -> {
                        gotUnauthorized = true
                        break
                    }
                    LosslessProbeResult.Failed -> Unit
                }
            }

            if (gotUnauthorized && !renewed) {
                renewed = true
                monochromeSessionManager.invalidateSession()
                session = monochromeSessionManager.ensureSession(
                    forceRefresh = true,
                    maxWaitMs = MONOCHROME_PLAYBACK_SESSION_WAIT_MS
                ) ?: return null
                continue
            }
            return null
        }
    }

    /**
     * Verifies genuine lossless headers (FLAC, ALAC in MP4, WAV, AIFF) instead of trusting
     * provider quality labels, strictly rejecting silent lossy AAC/MP3 fallbacks.
     */
    private fun probeLosslessStream(url: String, headers: Map<String, String>): LosslessProbeResult {
        return runCatching {
            val requestBuilder = Request.Builder()
                .url(url)
                .header("Range", "bytes=0-8191")
                .get()
            headers.forEach { (key, value) -> requestBuilder.header(key, value) }
            playbackHttpClient.newCall(requestBuilder.build()).execute().use { response ->
                if (response.code == 401) {
                    return@use LosslessProbeResult.Unauthorized
                }
                if (!response.isSuccessful) {
                    return@use LosslessProbeResult.Failed
                }
                val input = response.body.byteStream()
                val bytes = ByteArray(8192)
                var offset = 0
                while (offset < bytes.size) {
                    val count = input.read(bytes, offset, bytes.size - offset)
                    if (count <= 0) break
                    offset += count
                }
                val parsed = parseLosslessHeader(bytes, offset)
                if (parsed != null) LosslessProbeResult.Success(parsed) else LosslessProbeResult.Failed
            }
        }.getOrDefault(LosslessProbeResult.Failed)
    }

    private fun parseLosslessHeader(bytes: ByteArray, length: Int): LosslessStreamInfo? {
        if (length < 12) return null

        // 1) Native FLAC ("fLaC" + STREAMINFO)
        if (length >= 42 &&
            bytes[0] == 'f'.code.toByte() && bytes[1] == 'L'.code.toByte() &&
            bytes[2] == 'a'.code.toByte() && bytes[3] == 'C'.code.toByte()
        ) {
            val blockType = bytes[4].toInt() and 0x7F
            val blockLength = ((bytes[5].toInt() and 0xFF) shl 16) or
                ((bytes[6].toInt() and 0xFF) shl 8) or
                (bytes[7].toInt() and 0xFF)
            if (blockType != 0 || blockLength < 34) return null
            val packedStreamInfo = ByteBuffer.wrap(bytes, 18, 8).long
            val sampleRate = ((packedStreamInfo ushr 44) and 0xFFFFF).toInt()
            val bitDepth = (((packedStreamInfo ushr 36) and 0x1F).toInt()) + 1
            if (sampleRate <= 0 || bitDepth !in 4..32) return null
            return LosslessStreamInfo(
                format = "FLAC",
                mimeType = MimeTypes.AUDIO_FLAC,
                sampleRate = sampleRate,
                bitDepth = bitDepth
            )
        }

        // 2) WAV ("RIFF....WAVE" + PCM/IEEE-float "fmt " chunk)
        if (length >= 44 &&
            bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() && bytes[9] == 'A'.code.toByte() &&
            bytes[10] == 'V'.code.toByte() && bytes[11] == 'E'.code.toByte()
        ) {
            var pos = 12
            while (pos + 8 <= length) {
                val chunkSize = (bytes[pos + 4].toInt() and 0xFF) or
                    ((bytes[pos + 5].toInt() and 0xFF) shl 8) or
                    ((bytes[pos + 6].toInt() and 0xFF) shl 16) or
                    ((bytes[pos + 7].toInt() and 0xFF) shl 24)
                val isFmt = bytes[pos] == 'f'.code.toByte() &&
                    bytes[pos + 1] == 'm'.code.toByte() &&
                    bytes[pos + 2] == 't'.code.toByte() &&
                    bytes[pos + 3] == ' '.code.toByte()
                val dataPos = pos + 8
                if (isFmt && dataPos + 16 <= length) {
                    val audioFormat = (bytes[dataPos].toInt() and 0xFF) or
                        ((bytes[dataPos + 1].toInt() and 0xFF) shl 8)
                    if (audioFormat != 1 && audioFormat != 3 && audioFormat != 0xFFFE) return null
                    val sampleRate = (bytes[dataPos + 4].toInt() and 0xFF) or
                        ((bytes[dataPos + 5].toInt() and 0xFF) shl 8) or
                        ((bytes[dataPos + 6].toInt() and 0xFF) shl 16) or
                        ((bytes[dataPos + 7].toInt() and 0xFF) shl 24)
                    val bitDepth = (bytes[dataPos + 14].toInt() and 0xFF) or
                        ((bytes[dataPos + 15].toInt() and 0xFF) shl 8)
                    if (sampleRate > 0 && bitDepth in 8..64) {
                        return LosslessStreamInfo(
                            format = "WAV",
                            mimeType = "audio/wav",
                            sampleRate = sampleRate,
                            bitDepth = bitDepth
                        )
                    }
                    return null
                }
                if (chunkSize < 0) break
                pos += 8 + chunkSize + (chunkSize and 1)
            }
            return null
        }

        // 3) AIFF / AIFC ("FORM....AIFF" or "FORM....AIFC")
        if (bytes[0] == 'F'.code.toByte() && bytes[1] == 'O'.code.toByte() &&
            bytes[2] == 'R'.code.toByte() && bytes[3] == 'M'.code.toByte() &&
            bytes[8] == 'A'.code.toByte() && bytes[9] == 'I'.code.toByte() &&
            bytes[10] == 'F'.code.toByte() &&
            (bytes[11] == 'F'.code.toByte() || bytes[11] == 'C'.code.toByte())
        ) {
            return LosslessStreamInfo(
                format = "AIFF",
                mimeType = "audio/aiff",
                sampleRate = null,
                bitDepth = null
            )
        }

        // 4) ALAC or FLAC inside MP4/M4A ("....ftyp" with explicit "alac", "fLaC", or "dfLa" box; rejects lossy "mp4a"/AAC)
        if (bytes[4] == 'f'.code.toByte() && bytes[5] == 't'.code.toByte() &&
            bytes[6] == 'y'.code.toByte() && bytes[7] == 'p'.code.toByte()
        ) {
            var foundAlac = false
            var foundMp4Flac = false
            var bitDepth: Int? = null
            var sampleRate: Int? = null
            var i = 8
            while (i + 4 <= length) {
                if (bytes[i] == 'd'.code.toByte() && bytes[i + 1] == 'f'.code.toByte() &&
                    bytes[i + 2] == 'L'.code.toByte() && bytes[i + 3] == 'a'.code.toByte()
                ) {
                    foundMp4Flac = true
                    // dfLa fullbox: 4-byte version/flags + 4-byte METADATA_BLOCK_HEADER + 34-byte STREAMINFO
                    val si = i + 12
                    if (si + 18 <= length) {
                        val packed = ByteBuffer.wrap(bytes, si + 10, 8).long
                        val sr = ((packed ushr 44) and 0xFFFFF).toInt()
                        val bd = (((packed ushr 36) and 0x1F).toInt()) + 1
                        if (sr in 8_000..384_000 && bd in 4..32) {
                            sampleRate = sr
                            bitDepth = bd
                        }
                    }
                } else if (bytes[i] == 'f'.code.toByte() && bytes[i + 1] == 'L'.code.toByte() &&
                    bytes[i + 2] == 'a'.code.toByte() && bytes[i + 3] == 'C'.code.toByte()
                ) {
                    foundMp4Flac = true
                } else if (bytes[i] == 'a'.code.toByte() && bytes[i + 1] == 'l'.code.toByte() &&
                    bytes[i + 2] == 'a'.code.toByte() && bytes[i + 3] == 'c'.code.toByte()
                ) {
                    foundAlac = true
                    // Parse ALACSpecificConfig inside the inner 'alac' atom when available
                    val cfg = i + 8
                    if (cfg + 24 <= length) {
                        val bd = bytes[cfg + 5].toInt() and 0xFF
                        val sr = ((bytes[cfg + 20].toInt() and 0xFF) shl 24) or
                            ((bytes[cfg + 21].toInt() and 0xFF) shl 16) or
                            ((bytes[cfg + 22].toInt() and 0xFF) shl 8) or
                            (bytes[cfg + 23].toInt() and 0xFF)
                        if (bd in listOf(16, 20, 24, 32) && sr in 8_000..384_000) {
                            bitDepth = bd
                            sampleRate = sr
                        }
                    }
                }
                i++
            }
            if (foundMp4Flac) {
                return LosslessStreamInfo(
                    format = "FLAC",
                    mimeType = MimeTypes.AUDIO_MP4,
                    sampleRate = sampleRate,
                    bitDepth = bitDepth
                )
            }
            if (foundAlac) {
                return LosslessStreamInfo(
                    format = "ALAC",
                    mimeType = "audio/alac",
                    sampleRate = sampleRate,
                    bitDepth = bitDepth
                )
            }
        }

        return null
    }

    private fun extractStreamPayloads(root: JSONObject): List<JSONObject> {
        val list = mutableListOf<JSONObject>()
        root.optJSONObject("stream")?.let { list.add(it) }
        root.optJSONObject("data")?.let { dataObj ->
            dataObj.optJSONObject("stream")?.let { list.add(it) }
            val nestedStreams = dataObj.optJSONArray("streams")
            if (nestedStreams != null) {
                for (i in 0 until nestedStreams.length()) {
                    nestedStreams.optJSONObject(i)?.let { list.add(it) }
                }
            }
            list.add(dataObj)
        }
        val topStreams = root.optJSONArray("streams")
        if (topStreams != null) {
            for (i in 0 until topStreams.length()) {
                topStreams.optJSONObject(i)?.let { list.add(it) }
            }
        }
        list.add(root)
        return list
    }

    private fun parseStreamPayload(
        source: AddonSource,
        youtubeId: String,
        trackId: String,
        json: JSONObject,
        rootFallback: JSONObject
    ): AddonStreamResult? {
        if (isEncryptedOrDrmPayload(json) || isEncryptedOrDrmPayload(rootFallback)) {
            Timber.tag(TAG).d("Refusing encrypted/DRM stream from add-on %s", source.name)
            return null
        }

        val rawFormat = firstNonBlank(json, rootFallback, "format", "codec", "audioQuality")
        val rawMime = firstNonBlank(json, rootFallback, "mimeType", "mediaType", "manifestMimeType")
        val sampleRate = firstPositiveInt(json, rootFallback, "sampleRate", "sample_rate")
        val bitDepth = firstPositiveInt(json, rootFallback, "bitDepth", "bit_depth")
        val bitrate = firstPositiveInt(json, rootFallback, "bitrate", "bitRate")
        val headers = parseHeaders(json.optJSONObject("headers") ?: rootFallback.optJSONObject("headers")).toMutableMap().apply {
            putIfAbsent("User-Agent", userAgentFor(source.rootUrl, source.id))
        }

        val rawManifestField = firstNonBlank(json, rootFallback, "manifestXml", "manifest")
        var decodedMpdXml: String? = null
        var btsDirectUrl: String? = null
        var btsMimeType: String? = null

        if (rawManifestField != null) {
            val decoded = decodeManifestField(rawManifestField)
            if (decoded != null) {
                val trimmed = decoded.trim()
                if (trimmed.startsWith("<") && (trimmed.contains("<MPD", ignoreCase = true) || trimmed.startsWith("<?xml", ignoreCase = true))) {
                    if (isProtectedDashManifest(trimmed)) {
                        Timber.tag(TAG).d("Refusing DRM-protected DASH manifest from add-on %s", source.name)
                        return null
                    }
                    decodedMpdXml = trimmed
                } else if (trimmed.startsWith("{")) {
                    val btsJson = runCatching { JSONObject(trimmed) }.getOrNull()
                    if (btsJson != null) {
                        if (isEncryptedOrDrmPayload(btsJson)) {
                            Timber.tag(TAG).d("Refusing encrypted BTS manifest from add-on %s", source.name)
                            return null
                        }
                        btsMimeType = btsJson.optString("mimeType").trim().takeIf { it.isNotBlank() }
                        val urlsArr = btsJson.optJSONArray("urls")
                        if (urlsArr != null && urlsArr.length() > 0) {
                            btsDirectUrl = urlsArr.optString(0).trim().takeIf { it.isNotBlank() }
                        }
                    }
                }
            }
        }

        // Accept every direct-source alias documented by LastWave, including
        // nested data objects handled by extractStreamPayloads().
        val rawDirectUrl = btsDirectUrl
            ?: firstNonBlank(
                json,
                rootFallback,
                "url", "dataUrl", "directUrl", "streamURL", "streamUrl",
                "downloadUrl", "mediaUrl", "audioUrl", "href"
            )
        val directUrl = rawDirectUrl?.let { resolveAbsoluteUrl(source.rootUrl, it) }

        if (directUrl != null && (directUrl.startsWith("http://", ignoreCase = true) || directUrl.startsWith("https://", ignoreCase = true))) {
            val effectiveMime = inferMimeType(rawFormat, btsMimeType ?: rawMime, directUrl)
            val isManifestStream = effectiveMime == MimeTypes.APPLICATION_MPD ||
                effectiveMime == MimeTypes.APPLICATION_M3U8 ||
                directUrl.substringBefore('?').endsWith(".mpd", ignoreCase = true) ||
                directUrl.substringBefore('?').endsWith(".m3u8", ignoreCase = true)

            if (!isManifestStream) {
                // Verify genuine lossless container headers (FLAC, ALAC, WAV, AIFF) so Lossless mode
                // rejects silent lossy AAC/MP3 fallbacks and continues to the next lossless provider.
                val losslessProbe = probeLosslessStream(directUrl, headers)
                if (losslessProbe is LosslessProbeResult.Success) {
                    return AddonStreamResult(
                        playableUri = directUrl,
                        mimeType = losslessProbe.info.mimeType,
                        format = losslessProbe.info.format,
                        bitDepth = bitDepth ?: losslessProbe.info.bitDepth,
                        sampleRate = sampleRate ?: losslessProbe.info.sampleRate,
                        bitrate = bitrate,
                        headers = headers,
                        sourceId = source.id,
                        sourceName = source.name,
                        isDashManifest = false
                    )
                }
                Timber.tag(TAG).d(
                    "Rejected non-lossless or unplayable stream from add-on %s (declared=%s)",
                    source.name,
                    rawFormat
                )
                return null
            }

            if (!probePlayableAudioUrl(
                    directUrl,
                    headers,
                    expectedFormat = rawFormat,
                    expectedMimeType = btsMimeType ?: rawMime
                )
            ) {
                Timber.tag(TAG).d("Rejected unplayable, mislabeled, or non-audio stream URL from add-on %s", source.name)
                return null
            }
            val formatLabel = normalizeFormatLabel(rawFormat, effectiveMime)
            return AddonStreamResult(
                playableUri = directUrl,
                mimeType = effectiveMime,
                format = formatLabel,
                bitDepth = bitDepth,
                sampleRate = sampleRate,
                bitrate = bitrate,
                headers = headers,
                sourceId = source.id,
                sourceName = source.name,
                isDashManifest = effectiveMime == MimeTypes.APPLICATION_MPD
            )
        }

        if (decodedMpdXml != null) {
            val mpdUri = writeDashManifestFile(source.id, youtubeId, trackId, decodedMpdXml)
                ?: return null
            val formatLabel = normalizeFormatLabel(rawFormat, rawMime) ?: "DASH"
            return AddonStreamResult(
                playableUri = mpdUri,
                mimeType = MimeTypes.APPLICATION_MPD,
                format = formatLabel,
                bitDepth = bitDepth,
                sampleRate = sampleRate,
                bitrate = bitrate,
                headers = headers,
                sourceId = source.id,
                sourceName = source.name,
                isDashManifest = true
            )
        }

        return null
    }

    private fun isEncryptedOrDrmPayload(json: JSONObject): Boolean {
        val encryptedRaw = json.opt("encrypted")
        when (encryptedRaw) {
            is Boolean -> if (encryptedRaw) return true
            is String -> if (encryptedRaw.isNotBlank() &&
                !encryptedRaw.equals("false", ignoreCase = true) &&
                !encryptedRaw.equals("none", ignoreCase = true) &&
                !encryptedRaw.equals("null", ignoreCase = true)
            ) return true
        }

        for (field in ENCRYPTION_FIELD_NAMES) {
            if (!json.has(field)) continue
            val value = json.opt(field) ?: continue
            when (value) {
                is Boolean -> if (value) return true
                is JSONObject -> if (value.length() > 0) return true
                is JSONArray -> if (value.length() > 0) return true
                is String -> {
                    val trimmed = value.trim()
                    if (trimmed.isNotBlank() &&
                        !trimmed.equals("false", ignoreCase = true) &&
                        !trimmed.equals("none", ignoreCase = true) &&
                        !trimmed.equals("null", ignoreCase = true) &&
                        !trimmed.equals("clear", ignoreCase = true) &&
                        !trimmed.equals("unencrypted", ignoreCase = true)
                    ) {
                        return true
                    }
                }
            }
        }

        val protocolHints = listOf("protocol", "scheme", "mode", "transport", "type")
            .mapNotNull { json.optString(it).trim().takeIf { s -> s.isNotBlank() }?.lowercase(Locale.US) }
        if (protocolHints.any {
                it.contains("hybrid") || it.contains("cenc") || it.contains("drm") ||
                    it.contains("widevine") || it.contains("encrypted") || it.contains("aes")
            }
        ) {
            return true
        }
        return false
    }

    private fun isProtectedDashManifest(mpdXml: String): Boolean {
        val lower = mpdXml.lowercase(Locale.US)
        return lower.contains("<contentprotection") ||
            lower.contains("cenc:default_kid") ||
            lower.contains("cenc:pssh") ||
            lower.contains("<pssh")
    }

    private fun decodeManifestField(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return null
        if (trimmed.startsWith("<") || trimmed.startsWith("{")) return trimmed
        return runCatching {
            val decodedBytes = Base64.decode(trimmed, Base64.DEFAULT)
            val text = String(decodedBytes, Charsets.UTF_8).trim()
            if (text.startsWith("<") || text.startsWith("{")) text else null
        }.getOrNull()
    }

    private fun probePlayableAudioUrl(
        url: String,
        headers: Map<String, String>,
        expectedFormat: String? = null,
        expectedMimeType: String? = null
    ): Boolean {
        return runCatching {
            val reqBuilder = Request.Builder()
                .url(url)
                .header("Range", "bytes=0-8191")
                .header("User-Agent", headers["User-Agent"] ?: PIXELMUSIC_USER_AGENT)
                .get()
            headers.forEach { (k, v) -> reqBuilder.header(k, v) }

            playbackHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) return@use false
                val contentType = resp.header("Content-Type")?.lowercase(Locale.US).orEmpty()
                if (contentType.contains("text/html") ||
                    contentType.contains("application/json") ||
                    contentType.contains("text/plain")
                ) {
                    return@use false
                }

                val bytes = ByteArray(8192)
                val stream = resp.body.byteStream()
                var read = 0
                while (read < bytes.size) {
                    val n = stream.read(bytes, read, bytes.size - read)
                    if (n <= 0) break
                    read += n
                }
                if (read < 4) return@use false

                // A provider may return an .m4a URL while claiming the bytes are FLAC.
                // Do not let a generic audio MIME type or a plausible URL bypass this
                // check: FLAC streams must begin with the native "fLaC" marker.
                if (declaresFlac(expectedFormat, expectedMimeType) &&
                    !hasFlacSignature(bytes, read)
                ) {
                    Timber.tag(TAG).w(
                        "Rejected stream advertised as FLAC but missing FLAC signature (host=%s)",
                        safeHost(url)
                    )
                    return@use false
                }

                // Reject HTML/JSON error pages masquerading with generic content types
                val prefixText = String(bytes, 0, minOf(read, 64), Charsets.UTF_8).trimStart()
                if (prefixText.startsWith("<!DOCTYPE", ignoreCase = true) ||
                    prefixText.startsWith("<html", ignoreCase = true) ||
                    prefixText.startsWith("{")
                ) {
                    return@use false
                }
                // Reject encrypted HLS playlists
                if (prefixText.startsWith("#EXTM3U")) {
                    val hlsText = String(bytes, 0, read, Charsets.UTF_8)
                    if (hlsText.contains("EXT-X-KEY", ignoreCase = true) &&
                        !hlsText.contains("METHOD=NONE", ignoreCase = true)
                    ) {
                        return@use false
                    }
                    return@use true
                }
                // Reject DASH MPD containing DRM ContentProtection
                if (prefixText.startsWith("<?xml", ignoreCase = true) || prefixText.contains("<MPD", ignoreCase = true)) {
                    return@use !isProtectedDashManifest(String(bytes, 0, read, Charsets.UTF_8))
                }
                // Accept known audio container signatures or explicit audio/* MIME types
                val hasAudioMagic = isKnownAudioMagic(bytes, read)
                hasAudioMagic || contentType.startsWith("audio/") || contentType.contains("mpegurl") || contentType.contains("dash+xml")
            }
        }.getOrDefault(false)
    }

    private fun isKnownAudioMagic(bytes: ByteArray, length: Int): Boolean {
        if (length < 4) return false
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        val b2 = bytes[2].toInt() and 0xFF
        val b3 = bytes[3].toInt() and 0xFF
        // FLAC: "fLaC"
        if (b0 == 0x66 && b1 == 0x4C && b2 == 0x61 && b3 == 0x43) return true
        // Ogg: "OggS"
        if (b0 == 0x4F && b1 == 0x67 && b2 == 0x67 && b3 == 0x53) return true
        // WAV / RIFF: "RIFF"
        if (b0 == 0x52 && b1 == 0x49 && b2 == 0x46 && b3 == 0x46) return true
        // MP3 ID3 tag: "ID3"
        if (b0 == 0x49 && b1 == 0x44 && b2 == 0x33) return true
        // WebM / Matroska EBML header
        if (b0 == 0x1A && b1 == 0x45 && b2 == 0xDF && b3 == 0xA3) return true
        // MP3 / AAC ADTS frame sync (0xFF 0xE0+)
        if (b0 == 0xFF && (b1 and 0xE0) == 0xE0) return true
        // ISO BMFF / MP4 / M4A / fMP4 ("ftyp" or "styp" at offset 4)
        if (length >= 8) {
            val f4 = bytes[4].toInt() and 0xFF
            val f5 = bytes[5].toInt() and 0xFF
            val f6 = bytes[6].toInt() and 0xFF
            val f7 = bytes[7].toInt() and 0xFF
            val isFtyp = f4 == 0x66 && f5 == 0x74 && f6 == 0x79 && f7 == 0x70
            val isStyp = f4 == 0x73 && f5 == 0x74 && f6 == 0x79 && f7 == 0x70
            if (isFtyp || isStyp) return true
        }
        return false
    }

    private fun firstNonBlank(primary: JSONObject, fallback: JSONObject, vararg keys: String): String? {
        for (key in keys) {
            primary.optString(key).trim().takeIf { it.isNotBlank() && it != "null" }?.let { return it }
        }
        if (primary !== fallback) {
            for (key in keys) {
                fallback.optString(key).trim().takeIf { it.isNotBlank() && it != "null" }?.let { return it }
            }
        }
        return null
    }

    private fun firstPositiveInt(primary: JSONObject, fallback: JSONObject, vararg keys: String): Int? {
        for (key in keys) {
            val v = primary.optInt(key, -1)
            if (v > 0) return v
        }
        if (primary !== fallback) {
            for (key in keys) {
                val v = fallback.optInt(key, -1)
                if (v > 0) return v
            }
        }
        return null
    }

    private fun parseHeaders(headersObj: JSONObject?): Map<String, String> = buildMap {
        if (headersObj != null) {
            val keys = headersObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = headersObj.optString(k)
                if (k.isNotBlank() && v.isNotBlank()) put(k, v)
            }
        }
    }

    private fun resolveAbsoluteUrl(rootUrl: String, candidate: String): String {
        // Some add-on dashboards copy URLs as Markdown links. Normalize that
        // presentation wrapper before resolving relative paths.
        val cleaned = Regex("""^\[([^\]]+)\]\((https?://[^)]+)\)$""")
            .matchEntire(candidate.trim())
            ?.groupValues?.get(2)
            ?: candidate.trim().removePrefix("<").removeSuffix(">")
        if (cleaned.startsWith("http://", ignoreCase = true) ||
            cleaned.startsWith("https://", ignoreCase = true)
        ) {
            return cleaned
        }
        val base = (if (rootUrl.endsWith("/")) rootUrl else "$rootUrl/").toHttpUrlOrNull()
        return base?.resolve(cleaned)?.toString() ?: cleaned
    }

    private fun writeDashManifestFile(
        sourceId: String,
        youtubeId: String,
        trackId: String,
        manifestXml: String
    ): String? = runCatching {
        val dir = File(context.cacheDir, "addon_mpd").apply { mkdirs() }
        val hash = sha256Short("$sourceId|$youtubeId|$trackId")
        val file = File(dir, "$hash.mpd")
        file.writeText(manifestXml, Charsets.UTF_8)
        Uri.fromFile(file).toString()
    }.getOrNull()

    fun getCachedQuality(mediaIdOrYoutubeId: String?): AddonStreamQualityInfo? {
        if (mediaIdOrYoutubeId.isNullOrBlank()) return null
        activeQualityById[mediaIdOrYoutubeId]?.let { return it }
        val cleanId = mediaIdOrYoutubeId.removePrefix("youtube://").removePrefix("youtube_")
        return activeQualityById[cleanId]
    }

    fun getCachedMimeType(videoId: String): String? {
        val cleanId = videoId.removePrefix("youtube://").removePrefix("youtube_")
        return activeMimeById[cleanId]
    }

    fun getHeadersForUri(url: String): Map<String, String> = activeHeadersByUri[url].orEmpty()

    fun isAddonStreamUri(url: String): Boolean = activeAddonUris.contains(url)

    fun getStreamCacheKeySuffix(url: String): String {
        if (!activeAddonUris.contains(url)) return ""
        return "_addon_${sha256Short(url).take(8)}"
    }

    fun clearCaches() {
        streamCache.evictAll()
        activeQualityById.clear()
        activeMimeById.clear()
        activeHeadersByUri.clear()
        activeAddonUris.clear()
        failedTrackCooldown.clear()
        sourceCircuitStates.clear()
    }

    fun invalidateAndMarkFailed(youtubeId: String) {
        val cleanId = youtubeId.removePrefix("youtube://").removePrefix("youtube_")
        val hadAddon = activeQualityById.remove(cleanId) != null || activeMimeById.remove(cleanId) != null
        streamCache.remove(cleanId)
        if (hadAddon) {
            failedTrackCooldown[cleanId] = System.currentTimeMillis() + FAILED_COOLDOWN_MS
        }
    }

    private fun registerActiveMetadata(youtubeId: String, result: AddonStreamResult) {
        val cleanId = youtubeId.removePrefix("youtube://").removePrefix("youtube_")
        val qualityInfo = AddonStreamQualityInfo(
            format = result.format,
            bitDepth = result.bitDepth,
            sampleRate = result.sampleRate,
            sourceName = result.sourceName
        )
        activeQualityById[cleanId] = qualityInfo
        activeQualityById[result.playableUri] = qualityInfo
        result.mimeType?.let { activeMimeById[cleanId] = it }
        activeAddonUris.add(result.playableUri)
        if (result.headers.isNotEmpty()) {
            activeHeadersByUri[result.playableUri] = result.headers
        }
    }

    internal fun findBestMatch(
        targetTitle: String,
        targetArtist: String,
        candidates: List<AddonSearchTrack>,
        targetDurationSec: Int? = null,
        targetAlbum: String? = null
    ): AddonSearchTrack? {
        val normTargetTitle = normalizeText(targetTitle)
        if (normTargetTitle.isBlank()) return null
        val normTargetArtist = normalizeText(targetArtist)
        val normTargetAlbum = targetAlbum?.takeIf { it.isNotBlank() && !it.equals("YouTube Music", ignoreCase = true) }
            ?.let(::normalizeText)
            ?.takeIf { it.length >= 2 }
        val targetArtistTokens = splitArtistTokens(targetArtist)
        val targetVersionMarkers = VERSION_MARKERS.filter { normTargetTitle.contains(it) }.toSet()

        var bestCandidate: AddonSearchTrack? = null
        var bestScore = Int.MIN_VALUE

        for (candidate in candidates) {
            val cleanedCandTitle = cleanTitleForSearch(candidate.title)
            val normCandTitle = normalizeText(cleanedCandTitle)
            if (normCandTitle.isBlank()) continue

            val candVersionMarkers = VERSION_MARKERS.filter { normCandTitle.contains(it) }.toSet()
            if (candVersionMarkers != targetVersionMarkers) continue

            val titleScore = when {
                normCandTitle == normTargetTitle -> 100
                normCandTitle.contains(normTargetTitle) || normTargetTitle.contains(normCandTitle) -> 70
                else -> {
                    val targetWords = normTargetTitle.split(" ").filter { it.length > 1 }.toSet()
                    val candWords = normCandTitle.split(" ").filter { it.length > 1 }.toSet()
                    if (targetWords.isEmpty() || candWords.isEmpty()) 0
                    else {
                        val overlap = targetWords.intersect(candWords).size
                        val ratio = overlap.toFloat() / maxOf(targetWords.size, candWords.size)
                        if (ratio >= 0.75f) (ratio * 60).toInt() else 0
                    }
                }
            }
            if (titleScore == 0) continue

            val candArtistsCombined = buildList {
                candidate.artist?.let { add(it) }
                addAll(candidate.artists)
            }.joinToString(" ")

            val artistScore = if (normTargetArtist.isBlank() || candArtistsCombined.isBlank()) {
                if (titleScore >= 70) 20 else 0
            } else {
                val candTokens = splitArtistTokens(candArtistsCombined)
                val normCandArtist = normalizeText(candArtistsCombined)
                when {
                    normCandArtist == normTargetArtist -> 50
                    targetArtistTokens.any { t -> candTokens.any { c -> c == t || c.contains(t) || t.contains(c) } } -> 35
                    else -> -100
                }
            }

            val durationScore = if (targetDurationSec != null && targetDurationSec > 10 &&
                candidate.durationSec != null && candidate.durationSec > 10
            ) {
                val diff = kotlin.math.abs(targetDurationSec - candidate.durationSec)
                when {
                    diff <= 3 -> 25
                    diff <= 8 -> 10
                    diff > 20 -> -45
                    else -> 0
                }
            } else {
                0
            }

            val albumScore = if (normTargetAlbum != null && !candidate.album.isNullOrBlank()) {
                val normCandAlbum = normalizeText(candidate.album)
                if (normCandAlbum.isNotBlank() && (normCandAlbum == normTargetAlbum ||
                        normCandAlbum.contains(normTargetAlbum) || normTargetAlbum.contains(normCandAlbum))
                ) 15 else 0
            } else {
                0
            }

            val totalScore = titleScore + artistScore + durationScore + albumScore
            if (totalScore >= 85 && totalScore > bestScore) {
                bestScore = totalScore
                bestCandidate = candidate
            }
        }
        return bestCandidate
    }

    private fun cleanTitleForSearch(raw: String): String {
        val (extractedTitle, _) = raw.extractArtistsFromTitle(
            activeCharDelimiters,
            activeWordDelimiters
        )
        return extractedTitle
            .replace(TITLE_NOISE_REGEX, " ")
            .replace(FEAT_REGEX, " ")
            .replace(MULTISPACE_REGEX, " ")
            .trim()
    }

    private fun cleanArtistForSearch(raw: String): String {
        val cleaned = raw.replace(" - Topic", "", ignoreCase = true)
            .replace("VEVO", "", ignoreCase = true)
            .replace(MULTISPACE_REGEX, " ")
            .trim()
        val split = cleaned.splitArtistsByDelimiters(
            activeCharDelimiters,
            activeWordDelimiters
        )
        return split.firstOrNull()?.takeIf { it.isNotBlank() } ?: cleaned
    }

    private fun normalizeText(input: String): String {
        val decomposed = Normalizer.normalize(input, Normalizer.Form.NFD)
        val noDiacritics = decomposed.replace(Regex("""\p{InCombiningDiacriticalMarks}+"""), "")
        return noDiacritics.lowercase(Locale.US)
            .replace(NON_ALNUM_REGEX, " ")
            .replace(MULTISPACE_REGEX, " ")
            .trim()
    }

    private fun splitArtistTokens(artist: String): List<String> =
        artist.splitArtistsByDelimiters(
            activeCharDelimiters,
            activeWordDelimiters
        )
            .flatMap { it.split(Regex("""[,&×xX/]|feat\.?|ft\.?|featuring""", RegexOption.IGNORE_CASE)) }
            .map { normalizeText(it) }
            .filter { it.length >= 2 }
            .distinct()

    private fun parseResources(array: JSONArray?): List<String> {
        if (array == null) return emptyList()
        return buildList {
            for (i in 0 until array.length()) {
                val item = array.opt(i)
                val name = when (item) {
                    is JSONObject -> item.optString("name").trim()
                    else -> item?.toString()?.trim().orEmpty()
                }
                if (name.isNotBlank()) add(name)
            }
        }
    }

    private fun parseManifestSettings(array: JSONArray?): Map<String, String> {
        if (array == null) return emptyMap()
        return buildMap {
            for (i in 0 until array.length()) {
                val setting = array.optJSONObject(i) ?: continue
                val key = setting.optString("key").trim().ifBlank { setting.optString("id").trim() }
                if (key.isBlank()) continue
                val defaultVal = setting.opt("default")?.toString()?.trim()?.takeIf { it.isNotBlank() && it != "null" }
                val optionsArr = setting.optJSONArray("options")
                val optionValues = buildList {
                    if (optionsArr != null) {
                        for (o in 0 until optionsArr.length()) {
                            val opt = optionsArr.opt(o)
                            val v = when (opt) {
                                is JSONObject -> opt.optString("value").trim()
                                else -> opt?.toString()?.trim().orEmpty()
                            }
                            if (v.isNotBlank()) add(v)
                        }
                    }
                }
                // The manifest's explicit default is authoritative. Only infer a
                // preferred value when the provider omitted one.
                val chosen = defaultVal ?: if (key.equals("quality", ignoreCase = true) && optionValues.isNotEmpty()) {
                    PREFERRED_QUALITY_VALUES.firstNotNullOfOrNull { pref ->
                        optionValues.firstOrNull { it.equals(pref, ignoreCase = true) }
                    } ?: optionValues.first()
                } else {
                    optionValues.firstOrNull()
                }
                if (!chosen.isNullOrBlank()) {
                    put(key, chosen)
                }
            }
        }
    }

    private fun buildEndpointUrl(
        rootUrl: String,
        extraPathSegments: List<String>,
        queryParams: Map<String, String> = emptyMap()
    ): String {
        val base = rootUrl.toHttpUrlOrNull() ?: error("Invalid root URL")
        val builder = base.newBuilder()
        extraPathSegments.forEach { segment ->
            builder.addPathSegment(segment)
        }
        queryParams.forEach { (k, v) ->
            builder.addQueryParameter(k, v)
        }
        return builder.build().toString()
    }

    private fun inferMimeType(format: String?, mimeType: String?, url: String): String? {
        if (!mimeType.isNullOrBlank() && mimeType.contains("/")) return mimeType
        val f = format?.lowercase(Locale.US).orEmpty()
        return when {
            f == "hls" || url.contains(".m3u8", ignoreCase = true) -> MimeTypes.APPLICATION_M3U8
            f == "dash" || url.contains(".mpd", ignoreCase = true) -> MimeTypes.APPLICATION_MPD
            f == "flac" || url.contains(".flac", ignoreCase = true) -> MimeTypes.AUDIO_FLAC
            f == "alac" -> MimeTypes.AUDIO_ALAC
            f == "wav" || url.contains(".wav", ignoreCase = true) -> MimeTypes.AUDIO_WAV
            f == "opus" || url.contains(".opus", ignoreCase = true) -> MimeTypes.AUDIO_OPUS
            f == "mp3" || url.contains(".mp3", ignoreCase = true) -> MimeTypes.AUDIO_MPEG
            f == "aac" || f == "m4a" || f == "mp4" || url.contains(".m4a", ignoreCase = true) -> MimeTypes.AUDIO_MP4
            else -> null
        }
    }

    private fun normalizeFormatLabel(format: String?, mimeType: String?): String? {
        val clean = format?.trim()?.takeIf { it.isNotBlank() }?.uppercase(Locale.US)
        if (clean != null) return clean
        val mime = mimeType?.lowercase(Locale.US).orEmpty()
        return when {
            mime.contains("flac") -> "FLAC"
            mime.contains("alac") -> "ALAC"
            mime.contains("wav") -> "WAV"
            mime.contains("opus") -> "OPUS"
            mime.contains("mpeg") || mime.contains("mp3") -> "MP3"
            mime.contains("mp4") || mime.contains("aac") -> "AAC"
            else -> null
        }
    }

    private fun sha256Short(input: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return bytes.take(12).joinToString("") { "%02x".format(it) }
    }
}
