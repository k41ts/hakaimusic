package com.hakai.music.presentation.screens.channel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hakai.music.core.error.AppException
import com.hakai.music.core.error.toAppError
import com.hakai.music.domain.model.Channel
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

@HiltViewModel
class ChannelViewModel @Inject constructor(
    private val catalogRepository: CatalogRepository,
) : ViewModel() {

    private val _state = MutableStateFlow<UiState<Channel>>(UiState.Loading)
    val state: StateFlow<UiState<Channel>> = _state.asStateFlow()

    private var channelId: String = ""
    private var job: Job? = null

    fun load(channelId: String) {
        if (this.channelId == channelId && job != null) return
        this.channelId = channelId
        retry()
    }

    fun retry() {
        job?.cancel()
        job = viewModelScope.launch {
            _state.value = UiState.Loading
            try {
                val channel = catalogRepository.getChannel(channelId, null)
                _state.value = when {
                    channel == null || channel.tracks.isEmpty() -> UiState.Empty
                    else -> UiState.Content(channel)
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (throwable: Throwable) {
                _state.value =
                    UiState.Failed((throwable as? AppException)?.error ?: throwable.toAppError())
            }
        }
    }
}
