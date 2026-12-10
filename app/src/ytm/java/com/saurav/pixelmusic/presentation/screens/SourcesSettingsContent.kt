package com.saurav.pixelmusic.presentation.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import com.saurav.pixelmusic.data.extension.UnifiedSourceItem
import com.saurav.pixelmusic.data.extension.UnifiedSourceKind
import kotlinx.coroutines.launch

@Composable
fun SourcesSettingsContent(
    extensionManager: MornyeExtensionManager,
    extensionStore: MornyeExtensionStore,
    registryClient: MornyeRegistryClient,
    jsRuntime: MornyeJsRuntime
) {
    val sources by extensionManager.unifiedSourcesFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val coroutineScope = rememberCoroutineScope()

    var urlInput by remember { mutableStateOf("") }
    var isWorking by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }
    var showRegistrySheet by remember { mutableStateOf(false) }
    var editingExtension by remember { mutableStateOf<InstalledMornyeExtension?>(null) }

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
            result.onSuccess { added ->
                urlInput = ""
                isError = false
                val kindLabel = if (added.kind == UnifiedSourceKind.ADDON) "add-on" else "extension"
                statusMessage = "Added ${added.name} (v${added.version}, $kindLabel)"
            }.onFailure { err ->
                isError = true
                statusMessage = err.message?.takeIf { it.isNotBlank() }
                    ?: "Could not add source from that URL"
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
                    text = "Add Source",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Paste an add-on root URL or a direct .sflx extension link, pick an .sflx file from your device, or browse the extension registry. YouTube Music stays the default fallback.",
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
                        Text("https://example.com or https://…/ext.sflx")
                    },
                    singleLine = true,
                    enabled = !isWorking,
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
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilledTonalButton(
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
                        Text("Pick .sflx")
                    }

                    OutlinedButton(
                        onClick = { showRegistrySheet = true },
                        enabled = !isWorking,
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Registry")
                    }

                    Spacer(modifier = Modifier.weight(1f))

                    Button(
                        onClick = { submitUrl() },
                        enabled = urlInput.isNotBlank() && !isWorking,
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        if (isWorking) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Adding…")
                        } else {
                            Text("Add")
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
            text = "Installed Sources (Priority Order)",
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
                    text = "No sources installed yet. Tracks will play and search directly via YouTube Music.",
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
                sources.forEachIndexed { index, item ->
                    val itemShape = when {
                        sources.size == 1 -> RoundedCornerShape(24.dp)
                        index == 0 -> RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp, bottomStart = 4.dp, bottomEnd = 4.dp)
                        index == sources.lastIndex -> RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp, bottomStart = 24.dp, bottomEnd = 24.dp)
                        else -> RoundedCornerShape(4.dp)
                    }
                    UnifiedSourceRow(
                        item = item,
                        shape = itemShape,
                        canMoveUp = index > 0,
                        canMoveDown = index < sources.lastIndex,
                        onMoveUp = { extensionManager.moveSourceUp(item.key) },
                        onMoveDown = { extensionManager.moveSourceDown(item.key) },
                        onToggle = { enabled -> extensionManager.setSourceEnabled(item, enabled) },
                        onOpenSettings = item.extension?.takeIf {
                            it.manifest.settings.isNotEmpty() || it.manifest.qualityOptions.isNotEmpty()
                        }?.let { ext -> { editingExtension = ext } },
                        onRemove = { extensionManager.removeSource(item) }
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
    }

    if (showRegistrySheet) {
        MornyeRegistryBottomSheet(
            registryClient = registryClient,
            extensionManager = extensionManager,
            installedExtensionIds = sources
                .filter { it.kind == UnifiedSourceKind.EXTENSION }
                .map { it.id }
                .toSet(),
            onDismiss = { showRegistrySheet = false },
            onInstalled = { ext ->
                isError = false
                statusMessage = "Installed ${ext.manifest.displayName} (v${ext.manifest.version})"
            }
        )
    }

    editingExtension?.let { ext ->
        ExtensionSettingsDialog(
            ext = ext,
            extensionStore = extensionStore,
            jsRuntime = jsRuntime,
            onDismiss = { editingExtension = null }
        )
    }
}

@Composable
private fun UnifiedSourceRow(
    item: UnifiedSourceItem,
    shape: RoundedCornerShape,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onOpenSettings: (() -> Unit)?,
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
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = if (item.kind == UnifiedSourceKind.EXTENSION) {
                                MaterialTheme.colorScheme.tertiaryContainer
                            } else {
                                MaterialTheme.colorScheme.primaryContainer
                            }
                        ) {
                            Text(
                                text = if (item.kind == UnifiedSourceKind.EXTENSION) "Extension" else "Add-on",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = if (item.kind == UnifiedSourceKind.EXTENSION) {
                                    MaterialTheme.colorScheme.onTertiaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                },
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                        Text(
                            text = item.name,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer
                        ) {
                            Text(
                                text = "v${item.version}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                    }

                    Text(
                        text = item.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    if (item.capabilities.isNotEmpty()) {
                        Text(
                            text = item.capabilities.joinToString(" • "),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Switch(
                    checked = item.enabled,
                    onCheckedChange = onToggle,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                        checkedTrackColor = MaterialTheme.colorScheme.primary
                    )
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Priority #${item.priorityIndex + 1}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = onMoveUp,
                    enabled = canMoveUp,
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowUp,
                        contentDescription = "Move up",
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(
                    onClick = onMoveDown,
                    enabled = canMoveDown,
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = "Move down",
                        modifier = Modifier.size(18.dp)
                    )
                }
                if (onOpenSettings != null) {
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

@Composable
private fun MornyeRegistryBottomSheet(
    registryClient: MornyeRegistryClient,
    extensionManager: MornyeExtensionManager,
    installedExtensionIds: Set<String>,
    onDismiss: () -> Unit,
    onInstalled: (InstalledMornyeExtension) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val coroutineScope = rememberCoroutineScope()
    var entries by remember { mutableStateOf<List<MornyeRegistryEntry>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var searchQuery by remember { mutableStateOf("") }
    var installingId by remember { mutableStateOf<String?>(null) }
    var installError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        isLoading = true
        loadError = null
        registryClient.fetchRegistry()
            .onSuccess { list ->
                entries = list
                isLoading = false
            }
            .onFailure { err ->
                loadError = err.message ?: "Failed to load extension registry"
                isLoading = false
            }
    }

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

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Extension Registry",
                style = MaterialTheme.typography.titleLarge,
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

            when {
                isLoading -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(220.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator()
                    }
                }
                loadError != null -> {
                    Text(
                        text = loadError.orEmpty(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(12.dp)
                    )
                }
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
                            val isInstalled = entry.name in installedExtensionIds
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
                                            coroutineScope.launch {
                                                val res = extensionManager.installFromUrl(
                                                    url = entry.downloadUrl,
                                                    expectedSha256 = entry.sha256
                                                )
                                                installingId = null
                                                res.onSuccess { ext ->
                                                    onInstalled(ext)
                                                    onDismiss()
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
                                            Text(if (isInstalled) "Update" else "Install")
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
                        ExtensionSettingType.BUTTON -> Unit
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
