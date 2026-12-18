package com.saurav.pixelmusic.presentation.screens

import android.annotation.SuppressLint
import android.util.Log
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.zIndex
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.saurav.pixelmusic.R
import com.saurav.pixelmusic.data.addon.AddSourceStatus
import com.saurav.pixelmusic.data.addon.AddonSource
import com.saurav.pixelmusic.data.addon.AddonSourcesStore
import com.saurav.pixelmusic.data.addon.MonochromeChallengeBridge
import com.saurav.pixelmusic.data.addon.MonochromeSessionManager
import com.saurav.pixelmusic.data.addon.MonochromeSessionState
import com.saurav.pixelmusic.data.addon.PixelAddonClient
import com.saurav.pixelmusic.data.telegram.TelegramAuthState
import com.saurav.pixelmusic.data.telegram.TelegramClientManager
import com.saurav.pixelmusic.data.telegram.TelegramPreferencesStore
import kotlinx.coroutines.launch

@Composable
fun SourcesSettingsContent(
    addonClient: PixelAddonClient,
    sourcesStore: AddonSourcesStore,
    telegramClientManager: TelegramClientManager,
    telegramPreferencesStore: TelegramPreferencesStore
) {
    val sources by sourcesStore.sourcesFlow.collectAsStateWithLifecycle()
    val monochromeSessionState by addonClient.monochromeSessionState.collectAsStateWithLifecycle()
    val telegramAuthState by telegramClientManager.authState.collectAsStateWithLifecycle()
    val telegramStreamingEnabled by telegramPreferencesStore.streamingEnabled.collectAsStateWithLifecycle()
    val isTelegramLoggedIn = telegramAuthState is TelegramAuthState.Ready
    val haptics = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()
    var showMonochromeVerification by remember { mutableStateOf(false) }

    val displayedSources = remember(sources, isTelegramLoggedIn, telegramStreamingEnabled) {
        sources.mapNotNull { source ->
            if (source.storageKey == AddonSourcesStore.BUILTIN_TELEGRAM_STORAGE_KEY) {
                if (isTelegramLoggedIn) source.copy(enabled = telegramStreamingEnabled) else null
            } else {
                source
            }
        }
    }

    var localOrder by remember { mutableStateOf(displayedSources) }
    var draggingKey by remember { mutableStateOf<String?>(null) }
    var draggingFromIndex by remember { mutableIntStateOf(-1) }
    var targetIndex by remember { mutableIntStateOf(-1) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    val itemHeights = remember { mutableStateMapOf<String, Int>() }
    val density = LocalDensity.current
    val itemSpacingPx = with(density) { 2.dp.toPx() }

    LaunchedEffect(displayedSources, draggingKey) {
        if (draggingKey == null) {
            localOrder = displayedSources
        }
    }

    fun itemHeightPx(index: Int): Float =
        (itemHeights[localOrder.getOrNull(index)?.storageKey] ?: 160).toFloat()

    fun itemTopPx(index: Int): Float {
        var top = 0f
        for (i in 0 until index) {
            top += itemHeightPx(i) + itemSpacingPx
        }
        return top
    }

    fun computeTargetIndex(fromIdx: Int, offsetY: Float): Int {
        if (fromIdx !in localOrder.indices) return fromIdx
        val draggedCenterY = itemTopPx(fromIdx) + itemHeightPx(fromIdx) / 2f + offsetY
        return localOrder.indices.count { i ->
            i != fromIdx && (itemTopPx(i) + itemHeightPx(i) / 2f) < draggedCenterY
        }.coerceIn(0, localOrder.lastIndex)
    }

    var urlInput by remember { mutableStateOf("") }
    var isTesting by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }

    fun submitUrl() {
        val trimmed = urlInput.trim()
        if (trimmed.isBlank() || isTesting) return
        isTesting = true
        statusMessage = null
        isError = false
        coroutineScope.launch {
            val result = addonClient.testAndAddSource(trimmed)
            isTesting = false
            result.onSuccess { outcome ->
                val added = outcome.source
                val detailSuffix = outcome.detail?.let { " • $it" }.orEmpty()
                when (outcome.status) {
                    AddSourceStatus.ADDED -> {
                        urlInput = ""
                        isError = false
                        val versionTag = if (added.version.equals("API", ignoreCase = true)) "API" else "v${added.version}"
                        statusMessage = "Connected to ${added.name} ($versionTag)$detailSuffix"
                    }
                    AddSourceStatus.UPDATED -> {
                        urlInput = ""
                        isError = false
                        statusMessage = "Updated ${added.name}$detailSuffix"
                    }
                    AddSourceStatus.ALREADY_ADDED -> {
                        urlInput = ""
                        isError = false
                        statusMessage = "${added.name} is already added$detailSuffix"
                    }
                }
            }.onFailure { err ->
                isError = true
                statusMessage = err.message?.takeIf { it.isNotBlank() }
                    ?: "Could not verify add-on URL or API key"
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
                    text = "Add Audio Source",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Paste an add-on URL or a Muzo Data API key. PixelMusic verifies it and stores it encrypted on your device. Add-ons run only when Lossless quality is selected.",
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
                        Text("Add-on URL or Muzo API key (muzo_…)")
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

        Column(
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = "Saved Sources",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary
            )
            if (localOrder.size > 1) {
                Text(
                    text = "Long-press and drag up or down to set search priority",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (localOrder.isEmpty()) {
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
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                val draggedSpanPx = if (draggingFromIndex in localOrder.indices) {
                    itemHeightPx(draggingFromIndex) + itemSpacingPx
                } else {
                    0f
                }

                localOrder.forEachIndexed { index, source ->
                    key(source.storageKey) {
                        val isDragging = draggingKey == source.storageKey
                        val isTelegram = source.storageKey == AddonSourcesStore.BUILTIN_TELEGRAM_STORAGE_KEY
                        val isMonochrome = source.storageKey == AddonSourcesStore.BUILTIN_MONOCHROME_STORAGE_KEY

                        val targetDisplacement = when {
                            draggingKey == null || isDragging -> 0f
                            draggingFromIndex < targetIndex && index in (draggingFromIndex + 1)..targetIndex -> -draggedSpanPx
                            draggingFromIndex > targetIndex && index in targetIndex until draggingFromIndex -> draggedSpanPx
                            else -> 0f
                        }

                        val animatedDisplacement by animateFloatAsState(
                            targetValue = targetDisplacement,
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioNoBouncy,
                                stiffness = 180f
                            ),
                            label = "source_reorder_shift"
                        )
                        val animatedScale by animateFloatAsState(
                            targetValue = if (isDragging) 1.015f else 1f,
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioNoBouncy,
                                stiffness = 200f
                            ),
                            label = "source_reorder_scale"
                        )

                        val effectiveIndex = when {
                            draggingKey == null -> index
                            isDragging -> targetIndex.coerceIn(0, localOrder.lastIndex)
                            draggingFromIndex < targetIndex && index in (draggingFromIndex + 1)..targetIndex -> index - 1
                            draggingFromIndex > targetIndex && index in targetIndex until draggingFromIndex -> index + 1
                            else -> index
                        }

                        val topCorner by animateDpAsState(
                            targetValue = if (isDragging || localOrder.size == 1 || effectiveIndex == 0) 24.dp else 4.dp,
                            animationSpec = tween(durationMillis = 280),
                            label = "source_top_corner"
                        )
                        val bottomCorner by animateDpAsState(
                            targetValue = if (isDragging || localOrder.size == 1 || effectiveIndex == localOrder.lastIndex) 24.dp else 4.dp,
                            animationSpec = tween(durationMillis = 280),
                            label = "source_bottom_corner"
                        )
                        val itemShape = RoundedCornerShape(
                            topStart = topCorner,
                            topEnd = topCorner,
                            bottomStart = bottomCorner,
                            bottomEnd = bottomCorner
                        )

                        AddonSourceRow(
                            source = source,
                            shape = itemShape,
                            isDragging = isDragging,
                            isTelegram = isTelegram,
                            monochromeSessionState = if (isMonochrome) monochromeSessionState else null,
                            modifier = Modifier
                                .zIndex(if (isDragging) 10f else 0f)
                                .graphicsLayer {
                                    translationY = if (isDragging) dragOffsetY else animatedDisplacement
                                    scaleX = animatedScale
                                    scaleY = animatedScale
                                    shadowElevation = 0f
                                }
                                .onGloballyPositioned { coords ->
                                    itemHeights[source.storageKey] = coords.size.height
                                }
                                .pointerInput(source.storageKey, localOrder.size) {
                                    if (localOrder.size <= 1) return@pointerInput
                                    detectDragGesturesAfterLongPress(
                                        onDragStart = {
                                            val startIdx = localOrder.indexOfFirst { it.storageKey == source.storageKey }
                                            if (startIdx == -1) return@detectDragGesturesAfterLongPress
                                            draggingKey = source.storageKey
                                            draggingFromIndex = startIdx
                                            targetIndex = startIdx
                                            dragOffsetY = 0f
                                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                        },
                                        onDrag = { change, dragAmount ->
                                            change.consume()
                                            if (draggingKey != source.storageKey || draggingFromIndex !in localOrder.indices) {
                                                return@detectDragGesturesAfterLongPress
                                            }
                                            val minOffset = -itemTopPx(draggingFromIndex) - 24f
                                            val totalBottom = itemTopPx(localOrder.lastIndex) + itemHeightPx(localOrder.lastIndex)
                                            val maxOffset = (totalBottom - (itemTopPx(draggingFromIndex) + itemHeightPx(draggingFromIndex))) + 24f
                                            dragOffsetY = (dragOffsetY + dragAmount.y).coerceIn(minOffset, maxOffset)

                                            val newTarget = computeTargetIndex(draggingFromIndex, dragOffsetY)
                                            if (newTarget != targetIndex) {
                                                targetIndex = newTarget
                                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            }
                                        },
                                        onDragEnd = {
                                            if (draggingKey == source.storageKey) {
                                                val from = draggingFromIndex
                                                val to = targetIndex
                                                if (from in localOrder.indices && to in localOrder.indices && from != to) {
                                                    val mutable = localOrder.toMutableList()
                                                    val moved = mutable.removeAt(from)
                                                    mutable.add(to, moved)
                                                    localOrder = mutable
                                                    sourcesStore.reorderSources(mutable.map { it.storageKey })
                                                    addonClient.clearCaches()
                                                }
                                                draggingKey = null
                                                draggingFromIndex = -1
                                                targetIndex = -1
                                                dragOffsetY = 0f
                                            }
                                        },
                                        onDragCancel = {
                                            if (draggingKey == source.storageKey) {
                                                draggingKey = null
                                                draggingFromIndex = -1
                                                targetIndex = -1
                                                dragOffsetY = 0f
                                            }
                                        }
                                    )
                                },
                            onRequestVerify = { showMonochromeVerification = true },
                            onToggle = { enabled ->
                                if (isTelegram) {
                                    telegramPreferencesStore.setStreamingEnabled(enabled)
                                    sourcesStore.setSourceEnabled(source.storageKey, enabled)
                                } else {
                                    sourcesStore.setSourceEnabled(source.storageKey, enabled)
                                    addonClient.clearCaches()
                                    if (isMonochrome && enabled) {
                                        addonClient.prewarmMonochromeSessionIfNeeded()
                                    } else if (isMonochrome) {
                                        showMonochromeVerification = false
                                    }
                                }
                            },
                            onRemove = {
                                sourcesStore.removeSource(source.storageKey)
                                addonClient.clearCaches()
                            }
                        )
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
    }

    if (showMonochromeVerification) {
        MonochromeVerificationDialog(
            onDismiss = { showMonochromeVerification = false },
            onTokenReceived = { token ->
                showMonochromeVerification = false
                coroutineScope.launch {
                    addonClient.completeMonochromeVerification(token)
                }
            }
        )
    }
}

@Composable
private fun AddonSourceRow(
    source: AddonSource,
    shape: RoundedCornerShape,
    isDragging: Boolean,
    isTelegram: Boolean,
    monochromeSessionState: MonochromeSessionState?,
    modifier: Modifier = Modifier,
    onRequestVerify: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onRemove: () -> Unit
) {
    val isMonochrome = source.isBuiltIn && !isTelegram
    val cardColor by animateColorAsState(
        targetValue = if (isDragging) {
            MaterialTheme.colorScheme.surfaceContainerHighest
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        animationSpec = tween(durationMillis = 260),
        label = "source_card_color"
    )
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = cardColor,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp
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
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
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
                                text = when {
                                    source.isBuiltIn -> "Built-in"
                                    source.version.equals("API", ignoreCase = true) -> "API"
                                    else -> "v${source.version}"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Text(
                        text = if (isTelegram) "Telegram Cloud" else AddonSourcesStore.maskUrlForDisplay(source.rootUrl),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (source.resources.isNotEmpty()) {
                        val subtitle = when {
                            isTelegram && source.enabled -> "FLAC / ALAC • Personal cloud library"
                            isTelegram -> "FLAC / ALAC • Turned off"
                            isMonochrome && source.enabled -> when (monochromeSessionState) {
                                is MonochromeSessionState.Active -> "FLAC • 16-bit / 44.1 kHz • Session active"
                                MonochromeSessionState.Verifying -> "FLAC • Verifying playback session…"
                                MonochromeSessionState.NeedsVerification -> "Quick check required for FLAC streaming"
                                is MonochromeSessionState.Failed -> "Session check failed • Tap Verify to retry"
                                else -> "FLAC • 16-bit / 44.1 kHz CD quality"
                            }
                            isMonochrome -> "FLAC • 16-bit / 44.1 kHz CD quality"
                            else -> source.resources.joinToString(" • ")
                        }
                        val subtitleColor = if (
                            isMonochrome && source.enabled &&
                            (monochromeSessionState is MonochromeSessionState.NeedsVerification ||
                                monochromeSessionState is MonochromeSessionState.Failed)
                        ) {
                            MaterialTheme.colorScheme.error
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

            if (isMonochrome && source.enabled &&
                (monochromeSessionState is MonochromeSessionState.NeedsVerification ||
                    monochromeSessionState is MonochromeSessionState.Failed)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    FilledTonalButton(
                        onClick = onRequestVerify,
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text("Verify Session")
                    }
                }
            }
        }
    }
}

@Composable
private fun MonochromeVerificationDialog(
    onDismiss: () -> Unit,
    onTokenReceived: (String) -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Verify Monochrome Session",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Complete the quick check below to unlock Monochrome FLAC streaming.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                MonochromeChallengeWebView(onTokenReceived = onTokenReceived)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("Cancel")
                    }
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun MonochromeChallengeWebView(
    onTokenReceived: (String) -> Unit
) {
    var statusText by remember { mutableStateOf("Connecting to Monochrome check…") }
    var isWorking by remember { mutableStateOf(true) }
    var challengeError by remember { mutableStateOf<String?>(null) }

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
                    MonochromeSessionManager.prepareChallengeWebViewOrigin()
                    WebView(ctx).apply {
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
                            cacheMode = WebSettings.LOAD_NO_CACHE
                            loadWithOverviewMode = true
                            useWideViewPort = true
                            allowContentAccess = true
                            allowFileAccess = true
                            javaScriptCanOpenWindowsAutomatically = true
                        }
                        val interceptedMainFrame = java.util.concurrent.atomic.AtomicBoolean(false)
                        val retriedAfterSwCleanup = java.util.concurrent.atomic.AtomicBoolean(false)
                        webViewClient = object : WebViewClient() {
                            override fun shouldInterceptRequest(
                                view: WebView?,
                                request: WebResourceRequest?
                            ): WebResourceResponse? {
                                if (MonochromeSessionManager.isParentHostRequest(request)) {
                                    interceptedMainFrame.set(true)
                                    return MonochromeSessionManager.createParentHostResponse()
                                }
                                return super.shouldInterceptRequest(view, request)
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                super.onPageFinished(view, url)
                                if (view != null &&
                                    !interceptedMainFrame.get() &&
                                    url?.startsWith("https://monochrome.st", ignoreCase = true) == true &&
                                    retriedAfterSwCleanup.compareAndSet(false, true)
                                ) {
                                    Log.w("MonochromeSession", "Monochrome SW intercepted UI /challenge; unregistering SW and reloading")
                                    view.evaluateJavascript(MonochromeSessionManager.UNREGISTER_SW_JS, null)
                                }
                            }
                        }
                        addJavascriptInterface(
                            MonochromeChallengeBridge { state, token ->
                                Log.i("MonochromeSession", "UI bridge event: state=$state hasToken=${token.isNotBlank()}")
                                post {
                                    when (state) {
                                        "sw_cleared" -> {
                                            statusText = "Loading Cloudflare check…"
                                            runCatching { loadUrl(MonochromeSessionManager.PARENT_HOST_URL) }
                                        }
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
                        postDelayed({
                            runCatching { loadUrl(MonochromeSessionManager.PARENT_HOST_URL) }
                        }, 120L)
                    }
                },
                onRelease = { wv ->
                    runCatching {
                        wv.removeJavascriptInterface(MonochromeSessionManager.JS_BRIDGE_NAME)
                        wv.stopLoading()
                        wv.loadUrl("about:blank")
                        wv.post { runCatching { wv.destroy() } }
                    }
                }
            )
            if (isWorking) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    contentAlignment = Alignment.Center
                ) {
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
