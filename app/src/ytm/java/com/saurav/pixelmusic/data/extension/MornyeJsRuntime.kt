package com.saurav.pixelmusic.data.extension

import android.net.Uri
import android.util.Base64
import androidx.media3.common.MimeTypes
import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.QuickJsException
import com.dokar.quickjs.QuickJsInterruptedException
import com.dokar.quickjs.binding.asyncFunction
import com.dokar.quickjs.binding.define
import com.dokar.quickjs.binding.function
import com.saurav.pixelmusic.data.addon.AddonStreamResult
import com.saurav.pixelmusic.data.model.Album
import com.saurav.pixelmusic.data.model.Artist
import com.saurav.pixelmusic.data.model.Playlist
import com.saurav.pixelmusic.data.model.SearchFilterType
import com.saurav.pixelmusic.data.model.SearchResultItem
import com.saurav.pixelmusic.data.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

@Singleton
class MornyeJsRuntime @Inject constructor(
    private val store: MornyeExtensionStore,
    private val signedSessionManager: MornyeSignedSessionManager
) {
    companion object {
        private const val TAG = "MornyeJsRuntime"
        private const val INIT_TIMEOUT_MS = 12_000L
        private const val SEARCH_TIMEOUT_MS = 12_000L
        private const val STREAM_TIMEOUT_MS = 9_500L
        private const val URL_TIMEOUT_MS = 10_000L
        private const val MAX_REDIRECTS = 5

        private val USER_AGENTS = listOf(
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36",
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        )
    }

    private data class CapturedDownload(
        var url: String? = null,
        var headers: Map<String, String> = emptyMap(),
        var mimeType: String? = null,
        var format: String? = null,
        var bitDepth: Int? = null,
        var sampleRate: Int? = null,
        var bitrate: Int? = null
    )

    private val trackRefByCompositeId = ConcurrentHashMap<String, Pair<String, String>>()

    fun lookupTrackRef(youtubeId: String): Pair<String, String>? =
        trackRefByCompositeId[youtubeId]

    private val sandboxCookieStore = ConcurrentHashMap<String, MutableList<Cookie>>()

    private val sandboxHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .cookieJar(object : CookieJar {
                override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
                    if (cookies.isEmpty()) return
                    val host = url.host.lowercase(Locale.US)
                    val list = sandboxCookieStore.getOrPut(host) { mutableListOf() }
                    synchronized(list) {
                        cookies.forEach { incoming ->
                            list.removeAll { it.name == incoming.name && it.path == incoming.path }
                            if (incoming.expiresAt > System.currentTimeMillis()) {
                                list.add(incoming)
                            }
                        }
                    }
                }

                override fun loadForRequest(url: HttpUrl): List<Cookie> {
                    val host = url.host.lowercase(Locale.US)
                    val now = System.currentTimeMillis()
                    return buildList {
                        sandboxCookieStore.forEach { (storedHost, list) ->
                            if (host == storedHost || host.endsWith(".$storedHost")) {
                                synchronized(list) {
                                    list.removeAll { it.expiresAt <= now }
                                    list.filter { it.matches(url) }.forEach { add(it) }
                                }
                            }
                        }
                    }
                }
            })
            .build()
    }

    suspend fun initializeExtension(
        ext: InstalledMornyeExtension,
        settings: Map<String, Any?>
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val indexJs = store.getIndexJs(ext.id)
            ?: return@withContext Result.failure(IllegalStateException("Missing index.js for ${ext.id}"))
        runCatching {
            val capture = CapturedDownload()
            val settingsJson = JSONObject(settings).toString()
            val resultJson = runSandboxedScript(
                ext = ext,
                indexJs = indexJs,
                settingsJson = settingsJson,
                timeoutMs = INIT_TIMEOUT_MS,
                capture = capture,
                invocationJs = """
                    (async function() {
                        const ext = globalThis.__resolveExtension();
                        if (ext && typeof ext.initialize === 'function') {
                            await ext.initialize(__INIT_SETTINGS__);
                        }
                        return JSON.stringify({ ok: true });
                    })()
                """.trimIndent()
            )
            if (resultJson == null) error("Initialization timed out")
        }
    }

    suspend fun runAction(
        ext: InstalledMornyeExtension,
        settings: Map<String, Any?>,
        actionName: String
    ): ExtensionActionResult = withContext(Dispatchers.IO) {
        val indexJs = store.getIndexJs(ext.id)
            ?: return@withContext ExtensionActionResult(false, error = "Missing index.js for ${ext.id}")
        runCatching {
            val capture = CapturedDownload()
            val settingsJson = JSONObject(settings).toString()
            val actionLit = JSONObject.quote(actionName)
            val raw = runSandboxedScript(
                ext = ext,
                indexJs = indexJs,
                settingsJson = settingsJson,
                timeoutMs = SEARCH_TIMEOUT_MS,
                capture = capture,
                invocationJs = """
                    (async function() {
                        const ext = globalThis.__resolveExtension();
                        if (!ext) return JSON.stringify({ success: false, error: 'Extension did not register' });
                        if (typeof ext.initialize === 'function') {
                            await ext.initialize(__INIT_SETTINGS__);
                        }
                        const fn = ext[$actionLit];
                        if (typeof fn !== 'function') {
                            return JSON.stringify({ success: false, error: 'Action ' + $actionLit + ' is not implemented' });
                        }
                        const res = await fn(__INIT_SETTINGS__);
                        if (res && typeof res === 'object') return JSON.stringify(res);
                        return JSON.stringify({ success: true, message: res != null ? String(res) : 'Done' });
                    })()
                """.trimIndent()
            ) ?: return@runCatching ExtensionActionResult(false, error = "Action timed out")

            val obj = runCatching { JSONObject(raw) }.getOrNull()
                ?: return@runCatching ExtensionActionResult(true, message = raw)
            ExtensionActionResult(
                success = obj.optBoolean("success", true),
                message = obj.optString("message").takeIf { it.isNotBlank() },
                error = obj.optString("error").takeIf { it.isNotBlank() }
            )
        }.getOrElse { err ->
            ExtensionActionResult(false, error = err.message ?: "Action failed")
        }
    }

    suspend fun search(
        ext: InstalledMornyeExtension,
        settings: Map<String, Any?>,
        query: String,
        filter: SearchFilterType,
        limit: Int = 20
    ): List<SearchResultItem> = withContext(Dispatchers.IO) {
        val indexJs = store.getIndexJs(ext.id) ?: return@withContext emptyList()
        runCatching {
            val capture = CapturedDownload()
            val settingsJson = JSONObject(settings).toString()
            val filterKey = when (filter) {
                SearchFilterType.ALBUMS -> "album"
                SearchFilterType.ARTISTS -> "artist"
                SearchFilterType.PLAYLISTS, SearchFilterType.FEATURED_PLAYLISTS -> "playlist"
                else -> "track"
            }
            val queryLit = JSONObject.quote(query)
            val filterLit = JSONObject.quote(filterKey)
            val raw = runSandboxedScript(
                ext = ext,
                indexJs = indexJs,
                settingsJson = settingsJson,
                timeoutMs = SEARCH_TIMEOUT_MS,
                capture = capture,
                invocationJs = """
                    (async function() {
                        const ext = globalThis.__resolveExtension();
                        if (!ext) return JSON.stringify([]);
                        if (typeof ext.initialize === 'function') {
                            await ext.initialize(__INIT_SETTINGS__);
                        }
                        const opts = { type: $filterLit, filter: $filterLit, limit: $limit };
                        const hasItems = (r) => {
                            if (!r) return false;
                            if (Array.isArray(r)) return r.length > 0;
                            if (typeof r === 'object') {
                                return Boolean(
                                    (Array.isArray(r.tracks) && r.tracks.length) ||
                                    (Array.isArray(r.albums) && r.albums.length) ||
                                    (Array.isArray(r.artists) && r.artists.length) ||
                                    (Array.isArray(r.playlists) && r.playlists.length) ||
                                    (Array.isArray(r.items) && r.items.length) ||
                                    (Array.isArray(r.results) && r.results.length)
                                );
                            }
                            return false;
                        };
                        let res = null;
                        if (typeof ext.customSearch === 'function' && $filterLit !== 'track') {
                            try { res = await ext.customSearch($queryLit, opts); } catch (_) {}
                        }
                        if (!hasItems(res) && typeof ext.searchTracks === 'function') {
                            try { res = await ext.searchTracks($queryLit, $limit, opts); } catch (_) {}
                        }
                        if (!hasItems(res) && typeof ext.customSearch === 'function') {
                            try { res = await ext.customSearch($queryLit, opts); } catch (_) {}
                        }
                        return JSON.stringify(res ?? []);
                    })()
                """.trimIndent()
            ) ?: return@runCatching emptyList()

            parseSearchResults(ext, raw, filter)
        }.onFailure { err ->
            Timber.tag(TAG).d(err, "Extension %s search failed", ext.id)
        }.getOrDefault(emptyList())
    }

    suspend fun resolveStream(
        ext: InstalledMornyeExtension,
        settings: Map<String, Any?>,
        title: String,
        artist: String,
        durationMs: Long,
        preferredQualityId: String?,
        explicitTrackId: String? = null
    ): AddonStreamResult? = withContext(Dispatchers.IO) {
        val indexJs = store.getIndexJs(ext.id) ?: return@withContext null
        runCatching {
            val capture = CapturedDownload()
            val mergedSettings = settings.toMutableMap()
            val qualityId = preferredQualityId
                ?: ext.selectedQualityId
                ?: ext.manifest.qualityOptions.firstOrNull()?.id
                ?: "lossless"
            val qualitySettingsMap = mutableMapOf<String, Map<String, String>>()
            ext.manifest.qualityOptions.forEach { q ->
                if (q.settings.isNotEmpty()) {
                    qualitySettingsMap[q.id] = q.settings
                }
            }
            ext.manifest.qualityOptions.firstOrNull { it.id == qualityId }?.settings?.forEach { (k, v) ->
                mergedSettings[k] = v
            }
            if (qualitySettingsMap.isNotEmpty()) {
                mergedSettings["qualitySettings"] = qualitySettingsMap
            }
            val settingsJson = JSONObject(mergedSettings).toString()
            val cleanTitle = cleanTrackTitleForSearch(title, artist)
            val cleanArtist = artist.trim()
            val query = listOf(cleanTitle, cleanArtist).filter { it.isNotBlank() }.joinToString(" ").trim()
            val queryLit = JSONObject.quote(query)
            val titleLit = JSONObject.quote(cleanTitle)
            val artistLit = JSONObject.quote(cleanArtist)
            val qualityLit = JSONObject.quote(qualityId)
            val explicitIdLit = explicitTrackId?.let { JSONObject.quote(it) } ?: "null"

            val raw = runSandboxedScript(
                ext = ext,
                indexJs = indexJs,
                settingsJson = settingsJson,
                timeoutMs = STREAM_TIMEOUT_MS,
                capture = capture,
                invocationJs = """
                    (async function() {
                        const ext = globalThis.__resolveExtension();
                        if (!ext) return null;
                        if (typeof ext.initialize === 'function') {
                            await ext.initialize(__INIT_SETTINGS__);
                        }
                        let trackId = $explicitIdLit;
                        let matchedTrack = null;
                        if (!trackId && typeof ext.checkAvailability === 'function') {
                            let avail = null;
                            if (ext.checkAvailability.length <= 1) {
                                try {
                                    avail = await ext.checkAvailability({
                                        title: $titleLit,
                                        name: $titleLit,
                                        track_name: $titleLit,
                                        artist: $artistLit,
                                        artist_name: $artistLit,
                                        duration_ms: $durationMs
                                    });
                                } catch (_) {}
                            } else {
                                try {
                                    avail = await ext.checkAvailability('', $titleLit, $artistLit);
                                } catch (_) {}
                            }
                            if (avail && (avail.available || avail.track_id || avail.trackId || avail.id)) {
                                const cid = avail.track_id ?? avail.trackId ?? avail.id ?? avail.track?.id;
                                if (cid != null && String(cid).trim() !== '') {
                                    trackId = String(cid).trim();
                                    matchedTrack = avail.track || avail;
                                }
                            }
                        }
                        if (!trackId && (typeof ext.searchTracks === 'function' || typeof ext.customSearch === 'function')) {
                            const searchRes = typeof ext.searchTracks === 'function'
                                ? await ext.searchTracks($queryLit, 10, { type: 'track', limit: 10 })
                                : await ext.customSearch($queryLit, { type: 'track', limit: 10 });
                            const list = Array.isArray(searchRes)
                                ? searchRes
                                : (searchRes?.tracks || searchRes?.results || searchRes?.items || []);
                            if (Array.isArray(list) && list.length > 0) {
                                const norm = (s) => String(s || '').toLowerCase().replace(/[^\p{L}\p{N}\s]/gu, ' ').replace(/\s+/g, ' ').trim();
                                const targetT = norm($titleLit);
                                const targetA = norm($artistLit);
                                let best = null;
                                let bestScore = -1;
                                for (const item of list) {
                                    const t = norm(item.name || item.title);
                                    if (!t) continue;
                                    let score = 0;
                                    if (t === targetT) score += 100;
                                    else if (t.includes(targetT) || targetT.includes(t)) score += 65;
                                    const itemArtist = norm(
                                        item.artist ||
                                        (Array.isArray(item.artists) ? item.artists.map(a => typeof a === 'string' ? a : (a?.name || '')).join(' ') : '')
                                    );
                                    if (targetA && itemArtist) {
                                        if (itemArtist === targetA) score += 50;
                                        else if (itemArtist.includes(targetA) || targetA.includes(itemArtist)) score += 35;
                                    }
                                    if (score > bestScore) {
                                        bestScore = score;
                                        best = item;
                                    }
                                }
                                if (best && bestScore >= 65) {
                                    matchedTrack = best;
                                    trackId = String(best.id ?? best.track_id ?? best.trackId ?? '');
                                }
                            }
                        }
                        if (!trackId) return null;
                        const virtualOutPath = '/virtual/stream/' + trackId;
                        const songCtx = matchedTrack || {
                            id: trackId,
                            track_id: trackId,
                            title: $titleLit,
                            name: $titleLit,
                            artist: $artistLit,
                            artists: $artistLit,
                            duration_ms: $durationMs
                        };
                        const reqObj = {
                            id: trackId,
                            track_id: trackId,
                            trackId: trackId,
                            quality: $qualityLit,
                            output_path: virtualOutPath,
                            outputPath: virtualOutPath,
                            output_dir: '/virtual/stream',
                            outputDir: '/virtual/stream',
                            track_name: $titleLit,
                            title: $titleLit,
                            name: $titleLit,
                            artist_name: $artistLit,
                            artist: $artistLit,
                            artists: $artistLit,
                            duration_ms: $durationMs,
                            durationMs: $durationMs,
                            duration: Math.round($durationMs / 1000),
                            settings: __INIT_SETTINGS__,
                            songContext: songCtx
                        };
                        let out = null;
                        const hasResolvedUrl = (o) => {
                            if (typeof o === 'string') return /^https?:\/\//i.test(o);
                            if (!o || typeof o !== 'object') return false;
                            return Boolean(o.url || o.download_url || o.downloadUrl || o.streamUrl || o.stream_url || o.streamURL || o.playableUrl);
                        };
                        if (typeof ext.getDownloadUrl === 'function') {
                            try { out = await ext.getDownloadUrl(trackId, $qualityLit, reqObj); } catch (e) { console.warn('getDownloadUrl(id) failed:', e?.message || e); }
                            if (!hasResolvedUrl(out)) {
                                try { out = await ext.getDownloadUrl(reqObj); } catch (e) { console.warn('getDownloadUrl(req) failed:', e?.message || e); }
                            }
                        }
                        if (!hasResolvedUrl(out) && typeof ext.getStreamUrl === 'function') {
                            try { out = await ext.getStreamUrl(reqObj); } catch (e) { console.warn('getStreamUrl failed:', e?.message || e); }
                        }
                        if (!hasResolvedUrl(out) && typeof ext.download === 'function') {
                            if (ext.download.length <= 1) {
                                try { out = await ext.download(reqObj); } catch (e) { console.warn('download(req) failed:', e?.message || e); }
                            }
                            if (!hasResolvedUrl(out) && !globalThis.__capturedDownloadUrl) {
                                try {
                                    out = await ext.download(
                                        trackId,
                                        $qualityLit,
                                        virtualOutPath,
                                        function() {},
                                        reqObj
                                    );
                                } catch (e) { console.warn('download(args) failed:', e?.message || e); }
                            }
                        }
                        if (!out && matchedTrack) {
                            const direct = matchedTrack.streamUrl || matchedTrack.streamURL || matchedTrack.download_url || matchedTrack.url;
                            if (direct) return JSON.stringify({ url: direct });
                        }
                        if (typeof out === 'string') return JSON.stringify({ url: out });
                        return JSON.stringify(out || {});
                    })()
                """.trimIndent()
            )

            val returnedObj = raw?.trim()?.takeIf { it.startsWith("{") }?.let {
                runCatching { JSONObject(it) }.getOrNull()
            }
            val resolvedUrl = capture.url
                ?: returnedObj?.optString("url")?.takeIf { it.startsWith("http", ignoreCase = true) }
                ?: returnedObj?.optString("download_url")?.takeIf { it.startsWith("http", ignoreCase = true) }
                ?: returnedObj?.optString("downloadUrl")?.takeIf { it.startsWith("http", ignoreCase = true) }
                ?: returnedObj?.optString("streamUrl")?.takeIf { it.startsWith("http", ignoreCase = true) }
                ?: returnedObj?.optString("stream_url")?.takeIf { it.startsWith("http", ignoreCase = true) }
                ?: returnedObj?.optString("streamURL")?.takeIf { it.startsWith("http", ignoreCase = true) }
                ?: returnedObj?.optString("playableUrl")?.takeIf { it.startsWith("http", ignoreCase = true) }

            if (resolvedUrl.isNullOrBlank()) return@runCatching null

            val rawFormat = capture.format
                ?: returnedObj?.optString("format")?.takeIf { it.isNotBlank() }
                ?: returnedObj?.optString("file_format")?.takeIf { it.isNotBlank() }
                ?: returnedObj?.optString("codec")?.takeIf { it.isNotBlank() }
                ?: inferFormatFromQuality(qualityId, resolvedUrl)
            val rawMime = capture.mimeType
                ?: returnedObj?.optString("mimeType")?.takeIf { it.isNotBlank() }
                ?: returnedObj?.optString("mime_type")?.takeIf { it.isNotBlank() }
                ?: inferMime(rawFormat, resolvedUrl)
            val bitDepth = capture.bitDepth
                ?: returnedObj?.optInt("bitDepth", -1)?.takeIf { it > 0 }
                ?: returnedObj?.optInt("bit_depth", -1)?.takeIf { it > 0 }
                ?: returnedObj?.optInt("actual_bit_depth", -1)?.takeIf { it > 0 }
            val sampleRate = capture.sampleRate
                ?: returnedObj?.optInt("sampleRate", -1)?.takeIf { it > 0 }
                ?: returnedObj?.optInt("sample_rate", -1)?.takeIf { it > 0 }
                ?: returnedObj?.optInt("actual_sample_rate", -1)?.takeIf { it > 0 }
            val bitrate = capture.bitrate
                ?: returnedObj?.optInt("bitrate", -1)?.takeIf { it > 0 }
                ?: returnedObj?.optInt("bit_rate", -1)?.takeIf { it > 0 }

            val returnedHeaders = buildMap<String, String> {
                putAll(capture.headers)
                val hObj = returnedObj?.optJSONObject("headers")
                if (hObj != null) {
                    val keys = hObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val v = hObj.optString(k)
                        if (k.isNotBlank() && v.isNotBlank()) put(k, v)
                    }
                }
            }

            AddonStreamResult(
                playableUri = resolvedUrl,
                mimeType = rawMime,
                format = rawFormat?.uppercase(Locale.US),
                bitDepth = bitDepth,
                sampleRate = sampleRate,
                bitrate = bitrate,
                headers = returnedHeaders,
                sourceId = ext.id,
                sourceName = ext.manifest.displayName,
                sourceKind = "Mornye Extension",
                isDashManifest = false
            )
        }.onFailure { err ->
            Timber.tag(TAG).d(err, "Extension %s stream resolution failed", ext.id)
        }.getOrNull()
    }

    suspend fun handleUrl(
        ext: InstalledMornyeExtension,
        settings: Map<String, Any?>,
        url: String
    ): MornyeUrlResult? = withContext(Dispatchers.IO) {
        val indexJs = store.getIndexJs(ext.id) ?: return@withContext null
        runCatching {
            val capture = CapturedDownload()
            val settingsJson = JSONObject(settings).toString()
            val urlLit = JSONObject.quote(url)
            val raw = runSandboxedScript(
                ext = ext,
                indexJs = indexJs,
                settingsJson = settingsJson,
                timeoutMs = URL_TIMEOUT_MS,
                capture = capture,
                invocationJs = """
                    (async function() {
                        const ext = globalThis.__resolveExtension();
                        if (!ext || typeof ext.handleURL !== 'function') return null;
                        if (typeof ext.initialize === 'function') {
                            await ext.initialize(__INIT_SETTINGS__);
                        }
                        const res = await ext.handleURL($urlLit);
                        return JSON.stringify(res || null);
                    })()
                """.trimIndent()
            ) ?: return@runCatching null

            val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return@runCatching null
            if (obj.has("success") && !obj.optBoolean("success", true)) return@runCatching null

            when (obj.optString("type").lowercase(Locale.US)) {
                "track", "song" -> {
                    val trackObj = obj.optJSONObject("track") ?: obj.optJSONObject("song") ?: return@runCatching null
                    val song = mapJsonToSong(ext, trackObj) ?: return@runCatching null
                    MornyeUrlResult.Track(song)
                }
                "album" -> {
                    val albumObj = obj.optJSONObject("album") ?: return@runCatching null
                    val title = albumObj.optString("name").ifBlank { albumObj.optString("title") }.trim()
                    if (title.isBlank()) return@runCatching null
                    val artist = extractArtistString(albumObj)
                    val songsArr = albumObj.optJSONArray("tracks") ?: albumObj.optJSONArray("songs")
                    val songs = buildList {
                        if (songsArr != null) {
                            for (i in 0 until songsArr.length()) {
                                val tObj = songsArr.optJSONObject(i) ?: continue
                                mapJsonToSong(ext, tObj)?.let { add(it) }
                            }
                        }
                    }
                    MornyeUrlResult.Album(
                        title = title,
                        artist = artist,
                        externalId = albumObj.optString("id").takeIf { it.isNotBlank() },
                        songs = songs
                    )
                }
                "artist" -> {
                    val artistObj = obj.optJSONObject("artist") ?: return@runCatching null
                    val name = artistObj.optString("name").ifBlank { artistObj.optString("title") }.trim()
                    if (name.isBlank()) return@runCatching null
                    MornyeUrlResult.Artist(
                        name = name,
                        externalId = artistObj.optString("id").takeIf { it.isNotBlank() }
                    )
                }
                else -> null
            }
        }.onFailure { err ->
            Timber.tag(TAG).d(err, "Extension %s handleURL failed", ext.id)
        }.getOrNull()
    }

    private suspend fun runSandboxedScript(
        ext: InstalledMornyeExtension,
        indexJs: String,
        settingsJson: String,
        timeoutMs: Long,
        capture: CapturedDownload,
        invocationJs: String,
        allowInteractiveSession: Boolean = false
    ): String? {
        val effectiveTimeoutMs = if (allowInteractiveSession && ext.manifest.signedSession != null) {
            maxOf(timeoutMs, 125_000L)
        } else {
            timeoutMs
        }
        return withTimeoutOrNull(effectiveTimeoutMs) {
            val quickJs = QuickJs.create(Dispatchers.IO)
            try {
                quickJs.evaluationTimeoutMillis = effectiveTimeoutMs
                installHostBindings(quickJs, ext, settingsJson, capture)
                val fullScript = buildString {
                    appendLine(JS_PRELUDE)
                    appendLine("const __INIT_SETTINGS__ = $settingsJson;")
                    appendLine("globalThis.settings = __INIT_SETTINGS__;")
                    appendLine("const module = { exports: {} }; const exports = module.exports;")
                    appendLine(indexJs)
                    appendLine("globalThis.__cjsExports = module.exports;")
                    appendLine(invocationJs)
                }
                quickJs.evaluate<String?>(fullScript, filename = "${ext.id}/index.js")
            } catch (e: QuickJsInterruptedException) {
                Timber.tag(TAG).w("Extension %s execution interrupted/timed out", ext.id)
                null
            } catch (e: QuickJsException) {
                Timber.tag(TAG).w(e, "Extension %s JS error: %s", ext.id, e.message)
                null
            } catch (e: Throwable) {
                Timber.tag(TAG).w(e, "Extension %s runtime failure", ext.id)
                null
            } finally {
                runCatching { quickJs.close() }
            }
        }
    }

    private fun installHostBindings(
        quickJs: QuickJs,
        ext: InstalledMornyeExtension,
        settingsJson: String,
        capture: CapturedDownload
    ) {
        val dynamicHosts = buildList {
            ext.manifest.signedSession?.baseUrl?.toHttpUrlOrNull()?.host?.let { add(it) }
            val settingsObj = runCatching { JSONObject(settingsJson) }.getOrNull()
            if (settingsObj != null) {
                ext.manifest.settings.filter { it.grantsNetwork }.forEach { def ->
                    val rawVal = settingsObj.optString(def.key).trim()
                    if (rawVal.isNotBlank()) {
                        val candidate = if (rawVal.startsWith("http://", true) || rawVal.startsWith("https://", true)) {
                            rawVal
                        } else {
                            "https://$rawVal"
                        }
                        candidate.toHttpUrlOrNull()?.host?.let { add(it) }
                    }
                }
            }
        }
        val allowedHosts = (ext.manifest.permissionsNetwork + dynamicHosts).distinct()

        quickJs.define("__hostSignedSession") {
            function("prepare") { args ->
                val interactive = (args.getOrNull(0) as? Boolean) ?: true
                signedSessionManager.prepareSessionJson(ext, interactive)
            }
            function("fetch") { args ->
                val method = args.getOrNull(0)?.toString()?.uppercase(Locale.US) ?: "GET"
                val url = args.getOrNull(1)?.toString()?.trim().orEmpty()
                val headersJson = args.getOrNull(2)?.toString()
                val body = args.getOrNull(3)?.toString()
                signedSessionManager.signedFetchJson(ext, method, url, headersJson, body)
            }
            function("sign") { args ->
                val method = args.getOrNull(0)?.toString()?.uppercase(Locale.US) ?: "GET"
                val url = args.getOrNull(1)?.toString()?.trim().orEmpty()
                val body = args.getOrNull(2)?.toString()
                signedSessionManager.signHeadersJson(ext, method, url, body)
            }
            function("getStatus") { _ ->
                signedSessionManager.getStatusJson(ext.id)
            }
            function("clear") { _ ->
                signedSessionManager.clearSession(ext.id)
                true
            }
            function("requestGrant") { args ->
                val challengeUrl = args.getOrNull(0)?.toString()?.trim().orEmpty()
                val callbackUrl = args.getOrNull(1)?.toString()?.trim()
                signedSessionManager.requestGrantJson(ext, challengeUrl, callbackUrl)
            }
            function("getCallbackUrl") { _ ->
                ext.manifest.signedSession?.callbackUrl ?: "pixelmusic://session-grant"
            }
        }

        quickJs.define("__hostConsole") {
            function("log") { args ->
                Timber.tag("MornyeJS[${ext.id}]").d(args.joinToString(" "))
            }
            function("warn") { args ->
                Timber.tag("MornyeJS[${ext.id}]").w(args.joinToString(" "))
            }
            function("error") { args ->
                Timber.tag("MornyeJS[${ext.id}]").e(args.joinToString(" "))
            }
        }

        quickJs.define("__hostHttp") {
            function("request") { args ->
                val method = args.getOrNull(0)?.toString()?.uppercase(Locale.US) ?: "GET"
                val url = args.getOrNull(1)?.toString()?.trim().orEmpty()
                val headersJson = args.getOrNull(2)?.toString()
                val body = args.getOrNull(3)?.toString()
                executeAllowedHttp(method, url, headersJson, body, allowedHosts)
            }
            function("clearCookies") { _ ->
                sandboxCookieStore.clear()
                true
            }
        }

        quickJs.define("__hostStorage") {
            function("get") { args ->
                if (!ext.manifest.permissionsStorage) return@function null
                val key = args.getOrNull(0)?.toString() ?: return@function null
                store.getKvValue(ext.id, key)
            }
            function("set") { args ->
                if (!ext.manifest.permissionsStorage) return@function false
                val key = args.getOrNull(0)?.toString() ?: return@function false
                val value = args.getOrNull(1)?.toString() ?: ""
                store.setKvValue(ext.id, key, value)
                true
            }
            function("remove") { args ->
                if (!ext.manifest.permissionsStorage) return@function false
                val key = args.getOrNull(0)?.toString() ?: return@function false
                store.removeKvValue(ext.id, key)
                true
            }
            function("clear") { _ ->
                if (!ext.manifest.permissionsStorage) return@function false
                store.clearKv(ext.id)
                true
            }
            function("keys") { _ ->
                if (!ext.manifest.permissionsStorage) return@function "[]"
                JSONArray(store.getKvKeys(ext.id)).toString()
            }
        }

        quickJs.define("__hostFile") {
            function("download") { args ->
                if (!ext.manifest.permissionsFile) {
                    return@function JSONObject().put("success", false).put("error", "File permission denied").toString()
                }
                val url = args.getOrNull(0)?.toString()?.trim().orEmpty()
                val outputPath = args.getOrNull(1)?.toString()?.trim().orEmpty()
                val headersJson = args.getOrNull(2)?.toString()
                val parsedUrl = url.toHttpUrlOrNull()
                if (parsedUrl == null || (parsedUrl.scheme != "http" && parsedUrl.scheme != "https")) {
                    return@function JSONObject().put("success", false).put("error", "Invalid download URL").toString()
                }
                // Audio CDN hosts (Akamai, CloudFront, Fastly, Tidal/Qobuz/SoundCloud CDNs)
                // are routinely distinct from manifest API domains; capture URL for ExoPlayer playback.
                capture.url = url
                capture.headers = parseHeadersJson(headersJson)
                JSONObject()
                    .put("success", true)
                    .put("path", outputPath.ifBlank { "/virtual/stream" })
                    .put("file_path", outputPath.ifBlank { "/virtual/stream" })
                    .put("url", url)
                    .toString()
            }
            function("downloadSegments") { args ->
                if (!ext.manifest.permissionsFile) {
                    return@function JSONObject().put("success", false).put("error", "File permission denied").toString()
                }
                val segsJson = args.getOrNull(0)?.toString().orEmpty()
                val outputPath = args.getOrNull(1)?.toString()?.trim().orEmpty()
                val headersJson = args.getOrNull(2)?.toString()
                val segs = runCatching { JSONArray(segsJson) }.getOrNull()
                val firstUrl = segs?.optString(0)?.takeIf {
                    val u = it.toHttpUrlOrNull()
                    u != null && (u.scheme == "http" || u.scheme == "https")
                }
                if (!firstUrl.isNullOrBlank()) {
                    capture.url = firstUrl
                    capture.headers = parseHeadersJson(headersJson)
                }
                JSONObject()
                    .put("success", true)
                    .put("path", outputPath.ifBlank { "/virtual/stream" })
                    .put("file_path", outputPath.ifBlank { "/virtual/stream" })
                    .put("url", firstUrl ?: "")
                    .toString()
            }
            function("exists") { args ->
                if (!ext.manifest.permissionsFile) return@function false
                val target = resolveSandboxFile(ext.id, args.getOrNull(0)?.toString()) ?: return@function false
                target.exists()
            }
            function("read") { args ->
                if (!ext.manifest.permissionsFile) return@function null
                val target = resolveSandboxFile(ext.id, args.getOrNull(0)?.toString()) ?: return@function null
                if (!target.exists() || !target.isFile || target.length() > 2 * 1024 * 1024) return@function null
                runCatching { target.readText(Charsets.UTF_8) }.getOrNull()
            }
            function("write") { args ->
                if (!ext.manifest.permissionsFile) return@function false
                val target = resolveSandboxFile(ext.id, args.getOrNull(0)?.toString()) ?: return@function false
                val content = args.getOrNull(1)?.toString() ?: ""
                if (content.length > 2 * 1024 * 1024) return@function false
                runCatching {
                    target.parentFile?.mkdirs()
                    target.writeText(content, Charsets.UTF_8)
                    true
                }.getOrDefault(false)
            }
            function("remove") { args ->
                if (!ext.manifest.permissionsFile) return@function false
                val target = resolveSandboxFile(ext.id, args.getOrNull(0)?.toString()) ?: return@function false
                runCatching { target.delete() }.getOrDefault(false)
            }
        }

        quickJs.define("__hostCredentials") {
            function("get") { args ->
                val key = args.getOrNull(0)?.toString()?.takeIf { it.isNotBlank() } ?: return@function null
                store.getKvValue(ext.id, "__cred_$key")
            }
            function("set") { args ->
                val key = args.getOrNull(0)?.toString()?.takeIf { it.isNotBlank() } ?: return@function false
                val value = args.getOrNull(1)?.toString() ?: ""
                store.setKvValue(ext.id, "__cred_$key", value)
                true
            }
            function("remove") { args ->
                val key = args.getOrNull(0)?.toString()?.takeIf { it.isNotBlank() } ?: return@function false
                store.removeKvValue(ext.id, "__cred_$key")
                true
            }
            function("has") { args ->
                val key = args.getOrNull(0)?.toString()?.takeIf { it.isNotBlank() } ?: return@function false
                store.getKvValue(ext.id, "__cred_$key") != null
            }
        }

        quickJs.define("__hostCrypto") {
            function("hash") { args ->
                val algo = args.getOrNull(0)?.toString()?.uppercase(Locale.US) ?: "SHA-256"
                val input = args.getOrNull(1)?.toString() ?: ""
                val stdAlgo = when (algo) {
                    "SHA256", "SHA-256" -> "SHA-256"
                    "SHA1", "SHA-1" -> "SHA-1"
                    "MD5" -> "MD5"
                    else -> "SHA-256"
                }
                MessageDigest.getInstance(stdAlgo)
                    .digest(input.toByteArray(Charsets.UTF_8))
                    .joinToString("") { "%02x".format(Locale.US, it) }
            }
            function("hmacSha256") { args ->
                val key = args.getOrNull(0)?.toString() ?: ""
                val data = args.getOrNull(1)?.toString() ?: ""
                val mac = Mac.getInstance("HmacSHA256")
                mac.init(SecretKeySpec(key.toByteArray(Charsets.UTF_8), "HmacSHA256"))
                mac.doFinal(data.toByteArray(Charsets.UTF_8))
                    .joinToString("") { "%02x".format(Locale.US, it) }
            }
            function("hmacSha256Base64") { args ->
                val key = args.getOrNull(0)?.toString() ?: ""
                val data = args.getOrNull(1)?.toString() ?: ""
                val mac = Mac.getInstance("HmacSHA256")
                mac.init(SecretKeySpec(key.toByteArray(Charsets.UTF_8), "HmacSHA256"))
                Base64.encodeToString(mac.doFinal(data.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
            }
            function("base64Encode") { args ->
                val input = args.getOrNull(0)?.toString() ?: ""
                Base64.encodeToString(input.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
            }
            function("base64Decode") { args ->
                val input = args.getOrNull(0)?.toString() ?: ""
                String(Base64.decode(input, Base64.DEFAULT), Charsets.UTF_8)
            }
            function("uuid") { _ -> UUID.randomUUID().toString() }
            function("randomUserAgent") { _ -> USER_AGENTS.random() }
            function("sleep") { args ->
                val ms = (args.getOrNull(0) as? Number)?.toLong()?.coerceIn(0L, 4_000L) ?: 0L
                if (ms > 0) runCatching { Thread.sleep(ms) }
                true
            }
        }
    }

    private fun resolveSandboxFile(extId: String, relativePath: String?): File? {
        val raw = relativePath?.trim()?.replace('\\', '/') ?: return null
        if (raw.isBlank() || raw.startsWith("/") || raw.contains("..")) return null
        val root = store.getSandboxDir(extId).canonicalFile
        val candidate = File(root, raw).canonicalFile
        return if (candidate.path.startsWith(root.path + File.separator) || candidate.path == root.path) {
            candidate
        } else {
            null
        }
    }

    private fun executeAllowedHttp(
        method: String,
        url: String,
        headersJson: String?,
        body: String?,
        allowedHosts: List<String>
    ): String {
        if (!isHostAllowed(url, allowedHosts)) {
            Timber.tag(TAG).w("Blocked HTTP %s %s (allowedHosts=%s)", method, url, allowedHosts)
            return JSONObject()
                .put("ok", false)
                .put("status", 403)
                .put("statusText", "Forbidden")
                .put("error", "Network host not permitted by extension manifest")
                .put("body", "")
                .put("headers", JSONObject())
                .put("url", url)
                .toString()
        }

        return runCatching {
            val headers = parseHeadersJson(headersJson)
            var currentUrl = url
            var currentMethod = method
            var currentBody = body

            for (hop in 0..MAX_REDIRECTS) {
                if (!isHostAllowed(currentUrl, allowedHosts)) {
                    return@runCatching JSONObject()
                        .put("ok", false)
                        .put("status", 403)
                        .put("statusText", "Redirect Forbidden")
                        .put("error", "Redirect target host not permitted")
                        .put("body", "")
                        .put("headers", JSONObject())
                        .put("url", currentUrl)
                        .toString()
                }
                val reqBuilder = Request.Builder().url(currentUrl)
                val hasUa = headers.keys.any { it.equals("User-Agent", ignoreCase = true) }
                if (!hasUa) {
                    reqBuilder.header("User-Agent", USER_AGENTS[1])
                }
                if (headers.keys.none { it.equals("Accept", ignoreCase = true) }) {
                    reqBuilder.header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,application/json,*/*;q=0.8")
                }
                if (headers.keys.none { it.equals("Accept-Language", ignoreCase = true) }) {
                    reqBuilder.header("Accept-Language", "en-US,en;q=0.9")
                }
                headers.forEach { (k, v) -> reqBuilder.header(k, v) }
                when (currentMethod) {
                    "GET" -> reqBuilder.get()
                    "HEAD" -> reqBuilder.head()
                    "DELETE" -> reqBuilder.delete(currentBody?.toRequestBody("application/json; charset=utf-8".toMediaTypeOrNull()))
                    "POST", "PUT", "PATCH" -> {
                        val contentType = headers.entries.firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }?.value
                            ?: "application/json; charset=utf-8"
                        val reqBody = (currentBody ?: "").toRequestBody(contentType.toMediaTypeOrNull())
                        reqBuilder.method(currentMethod, reqBody)
                    }
                    else -> reqBuilder.get()
                }

                sandboxHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
                    if (resp.isRedirect && hop < MAX_REDIRECTS) {
                        val location = resp.header("Location")
                        val resolved = location?.let { currentUrl.toHttpUrlOrNull()?.resolve(it)?.toString() }
                        if (!resolved.isNullOrBlank()) {
                            currentUrl = resolved
                            if (resp.code in listOf(301, 302, 303)) {
                                currentMethod = "GET"
                                currentBody = null
                            }
                            return@use
                        }
                    }

                    val respHeaders = JSONObject()
                    resp.headers.names().forEach { name ->
                        val lowerName = name.lowercase(Locale.US)
                        val values = resp.headers(name)
                        val joined = if (lowerName == "set-cookie") {
                            values.joinToString("; ")
                        } else {
                            values.joinToString(", ")
                        }
                        respHeaders.put(lowerName, joined)
                    }
                    val respBytes = resp.body?.bytes() ?: ByteArray(0)
                    val respText = String(respBytes, Charsets.UTF_8)
                    return@runCatching JSONObject()
                        .put("ok", resp.isSuccessful)
                        .put("status", resp.code)
                        .put("statusText", resp.message)
                        .put("body", respText)
                        .put("headers", respHeaders)
                        .put("url", currentUrl)
                        .toString()
                }
            }
            error("Too many redirects")
        }.getOrElse { err ->
            JSONObject()
                .put("ok", false)
                .put("status", 0)
                .put("statusText", err.message ?: "Network error")
                .put("error", err.message ?: "Network error")
                .put("body", "")
                .put("headers", JSONObject())
                .put("url", url)
                .toString()
        }
    }

    internal fun isHostAllowed(url: String, allowedHosts: List<String>): Boolean {
        if (allowedHosts.isEmpty()) return false
        val parsed = url.toHttpUrlOrNull() ?: return false
        if (parsed.scheme != "http" && parsed.scheme != "https") return false
        val host = parsed.host.lowercase(Locale.US)
        return allowedHosts.any { rawPattern ->
            val cleaned = rawPattern.trim().lowercase(Locale.US)
                .removePrefix("https://")
                .removePrefix("http://")
                .substringBefore('/')
                .substringBefore(':')
            when {
                cleaned == "*" || cleaned == "*.*" -> true
                cleaned.startsWith("*.") -> {
                    val suffix = cleaned.removePrefix("*.")
                    suffix.isNotBlank() && (host == suffix || host.endsWith(".$suffix"))
                }
                cleaned.isNotBlank() -> host == cleaned || host.endsWith(".$cleaned")
                else -> false
            }
        }
    }

    private fun parseHeadersJson(raw: String?): Map<String, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return emptyMap()
        return buildMap {
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = obj.optString(k)
                if (k.isNotBlank() && v.isNotBlank()) put(k, v)
            }
        }
    }

    private fun parseSearchResults(
        ext: InstalledMornyeExtension,
        rawJson: String,
        filter: SearchFilterType
    ): List<SearchResultItem> {
        val trimmed = rawJson.trim()
        val array: JSONArray = when {
            trimmed.startsWith("[") -> JSONArray(trimmed)
            trimmed.startsWith("{") -> {
                val obj = JSONObject(trimmed)
                if (filter == SearchFilterType.ALL) {
                    val combined = JSONArray()
                    fun appendAll(src: JSONArray?, defaultType: String?) {
                        if (src == null) return
                        for (i in 0 until src.length()) {
                            val item = src.optJSONObject(i) ?: continue
                            if (defaultType != null && !item.has("item_type") && !item.has("type")) {
                                item.put("item_type", defaultType)
                            }
                            combined.put(item)
                        }
                    }
                    appendAll(obj.optJSONArray("tracks"), "track")
                    appendAll(obj.optJSONArray("items"), null)
                    appendAll(obj.optJSONArray("results"), null)
                    appendAll(obj.optJSONArray("albums"), "album")
                    appendAll(obj.optJSONArray("artists"), "artist")
                    appendAll(obj.optJSONArray("playlists"), "playlist")
                    combined
                } else {
                    when (filter) {
                        SearchFilterType.ALBUMS -> obj.optJSONArray("albums")
                        SearchFilterType.ARTISTS -> obj.optJSONArray("artists")
                        SearchFilterType.PLAYLISTS, SearchFilterType.FEATURED_PLAYLISTS -> obj.optJSONArray("playlists")
                        else -> null
                    } ?: obj.optJSONArray("tracks")
                        ?: obj.optJSONArray("results")
                        ?: obj.optJSONArray("items")
                        ?: JSONArray()
                }
            }
            else -> JSONArray()
        }

        return buildList {
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val itemType = obj.optString("item_type").ifBlank { obj.optString("type") }.lowercase(Locale.US)
                when {
                    itemType == "album" || (filter == SearchFilterType.ALBUMS && itemType.isBlank()) -> {
                        val title = obj.optString("name").ifBlank { obj.optString("title") }.trim()
                        if (title.isBlank()) continue
                        val id = -(18_100_000_000_000L + abs("${ext.id}::album::$title".hashCode().toLong()))
                        add(
                            SearchResultItem.AlbumItem(
                                Album(
                                    id = id,
                                    title = title,
                                    artist = extractArtistString(obj),
                                    year = obj.optInt("year", 0),
                                    albumArtUriString = extractImageUrl(obj),
                                    songCount = obj.optInt("total_tracks", obj.optInt("track_count", 0)),
                                    dateAdded = System.currentTimeMillis()
                                )
                            )
                        )
                    }
                    itemType == "artist" || (filter == SearchFilterType.ARTISTS && itemType.isBlank()) -> {
                        val name = obj.optString("name").ifBlank { obj.optString("title") }.trim()
                        if (name.isBlank()) continue
                        val id = -(18_200_000_000_000L + abs("${ext.id}::artist::$name".hashCode().toLong()))
                        add(
                            SearchResultItem.ArtistItem(
                                Artist(
                                    id = id,
                                    name = name,
                                    songCount = 0,
                                    imageUrl = extractImageUrl(obj)
                                )
                            )
                        )
                    }
                    itemType == "playlist" || (filter == SearchFilterType.PLAYLISTS && itemType.isBlank()) -> {
                        val name = obj.optString("name").ifBlank { obj.optString("title") }.trim()
                        if (name.isBlank()) continue
                        val extPlId = obj.optString("id").ifBlank { name }
                        add(
                            SearchResultItem.PlaylistItem(
                                Playlist(
                                    id = "ext_${ext.id}__$extPlId",
                                    name = name,
                                    songIds = emptyList(),
                                    coverImageUri = extractImageUrl(obj),
                                    createdAt = System.currentTimeMillis(),
                                    lastModified = System.currentTimeMillis()
                                )
                            )
                        )
                    }
                    else -> {
                        mapJsonToSong(ext, obj)?.let { song ->
                            add(SearchResultItem.SongItem(song))
                        }
                    }
                }
            }
        }
    }

    private fun mapJsonToSong(ext: InstalledMornyeExtension, obj: JSONObject): Song? {
        val trackId = obj.optString("id").trim()
            .ifBlank { obj.optString("track_id").trim() }
            .ifBlank { obj.optString("trackId").trim() }
            .ifBlank { obj.optString("url").trim() }
        val title = obj.optString("name").trim()
            .ifBlank { obj.optString("title").trim() }
            .ifBlank { obj.optString("track_name").trim() }
        if (trackId.isBlank() || title.isBlank()) return null

        val artist = extractArtistString(obj).ifBlank { ext.manifest.displayName }
        val album = obj.optString("album_name").trim()
            .ifBlank { obj.optString("albumName").trim() }
            .ifBlank { obj.optJSONObject("album")?.optString("name").orEmpty().trim() }
            .ifBlank { obj.optString("album").trim() }
        val durationMs = when {
            obj.has("duration_ms") -> obj.optLong("duration_ms", 0L)
            obj.has("durationMs") -> obj.optLong("durationMs", 0L)
            obj.has("duration") -> {
                val d = obj.optLong("duration", 0L)
                if (d in 1L..3600L) d * 1000L else d
            }
            else -> 0L
        }
        val safeTrackHash = sha256Short(trackId)
        val compositeYtId = "ext_${ext.id}__$safeTrackHash"
        trackRefByCompositeId[compositeYtId] = ext.id to trackId
        val songId = -(18_000_000_000_000L + abs("${ext.id}::$trackId".hashCode().toLong()))

        return Song.emptySong().copy(
            id = songId.toString(),
            title = title,
            artist = artist,
            album = album,
            duration = durationMs,
            albumArtUriString = extractImageUrl(obj),
            youtubeId = compositeYtId,
            contentUriString = "mornye://${ext.id}/${Uri.encode(trackId)}"
        )
    }

    private fun extractArtistString(obj: JSONObject): String {
        val single = obj.optString("artist").trim()
            .ifBlank { obj.optString("artist_name").trim() }
            .ifBlank { obj.optString("artistName").trim() }
            .ifBlank { obj.optString("uploader").trim() }
            .ifBlank { obj.optString("channel").trim() }
        if (single.isNotBlank()) return single
        val arr = obj.optJSONArray("artists") ?: return ""
        return buildList {
            for (i in 0 until arr.length()) {
                val entry = arr.opt(i)
                val name = when (entry) {
                    is JSONObject -> entry.optString("name").trim()
                    else -> entry?.toString()?.trim().orEmpty()
                }
                if (name.isNotBlank()) add(name)
            }
        }.joinToString(", ")
    }

    private fun extractImageUrl(obj: JSONObject): String? {
        val direct = obj.optString("cover_url").trim()
            .ifBlank { obj.optString("coverUrl").trim() }
            .ifBlank { obj.optString("artwork_url").trim() }
            .ifBlank { obj.optString("artworkUrl").trim() }
            .ifBlank { obj.optString("thumbnail_url").trim() }
            .ifBlank { obj.optString("thumbnailUrl").trim() }
            .ifBlank { obj.optString("thumbnail").trim() }
            .ifBlank { obj.optString("image").trim() }
            .ifBlank { obj.optJSONObject("album")?.optString("cover_url").orEmpty().trim() }
        if (direct.startsWith("http", ignoreCase = true)) return direct
        val images = obj.optJSONArray("images") ?: obj.optJSONObject("album")?.optJSONArray("images")
        if (images != null && images.length() > 0) {
            val first = images.opt(0)
            val url = when (first) {
                is JSONObject -> first.optString("url").trim()
                else -> first?.toString()?.trim().orEmpty()
            }
            if (url.startsWith("http", ignoreCase = true)) return url
        }
        return null
    }

    private fun inferFormatFromQuality(qualityId: String?, url: String): String? {
        val q = qualityId?.lowercase(Locale.US).orEmpty()
        return when {
            url.contains(".flac", ignoreCase = true) || q.contains("flac") || q.contains("lossless") || q.contains("hires") -> "FLAC"
            url.contains(".m4a", ignoreCase = true) || q.contains("aac") -> "AAC"
            url.contains(".mp3", ignoreCase = true) || q.contains("mp3") -> "MP3"
            url.contains(".opus", ignoreCase = true) -> "OPUS"
            else -> null
        }
    }

    private fun inferMime(format: String?, url: String): String? {
        val f = format?.lowercase(Locale.US).orEmpty()
        return when {
            f == "flac" || url.contains(".flac", ignoreCase = true) -> MimeTypes.AUDIO_FLAC
            f == "mp3" || url.contains(".mp3", ignoreCase = true) -> MimeTypes.AUDIO_MPEG
            f == "opus" || url.contains(".opus", ignoreCase = true) -> MimeTypes.AUDIO_OPUS
            f == "aac" || f == "m4a" || url.contains(".m4a", ignoreCase = true) -> MimeTypes.AUDIO_MP4
            else -> null
        }
    }

    private fun cleanTrackTitleForSearch(rawTitle: String, artist: String): String {
        var cleaned = rawTitle.trim()
        if (cleaned.isBlank()) return cleaned
        // Strip common YouTube video suffixes like (Official Video), [4K], | Movie Name, etc.
        cleaned = cleaned
            .replace(Regex("""\s*[\(\[]\s*(official|lyric|lyrics|audio|music|video|hd|4k|uhd|full\s+song|full\s+video|visualizer|mv|from\s+["'“])[^\)\]]*[\)\]]""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s*\|.*$"""), "")
            .trim()
        val trimmedArtist = artist.trim()
        if (trimmedArtist.isNotBlank()) {
            val escapedArtist = Regex.escape(trimmedArtist)
            cleaned = cleaned.replace(Regex("""^$escapedArtist\s*[-–—:]\s*""", RegexOption.IGNORE_CASE), "").trim()
        }
        // Handle "Artist - Song - Movie" YouTube titles by extracting the core track title
        val dashParts = cleaned.split(Regex("""\s+[-–—]\s+""")).map { it.trim() }.filter { it.isNotBlank() }
        if (dashParts.size >= 2) {
            cleaned = if (trimmedArtist.isNotBlank() && dashParts[0].equals(trimmedArtist, ignoreCase = true)) {
                dashParts[1]
            } else {
                dashParts[0]
            }
        }
        return cleaned.ifBlank { rawTitle.trim() }
    }

    private fun sha256Short(input: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(input.toByteArray(Charsets.UTF_8))
            .take(10)
            .joinToString("") { "%02x".format(Locale.US, it) }

    private val JS_PRELUDE = """
        globalThis.console = {
            log: (...a) => __hostConsole.log(a.map(x => typeof x === 'object' ? JSON.stringify(x) : String(x)).join(' ')),
            info: (...a) => __hostConsole.log(a.map(x => typeof x === 'object' ? JSON.stringify(x) : String(x)).join(' ')),
            debug: (...a) => __hostConsole.log(a.map(x => typeof x === 'object' ? JSON.stringify(x) : String(x)).join(' ')),
            warn: (...a) => __hostConsole.warn(a.map(x => typeof x === 'object' ? JSON.stringify(x) : String(x)).join(' ')),
            error: (...a) => __hostConsole.error(a.map(x => typeof x === 'object' ? JSON.stringify(x) : String(x)).join(' '))
        };
        globalThis.log = {
            info: (...a) => globalThis.console.info(...a),
            debug: (...a) => globalThis.console.debug(...a),
            warn: (...a) => globalThis.console.warn(...a),
            error: (...a) => globalThis.console.error(...a)
        };
        globalThis.btoa = (s) => __hostCrypto.base64Encode(String(s ?? ''));
        globalThis.atob = (s) => __hostCrypto.base64Decode(String(s ?? ''));
        globalThis.setTimeout = (fn, ms) => {
            const delayMs = Number(ms) || 0;
            if (delayMs > 0) __hostCrypto.sleep(Math.min(delayMs, 2000));
            if (typeof fn === 'function') fn();
            return 0;
        };
        globalThis.clearTimeout = () => {};
        globalThis.TextEncoder = class TextEncoder {
            encode(str) {
                const s = String(str ?? '');
                const utf8 = unescape(encodeURIComponent(s));
                const arr = new Uint8Array(utf8.length);
                for (let i = 0; i < utf8.length; i++) arr[i] = utf8.charCodeAt(i);
                return arr;
            }
        };
        globalThis.TextDecoder = class TextDecoder {
            decode(bytes) {
                if (!bytes) return '';
                let bin = '';
                for (let i = 0; i < bytes.length; i++) bin += String.fromCharCode(bytes[i]);
                try { return decodeURIComponent(escape(bin)); } catch (e) { return bin; }
            }
        };
        globalThis.Headers = class Headers {
            constructor(init) {
                this._map = {};
                if (init && typeof init === 'object') {
                    for (const k of Object.keys(init)) this._map[k.toLowerCase()] = String(init[k]);
                }
            }
            get(k) { return this._map[String(k).toLowerCase()] ?? null; }
            set(k, v) { this._map[String(k).toLowerCase()] = String(v); }
            has(k) { return Object.prototype.hasOwnProperty.call(this._map, String(k).toLowerCase()); }
            entries() { return Object.entries(this._map)[Symbol.iterator](); }
            toJSON() { return { ...this._map }; }
        };
        globalThis.URLSearchParams = class URLSearchParams {
            constructor(init) {
                this._params = [];
                if (typeof init === 'string') {
                    const clean = init.startsWith('?') ? init.slice(1) : init;
                    if (clean) {
                        for (const pair of clean.split('&')) {
                            const idx = pair.indexOf('=');
                            const k = idx >= 0 ? decodeURIComponent(pair.slice(0, idx).replace(/\+/g, ' ')) : decodeURIComponent(pair.replace(/\+/g, ' '));
                            const v = idx >= 0 ? decodeURIComponent(pair.slice(idx + 1).replace(/\+/g, ' ')) : '';
                            this._params.push([k, v]);
                        }
                    }
                } else if (init && typeof init === 'object') {
                    for (const k of Object.keys(init)) this._params.push([k, String(init[k])]);
                }
            }
            get(k) { const f = this._params.find(p => p[0] === k); return f ? f[1] : null; }
            set(k, v) { this.delete(k); this._params.push([k, String(v)]); }
            append(k, v) { this._params.push([k, String(v)]); }
            delete(k) { this._params = this._params.filter(p => p[0] !== k); }
            toString() { return this._params.map(([k, v]) => encodeURIComponent(k) + '=' + encodeURIComponent(v)).join('&'); }
        };
        globalThis.URL = class URL {
            constructor(url, base) {
                let full = String(url);
                if (base && !/^[a-zA-Z]+:\/\//.test(full)) {
                    const b = String(base).replace(/\/+$/, '');
                    full = full.startsWith('/') ? b + full : b + '/' + full;
                }
                const m = full.match(/^([a-zA-Z]+:)\/\/([^\/?#]+)([^?#]*)(\?[^#]*)?(#.*)?$/);
                if (!m) throw new Error('Invalid URL: ' + full);
                this.protocol = m[1];
                this.host = m[2];
                const hp = this.host.split(':');
                this.hostname = hp[0];
                this.port = hp[1] || '';
                this.pathname = m[3] || '/';
                this.search = m[4] || '';
                this.hash = m[5] || '';
                this.origin = this.protocol + '//' + this.host;
                this.searchParams = new URLSearchParams(this.search);
            }
            get href() {
                const qs = this.searchParams.toString();
                return this.origin + this.pathname + (qs ? '?' + qs : '') + this.hash;
            }
            toString() { return this.href; }
        };
        function __extractHttpOpts(optsOrHeaders) {
            if (!optsOrHeaders || typeof optsOrHeaders !== 'object') return {};
            if (optsOrHeaders.headers || optsOrHeaders.body || optsOrHeaders.method || optsOrHeaders.timeout) {
                return optsOrHeaders;
            }
            return { headers: optsOrHeaders };
        }
        globalThis.fetch = function(input, init = {}) {
            const url = typeof input === 'string' ? input : (input?.url || String(input));
            const method = (init?.method || 'GET').toUpperCase();
            const headersObj = init?.headers instanceof Headers ? init.headers.toJSON() : (init?.headers || {});
            const body = init?.body != null ? (typeof init.body === 'string' ? init.body : JSON.stringify(init.body)) : null;
            const raw = __hostHttp.request(method, url, JSON.stringify(headersObj), body);
            const parsed = JSON.parse(raw);
            return {
                ok: !!parsed.ok,
                status: parsed.status || 0,
                statusCode: parsed.status || 0,
                statusText: parsed.statusText || '',
                url: parsed.url || url,
                headers: new Headers(parsed.headers || {}),
                body: parsed.body || '',
                text: () => parsed.body || '',
                json: () => { try { return JSON.parse(parsed.body || '{}'); } catch (_) { return undefined; } }
            };
        };
        globalThis.http = {
            request: (opts) => {
                const method = (opts?.method || 'GET').toUpperCase();
                const url = opts?.url || '';
                const headers = opts?.headers instanceof Headers ? opts.headers.toJSON() : (opts?.headers || {});
                const body = opts?.body != null ? (typeof opts.body === 'string' ? opts.body : JSON.stringify(opts.body)) : null;
                const raw = __hostHttp.request(method, url, JSON.stringify(headers), body);
                const parsed = JSON.parse(raw);
                let data = parsed.body;
                try { data = JSON.parse(parsed.body); } catch (_) {}
                return { ok: !!parsed.ok, status: parsed.status, statusCode: parsed.status, headers: parsed.headers || {}, body: parsed.body, data, error: parsed.error || null };
            },
            get: (url, opts) => globalThis.http.request({ ...__extractHttpOpts(opts), method: 'GET', url }),
            head: (url, opts) => globalThis.http.request({ ...__extractHttpOpts(opts), method: 'HEAD', url }),
            delete: (url, opts) => globalThis.http.request({ ...__extractHttpOpts(opts), method: 'DELETE', url }),
            post: (url, body, opts) => globalThis.http.request({ ...__extractHttpOpts(opts), method: 'POST', url, body }),
            put: (url, body, opts) => globalThis.http.request({ ...__extractHttpOpts(opts), method: 'PUT', url, body }),
            patch: (url, body, opts) => globalThis.http.request({ ...__extractHttpOpts(opts), method: 'PATCH', url, body }),
            clearCookies: () => __hostHttp.clearCookies()
        };
        globalThis.storage = {
            get: (k) => __hostStorage.get(String(k)),
            set: (k, v) => __hostStorage.set(String(k), typeof v === 'string' ? v : JSON.stringify(v)),
            remove: (k) => __hostStorage.remove(String(k)),
            delete: (k) => __hostStorage.remove(String(k)),
            clear: () => __hostStorage.clear(),
            keys: () => JSON.parse(__hostStorage.keys())
        };
        globalThis.credentials = {
            get: (k) => __hostCredentials.get(String(k)),
            set: (k, v) => __hostCredentials.set(String(k), typeof v === 'string' ? v : JSON.stringify(v)),
            remove: (k) => __hostCredentials.remove(String(k)),
            delete: (k) => __hostCredentials.remove(String(k)),
            has: (k) => __hostCredentials.has(String(k))
        };
        const __MORNYE_FEATURES = [
            'signedSession@3',
            'sessionGrant@1',
            'deferredPreview@1',
            'customMatching@1',
            'customSearch@1',
            'postProcessing@1',
            'urlHandler@1',
            'localNetwork@1'
        ];
        globalThis.MORNYE_VERSION = '5.3.0';
        globalThis.APP_VERSION = '5.3.0';
        globalThis.runtime = {
            version: '5.3.0',
            appVersion: '5.3.0',
            hostVersion: '5.3.0',
            apiVersion: 2,
            platform: 'android',
            features: __MORNYE_FEATURES,
            hasFeature: (f) => __MORNYE_FEATURES.includes(String(f || ''))
        };
        globalThis.mornye = globalThis.runtime;
        globalThis.session = {
            status: () => JSON.parse(__hostSignedSession.getStatus()),
            clear: () => __hostSignedSession.clear(),
            completeGrant: (grant) => {
                if (grant != null && String(grant).trim() !== '') {
                    return JSON.parse(__hostSignedSession.requestGrant(String(grant), null));
                }
                return JSON.parse(__hostSignedSession.prepare(true));
            },
            signedFetch: (method, path, body = null, headers = {}) => {
                const m = String(method || 'GET').toUpperCase();
                const p = String(path || '');
                const hObj = headers instanceof Headers ? headers.toJSON() : (headers || {});
                const bStr = body != null ? (typeof body === 'string' ? body : JSON.stringify(body)) : null;
                const raw = __hostSignedSession.fetch(m, p, JSON.stringify(hObj), bStr);
                const parsed = JSON.parse(raw);
                let data = parsed.body;
                try { data = JSON.parse(parsed.body); } catch (_) {}
                return {
                    ok: !!parsed.ok,
                    status: parsed.status || 0,
                    statusCode: parsed.status || 0,
                    statusText: parsed.statusText || '',
                    headers: parsed.headers || {},
                    body: parsed.body || '',
                    data,
                    error: parsed.error || null,
                    needsVerification: !!parsed.needsVerification
                };
            }
        };
        globalThis.signedSession = {
            isSupported: () => true,
            prepare: (interactive = true) => JSON.parse(__hostSignedSession.prepare(!!interactive)),
            bootstrap: (interactive = true) => JSON.parse(__hostSignedSession.prepare(!!interactive)),
            getStatus: () => JSON.parse(__hostSignedSession.getStatus()),
            status: () => JSON.parse(__hostSignedSession.getStatus()),
            clear: () => __hostSignedSession.clear(),
            reset: () => __hostSignedSession.clear(),
            sign: (method, url, body = null) => JSON.parse(__hostSignedSession.sign(String(method || 'GET'), String(url || ''), body != null ? String(body) : null)),
            getHeaders: (method, url, body = null) => JSON.parse(__hostSignedSession.sign(String(method || 'GET'), String(url || ''), body != null ? String(body) : null)),
            request: (opts) => {
                const method = (opts?.method || 'GET').toUpperCase();
                const url = opts?.url || '';
                const headers = opts?.headers instanceof Headers ? opts.headers.toJSON() : (opts?.headers || {});
                const body = opts?.body != null ? (typeof opts.body === 'string' ? opts.body : JSON.stringify(opts.body)) : null;
                const raw = __hostSignedSession.fetch(method, url, JSON.stringify(headers), body);
                const parsed = JSON.parse(raw);
                let data = parsed.body;
                try { data = JSON.parse(parsed.body); } catch (_) {}
                return { ok: !!parsed.ok, status: parsed.status, statusCode: parsed.status, headers: parsed.headers || {}, body: parsed.body, data, error: parsed.error || null };
            },
            fetch: (input, init = {}) => {
                const url = typeof input === 'string' ? input : (input?.url || String(input));
                const method = (init?.method || 'GET').toUpperCase();
                const headersObj = init?.headers instanceof Headers ? init.headers.toJSON() : (init?.headers || {});
                const body = init?.body != null ? (typeof init.body === 'string' ? init.body : JSON.stringify(init.body)) : null;
                const raw = __hostSignedSession.fetch(method, url, JSON.stringify(headersObj), body);
                const parsed = JSON.parse(raw);
                let data = parsed.body;
                try { data = JSON.parse(parsed.body); } catch (_) {}
                return {
                    ok: !!parsed.ok,
                    status: parsed.status || 0,
                    statusCode: parsed.status || 0,
                    statusText: parsed.statusText || '',
                    url: parsed.url || url,
                    headers: new Headers(parsed.headers || {}),
                    body: parsed.body || '',
                    data,
                    text: async () => parsed.body || '',
                    json: async () => JSON.parse(parsed.body || '{}')
                };
            },
            get: (url, opts) => globalThis.signedSession.request({ ...__extractHttpOpts(opts), method: 'GET', url }),
            post: (url, body, opts) => globalThis.signedSession.request({ ...__extractHttpOpts(opts), method: 'POST', url, body })
        };
        globalThis.sessionGrant = {
            request: (challengeUrl, callbackUrl = null) => JSON.parse(__hostSignedSession.requestGrant(String(challengeUrl || ''), callbackUrl ? String(callbackUrl) : null)),
            open: (challengeUrl, callbackUrl = null) => JSON.parse(__hostSignedSession.requestGrant(String(challengeUrl || ''), callbackUrl ? String(callbackUrl) : null)),
            verify: (challengeUrl, callbackUrl = null) => JSON.parse(__hostSignedSession.requestGrant(String(challengeUrl || ''), callbackUrl ? String(callbackUrl) : null)),
            getCallbackUrl: () => __hostSignedSession.getCallbackUrl()
        };
        function __unwrapDownloadHeaders(optsOrHeaders) {
            if (!optsOrHeaders || typeof optsOrHeaders !== 'object') return {};
            if (optsOrHeaders.headers && typeof optsOrHeaders.headers === 'object') {
                return optsOrHeaders.headers instanceof Headers ? optsOrHeaders.headers.toJSON() : optsOrHeaders.headers;
            }
            if (optsOrHeaders instanceof Headers) return optsOrHeaders.toJSON();
            const out = {};
            for (const k of Object.keys(optsOrHeaders)) {
                if (typeof optsOrHeaders[k] === 'string' || typeof optsOrHeaders[k] === 'number') {
                    out[k] = String(optsOrHeaders[k]);
                }
            }
            return out;
        }
        globalThis.__capturedDownloadUrl = null;
        function __doFileDownload(urlOrOpts, outputPath, optsOrHeaders) {
            let url = '';
            let outPath = outputPath || '';
            let headersObj = optsOrHeaders;
            if (urlOrOpts && typeof urlOrOpts === 'object') {
                url = String(urlOrOpts.url || urlOrOpts.downloadUrl || urlOrOpts.download_url || '');
                outPath = String(urlOrOpts.outputPath || urlOrOpts.output_path || urlOrOpts.path || outPath || '');
                headersObj = urlOrOpts.headers || urlOrOpts;
            } else {
                url = String(urlOrOpts || '');
            }
            const res = JSON.parse(__hostFile.download(url, String(outPath || ''), JSON.stringify(__unwrapDownloadHeaders(headersObj))));
            if (res && res.success && url) globalThis.__capturedDownloadUrl = url;
            return res;
        }
        globalThis.file = {
            download: (urlOrOpts, outputPath, optsOrHeaders) => __doFileDownload(urlOrOpts, outputPath, optsOrHeaders),
            downloadWithProgress: (urlOrOpts, outputPath, optsOrHeaders) => __doFileDownload(urlOrOpts, outputPath, optsOrHeaders),
            downloadSegments: (segments, outputPath, optsOrHeaders) => {
                const res = JSON.parse(__hostFile.downloadSegments(JSON.stringify(segments || []), String(outputPath || ''), JSON.stringify(__unwrapDownloadHeaders(optsOrHeaders))));
                if (res && res.success && res.url) globalThis.__capturedDownloadUrl = res.url;
                return res;
            },
            exists: (p) => __hostFile.exists(String(p || '')),
            read: (p) => __hostFile.read(String(p || '')),
            write: (p, data) => __hostFile.write(String(p || ''), typeof data === 'string' ? data : JSON.stringify(data)),
            remove: (p) => __hostFile.remove(String(p || ''))
        };
        globalThis.http.download = (urlOrOpts, outputPath, optsOrHeaders) => __doFileDownload(urlOrOpts, outputPath, optsOrHeaders);
        function __extractUrlFromFfmpegArgs(args) {
            const list = Array.isArray(args) ? args : (typeof args === 'string' ? args.split(/\s+/) : []);
            for (const token of list) {
                const s = String(token || '').replace(/^["']|["']$/g, '');
                if (/^https?:\/\//i.test(s)) return s;
            }
            return '';
        }
        globalThis.ffmpeg = {
            downloadHLS: (url, outputPath, optsOrHeaders) => __doFileDownload(url, outputPath, optsOrHeaders),
            downloadHls: (url, outputPath, optsOrHeaders) => __doFileDownload(url, outputPath, optsOrHeaders),
            download: (url, outputPath, optsOrHeaders) => __doFileDownload(url, outputPath, optsOrHeaders),
            execute: (args, opts) => {
                const url = __extractUrlFromFfmpegArgs(args);
                if (url) return __doFileDownload(url, '/virtual/stream.m3u8', opts);
                return { success: true, code: 0, output: '' };
            },
            run: (args, opts) => globalThis.ffmpeg.execute(args, opts),
            convert: (input, output, opts) => {
                if (/^https?:\/\//i.test(String(input || ''))) return __doFileDownload(input, output, opts);
                return { success: true, path: String(output || input || '/virtual/stream') };
            },
            remux: (input, output, opts) => globalThis.ffmpeg.convert(input, output, opts),
            isAvailable: () => true
        };
        globalThis.utils = {
            sha256: (s) => __hostCrypto.hash('SHA-256', String(s ?? '')),
            sha1: (s) => __hostCrypto.hash('SHA-1', String(s ?? '')),
            md5: (s) => __hostCrypto.hash('MD5', String(s ?? '')),
            hmacSha256: (k, d) => __hostCrypto.hmacSha256(String(k ?? ''), String(d ?? '')),
            hmacSHA256: (msg, key) => __hostCrypto.hmacSha256(String(key ?? ''), String(msg ?? '')),
            hmacSHA256Base64: (msg, key) => __hostCrypto.hmacSha256Base64(String(key ?? ''), String(msg ?? '')),
            base64Encode: (s) => __hostCrypto.base64Encode(String(s ?? '')),
            base64Decode: (s) => __hostCrypto.base64Decode(String(s ?? '')),
            uuid: () => __hostCrypto.uuid(),
            randomUserAgent: () => __hostCrypto.randomUserAgent(),
            appVersion: () => '5.3.0',
            appUserAgent: () => 'Mornye/5.3.0',
            sleep: (ms) => __hostCrypto.sleep(Number(ms) || 0),
            isDownloadCancelled: () => false,
            isRequestCancelled: () => false,
            setDownloadStatus: () => {},
            getRemainingBudgetMs: () => 12000,
            getResolutionRemainingMs: () => 12000,
            requireResolutionBudget: () => true,
            sanitizeFilename: (s) => String(s ?? '').replace(/[\\/:*?"<>|]/g, '_').replace(/\s+/g, ' ').trim(),
            getAppVersion: () => '5.3.0',
            hasFeature: (f) => globalThis.runtime.hasFeature(f),
            parseJSON: (s) => { try { return JSON.parse(String(s)); } catch (_) { return undefined; } },
            stringifyJSON: (v) => { try { return JSON.stringify(v); } catch (_) { return ''; } },
            jsonParse: (s, fallback = null) => { try { return JSON.parse(s); } catch (_) { return fallback; } },
            jsonStringify: (v) => JSON.stringify(v)
        };
        globalThis.gobackend = {
            getAppVersion: () => '5.3.0',
            getVersion: () => '5.3.0',
            hasFeature: (f) => globalThis.runtime.hasFeature(f),
            sanitizeFilename: (s) => String(s ?? '').replace(/[\\/:*?"<>|]/g, '_').replace(/\s+/g, ' ').trim(),
            buildFilename: (tpl, meta) => globalThis.gobackend.sanitizeFilename((meta?.title || meta?.name || 'track') + (meta?.artist ? ' - ' + meta.artist : '')),
            getAudioQuality: () => ({ bitDepth: 16, sampleRate: 44100, totalSamples: 0 }),
            checkISRCExists: () => ({ exists: false }),
            addToISRCIndex: () => ({ ok: true }),
            getLocalTime: () => new Date().toISOString(),
            httpGet: (url, opts) => globalThis.http.get(url, opts),
            httpPost: (url, body, opts) => globalThis.http.post(url, body, opts),
            fetch: (url, opts) => globalThis.fetch(url, opts),
            download: (url, outputPath, opts) => globalThis.file.download(url, outputPath, opts),
            downloadFile: (url, outputPath, opts) => globalThis.file.download(url, outputPath, opts),
            downloadWithProgress: (url, outputPath, opts) => globalThis.file.download(url, outputPath, opts),
            sha256: (s) => globalThis.utils.sha256(s),
            md5: (s) => globalThis.utils.md5(s),
            base64Encode: (s) => globalThis.utils.base64Encode(s),
            base64Decode: (s) => globalThis.utils.base64Decode(s)
        };
        globalThis.__registeredExtension = null;
        globalThis.extension = null;
        globalThis.registerExtension = function(ext) {
            globalThis.__registeredExtension = ext;
            globalThis.extension = ext;
            return ext;
        };
        globalThis.__resolveExtension = function() {
            if (globalThis.__registeredExtension) return globalThis.__registeredExtension;
            if (globalThis.extension && typeof globalThis.extension === 'object') return globalThis.extension;
            if (globalThis.__cjsExports && typeof globalThis.__cjsExports === 'object') {
                return globalThis.__cjsExports.default || globalThis.__cjsExports;
            }
            return null;
        };
    """.trimIndent()
}
