package com.saurav.pixelmusic.data.notifications

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale

enum class TransferStage {
    PREPARING,
    DOWNLOADING,
    EMBEDDING_LYRICS,
    UPLOADING,
    COMPLETED,
    FAILED
}

data class NotificationTransferItem(
    val id: String,
    val title: String,
    val artist: String,
    val targetLabel: String,
    val formatBadge: String,
    val stage: TransferStage,
    val progress: Float,
    val transferredBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val hasLyricsEmbedded: Boolean = false,
    val errorMessage: String? = null,
    val updatedAtMs: Long = System.currentTimeMillis(),
    val onRetry: (() -> Unit)? = null,
    val onDismiss: (() -> Unit)? = null
) {
    val isOngoing: Boolean
        get() = stage == TransferStage.PREPARING ||
            stage == TransferStage.DOWNLOADING ||
            stage == TransferStage.EMBEDDING_LYRICS ||
            stage == TransferStage.UPLOADING
}

object NotificationTransferHub {
    private val _transfers = MutableStateFlow<List<NotificationTransferItem>>(emptyList())
    val transfers: StateFlow<List<NotificationTransferItem>> = _transfers.asStateFlow()

    private val _hasActiveTransfers = MutableStateFlow(false)
    val hasActiveTransfers: StateFlow<Boolean> = _hasActiveTransfers.asStateFlow()

    fun upsert(item: NotificationTransferItem) {
        _transfers.update { current ->
            val idx = current.indexOfFirst { it.id == item.id }
            val updated = if (idx >= 0) {
                current.toMutableList().apply { this[idx] = item }
            } else {
                listOf(item) + current
            }
            _hasActiveTransfers.value = updated.any { it.isOngoing }
            updated
        }
    }

    fun remove(id: String) {
        _transfers.update { current ->
            val updated = current.filterNot { it.id == id }
            _hasActiveTransfers.value = updated.any { it.isOngoing }
            updated
        }
    }

    fun clearFinished() {
        _transfers.update { current ->
            val updated = current.filter { it.isOngoing }
            _hasActiveTransfers.value = updated.any { it.isOngoing }
            updated
        }
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.0f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
        val gb = mb / 1024.0
        return String.format(Locale.US, "%.2f GB", gb)
    }
}

object NotificationSheetController {
    private val _isOpen = MutableStateFlow(false)
    val isOpen: StateFlow<Boolean> = _isOpen.asStateFlow()

    fun open() {
        _isOpen.value = true
    }

    fun close() {
        _isOpen.value = false
    }

    fun toggle() {
        _isOpen.value = !_isOpen.value
    }
}
