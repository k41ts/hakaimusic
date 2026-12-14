package com.hakai.music.presentation.screens.wrapped

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hakai.music.domain.model.ListeningRecord
import com.hakai.music.domain.repository.CatalogRepository
import com.hakai.music.domain.repository.LibraryRepository
import com.hakai.music.domain.wrapped.Wrapped
import com.hakai.music.domain.wrapped.WrappedPeriod
import com.hakai.music.domain.wrapped.WrappedStats
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class WrappedSelection(val period: WrappedPeriod = WrappedPeriod.WEEK, val offset: Int = 0)

/** Null stats while the log is still being read. */
data class WrappedUiState(
    val selection: WrappedSelection = WrappedSelection(),
    val stats: WrappedStats? = null,
)

@HiltViewModel
class WrappedViewModel @Inject constructor(
    library: LibraryRepository,
    private val catalog: CatalogRepository,
) : ViewModel() {

    private val selection = MutableStateFlow(WrappedSelection())

    /** Every play the phone keeps: a year of them, including the web's after a sync. */
    private val log = library.observeWholeListeningLog(sinceMillis = System.currentTimeMillis() - LOG_WINDOW_MS)

    val state: StateFlow<WrappedUiState> = combine(log, selection) { records: List<ListeningRecord>, chosen ->
        WrappedUiState(chosen, Wrapped.of(records, chosen.period, System.currentTimeMillis(), chosen.offset))
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), WrappedUiState())

    private val _photos = MutableStateFlow<Map<String, String>>(emptyMap())

    /** Artist photos by artist name, filled in as they arrive. */
    val photos: StateFlow<Map<String, String>> = _photos.asStateFlow()
    private val asked = mutableSetOf<String>()

    init {
        viewModelScope.launch {
            state.collect { current ->
                current.stats?.topArtists?.forEach { artist ->
                    if (asked.add(artist.name)) {
                        launch {
                            val url = catalog.artistPhoto(Wrapped.artistChannel(artist.track, artist.name), artist.name)
                            if (url != null) _photos.update { it + (artist.name to url) }
                        }
                    }
                }
            }
        }
    }

    fun select(period: WrappedPeriod) = selection.update { WrappedSelection(period, 0) }

    /** Steps to an earlier (-1) or later (+1) period; never past the current one. */
    fun step(by: Int) = selection.update { it.copy(offset = (it.offset + by).coerceAtMost(0)) }

    private companion object {
        const val LOG_WINDOW_MS = 400L * 24 * 60 * 60 * 1000
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
