package com.saurav.pixelmusic.data.extension

import android.net.Uri
import android.webkit.CookieManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import timber.log.Timber
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import javax.inject.Inject
import javax.inject.Singleton

data class PendingSessionChallenge(
    val id: String,
    val extensionId: String,
    val extensionName: String,
    val challengeUrl: String,
    val callbackUrl: String
)

private data class StoredSignedSession(
    val sessionId: String,
    val secret: String,
    val accessToken: String?,
    val refreshToken: String?,
    val expiresAtMs: Long,
    val cookies: String?
)

@Singleton
class MornyeSignedSessionManager @Inject constructor(
    private val store: MornyeExtensionStore
) {
    companion object {
        private const val TAG = "MornyeSignedSession"
        private const val KV_SESSION_KEY = "__signed_session_v3"
        private const val CHALLENGE_TIMEOUT_MS = 120_000L
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        private const val DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    }

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    private val _pendingChallenge = MutableStateFlow<PendingSessionChallenge?>(null)
    val pendingChallenge: StateFlow<PendingSessionChallenge?> = _pendingChallenge.asStateFlow()

    private val activeDeferreds = ConcurrentHashMap<String, CompletableDeferred<String?>>()

    fun hasActiveChallenge(): Boolean = _pendingChallenge.value != null

    fun completeChallenge(challengeId: String, callbackUri: String) {
        activeDeferreds.remove(challengeId)?.complete(callbackUri)
        if (_pendingChallenge.value?.id == challengeId) {
            _pendingChallenge.value = null
        }
    }

    fun cancelChallenge(challengeId: String) {
        activeDeferreds.remove(challengeId)?.complete(null)
        if (_pendingChallenge.value?.id == challengeId) {
            _pendingChallenge.value = null
        }
    }

    fun clearSession(extId: String) {
        store.removeKvValue(extId, KV_SESSION_KEY)
    }

    fun getStatusJson(extId: String): String {
        val session = loadSession(extId)
        val now = System.currentTimeMillis()
        val valid = session != null && (session.expiresAtMs == 0L || session.expiresAtMs > now + 15_000L)
        return JSONObject()
            .put("ready", valid)
            .put("hasSession", session != null)
            .put("sessionId", session?.sessionId ?: JSONObject.NULL)
            .put("expiresAtMs", session?.expiresAtMs ?: 0L)
            .put("pendingChallenge", _pendingChallenge.value?.extensionId == extId)
            .toString()
    }

    fun prepareSessionJson(
        ext: InstalledMornyeExtension,
        interactive: Boolean = true
    ): String {
        val cfg = ext.manifest.signedSession
            ?: return JSONObject().put("ok", false).put("error", "Extension manifest has no signedSession config").toString()
        val session = ensureSession(ext, cfg, interactive = interactive)
        return if (session != null) {
            JSONObject()
                .put("ok", true)
                .put("sessionId", session.sessionId)
                .put("expiresAtMs", session.expiresAtMs)
                .toString()
        } else {
            JSONObject()
                .put("ok", false)
                .put("error", "Signed session could not be established")
                .toString()
        }
    }

    fun requestGrantJson(
        ext: InstalledMornyeExtension,
        challengeUrl: String,
        callbackUrlOverride: String?
    ): String {
        val cfg = ext.manifest.signedSession
        val callbackUrl = callbackUrlOverride?.takeIf { it.isNotBlank() }
            ?: cfg?.callbackUrl
            ?: "pixelmusic://session-grant"
        val callbackUri = runChallengeBlocking(ext, challengeUrl, callbackUrl)
            ?: return JSONObject().put("ok", false).put("cancelled", true).put("error", "Verification cancelled or timed out").toString()

        val parsed = runCatching { Uri.parse(callbackUri) }.getOrNull()
        val params = JSONObject()
        parsed?.queryParameterNames?.forEach { name ->
            params.put(name, parsed.getQueryParameter(name) ?: "")
        }
        val grant = parsed?.getQueryParameter("grant")
            ?: parsed?.getQueryParameter("session_grant")
            ?: parsed?.getQueryParameter("code")
            ?: parsed?.getQueryParameter("token")
            ?: ""

        if (cfg != null && grant.isNotBlank()) {
            exchangeGrant(ext, cfg, grant, callbackUri, params)?.let { saveSession(ext.id, it) }
        }

        return JSONObject()
            .put("ok", true)
            .put("callbackUrl", callbackUri)
            .put("grant", grant)
            .put("params", params)
            .toString()
    }

    fun signHeadersJson(
        ext: InstalledMornyeExtension,
        method: String,
        url: String,
        body: String?
    ): String {
        val cfg = ext.manifest.signedSession
            ?: return JSONObject().toString()
        val session = ensureSession(ext, cfg, interactive = true)
            ?: return JSONObject().toString()
        val headers = buildSignedHeaders(cfg, session, method, url, body)
        return JSONObject(headers).toString()
    }

    fun signedFetchJson(
        ext: InstalledMornyeExtension,
        method: String,
        url: String,
        headersJson: String?,
        body: String?
    ): String {
        val cfg = ext.manifest.signedSession
            ?: return errorResponse(url, 400, "Extension manifest has no signedSession config")

        val fullUrl = resolveUrl(cfg.baseUrl, url)
        val userHeaders = parseHeaders(headersJson)

        for (attempt in 0..1) {
            val session = ensureSession(ext, cfg, interactive = true)
                ?: return errorResponse(fullUrl, 401, "Signed session unavailable")

            val signedHeaders = buildSignedHeaders(cfg, session, method, fullUrl, body)
            val reqBuilder = Request.Builder().url(fullUrl)
            reqBuilder.header("User-Agent", DEFAULT_USER_AGENT)
            userHeaders.forEach { (k, v) -> reqBuilder.header(k, v) }
            signedHeaders.forEach { (k, v) -> reqBuilder.header(k, v) }
            session.cookies?.takeIf { it.isNotBlank() }?.let { reqBuilder.header("Cookie", it) }

            val upperMethod = method.uppercase(Locale.US)
            when (upperMethod) {
                "GET" -> reqBuilder.get()
                "HEAD" -> reqBuilder.head()
                "DELETE" -> reqBuilder.delete(body?.toRequestBody(JSON_MEDIA))
                "POST", "PUT", "PATCH" -> {
                    val ct = userHeaders.entries.firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }?.value
                        ?: "application/json; charset=utf-8"
                    reqBuilder.method(upperMethod, (body ?: "").toRequestBody(ct.toMediaTypeOrNull()))
                }
                else -> reqBuilder.get()
            }

            val responseJson = runCatching {
                httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                    val respText = resp.body?.string().orEmpty()
                    val respHeaders = JSONObject()
                    resp.headers.names().forEach { name ->
                        respHeaders.put(name.lowercase(Locale.US), resp.header(name) ?: "")
                    }

                    // If unauthorized or backend asks for a challenge, refresh/re-verify once
                    if (attempt == 0 && (resp.code == 401 || resp.code == 403 || resp.code == 428)) {
                        val maybeObj = runCatching { JSONObject(respText) }.getOrNull()
                        val challengeUrl = extractChallengeUrl(maybeObj, cfg)
                        clearSession(ext.id)
                        if (challengeUrl != null) {
                            val granted = performChallengeAndExchange(ext, cfg, challengeUrl)
                            if (granted != null) return@use null // retry loop
                        } else if (resp.code == 401) {
                            val refreshed = refreshOrBootstrap(ext, cfg, session, interactive = true)
                            if (refreshed != null) return@use null // retry loop
                        }
                    }

                    JSONObject()
                        .put("ok", resp.isSuccessful)
                        .put("status", resp.code)
                        .put("statusText", resp.message)
                        .put("body", respText)
                        .put("headers", respHeaders)
                        .put("url", fullUrl)
                        .toString()
                }
            }.getOrElse { err ->
                errorResponse(fullUrl, 0, err.message ?: "Network error")
            }

            if (responseJson != null) return responseJson
        }

        return errorResponse(fullUrl, 401, "Signed session verification failed")
    }

    private fun ensureSession(
        ext: InstalledMornyeExtension,
        cfg: SignedSessionConfig,
        interactive: Boolean
    ): StoredSignedSession? {
        val now = System.currentTimeMillis()
        val cached = loadSession(ext.id)
        if (cached != null && (cached.expiresAtMs == 0L || cached.expiresAtMs > now + 30_000L)) {
            return cached
        }
        return refreshOrBootstrap(ext, cfg, cached, interactive)
    }

    private fun refreshOrBootstrap(
        ext: InstalledMornyeExtension,
        cfg: SignedSessionConfig,
        previous: StoredSignedSession?,
        interactive: Boolean
    ): StoredSignedSession? {
        if (previous != null && (!previous.refreshToken.isNullOrBlank() || previous.sessionId.isNotBlank())) {
            val refreshed = tryRefresh(cfg, previous)
            if (refreshed != null) {
                saveSession(ext.id, refreshed)
                return refreshed
            }
        }
        return bootstrap(ext, cfg, interactive)
    }

    private fun tryRefresh(
        cfg: SignedSessionConfig,
        previous: StoredSignedSession
    ): StoredSignedSession? = runCatching {
        val url = resolveUrl(cfg.baseUrl, cfg.refreshPath)
        val payload = JSONObject()
            .put("sessionId", previous.sessionId)
            .put("session_id", previous.sessionId)
            .apply {
                previous.refreshToken?.let {
                    put("refreshToken", it)
                    put("refresh_token", it)
                }
            }
            .toString()

        val reqBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", DEFAULT_USER_AGENT)
            .header("Accept", "application/json")
            .post(payload.toRequestBody(JSON_MEDIA))
        buildSignedHeaders(cfg, previous, "POST", url, payload).forEach { (k, v) ->
            reqBuilder.header(k, v)
        }

        httpClient.newCall(reqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            val obj = JSONObject(resp.body?.string().orEmpty())
            parseSessionFromJson(obj, fallback = previous)
        }
    }.onFailure { Timber.tag(TAG).d(it, "Signed session refresh failed") }.getOrNull()

    private fun bootstrap(
        ext: InstalledMornyeExtension,
        cfg: SignedSessionConfig,
        interactive: Boolean
    ): StoredSignedSession? = runCatching {
        val url = resolveUrl(cfg.baseUrl, cfg.bootstrapPath)
        val payload = JSONObject()
            .put("callbackUrl", cfg.callbackUrl)
            .put("callback_url", cfg.callbackUrl)
            .put("platform", "android")
            .put("extensionId", ext.id)
            .apply {
                cfg.clientId?.let { put("clientId", it).put("client_id", it) }
                cfg.appVersion?.let { put("appVersion", it).put("app_version", it) }
            }
            .toString()

        val req = Request.Builder()
            .url(url)
            .header("User-Agent", DEFAULT_USER_AGENT)
            .header("Accept", "application/json")
            .post(payload.toRequestBody(JSON_MEDIA))
            .build()

        httpClient.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            val obj = runCatching { JSONObject(body) }.getOrNull()
            if (resp.isSuccessful && obj != null) {
                parseSessionFromJson(obj)?.let { session ->
                    saveSession(ext.id, session)
                    return@use session
                }
            }

            val challengeUrl = extractChallengeUrl(obj, cfg)
                ?: if (interactive) resolveUrl(cfg.baseUrl, cfg.challengePath) +
                    "?callback=" + Uri.encode(cfg.callbackUrl) else null
            if (interactive && !challengeUrl.isNullOrBlank()) {
                return@use performChallengeAndExchange(ext, cfg, challengeUrl)
            }
            null
        }
    }.onFailure { Timber.tag(TAG).w(it, "Signed session bootstrap failed for %s", ext.id) }.getOrNull()

    private fun performChallengeAndExchange(
        ext: InstalledMornyeExtension,
        cfg: SignedSessionConfig,
        challengeUrl: String
    ): StoredSignedSession? {
        val callbackUri = runChallengeBlocking(ext, challengeUrl, cfg.callbackUrl) ?: return null
        val parsed = runCatching { Uri.parse(callbackUri) }.getOrNull() ?: return null
        val params = JSONObject()
        parsed.queryParameterNames.forEach { name ->
            params.put(name, parsed.getQueryParameter(name) ?: "")
        }
        val grant = parsed.getQueryParameter("grant")
            ?: parsed.getQueryParameter("session_grant")
            ?: parsed.getQueryParameter("code")
            ?: parsed.getQueryParameter("token")
            ?: ""

        val session = exchangeGrant(ext, cfg, grant, callbackUri, params)
        if (session != null) {
            saveSession(ext.id, session)
        }
        return session
    }

    private fun exchangeGrant(
        ext: InstalledMornyeExtension,
        cfg: SignedSessionConfig,
        grant: String,
        callbackUri: String,
        params: JSONObject
    ): StoredSignedSession? = runCatching {
        val url = resolveUrl(cfg.baseUrl, cfg.exchangePath)
        val cookies = runCatching { CookieManager.getInstance().getCookie(cfg.baseUrl) }.getOrNull()
        val payload = JSONObject()
            .put("grant", grant)
            .put("code", grant)
            .put("token", grant)
            .put("callbackUrl", cfg.callbackUrl)
            .put("callback_url", cfg.callbackUrl)
            .put("redirectUri", callbackUri)
            .put("params", params)
            .put("extensionId", ext.id)
            .toString()

        val reqBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", DEFAULT_USER_AGENT)
            .header("Accept", "application/json")
            .post(payload.toRequestBody(JSON_MEDIA))
        if (!cookies.isNullOrBlank()) reqBuilder.header("Cookie", cookies)

        httpClient.newCall(reqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            val obj = JSONObject(resp.body?.string().orEmpty())
            parseSessionFromJson(obj, cookies = cookies)
        }
    }.onFailure { Timber.tag(TAG).w(it, "Signed session exchange failed for %s", ext.id) }.getOrNull()

    private fun runChallengeBlocking(
        ext: InstalledMornyeExtension,
        challengeUrl: String,
        callbackUrl: String
    ): String? {
        val id = UUID.randomUUID().toString()
        val deferred = CompletableDeferred<String?>()
        activeDeferreds[id] = deferred
        _pendingChallenge.value = PendingSessionChallenge(
            id = id,
            extensionId = ext.id,
            extensionName = ext.manifest.displayName,
            challengeUrl = challengeUrl,
            callbackUrl = callbackUrl
        )
        return try {
            runBlocking {
                withTimeoutOrNull(CHALLENGE_TIMEOUT_MS) {
                    deferred.await()
                }
            }
        } finally {
            activeDeferreds.remove(id)
            if (_pendingChallenge.value?.id == id) {
                _pendingChallenge.value = null
            }
        }
    }

    private fun buildSignedHeaders(
        cfg: SignedSessionConfig,
        session: StoredSignedSession,
        method: String,
        url: String,
        body: String?
    ): Map<String, String> {
        val prefix = cfg.headerPrefix
        val ts = (System.currentTimeMillis() / 1000L).toString()
        val nonce = UUID.randomUUID().toString().replace("-", "")
        val parsed = url.toHttpUrlOrNull()
        val pathAndQuery = buildString {
            append(parsed?.encodedPath ?: "/")
            parsed?.encodedQuery?.takeIf { it.isNotBlank() }?.let {
                append('?')
                append(it)
            }
        }
        val bodyHash = sha256Hex((body ?: "").toByteArray(Charsets.UTF_8))
        val canonical = "${method.uppercase(Locale.US)}\n$pathAndQuery\n$ts\n$nonce\n$bodyHash"
        val signature = if (session.secret.isNotBlank()) {
            hmacSha256Hex(session.secret, canonical)
        } else ""

        return buildMap {
            if (session.sessionId.isNotBlank()) put("${prefix}Id", session.sessionId)
            put("${prefix}Timestamp", ts)
            put("${prefix}Nonce", nonce)
            if (signature.isNotBlank()) put("${prefix}Signature", signature)
            session.accessToken?.takeIf { it.isNotBlank() }?.let {
                put("Authorization", "Bearer $it")
            }
        }
    }

    private fun extractChallengeUrl(obj: JSONObject?, cfg: SignedSessionConfig): String? {
        if (obj == null) return null
        val nested = obj.optJSONObject("challenge") ?: obj.optJSONObject("verification")
        val raw = obj.optString("challengeUrl").trim()
            .ifBlank { obj.optString("challenge_url").trim() }
            .ifBlank { obj.optString("verificationUrl").trim() }
            .ifBlank { obj.optString("verification_url").trim() }
            .ifBlank { nested?.optString("url")?.trim().orEmpty() }
            .ifBlank { nested?.optString("challengeUrl")?.trim().orEmpty() }
        if (raw.isBlank()) return null
        return resolveUrl(cfg.baseUrl, raw)
    }

    private fun parseSessionFromJson(
        obj: JSONObject,
        fallback: StoredSignedSession? = null,
        cookies: String? = null
    ): StoredSignedSession? {
        val root = obj.optJSONObject("session") ?: obj.optJSONObject("data") ?: obj
        val sessionId = root.optString("sessionId").trim()
            .ifBlank { root.optString("session_id").trim() }
            .ifBlank { root.optString("id").trim() }
            .ifBlank { fallback?.sessionId.orEmpty() }
        val secret = root.optString("secret").trim()
            .ifBlank { root.optString("sessionSecret").trim() }
            .ifBlank { root.optString("session_secret").trim() }
            .ifBlank { root.optString("hmacSecret").trim() }
            .ifBlank { root.optString("signingKey").trim() }
            .ifBlank { fallback?.secret.orEmpty() }
        val token = root.optString("accessToken").trim()
            .ifBlank { root.optString("access_token").trim() }
            .ifBlank { root.optString("token").trim() }
            .takeIf { it.isNotBlank() }
            ?: fallback?.accessToken
        if (sessionId.isBlank() && secret.isBlank() && token.isNullOrBlank()) return null

        val refresh = root.optString("refreshToken").trim()
            .ifBlank { root.optString("refresh_token").trim() }
            .takeIf { it.isNotBlank() }
            ?: fallback?.refreshToken
        val expiresIn = root.optLong("expiresIn", root.optLong("expires_in", 0L))
        val expiresAtRaw = root.optLong("expiresAt", root.optLong("expires_at", 0L))
        val expiresAtMs = when {
            expiresAtRaw > 10_000_000_000L -> expiresAtRaw
            expiresAtRaw > 0L -> expiresAtRaw * 1000L
            expiresIn > 0L -> System.currentTimeMillis() + expiresIn * 1000L
            else -> System.currentTimeMillis() + 30 * 60 * 1000L
        }

        return StoredSignedSession(
            sessionId = sessionId,
            secret = secret,
            accessToken = token,
            refreshToken = refresh,
            expiresAtMs = expiresAtMs,
            cookies = cookies ?: fallback?.cookies
        )
    }

    private fun saveSession(extId: String, session: StoredSignedSession) {
        val obj = JSONObject()
            .put("sessionId", session.sessionId)
            .put("secret", session.secret)
            .put("accessToken", session.accessToken ?: JSONObject.NULL)
            .put("refreshToken", session.refreshToken ?: JSONObject.NULL)
            .put("expiresAtMs", session.expiresAtMs)
            .put("cookies", session.cookies ?: JSONObject.NULL)
        store.setKvValue(extId, KV_SESSION_KEY, obj.toString())
    }

    private fun loadSession(extId: String): StoredSignedSession? {
        val raw = store.getKvValue(extId, KV_SESSION_KEY) ?: return null
        return runCatching {
            val obj = JSONObject(raw)
            StoredSignedSession(
                sessionId = obj.optString("sessionId"),
                secret = obj.optString("secret"),
                accessToken = obj.optString("accessToken").takeIf { it.isNotBlank() && it != "null" },
                refreshToken = obj.optString("refreshToken").takeIf { it.isNotBlank() && it != "null" },
                expiresAtMs = obj.optLong("expiresAtMs", 0L),
                cookies = obj.optString("cookies").takeIf { it.isNotBlank() && it != "null" }
            )
        }.getOrNull()
    }

    private fun resolveUrl(baseUrl: String, urlOrPath: String): String {
        val trimmed = urlOrPath.trim()
        if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
            return trimmed
        }
        val cleanBase = baseUrl.trimEnd('/')
        return if (trimmed.startsWith("/")) "$cleanBase$trimmed" else "$cleanBase/$trimmed"
    }

    private fun parseHeaders(raw: String?): Map<String, String> {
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

    private fun errorResponse(url: String, status: Int, message: String): String =
        JSONObject()
            .put("ok", false)
            .put("status", status)
            .put("statusText", message)
            .put("error", message)
            .put("body", "")
            .put("headers", JSONObject())
            .put("url", url)
            .toString()

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(Locale.US, it) }

    private fun hmacSha256Hex(secret: String, data: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        return mac.doFinal(data.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(Locale.US, it) }
    }
}
