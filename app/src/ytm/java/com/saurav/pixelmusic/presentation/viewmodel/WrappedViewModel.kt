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
        val activeHighlightSongId: String? = null
    )

    private val _uiState = MutableStateFlow(WrappedUiState())
    val uiState: StateFlow<WrappedUiState> = _uiState.asStateFlow()

    private var previewPlayer: ExoPlayer? = null
    private var highlightJob: Job? = null
    private var currentLoadedSongId: String? = null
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

    /**
     * Plays a 14-second highlight snippet of [songSummary] using an isolated private
     * ExoPlayer instance — completely invisible to the MiniPlayer and Now Playing screen.
     */
    fun playBackgroundHighlight(songSummary: SongPlaybackSummary?) {
        if (songSummary == null) {
            stopBackgroundHighlight()
            return
        }
        if (currentLoadedSongId == songSummary.songId && previewPlayer?.isPlaying == true) {
            return
        }
        highlightJob?.cancel()
        currentLoadedSongId = songSummary.songId
        _uiState.update { it.copy(activeHighlightSongId = songSummary.songId) }

        highlightJob = viewModelScope.launch {
            val streamUrl = withContext(Dispatchers.IO) {
                resolveHighlightUri(songSummary)
            } ?: return@launch

            if (!isActive || _uiState.value.isAudioPaused) return@launch

            val player = previewPlayer ?: ExoPlayer.Builder(context)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                        .build(),
                    false
                )
                .build()
                .also { previewPlayer = it }

            var soughtToHighlight = false
            val listener = object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_READY && !soughtToHighlight) {
                        soughtToHighlight = true
                        val dur = player.duration
                        if (dur > 45_000L) {
                            player.seekTo((dur * 0.30).toLong())
                        }
                    }
                }
            }
            player.addListener(listener)
            player.volume = 0f
            player.setMediaItem(MediaItem.fromUri(streamUrl))
            player.prepare()
            player.playWhenReady = !_uiState.value.isAudioPaused

            // Smooth slow fade-in (1.2s)
            val steps = 12
            for (i in 1..steps) {
                if (!isActive) break
                delay(100L)
                if (!_uiState.value.isAudioPaused) {
                    player.volume = (i.toFloat() / steps.toFloat()) * 0.72f
                }
            }

            // Play highlight for ~12.5s
            delay(12_500L)

            // Smooth slow fade-out (1.4s)
            for (i in steps downTo 0) {
                if (!isActive) break
                delay(115L)
                player.volume = (i.toFloat() / steps.toFloat()) * 0.72f
            }

            player.removeListener(listener)
            player.pause()
        }
    }

    fun toggleAudioPause(): Boolean {
        val nextPaused = !_uiState.value.isAudioPaused
        _uiState.update { it.copy(isAudioPaused = nextPaused) }
        previewPlayer?.playWhenReady = !nextPaused
        return nextPaused
    }

    fun setAudioPaused(paused: Boolean) {
        _uiState.update { it.copy(isAudioPaused = paused) }
        previewPlayer?.playWhenReady = !paused
    }

    fun stopBackgroundHighlight() {
        highlightJob?.cancel()
        highlightJob = null
        currentLoadedSongId = null
        _uiState.update { it.copy(activeHighlightSongId = null) }
        runCatching {
            previewPlayer?.stop()
            previewPlayer?.clearMediaItems()
        }
    }

    fun releasePreviewPlayer() {
        stopBackgroundHighlight()
        runCatching { previewPlayer?.release() }
        previewPlayer = null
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
