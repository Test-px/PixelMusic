package com.saurav.pixelmusic.data.service.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.saurav.pixelmusic.audiolab.CrossfadeDurationKey
import com.saurav.pixelmusic.audiolab.CrossfadeGaplessKey
import com.saurav.pixelmusic.audiolab.CrossmixMode
import com.saurav.pixelmusic.audiolab.DefaultTransitionMode
import com.saurav.pixelmusic.audiolab.SkipBlendAheadKey
import com.saurav.pixelmusic.audiolab.SkipBlendAheadMax
import com.saurav.pixelmusic.audiolab.SkipBlendKey
import com.saurav.pixelmusic.audiolab.TransportEffect
import com.saurav.pixelmusic.audiolab.TransportEffectKey
import com.saurav.pixelmusic.audiolab.TransportFadeDefaultSeconds
import com.saurav.pixelmusic.audiolab.TransportFadeEnabledKey
import com.saurav.pixelmusic.audiolab.TransportFadeMaxSeconds
import com.saurav.pixelmusic.audiolab.TransportFadeMinSeconds
import com.saurav.pixelmusic.audiolab.TransportFadeSecondsKey
import com.saurav.pixelmusic.audiolab.audio.CrossmixTransitionAudioProcessor
import com.saurav.pixelmusic.audiolab.crossmix.TransportTransitions
import com.saurav.pixelmusic.audiolab.toEnum
import com.saurav.pixelmusic.audiolab.transitionModeOf
import com.saurav.pixelmusic.data.model.TransitionMode
import com.saurav.pixelmusic.data.model.TransitionResolution
import com.saurav.pixelmusic.data.model.TransitionSettings
import com.saurav.pixelmusic.data.model.TransitionSource
import com.saurav.pixelmusic.data.preferences.UserPreferencesRepository
import com.saurav.pixelmusic.data.preferences.dataStore
import com.saurav.pixelmusic.data.repository.TransitionRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Orchestrates song transitions by observing the player state and
 * commanding the DualPlayerEngine.
 */
@OptIn(UnstableApi::class)
@Singleton
class TransitionController @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val engine: DualPlayerEngine,
    private val transitionRepository: TransitionRepository,
    private val userPreferencesRepository: UserPreferencesRepository,
) {
    private var scope: CoroutineScope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var transitionListener: Player.Listener? = null
    private var transitionSchedulerJob: Job? = null
    private var currentObservedPlayer: Player? = null

    private data class TransportPrefs(
        val fadeEnabled: Boolean,
        val fadeSeconds: Float,
        val effect: TransportEffect,
        val skipBlend: Boolean,
        val skipAhead: Int,
    )

    private var isCrossfadeEnabled = false
    private var crossfadeDurationMs = 4000
    private var activeCrossmixMode: CrossmixMode = DefaultTransitionMode
    private var manualSkipInProgress = false
    private var pendingManualTargetIndex: Int = C.INDEX_UNSET
    private var transportFadeEnabled = false
    private var skipBlendEnabled = false
    private var skipBlendAhead = 1

    private val transportTransitions: TransportTransitions by lazy {
        TransportTransitions(
            scopeProvider = { scope },
            host = object : TransportTransitions.Host {
                override val player: ExoPlayer
                    get() = engine.masterPlayer as ExoPlayer

                override fun processorFor(player: ExoPlayer): CrossmixTransitionAudioProcessor? =
                    engine.processorFor(player)

                override fun targetVolume(): Float = engine.incomingTrackReplayGainVolume ?: 1f

                override fun canFade(): Boolean = !engine.isTransitionRunning()

                override fun beatMsFor(mediaId: String?): Double? = engine.cachedBeatMs(mediaId)

                override fun blendsSkips(): Boolean = canCrossfadeOnManualSkip()

                override fun blendSkip(previous: Boolean): Boolean =
                    triggerManualSkipBlend(previous = previous)
            }
        ).apply {
            enabled = transportFadeEnabled
            lengthMs = TransportFadeDefaultSeconds * 1000f
            effect = TransportEffect.OFF
        }
    }

    private val swapListener: (Player) -> Unit = { newPlayer ->
        Timber.tag("TransitionDebug").d("Controller detected player swap. Moving listener.")
        transitionListener?.let { listener ->
            currentObservedPlayer?.removeListener(listener)
            currentObservedPlayer = newPlayer
            newPlayer.addListener(listener)

            // Trigger check for the new player immediately
            if (newPlayer.isPlaying) {
                newPlayer.currentMediaItem?.let { scheduleTransitionFor(it) }
            }
        }
    }

    /**
     * Attaches the controller to the player engine to start listening for state changes.
     */
    fun initialize() {
        if (transitionListener != null) return // Already initialized
        if (!scope.isActive) {
            scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
        }

        Timber.tag("TransitionDebug").d("Initializing TransitionController...")

        transitionListener = object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                Timber.tag("TransitionDebug").d("onMediaItemTransition: %s (reason=%d)", mediaItem?.mediaId, reason)
                // When we naturally move to a new song, ensure pauseAtEnd is OFF by default.
                engine.setPauseAtEndOfMediaItems(shouldPause = false)

                mediaItem?.let { scheduleTransitionFor(it) }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                val job = transitionSchedulerJob
                if (isPlaying && (job == null || job.isCompleted)) {
                    // If playback resumes and no transition is scheduled, schedule one.
                    Timber.tag("TransitionDebug").d("Playback resumed. Checking if transition needs scheduling.")
                    engine.masterPlayer.currentMediaItem?.let { scheduleTransitionFor(it) }
                }
            }

            override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) {
                    val currentItem = engine.masterPlayer.currentMediaItem
                    if (currentItem == null) {
                        Timber.tag("TransitionDebug").d("Timeline changed: current item is null. Cancelling.")
                        transitionSchedulerJob?.cancel()
                        engine.cancelNext()
                        return
                    }
                    val nextTarget = engine.getNextTransitionTarget(currentItem, engine.masterPlayer.repeatMode)
                    val preparedId = engine.getPreparedNextMediaId()
                    val targetId = nextTarget?.mediaItem?.mediaId
                    
                    if (targetId != preparedId) {
                        Timber.tag("TransitionDebug").d("Timeline changed. Target next song changed from %s to %s. Cancelling and rescheduling.", preparedId, targetId)
                        transitionSchedulerJob?.cancel()
                        engine.cancelNext()
                        scheduleTransitionFor(currentItem)
                    } else {
                        Timber.tag("TransitionDebug").d("Timeline changed, but next target song %s is still prepared. Skipping cancel/reschedule.", targetId)
                    }
                }
            }

            override fun onRepeatModeChanged(repeatMode: Int) {
                Timber.tag("TransitionDebug").d("Repeat mode changed to %d. Rescheduling transition.", repeatMode)
                transitionSchedulerJob?.cancel()
                engine.cancelNext()
                engine.masterPlayer.currentMediaItem?.let { scheduleTransitionFor(it) }
            }
        }

        // Initial setup
        currentObservedPlayer = engine.masterPlayer
        currentObservedPlayer?.addListener(transitionListener!!)
        engine.addPlayerSwapListener(swapListener)

        scope.launch {
            userPreferencesRepository.isCrossfadeEnabledFlow.collect {
                isCrossfadeEnabled = it
            }
        }
        scope.launch {
            userPreferencesRepository.crossfadeDurationFlow.collect {
                if (activeCrossmixMode != CrossmixMode.MANUAL_CROSSFADE) {
                    crossfadeDurationMs = it
                }
            }
        }
        scope.launch {
            context.dataStore.data.map { prefs ->
                transitionModeOf(prefs) to ((prefs[CrossfadeDurationKey] ?: 4f).coerceIn(1f, 12f) * 1000f).toInt()
            }.distinctUntilChanged().collect { (mode, durationMs) ->
                activeCrossmixMode = mode
                crossfadeDurationMs = durationMs
                engine.masterPlayer.currentMediaItem?.let { scheduleTransitionFor(it) }
            }
        }
        scope.launch {
            context.dataStore.data.map { prefs ->
                TransportPrefs(
                    fadeEnabled = prefs[TransportFadeEnabledKey] ?: false,
                    fadeSeconds = (prefs[TransportFadeSecondsKey] ?: TransportFadeDefaultSeconds)
                        .coerceIn(TransportFadeMinSeconds, TransportFadeMaxSeconds),
                    effect = prefs[TransportEffectKey].toEnum(TransportEffect.OFF),
                    skipBlend = prefs[SkipBlendKey] ?: false,
                    skipAhead = (prefs[SkipBlendAheadKey] ?: 1).coerceIn(1, SkipBlendAheadMax),
                )
            }.distinctUntilChanged().collect { tp ->
                transportFadeEnabled = tp.fadeEnabled
                skipBlendEnabled = tp.skipBlend
                skipBlendAhead = tp.skipAhead
                transportTransitions.enabled = tp.fadeEnabled
                transportTransitions.lengthMs = tp.fadeSeconds * 1000f
                transportTransitions.effect = tp.effect
            }
        }
    }

    fun isCrossfadeActive(): Boolean = activeCrossmixMode != CrossmixMode.OFF || isCrossfadeEnabled

    fun isFadeRunning(): Boolean = transportTransitions.isFading || playPauseFadeJob?.isActive == true

    /** Immediate UI play/pause intent while a transport fade is running (null follows player). */
    val transportPlayIntent: kotlinx.coroutines.flow.StateFlow<Boolean?>
        get() = transportTransitions.playIntent

    /** Position where a running pause fade started, so the seekbar holds still until pause finishes. */
    val transportPauseAnchorMs: Long?
        get() = transportTransitions.pauseAnchor

    fun canCrossfadeOnManualSkip(): Boolean {
        return skipBlendEnabled &&
                engine.masterPlayer.isPlaying &&
                engine.masterPlayer.playbackState == Player.STATE_READY
    }

    private var playPauseFadeJob: Job? = null

    fun handlePlayPause(player: Player = engine.masterPlayer): Boolean {
        if (!transportFadeEnabled) return false
        val target = (player as? TransportFadingPlayer)?.wrappedPlayer ?: player
        if (target !is ExoPlayer || target.playbackState == Player.STATE_IDLE) return false
        playPauseFadeJob?.cancel()
        playPauseFadeJob = null
        transportTransitions.togglePlayPause()
        return true
    }

    fun play(player: Player = engine.masterPlayer): Boolean {
        if (!transportFadeEnabled) return false
        val target = (player as? TransportFadingPlayer)?.wrappedPlayer ?: player
        if (target !is ExoPlayer || target.playbackState == Player.STATE_IDLE) return false
        playPauseFadeJob?.cancel()
        playPauseFadeJob = null
        transportTransitions.play()
        return true
    }

    fun pause(player: Player = engine.masterPlayer): Boolean {
        if (!transportFadeEnabled) return false
        val target = (player as? TransportFadingPlayer)?.wrappedPlayer ?: player
        if (target !is ExoPlayer || target.playbackState == Player.STATE_IDLE) return false
        playPauseFadeJob?.cancel()
        playPauseFadeJob = null
        transportTransitions.pause()
        return true
    }

    fun cancelTransportFade() {
        playPauseFadeJob?.cancel()
        playPauseFadeJob = null
        transportTransitions.cancel()
    }

    private fun interruptAndStepActiveTransition(previous: Boolean): Boolean {
        if (!manualSkipInProgress && !engine.isTransitionRunning()) return false
        val inFlightIndex = if (pendingManualTargetIndex != C.INDEX_UNSET) {
            pendingManualTargetIndex
        } else {
            engine.activeTransitionTargetIndex
        }
        transportTransitions.cancel()
        transitionSchedulerJob?.cancel()
        manualSkipInProgress = false
        pendingManualTargetIndex = C.INDEX_UNSET
        engine.cancelNext()

        if (inFlightIndex != C.INDEX_UNSET) {
            val repeatMode = engine.masterPlayer.repeatMode
            val steppedIndex = engine.getStepIndexFrom(inFlightIndex, repeatMode, previous)
            if (steppedIndex != C.INDEX_UNSET) {
                engine.seekMasterToAbsoluteIndex(steppedIndex)
            } else {
                engine.seekMasterToAbsoluteIndex(inFlightIndex)
            }
            return true
        }
        return false
    }

    fun skipToNext(): Boolean {
        if (interruptAndStepActiveTransition(previous = false)) {
            return true
        }
        if (skipBlendEnabled && triggerManualSkipBlend(previous = false)) {
            return true
        }
        if (transportFadeEnabled) {
            val player = engine.masterPlayer
            if (player is ExoPlayer && player.playWhenReady && !engine.isTransitionRunning()) {
                transportTransitions.skipNext()
                return true
            }
        }
        return false
    }

    fun skipToPrevious(): Boolean {
        if (interruptAndStepActiveTransition(previous = true)) {
            return true
        }
        if (skipBlendEnabled && triggerManualSkipBlend(previous = true)) {
            return true
        }
        if (transportFadeEnabled) {
            val player = engine.masterPlayer
            if (player is ExoPlayer && player.playWhenReady && !engine.isTransitionRunning()) {
                transportTransitions.skipPrevious()
                return true
            }
        }
        return false
    }

    private fun triggerManualSkipBlend(previous: Boolean): Boolean {
        if (!skipBlendEnabled) return false
        if (interruptAndStepActiveTransition(previous)) {
            return true
        }
        val player = engine.masterPlayer
        if (!player.isPlaying || player.playbackState != Player.STATE_READY) return false
        // Match Mochy's 3-second restart threshold: pressing Previous past 3s restarts the
        // current track instead of crossfading backwards into the previous song.
        if (previous && player.currentPosition > 3_000L) return false

        val currentMediaItem = player.currentMediaItem ?: return false
        val repeatMode = player.repeatMode
        val target = if (previous) {
            engine.getPreviousTransitionTarget(currentMediaItem, repeatMode, forManualSkip = true)
        } else {
            engine.getNextTransitionTarget(currentMediaItem, repeatMode, forManualSkip = true)
        } ?: return false

        triggerManualTransition(currentMediaItem, target)
        return true
    }

    private fun triggerManualTransition(
        currentMediaItem: MediaItem,
        target: DualPlayerEngine.TransitionTarget
    ) {
        transportTransitions.cancel()
        transitionSchedulerJob?.cancel()
        manualSkipInProgress = true
        pendingManualTargetIndex = target.absoluteIndex
        engine.setPauseAtEndOfMediaItems(shouldPause = false)

        transitionSchedulerJob = scope.launch {
            try {
                if (engine.isTransitionRunning()) {
                    engine.cancelNext()
                }

                Timber.tag("TransitionDebug").d("Manual skip crossfade to: %s", target.mediaItem.mediaId)
                val alreadyPrepared = engine.getPreparedNextMediaId() == target.mediaItem.mediaId &&
                    engine.isPreparedNextReadyOrBuffering()
                if (!alreadyPrepared) {
                    engine.prepareNext(target)
                }

                if (!isActive) return@launch

                if (engine.getPreparedNextMediaId() != target.mediaItem.mediaId) {
                    Timber.tag("TransitionDebug").w("Manual prepareNext failed for %s; falling back to direct seek.", target.mediaItem.mediaId)
                    engine.seekMasterToAbsoluteIndex(target.absoluteIndex)
                    return@launch
                }

                val playlistId = currentMediaItem.mediaMetadata.extras?.getString("playlistId")
                val fromTrackId = currentMediaItem.mediaId
                val toTrackId = target.mediaItem.mediaId

                val settings = try {
                    if (playlistId != null) {
                        transitionRepository.resolveTransitionSettings(playlistId, fromTrackId, toTrackId).first().settings
                    } else {
                        TransitionSettings(
                            mode = TransitionMode.OVERLAP,
                            durationMs = crossfadeDurationMs.coerceIn(500, 12000)
                        )
                    }
                } catch (e: Exception) {
                    TransitionSettings(
                        mode = TransitionMode.OVERLAP,
                        durationMs = crossfadeDurationMs.coerceIn(500, 12000)
                    )
                }

                if (!isActive) return@launch

                engine.setPauseAtEndOfMediaItems(shouldPause = true)
                engine.performTransition(
                    settings = settings,
                    fallbackTargetIndex = target.absoluteIndex
                )
            } finally {
                manualSkipInProgress = false
                pendingManualTargetIndex = C.INDEX_UNSET
            }
        }
    }

    private fun scheduleTransitionFor(currentMediaItem: MediaItem) {
        // Cancel any existing job first and reset pauseAtEnd so a stale `true`
        // from the previous job doesn't cause an unexpected pause.
        transitionSchedulerJob?.cancel()
        manualSkipInProgress = false
        pendingManualTargetIndex = C.INDEX_UNSET
        engine.setPauseAtEndOfMediaItems(shouldPause = false)

        transitionSchedulerJob = scope.launch {
            // If a transition is currently running, cancel it immediately.
            // We are on a new track (or starting fresh), so the old crossfade is stale.
            if (engine.isTransitionRunning()) {
                Timber.tag("TransitionDebug").d("Cancelling active transition to schedule next...")
                engine.cancelNext()
            }

            val player = engine.masterPlayer
            val repeatMode = player.repeatMode
            val transitionTarget = engine.getNextTransitionTarget(currentMediaItem, repeatMode)

            // If there is no next track and we're not looping, cancel any pending transition and stop.
            if (transitionTarget == null) {
                Timber.tag("TransitionDebug").d(
                    "No next track (currentIndex=%d, count=%d, repeatMode=%d). No transition.",
                    player.currentMediaItemIndex,
                    player.mediaItemCount,
                    repeatMode,
                )
                engine.cancelNext()
                return@launch
            }

            val nextMediaItem = transitionTarget.mediaItem

            val playlistId = currentMediaItem.mediaMetadata.extras?.getString("playlistId")
            val fromTrackId = currentMediaItem.mediaId
            val toTrackId = nextMediaItem.mediaId

            Timber.tag("TransitionDebug").d("Resolving settings for playlistId=%s, %s -> %s", playlistId, fromTrackId, toTrackId)

            // Check global crossfade toggle first
            val isCrossfadeEnabledFlow = userPreferencesRepository.isCrossfadeEnabledFlow

            // Use collectLatest to automatically cancel and restart the logic if settings change.
            val settingsFlow = if (playlistId != null) {
                transitionRepository.resolveTransitionSettings(playlistId, fromTrackId, toTrackId)
            } else {
                Timber.tag("TransitionDebug").d("Missing playlistId. Using global settings.")
                transitionRepository.getGlobalSettings().map {
                    TransitionResolution(
                        settings = it,
                        source = TransitionSource.GLOBAL_DEFAULT
                    )
                }
            }

            val crossmixModeFlow = context.dataStore.data
                .map { prefs ->
                    Triple(
                        transitionModeOf(prefs),
                        ((prefs[CrossfadeDurationKey] ?: 4f).coerceIn(1f, 12f) * 1000f).toInt(),
                        prefs[CrossfadeGaplessKey] ?: true,
                    )
                }
                .distinctUntilChanged()

            combine(settingsFlow, isCrossfadeEnabledFlow, crossmixModeFlow) { resolution, isEnabled, modeAndDuration ->
                Triple(resolution, isEnabled, modeAndDuration)
            }.distinctUntilChanged() // Crucial: prevents restarting the job if the same settings are emitted again
            .collectLatest { (resolution, isEnabled, modeAndDuration) ->
                val (crossmixMode, prefDurationMs, gaplessAlbums) = modeAndDuration

                if (crossmixMode == CrossmixMode.CROSSMIX) {
                    Timber.tag("TransitionDebug").d("CrossMix mode active; delegating transition scheduling to CrossmixDirector.")
                    engine.cancelNext()
                    engine.setPauseAtEndOfMediaItems(shouldPause = false)
                    engine.crossmixDirector.schedule()
                    return@collectLatest
                }

                if (crossmixMode == CrossmixMode.OFF) {
                    Timber.tag("TransitionDebug").d("Transition mode OFF. Using default gap.")
                    engine.cancelNext()
                    engine.setPauseAtEndOfMediaItems(shouldPause = false)
                    return@collectLatest
                }

                if (crossmixMode == CrossmixMode.MANUAL_CROSSFADE && gaplessAlbums) {
                    val curAlbum = currentMediaItem.mediaMetadata.albumTitle?.toString()?.trim()
                    val nextAlbum = nextMediaItem.mediaMetadata.albumTitle?.toString()?.trim()
                    if (!curAlbum.isNullOrEmpty() && curAlbum.equals(nextAlbum, ignoreCase = true)) {
                        Timber.tag("TransitionDebug").d("Manual crossfade skipped for same-album gapless transition (%s).", curAlbum)
                        engine.cancelNext()
                        engine.setPauseAtEndOfMediaItems(shouldPause = false)
                        return@collectLatest
                    }
                }

                val baseSettings = resolution.settings
                val settings = if (resolution.source == TransitionSource.GLOBAL_DEFAULT) {
                    val effectiveMs = when (crossmixMode) {
                        CrossmixMode.AUTO_CROSSFADE -> 4000
                        CrossmixMode.MANUAL_CROSSFADE -> prefDurationMs
                    }
                    baseSettings.copy(mode = TransitionMode.OVERLAP, durationMs = effectiveMs)
                } else {
                    baseSettings
                }
                Timber.tag("TransitionDebug").d(
                    "Settings resolved: Mode=%s, CrossmixMode=%s, Duration=%dms, GlobalEnabled=%s, Source=%s",
                    settings.mode, crossmixMode, settings.durationMs, isEnabled, resolution.source
                )

                // If transition is disabled or has no duration, do nothing.
                if (settings.mode == TransitionMode.NONE || settings.durationMs <= 0) {
                    Timber.tag("TransitionDebug").d("Transition disabled or zero duration.")
                    engine.cancelNext()
                    engine.setPauseAtEndOfMediaItems(shouldPause = false)
                    return@collectLatest
                }

                Timber.tag("TransitionDebug").d("Preparing next track for overlap: %s", nextMediaItem.mediaId)
                engine.prepareNext(transitionTarget)

                // Wait for the player to report a valid duration.
                var duration = player.duration
                while ((duration == C.TIME_UNSET || duration <= 0) && isActive) {
                    delay(500)
                    duration = player.duration
                    Timber.tag("TransitionDebug").v("Waiting for duration... (%d)", duration)
                }

                if (!isActive) return@collectLatest

                val minFade = 500L
                val guardWindow = 150L

                if (duration < minFade + guardWindow) {
                    Timber.tag("TransitionDebug").w("Track too short for crossfade (duration=%d).", duration)
                    engine.cancelNext()
                    engine.setPauseAtEndOfMediaItems(false)
                    return@collectLatest
                }

                val maxFadeDuration = (duration - guardWindow).coerceAtLeast(minFade)
                val effectiveDuration = settings.durationMs.toLong()
                    .coerceAtLeast(minFade)
                    .coerceAtMost(maxFadeDuration)

                val transitionPoint = duration - effectiveDuration

                Timber.tag("TransitionDebug").d(
                    "Scheduled %s at %d ms (SongDur: %d). Fade duration: %d ms",
                    settings.mode, transitionPoint, duration, effectiveDuration
                )

                if (transitionPoint <= player.currentPosition) {
                    val remaining = (duration - player.currentPosition).coerceAtLeast(0L)
                    if (remaining > 0L) {
                        val adjustedDuration = remaining.coerceAtMost(effectiveDuration)
                        Timber.tag("TransitionDebug").w("Already past transition point! Triggering immediately.")
                        engine.setPauseAtEndOfMediaItems(shouldPause = true)
                        engine.performTransition(settings.copy(durationMs = adjustedDuration.toInt()))
                    } else {
                        Timber.tag("TransitionDebug").w("Too close to end (%d ms left). Skipping to avoid glitch.", remaining)
                        engine.cancelNext()
                        engine.setPauseAtEndOfMediaItems(shouldPause = false)
                    }
                    return@collectLatest
                }

                // Wait loop with adaptive sleep. 250ms near-end cadence still lands the crossfade
                // within ±125ms of the target — imperceptible for a multi-second overlap, and 5×
                // fewer wakeups in the last second of every track.
                var stallStartTime = 0L
                while (player.currentPosition < transitionPoint && player.playbackState != Player.STATE_ENDED && isActive) {
                    val remaining = transitionPoint - player.currentPosition
                    
                    if (player.playWhenReady && (player.playbackState == Player.STATE_BUFFERING || !player.isPlaying)) {
                        if (stallStartTime == 0L) {
                            stallStartTime = android.os.SystemClock.elapsedRealtime()
                        } else {
                            val elapsedStall = android.os.SystemClock.elapsedRealtime() - stallStartTime
                            if (remaining < 40_000L && elapsedStall > 3000L) {
                                Timber.tag("TransitionDebug").w("Player stalled near track end. Breaking countdown loop to force transition.")
                                break
                            }
                        }
                    } else {
                        stallStartTime = 0L
                    }

                    val sleep = when {
                        remaining > 5000 -> 1000L
                        remaining > 1000 -> 250L
                        else -> 50L
                    }.coerceAtMost(remaining).coerceAtLeast(1L)
                    if (remaining < 2000 && remaining % 500 < 50) {
                        Timber.tag("TransitionDebug").v("Countdown: %d ms to transition", remaining)
                    }
                    delay(sleep)
                }

                // Final check to ensure the job wasn't cancelled while waiting.
                if (isActive) {
                    val remaining = (duration - player.currentPosition).coerceAtLeast(0L)
                    if (remaining > 0L) {
                        val adjustedDuration = remaining.coerceAtMost(effectiveDuration)
                        Timber.tag("TransitionDebug").d("FIRING TRANSITION NOW!")
                        engine.setPauseAtEndOfMediaItems(shouldPause = true)
                        engine.performTransition(settings.copy(durationMs = adjustedDuration.toInt()))
                    } else {
                        Timber.tag("TransitionDebug").w("Too close to end (%d ms left). Skipping to avoid glitch.", remaining)
                        engine.cancelNext()
                        engine.setPauseAtEndOfMediaItems(shouldPause = false)
                    }
                } else {
                    Timber.tag("TransitionDebug").d("Job cancelled before firing.")
                    engine.setPauseAtEndOfMediaItems(shouldPause = false)
                }
            }
        }
    }

    /**
     * Cleans up resources and listeners.
     */
    fun release() {
        Timber.tag("TransitionDebug").d("Releasing controller.")
        transportTransitions.cancel()
        playPauseFadeJob?.cancel()
        playPauseFadeJob = null
        transitionSchedulerJob?.cancel()
        engine.removePlayerSwapListener(swapListener)
        transitionListener?.let { currentObservedPlayer?.removeListener(it) }
        transitionListener = null
        currentObservedPlayer = null
        scope.cancel()
    }
}
