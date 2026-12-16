package com.hakai.music.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hakai.music.domain.model.Download
import com.hakai.music.domain.model.PlaybackState
import com.hakai.music.domain.model.Playlist
import com.hakai.music.domain.model.QueueSnapshot
import com.hakai.music.domain.model.RepeatMode
import com.hakai.music.data.repository.QueueAutoExtender
import com.hakai.music.domain.model.Track
import com.hakai.music.domain.model.UpNextMode
import com.hakai.music.core.util.Clock
import com.hakai.music.domain.repository.CatalogRepository
import com.hakai.music.domain.repository.DownloadRepository
import com.hakai.music.domain.repository.LibraryRepository
import com.hakai.music.domain.repository.PlaybackController
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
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
    private val downloadRepository: DownloadRepository,
    private val queueAutoExtender: QueueAutoExtender,
    private val clock: Clock,
) : ViewModel() {

    val state: StateFlow<PlaybackState> = controller.state

    /**
     * Just "is there something playing", for the parts of the shell that only need to know whether
     * to show the strip.
     *
     * [state] changes twice a second while playing, because the position moves. Anything that reads
     * it recomposes at that rate — and the app shell reading it meant every progress tick
     * recomposed the NavHost and, through it, every visible song row.
     */
    val hasTrack: StateFlow<Boolean> = controller.state
        .map { it.track != null }
        .distinctUntilChanged()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = controller.state.value.track != null,
        )
    /** The playing track, changing only when the song does: for the cover's hue, not the position. */
    val currentTrack: StateFlow<Track?> = controller.state
        .map { it.track }
        .distinctUntilChanged { old, new -> old?.id == new?.id }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = controller.state.value.track,
        )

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

    @OptIn(ExperimentalCoroutinesApi::class)
    val currentTrackDownload: StateFlow<Download?> = controller.state
        .map { it.track?.id }
        .distinctUntilChanged()
        .flatMapLatest { trackId ->
            if (trackId == null) flowOf(null) else downloadRepository.observeDownload(trackId)
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = null,
        )

    /** Only local playlists can receive a track; a YouTube playlist is read-only for us. */
    val localPlaylists: StateFlow<List<Playlist>> = libraryRepository.observePlaylists()
        .map { playlists -> playlists.filter { it.isLocal } }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = emptyList(),
        )

    fun toggleFavorite() {
        val track = currentTrackForLibrary() ?: return
        viewModelScope.launch {
            libraryRepository.setFavorite(track = track, favorite = !isCurrentTrackFavorite.value)
        }
    }

    fun addCurrentTrackToPlaylist(playlistId: String) {
        val track = currentTrackForLibrary() ?: return
        viewModelScope.launch { libraryRepository.addToPlaylist(playlistId, listOf(track)) }
    }

    fun addCurrentTrackToNewPlaylist(title: String) {
        val track = currentTrackForLibrary() ?: return
        viewModelScope.launch { libraryRepository.createPlaylist(title.trim(), listOf(track)) }
    }

    fun downloadCurrentTrack() {
        val track = currentTrackForLibrary() ?: return
        viewModelScope.launch { downloadRepository.enqueue(track) }
    }

    fun retryCurrentTrackDownload() {
        val trackId = state.value.track?.id ?: return
        viewModelScope.launch { downloadRepository.retry(trackId) }
    }

    /** Cancelling a live download and discarding a finished one are the same gesture to the user. */
    fun discardCurrentTrackDownload() {
        val trackId = state.value.track?.id ?: return
        viewModelScope.launch { downloadRepository.delete(trackId) }
    }

    fun play(tracks: List<Track>, startIndex: Int = 0) = controller.playNow(tracks, startIndex)

    /**
     * A song tapped on a Home shelf. The shelf was picked for the listener, not by them, so the rest
     * of it is Up next's own: it plays as before, and the Up next switch can swap it.
     */
    fun playFromShelf(tracks: List<Track>, startIndex: Int) =
        controller.playNow(tracks, startIndex, asSuggestions = true)

    /**
     * Plays one track and builds the queue behind it from recommendations.
     *
     * For a list the user chose — a playlist, an album, Top Daily — the list *is* the queue, and
     * [play] is right. A search result is different: the page legitimately shows five uploads of the
     * same song, and queueing all of them means hearing that song five times. So the tapped track
     * plays alone and the recommendation engine fills in what comes next.
     */
    fun playWithRecommendations(track: Track) {
        controller.playNow(listOf(track), 0)
        queueAutoExtender.fillAfter(track)
    }

    /** What Up next fills itself with: songs like this one, or more by this artist. */
    val upNextMode: StateFlow<UpNextMode> = queueAutoExtender.mode

    fun setUpNextMode(mode: UpNextMode) = queueAutoExtender.setMode(mode)

    /**
     * Deep-link entry point. The link only carries an id, so the track is fetched before playing;
     * failures are silent here because the shell has no error surface of its own.
     */
    fun playTrackById(videoId: String, startSeconds: Long?) {
        viewModelScope.launch {
            val track = runCatching { catalogRepository.getTrack(videoId) }.getOrNull() ?: return@launch
            playWithRecommendations(track)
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

    fun closePlayback() = controller.closePlayback()

    fun cycleRepeatMode() {
        val next = when (state.value.repeatMode) {
            RepeatMode.OFF -> RepeatMode.ALL
            RepeatMode.ALL -> RepeatMode.ONE
            RepeatMode.ONE -> RepeatMode.OFF
        }
        controller.setRepeatMode(next)
    }

    fun toggleShuffle() = controller.setShuffleEnabled(!state.value.shuffleEnabled)

    /**
     * The session strips [Track.addedAt] in transit, so it is stamped here: without it the library
     * would sort every track added from the player as if it had no age.
     */
    private fun currentTrackForLibrary(): Track? =
        state.value.track?.copy(addedAt = clock.nowMillis())

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
