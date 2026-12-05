package com.saurav.pixelmusic.edition

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.Cache
import com.saurav.pixelmusic.data.database.EngagementDao
import com.saurav.pixelmusic.data.database.FavoritesDao
import com.saurav.pixelmusic.data.database.MusicDao
import com.saurav.pixelmusic.data.database.youtube.AppDatabase
import com.saurav.pixelmusic.data.lastfm.LastFM
import com.saurav.pixelmusic.data.model.Album
import com.saurav.pixelmusic.data.model.Artist
import com.saurav.pixelmusic.data.model.ArtistRef
import com.saurav.pixelmusic.data.model.JamHistoryEntry
import com.saurav.pixelmusic.data.model.Playlist
import com.saurav.pixelmusic.data.model.SearchFilterType
import com.saurav.pixelmusic.data.model.SearchResultItem
import com.saurav.pixelmusic.data.model.Song
import com.saurav.pixelmusic.data.model.youtube.Cookies
import com.saurav.pixelmusic.data.model.youtube.UmihiSettings
import com.saurav.pixelmusic.data.preferences.PlaylistPreferencesRepository
import com.saurav.pixelmusic.data.preferences.UserPreferencesRepository
import com.saurav.pixelmusic.data.remote.jiosaavn.JioSaavnHelper
import com.saurav.pixelmusic.data.remote.spotify.SpotifyPlaylistClient
import com.saurav.pixelmusic.data.remote.youtube.AutoQueueManager
import com.saurav.pixelmusic.data.remote.youtube.DatastoreRepository
import com.saurav.pixelmusic.data.remote.youtube.ExoCache
import com.saurav.pixelmusic.data.remote.youtube.QueuePreloadManager
import com.saurav.pixelmusic.data.remote.youtube.UmihiHelper
import com.saurav.pixelmusic.data.remote.youtube.YoutubeHelper
import com.saurav.pixelmusic.data.remote.youtube.toNativeSong
import com.saurav.pixelmusic.data.remote.youtube.upgradeThumbnailUrlToHighQuality
import com.saurav.pixelmusic.data.repository.MusicRepository
import com.saurav.pixelmusic.data.session.JamHistoryRepository
import com.saurav.pixelmusic.data.session.PixelJamConnectionState
import com.saurav.pixelmusic.data.session.PixelJamManager
import com.saurav.pixelmusic.R
import com.saurav.pixelmusic.data.session.PixelJamPlaybackState
import com.saurav.pixelmusic.data.session.PixelJamPublicRoom
import com.saurav.pixelmusic.data.session.PixelJamRoomMode
import com.saurav.pixelmusic.data.session.PixelJamServerRestartEvent
import com.saurav.pixelmusic.data.session.PixelJamSuggestion
import com.saurav.pixelmusic.data.session.PixelJamTrack
import com.saurav.pixelmusic.data.session.PixelJamUiState
import com.saurav.pixelmusic.data.session.PixelJamChatMessage
import com.saurav.pixelmusic.data.worker.YouTubeLibrarySyncManager
import com.saurav.pixelmusic.utils.InnerTubeXPlayer
import com.saurav.pixelmusic.utils.SongDownloader
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import saurav.shru.pixelmusic.innertube.PlaybackAuthState
import saurav.shru.pixelmusic.innertube.YouTube
import saurav.shru.pixelmusic.innertube.models.YouTubeClient
import saurav.shru.pixelmusic.innertube.models.AlbumItem
import saurav.shru.pixelmusic.innertube.models.ArtistItem
import saurav.shru.pixelmusic.innertube.models.BrowseEndpoint
import saurav.shru.pixelmusic.innertube.models.PlaylistItem
import saurav.shru.pixelmusic.innertube.models.SongItem
import saurav.shru.pixelmusic.innertube.models.WatchEndpoint
import saurav.shru.pixelmusic.innertube.models.filterExplicit
import saurav.shru.pixelmusic.innertube.models.filterVideo
import timber.log.Timber
import java.io.File
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

@Singleton
@UnstableApi
class YtmEditionHooks @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val exoCache: ExoCache,
    private val datastoreRepository: DatastoreRepository,
    private val pixelJamManager: PixelJamManager,
    private val jamHistoryRepository: JamHistoryRepository,
    private val youtubeLibrarySyncManager: dagger.Lazy<YouTubeLibrarySyncManager>,
    private val musicDao: MusicDao,
    private val favoritesDao: FavoritesDao,
    private val engagementDao: EngagementDao,
    private val userPreferencesRepository: UserPreferencesRepository
) : EditionHooks {

    companion object {
        private const val PIXELJAM_DRIFT_THRESHOLD_MS = 2_500L
        private const val PIXELJAM_SEEK_COOLDOWN_MS = 6_000L
        private const val PIXELJAM_START_GRACE_MS = 3_000L
        private const val PIXELJAM_OUTRO_GUARD_MS = 4_000L
    }

    private val hooksScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val historyMutex = kotlinx.coroutines.sync.Mutex()
    private var scrobbleManager: com.saurav.pixelmusic.data.lastfm.ScrobbleManager? = null
    private var lastfmPrefsJob: Job? = null
    private var watchtimeJob: Job? = null
    private var initHistoryJob: Job? = null
    private var activeHistoryVideoId: String? = null
    private var activeHistoryPlaylistId: String? = null
    private var activeHistoryCpn: String? = null
    private var activeHistoryWatchtimeUrl: String? = null
    private var activeHistoryAuthState: PlaybackAuthState? = null
    @Volatile private var activeHistorySource: String? = null
    private var activeHistoryDurationSec: Float = 0f
    private var activeHistorySegmentStartSec: Float = 0f
    private var activeHistoryPrevSegmentStartSec: Float = 0f
    private var activeHistoryElapsedSec: Float = 0f
    private var activeHistoryLastTickMs: Long = 0L
    private var playerBridge: PlayerPixelJamBridge? = null
    private var pixelJamSyncJob: Job? = null
    private var pixelJamRestartJob: Job? = null
    private var searchContinuation: String? = null

    @Volatile
    private var sessionSyncBypass = false
    private var lastSyncedRemoteVideoId: String? = null
    private var lastPublishedVideoId: String? = null
    private var lastPublishedIsPlaying: Boolean? = null
    private var lastPublishedQueueIds: List<String> = emptyList()
    private var lastPixelJamSeekAtMs: Long = 0L
    private var lastPixelJamTrackStartAtMs: Long = 0L

    private val _quickPicksRefreshRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val quickPicksRefreshRequests = _quickPicksRefreshRequests.asSharedFlow()

    private val _showPixelJamSheet = MutableStateFlow(false)
    override val showPixelJamSheet: StateFlow<Boolean> = _showPixelJamSheet.asStateFlow()

    private val _pendingPixelJamCode = MutableStateFlow<String?>(null)
    val pendingPixelJamCode: StateFlow<String?> = _pendingPixelJamCode.asStateFlow()

    val pixelJamUiState: StateFlow<PixelJamUiState> = pixelJamManager.uiState
    val pixelJamConnectionState: StateFlow<PixelJamConnectionState> = pixelJamManager.connectionState
    val pixelJamPlaybackState: StateFlow<PixelJamPlaybackState?> = pixelJamManager.playbackState
    val pixelJamSharedQueue: StateFlow<List<PixelJamTrack>> = pixelJamManager.sharedQueue
    val pixelJamChatMessages: StateFlow<List<PixelJamChatMessage>> = pixelJamManager.chatMessages
    val pixelJamSuggestions: StateFlow<List<PixelJamSuggestion>> = pixelJamManager.suggestions
    val pixelJamPublicRooms: StateFlow<List<PixelJamPublicRoom>> = pixelJamManager.publicRooms
    val pixelJamCooldownUntilMs: StateFlow<Long> = pixelJamManager.cooldownUntilMs
    val pixelJamRttMs: StateFlow<Long> = pixelJamManager.rttMs
    private val _pixelJamSyncDriftMs = MutableStateFlow(0L)
    val pixelJamSyncDriftMs: StateFlow<Long> = _pixelJamSyncDriftMs.asStateFlow()
    val pixelJamSavedDisplayName: StateFlow<String> = pixelJamManager.savedDisplayName

    override val isPixelJamInRoom: StateFlow<Boolean> = pixelJamManager.uiState
        .map { it is PixelJamUiState.InRoom }
        .stateIn(hooksScope, SharingStarted.Eagerly, pixelJamManager.uiState.value is PixelJamUiState.InRoom)

    override val isPixelJamPlaybackLocked: StateFlow<Boolean> = pixelJamManager.uiState
        .map { it is PixelJamUiState.InRoom && !it.isHost && it.roomMode != PixelJamRoomMode.COLLABORATIVE }
        .stateIn(
            hooksScope,
            SharingStarted.Eagerly,
            pixelJamManager.uiState.value.let {
                it is PixelJamUiState.InRoom && !it.isHost && it.roomMode != PixelJamRoomMode.COLLABORATIVE
            }
        )

    override fun onAppCreate(
        app: Application,
        startupScope: CoroutineScope,
        userPreferencesRepository: UserPreferencesRepository
    ) {
        InnerTubeXPlayer.initialize(app)
        startupScope.launch(Dispatchers.IO) {
            runCatching {
                val settings = datastoreRepository.settings.first()
                val rawCookie = settings.cookies.toRawCookie()
                if (rawCookie.isNotBlank()) {
                    YouTube.cookie = rawCookie
                }
                if (settings.dataSyncId.isNotBlank()) {
                    YouTube.dataSyncId = settings.dataSyncId
                }
                // Backfill blank profile on existing installs without requiring re-login
                if (rawCookie.isNotBlank() && datastoreRepository.ytUsername.first().isBlank()) {
                    runCatching {
                        val info = YouTube.accountInfo().getOrNull()
                        if (info != null && info.name.isNotBlank()) {
                            datastoreRepository.updateYtAccountProfile(
                                name = info.name,
                                handle = info.channelHandle.orEmpty(),
                                avatarUrl = info.thumbnailUrl.orEmpty()
                            )
                        }
                    }
                }
                val savedVisitor = datastoreRepository.visitorDataFlow.first()
                if (savedVisitor.isNotBlank()) {
                    YouTube.visitorData = savedVisitor
                }
                if (YouTube.visitorData.isNullOrBlank()) {
                    YouTube.visitorData().getOrNull()?.let { fresh ->
                        if (fresh.isNotBlank()) {
                            YouTube.visitorData = fresh
                            datastoreRepository.saveVisitorData(fresh)
                        }
                    }
                }
                if (rawCookie.isNotBlank()) {
                    YouTube.snapshotAccountAuth(
                        cookie = rawCookie,
                        visitorData = YouTube.visitorData,
                        dataSyncId = settings.dataSyncId.ifBlank { null }
                    )
                } else {
                    YouTube.clearAccountAuthSnapshot()
                }
            }
            runCatching {
                val key = userPreferencesRepository.lastfmApiKeyFlow.first()
                val secret = userPreferencesRepository.lastfmApiSecretFlow.first()
                LastFM.initialize(key, secret)
                val sk = userPreferencesRepository.lastfmSessionFlow.first()
                if (sk.isNotBlank()) LastFM.sessionKey = sk
            }
            runCatching { InnerTubeXPlayer.prewarm() }
        }
        hooksScope.launch(Dispatchers.IO) {
            YoutubeHelper.trackingCacheUpdated.collect { updatedVideoId ->
                historyMutex.withLock {
                    if (updatedVideoId == activeHistoryVideoId && activeHistorySource != "streaming") {
                        val cachedPlayback = YoutubeHelper.playbackTrackingCache[updatedVideoId]
                        val cachedWatchtime = YoutubeHelper.watchtimeTrackingCache[updatedVideoId]
                        if (!cachedPlayback.isNullOrBlank() || !cachedWatchtime.isNullOrBlank()) {
                            android.util.Log.d("YtHistory", "Streaming tracking cache filled mid-song for $updatedVideoId; switching to streaming")
                            startYoutubeHistorySession(
                                videoId = updatedVideoId,
                                playlistId = activeHistoryPlaylistId,
                                durationSec = activeHistoryDurationSec
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onServiceCreate(
        player: Player,
        context: Context,
        serviceScope: CoroutineScope
    ) {
        AutoQueueManager.attach(
            player = player,
            context = context,
            datastoreRepo = datastoreRepository,
            coroutineScope = serviceScope,
            musicDao = musicDao,
            engagementDao = engagementDao,
            userPreferencesRepository = userPreferencesRepository
        )
        QueuePreloadManager.attach(
            player = player,
            context = context,
            datastoreRepo = datastoreRepository,
            coroutineScope = serviceScope,
            exoCacheInstance = exoCache
        )
        scrobbleManager?.destroy()
        val manager = com.saurav.pixelmusic.data.lastfm.ScrobbleManager(scope = serviceScope)
        scrobbleManager = manager
        lastfmPrefsJob?.cancel()
        lastfmPrefsJob = serviceScope.launch(Dispatchers.IO) {
            launch {
                userPreferencesRepository.lastfmSessionFlow.collect { sk ->
                    LastFM.sessionKey = sk.takeIf { it.isNotBlank() }
                }
            }
            launch {
                kotlinx.coroutines.flow.combine(
                    userPreferencesRepository.lastfmApiKeyFlow,
                    userPreferencesRepository.lastfmApiSecretFlow
                ) { k, s -> k to s }.collect { (k, s) ->
                    LastFM.initialize(k, s)
                }
            }
            launch {
                userPreferencesRepository.lastfmScrobblingEnabledFlow.collect { enabled ->
                    manager.scrobblingEnabled = enabled
                }
            }
            launch {
                userPreferencesRepository.lastfmUseNowPlayingFlow.collect { enabled ->
                    manager.useNowPlaying = enabled
                }
            }
            launch {
                userPreferencesRepository.scrobbleDelayPercentFlow.collect { pct ->
                    manager.scrobbleDelayPercent = pct
                }
            }
            launch {
                userPreferencesRepository.scrobbleMinSongDurationFlow.collect { minSec ->
                    manager.minSongDuration = minSec
                }
            }
            launch {
                userPreferencesRepository.scrobbleDelaySecondsFlow.collect { delaySec ->
                    manager.scrobbleDelaySeconds = delaySec
                }
            }
        }
    }

    override fun onServicePlayerStateChanged(
        isPlaying: Boolean,
        mediaItem: MediaItem?,
        durationMs: Long
    ) {
        if (!pixelJamManager.isActive()) {
            scrobbleManager?.onPlayerStateChanged(isPlaying, mediaItem, durationMs)
            handleYoutubeWatchtimeStateChange(isPlaying, mediaItem, durationMs)
        }
    }

    private suspend fun resolveYoutubeVideoId(mediaItem: MediaItem?): String? {
        if (mediaItem == null) return null
        val extraYtId = mediaItem.mediaMetadata.extras
            ?.getString(com.saurav.pixelmusic.utils.MediaItemBuilder.EXTERNAL_EXTRA_YOUTUBE_ID)
            ?.takeIf { it.isNotBlank() }
        if (extraYtId != null) return extraYtId

        val mediaId = mediaItem.mediaId
        if (mediaId.startsWith("youtube_")) {
            return mediaId.removePrefix("youtube_")
        }
        val uri = mediaItem.localConfiguration?.uri
        if (uri?.scheme == "youtube") {
            return (uri.host ?: uri.toString().removePrefix("youtube://")).takeIf { it.isNotBlank() }
        }
        val cacheKey = mediaItem.localConfiguration?.customCacheKey
        if (!cacheKey.isNullOrBlank() && cacheKey.toLongOrNull() == null && !cacheKey.startsWith("youtube_")) {
            return cacheKey
        }
        val numericId = mediaId.toLongOrNull()
        if (numericId != null && numericId < 0L) {
            val contentUri = runCatching {
                musicDao.getSongsByIdsListSimple(listOf(numericId)).firstOrNull()?.contentUriString
            }.getOrNull()
            if (contentUri != null && contentUri.startsWith("youtube://")) {
                return contentUri.removePrefix("youtube://").takeIf { it.isNotBlank() }
            }
        }
        return null
    }

    private fun handleYoutubeWatchtimeStateChange(
        isPlaying: Boolean,
        mediaItem: MediaItem?,
        durationMs: Long
    ) {
        if (YouTube.cookie.isNullOrBlank()) return
        hooksScope.launch(Dispatchers.IO) {
            val videoId = resolveYoutubeVideoId(mediaItem)
            historyMutex.withLock {
                if (videoId == null) {
                    flushActiveWatchtime(state = "ended", isFinal = true)
                    resetActiveHistorySession()
                    return@withLock
                }
                applyYoutubeWatchtimeTransition(
                    videoId = videoId,
                    isPlaying = isPlaying,
                    mediaItem = mediaItem,
                    durationMs = durationMs
                )
            }
        }
    }

    @Synchronized
    private fun applyYoutubeWatchtimeTransition(
        videoId: String,
        isPlaying: Boolean,
        mediaItem: MediaItem?,
        durationMs: Long
    ) {

        val isSameVideo = videoId == activeHistoryVideoId
        if (!isSameVideo) {
            if (activeHistoryVideoId != null) {
                flushActiveWatchtime(state = "ended", isFinal = true)
                resetActiveHistorySession()
            }
            if (isPlaying) {
                val playlistId = mediaItem?.mediaMetadata?.extras?.getString("playlistId")
                startYoutubeHistorySession(
                    videoId = videoId,
                    playlistId = playlistId,
                    durationSec = (durationMs.coerceAtLeast(0L) / 1000f)
                )
            }
        } else {
            if (durationMs > 0L && activeHistoryDurationSec <= 0f) {
                activeHistoryDurationSec = durationMs / 1000f
            }
            if (isPlaying) {
                if (activeHistoryLastTickMs == 0L) {
                    activeHistoryLastTickMs = System.currentTimeMillis()
                    activeHistorySegmentStartSec = activeHistoryElapsedSec
                }
                startPeriodicWatchtimeReporting()
            } else {
                flushActiveWatchtime(state = "paused", isFinal = false)
                watchtimeJob?.cancel()
                watchtimeJob = null
                activeHistoryLastTickMs = 0L
            }
        }
    }

    private fun appendFexpParam(url: String?, fexp: String?): String? {
        if (url.isNullOrBlank() || fexp.isNullOrBlank()) return url
        if (url.contains("?fexp=") || url.contains("&fexp=")) return url
        val sep = if (url.contains("?")) "&" else "?"
        return "$url${sep}fexp=${android.net.Uri.encode(fexp)}"
    }

    private fun formatSec(sec: Float): String =
        String.format(java.util.Locale.US, "%.3f", sec)

    private fun extractCpnFromUrl(url: String?): String? =
        url?.let { runCatching { android.net.Uri.parse(it).getQueryParameter("cpn") }.getOrNull() }
            ?.takeIf { it.isNotBlank() }

    private fun resolveAccountHistoryAuthState(): PlaybackAuthState {
        val snapshot = YouTube.accountAuthSnapshot
        return if (!snapshot.cookie.isNullOrBlank()) {
            snapshot
        } else {
            YouTube.currentPlaybackAuthState()
        }
    }

    private fun recordHistoryStatus(
        step: String,
        source: String,
        videoId: String,
        outcome: String,
        usedAuthState: PlaybackAuthState
    ) {
        val snapshotVisitor = YouTube.accountAuthSnapshot.visitorData
        val globalVisitor = YouTube.visitorData
        val visitorStatus = when {
            snapshotVisitor.isNullOrBlank() && globalVisitor.isNullOrBlank() -> "visitor empty"
            usedAuthState.visitorData == snapshotVisitor && globalVisitor == snapshotVisitor -> "visitor match"
            else -> "visitor mismatch"
        }
        val timeStr = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())
        YoutubeHelper.lastHistoryReportStatus.value = "$step $outcome ($source • $visitorStatus • $videoId @ $timeStr)"
    }

    private fun startYoutubeHistorySession(
        videoId: String,
        playlistId: String?,
        durationSec: Float
    ) {
        initHistoryJob?.cancel()
        val sessionAuthState = resolveAccountHistoryAuthState()
        val cachedPlayback = YoutubeHelper.playbackTrackingCache[videoId]
        val cachedWatchtime = YoutubeHelper.watchtimeTrackingCache[videoId]
        val cachedAtr = YoutubeHelper.atrTrackingCache[videoId]
        val hasStreamingCache = !cachedPlayback.isNullOrBlank() || !cachedWatchtime.isNullOrBlank()
        val source = if (hasStreamingCache) "streaming" else "webremix"
        val initialCpn = if (hasStreamingCache) {
            extractCpnFromUrl(cachedPlayback)
                ?: extractCpnFromUrl(cachedWatchtime)
                ?: extractCpnFromUrl(cachedAtr)
                ?: YoutubeHelper.streamingCpnCache[videoId]
        } else {
            YouTube.generateCpn()
        }

        activeHistoryVideoId = videoId
        activeHistoryPlaylistId = playlistId
        activeHistorySource = source
        activeHistoryCpn = initialCpn
        activeHistoryAuthState = sessionAuthState
        activeHistoryDurationSec = durationSec
        activeHistoryElapsedSec = 0f
        activeHistorySegmentStartSec = 5.54f
        activeHistoryPrevSegmentStartSec = 0f
        activeHistoryLastTickMs = System.currentTimeMillis()
        activeHistoryWatchtimeUrl = null

        initHistoryJob = hooksScope.launch(Dispatchers.IO) {
            var rawPlaybackUrl: String? = if (hasStreamingCache) cachedPlayback else null
            var rawWatchtimeUrl: String? = if (hasStreamingCache) cachedWatchtime else null
            var rawAtrUrl: String? = if (hasStreamingCache) cachedAtr else null
            var playbackUrl: String? = rawPlaybackUrl
            var watchtimeUrl: String? = rawWatchtimeUrl
            var atrUrl: String? = rawAtrUrl
            var cpn: String? = initialCpn

            if (playbackUrl.isNullOrBlank() || watchtimeUrl.isNullOrBlank() || atrUrl.isNullOrBlank()) {
                // Mint logged-in WEB_REMIX player() with session's existing CPN & account authState to fill any missing URLs
                val mintCpn = cpn ?: YouTube.generateCpn()
                val resp = YouTube.player(
                    videoId = videoId,
                    playlistId = playlistId,
                    cpn = mintCpn,
                    client = YouTubeClient.WEB_REMIX,
                    setLogin = true,
                    authState = sessionAuthState
                ).getOrNull()

                val fexp = resp?.streamingData?.serverAbrStreamingUrl
                    ?.let { runCatching { android.net.Uri.parse(it).getQueryParameter("fexp") }.getOrNull() }
                    ?.takeIf { it.isNotBlank() }

                val mintedPlayback = resp?.playbackTracking?.videostatsPlaybackUrl?.baseUrl
                val mintedWatchtime = resp?.playbackTracking?.videostatsWatchtimeUrl?.baseUrl
                val mintedAtr = resp?.playbackTracking?.atrUrl?.baseUrl

                if (playbackUrl.isNullOrBlank() && !mintedPlayback.isNullOrBlank()) {
                    rawPlaybackUrl = mintedPlayback
                    playbackUrl = appendFexpParam(mintedPlayback, fexp)
                }
                if (watchtimeUrl.isNullOrBlank() && !mintedWatchtime.isNullOrBlank()) {
                    rawWatchtimeUrl = mintedWatchtime
                    watchtimeUrl = appendFexpParam(mintedWatchtime, fexp)
                }
                if (atrUrl.isNullOrBlank() && !mintedAtr.isNullOrBlank()) {
                    rawAtrUrl = mintedAtr
                    atrUrl = appendFexpParam(mintedAtr, fexp)
                }
                if (cpn.isNullOrBlank()) {
                    cpn = mintCpn
                }
            }

            if (activeHistoryVideoId != videoId || activeHistorySource != source) return@launch
            activeHistoryWatchtimeUrl = watchtimeUrl
            activeHistoryCpn = cpn

            UmihiHelper.printd("YtHistory: session videoId=$videoId source=$source cpn=${cpn ?: "<none>"}")
            UmihiHelper.printd("YtHistory: raw playbackUrl=${rawPlaybackUrl ?: "<null>"}")
            UmihiHelper.printd("YtHistory: raw watchtimeUrl=${rawWatchtimeUrl ?: "<null>"}")
            UmihiHelper.printd("YtHistory: raw atrUrl=${rawAtrUrl ?: "<null>"}")

            // (a) GET videostatsPlaybackUrl
            if (!playbackUrl.isNullOrBlank()) {
                YouTube.registerPlayback(
                    playlistId = playlistId,
                    playbackTracking = playbackUrl,
                    cpn = cpn,
                    authState = sessionAuthState
                ).onFailure {
                    UmihiHelper.printe("YtHistory: playback ($source) failed for $videoId: ${it.message}")
                    recordHistoryStatus("playback", source, videoId, "err: ${it.message}", sessionAuthState)
                }.onSuccess { resp ->
                    val finalUrl = resp.call.request.url.toString()
                    UmihiHelper.printd("YtHistory: playback ($source) HTTP ${resp.status.value} finalUrl=$finalUrl")
                    recordHistoryStatus("playback", source, videoId, "HTTP ${resp.status.value}", sessionAuthState)
                }
            }

            // (b) GET watchtime URL with st=0, et=5.54
            if (!watchtimeUrl.isNullOrBlank()) {
                YouTube.registerWatchtime(
                    playlistId = playlistId,
                    watchtimeTracking = watchtimeUrl,
                    cpn = cpn,
                    st = "0",
                    et = "5.54",
                    cmt = "5.54",
                    durationSec = durationSec,
                    state = "playing",
                    isFinal = false,
                    authState = sessionAuthState
                ).onFailure {
                    UmihiHelper.printe("YtHistory: initial watchtime ($source) failed for $videoId: ${it.message}")
                }.onSuccess { resp ->
                    val finalUrl = resp.call.request.url.toString()
                    UmihiHelper.printd("YtHistory: initial watchtime ($source) HTTP ${resp.status.value} finalUrl=$finalUrl")
                }
            }

            // (c) After ~5 seconds, POST atrUrl
            delay(5_000L)
            if (activeHistoryVideoId != videoId || activeHistorySource != source) return@launch
            if (!atrUrl.isNullOrBlank()) {
                YouTube.atr(
                    atrTracking = atrUrl,
                    cpn = cpn,
                    playlistId = playlistId,
                    authState = sessionAuthState
                ).onFailure {
                    UmihiHelper.printe("YtHistory: atr ($source) failed for $videoId: ${it.message}")
                    recordHistoryStatus("atr", source, videoId, "err: ${it.message}", sessionAuthState)
                }.onSuccess { resp ->
                    val finalUrl = resp.call.request.url.toString()
                    UmihiHelper.printd("YtHistory: atr ($source) HTTP ${resp.status.value} finalUrl=$finalUrl")
                    recordHistoryStatus("atr", source, videoId, "HTTP ${resp.status.value}", sessionAuthState)
                }
            }

            // (d) GET watchtime URL with comma-separated segment lists st="0,5.54", et="5.54,<elapsed>"
            val now = System.currentTimeMillis()
            if (activeHistoryLastTickMs > 0L) {
                activeHistoryElapsedSec += ((now - activeHistoryLastTickMs).coerceAtLeast(0L)) / 1000f
                activeHistoryLastTickMs = now
            }
            val elapsed = activeHistoryElapsedSec.coerceAtLeast(5.54f)
            val elapsedStr = formatSec(elapsed)
            if (!watchtimeUrl.isNullOrBlank()) {
                YouTube.registerWatchtime(
                    playlistId = playlistId,
                    watchtimeTracking = watchtimeUrl,
                    cpn = cpn,
                    st = "0,5.54",
                    et = "5.54,$elapsedStr",
                    cmt = elapsedStr,
                    durationSec = durationSec,
                    state = "playing",
                    isFinal = false,
                    authState = sessionAuthState
                ).onFailure {
                    UmihiHelper.printe("YtHistory: watchtime init2 ($source) failed for $videoId: ${it.message}")
                }.onSuccess { resp ->
                    val finalUrl = resp.call.request.url.toString()
                    UmihiHelper.printd("YtHistory: watchtime init2 ($source) HTTP ${resp.status.value} finalUrl=$finalUrl")
                    recordHistoryStatus("watchtime", source, videoId, "HTTP ${resp.status.value}", sessionAuthState)
                }
                activeHistoryPrevSegmentStartSec = 5.54f
                activeHistorySegmentStartSec = elapsed
            }
        }
        startPeriodicWatchtimeReporting()
    }

    private fun startPeriodicWatchtimeReporting() {
        if (watchtimeJob?.isActive == true) return
        watchtimeJob = hooksScope.launch(Dispatchers.IO) {
            delay(30_000L)
            while (isActive && activeHistoryVideoId != null) {
                flushActiveWatchtime(state = "playing", isFinal = false)
                delay(30_000L)
            }
        }
    }

    private fun flushActiveWatchtime(state: String, isFinal: Boolean) {
        val videoId = activeHistoryVideoId ?: return
        val cpn = activeHistoryCpn
        val source = activeHistorySource ?: "streaming"
        val sessionAuthState = activeHistoryAuthState ?: resolveAccountHistoryAuthState()
        val watchtimeUrl = activeHistoryWatchtimeUrl ?: return
        val now = System.currentTimeMillis()
        if (activeHistoryLastTickMs > 0L) {
            val deltaSec = ((now - activeHistoryLastTickMs).coerceAtLeast(0L)) / 1000f
            activeHistoryElapsedSec += deltaSec
            activeHistoryLastTickMs = now
        }
        val playlistId = activeHistoryPlaylistId
        val durationSec = activeHistoryDurationSec

        if (isFinal) {
            val fullSec = if (durationSec > 0f) durationSec else activeHistoryElapsedSec
            val fullStr = formatSec(fullSec)
            hooksScope.launch(Dispatchers.IO) {
                YouTube.registerWatchtime(
                    playlistId = playlistId,
                    watchtimeTracking = watchtimeUrl,
                    cpn = cpn,
                    st = fullStr,
                    et = fullStr,
                    cmt = fullStr,
                    durationSec = durationSec,
                    state = state,
                    isFinal = true,
                    authState = sessionAuthState
                ).onFailure {
                    UmihiHelper.printe("YtHistory: watchtime(final, $source) failed for $videoId: ${it.message}")
                }.onSuccess { resp ->
                    val finalUrl = resp.call.request.url.toString()
                    UmihiHelper.printd("YtHistory: watchtime(final, $source) HTTP ${resp.status.value} finalUrl=$finalUrl")
                    recordHistoryStatus("watchtime(final)", source, videoId, "HTTP ${resp.status.value}", sessionAuthState)
                }
            }
            return
        }

        val segStart = activeHistorySegmentStartSec
        val segEnd = activeHistoryElapsedSec.coerceAtLeast(segStart)
        if ((segEnd - segStart) < 2f) return
        val prevStartStr = formatSec(activeHistoryPrevSegmentStartSec)
        val segStartStr = formatSec(segStart)
        val segEndStr = formatSec(segEnd)
        activeHistoryPrevSegmentStartSec = segStart
        activeHistorySegmentStartSec = segEnd

        hooksScope.launch(Dispatchers.IO) {
            YouTube.registerWatchtime(
                playlistId = playlistId,
                watchtimeTracking = watchtimeUrl,
                cpn = cpn,
                st = "$prevStartStr,$segStartStr",
                et = "$segStartStr,$segEndStr",
                cmt = segEndStr,
                durationSec = durationSec,
                state = state,
                isFinal = false,
                authState = sessionAuthState
            ).onFailure {
                UmihiHelper.printe("YtHistory: watchtime(flush, $source) failed for $videoId: ${it.message}")
            }.onSuccess { resp ->
                val finalUrl = resp.call.request.url.toString()
                UmihiHelper.printd("YtHistory: watchtime(flush, $source) HTTP ${resp.status.value} finalUrl=$finalUrl")
                recordHistoryStatus("watchtime", source, videoId, "HTTP ${resp.status.value}", sessionAuthState)
            }
        }
    }

    private fun resetActiveHistorySession() {
        initHistoryJob?.cancel()
        initHistoryJob = null
        watchtimeJob?.cancel()
        watchtimeJob = null
        activeHistoryVideoId = null
        activeHistoryPlaylistId = null
        activeHistoryCpn = null
        activeHistoryWatchtimeUrl = null
        activeHistoryAuthState = null
        activeHistorySource = null
        activeHistoryDurationSec = 0f
        activeHistorySegmentStartSec = 0f
        activeHistoryPrevSegmentStartSec = 0f
        activeHistoryElapsedSec = 0f
        activeHistoryLastTickMs = 0L
    }

    override fun onServiceDestroy(player: Player) {
        flushActiveWatchtime(state = "ended", isFinal = true)
        resetActiveHistorySession()
        lastfmPrefsJob?.cancel()
        lastfmPrefsJob = null
        scrobbleManager?.destroy()
        scrobbleManager = null
        AutoQueueManager.detach(player)
        QueuePreloadManager.detach(player)
    }

    override fun leavePixelJamIfActive() {
        PixelJamManager.leaveIfActive()
    }

    override fun getExoCacheOrNull(): Cache = exoCache.cache

    override fun getYoutubeStreamHeaders(url: String): Map<String, String> = emptyMap()

    override fun getStreamCacheKeySuffix(url: String): String =
        if (url.contains("saavncdn.com", ignoreCase = true) || url.contains("jiosaavn.com", ignoreCase = true)) {
            "_saavn"
        } else {
            ""
        }

    override fun evictExoCacheSpans(cleanYtId: String) {
        hooksScope.launch(Dispatchers.IO) {
            runCatching {
                exoCache.cache.getCachedSpans(cleanYtId).forEach { span ->
                    exoCache.cache.removeSpan(span)
                }
            }
        }
    }

    override fun clearAllYoutubeStreamCaches() {
        YoutubeHelper.clearAllStreamCaches()
        exoCache.clearAllCache()
    }

    override fun invalidateYoutubeStreamCache(ytId: String) {
        YoutubeHelper.invalidateStreamCache(ytId)
    }

    override fun invalidateAndRefreshYoutubeSession(ytId: String) {
        hooksScope.launch(Dispatchers.IO) {
            runCatching { InnerTubeXPlayer.invalidateAndRefreshSession(ytId) }
        }
    }

    override suspend fun resolveYoutubePlayerUrl(
        context: Context,
        youtubeId: String,
        title: String,
        artist: String,
        allowLocal: Boolean
    ): String? = withContext(Dispatchers.IO) {
        runCatching {
            val ytSong = com.saurav.pixelmusic.data.model.youtube.Song(
                youtubeId = youtubeId,
                title = title,
                artist = artist
            )
            YoutubeHelper.getSongPlayerUrl(context, ytSong, allowLocal = allowLocal)
                .takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    override suspend fun resolveJioSaavnFallbackUrl(
        youtubeId: String,
        title: String,
        artist: String,
        durationMs: Long,
        preferKbps: Int
    ): String? = JioSaavnHelper.getFallbackStreamUrl(
        youtubeId = youtubeId,
        title = title,
        artist = artist,
        durationMs = durationMs,
        preferKbps = preferKbps
    )

    override suspend fun resolveShareStreamCandidates(
        context: Context,
        videoId: String,
        title: String,
        artist: String,
        durationMs: Long,
        tryCandidate: suspend (label: String, url: String, headers: Map<String, String>) -> File?
    ): File? {
        val ytUrl = resolveYoutubePlayerUrl(context, videoId, title, artist, allowLocal = false)
        if (!ytUrl.isNullOrBlank()) {
            val file = tryCandidate("YouTube", ytUrl, getYoutubeStreamHeaders(ytUrl))
            if (file != null) return file
        }
        val saavnUrl = resolveJioSaavnFallbackUrl(videoId, title, artist, durationMs)
        if (!saavnUrl.isNullOrBlank()) {
            val file = tryCandidate("JioSaavn", saavnUrl, emptyMap())
            if (file != null) return file
        }
        return null
    }

    override fun registerLocalFilePath(youtubeId: String, path: String) {
        YoutubeHelper.registerLocalFilePath(youtubeId, path)
    }

    override fun getCachedStreamMimeType(videoId: String): String? =
        YoutubeHelper.getMimeTypeForCachedUrl(videoId)

    override fun getHighResThumbnailUrl(url: String?): String? =
        YoutubeHelper.getHighResThumbnailUrl(url)

    override suspend fun fetchYoutubeSongs(context: Context): List<Song> = withContext(Dispatchers.IO) {
        runCatching {
            AppDatabase.getInstance(context).songRepository().getDownloadedSongs().map { it.toNativeSong() }
        }.getOrDefault(emptyList())
    }

    override suspend fun getSongByYoutubeId(context: Context, youtubeId: String): Song? = withContext(Dispatchers.IO) {
        runCatching {
            AppDatabase.getInstance(context).songRepository().getSong(youtubeId)?.toNativeSong()
        }.getOrNull()
    }

    override suspend fun likeYoutubeVideo(youtubeId: String, isFavorite: Boolean) {
        withContext(Dispatchers.IO) {
            runCatching { YouTube.likeVideo(youtubeId, isFavorite) }
        }
    }

    override suspend fun updateYoutubePlaylist(
        context: Context,
        playlistId: String,
        name: String,
        songIds: List<String>,
        coverImageUri: String?,
        coverColorArgb: Int?,
        coverIconName: String?,
        coverShapeType: String?,
        coverShapeDetail1: Float?,
        coverShapeDetail2: Float?,
        coverShapeDetail3: Float?,
        coverShapeDetail4: Float?
    ) {
        withContext(Dispatchers.IO) {
            runCatching {
                val cleanPlId = playlistId.removePrefix("yt_").removePrefix("youtube_")
                val repo = AppDatabase.getInstance(context).playlistRepository()
                val existing = repo.getPlaylistById(cleanPlId) ?: repo.getPlaylistById(playlistId)
                if (existing != null && existing.info.title != name && name.isNotBlank()) {
                    runCatching { YouTube.renamePlaylist(cleanPlId, name) }
                }
                if (existing != null) {
                    repo.insertPlaylist(
                        existing.info.copy(
                            title = name,
                            coverHref = coverImageUri ?: existing.info.coverHref
                        )
                    )
                }
            }
        }
    }

    override suspend fun addSongsToYoutubePlaylist(
        context: Context,
        playlistId: String,
        songIdsToAdd: List<String>,
        musicDao: MusicDao
    ): Boolean = withContext(Dispatchers.IO) {
        val isYt = playlistId.startsWith("yt_") || playlistId.startsWith("youtube_") ||
            playlistId.startsWith("PL") || playlistId.startsWith("VL")
        if (!isYt) return@withContext false
        runCatching {
            val cleanPlId = playlistId.removePrefix("yt_").removePrefix("youtube_").removePrefix("VL")
            val repo = AppDatabase.getInstance(context).playlistRepository()
            songIdsToAdd.forEach { rawId ->
                val cleanVid = rawId.removePrefix("youtube_")
                if (cleanVid.isNotBlank()) {
                    YouTube.addToPlaylist(cleanPlId, cleanVid)
                    repo.insertCrossRef(
                        com.saurav.pixelmusic.data.model.youtube.PlaylistSongCrossRef(
                            playlistId = cleanPlId,
                            songId = cleanVid,
                            position = Int.MAX_VALUE
                        )
                    )
                }
            }
            true
        }.getOrDefault(false)
    }

    override suspend fun syncYoutubeLibrary(force: Boolean) {
        youtubeLibrarySyncManager.get().syncNow()
    }

    override suspend fun syncYoutubeLikedSongs() {
        youtubeLibrarySyncManager.get().syncSongsAndLikes()
    }

    override suspend fun syncYoutubeSavedAlbums() {
        youtubeLibrarySyncManager.get().syncSavedAlbums()
    }

    override suspend fun syncYoutubePlaylists() {
        youtubeLibrarySyncManager.get().syncPlaylistsAndPodcasts()
    }

    override suspend fun syncYoutubeSubscribedArtists() {
        youtubeLibrarySyncManager.get().syncSubscribedArtists()
    }

    override suspend fun syncYoutubeFullWorker(
        context: Context,
        musicDao: MusicDao,
        favoritesDao: FavoritesDao,
        playlistPreferencesRepository: PlaylistPreferencesRepository,
        userPreferencesRepository: UserPreferencesRepository
    ) {
        youtubeLibrarySyncManager.get().syncNow()
    }

    override suspend fun resolveOnlineTrackForAi(query: String): Song? = withContext(Dispatchers.IO) {
        runCatching {
            YouTube.search(query, YouTube.SearchFilter.FILTER_SONG).getOrNull()
                ?.items?.filterIsInstance<SongItem>()?.firstOrNull()?.toNativeSong()
        }.getOrNull()
    }

    override suspend fun fetchRemotePlaylist(
        url: String,
        onProgress: (Int, Int) -> Unit
    ): Pair<String, List<Song>>? = withContext(Dispatchers.IO) {
        runCatching {
            val listId = url.substringAfter("list=").substringBefore("&").trim()
            if (listId.isBlank()) return@withContext null
            val page = YouTube.playlist(listId).getOrNull() ?: return@withContext null
            val songs = page.songs.map { it.toNativeSong() }
            onProgress(songs.size, songs.size)
            page.playlist.title.ifBlank { "Imported Playlist" } to songs
        }.getOrNull()
    }

    override suspend fun saveInnerTubeTokens(cookieString: String, dataSyncId: String) {
        YouTube.cookie = cookieString
        YouTube.dataSyncId = dataSyncId
        if (cookieString.isNotBlank()) {
            YouTube.snapshotAccountAuth()
        } else {
            YouTube.clearAccountAuthSnapshot()
        }
        datastoreRepository.saveCookies(Cookies(cookieString))
        datastoreRepository.saveDataSyncId(dataSyncId)
        if (cookieString.isNotBlank()) {
            withContext(Dispatchers.IO) {
                runCatching {
                    val info = YouTube.accountInfo().getOrNull()
                    if (info != null && info.name.isNotBlank()) {
                        datastoreRepository.updateYtAccountProfile(
                            name = info.name,
                            handle = info.channelHandle.orEmpty(),
                            avatarUrl = info.thumbnailUrl.orEmpty()
                        )
                    }
                }
            }
        }
    }

    override fun hasYoutubeLoginCookie(): Boolean = !YouTube.cookie.isNullOrBlank()

    override suspend fun fetchYoutubeHistory(): List<Song> = withContext(Dispatchers.IO) {
        runCatching {
            val historySongs = YouTube.musicHistory().getOrNull()
                ?.sections
                ?.flatMap { it.songs }
                .orEmpty()
                .map { it.toNativeSong() }
            if (historySongs.isNotEmpty()) {
                historySongs
            } else {
                val page = YouTube.library("FEmusic_history").getOrNull() ?: return@withContext emptyList()
                page.items.filterIsInstance<SongItem>().map { it.toNativeSong() }
            }
        }.getOrDefault(emptyList())
    }

    override suspend fun updateYoutubeProfile(name: String, handle: String) {
        withContext(Dispatchers.IO) {
            datastoreRepository.updateYtAccountProfile(
                name = name.trim(),
                handle = handle.trim(),
                avatarUrl = ""
            )
        }
    }

    override suspend fun fetchYoutubePlaylistSongs(playlistId: String): List<Song> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanId = playlistId.removePrefix("yt_").removePrefix("youtube_").removePrefix("VL")
            val page = YouTube.playlist(cleanId).getOrNull() ?: return@withContext emptyList()
            page.songs.map { it.toNativeSong() }
        }.getOrDefault(emptyList())
    }

    override suspend fun fetchYoutubeAlbumSongs(browseId: String): Pair<Album?, List<Song>>? = withContext(Dispatchers.IO) {
        runCatching {
            val page = YouTube.album(browseId).getOrNull() ?: return@withContext null
            val songs = page.songs.map { it.toNativeSong() }
            val albumItem = page.album
            val albumId = -(16_000_000_000_000L + abs(albumItem.title.lowercase().hashCode().toLong()))
            val artistName = albumItem.artists?.joinToString(", ") { it.name }.orEmpty()
            val album = Album(
                id = albumId,
                title = albumItem.title,
                artist = artistName,
                year = albumItem.year ?: 0,
                albumArtUriString = upgradeThumbnailUrlToHighQuality(albumItem.thumbnail),
                songCount = songs.size,
                dateAdded = System.currentTimeMillis()
            )
            com.saurav.pixelmusic.presentation.viewmodel.SearchStateHolder.albumIdMap[albumId] = browseId
            albumItem.playlistId?.takeIf { it.isNotBlank() }?.let { plId ->
                com.saurav.pixelmusic.presentation.viewmodel.SearchStateHolder.albumPlaylistIdMap[albumId] = plId
            }
            page.isSaved?.let { saved ->
                com.saurav.pixelmusic.presentation.viewmodel.SearchStateHolder.albumSavedStateMap[albumId] = saved
                runCatching { musicDao.setAlbumInLibrary(albumId, saved) }
            }
            com.saurav.pixelmusic.presentation.viewmodel.SearchStateHolder.albumFeedbackTokenMap[albumId] =
                page.saveFeedbackToken to page.removeFeedbackToken
            album to songs
        }.getOrNull()
    }

    override suspend fun fetchYoutubeArtistDetails(browseId: String): YoutubeArtistDetailsResult? = withContext(Dispatchers.IO) {
        runCatching {
            val page = YouTube.artist(browseId).getOrNull() ?: return@withContext null
            val artistId = -(17_000_000_000_000L + abs(page.artist.title.lowercase().hashCode().toLong()))
            val artist = Artist(
                id = artistId,
                name = page.artist.title,
                songCount = 0,
                imageUrl = upgradeThumbnailUrlToHighQuality(page.artist.thumbnail)
            )
            val songs = mutableListOf<Song>()
            val albums = mutableListOf<Album>()
            val singles = mutableListOf<Album>()
            val related = mutableListOf<Artist>()
            page.sections.forEach { section ->
                section.items.forEach { item ->
                    when (item) {
                        is SongItem -> songs.add(item.toNativeSong())
                        is AlbumItem -> {
                            val alb = Album(
                                id = -(16_000_000_000_000L + abs(item.title.lowercase().hashCode().toLong())),
                                title = item.title,
                                artist = item.artists?.joinToString(", ") { it.name }.orEmpty(),
                                year = item.year ?: 0,
                                albumArtUriString = upgradeThumbnailUrlToHighQuality(item.thumbnail),
                                songCount = 0,
                                dateAdded = System.currentTimeMillis()
                            )
                            if (section.title.contains("Single", ignoreCase = true)) singles.add(alb) else albums.add(alb)
                        }
                        is ArtistItem -> related.add(
                            Artist(
                                id = -(17_000_000_000_000L + abs(item.title.lowercase().hashCode().toLong())),
                                name = item.title,
                                songCount = 0,
                                imageUrl = upgradeThumbnailUrlToHighQuality(item.thumbnail)
                            )
                        )
                        else -> Unit
                    }
                }
            }
            YoutubeArtistDetailsResult(artist, songs, albums, singles, related)
        }.getOrNull()
    }

    override suspend fun fetchDailyMixYoutubeSupplement(
        seedSong: Song,
        existingIds: Set<String>,
        limit: Int,
        hideExplicit: Boolean,
        hideVideo: Boolean
    ): List<Song> = withContext(Dispatchers.IO) {
        runCatching {
            val videoId = seedSong.youtubeId ?: resolveYoutubeVideoIdByQuery("${seedSong.title} ${seedSong.artist}")
                ?: return@withContext emptyList()
            val next = YouTube.next(WatchEndpoint(videoId = videoId)).getOrNull() ?: return@withContext emptyList()
            var items = next.items
            if (hideExplicit) items = items.filterExplicit()
            if (hideVideo) items = items.filterVideo()
            items.map { it.toNativeSong() }
                .filter { it.id !in existingIds }
                .take(limit)
        }.getOrDefault(emptyList())
    }

    override suspend fun searchYoutube(
        query: String,
        filter: SearchFilterType,
        limit: Int
    ): List<SearchResultItem> = withContext(Dispatchers.IO) {
        runCatching {
            if (filter == SearchFilterType.ALL) {
                searchContinuation = null
                val summary = YouTube.searchSummary(query).getOrNull() ?: return@withContext emptyList()
                val items = summary.summaries.flatMap { it.items }.distinctBy { it.id }
                return@withContext mapYtItemsToSearchResults(items)
            }
            val ytFilter = when (filter) {
                SearchFilterType.SONGS -> YouTube.SearchFilter.FILTER_SONG
                SearchFilterType.VIDEOS -> YouTube.SearchFilter.FILTER_VIDEO
                SearchFilterType.ALBUMS -> YouTube.SearchFilter.FILTER_ALBUM
                SearchFilterType.ARTISTS -> YouTube.SearchFilter.FILTER_ARTIST
                SearchFilterType.PLAYLISTS -> YouTube.SearchFilter.FILTER_COMMUNITY_PLAYLIST
                SearchFilterType.FEATURED_PLAYLISTS -> YouTube.SearchFilter.FILTER_FEATURED_PLAYLIST
                SearchFilterType.PODCASTS -> YouTube.SearchFilter.FILTER_PODCAST
                SearchFilterType.EPISODES -> YouTube.SearchFilter.FILTER_EPISODE
                SearchFilterType.ALL -> YouTube.SearchFilter.FILTER_SONG
            }
            val result = YouTube.search(query, ytFilter).getOrNull() ?: return@withContext emptyList()
            searchContinuation = result.continuation
            mapYtItemsToSearchResults(result.items).take(limit)
        }.getOrDefault(emptyList())
    }

    override suspend fun getSearchSuggestions(query: String): List<String> = withContext(Dispatchers.IO) {
        runCatching {
            YouTube.searchSuggestions(query).getOrNull()?.queries.orEmpty()
        }.getOrDefault(emptyList())
    }

    override suspend fun loadMoreSearch(
        query: String,
        filter: SearchFilterType
    ): List<SearchResultItem> = withContext(Dispatchers.IO) {
        val token = searchContinuation ?: return@withContext emptyList()
        runCatching {
            val result = YouTube.searchContinuation(token).getOrNull() ?: return@withContext emptyList()
            searchContinuation = result.continuation
            mapYtItemsToSearchResults(result.items)
        }.getOrDefault(emptyList())
    }

    private fun mapYtItemsToSearchResults(items: List<saurav.shru.pixelmusic.innertube.models.YTItem>): List<SearchResultItem> {
        return items.mapNotNull { item ->
            when (item) {
                is SongItem -> SearchResultItem.SongItem(item.toNativeSong())
                is AlbumItem -> {
                    val artistName = item.artists?.joinToString(", ") { it.name }.orEmpty()
                    val alb = Album(
                        id = -(16_000_000_000_000L + abs(item.title.lowercase().hashCode().toLong())),
                        title = item.title,
                        artist = artistName,
                        year = item.year ?: 0,
                        albumArtUriString = upgradeThumbnailUrlToHighQuality(item.thumbnail),
                        songCount = 0,
                        dateAdded = System.currentTimeMillis()
                    )
                    com.saurav.pixelmusic.presentation.viewmodel.SearchStateHolder.albumIdMap[alb.id] = item.browseId
                    com.saurav.pixelmusic.presentation.viewmodel.SearchStateHolder.albumNameMap[alb.id] = item.title to artistName
                    SearchResultItem.AlbumItem(alb)
                }
                is ArtistItem -> {
                    val art = Artist(
                        id = -(17_000_000_000_000L + abs(item.title.lowercase().hashCode().toLong())),
                        name = item.title,
                        songCount = 0,
                        imageUrl = upgradeThumbnailUrlToHighQuality(item.thumbnail)
                    )
                    com.saurav.pixelmusic.presentation.viewmodel.SearchStateHolder.artistIdMap[art.id] = item.id
                    com.saurav.pixelmusic.presentation.viewmodel.SearchStateHolder.artistNameMap[art.id] = item.title
                    SearchResultItem.ArtistItem(art)
                }
                is PlaylistItem -> {
                    val pl = Playlist(
                        id = "yt_${item.id}",
                        name = item.title,
                        songIds = emptyList(),
                        coverImageUri = upgradeThumbnailUrlToHighQuality(item.thumbnail)
                    )
                    SearchResultItem.PlaylistItem(pl)
                }
            }
        }
    }

    override suspend fun prefetchTopYoutubeSong(context: Context, song: Song) {
        val ytId = song.youtubeId ?: return
        withContext(Dispatchers.IO) {
            runCatching {
                resolveYoutubePlayerUrl(context, ytId, song.title, song.artist, allowLocal = true)
            }
        }
    }

    override suspend fun getYoutubePlayableSong(videoId: String): Song? = withContext(Dispatchers.IO) {
        runCatching {
            val next = YouTube.next(WatchEndpoint(videoId = videoId)).getOrNull()
            next?.items?.firstOrNull { it.id == videoId }?.toNativeSong()
                ?: next?.items?.firstOrNull()?.toNativeSong()
        }.getOrNull()
    }

    override suspend fun getRadioQueueSongs(videoId: String?, playlistId: String?): List<Song> = withContext(Dispatchers.IO) {
        runCatching {
            YouTube.next(WatchEndpoint(videoId = videoId, playlistId = playlistId)).getOrNull()
                ?.items?.map { it.toNativeSong() }.orEmpty()
        }.getOrDefault(emptyList())
    }

    override suspend fun getRelatedSongs(videoId: String): List<Song> = withContext(Dispatchers.IO) {
        runCatching {
            YouTube.next(WatchEndpoint(videoId = videoId)).getOrNull()
                ?.items?.map { it.toNativeSong() }.orEmpty()
        }.getOrDefault(emptyList())
    }

    override suspend fun clearYoutubeDownloads(context: Context) {
        withContext(Dispatchers.IO) {
            runCatching { AppDatabase.clearDownloads(context) }
        }
    }

    override suspend fun getYoutubeUsername(): String =
        runCatching { datastoreRepository.ytUsername.first() }.getOrDefault("")

    override suspend fun getYoutubeAvatarUrl(): String =
        runCatching { datastoreRepository.ytAvatarUrl.first() }.getOrDefault("")

    override fun setPendingPixelJamCode(code: String) {
        _pendingPixelJamCode.value = code.takeIf { it.isNotBlank() }
    }

    fun setPendingPixelJamCodeOrNull(code: String?) {
        _pendingPixelJamCode.value = code?.takeIf { it.isNotBlank() }
    }

    override fun openPixelJamSheet() {
        _showPixelJamSheet.value = true
    }

    override fun closePixelJamSheet() {
        _showPixelJamSheet.value = false
    }

    fun refreshPixelJamPublicRooms() = pixelJamManager.refreshPublicRooms()
    fun getPixelJamInviteUrl(): String? = pixelJamManager.inviteUrlForCurrentRoom()
    fun changePixelJamRoomMode(mode: PixelJamRoomMode) = pixelJamManager.changeRoomMode(mode)
    fun grantPixelJamCoHost(uid: String) = pixelJamManager.grantCoHost(uid)
    fun revokePixelJamCoHost(uid: String) = pixelJamManager.revokeCoHost(uid)
    fun sendPixelJamChat(text: String, replyId: String?) = pixelJamManager.sendChat(text, replyId)
    fun approvePixelJamSuggestion(id: String) {
        val sug = pixelJamManager.suggestions.value.firstOrNull { it.suggestionId == id }
        pixelJamManager.approveSuggestion(id)
        val bridge = playerBridge ?: return
        if (sug != null) {
            bridge.scope.launch {
                val nativeSong = com.saurav.pixelmusic.data.model.youtube.Song(
                    youtubeId = sug.track.id,
                    title = sug.track.title,
                    artist = sug.track.artist,
                    thumbnailHref = sug.track.artworkUrl
                ).toNativeSong()
                bridge.addSongNextToQueue(nativeSong)
                bridge.sendToast("Approved & queued \"${sug.track.title}\"")
            }
        }
    }

    fun rejectPixelJamSuggestion(id: String) = pixelJamManager.rejectSuggestion(id)

    fun leavePixelJamRoom() {
        val bridge = playerBridge
        val currentSong = bridge?.currentSong()
        val queueSize = bridge?.currentQueue()?.size ?: 0
        stopPixelJamSyncLoop()
        pixelJamManager.leaveRoom()
        closePixelJamSheet()
        refillAutoQueueAfterPixelJamExit(currentSong, queueSize)
    }

    fun dismissPixelJamError() = pixelJamManager.dismissError()

    fun createPixelJamRoom(name: String, mode: PixelJamRoomMode) {
        startPixelJamSyncLoop()
        val avatar = playerBridge?.currentUserAvatarUrl().orEmpty()
        pixelJamManager.createRoom(name, mode, avatar)
    }

    fun joinPixelJamRoom(code: String, name: String) {
        startPixelJamSyncLoop()
        val avatar = playerBridge?.currentUserAvatarUrl().orEmpty()
        pixelJamManager.joinRoom(code, name, avatar)
    }

    fun suggestPixelJamTrack(query: String) {
        val bridge = playerBridge
        hooksScope.launch(Dispatchers.IO) {
            try {
                val song = resolveOnlineTrackForAi(query)
                if (song != null && !song.youtubeId.isNullOrBlank()) {
                    pixelJamManager.suggestTrack(song.toPixelJamTrack())
                    bridge?.sendToast("Suggested \"${song.title}\"")
                } else {
                    bridge?.sendToast("Could not find \"$query\"")
                }
            } catch (t: Throwable) {
                Timber.w(t, "PixelJam: suggestTrack search failed")
                bridge?.sendToast("Could not suggest \"$query\"")
            }
        }
    }

    fun syncPixelJamNow() {
        val bridge = playerBridge ?: return
        val snap = pixelJamManager.playbackState.value ?: return
        lastSyncedRemoteVideoId = null
        bridge.scope.launch { applyPixelJamPlayback(snap, force = true) }
    }

    private fun Song.toPixelJamTrack(): PixelJamTrack = PixelJamTrack(
        id = youtubeId?.ifBlank { id } ?: id,
        title = title,
        artist = artist,
        album = album,
        artworkUrl = albumArtUriString.orEmpty(),
        durationMs = duration,
        source = "youtube"
    )

    private fun handlePixelJamServerRestart(event: PixelJamServerRestartEvent) {
        val bridge = playerBridge
        val currentSong = bridge?.currentSong()
        val queueSize = bridge?.currentQueue()?.size ?: 0
        stopPixelJamSyncLoop()
        _pixelJamSyncDriftMs.value = 0L
        bridge?.sendToast(event.message, long = true)
        refillAutoQueueAfterPixelJamExit(currentSong, queueSize)
    }

    private fun refillAutoQueueAfterPixelJamExit(currentSong: Song?, queueSize: Int) {
        val bridge = playerBridge ?: return
        if (pixelJamManager.autoQueueOnLeave.value && currentSong != null && queueSize <= 1) {
            val videoId = currentSong.youtubeId?.takeIf { it.isNotBlank() }
                ?: currentSong.id.substringAfter("youtube_", "").takeIf { it.isNotBlank() }
            if (videoId != null) {
                bridge.scope.launch {
                    AutoQueueManager.isPaused = false
                    AutoQueueManager.reset()
                    AutoQueueManager.seed(
                        endpoint = WatchEndpoint(
                            videoId = videoId,
                            playlistId = "RDAMVM$videoId"
                        ),
                        continuation = null,
                        videoId = videoId
                    )
                    AutoQueueManager.forceRefill(forceRefresh = true)
                }
            }
        }
    }

    private fun startPixelJamSyncLoop() {
        val bridge = playerBridge ?: return
        if (pixelJamSyncJob?.isActive == true) return
        pixelJamSyncJob = bridge.scope.launch(Dispatchers.Main) {
            launch {
                pixelJamManager.events.collect { msg -> bridge.sendToast(msg) }
            }
            launch {
                pixelJamManager.uiState.collect { state ->
                    when (state) {
                        is PixelJamUiState.InRoom -> {
                            AutoQueueManager.isPaused = !state.isHost
                            if (state.isMainHost) {
                                publishCurrentTrackIfHost()
                            } else {
                                pixelJamManager.playbackState.value?.let { snap ->
                                    applyPixelJamPlayback(snap, force = false)
                                }
                            }
                        }
                        is PixelJamUiState.Idle -> {
                            AutoQueueManager.isPaused = false
                        }
                        else -> Unit
                    }
                }
            }
            launch {
                pixelJamManager.playbackState.collect { snap ->
                    if (snap != null) {
                        applyPixelJamPlayback(snap, force = false)
                    }
                }
            }
            var tick = 0
            while (isActive) {
                delay(1_200L)
                tick++
                if (pixelJamManager.isActive()) {
                    if (pixelJamManager.canControlPlayback()) {
                        publishCurrentTrackIfHost()
                    } else if (tick % 3 == 0) {
                        pixelJamManager.playbackState.value?.let { snap ->
                            convergeToPixelJamSnapshot(snap)
                        }
                    }
                }
            }
        }
    }

    private fun publishCurrentTrackIfHost() {
        val bridge = playerBridge ?: return
        if (!pixelJamManager.canControlPlayback() || sessionSyncBypass) return
        val song = bridge.currentSong() ?: return
        val videoId = song.youtubeId?.ifBlank { null } ?: return
        val pos = bridge.currentPositionMs()
        val isPlaying = bridge.isPlaying()

        if (videoId != lastPublishedVideoId) {
            lastPublishedVideoId = videoId
            lastPublishedIsPlaying = isPlaying
            val room = pixelJamManager.uiState.value as? PixelJamUiState.InRoom
            jamHistoryRepository.recordTrack(
                videoId = videoId,
                title = song.title,
                artist = song.artist,
                album = song.album,
                artworkUrl = song.albumArtUriString.orEmpty(),
                durationMs = song.duration,
                roomCode = room?.roomCode.orEmpty(),
                roomName = room?.roomName.orEmpty()
            )
            pixelJamManager.sendPlaybackAction(
                action = "change_track",
                track = song.toPixelJamTrack(),
                positionMs = pos,
                isPlaying = isPlaying
            )
        } else if (lastPublishedIsPlaying != isPlaying) {
            lastPublishedIsPlaying = isPlaying
            pixelJamManager.sendPlaybackAction(
                action = if (isPlaying) "play" else "pause",
                track = song.toPixelJamTrack(),
                positionMs = pos,
                isPlaying = isPlaying
            )
        }

        if (pixelJamManager.isMainHost()) {
            val queue = bridge.currentQueue()
            val curIdx = queue.indexOfFirst { it.id == song.id }
            val upcoming = if (curIdx >= 0) {
                queue.drop(curIdx + 1).filter { !it.youtubeId.isNullOrBlank() }.take(5)
            } else {
                emptyList()
            }
            val ids = upcoming.map { it.youtubeId.orEmpty() }
            if (ids != lastPublishedQueueIds) {
                lastPublishedQueueIds = ids
                pixelJamManager.publishQueue(upcoming.map { it.toPixelJamTrack() })
            }
        }
    }

    private suspend fun applyPixelJamPlayback(snap: PixelJamPlaybackState, force: Boolean) {
        val bridge = playerBridge ?: return
        if (!pixelJamManager.isActive()) return
        val myId = pixelJamManager.myUserId()
        if (!force && snap.fromUserId.isNotBlank() && snap.fromUserId == myId) return
        val remoteTrack = snap.currentTrack ?: return
        val localVideoId = bridge.currentSong()?.youtubeId

        if (remoteTrack.id != localVideoId && (force || remoteTrack.id != lastSyncedRemoteVideoId)) {
            lastSyncedRemoteVideoId = remoteTrack.id
            lastPublishedVideoId = remoteTrack.id
            lastPublishedIsPlaying = snap.isPlaying
            lastPixelJamTrackStartAtMs = System.currentTimeMillis()
            _pixelJamSyncDriftMs.value = 0L
            val room = pixelJamManager.uiState.value as? PixelJamUiState.InRoom
            jamHistoryRepository.recordTrack(
                videoId = remoteTrack.id,
                title = remoteTrack.title.ifBlank { "Unknown title" },
                artist = remoteTrack.artist,
                album = remoteTrack.album,
                artworkUrl = remoteTrack.artworkUrl,
                durationMs = remoteTrack.durationMs,
                roomCode = room?.roomCode.orEmpty(),
                roomName = room?.roomName.orEmpty()
            )
            val song = com.saurav.pixelmusic.data.model.youtube.Song(
                youtubeId = remoteTrack.id,
                title = remoteTrack.title.ifBlank { "Unknown title" },
                artist = remoteTrack.artist,
                thumbnailHref = remoteTrack.artworkUrl
            ).toNativeSong()
            sessionSyncBypass = true
            try {
                bridge.playSongs(listOf(song), song, "PixelJam")
            } finally {
                sessionSyncBypass = false
            }
            val livePos = if (snap.isPlaying) {
                snap.positionMs + (pixelJamManager.estimatedServerNowMs() - snap.serverTimeMs).coerceAtLeast(0L)
            } else {
                snap.positionMs
            }
            if (livePos > 4_000L || !snap.isPlaying) {
                bridge.scope.launch {
                    val deadline = System.currentTimeMillis() + 8_000L
                    while (isActive && System.currentTimeMillis() < deadline) {
                        if (bridge.currentSong()?.youtubeId == remoteTrack.id && bridge.totalDurationMs() > 0L) {
                            convergeToPixelJamSnapshot(snap)
                            break
                        }
                        delay(250L)
                    }
                }
            }
            return
        }
        convergeToPixelJamSnapshot(snap)
    }

    private fun convergeToPixelJamSnapshot(snap: PixelJamPlaybackState) {
        val bridge = playerBridge ?: return
        if (!pixelJamManager.isActive() || sessionSyncBypass) return
        val remoteTrack = snap.currentTrack ?: return
        if (bridge.currentSong()?.youtubeId != remoteTrack.id) {
            if (bridge.currentSong() == null && snap.isPlaying) {
                lastSyncedRemoteVideoId = null
                bridge.scope.launch { applyPixelJamPlayback(snap, force = true) }
            }
            return
        }

        sessionSyncBypass = true
        try {
            val rawExpected = if (snap.isPlaying) {
                val elapsed = (pixelJamManager.estimatedServerNowMs() - snap.serverTimeMs)
                    .coerceAtLeast(0L)
                snap.positionMs + elapsed
            } else {
                snap.positionMs
            }.coerceAtLeast(0L)
            val expected = if (remoteTrack.durationMs > 0L) {
                rawExpected.coerceAtMost(remoteTrack.durationMs)
            } else {
                rawExpected
            }
            val curPos = bridge.currentPositionMs()
            val totalDur = bridge.totalDurationMs()
                .takeIf { it > 0L } ?: remoteTrack.durationMs
            val drift = abs(expected - curPos)
            _pixelJamSyncDriftMs.value = drift

            val nowMs = System.currentTimeMillis()
            val inStartGrace = (nowMs - lastPixelJamTrackStartAtMs) < PIXELJAM_START_GRACE_MS && expected < 4_000L
            val inOutro = totalDur > 0L && (totalDur - curPos < PIXELJAM_OUTRO_GUARD_MS || totalDur - expected < PIXELJAM_OUTRO_GUARD_MS)
            val canSeek = !inStartGrace && !inOutro && (nowMs - lastPixelJamSeekAtMs) >= PIXELJAM_SEEK_COOLDOWN_MS

            if (bridge.isPlaying() != snap.isPlaying && (!inStartGrace || !snap.isPlaying)) {
                if (drift > PIXELJAM_DRIFT_THRESHOLD_MS && canSeek) {
                    lastPixelJamSeekAtMs = nowMs
                    bridge.seekTo(expected)
                }
                bridge.playPause()
                return
            }
            if (drift > PIXELJAM_DRIFT_THRESHOLD_MS && canSeek) {
                lastPixelJamSeekAtMs = nowMs
                bridge.seekTo(expected)
            }
        } finally {
            sessionSyncBypass = false
        }
    }

    override suspend fun insertYoutubeSongsToYtDb(context: Context, songs: List<Song>) {
        withContext(Dispatchers.IO) {
            runCatching {
                val repo = AppDatabase.getInstance(context).songRepository()
                val ytSongs = songs.map { s ->
                    val ytId = s.youtubeId ?: s.id.removePrefix("youtube_")
                    com.saurav.pixelmusic.data.model.youtube.Song(
                        youtubeId = ytId,
                        title = s.title,
                        artist = s.artist,
                        thumbnailHref = s.albumArtUriString.orEmpty()
                    )
                }
                repo.createAll(ytSongs)
            }
        }
    }

    override fun observeYoutubePlaylists(
        context: Context,
        coverPrefs: SharedPreferences,
        getOrCreateTimestamps: (String, Long, String, List<String>) -> Pair<Long, Long>
    ): Flow<List<Playlist>> {
        val db = AppDatabase.getInstance(context)
        return db.playlistRepository().observeAll().map { playlists ->
            playlists.map { pl ->
                val info = pl.info
                val songIds = pl.songs.map { "youtube_${it.youtubeId}" }
                val (created, modified) = getOrCreateTimestamps(
                    info.id,
                    System.currentTimeMillis(),
                    info.title,
                    songIds
                )
                Playlist(
                    id = "yt_${info.id}",
                    name = info.title,
                    songIds = songIds,
                    coverImageUri = info.coverHref.takeIf { it.isNotBlank() },
                    createdAt = created,
                    lastModified = modified,
                    source = "YOUTUBE"
                )
            }
        }
    }

    override suspend fun removeSongFromYoutubePlaylist(
        context: Context,
        playlistId: String,
        rawId: String,
        songIdToRemove: String
    ) {
        withContext(Dispatchers.IO) {
            runCatching {
                val cleanPl = playlistId.removePrefix("yt_").removePrefix("youtube_").removePrefix("VL")
                val cleanVid = songIdToRemove.removePrefix("youtube_")
                val setIds = YouTube.playlistEntrySetVideoIds(cleanPl, cleanVid).getOrNull().orEmpty()
                setIds.firstOrNull()?.let { setVid ->
                    YouTube.removeFromPlaylist(cleanPl, cleanVid, setVid)
                }
                AppDatabase.getInstance(context).playlistRepository().deleteCrossRef(cleanPl, cleanVid)
            }
        }
    }

    override suspend fun fetchYoutubeSongDetailsForImport(
        youtubeId: String,
        fallbackTitle: String,
        fallbackArtist: String,
        fallbackDuration: Long,
        fallbackAlbum: String
    ): Song = withContext(Dispatchers.IO) {
        getYoutubePlayableSong(youtubeId) ?: Song.emptySong().copy(
            id = "youtube_$youtubeId",
            title = fallbackTitle,
            artist = fallbackArtist,
            album = fallbackAlbum,
            duration = fallbackDuration,
            youtubeId = youtubeId,
            contentUriString = "youtube://$youtubeId"
        )
    }

    override suspend fun searchYoutubeSongForImport(
        title: String,
        artist: String,
        fallbackDuration: Long,
        fallbackAlbum: String
    ): Song? = withContext(Dispatchers.IO) {
        val query = listOf(title, artist).filter { it.isNotBlank() }.joinToString(" ")
        resolveOnlineTrackForAi(query)
    }

    override suspend fun fetchYouTubeLinkPlaylistForImport(
        playlistId: String,
        musicRepository: MusicRepository,
        onProgress: (Int, Int, String, String) -> Unit
    ): Triple<String, List<Song>, String>? = withContext(Dispatchers.IO) {
        runCatching {
            val page = YouTube.playlist(playlistId).getOrNull() ?: return@withContext null
            val songs = page.songs.map { it.toNativeSong() }
            val resolvedTitle = page.playlist.title.ifBlank { "YouTube Playlist" }
            onProgress(songs.size, songs.size, resolvedTitle, "")
            Triple(resolvedTitle, songs, page.playlist.thumbnail.orEmpty())
        }.getOrNull()
    }

    override suspend fun fetchSpotifyLinkPlaylistForImport(
        playlistId: String,
        isAlbum: Boolean,
        isTrack: Boolean,
        musicRepository: MusicRepository,
        onProgress: (Int, Int, String, String) -> Unit
    ): Triple<String, List<Song>, Int>? = withContext(Dispatchers.IO) {
        runCatching {
            val http = OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .build()
            val client = SpotifyPlaylistClient(http)
            val (name, tracks) = client.fetchPlaylist(playlistId, isAlbum = isAlbum, isTrack = isTrack)
            val resolved = mutableListOf<Song>()
            tracks.forEachIndexed { idx, track ->
                onProgress(idx + 1, tracks.size, track.title, track.artist)
                val match = searchYoutubeSongForImport(track.title, track.artist, track.durationMs)
                if (match != null) resolved.add(match)
            }
            Triple(name, resolved, tracks.size)
        }.getOrNull()
    }

    override suspend fun uploadPlaylistToYouTubeMusic(
        name: String,
        songs: List<Song>,
        onProgress: (Int, Int) -> Unit
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val videoIds = songs.mapNotNull { it.youtubeId?.takeIf { id -> id.isNotBlank() } }
            val plId = YouTube.createPlaylist(name, videoIds).getOrThrow()
            onProgress(videoIds.size, videoIds.size)
            plId
        }
    }

    override fun onMainViewModelInit(scope: CoroutineScope) {
        scope.launch(Dispatchers.IO) {
            if (hasYoutubeLoginCookie()) {
                runCatching { youtubeLibrarySyncManager.get().syncNow() }
            }
        }
    }

    override suspend fun fetchYoutubeLyrics(song: Song): String? = withContext(Dispatchers.IO) {
        val videoId = song.youtubeId ?: return@withContext null
        runCatching {
            val next = YouTube.next(WatchEndpoint(videoId = videoId)).getOrNull() ?: return@withContext null
            val endpoint = next.lyricsEndpoint ?: return@withContext null
            YouTube.lyrics(endpoint).getOrNull()
        }.getOrNull()
    }

    override fun onPlaybackSkip(songId: String) {
        AutoQueueManager.registerSkip(songId)
    }

    override suspend fun resolveOnlineAlbumIdByQuery(albumTitle: String, artistName: String): String? =
        withContext(Dispatchers.IO) {
            runCatching {
                val query = listOf(albumTitle, artistName).filter { it.isNotBlank() }.joinToString(" ")
                YouTube.search(query, YouTube.SearchFilter.FILTER_ALBUM).getOrNull()
                    ?.items?.filterIsInstance<AlbumItem>()?.firstOrNull()?.browseId
            }.getOrNull()
        }

    override suspend fun subscribeYoutubeChannel(browseId: String, subscribe: Boolean) {
        subscribeYoutubeChannelResult(browseId, subscribe)
    }

    override suspend fun subscribeYoutubeChannelResult(browseId: String, subscribe: Boolean): Boolean =
        withContext(Dispatchers.IO) {
            runCatching {
                val channelId = if (browseId.startsWith("UC")) {
                    browseId
                } else {
                    YouTube.getChannelId(browseId).takeIf { it.isNotBlank() } ?: browseId
                }
                YouTube.subscribeChannel(channelId, subscribe).isSuccess
            }.getOrDefault(false)
        }

    override suspend fun searchYoutubeArtistBrowseId(artistName: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            YouTube.search(artistName, YouTube.SearchFilter.FILTER_ARTIST).getOrNull()
                ?.items?.filterIsInstance<ArtistItem>()?.firstOrNull()?.id
        }.getOrNull()
    }

    override suspend fun loadYoutubeArtistMoreItems(browseId: String?, params: String?): List<Any> {
        if (browseId.isNullOrBlank()) return emptyList()
        return withContext(Dispatchers.IO) {
            runCatching {
                YouTube.artistItems(BrowseEndpoint(browseId = browseId, params = params)).getOrNull()
                    ?.items?.mapNotNull { item ->
                        when (item) {
                            is SongItem -> item.toNativeSong()
                            is AlbumItem -> Album(
                                id = -(16_000_000_000_000L + abs(item.title.lowercase().hashCode().toLong())),
                                title = item.title,
                                artist = item.artists?.joinToString(", ") { it.name }.orEmpty(),
                                year = item.year ?: 0,
                                albumArtUriString = upgradeThumbnailUrlToHighQuality(item.thumbnail),
                                songCount = 0,
                                dateAdded = System.currentTimeMillis()
                            )
                            else -> null
                        }
                    }.orEmpty()
            }.getOrDefault(emptyList())
        }
    }

    override suspend fun fetchFullYoutubeArtistPage(browseId: String): ArtistFullPageResult? =
        withContext(Dispatchers.IO) {
            runCatching {
                val page = YouTube.artist(browseId).getOrNull() ?: return@withContext null
                val artistId = -(17_000_000_000_000L + abs(page.artist.title.lowercase().hashCode().toLong()))
                val artist = Artist(
                    id = artistId,
                    name = page.artist.title,
                    songCount = 0,
                    imageUrl = upgradeThumbnailUrlToHighQuality(page.artist.thumbnail)
                )
                val popularSongs = mutableListOf<Song>()
                val albumSections = mutableListOf<ArtistAlbumSectionData>()
                val singlesAndEPs = mutableListOf<ArtistAlbumSectionData>()
                var albumsMoreRef: ArtistBrowseMoreRef? = null
                var singlesMoreRef: ArtistBrowseMoreRef? = null
                var songsMoreRef: ArtistBrowseMoreRef? = null

                page.sections.forEach { section ->
                    val more = section.moreEndpoint?.let { ArtistBrowseMoreRef(it.browseId, it.params) }
                    val isSingleSection = section.title.contains("Single", ignoreCase = true)
                    section.items.forEach { item ->
                        when (item) {
                            is SongItem -> {
                                popularSongs.add(item.toNativeSong())
                                if (songsMoreRef == null && more != null) songsMoreRef = more
                            }
                            is AlbumItem -> {
                                val data = ArtistAlbumSectionData(
                                    albumId = -(16_000_000_000_000L + abs(item.title.lowercase().hashCode().toLong())),
                                    title = item.title,
                                    year = item.year,
                                    albumArtUriString = upgradeThumbnailUrlToHighQuality(item.thumbnail),
                                    browseId = item.browseId
                                )
                                if (isSingleSection) {
                                    singlesAndEPs.add(data)
                                    if (singlesMoreRef == null && more != null) singlesMoreRef = more
                                } else {
                                    albumSections.add(data)
                                    if (albumsMoreRef == null && more != null) albumsMoreRef = more
                                }
                            }
                            else -> Unit
                        }
                    }
                }
                ArtistFullPageResult(
                    artist = artist,
                    popularSongs = popularSongs,
                    albumSections = albumSections,
                    singlesAndEPs = singlesAndEPs,
                    description = page.description,
                    subscriberCount = page.artist.subscriberCountText ?: page.artist.monthlyListenerCountText,
                    albumsMoreRef = albumsMoreRef,
                    singlesMoreRef = singlesMoreRef,
                    songsMoreRef = songsMoreRef,
                    radioPlaylistId = page.artist.radioEndpoint?.playlistId,
                    radioVideoId = page.artist.radioEndpoint?.videoId,
                    shufflePlaylistId = page.artist.shuffleEndpoint?.playlistId,
                    shuffleVideoId = page.artist.shuffleEndpoint?.videoId
                )
            }.getOrNull()
        }

    override suspend fun fetchYoutubeArtistItems(ref: ArtistBrowseMoreRef): ArtistItemsPageResult? =
        withContext(Dispatchers.IO) {
            runCatching {
                val page = YouTube.artistItems(BrowseEndpoint(ref.browseId, ref.params)).getOrNull()
                    ?: return@withContext null
                val albums = page.items.filterIsInstance<AlbumItem>().map { item ->
                    ArtistAlbumSectionData(
                        albumId = -(16_000_000_000_000L + abs(item.title.lowercase().hashCode().toLong())),
                        title = item.title,
                        year = item.year,
                        albumArtUriString = upgradeThumbnailUrlToHighQuality(item.thumbnail),
                        browseId = item.browseId
                    )
                }
                val songs = page.items.filterIsInstance<SongItem>().map { it.toNativeSong() }
                ArtistItemsPageResult(albums = albums, songs = songs, continuation = page.continuation)
            }.getOrNull()
        }

    override suspend fun fetchYoutubeArtistItemsContinuation(continuation: String): ArtistItemsPageResult? =
        withContext(Dispatchers.IO) {
            runCatching {
                val page = YouTube.artistItemsContinuation(continuation).getOrNull() ?: return@withContext null
                val albums = page.items.filterIsInstance<AlbumItem>().map { item ->
                    ArtistAlbumSectionData(
                        albumId = -(16_000_000_000_000L + abs(item.title.lowercase().hashCode().toLong())),
                        title = item.title,
                        year = item.year,
                        albumArtUriString = upgradeThumbnailUrlToHighQuality(item.thumbnail),
                        browseId = item.browseId
                    )
                }
                val songs = page.items.filterIsInstance<SongItem>().map { it.toNativeSong() }
                ArtistItemsPageResult(albums = albums, songs = songs, continuation = page.continuation)
            }.getOrNull()
        }

    override fun observeHasYoutubeLoginCookie(): Flow<Boolean> =
        datastoreRepository.settings.map { it.cookies.toRawCookie().isNotBlank() }

    override fun observeYoutubeQueueSettings(): Flow<YtQueueSettingsSummary> =
        datastoreRepository.settings.map { s ->
            YtQueueSettingsSummary(
                preloadQueueEnabled = s.preloadQueueEnabled,
                preloadQueueSize = s.preloadQueueSize,
                autoQueueEnabled = s.autoQueueEnabled,
                avoidRepetitiveSongs = s.avoidRepetitiveSongs
            )
        }

    override fun observeYoutubeProfile(): Flow<YtProfileSummary> =
        combine(
            datastoreRepository.ytUsername,
            datastoreRepository.ytHandle,
            datastoreRepository.ytAvatarUrl,
            datastoreRepository.ytIsProUser
        ) { name, handle, avatar, isPro ->
            YtProfileSummary(username = name, handle = handle, avatarUrl = avatar, isPro = isPro)
        }

    override fun observeYoutubeAccounts(): Flow<List<YtAccountSummary>> =
        datastoreRepository.ytAccounts.map { list ->
            val sorted = list.sortedByDescending { it.isActive }
            sorted.map { acc ->
                YtAccountSummary(
                    slot = acc.slot,
                    name = acc.username,
                    handle = acc.handle,
                    avatarUrl = acc.avatarUrl,
                    isPro = false
                )
            }
        }

    override suspend fun switchYtAccount(slot: Int) {
        datastoreRepository.setActiveYtAccount(slot)
        val raw = datastoreRepository.ytRawCookies(slot)
        YouTube.cookie = raw
        if (raw.isNotBlank()) {
            YouTube.snapshotAccountAuth()
        } else {
            YouTube.clearAccountAuthSnapshot()
        }
        if (raw.isNotBlank() && datastoreRepository.ytUsername.first().isBlank()) {
            hooksScope.launch(Dispatchers.IO) {
                runCatching {
                    val info = YouTube.accountInfo().getOrNull()
                    if (info != null && info.name.isNotBlank()) {
                        datastoreRepository.updateYtAccountProfile(
                            slot = slot,
                            name = info.name,
                            handle = info.channelHandle.orEmpty(),
                            avatarUrl = info.thumbnailUrl.orEmpty()
                        )
                    }
                }
            }
        }
    }

    override suspend fun removeYtAccount(slot: Int): Boolean {
        val removed = datastoreRepository.removeYtAccount(slot)
        val activeSlot = getActiveYtAccountSlot()
        val raw = datastoreRepository.ytRawCookies(activeSlot)
        YouTube.cookie = raw
        if (raw.isNotBlank()) {
            YouTube.snapshotAccountAuth()
        } else {
            YouTube.clearAccountAuthSnapshot()
        }
        return removed
    }

    override suspend fun getActiveYtAccountSlot(): Int =
        datastoreRepository.activeYtAccount.first()

    override suspend fun setYoutubePreloadQueueEnabled(enabled: Boolean) {
        datastoreRepository.save(DatastoreRepository.PreferenceKeys.PRELOAD_QUEUE_ENABLED, enabled)
    }

    override suspend fun setYoutubePreloadQueueSize(size: Int) {
        datastoreRepository.save(DatastoreRepository.PreferenceKeys.PRELOAD_QUEUE_SIZE, size)
    }

    override suspend fun setYoutubeAutoQueueEnabled(enabled: Boolean) {
        datastoreRepository.save(DatastoreRepository.PreferenceKeys.AUTO_QUEUE_ENABLED, enabled)
    }

    override suspend fun setYoutubeAvoidRepetitiveSongs(enabled: Boolean) {
        datastoreRepository.save(DatastoreRepository.PreferenceKeys.AVOID_REPETITIVE_SONGS, enabled)
    }

    override suspend fun createYoutubePlaylist(name: String, videoIds: List<String>?): Result<String> =
        withContext(Dispatchers.IO) {
            YouTube.createPlaylist(name, videoIds).onSuccess { newPlaylistId ->
                runCatching {
                    val cleanId = newPlaylistId.removePrefix("VL")
                    val repo = AppDatabase.getInstance(appContext).playlistRepository()
                    repo.insertPlaylist(
                        com.saurav.pixelmusic.data.model.youtube.PlaylistInfo(
                            id = cleanId,
                            title = name,
                            coverHref = ""
                        )
                    )
                    videoIds?.forEachIndexed { idx, vid ->
                        val cleanVid = vid.removePrefix("youtube_")
                        if (cleanVid.isNotBlank()) {
                            repo.insertCrossRef(
                                com.saurav.pixelmusic.data.model.youtube.PlaylistSongCrossRef(
                                    playlistId = cleanId,
                                    songId = cleanVid,
                                    position = idx
                                )
                            )
                        }
                    }
                }
            }
        }

    override suspend fun deleteYoutubePlaylist(playlistId: String) {
        withContext(Dispatchers.IO) {
            val cleanId = playlistId.removePrefix("yt_").removePrefix("youtube_").removePrefix("VL")
            runCatching { YouTube.deletePlaylist(cleanId) }
            runCatching { AppDatabase.getInstance(appContext).playlistRepository().deleteFullPlaylist(cleanId) }
        }
    }

    override suspend fun renameYoutubePlaylist(playlistId: String, newName: String) {
        withContext(Dispatchers.IO) {
            val cleanId = playlistId.removePrefix("yt_").removePrefix("youtube_").removePrefix("VL")
            runCatching { YouTube.renamePlaylist(cleanId, newName) }
            runCatching {
                val repo = AppDatabase.getInstance(appContext).playlistRepository()
                val existing = repo.getPlaylistById(cleanId)
                if (existing != null) {
                    repo.insertPlaylist(existing.info.copy(title = newName))
                }
            }
        }
    }

    override suspend fun addToYoutubePlaylist(playlistId: String, videoId: String) {
        withContext(Dispatchers.IO) {
            val cleanPl = playlistId.removePrefix("yt_").removePrefix("youtube_").removePrefix("VL")
            val cleanVid = videoId.removePrefix("youtube_")
            runCatching { YouTube.addToPlaylist(cleanPl, cleanVid) }
        }
    }

    override suspend fun removeFromYoutubePlaylistByVideoId(playlistId: String, videoId: String) {
        withContext(Dispatchers.IO) {
            val cleanPl = playlistId.removePrefix("yt_").removePrefix("youtube_").removePrefix("VL")
            val cleanVid = videoId.removePrefix("youtube_")
            runCatching {
                val setIds = YouTube.playlistEntrySetVideoIds(cleanPl, cleanVid).getOrNull().orEmpty()
                setIds.firstOrNull()?.let { YouTube.removeFromPlaylist(cleanPl, cleanVid, it) }
                AppDatabase.getInstance(appContext).playlistRepository().deleteCrossRef(cleanPl, cleanVid)
            }
        }
    }

    override suspend fun moveYoutubePlaylistSong(
        playlistId: String,
        setVideoId: String,
        successorSetVideoId: String?,
        predecessorSetVideoId: String?
    ) {
        withContext(Dispatchers.IO) {
            val cleanPl = playlistId.removePrefix("yt_").removePrefix("youtube_").removePrefix("VL")
            runCatching {
                YouTube.moveSongPlaylist(cleanPl, setVideoId, successorSetVideoId, predecessorSetVideoId)
            }
        }
    }

    override suspend fun fetchYoutubePlaylistPageWithSetIds(
        playlistId: String,
        onPage: suspend (title: String, thumbnail: String?, songs: List<Song>, setVideoIds: List<String>) -> Unit
    ): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val cleanPl = playlistId.removePrefix("yt_").removePrefix("youtube_").removePrefix("VL")
            val page = YouTube.playlist(cleanPl).getOrNull() ?: return@withContext false
            val allYtSongs = mutableListOf<com.saurav.pixelmusic.data.model.youtube.Song>()
            val songs = page.songs.map { it.toNativeSong() }
            allYtSongs += songs.map { s ->
                com.saurav.pixelmusic.data.model.youtube.Song(
                    youtubeId = s.youtubeId ?: s.id.removePrefix("youtube_"),
                    title = s.title,
                    artist = s.artist,
                    thumbnailHref = s.albumArtUriString.orEmpty()
                )
            }
            val setIds = page.songs.map { it.setVideoId.orEmpty() }
            val resolvedTitle = page.playlist.title.ifBlank { "Playlist" }
            val resolvedThumb = upgradeThumbnailUrlToHighQuality(page.playlist.thumbnail)
            onPage(resolvedTitle, resolvedThumb, songs, setIds)
            var continuation = page.songsContinuation ?: page.continuation
            while (continuation != null) {
                val next = YouTube.playlistContinuation(continuation).getOrNull() ?: break
                val nextSongs = next.songs.map { it.toNativeSong() }
                allYtSongs += nextSongs.map { s ->
                    com.saurav.pixelmusic.data.model.youtube.Song(
                        youtubeId = s.youtubeId ?: s.id.removePrefix("youtube_"),
                        title = s.title,
                        artist = s.artist,
                        thumbnailHref = s.albumArtUriString.orEmpty()
                    )
                }
                val nextSetIds = next.songs.map { it.setVideoId.orEmpty() }
                onPage(resolvedTitle, resolvedThumb, nextSongs, nextSetIds)
                continuation = next.continuation
            }
            // Persist hydrated tracks into AppDatabase so Library Playlists shows real song counts
            runCatching {
                val db = AppDatabase.getInstance(appContext)
                val existing = db.playlistRepository().getPlaylistById(cleanPl)
                if (existing != null) {
                    db.playlistRepository().insertPlaylistWithSongsPreserving(
                        playlist = com.saurav.pixelmusic.data.model.youtube.Playlist(
                            info = existing.info.copy(
                                title = resolvedTitle,
                                coverHref = resolvedThumb ?: existing.info.coverHref
                            ),
                            unsortedSongs = allYtSongs,
                            crossRefs = allYtSongs.mapIndexed { idx, s ->
                                com.saurav.pixelmusic.data.model.youtube.PlaylistSongCrossRef(
                                    playlistId = cleanPl,
                                    songId = s.youtubeId,
                                    position = idx
                                )
                            }
                        ),
                        songDataSource = db.songRepository()
                    )
                }
            }
            true
        }.getOrDefault(false)
    }

    override fun attachPlayerPixelJamBridge(bridge: PlayerPixelJamBridge) {
        playerBridge = bridge
        pixelJamRestartJob?.cancel()
        pixelJamRestartJob = bridge.scope.launch(Dispatchers.Main) {
            pixelJamManager.serverRestartEvents.collect { event ->
                handlePixelJamServerRestart(event)
            }
        }
        if (pixelJamManager.isActive()) {
            startPixelJamSyncLoop()
        }
    }

    override fun blockTransportForPixelJamGuest(): Boolean {
        if (pixelJamManager.isActive() && !pixelJamManager.canControlPlayback() && !sessionSyncBypass) {
            val msg = if (pixelJamManager.isRadioRoom()) {
                "24/7 Live Radio — playback is synced automatically"
            } else {
                appContext.getString(R.string.listen_together_host_only)
            }
            playerBridge?.sendToast(msg)
            return true
        }
        return false
    }

    override fun stopPixelJamSyncLoop() {
        pixelJamSyncJob?.cancel()
        pixelJamSyncJob = null
        lastSyncedRemoteVideoId = null
        lastPublishedVideoId = null
        lastPublishedIsPlaying = null
        lastPublishedQueueIds = emptyList()
        sessionSyncBypass = false
        _pixelJamSyncDriftMs.value = 0L
        AutoQueueManager.isPaused = false
    }

    override fun leavePixelJamIfActiveFromDismiss(): Boolean {
        if (!pixelJamManager.isActive()) return false
        leavePixelJamRoom()
        return true
    }

    override fun observeYoutubeAutoQueueEnabled(): Flow<Boolean> =
        datastoreRepository.settings.map { it.autoQueueEnabled }

    override suspend fun toggleYoutubeAutoQueueEnabled(current: Boolean) {
        setYoutubeAutoQueueEnabled(!current)
    }

    override suspend fun fetchAllYoutubeSongsForAi(context: Context): List<Song> =
        fetchYoutubeSongs(context)

    override suspend fun generateLastFmMix(
        song: Song,
        onToast: (String) -> Unit
    ): List<Song>? = withContext(Dispatchers.IO) {
        runCatching {
            val raw = LastFM.get(
                "track.getSimilar",
                mapOf("artist" to song.artist, "track" to song.title, "limit" to "15")
            ).getOrNull() ?: return@withContext null
            val arr = JSONObject(raw).optJSONObject("similartracks")?.optJSONArray("track") ?: JSONArray()
            val results = mutableListOf<Song>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val t = obj.optString("name")
                val a = obj.optJSONObject("artist")?.optString("name").orEmpty()
                if (t.isNotBlank()) {
                    searchYoutubeSongForImport(t, a)?.let { results.add(it) }
                }
            }
            if (results.isEmpty()) {
                onToast("No Last.fm similar tracks found")
                null
            } else {
                listOf(song) + results
            }
        }.getOrNull()
    }

    override suspend fun fetchRadioNext(
        videoId: String?,
        playlistId: String?,
        params: String?,
        minDurationSec: Int
    ): Result<RadioNextResult> = withContext(Dispatchers.IO) {
        runCatching {
            val next = YouTube.next(WatchEndpoint(videoId = videoId, playlistId = playlistId, params = params))
                .getOrThrow()
            val songs = next.items
                .map { it.toNativeSong() }
                .filter { minDurationSec <= 0 || it.duration <= 0L || it.duration >= minDurationSec * 1000L }
            RadioNextResult(
                songs = songs,
                videoId = next.endpoint.videoId,
                playlistId = next.endpoint.playlistId,
                continuation = next.continuation
            )
        }
    }

    override suspend fun fetchArtistMoreSongs(
        ref: ArtistBrowseMoreRef,
        minDurationSec: Int
    ): List<Song> = withContext(Dispatchers.IO) {
        runCatching {
            YouTube.artistItems(BrowseEndpoint(ref.browseId, ref.params)).getOrNull()
                ?.items?.filterIsInstance<SongItem>()?.map { it.toNativeSong() }
                ?.filter { minDurationSec <= 0 || it.duration <= 0L || it.duration >= minDurationSec * 1000L }
                .orEmpty()
        }.getOrDefault(emptyList())
    }

    override suspend fun fetchArtistRadioSongs(
        artistName: String,
        seedVideoId: String?,
        minDurationSec: Int
    ): List<Song> = withContext(Dispatchers.IO) {
        val vid = seedVideoId ?: resolveYoutubeVideoIdByQuery(artistName) ?: return@withContext emptyList()
        fetchRadioNext(vid, "RDAMVM$vid", null, minDurationSec).getOrNull()?.songs.orEmpty()
    }

    override suspend fun resolveYoutubeVideoIdByQuery(query: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            YouTube.search(query, YouTube.SearchFilter.FILTER_SONG).getOrNull()
                ?.items?.filterIsInstance<SongItem>()?.firstOrNull()?.id
        }.getOrNull()
    }

    override fun resetAutoQueue() {
        AutoQueueManager.reset()
    }

    override fun seedAutoQueue(videoId: String, playlistId: String?, continuation: String?) {
        AutoQueueManager.seed(WatchEndpoint(videoId = videoId, playlistId = playlistId), continuation, videoId)
    }

    override fun forceRefillAutoQueue() {
        AutoQueueManager.forceRefill(true)
    }

    override fun buildMixQueue(seedSong: Song, relatedSongs: List<Song>): List<Song> =
        kotlinx.coroutines.runBlocking { AutoQueueManager.buildMixQueue(seedSong, relatedSongs) }

    override fun getCachedStreamBitrateAndMime(videoId: String, uriString: String): Pair<Int?, String?> =
        YoutubeHelper.getBitrateForCachedUrl(videoId) to YoutubeHelper.getMimeTypeForCachedUrl(videoId)

    override suspend fun registerYoutubePlayback(videoId: String, playlistId: String?) {
        // Handled continuously with playback + watchtime pings via handleYoutubeWatchtimeStateChange
        if (activeHistoryVideoId == videoId) return
        if (YouTube.cookie.isNullOrBlank()) return
        startYoutubeHistorySession(videoId = videoId, playlistId = playlistId, durationSec = 0f)
    }

    override suspend fun resolvePlayerErrorFallbackUrl(
        context: Context,
        song: Song,
        mediaId: String,
        currentUriStr: String
    ): String? {
        val ytId = song.youtubeId ?: mediaId.removePrefix("youtube_")
        if (ytId.isBlank()) return null
        invalidateYoutubeStreamCache(ytId)
        val saavn = resolveJioSaavnFallbackUrl(ytId, song.title, song.artist, song.duration)
        if (!saavn.isNullOrBlank()) return saavn
        return resolveYoutubePlayerUrl(context, ytId, song.title, song.artist, allowLocal = false)
    }

    override suspend fun markYoutubeSongDownloaded(context: Context, videoId: String) {
        withContext(Dispatchers.IO) {
            runCatching {
                AppDatabase.getInstance(context).songRepository().markAsPermanentlyDownloaded(videoId)
            }
        }
    }

    override suspend fun syncYoutubeLikedSongsIfLoggedIn() {
        if (hasYoutubeLoginCookie()) {
            youtubeLibrarySyncManager.get().syncSongsAndLikes()
        }
    }

    override suspend fun startLastFmAuth(apiKey: String, apiSecret: String): Result<String> =
        withContext(Dispatchers.IO) {
            LastFM.initialize(apiKey, apiSecret)
            LastFM.getToken().map { "${it.token}|${LastFM.getAuthUrl(it.token)}" }
        }

    override suspend fun pollLastFmSession(
        apiKey: String,
        apiSecret: String,
        token: String
    ): Result<Pair<String, String>> = withContext(Dispatchers.IO) {
        LastFM.initialize(apiKey, apiSecret)
        LastFM.getSession(token).map { auth ->
            LastFM.sessionKey = auth.session.key
            auth.session.key to auth.session.name
        }
    }

    override fun clearLastFmSession() {
        LastFM.sessionKey = null
    }

    override fun refreshQuickPicks() {
        _quickPicksRefreshRequests.tryEmit(Unit)
    }

    override fun savePixelJamDisplayName(name: String) {
        pixelJamManager.saveDisplayName(name)
    }

    override suspend fun likeYoutubeVideoResult(youtubeId: String, isFavorite: Boolean): Boolean =
        withContext(Dispatchers.IO) {
            YouTube.likeVideo(youtubeId, isFavorite).isSuccess
        }

    override suspend fun likeYoutubePlaylist(playlistId: String, like: Boolean): Boolean =
        withContext(Dispatchers.IO) {
            val cleanId = playlistId.removePrefix("yt_").removePrefix("youtube_")
            YouTube.likePlaylist(cleanId, like).isSuccess
        }

    override suspend fun sendYoutubeFeedback(feedbackTokens: List<String>): Boolean =
        withContext(Dispatchers.IO) {
            YouTube.feedback(feedbackTokens).isSuccess
        }

    override suspend fun addToYoutubePlaylistResult(playlistId: String, videoId: String): String? =
        withContext(Dispatchers.IO) {
            YouTube.addToPlaylist(playlistId, videoId).getOrNull()
        }

    override suspend fun deleteYoutubeLocalPlaylist(context: Context, playlistId: String) {
        withContext(Dispatchers.IO) {
            val cleanId = playlistId.removePrefix("yt_").removePrefix("youtube_").removePrefix("VL")
            runCatching {
                val ytPlaylistRepo = AppDatabase.getInstance(context).playlistRepository()
                ytPlaylistRepo.deleteFullPlaylist(cleanId)
            }
        }
    }

    override suspend fun renameYoutubeLocalPlaylist(context: Context, playlistId: String, newName: String): Boolean =
        withContext(Dispatchers.IO) {
            val cleanId = playlistId.removePrefix("yt_").removePrefix("youtube_").removePrefix("VL")
            runCatching {
                val repo = AppDatabase.getInstance(context).playlistRepository()
                val ytPlaylist = repo.getPlaylistById(cleanId) ?: return@withContext false
                runCatching { YouTube.renamePlaylist(cleanId, newName) }
                repo.insertPlaylist(ytPlaylist.info.copy(title = newName))
                true
            }.getOrDefault(false)
        }

    override fun onServicePlayerChanged(player: Player) {
        AutoQueueManager.updatePlayer(player)
        QueuePreloadManager.updatePlayer(player)
    }

    override fun resetAndReseedAutoQueue() {
        AutoQueueManager.resetAndReseedFromCurrentSong()
    }

    override fun onPlayerSeekTo(song: Song?, positionMs: Long, isPlaying: Boolean) {
        if (!sessionSyncBypass && pixelJamManager.canControlPlayback()) {
            val track = song?.let {
                val ytId = it.youtubeId ?: it.id.removePrefix("youtube_")
                PixelJamTrack(
                    id = ytId,
                    title = it.title,
                    artist = it.artist,
                    album = it.album,
                    artworkUrl = it.albumArtUriString.orEmpty(),
                    durationMs = it.duration
                )
            }
            pixelJamManager.sendPlaybackAction(
                action = "seek",
                track = track,
                positionMs = positionMs,
                isPlaying = isPlaying
            )
        }
    }

    override fun observeJamHistory(): Flow<List<JamHistoryEntry>> = jamHistoryRepository.entries

    override suspend fun clearJamHistory() {
        jamHistoryRepository.clear()
    }

    override suspend fun removeJamHistoryItem(videoId: String) {
        jamHistoryRepository.remove(videoId)
    }
}
