package com.saurav.pixelmusic.presentation.viewmodel

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.saurav.pixelmusic.data.model.Song
import com.saurav.pixelmusic.data.preferences.PlaylistPreferencesRepository
import com.saurav.pixelmusic.data.remote.youtube.toNativeSong
import com.saurav.pixelmusic.data.repository.MusicRepository
import com.saurav.pixelmusic.data.stats.PlaybackStatsRepository
import com.saurav.pixelmusic.data.stats.PlaybackStatsRepository.PlaybackEvent
import com.saurav.pixelmusic.data.stats.PlaybackStatsRepository.SongPlaybackSummary
import com.saurav.pixelmusic.data.stats.PlaybackStatsRepository.WrappedSummary
import com.saurav.pixelmusic.edition.EditionHooks
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import saurav.shru.pixelmusic.innertube.YouTube
import java.time.Instant
import java.time.LocalDate
import java.time.Month
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import javax.inject.Inject
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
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
        val artistArtUrls: Map<String, String> = emptyMap(),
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
    private var prefetchJob: Job? = null
    private val transitionMutex = Mutex()
    private var currentLoadedSongId: String? = null
    private var lastTrackStartMs: Long = 0L
    private var soundtrackPool: List<SongPlaybackSummary> = emptyList()
    private var userManuallyPaused: Boolean = false

    @Volatile
    private var preResolvedNext: Pair<SongPlaybackSummary, String>? = null

    @Volatile
    private var cachedSongs: List<com.saurav.pixelmusic.data.model.Song>? = null

    companion object {
        private const val TARGET_VOLUME = 0.78f
        private const val CROSSFADE_STEPS = 48
        private const val CROSSFADE_STEP_MS = 50L // 2.4s smooth equal-power crossfade
        private const val READY_TIMEOUT_MS = 9_000L
        private const val PAGE_BROWSE_MIN_HOLD_MS = 10_000L
    }

    fun load(initialYear: Int? = null) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            runCatching {
                withContext(Dispatchers.IO) {
                    val localSongs = runCatching { musicRepository.getAllSongsOnce() }.getOrDefault(emptyList())
                    val localArtists = runCatching { musicRepository.getAllArtistsOnce() }.getOrDefault(emptyList())
                    val (ytSongs, ytHistoryEvents, artistArtMap) = fetchYoutubeWrappedData(localSongs, localArtists)
                    if (ytSongs.isNotEmpty()) {
                        runCatching { musicRepository.insertYoutubeSongs(ytSongs) }
                    }
                    val mergedSongs = (localSongs + ytSongs)
                        .distinctBy { it.id }
                        .also { cachedSongs = it }

                    val available = playbackStatsRepository.getAvailableWrappedYears(ytHistoryEvents)
                    val targetYear = initialYear?.takeIf { it > 2000 }
                        ?: available.firstOrNull()
                        ?: LocalDate.now().year
                    val summary = playbackStatsRepository.loadWrappedSummary(
                        year = targetYear,
                        songs = mergedSongs,
                        extraEvents = ytHistoryEvents
                    )
                    summary to artistArtMap
                }
            }.onSuccess { (wrapped, artistArtMap) ->
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        selectedYear = wrapped.year,
                        summary = wrapped,
                        artistArtUrls = artistArtMap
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

    private suspend fun fetchYoutubeWrappedData(
        localSongs: List<Song>,
        localArtists: List<com.saurav.pixelmusic.data.model.Artist>
    ): Triple<List<Song>, List<PlaybackEvent>, Map<String, String>> = coroutineScope {
        val zoneId = ZoneId.systemDefault()
        val now = Instant.now()
        val nowMillis = now.toEpochMilli()
        val currentYear = LocalDate.now(zoneId).year
        val yearStartMillis = LocalDate.of(currentYear, 1, 1)
            .atStartOfDay(zoneId)
            .toInstant()
            .toEpochMilli()

        val localByCleanId = HashMap<String, Song>(localSongs.size * 2).apply {
            localSongs.forEach { song ->
                put(song.id, song)
                song.youtubeId?.takeIf { it.isNotBlank() }?.let { put(it, song) }
                put(song.id.removePrefix("youtube_"), song)
            }
        }

        fun enrichWithLocal(song: Song): Song {
            val match = localByCleanId[song.id]
                ?: song.youtubeId?.let { localByCleanId[it] }
                ?: localByCleanId[song.id.removePrefix("youtube_")]
                ?: return song
            return song.copy(
                album = song.album.takeIf { it.isNotBlank() && !it.equals("YouTube Music", ignoreCase = true) }
                    ?: match.album,
                genre = song.genre?.takeIf { it.isNotBlank() } ?: match.genre,
                duration = song.duration.takeIf { it >= 30_000L } ?: match.duration,
                albumArtUriString = song.albumArtUriString?.takeIf { it.isNotBlank() } ?: match.albumArtUriString
            )
        }

        val historyDeferred = async {
            withTimeoutOrNull(6_000L) { runCatching { YouTube.musicHistory().getOrNull() }.getOrNull() }
        }
        val recentActivityDeferred = async {
            withTimeoutOrNull(5_500L) { runCatching { YouTube.libraryRecentActivity().getOrNull() }.getOrNull() }
        }
        val likedMusicDeferred = async {
            withTimeoutOrNull(6_000L) { runCatching { YouTube.playlist("LM").getOrNull() }.getOrNull() }
        }
        val libraryArtistsDeferred = async {
            withTimeoutOrNull(5_500L) {
                runCatching { YouTube.library("FEmusic_library_corpus_track_artists").getOrNull() }.getOrNull()
            }
        }

        val historyPage = historyDeferred.await()
        val recentActivityPage = recentActivityDeferred.await()
        val likedMusicPage = likedMusicDeferred.await()
        val libraryArtistsPage = libraryArtistsDeferred.await()

        val artistArtMap = HashMap<String, String>()
        localArtists.forEach { artist ->
            val url = artist.effectiveImageUrl?.takeIf { it.isNotBlank() } ?: return@forEach
            artistArtMap[artist.name.trim().lowercase()] = url
        }
        libraryArtistsPage?.items
            ?.filterIsInstance<saurav.shru.pixelmusic.innertube.models.ArtistItem>()
            ?.forEach { artistItem ->
                val thumb = artistItem.thumbnail?.takeIf { it.isNotBlank() } ?: return@forEach
                artistArtMap.putIfAbsent(artistItem.title.trim().lowercase(), thumb)
            }

        val songs = mutableListOf<Song>()
        val events = mutableListOf<PlaybackEvent>()
        val seenHistorySongIds = HashSet<String>()

        val sections = historyPage?.sections.orEmpty()
        if (sections.isNotEmpty()) {
            sections.forEachIndexed { sectionIndex, section ->
                val baseInstant = resolveHistorySectionBaseInstant(
                    sectionTitle = section.title,
                    sectionIndex = sectionIndex,
                    now = now,
                    zoneId = zoneId
                )
                section.songs.forEachIndexed { itemIndex, songItem ->
                    val native = enrichWithLocal(songItem.toNativeSong())
                    songs.add(native)
                    seenHistorySongIds.add(native.id)
                    val durMs = native.duration.takeIf { it >= 30_000L } ?: 195_000L
                    val rawEndMs = baseInstant.minus(itemIndex * 4L, ChronoUnit.MINUTES).toEpochMilli()
                    val endMs = rawEndMs.coerceIn(yearStartMillis.coerceAtMost(nowMillis), nowMillis)
                    val startMs = (endMs - durMs).coerceAtLeast(0L)
                    events.add(
                        PlaybackEvent(
                            songId = native.id,
                            timestamp = endMs,
                            durationMs = durMs,
                            startTimestamp = startMs,
                            endTimestamp = endMs,
                            title = native.title,
                            artist = native.artist,
                            thumbnail = native.albumArtUriString,
                            genre = native.genre,
                            album = native.album
                        )
                    )
                }
            }
        } else {
            val fallbackSongs = withTimeoutOrNull(5_000L) {
                runCatching { editionHooks.fetchYoutubeHistory() }.getOrDefault(emptyList())
            }.orEmpty()
            fallbackSongs.forEachIndexed { idx, rawNative ->
                val native = enrichWithLocal(rawNative)
                songs.add(native)
                seenHistorySongIds.add(native.id)
                val durMs = native.duration.takeIf { it >= 30_000L } ?: 195_000L
                val rawEndMs = now.minus(idx * 3L, ChronoUnit.HOURS).toEpochMilli()
                val endMs = rawEndMs.coerceIn(yearStartMillis.coerceAtMost(nowMillis), nowMillis)
                val startMs = (endMs - durMs).coerceAtLeast(0L)
                events.add(
                    PlaybackEvent(
                        songId = native.id,
                        timestamp = endMs,
                        durationMs = durMs,
                        startTimestamp = startMs,
                        endTimestamp = endMs,
                        title = native.title,
                        artist = native.artist,
                        thumbnail = native.albumArtUriString,
                        genre = native.genre,
                        album = native.album
                    )
                )
            }
        }

        // Merge recent YouTube Music activity items not already captured in musicHistory
        recentActivityPage?.items
            ?.filterIsInstance<saurav.shru.pixelmusic.innertube.models.SongItem>()
            ?.forEachIndexed { idx, songItem ->
                val native = enrichWithLocal(songItem.toNativeSong())
                songs.add(native)
                if (seenHistorySongIds.add(native.id)) {
                    val durMs = native.duration.takeIf { it >= 30_000L } ?: 195_000L
                    val rawEndMs = now.minus((idx + 1) * 6L, ChronoUnit.HOURS).toEpochMilli()
                    val endMs = rawEndMs.coerceIn(yearStartMillis.coerceAtMost(nowMillis), nowMillis)
                    val startMs = (endMs - durMs).coerceAtLeast(0L)
                    events.add(
                        PlaybackEvent(
                            songId = native.id,
                            timestamp = endMs,
                            durationMs = durMs,
                            startTimestamp = startMs,
                            endTimestamp = endMs,
                            title = native.title,
                            artist = native.artist,
                            thumbnail = native.albumArtUriString,
                            genre = native.genre,
                            album = native.album
                        )
                    )
                }
            }

        // Supplement with Liked Music ("LM") when YouTube history is sparse or paused
        if (events.size < 20) {
            likedMusicPage?.songs
                ?.take(40)
                ?.forEachIndexed { idx, songItem ->
                    val native = enrichWithLocal(songItem.toNativeSong())
                    songs.add(native)
                    if (seenHistorySongIds.add(native.id)) {
                        val durMs = native.duration.takeIf { it >= 30_000L } ?: 195_000L
                        val rawEndMs = now.minus((idx + 1) * 18L, ChronoUnit.HOURS).toEpochMilli()
                        val endMs = rawEndMs.coerceIn(yearStartMillis.coerceAtMost(nowMillis), nowMillis)
                        val startMs = (endMs - durMs).coerceAtLeast(0L)
                        events.add(
                            PlaybackEvent(
                                songId = native.id,
                                timestamp = endMs,
                                durationMs = durMs,
                                startTimestamp = startMs,
                                endTimestamp = endMs,
                                title = native.title,
                                artist = native.artist,
                                thumbnail = native.albumArtUriString,
                                genre = native.genre,
                                album = native.album
                            )
                        )
                    }
                }
        }

        Triple(songs.distinctBy { it.id }, events, artistArtMap)
    }

    private fun resolveHistorySectionBaseInstant(
        sectionTitle: String,
        sectionIndex: Int,
        now: Instant,
        zoneId: ZoneId
    ): Instant {
        val lower = sectionTitle.trim().lowercase()
        val today = LocalDate.now(zoneId)
        return when {
            lower.contains("today") -> now
            lower.contains("yesterday") -> now.minus(1, ChronoUnit.DAYS)
            lower.contains("this week") -> now.minus(3, ChronoUnit.DAYS)
            lower.contains("last week") -> now.minus(9, ChronoUnit.DAYS)
            lower.contains("this month") -> now.minus(16, ChronoUnit.DAYS)
            lower.contains("last month") -> now.minus(35, ChronoUnit.DAYS)
            else -> {
                val matchedMonth = Month.entries.firstOrNull { month ->
                    val full = month.name.lowercase()
                    lower.contains(full) || lower.contains(full.take(3))
                }
                if (matchedMonth != null) {
                    val year = if (matchedMonth.value <= today.monthValue) today.year else today.year - 1
                    LocalDate.of(year, matchedMonth, 15).atTime(18, 0).atZone(zoneId).toInstant()
                } else {
                    val yearMatch = Regex("(20\\d{2})").find(lower)?.groupValues?.getOrNull(1)?.toIntOrNull()
                    if (yearMatch != null) {
                        LocalDate.of(yearMatch, 6, 15).atTime(18, 0).atZone(zoneId).toInstant()
                    } else {
                        now.minus((sectionIndex * 5L).coerceAtLeast(0L), ChronoUnit.DAYS)
                    }
                }
            }
        }
    }

    fun saveWrappedPlaylist(onResult: (String?) -> Unit) {
        val currentSummary = _uiState.value.summary ?: return
        val songIds = currentSummary.topSongs.map { it.songId }.distinct()
        if (songIds.isEmpty() || _uiState.value.isSavingPlaylist) return

        viewModelScope.launch {
            _uiState.update { it.copy(isSavingPlaylist = true) }
            val createdId = runCatching {
                withContext(Dispatchers.IO) {
                    val toInsert = cachedSongs.orEmpty().filter { it.id in songIds && !it.youtubeId.isNullOrBlank() }
                    if (toInsert.isNotEmpty()) {
                        runCatching { musicRepository.insertYoutubeSongs(toInsert) }
                    }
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
     * tracks, randomly switching songs with a smooth equal-power dual-player crossfade.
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
                    val prefetched = consumePrefetchedNext()
                    val targetSong = prefetched?.first ?: pickRandomNextSong()
                    if (targetSong != null) {
                        crossfadeToSong(targetSong, prefetched?.second)
                        schedulePrefetchNext()
                    }
                }
                // Let each track play cleanly for ~20–24 seconds before crossfading
                val holdMs = (20_000L..24_000L).random()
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
     * Smoothly triggers an early equal-power crossfade to a new random top/recent song when the
     * user browses slides, rate-limited and mutex-serialized so swiping never causes pops or cuts.
     */
    fun playHighlightSong(song: SongPlaybackSummary) {
        if (song.songId == currentLoadedSongId && activePlayer()?.isPlaying == true) return
        if (_uiState.value.isAudioPaused) {
            userManuallyPaused = false
            _uiState.update { it.copy(isAudioPaused = false) }
        }
        crossfadeJob?.cancel()
        crossfadeJob = viewModelScope.launch {
            crossfadeToSong(song)
            schedulePrefetchNext()
        }
    }

    fun onWrappedPageBrowsed() {
        if (_uiState.value.isAudioPaused || soundtrackPool.size <= 1) return
        if (transitionMutex.isLocked) return
        val now = System.currentTimeMillis()
        if (now - lastTrackStartMs < PAGE_BROWSE_MIN_HOLD_MS) return
        val prefetched = consumePrefetchedNext()
        val nextSong = prefetched?.first ?: pickRandomNextSong() ?: return
        if (crossfadeJob?.isActive == true) return
        crossfadeJob = viewModelScope.launch {
            crossfadeToSong(nextSong, prefetched?.second)
            schedulePrefetchNext()
        }
    }

    private fun consumePrefetchedNext(): Pair<SongPlaybackSummary, String>? {
        val candidate = preResolvedNext ?: return null
        preResolvedNext = null
        return candidate.takeIf { it.first.songId != currentLoadedSongId }
    }

    private fun schedulePrefetchNext() {
        if (soundtrackPool.size <= 1) return
        prefetchJob?.cancel()
        prefetchJob = viewModelScope.launch(Dispatchers.IO) {
            delay(2_500L)
            val nextSong = pickRandomNextSong() ?: return@launch
            val url = runCatching { resolveHighlightUri(nextSong) }.getOrNull() ?: return@launch
            preResolvedNext = nextSong to url
        }
    }

    private fun pickRandomNextSong(): SongPlaybackSummary? {
        if (soundtrackPool.isEmpty()) return null
        if (soundtrackPool.size == 1) return soundtrackPool.first()
        val candidates = soundtrackPool.filter { it.songId != currentLoadedSongId }
        return (if (candidates.isNotEmpty()) candidates else soundtrackPool).random()
    }

    private suspend fun crossfadeToSong(
        songSummary: SongPlaybackSummary,
        prefetchedUrl: String? = null
    ) {
        val streamUrl = prefetchedUrl ?: withContext(Dispatchers.IO) {
            runCatching { resolveHighlightUri(songSummary) }.getOrNull()
        } ?: return

        transitionMutex.withLock {
            if (_uiState.value.isAudioPaused) return
            if (songSummary.songId == currentLoadedSongId && activePlayer()?.isPlaying == true) return

            val outgoing = activePlayer()
            val incoming = inactivePlayer() ?: createIsolatedPlayer().also {
                if (activeSlotIsA) playerB = it else playerA = it
            }

            // Prepare incoming completely silently and paused until STATE_READY
            val readyDeferred = CompletableDeferred<Boolean>()
            val readyListener = object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_READY) {
                        readyDeferred.complete(true)
                    } else if (playbackState == Player.STATE_ENDED) {
                        readyDeferred.complete(false)
                    }
                }

                override fun onPlayerError(error: PlaybackException) {
                    Timber.w(error, "Wrapped preview stream error for %s", songSummary.title)
                    readyDeferred.complete(false)
                }
            }

            runCatching {
                incoming.stop()
                incoming.clearMediaItems()
                incoming.volume = 0f
                incoming.playWhenReady = false
                incoming.repeatMode = Player.REPEAT_MODE_ONE
                incoming.addListener(readyListener)
                incoming.setMediaItem(MediaItem.fromUri(streamUrl))
                incoming.prepare()
            }.onFailure {
                incoming.removeListener(readyListener)
                return
            }

            val isReady = withTimeoutOrNull(READY_TIMEOUT_MS) { readyDeferred.await() } == true
            incoming.removeListener(readyListener)

            if (!isReady || _uiState.value.isAudioPaused) {
                runCatching {
                    incoming.stop()
                    incoming.clearMediaItems()
                }
                return
            }

            // Seek cleanly to the chorus/hook (~28%) while STILL paused & silent so there is zero blip
            val dur = incoming.duration
            if (dur > 45_000L) {
                incoming.seekTo((dur * 0.28).toLong())
                delay(120L)
            }

            if (_uiState.value.isAudioPaused) {
                runCatching {
                    incoming.stop()
                    incoming.clearMediaItems()
                }
                return
            }

            // Begin audible equal-power crossfade
            incoming.volume = 0f
            incoming.playWhenReady = true
            activeSlotIsA = !activeSlotIsA
            currentLoadedSongId = songSummary.songId
            lastTrackStartMs = System.currentTimeMillis()
            _uiState.update {
                it.copy(
                    activeHighlightSongId = songSummary.songId,
                    activeTrackTitle = songSummary.title,
                    activeTrackArtist = songSummary.artist
                )
            }

            val startOutgoingVol = outgoing?.volume ?: 0f
            for (i in 1..CROSSFADE_STEPS) {
                delay(CROSSFADE_STEP_MS)
                if (_uiState.value.isAudioPaused) break
                val t = i.toFloat() / CROSSFADE_STEPS.toFloat()
                // Equal-power sin/cos curve keeps perceived loudness steady throughout the transition
                val inGain = sin(t * PI / 2.0).toFloat()
                val outGain = cos(t * PI / 2.0).toFloat()
                incoming.volume = (inGain * TARGET_VOLUME).coerceIn(0f, TARGET_VOLUME)
                if (outgoing != null && startOutgoingVol > 0f) {
                    outgoing.volume = (outGain * startOutgoingVol).coerceIn(0f, startOutgoingVol)
                }
            }

            runCatching {
                outgoing?.volume = 0f
                outgoing?.pause()
                outgoing?.clearMediaItems()
            }
        }
    }

    fun toggleAudioPause(): Boolean {
        val nextPaused = !_uiState.value.isAudioPaused
        userManuallyPaused = nextPaused
        setAudioPausedInternal(nextPaused)
        return nextPaused
    }

    fun onLifecycleBackgrounded() {
        if (!_uiState.value.isAudioPaused) {
            setAudioPausedInternal(true)
        }
    }

    fun onLifecycleForegrounded() {
        if (!userManuallyPaused && _uiState.value.isAudioPaused) {
            setAudioPausedInternal(false)
        }
    }

    private fun setAudioPausedInternal(paused: Boolean) {
        _uiState.update { it.copy(isAudioPaused = paused) }
        val active = activePlayer()
        if (paused) {
            active?.playWhenReady = false
            inactivePlayer()?.playWhenReady = false
        } else {
            active?.volume = TARGET_VOLUME
            active?.playWhenReady = true
        }
    }

    fun stopBackgroundHighlight() {
        djLoopJob?.cancel()
        djLoopJob = null
        crossfadeJob?.cancel()
        crossfadeJob = null
        prefetchJob?.cancel()
        prefetchJob = null
        preResolvedNext = null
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
