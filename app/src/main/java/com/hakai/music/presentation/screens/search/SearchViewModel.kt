package com.hakai.music.presentation.screens.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hakai.music.domain.model.ExplorePage
import com.hakai.music.domain.model.SearchHistoryEntry
import com.hakai.music.domain.repository.CatalogRepository
import com.hakai.music.domain.repository.LibraryRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** What the suggestion strip under the field is showing right now. */
sealed interface SuggestionState {
    data object Idle : SuggestionState
    data object Loading : SuggestionState
    data class Ready(val suggestions: List<String>) : SuggestionState

    /** A lookup that failed. The field keeps working; there is simply nothing to offer. */
    data object Unavailable : SuggestionState
}

@HiltViewModel
class SearchViewModel @Inject constructor(
    private val libraryRepository: LibraryRepository,
    private val catalogRepository: CatalogRepository,
) : ViewModel() {

    val recentSearches: StateFlow<List<SearchHistoryEntry>> =
        libraryRepository.observeSearchHistory(RECENT_LIMIT).stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = emptyList(),
        )

    /** Search's "Browse all". Null until loaded, and stays null if it cannot be. */
    private val _explore = MutableStateFlow<ExplorePage?>(null)
    val explore: StateFlow<ExplorePage?> = _explore.asStateFlow()

    init {
        viewModelScope.launch {
            _explore.value = runCatching { catalogRepository.explore() }.getOrNull()
        }
    }

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    /**
     * Suggestions for whatever is in the field.
     *
     * [debounce] is what keeps this off the network on every keystroke, and [mapLatest] cancels a
     * lookup the moment the query moves on, so a slow response can never overwrite a newer one.
     */
    @OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
    val suggestions: StateFlow<SuggestionState> = _query
        .map { it.trim() }
        .distinctUntilChanged()
        .debounce(DEBOUNCE_MS)
        .mapLatest { text ->
            if (text.length < MIN_QUERY_LENGTH) {
                SuggestionState.Idle
            } else {
                runCatching { catalogRepository.suggestions(text) }.fold(
                    onSuccess = { results ->
                        SuggestionState.Ready(
                            results.map(String::trim)
                                .filter(String::isNotBlank)
                                .distinctBy { it.lowercase() }
                                .take(SUGGESTION_LIMIT),
                        )
                    },
                    onFailure = { SuggestionState.Unavailable },
                )
            }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = SuggestionState.Idle,
        )

    fun onQueryChange(value: String) {
        _query.value = value
    }

    fun recordSearch(query: String) {
        viewModelScope.launch { libraryRepository.recordSearch(query) }
    }

    fun deleteSearch(id: Long) {
        viewModelScope.launch { libraryRepository.deleteSearch(id) }
    }

    fun clearSearchHistory() {
        viewModelScope.launch { libraryRepository.clearSearchHistory() }
    }

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
        const val RECENT_LIMIT = 20
        const val DEBOUNCE_MS = 250L
        const val MIN_QUERY_LENGTH = 2
        const val SUGGESTION_LIMIT = 10
    }
}
