package com.hakai.music.playback

import android.os.Looper
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.hakai.music.core.logging.HakaiLog
import com.hakai.music.core.logging.LogArea
import com.hakai.music.domain.model.PlaybackEngineId
import com.hakai.music.playback.bridge.YouTubeWebViewHost
import com.hakai.music.playback.engines.WebViewPlaybackEngine
import kotlinx.coroutines.CoroutineScope

/**
 * Decides which engine plays the current item.
 *
 * ExoPlayer is the default: it is cheaper, starts faster and gives real gapless behaviour. The
 * WebView engine only takes over for an item ExoPlayer could not source — a resolved URL that came
 * back rejected, expired or undecodable — and control returns to ExoPlayer on the next item, so one
 * awkward track does not condemn the rest of the queue to the heavier path.
 */
@UnstableApi
class PlayerManager(
    private val exoPlayer: ExoPlayer,
    private val webViewHost: YouTubeWebViewHost,
    private val scope: CoroutineScope,
    private val looper: Looper,
    private val onPlayerSwapped: (Player) -> Unit,
) {

    private var webViewEngine: WebViewPlaybackEngine? = null

    var activeEngine: PlaybackEngineId = PlaybackEngineId.EXOPLAYER
        private set

    private val exoListener = object : Player.Listener {
        override fun onPlayerError(error: PlaybackException) {
            if (error.isSourceFailure()) fallBackToWebView(error)
        }

        override fun onMediaItemTransition(
            mediaItem: androidx.media3.common.MediaItem?,
            reason: Int,
        ) {
            // A new item deserves a fresh attempt on the cheaper engine.
            if (activeEngine == PlaybackEngineId.WEBVIEW) returnToExoPlayer()
        }
    }

    init {
        exoPlayer.addListener(exoListener)
    }

    fun release() {
        exoPlayer.removeListener(exoListener)
        webViewEngine?.release()
        webViewEngine = null
        exoPlayer.release()
    }

    private fun fallBackToWebView(error: PlaybackException) {
        if (activeEngine == PlaybackEngineId.WEBVIEW) return
        HakaiLog.warn(LogArea.PLAYER, "falling back to WebView engine after ${error.errorCodeName}")

        val items = (0 until exoPlayer.mediaItemCount).map { exoPlayer.getMediaItemAt(it) }
        val index = exoPlayer.currentMediaItemIndex
        val position = exoPlayer.currentPosition.coerceAtLeast(0L)
        val playWhenReady = exoPlayer.playWhenReady
        val repeatMode = exoPlayer.repeatMode
        val shuffleEnabled = exoPlayer.shuffleModeEnabled

        exoPlayer.stop()

        val engine = requireWebViewEngine()
        // Intent first, then content. The engine dispatches its load asynchronously, so a
        // playWhenReady set afterwards loses the race and the freshly loaded page is paused again.
        engine.playWhenReady = playWhenReady
        // Repeat and shuffle are the user's standing choice, not the engine's. Dropping them here
        // is what made repeat silently turn itself off the moment a track took the WebView path.
        engine.repeatMode = repeatMode
        engine.shuffleModeEnabled = shuffleEnabled
        engine.setMediaItems(items, index, position)
        engine.prepare()

        activeEngine = PlaybackEngineId.WEBVIEW
        onPlayerSwapped(engine)
    }

    private fun returnToExoPlayer() {
        val engine = webViewEngine ?: return
        val items = (0 until engine.mediaItemCount).map { engine.getMediaItemAt(it) }
        val index = engine.currentMediaItemIndex
        val playWhenReady = engine.playWhenReady
        val repeatMode = engine.repeatMode
        val shuffleEnabled = engine.shuffleModeEnabled

        engine.stop()
        exoPlayer.setMediaItems(items, index, 0L)
        exoPlayer.playWhenReady = playWhenReady
        exoPlayer.repeatMode = repeatMode
        exoPlayer.shuffleModeEnabled = shuffleEnabled
        exoPlayer.prepare()

        activeEngine = PlaybackEngineId.EXOPLAYER
        onPlayerSwapped(exoPlayer)
    }

    private fun requireWebViewEngine(): WebViewPlaybackEngine =
        webViewEngine ?: WebViewPlaybackEngine(webViewHost, scope, looper).also { webViewEngine = it }
}

/**
 * Only source-level failures justify swapping engines. A decoder or audio-track failure would fail
 * the same way inside the WebView, and a renderer failure means the device, not the stream.
 */
private fun PlaybackException.isSourceFailure(): Boolean = errorCode in setOf(
    PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
    PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE,
    PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
    PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
    PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
    PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
)
