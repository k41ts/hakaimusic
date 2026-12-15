package com.hakai.music.playback.loudness

import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import com.hakai.music.core.logging.HakaiLog
import com.hakai.music.core.logging.LogArea

/**
 * The single owner of the active player's volume.
 *
 * Two things want to move it — loudness normalisation per track, and ducking during a transient
 * focus loss — and they are not alternatives: a ducked track still has to come back to *its* level,
 * not to 1.0. Splitting the two across the focus controller and the engines is what would make
 * un-ducking quietly erase the normalisation, so both go through here and are multiplied.
 *
 * Volume is re-read on transitions and on state changes rather than pushed from the resolver,
 * because a stream is resolved lazily: the measurement usually lands after the item is already
 * current, and by the time it is ready to play it is always there.
 */
class VolumeController {

    private var player: Player? = null
    private var trackGain = TrackLoudness.MAX_GAIN
    private var ducked = false
    private var enabled = true

    private val listener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = refresh()

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY) refresh()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) refresh()
        }
    }

    /** Follows the engine swap, exactly as the focus policy does. */
    fun attach(player: Player?) {
        if (this.player === player) return
        this.player?.removeListener(listener)
        this.player = player
        player?.addListener(listener)
        refresh()
        // refresh() skips an unchanged gain, but the player just attached has never been told it:
        // a duck or a gain in force would otherwise not follow an engine swap.
        apply()
    }

    fun release() {
        player?.removeListener(listener)
        player = null
    }

    /** Turning normalisation off restores full level immediately, without waiting for a transition. */
    fun setEnabled(enabled: Boolean) {
        if (this.enabled == enabled) return
        this.enabled = enabled
        apply()
    }

    fun duck() {
        if (ducked) return
        ducked = true
        apply()
    }

    fun unduck() {
        if (!ducked) return
        ducked = false
        apply()
    }

    private fun refresh() {
        val trackId = player?.currentMediaItem?.mediaId
        val gain = TrackLoudness.gainFor(trackId)
        if (gain == trackGain) return
        trackGain = gain
        HakaiLog.info(LogArea.PLAYER) { "LOUDNESS track=$trackId gain=$gain enabled=$enabled" }
        apply()
    }

    private fun apply() {
        val current = player ?: return
        if (!current.isCommandAvailable(Player.COMMAND_SET_VOLUME)) return
        val base = if (enabled) trackGain else TrackLoudness.MAX_GAIN
        current.volume = base * if (ducked) DUCK_FACTOR else 1f
    }

    private companion object {
        const val DUCK_FACTOR = 0.3f
    }
}
