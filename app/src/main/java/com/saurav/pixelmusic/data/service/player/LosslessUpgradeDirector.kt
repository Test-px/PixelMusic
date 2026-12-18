package com.saurav.pixelmusic.data.service.player

import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.saurav.pixelmusic.edition.LosslessUpgradeCandidate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos

/**
 * Ported from Mochy's QualityUpgradeDirector:
 * While a song fast-starts on YouTube Music, resolves a lossless stream from Telegram/add-ons
 * off the main thread, caches it for future plays, loads it on a muted standby ExoPlayer,
 * verifies decoder support & duration match, aligns the two clocks, promotes the lossless
 * player to MediaSession, and runs a 600ms raised-cosine crossfade with zero gap.
 */
enum class LosslessUpgradeStatus {
    IDLE,
    SEARCHING,
    BUFFERING,
    UPGRADED,
    UNAVAILABLE,
}

data class LosslessUpgradeUiState(
    val mediaId: String? = null,
    val status: LosslessUpgradeStatus = LosslessUpgradeStatus.IDLE,
    val sourceName: String? = null,
    val formatLabel: String? = null,
)

@OptIn(UnstableApi::class)
internal class LosslessUpgradeDirector(
    private val scopeProvider: () -> CoroutineScope,
    private val host: Host,
) {
    interface Host {
        val currentPlayer: ExoPlayer
        fun canSwap(): Boolean
        fun tailReservedMs(): Long
        suspend fun find(
            youtubeId: String,
            title: String,
            artist: String,
            durationMs: Long,
            album: String,
            excludedSourceKeys: Set<String> = emptySet(),
        ): LosslessUpgradeCandidate?
        fun createStandby(
            mediaId: String,
            youtubeId: String,
            candidate: LosslessUpgradeCandidate,
            positionMs: Long,
        ): ExoPlayer?
        fun promote(
            standby: ExoPlayer,
            outgoing: ExoPlayer,
            youtubeId: String,
            candidate: LosslessUpgradeCandidate,
        )
        fun onCandidateFailed(
            youtubeId: String,
            candidate: LosslessUpgradeCandidate,
        )
        fun finish(outgoing: ExoPlayer)
        fun discard(standby: ExoPlayer)
    }

    @Volatile
    var isSwapping: Boolean = false
        private set

    private val _upgradeState = MutableStateFlow(LosslessUpgradeUiState())
    val upgradeState: StateFlow<LosslessUpgradeUiState> = _upgradeState.asStateFlow()

    private var job: Job? = null
    private var targetMediaId: String? = null
    private val missedAt = ConcurrentHashMap<String, Long>()

    fun start(
        mediaId: String,
        youtubeId: String,
        title: String,
        artist: String,
        durationMs: Long,
        album: String,
    ) {
        if (targetMediaId == mediaId && job?.isActive == true) return
        val missed = missedAt[youtubeId]
        if (missed != null && System.currentTimeMillis() - missed < MissedMemoryMs) return

        cancel()
        targetMediaId = mediaId
        job = scopeProvider().launch {
            try {
                runUpgrade(mediaId, youtubeId, title, artist, durationMs, album)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.tag(TAG).w(e, "Lossless upgrade stopped for %s", youtubeId)
            }
        }
    }

    fun cancel() {
        job?.cancel()
        job = null
        targetMediaId = null
        isSwapping = false
        _upgradeState.value = LosslessUpgradeUiState()
    }

    fun clearMissMemory() {
        missedAt.clear()
    }

    private suspend fun runUpgrade(
        mediaId: String,
        youtubeId: String,
        title: String,
        artist: String,
        durationMs: Long,
        album: String,
    ) {
        val failedSourceKeys = LinkedHashSet<String>()
        var promoted = false
        var attempt = 0

        try {
            while (currentCoroutineContext().isActive && attempt < MaxProviderAttempts) {
                attempt++
                _upgradeState.value = LosslessUpgradeUiState(
                    mediaId = mediaId,
                    status = LosslessUpgradeStatus.SEARCHING,
                )
                val candidate = withContext(Dispatchers.IO) {
                    runCatching {
                        host.find(youtubeId, title, artist, durationMs, album, failedSourceKeys.toSet())
                    }.getOrNull()
                }
                if (candidate == null) {
                    Log.i(TAG, "No lossless match for $youtubeId (tried=${failedSourceKeys.size})")
                    break
                }

                val outgoing = host.currentPlayer
                if (outgoing.currentMediaItem?.mediaId != mediaId) return

                val candidateKey = candidate.sourceKey.ifBlank { candidate.sourceName }
                var standby: ExoPlayer? = null
                var tryNextProvider = false

                try {
                    _upgradeState.value = LosslessUpgradeUiState(
                        mediaId = mediaId,
                        status = LosslessUpgradeStatus.BUFFERING,
                        sourceName = candidate.sourceName,
                        formatLabel = candidate.formatLabel,
                    )
                    Log.i(TAG, "Preparing lossless standby for $youtubeId (${candidate.formatLabel} via ${candidate.sourceName})")
                    val loadStartMs = SystemClock.elapsedRealtime()
                    val loading = host.createStandby(
                        mediaId = mediaId,
                        youtubeId = youtubeId,
                        candidate = candidate,
                        positionMs = (outgoing.currentPosition + LoadLeadMs).coerceAtLeast(0L),
                    )
                    if (loading == null) {
                        if (host.currentPlayer.currentMediaItem?.mediaId != mediaId) return
                        tryNextProvider = true
                        continue
                    }
                    standby = loading

                    if (!awaitReady(loading, ReadyTimeoutMs)) {
                        Log.i(TAG, "Standby lossless player timed out / errored for $youtubeId via ${candidate.sourceName} (state=${loading.playbackState}, err=${loading.playerError?.errorCodeName}); falling back")
                        tryNextProvider = true
                        continue
                    }
                    val bufferElapsedMs = SystemClock.elapsedRealtime() - loadStartMs
                    if (!loading.currentTracks.isTypeSupported(C.TRACK_TYPE_AUDIO, true)) {
                        Log.i(TAG, "Device cannot decode lossless standby track for $youtubeId via ${candidate.sourceName}; falling back")
                        tryNextProvider = true
                        continue
                    }
                    if (!durationMatches(outgoing.duration, loading.duration)) {
                        Log.i(TAG, "Lossless duration mismatch for $youtubeId via ${candidate.sourceName} (main=${outgoing.duration}, lossless=${loading.duration}); falling back")
                        tryNextProvider = true
                        continue
                    }

                    val crossfade = if (bufferElapsedMs > SlowStreamThresholdMs) {
                        Log.i(TAG, "Slow lossless stream (${bufferElapsedMs}ms); using fast direct switch for $youtubeId")
                        seekForDirectSwitch(loading, outgoing, mediaId)
                    } else {
                        lineUp(loading, outgoing, mediaId)
                    }
                    if (crossfade == null) {
                        Log.i(TAG, "Could not align lossless standby for $youtubeId via ${candidate.sourceName}")
                        if (loading.playerError != null) {
                            tryNextProvider = true
                            continue
                        }
                        break
                    }

                    val drift = abs(loading.currentPosition - outgoing.currentPosition)
                    if (host.currentPlayer !== outgoing || !host.canSwap() ||
                        !outgoing.isPlaying || !loading.isPlaying ||
                        outgoing.currentMediaItem?.mediaId != mediaId ||
                        loading.currentMediaItem?.mediaId != mediaId ||
                        drift > MaxPromoteDriftMs
                    ) {
                        Log.i(TAG, "Promote gate skipped for $youtubeId (drift=${drift}ms, mainPlaying=${outgoing.isPlaying}, copyPlaying=${loading.isPlaying})")
                        break
                    }

                    isSwapping = true
                    val targetVol = outgoing.volume.coerceIn(0.05f, 1f)
                    host.promote(loading, outgoing, youtubeId, candidate)
                    promoted = true
                    _upgradeState.value = LosslessUpgradeUiState(
                        mediaId = mediaId,
                        status = LosslessUpgradeStatus.UPGRADED,
                        sourceName = candidate.sourceName,
                        formatLabel = candidate.formatLabel,
                    )
                    if (crossfade) {
                        fade(loading, outgoing, targetVol)
                    } else {
                        loading.volume = targetVol
                        outgoing.volume = 0f
                    }
                    Log.i(TAG, "Upgraded $youtubeId to ${candidate.formatLabel} (${candidate.sourceName}, drift=${drift}ms, crossfade=$crossfade)")
                    host.finish(outgoing)
                    return
                } finally {
                    isSwapping = false
                    if (!promoted) {
                        standby?.let(host::discard)
                        if (tryNextProvider) {
                            if (candidateKey.isNotBlank()) failedSourceKeys.add(candidateKey)
                            host.onCandidateFailed(youtubeId, candidate)
                        }
                    }
                }
            }
        } finally {
            isSwapping = false
            if (!promoted && currentCoroutineContext().isActive) {
                missedAt[youtubeId] = System.currentTimeMillis()
                _upgradeState.value = LosslessUpgradeUiState(
                    mediaId = mediaId,
                    status = LosslessUpgradeStatus.UNAVAILABLE,
                )
            }
        }
    }

    private suspend fun lineUp(copy: ExoPlayer, main: ExoPlayer, mediaId: String): Boolean? {
        var startLatencyMs = FirstStartLatencyMs
        var leadMs = StartLeadMs
        var lastError = Long.MAX_VALUE
        repeat(MaxTries) {
            if (!awaitPlayable(copy, main, mediaId)) return null
            lastError = Long.MAX_VALUE
            var missedByMs = 0L
            val drift = startTogether(copy, main, startLatencyMs, leadMs) { missedByMs = it }
            if (copy.playerError != null) return null
            if (drift == null) {
                leadMs = maxOf(leadMs * 2, leadMs + missedByMs + StartLeadMs).coerceAtMost(MaxLeadMs)
                return@repeat
            }
            if (abs(drift) > ClockToleranceMs) {
                lastError = drift
                val correction = (drift / 2).coerceIn(-MaxStartCorrectionMs, MaxStartCorrectionMs)
                startLatencyMs = (startLatencyMs - correction).coerceIn(0L, StartLeadMs - WaitPollMs)
                return@repeat
            }
            return true
        }
        if (abs(lastError) <= LooseToleranceMs) {
            return true
        }
        return seekForDirectSwitch(copy, main, mediaId)
    }

    private suspend fun seekForDirectSwitch(copy: ExoPlayer, main: ExoPlayer, mediaId: String): Boolean? {
        if (host.currentPlayer !== main || main.currentMediaItem?.mediaId != mediaId ||
            !main.isPlaying || !host.canSwap() || copy.playerError != null ||
            main.duration <= 0L || copy.duration <= 0L ||
            !durationMatches(main.duration, copy.duration)
        ) return null

        copy.pause()
        val targetPos = (main.currentPosition + DirectSwitchLeadMs)
            .coerceIn(0L, (copy.duration - 1L).coerceAtLeast(0L))
        copy.seekTo(targetPos)
        if (!awaitReady(copy, DirectSwitchSeekTimeoutMs)) return null
        if (host.currentPlayer !== main || main.currentMediaItem?.mediaId != mediaId ||
            !main.isPlaying || !host.canSwap() || copy.playerError != null ||
            copy.currentMediaItem?.mediaId != mediaId
        ) return null

        copy.play()
        val startPos = copy.currentPosition
        withTimeoutOrNull(DirectSwitchPlayTimeoutMs) {
            while (!copy.isPlaying || copy.currentPosition <= startPos) {
                if (copy.playerError != null || !main.isPlaying) return@withTimeoutOrNull null
                delay(FrameMs)
            }
            true
        } ?: return null

        val drift = abs(copy.currentPosition - main.currentPosition)
        if (drift > MaxPromoteDriftMs) return null
        return drift <= LooseToleranceMs
    }

    private suspend fun awaitPlayable(copy: ExoPlayer, main: ExoPlayer, mediaId: String): Boolean {
        while (true) {
            if (host.currentPlayer !== main || main.currentMediaItem?.mediaId != mediaId) return false
            if (main.isPlaying && host.canSwap()) break
            if (copy.playWhenReady) copy.pause()
            delay(WaitPollMs)
        }
        val duration = main.duration
        return duration <= 0L || duration - main.currentPosition > host.tailReservedMs() + MinRoomMs
    }

    private suspend fun startTogether(
        copy: ExoPlayer,
        main: ExoPlayer,
        startLatencyMs: Long,
        leadMs: Long,
        onMissedStart: (latenessMs: Long) -> Unit,
    ): Long? {
        copy.pause()
        val mainPosition = main.currentPosition
        val preparedSpot = copy.currentPosition
        val spot = if (copy.playbackState == Player.STATE_READY &&
            preparedSpot in (mainPosition + leadMs)..(mainPosition + MaxLeadMs)
        ) {
            preparedSpot
        } else {
            val target = mainPosition + leadMs
            copy.seekTo(target)
            if (!awaitReady(copy, SeekTimeoutMs)) return null
            target
        }

        val startAt = spot - startLatencyMs
        val lateness = main.currentPosition - startAt
        if (lateness > 0L) {
            onMissedStart(lateness)
            return null
        }
        while (main.isPlaying) {
            val left = startAt - main.currentPosition
            if (left <= 0L) break
            delay(if (left > 24L) (left - 12L).coerceAtMost(WaitPollMs) else 1L)
        }
        if (!main.isPlaying) return null

        copy.play()
        val started = withTimeoutOrNull(PlayTimeoutMs) {
            while (!copy.isPlaying) {
                if (copy.playerError != null || !main.isPlaying) return@withTimeoutOrNull null
                delay(FrameMs)
            }
            true
        }
        if (started == null) return null

        val settleUntil = SystemClock.elapsedRealtime() + SettleMs
        while (SystemClock.elapsedRealtime() < settleUntil) {
            if (!copy.isPlaying || !main.isPlaying) return null
            delay(FrameMs)
        }

        val drifts = ArrayList<Long>(DriftSamples)
        repeat(DriftSamples) {
            if (!copy.isPlaying || !main.isPlaying) return null
            drifts += copy.currentPosition - main.currentPosition
            delay(FrameMs)
        }
        drifts.sort()
        return drifts[drifts.size / 2]
    }

    private suspend fun fade(copy: ExoPlayer, outgoing: ExoPlayer, targetVol: Float) {
        var heardMs = 0L
        var last = SystemClock.elapsedRealtime()
        while (heardMs < FadeMs) {
            delay(FrameMs)
            val now = SystemClock.elapsedRealtime()
            if (!copy.playWhenReady || copy.playbackState != Player.STATE_READY) break
            if (abs(copy.currentPosition - outgoing.currentPosition) > BrokenAlignmentMs) break
            if (copy.isPlaying) heardMs += now - last
            last = now
            val progress = (heardMs.toFloat() / FadeMs).coerceIn(0f, 1f)
            val share = ((1.0 - cos(PI * progress)) / 2.0).toFloat()
            copy.volume = (share * targetVol).coerceIn(0f, 1f)
            outgoing.volume = ((1f - share) * targetVol).coerceIn(0f, 1f)
        }
        copy.volume = targetVol
        outgoing.volume = 0f
    }

    private suspend fun awaitReady(player: ExoPlayer, timeoutMs: Long): Boolean =
        withTimeoutOrNull(timeoutMs) {
            while (player.playbackState != Player.STATE_READY) {
                if (player.playerError != null ||
                    player.playbackState == Player.STATE_IDLE ||
                    player.playbackState == Player.STATE_ENDED
                ) {
                    return@withTimeoutOrNull false
                }
                delay(WaitPollMs)
            }
            true
        } ?: false

    private fun durationMatches(playingMs: Long, copyMs: Long): Boolean =
        playingMs > 0L && copyMs > 0L &&
            abs(playingMs - copyMs) <= (playingMs / 40).coerceIn(1_500L, MaxDurationDiffMs)

    private companion object {
        const val TAG = "LosslessUpgrade"
        const val MissedMemoryMs = 15 * 60_000L
        const val MaxDurationDiffMs = 5_000L
        const val LoadLeadMs = 3_000L
        const val ReadyTimeoutMs = 22_000L
        const val SlowStreamThresholdMs = 4_000L
        const val SeekTimeoutMs = 8_000L
        const val PlayTimeoutMs = 1_500L
        const val StartLeadMs = 800L
        const val MaxLeadMs = 5_000L
        const val FirstStartLatencyMs = 80L
        const val MaxStartCorrectionMs = 100L
        const val SettleMs = 1_200L
        const val DriftSamples = 25
        const val MaxProviderAttempts = 8
        const val MaxTries = 3
        const val ClockToleranceMs = 35L
        const val LooseToleranceMs = 80L
        const val MaxPromoteDriftMs = 250L
        const val DirectSwitchLeadMs = 1_500L
        const val DirectSwitchSeekTimeoutMs = 12_000L
        const val DirectSwitchPlayTimeoutMs = 4_000L
        const val MinRoomMs = 8_000L
        const val FadeMs = 600L
        const val BrokenAlignmentMs = 250L
        const val FrameMs = 16L
        const val WaitPollMs = 50L
    }
}
