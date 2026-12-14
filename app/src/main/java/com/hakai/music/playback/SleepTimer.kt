package com.hakai.music.playback

import com.hakai.music.core.util.Clock
import com.hakai.music.di.ApplicationScope
import com.hakai.music.domain.repository.PlaybackController
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** What the sleep timer is set to, if anything. */
sealed interface SleepTimerState {
    data object Off : SleepTimerState

    /** Pauses at [endsAtMillis], wall clock. */
    data class At(val endsAtMillis: Long) : SleepTimerState

    /** Pauses when the song that was playing when it was set comes to an end. */
    data class EndOfSong(val trackId: String) : SleepTimerState
}

/**
 * Pauses playback after a while, for falling asleep to music. It only pauses: the queue, the
 * position and the notification stay, so the morning picks up where the night left off.
 */
@Singleton
class SleepTimer @Inject constructor(
    private val playbackController: PlaybackController,
    private val clock: Clock,
    @param:ApplicationScope private val scope: CoroutineScope,
) {

    private val _state = MutableStateFlow<SleepTimerState>(SleepTimerState.Off)
    val state: StateFlow<SleepTimerState> = _state.asStateFlow()

    private var job: Job? = null

    fun startMinutes(minutes: Int) {
        val endsAt = clock.nowMillis() + minutes * MILLIS_PER_MINUTE
        arm(SleepTimerState.At(endsAt)) {
            delay(endsAt - clock.nowMillis())
            playbackController.pause()
        }
    }

    /** Pauses when the current song ends, instead of starting the next one. */
    fun startEndOfSong() {
        val current = playbackController.queue.value.currentItem?.track?.id ?: return
        arm(SleepTimerState.EndOfSong(current)) {
            playbackController.queue.map { it.currentItem?.track?.id }.first { it != current }
            // The next song has just begun: stop it at its first second rather than let it play.
            playbackController.pause()
            playbackController.seekTo(0L)
        }
    }

    fun cancel() {
        job?.cancel()
        job = null
        _state.value = SleepTimerState.Off
    }

    private fun arm(state: SleepTimerState, block: suspend () -> Unit) {
        job?.cancel()
        _state.value = state
        job = scope.launch {
            block()
            _state.value = SleepTimerState.Off
        }
    }

    private companion object {
        const val MILLIS_PER_MINUTE = 60_000L
    }
}
