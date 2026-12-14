package com.hakai.music.presentation.screens.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hakai.music.core.error.AppException
import com.hakai.music.core.error.toAppError
import com.hakai.music.domain.model.SearchFilter
import com.hakai.music.domain.model.SearchResult
import com.hakai.music.domain.repository.CatalogRepository
import com.hakai.music.presentation.UiState
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class SearchResultsContent(
    val results: List<SearchResult>,
    val hasMore: Boolean,
    val loadingMore: Boolean,
)

@HiltViewModel
class SearchResultsViewModel @Inject constructor(
    private val catalogRepository: CatalogRepository,
) : ViewModel() {

    private val _state = MutableStateFlow<UiState<SearchResultsContent>>(UiState.Loading)
    val state: StateFlow<UiState<SearchResultsContent>> = _state.asStateFlow()

    private var query: String = ""
    private var filter: SearchFilter = SearchFilter.ALL
    private var continuation: String? = null
    private var searchJob: Job? = null

    /**
     * Cancelling the previous job is what makes an abandoned query stop costing network: the
     * repository call is suspending, so cancellation propagates all the way to the socket.
     */
    fun start(query: String, filter: SearchFilter) {
        if (this.query == query && this.filter == filter && _state.value !is UiState.Loading) return
        this.query = query
        this.filter = filter
        continuation = null
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            _state.value = UiState.Loading
            runSearch(append = false)
        }
    }

    fun loadMore() {
        val current = _state.value
        if (current !is UiState.Content || !current.value.hasMore || current.value.loadingMore) return
        if (searchJob?.isActive == true) return
        searchJob = viewModelScope.launch {
            _state.value = UiState.Content(current.value.copy(loadingMore = true))
            runSearch(append = true)
        }
    }

    fun retry() {
        searchJob?.cancel()
        continuation = null
        searchJob = viewModelScope.launch {
            _state.value = UiState.Loading
            runSearch(append = false)
        }
    }

    private suspend fun runSearch(append: Boolean) {
        val existing = (_state.value as? UiState.Content)?.value?.results.orEmpty()
        try {
            val page = catalogRepository.search(query, continuation.takeIf { append }, filter)
            continuation = page.continuation
            val merged = if (append) existing + page.results else page.results
            _state.value = when {
                merged.isEmpty() -> UiState.Empty
                else -> UiState.Content(
                    SearchResultsContent(
                        results = artistsFirst(merged.distinctBy { it.id }),
                        hasMore = page.continuation != null,
                        loadingMore = false,
                    ),
                )
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (throwable: Throwable) {
            val error = (throwable as? AppException)?.error ?: throwable.toAppError()
            _state.value = if (append && existing.isNotEmpty()) {
                // A failed page must not throw away results the user is already looking at.
                UiState.Content(SearchResultsContent(existing, hasMore = false, loadingMore = false))
            } else {
                UiState.Failed(error)
            }
        }
    }
}

/**
 * Artists before everything else, and each artist once: YouTube lists an artist's own channel and
 * the "- Topic" channel it makes for their releases, and both open the same artist page.
 */
internal fun artistsFirst(results: List<SearchResult>): List<SearchResult> {
    val seen = mutableSetOf<String>()
    val artists = results.filterIsInstance<SearchResult.ChannelResult>().filter { it.isArtist }
        .filter { seen.add(it.name.lowercase().filter(Char::isLetterOrDigit)) }
    return artists + results.filterNot { it is SearchResult.ChannelResult && it.isArtist }
}
