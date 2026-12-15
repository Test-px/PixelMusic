package com.saurav.pixelmusic.data.backup

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import com.saurav.pixelmusic.data.backup.format.BackupReader
import com.saurav.pixelmusic.data.backup.model.BackupSection
import com.saurav.pixelmusic.data.preferences.UserPreferencesRepository
import com.saurav.pixelmusic.presentation.components.SourceSyncBeacon
import com.saurav.pixelmusic.presentation.components.SyncSourceType
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import java.io.FileInputStream
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

data class AutoBackupCandidate(
    val uri: Uri,
    val displayName: String,
    val locationLabel: String,
    val lastModifiedMs: Long,
    val sizeBytes: Long,
    val sectionCount: Int,
    val appVersion: String
)

data class AutoBackupStatus(
    val enabled: Boolean = true,
    val isRunning: Boolean = false,
    val treeUri: String? = null,
    val locationLabel: String = AutoBackupManager.DEFAULT_LOCATION_LABEL,
    val lastBackupTimeMs: Long = 0L,
    val lastBackupSizeBytes: Long = 0L,
    val lastError: String? = null
)

/**
 * Maintains a persistent, crash-safe automatic backup file (`pixelmusic_auto_backup.pxpl`)
 * in a public folder (`Documents/PixelMusic/` by default, or a user-chosen SAF folder)
 * that survives app uninstall. Automatically updates whenever app settings change (debounced)
 * and discovers existing backups during first-run setup.
 */
@Singleton
class AutoBackupManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val backupManager: BackupManager,
    private val backupReader: BackupReader,
    private val userPreferencesRepository: UserPreferencesRepository
) {
    companion object {
        private const val TAG = "AutoBackupManager"
        const val HIDDEN_BACKUP_DIRNAME = ".PixelMusic"
        const val HIDDEN_AUTO_BACKUP_FILENAME = ".pixelmusic_auto_backup.pxpl"
        const val AUTO_BACKUP_FILENAME = "pixelmusic_auto_backup.pxpl"
        const val BACKUP_SUBDIR = "PixelMusic"
        const val DEFAULT_LOCATION_LABEL = "Hidden storage (.PixelMusic)"
        private const val SETTINGS_DEBOUNCE_MS = 10_000L
        private const val STARTUP_INITIAL_CHECK_DELAY_MS = 4_500L

        private fun hasDirectExternalStorageAccess(): Boolean {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Environment.isExternalStorageManager()
            } else {
                true
            }
        }

        private fun hiddenBackupDir(): File =
            File(Environment.getExternalStorageDirectory(), HIDDEN_BACKUP_DIRNAME)

        private fun hiddenBackupFile(): File =
            File(hiddenBackupDir(), HIDDEN_AUTO_BACKUP_FILENAME)

        fun buildInitialDocumentsTreeUri(): Uri? {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                runCatching {
                    DocumentsContract.buildDocumentUri(
                        "com.android.externalstorage.documents",
                        "primary:Documents/$BACKUP_SUBDIR"
                    )
                }.getOrNull()
            } else {
                null
            }
        }

        fun formatTreeLocationLabel(treeUriString: String?): String {
            if (treeUriString.isNullOrBlank()) return DEFAULT_LOCATION_LABEL
            return runCatching {
                val uri = Uri.parse(treeUriString)
                val docId = DocumentsContract.getTreeDocumentId(uri)
                val cleanPath = docId.substringAfter(':', docId).trim('/')
                cleanPath.ifBlank { DEFAULT_LOCATION_LABEL }
            }.getOrDefault(DEFAULT_LOCATION_LABEL)
        }
    }

    private val isObserving = AtomicBoolean(false)
    private val isRestoreInProgress = AtomicBoolean(false)
    private val writeMutex = Mutex()
    private val _isRunning = MutableStateFlow(false)
    private var appScope: CoroutineScope? = null

    val statusFlow: Flow<AutoBackupStatus> = combine(
        combine(
            userPreferencesRepository.autoBackupEnabledFlow,
            _isRunning,
            userPreferencesRepository.autoBackupTreeUriFlow
        ) { enabled, running, treeUri ->
            Triple(enabled, running, treeUri)
        },
        combine(
            userPreferencesRepository.autoBackupLastTimeMsFlow,
            userPreferencesRepository.autoBackupLastSizeBytesFlow,
            userPreferencesRepository.autoBackupLastErrorFlow
        ) { lastTime, lastSize, lastError ->
            Triple(lastTime, lastSize, lastError)
        }
    ) { (enabled, running, treeUri), (lastTime, lastSize, lastError) ->
        AutoBackupStatus(
            enabled = enabled,
            isRunning = running,
            treeUri = treeUri,
            locationLabel = formatTreeLocationLabel(treeUri),
            lastBackupTimeMs = lastTime,
            lastBackupSizeBytes = lastSize,
            lastError = lastError
        )
    }

    fun setRestoreInProgress(inProgress: Boolean) {
        isRestoreInProgress.set(inProgress)
    }

    @OptIn(FlowPreview::class)
    fun startObserving(scope: CoroutineScope) {
        appScope = scope
        if (!isObserving.compareAndSet(false, true)) return

        // Watch all user settings changes and debounce automatic backup writes
        scope.launch(Dispatchers.IO) {
            userPreferencesRepository.settingsChangeFingerprintFlow
                .drop(1)
                .debounce(SETTINGS_DEBOUNCE_MS)
                .collect {
                    if (shouldRunAutomaticBackup()) {
                        runAutoBackupNow()
                    }
                }
        }

        // Ensure an initial persistent backup exists soon after app start once setup is complete
        scope.launch(Dispatchers.IO) {
            delay(STARTUP_INITIAL_CHECK_DELAY_MS)
            val lastTime = runCatching { userPreferencesRepository.autoBackupLastTimeMsFlow.first() }.getOrDefault(0L)
            if (lastTime == 0L && shouldRunAutomaticBackup()) {
                runAutoBackupNow()
            }
        }
    }

    fun scheduleInitialBackupIfNeeded() {
        val scope = appScope ?: return
        scope.launch(Dispatchers.IO) {
            delay(2_000L)
            if (shouldRunAutomaticBackup()) {
                runAutoBackupNow()
            }
        }
    }

    private suspend fun shouldRunAutomaticBackup(): Boolean {
        if (isRestoreInProgress.get()) return false
        val enabled = runCatching { userPreferencesRepository.autoBackupEnabledFlow.first() }.getOrDefault(true)
        if (!enabled) return false
        return runCatching { userPreferencesRepository.initialSetupDoneFlow.first() }.getOrDefault(false)
    }

    suspend fun setCustomBackupFolder(treeUri: Uri): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            runCatching {
                context.contentResolver.takePersistableUriPermission(treeUri, flags)
            }
            userPreferencesRepository.setAutoBackupTreeUri(treeUri.toString())
        }
    }

    suspend fun resetBackupFolderToDefault() = withContext(Dispatchers.IO) {
        userPreferencesRepository.setAutoBackupTreeUri(null)
    }

    /**
     * Writes a fresh crash-safe snapshot of all backup sections to the persistent auto-backup file.
     */
    suspend fun runAutoBackupNow(): Result<Unit> = withContext(Dispatchers.IO) {
        if (isRestoreInProgress.get()) {
            return@withContext Result.failure(IllegalStateException("Restore is currently in progress"))
        }
        writeMutex.withLock {
            _isRunning.value = true
            val tempFile = File(context.cacheDir, "pixelmusic_auto_backup_tmp.pxpl")
            try {
                if (tempFile.exists()) tempFile.delete()
                val tempUri = Uri.fromFile(tempFile)
                backupManager.export(
                    uri = tempUri,
                    sections = BackupSection.defaultSelection,
                    onProgress = {}
                ).getOrThrow()

                val sizeBytes = tempFile.length()
                if (sizeBytes <= 0L) {
                    error("Generated backup file was empty")
                }

                writeTempFileToPersistentDestination(tempFile).getOrThrow()

                val now = System.currentTimeMillis()
                userPreferencesRepository.recordAutoBackupResult(
                    timestampMs = now,
                    sizeBytes = sizeBytes,
                    error = null
                )
                SourceSyncBeacon.emit(
                    source = SyncSourceType.BACKUP,
                    title = "Backup updated",
                    isUpload = true
                )
                Timber.tag(TAG).i("Auto-backup updated successfully (%d bytes)", sizeBytes)
                Result.success(Unit)
            } catch (e: Throwable) {
                Timber.tag(TAG).w(e, "Auto-backup failed")
                val msg = e.localizedMessage?.takeIf { it.isNotBlank() } ?: "Could not write auto-backup file"
                runCatching {
                    userPreferencesRepository.recordAutoBackupResult(
                        timestampMs = 0L,
                        sizeBytes = 0L,
                        error = msg
                    )
                }
                Result.failure(e)
            } finally {
                runCatching { if (tempFile.exists()) tempFile.delete() }
                _isRunning.value = false
            }
        }
    }

    /**
     * Searches persistent locations (custom SAF folder, MediaStore Documents/PixelMusic,
     * MediaStore Download/PixelMusic, and direct storage paths) for an existing PixelMusic backup.
     */
    suspend fun findExistingBackup(): AutoBackupCandidate? = withContext(Dispatchers.IO) {
        // 1. Hidden persistent auto-backup (.PixelMusic/.pixelmusic_auto_backup.pxpl)
        val hiddenFile = hiddenBackupFile()
        if (hiddenFile.exists() && hiddenFile.canRead() && hiddenFile.length() > 0L) {
            val candidate = inspectCandidateUri(
                uri = Uri.fromFile(hiddenFile),
                displayName = "Automatic Backup",
                locationLabel = DEFAULT_LOCATION_LABEL,
                lastModifiedMs = hiddenFile.lastModified(),
                sizeBytes = hiddenFile.length()
            )
            if (candidate != null) return@withContext candidate
        }

        // 2. Legacy direct filesystem locations (Documents/PixelMusic & Downloads/PixelMusic)
        val directDirs = listOf(
            File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS), BACKUP_SUBDIR) to "Documents/$BACKUP_SUBDIR",
            File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), BACKUP_SUBDIR) to "Downloads/$BACKUP_SUBDIR"
        )
        for ((dir, label) in directDirs) {
            val candidateFile = findNewestPxplFileInDir(dir) ?: continue
            val uri = Uri.fromFile(candidateFile)
            val candidate = inspectCandidateUri(
                uri = uri,
                displayName = candidateFile.name,
                locationLabel = label,
                lastModifiedMs = candidateFile.lastModified(),
                sizeBytes = candidateFile.length()
            )
            if (candidate != null) return@withContext candidate
        }

        // 3. MediaStore fallback (Android 10+ when direct access wasn't granted yet)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val fromMediaStore = findBackupInMediaStore()
            if (fromMediaStore != null) return@withContext fromMediaStore
        }

        null
    }

    /**
     * Persists access to a user-selected SAF folder (e.g. Documents/PixelMusic after a reinstall
     * on Android 11+) and scans it for an existing PixelMusic backup file.
     */
    suspend fun scanTreeForBackup(treeUri: Uri): AutoBackupCandidate? = withContext(Dispatchers.IO) {
        setCustomBackupFolder(treeUri)
        findBackupInTree(treeUri)
    }

    private fun writeTempFileToPersistentDestination(tempFile: File): Result<Unit> = runCatching {
        if (hasDirectExternalStorageAccess()) {
            val hiddenDir = hiddenBackupDir()
            if (hiddenDir.exists() || hiddenDir.mkdirs()) {
                // Keep media scanners out of the hidden backup directory
                val noMedia = File(hiddenDir, ".nomedia")
                if (!noMedia.exists()) {
                    runCatching { noMedia.createNewFile() }
                }
                val destFile = File(hiddenDir, HIDDEN_AUTO_BACKUP_FILENAME)
                val stagingFile = File(hiddenDir, "$HIDDEN_AUTO_BACKUP_FILENAME.tmp")
                tempFile.copyTo(stagingFile, overwrite = true)
                if (!stagingFile.renameTo(destFile)) {
                    tempFile.copyTo(destFile, overwrite = true)
                    runCatching { stagingFile.delete() }
                }
                return@runCatching
            }
        }

        // Fallback when All Files Access isn't granted yet
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            writeToMediaStoreDocuments(tempFile)
        } else {
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS),
                BACKUP_SUBDIR
            )
            if (!dir.exists() && !dir.mkdirs()) {
                error("Could not create backup folder")
            }
            val destFile = File(dir, AUTO_BACKUP_FILENAME)
            tempFile.copyTo(destFile, overwrite = true)
        }
    }

    private fun writeToSafTree(treeUri: Uri, tempFile: File) {
        val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocId)
        val existingDocUri = findChildDocumentUri(treeUri, AUTO_BACKUP_FILENAME)
        val targetUri = existingDocUri ?: DocumentsContract.createDocument(
            context.contentResolver,
            parentDocUri,
            "application/octet-stream",
            AUTO_BACKUP_FILENAME
        ) ?: error("Could not create $AUTO_BACKUP_FILENAME in selected folder")

        copyFileToUri(tempFile, targetUri)
    }

    private fun writeToMediaStoreDocuments(tempFile: File) {
        val collection = MediaStore.Files.getContentUri("external")
        val relativePath = "${Environment.DIRECTORY_DOCUMENTS}/$BACKUP_SUBDIR/"

        val existingUri = queryOwnMediaStoreAutoBackupUri(collection, relativePath)
        if (existingUri != null) {
            val overwriteOk = runCatching { copyFileToUri(tempFile, existingUri) }.isSuccess
            if (overwriteOk) return
            // If existing entry cannot be overwritten (e.g. stale UID), delete if possible or insert fresh
            runCatching { context.contentResolver.delete(existingUri, null, null) }
        }

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, AUTO_BACKUP_FILENAME)
            put(MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream")
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        }
        val insertedUri = context.contentResolver.insert(collection, values)
            ?: error("Could not create $relativePath$AUTO_BACKUP_FILENAME in MediaStore")

        try {
            copyFileToUri(tempFile, insertedUri)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val doneValues = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                context.contentResolver.update(insertedUri, doneValues, null, null)
            }
        } catch (e: Throwable) {
            runCatching { context.contentResolver.delete(insertedUri, null, null) }
            throw e
        }
    }

    private fun queryOwnMediaStoreAutoBackupUri(collection: Uri, relativePath: String): Uri? {
        val projection = arrayOf(MediaStore.MediaColumns._ID)
        val selection = "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?"
        val selectionArgs = arrayOf(AUTO_BACKUP_FILENAME, "${relativePath.trimEnd('/')}%")
        return runCatching {
            context.contentResolver.query(
                collection,
                projection,
                selection,
                selectionArgs,
                "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val id = cursor.getLong(0)
                    ContentUris.withAppendedId(collection, id)
                } else {
                    null
                }
            }
        }.getOrNull()
    }

    private fun copyFileToUri(sourceFile: File, destUri: Uri) {
        val out = runCatching {
            context.contentResolver.openOutputStream(destUri, "wt")
        }.getOrNull() ?: context.contentResolver.openOutputStream(destUri)
            ?: error("Unable to open backup output stream")
        out.use { output ->
            FileInputStream(sourceFile).use { input ->
                input.copyTo(output)
            }
            output.flush()
        }
    }

    private suspend fun findBackupInMediaStore(): AutoBackupCandidate? {
        val collection = MediaStore.Files.getContentUri("external")
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.RELATIVE_PATH,
            MediaStore.MediaColumns.DATE_MODIFIED,
            MediaStore.MediaColumns.SIZE
        )
        val selection = "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ? AND (${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ? OR ${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?)"
        val selectionArgs = arrayOf(
            "%.pxpl",
            "${Environment.DIRECTORY_DOCUMENTS}/$BACKUP_SUBDIR%",
            "${Environment.DIRECTORY_DOWNLOADS}/$BACKUP_SUBDIR%"
        )

        val candidates = mutableListOf<Triple<Uri, String, Triple<String, Long, Long>>>()
        runCatching {
            context.contentResolver.query(
                collection,
                projection,
                selection,
                selectionArgs,
                "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val nameIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val pathIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.RELATIVE_PATH)
                val modIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
                val sizeIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idIdx)
                    val name = cursor.getString(nameIdx) ?: continue
                    val relPath = cursor.getString(pathIdx)?.trimEnd('/') ?: DEFAULT_LOCATION_LABEL
                    val modMs = cursor.getLong(modIdx) * 1000L
                    val size = cursor.getLong(sizeIdx)
                    if (size <= 0L) continue
                    val uri = ContentUris.withAppendedId(collection, id)
                    candidates.add(Triple(uri, name, Triple(relPath, modMs, size)))
                }
            }
        }

        // Prefer pixelmusic_auto_backup.pxpl first, then newest .pxpl
        val ordered = candidates.sortedByDescending { (_, name, meta) ->
            val isAuto = if (name.equals(AUTO_BACKUP_FILENAME, ignoreCase = true)) 1L else 0L
            (isAuto shl 50) + (meta.second / 1000L)
        }
        for ((uri, name, meta) in ordered) {
            val inspected = inspectCandidateUri(
                uri = uri,
                displayName = name,
                locationLabel = meta.first,
                lastModifiedMs = meta.second,
                sizeBytes = meta.third
            )
            if (inspected != null) return inspected
        }
        return null
    }

    private suspend fun findBackupInTree(treeUri: Uri): AutoBackupCandidate? {
        val locationLabel = formatTreeLocationLabel(treeUri.toString())
        val childrenUri = runCatching {
            DocumentsContract.buildChildDocumentsUriUsingTree(
                treeUri,
                DocumentsContract.getTreeDocumentId(treeUri)
            )
        }.getOrNull() ?: return null

        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_SIZE
        )

        val entries = mutableListOf<Triple<Uri, String, Pair<Long, Long>>>()
        runCatching {
            context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val modIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                while (cursor.moveToNext()) {
                    if (idIdx < 0 || nameIdx < 0) continue
                    val docId = cursor.getString(idIdx) ?: continue
                    val name = cursor.getString(nameIdx) ?: continue
                    if (!name.endsWith(".pxpl", ignoreCase = true)) continue
                    val modMs = if (modIdx >= 0) cursor.getLong(modIdx) else 0L
                    val size = if (sizeIdx >= 0) cursor.getLong(sizeIdx) else 0L
                    val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                    entries.add(Triple(docUri, name, modMs to size))
                }
            }
        }

        val ordered = entries.sortedByDescending { (_, name, meta) ->
            val isAuto = if (name.equals(AUTO_BACKUP_FILENAME, ignoreCase = true)) 1L else 0L
            (isAuto shl 50) + (meta.first / 1000L)
        }
        for ((docUri, name, meta) in ordered) {
            val inspected = inspectCandidateUri(
                uri = docUri,
                displayName = name,
                locationLabel = locationLabel,
                lastModifiedMs = meta.first,
                sizeBytes = meta.second
            )
            if (inspected != null) return inspected
        }
        return null
    }

    private fun findChildDocumentUri(treeUri: Uri, targetName: String): Uri? {
        val childrenUri = runCatching {
            DocumentsContract.buildChildDocumentsUriUsingTree(
                treeUri,
                DocumentsContract.getTreeDocumentId(treeUri)
            )
        }.getOrNull() ?: return null

        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME
        )
        return runCatching {
            context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                while (cursor.moveToNext()) {
                    if (idIdx < 0 || nameIdx < 0) continue
                    val name = cursor.getString(nameIdx) ?: continue
                    if (name.equals(targetName, ignoreCase = true)) {
                        val docId = cursor.getString(idIdx) ?: continue
                        return@use DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                    }
                }
                null
            }
        }.getOrNull()
    }

    private fun findNewestPxplFileInDir(dir: File): File? {
        if (!dir.exists() || !dir.isDirectory || !dir.canRead()) return null
        val autoFile = File(dir, AUTO_BACKUP_FILENAME)
        if (autoFile.exists() && autoFile.canRead() && autoFile.length() > 0L) {
            return autoFile
        }
        return dir.listFiles { f -> f.isFile && f.canRead() && f.name.endsWith(".pxpl", ignoreCase = true) && f.length() > 0L }
            ?.maxByOrNull { it.lastModified() }
    }

    private suspend fun inspectCandidateUri(
        uri: Uri,
        displayName: String,
        locationLabel: String,
        lastModifiedMs: Long,
        sizeBytes: Long
    ): AutoBackupCandidate? {
        val manifest = backupReader.readManifest(uri).getOrNull() ?: return null
        val timestamp = if (manifest.createdAt > 0L) manifest.createdAt else lastModifiedMs
        return AutoBackupCandidate(
            uri = uri,
            displayName = displayName,
            locationLabel = locationLabel,
            lastModifiedMs = timestamp,
            sizeBytes = sizeBytes,
            sectionCount = manifest.modules.size,
            appVersion = manifest.appVersion
        )
    }
}
