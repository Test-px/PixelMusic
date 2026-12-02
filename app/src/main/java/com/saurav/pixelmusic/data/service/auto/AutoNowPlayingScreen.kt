package com.saurav.pixelmusic.data.service.auto

import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.media.model.MediaPlaybackTemplate
import androidx.car.app.model.Action
import androidx.car.app.model.CarIcon
import androidx.car.app.model.Header
import androidx.car.app.model.Template
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.saurav.pixelmusic.R

class AutoNowPlayingScreen(
    carContext: CarContext,
    private val state: AutoCarSessionState
) : Screen(carContext) {

    private val stateListener: () -> Unit = { invalidate() }

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                state.addStateListener(stateListener)
            }

            override fun onStop(owner: LifecycleOwner) {
                state.removeStateListener(stateListener)
            }
        })
    }

    override fun onGetTemplate(): Template {
        val lyricsIcon = CarIcon.Builder(
            IconCompat.createWithResource(carContext, R.drawable.ic_aod_lyrics)
        ).build()

        val lyricsAction = Action.Builder()
            .setTitle("Lyrics")
            .setIcon(lyricsIcon)
            .setOnClickListener {
                screenManager.push(AutoLyricsScreen(carContext, state))
            }
            .build()

        val title = state.currentMediaItem()?.mediaMetadata?.title?.toString()
            ?.takeIf { it.isNotBlank() } ?: "Now Playing"

        val header = Header.Builder()
            .setStartHeaderAction(Action.BACK)
            .addEndHeaderAction(lyricsAction)
            .setTitle(title)
            .build()

        return MediaPlaybackTemplate.Builder()
            .setHeader(header)
            .build()
    }
}
