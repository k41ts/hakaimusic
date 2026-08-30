package com.hakai.music.presentation.screens.playlist

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hakai.music.core.error.AppException
import com.hakai.music.core.error.toAppError
import com.hakai.music.domain.model.Playlist
import com.hakai.music.domain.repository.CatalogRepository
import com.hakai.music.domain.repository.LibraryRepository
import com.hakai.music.presentation.UiState
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

@HiltViewModel
class PlaylistViewModel @Inject constructor(
    private val catalogRepository: CatalogRepository,
    private val libraryRepository: LibraryRepository,
) : ViewModel() {

    private val _state = MutableStateFlow<UiState<Playlist>>(UiState.Loading)
    val state: StateFlow<UiState<Playlist>> = _state.asStateFlow()

    private var playlistId: String = ""
    private var isLocal: Boolean = false
    private var job: Job? = null

    fun load(playlistId: String, isLocal: Boolean) {
        if (this.playlistId == playlistId && this.isLocal == isLocal && job != null) return
        this.playlistId = playlistId
        this.isLocal = isLocal
        retry()
    }

    fun retry() {
        job?.cancel()
        job = viewModelScope.launch {
            _state.value = UiState.Loading
            if (isLocal) {
                libraryRepository.observePlaylist(playlistId).collect { playlist ->
                    _state.value = when {
                        playlist == null -> UiState.Empty
                        else -> UiState.Content(playlist)
                    }
                }
            } else {
                loadRemote()
            }
        }
    }

    private suspend fun loadRemote() {
        try {
            val playlist = catalogRepository.getPlaylist(playlistId, null)
            _state.value = when {
                playlist == null || playlist.tracks.isEmpty() -> UiState.Empty
                else -> UiState.Content(playlist)
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (throwable: Throwable) {
            _state.value = UiState.Failed((throwable as? AppException)?.error ?: throwable.toAppError())
        }
    }
}
