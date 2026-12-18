package com.saurav.pixelmusic.data.service.player

import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer

/**
 * MediaSession-facing ForwardingPlayer that routes all play/pause, skip, seek, and stop
 * commands (from notification, lockscreen, Bluetooth/headset, Android Auto, and controllers)
 * through [TransitionController] so transport fades and skip blends work everywhere and
 * [getPlayWhenReady] / [isPlaying] / [getCurrentPosition] immediately reflect the running fade.
 */
@UnstableApi
class TransportFadingPlayer(
    val wrappedPlayer: ExoPlayer,
    private val controller: TransitionController,
    private val engine: DualPlayerEngine,
) : ForwardingPlayer(wrappedPlayer) {

    override fun getPlayWhenReady(): Boolean =
        controller.transportPlayIntent.value ?: super.getPlayWhenReady()

    override fun isPlaying(): Boolean = when (controller.transportPlayIntent.value) {
        false -> false
        true -> super.getPlaybackState() == STATE_READY
        null -> super.isPlaying()
    }

    override fun getCurrentPosition(): Long =
        controller.transportPauseAnchorMs ?: super.getCurrentPosition()

    override fun play() {
        engine.ensureFreshStreamIfStaleForPlay(wrappedPlayer)
        if (wrappedPlayer.playbackState == STATE_IDLE) {
            wrappedPlayer.prepare()
        }
        if (!controller.play(wrappedPlayer)) {
            super.play()
        }
    }

    override fun pause() {
        if (!controller.pause(wrappedPlayer)) {
            super.pause()
        }
    }

    override fun setPlayWhenReady(playWhenReady: Boolean) {
        if (playWhenReady) play() else pause()
    }

    override fun seekToNext() {
        if (!controller.skipToNext()) {
            super.seekToNext()
        }
    }

    override fun seekToNextMediaItem() {
        if (!controller.skipToNext()) {
            super.seekToNextMediaItem()
        }
    }

    override fun seekToPrevious() {
        if (!controller.skipToPrevious()) {
            super.seekToPrevious()
        }
    }

    override fun seekToPreviousMediaItem() {
        if (!controller.skipToPrevious()) {
            super.seekToPreviousMediaItem()
        }
    }

    override fun seekTo(positionMs: Long) {
        controller.cancelTransportFade()
        super.seekTo(positionMs)
    }

    override fun seekTo(mediaItemIndex: Int, positionMs: Long) {
        controller.cancelTransportFade()
        super.seekTo(mediaItemIndex, positionMs)
    }

    override fun seekToDefaultPosition() {
        controller.cancelTransportFade()
        super.seekToDefaultPosition()
    }

    override fun seekToDefaultPosition(mediaItemIndex: Int) {
        controller.cancelTransportFade()
        super.seekToDefaultPosition(mediaItemIndex)
    }

    override fun stop() {
        controller.cancelTransportFade()
        super.stop()
    }
}
