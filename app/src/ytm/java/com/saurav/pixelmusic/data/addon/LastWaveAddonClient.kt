package com.saurav.pixelmusic.data.addon

import android.content.Context
import android.net.Uri
import android.util.LruCache
import androidx.media3.common.MimeTypes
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
    private val sourcesStore: AddonSourcesStore,
    private val matchStore: AddonMatchStore
) {
    companion object {
        private const val TAG = "LastWaveAddonClient"
        private const val STREAM_CACHE_TTL_MS = 30 * 60 * 1000L
        private const val FAILED_COOLDOWN_MS = 10 * 60 * 1000L
        private const val PLAYBACK_RESOLUTION_BUDGET_MS = 12_000L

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

    private val ipv4FirstDns = okhttp3.Dns { hostname ->
        okhttp3.Dns.SYSTEM.lookup(hostname).sortedBy { it is java.net.Inet6Address }
    }

    private val playbackHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .dns(ipv4FirstDns)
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
        OkHttpClient.Builder()
            .dns(ipv4FirstDns)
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

        val cleanTitle = cleanTitleForSearch(title)
        val cleanArtist = cleanArtistForSearch(artist)
        val searchQuery = listOf(cleanTitle, cleanArtist)
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .trim()

        withTimeoutOrNull(PLAYBACK_RESOLUTION_BUDGET_MS) {
            for (source in enabledSources) {
                val result = runCatching {
                    resolveFromSource(source, cleanId, searchQuery, cleanTitle, cleanArtist)
                }.onFailure { err ->
                    Timber.tag(TAG).d(err, "Add-on %s failed; continuing fallback", source.name)
                }.getOrNull()

                if (result != null) {
                    streamCache.put(cleanId, CachedStreamEntry(result, System.currentTimeMillis()))
                    registerActiveMetadata(cleanId, result)
                    return@withTimeoutOrNull result
                }
            }
            null
        }
    }

    private fun resolveFromSource(
        source: AddonSource,
        youtubeId: String,
        searchQuery: String,
        cleanTitle: String,
        cleanArtist: String
    ): AddonStreamResult? {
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
                // Stored match failed to fetch stream: fall back to one fresh search and update stored match.
                if (searchQuery.isBlank()) return null
                return searchAndFetchFromSource(source, youtubeId, searchQuery, cleanTitle, cleanArtist)
            }

            is AddonMatchRecord.NoMatch -> {
                if (now - stored.checkedAtMs < AddonMatchStore.NO_MATCH_RETRY_INTERVAL_MS) {
                    return null
                }
                if (searchQuery.isBlank()) return null
                return searchAndFetchFromSource(source, youtubeId, searchQuery, cleanTitle, cleanArtist)
            }

            null -> {
                if (searchQuery.isBlank()) return null
                return searchAndFetchFromSource(source, youtubeId, searchQuery, cleanTitle, cleanArtist)
            }
        }
    }

    private fun searchAndFetchFromSource(
        source: AddonSource,
        youtubeId: String,
        searchQuery: String,
        cleanTitle: String,
        cleanArtist: String
    ): AddonStreamResult? {
        val candidates = searchTracks(source.rootUrl, searchQuery) ?: return null
        if (candidates.isEmpty()) {
            matchStore.saveNoMatch(source.storageKey, youtubeId)
            return null
        }

        val bestMatch = findBestMatch(cleanTitle, cleanArtist, candidates)
        if (bestMatch == null) {
            matchStore.saveNoMatch(source.storageKey, youtubeId)
            return null
        }

        val streamResult = fetchStream(source, youtubeId, bestMatch.id)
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

    private fun searchTracks(rootUrl: String, query: String): List<AddonSearchTrack>? {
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
            if (!response.isSuccessful) return null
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
        return activeQualityById[cleanId]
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
