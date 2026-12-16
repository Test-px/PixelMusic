package com.saurav.pixelmusic.data.lastfm

import androidx.media3.common.MediaItem
import kotlinx.coroutines.*
import timber.log.Timber
import kotlin.math.min

class ScrobbleManager(
    private val scope: CoroutineScope,
    var minSongDuration: Int = 30,
    var scrobbleDelayPercent: Float = 0.5f,
    var scrobbleDelaySeconds: Int = 180
) {
    private var scrobbleJob: Job? = null
    private var scrobbleRemainingMillis: Long = 0L
    private var scrobbleTimerStartedAt: Long = 0L
    private var songStartedAt: Long = 0L
    private var songStarted = false

    // Last.fm
    var useNowPlaying = true
    var scrobblingEnabled = false

    // Libre.fm
    var libreFmUseNowPlaying = true
    var libreFmScrobblingEnabled = false

    // ListenBrainz
    var listenBrainzUseNowPlaying = true
    var listenBrainzScrobblingEnabled = false

    private var currentMediaItem: MediaItem? = null
    private var currentDurationMs: Long = 0L

    private fun hasAnyScrobblerEnabled(): Boolean =
        scrobblingEnabled || libreFmScrobblingEnabled || listenBrainzScrobblingEnabled

    private fun hasAnyNowPlayingEnabled(): Boolean =
        (scrobblingEnabled && useNowPlaying) ||
            (libreFmScrobblingEnabled && libreFmUseNowPlaying) ||
            (listenBrainzScrobblingEnabled && listenBrainzUseNowPlaying)

    fun destroy() {
        scrobbleJob?.cancel()
        scrobbleRemainingMillis = 0L
        scrobbleTimerStartedAt = 0L
        songStartedAt = 0L
        songStarted = false
        currentMediaItem = null
        currentDurationMs = 0L
    }

    fun onSongStart(mediaItem: MediaItem, durationMs: Long) {
        val artist = mediaItem.mediaMetadata.artist?.toString() ?: ""
        val title = mediaItem.mediaMetadata.title?.toString() ?: ""
        if (artist.isBlank() || title.isBlank()) return

        currentMediaItem = mediaItem
        currentDurationMs = durationMs

        songStartedAt = System.currentTimeMillis() / 1000
        songStarted = true
        startScrobbleTimer(mediaItem, durationMs)
        if (hasAnyNowPlayingEnabled()) {
            updateNowPlaying(mediaItem, durationMs)
        }
    }

    fun onSongResume(mediaItem: MediaItem) {
        currentMediaItem = mediaItem
        resumeScrobbleTimer(mediaItem)
    }

    fun onSongPause() {
        pauseScrobbleTimer()
    }

    fun onSongStop() {
        val wasPlaying = songStarted
        stopScrobbleTimer()
        songStarted = false
        currentMediaItem = null
        currentDurationMs = 0L
        if (wasPlaying && listenBrainzScrobblingEnabled && listenBrainzUseNowPlaying && !ListenBrainz.token.isNullOrBlank()) {
            scope.launch(Dispatchers.IO) {
                ListenBrainz.clearNowPlaying()
            }
        }
    }

    private fun startScrobbleTimer(mediaItem: MediaItem, durationMs: Long) {
        scrobbleJob?.cancel()
        scrobbleJob = null

        val durationSec = (durationMs / 1000).toInt()
        if (durationSec <= minSongDuration) {
            Timber.tag("ScrobbleManager").d("Song too short to scrobble: ${durationSec}s <= min ${minSongDuration}s")
            return
        }

        val threshold = durationSec * 1000L * scrobbleDelayPercent
        scrobbleRemainingMillis = min(threshold.toLong(), scrobbleDelaySeconds * 1000L)

        if (scrobbleRemainingMillis <= 0) {
            if (hasAnyScrobblerEnabled()) {
                scrobbleSong(mediaItem, durationMs)
            }
            return
        }
        scrobbleTimerStartedAt = System.currentTimeMillis()
        scrobbleJob = scope.launch {
            delay(scrobbleRemainingMillis)
            if (hasAnyScrobblerEnabled()) {
                scrobbleSong(mediaItem, durationMs)
            }
            scrobbleJob = null
        }
    }

    private fun pauseScrobbleTimer() {
        scrobbleJob?.cancel()
        scrobbleJob = null
        if (scrobbleTimerStartedAt != 0L) {
            val elapsed = System.currentTimeMillis() - scrobbleTimerStartedAt
            scrobbleRemainingMillis -= elapsed
            if (scrobbleRemainingMillis < 0) scrobbleRemainingMillis = 0
            scrobbleTimerStartedAt = 0L
        }
    }

    private fun resumeScrobbleTimer(mediaItem: MediaItem) {
        if (scrobbleRemainingMillis <= 0) return
        if (scrobbleJob != null) return // Already running, do not reset/extend
        scrobbleTimerStartedAt = System.currentTimeMillis()
        scrobbleJob = scope.launch {
            delay(scrobbleRemainingMillis)
            if (hasAnyScrobblerEnabled()) {
                scrobbleSong(mediaItem, currentDurationMs)
            }
            scrobbleJob = null
        }
    }

    private fun stopScrobbleTimer() {
        scrobbleJob?.cancel()
        scrobbleJob = null
        scrobbleRemainingMillis = 0
    }

    private fun scrobbleSong(mediaItem: MediaItem, durationMs: Long) {
        val artist = mediaItem.mediaMetadata.artist?.toString() ?: ""
        val title = mediaItem.mediaMetadata.title?.toString() ?: ""
        val album = mediaItem.mediaMetadata.albumTitle?.toString()
        val durationSec = (durationMs / 1000).toInt()
        val startedAt = songStartedAt

        if (scrobblingEnabled && LastFM.isInitialized() && !LastFM.sessionKey.isNullOrEmpty()) {
            scope.launch(Dispatchers.IO) {
                LastFM.scrobble(
                    artist = artist,
                    track = title,
                    duration = durationSec,
                    timestamp = startedAt,
                    album = album
                ).onSuccess {
                    Timber.tag("ScrobbleManager").d("Last.fm scrobbled: $title by $artist")
                }.onFailure { e ->
                    Timber.tag("ScrobbleManager").e(e, "Last.fm failed to scrobble: $title")
                }
            }
        }

        if (libreFmScrobblingEnabled && !LibreFM.sessionKey.isNullOrEmpty()) {
            scope.launch(Dispatchers.IO) {
                LibreFM.scrobble(
                    artist = artist,
                    track = title,
                    duration = durationSec,
                    timestamp = startedAt,
                    album = album
                ).onSuccess {
                    Timber.tag("ScrobbleManager").d("Libre.fm scrobbled: $title by $artist")
                }.onFailure { e ->
                    Timber.tag("ScrobbleManager").e(e, "Libre.fm failed to scrobble: $title")
                }
            }
        }

        if (listenBrainzScrobblingEnabled && !ListenBrainz.token.isNullOrEmpty()) {
            scope.launch(Dispatchers.IO) {
                ListenBrainz.scrobble(
                    artist = artist,
                    track = title,
                    timestampSec = startedAt,
                    album = album,
                    durationMs = durationMs
                ).onSuccess {
                    Timber.tag("ScrobbleManager").d("ListenBrainz submitted listen: $title by $artist")
                }.onFailure { e ->
                    Timber.tag("ScrobbleManager").e(e, "ListenBrainz failed to submit listen: $title")
                }
            }
        }
    }

    private fun updateNowPlaying(mediaItem: MediaItem, durationMs: Long) {
        val artist = mediaItem.mediaMetadata.artist?.toString() ?: ""
        val title = mediaItem.mediaMetadata.title?.toString() ?: ""
        val album = mediaItem.mediaMetadata.albumTitle?.toString()
        val durationSec = (durationMs / 1000).toInt()

        if (scrobblingEnabled && useNowPlaying && LastFM.isInitialized() && !LastFM.sessionKey.isNullOrEmpty()) {
            scope.launch(Dispatchers.IO) {
                LastFM.updateNowPlaying(
                    artist = artist,
                    track = title,
                    album = album,
                    duration = durationSec
                ).onSuccess {
                    Timber.tag("ScrobbleManager").d("Last.fm updated now playing: $title")
                }.onFailure { e ->
                    Timber.tag("ScrobbleManager").e(e, "Last.fm failed to update now playing: $title")
                }
            }
        }

        if (libreFmScrobblingEnabled && libreFmUseNowPlaying && !LibreFM.sessionKey.isNullOrEmpty()) {
            scope.launch(Dispatchers.IO) {
                LibreFM.updateNowPlaying(
                    artist = artist,
                    track = title,
                    album = album,
                    duration = durationSec
                ).onSuccess {
                    Timber.tag("ScrobbleManager").d("Libre.fm updated now playing: $title")
                }.onFailure { e ->
                    Timber.tag("ScrobbleManager").e(e, "Libre.fm failed to update now playing: $title")
                }
            }
        }

        if (listenBrainzScrobblingEnabled && listenBrainzUseNowPlaying && !ListenBrainz.token.isNullOrEmpty()) {
            scope.launch(Dispatchers.IO) {
                ListenBrainz.updateNowPlaying(
                    artist = artist,
                    track = title,
                    album = album,
                    durationMs = durationMs
                ).onSuccess {
                    Timber.tag("ScrobbleManager").d("ListenBrainz updated playing_now: $title")
                }.onFailure { e ->
                    Timber.tag("ScrobbleManager").e(e, "ListenBrainz failed to update playing_now: $title")
                }
            }
        }
    }

    fun onPlayerStateChanged(isPlaying: Boolean, mediaItem: MediaItem?, durationMs: Long) {
        if (mediaItem == null) {
            onSongStop()
            return
        }

        val artist = mediaItem.mediaMetadata.artist?.toString() ?: ""
        val title = mediaItem.mediaMetadata.title?.toString() ?: ""
        if (artist.isBlank() || title.isBlank()) {
            onSongStop()
            return
        }

        if (isPlaying) {
            val isSameSong = currentMediaItem?.mediaId == mediaItem.mediaId
            val needsStart = !songStarted || !isSameSong || (currentDurationMs <= minSongDuration * 1000L && durationMs > minSongDuration * 1000L)
            if (needsStart) {
                onSongStart(mediaItem, durationMs)
            } else {
                onSongResume(mediaItem)
            }
        } else {
            onSongPause()
        }
    }
}
