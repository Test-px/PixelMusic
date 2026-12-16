package com.saurav.pixelmusic.data.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.saurav.pixelmusic.MainActivity
import com.saurav.pixelmusic.R
import java.util.concurrent.ConcurrentHashMap

/**
 * Posts real Android status bar & notification shade notifications for FLAC downloads and uploads,
 * including determinate progress, queue status, pause/resume/cancel/retry actions, and deep link
 * into the in-app NotificationTopSheet.
 */
object FlacTransferNotificationManager {
    const val ACTION_OPEN_NOTIFICATIONS = "com.saurav.pixelmusic.ACTION_OPEN_NOTIFICATIONS"
    private const val PROGRESS_CHANNEL_ID = "flac_transfer_progress_channel"
    private const val RESULT_CHANNEL_ID = "flac_transfer_result_channel"
    private const val GROUP_KEY = "com.saurav.pixelmusic.FLAC_TRANSFERS"
    private const val NOTIFICATION_ID_BASE = 6200
    private const val PROGRESS_THROTTLE_MS = 350L

    @Volatile
    private var appContext: Context? = null

    private val lastPostedStage = ConcurrentHashMap<String, TransferStage>()
    private val lastPostedTimeMs = ConcurrentHashMap<String, Long>()

    fun ensureInitialized(context: Context) {
        val app = context.applicationContext
        if (appContext == null) {
            appContext = app
            createChannels(app)
        }
    }

    private fun createChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return

        val progressChannel = NotificationChannel(
            PROGRESS_CHANNEL_ID,
            "FLAC Downloads & Uploads",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Live progress for FLAC downloads and Telegram uploads"
            setShowBadge(false)
            enableVibration(false)
            setSound(null, null)
        }

        val resultChannel = NotificationChannel(
            RESULT_CHANNEL_ID,
            "FLAC Transfer Results",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Completion and error alerts for FLAC transfers"
        }

        nm.createNotificationChannel(progressChannel)
        nm.createNotificationChannel(resultChannel)
    }

    fun update(item: NotificationTransferItem) {
        val ctx = appContext ?: return
        if (!hasNotificationPermission(ctx)) return
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return

        val now = System.currentTimeMillis()
        val prevStage = lastPostedStage[item.id]
        val prevTime = lastPostedTimeMs[item.id] ?: 0L
        val stageChanged = prevStage != item.stage

        // Throttle rapid same-stage progress updates so SystemUI never drops notifications
        if (!stageChanged && item.isActivelyTransferring && (now - prevTime) < PROGRESS_THROTTLE_MS) {
            return
        }
        lastPostedStage[item.id] = item.stage
        lastPostedTimeMs[item.id] = now

        val channelId = if (item.stage == TransferStage.COMPLETED || item.stage == TransferStage.FAILED) {
            RESULT_CHANNEL_ID
        } else {
            PROGRESS_CHANNEL_ID
        }

        val contentTitle = when (item.stage) {
            TransferStage.QUEUED -> "Queued ${item.formatBadge} • ${item.title}"
            TransferStage.PREPARING -> "Preparing ${item.formatBadge} • ${item.title}"
            TransferStage.DOWNLOADING -> "Downloading ${item.formatBadge} • ${item.title}"
            TransferStage.EMBEDDING_LYRICS -> "Embedding lyrics • ${item.title}"
            TransferStage.UPLOADING -> "Uploading to ${item.targetLabel} • ${item.title}"
            TransferStage.PAUSED -> if (item.isAutoPaused) {
                "Network paused • ${item.title}"
            } else {
                "Paused • ${item.title}"
            }
            TransferStage.COMPLETED -> "Saved to ${item.targetLabel} • ${item.title}"
            TransferStage.FAILED -> "Transfer failed • ${item.title}"
        }

        val detailText = buildDetailText(item)
        val notifId = notificationIdFor(item.id)

        val builder = NotificationCompat.Builder(ctx, channelId)
            .setSmallIcon(R.drawable.monochrome_player)
            .setContentTitle(contentTitle)
            .setContentText(detailText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(detailText))
            .setGroup(GROUP_KEY)
            .setOnlyAlertOnce(item.isOngoing)
            .setSilent(item.isOngoing)
            .setOngoing(item.isOngoing)
            .setAutoCancel(!item.isOngoing)
            .setPriority(
                if (item.isOngoing) NotificationCompat.PRIORITY_LOW else NotificationCompat.PRIORITY_DEFAULT
            )
            .setCategory(
                when (item.stage) {
                    TransferStage.FAILED -> NotificationCompat.CATEGORY_ERROR
                    TransferStage.COMPLETED -> NotificationCompat.CATEGORY_STATUS
                    else -> NotificationCompat.CATEGORY_PROGRESS
                }
            )
            .setContentIntent(createOpenSheetIntent(ctx, notifId))

        when (item.stage) {
            TransferStage.PREPARING, TransferStage.EMBEDDING_LYRICS -> {
                builder.setProgress(0, 0, true)
            }
            TransferStage.DOWNLOADING, TransferStage.UPLOADING, TransferStage.PAUSED -> {
                val pct = (item.progress.coerceIn(0f, 1f) * 100f).toInt()
                builder.setProgress(100, pct, false)
            }
            else -> {
                builder.setProgress(0, 0, false)
            }
        }

        // Interactive shade actions
        if ((item.stage == TransferStage.DOWNLOADING || item.stage == TransferStage.UPLOADING) && item.onPause != null) {
            builder.addAction(
                0,
                "Pause",
                createActionPendingIntent(ctx, FlacTransferActionReceiver.ACTION_PAUSE, item.id, notifId * 10 + 1)
            )
        } else if (item.stage == TransferStage.PAUSED && item.onResume != null) {
            builder.addAction(
                0,
                "Resume",
                createActionPendingIntent(ctx, FlacTransferActionReceiver.ACTION_RESUME, item.id, notifId * 10 + 2)
            )
        }

        if (item.isOngoing && item.onCancel != null) {
            builder.addAction(
                0,
                "Cancel",
                createActionPendingIntent(ctx, FlacTransferActionReceiver.ACTION_CANCEL, item.id, notifId * 10 + 3)
            )
        } else if (item.stage == TransferStage.FAILED && item.onRetry != null) {
            builder.addAction(
                0,
                "Retry",
                createActionPendingIntent(ctx, FlacTransferActionReceiver.ACTION_RETRY, item.id, notifId * 10 + 4)
            )
        }

        try {
            nm.notify(notifId, builder.build())
        } catch (_: SecurityException) {
            // Permission revoked mid-flight
        }
    }

    fun cancel(transferId: String) {
        lastPostedStage.remove(transferId)
        lastPostedTimeMs.remove(transferId)
        val ctx = appContext ?: return
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        try {
            nm.cancel(notificationIdFor(transferId))
        } catch (_: SecurityException) {
        }
    }

    private fun buildDetailText(item: NotificationTransferItem): String {
        val parts = mutableListOf<String>()
        if (item.artist.isNotBlank()) parts.add(item.artist)

        when (item.stage) {
            TransferStage.QUEUED -> {
                parts.add(item.statusMessage ?: "Queued • Waiting for slot")
            }
            TransferStage.PAUSED -> {
                val pct = (item.progress.coerceIn(0f, 1f) * 100f).toInt()
                parts.add(item.statusMessage ?: if (item.isAutoPaused) "Network hiccup — auto-resuming…" else "Paused at $pct%")
            }
            TransferStage.FAILED -> {
                parts.add(item.errorMessage ?: "Transfer failed")
            }
            TransferStage.COMPLETED -> {
                if (item.totalBytes > 0L) {
                    parts.add(NotificationTransferHub.formatBytes(item.totalBytes))
                }
                if (item.hasLyricsEmbedded) {
                    parts.add("Lyrics embedded")
                }
            }
            TransferStage.EMBEDDING_LYRICS -> {
                parts.add("Embedding best matched lyrics…")
            }
            else -> {
                val pct = (item.progress.coerceIn(0f, 1f) * 100f).toInt()
                parts.add("$pct%")
                if (item.totalBytes > 0L && item.transferredBytes > 0L) {
                    parts.add(
                        "${NotificationTransferHub.formatBytes(item.transferredBytes)} / ${NotificationTransferHub.formatBytes(item.totalBytes)}"
                    )
                }
                if (item.speedBytesPerSec > 8_192L) {
                    parts.add("${NotificationTransferHub.formatBytes(item.speedBytesPerSec)}/s")
                }
            }
        }
        return parts.joinToString(" • ")
    }

    private fun notificationIdFor(transferId: String): Int {
        return NOTIFICATION_ID_BASE + (transferId.hashCode() and 0x0FFF)
    }

    private fun createOpenSheetIntent(context: Context, requestCode: Int): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            action = ACTION_OPEN_NOTIFICATIONS
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    private fun createActionPendingIntent(
        context: Context,
        action: String,
        transferId: String,
        requestCode: Int
    ): PendingIntent {
        val intent = Intent(context, FlacTransferActionReceiver::class.java).apply {
            this.action = action
            putExtra(FlacTransferActionReceiver.EXTRA_TRANSFER_ID, transferId)
        }
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    private fun hasNotificationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }
}
