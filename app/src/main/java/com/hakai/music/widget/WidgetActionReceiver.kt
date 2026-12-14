package com.hakai.music.widget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.hakai.music.domain.repository.PlaybackController
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/** The widget's buttons. Not exported: only the widget's own PendingIntents reach it. */
@AndroidEntryPoint
class WidgetActionReceiver : BroadcastReceiver() {

    @Inject lateinit var playbackController: PlaybackController

    override fun onReceive(context: Context, intent: Intent) {
        // The service went away since the widget last drew a song: nothing is left to control.
        if (playbackController.queue.value.items.isEmpty()) return
        when (intent.action) {
            TOGGLE -> playbackController.togglePlayPause()
            NEXT -> playbackController.skipToNext()
            PREVIOUS -> playbackController.skipToPrevious()
        }
    }

    companion object {
        const val TOGGLE = "com.hakai.music.widget.TOGGLE"
        const val NEXT = "com.hakai.music.widget.NEXT"
        const val PREVIOUS = "com.hakai.music.widget.PREVIOUS"
    }
}
