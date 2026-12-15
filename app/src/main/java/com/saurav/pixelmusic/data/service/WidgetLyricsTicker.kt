package com.saurav.pixelmusic.data.service

import android.content.Context
import androidx.glance.appwidget.GlanceAppWidgetManager
import com.saurav.pixelmusic.data.model.Lyrics
import com.saurav.pixelmusic.data.model.Song
import com.saurav.pixelmusic.data.repository.MusicRepository
import com.saurav.pixelmusic.ui.glancewidget.ExpressiveWidget
import com.saurav.pixelmusic.ui.glancewidget.WidgetStudioStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Follows synced lyrics for the widget and reports only when the visible line changes. */
class WidgetLyricsTicker(
    private val scope: CoroutineScope,
    private val context: Context,
    private val musicRepository: MusicRepository,
    private val position: suspend () -> Long,
    private val onLineChanged: () -> Unit
) {
    var currentLine: String = ""
        private set
    var nextLine: String = ""
        private set

    private var songId: String? = null
    private var lyrics: Lyrics? = null
    private var loadJob: Job? = null
    private var tickJob: Job? = null

    suspend fun onState(
        mediaId: String?,
        title: String,
        artist: String,
        album: String,
        artworkUri: String?,
        durationMs: Long,
        isPlaying: Boolean
    ) {
        val enabled = WidgetStudioStore.load(context).showLyrics &&
            GlanceAppWidgetManager(context).getGlanceIds(ExpressiveWidget::class.java).isNotEmpty()
        if (!enabled || mediaId.isNullOrBlank()) {
            reset()
            return
        }

        if (mediaId != songId) {
            reset()
            songId = mediaId
            loadJob = scope.launch {
                lyrics = runCatching {
                    val song = musicRepository.getSong(mediaId).first() ?: Song(
                        id = mediaId,
                        title = title,
                        artist = artist,
                        artistId = -1L,
                        album = album,
                        albumId = -1L,
                        path = "",
                        contentUriString = "",
                        albumArtUriString = artworkUri,
                        duration = durationMs,
                        dateAdded = 0L,
                        mimeType = null,
                        bitrate = null,
                        sampleRate = null
                    )
                    musicRepository.getLyrics(song)
                }.getOrNull()
                if (update()) onLineChanged()
            }
        }

        if (!isPlaying) {
            tickJob?.cancel()
        } else if (tickJob?.isActive != true) {
            tickJob = scope.launch {
                while (isActive) {
                    if (update()) onLineChanged()
                    delay(500L)
                }
            }
        }
    }

    private suspend fun update(): Boolean {
        val lines = lyrics?.synced?.filter { !it.isBackground && it.line.isNotBlank() }
        if (lines.isNullOrEmpty()) return false
        val now = position()
        val index = lines.indexOfLast { it.time <= now }
        val line = lines.getOrNull(index)?.line.orEmpty()
        val next = lines.getOrNull(index + 1)?.line.orEmpty()
        if (line == currentLine && next == nextLine) return false
        currentLine = line
        nextLine = next
        return true
    }

    private fun reset() {
        loadJob?.cancel()
        tickJob?.cancel()
        tickJob = null
        songId = null
        lyrics = null
        currentLine = ""
        nextLine = ""
    }
}
