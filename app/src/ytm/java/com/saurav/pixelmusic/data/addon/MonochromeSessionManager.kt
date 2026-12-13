package com.saurav.pixelmusic.data.addon

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
import android.util.Log
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.Keep
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

sealed interface MonochromeSessionState {
    data object Idle : MonochromeSessionState
    data object Verifying : MonochromeSessionState
    data class Active(val expiresEpochSec: Long) : MonochromeSessionState
    data object NeedsVerification : MonochromeSessionState
    data class Failed(val message: String) : MonochromeSessionState
}

@Keep
class MonochromeChallengeBridge(
    private val onMessage: (state: String, token: String) -> Unit
) {
    @Keep
    @JavascriptInterface
    fun onChallengeMessage(state: String?, token: String?) {
        onMessage(state.orEmpty(), token.orEmpty())
    }
}

/**
 * Manages the Cloudflare Turnstile-backed playback session required by Monochrome's
 * audio backends (`apiv2.monochrome.st` / `tracks.monochrome.st`).
 *
 * Uses a real `https://monochrome.st/challenge` HTTPS navigation intercepted locally to serve the
 * Turnstile harness with the device's genuine WebView User-Agent (avoiding UA/Client-Hints
 * mismatches and synthetic `loadDataWithBaseURL` origins that cause Turnstile to stall).
 */
@Singleton
class MonochromeSessionManager @Inject constructor(
    @ApplicationContext private val context: Context
) {
    companion object {
        private const val TAG = "MonochromeSession"
        private const val PREFS_NAME = "monochrome_playback_session"
        private const val KEY_SESSION = "session"
        private const val KEY_EXPIRES = "expires"

        const val CHALLENGE_PAGE_URL = "https://monochrome.st/challenge"
        const val TURNSTILE_SITE_KEY = "0x4AAAAAAGmew3RJQYpSCpQZ"
        const val JS_BRIDGE_NAME = "MonochromeBridge"
        const val MONOCHROME_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

        private const val SESSION_ENDPOINT = "https://apiv2.monochrome.st/session"
        private const val RENEW_MARGIN_SECS = 30L * 60L
        private const val SILENT_CHALLENGE_TIMEOUT_MS = 15_000L
        private const val SILENT_FAILURE_COOLDOWN_MS = 60_000L
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun createChallengeWebResourceResponse(interactive: Boolean): WebResourceResponse {
            val bytes = buildTurnstileHtml(interactive).toByteArray(Charsets.UTF_8)
            return WebResourceResponse(
                "text/html",
                "utf-8",
                200,
                "OK",
                mapOf("Cache-Control" to "no-store"),
                ByteArrayInputStream(bytes)
            )
        }

        fun buildTurnstileHtml(interactive: Boolean): String {
            val appearance = if (interactive) "always" else "interaction-only"
            return """
                <!doctype html>
                <html>
                  <head>
                    <meta charset="utf-8" />
                    <meta name="viewport" content="width=device-width, initial-scale=1.0" />
                    <title>Monochrome Verification</title>
                    <style>
                      html, body {
                        margin: 0;
                        padding: 0;
                        width: 100%;
                        height: 100%;
                        background: transparent;
                        overflow: hidden;
                        display: flex;
                        align-items: center;
                        justify-content: center;
                      }
                      #w {
                        min-width: 300px;
                        min-height: 65px;
                        display: flex;
                        align-items: center;
                        justify-content: center;
                      }
                    </style>
                    <script>
                      function notifyHost(state, token) {
                        try {
                          if (window.$JS_BRIDGE_NAME && typeof window.$JS_BRIDGE_NAME.onChallengeMessage === 'function') {
                            window.$JS_BRIDGE_NAME.onChallengeMessage(String(state || ''), String(token || ''));
                          }
                        } catch (e) {}
                      }
                      window.onTurnstileReady = function() {
                        try {
                          notifyHost('ready', '');
                          var widgetId = turnstile.render('#w', {
                            sitekey: '$TURNSTILE_SITE_KEY',
                            appearance: '$appearance',
                            theme: 'auto',
                            'before-interactive-callback': function() { notifyHost('interactive', ''); },
                            'after-interactive-callback': function() { notifyHost('idle', ''); },
                            callback: function(token) { notifyHost('done', token); },
                            'error-callback': function(code) { notifyHost('error', String(code || 'turnstile_error')); },
                            'expired-callback': function() {
                              try { turnstile.reset(widgetId); } catch (e) {}
                            },
                            'timeout-callback': function() {
                              try { turnstile.reset(widgetId); } catch (e) {}
                            }
                          });
                        } catch (err) {
                          notifyHost('error', String(err && err.message ? err.message : err));
                        }
                      };
                    </script>
                    <script
                      src="https://challenges.cloudflare.com/turnstile/v0/api.js?render=explicit&onload=onTurnstileReady"
                      async
                      defer
                      onerror="notifyHost('error', 'script_load_failed')"
                    ></script>
                  </head>
                  <body>
                    <div id="w"></div>
                  </body>
                </html>
            """.trimIndent()
        }
    }

    private data class StoredSession(
        val session: String,
        val expiresEpochSec: Long
    )

    private sealed interface ChallengeOutcome {
        data class Token(val value: String) : ChallengeOutcome
        data object InteractiveRequired : ChallengeOutcome
        data class Error(val reason: String) : ChallengeOutcome
    }

    private val prefs: SharedPreferences by lazy {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    private val effectiveUserAgent: String by lazy {
        runCatching { WebSettings.getDefaultUserAgent(context) }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: MONOCHROME_USER_AGENT
    }

    private val httpClient: OkHttpClient by lazy {
        com.saurav.pixelmusic.data.network.NetworkProxyConfig.applyTo(OkHttpClient.Builder())
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .callTimeout(12, TimeUnit.SECONDS)
            .fastFallback(true)
            .followRedirects(true)
            .retryOnConnectionFailure(true)
            .build()
    }

    private val mutex = Mutex()
    @Volatile
    private var inFlightDeferred: CompletableDeferred<String?>? = null
    @Volatile
    private var cachedSession: StoredSession? = loadStoredSession()
    @Volatile
    private var silentBlockedUntilMs: Long = 0L

    private val _sessionState = MutableStateFlow<MonochromeSessionState>(
        cachedSession?.takeIf { isFresh(it) }?.let { MonochromeSessionState.Active(it.expiresEpochSec) }
            ?: MonochromeSessionState.Idle
    )
    val sessionState: StateFlow<MonochromeSessionState> = _sessionState.asStateFlow()

    fun hasFreshSession(): Boolean = isFresh(cachedSession)

    fun invalidateSession() {
        cachedSession = null
        prefs.edit().remove(KEY_SESSION).remove(KEY_EXPIRES).apply()
        if (_sessionState.value is MonochromeSessionState.Active) {
            _sessionState.value = MonochromeSessionState.Idle
        }
    }

    /**
     * Returns a valid Monochrome session string (may be empty string if backend is not enforcing),
     * or null if verification failed or requires an interactive user tap.
     */
    suspend fun ensureSession(forceRefresh: Boolean = false): String? {
        if (!forceRefresh) {
            val current = cachedSession
            if (isFresh(current)) {
                return current?.session
            }
            if (System.currentTimeMillis() < silentBlockedUntilMs) {
                return null
            }
        }

        val existing = mutex.withLock {
            if (!forceRefresh) {
                val current = cachedSession
                if (isFresh(current)) {
                    return current?.session
                }
            }
            inFlightDeferred?.takeIf { !it.isCompleted } ?: run {
                val created = CompletableDeferred<String?>()
                inFlightDeferred = created
                null to created
            }
        }

        if (existing is CompletableDeferred<*>) {
            @Suppress("UNCHECKED_CAST")
            return (existing as CompletableDeferred<String?>).await()
        }

        @Suppress("UNCHECKED_CAST")
        val (_, deferred) = existing as Pair<Nothing?, CompletableDeferred<String?>>
        val resolved = try {
            _sessionState.value = MonochromeSessionState.Verifying
            when (val outcome = solveSilentChallenge()) {
                is ChallengeOutcome.Token -> {
                    exchangeTurnstileToken(outcome.value).getOrNull()
                }
                ChallengeOutcome.InteractiveRequired -> {
                    silentBlockedUntilMs = System.currentTimeMillis() + SILENT_FAILURE_COOLDOWN_MS
                    _sessionState.value = MonochromeSessionState.NeedsVerification
                    Log.w(TAG, "Monochrome Turnstile requires interactive verification")
                    null
                }
                is ChallengeOutcome.Error -> {
                    silentBlockedUntilMs = System.currentTimeMillis() + SILENT_FAILURE_COOLDOWN_MS
                    _sessionState.value = MonochromeSessionState.NeedsVerification
                    Log.w(TAG, "Monochrome silent verification failed: ${outcome.reason}")
                    null
                }
            }
        } catch (t: Throwable) {
            silentBlockedUntilMs = System.currentTimeMillis() + SILENT_FAILURE_COOLDOWN_MS
            _sessionState.value = MonochromeSessionState.Failed(t.message ?: "Verification failed")
            Log.w(TAG, "Monochrome silent session renewal threw", t)
            null
        } finally {
            mutex.withLock {
                if (inFlightDeferred === deferred) {
                    inFlightDeferred = null
                }
            }
        }
        deferred.complete(resolved)
        return resolved
    }

    /**
     * Exchanges a Turnstile token obtained from either the headless WebView or the interactive
     * Settings WebView for a Monochrome playback session.
     */
    suspend fun exchangeTurnstileToken(token: String): Result<String> = withContext(Dispatchers.IO) {
        val trimmed = token.trim()
        if (trimmed.isBlank()) {
            _sessionState.value = MonochromeSessionState.Failed("Empty verification token")
            return@withContext Result.failure(IllegalArgumentException("Empty verification token"))
        }

        _sessionState.value = MonochromeSessionState.Verifying
        runCatching {
            val payload = JSONObject().put("token", trimmed).toString()
            val request = Request.Builder()
                .url(SESSION_ENDPOINT)
                .header("Accept", "application/json")
                .header("Origin", "https://monochrome.st")
                .header("Referer", "https://monochrome.st/")
                .header("User-Agent", effectiveUserAgent)
                .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                .build()

            httpClient.newCall(request).execute().use { response ->
                val body = response.body?.string()?.trim().orEmpty()
                if (!response.isSuccessful) {
                    error("Monochrome session rejected (HTTP ${response.code})")
                }
                val json = JSONObject(body)
                val session = json.optString("session").trim()
                val nowSec = nowEpochSec()
                val expires = if (session.isNotBlank()) {
                    json.optLong("expires", 0L).takeIf { it > nowSec } ?: (nowSec + 2L * 60L * 60L)
                } else {
                    nowSec + RENEW_MARGIN_SECS + 600L
                }
                saveStoredSession(StoredSession(session = session, expiresEpochSec = expires))
                silentBlockedUntilMs = 0L
                _sessionState.value = MonochromeSessionState.Active(expires)
                Log.i(TAG, "Monochrome playback session acquired (expires=$expires)")
                session
            }
        }.onFailure { err ->
            Log.w(TAG, "Monochrome token exchange failed", err)
            _sessionState.value = MonochromeSessionState.Failed(err.message ?: "Session exchange failed")
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun solveSilentChallenge(): ChallengeOutcome {
        return withTimeoutOrNull(SILENT_CHALLENGE_TIMEOUT_MS) {
            withContext(Dispatchers.Main) {
                suspendCancellableCoroutine { cont ->
                    val finished = AtomicBoolean(false)
                    var webView: WebView? = null

                    fun finish(outcome: ChallengeOutcome) {
                        if (!finished.compareAndSet(false, true)) return
                        val viewToDestroy = webView
                        webView = null
                        if (viewToDestroy != null) {
                            destroyWebViewSafely(viewToDestroy)
                        }
                        if (cont.isActive) {
                            cont.resume(outcome)
                        }
                    }

                    val created = runCatching { WebView(context) }.getOrElse { err ->
                        finish(ChallengeOutcome.Error(err.message ?: "WebView unavailable"))
                        return@suspendCancellableCoroutine
                    }
                    webView = created

                    cont.invokeOnCancellation {
                        val viewToDestroy = webView
                        webView = null
                        if (viewToDestroy != null) {
                            viewToDestroy.post { destroyWebViewSafely(viewToDestroy) }
                        }
                    }

                    runCatching {
                        val cm = CookieManager.getInstance()
                        cm.setAcceptCookie(true)
                        cm.setAcceptThirdPartyCookies(created, true)
                    }

                    created.setBackgroundColor(Color.TRANSPARENT)
                    created.layout(0, 0, 360, 120)
                    created.onResume()
                    created.settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        databaseEnabled = true
                        javaScriptCanOpenWindowsAutomatically = true
                    }

                    val bridge = MonochromeChallengeBridge { state, token ->
                        created.post {
                            when (state) {
                                "done" -> {
                                    if (token.isNotBlank()) {
                                        finish(ChallengeOutcome.Token(token))
                                    } else {
                                        finish(ChallengeOutcome.Error("Empty Turnstile token"))
                                    }
                                }
                                "interactive" -> finish(ChallengeOutcome.InteractiveRequired)
                                "error" -> finish(ChallengeOutcome.Error(token.ifBlank { "Turnstile challenge error" }))
                            }
                        }
                    }
                    created.addJavascriptInterface(bridge, JS_BRIDGE_NAME)
                    created.webChromeClient = object : WebChromeClient() {
                        override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                            if (consoleMessage != null && consoleMessage.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                                Log.w(TAG, "WebView console error: ${consoleMessage.message()}")
                            }
                            return super.onConsoleMessage(consoleMessage)
                        }
                    }
                    created.webViewClient = object : WebViewClient() {
                        override fun shouldInterceptRequest(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): WebResourceResponse? {
                            if (request?.isForMainFrame == true &&
                                request.url?.toString() == CHALLENGE_PAGE_URL
                            ) {
                                return createChallengeWebResourceResponse(interactive = false)
                            }
                            return super.shouldInterceptRequest(view, request)
                        }

                        override fun onReceivedError(
                            view: WebView?,
                            request: WebResourceRequest?,
                            error: WebResourceError?
                        ) {
                            if (request?.isForMainFrame == true) {
                                finish(ChallengeOutcome.Error("Challenge page error: ${error?.description}"))
                            }
                        }

                        override fun onRenderProcessGone(
                            view: WebView?,
                            detail: RenderProcessGoneDetail?
                        ): Boolean {
                            finish(ChallengeOutcome.Error("WebView renderer crashed"))
                            return true
                        }
                    }

                    created.loadUrl(CHALLENGE_PAGE_URL)
                }
            }
        } ?: ChallengeOutcome.Error("Timed out")
    }

    private fun destroyWebViewSafely(webView: WebView) {
        runCatching {
            webView.removeJavascriptInterface(JS_BRIDGE_NAME)
            webView.stopLoading()
            webView.loadUrl("about:blank")
            webView.destroy()
        }
    }

    private fun loadStoredSession(): StoredSession? {
        val session = prefs.getString(KEY_SESSION, null) ?: return null
        val expires = prefs.getLong(KEY_EXPIRES, 0L)
        if (expires <= 0L) return null
        return StoredSession(session = session, expiresEpochSec = expires)
    }

    private fun saveStoredSession(stored: StoredSession) {
        cachedSession = stored
        prefs.edit()
            .putString(KEY_SESSION, stored.session)
            .putLong(KEY_EXPIRES, stored.expiresEpochSec)
            .apply()
    }

    private fun isFresh(stored: StoredSession?): Boolean {
        if (stored == null) return false
        return stored.expiresEpochSec - RENEW_MARGIN_SECS > nowEpochSec()
    }

    private fun nowEpochSec(): Long = System.currentTimeMillis() / 1000L
}
