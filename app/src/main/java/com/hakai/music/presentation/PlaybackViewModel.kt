package com.hakai.music.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hakai.music.domain.model.PlaybackState
import com.hakai.music.domain.model.QueueSnapshot
import com.hakai.music.domain.model.RepeatMode
import com.hakai.music.domain.model.Track
import com.hakai.music.core.util.Clock
import com.hakai.music.domain.repository.CatalogRepository
import com.hakai.music.domain.repository.LibraryRepository
import com.hakai.music.domain.repository.PlaybackController
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Shared playback face for the whole UI. It holds no state of its own — the session is the source
 * of truth — so any screen can bind to it without them drifting apart.
 */
@HiltViewModel
class PlaybackViewModel @Inject constructor(
    private val controller: PlaybackController,
    private val catalogRepository: CatalogRepository,
    private val libraryRepository: LibraryRepository,
    private val clock: Clock,
) : ViewModel() {

    val state: StateFlow<PlaybackState> = controller.state
    val queue: StateFlow<QueueSnapshot> = controller.queue

    @OptIn(ExperimentalCoroutinesApi::class)
    val isCurrentTrackFavorite: StateFlow<Boolean> = controller.state
        .map { it.track?.id }
        .flatMapLatest { trackId ->
            if (trackId == null) flowOf(false) else libraryRepository.observeIsFavorite(trackId)
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = false,
        )

    fun toggleFavorite() {
        val track = state.value.track ?: return
        viewModelScope.launch {
            libraryRepository.setFavorite(
                track = track.copy(addedAt = clock.nowMillis()),
                favorite = !isCurrentTrackFavorite.value,
            )
        }
    }

    fun play(tracks: List<Track>, startIndex: Int = 0) = controller.playNow(tracks, startIndex)

    /**
     * Deep-link entry point. The link only carries an id, so the track is fetched before playing;
     * failures are silent here because the shell has no error surface of its own.
     */
    fun playTrackById(videoId: String, startSeconds: Long?) {
        viewModelScope.launch {
            val track = runCatching { catalogRepository.getTrack(videoId) }.getOrNull() ?: return@launch
            controller.playNow(listOf(track), 0)
            startSeconds?.let { controller.seekTo(it * 1000L) }
        }
    }

    fun togglePlayPause() = controller.togglePlayPause()

    fun next() = controller.skipToNext()

    fun previous() = controller.skipToPrevious()

    fun seekTo(positionMs: Long) = controller.seekTo(positionMs)

    fun skipToQueueIndex(index: Int) = controller.skipToQueueIndex(index)

    fun removeFromQueue(index: Int) = controller.removeFromQueue(index)

    fun moveQueueItem(from: Int, to: Int) = controller.moveQueueItem(from, to)

    fun addToQueue(tracks: List<Track>, playNext: Boolean = false) =
        controller.addToQueue(tracks, playNext)

    fun clearQueue() = controller.clearQueue()

    fun cycleRepeatMode() {
        val next = when (state.value.repeatMode) {
            RepeatMode.OFF -> RepeatMode.ALL
            RepeatMode.ALL -> RepeatMode.ONE
            RepeatMode.ONE -> RepeatMode.OFF
        }
        controller.setRepeatMode(next)
    }

    fun toggleShuffle() = controller.setShuffleEnabled(!state.value.shuffleEnabled)

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
