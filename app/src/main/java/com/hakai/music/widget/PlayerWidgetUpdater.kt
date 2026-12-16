package com.hakai.music.widget

import android.content.Context
import android.graphics.Bitmap
import androidx.core.graphics.scale
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Keeps the home-screen widget on the song that is playing. Lives in the playback service, so the
 * widget follows playback even with the app closed, and follows whichever engine is making sound.
 */
class PlayerWidgetUpdater(private val context: Context) {

    /** The player may only be read on the main thread; Coil does its own work off it. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var player: Player? = null
    private var coverJob: Job? = null
    private var coverFor: String? = null
    private var cover: Bitmap? = null
    private var thumb: Bitmap? = null

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (events.containsAny(
                    Player.EVENT_MEDIA_METADATA_CHANGED,
                    Player.EVENT_IS_PLAYING_CHANGED,
                    Player.EVENT_MEDIA_ITEM_TRANSITION,
                    Player.EVENT_PLAYBACK_STATE_CHANGED,
                )
            ) {
                push()
            }
        }
    }

    /** Follows [next], which is now the player making sound. */
    fun attach(next: Player) {
        player?.removeListener(listener)
        player = next
        next.addListener(listener)
        push()
    }

    fun release() {
        player?.removeListener(listener)
        player = null
        scope.cancel()
        PlayerWidget.render(context, null)
    }

    private fun push() {
        val current = player ?: return
        if (current.currentMediaItem == null) {
            PlayerWidget.render(context, null)
            return
        }
        val metadata = current.mediaMetadata
        val artwork = metadata.artworkUri?.toString()
        if (artwork != coverFor) {
            coverFor = artwork
            cover = null
            thumb = null
            loadCover(artwork)
        }
        PlayerWidget.render(context, snapshot(metadata, current.isPlaying))
    }

    private fun snapshot(metadata: MediaMetadata, playing: Boolean) = WidgetSnapshot(
        title = metadata.title?.toString().orEmpty(),
        artist = metadata.artist?.toString(),
        playing = playing,
        cover = cover,
        thumb = thumb,
    )

    /**
     * Covers load once per song, as small as the widgets allow: a widget bitmap travels to the
     * launcher in a binder call. The square's is kept at 16 bits a pixel, half the bytes of the
     * usual 32, which a photo of a cover does not show; the strip gets a scaled copy.
     */
    private fun loadCover(url: String?) {
        coverJob?.cancel()
        if (url == null) return
        coverJob = scope.launch {
            val request = ImageRequest.Builder(context)
                .data(url)
                .size(COVER_PX)
                .allowHardware(false)
                .build()
            val bitmap = (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image?.toBitmap()
            if (bitmap != null && coverFor == url) {
                cover = bitmap.copy(Bitmap.Config.RGB_565, false) ?: bitmap
                thumb = bitmap.scale(THUMB_PX, THUMB_PX * bitmap.height / bitmap.width.coerceAtLeast(1))
                push()
            }
        }
    }

    private companion object {
        const val COVER_PX = 384
        const val THUMB_PX = 160
    }
}
