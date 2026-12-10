package com.saurav.pixelmusic.data.addon

import android.content.Context
import android.net.Uri
import android.util.LruCache
import androidx.media3.common.MimeTypes
import com.saurav.pixelmusic.data.model.SearchResultItem
import com.saurav.pixelmusic.data.model.Song
import com.saurav.pixelmusic.edition.AddonStreamQualityInfo
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber
import java.io.File
import java.security.MessageDigest
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class LastWaveAddonClient @Inject constructor(
    @ApplicationContext private val context: Context,
    private val sourcesStore: AddonSourcesStore
) {
    companion object {
        private const val TAG = "LastWaveAddonClient"
        private const val STREAM_CACHE_TTL_MS = 30 * 60 * 1000L
        private const val FAILED_COOLDOWN_MS = 10 * 60 * 1000L
        private const val PLAYBACK_RESOLUTION_BUDGET_MS = 5_500L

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

    private val playbackHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .callTimeout(7, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    private val testHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .callTimeout(12, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    private val streamCache = LruCache<String, CachedStreamEntry>(64)
    private val activeQualityById = ConcurrentHashMap<String, AddonStreamQualityInfo>()
    private val activeMimeById = ConcurrentHashMap<String, String>()
    private val activeHeadersByUri = ConcurrentHashMap<String, Map<String, String>>()
    private val activeAddonUris = ConcurrentHashMap.newKeySet<String>()
    private val failedTrackCooldown = ConcurrentHashMap<String, Long>()
    private val addonTrackRefByCompositeId = ConcurrentHashMap<String, Pair<String, String>>()
    private val persistedMetaPrefs by lazy {
        context.getSharedPreferences("addon_stream_meta_cache", Context.MODE_PRIVATE)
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
                .get()
                .build()

            testHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    error("Server returned HTTP ${response.code}")
                }
                val body = response.body?.string()?.trim().orEmpty()
                if (body.isBlank()) error("Empty manifest response")
                val json = JSONObject(body)
                val id = json.optString("id").trim()
                val name = json.optString("name").trim().ifBlank { id }
                val version = json.optString("version").trim().ifBlank { "1.0.0" }
                if (id.isBlank()) error("Manifest missing required 'id' field")

                val resources = parseResources(json.optJSONArray("resources"))
                if (resources.isEmpty()) error("Manifest missing 'resources'")

                AddonManifest(
                    id = id,
                    name = name,
                    version = version,
                    resources = resources
                ) to rootUrl
            }
        }
    }

    suspend fun testAndAddSource(rawUrl: String): Result<AddonSource> {
        val manifestResult = fetchManifest(rawUrl)
        return manifestResult.map { (manifest, normalizedUrl) ->
            sourcesStore.addOrUpdateSource(manifest, normalizedUrl)
        }
    }

    suspend fun resolveStreamForTrack(
        youtubeId: String,
        title: String,
        artist: String
    ): AddonStreamResult? = withContext(Dispatchers.IO) {
        val enabledSources = sourcesStore.getEnabledSources()
        if (enabledSources.isEmpty()) return@withContext null

        val failedUntil = failedTrackCooldown[youtubeId]
        if (failedUntil != null) {
            if (System.currentTimeMillis() < failedUntil) {
                return@withContext null
            } else {
                failedTrackCooldown.remove(youtubeId)
            }
        }

        val cached = streamCache.get(youtubeId)
        if (cached != null && (System.currentTimeMillis() - cached.cachedAtMs) < STREAM_CACHE_TTL_MS) {
            if (!cached.result.isDashManifest || File(Uri.parse(cached.result.playableUri).path.orEmpty()).exists()) {
                registerActiveMetadata(youtubeId, cached.result)
                return@withContext cached.result
            }
        }

        val cleanTitle = cleanTitleForSearch(title)
        val cleanArtist = cleanArtistForSearch(artist)
        val searchQuery = listOf(cleanTitle, cleanArtist)
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .trim()
        if (searchQuery.isBlank()) return@withContext null

        withTimeoutOrNull(PLAYBACK_RESOLUTION_BUDGET_MS) {
            for (source in enabledSources) {
                val result = runCatching {
                    querySourceForTrack(source, youtubeId, searchQuery, cleanTitle, cleanArtist)
                }.onFailure { err ->
                    Timber.tag(TAG).d(err, "Add-on %s failed; continuing fallback", source.name)
                }.getOrNull()

                if (result != null) {
                    streamCache.put(youtubeId, CachedStreamEntry(result, System.currentTimeMillis()))
                    registerActiveMetadata(youtubeId, result)
                    return@withTimeoutOrNull result
                }
            }
            null
        }
    }

    suspend fun resolveStreamFromSingleSource(
        source: AddonSource,
        youtubeId: String,
        title: String,
        artist: String
    ): AddonStreamResult? = withContext(Dispatchers.IO) {
        val cleanTitle = cleanTitleForSearch(title)
        val cleanArtist = cleanArtistForSearch(artist)
        val searchQuery = listOf(cleanTitle, cleanArtist)
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .trim()
        if (searchQuery.isBlank()) return@withContext null

        runCatching {
            querySourceForTrack(source, youtubeId, searchQuery, cleanTitle, cleanArtist)
        }.onFailure { err ->
            Timber.tag(TAG).d(err, "Add-on %s failed; continuing fallback", source.name)
        }.getOrNull()
    }

    fun registerActiveMetadataPublic(youtubeId: String, result: AddonStreamResult) {
        streamCache.put(youtubeId, CachedStreamEntry(result, System.currentTimeMillis()))
        registerActiveMetadata(youtubeId, result)
    }

    fun isTrackInFailedCooldown(youtubeId: String): Boolean {
        val failedUntil = failedTrackCooldown[youtubeId] ?: return false
        if (System.currentTimeMillis() < failedUntil) return true
        failedTrackCooldown.remove(youtubeId)
        return false
    }

    fun lookupAddonTrack(youtubeId: String): Pair<String, String>? =
        addonTrackRefByCompositeId[youtubeId]

    suspend fun searchSongs(
        source: AddonSource,
        query: String,
        limit: Int = 20
    ): List<SearchResultItem> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return@withContext emptyList()
        val tracks = runCatching { searchTracks(source.rootUrl, trimmed) }
            .onFailure { Timber.tag(TAG).d(it, "Add-on %s search failed", source.name) }
            .getOrDefault(emptyList())
        tracks.take(limit).map { track ->
            val artistStr = buildList {
                track.artist?.takeIf { it.isNotBlank() }?.let { add(it) }
                addAll(track.artists.filter { it.isNotBlank() })
            }.distinct().joinToString(", ").ifBlank { source.name }
            val hash = sha256Short("${source.storageKey}::${track.id}")
            val compositeId = "addon_${source.id}__$hash"
            addonTrackRefByCompositeId[compositeId] = source.storageKey to track.id
            val songId = -(19_000_000_000_000L + kotlin.math.abs("${source.storageKey}::${track.id}".hashCode().toLong()))
            SearchResultItem.SongItem(
                Song.emptySong().copy(
                    id = songId.toString(),
                    title = track.title,
                    artist = artistStr,
                    album = track.album.orEmpty(),
                    duration = (track.durationSec ?: 0) * 1000L,
                    youtubeId = compositeId,
                    contentUriString = "addon://${source.storageKey}/${Uri.encode(track.id)}"
                )
            )
        }
    }

    suspend fun resolveStreamByTrackId(
        source: AddonSource,
        youtubeId: String,
        trackId: String
    ): AddonStreamResult? = withContext(Dispatchers.IO) {
        runCatching { fetchStream(source, youtubeId, trackId) }
            .onFailure { Timber.tag(TAG).d(it, "Add-on %s direct track stream failed", source.name) }
            .getOrNull()
    }

    fun getCachedStreamIfValid(youtubeId: String): AddonStreamResult? {
        val cached = streamCache.get(youtubeId) ?: return null
        if ((System.currentTimeMillis() - cached.cachedAtMs) >= STREAM_CACHE_TTL_MS) return null
        if (cached.result.isDashManifest && !File(Uri.parse(cached.result.playableUri).path.orEmpty()).exists()) {
            return null
        }
        registerActiveMetadata(youtubeId, cached.result)
        return cached.result
    }

    private fun querySourceForTrack(
        source: AddonSource,
        youtubeId: String,
        searchQuery: String,
        cleanTitle: String,
        cleanArtist: String
    ): AddonStreamResult? {
        val candidates = searchTracks(source.rootUrl, searchQuery)
        if (candidates.isEmpty()) return null

        val bestMatch = findBestMatch(cleanTitle, cleanArtist, candidates) ?: return null

        return fetchStream(source, youtubeId, bestMatch.id)
            ?: bestMatch.streamUrl?.takeIf { it.startsWith("http") }?.let { directUrl ->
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
    }

    private fun searchTracks(rootUrl: String, query: String): List<AddonSearchTrack> {
        val searchUrl = buildEndpointUrl(
            rootUrl = rootUrl,
            extraPathSegments = listOf("search"),
            queryParams = mapOf("q" to query)
        )
        val request = Request.Builder()
            .url(searchUrl)
            .header("Accept", "application/json")
            .get()
            .build()

        playbackHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return emptyList()
            val body = response.body?.string()?.trim().orEmpty()
            if (body.isBlank()) return emptyList()

            val array: JSONArray = when {
                body.startsWith("[") -> JSONArray(body)
                else -> {
                    val obj = JSONObject(body)
                    obj.optJSONArray("tracks")
                        ?: obj.optJSONArray("results")
                        ?: return emptyList()
                }
            }

            return buildList {
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    val id = item.optString("id").trim()
                    val title = item.optString("title").trim()
                    if (id.isBlank() || title.isBlank()) continue

                    val artistStr = item.optString("artist").trim().takeIf { it.isNotBlank() }
                    val artistsArr = item.optJSONArray("artists")
                    val artistsList = buildList {
                        if (artistsArr != null) {
                            for (a in 0 until artistsArr.length()) {
                                val entry = artistsArr.opt(a)
                                val name = when (entry) {
                                    is JSONObject -> entry.optString("name").trim()
                                    else -> entry?.toString()?.trim().orEmpty()
                                }
                                if (name.isNotBlank()) add(name)
                            }
                        }
                    }
                    val durationSec = item.optInt("duration", -1).takeIf { it > 0 }
                    val format = item.optString("format").trim().takeIf { it.isNotBlank() }
                        ?: item.optString("codec").trim().takeIf { it.isNotBlank() }
                    val isrc = item.optString("isrc").trim().takeIf { it.isNotBlank() }
                    val inlineUrl = item.optString("streamURL").trim().takeIf { it.isNotBlank() }
                        ?: item.optString("url").trim().takeIf { it.isNotBlank() }

                    add(
                        AddonSearchTrack(
                            id = id,
                            title = title,
                            artist = artistStr,
                            artists = artistsList,
                            album = item.optString("album").trim().takeIf { it.isNotBlank() },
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

    private fun fetchStream(
        source: AddonSource,
        youtubeId: String,
        trackId: String
    ): AddonStreamResult? {
        val streamUrl = buildEndpointUrl(
            rootUrl = source.rootUrl,
            extraPathSegments = listOf("stream", trackId)
        )
        val request = Request.Builder()
            .url(streamUrl)
            .header("Accept", "application/json")
            .get()
            .build()

        playbackHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val body = response.body?.string()?.trim().orEmpty()
            if (body.isBlank()) return null

            val json = JSONObject(body)
            val encryptedRaw = json.opt("encrypted")
            val isEncrypted = when (encryptedRaw) {
                is Boolean -> encryptedRaw
                is String -> encryptedRaw.isNotBlank() &&
                    !encryptedRaw.equals("false", ignoreCase = true) &&
                    !encryptedRaw.equals("none", ignoreCase = true) &&
                    !encryptedRaw.equals("null", ignoreCase = true)
                else -> false
            }
            if (isEncrypted) return null

            val rawManifestXml = json.optString("manifestXml").trim().takeIf { it.isNotBlank() }
                ?: json.optString("manifest").trim().takeIf {
                    it.startsWith("<") && (it.contains("<MPD", ignoreCase = true) || it.startsWith("<?xml", ignoreCase = true))
                }
            val directUrl = json.optString("url").trim().takeIf { it.isNotBlank() }
                ?: json.optString("streamURL").trim().takeIf { it.isNotBlank() }

            val rawFormat = json.optString("format").trim().takeIf { it.isNotBlank() }
                ?: json.optString("codec").trim().takeIf { it.isNotBlank() }
            val rawMime = json.optString("mimeType").trim().takeIf { it.isNotBlank() }
            val sampleRate = json.optInt("sampleRate", -1).takeIf { it > 0 }
            val bitDepth = json.optInt("bitDepth", -1).takeIf { it > 0 }
            val bitrate = json.optInt("bitrate", -1).takeIf { it > 0 }
            val headersObj = json.optJSONObject("headers")
            val headers = buildMap {
                if (headersObj != null) {
                    val keys = headersObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val v = headersObj.optString(k)
                        if (k.isNotBlank() && v.isNotBlank()) put(k, v)
                    }
                }
            }

            if (rawManifestXml != null) {
                val mpdUri = writeDashManifestFile(source.id, youtubeId, trackId, rawManifestXml)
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

            if (directUrl != null && (directUrl.startsWith("http://", ignoreCase = true) || directUrl.startsWith("https://", ignoreCase = true))) {
                val inferredMime = inferMimeType(rawFormat, rawMime, directUrl)
                val formatLabel = normalizeFormatLabel(rawFormat, inferredMime)
                return AddonStreamResult(
                    playableUri = directUrl,
                    mimeType = inferredMime,
                    format = formatLabel,
                    bitDepth = bitDepth,
                    sampleRate = sampleRate,
                    bitrate = bitrate,
                    headers = headers,
                    sourceId = source.id,
                    sourceName = source.name,
                    isDashManifest = false
                )
            }

            return null
        }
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
        activeQualityById[cleanId]?.let { return it }
        return loadPersistedQuality(cleanId)?.also { activeQualityById[cleanId] = it }
    }

    fun getCachedMimeType(videoId: String): String? {
        val cleanId = videoId.removePrefix("youtube://").removePrefix("youtube_")
        return activeMimeById[cleanId]
    }

    fun getHeadersForUri(url: String): Map<String, String> = activeHeadersByUri[url].orEmpty()

    fun isAddonStreamUri(url: String): Boolean = activeAddonUris.contains(url)

    fun clearCaches() {
        streamCache.evictAll()
        activeQualityById.clear()
        activeMimeById.clear()
        activeHeadersByUri.clear()
        activeAddonUris.clear()
        failedTrackCooldown.clear()
        runCatching { persistedMetaPrefs.edit().clear().apply() }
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
            sourceName = result.sourceName,
            sourceKind = result.sourceKind,
            resolvedUrl = result.playableUri
        )
        activeQualityById[cleanId] = qualityInfo
        activeQualityById[result.playableUri] = qualityInfo
        result.mimeType?.let { activeMimeById[cleanId] = it }
        activeAddonUris.add(result.playableUri)
        if (result.headers.isNotEmpty()) {
            activeHeadersByUri[result.playableUri] = result.headers
        }
        persistQuality(cleanId, qualityInfo)
    }

    private fun persistQuality(cleanId: String, info: AddonStreamQualityInfo) {
        if (cleanId.isBlank() || info.sourceName.isNullOrBlank()) return
        runCatching {
            val json = JSONObject().apply {
                info.format?.let { put("format", it) }
                info.bitDepth?.let { put("bitDepth", it) }
                info.sampleRate?.let { put("sampleRate", it) }
                put("sourceName", info.sourceName)
                info.sourceKind?.let { put("sourceKind", it) }
                info.resolvedUrl?.let { put("resolvedUrl", it) }
            }.toString()
            val editor = persistedMetaPrefs.edit()
            if (persistedMetaPrefs.all.size > 120) {
                editor.clear()
            }
            editor.putString(cleanId, json).apply()
        }
    }

    private fun loadPersistedQuality(cleanId: String): AddonStreamQualityInfo? {
        if (cleanId.isBlank()) return null
        val raw = runCatching { persistedMetaPrefs.getString(cleanId, null) }.getOrNull() ?: return null
        return runCatching {
            val obj = JSONObject(raw)
            AddonStreamQualityInfo(
                format = obj.optString("format").takeIf { it.isNotBlank() },
                bitDepth = obj.optInt("bitDepth", -1).takeIf { it > 0 },
                sampleRate = obj.optInt("sampleRate", -1).takeIf { it > 0 },
                sourceName = obj.optString("sourceName").takeIf { it.isNotBlank() },
                sourceKind = obj.optString("sourceKind").takeIf { it.isNotBlank() },
                resolvedUrl = obj.optString("resolvedUrl").takeIf { it.isNotBlank() }
            )
        }.getOrNull()
    }

    internal fun findBestMatch(
        targetTitle: String,
        targetArtist: String,
        candidates: List<AddonSearchTrack>
    ): AddonSearchTrack? {
        val normTargetTitle = normalizeText(targetTitle)
        if (normTargetTitle.isBlank()) return null
        val normTargetArtist = normalizeText(targetArtist)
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

            val totalScore = titleScore + artistScore
            if (totalScore >= 85 && totalScore > bestScore) {
                bestScore = totalScore
                bestCandidate = candidate
            }
        }
        return bestCandidate
    }

    private fun cleanTitleForSearch(raw: String): String =
        raw.replace(TITLE_NOISE_REGEX, " ")
            .replace(FEAT_REGEX, " ")
            .replace(MULTISPACE_REGEX, " ")
            .trim()

    private fun cleanArtistForSearch(raw: String): String =
        raw.replace(" - Topic", "", ignoreCase = true)
            .replace("VEVO", "", ignoreCase = true)
            .replace(MULTISPACE_REGEX, " ")
            .trim()

    private fun normalizeText(input: String): String {
        val decomposed = Normalizer.normalize(input, Normalizer.Form.NFD)
        val noDiacritics = decomposed.replace(Regex("""\p{InCombiningDiacriticalMarks}+"""), "")
        return noDiacritics.lowercase(Locale.US)
            .replace(NON_ALNUM_REGEX, " ")
            .replace(MULTISPACE_REGEX, " ")
            .trim()
    }

    private fun splitArtistTokens(artist: String): List<String> =
        artist.split(Regex("""[,&×xX/]|feat\.?|ft\.?|featuring""", RegexOption.IGNORE_CASE))
            .map { normalizeText(it) }
            .filter { it.length >= 2 }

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
