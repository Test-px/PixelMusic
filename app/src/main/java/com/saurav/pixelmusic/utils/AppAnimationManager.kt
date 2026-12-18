package com.saurav.pixelmusic.utils

import android.Manifest
import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Choreographer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.platform.WindowRecomposerFactory
import androidx.compose.ui.platform.WindowRecomposerPolicy
import androidx.compose.ui.platform.createLifecycleAwareWindowRecomposer
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.saurav.pixelmusic.MainActivity
import com.saurav.pixelmusic.R
import com.saurav.pixelmusic.data.preferences.UserPreferencesRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.concurrent.atomic.AtomicBoolean

/**
 * App-scoped equivalent of Android's Accessibility "Remove animations" toggle.
 *
 * Installs a custom [MotionDurationScale] on Compose's [WindowRecomposerPolicy] so that turning
 * on PixelMusic's "Remove animations" setting forces `scaleFactor = 0f` across every Compose
 * window, dialog, and bottom sheet in this app without affecting any other app on the device.
 * When turned off, it transparently follows the system `ANIMATOR_DURATION_SCALE`.
 *
 * Also handles:
 * - Automatic activation on low-end / older devices (first run, unless user manually overrides).
 * - Lightweight runtime frame-jank monitoring to auto-enable when sustained stuttering is detected.
 * - System notification with a deep link to Settings -> Appearance -> Remove animations.
 */
object AppAnimationManager : MotionDurationScale {

    const val ACTION_OPEN_REMOVE_ANIMATIONS_SETTINGS = "com.saurav.pixelmusic.ACTION_OPEN_REMOVE_ANIMATIONS_SETTINGS"
    private const val PERFORMANCE_CHANNEL_ID = "pixelmusic_performance"
    private const val AUTO_ENABLED_NOTIFICATION_ID = 1042
    private const val LOW_RAM_THRESHOLD_BYTES = 3L * 1024L * 1024L * 1024L // 3 GB

    enum class AutoEnableReason {
        LOW_END_DEVICE,
        STUTTER_DETECTED
    }

    private val installed = AtomicBoolean(false)
    private val lagCheckCompletedThisSession = AtomicBoolean(false)

    @Volatile
    private var appRemoveAnimations: Boolean = false

    @Volatile
    private var systemAnimatorScale: Float = 1f

    private var effectiveScaleFactor by mutableFloatStateOf(1f)
    var isAnimationsRemoved by mutableStateOf(false)
        private set

    private var systemScaleObserver: ContentObserver? = null
    private var lagMonitorJob: Job? = null
    private var activeFrameCallback: Choreographer.FrameCallback? = null

    override val scaleFactor: Float
        get() = effectiveScaleFactor

    /**
     * Installs the app-wide [MotionDurationScale] into Compose's [WindowRecomposerPolicy] and
     * starts observing the system `ANIMATOR_DURATION_SCALE` setting. Call once in [Application.onCreate].
     */
    @OptIn(InternalComposeUiApi::class)
    fun install(application: Application) {
        if (!installed.compareAndSet(false, true)) return

        refreshSystemAnimatorScale(application)

        runCatching {
            val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) {
                    refreshSystemAnimatorScale(application)
                }
            }
            application.contentResolver.registerContentObserver(
                Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE),
                false,
                observer
            )
            systemScaleObserver = observer
        }.onFailure {
            Timber.w(it, "Failed to register system animator duration scale observer")
        }

        WindowRecomposerPolicy.setFactory(
            WindowRecomposerFactory { rootView ->
                rootView.createLifecycleAwareWindowRecomposer(
                    coroutineContext = this@AppAnimationManager
                )
            }
        )
    }

    fun setAppRemoveAnimations(enabled: Boolean) {
        appRemoveAnimations = enabled
        recomputeScale()
    }

    private fun refreshSystemAnimatorScale(context: Context) {
        systemAnimatorScale = runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ).coerceAtLeast(0f)
        }.getOrDefault(1f)
        recomputeScale()
    }

    private fun recomputeScale() {
        val nextScale = if (appRemoveAnimations) 0f else systemAnimatorScale
        effectiveScaleFactor = nextScale
        isAnimationsRemoved = appRemoveAnimations || nextScale == 0f
    }

    /**
     * Returns true for low-RAM, budget (<= 3 GB RAM), or older low-core devices (Android 10-11 with <= 4 cores).
     */
    fun isLowEndDevice(context: Context): Boolean {
        return runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            if (am?.isLowRamDevice == true) return@runCatching true

            val memInfo = ActivityManager.MemoryInfo()
            am?.getMemoryInfo(memInfo)
            val totalMem = memInfo.totalMem
            if (totalMem in 1L..LOW_RAM_THRESHOLD_BYTES) return@runCatching true

            val cpuCores = Runtime.getRuntime().availableProcessors()
            if (cpuCores <= 4 && Build.VERSION.SDK_INT <= Build.VERSION_CODES.R) {
                return@runCatching true
            }
            false
        }.getOrDefault(false)
    }

    /**
     * On first launch (when the user has not manually toggled Remove animations), automatically
     * enables it on low-end / older devices and notifies the user.
     */
    suspend fun evaluateInitialAutoEnable(
        context: Context,
        userPreferencesRepository: UserPreferencesRepository
    ) {
        runCatching {
            val userOverridden = userPreferencesRepository.removeAnimationsUserOverriddenFlow.first()
            val currentlyEnabled = userPreferencesRepository.removeAnimationsEnabledFlow.first()
            if (userOverridden || currentlyEnabled) return

            if (isLowEndDevice(context)) {
                userPreferencesRepository.setRemoveAnimationsEnabled(enabled = true, isUserAction = false)
                setAppRemoveAnimations(true)
                val alreadyNotified = userPreferencesRepository.removeAnimationsAutoNotifiedFlow.first()
                if (!alreadyNotified) {
                    userPreferencesRepository.markRemoveAnimationsAutoNotified()
                    showAutoEnabledNotification(context, AutoEnableReason.LOW_END_DEVICE)
                }
            }
        }.onFailure {
            Timber.w(it, "Failed to evaluate initial low-end animation removal")
        }
    }

    /**
     * Runs a lightweight, one-shot frame-jank monitor while [activity] is resumed.
     * If sustained stuttering is detected and the user hasn't manually disabled Remove animations,
     * turns it on automatically and shows a notification.
     */
    fun startLagMonitor(
        activity: Activity,
        scope: CoroutineScope,
        userPreferencesRepository: UserPreferencesRepository
    ) {
        if (appRemoveAnimations || lagCheckCompletedThisSession.get()) return
        stopLagMonitor()

        val appContext = activity.applicationContext
        val refreshRateHz = resolveRefreshRateHz(activity)

        lagMonitorJob = scope.launch {
            // Skip cold-start / initial navigation frames to prevent false positives.
            delay(5_000L)

            val userOverridden = runCatching {
                userPreferencesRepository.removeAnimationsUserOverriddenFlow.first()
            }.getOrDefault(false)
            val currentlyEnabled = runCatching {
                userPreferencesRepository.removeAnimationsEnabledFlow.first()
            }.getOrDefault(false)

            if (userOverridden || currentlyEnabled || appRemoveAnimations) {
                lagCheckCompletedThisSession.set(true)
                return@launch
            }

            sampleFramesForStutter(refreshRateHz) { isStuttering ->
                lagCheckCompletedThisSession.set(true)
                if (!isStuttering) return@sampleFramesForStutter

                scope.launch {
                    val stillNotOverridden = runCatching {
                        !userPreferencesRepository.removeAnimationsUserOverriddenFlow.first()
                    }.getOrDefault(false)
                    if (!stillNotOverridden || appRemoveAnimations) return@launch

                    userPreferencesRepository.setRemoveAnimationsEnabled(enabled = true, isUserAction = false)
                    setAppRemoveAnimations(true)

                    val alreadyNotified = runCatching {
                        userPreferencesRepository.removeAnimationsAutoNotifiedFlow.first()
                    }.getOrDefault(false)
                    if (!alreadyNotified) {
                        userPreferencesRepository.markRemoveAnimationsAutoNotified()
                        showAutoEnabledNotification(appContext, AutoEnableReason.STUTTER_DETECTED)
                    }
                }
            }
        }
    }

    fun stopLagMonitor() {
        lagMonitorJob?.cancel()
        lagMonitorJob = null
        activeFrameCallback?.let { callback ->
            runCatching { Choreographer.getInstance().removeFrameCallback(callback) }
        }
        activeFrameCallback = null
    }

    private fun sampleFramesForStutter(
        refreshRateHz: Double,
        onComplete: (Boolean) -> Unit
    ) {
        val safeRefresh = refreshRateHz.coerceIn(30.0, 240.0)
        val budgetMs = 1000.0 / safeRefresh
        val jankThresholdMs = budgetMs * 1.5
        val severeThresholdMs = maxOf(budgetMs * 2.5, 45.0)

        val choreographer = Choreographer.getInstance()
        val startNanos = System.nanoTime()
        val maxWindowNanos = 4_000_000_000L // up to 4 seconds
        val targetSamples = 100

        var lastNanos = -1L
        var warmupSkipped = 0
        var sampledFrames = 0
        var jankFrames = 0
        var severeStutterFrames = 0

        val callback = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                if (lastNanos > 0L) {
                    val deltaMs = (frameTimeNanos - lastNanos) / 1_000_000.0
                    // Ignore idle pauses (> 500 ms) when nothing is being rendered
                    if (deltaMs in 1.0..500.0) {
                        if (warmupSkipped < 3) {
                            warmupSkipped++
                        } else {
                            sampledFrames++
                            if (deltaMs > jankThresholdMs) jankFrames++
                            if (deltaMs > severeThresholdMs) severeStutterFrames++
                        }
                    }
                }
                lastNanos = frameTimeNanos

                val elapsedNanos = frameTimeNanos - startNanos
                if (sampledFrames >= targetSamples || elapsedNanos >= maxWindowNanos) {
                    activeFrameCallback = null
                    val jankPercent = if (sampledFrames > 0) {
                        (jankFrames.toDouble() / sampledFrames.toDouble()) * 100.0
                    } else {
                        0.0
                    }
                    val isStuttering = sampledFrames >= 45 && (jankPercent >= 35.0 || severeStutterFrames >= 12)
                    onComplete(isStuttering)
                } else {
                    choreographer.postFrameCallback(this)
                }
            }
        }

        activeFrameCallback = callback
        choreographer.postFrameCallback(callback)
    }

    private fun resolveRefreshRateHz(activity: Activity): Double {
        return runCatching {
            val display = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                activity.display
            } else {
                @Suppress("DEPRECATION")
                activity.windowManager.defaultDisplay
            }
            display?.refreshRate?.toDouble() ?: 60.0
        }.getOrDefault(60.0)
    }

    fun showAutoEnabledNotification(context: Context, reason: AutoEnableReason) {
        runCatching {
            val notificationManager =
                context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    PERFORMANCE_CHANNEL_ID,
                    "Performance & Animations",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = "Notifies when PixelMusic automatically adjusts animations for smoother performance"
                }
                notificationManager.createNotificationChannel(channel)
            }

            val canPost = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ActivityCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
            if (!canPost) return

            val openSettingsIntent = Intent(context, MainActivity::class.java).apply {
                action = ACTION_OPEN_REMOVE_ANIMATIONS_SETTINGS
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                AUTO_ENABLED_NOTIFICATION_ID,
                openSettingsIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val title = "Animations turned off for smoother playback"
            val message = when (reason) {
                AutoEnableReason.LOW_END_DEVICE ->
                    "PixelMusic detected an older or low-end device and turned on Remove animations. Tap to change in Settings."
                AutoEnableReason.STUTTER_DETECTED ->
                    "PixelMusic detected stuttering and turned on Remove animations to keep the app smooth. Tap to change in Settings."
            }

            val notification = NotificationCompat.Builder(context, PERFORMANCE_CHANNEL_ID)
                .setSmallIcon(R.drawable.monochrome_player)
                .setContentTitle(title)
                .setContentText(message)
                .setStyle(NotificationCompat.BigTextStyle().bigText(message))
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .build()

            NotificationManagerCompat.from(context).notify(AUTO_ENABLED_NOTIFICATION_ID, notification)
        }.onFailure {
            Timber.w(it, "Failed to post Remove animations auto-enabled notification")
        }
    }
}
