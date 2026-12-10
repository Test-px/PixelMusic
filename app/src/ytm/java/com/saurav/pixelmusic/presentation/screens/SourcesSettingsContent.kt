@file:OptIn(ExperimentalMaterial3Api::class)

package com.saurav.pixelmusic.presentation.screens

import android.view.HapticFeedbackConstants
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.saurav.pixelmusic.R
import com.saurav.pixelmusic.data.extension.ExtensionSettingType
import com.saurav.pixelmusic.data.extension.InstalledMornyeExtension
import com.saurav.pixelmusic.data.extension.MornyeExtensionManager
import com.saurav.pixelmusic.data.extension.MornyeExtensionStore
import com.saurav.pixelmusic.data.extension.MornyeJsRuntime
import com.saurav.pixelmusic.data.extension.MornyeRegistryClient
import com.saurav.pixelmusic.data.extension.MornyeRegistryEntry
import com.saurav.pixelmusic.data.extension.SourceHealthSnapshot
import com.saurav.pixelmusic.data.extension.UnifiedSourceItem
import com.saurav.pixelmusic.data.extension.UnifiedSourceKind
import com.saurav.pixelmusic.presentation.components.LocalSmoothDismiss
import com.saurav.pixelmusic.presentation.components.SmoothModalBottomSheet
import com.saurav.pixelmusic.presentation.utils.LocalAppHapticsConfig
import com.saurav.pixelmusic.presentation.utils.performAppCompatHapticFeedback
import com.saurav.pixelmusic.ui.theme.GoogleSansRounded
import kotlinx.coroutines.launch
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

@Composable
fun SourcesSettingsContent(
    extensionManager: MornyeExtensionManager,
    extensionStore: MornyeExtensionStore,
    registryClient: MornyeRegistryClient,
    jsRuntime: MornyeJsRuntime
) {
    val sources by extensionManager.unifiedSourcesFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val savedRepos by extensionManager.savedRepositoriesFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val healthMap by extensionManager.sourceHealthFlow.collectAsStateWithLifecycle(initialValue = emptyMap())
    val coroutineScope = rememberCoroutineScope()

    var showAddUrlCard by remember { mutableStateOf(false) }
    var showReorderSheet by remember { mutableStateOf(false) }
    var urlInput by remember { mutableStateOf("") }
    var isWorking by remember { mutableStateOf(false) }
    var testingSourceKey by remember { mutableStateOf<String?>(null) }
    var loadingRepoUrl by remember { mutableStateOf<String?>(null) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }
    var expandedSourceKey by remember { mutableStateOf<String?>(null) }
    var loadedRegistryTitle by remember { mutableStateOf<String?>(null) }
    var loadedRegistryEntries by remember { mutableStateOf<List<MornyeRegistryEntry>?>(null) }
    var editingExtension by remember { mutableStateOf<InstalledMornyeExtension?>(null) }

    val activeCount = remember(sources) { sources.count { it.enabled } }

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        isWorking = true
        statusMessage = null
        isError = false
        coroutineScope.launch {
            val res = extensionManager.installFromUri(uri)
            isWorking = false
            res.onSuccess { ext ->
                isError = false
                statusMessage = "Installed ${ext.manifest.displayName} (v${ext.manifest.version})"
            }.onFailure { err ->
                isError = true
                statusMessage = err.message ?: "Failed to install .sflx extension"
            }
        }
    }

    fun submitUrl() {
        val trimmed = urlInput.trim()
        if (trimmed.isBlank() || isWorking) return
        isWorking = true
        statusMessage = null
        isError = false
        coroutineScope.launch {
            val result = extensionManager.addSourceFromUrl(trimmed)
            isWorking = false
            result.onSuccess { outcome ->
                when (outcome) {
                    is MornyeExtensionManager.AddSourceOutcome.AddedSource -> {
                        urlInput = ""
                        showAddUrlCard = false
                        isError = false
                        val kindLabel = if (outcome.item.kind == UnifiedSourceKind.ADDON) "add-on" else "extension"
                        statusMessage = "Added ${outcome.item.name} (v${outcome.item.version}, $kindLabel)"
                    }
                    is MornyeExtensionManager.AddSourceOutcome.LoadedRegistry -> {
                        urlInput = ""
                        showAddUrlCard = false
                        isError = false
                        loadedRegistryTitle = outcome.title
                        loadedRegistryEntries = outcome.entries
                    }
                }
            }.onFailure { err ->
                isError = true
                statusMessage = err.message?.takeIf { it.isNotBlank() }
                    ?: "Could not add source from that URL"
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Compact quick-action header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilledTonalButton(
                onClick = { showAddUrlCard = !showAddUrlCard },
                enabled = !isWorking,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = if (showAddUrlCard) Icons.Rounded.Close else Icons.Rounded.Add,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (showAddUrlCard) "Close" else "Add URL / Repo",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            OutlinedButton(
                onClick = { filePickerLauncher.launch(arrayOf("*/*")) },
                enabled = !isWorking,
                shape = RoundedCornerShape(16.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("Pick .sflx", maxLines = 1)
            }
        }

        // Smooth expandable Add URL card
        AnimatedVisibility(
            visible = showAddUrlCard,
            enter = expandVertically(
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
            ) + fadeIn(),
            exit = shrinkVertically(
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMedium
                )
            ) + fadeOut()
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Paste an extension repo link, .sflx URL, or add-on manifest URL. YouTube Music remains the automatic fallback.",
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
                            Text("github.com/… or https://…/manifest.json")
                        },
                        singleLine = true,
                        enabled = !isWorking,
                        trailingIcon = {
                            if (urlInput.isNotEmpty() && !isWorking) {
                                IconButton(onClick = { urlInput = "" }) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "Clear URL",
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        },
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
                        horizontalArrangement = Arrangement.End
                    ) {
                        Button(
                            onClick = { submitUrl() },
                            enabled = urlInput.isNotBlank() && !isWorking,
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            if (isWorking) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Adding…", maxLines = 1)
                            } else {
                                Text("Add Source", maxLines = 1)
                            }
                        }
                    }
                }
            }
        }

        // Dismissible animated status banner
        AnimatedVisibility(
            visible = statusMessage != null,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            statusMessage?.let { msg ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = if (isError) {
                        MaterialTheme.colorScheme.errorContainer
                    } else {
                        MaterialTheme.colorScheme.primaryContainer
                    }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isError) {
                                MaterialTheme.colorScheme.onErrorContainer
                            } else {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            },
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = { statusMessage = null },
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Dismiss",
                                tint = if (isError) {
                                    MaterialTheme.colorScheme.onErrorContainer
                                } else {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                },
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }

        // Saved Repositories
        if (savedRepos.isNotEmpty()) {
            SectionHeaderRow(
                title = "Repositories",
                trailing = "${savedRepos.size}"
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp)),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                savedRepos.forEachIndexed { index, repo ->
                    key(repo.url) {
                        val repoShape = segmentedRowShape(index, savedRepos.size)
                        val isRepoLoading = loadingRepoUrl == repo.url
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = repoShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                SourceMonogram(
                                    label = repo.title,
                                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = repo.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = repo.url.removePrefix("https://").removePrefix("http://"),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                FilledTonalButton(
                                    onClick = {
                                        if (loadingRepoUrl != null) return@FilledTonalButton
                                        loadingRepoUrl = repo.url
                                        statusMessage = null
                                        coroutineScope.launch {
                                            val res = extensionManager.loadRepository(repo)
                                            loadingRepoUrl = null
                                            res.onSuccess { outcome ->
                                                loadedRegistryTitle = outcome.title
                                                loadedRegistryEntries = outcome.entries
                                            }.onFailure { err ->
                                                isError = true
                                                statusMessage = err.message ?: "Failed to load repository"
                                            }
                                        }
                                    },
                                    enabled = loadingRepoUrl == null,
                                    shape = RoundedCornerShape(14.dp),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                                ) {
                                    if (isRepoLoading) {
                                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                    } else {
                                        Text("Browse", maxLines = 1)
                                    }
                                }
                                IconButton(
                                    onClick = { extensionManager.removeRepository(repo.url) },
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_lab_delete),
                                        contentDescription = "Remove repository",
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Installed Sources header + Drag-to-Reorder Priority button
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Installed Sources",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary
                )
                if (sources.isNotEmpty()) {
                    Text(
                        text = "$activeCount of ${sources.size} active",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (sources.size > 1) {
                FilledTonalButton(
                    onClick = { showReorderSheet = true },
                    shape = RoundedCornerShape(999.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    Icon(
                        painter = painterResource(R.drawable.rounded_drag_indicator_24),
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Reorder", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                }
            }
        }

        if (sources.isEmpty()) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surfaceContainer
            ) {
                Text(
                    text = "No sources installed yet. Tracks will stream and search directly via YouTube Music.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(18.dp)
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp)),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                sources.forEachIndexed { index, item ->
                    key(item.key) {
                        val isExpanded = expandedSourceKey == item.key
                        UnifiedSourceRow(
                            item = item,
                            priorityIndex = index + 1,
                            health = healthMap[item.key],
                            isTesting = testingSourceKey == item.key,
                            isExpanded = isExpanded,
                            shape = segmentedRowShape(index, sources.size),
                            onExpandToggle = {
                                expandedSourceKey = if (isExpanded) null else item.key
                            },
                            onToggle = { enabled -> extensionManager.setSourceEnabled(item, enabled) },
                            onTest = {
                                if (testingSourceKey != null) return@UnifiedSourceRow
                                testingSourceKey = item.key
                                statusMessage = null
                                coroutineScope.launch {
                                    val res = extensionManager.testSource(item)
                                    testingSourceKey = null
                                    res.onSuccess { msg ->
                                        isError = false
                                        statusMessage = msg
                                    }.onFailure { err ->
                                        isError = true
                                        statusMessage = "${item.name}: ${err.message ?: "Test failed"}"
                                    }
                                }
                            },
                            onOpenSettings = item.extension?.takeIf {
                                it.manifest.settings.isNotEmpty() || it.manifest.qualityOptions.isNotEmpty()
                            }?.let { ext -> { editingExtension = ext } },
                            onRemove = {
                                if (expandedSourceKey == item.key) expandedSourceKey = null
                                extensionManager.removeSource(item)
                            }
                        )
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(12.dp))
    }

    if (showReorderSheet && sources.size > 1) {
        SourcesReorderBottomSheet(
            sources = sources,
            onSaveOrder = { orderedKeys ->
                extensionManager.setSourceOrder(orderedKeys)
            },
            onDismiss = { showReorderSheet = false }
        )
    }

    val registryEntries = loadedRegistryEntries
    if (registryEntries != null) {
        MornyeRegistryBottomSheet(
            title = loadedRegistryTitle ?: "Available Extensions",
            initialEntries = registryEntries,
            extensionManager = extensionManager,
            installedVersions = sources
                .filter { it.kind == UnifiedSourceKind.EXTENSION }
                .associate { it.id to it.version },
            onDismiss = {
                loadedRegistryEntries = null
                loadedRegistryTitle = null
            },
            onInstalled = { ext ->
                isError = false
                statusMessage = "Installed ${ext.manifest.displayName} (v${ext.manifest.version})"
            }
        )
    }

    editingExtension?.let { ext ->
        ExtensionSettingsDialog(
            ext = ext,
            extensionManager = extensionManager,
            extensionStore = extensionStore,
            jsRuntime = jsRuntime,
            onDismiss = { editingExtension = null }
        )
    }
}

@Composable
private fun SourcesReorderBottomSheet(
    sources: List<UnifiedSourceItem>,
    onSaveOrder: (List<String>) -> Unit,
    onDismiss: () -> Unit
) {
    val view = LocalView.current
    val appHapticsConfig = LocalAppHapticsConfig.current
    var localList by remember(sources) { mutableStateOf(sources) }
    val listState = rememberLazyListState()
    val reorderableState = rememberReorderableLazyListState(
        lazyListState = listState,
        onMove = { from, to ->
            localList = localList.toMutableList().apply {
                add(to.index, removeAt(from.index))
            }
            performAppCompatHapticFeedback(
                view,
                appHapticsConfig,
                HapticFeedbackConstants.SEGMENT_FREQUENT_TICK
            )
        }
    )

    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
    )
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    SmoothModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        val smoothDismiss = LocalSmoothDismiss.current
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = navBottom + 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Source Priority",
                        style = MaterialTheme.typography.headlineSmall,
                        fontFamily = GoogleSansRounded,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "Drag handles to reorder. Enabled sources are tried from top to bottom.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Button(
                    onClick = {
                        onSaveOrder(localList.map { it.key })
                        smoothDismiss { onDismiss() }
                    },
                    shape = RoundedCornerShape(999.dp),
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp)
                ) {
                    Text("Save", fontFamily = GoogleSansRounded, fontWeight = FontWeight.SemiBold)
                }
            }

            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 440.dp),
                contentPadding = PaddingValues(vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                itemsIndexed(localList, key = { _, item -> item.key }) { index, item ->
                    ReorderableItem(reorderableState, key = item.key) { isDragging ->
                        LaunchedEffect(isDragging) {
                            if (isDragging) {
                                performAppCompatHapticFeedback(
                                    view,
                                    appHapticsConfig,
                                    HapticFeedbackConstants.GESTURE_START
                                )
                            }
                        }

                        val rowShape = if (isDragging) {
                            RoundedCornerShape(18.dp)
                        } else {
                            segmentedRowShape(index, localList.size)
                        }

                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = rowShape,
                            color = if (isDragging) {
                                MaterialTheme.colorScheme.surfaceContainerHighest
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                            shadowElevation = if (isDragging) 6.dp else 0.dp
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(28.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (index == 0) MaterialTheme.colorScheme.primaryContainer
                                            else MaterialTheme.colorScheme.surfaceContainerHighest
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "${index + 1}",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontFamily = GoogleSansRounded,
                                        fontWeight = FontWeight.Bold,
                                        color = if (index == 0) MaterialTheme.colorScheme.onPrimaryContainer
                                        else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }

                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.name,
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontFamily = GoogleSansRounded,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (item.enabled) {
                                            MaterialTheme.colorScheme.onSurface
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val kindLabel = if (item.kind == UnifiedSourceKind.EXTENSION) "Extension" else "Add-on"
                                    Text(
                                        text = if (item.enabled) kindLabel else "$kindLabel • Disabled",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1
                                    )
                                }

                                Icon(
                                    painter = painterResource(R.drawable.rounded_drag_indicator_24),
                                    contentDescription = "Drag to reorder",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier
                                        .draggableHandle()
                                        .padding(6.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionHeaderRow(
    title: String,
    trailing: String? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary
        )
        if (!trailing.isNullOrBlank()) {
            Text(
                text = trailing,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun SourceMonogram(
    label: String,
    containerColor: Color,
    contentColor: Color
) {
    val initial = remember(label) {
        label.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "S"
    }
    Box(
        modifier = Modifier
            .size(38.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(containerColor),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = initial,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = contentColor
        )
    }
}

private fun segmentedRowShape(index: Int, total: Int): RoundedCornerShape = when {
    total <= 1 -> RoundedCornerShape(22.dp)
    index == 0 -> RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp, bottomStart = 4.dp, bottomEnd = 4.dp)
    index == total - 1 -> RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp, bottomStart = 22.dp, bottomEnd = 22.dp)
    else -> RoundedCornerShape(4.dp)
}

@Composable
private fun UnifiedSourceRow(
    item: UnifiedSourceItem,
    priorityIndex: Int,
    health: SourceHealthSnapshot?,
    isTesting: Boolean,
    isExpanded: Boolean,
    shape: RoundedCornerShape,
    onExpandToggle: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onTest: () -> Unit,
    onOpenSettings: (() -> Unit)?,
    onRemove: () -> Unit
) {
    val containerColor by animateColorAsState(
        targetValue = when {
            isExpanded -> MaterialTheme.colorScheme.surfaceContainerHighest
            item.enabled -> MaterialTheme.colorScheme.surfaceContainerHigh
            else -> MaterialTheme.colorScheme.surfaceContainer
        },
        label = "sourceRowContainerColor"
    )
    val chevronRotation by animateFloatAsState(
        targetValue = if (isExpanded) 180f else 0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "sourceRowChevron"
    )

    val isExtension = item.kind == UnifiedSourceKind.EXTENSION
    val monogramBg = if (!item.enabled) {
        MaterialTheme.colorScheme.surfaceVariant
    } else if (isExtension) {
        MaterialTheme.colorScheme.tertiaryContainer
    } else {
        MaterialTheme.colorScheme.primaryContainer
    }
    val monogramFg = if (!item.enabled) {
        MaterialTheme.colorScheme.onSurfaceVariant
    } else if (isExtension) {
        MaterialTheme.colorScheme.onTertiaryContainer
    } else {
        MaterialTheme.colorScheme.onPrimaryContainer
    }

    val hasHealthIssue = health != null && (health.isCircuitOpen() || health.lastError != null)
    val conciseMeta = remember(priorityIndex, isExtension, item.version, health) {
        val kindLabel = if (isExtension) "Extension" else "Add-on"
        val healthSuffix = when {
            health == null -> null
            health.isCircuitOpen() -> "Paused (errors)"
            health.lastError != null -> "Error"
            health.lastLatencyMs != null -> "${health.lastLatencyMs} ms"
            else -> null
        }
        listOfNotNull("#$priorityIndex", kindLabel, "v${item.version}", healthSuffix).joinToString(" • ")
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
            ),
        shape = shape,
        color = containerColor
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onExpandToggle)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                SourceMonogram(
                    label = item.name,
                    containerColor = monogramBg,
                    contentColor = monogramFg
                )

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = item.name,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = if (item.enabled) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (health != null && (hasHealthIssue || health.lastLatencyMs != null)) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (hasHealthIssue) MaterialTheme.colorScheme.error
                                        else MaterialTheme.colorScheme.primary
                                    )
                            )
                        }
                    }

                    Text(
                        text = conciseMeta,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (hasHealthIssue) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = if (isExpanded) "Collapse actions" else "Expand actions",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .size(20.dp)
                        .rotate(chevronRotation)
                )

                Switch(
                    checked = item.enabled,
                    onCheckedChange = onToggle,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                        checkedTrackColor = MaterialTheme.colorScheme.primary
                    )
                )
            }

            AnimatedVisibility(
                visible = isExpanded,
                enter = expandVertically(
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMediumLow
                    )
                ) + fadeIn(),
                exit = shrinkVertically(
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMedium
                    )
                ) + fadeOut()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 14.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                    )

                    if (item.subtitle.isNotBlank()) {
                        Text(
                            text = item.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    if (item.capabilities.isNotEmpty()) {
                        Text(
                            text = item.capabilities.joinToString(" • "),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    if (health != null && (health.isCircuitOpen() || health.lastError != null)) {
                        Text(
                            text = if (health.isCircuitOpen()) {
                                "Temporarily skipped after errors • Tap Test to retry"
                            } else {
                                "Last error: ${health.lastError}"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilledTonalButton(
                            onClick = onTest,
                            enabled = !isTesting,
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            if (isTesting) {
                                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Test", maxLines = 1)
                        }

                        if (onOpenSettings != null) {
                            Spacer(modifier = Modifier.width(4.dp))
                            IconButton(
                                onClick = onOpenSettings,
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Settings,
                                    contentDescription = "Extension settings",
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }

                        Spacer(modifier = Modifier.width(4.dp))
                        IconButton(
                            onClick = onRemove,
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_lab_delete),
                                contentDescription = "Remove source",
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MornyeRegistryBottomSheet(
    title: String,
    initialEntries: List<MornyeRegistryEntry>,
    extensionManager: MornyeExtensionManager,
    installedVersions: Map<String, String>,
    onDismiss: () -> Unit,
    onInstalled: (InstalledMornyeExtension) -> Unit
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
    )
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val coroutineScope = rememberCoroutineScope()
    val entries = initialEntries
    var searchQuery by remember { mutableStateOf("") }
    var installingId by remember { mutableStateOf<String?>(null) }
    var installError by remember { mutableStateOf<String?>(null) }
    var installSuccess by remember { mutableStateOf<String?>(null) }

    val filtered = remember(entries, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isBlank()) entries
        else entries.filter {
            it.displayName.lowercase().contains(q) ||
                it.name.lowercase().contains(q) ||
                it.description.lowercase().contains(q) ||
                it.tags.any { t -> t.lowercase().contains(q) }
        }
    }

    SmoothModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = navBottom + 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                fontFamily = GoogleSansRounded,
                fontWeight = FontWeight.Bold
            )
            TextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Search extensions…") },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent
                ),
                modifier = Modifier.fillMaxWidth()
            )

            installError?.let { err ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }
            installSuccess?.let { msg ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }

            when {
                filtered.isEmpty() -> {
                    Text(
                        text = "No matching extensions found.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(12.dp)
                    )
                }
                else -> {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 420.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(bottom = 12.dp)
                    ) {
                        items(filtered, key = { it.id }) { entry ->
                            val installedVer = installedVersions[entry.name]
                            val isInstalled = installedVer != null
                            val hasUpdate = installedVer != null && installedVer != entry.version
                            val isInstalling = installingId == entry.id
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(14.dp),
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
                                                text = entry.displayName,
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                            Surface(
                                                shape = RoundedCornerShape(999.dp),
                                                color = MaterialTheme.colorScheme.secondaryContainer
                                            ) {
                                                Text(
                                                    text = "v${entry.version}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                )
                                            }
                                        }
                                        if (entry.description.isNotBlank()) {
                                            Text(
                                                text = entry.description,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        if (entry.tags.isNotEmpty()) {
                                            Text(
                                                text = entry.tags.joinToString(" • "),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }

                                    FilledTonalButton(
                                        onClick = {
                                            if (installingId != null) return@FilledTonalButton
                                            installingId = entry.id
                                            installError = null
                                            installSuccess = null
                                            coroutineScope.launch {
                                                val res = extensionManager.installFromUrl(
                                                    url = entry.downloadUrl,
                                                    expectedSha256 = entry.sha256
                                                )
                                                installingId = null
                                                res.onSuccess { ext ->
                                                    onInstalled(ext)
                                                    installSuccess = "Installed ${ext.manifest.displayName} (v${ext.manifest.version})"
                                                }.onFailure { err ->
                                                    installError = err.message ?: "Install failed"
                                                }
                                            }
                                        },
                                        enabled = installingId == null,
                                        shape = RoundedCornerShape(14.dp)
                                    ) {
                                        if (isInstalling) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(16.dp),
                                                strokeWidth = 2.dp
                                            )
                                        } else {
                                            Text(
                                                when {
                                                    hasUpdate -> "Update"
                                                    isInstalled -> "Reinstall"
                                                    else -> "Install"
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExtensionSettingsDialog(
    ext: InstalledMornyeExtension,
    extensionManager: MornyeExtensionManager,
    extensionStore: MornyeExtensionStore,
    jsRuntime: MornyeJsRuntime,
    onDismiss: () -> Unit
) {
    val coroutineScope = rememberCoroutineScope()
    val initialSettings = remember(ext.id) { extensionStore.getExtensionSettings(ext.id) }
    val values = remember(ext.id) {
        mutableStateMapOf<String, String>().apply {
            initialSettings.forEach { (k, v) ->
                if (v != null) put(k, v.toString())
            }
        }
    }
    var selectedQuality by remember(ext.id) { mutableStateOf(ext.selectedQualityId ?: ext.manifest.qualityOptions.firstOrNull()?.id) }
    var runningActionKey by remember { mutableStateOf<String?>(null) }
    var actionFeedback by remember { mutableStateOf<Pair<Boolean, String>?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "${ext.manifest.displayName} Settings",
                style = MaterialTheme.typography.titleLarge
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (ext.manifest.qualityOptions.isNotEmpty()) {
                    Text(
                        text = "Preferred Quality",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                    ext.manifest.qualityOptions.forEach { q ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = selectedQuality == q.id,
                                onClick = { selectedQuality = q.id }
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(q.label, style = MaterialTheme.typography.bodyMedium)
                                q.description?.let {
                                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }

                ext.manifest.settings.forEach { def ->
                    when (def.type) {
                        ExtensionSettingType.BOOLEAN -> {
                            val checked = values[def.key]?.toBooleanStrictOrNull() ?: false
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(def.label, style = MaterialTheme.typography.bodyMedium)
                                    def.description?.let {
                                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                                Switch(
                                    checked = checked,
                                    onCheckedChange = { values[def.key] = it.toString() }
                                )
                            }
                        }
                        ExtensionSettingType.SELECT -> {
                            Text(def.label, style = MaterialTheme.typography.labelMedium)
                            val currentVal = values[def.key] ?: def.defaultValue
                            def.options.forEach { opt ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    RadioButton(
                                        selected = currentVal == opt.value,
                                        onClick = { values[def.key] = opt.value }
                                    )
                                    Text(opt.label, style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        }
                        ExtensionSettingType.BUTTON -> {
                            val actionName = def.action
                            if (!actionName.isNullOrBlank()) {
                                val isActionRunning = runningActionKey == def.key
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    FilledTonalButton(
                                        onClick = {
                                            if (runningActionKey != null) return@FilledTonalButton
                                            runningActionKey = def.key
                                            actionFeedback = null
                                            coroutineScope.launch {
                                                val res = extensionManager.runExtensionAction(ext, actionName)
                                                runningActionKey = null
                                                actionFeedback = if (res.success) {
                                                    true to (res.message ?: "${def.label} completed")
                                                } else {
                                                    false to (res.error ?: "${def.label} failed")
                                                }
                                            }
                                        },
                                        enabled = runningActionKey == null,
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        if (isActionRunning) {
                                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                            Spacer(modifier = Modifier.width(8.dp))
                                        } else {
                                            Icon(
                                                imageVector = Icons.Rounded.PlayArrow,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                        }
                                        Text(def.label)
                                    }
                                    def.description?.let {
                                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                        ExtensionSettingType.STRING, ExtensionSettingType.NUMBER -> {
                            Text(def.label, style = MaterialTheme.typography.labelMedium)
                            TextField(
                                value = values[def.key].orEmpty(),
                                onValueChange = { values[def.key] = it },
                                placeholder = { def.description?.let { Text(it) } },
                                singleLine = true,
                                visualTransformation = if (def.secret) PasswordVisualTransformation() else VisualTransformation.None,
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = if (def.type == ExtensionSettingType.NUMBER) KeyboardType.Number else KeyboardType.Text
                                ),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }

                actionFeedback?.let { (ok, msg) ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (ok) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (ok) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val typedMap = buildMap<String, Any?> {
                        values.forEach { (k, v) ->
                            val def = ext.manifest.settings.firstOrNull { it.key == k }
                            put(
                                k,
                                when (def?.type) {
                                    ExtensionSettingType.BOOLEAN -> v.toBooleanStrictOrNull() ?: false
                                    ExtensionSettingType.NUMBER -> v.toLongOrNull() ?: v.toDoubleOrNull() ?: 0
                                    else -> v
                                }
                            )
                        }
                    }
                    extensionStore.saveExtensionSettings(ext.id, typedMap)
                    extensionStore.setSelectedQuality(ext.id, selectedQuality)
                    coroutineScope.launch {
                        jsRuntime.initializeExtension(ext, typedMap)
                    }
                    onDismiss()
                }
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
