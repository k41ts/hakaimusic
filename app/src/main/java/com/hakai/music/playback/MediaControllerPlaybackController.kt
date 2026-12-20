package com.hakai.music.playback

import android.content.ComponentName
import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.hakai.music.core.error.AppError
import com.hakai.music.core.error.AppException
import com.hakai.music.core.logging.HakaiLog
import com.hakai.music.core.logging.LogArea
import com.hakai.music.core.util.Clock
import com.hakai.music.data.sync.CloudSyncScheduler
import com.hakai.music.di.ApplicationScope
import com.hakai.music.di.MainDispatcher
import com.hakai.music.domain.model.ListeningEvent
import com.hakai.music.domain.model.PlaybackEngineId
import com.hakai.music.domain.model.PlaybackState
import com.hakai.music.domain.model.PlaybackStatus
import com.hakai.music.domain.model.QueueItem
import com.hakai.music.domain.model.QueueSnapshot
import com.hakai.music.domain.model.RepeatMode
import com.hakai.music.domain.model.Track
import com.hakai.music.domain.repository.LibraryRepository
import com.hakai.music.domain.repository.PlaybackController
import com.hakai.music.playback.service.PlaybackService
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The app-side face of playback. Connects to [PlaybackService] over a [MediaController] and mirrors
 * the session into flows, so the UI never holds a player and survives Activity recreation.
 */
@UnstableApi
@Singleton
class MediaControllerPlaybackController @Inject constructor(
    @param:ApplicationContext private val context: Context,
    @param:ApplicationScope private val scope: CoroutineScope,
    @param:MainDispatcher private val mainDispatcher: CoroutineDispatcher,
    private val libraryRepository: LibraryRepository,
    private val clock: Clock,
    private val syncScheduler: CloudSyncScheduler,
) : PlaybackController {

    private val _state = MutableStateFlow(PlaybackState.IDLE)
    override val state: StateFlow<PlaybackState> = _state.asStateFlow()

    private val _queue = MutableStateFlow(QueueSnapshot.EMPTY)
    override val queue: StateFlow<QueueSnapshot> = _queue.asStateFlow()

    private val connectLock = Mutex()
    private var controller: MediaController? = null
    private var progressJob: Job? = null
    private var lastRecordedTrackId: String? = null
    private var listening: Listening? = null

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            publish(player)
        }

        override fun onPlayerError(error: PlaybackException) {
            HakaiLog.warn(LogArea.PLAYER, "player error ${error.errorCodeName}")
            _state.value = _state.value.copy(
                status = PlaybackStatus.FAILED,
                error = error.toPlaybackAppError(),
            )
        }
    }

    /**
     * The code first: it survives the trip from the service to this controller, while the cause
     * may arrive stripped down. It is what tells "your connection" apart from "YouTube said no".
     */
    private fun PlaybackException.toPlaybackAppError(): AppError = when (errorCode) {
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
        PlaybackException.ERROR_CODE_TIMEOUT -> AppError.Timeout
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED -> AppError.NetworkUnavailable
        // Any other code is the source, not the connection: a 403 is an IOException too, and
        // calling it "no internet" is exactly the confusion this is here to end.
        else -> generateSequence(cause) { it.cause }.take(6)
            .firstNotNullOfOrNull { (it as? AppException)?.error }
            ?: AppError.PlaybackUnavailable
    }

    override fun playNow(tracks: List<Track>, startIndex: Int, asSuggestions: Boolean) {
        if (tracks.isEmpty()) return
        withController { player ->
            val items = tracks.mapIndexed { index, track ->
                track.toMediaItem(suggested = asSuggestions && index != startIndex)
            }
            player.setMediaItems(items, startIndex, 0L)
            player.prepare()
            player.play()
        }
    }

    override fun togglePlayPause() = withController { player ->
        if (player.isPlaying) player.pause() else player.play()
    }

    override fun play() = withController { it.play() }

    override fun pause() = withController { it.pause() }

    override fun skipToNext() = withController { it.seekToNextMediaItem(); it.retryIfFailed() }

    /**
     * `seekToPrevious`, not `seekToPreviousMediaItem`: past the player's
     * `maxSeekToPreviousPositionMs` this restarts the current track instead of jumping, which is
     * what pressing back a few seconds into a song is asking for.
     */
    override fun skipToPrevious() = withController { it.seekToPrevious(); it.retryIfFailed() }

    override fun skipToQueueIndex(index: Int) = withController { player ->
        if (index in 0 until player.mediaItemCount) {
            player.seekTo(index, 0L)
            player.retryIfFailed()
        }
    }

    /**
     * A failed player stays failed through a skip: the next song was selected and then never
     * tried, which looked like the app ignoring the button. Choosing another song is a retry.
     */
    private fun Player.retryIfFailed() {
        if (playerError != null) prepare()
    }

    override fun seekTo(positionMs: Long) = withController { it.seekTo(positionMs.coerceAtLeast(0L)) }

    override fun setRepeatMode(mode: RepeatMode) = withController { player ->
        player.repeatMode = when (mode) {
            RepeatMode.OFF -> Player.REPEAT_MODE_OFF
            RepeatMode.ONE -> Player.REPEAT_MODE_ONE
            RepeatMode.ALL -> Player.REPEAT_MODE_ALL
        }
    }

    override fun setShuffleEnabled(enabled: Boolean) = withController {
        it.shuffleModeEnabled = enabled
    }

    override fun setSpeed(speed: Float) = withController {
        it.setPlaybackSpeed(speed.coerceIn(MIN_SPEED, MAX_SPEED))
    }

    override fun addToQueue(tracks: List<Track>, playNext: Boolean) = withController { player ->
        val items = tracks.map { it.toMediaItem() }
        if (playNext && player.mediaItemCount > 0) {
            player.addMediaItems(player.currentMediaItemIndex + 1, items)
        } else {
            player.addMediaItems(items)
        }
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
    }

    override fun removeFromQueue(index: Int) = withController { player ->
        if (index in 0 until player.mediaItemCount) player.removeMediaItem(index)
    }

    override fun addSuggestions(tracks: List<Track>) = withController { player ->
        player.addMediaItems(tracks.map { it.toMediaItem(suggested = true) })
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
    }

    override fun replaceSuggestions(tracks: List<Track>) = withController { player ->
        // From the end backwards, so the indexes still to visit do not move under the loop.
        for (index in player.mediaItemCount - 1 downTo player.currentMediaItemIndex + 1) {
            if (player.getMediaItemAt(index).isSuggested) player.removeMediaItem(index)
        }
        if (tracks.isNotEmpty()) player.addMediaItems(tracks.map { it.toMediaItem(suggested = true) })
        if (player.playbackState == Player.STATE_IDLE && player.mediaItemCount > 0) player.prepare()
    }

    override fun moveQueueItem(from: Int, to: Int) = withController { player ->
        val count = player.mediaItemCount
        if (from in 0 until count && to in 0 until count) player.moveMediaItem(from, to)
    }

    override fun clearQueue() = withController { it.clearMediaItems() }

    override fun closePlayback() {
        // Closed out before the player forgets what was playing, or the time already listened to
        // would be lost with it.
        flushListening()
        lastRecordedTrackId = null
        withController { player ->
            // In this order: PlaybackSessionCallback takes a stop with songs still queued for one
            // from outside the app, and closes playback itself.
            player.clearMediaItems()
            player.stop()
        }
        // The saved queue is what `restoreQueueIfEmpty` replays on the next launch. Leaving it
        // behind would resurrect the session the user just closed.
        scope.launch { libraryRepository.saveQueue(QueueSnapshot.EMPTY) }
    }

    private fun withController(block: (MediaController) -> Unit) {
        scope.launch {
            val player = connect() ?: return@launch
            withContext(mainDispatcher) { block(player) }
        }
    }

    private suspend fun connect(): MediaController? = connectLock.withLock {
        controller?.let { return it }
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val connected = runCatching {
            withContext(mainDispatcher) {
                MediaController.Builder(context, token).buildAsync().await()
            }
        }.onFailure {
            HakaiLog.error(LogArea.PLAYER, "media controller connection failed", it)
        }.getOrNull() ?: return null

        withContext(mainDispatcher) {
            connected.addListener(listener)
            publish(connected)
        }
        controller = connected
        startProgressTicker()
        restoreQueueIfEmpty(connected)
        connected
    }

    /**
     * The session only reports position on events, so a ticker is what keeps the seek bar moving.
     * It runs only while something is actually playing.
     */
    private fun startProgressTicker() {
        progressJob?.cancel()
        progressJob = scope.launch {
            while (isActive) {
                val player = controller
                if (player != null) {
                    withContext(mainDispatcher) {
                        if (player.isPlaying) publishProgress(player)
                    }
                }
                delay(PROGRESS_INTERVAL_MS)
            }
        }
    }

    private suspend fun restoreQueueIfEmpty(player: MediaController) {
        val hasItems = withContext(mainDispatcher) { player.mediaItemCount > 0 }
        if (hasItems) return
        val saved = libraryRepository.loadQueue()
        if (saved.items.isEmpty()) return
        withContext(mainDispatcher) {
            player.setMediaItems(
                saved.items.map { it.track.toMediaItem(suggested = it.suggested) },
                saved.currentIndex.coerceAtLeast(0),
                saved.positionMs,
            )
            player.repeatMode = when (saved.repeatMode) {
                RepeatMode.OFF -> Player.REPEAT_MODE_OFF
                RepeatMode.ONE -> Player.REPEAT_MODE_ONE
                RepeatMode.ALL -> Player.REPEAT_MODE_ALL
            }
            player.shuffleModeEnabled = saved.shuffleEnabled
            player.prepare()
        }
    }

    /**
     * The twice-a-second update, kept to the two numbers that actually moved.
     *
     * [publish] rebuilds the queue snapshot, converting every media item in the queue back into a
     * [Track] — on the main thread, at tick rate, however long the queue is. Nothing about the
     * queue changes between ticks, so the full rebuild was pure jank that grew with queue length.
     */
    private fun publishProgress(player: Player) {
        val position = player.currentPosition.coerceAtLeast(0L)
        _queue.value = _queue.value.copy(positionMs = position)
        _state.value = _state.value.copy(
            positionMs = position,
            bufferedPositionMs = player.bufferedPosition.coerceAtLeast(0L),
        )
    }

    private fun publish(player: Player) {
        val items = (0 until player.mediaItemCount).map { index ->
            val item = player.getMediaItemAt(index)
            QueueItem(uid = index.toLong(), track = item.toTrack(), suggested = item.isSuggested)
        }
        val repeatMode = when (player.repeatMode) {
            Player.REPEAT_MODE_ONE -> RepeatMode.ONE
            Player.REPEAT_MODE_ALL -> RepeatMode.ALL
            else -> RepeatMode.OFF
        }
        val snapshot = QueueSnapshot(
            items = items,
            currentIndex = player.currentMediaItemIndex.takeIf { items.isNotEmpty() } ?: -1,
            positionMs = player.currentPosition.coerceAtLeast(0L),
            repeatMode = repeatMode,
            shuffleEnabled = player.shuffleModeEnabled,
        )
        _queue.value = snapshot

        val track = snapshot.currentItem?.track
        // Read from the player, not left to onPlayerError: every event batch ends here, so an
        // error set only in that callback was wiped by the publish that followed it, and the
        // screen went back to a bare play button or spinner with no reason given.
        val failure = player.playerError
        _state.value = PlaybackState(
            track = track,
            isPlaying = player.isPlaying,
            status = when {
                failure != null -> PlaybackStatus.FAILED
                else -> when (player.playbackState) {
                Player.STATE_BUFFERING -> PlaybackStatus.BUFFERING
                Player.STATE_READY -> PlaybackStatus.READY
                Player.STATE_ENDED -> PlaybackStatus.ENDED
                else -> PlaybackStatus.IDLE
                }
            },
            positionMs = snapshot.positionMs,
            durationMs = player.duration.takeIf { it > 0L } ?: track?.durationMs ?: 0L,
            bufferedPositionMs = player.bufferedPosition.coerceAtLeast(0L),
            speed = player.playbackParameters.speed,
            repeatMode = repeatMode,
            shuffleEnabled = player.shuffleModeEnabled,
            engine = PlaybackEngineId.EXOPLAYER,
            error = failure?.toPlaybackAppError(),
        )

        persistOnTransition(track, snapshot)
        accumulateListening(track, player)
    }

    /**
     * Turns the stream of player states into discrete listening events.
     *
     * Wall-clock accumulation while [Player.isPlaying], rather than the final playback position:
     * position is reset by a seek and by repeat-one, and a paused track sitting at 3:00 was not
     * listened to for three minutes. The event is closed out when the track changes or ends, which
     * is also what makes each repeat-one pass count once.
     */
    private fun accumulateListening(track: Track?, player: Player) {
        val now = clock.nowMillis()
        val current = listening
        if (track == null || current?.trackId != track.id) {
            flushListening()
            listening = track?.let { Listening(trackId = it.id, startedAt = now, lastTick = now) }
            return
        }
        // Charged against the state we last saw, not the current one: the gap that ends a pause
        // arrives as a single event, and billing it as playback would count the pause as listening.
        if (current.wasPlaying) current.playedMs += (now - current.lastTick).coerceAtLeast(0L)
        current.wasPlaying = player.isPlaying
        current.lastTick = now
        if (player.playbackState == Player.STATE_ENDED) {
            current.completed = true
            flushListening()
        }
    }

    private fun flushListening() {
        val finished = listening ?: return
        listening = null
        if (finished.playedMs <= 0L) return
        val event = ListeningEvent(
            trackId = finished.trackId,
            startedAtMillis = finished.startedAt,
            playDurationMs = finished.playedMs,
            completed = finished.completed,
        )
        scope.launch {
            libraryRepository.recordListeningEvent(event)
            // So the web and other phones see this play soon, not at the next app start.
            syncScheduler.syncSoon()
        }
    }

    private class Listening(
        val trackId: String,
        val startedAt: Long,
        var lastTick: Long,
        var playedMs: Long = 0L,
        var wasPlaying: Boolean = false,
        var completed: Boolean = false,
    )

    /**
     * Persisting on transitions rather than on every progress tick: a tick-rate write would hammer
     * the database for no benefit, and the position is only worth a few seconds of accuracy.
     */
    private fun persistOnTransition(track: Track?, snapshot: QueueSnapshot) {
        if (track == null || track.id == lastRecordedTrackId) return
        lastRecordedTrackId = track.id
        scope.launch {
            libraryRepository.recordPlayback(track, clock.nowMillis())
            libraryRepository.saveQueue(snapshot)
        }
    }

    private companion object {
        const val PROGRESS_INTERVAL_MS = 500L
        const val MIN_SPEED = 0.25f
        const val MAX_SPEED = 2.0f
    }
}
