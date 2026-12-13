package com.hakai.music.presentation.components

import com.hakai.music.domain.model.Playlist
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hakai.music.core.util.Clock
import com.hakai.music.domain.model.Download
import com.hakai.music.domain.model.DownloadStatus
import com.hakai.music.domain.model.NotInterestedFeedback
import com.hakai.music.domain.model.RecommendationSection
import com.hakai.music.domain.model.Track
import com.hakai.music.domain.model.TrackSource
import com.hakai.music.domain.repository.DownloadRepository
import com.hakai.music.domain.repository.LibraryRepository
import com.hakai.music.domain.repository.RecommendationFeedbackRepository
import com.hakai.music.domain.repository.PlaybackController
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** What the download action offers for the selected track, and whether it can be invoked. */
enum class DownloadAction {
    DOWNLOAD,
    IN_PROGRESS,
    DOWNLOADED,
    FAILED,
    UNAVAILABLE,
}

/**
 * Everything the action sheet renders, resolved for one specific track.
 *
 * [track] is the selection itself rather than a lookup key: the sheet acts on the object it was
 * opened with, so no later change of "current track" anywhere else can redirect an action.
 */
data class TrackActionsState(
    val track: Track,
    val isFavorite: Boolean,
    val download: DownloadAction,
)

/**
 * What the sheet was opened from.
 *
 * [section] is null for a playlist, the library or a search result — places where "not interested"
 * has nothing to act on, because nothing recommended the track. It is non-null only on the
 * personalised rows, and that is what decides whether the action is offered at all.
 */
data class TrackSelection(val track: Track, val section: RecommendationSection?)

/** A rejection that has just happened and can still be taken back. */
data class UndoableRejection(val feedback: NotInterestedFeedback, val title: String)

/**
 * The single owner of the track overflow menu.
 *
 * One instance backs every list on a screen: the selection lives here, and each action reads it
 * from [selected] at the moment it runs. Actions delegate to the existing playback, library and
 * download layers — this view model adds no queue, no favourites store and no downloader of its own.
 */
@HiltViewModel
class TrackActionsViewModel @Inject constructor(
    private val playbackController: PlaybackController,
    private val libraryRepository: LibraryRepository,
    private val feedbackRepository: RecommendationFeedbackRepository,
    private val downloadRepository: DownloadRepository,
    private val clock: Clock,
) : ViewModel() {

    private val _selected = MutableStateFlow<TrackSelection?>(null)
    val selected: StateFlow<TrackSelection?> = _selected.asStateFlow()

    private val _lastRejection = MutableStateFlow<UndoableRejection?>(null)

    /** Drives the confirmation strip. Null once it has been shown, undone or dismissed. */
    val lastRejection: StateFlow<UndoableRejection?> = _lastRejection.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    val state: StateFlow<TrackActionsState?> = _selected
        .map { it?.track }
        .distinctUntilChanged { old, new -> old?.id == new?.id }
        .flatMapLatest { track ->
            if (track == null) {
                flowOf(null)
            } else {
                combine(
                    libraryRepository.observeIsFavorite(track.id),
                    downloadRepository.observeDownload(track.id),
                ) { favorite, download ->
                    TrackActionsState(track, favorite, track.downloadAction(download))
                }
            }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = null,
        )

    /** This device's playlists, for the add-to-playlist picker. */
    val localPlaylists: StateFlow<List<Playlist>> = libraryRepository.observePlaylists()
        .map { playlists -> playlists.filter { it.isLocal } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _pickingPlaylistFor = MutableStateFlow<Track?>(null)

    /** The track whose playlist picker is open, or null. */
    val pickingPlaylistFor: StateFlow<Track?> = _pickingPlaylistFor.asStateFlow()

    private val _notice = MutableStateFlow<String?>(null)

    /** A one-line confirmation such as "Added to Road trip", shown once and cleared. */
    val notice: StateFlow<String?> = _notice.asStateFlow()

    fun select(track: Track, section: RecommendationSection? = null) {
        _selected.value = TrackSelection(track, section)
    }

    fun dismiss() {
        _selected.value = null
    }

    /** Inserts straight after whatever is playing, leaving the current track untouched. */
    fun playNext() = act { track -> playbackController.addToQueue(listOf(track), playNext = true) }

    fun addToQueue() = act { track -> playbackController.addToQueue(listOf(track), playNext = false) }

    fun toggleFavorite() = act { track ->
        val favorite = state.value?.isFavorite ?: false
        viewModelScope.launch {
            libraryRepository.setFavorite(track.stamped(), favorite = !favorite)
        }
    }

    /**
     * Enqueues on the one download pipeline the app has. A track already queued, running or saved
     * is left alone; a failed one is retried through the same pipeline rather than re-enqueued.
     */
    fun download() = act { track ->
        when (state.value?.download) {
            DownloadAction.DOWNLOAD ->
                viewModelScope.launch { downloadRepository.enqueue(track.stamped()) }

            DownloadAction.FAILED ->
                viewModelScope.launch { downloadRepository.retry(track.id) }

            else -> Unit
        }
    }

    /**
     * Recommendation feedback, and only that: it never touches the player, so rejecting the track
     * that happens to be playing leaves it playing.
     */
    fun notInterested() {
        val selection = _selected.value ?: return
        val section = selection.section ?: return
        dismiss()
        viewModelScope.launch {
            val feedback = feedbackRepository.markNotInterested(selection.track, section)
            _lastRejection.value = UndoableRejection(feedback, selection.track.title)
        }
    }

    /** Swaps the action sheet for the playlist picker, keeping the track it was opened for. */
    fun pickPlaylist() = act { track -> _pickingPlaylistFor.value = track }

    fun closePlaylistPicker() {
        _pickingPlaylistFor.value = null
    }

    fun addToPlaylist(playlistId: String) {
        val track = _pickingPlaylistFor.value ?: return
        val title = localPlaylists.value.firstOrNull { it.id == playlistId }?.title
        closePlaylistPicker()
        viewModelScope.launch {
            libraryRepository.addToPlaylist(playlistId, listOf(track.stamped()))
            _notice.value = title?.let { "Added to $it" } ?: "Added to playlist"
        }
    }

    fun addToNewPlaylist(title: String) {
        val track = _pickingPlaylistFor.value ?: return
        closePlaylistPicker()
        viewModelScope.launch {
            libraryRepository.createPlaylist(title.trim(), listOf(track.stamped()))
            _notice.value = "Added to ${title.trim()}"
        }
    }

    fun noticeShown() {
        _notice.value = null
    }

    fun undoRejection() {
        val rejection = _lastRejection.value ?: return
        _lastRejection.value = null
        viewModelScope.launch { feedbackRepository.undo(rejection.feedback.id) }
    }

    fun dismissRejectionNotice() {
        _lastRejection.value = null
    }

    /** Every action closes the sheet, and every action reads the selection it was opened with. */
    private inline fun act(block: (Track) -> Unit) {
        val track = _selected.value?.track ?: return
        block(track)
        dismiss()
    }

    /**
     * The session strips [Track.addedAt] in transit, so anything on its way into the library is
     * stamped here — without it a favourite has no age to sort by.
     */
    private fun Track.stamped(): Track = copy(addedAt = addedAt ?: clock.nowMillis())

    private fun Track.downloadAction(download: Download?): DownloadAction = when {
        source == TrackSource.LOCAL -> DownloadAction.UNAVAILABLE
        download == null -> DownloadAction.DOWNLOAD
        else -> when (download.status) {
            DownloadStatus.QUEUED, DownloadStatus.RUNNING, DownloadStatus.PAUSED ->
                DownloadAction.IN_PROGRESS

            DownloadStatus.COMPLETED -> DownloadAction.DOWNLOADED
            DownloadStatus.FAILED -> DownloadAction.FAILED
            DownloadStatus.CANCELLED -> DownloadAction.DOWNLOAD
        }
    }

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
