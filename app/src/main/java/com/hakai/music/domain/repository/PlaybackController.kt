package com.hakai.music.domain.repository

import com.hakai.music.domain.model.PlaybackState
import com.hakai.music.domain.model.QueueSnapshot
import com.hakai.music.domain.model.RepeatMode
import com.hakai.music.domain.model.Track
import kotlinx.coroutines.flow.StateFlow

/**
 * The only playback surface the UI is allowed to touch. Everything behind it — the media session,
 * the engines, the WebView — stays in the playback layer.
 */
interface PlaybackController {

    val state: StateFlow<PlaybackState>

    val queue: StateFlow<QueueSnapshot>

    /**
     * [asSuggestions]: the list was picked for the listener (a Home shelf), not by them, so every
     * song but the one tapped counts as Up next's own and follows its mode.
     */
    fun playNow(tracks: List<Track>, startIndex: Int = 0, asSuggestions: Boolean = false)

    fun togglePlayPause()

    fun play()

    fun pause()

    fun skipToNext()

    fun skipToPrevious()

    fun skipToQueueIndex(index: Int)

    fun seekTo(positionMs: Long)

    fun setRepeatMode(mode: RepeatMode)

    fun setShuffleEnabled(enabled: Boolean)

    fun setSpeed(speed: Float)

    fun addToQueue(tracks: List<Track>, playNext: Boolean = false)

    fun removeFromQueue(index: Int)

    /** Appends songs Up next picked on its own, marked so they can be told from the listener's. */
    fun addSuggestions(tracks: List<Track>)

    /**
     * In one step: the suggested songs that have not played yet are taken out and [tracks] are
     * appended in their place. The listener's own songs, the current one and the played ones stay.
     */
    fun replaceSuggestions(tracks: List<Track>)

    fun moveQueueItem(from: Int, to: Int)

    fun clearQueue()

    /**
     * Ends the listening session outright: audio stops, the queue is emptied and forgotten, and the
     * session goes inactive so the notification and lock-screen controls disappear.
     *
     * Distinct from [pause], which keeps everything ready to resume, and from [clearQueue], which
     * only empties the list. This is the user saying they are done.
     */
    fun closePlayback()
}
