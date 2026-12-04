package com.saurav.pixelmusic.presentation.viewmodel

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.saurav.pixelmusic.data.preferences.PlaylistPreferencesRepository
import com.saurav.pixelmusic.data.repository.MusicRepository
import com.saurav.pixelmusic.data.stats.PlaybackStatsRepository
import com.saurav.pixelmusic.data.stats.PlaybackStatsRepository.SongPlaybackSummary
import com.saurav.pixelmusic.data.stats.PlaybackStatsRepository.WrappedSummary
import com.saurav.pixelmusic.edition.EditionHooks
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

@HiltViewModel
class WrappedViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val playbackStatsRepository: PlaybackStatsRepository,
    private val musicRepository: MusicRepository,
    private val playlistPreferencesRepository: PlaylistPreferencesRepository,
    private val editionHooks: EditionHooks
) : ViewModel() {

    data class WrappedUiState(
        val isLoading: Boolean = true,
        val selectedYear: Int = LocalDate.now().year,
        val summary: WrappedSummary? = null,
        val isSavingPlaylist: Boolean = false,
        val savedPlaylistId: String? = null,
        val isAudioPaused: Boolean = false,
        val activeHighlightSongId: String? = null,
        val activeTrackTitle: String? = null,
        val activeTrackArtist: String? = null
    )

    private val _uiState = MutableStateFlow(WrappedUiState())
    val uiState: StateFlow<WrappedUiState> = _uiState.asStateFlow()

    private var playerA: ExoPlayer? = null
    private var playerB: ExoPlayer? = null
    private var activeSlotIsA: Boolean = true
    private var djLoopJob: Job? = null
    private var crossfadeJob: Job? = null
    private var currentLoadedSongId: String? = null
    private var lastTrackStartMs: Long = 0L
    private var soundtrackPool: List<SongPlaybackSummary> = emptyList()
    @Volatile
    private var cachedSongs: List<com.saurav.pixelmusic.data.model.Song>? = null

    fun load(initialYear: Int? = null) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            runCatching {
                withContext(Dispatchers.IO) {
                    val available = playbackStatsRepository.getAvailableWrappedYears()
                    val targetYear = initialYear?.takeIf { it > 2000 }
                        ?: available.firstOrNull()
                        ?: LocalDate.now().year
                    val songs = musicRepository.getAllSongsOnce().also { cachedSongs = it }
                    playbackStatsRepository.loadWrappedSummary(targetYear, songs)
                }
            }.onSuccess { wrapped ->
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        selectedYear = wrapped.year,
                        summary = wrapped
                    )
                }
            }.onFailure { throwable ->
                Timber.e(throwable, "Failed to load Wrapped summary")
                _uiState.update { it.copy(isLoading = false) }
            }
        }
    }

    fun selectYear(year: Int) {
        if (year == _uiState.value.selectedYear && _uiState.value.summary != null) return
        stopBackgroundHighlight()
        _uiState.update { it.copy(savedPlaylistId = null) }
        load(initialYear = year)
    }

    fun saveWrappedPlaylist(onResult: (String?) -> Unit) {
        val currentSummary = _uiState.value.summary ?: return
        val songIds = currentSummary.topSongs.map { it.songId }.distinct()
        if (songIds.isEmpty() || _uiState.value.isSavingPlaylist) return

        viewModelScope.launch {
            _uiState.update { it.copy(isSavingPlaylist = true) }
            val createdId = runCatching {
                withContext(Dispatchers.IO) {
                    playlistPreferencesRepository.createPlaylist(
                        name = "PixelWrapped ${currentSummary.year}",
                        songIds = songIds
                    ).id
                }
            }.onFailure { throwable ->
                Timber.e(throwable, "Failed to save Wrapped playlist")
            }.getOrNull()

            _uiState.update {
                it.copy(
                    isSavingPlaylist = false,
                    savedPlaylistId = createdId
                )
            }
            onResult(createdId)
        }
    }

    private fun createIsolatedPlayer(): ExoPlayer {
        return ExoPlayer.Builder(context)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                false
            )
            .build()
    }

    private fun activePlayer(): ExoPlayer? = if (activeSlotIsA) playerA else playerB
    private fun inactivePlayer(): ExoPlayer? = if (activeSlotIsA) playerB else playerA

    /**
     * Starts a continuous shuffled soundtrack from the user's most-listened and recently played
     * tracks, randomly switching songs with a smooth dual-player crossfade while browsing Wrapped.
     */
    fun startWrappedSoundtrack(summary: WrappedSummary) {
        val pool = buildList {
            addAll(summary.topSongs.take(15))
            if (size < 6) {
                val existingIds = mapTo(HashSet()) { it.songId }
                val fallbackSongs = cachedSongs.orEmpty()
                    .sortedByDescending { it.dateAdded }
                    .filter { it.id !in existingIds }
                    .take(10)
                fallbackSongs.forEach { song ->
                    add(
                        SongPlaybackSummary(
                            songId = song.id,
                            title = song.title,
                            artist = song.artist,
                            albumArtUri = song.albumArtUriString,
                            totalDurationMs = song.duration,
                            playCount = 1
                        )
                    )
                }
            }
        }
        if (pool.isEmpty()) return
        soundtrackPool = pool
        if (djLoopJob?.isActive == true) return

        djLoopJob = viewModelScope.launch {
            while (isActive) {
                if (!_uiState.value.isAudioPaused) {
                    val nextSong = pickRandomNextSong()
                    if (nextSong != null) {
                        crossfadeToSong(nextSong)
                    }
                }
                // Let each track play smoothly for ~18–22 seconds before crossfading to a new random pick
                val holdMs = (18_000L..22_000L).random()
                var elapsed = 0L
                while (elapsed < holdMs && isActive) {
                    delay(500L)
                    if (!_uiState.value.isAudioPaused) {
                        elapsed += 500L
                    }
                }
            }
        }
    }

    /**
     * Optionally triggers an early smooth crossfade to a new random top/recent song when the user
     * browses to a new slide (rate-limited so rapid swiping doesn't cut audio abruptly).
     */
    fun onWrappedPageBrowsed() {
        if (_uiState.value.isAudioPaused || soundtrackPool.size <= 1) return
        val now = System.currentTimeMillis()
        if (now - lastTrackStartMs < 7_500L) return
        val nextSong = pickRandomNextSong() ?: return
        crossfadeJob?.cancel()
        crossfadeJob = viewModelScope.launch {
            crossfadeToSong(nextSong)
        }
    }

    private fun pickRandomNextSong(): SongPlaybackSummary? {
        if (soundtrackPool.isEmpty()) return null
        if (soundtrackPool.size == 1) return soundtrackPool.first()
        val candidates = soundtrackPool.filter { it.songId != currentLoadedSongId }
        return (if (candidates.isNotEmpty()) candidates else soundtrackPool).random()
    }

    private suspend fun crossfadeToSong(songSummary: SongPlaybackSummary) {
        val streamUrl = withContext(Dispatchers.IO) {
            resolveHighlightUri(songSummary)
        } ?: return

        if (_uiState.value.isAudioPaused) return

        val outgoing = activePlayer()
        val incoming = inactivePlayer() ?: createIsolatedPlayer().also {
            if (activeSlotIsA) playerB = it else playerA = it
        }

        currentLoadedSongId = songSummary.songId
        lastTrackStartMs = System.currentTimeMillis()
        _uiState.update {
            it.copy(
                activeHighlightSongId = songSummary.songId,
                activeTrackTitle = songSummary.title,
                activeTrackArtist = songSummary.artist
            )
        }

        var soughtToHook = false
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY && !soughtToHook) {
                    soughtToHook = true
                    val dur = incoming.duration
                    if (dur > 45_000L) {
                        incoming.seekTo((dur * 0.28).toLong())
                    }
                }
            }
        }
        incoming.addListener(listener)
        incoming.volume = 0f
        incoming.setMediaItem(MediaItem.fromUri(streamUrl))
        incoming.prepare()
        incoming.playWhenReady = !_uiState.value.isAudioPaused

        // Swap active slot so pause/resume controls the new incoming player
        activeSlotIsA = !activeSlotIsA

        val targetVol = 0.72f
        val startOutgoingVol = outgoing?.volume ?: 0f
        val steps = 22
        for (i in 1..steps) {
            delay(100L)
            if (_uiState.value.isAudioPaused) break
            val progress = i.toFloat() / steps.toFloat()
            incoming.volume = progress * targetVol
            if (outgoing != null && startOutgoingVol > 0f) {
                outgoing.volume = (1f - progress) * startOutgoingVol
            }
        }
        incoming.removeListener(listener)
        runCatching {
            outgoing?.volume = 0f
            outgoing?.pause()
            outgoing?.clearMediaItems()
        }
    }

    fun toggleAudioPause(): Boolean {
        val nextPaused = !_uiState.value.isAudioPaused
        _uiState.update { it.copy(isAudioPaused = nextPaused) }
        activePlayer()?.playWhenReady = !nextPaused
        if (nextPaused) {
            inactivePlayer()?.playWhenReady = false
        }
        return nextPaused
    }

    fun setAudioPaused(paused: Boolean) {
        _uiState.update { it.copy(isAudioPaused = paused) }
        activePlayer()?.playWhenReady = !paused
        if (paused) {
            inactivePlayer()?.playWhenReady = false
        }
    }

    fun stopBackgroundHighlight() {
        djLoopJob?.cancel()
        djLoopJob = null
        crossfadeJob?.cancel()
        crossfadeJob = null
        currentLoadedSongId = null
        _uiState.update {
            it.copy(
                activeHighlightSongId = null,
                activeTrackTitle = null,
                activeTrackArtist = null
            )
        }
        runCatching {
            playerA?.stop()
            playerA?.clearMediaItems()
            playerB?.stop()
            playerB?.clearMediaItems()
        }
    }

    fun releasePreviewPlayer() {
        stopBackgroundHighlight()
        runCatching { playerA?.release() }
        runCatching { playerB?.release() }
        playerA = null
        playerB = null
    }

    private suspend fun resolveHighlightUri(songSummary: SongPlaybackSummary): String? {
        val allSongs = cachedSongs
            ?: runCatching { musicRepository.getAllSongsOnce().also { cachedSongs = it } }.getOrDefault(emptyList())
        val localMatch = allSongs.firstOrNull { it.id == songSummary.songId }
        val localUri = localMatch?.contentUriString?.takeIf {
            it.isNotBlank() && !it.startsWith("youtube://")
        }
        if (localUri != null) return localUri

        val ytId = localMatch?.youtubeId?.takeIf { it.isNotBlank() }
            ?: songSummary.songId.removePrefix("youtube_")
                .takeIf { it.isNotBlank() && songSummary.songId.startsWith("youtube_") }
            ?: return null

        val ytUrl = editionHooks.resolveYoutubePlayerUrl(
            context = context,
            youtubeId = ytId,
            title = songSummary.title,
            artist = songSummary.artist,
            allowLocal = true
        )
        if (!ytUrl.isNullOrBlank()) return ytUrl

        return editionHooks.resolveJioSaavnFallbackUrl(
            youtubeId = ytId,
            title = songSummary.title,
            artist = songSummary.artist,
            durationMs = localMatch?.duration ?: 0L,
            preferKbps = 128
        )
    }

    override fun onCleared() {
        releasePreviewPlayer()
        super.onCleared()
    }
}
