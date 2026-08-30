package com.hakai.music.presentation.screens.downloads

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hakai.music.domain.model.Download
import com.hakai.music.domain.repository.DownloadRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel
class DownloadsViewModel @Inject constructor(
    private val downloadRepository: DownloadRepository,
) : ViewModel() {

    val downloads: StateFlow<List<Download>> = downloadRepository.observeDownloads().stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
        initialValue = emptyList(),
    )

    fun pause(trackId: String) = viewModelScope.launch { downloadRepository.pause(trackId) }

    fun resume(trackId: String) = viewModelScope.launch { downloadRepository.resume(trackId) }

    fun retry(trackId: String) = viewModelScope.launch { downloadRepository.retry(trackId) }

    fun delete(trackId: String) = viewModelScope.launch { downloadRepository.delete(trackId) }

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
