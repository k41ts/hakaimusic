package com.hakai.music.playback

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import com.hakai.music.core.logging.HakaiLog
import com.hakai.music.core.logging.LogArea

/**
 * Picks playback back up after the connection drops, at the same place in the same song.
 *
 * ExoPlayer stops for good on a network error: the song stays on screen, paused, until someone
 * presses play. Here a network failure is held instead, and the player is prepared again as soon
 * as the phone has a network, or on a backing-off timer for the connection that is up but flaky.
 * Anything that is not a network failure is left to the player's other handling.
 */
class NetworkRecovery(
    context: Context,
    private val player: Player,
    looper: Looper,
) {

    private val handler = Handler(looper)
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private var attempts = 0
    private var waiting = false

    private val listener = object : Player.Listener {
        override fun onPlayerError(error: PlaybackException) {
            if (error.errorCode !in NETWORK_ERRORS) return
            if (attempts >= MAX_ATTEMPTS) {
                HakaiLog.warn(LogArea.PLAYER, "network recovery gave up after $attempts tries")
                return
            }
            waiting = true
            val delay = (BASE_DELAY_MS shl attempts.coerceAtMost(4)).coerceAtMost(MAX_DELAY_MS)
            HakaiLog.info(LogArea.PLAYER) { "network error, retrying in ${delay}ms" }
            handler.removeCallbacks(retry)
            handler.postDelayed(retry, delay)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            // Playing again (or the user moved on) settles it.
            if (playbackState == Player.STATE_READY) attempts = 0
        }
    }

    private val retry = Runnable {
        if (!waiting || player.playerError == null) return@Runnable
        if (!online()) return@Runnable // the network callback below takes it from here
        waiting = false
        attempts++
        player.prepare()
    }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            handler.post {
                if (waiting) {
                    handler.removeCallbacks(retry)
                    handler.postDelayed(retry, SETTLE_MS)
                }
            }
        }
    }

    init {
        player.addListener(listener)
        runCatching { connectivity?.registerDefaultNetworkCallback(networkCallback, handler) }
    }

    fun release() {
        player.removeListener(listener)
        handler.removeCallbacksAndMessages(null)
        runCatching { connectivity?.unregisterNetworkCallback(networkCallback) }
    }

    private fun online(): Boolean {
        val manager = connectivity ?: return true
        val capabilities = manager.getNetworkCapabilities(manager.activeNetwork) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private companion object {
        val NETWORK_ERRORS = setOf(
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
        )
        const val BASE_DELAY_MS = 2_000L
        const val MAX_DELAY_MS = 20_000L
        const val SETTLE_MS = 1_000L
        const val MAX_ATTEMPTS = 12
    }
}
