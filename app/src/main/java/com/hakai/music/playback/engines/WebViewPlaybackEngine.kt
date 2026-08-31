package com.hakai.music.playback.engines

import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.hakai.music.core.logging.HakaiLog
import com.hakai.music.core.logging.LogArea
import com.hakai.music.core.logging.PlaybackTrace
import com.hakai.music.playback.bridge.BridgeCommand
import com.hakai.music.playback.bridge.BridgeEvent
import com.hakai.music.playback.bridge.BridgeState
import com.hakai.music.playback.bridge.YouTubeWebViewHost
import com.hakai.music.playback.toTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.launch
import android.os.Handler
import android.os.Looper

/**
 * Playback backend that drives the real YouTube player inside a headless WebView.
 *
 * It exists for the tracks ExoPlayer cannot play from a resolved URL. Because it is a
 * [SimpleBasePlayer], the media session, the notification and the UI treat it exactly like the
 * ExoPlayer path — the engine swap is invisible above this layer.
 *
 * The WebView surface is never attached to a window, so the user never sees it.
 */
@UnstableApi
class WebViewPlaybackEngine(
    private val host: YouTubeWebViewHost,
    private val scope: CoroutineScope,
    looper: Looper,
) : SimpleBasePlayer(looper) {

    private data class EngineState(
        val items: List<MediaItem> = emptyList(),
        val index: Int = 0,
        val playWhenReady: Boolean = false,
        val playbackState: Int = Player.STATE_IDLE,
        val positionMs: Long = 0L,
        val durationMs: Long = C_TIME_UNSET,
        val speed: Float = 1f,
        val repeatMode: Int = Player.REPEAT_MODE_OFF,
        val shuffleEnabled: Boolean = false,
        val playerError: PlaybackException? = null,
    )

    private var engineState = EngineState()

    /**
     * Bridge callbacks arrive on a WebView-owned thread. Collecting them on the player's own looper
     * is what makes it safe to mutate [engineState] and call `invalidateState` from the handler.
     */
    private val playbackDispatcher = Handler(looper).asCoroutineDispatcher("hakai-webview-engine")

    private val eventJob: Job = scope.launch(playbackDispatcher) {
        host.events.collect { event -> onBridgeEvent(event) }
    }

    override fun getState(): State {
        val playlist = engineState.items.mapIndexed { index, item ->
            MediaItemData.Builder(index.toLong())
                .setMediaItem(item)
                .setMediaMetadata(item.mediaMetadata)
                .setDurationUs(
                    if (index == engineState.index && engineState.durationMs > 0L) {
                        engineState.durationMs * 1000L
                    } else {
                        C_TIME_UNSET
                    },
                )
                .setIsSeekable(true)
                .setIsDynamic(false)
                .build()
        }

        // An empty playlist is only a legal state while idle or ended, and the page keeps reporting
        // for a moment after the queue is emptied. Deriving it here rather than trusting the last
        // event is what stops a late READY from throwing on a queue that no longer exists.
        val playbackState = if (playlist.isEmpty()) Player.STATE_IDLE else engineState.playbackState

        return State.Builder()
            .setAvailableCommands(COMMANDS)
            .setPlaylist(playlist)
            .setCurrentMediaItemIndex(if (playlist.isEmpty()) 0 else engineState.index)
            .setPlayWhenReady(
                engineState.playWhenReady && playlist.isNotEmpty(),
                Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST,
            )
            .setPlaybackState(playbackState)
            .setPlayerError(engineState.playerError)
            .setContentPositionMs(engineState.positionMs)
            .setPlaybackParameters(androidx.media3.common.PlaybackParameters(engineState.speed))
            .setRepeatMode(engineState.repeatMode)
            .setShuffleModeEnabled(engineState.shuffleEnabled)
            .build()
    }

    override fun handleSetMediaItems(
        mediaItems: MutableList<MediaItem>,
        startIndex: Int,
        startPositionMs: Long,
    ): ListenableFuture<*> {
        val index = if (startIndex == C_INDEX_UNSET) 0 else startIndex
        engineState = engineState.copy(
            items = mediaItems.toList(),
            index = index.coerceIn(0, maxOf(0, mediaItems.lastIndex)),
            positionMs = startPositionMs.coerceAtLeast(0L),
            playbackState = Player.STATE_BUFFERING,
            durationMs = C_TIME_UNSET,
        )
        return loadCurrent(startPositionMs)
    }

    /**
     * The other half of [Player.COMMAND_CHANGE_MEDIA_ITEMS]. Adding never disturbs what is
     * playing, so the only thing to keep straight is the current index when items land in front
     * of it.
     */
    override fun handleAddMediaItems(
        index: Int,
        mediaItems: MutableList<MediaItem>,
    ): ListenableFuture<*> {
        val at = index.coerceIn(0, engineState.items.size)
        val combined = engineState.items.toMutableList().apply { addAll(at, mediaItems) }.toList()
        val shifted = if (at <= engineState.index) engineState.index + mediaItems.size else engineState.index
        engineState = engineState.copy(items = combined, index = shifted)
        invalidateState()
        return Futures.immediateVoidFuture()
    }

    /**
     * Removing items is part of [Player.COMMAND_CHANGE_MEDIA_ITEMS], which this engine advertises.
     * Leaving it unimplemented meant [Player.clearMediaItems] — how the queue is emptied and how
     * closing playback ends the session — threw `Missing implementation to handle
     * COMMAND_CHANGE_MEDIA_ITEMS` and took the process with it whenever the WebView engine was the
     * active one.
     */
    override fun handleRemoveMediaItems(fromIndex: Int, toIndex: Int): ListenableFuture<*> {
        val remaining = engineState.items.toMutableList()
            .apply { subList(fromIndex, toIndex).clear() }
            .toList()
        if (remaining.isEmpty()) {
            engineState = EngineState(repeatMode = engineState.repeatMode, shuffleEnabled = engineState.shuffleEnabled)
            invalidateState()
            return send(BridgeCommand.Stop(host.currentSessionId))
        }
        // Removing what came before the current item shifts it; removing the item itself lands on
        // whatever moved into its place.
        val currentRemoved = engineState.index in fromIndex until toIndex
        val removedBefore = (fromIndex until toIndex).count { it < engineState.index }
        val next = (engineState.index - removedBefore).coerceIn(0, remaining.lastIndex)
        engineState = engineState.copy(items = remaining, index = next)
        if (!currentRemoved) {
            invalidateState()
            return Futures.immediateVoidFuture()
        }
        engineState = engineState.copy(
            positionMs = 0L,
            durationMs = C_TIME_UNSET,
            playbackState = Player.STATE_BUFFERING,
        )
        invalidateState()
        return loadCurrent(0L)
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        PlaybackTrace.log(PlaybackTrace.Stage.EXO_STATE, currentVideoId(), "webview setPlayWhenReady=$playWhenReady")
        engineState = engineState.copy(playWhenReady = playWhenReady)
        return send(BridgeCommand.SetPlayWhenReady(host.currentSessionId, playWhenReady))
    }

    override fun handleSeek(
        mediaItemIndex: Int,
        positionMs: Long,
        seekCommand: Int,
    ): ListenableFuture<*> {
        val targetIndex = mediaItemIndex.takeIf { it != C_INDEX_UNSET } ?: engineState.index
        val position = positionMs.coerceAtLeast(0L)
        return if (targetIndex != engineState.index) {
            engineState = engineState.copy(
                index = targetIndex,
                positionMs = position,
                playbackState = Player.STATE_BUFFERING,
                durationMs = C_TIME_UNSET,
            )
            loadCurrent(position)
        } else {
            engineState = engineState.copy(positionMs = position)
            send(BridgeCommand.SeekTo(host.currentSessionId, position / 1000.0))
        }
    }

    override fun handleSetRepeatMode(repeatMode: Int): ListenableFuture<*> {
        engineState = engineState.copy(repeatMode = repeatMode)
        return Futures.immediateVoidFuture()
    }

    override fun handleSetShuffleModeEnabled(shuffleModeEnabled: Boolean): ListenableFuture<*> {
        engineState = engineState.copy(shuffleEnabled = shuffleModeEnabled)
        return Futures.immediateVoidFuture()
    }

    override fun handleSetPlaybackParameters(
        playbackParameters: androidx.media3.common.PlaybackParameters,
    ): ListenableFuture<*> {
        engineState = engineState.copy(speed = playbackParameters.speed)
        return send(BridgeCommand.SetSpeed(host.currentSessionId, playbackParameters.speed))
    }

    override fun handleStop(): ListenableFuture<*> {
        engineState = engineState.copy(playbackState = Player.STATE_IDLE, playWhenReady = false)
        return send(BridgeCommand.Stop(host.currentSessionId))
    }

    override fun handlePrepare(): ListenableFuture<*> = loadCurrent(engineState.positionMs)

    override fun handleRelease(): ListenableFuture<*> {
        eventJob.cancel()
        scope.launch { host.release() }
        return Futures.immediateVoidFuture()
    }

    private fun onBridgeEvent(event: BridgeEvent) {
        when (event) {
            is BridgeEvent.Progress -> {
                if (event.videoId != null && event.videoId != currentVideoId()) return
                engineState = engineState.copy(
                    positionMs = event.positionMs,
                    durationMs = event.durationMs.takeIf { it > 0L } ?: engineState.durationMs,
                )
            }

            is BridgeEvent.StateChanged -> {
                PlaybackTrace.log(
                    PlaybackTrace.Stage.EXO_STATE,
                    event.videoId,
                    "webview state=${event.state} playing=${event.playing}",
                )
                if (event.state == BridgeState.ENDED) {
                    advanceAfterEnd()
                    return
                }
                engineState = engineState.copy(
                    playbackState = when (event.state) {
                        BridgeState.BUFFERING -> Player.STATE_BUFFERING
                        BridgeState.READY -> Player.STATE_READY
                        BridgeState.ENDED -> Player.STATE_ENDED
                        BridgeState.IDLE -> Player.STATE_IDLE
                    },
                    playWhenReady = event.playing || engineState.playWhenReady,
                )
            }

            is BridgeEvent.Failed -> {
                HakaiLog.warn(LogArea.WEBVIEW, "engine reported failure at ${event.where}")
                engineState = engineState.copy(
                    playbackState = Player.STATE_IDLE,
                    playWhenReady = false,
                    playerError = PlaybackException(
                        "page player failed at ${event.where}",
                        null,
                        PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
                    ),
                )
            }

            is BridgeEvent.Connected, is BridgeEvent.PlayerResponse -> return
        }
        invalidateState()
    }

    /**
     * Decides what plays next when the page reports the track finished.
     *
     * [SimpleBasePlayer] does not advance a playlist on its own — an ExoPlayer timeline does that
     * internally, and this engine has no timeline of its own. Without this the queue simply stopped
     * on the first track whenever the WebView engine was active, and repeat had nothing to repeat.
     */
    private fun advanceAfterEnd() {
        val lastIndex = engineState.items.lastIndex
        if (lastIndex < 0) return

        val next = when {
            engineState.repeatMode == Player.REPEAT_MODE_ONE -> engineState.index
            engineState.index < lastIndex -> engineState.index + 1
            engineState.repeatMode == Player.REPEAT_MODE_ALL -> 0
            else -> null
        }

        if (next == null) {
            engineState = engineState.copy(playbackState = Player.STATE_ENDED)
            invalidateState()
            return
        }

        PlaybackTrace.log(
            PlaybackTrace.Stage.EXO_STATE,
            currentVideoId(),
            "webview advance from=${engineState.index} to=$next repeat=${engineState.repeatMode}",
        )
        engineState = engineState.copy(
            index = next,
            positionMs = 0L,
            durationMs = C_TIME_UNSET,
            playbackState = Player.STATE_BUFFERING,
            // Reaching the end of a track is not a reason to stop wanting audio.
            playWhenReady = true,
        )
        invalidateState()
        loadCurrent(0L)
    }

    private fun currentVideoId(): String? =
        engineState.items.getOrNull(engineState.index)?.toTrack()?.id

    private fun loadCurrent(startPositionMs: Long): ListenableFuture<*> {
        val videoId = currentVideoId()
        PlaybackTrace.log(
            PlaybackTrace.Stage.EXO_STATE,
            videoId,
            "webview loadCurrent start=$startPositionMs playWhenReady=${engineState.playWhenReady} " +
                "items=${engineState.items.size}",
        )
        if (videoId == null) return Futures.immediateVoidFuture()
        // A new attempt clears the last one's verdict; leaving it set would keep the player in a
        // failed state it has already moved on from.
        if (engineState.playerError != null) {
            engineState = engineState.copy(playerError = null)
            invalidateState()
        }
        scope.launch {
            try {
                startAndLoad(videoId, startPositionMs)
            } catch (cancellation: CancellationException) {
                // A timeout waiting for the bridge arrives as a cancellation, and swallowing it is
                // what left the player sitting silently in BUFFERING with nothing on its way.
                reportLoadFailure(videoId, cancellation)
            } catch (failure: Exception) {
                reportLoadFailure(videoId, failure)
            }
        }
        return Futures.immediateVoidFuture()
    }

    private suspend fun startAndLoad(videoId: String, startPositionMs: Long) {
            host.ensureStarted(videoId)
            host.send(
                BridgeCommand.Batch(
                    sessionId = host.currentSessionId,
                    actions = listOf(
                        BridgeCommand.Load(
                            sessionId = host.currentSessionId,
                            videoId = videoId,
                            startSeconds = startPositionMs / 1000.0,
                            playWhenReady = engineState.playWhenReady,
                        ),
                        // The resolver mutes the page to harvest metadata silently; playing through
                        // the same page has to undo that or the fallback engine is silent too.
                        BridgeCommand.SetVolume(host.currentSessionId, 1f),
                        BridgeCommand.SetSpeed(host.currentSessionId, engineState.speed),
                    ),
                ),
            )
            preloadNext()
    }

    /**
     * Turns a load that never happened into a real player error.
     *
     * This engine is the last resort: there is nothing further to fall back to, so the only useful
     * thing left is to say so. Reporting it is what lets the UI show a failure instead of a
     * spinner that never resolves.
     */
    private fun reportLoadFailure(videoId: String, cause: Throwable) {
        PlaybackTrace.warn(PlaybackTrace.Stage.RESOLVE_FAILED, videoId, "webview load failed", cause)
        engineState = engineState.copy(
            playbackState = Player.STATE_IDLE,
            playWhenReady = false,
            playerError = PlaybackException(
                "WebView engine could not start playback",
                cause,
                PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
            ),
        )
        invalidateState()
    }

    /** Warming the next item is what keeps a skip from paying the full page-load cost again. */
    private suspend fun preloadNext() {
        val next = engineState.items.getOrNull(engineState.index + 1)?.toTrack()?.id ?: return
        host.send(BridgeCommand.Preload(host.currentSessionId, next))
    }

    private fun send(command: BridgeCommand): ListenableFuture<*> {
        scope.launch { host.send(command) }
        return Futures.immediateVoidFuture()
    }

    private companion object {
        const val C_TIME_UNSET = androidx.media3.common.C.TIME_UNSET
        const val C_INDEX_UNSET = androidx.media3.common.C.INDEX_UNSET

        val COMMANDS: Player.Commands = Player.Commands.Builder()
            .addAll(
                Player.COMMAND_PLAY_PAUSE,
                Player.COMMAND_PREPARE,
                Player.COMMAND_STOP,
                Player.COMMAND_SEEK_TO_DEFAULT_POSITION,
                Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
                Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
                Player.COMMAND_SEEK_TO_MEDIA_ITEM,
                Player.COMMAND_SET_SPEED_AND_PITCH,
                Player.COMMAND_SET_REPEAT_MODE,
                Player.COMMAND_SET_SHUFFLE_MODE,
                Player.COMMAND_GET_CURRENT_MEDIA_ITEM,
                Player.COMMAND_GET_TIMELINE,
                Player.COMMAND_GET_METADATA,
                Player.COMMAND_CHANGE_MEDIA_ITEMS,
                Player.COMMAND_SET_MEDIA_ITEM,
                Player.COMMAND_RELEASE,
            )
            .build()
    }
}
