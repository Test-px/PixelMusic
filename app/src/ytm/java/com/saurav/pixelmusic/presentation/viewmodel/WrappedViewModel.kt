package com.saurav.pixelmusic.presentation.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.saurav.pixelmusic.data.model.Song
import com.saurav.pixelmusic.data.preferences.PlaylistPreferencesRepository
import com.saurav.pixelmusic.data.repository.MusicRepository
import com.saurav.pixelmusic.data.stats.PlaybackStatsRepository
import com.saurav.pixelmusic.data.stats.PlaybackStatsRepository.SongPlaybackSummary
import com.saurav.pixelmusic.data.stats.PlaybackStatsRepository.WrappedSummary
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

@HiltViewModel
class WrappedViewModel @Inject constructor(
    private val playbackStatsRepository: PlaybackStatsRepository,
    private val musicRepository: MusicRepository,
    private val playlistPreferencesRepository: PlaylistPreferencesRepository
) : ViewModel() {

    data class WrappedUiState(
        val isLoading: Boolean = true,
        val selectedYear: Int = LocalDate.now().year,
        val summary: WrappedSummary? = null,
        val isSavingPlaylist: Boolean = false,
        val savedPlaylistId: String? = null
    )

    private val _uiState = MutableStateFlow(WrappedUiState())
    val uiState: StateFlow<WrappedUiState> = _uiState.asStateFlow()

    fun load(initialYear: Int? = null) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            runCatching {
                withContext(Dispatchers.IO) {
                    val available = playbackStatsRepository.getAvailableWrappedYears()
                    val targetYear = initialYear?.takeIf { it > 2000 }
                        ?: available.firstOrNull()
                        ?: LocalDate.now().year
                    val songs = musicRepository.getAllSongsOnce()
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
                        name = "PixelMusic Wrapped ${currentSummary.year}",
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

    fun playTopTrack(
        songSummary: SongPlaybackSummary,
        playerViewModel: PlayerViewModel
    ) {
        viewModelScope.launch {
            val resolvedSong = withContext(Dispatchers.IO) {
                val allSongs = musicRepository.getAllSongsOnce()
                allSongs.firstOrNull { it.id == songSummary.songId } ?: run {
                    val ytId = songSummary.songId.removePrefix("youtube_")
                        .takeIf { it.isNotBlank() && songSummary.songId.startsWith("youtube_") }
                    Song.emptySong().copy(
                        id = songSummary.songId,
                        title = songSummary.title,
                        artist = songSummary.artist,
                        albumArtUriString = songSummary.albumArtUri,
                        youtubeId = ytId,
                        contentUriString = if (!ytId.isNullOrBlank()) "youtube://$ytId" else ""
                    )
                }
            }
            playerViewModel.playSong(resolvedSong)
        }
    }
}
