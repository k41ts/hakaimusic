package com.hakai.music.presentation.screens.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hakai.music.core.config.UserPreferences
import com.hakai.music.core.config.UserSettings
import com.hakai.music.presentation.theme.ThemeMode
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val preferences: UserPreferences,
) : ViewModel() {

    val settings: StateFlow<UserSettings> = preferences.settings.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
        initialValue = UserSettings(
            themeMode = ThemeMode.DARK,
            grayscaleArtwork = true,
            downloadTreeUri = null,
            preferHighQualityAudio = true,
        ),
    )

    fun setThemeMode(mode: ThemeMode) = viewModelScope.launch { preferences.setThemeMode(mode) }

    fun setGrayscaleArtwork(enabled: Boolean) =
        viewModelScope.launch { preferences.setGrayscaleArtwork(enabled) }

    fun setPreferHighQualityAudio(enabled: Boolean) =
        viewModelScope.launch { preferences.setPreferHighQualityAudio(enabled) }

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
