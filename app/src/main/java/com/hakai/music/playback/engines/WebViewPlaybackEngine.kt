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
import com.hakai.music.playback.loudness.TrackLoudness
import com.hakai.music.playback.toTrack
import com.hakai.music.source.youtube.PlayerResponseParser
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
    /**
     * Asked before the engine moves on to another item. Returning true means the caller takes that
     * item elsewhere (back to ExoPlayer) and the page must not load it — loading it here as well
     * would play the next song twice.
     */
    private val handOff: (index: Int) -> Boolean = { false },
    /**
     * Told when the page cannot play the current item. Returning true means the caller is taking
     * the item back, so the failure is not published and the wish to play survives.
     */
    private val onPageFailed: (positionMs: Long) -> Boolean = { false },
) : SimpleBasePlayer(looper) {

    private data class EngineState(
        val items: List<MediaItem> = emptyList(),
        val index: Int = 0,
        val playWhenReady: Boolean = false,
        val playbackState: Int = Player.STATE_IDLE,
        val positionMs: Long = 0L,
        val durationMs: Long = C_TIME_UNSET,
        val speed: Float = 1f,
        val volume: Float = 1f,
        val repeatMode: Int = Player.REPEAT_MODE_OFF,
        val shuffleEnabled: Boolean = false,
        /**
         * Item indices in the order shuffle will play them, current item first. Null when shuffle
         * is off — which is what restores the queue's own order, rather than the list being
         * rearranged and having to be put back.
         */
        val shuffleOrder: List<Int>? = null,
        val playerError: PlaybackException? = null,
        /** The page's own verdict that it is playing (state 1), not merely loaded or paused. */
        val pagePlaying: Boolean = false,
    )

    private var engineState = EngineState()

    /** Reset on every load: see [reassertPlaybackIntent]. */
    private var reassertCount = 0

    /**
     * Set once [handOff] has taken the queue elsewhere. Until the caller stops this engine, nothing
     * may reach the page: a prepare or play arriving in between would start the watch page under
     * the song ExoPlayer is about to play.
     */
    private var handedOff = false

    /** When the page last stopped playing while playback was wanted, or 0. See [watchForStall]. */
    private var stalledSinceMs = 0L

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
        // Media3 only allows an error while idle. The page keeps reporting after a failure, and a
        // late READY on top of an error crashed the whole app.
        val reported = if (playlist.isEmpty() || engineState.playerError != null) {
            Player.STATE_IDLE
        } else {
            engineState.playbackState
        }
        // Ready-and-wanted but not actually playing is a page that is still starting, paused by
        // something else, or stuck. Calling that READY made the session run the clock forward on
        // its own, so the bar moved over silence. It is BUFFERING until the page says otherwise.
        val playbackState =
            if (reported == Player.STATE_READY && engineState.playWhenReady && !engineState.pagePlaying) {
                Player.STATE_BUFFERING
            } else {
                reported
            }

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
            .setVolume(engineState.volume)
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
        engineState = engineState.copy(shuffleOrder = if (engineState.shuffleEnabled) shuffledOrder() else null)
        // A new queue chosen while this engine is the active one (a song tapped in the app) gets
        // the cheaper engine first, like any other new item.
        if (offerHandOff(engineState.index)) return Futures.immediateVoidFuture()
        return loadCurrent(startPositionMs)
    }

    private fun offerHandOff(index: Int): Boolean {
        if (handedOff) return true
        if (!handOff(index)) return false
        handedOff = true
        return true
    }

    /** Only while playback is wanted: a page failing on a paused song has interrupted nothing. */
    private fun offerBack(): Boolean {
        if (handedOff) return true
        if (!engineState.playWhenReady || !onPageFailed(engineState.positionMs)) return false
        handedOff = true
        return true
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
        engineState = engineState.copy(shuffleOrder = if (engineState.shuffleEnabled) shuffledOrder() else null)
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
            host.playingThroughPage = false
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
        engineState = engineState.copy(shuffleOrder = if (engineState.shuffleEnabled) shuffledOrder() else null)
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
        if (handedOff) return Futures.immediateVoidFuture()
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
                pagePlaying = false,
            )
            if (offerHandOff(targetIndex)) return Futures.immediateVoidFuture()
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

    /**
     * Shuffle was recorded here and then ignored: [advanceAfterEnd] walked the list in order, so on
     * the engine that actually plays YouTube the shuffle button did nothing at the end of a track.
     *
     * The order is a permutation held beside the playlist rather than a rearrangement of it, so
     * turning shuffle off restores the queue the user built without anything having to be undone.
     */
    override fun handleSetShuffleModeEnabled(shuffleModeEnabled: Boolean): ListenableFuture<*> {
        engineState = engineState.copy(
            shuffleEnabled = shuffleModeEnabled,
            shuffleOrder = if (shuffleModeEnabled) shuffledOrder() else null,
        )
        return Futures.immediateVoidFuture()
    }

    /** The item playing keeps its place; everything else is drawn at random behind it. */
    private fun shuffledOrder(): List<Int>? {
        if (engineState.items.isEmpty()) return null
        val rest = engineState.items.indices.filter { it != engineState.index }.shuffled()
        return listOf(engineState.index) + rest
    }

    override fun handleSetPlaybackParameters(
        playbackParameters: androidx.media3.common.PlaybackParameters,
    ): ListenableFuture<*> {
        engineState = engineState.copy(speed = playbackParameters.speed)
        return send(BridgeCommand.SetSpeed(host.currentSessionId, playbackParameters.speed))
    }

    /**
     * The page can change its own volume, so this engine can duck and can carry a per-track
     * loudness gain like the ExoPlayer path does. Without it the session reported no
     * [Player.COMMAND_SET_VOLUME], and every caller that respects that command — the focus
     * controller's ducking, the loudness normaliser — silently skipped the engine that actually
     * plays YouTube here.
     */
    override fun handleSetVolume(volume: Float): ListenableFuture<*> {
        val clamped = volume.coerceIn(0f, 1f)
        engineState = engineState.copy(volume = clamped)
        return send(BridgeCommand.SetVolume(host.currentSessionId, clamped))
    }

    override fun handleStop(): ListenableFuture<*> {
        handedOff = false
        host.playingThroughPage = false
        stalledSinceMs = 0L
        engineState = engineState.copy(playbackState = Player.STATE_IDLE, playWhenReady = false, pagePlaying = false)
        return send(BridgeCommand.Stop(host.currentSessionId))
    }

    override fun handlePrepare(): ListenableFuture<*> = loadCurrent(engineState.positionMs)

    override fun handleRelease(): ListenableFuture<*> {
        host.playingThroughPage = false
        eventJob.cancel()
        scope.launch { host.release() }
        return Futures.immediateVoidFuture()
    }

    private fun onBridgeEvent(event: BridgeEvent) {
        when (event) {
            is BridgeEvent.Progress -> {
                if (event.videoId != null && event.videoId != currentVideoId()) {
                    // The page is on some other video: whatever it is doing, it is not this song.
                    engineState = engineState.copy(pagePlaying = false)
                    watchForStall()
                    return
                }
                if (event.playing && event.muted && engineState.volume > 0f) {
                    PlaybackTrace.warn(PlaybackTrace.Stage.EXO_STATE, event.videoId, "webview page playing muted")
                }
                engineState = engineState.copy(
                    positionMs = event.positionMs,
                    durationMs = event.durationMs.takeIf { it > 0L } ?: engineState.durationMs,
                    pagePlaying = event.playing,
                )
                if (watchForStall()) return
            }

            is BridgeEvent.StateChanged -> {
                PlaybackTrace.log(
                    PlaybackTrace.Stage.EXO_STATE,
                    event.videoId,
                    "webview state=${event.state} playing=${event.playing}",
                )
                // A late report about the previous video must not end or start this one.
                if (event.videoId != null && event.videoId != currentVideoId()) return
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
                    pagePlaying = event.playing,
                    // The page playing after all is the failure resolving itself.
                    playerError = if (event.playing) null else engineState.playerError,
                )
                if (!event.playing) reassertPlaybackIntent(event.state)
            }

            is BridgeEvent.Failed -> {
                HakaiLog.warn(LogArea.WEBVIEW, "engine reported failure at ${event.where}")
                if (offerBack()) return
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

            is BridgeEvent.PlayerResponse -> {
                // The page is the authority on what it is about to play, and it reports before the
                // first frame of audio — early enough for the normaliser to have a gain ready.
                TrackLoudness.record(event.videoId, PlayerResponseParser.loudnessDb(event.payload))
                return
            }

            is BridgeEvent.Connected -> {
                // A fresh bridge starts the page muted. If this engine is the one playing, its
                // level has to be said again or the song carries on in silence.
                if (host.playingThroughPage && engineState.items.isNotEmpty()) {
                    send(
                        BridgeCommand.Batch(
                            sessionId = host.currentSessionId,
                            actions = listOf(
                                BridgeCommand.SetVolume(host.currentSessionId, engineState.volume),
                                BridgeCommand.SetPlayWhenReady(host.currentSessionId, engineState.playWhenReady),
                            ),
                        ),
                    )
                }
                return
            }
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

        val from = engineState.index
        val next = when {
            engineState.repeatMode == Player.REPEAT_MODE_ONE -> engineState.index
            else -> followingIndex(lastIndex)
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
            pagePlaying = false,
        )
        invalidateState()
        // Repeat-one stays here: this very track already failed on ExoPlayer once.
        if (next != from && offerHandOff(next)) return
        loadCurrent(0L)
    }

    /**
     * The item after the current one, in list order or in the shuffle order, or null at the end of
     * a queue that is not repeating.
     */
    private fun followingIndex(lastIndex: Int): Int? {
        val order = engineState.shuffleOrder?.takeIf { it.size == engineState.items.size }
            ?: (0..lastIndex).toList()
        val position = order.indexOf(engineState.index)
        if (position < 0) return engineState.index.takeIf { it < lastIndex }?.plus(1)
        return when {
            position < order.lastIndex -> order[position + 1]
            engineState.repeatMode == Player.REPEAT_MODE_ALL -> order.first()
            else -> null
        }
    }

    /**
     * Puts the page back to playing when something outside this app stopped it.
     *
     * The page runs inside a WebView, and Chromium applies its own audio-focus policy to the video
     * element: another app taking focus pauses it, whatever this app's focus policy says. Every
     * pause that comes from inside HakaiMusic — the user, the notification, the focus controller
     * during a call — goes through `handleSetPlayWhenReady` first and clears the intent, so a page
     * that reports paused while the intent still stands was paused by something else.
     *
     * Bounded per load, so a page that genuinely refuses to play is not argued with forever.
     */
    private fun reassertPlaybackIntent(state: BridgeState) {
        if (!engineState.playWhenReady || state == BridgeState.IDLE) return
        if (reassertCount >= MAX_REASSERTS_PER_LOAD) return
        reassertCount += 1
        PlaybackTrace.log(
            PlaybackTrace.Stage.EXO_STATE,
            currentVideoId(),
            "webview reasserting play after external pause (attempt $reassertCount)",
        )
        send(BridgeCommand.SetPlayWhenReady(host.currentSessionId, true))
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
        if (videoId == null || handedOff) return Futures.immediateVoidFuture()
        reassertCount = 0
        stalledSinceMs = 0L
        // A new attempt clears the last one's verdict; leaving it set would keep the player in a
        // failed state it has already moved on from.
        if (engineState.playerError != null) {
            engineState = engineState.copy(playerError = null)
            invalidateState()
        }
        // On the player's own thread: a page that fails to load is reported to the player from here,
        // and the player throws, taking the app with it, when touched from any other.
        scope.launch(playbackDispatcher) {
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
            host.playingThroughPage = true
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
                        // the same page has to undo that or the fallback engine is silent too. The
                        // level restored is this engine's own, so a duck or a loudness gain that
                        // was already in force survives the load.
                        BridgeCommand.SetVolume(host.currentSessionId, engineState.volume),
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
        host.playingThroughPage = false
        if (offerBack()) return
        engineState = engineState.copy(
            playbackState = Player.STATE_IDLE,
            playWhenReady = false,
            pagePlaying = false,
            playerError = PlaybackException(
                "WebView engine could not start playback",
                cause,
                PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
            ),
        )
        invalidateState()
    }

    /**
     * Turns a page that will not play into an error instead of an endless spinner.
     *
     * Playback is wanted, the page is not playing, and it has stayed that way for a long time:
     * nothing more is coming. Returns true when it gave up, having already published the error.
     */
    private fun watchForStall(): Boolean {
        if (!engineState.playWhenReady || engineState.pagePlaying || engineState.items.isEmpty() ||
            engineState.playerError != null
        ) {
            stalledSinceMs = 0L
            return false
        }
        val now = android.os.SystemClock.elapsedRealtime()
        if (stalledSinceMs == 0L) {
            stalledSinceMs = now
            return false
        }
        if (now - stalledSinceMs < STALL_LIMIT_MS) return false
        stalledSinceMs = 0L
        PlaybackTrace.warn(PlaybackTrace.Stage.RESOLVE_FAILED, currentVideoId(), "webview page never started playing")
        host.playingThroughPage = false
        if (offerBack()) return true
        engineState = engineState.copy(
            playbackState = Player.STATE_IDLE,
            playWhenReady = false,
            playerError = PlaybackException(
                "page did not start playing",
                com.hakai.music.core.error.AppException(com.hakai.music.core.error.AppError.PlaybackUnavailable),
                PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
            ),
        )
        send(BridgeCommand.SetPlayWhenReady(host.currentSessionId, false))
        invalidateState()
        return true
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
        /** Enough to survive a transient interruption, few enough to give up on a page that won't. */
        const val MAX_REASSERTS_PER_LOAD = 3

        /** Long enough for a slow page on a weak connection, short of feeling broken. */
        const val STALL_LIMIT_MS = 30_000L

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
                // The "restart, then go back" forms. Without them Player.seekToPrevious() was not
                // permitted on this engine and the previous button had to jump unconditionally.
                Player.COMMAND_SEEK_TO_NEXT,
                Player.COMMAND_SEEK_TO_PREVIOUS,
                Player.COMMAND_SET_VOLUME,
                Player.COMMAND_GET_VOLUME,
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
