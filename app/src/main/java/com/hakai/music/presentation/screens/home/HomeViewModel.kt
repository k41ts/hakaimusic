package com.hakai.music.presentation.screens.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hakai.music.core.error.AppException
import com.hakai.music.core.error.toAppError
import com.hakai.music.domain.model.HistoryEntry
import com.hakai.music.domain.model.Playlist
import com.hakai.music.domain.model.SearchFilter
import com.hakai.music.domain.model.SearchResult
import com.hakai.music.domain.model.Track
import com.hakai.music.domain.repository.CatalogRepository
import com.hakai.music.domain.repository.LibraryRepository
import com.hakai.music.presentation.UiState
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class HomeContent(
    val trending: List<Track>,
    val recent: List<HistoryEntry>,
)

/** Home mood chips. They map onto a search query because YouTube has no stable "home" for guests. */
enum class HomeMood(val label: String, val query: String) {
    ALL("All", "music"),
    NEW_RELEASE("New Release", "new music this week"),
    TRENDING("Trending", "trending music"),
    TOP("Top", "top songs"),
}

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val catalogRepository: CatalogRepository,
    libraryRepository: LibraryRepository,
) : ViewModel() {

    private val _state = MutableStateFlow<UiState<HomeContent>>(UiState.Loading)
    val state: StateFlow<UiState<HomeContent>> = _state.asStateFlow()

    private val _mood = MutableStateFlow(HomeMood.ALL)
    val mood: StateFlow<HomeMood> = _mood.asStateFlow()

    val playlists: StateFlow<List<Playlist>> = libraryRepository.observePlaylists().stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
        initialValue = emptyList(),
    )

    private val history = libraryRepository.observeHistory(RECENT_LIMIT)
    private var loadJob: Job? = null

    init {
        load()
        viewModelScope.launch {
            history.collect { entries ->
                val current = _state.value
                if (current is UiState.Content) {
                    _state.value = UiState.Content(current.value.copy(recent = entries))
                }
            }
        }
    }

    fun selectMood(mood: HomeMood) {
        if (_mood.value == mood) return
        _mood.value = mood
        load()
    }

    fun retry() = load()

    private fun load() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _state.value = UiState.Loading
            try {
                val page = catalogRepository.search(_mood.value.query, null, SearchFilter.TRACKS)
                val tracks = page.results.filterIsInstance<SearchResult.TrackResult>().map { it.track }
                _state.value = if (tracks.isEmpty()) {
                    UiState.Empty
                } else {
                    UiState.Content(HomeContent(trending = tracks, recent = emptyList()))
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (throwable: Throwable) {
                val error = (throwable as? AppException)?.error ?: throwable.toAppError()
                _state.value = UiState.Failed(error)
            }
        }
    }

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
        const val RECENT_LIMIT = 20
    }
}
