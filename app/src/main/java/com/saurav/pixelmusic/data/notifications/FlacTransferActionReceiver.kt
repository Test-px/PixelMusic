package com.saurav.pixelmusic.data.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Handles interactive Pause / Resume / Cancel / Retry action buttons directly from Android's
 * notification panel for active or queued FLAC transfers.
 */
class FlacTransferActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val transferId = intent.getStringExtra(EXTRA_TRANSFER_ID) ?: return
        when (intent.action) {
            ACTION_PAUSE -> NotificationTransferHub.pause(transferId)
            ACTION_RESUME -> NotificationTransferHub.resume(transferId)
            ACTION_CANCEL -> NotificationTransferHub.cancel(transferId)
            ACTION_RETRY -> NotificationTransferHub.retry(transferId)
        }
    }

    companion object {
        const val EXTRA_TRANSFER_ID = "extra_transfer_id"
        const val ACTION_PAUSE = "com.saurav.pixelmusic.action.FLAC_TRANSFER_PAUSE"
        const val ACTION_RESUME = "com.saurav.pixelmusic.action.FLAC_TRANSFER_RESUME"
        const val ACTION_CANCEL = "com.saurav.pixelmusic.action.FLAC_TRANSFER_CANCEL"
        const val ACTION_RETRY = "com.saurav.pixelmusic.action.FLAC_TRANSFER_RETRY"
    }
}
