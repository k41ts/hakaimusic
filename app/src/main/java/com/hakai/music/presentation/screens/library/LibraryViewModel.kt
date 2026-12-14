package com.hakai.music.presentation.screens.library

import kotlinx.coroutines.launch
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hakai.music.domain.model.HistoryEntry
import com.hakai.music.domain.model.Playlist
import com.hakai.music.domain.model.Track
import com.hakai.music.domain.repository.CloudSyncRepository
import com.hakai.music.domain.repository.LibraryRepository
import com.hakai.music.domain.repository.RecommendationFeedbackRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

enum class LibraryTab(val label: String) {
    PLAYLISTS("Playlists"),
    FAVORITES("Liked"),
    HISTORY("History"),
}

data class LibraryContent(
    val favorites: List<Track>,
    val playlists: List<Playlist>,
    val history: List<HistoryEntry>,
)

@HiltViewModel
class LibraryViewModel @Inject constructor(
    private val libraryRepository: LibraryRepository,
    private val feedbackRepository: RecommendationFeedbackRepository,
    private val cloudSync: CloudSyncRepository,
) : ViewModel() {

    private val _tasteReset = MutableStateFlow(false)

    /** True once a reset has run on this screen, so the row can say it is done. */
    val tasteReset: StateFlow<Boolean> = _tasteReset.asStateFlow()

    private val _tab = MutableStateFlow(LibraryTab.PLAYLISTS)
    val tab: StateFlow<LibraryTab> = _tab.asStateFlow()

    val content: StateFlow<LibraryContent> = combine(
        libraryRepository.observeFavorites(),
        libraryRepository.observePlaylists(),
        libraryRepository.observeHistory(HISTORY_LIMIT),
    ) { favorites, playlists, history ->
        LibraryContent(favorites, playlists, history)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
        initialValue = LibraryContent(emptyList(), emptyList(), emptyList()),
    )

    fun selectTab(tab: LibraryTab) {
        _tab.value = tab
    }

    /** An empty playlist; songs go in from any song's ⋯ menu or from Now playing. */
    fun createPlaylist(title: String) {
        val name = title.trim().ifEmpty { return }
        viewModelScope.launch { libraryRepository.createPlaylist(name) }
    }

    /** Wipes what recommendations learned here, then tells the account so the web app follows. */
    fun resetTaste() {
        viewModelScope.launch {
            feedbackRepository.resetTaste()
            _tasteReset.value = true
            cloudSync.syncNow()
        }
    }

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
        const val HISTORY_LIMIT = 200
    }
}
