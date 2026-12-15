package com.hakai.music.playback.focus

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import androidx.media3.common.Player
import com.hakai.music.core.logging.HakaiLog
import com.hakai.music.core.logging.LogArea
import com.hakai.music.playback.engines.WebViewPlaybackEngine
import com.hakai.music.playback.loudness.VolumeController

/**
 * HakaiMusic's own audio-focus policy.
 *
 * Media3 can manage focus for the ExoPlayer instance, but its policy is the platform default:
 * any app that takes focus stops the music. That is why starting a video in a chat app silenced
 * playback. It also only ever covered ExoPlayer — the WebView engine was never part of it.
 *
 * The policy here draws the line the platform does not:
 *
 *  - **Competing media** (a video in another app) does not stop the music. Focus is lost, the
 *    two streams mix, and the user decides what to listen to by pausing whichever they don't want.
 *  - **Telephony** does stop it. A ring, a cellular call and a VoIP call all move the device into
 *    a telephony [AudioManager.getMode], which is the one signal Android exposes without the
 *    `READ_PHONE_STATE` permission that separates a call from another app's video.
 *
 * The distinction is a *heuristic on device audio mode*, not caller identification: Android tells a
 * focus listener what happened to focus, never who took it. Mode is also set around the focus
 * callback rather than exactly with it, so a loss that is not telephony at the instant it arrives
 * is re-examined twice more before it is accepted as competing media. Nothing here can tell one
 * media app from another, and no attempt is made to.
 *
 * A pause caused by focus is remembered, and only such a pause is resumed on regain — a track the
 * user paused themselves before a call stays paused after it.
 */
class PlaybackFocusController(
    context: Context,
    looper: Looper,
    private val volume: VolumeController,
) {

    private val audioManager = requireNotNull(context.getSystemService(AudioManager::class.java))
    private val handler = Handler(looper)

    private var player: Player? = null
    private var focusRequest: AudioFocusRequest? = null
    private var holdsFocus = false

    /** Set only when this class paused playback, which is the only case that may auto-resume. */
    private var pausedForTelephony = false

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_GAIN -> onGain()

            AudioManager.AUDIOFOCUS_LOSS,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            -> onLoss(change)

            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> volume.duck()

            else -> Unit
        }
    }

    private val telephonyRecheck = Runnable { pauseIfTelephony() }

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) {
                // The user (or a media button) started audio: that supersedes any pause this
                // controller is holding, so a later focus gain must not second-guess it.
                pausedForTelephony = false
                if (!pageOwnsFocus()) requestFocus()
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val current = player ?: return
            if (playbackState == Player.STATE_IDLE && current.mediaItemCount == 0) abandonFocus()
        }
    }

    /**
     * Follows the active engine. [com.hakai.music.playback.PlayerManager] swaps the session's
     * player between ExoPlayer and the WebView engine, and the focus policy has to act on whichever
     * one is currently making sound.
     */
    fun attach(player: Player) {
        if (this.player === player) return
        this.player?.removeListener(playerListener)
        this.player = player
        player.addListener(playerListener)
        if (pageOwnsFocus()) {
            // The page's own media session asks for focus when it plays. A request from here is,
            // to Android, a different app taking it — and Chromium pauses the page the moment it
            // loses focus. That was the song that played for a fraction of a second, paused, and
            // then sat there with the bar moving and no sound.
            abandonFocus()
        } else if (player.isPlaying) {
            requestFocus()
        }
    }

    private fun pageOwnsFocus(): Boolean = player is WebViewPlaybackEngine

    fun release() {
        handler.removeCallbacks(telephonyRecheck)
        player?.removeListener(playerListener)
        player = null
        abandonFocus()
    }

    private fun requestFocus() {
        if (holdsFocus) return
        val request = focusRequest ?: buildRequest().also { focusRequest = it }
        val result = audioManager.requestAudioFocus(request)
        holdsFocus = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        HakaiLog.info(LogArea.FOCUS) { "FOCUS_REQUESTED granted=$holdsFocus" }
    }

    private fun abandonFocus() {
        val request = focusRequest ?: return
        if (!holdsFocus) return
        audioManager.abandonAudioFocusRequest(request)
        holdsFocus = false
        pausedForTelephony = false
        volume.unduck()
        HakaiLog.info(LogArea.FOCUS) { "FOCUS_ABANDONED" }
    }

    private fun buildRequest(): AudioFocusRequest =
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            )
            // Ducking is handled in-app rather than by the platform, by VolumeController, which
            // multiplies it against the track's loudness gain instead of resetting the level to 1.
            .setWillPauseWhenDucked(false)
            .setOnAudioFocusChangeListener(focusListener, handler)
            .build()

    private fun onLoss(change: Int) {
        holdsFocus = false
        HakaiLog.info(LogArea.FOCUS) { "FOCUS_LOSS change=$change mode=${audioManager.mode}" }
        if (pauseIfTelephony()) return
        // The mode is not always in place by the time the focus callback runs. Two short re-checks
        // are what let a ring that arrives a moment "late" still be treated as a call, without
        // guessing that every loss is one.
        TELEPHONY_RECHECK_DELAYS_MS.forEach { delay ->
            handler.postDelayed(telephonyRecheck, delay)
        }
    }

    /** @return true when the loss was telephony and playback was paused for it. */
    private fun pauseIfTelephony(): Boolean {
        if (!isTelephonyMode()) return false
        val current = player ?: return false
        if (!current.isPlaying) return true
        current.pause()
        pausedForTelephony = true
        HakaiLog.info(LogArea.FOCUS) { "PAUSED_FOR_TELEPHONY mode=${audioManager.mode}" }
        return true
    }

    private fun onGain() {
        holdsFocus = true
        handler.removeCallbacks(telephonyRecheck)
        volume.unduck()
        HakaiLog.info(LogArea.FOCUS) { "FOCUS_GAIN resume=$pausedForTelephony" }
        if (!pausedForTelephony) return
        pausedForTelephony = false
        player?.play()
    }

    // The framework constant rather than a hand-copied 4, so lint can check the switch against the
    // @IntDef. It is a compile-time constant and inlined, so referencing it below API 30 is safe.
    @SuppressLint("InlinedApi")
    private fun isTelephonyMode(): Boolean = when (audioManager.mode) {
        AudioManager.MODE_RINGTONE,
        AudioManager.MODE_IN_CALL,
        AudioManager.MODE_IN_COMMUNICATION,
        AudioManager.MODE_CALL_SCREENING,
        -> true

        else -> false
    }

    private companion object {
        val TELEPHONY_RECHECK_DELAYS_MS = listOf(300L, 900L)
    }
}
