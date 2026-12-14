package com.saurav.pixelmusic.presentation.screens

import android.annotation.SuppressLint
import android.util.Log
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.saurav.pixelmusic.R
import com.saurav.pixelmusic.data.addon.AddonSource
import com.saurav.pixelmusic.data.addon.AddonSourcesStore
import com.saurav.pixelmusic.data.addon.MonochromeChallengeBridge
import com.saurav.pixelmusic.data.addon.MonochromeSessionManager
import com.saurav.pixelmusic.data.addon.MonochromeSessionState
import com.saurav.pixelmusic.data.addon.PixelAddonClient
import com.saurav.pixelmusic.data.addon.SourceHealthResult
import kotlinx.coroutines.launch

@Composable
fun SourcesSettingsContent(
    addonClient: PixelAddonClient,
    sourcesStore: AddonSourcesStore
) {
    val sources by sourcesStore.sourcesFlow.collectAsStateWithLifecycle()
    val monochromeSessionState by addonClient.monochromeSessionState.collectAsStateWithLifecycle()
    val coroutineScope = rememberCoroutineScope()
    var showMonochromeVerification by remember { mutableStateOf(false) }

    var urlInput by remember { mutableStateOf("") }
    var isTesting by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }

    val healthResults = remember { mutableStateMapOf<String, SourceHealthResult>() }
    val testingKeys = remember { mutableStateMapOf<String, Boolean>() }
    val cacheClearedKeys = remember { mutableStateMapOf<String, Boolean>() }

    fun submitUrl() {
        val trimmed = urlInput.trim()
        if (trimmed.isBlank() || isTesting) return
        isTesting = true
        statusMessage = null
        isError = false
        coroutineScope.launch {
            val result = addonClient.testAndAddSource(trimmed)
            isTesting = false
            result.onSuccess { added ->
                urlInput = ""
                isError = false
                statusMessage = "Connected to ${added.name} (v${added.version})"
            }.onFailure { err ->
                isError = true
                statusMessage = err.message?.takeIf { it.isNotBlank() }
                    ?: "Could not reach manifest.json at that URL"
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Add Lossless Add-on",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Paste an add-on root URL. PixelMusic verifies manifest.json and stores it encrypted on your device. Add-ons run in priority order only when Lossless quality is selected, falling back to JioSaavn then YouTube Music.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                TextField(
                    value = urlInput,
                    onValueChange = {
                        urlInput = it
                        statusMessage = null
                    },
                    placeholder = {
                        Text("https://your-addon.example.com")
                    },
                    singleLine = true,
                    enabled = !isTesting,
                    shape = RoundedCornerShape(16.dp),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                        disabledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        disabledIndicatorColor = Color.Transparent
                    ),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Done
                    ),
                    keyboardActions = KeyboardActions(onDone = { submitUrl() }),
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = { submitUrl() },
                        enabled = urlInput.isNotBlank() && !isTesting,
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        if (isTesting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Testing…")
                        } else {
                            Text("Test & Add")
                        }
                    }
                }

                statusMessage?.let { msg ->
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        color = if (isError) {
                            MaterialTheme.colorScheme.errorContainer
                        } else {
                            MaterialTheme.colorScheme.primaryContainer
                        }
                    ) {
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isError) {
                                MaterialTheme.colorScheme.onErrorContainer
                            } else {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            },
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                        )
                    }
                }
            }
        }

        Text(
            text = if (sources.size > 1) "Saved Sources (Priority Order)" else "Saved Sources",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
        )

        if (sources.isEmpty()) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceContainer
            ) {
                Text(
                    text = "No add-on sources added yet. Tracks will play via JioSaavn or YouTube Music.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(20.dp)
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp)),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                sources.forEachIndexed { index, source ->
                    val itemShape = when {
                        sources.size == 1 -> RoundedCornerShape(24.dp)
                        index == 0 -> RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp, bottomStart = 4.dp, bottomEnd = 4.dp)
                        index == sources.lastIndex -> RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp, bottomStart = 24.dp, bottomEnd = 24.dp)
                        else -> RoundedCornerShape(4.dp)
                    }
                    AddonSourceRow(
                        source = source,
                        index = index,
                        totalCount = sources.size,
                        shape = itemShape,
                        monochromeSessionState = if (source.isBuiltIn) monochromeSessionState else null,
                        healthResult = healthResults[source.storageKey],
                        isTestingHealth = testingKeys[source.storageKey] == true,
                        cacheJustCleared = cacheClearedKeys[source.storageKey] == true,
                        showVerificationChallenge = source.isBuiltIn && showMonochromeVerification,
                        onRequestVerify = { showMonochromeVerification = !showMonochromeVerification },
                        onChallengeToken = { token ->
                            showMonochromeVerification = false
                            coroutineScope.launch {
                                addonClient.completeMonochromeVerification(token)
                            }
                        },
                        onMoveUp = {
                            sourcesStore.moveSourceUp(source.storageKey)
                            addonClient.clearCaches()
                        },
                        onMoveDown = {
                            sourcesStore.moveSourceDown(source.storageKey)
                            addonClient.clearCaches()
                        },
                        onTestHealth = {
                            if (testingKeys[source.storageKey] == true) return@AddonSourceRow
                            testingKeys[source.storageKey] = true
                            cacheClearedKeys.remove(source.storageKey)
                            coroutineScope.launch {
                                val res = addonClient.testSource(source)
                                healthResults[source.storageKey] = res
                                testingKeys[source.storageKey] = false
                            }
                        },
                        onClearCache = {
                            addonClient.clearMatchCacheForSource(source.storageKey)
                            cacheClearedKeys[source.storageKey] = true
                        },
                        onToggle = { enabled ->
                            sourcesStore.setSourceEnabled(source.storageKey, enabled)
                            addonClient.resetCircuitBreaker(source.storageKey)
                            addonClient.clearCaches()
                            if (source.isBuiltIn && enabled) {
                                addonClient.prewarmMonochromeSessionIfNeeded()
                            } else if (source.isBuiltIn) {
                                showMonochromeVerification = false
                            }
                        },
                        onRemove = {
                            sourcesStore.removeSource(source.storageKey)
                            healthResults.remove(source.storageKey)
                            cacheClearedKeys.remove(source.storageKey)
                            addonClient.clearCaches()
                        }
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
    }
}

@Composable
private fun AddonSourceRow(
    source: AddonSource,
    index: Int,
    totalCount: Int,
    shape: RoundedCornerShape,
    monochromeSessionState: MonochromeSessionState?,
    healthResult: SourceHealthResult?,
    isTestingHealth: Boolean,
    cacheJustCleared: Boolean,
    showVerificationChallenge: Boolean,
    onRequestVerify: () -> Unit,
    onChallengeToken: (String) -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onTestHealth: () -> Unit,
    onClearCache: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onRemove: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (totalCount > 1) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(0.dp)
                    ) {
                        IconButton(
                            onClick = onMoveUp,
                            enabled = index > 0,
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.KeyboardArrowUp,
                                contentDescription = "Move up",
                                tint = if (index > 0) MaterialTheme.colorScheme.onSurfaceVariant
                                else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.25f)
                            )
                        }
                        IconButton(
                            onClick = onMoveDown,
                            enabled = index < totalCount - 1,
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.KeyboardArrowDown,
                                contentDescription = "Move down",
                                tint = if (index < totalCount - 1) MaterialTheme.colorScheme.onSurfaceVariant
                                else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.25f)
                            )
                        }
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = source.name,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer
                        ) {
                            Text(
                                text = if (source.isBuiltIn) "Built-in" else "v${source.version}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Text(
                        text = AddonSourcesStore.maskUrlForDisplay(source.rootUrl),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (source.resources.isNotEmpty()) {
                        val subtitle = if (source.isBuiltIn && source.enabled) {
                            when (monochromeSessionState) {
                                is MonochromeSessionState.Active -> "FLAC • 16-bit / 44.1 kHz • Session active"
                                MonochromeSessionState.Verifying -> "FLAC • Verifying playback session…"
                                MonochromeSessionState.NeedsVerification -> "Quick check required for FLAC streaming"
                                is MonochromeSessionState.NetworkError -> "Network error • Will retry automatically"
                                is MonochromeSessionState.Failed -> "Session check failed • Tap Verify to retry"
                                else -> "FLAC • 16-bit / 44.1 kHz CD quality"
                            }
                        } else if (source.isBuiltIn) {
                            "FLAC • 16-bit / 44.1 kHz CD quality"
                        } else {
                            source.resources.joinToString(" • ")
                        }
                        val subtitleColor = if (
                            source.isBuiltIn && source.enabled &&
                            (monochromeSessionState is MonochromeSessionState.NeedsVerification ||
                                monochromeSessionState is MonochromeSessionState.Failed)
                        ) {
                            MaterialTheme.colorScheme.error
                        } else if (
                            source.isBuiltIn && source.enabled &&
                            monochromeSessionState is MonochromeSessionState.NetworkError
                        ) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.primary
                        }
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = subtitleColor,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    healthResult?.let { health ->
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = if (health.ok) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.errorContainer
                            }
                        ) {
                            Text(
                                text = health.message,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (health.ok) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onErrorContainer
                                },
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    }

                    if (cacheJustCleared) {
                        Text(
                            text = "Match cache cleared",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                com.saurav.pixelmusic.ui.liquidglass.LiquidGlassSwitch(
                    checked = source.enabled,
                    onCheckedChange = onToggle,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                        checkedTrackColor = MaterialTheme.colorScheme.primary
                    )
                )

                if (!source.isBuiltIn) {
                    IconButton(onClick = onRemove) {
                        Icon(
                            painter = painterResource(R.drawable.ic_lab_delete),
                            contentDescription = "Remove source",
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = onClearCache
                ) {
                    Text("Clear Cache", style = MaterialTheme.typography.labelMedium)
                }

                TextButton(
                    onClick = onTestHealth,
                    enabled = !isTestingHealth
                ) {
                    if (isTestingHealth) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                    }
                    Text("Test", style = MaterialTheme.typography.labelMedium)
                }

                if (source.isBuiltIn && source.enabled &&
                    (monochromeSessionState is MonochromeSessionState.NeedsVerification ||
                        monochromeSessionState is MonochromeSessionState.Failed ||
                        showVerificationChallenge)
                ) {
                    Spacer(modifier = Modifier.width(4.dp))
                    FilledTonalButton(
                        onClick = onRequestVerify,
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text(if (showVerificationChallenge) "Cancel" else "Verify Session")
                    }
                }
            }

            if (source.isBuiltIn && source.enabled && showVerificationChallenge) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Complete the quick check below to unlock Monochrome FLAC streaming.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        MonochromeChallengeWebView(onTokenReceived = onChallengeToken)
                    }
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun MonochromeChallengeWebView(
    onTokenReceived: (String) -> Unit
) {
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var statusText by remember { mutableStateOf("Connecting to Monochrome check…") }
    var isWorking by remember { mutableStateOf(true) }
    var challengeError by remember { mutableStateOf<String?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef?.let { wv ->
                runCatching {
                    wv.removeJavascriptInterface(MonochromeSessionManager.JS_BRIDGE_NAME)
                    wv.stopLoading()
                    wv.loadUrl("about:blank")
                    wv.destroy()
                }
            }
            webViewRef = null
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(92.dp),
            contentAlignment = Alignment.Center
        ) {
            AndroidView(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(92.dp),
                factory = { ctx ->
                    WebView(ctx).apply {
                        webViewRef = this
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                        setBackgroundColor(android.graphics.Color.TRANSPARENT)
                        runCatching {
                            val cm = CookieManager.getInstance()
                            cm.setAcceptCookie(true)
                            cm.setAcceptThirdPartyCookies(this, true)
                        }
                        settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            databaseEnabled = true
                            loadWithOverviewMode = true
                            useWideViewPort = true
                            allowContentAccess = true
                            allowFileAccess = true
                            javaScriptCanOpenWindowsAutomatically = true
                        }
                        webViewClient = object : WebViewClient() {
                            override fun shouldInterceptRequest(
                                view: WebView?,
                                request: WebResourceRequest?
                            ): WebResourceResponse? {
                                if (request?.isForMainFrame == true &&
                                    request.url?.toString() == MonochromeSessionManager.PARENT_HOST_URL
                                ) {
                                    return MonochromeSessionManager.createParentHostResponse()
                                }
                                return super.shouldInterceptRequest(view, request)
                            }
                        }
                        addJavascriptInterface(
                            MonochromeChallengeBridge { state, token ->
                                Log.i("MonochromeSession", "UI bridge event: state=$state hasToken=${token.isNotBlank()}")
                                post {
                                    when (state) {
                                        "iframe_loaded" -> {
                                            statusText = "Checking automatically…"
                                        }
                                        "interactive" -> {
                                            isWorking = false
                                            statusText = "Tap the checkbox above to continue"
                                            challengeError = null
                                        }
                                        "idle" -> {
                                            isWorking = true
                                            statusText = "Finalizing verification…"
                                        }
                                        "done" -> {
                                            isWorking = false
                                            if (token.isNotBlank()) {
                                                statusText = "Verified! Unlocking session…"
                                                onTokenReceived(token)
                                            }
                                        }
                                        "error" -> {
                                            isWorking = false
                                            challengeError = token.ifBlank { "Challenge failed to load" }
                                        }
                                    }
                                }
                            },
                            MonochromeSessionManager.JS_BRIDGE_NAME
                        )
                        loadUrl(MonochromeSessionManager.PARENT_HOST_URL)
                    }
                }
            )
            if (isWorking) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        if (!isWorking && challengeError == null) {
            Text(
                text = statusText,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        challengeError?.let { err ->
            Text(
                text = "Verification error ($err). Tap Cancel and try again.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error
            )
        }
    }
}
