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
import android.webkit.ServiceWorkerClient
import android.webkit.ServiceWorkerController
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.Keep
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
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
 * Uses the exact same `https://tauri.localhost/` -> `<iframe src="https://monochrome.st/challenge">`
 * handshake used by Monochrome's native Tauri app so `https://monochrome.st/challenge` loads
 * unmodified from Cloudflare's edge with real TLS, cookies, and headers.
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

        const val PARENT_HOST_URL = "https://monochrome.st/challenge"
        private const val MONOCHROME_ORIGIN = "https://monochrome.st"
        const val TURNSTILE_SITEKEY = "0x4AAAAAAGmew3RJQYpSCpQZ"
        const val TURNSTILE_SCRIPT_URL =
            "https://challenges.cloudflare.com/turnstile/v0/api.js?render=explicit&onload=onTurnstileLoad"
        const val JS_BRIDGE_NAME = "MonochromeBridge"
        const val MONOCHROME_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

        private const val SESSION_ENDPOINT = "https://apiv2.monochrome.st/session"
        private const val RENEW_MARGIN_SECS = 30L * 60L
        private const val SILENT_CHALLENGE_TIMEOUT_MS = 20_000L
        private const val SILENT_FAILURE_COOLDOWN_MS = 60_000L
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val serviceWorkerPrepared = AtomicBoolean(false)

        /**
         * JavaScript executed inside `https://monochrome.st` if a previously cached Workbox
         * service worker (`sw.js`) hijacked `/challenge` before `shouldInterceptRequest` ran.
         * Unregisters all service workers and deletes all CacheStorage entries for the origin,
         * then notifies the host bridge so the WebView can immediately reload `/challenge`.
         */
        val UNREGISTER_SW_JS: String = """
            (function() {
              var done = function() {
                try {
                  if (window.$JS_BRIDGE_NAME && typeof window.$JS_BRIDGE_NAME.onChallengeMessage === 'function') {
                    window.$JS_BRIDGE_NAME.onChallengeMessage('sw_cleared', '');
                  }
                } catch (e) {}
              };
              var tasks = [];
              try {
                if (navigator.serviceWorker && typeof navigator.serviceWorker.getRegistrations === 'function') {
                  tasks.push(
                    navigator.serviceWorker.getRegistrations().then(function(regs) {
                      return Promise.all(regs.map(function(r) { return r.unregister(); }));
                    }).catch(function() {})
                  );
                }
              } catch (e) {}
              try {
                if (window.caches && typeof window.caches.keys === 'function') {
                  tasks.push(
                    window.caches.keys().then(function(keys) {
                      return Promise.all(keys.map(function(k) { return window.caches.delete(k); }));
                    }).catch(function() {})
                  );
                }
              } catch (e) {}
              Promise.all(tasks).then(done, done);
            })();
        """.trimIndent()

        fun isParentHostRequest(request: WebResourceRequest?): Boolean {
            if (request == null || !request.isForMainFrame) return false
            val uri = request.url ?: return false
            return uri.host.equals("monochrome.st", ignoreCase = true) &&
                uri.path?.trimEnd('/') == "/challenge"
        }

        /**
         * Purges any cached Monochrome PWA service worker (`sw.js`) and CacheStorage for
         * `https://monochrome.st` so Chromium cannot hijack `/challenge` before
         * `WebViewClient.shouldInterceptRequest` runs, while preserving Cloudflare cookies.
         */
        fun prepareChallengeWebViewOrigin() {
            runCatching {
                WebStorage.getInstance().deleteOrigin(MONOCHROME_ORIGIN)
            }
            if (serviceWorkerPrepared.compareAndSet(false, true)) {
                runCatching {
                    ServiceWorkerController.getInstance().setServiceWorkerClient(
                        object : ServiceWorkerClient() {
                            override fun shouldInterceptRequest(
                                request: WebResourceRequest
                            ): WebResourceResponse? {
                                val uri = request.url ?: return null
                                if (uri.host.equals("monochrome.st", ignoreCase = true)) {
                                    val path = uri.path?.trimEnd('/').orEmpty()
                                    if (path == "/challenge") {
                                        return createParentHostResponse()
                                    }
                                    if (path == "/sw.js") {
                                        return WebResourceResponse(
                                            "application/javascript",
                                            "utf-8",
                                            200,
                                            "OK",
                                            mapOf("Cache-Control" to "no-store"),
                                            ByteArrayInputStream(ByteArray(0))
                                        )
                                    }
                                }
                                return null
                            }
                        }
                    )
                }
            }
        }

        fun createParentHostResponse(): WebResourceResponse {
            val bytes = buildParentHostHtml().toByteArray(Charsets.UTF_8)
            return WebResourceResponse(
                "text/html",
                "utf-8",
                200,
                "OK",
                mapOf("Cache-Control" to "no-store"),
                ByteArrayInputStream(bytes)
            )
        }

        fun buildParentHostHtml(): String = """
            <!doctype html>
            <html>
              <head>
                <meta charset="utf-8" />
                <meta name="viewport" content="width=device-width, initial-scale=1.0" />
                <link rel="icon" href="data:," />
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
                  #cf-slot {
                    display: flex;
                    align-items: center;
                    justify-content: center;
                    min-height: 65px;
                  }
                </style>
                <script>
                  try {
                    if (navigator.serviceWorker && typeof navigator.serviceWorker.getRegistrations === 'function') {
                      navigator.serviceWorker.getRegistrations().then(function(regs) {
                        for (var i = 0; i < regs.length; i++) {
                          regs[i].unregister();
                        }
                      }).catch(function() {});
                    }
                  } catch (e) {}
                  function notifyHost(state, token) {
                    try {
                      if (window.$JS_BRIDGE_NAME && typeof window.$JS_BRIDGE_NAME.onChallengeMessage === 'function') {
                        window.$JS_BRIDGE_NAME.onChallengeMessage(String(state || ''), String(token || ''));
                      }
                    } catch (e) {}
                  }
                  window.onTurnstileLoad = function() {
                    try {
                      notifyHost('iframe_loaded', '');
                      if (!window.turnstile || typeof window.turnstile.render !== 'function') {
                        notifyHost('error', 'turnstile_missing');
                        return;
                      }
                      window.turnstile.render('#cf-slot', {
                        sitekey: '$TURNSTILE_SITEKEY',
                        appearance: 'interaction-only',
                        theme: 'auto',
                        'before-interactive-callback': function() { notifyHost('interactive', ''); },
                        'after-interactive-callback': function() { notifyHost('idle', ''); },
                        callback: function(token) { notifyHost('done', token || ''); },
                        'error-callback': function(code) { notifyHost('error', String(code || 'challenge_error')); },
                        'expired-callback': function() { notifyHost('error', 'challenge_expired'); },
                        'timeout-callback': function() { notifyHost('error', 'challenge_timeout'); }
                      });
                    } catch (e) {
                      notifyHost('error', String(e && e.message ? e.message : 'render_failed'));
                    }
                  };
                </script>
                <script
                  src="$TURNSTILE_SCRIPT_URL"
                  async
                  defer
                  onerror="notifyHost('error', 'turnstile_script_failed')"
                ></script>
              </head>
              <body>
                <div id="cf-slot"></div>
              </body>
            </html>
        """.trimIndent()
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

    private val backgroundScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val prefs: SharedPreferences by lazy {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    val effectiveUserAgent: String by lazy {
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
     * Triggers silent session renewal in the background without blocking the caller.
     */
    fun triggerBackgroundPrewarm() {
        if (hasFreshSession()) return
        backgroundScope.launch {
            runCatching { ensureSession() }
        }
    }

    /**
     * Returns a valid Monochrome session string (may be empty string if backend is not enforcing),
     * or null if verification failed or requires an interactive user tap.
     *
     * When [maxWaitMs] > 0, waits at most [maxWaitMs] for an in-flight renewal so playback never
     * stalls while background verification finishes.
     */
    suspend fun ensureSession(
        forceRefresh: Boolean = false,
        maxWaitMs: Long = 0L
    ): String? {
        if (!forceRefresh) {
            val current = cachedSession
            if (isFresh(current)) {
                return current?.session
            }
            if (System.currentTimeMillis() < silentBlockedUntilMs) {
                return null
            }
        }

        val deferred = mutex.withLock {
            if (!forceRefresh) {
                val current = cachedSession
                if (isFresh(current)) {
                    return current?.session
                }
            }
            inFlightDeferred?.takeIf { !it.isCompleted } ?: run {
                val created = CompletableDeferred<String?>()
                inFlightDeferred = created
                backgroundScope.launch {
                    val resolved = runSilentRenewal()
                    mutex.withLock {
                        if (inFlightDeferred === created) {
                            inFlightDeferred = null
                        }
                    }
                    created.complete(resolved)
                }
                created
            }
        }

        return if (maxWaitMs > 0L) {
            withTimeoutOrNull(maxWaitMs) { deferred.await() }
        } else {
            deferred.await()
        }
    }

    private suspend fun runSilentRenewal(): String? {
        return try {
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
        }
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
                val body = response.body.string().trim()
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
                    prepareChallengeWebViewOrigin()
                    created.settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        cacheMode = WebSettings.LOAD_NO_CACHE
                        loadWithOverviewMode = true
                        useWideViewPort = true
                        allowContentAccess = true
                        allowFileAccess = true
                        javaScriptCanOpenWindowsAutomatically = true
                    }

                    val interceptedMainFrame = AtomicBoolean(false)
                    val retriedAfterSwCleanup = AtomicBoolean(false)

                    val bridge = MonochromeChallengeBridge { state, token ->
                        Log.i(TAG, "Silent bridge event: state=$state hasToken=${token.isNotBlank()}")
                        created.post {
                            when (state) {
                                "sw_cleared" -> {
                                    if (!finished.get() && webView === created) {
                                        Log.i(TAG, "Reloading silent challenge after clearing Monochrome service worker")
                                        created.loadUrl(PARENT_HOST_URL)
                                    }
                                }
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
                            if (isParentHostRequest(request)) {
                                interceptedMainFrame.set(true)
                                return createParentHostResponse()
                            }
                            return super.shouldInterceptRequest(view, request)
                        }

                        override fun onPageFinished(view: WebView?, url: String?) {
                            super.onPageFinished(view, url)
                            if (view != null &&
                                !interceptedMainFrame.get() &&
                                url?.startsWith(MONOCHROME_ORIGIN, ignoreCase = true) == true &&
                                retriedAfterSwCleanup.compareAndSet(false, true)
                            ) {
                                Log.w(TAG, "Monochrome SW intercepted silent /challenge; unregistering SW and reloading")
                                view.evaluateJavascript(UNREGISTER_SW_JS, null)
                            }
                        }

                        override fun onReceivedHttpError(
                            view: WebView?,
                            request: WebResourceRequest?,
                            errorResponse: WebResourceResponse?
                        ) {
                            Log.w(TAG, "WebView HTTP ${errorResponse?.statusCode} for ${request?.url}")
                        }

                        override fun onReceivedError(
                            view: WebView?,
                            request: WebResourceRequest?,
                            error: WebResourceError?
                        ) {
                            Log.w(TAG, "WebView error for ${request?.url}: ${error?.description}")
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

                    created.postDelayed({
                        if (!finished.get() && webView === created) {
                            created.loadUrl(PARENT_HOST_URL)
                        }
                    }, 120L)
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
