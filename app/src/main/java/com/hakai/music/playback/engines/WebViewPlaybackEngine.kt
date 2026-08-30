package com.hakai.music.playback.engines

import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.hakai.music.core.logging.HakaiLog
import com.hakai.music.core.logging.LogArea
import com.hakai.music.playback.bridge.BridgeCommand
import com.hakai.music.playback.bridge.BridgeEvent
import com.hakai.music.playback.bridge.BridgeState
import com.hakai.music.playback.bridge.YouTubeWebViewHost
import com.hakai.music.playback.toTrack
import kotlinx.coroutines.CoroutineScope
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

        return State.Builder()
            .setAvailableCommands(COMMANDS)
            .setPlaylist(playlist)
            .setCurrentMediaItemIndex(engineState.index)
            .setPlayWhenReady(engineState.playWhenReady, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setPlaybackState(engineState.playbackState)
            .setContentPositionMs(engineState.positionMs)
            .setPlaybackParameters(androidx.media3.common.PlaybackParameters(engineState.speed))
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

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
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
                engineState = engineState.copy(playbackState = Player.STATE_IDLE)
            }

            is BridgeEvent.Connected, is BridgeEvent.PlayerResponse -> return
        }
        invalidateState()
    }

    private fun currentVideoId(): String? =
        engineState.items.getOrNull(engineState.index)?.toTrack()?.id

    private fun loadCurrent(startPositionMs: Long): ListenableFuture<*> {
        val videoId = currentVideoId() ?: return Futures.immediateVoidFuture()
        scope.launch {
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
                        BridgeCommand.SetSpeed(host.currentSessionId, engineState.speed),
                    ),
                ),
            )
            preloadNext()
        }
        return Futures.immediateVoidFuture()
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
