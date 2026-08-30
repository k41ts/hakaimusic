package com.hakai.music.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hakai.music.core.config.ConfigProvider
import com.hakai.music.core.config.UserPreferences
import com.hakai.music.core.config.UserSettings
import com.hakai.music.domain.repository.DownloadRepository
import com.hakai.music.presentation.theme.ThemeMode
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel
class MainViewModel @Inject constructor(
    preferences: UserPreferences,
    configProvider: ConfigProvider,
    downloadRepository: DownloadRepository,
) : ViewModel() {

    /**
     * Deferred startup work. Running it here rather than in `Application.onCreate` keeps the
     * database and the download queue off the cold-start critical path.
     */
    init {
        viewModelScope.launch {
            configProvider.loadCached()
            downloadRepository.recoverInterrupted()
        }
    }

    val settings: StateFlow<UserSettings> = preferences.settings.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
        initialValue = DEFAULT_SETTINGS,
    )

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
        val DEFAULT_SETTINGS = UserSettings(
            themeMode = ThemeMode.DARK,
            grayscaleArtwork = true,
            downloadTreeUri = null,
            preferHighQualityAudio = true,
        )
    }
}
