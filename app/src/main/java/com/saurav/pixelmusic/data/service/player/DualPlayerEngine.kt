package com.saurav.pixelmusic.data.service.player

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.util.LruCache
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes as Media3AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MimeTypes
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.source.CompositeMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaPeriod
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.Allocator
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.mp4.Mp4Extractor
import androidx.datastore.preferences.core.edit
import com.saurav.pixelmusic.audiolab.CrossfadeDurationKey
import com.saurav.pixelmusic.audiolab.CrossmixAlwaysMixKey
import com.saurav.pixelmusic.audiolab.CrossmixLength
import com.saurav.pixelmusic.audiolab.CrossmixLengthKey
import com.saurav.pixelmusic.audiolab.CrossmixMode
import com.saurav.pixelmusic.audiolab.CrossmixStartLatencyKey
import com.saurav.pixelmusic.audiolab.CrossmixStuntsKey
import com.saurav.pixelmusic.audiolab.CrossmixStyleAuto
import com.saurav.pixelmusic.audiolab.CrossmixStyleKey
import com.saurav.pixelmusic.audiolab.CrossmixTempoMatch
import com.saurav.pixelmusic.audiolab.CrossmixTempoMatchKey
import com.saurav.pixelmusic.audiolab.DefaultTransitionMode
import com.saurav.pixelmusic.audiolab.HiResOutputKey
import com.saurav.pixelmusic.audiolab.audio.CrossmixClockSink
import com.saurav.pixelmusic.audiolab.audio.CrossmixTransitionAudioProcessor
import com.saurav.pixelmusic.audiolab.crossmix.CrossmixAnalysisRepository
import com.saurav.pixelmusic.audiolab.crossmix.CrossmixDirector
import com.saurav.pixelmusic.audiolab.crossmix.CrossmixSettings
import com.saurav.pixelmusic.audiolab.crossmix.CrossmixStyle
import com.saurav.pixelmusic.audiolab.toEnum
import com.saurav.pixelmusic.audiolab.transitionModeOf
import com.saurav.pixelmusic.data.model.TransitionSettings
import com.saurav.pixelmusic.data.preferences.UserPreferencesRepository
import com.saurav.pixelmusic.data.preferences.dataStore
import com.saurav.pixelmusic.utils.envelope
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlinx.coroutines.async
import kotlinx.coroutines.Deferred



data class ActiveDecoderInfo(
    val name: String,
    val isHardware: Boolean
)

@OptIn(UnstableApi::class)
@Singleton
class DualPlayerEngine @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val connectivityStateHolder: com.saurav.pixelmusic.presentation.viewmodel.ConnectivityStateHolder,
    private val editionHooks: com.saurav.pixelmusic.edition.EditionHooks,
    private val userPreferencesRepository: UserPreferencesRepository,
    private val musicDaoLazy: dagger.Lazy<com.saurav.pixelmusic.data.database.MusicDao>,
    private val equalizerService: com.saurav.pixelmusic.audiolab.EqualizerService,
    private val audioFxService: com.saurav.pixelmusic.audiolab.AudioFxService,
    private val audioLabStore: com.saurav.pixelmusic.audiolab.AudioLabStore,
    private val audioOutputs: com.saurav.pixelmusic.audiolab.AudioOutputs,
    private val audioPassController: com.saurav.pixelmusic.audiolab.audio.pass.AudioPassController,
) {
    private companion object {
        private const val AUDIO_OFFLOAD_BUFFERING_FALLBACK_MS = 4_000L
        private const val MAX_AUXILIARY_TIMELINE_ITEMS = 200
        private val LOCAL_MEDIA_SCHEMES = setOf("content", "file", "android.resource")
        private val REMOTE_MEDIA_SCHEMES = setOf("http", "https", "youtube")
    }

    data class TransitionTarget(
        val mediaItem: MediaItem,
        val absoluteIndex: Int,
        val queueSize: Int
    )

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    var hiFiModeEnabled: Boolean = false
        private set
    private var audioOffloadEnabled = false
    private var sessionOffloadDisabled = false
    private var transitionJob: Job? = null
    private var bufferingFallbackJob: Job? = null
    private var transitionRunning = false
    @Volatile
    var activeTransitionTargetIndex: Int = C.INDEX_UNSET
        private set
    private var preResolutionJob: Job? = null
    private var queueSnapshot: List<MediaItem> = emptyList()
    private var activeWindowStartIndex = 0
    private var activePlayerUsesWindowedQueue = false
    private var preparedWindowStartIndex = 0
    private var preparedPlayerUsesWindowedQueue = false

    private val streamOkHttpClient: okhttp3.OkHttpClient by lazy {
        com.saurav.pixelmusic.data.network.NetworkProxyConfig.applyTo(okhttp3.OkHttpClient.Builder())
            .connectionPool(okhttp3.ConnectionPool(16, 5, java.util.concurrent.TimeUnit.MINUTES))
            .dispatcher(okhttp3.Dispatcher().apply {
                maxRequests = 48
                maxRequestsPerHost = 16
            })
            .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
            .pingInterval(20, java.util.concurrent.TimeUnit.SECONDS)
            .protocols(listOf(okhttp3.Protocol.HTTP_2, okhttp3.Protocol.HTTP_1_1))
            .fastFallback(true)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()
    }

    private lateinit var playerA: ExoPlayer
    // Lazily allocated only when a crossfade transition is prepared, and released after 30s idle.
    private var playerB: ExoPlayer? = null
    private var playerBIdleReleaseJob: Job? = null

    private val onPlayerSwappedListeners = mutableListOf<(Player) -> Unit>()
    private val onTransitionDisplayPlayerListeners = mutableListOf<(Player) -> Unit>()
    private val onTransitionFinishedListeners = mutableListOf<() -> Unit>()

    private var onPlayerAboutToBeReleasedListener: ((Player) -> Unit)? = null

    fun setOnPlayerAboutToBeReleasedListener(listener: (Player) -> Unit) {
        onPlayerAboutToBeReleasedListener = listener
    }
    
    private val _activeAudioSessionId = MutableStateFlow(0)
    val activeAudioSessionId: StateFlow<Int> = _activeAudioSessionId.asStateFlow()

    private val _activeDecoderInfo = MutableStateFlow<ActiveDecoderInfo?>(null)
    val activeDecoderInfo: StateFlow<ActiveDecoderInfo?> = _activeDecoderInfo.asStateFlow()

    val losslessUpgradeState: StateFlow<LosslessUpgradeUiState>
        get() = losslessUpgradeDirector.upgradeState

    private val crossmixProcessors = java.util.WeakHashMap<Player, CrossmixTransitionAudioProcessor>()

    @Volatile
    var crossmixMode: CrossmixMode = DefaultTransitionMode
        private set

    @Volatile
    var crossfadeDurationSeconds: Float = 4f
        private set

    @Volatile
    private var currentCrossmixSettings: CrossmixSettings = CrossmixSettings.Default

    @Volatile
    private var learnedStartLatencyMsValue: Double? = null

    private val _crossmixStatus = MutableStateFlow("")
    val crossmixStatus: StateFlow<String> = _crossmixStatus.asStateFlow()

    private val _isCrossmixing = MutableStateFlow(false)
    val isCrossmixing: StateFlow<Boolean> = _isCrossmixing.asStateFlow()

    private val crossmixAnalyses: CrossmixAnalysisRepository by lazy {
        CrossmixAnalysisRepository(context) { createMediaDataSourceFactory() }
    }

    val crossmixDirector: CrossmixDirector by lazy {
        CrossmixDirector(
            scope = scope,
            host = object : CrossmixDirector.Host {
                override val currentPlayer: ExoPlayer
                    get() = playerA

                override fun processorFor(player: Player): CrossmixTransitionAudioProcessor? =
                    crossmixProcessors[player]

                override fun createIncoming(
                    index: Int,
                    positionMs: Long,
                    parameters: PlaybackParameters,
                ): ExoPlayer {
                    val count = playerA.mediaItemCount
                    val items = ArrayList<MediaItem>(count)
                    for (i in 0 until count) {
                        items.add(playerA.getMediaItemAt(i))
                    }
                    val incoming = buildPlayer(enableOffload = false)
                    incoming.repeatMode = playerA.repeatMode
                    incoming.shuffleModeEnabled = playerA.shuffleModeEnabled
                    incoming.playbackParameters = parameters
                    if (items.isNotEmpty() && index in items.indices) {
                        incoming.setMediaItems(items, index, positionMs.coerceAtLeast(0L))
                    }
                    incoming.playWhenReady = false
                    return incoming
                }

                override fun promote(incoming: ExoPlayer, outgoing: ExoPlayer) {
                    outgoing.removeListener(masterPlayerListener)
                    outgoing.removeAnalyticsListener(masterPlayerListener)

                    playerA = incoming
                    playerA.pauseAtEndOfMediaItems = false
                    outgoing.pauseAtEndOfMediaItems = false
                    playerA.addListener(masterPlayerListener)
                    playerA.addAnalyticsListener(masterPlayerListener)
                    if (playerA.playWhenReady) requestAudioFocus()

                    onPlayerSwappedListeners.forEach { it(playerA) }
                    _activeAudioSessionId.value = playerA.audioSessionId
                }

                override fun release(outgoing: ExoPlayer) {
                    outgoing.removeListener(masterPlayerListener)
                    outgoing.removeAnalyticsListener(masterPlayerListener)
                    onPlayerAboutToBeReleasedListener?.invoke(outgoing)
                    crossmixProcessors.remove(outgoing)
                    runCatching {
                        outgoing.pause()
                        outgoing.stop()
                        outgoing.clearMediaItems()
                        outgoing.release()
                    }
                    scope.launch {
                        kotlinx.coroutines.delay(50L)
                        if (::playerA.isInitialized && playerA.isPlaying) {
                            maybeStartLosslessUpgrade(playerA.currentMediaItem)
                        }
                    }
                }

                override fun discard(incoming: ExoPlayer) {
                    crossmixProcessors.remove(incoming)
                    runCatching {
                        incoming.pause()
                        incoming.stop()
                        incoming.clearMediaItems()
                        incoming.release()
                    }
                }

                override fun crossmixBlocker(hasCustomTransition: Boolean): String? {
                    if (isReleased) return "Player is released"
                    if (!hasCustomTransition && crossmixMode != CrossmixMode.CROSSMIX) {
                        return "CrossMix is off"
                    }
                    return null
                }

                override fun nextIndex(): Int {
                    val timeline = playerA.currentTimeline
                    if (timeline.isEmpty) return C.INDEX_UNSET
                    val current = playerA.currentMediaItemIndex
                    if (current == C.INDEX_UNSET) return C.INDEX_UNSET
                    return timeline.getNextWindowIndex(current, playerA.repeatMode, playerA.shuffleModeEnabled)
                }

                override fun nextIndexAfter(index: Int): Int {
                    val timeline = playerA.currentTimeline
                    if (timeline.isEmpty || index == C.INDEX_UNSET) return C.INDEX_UNSET
                    return timeline.getNextWindowIndex(index, playerA.repeatMode, playerA.shuffleModeEnabled)
                }

                override suspend fun lyrics(item: MediaItem): String? = null

                override fun baseParameters(): PlaybackParameters {
                    val pb = audioLabStore.playback.value
                    return PlaybackParameters(pb.speed, pb.pitch)
                }

                override fun onMixingChanged(mixing: Boolean) {
                    transitionRunning = mixing
                    _isCrossmixing.value = mixing
                    if (!mixing) {
                        onTransitionFinishedListeners.forEach { it() }
                    }
                }

                override fun onStatus(status: String) {
                    _crossmixStatus.value = status
                }

                override fun albumOf(index: Int): String? =
                    if (index in 0 until playerA.mediaItemCount) {
                        playerA.getMediaItemAt(index).mediaMetadata.albumTitle?.toString()
                    } else {
                        null
                    }

                override fun settings(): CrossmixSettings = currentCrossmixSettings

                override fun learnedStartLatencyMs(): Double? = learnedStartLatencyMsValue

                override fun onStartLatencyLearned(ms: Double) {
                    learnedStartLatencyMsValue = ms
                    scope.launch(Dispatchers.IO) {
                        runCatching {
                            context.dataStore.edit { it[CrossmixStartLatencyKey] = ms.toFloat() }
                        }
                    }
                }
            },
            analyses = crossmixAnalyses,
        )
    }

    private val losslessUpgradeDirector: LosslessUpgradeDirector by lazy {
        LosslessUpgradeDirector(
            scopeProvider = { scope },
            host = object : LosslessUpgradeDirector.Host {
                override val currentPlayer: ExoPlayer
                    get() = playerA

                override fun canSwap(): Boolean =
                    !isReleased && !transitionRunning && !crossmixDirector.isTransitioning

                override fun tailReservedMs(): Long =
                    if (crossmixMode != CrossmixMode.OFF) {
                        (crossfadeDurationSeconds * 1000f).toLong().coerceAtLeast(4_000L)
                    } else {
                        0L
                    }

                override suspend fun find(
                    youtubeId: String,
                    title: String,
                    artist: String,
                    durationMs: Long,
                    album: String,
                    excludedSourceKeys: Set<String>,
                ): com.saurav.pixelmusic.edition.LosslessUpgradeCandidate? =
                    editionHooks.resolveLosslessUpgradeStream(
                        context = context,
                        youtubeId = youtubeId,
                        title = title,
                        artist = artist,
                        durationMs = durationMs,
                        album = album,
                        excludedSourceKeys = excludedSourceKeys,
                    )

                override fun createStandby(
                    mediaId: String,
                    youtubeId: String,
                    candidate: com.saurav.pixelmusic.edition.LosslessUpgradeCandidate,
                    positionMs: Long,
                ): ExoPlayer? {
                    val currentIndex = playerA.currentMediaItemIndex
                    val count = playerA.mediaItemCount
                    if (currentIndex !in 0 until count) return null
                    val currentItem = playerA.getMediaItemAt(currentIndex)
                    if (currentItem.mediaId != mediaId) return null

                    val resolvedUri = runCatching { Uri.parse(candidate.uri) }.getOrNull() ?: return null
                    val cleanResolved = candidate.uri.substringBefore('?')
                    val itemBuilder = currentItem.buildUpon()
                        .setUri(resolvedUri)
                    if (!resolvedUri.scheme.equals("tg", ignoreCase = true)) {
                        itemBuilder.setCustomCacheKey(youtubeId)
                    } else {
                        itemBuilder.setCustomCacheKey(null)
                    }
                    when {
                        candidate.mimeType == MimeTypes.APPLICATION_MPD || cleanResolved.endsWith(".mpd", ignoreCase = true) ->
                            itemBuilder.setMimeType(MimeTypes.APPLICATION_MPD)
                        candidate.mimeType == MimeTypes.APPLICATION_M3U8 || cleanResolved.endsWith(".m3u8", ignoreCase = true) ->
                            itemBuilder.setMimeType(MimeTypes.APPLICATION_M3U8)
                        !candidate.mimeType.isNullOrBlank() ->
                            itemBuilder.setMimeType(candidate.mimeType)
                    }
                    val upgradedItem = itemBuilder.build()

                    val items = ArrayList<MediaItem>(count)
                    for (i in 0 until count) {
                        items.add(if (i == currentIndex) upgradedItem else playerA.getMediaItemAt(i))
                    }

                    val standby = buildPlayer(enableOffload = false, fastStartLoadControl = true)
                    if (currentWakeMode != C.WAKE_MODE_NONE) {
                        runCatching { standby.setWakeMode(currentWakeMode) }
                    }
                    standby.repeatMode = playerA.repeatMode
                    standby.shuffleModeEnabled = playerA.shuffleModeEnabled
                    standby.playbackParameters = playerA.playbackParameters
                    standby.volume = 0f
                    standby.setMediaItems(items, currentIndex, positionMs.coerceAtLeast(0L))
                    standby.playWhenReady = false
                    standby.prepare()
                    return standby
                }

                override fun promote(
                    standby: ExoPlayer,
                    outgoing: ExoPlayer,
                    youtubeId: String,
                    candidate: com.saurav.pixelmusic.edition.LosslessUpgradeCandidate,
                ) {
                    val canonicalUri = "youtube://$youtubeId"
                    runCatching { Uri.parse(candidate.uri) }.getOrNull()?.let { parsed ->
                        resolvedUriCache.put(canonicalUri, parsed)
                        activePlaybackResolvedUris[canonicalUri] = parsed
                    }

                    outgoing.removeListener(masterPlayerListener)
                    outgoing.removeAnalyticsListener(masterPlayerListener)

                    playerA = standby
                    playerA.pauseAtEndOfMediaItems = false
                    outgoing.pauseAtEndOfMediaItems = false
                    playerA.addListener(masterPlayerListener)
                    playerA.addAnalyticsListener(masterPlayerListener)
                    if (playerA.playWhenReady) requestAudioFocus()

                    onPlayerSwappedListeners.forEach { it(playerA) }
                    _activeAudioSessionId.value = playerA.audioSessionId
                    editionHooks.onLosslessUpgradePromoted(youtubeId, candidate)
                }

                override fun onCandidateFailed(
                    youtubeId: String,
                    candidate: com.saurav.pixelmusic.edition.LosslessUpgradeCandidate,
                ) {
                    editionHooks.onLosslessUpgradeCandidateFailed(youtubeId, candidate)
                }

                override fun finish(outgoing: ExoPlayer) {
                    outgoing.removeListener(masterPlayerListener)
                    outgoing.removeAnalyticsListener(masterPlayerListener)
                    onPlayerAboutToBeReleasedListener?.invoke(outgoing)
                    crossmixProcessors.remove(outgoing)
                    runCatching {
                        outgoing.pause()
                        outgoing.stop()
                        outgoing.clearMediaItems()
                        outgoing.release()
                    }
                }

                override fun discard(standby: ExoPlayer) {
                    crossmixProcessors.remove(standby)
                    runCatching {
                        standby.pause()
                        standby.stop()
                        standby.clearMediaItems()
                        standby.release()
                    }
                }
            },
        )
    }

    private fun maybeStartLosslessUpgrade(mediaItem: MediaItem?) {
        val item = mediaItem ?: return
        if (isReleased || transitionRunning || crossmixDirector.isTransitioning || losslessUpgradeDirector.isSwapping) return
        val ytId = extractYoutubeIdFromMediaItem(item) ?: return
        val canonicalKey = "youtube://$ytId"
        val currentResolved = activePlaybackResolvedUris[canonicalKey]?.toString()
            ?: item.localConfiguration?.uri?.toString().orEmpty()
        // Already playing a local file, Telegram lossless stream, or add-on lossless stream.
        if (currentResolved.startsWith("file://", ignoreCase = true) ||
            currentResolved.startsWith("tg://", ignoreCase = true) ||
            editionHooks.isAddonStreamUri(currentResolved)
        ) {
            return
        }
        if (!editionHooks.shouldFastStartLosslessUpgrade(context, ytId)) return

        val title = item.mediaMetadata.title?.toString().orEmpty()
        val artist = item.mediaMetadata.artist?.toString().orEmpty()
        if (title.isBlank()) return
        val album = item.mediaMetadata.albumTitle?.toString().orEmpty()
        val durationMs = playerA.duration.takeIf { it > 0L && it != C.TIME_UNSET }
            ?: (item.mediaMetadata.extras?.getLong(
                com.saurav.pixelmusic.utils.MediaItemBuilder.EXTERNAL_EXTRA_DURATION,
                0L
            ) ?: 0L)

        losslessUpgradeDirector.start(
            mediaId = item.mediaId,
            youtubeId = ytId,
            title = title,
            artist = artist,
            durationMs = durationMs,
            album = album,
        )
    }

    fun isCrossmixModeActive(): Boolean = crossmixMode == CrossmixMode.CROSSMIX

    fun cachedBeatMs(mediaId: String?): Double? {
        if (mediaId.isNullOrBlank()) return null
        val bpm = crossmixAnalyses.cachedReliableBpm(mediaId) ?: return null
        return if (bpm > 0) 60_000.0 / bpm.toDouble() else null
    }

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var audioFocusRequest: AudioFocusRequest? = null
    private var volumeReceiverRegistered = false
    private val volumeChangeReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: android.content.Intent?) {
            syncSystemVolumeFraction()
        }
    }

    private fun syncSystemVolumeFraction() {
        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val curVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).coerceIn(0, maxVol)
        audioLabStore.setSystemVolume(curVol.toFloat() / maxVol.toFloat())
    }
    private var isFocusLossPause = false
    private var lastPlayWhenReadyAtMs: Long = 0L
    private var lastPlayingAtMs: Long = 0L
    private var lastSeekAtMs: Long = 0L

    var incomingTrackReplayGainVolume: Float? = null

    private var isDucked = false

    @Volatile
    private var activeStreamingQuality: com.saurav.pixelmusic.data.preferences.StreamingAudioQuality =
        com.saurav.pixelmusic.data.preferences.StreamingAudioQuality.AUTO

    private val focusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                Timber.tag("TransitionDebug").d("AudioFocus LOSS. Pausing.")
                isFocusLossPause = false
                isDucked = false
                playerA.playWhenReady = false
                playerB?.playWhenReady = false
                abandonAudioFocus()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                Timber.tag("TransitionDebug").d("AudioFocus LOSS_TRANSIENT. Pausing.")
                isFocusLossPause = playerA.playWhenReady || (transitionRunning && playerB?.playWhenReady == true)
                playerA.playWhenReady = false
                playerB?.playWhenReady = false
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                Timber.tag("TransitionDebug").d("AudioFocus LOSS_TRANSIENT_CAN_DUCK. Ducking volume.")
                if (playerA.isPlaying) {
                    isDucked = true
                    playerA.volume = playerA.volume * 0.2f
                }
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                Timber.tag("TransitionDebug").d("AudioFocus GAIN. Resuming if paused by loss.")
                if (isDucked) {
                    isDucked = false
                    playerA.volume = 1f
                }
                if (isFocusLossPause) {
                    isFocusLossPause = false
                    playerA.playWhenReady = true
                    if (transitionRunning) playerB?.playWhenReady = true
                }
            }
        }
    }

    private val masterPlayerListener = object : Player.Listener, AnalyticsListener {
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (playWhenReady) {
                lastPlayWhenReadyAtMs = SystemClock.elapsedRealtime()
                requestAudioFocus()
            } else {
                cancelAudioOffloadFallback()
                abandonAudioFocus()
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) {
                lastPlayingAtMs = SystemClock.elapsedRealtime()
                cancelAudioOffloadFallback()
                maybeStartLosslessUpgrade(playerA.currentMediaItem)
            }
            crossmixDirector.nudge()
            if (isPlaying && crossmixMode == CrossmixMode.CROSSMIX) {
                crossmixDirector.schedule()
            }
        }

        override fun onAudioDecoderInitialized(
            eventTime: AnalyticsListener.EventTime,
            decoderName: String,
            initializedTimestampMs: Long,
            initializationDurationMs: Long
        ) {
            val isHardware = AudioDecoderPolicy.isLikelyHardwareDecoder(decoderName)
            _activeDecoderInfo.value = ActiveDecoderInfo(decoderName, isHardware)
            audioPassController.updateDecoder(decoderName, isHardware)
            Timber.tag("DualPlayerEngine").d("Audio decoder initialized: %s (Hardware: %b)", decoderName, isHardware)
        }

        override fun onAudioUnderrun(
            eventTime: AnalyticsListener.EventTime,
            bufferSize: Int,
            bufferSizeMs: Long,
            elapsedSinceLastFeedMs: Long
        ) {
            audioPassController.recordUnderrun()
        }

        override fun onAudioSessionIdChanged(audioSessionId: Int) {
            if (audioSessionId != 0 && _activeAudioSessionId.value != audioSessionId) {
                _activeAudioSessionId.value = audioSessionId
                Timber.tag("TransitionDebug").d("Master audio session changed: %d", audioSessionId)
            }
        }

        override fun onAudioSinkError(
            eventTime: AnalyticsListener.EventTime,
            audioSinkError: Exception
        ) {
            Timber.tag("DualPlayerEngine").w(audioSinkError, "AudioSink error detected (audioOffloadEnabled=%b)", audioOffloadEnabled)
            if (audioOffloadEnabled) {
                disableAudioOffloadForSession(
                    reason = "AudioSink error while offload enabled: ${audioSinkError.message}"
                )
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            audioPassController.updateCurrentMedia(mediaItem?.mediaId, 0L)
            val incomingUriStr = mediaItem?.localConfiguration?.uri?.toString()
            activePlaybackResolvedUris.keys
                .filter { it != incomingUriStr }
                .forEach { activePlaybackResolvedUris.remove(it) }
            cancelAudioOffloadFallback()
            
            losslessUpgradeDirector.cancel()
            if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                cancelNext()
            }
            if (::playerA.isInitialized && playerA.isPlaying && playerA.playbackState == Player.STATE_READY) {
                maybeStartLosslessUpgrade(mediaItem)
            }
            crossmixDirector.onItemChanged()
            if (crossmixMode == CrossmixMode.CROSSMIX) {
                crossmixDirector.schedule()
            }
            if (!transitionRunning && ::playerA.isInitialized && playerA.volume < 0.01f) {
                playerA.volume = 1f
            }

            preResolutionJob?.cancel()
        preResolutionJob = scope.launch {
            delay(600)
            try {
                mediaItem?.localConfiguration?.uri?.let {
                    resolveCloudUri(
                        it,
                        mediaItem.mediaMetadata.title?.toString(),
                        mediaItem.mediaMetadata.artist?.toString()
                    )
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e 
            } catch (e: Exception) {
                timber.log.Timber.tag("DualPlayerEngine").w(e, "Error during pre-resolution in onMediaItemTransition")
            }
        }
        }
        

        override fun onTimelineChanged(timeline: Timeline, reason: Int) {
            if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED || queueSnapshot.isEmpty()) {
                refreshQueueSnapshotFromMaster(windowStartIndex = 0, usesWindowedQueue = false)
            }
            if (crossmixMode == CrossmixMode.CROSSMIX) {
                crossmixDirector.schedule()
            }
        }

        override fun onRepeatModeChanged(repeatMode: Int) {
            if (crossmixMode == CrossmixMode.CROSSMIX) {
                crossmixDirector.schedule()
            }
        }

        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
            if (crossmixMode == CrossmixMode.CROSSMIX) {
                crossmixDirector.schedule()
            }
        }

        override fun onVolumeChanged(volume: Float) {
            audioPassController.updatePlayerVolume(volume)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            when (playbackState) {
                Player.STATE_BUFFERING -> {
                    val now = SystemClock.elapsedRealtime()
                    val timeSincePlayingMs = now - lastPlayingAtMs
                    val timeSinceSeekMs = now - lastSeekAtMs
                    val isPostSeekBuffering = lastSeekAtMs > 0L && timeSinceSeekMs < 1_500L
                    if (audioOffloadEnabled && !transitionRunning &&
                        lastPlayingAtMs > 0L && timeSincePlayingMs < 500L &&
                        !isPostSeekBuffering
                    ) {
                        disableAudioOffloadForSession(
                            reason = "HAL offload reset detected: STATE_BUFFERING after ${timeSincePlayingMs}ms of playback"
                        )
                    } else {
                        scheduleAudioOffloadFallbackIfNeeded(playerA)
                    }
                }
                Player.STATE_READY -> {
                    cancelAudioOffloadFallback()
                    playerA.currentMediaItem?.mediaId?.let { playerErrorRetryCounts.remove(it) }
                    audioPassController.updateCurrentMedia(
                        playerA.currentMediaItem?.mediaId,
                        playerA.duration.coerceAtLeast(0L)
                    )
                    if (playerA.isPlaying) {
                        maybeStartLosslessUpgrade(playerA.currentMediaItem)
                    }
                    if (crossmixMode == CrossmixMode.CROSSMIX) {
                        crossmixDirector.schedule()
                    }
                }
                Player.STATE_IDLE, Player.STATE_ENDED -> cancelAudioOffloadFallback()
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            val is403 = isHttp403(error)
            Timber.tag("DualPlayerEngine").e(error, "PlayerError intercepted! (isHttp403=$is403)")
            
            val currentMediaItem = playerA.currentMediaItem
            val currentMediaId = currentMediaItem?.mediaId
            if (currentMediaItem != null && currentMediaId != null) {
                val retryCount = playerErrorRetryCounts.getOrDefault(currentMediaId, 0)
                if (is403 && retryCount < 2) {
                    playerErrorRetryCounts[currentMediaId] = retryCount + 1
                    Timber.tag("DualPlayerEngine").w("HTTP 403 encountered for $currentMediaId (retry=$retryCount). Invalidated cache and refreshing stream in-place...")
                    scope.launch {
                        try {
                            val contentUri = currentMediaItem.mediaMetadata.extras?.getString(com.saurav.pixelmusic.utils.MediaItemBuilder.EXTERNAL_EXTRA_CONTENT_URI)
                                ?: currentMediaItem.mediaMetadata.extras?.getString("com.saurav.pixelmusic.external.CONTENT_URI")
                                ?: currentMediaItem.localConfiguration?.uri?.toString()
                            val extraYtId = currentMediaItem.mediaMetadata.extras?.getString(com.saurav.pixelmusic.utils.MediaItemBuilder.EXTERNAL_EXTRA_YOUTUBE_ID)
                            val title = currentMediaItem.mediaMetadata.title?.toString()
                            val artist = currentMediaItem.mediaMetadata.artist?.toString()

                            var resolvedYtId = when {
                                !extraYtId.isNullOrBlank() -> extraYtId
                                contentUri?.startsWith("youtube://") == true -> contentUri.removePrefix("youtube://").removePrefix("youtube_")
                                currentMediaId.startsWith("youtube://") -> currentMediaId.removePrefix("youtube://").removePrefix("youtube_")
                                currentMediaId.startsWith("youtube_") -> currentMediaId.removePrefix("youtube_")
                                currentMediaId.matches(Regex("^[a-zA-Z0-9_-]{11}$")) -> currentMediaId
                                currentMediaItem.localConfiguration?.customCacheKey?.matches(Regex("^[a-zA-Z0-9_-]{11}$")) == true -> currentMediaItem.localConfiguration?.customCacheKey
                                else -> null
                            }
                            var resolvedTitle = title
                            var resolvedArtist = artist

                            val longId = currentMediaId.toLongOrNull()
                            if (resolvedYtId.isNullOrBlank() || resolvedYtId.startsWith("-15")) {
                                if (longId != null) {
                                    try {
                                        val dbSong = musicDaoLazy.get().getSongByIdOnce(longId)
                                        if (dbSong != null) {
                                            if (dbSong.contentUriString.startsWith("youtube://")) {
                                                resolvedYtId = dbSong.contentUriString.removePrefix("youtube://").removePrefix("youtube_")
                                            }
                                            if (resolvedTitle.isNullOrBlank()) resolvedTitle = dbSong.title
                                            if (resolvedArtist.isNullOrBlank()) resolvedArtist = dbSong.artistName
                                        }
                                    } catch (e: Exception) {
                                        Timber.tag("DualPlayerEngine").w(e, "Failed to query DB for $currentMediaId")
                                    }
                                }
                            }

                            if (!resolvedYtId.isNullOrBlank() && !resolvedYtId.startsWith("-15")) {
                                val cleanYtId = resolvedYtId
                                val canonicalUriStr = "youtube://$cleanYtId"
                                val currentMediaUriStr = if (currentMediaId.startsWith("youtube://")) currentMediaId else "youtube://$currentMediaId"

                                resolvedUriCache.remove(canonicalUriStr)
                                resolvedUriCache.remove(currentMediaUriStr)
                                activePlaybackResolvedUris.remove(canonicalUriStr)
                                activePlaybackResolvedUris.remove(currentMediaUriStr)
                                inFlightResolutions.remove(canonicalUriStr)
                                inFlightResolutions.remove(currentMediaUriStr)

                                editionHooks.invalidateYoutubeStreamCache(cleanYtId)
                                editionHooks.evictExoCacheSpans(cleanYtId)
                                editionHooks.invalidateAndRefreshYoutubeSession(cleanYtId)

                                val currentPos = playerA.currentPosition.coerceAtLeast(0L)
                                val durationHintMs = currentMediaItem.mediaMetadata.extras?.getLong(
                                    com.saurav.pixelmusic.utils.MediaItemBuilder.EXTERNAL_EXTRA_DURATION,
                                    0L
                                ) ?: 0L

                                val allowSaavnFallback = activeStreamingQuality !=
                                    com.saurav.pixelmusic.data.preferences.StreamingAudioQuality.MEDIUM
                                val freshUri = if (retryCount >= 1 && allowSaavnFallback && !resolvedTitle.isNullOrBlank()) {
                                    val jioUrl = runCatching {
                                        editionHooks.resolveJioSaavnFallbackUrl(
                                            youtubeId = cleanYtId,
                                            title = resolvedTitle,
                                            artist = resolvedArtist.orEmpty(),
                                            durationMs = durationHintMs,
                                            preferKbps = 160
                                        )
                                    }.getOrNull()
                                    if (!jioUrl.isNullOrBlank()) Uri.parse(jioUrl)
                                    else resolveCloudUri(Uri.parse(canonicalUriStr), resolvedTitle, resolvedArtist)
                                } else {
                                    resolveCloudUri(Uri.parse(canonicalUriStr), resolvedTitle, resolvedArtist)
                                }

                                val freshUriStr = freshUri.toString()
                                if (freshUriStr != canonicalUriStr && (freshUriStr.startsWith("http") || freshUriStr.startsWith("file") || freshUriStr.startsWith("tg://", ignoreCase = true))) {
                                    resolvedUriCache.put(canonicalUriStr, freshUri)
                                    activePlaybackResolvedUris[canonicalUriStr] = freshUri
                                    val currentItem = playerA.currentMediaItem
                                    if (currentItem != null && currentItem.mediaId == currentMediaId) {
                                        val refreshedItem = currentItem.buildUpon()
                                            .setUri(freshUri)
                                            .setCustomCacheKey(cleanYtId)
                                            .build()
                                        val currentIndex = playerA.currentMediaItemIndex
                                        if (playerA.mediaItemCount > 0 && currentIndex in 0 until playerA.mediaItemCount) {
                                            playerA.replaceMediaItem(currentIndex, refreshedItem)
                                            playerA.seekTo(currentIndex, currentPos)
                                        } else {
                                            playerA.setMediaItem(refreshedItem)
                                            playerA.seekTo(currentPos)
                                        }
                                        playerA.prepare()
                                        playerA.play()
                                        return@launch
                                    }
                                }
                            }
                        } catch (e: Exception) {
                            Timber.tag("DualPlayerEngine").e(e, "In-place 403 recovery failed for $currentMediaId")
                        }
                        proceedAutoSkip()
                    }
                    return
                }
            }

            scope.launch {
                proceedAutoSkip()
            }
        }

        private suspend fun proceedAutoSkip() {
            delay(300)
            if (playerA.hasNextMediaItem()) {
                playerA.seekToNextMediaItem()
                playerA.prepare()
                playerA.play()
            } else {
                playerA.playWhenReady = false
            }
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int
        ) {
            if (reason == Player.DISCONTINUITY_REASON_SEEK ||
                reason == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT
            ) {
                lastSeekAtMs = SystemClock.elapsedRealtime()
                crossmixDirector.onUserSeek()
            }
        }
    }

    fun addPlayerSwapListener(listener: (Player) -> Unit) {
        onPlayerSwappedListeners.add(listener)
    }

    fun removePlayerSwapListener(listener: (Player) -> Unit) {
        onPlayerSwappedListeners.remove(listener)
    }

    fun addTransitionDisplayPlayerListener(listener: (Player) -> Unit) {
        onTransitionDisplayPlayerListeners.add(listener)
    }

    fun removeTransitionDisplayPlayerListener(listener: (Player) -> Unit) {
        onTransitionDisplayPlayerListeners.remove(listener)
    }

    fun addTransitionFinishedListener(listener: () -> Unit) {
        onTransitionFinishedListeners.add(listener)
    }

    fun notifyExternalSeekInitiated() {
        lastSeekAtMs = SystemClock.elapsedRealtime()
    }

    fun forceRefreshQueueSnapshot() {
        refreshQueueSnapshotFromMaster(windowStartIndex = 0, usesWindowedQueue = false)
    }

    fun removeTransitionFinishedListener(listener: () -> Unit) {
        onTransitionFinishedListeners.remove(listener)
    }

    val masterPlayer: Player
        get() = playerA

    fun processorFor(player: Player): CrossmixTransitionAudioProcessor? = crossmixProcessors[player]

    fun isTransitionRunning(): Boolean = transitionRunning || crossmixDirector.isTransitioning || losslessUpgradeDirector.isSwapping

    fun getAudioSessionId(): Int = playerA.audioSessionId

    private var isReleased = false
    private val playerErrorRetryCounts = java.util.concurrent.ConcurrentHashMap<String, Int>()
    internal val resolvedUriCache = LruCache<String, Uri>(100)
    private val activePlaybackResolvedUris = java.util.concurrent.ConcurrentHashMap<String, Uri>()

    private fun isHttp403(error: Throwable?): Boolean {
        var curr: Throwable? = error
        while (curr != null) {
            if (curr is androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException && curr.responseCode == 403) {
                return true
            }
            val msg = curr.message
            if (msg != null && (msg.contains("403") || msg.contains("Response code: 403"))) {
                return true
            }
            curr = curr.cause
        }
        return false
    }

    private fun isUrlExpired(uri: Uri?): Boolean {
        if (uri == null) return true
        val urlStr = uri.toString()
        if (!urlStr.startsWith("http://") && !urlStr.startsWith("https://")) return false
        val expireParam = uri.getQueryParameter("expire")
            ?: urlStr.substringAfter("expire=", "").substringBefore("&").takeIf { it.isNotEmpty() }
        if (!expireParam.isNullOrEmpty()) {
            val expireTimeSecs = expireParam.toLongOrNull()
            if (expireTimeSecs != null) {
                val currentTimeSecs = System.currentTimeMillis() / 1000
                return currentTimeSecs >= (expireTimeSecs - 300)
            }
        }
        return false
    }

    private fun extractYoutubeIdFromMediaItem(item: MediaItem): String? {
        val extras = item.mediaMetadata.extras
        val extraYtId = extras?.getString(com.saurav.pixelmusic.utils.MediaItemBuilder.EXTERNAL_EXTRA_YOUTUBE_ID)
            ?.removePrefix("youtube://")
            ?.removePrefix("youtube_")
            ?.takeIf { it.isNotBlank() && !it.startsWith("-15") }
        if (extraYtId != null) return extraYtId

        val contentUri = extras?.getString(com.saurav.pixelmusic.utils.MediaItemBuilder.EXTERNAL_EXTRA_CONTENT_URI)
        val localUri = item.localConfiguration?.uri?.toString()
        val mediaId = item.mediaId
        val cacheKey = item.localConfiguration?.customCacheKey
        val candidate = when {
            contentUri?.startsWith("youtube://") == true ->
                contentUri.removePrefix("youtube://").removePrefix("youtube_")
            localUri?.startsWith("youtube://") == true ->
                localUri.removePrefix("youtube://").removePrefix("youtube_")
            mediaId.startsWith("youtube://") ->
                mediaId.removePrefix("youtube://").removePrefix("youtube_")
            mediaId.startsWith("youtube_") ->
                mediaId.removePrefix("youtube_")
            cacheKey?.matches(Regex("^[a-zA-Z0-9_-]{11}$")) == true -> cacheKey
            mediaId.matches(Regex("^[a-zA-Z0-9_-]{11}$")) -> mediaId
            else -> null
        }
        return candidate?.takeIf { it.isNotBlank() && !it.startsWith("-15") }
    }

    /**
     * Evicts cached stream URLs for tracks restored from a persisted queue snapshot so playback
     * always resolves a fresh stream URL from the cached song metadata (even after YouTube's
     * ~6-hour stream URL expiration window).
     */
    fun invalidateStreamCachesForFreshResume(
        items: List<MediaItem>,
        snapshotSavedAtEpochMs: Long = 0L,
        activeIndex: Int = 0
    ) {
        val snapshotAgeMs = if (snapshotSavedAtEpochMs > 0L) {
            (System.currentTimeMillis() - snapshotSavedAtEpochMs).coerceAtLeast(0L)
        } else {
            Long.MAX_VALUE
        }
        val exceedsRefreshWindow = snapshotAgeMs >= 5L * 60L * 60L * 1000L

        if (exceedsRefreshWindow) {
            resolvedUriCache.evictAll()
            activePlaybackResolvedUris.clear()
            editionHooks.clearAllYoutubeStreamCaches()
        }

        val activeYtId = items.getOrNull(activeIndex)?.let(::extractYoutubeIdFromMediaItem)
        items.forEach { item ->
            val ytId = extractYoutubeIdFromMediaItem(item) ?: return@forEach
            val canonicalUri = "youtube://$ytId"
            resolvedUriCache.remove(canonicalUri)
            activePlaybackResolvedUris.remove(canonicalUri)
            inFlightResolutions.remove(canonicalUri)
            editionHooks.invalidateYoutubeStreamCache(ytId)
        }

        if (exceedsRefreshWindow && !activeYtId.isNullOrBlank()) {
            scope.launch(Dispatchers.IO) {
                runCatching {
                    editionHooks.invalidateAndRefreshYoutubeSession(activeYtId)
                }
            }
        }
    }

    /**
     * Ensures the current track will resolve a fresh stream URL when Play is pressed after a long
     * pause or cold-start restore, preserving the exact playback position.
     */
    fun ensureFreshStreamIfStaleForPlay(player: Player) {
        val currentItem = player.currentMediaItem ?: return
        val currentUri = currentItem.localConfiguration?.uri
        val ytId = extractYoutubeIdFromMediaItem(currentItem) ?: return
        val currentUriStr = currentUri?.toString().orEmpty()
        val isHttpUri = currentUriStr.startsWith("http://") || currentUriStr.startsWith("https://")
        val isExpiredHttp = isHttpUri && isUrlExpired(currentUri)
        val isIdleRemote = player.playbackState == Player.STATE_IDLE

        if (!isExpiredHttp && !isIdleRemote) {
            return
        }

        val canonicalUriStr = "youtube://$ytId"
        resolvedUriCache.remove(canonicalUriStr)
        activePlaybackResolvedUris.remove(canonicalUriStr)
        inFlightResolutions.remove(canonicalUriStr)
        editionHooks.invalidateYoutubeStreamCache(ytId)

        if (isExpiredHttp) {
            val currentPos = player.currentPosition.coerceAtLeast(0L)
            val currentIndex = player.currentMediaItemIndex
            val canonicalItem = currentItem.buildUpon()
                .setUri(Uri.parse(canonicalUriStr))
                .setCustomCacheKey(ytId)
                .build()
            if (currentIndex in 0 until player.mediaItemCount) {
                player.replaceMediaItem(currentIndex, canonicalItem)
                player.seekTo(currentIndex, currentPos)
            }
            player.prepare()
        } else if (isIdleRemote) {
            player.prepare()
        }
    }
    private val localFilePathCache = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val songIdToYoutubeIdCache = java.util.concurrent.ConcurrentHashMap<Long, String>()

    fun registerLocalPath(youtubeUri: String, filePath: String) {
        if (filePath.isNotBlank()) {
            localFilePathCache[youtubeUri] = filePath
        }
    }

    fun registerSongYoutubeId(songId: Long, youtubeId: String) {
        if (youtubeId.isNotBlank()) {
            songIdToYoutubeIdCache[songId] = youtubeId.removePrefix("youtube://").removePrefix("youtube_")
        }
    }

    fun cachePrefetchedYoutubeUri(youtubeId: String, resolvedUrl: String) {
        val cleanId = youtubeId.removePrefix("youtube://").removePrefix("youtube_")
        if (cleanId.isBlank() || resolvedUrl.isBlank()) return
        val parsed = runCatching { Uri.parse(resolvedUrl) }.getOrNull() ?: return
        resolvedUriCache.put("youtube://$cleanId", parsed)
    }

    init {
        syncSystemVolumeFraction()
        runCatching {
            val filter = android.content.IntentFilter("android.media.VOLUME_CHANGED_ACTION")
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(volumeChangeReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                context.registerReceiver(volumeChangeReceiver, filter)
            }
            volumeReceiverRegistered = true
        }
        initialize()
        scope.launch {
            context.dataStore.data.collect { prefs ->
                val newMode = transitionModeOf(prefs)
                crossfadeDurationSeconds = (prefs[CrossfadeDurationKey] ?: 4f).coerceIn(1f, 12f)
                learnedStartLatencyMsValue = prefs[CrossmixStartLatencyKey]?.toDouble()
                val styleRaw = prefs[CrossmixStyleKey] ?: CrossmixStyleAuto
                val parsedStyle = if (styleRaw == CrossmixStyleAuto) {
                    null
                } else {
                    runCatching { CrossmixStyle.valueOf(styleRaw) }.getOrNull()
                }
                val newSettings = CrossmixSettings(
                    length = prefs[CrossmixLengthKey].toEnum(CrossmixLength.MEDIUM),
                    tempoMatch = prefs[CrossmixTempoMatchKey].toEnum(CrossmixTempoMatch.GENTLE),
                    style = parsedStyle,
                    stunts = prefs[CrossmixStuntsKey] ?: true,
                    alwaysMix = prefs[CrossmixAlwaysMixKey] ?: false,
                )
                val hiResPref = prefs[HiResOutputKey] ?: false
                if (hiResPref != hiFiModeEnabled && ::playerA.isInitialized) {
                    setHiFiMode(hiResPref)
                }
                val changed = newMode != crossmixMode || newSettings != currentCrossmixSettings
                crossmixMode = newMode
                currentCrossmixSettings = newSettings
                if (changed && ::playerA.isInitialized) {
                    crossmixDirector.onSettingsChanged()
                }
            }
        }
        scope.launch {
            kotlinx.coroutines.flow.combine(
                userPreferencesRepository.audioOffloadEnabledFlow,
                userPreferencesRepository.isCrossfadeEnabledFlow,
                audioLabStore.shapesSound,
                context.dataStore.data,
            ) { offloadPref, crossfadePref, shapesSound, prefs ->
                val transitionActive = transitionModeOf(prefs) != CrossmixMode.OFF
                offloadPref && !crossfadePref && !transitionActive && !shapesSound && !sessionOffloadDisabled && !shouldDisableAudioOffloadByDefault()
            }.collect { effectiveEnabled ->
                if (audioOffloadEnabled != effectiveEnabled) {
                    audioOffloadEnabled = effectiveEnabled
                    rebuildPlayersPreservingMasterState("Effective audio offload changed to $effectiveEnabled")
                }
            }
        }
        scope.launch {
            audioLabStore.playback.collect { pb ->
                val params = PlaybackParameters(pb.speed, pb.pitch)
                if (::playerA.isInitialized) runCatching { playerA.playbackParameters = params }
                playerB?.let { runCatching { it.playbackParameters = params } }
            }
        }
        scope.launch {
            audioOutputs.activeInfo.collect { info ->
                audioLabStore.setStageOutput(com.saurav.pixelmusic.audiolab.stage.StageOutput.of(context, info))
            }
        }

        scope.launch {
            var isFirstEmission = true
            kotlinx.coroutines.flow.combine(
                userPreferencesRepository.streamingAudioQualityWifiFlow,
                userPreferencesRepository.streamingAudioQualityMobileFlow,
                userPreferencesRepository.forceHighQualityOnMobileFlow,
                connectivityStateHolder.isMeteredNetwork,
                userPreferencesRepository.addonSourcesEnabledFlow
            ) { wifi, mobile, forceHigh, isMetered, addonEnabled ->
                activeStreamingQuality = if (isMetered) mobile else wifi
                listOf(wifi, mobile, forceHigh, isMetered, addonEnabled)
            }
                .distinctUntilChanged()
                .collect {
                    if (isFirstEmission) {
                        isFirstEmission = false
                    } else {
                        resolvedUriCache.evictAll()
                        activePlaybackResolvedUris.clear()
                        editionHooks.clearAllYoutubeStreamCaches()
                        losslessUpgradeDirector.clearMissMemory()
                        kotlinx.coroutines.withContext(Dispatchers.Main) {
                            if (!transitionRunning) {
                                cancelNext()
                                if (::playerA.isInitialized && playerA.isPlaying) {
                                    maybeStartLosslessUpgrade(playerA.currentMediaItem)
                                }
                            }
                        }
                    }
                }
        }
    }

    fun initialize() {
        if (!isReleased && ::playerA.isInitialized && playerA.applicationLooper.thread.isAlive) return

        if (::playerA.isInitialized) {
            onPlayerAboutToBeReleasedListener?.invoke(playerA)
            try { playerA.release() } catch (e: Exception) { /* Ignore */ }
        }
        releasePlayerBNow()

        playerA = buildPlayer(enableOffload = audioOffloadEnabled)
        val initialPb = audioLabStore.playback.value
        runCatching { playerA.playbackParameters = PlaybackParameters(initialPb.speed, initialPb.pitch) }

        playerA.addListener(masterPlayerListener)
        playerA.addAnalyticsListener(masterPlayerListener)

        _activeAudioSessionId.value = playerA.audioSessionId
        isReleased = false
        queueSnapshot = emptyList()
        activeWindowStartIndex = 0
        activePlayerUsesWindowedQueue = false
        resetPreparedWindowState()
    }

    private fun requestAudioFocus() {
        if (audioFocusRequest != null) return

        val attributes = android.media.AudioAttributes.Builder()
            .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
            .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()

        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(attributes)
            .setOnAudioFocusChangeListener(focusChangeListener)
            .setAcceptsDelayedFocusGain(true)
            .build()

        val result = audioManager.requestAudioFocus(request)
        when (result) {
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED -> {
                audioFocusRequest = request
            }
            AudioManager.AUDIOFOCUS_REQUEST_DELAYED -> {
                audioFocusRequest = request
                isFocusLossPause = true
                playerA.playWhenReady = false
                if (transitionRunning) playerB?.playWhenReady = false
            }
            else -> {
                Timber.tag("TransitionDebug").w("AudioFocus Request Failed: $result")
                playerA.playWhenReady = false
            }
        }
    }

    private fun abandonAudioFocus() {
        audioFocusRequest?.let {
            audioManager.abandonAudioFocusRequest(it)
            audioFocusRequest = null
        }
    }

    private fun scheduleAudioOffloadFallbackIfNeeded(player: ExoPlayer) {
        cancelAudioOffloadFallback()
        if (!audioOffloadEnabled || transitionRunning || !player.playWhenReady) return

        val watchedMediaId = player.currentMediaItem?.mediaId ?: return
        bufferingFallbackJob = scope.launch {
            delay(AUDIO_OFFLOAD_BUFFERING_FALLBACK_MS)

            val currentMediaId = player.currentMediaItem?.mediaId
            if (!audioOffloadEnabled || transitionRunning || player !== playerA) return@launch
            if (currentMediaId != watchedMediaId) return@launch
            if (player.playbackState != Player.STATE_BUFFERING || player.isPlaying || !player.playWhenReady) return@launch
            if (player.currentPosition > 1_000L) return@launch

            disableAudioOffloadForSession(
                reason = "Local media stayed buffering for ${AUDIO_OFFLOAD_BUFFERING_FALLBACK_MS}ms"
            )
        }
    }

    private fun cancelAudioOffloadFallback() {
        bufferingFallbackJob?.cancel()
        bufferingFallbackJob = null
    }

    private fun isLikelyLocalMedia(mediaItem: MediaItem?): Boolean {
        val scheme = mediaItem?.localConfiguration?.uri?.scheme?.lowercase()
        return scheme == null || scheme in LOCAL_MEDIA_SCHEMES
    }

    private fun wakeModeFor(mediaItem: MediaItem?): Int {
        val scheme = mediaItem?.localConfiguration?.uri?.scheme?.lowercase()
        return if (scheme != null && scheme in REMOTE_MEDIA_SCHEMES) {
            C.WAKE_MODE_NETWORK
        } else {
            C.WAKE_MODE_LOCAL
        }
    }

    private var currentWakeMode: Int = C.WAKE_MODE_LOCAL

    private fun applyWakeModeForCurrentItem() {
        if (!::playerA.isInitialized) return
        val mode = wakeModeFor(playerA.currentMediaItem)
        if (currentWakeMode == mode) return
        
        try {
            playerA.setWakeMode(mode)
            playerB?.setWakeMode(mode)
            currentWakeMode = mode
            Timber.tag("DualPlayerEngine").d("Wake mode updated to %d", mode)
        } catch (e: Exception) {
            Timber.tag("DualPlayerEngine").w(e, "Failed to update wake mode")
        }
    }

    private fun shouldDisableAudioOffloadByDefault(): Boolean {
        val manufacturer = Build.MANUFACTURER.lowercase()
        val brand = Build.BRAND.lowercase()
        val isXiaomiFamilyDevice = manufacturer == "xiaomi" || brand == "xiaomi" || brand == "redmi" || brand == "poco"
        if (isXiaomiFamilyDevice && Build.VERSION.SDK_INT >= 36) return true

        val isGooglePixel = manufacturer == "google" && brand == "google"
        if (isGooglePixel && Build.VERSION.SDK_INT >= 34) return true

        return false
    }

    private fun disableAudioOffloadForSession(reason: String) {
        if (!audioOffloadEnabled) return
        sessionOffloadDisabled = true
        if (transitionRunning) {
            Timber.tag("DualPlayerEngine").w("Disabling offload via trackSelectionParameters during active transition. %s", reason)
            audioOffloadEnabled = false
            if (::playerA.isInitialized) setPlayerAudioOffload(playerA, false)
            playerB?.let { setPlayerAudioOffload(it, false) }
            return
        }

        audioOffloadEnabled = false
        rebuildPlayersPreservingMasterState(
            logMessage = "Audio offload disabled for current session. $reason"
        )
    }

    private fun setPlayerAudioOffload(player: ExoPlayer, enabled: Boolean) {
        try {
            val offloadPreferences = TrackSelectionParameters.AudioOffloadPreferences.Builder()
                .setAudioOffloadMode(
                    if (enabled) {
                        TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_ENABLED
                    } else {
                        TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_DISABLED
                    }
                )
                .build()
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .setAudioOffloadPreferences(offloadPreferences)
                .build()
        } catch (e: Exception) {
            Timber.tag("DualPlayerEngine").w(e, "Failed to update audio offload mode to %b", enabled)
        }
    }

    private fun rebuildPlayersPreservingMasterState(logMessage: String) {
        cancelAudioOffloadFallback()

        val desiredPlayWhenReady = playerA.playWhenReady
        val positionMs = playerA.currentPosition
        val currentIndex = playerA.currentMediaItemIndex.coerceAtLeast(0)
        val mediaItems = (0 until playerA.mediaItemCount).map { playerA.getMediaItemAt(it) }
        val repeatMode = playerA.repeatMode
        val shuffleMode = playerA.shuffleModeEnabled
        val volume = playerA.volume
        val pauseAtEnd = playerA.pauseAtEndOfMediaItems
        val playbackParameters: PlaybackParameters = playerA.playbackParameters

        playerA.removeListener(masterPlayerListener)
        playerA.removeAnalyticsListener(masterPlayerListener)
        onPlayerAboutToBeReleasedListener?.invoke(playerA)
        equalizerService.release()
        playerA.release()
        releasePlayerBNow()

        playerA = buildPlayer(enableOffload = audioOffloadEnabled)

        playerA.addListener(masterPlayerListener)
        playerA.addAnalyticsListener(masterPlayerListener)
        playerA.volume = volume
        playerA.pauseAtEndOfMediaItems = pauseAtEnd
        playerA.playbackParameters = playbackParameters

        if (mediaItems.isNotEmpty()) {
            playerA.setMediaItems(mediaItems, currentIndex, positionMs)
            playerA.repeatMode = repeatMode
            playerA.shuffleModeEnabled = shuffleMode
            playerA.prepare()
            playerA.playWhenReady = desiredPlayWhenReady
            applyWakeModeForCurrentItem()
        }

        _activeAudioSessionId.value = playerA.audioSessionId
        onPlayerSwappedListeners.forEach { it(playerA) }

        Timber.tag("DualPlayerEngine").d(logMessage)
    }

    private fun buildPlayer(
        enableOffload: Boolean = audioOffloadEnabled,
        fastStartLoadControl: Boolean = false
    ): ExoPlayer {
        val mediaCodecSelector = MediaCodecSelector { mimeType, requiresSecureDecoder, requiresTunnelingDecoder ->
            val decoderInfos = MediaCodecSelector.DEFAULT.getDecoderInfos(
                mimeType,
                requiresSecureDecoder,
                requiresTunnelingDecoder
            )

            AudioDecoderPolicy.selectPlatformDecoders(mimeType, decoderInfos)
        }
        var precisionSinkRef: com.saurav.pixelmusic.audiolab.audio.PrecisionSink? = null
        var passRouterSinkRef: com.saurav.pixelmusic.audiolab.audio.pass.PassRouterSink? = null
        val crossmixProcessor = CrossmixTransitionAudioProcessor()
        val renderersFactory = object : DefaultRenderersFactory(context) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioOutputPlaybackParams: Boolean
            ): AudioSink {
                val eqProcessor = com.saurav.pixelmusic.audiolab.audio.CustomEqualizerAudioProcessor()
                equalizerService.addAudioProcessor(eqProcessor)
                val defaultSink = DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(hiFiModeEnabled)
                    .setEnableAudioOutputPlaybackParameters(enableAudioOutputPlaybackParams)
                    .setAudioProcessorChain(
                        DefaultAudioSink.DefaultAudioProcessorChain(
                            HiResSampleRateCapAudioProcessor(),
                            com.saurav.pixelmusic.audiolab.audio.StageAudioProcessor(audioFxService),
                            SurroundDownmixProcessor(skipWhen = { audioFxService.spatial.surround }),
                            com.saurav.pixelmusic.audiolab.audio.SpatialAudioProcessor(audioFxService),
                            eqProcessor,
                            com.saurav.pixelmusic.audiolab.audio.ReverbAudioProcessor(audioFxService),
                            com.saurav.pixelmusic.audiolab.audio.LoudnessAudioProcessor(audioFxService),
                            com.saurav.pixelmusic.audiolab.audio.EightDAudioProcessor(audioFxService),
                            com.saurav.pixelmusic.audiolab.audio.VolumeCurveAudioProcessor(audioFxService),
                            crossmixProcessor,
                        )
                    )
                    .build()
                val precisionSink = com.saurav.pixelmusic.audiolab.audio.PrecisionSink(
                    delegate = defaultSink,
                    outputs = audioOutputs,
                    inspector = audioPassController.streamInspector,
                ).also { precisionSinkRef = it }
                val clockSink = CrossmixClockSink(
                    delegate = precisionSink,
                    processor = crossmixProcessor,
                )
                val passSink = com.saurav.pixelmusic.audiolab.audio.pass.PassSink(audioPassController.audioPass)
                return com.saurav.pixelmusic.audiolab.audio.pass.PassRouterSink(
                    normal = clockSink,
                    exclusive = passSink,
                    pass = audioPassController.audioPass,
                    inspector = audioPassController.streamInspector,
                ).also { passRouterSinkRef = it }
            }

            override fun buildAudioRenderers(
                context: Context,
                extensionRendererMode: Int,
                mediaCodecSelector: MediaCodecSelector,
                enableDecoderFallback: Boolean,
                audioSink: AudioSink,
                eventHandler: android.os.Handler,
                eventListener: AudioRendererEventListener,
                out: ArrayList<Renderer>
            ) {
                out.add(
                    object : com.saurav.pixelmusic.audiolab.audio.flac.NativeFlacRenderer(
                        eventHandler = eventHandler,
                        eventListener = eventListener,
                        audioSink = audioSink,
                        enabled = { audioPassController.isNativeFlacEnabled() },
                    ) {
                        override fun onSourceFormat(format: androidx.media3.common.Format) {
                            audioPassController.streamInspector.onSourceFormat(format)
                            precisionSinkRef?.sourceFormat = format
                            passRouterSinkRef?.sourceFormat = format
                        }
                    }
                )
                super.buildAudioRenderers(
                    context,
                    extensionRendererMode,
                    mediaCodecSelector,
                    enableDecoderFallback,
                    audioSink,
                    eventHandler,
                    eventListener,
                    out
                )
            }

            override fun buildVideoRenderers(
                context: Context,
                extensionRendererMode: Int,
                mediaCodecSelector: MediaCodecSelector,
                enableDecoderFallback: Boolean,
                eventHandler: android.os.Handler,
                eventListener: androidx.media3.exoplayer.video.VideoRendererEventListener,
                allowedVideoJoiningTimeMs: Long,
                out: ArrayList<Renderer>
            ) {
            }

            override fun buildTextRenderers(
                context: Context,
                eventListener: androidx.media3.exoplayer.text.TextOutput,
                outputLooper: android.os.Looper,
                extensionRendererMode: Int,
                out: ArrayList<Renderer>
            ) {
            }

            override fun buildCameraMotionRenderers(
                context: Context,
                extensionRendererMode: Int,
                out: ArrayList<Renderer>
            ) {
            }
        }.setEnableAudioFloatOutput(hiFiModeEnabled)
         .setMediaCodecSelector(mediaCodecSelector)
         .setEnableDecoderFallback(true)
         .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)

        val audioAttributes = Media3AudioAttributes.Builder()
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .setUsage(C.USAGE_MEDIA)
            .build()

        val resolvingFactory = createMediaDataSourceFactory()
        val extractorsFactory = DefaultExtractorsFactory()
            .setMp4ExtractorFlags(Mp4Extractor.FLAG_WORKAROUND_IGNORE_EDIT_LISTS)

        val connectivityManager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
        val isMetered = connectivityManager?.isActiveNetworkMetered == true

        val minBufferMs = if (fastStartLoadControl) 10_000 else if (isMetered) 20_000 else 40_000
        val maxBufferMs = if (fastStartLoadControl) 25_000 else if (isMetered) 35_000 else 75_000
        val bufferForPlaybackMs = if (fastStartLoadControl) 500 else 1_500
        val bufferForPlaybackAfterRebufferMs = if (fastStartLoadControl) 1_000 else 4_000
        val backBufferMs = if (fastStartLoadControl) 5_000 else if (isMetered) 15_000 else 30_000

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                minBufferMs,
                maxBufferMs,
                bufferForPlaybackMs,
                bufferForPlaybackAfterRebufferMs
            )
            .setBackBuffer(backBufferMs, true)
            .build()

        val baseMediaSourceFactory = DefaultMediaSourceFactory(resolvingFactory, extractorsFactory)
        val dynamicMediaSourceFactory = DynamicResolvingMediaSourceFactory(baseMediaSourceFactory)

        return ExoPlayer.Builder(context, renderersFactory)
            .setMediaSourceFactory(dynamicMediaSourceFactory)
            .setLoadControl(loadControl)
            .build().apply {
                setAudioAttributes(audioAttributes, false)
                val offloadPreferences = TrackSelectionParameters.AudioOffloadPreferences.Builder()
                    .setAudioOffloadMode(
                        if (enableOffload) {
                            TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_ENABLED
                        } else {
                            TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_DISABLED
                        }
                    )
                    .build()
                trackSelectionParameters = trackSelectionParameters.buildUpon()
                    .setAudioOffloadPreferences(offloadPreferences)
                    .build()
                setHandleAudioBecomingNoisy(true)
                setWakeMode(C.WAKE_MODE_LOCAL)
                playWhenReady = false
                crossmixProcessors[this] = crossmixProcessor
            }
    }

    private fun createMediaDataSourceFactory(): androidx.media3.datasource.DataSource.Factory {
        val resolver = object : ResolvingDataSource.Resolver {
            override fun resolveDataSpec(dataSpec: DataSpec): DataSpec {
                val uri = dataSpec.uri
                val scheme = uri.scheme
                val uriString = uri.toString()

                val cleanId = dataSpec.key ?: when {
                    scheme == "youtube" -> uri.host?.takeIf { it.isNotBlank() } ?: uriString.removePrefix("youtube://")
                    uriString.startsWith("youtube://") -> uriString.removePrefix("youtube://")
                    else -> null
                }

                val normalizedId = cleanId?.removePrefix("youtube_")
                val numericSongId = normalizedId?.toLongOrNull()
                val realYtId = if (numericSongId != null) {
                    songIdToYoutubeIdCache[numericSongId] ?: try {
                        if (Thread.currentThread().isInterrupted) {
                            null
                        } else {
                            val dbSong = kotlinx.coroutines.runBlocking(Dispatchers.IO) {
                                musicDaoLazy.get().getSongByIdOnce(numericSongId)
                            }
                            if (dbSong?.contentUriString?.startsWith("youtube://") == true) {
                                dbSong.contentUriString
                                    .removePrefix("youtube://")
                                    .removePrefix("youtube_")
                                    .also { songIdToYoutubeIdCache[numericSongId] = it }
                            } else null
                        }
                    } catch (_: Exception) { null }
                } else normalizedId

                val effectiveCacheKey = realYtId?.takeIf { !it.startsWith("-15") } ?: normalizedId ?: cleanId

                fun DataSpec.Builder.applyYtHeaders(resolvedUri: Uri): DataSpec.Builder {
                    val urlStr = resolvedUri.toString()
                    if (urlStr.startsWith("http")) {
                        val isYtCdn = urlStr.contains("googlevideo.com", ignoreCase = true) ||
                            urlStr.contains("youtube.com", ignoreCase = true)
                        if (isYtCdn) {
                            val headers = editionHooks.getYoutubeStreamHeaders(urlStr)
                            if (headers.isNotEmpty()) {
                                this.setHttpRequestHeaders(headers)
                            }
                        } else {
                            val addonHeaders = editionHooks.getAddonStreamHeaders(urlStr)
                            if (addonHeaders.isNotEmpty()) {
                                this.setHttpRequestHeaders(addonHeaders)
                            }
                        }
                    }
                    return this
                }

                fun streamCacheKeyFor(resolvedUri: Uri): String {
                    val rawBase = (effectiveCacheKey ?: resolvedUri.toString())
                        .removeSuffix("_saavn")
                        .substringBefore("_addon")
                    val s = resolvedUri.toString()
                    val suffix = editionHooks.getStreamCacheKeySuffix(s)
                    return when {
                        suffix.isNotEmpty() -> "${rawBase}${suffix}"
                        s.contains("saavncdn.com", ignoreCase = true) || s.contains("jiosaavn.com", ignoreCase = true) -> "${rawBase}_saavn"
                        editionHooks.isAddonStreamUri(s) -> "${rawBase}_addon"
                        else -> rawBase
                    }
                }

                // 1. Instant Start: Only return early without resolving URI/headers if the ENTIRE remaining stream is cached in ExoCache.
                // (If only the 128KB preload span is cached, CacheDataSource will hit upstreamDataSource right after 128KB, so it still needs a resolved URI & YT headers!)
                if (effectiveCacheKey != null && scheme != "tg") {
                    val lookupKey = streamCacheKeyFor(uri)
                    val exoCache = editionHooks.getExoCacheOrNull()
                    val isFullyCached = if (exoCache != null) runCatching {
                        val totalLen = androidx.media3.datasource.cache.ContentMetadata.getContentLength(
                            exoCache.getContentMetadata(lookupKey)
                        )
                        val remainingLen = when {
                            dataSpec.length > 0 -> dataSpec.length
                            totalLen > dataSpec.position -> totalLen - dataSpec.position
                            else -> -1L
                        }
                        remainingLen > 0L && exoCache.isCached(lookupKey, dataSpec.position, remainingLen)
                    }.getOrDefault(false) else false

                    if (isFullyCached && (scheme != "youtube" && !uriString.startsWith("youtube://"))) {
                        return dataSpec.buildUpon()
                            .setKey(lookupKey)
                            .applyYtHeaders(uri)
                            .build()
                    }
                }

                if (scheme == "youtube" || uriString.startsWith("youtube://")) {
                    val localPath = localFilePathCache[uriString]
                        ?: (effectiveCacheKey?.let { localFilePathCache["youtube://$it"] })
                    if (localPath != null && localPath.startsWith("/") && File(localPath).exists()) {
                        return dataSpec.buildUpon()
                            .setUri(Uri.fromFile(File(localPath)))
                            .setKey(effectiveCacheKey ?: uriString)
                            .build()
                    }

                    val resolved = resolvedUriCache.get(uriString)
                        ?: (if (!realYtId.isNullOrBlank() && !realYtId.startsWith("-15")) resolvedUriCache.get("youtube://$realYtId") else null)
                    if (resolved != null && !isUrlExpired(resolved)) {
                        return dataSpec.buildUpon()
                            .setUri(resolved)
                            .setKey(streamCacheKeyFor(resolved))
                            .applyYtHeaders(resolved)
                            .build()
                    } else if (resolved != null) {
                        resolvedUriCache.remove(uriString)
                        activePlaybackResolvedUris.remove(uriString)
                        if (!realYtId.isNullOrBlank()) {
                            resolvedUriCache.remove("youtube://$realYtId")
                            activePlaybackResolvedUris.remove("youtube://$realYtId")
                        }
                    }

                    try {
                        if (Thread.currentThread().isInterrupted) {
                            throw java.io.InterruptedIOException("Stream resolution interrupted for $uriString")
                        }
                        val targetUri = if (!realYtId.isNullOrBlank() && !realYtId.startsWith("-15")) Uri.parse("youtube://$realYtId") else uri
                        val fallbackResolved = kotlinx.coroutines.runBlocking(Dispatchers.IO) {
                            kotlinx.coroutines.withTimeoutOrNull(12_000L) {
                                resolveCloudUri(targetUri)
                            }
                        }
                        if (fallbackResolved != null && fallbackResolved != targetUri && fallbackResolved != uri) {
                            return dataSpec.buildUpon()
                                .setUri(fallbackResolved)
                                .setKey(streamCacheKeyFor(fallbackResolved))
                                .applyYtHeaders(fallbackResolved)
                                .build()
                        } else {
                            throw IOException("Stream resolution failed or timed out for $uriString")
                        }
                    } catch (e: Exception) {
                        Timber.tag("DualPlayerEngine").w(e, "Synchronous resolveCloudUri failed for %s", uriString)
                        throw IOException("Stream resolution failed", e)
                    }
                }

                // 2. Direct HTTP/HTTPS stream (e.g., pre-resolved in prepareNext or refreshed in onPlayerError):
                // Ensure client-matched YT headers are attached and expired googlevideo links are transparently refreshed!
                if (scheme == "http" || scheme == "https") {
                    val isYtCdn = uriString.contains("googlevideo.com", ignoreCase = true) ||
                        uriString.contains("youtube.com", ignoreCase = true)
                    if (isYtCdn) {
                        if (isUrlExpired(uri) && !realYtId.isNullOrBlank() && !realYtId.startsWith("-15")) {
                            val canonicalUri = Uri.parse("youtube://$realYtId")
                            resolvedUriCache.remove("youtube://$realYtId")
                            activePlaybackResolvedUris.remove("youtube://$realYtId")
                            val refreshed = if (Thread.currentThread().isInterrupted) {
                                null
                            } else {
                                runCatching {
                                    kotlinx.coroutines.runBlocking(Dispatchers.IO) {
                                        kotlinx.coroutines.withTimeoutOrNull(12_000L) {
                                            resolveCloudUri(canonicalUri)
                                        }
                                    }
                                }.getOrNull()
                            }
                            if (refreshed != null && refreshed != canonicalUri) {
                                return dataSpec.buildUpon()
                                    .setUri(refreshed)
                                    .setKey(effectiveCacheKey ?: dataSpec.key ?: realYtId)
                                    .applyYtHeaders(refreshed)
                                    .build()
                            }
                        }
                        return dataSpec.buildUpon()
                            .setKey(effectiveCacheKey ?: dataSpec.key)
                            .applyYtHeaders(uri)
                            .build()
                    }
                    if (uriString.contains("saavncdn.com", ignoreCase = true) ||
                        uriString.contains("jiosaavn.com", ignoreCase = true)
                    ) {
                        return dataSpec.buildUpon()
                            .setKey(streamCacheKeyFor(uri))
                            .build()
                    }
                    if (editionHooks.isAddonStreamUri(uriString)) {
                        return dataSpec.buildUpon()
                            .setKey(streamCacheKeyFor(uri))
                            .applyYtHeaders(uri)
                            .build()
                    }
                }

                if (scheme == "tg") {
                    // TDLib already manages its own local file cache; bypass ExoCache to avoid
                    // double-caching or serving truncated/corrupt spans from ExoCache.
                    return dataSpec
                }

                if (effectiveCacheKey != null && dataSpec.key == null) {
                    return dataSpec.buildUpon().setKey(streamCacheKeyFor(uri)).build()
                }

                return dataSpec
            }
        }
        
        val httpDataSourceFactory = OkHttpDataSource.Factory(streamOkHttpClient)
            
        val defaultDataSourceFactory = DefaultDataSource.Factory(context, httpDataSourceFactory)
        val telegramDataSourceFactory = editionHooks.createTelegramDataSourceFactory()
        val exoCache = editionHooks.getExoCacheOrNull()
        val cachedDefaultFactory: androidx.media3.datasource.DataSource.Factory = if (exoCache != null) {
            CacheDataSource.Factory()
                .setCache(exoCache)
                .setUpstreamDataSourceFactory(defaultDataSourceFactory)
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        } else {
            defaultDataSourceFactory
        }
        val upstreamDataSourceFactory: androidx.media3.datasource.DataSource.Factory = if (telegramDataSourceFactory != null) {
            androidx.media3.datasource.DataSource.Factory {
                SchemeRoutingDataSource(
                    telegramFactory = telegramDataSourceFactory,
                    defaultFactory = cachedDefaultFactory
                )
            }
        } else {
            cachedDefaultFactory
        }

        return ResolvingDataSource.Factory(upstreamDataSourceFactory, resolver)
    }

    /**
     * Wraps [DefaultMediaSourceFactory] so `youtube://` items resolve their stream URI and MIME
     * type (including DASH `.mpd` and HLS `.m3u8` manifests from lossless add-ons) BEFORE
     * Media3 picks Progressive vs Dash vs Hls MediaSource.
     */
    private inner class DynamicResolvingMediaSourceFactory(
        private val delegate: DefaultMediaSourceFactory
    ) : MediaSource.Factory {
        override fun setDrmSessionManagerProvider(drmSessionManagerProvider: DrmSessionManagerProvider): MediaSource.Factory {
            delegate.setDrmSessionManagerProvider(drmSessionManagerProvider)
            return this
        }

        override fun setLoadErrorHandlingPolicy(loadErrorHandlingPolicy: LoadErrorHandlingPolicy): MediaSource.Factory {
            delegate.setLoadErrorHandlingPolicy(loadErrorHandlingPolicy)
            return this
        }

        override fun getSupportedTypes(): IntArray = delegate.supportedTypes

        override fun createMediaSource(mediaItem: MediaItem): MediaSource {
            val uri = mediaItem.localConfiguration?.uri
            val uriStr = uri?.toString().orEmpty()
            val needsDynamicResolve = uri != null &&
                (uri.scheme.equals("youtube", ignoreCase = true) || uriStr.startsWith("youtube://", ignoreCase = true))
            if (!needsDynamicResolve) {
                return delegate.createMediaSource(mediaItem)
            }
            return DynamicResolvingMediaSource(mediaItem, delegate)
        }
    }

    private inner class DynamicResolvingMediaSource(
        private val originalMediaItem: MediaItem,
        private val delegateFactory: DefaultMediaSourceFactory
    ) : CompositeMediaSource<Void>() {
        private var innerMediaSource: MediaSource? = null
        private var timeline: Timeline? = null
        @Volatile private var fetchError: IOException? = null
        private var fetchScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        @Volatile private var playbackHandler: Handler? = null
        @Volatile private var generation = 0

        override fun prepareSourceInternal(mediaTransferListener: TransferListener?) {
            super.prepareSourceInternal(mediaTransferListener)
            playbackHandler = Handler(Looper.myLooper() ?: Looper.getMainLooper())
            val gen = ++generation

            fetchScope.cancel()
            fetchScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
            fetchError = null

            fetchScope.launch {
                val resolvedItem = try {
                    kotlinx.coroutines.withTimeoutOrNull(14_000L) {
                        resolveMediaItemForDynamicSource(originalMediaItem)
                    } ?: throw IOException("Stream resolution timed out for ${originalMediaItem.mediaId}")
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    reportFailure(gen, e)
                    return@launch
                }
                if (gen != generation) return@launch
                playbackHandler?.post {
                    if (gen != generation) return@post
                    try {
                        val source = delegateFactory.createMediaSource(resolvedItem)
                        innerMediaSource = source
                        prepareChildSource(null, source)
                    } catch (e: Exception) {
                        Timber.tag("DualPlayerEngine").e(e, "Failed to prepare dynamic child source for %s", originalMediaItem.mediaId)
                        if (innerMediaSource != null) runCatching { releaseChildSource(null) }
                        innerMediaSource = null
                        fetchError = e as? IOException ?: IOException(e)
                    }
                }
            }
        }

        private fun reportFailure(gen: Int, error: Exception) {
            playbackHandler?.post {
                if (gen == generation) {
                    fetchError = error as? IOException ?: IOException(error)
                }
            }
        }

        override fun getMediaItem(): MediaItem = originalMediaItem

        override fun maybeThrowSourceInfoRefreshError() {
            super.maybeThrowSourceInfoRefreshError()
            fetchError?.let { throw it }
        }

        override fun createPeriod(
            id: MediaSource.MediaPeriodId,
            allocator: Allocator,
            startPositionUs: Long
        ): MediaPeriod {
            val child = innerMediaSource
                ?: throw IllegalStateException("createPeriod called before dynamic child source was prepared")
            return child.createPeriod(id, allocator, startPositionUs)
        }

        override fun releasePeriod(mediaPeriod: MediaPeriod) {
            innerMediaSource?.releasePeriod(mediaPeriod)
        }

        override fun onChildSourceInfoRefreshed(id: Void?, mediaSource: MediaSource, timeline: Timeline) {
            this.timeline = timeline
            refreshSourceInfo(timeline)
        }

        override fun releaseSourceInternal() {
            super.releaseSourceInternal()
            generation++
            playbackHandler = null
            fetchScope.cancel()
            innerMediaSource = null
            timeline = null
        }
    }

    private suspend fun resolveMediaItemForDynamicSource(mediaItem: MediaItem): MediaItem {
        val uri = mediaItem.localConfiguration?.uri ?: return mediaItem
        val uriStr = uri.toString()
        val title = mediaItem.mediaMetadata.title?.toString()
        val artist = mediaItem.mediaMetadata.artist?.toString()
        val resolvedUri = resolveCloudUri(uri, title, artist)
        if (resolvedUri == uri) {
            throw IOException("Stream resolution failed for $uriStr")
        }

        val resolvedStr = resolvedUri.toString()
        val cleanResolved = resolvedStr.substringBefore('?')
        val ytId = extractYoutubeIdFromMediaItem(mediaItem)
            ?: uriStr.removePrefix("youtube://").removePrefix("youtube_").takeIf { it.isNotBlank() && !it.startsWith("-15") }
        val cachedMime = ytId?.let { editionHooks.getCachedStreamMimeType(it) }

        val builder = mediaItem.buildUpon().setUri(resolvedUri)
        if (!ytId.isNullOrBlank() && mediaItem.localConfiguration?.customCacheKey.isNullOrBlank()) {
            builder.setCustomCacheKey(ytId)
        }
        when {
            cachedMime == MimeTypes.APPLICATION_MPD || cleanResolved.endsWith(".mpd", ignoreCase = true) ->
                builder.setMimeType(MimeTypes.APPLICATION_MPD)
            cachedMime == MimeTypes.APPLICATION_M3U8 || cleanResolved.endsWith(".m3u8", ignoreCase = true) ->
                builder.setMimeType(MimeTypes.APPLICATION_M3U8)
            cachedMime != null ->
                builder.setMimeType(cachedMime)
        }
        return builder.build()
    }

    private class SchemeRoutingDataSource(
        private val telegramFactory: androidx.media3.datasource.DataSource.Factory,
        private val defaultFactory: androidx.media3.datasource.DataSource.Factory
    ) : androidx.media3.datasource.DataSource {
        private var active: androidx.media3.datasource.DataSource? = null
        private val transferListeners = mutableListOf<androidx.media3.datasource.TransferListener>()

        override fun addTransferListener(transferListener: androidx.media3.datasource.TransferListener) {
            transferListeners.add(transferListener)
            active?.addTransferListener(transferListener)
        }

        override fun open(dataSpec: DataSpec): Long {
            val delegate = if (dataSpec.uri.scheme == "tg") {
                telegramFactory.createDataSource()
            } else {
                defaultFactory.createDataSource()
            }
            transferListeners.forEach { delegate.addTransferListener(it) }
            active = delegate
            return delegate.open(dataSpec)
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
            active?.read(buffer, offset, length) ?: C.RESULT_END_OF_INPUT

        override fun getUri(): Uri? = active?.uri

        override fun getResponseHeaders(): Map<String, List<String>> =
            active?.responseHeaders ?: emptyMap()

        override fun close() {
            try {
                active?.close()
            } finally {
                active = null
            }
        }
    }

    fun setPauseAtEndOfMediaItems(shouldPause: Boolean) {
        playerA.pauseAtEndOfMediaItems = shouldPause
    }

    fun getNextTransitionTarget(
        currentMediaItem: MediaItem,
        repeatMode: Int,
        forManualSkip: Boolean = false
    ): TransitionTarget? {
        val snapshot = ensureQueueSnapshot()
        if (snapshot.isEmpty()) return null

        val currentAbsoluteIndex = resolveCurrentAbsoluteIndex(currentMediaItem, snapshot)
        if (currentAbsoluteIndex == C.INDEX_UNSET) return null

        val targetIndex = when {
            !forManualSkip && repeatMode == Player.REPEAT_MODE_ONE -> currentAbsoluteIndex
            currentAbsoluteIndex + 1 < snapshot.size -> currentAbsoluteIndex + 1
            repeatMode == Player.REPEAT_MODE_ALL && snapshot.isNotEmpty() -> 0
            else -> C.INDEX_UNSET
        }

        if (targetIndex == C.INDEX_UNSET) return null
        val targetItem = snapshot.getOrNull(targetIndex) ?: return null
        return TransitionTarget(
            mediaItem = targetItem,
            absoluteIndex = targetIndex,
            queueSize = snapshot.size
        )
    }

    fun getPreviousTransitionTarget(
        currentMediaItem: MediaItem,
        repeatMode: Int,
        forManualSkip: Boolean = false
    ): TransitionTarget? {
        val snapshot = ensureQueueSnapshot()
        if (snapshot.isEmpty()) return null

        val currentAbsoluteIndex = resolveCurrentAbsoluteIndex(currentMediaItem, snapshot)
        if (currentAbsoluteIndex == C.INDEX_UNSET) return null

        val targetIndex = when {
            !forManualSkip && repeatMode == Player.REPEAT_MODE_ONE -> currentAbsoluteIndex
            currentAbsoluteIndex - 1 >= 0 -> currentAbsoluteIndex - 1
            repeatMode == Player.REPEAT_MODE_ALL && snapshot.isNotEmpty() -> snapshot.size - 1
            else -> C.INDEX_UNSET
        }

        if (targetIndex == C.INDEX_UNSET) return null
        val targetItem = snapshot.getOrNull(targetIndex) ?: return null
        return TransitionTarget(
            mediaItem = targetItem,
            absoluteIndex = targetIndex,
            queueSize = snapshot.size
        )
    }

    fun getStepIndexFrom(fromIndex: Int, repeatMode: Int, previous: Boolean): Int {
        val snapshot = ensureQueueSnapshot()
        if (snapshot.isEmpty() || fromIndex == C.INDEX_UNSET) return C.INDEX_UNSET
        return if (previous) {
            when {
                fromIndex - 1 >= 0 -> fromIndex - 1
                repeatMode == Player.REPEAT_MODE_ALL -> snapshot.size - 1
                else -> 0
            }
        } else {
            when {
                fromIndex + 1 < snapshot.size -> fromIndex + 1
                repeatMode == Player.REPEAT_MODE_ALL -> 0
                else -> C.INDEX_UNSET
            }
        }
    }

    fun setHiFiMode(enabled: Boolean) {
        if (hiFiModeEnabled == enabled) return
        if (enabled && !HiFiCapabilityChecker.isSupported()) {
            Timber.tag("DualPlayerEngine").w("Hi-Fi mode requested but device does not support PCM_FLOAT")
            return
        }
        hiFiModeEnabled = enabled
        rebuildPlayersPreservingMasterState("Hi-Fi mode set to $enabled")
    }

private val inFlightResolutions = java.util.concurrent.ConcurrentHashMap<String, Deferred<Uri>>()

    suspend fun resolveCloudUri(
        uri: Uri,
        hintTitle: String? = null,
        hintArtist: String? = null
    ): Uri = withContext(Dispatchers.IO + NonCancellable) {
        val uriString = uri.toString()
        
        val active = activePlaybackResolvedUris[uriString]
        if (active != null && !isUrlExpired(active)) {
            return@withContext active
        } else if (active != null) {
            activePlaybackResolvedUris.remove(uriString)
        }

        val cached = resolvedUriCache.get(uriString)
        if (cached != null && !isUrlExpired(cached)) {
            activePlaybackResolvedUris[uriString] = cached
            return@withContext cached
        } else if (cached != null) {
            resolvedUriCache.remove(uriString)
        }

        val deferred = synchronized(inFlightResolutions) {
            inFlightResolutions.getOrPut(uriString) {
            scope.async(Dispatchers.IO) { // Fixed: using the class's 'scope' variable
                val resolved = resolveYoutubeUriAsync(uriString, hintTitle, hintArtist)
                if (resolved != null) {
                    resolvedUriCache.put(uriString, resolved)
                    activePlaybackResolvedUris[uriString] = resolved
                    val rawCleanId = uriString.removePrefix("youtube://").removePrefix("youtube_")
                    if (rawCleanId.isNotBlank() && !rawCleanId.startsWith("-15")) {
                        resolvedUriCache.put("youtube://$rawCleanId", resolved)
                        activePlaybackResolvedUris["youtube://$rawCleanId"] = resolved
                    }
                    resolved
                } else {
                    uri
                }
            }
        }}

        try {
            deferred.await()
        } finally {
            inFlightResolutions.remove(uriString)
        }
    }

    private suspend fun resolveYoutubeUriAsync(
        uriString: String,
        hintTitle: String? = null,
        hintArtist: String? = null
    ): Uri? = withContext(Dispatchers.IO) {
        try {
            if (uriString.startsWith("http://") || uriString.startsWith("https://") || uriString.startsWith("file://") || uriString.startsWith("tg://", ignoreCase = true)) {
                return@withContext Uri.parse(uriString)
            }
            var youtubeId = uriString.substringAfter("youtube://").removePrefix("youtube_")
            var title = hintTitle.orEmpty()
            var artist = hintArtist.orEmpty()
            var durationMs = 0L
            var album = ""

            val longId = youtubeId.toLongOrNull()
            if (longId != null) {
                try {
                    val dbSong = musicDaoLazy.get().getSongByIdOnce(longId)
                    if (dbSong != null) {
                        if (dbSong.contentUriString.startsWith("youtube://")) {
                            youtubeId = dbSong.contentUriString.removePrefix("youtube://").removePrefix("youtube_")
                        }
                        if (title.isBlank()) title = dbSong.title
                        if (artist.isBlank()) artist = dbSong.artistName
                        if (durationMs <= 0L) durationMs = dbSong.duration
                        if (album.isBlank()) album = dbSong.albumName
                    }
                } catch (e: Exception) {
                    Timber.tag("DualPlayerEngine").w(e, "Failed to resolve DB song for $longId")
                }
            }

            if ((title.isBlank() || durationMs <= 0L) && youtubeId.isNotBlank() && !youtubeId.startsWith("-15")) {
                val expectedLongId = -(15_000_000_000_000L + kotlin.math.abs(youtubeId.hashCode().toLong()))
                try {
                    val dbSong = musicDaoLazy.get().getSongByIdOnce(expectedLongId)
                    if (dbSong != null) {
                        if (title.isBlank()) title = dbSong.title
                        if (artist.isBlank()) artist = dbSong.artistName
                        if (durationMs <= 0L) durationMs = dbSong.duration
                        if (album.isBlank()) album = dbSong.albumName
                    }
                } catch (_: Exception) {}
            }

            if ((title.isBlank() || durationMs <= 0L || album.isBlank()) && youtubeId.isNotBlank()) {
                val matchingItem = queueSnapshot.firstOrNull { item ->
                    item.mediaId.removePrefix("youtube_") == youtubeId ||
                        item.localConfiguration?.uri?.toString()?.endsWith(youtubeId) == true
                }
                if (matchingItem != null) {
                    if (title.isBlank()) title = matchingItem.mediaMetadata.title?.toString().orEmpty()
                    if (artist.isBlank()) artist = matchingItem.mediaMetadata.artist?.toString().orEmpty()
                    if (album.isBlank()) album = matchingItem.mediaMetadata.albumTitle?.toString().orEmpty()
                    if (durationMs <= 0L) {
                        durationMs = matchingItem.mediaMetadata.extras?.getLong(
                            com.saurav.pixelmusic.utils.MediaItemBuilder.EXTERNAL_EXTRA_DURATION,
                            0L
                        ) ?: 0L
                    }
                }
            }

            if (youtubeId.isBlank() || youtubeId.startsWith("-15")) {
                Timber.tag("DualPlayerEngine").e("Invalid youtubeId '$youtubeId' for $uriString")
                return@withContext null
            }

            val path = editionHooks.resolveYoutubePlayerUrl(
                context = context,
                youtubeId = youtubeId,
                title = title,
                artist = artist,
                allowLocal = true,
                durationMs = durationMs,
                album = album
            ) ?: return@withContext null

            if (path.startsWith("file://", ignoreCase = true) ||
                path.startsWith("tg://", ignoreCase = true) ||
                path.startsWith("content://", ignoreCase = true)
            ) {
                return@withContext Uri.parse(path)
            }
            if (!path.startsWith("http", ignoreCase = true)) {
                editionHooks.registerLocalFilePath(youtubeId, path)
                return@withContext Uri.fromFile(File(path))
            }

            Uri.parse(path)
        } catch (e: Exception) {
            Timber.tag("DualPlayerEngine").e(e, "resolveYoutubeUriAsync failed for $uriString")
            null
        }
    }

    suspend fun resolveMediaItem(mediaItem: MediaItem): MediaItem {
        val uri = mediaItem.localConfiguration?.uri ?: return mediaItem
        val scheme = uri.scheme
        if (scheme !in REMOTE_MEDIA_SCHEMES) return mediaItem
        if (scheme == "http" || scheme == "https") return mediaItem
        val title = mediaItem.mediaMetadata.title?.toString()
        val artist = mediaItem.mediaMetadata.artist?.toString()
        val resolvedUri = resolveCloudUri(uri, title, artist)
        if (resolvedUri == uri) return mediaItem
        
        val builder = mediaItem.buildUpon().setUri(resolvedUri)
        if (scheme == "youtube" || uri.toString().startsWith("youtube://")) {
            val videoId = uri.toString().removePrefix("youtube://").removePrefix("youtube_")
            val cachedMime = editionHooks.getCachedStreamMimeType(videoId)
            if (cachedMime != null) {
                builder.setMimeType(cachedMime)
            }
        }
        return builder.build()
    }

    suspend fun prepareNext(target: TransitionTarget, startPositionMs: Long = 0L) {
        prepareNext(target.mediaItem, target.absoluteIndex, startPositionMs)
    }

    suspend fun prepareNext(mediaItem: MediaItem, startPositionMs: Long = 0L) {
        val preferredIndex = findMediaItemIndex(
            items = ensureQueueSnapshot(),
            mediaId = mediaItem.mediaId,
            preferAfterExclusive = resolveCurrentAbsoluteIndex(playerA.currentMediaItem ?: mediaItem, queueSnapshot)
        )
        prepareNext(mediaItem, preferredIndex, startPositionMs)
    }

    private suspend fun prepareNext(mediaItem: MediaItem, preferredAbsoluteIndex: Int, startPositionMs: Long = 0L) {
        try {
            val snapshot = ensureQueueSnapshot()
            val currentAbsoluteIndex = resolveCurrentAbsoluteIndex(playerA.currentMediaItem ?: mediaItem, snapshot)
            val targetIndex = when {
                preferredAbsoluteIndex in snapshot.indices &&
                    snapshot[preferredAbsoluteIndex].mediaId == mediaItem.mediaId -> preferredAbsoluteIndex
                else -> findMediaItemIndex(snapshot, mediaItem.mediaId, currentAbsoluteIndex)
            }
            val resolvedItem = resolveMediaItem(mediaItem)

            val auxPlayer = ensurePlayerB()

            // Hardware compress offload DSP only allows a single active AudioTrack on Android.
            // Never allow playerA or playerB to use hardware offload when dual-player preparation/crossfade is active.
            setPlayerAudioOffload(auxPlayer, false)
            if (audioOffloadEnabled) {
                audioOffloadEnabled = false
                setPlayerAudioOffload(playerA, false)
            }

            auxPlayer.stop()
            auxPlayer.clearMediaItems()

            if (targetIndex != C.INDEX_UNSET && snapshot.isNotEmpty()) {
                val count = snapshot.size
                val (start, end) = auxiliaryWindowBounds(targetIndex, count)
                val windowItems = ArrayList<MediaItem>(end - start)
                for (i in start until end) {
                    val item = snapshot[i]
                    windowItems.add(if (i == targetIndex) resolvedItem else item)
                }
                preparedWindowStartIndex = start
                preparedPlayerUsesWindowedQueue = count > MAX_AUXILIARY_TIMELINE_ITEMS
                auxPlayer.setMediaItems(windowItems, targetIndex - start, startPositionMs)
            } else {
                resetPreparedWindowState()
                auxPlayer.setMediaItem(resolvedItem)
                auxPlayer.seekTo(startPositionMs)
            }

            auxPlayer.prepare()
            auxPlayer.volume = 0f
            auxPlayer.pause()
        } catch (e: Exception) {
            resetPreparedWindowState()
            if (e !is kotlinx.coroutines.CancellationException) {
                Timber.tag("TransitionDebug").e(e, "Failed to prepare next player")
            }
        }
    }

    private fun ensurePlayerB(): ExoPlayer {
        playerBIdleReleaseJob?.cancel()
        playerBIdleReleaseJob = null
        playerB?.let { return it }
        return buildPlayer(enableOffload = false).also { created ->
            if (currentWakeMode != C.WAKE_MODE_NONE) {
                runCatching { created.setWakeMode(currentWakeMode) }
            }
            if (::playerA.isInitialized) {
                runCatching { created.playbackParameters = playerA.playbackParameters }
            }
            playerB = created
        }
    }

    private fun schedulePlayerBIdleRelease() {
        playerBIdleReleaseJob?.cancel()
        playerBIdleReleaseJob = scope.launch {
            delay(30_000L)
            if (!transitionRunning) {
                playerB?.let { idlePlayer ->
                    if (idlePlayer.mediaItemCount == 0 && !idlePlayer.playWhenReady) {
                        runCatching { idlePlayer.release() }
                        playerB = null
                    }
                }
            }
        }
    }

    private fun releasePlayerBNow() {
        playerBIdleReleaseJob?.cancel()
        playerBIdleReleaseJob = null
        playerB?.let { existing ->
            try { existing.release() } catch (_: Exception) { /* Ignore */ }
        }
        playerB = null
    }

    fun getPreparedNextMediaId(): String? {
        val aux = playerB
        if (aux != null && aux.mediaItemCount > 0) {
            return aux.currentMediaItem?.mediaId
        }
        return null
    }

    fun isPreparedNextReadyOrBuffering(): Boolean {
        val aux = playerB ?: return false
        if (aux.mediaItemCount == 0) return false
        return aux.playbackState == Player.STATE_READY || aux.playbackState == Player.STATE_BUFFERING
    }

    fun seekMasterToAbsoluteIndex(absoluteIndex: Int) {
        if (!::playerA.isInitialized || absoluteIndex == C.INDEX_UNSET) return
        val snapshot = ensureQueueSnapshot()
        if (absoluteIndex !in snapshot.indices) return

        playerA.volume = 1f
        setPauseAtEndOfMediaItems(false)
        if (activePlayerUsesWindowedQueue) {
            val localIndex = absoluteIndex - activeWindowStartIndex
            if (localIndex in 0 until playerA.mediaItemCount) {
                playerA.seekTo(localIndex, 0L)
            } else {
                playerA.setMediaItems(snapshot, absoluteIndex, 0L)
                activeWindowStartIndex = 0
                activePlayerUsesWindowedQueue = false
            }
        } else if (absoluteIndex in 0 until playerA.mediaItemCount) {
            playerA.seekTo(absoluteIndex, 0L)
        } else {
            playerA.setMediaItems(snapshot, absoluteIndex, 0L)
        }
        playerA.prepare()
        playerA.play()
    }

    fun cancelNext() {
        val wasTransitionRunning = transitionRunning
        transitionJob?.cancel()
        transitionRunning = false
        activeTransitionTargetIndex = C.INDEX_UNSET
        resetPreparedWindowState()
        playerB?.let { aux ->
            if (aux.mediaItemCount > 0) {
                try {
                    aux.stop()
                    aux.clearMediaItems()
                } catch (_: Exception) { /* Ignore */ }
            }
            schedulePlayerBIdleRelease()
        }
        if (::playerA.isInitialized) {
            playerA.volume = 1f
            if (wasTransitionRunning) {
                onPlayerSwappedListeners.forEach { it(playerA) }
            }
        }
        incomingTrackReplayGainVolume = null
        setPauseAtEndOfMediaItems(false)
    }

    fun performTransition(
        settings: TransitionSettings,
        fallbackTargetIndex: Int = C.INDEX_UNSET
    ) {
        losslessUpgradeDirector.cancel()
        transitionJob?.cancel()
        transitionRunning = true
        activeTransitionTargetIndex = fallbackTargetIndex
        transitionJob = scope.launch {
            try {
                performOverlapTransition(settings, fallbackTargetIndex)
            } catch (e: Exception) {
                val isCancelled = e is kotlinx.coroutines.CancellationException
                if (!isCancelled) {
                    Timber.tag("TransitionDebug").e(e, "Error performing transition")
                }
                playerA.volume = 1f
                setPauseAtEndOfMediaItems(false)
                playerB?.stop()
                if (::playerA.isInitialized) {
                    onPlayerSwappedListeners.forEach { it(playerA) }
                    if (!isCancelled && fallbackTargetIndex != C.INDEX_UNSET) {
                        seekMasterToAbsoluteIndex(fallbackTargetIndex)
                    }
                }
            } finally {
                transitionRunning = false
                activeTransitionTargetIndex = C.INDEX_UNSET
                onTransitionFinishedListeners.forEach { it() }
                if (::playerA.isInitialized && playerA.isPlaying) {
                    maybeStartLosslessUpgrade(playerA.currentMediaItem)
                }
            }
        }
    }

    private suspend fun performOverlapTransition(
        settings: TransitionSettings,
        fallbackTargetIndex: Int = C.INDEX_UNSET
    ) {
        val incomingPlayer = playerB
        if (incomingPlayer == null || incomingPlayer.mediaItemCount == 0) {
            playerA.volume = 1f
            setPauseAtEndOfMediaItems(false)
            if (fallbackTargetIndex != C.INDEX_UNSET) {
                Timber.tag("TransitionDebug").w("playerB empty on manual transition. Falling back to playerA seek (index=%d).", fallbackTargetIndex)
                seekMasterToAbsoluteIndex(fallbackTargetIndex)
            }
            return
        }

        playerBIdleReleaseJob?.cancel()
        playerBIdleReleaseJob = null

        if (incomingPlayer.playbackState == Player.STATE_IDLE) incomingPlayer.prepare()
        if (incomingPlayer.playbackState != Player.STATE_READY) {
            val isReady = if (incomingPlayer.playbackState == Player.STATE_BUFFERING) {
                awaitPlayerReady(incomingPlayer, 3000L)
            } else {
                false
            }
            if (!isReady) {
                Timber.tag("TransitionDebug").w("playerB not ready for transition (state=%d). Aborting and falling back to playerA.", incomingPlayer.playbackState)
                playerA.volume = 1f
                setPauseAtEndOfMediaItems(false)

                if (fallbackTargetIndex != C.INDEX_UNSET) {
                    seekMasterToAbsoluteIndex(fallbackTargetIndex)
                    return
                }

                val isOutgoingStalled = playerA.playbackState == Player.STATE_ENDED || 
                        playerA.playbackState == Player.STATE_BUFFERING ||
                        (!playerA.isPlaying && playerA.duration != C.TIME_UNSET && playerA.currentPosition >= playerA.duration - 40000L)
                if (isOutgoingStalled) {
                    if (playerA.hasNextMediaItem()) {
                        playerA.seekToNext()
                        playerA.prepare()
                        playerA.play()
                    }
                }
                return
            }
        }

        val outgoingStartVolume = playerA.volume.coerceIn(0f, 1f)
        incomingPlayer.volume = 0f
        if (!playerA.isPlaying && playerA.playbackState == Player.STATE_READY) playerA.play()
        incomingPlayer.playWhenReady = true
        incomingPlayer.play()

        val outgoingPlayer = playerA

        incomingPlayer.repeatMode = outgoingPlayer.repeatMode
        incomingPlayer.shuffleModeEnabled = outgoingPlayer.shuffleModeEnabled
        outgoingPlayer.pauseAtEndOfMediaItems = true
        incomingPlayer.pauseAtEndOfMediaItems = false
        onTransitionDisplayPlayerListeners.forEach { it(incomingPlayer) }

        val duration = settings.durationMs.toLong().coerceAtLeast(500L)
        val stepMs = 16L
        val startedAtMs = SystemClock.elapsedRealtime()

        while (true) {
            val elapsed = (SystemClock.elapsedRealtime() - startedAtMs).coerceAtMost(duration)
            val progress = (elapsed.toFloat() / duration).coerceIn(0f, 1f)
            val volIn = envelope(progress, settings.curveIn)
            val volOut = 1f - envelope(progress, settings.curveOut)
            val incomingTarget = incomingTrackReplayGainVolume ?: 1f
            incomingPlayer.volume = (volIn * incomingTarget).coerceIn(0f, 1f)
            outgoingPlayer.volume = (volOut * outgoingStartVolume).coerceIn(0f, 1f)

            if (elapsed >= duration) break
            delay(stepMs)
        }

        outgoingPlayer.volume = 0f
        val finalVolume = incomingTrackReplayGainVolume ?: 1f
        incomingPlayer.volume = if (finalVolume > 0.01f) finalVolume else 1f
        incomingTrackReplayGainVolume = null

        outgoingPlayer.removeListener(masterPlayerListener)
        outgoingPlayer.removeAnalyticsListener(masterPlayerListener)

        playerA = incomingPlayer
        playerB = outgoingPlayer
        activeWindowStartIndex = preparedWindowStartIndex
        activePlayerUsesWindowedQueue = preparedPlayerUsesWindowedQueue
        resetPreparedWindowState()

        playerA.pauseAtEndOfMediaItems = false
        outgoingPlayer.pauseAtEndOfMediaItems = false
        playerA.addListener(masterPlayerListener)
        playerA.addAnalyticsListener(masterPlayerListener)
        if (playerA.playWhenReady) requestAudioFocus()

        onPlayerSwappedListeners.forEach { it(playerA) }
        _activeAudioSessionId.value = playerA.audioSessionId

        setPlayerAudioOffload(outgoingPlayer, false)
        outgoingPlayer.pause()
        outgoingPlayer.stop()
        outgoingPlayer.clearMediaItems()
        schedulePlayerBIdleRelease()

        setPauseAtEndOfMediaItems(false)
    }

    private fun ensureQueueSnapshot(): List<MediaItem> {
        if (!activePlayerUsesWindowedQueue && queueSnapshot.size != playerA.mediaItemCount) {
            refreshQueueSnapshotFromMaster(windowStartIndex = 0, usesWindowedQueue = false)
        }
        if (queueSnapshot.isEmpty()) {
            refreshQueueSnapshotFromMaster(windowStartIndex = 0, usesWindowedQueue = false)
        }
        return queueSnapshot
    }

    private fun refreshQueueSnapshotFromMaster(windowStartIndex: Int, usesWindowedQueue: Boolean) {
        if (!::playerA.isInitialized) return

        val count = playerA.mediaItemCount
        if (count <= 0) {
            queueSnapshot = emptyList()
            activeWindowStartIndex = 0
            activePlayerUsesWindowedQueue = false
            return
        }

        val items = ArrayList<MediaItem>(count)
        for (i in 0 until count) {
            items.add(playerA.getMediaItemAt(i))
        }

        queueSnapshot = items
        activeWindowStartIndex = windowStartIndex
        activePlayerUsesWindowedQueue = usesWindowedQueue
    }

    private fun resolveCurrentAbsoluteIndex(mediaItem: MediaItem, snapshot: List<MediaItem>): Int {
        if (snapshot.isEmpty()) return C.INDEX_UNSET

        val playerIndex = playerA.currentMediaItemIndex
        if (activePlayerUsesWindowedQueue) {
            val absoluteIndex = activeWindowStartIndex + playerIndex
            if (absoluteIndex in snapshot.indices &&
                snapshot[absoluteIndex].mediaId == mediaItem.mediaId
            ) {
                return absoluteIndex
            }
        } else if (playerIndex in snapshot.indices &&
            snapshot[playerIndex].mediaId == mediaItem.mediaId
        ) {
            return playerIndex
        }

        return findMediaItemIndex(snapshot, mediaItem.mediaId, preferAfterExclusive = C.INDEX_UNSET)
    }

    private fun findMediaItemIndex(
        items: List<MediaItem>,
        mediaId: String,
        preferAfterExclusive: Int
    ): Int {
        var fallback = C.INDEX_UNSET
        for (i in items.indices) {
            if (items[i].mediaId == mediaId) {
                if (preferAfterExclusive != C.INDEX_UNSET && i > preferAfterExclusive) return i
                if (fallback == C.INDEX_UNSET) fallback = i
            }
        }
        return fallback
    }

    private fun auxiliaryWindowBounds(targetIndex: Int, count: Int): Pair<Int, Int> {
        if (count <= MAX_AUXILIARY_TIMELINE_ITEMS) return 0 to count

        val halfWindow = MAX_AUXILIARY_TIMELINE_ITEMS / 2
        var start = (targetIndex - halfWindow).coerceAtLeast(0)
        var end = (start + MAX_AUXILIARY_TIMELINE_ITEMS).coerceAtMost(count)
        start = (end - MAX_AUXILIARY_TIMELINE_ITEMS).coerceAtLeast(0)
        return start to end
    }

    private fun resetPreparedWindowState() {
        preparedWindowStartIndex = 0
        preparedPlayerUsesWindowedQueue = false
    }

    private suspend fun awaitPlayerReady(player: ExoPlayer, timeoutMs: Long): Boolean {
        if (player.playbackState == Player.STATE_READY) return true
        return kotlinx.coroutines.withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine { cont ->
                val listener = object : Player.Listener {
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (playbackState != Player.STATE_BUFFERING) {
                            player.removeListener(this)
                            if (cont.isActive) cont.resume(playbackState == Player.STATE_READY)
                        }
                    }
                }
                player.addListener(listener)
                cont.invokeOnCancellation { player.removeListener(listener) }
            }
        } ?: false
    }

    fun release() {
        if (volumeReceiverRegistered) {
            runCatching { context.unregisterReceiver(volumeChangeReceiver) }
            volumeReceiverRegistered = false
        }
        runCatching { losslessUpgradeDirector.cancel() }
        runCatching { crossmixDirector.release() }
        runCatching { crossmixAnalyses.release() }
        transitionJob?.cancel()
        preResolutionJob?.cancel()
        cancelAudioOffloadFallback()
        abandonAudioFocus()
        if (::playerA.isInitialized) {
            playerA.removeListener(masterPlayerListener)
            playerA.removeAnalyticsListener(masterPlayerListener)
            onPlayerAboutToBeReleasedListener?.invoke(playerA)
            playerA.release()
        }
        releasePlayerBNow()
        isReleased = true
    }
}
