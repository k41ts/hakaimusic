package com.hakai.music.presentation.screens.channel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hakai.music.core.error.AppException
import com.hakai.music.core.error.toAppError
import com.hakai.music.domain.model.ArtistPage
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

/** What a channel id opens: an artist's page, or a channel's uploads. */
sealed interface ChannelContent {
    data class Artist(val page: ArtistPage) : ChannelContent
    data class Uploads(val channel: Channel) : ChannelContent
}

@HiltViewModel
class ChannelViewModel @Inject constructor(
    private val catalogRepository: CatalogRepository,
) : ViewModel() {

    private val _state = MutableStateFlow<UiState<ChannelContent>>(UiState.Loading)
    val state: StateFlow<UiState<ChannelContent>> = _state.asStateFlow()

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
                // Every link to a song's artist lands here; an artist gets their artist page.
                val artist = try {
                    catalogRepository.getArtist(channelId)
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (_: Throwable) {
                    // The artist lookup failing is no reason to show nothing: the uploads still work.
                    null
                }
                if (artist != null) {
                    _state.value = UiState.Content(ChannelContent.Artist(artist))
                    return@launch
                }
                val channel = catalogRepository.getChannel(channelId, null)
                _state.value = when {
                    channel == null || channel.tracks.isEmpty() -> UiState.Empty
                    else -> UiState.Content(ChannelContent.Uploads(channel))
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
