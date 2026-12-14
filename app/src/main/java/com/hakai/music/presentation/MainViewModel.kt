package com.hakai.music.presentation

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hakai.music.core.config.ConfigProvider
import com.hakai.music.core.config.UserPreferences
import com.hakai.music.core.config.UserSettings
import com.hakai.music.data.repository.LyricsPreloader
import com.hakai.music.data.repository.QueueAutoExtender
import com.hakai.music.data.sync.CloudSyncScheduler
import com.hakai.music.data.update.AppUpdater
import com.hakai.music.domain.repository.AuthRepository
import com.hakai.music.domain.repository.DownloadRepository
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
    private val authRepository: AuthRepository,
    private val syncScheduler: CloudSyncScheduler,
    private val appUpdater: AppUpdater,
    queueAutoExtender: QueueAutoExtender,
    lyricsPreloader: LyricsPreloader,
) : ViewModel() {

    /**
     * Deferred startup work. Running it here rather than in `Application.onCreate` keeps the
     * database and the download queue off the cold-start critical path.
     */
    init {
        // Watches the session queue and tops it up as it drains. Nothing waits on it.
        queueAutoExtender.start()
        // Fetches the next song's lyrics ahead of it. Nothing waits on it either.
        lyricsPreloader.start()

        viewModelScope.launch {
            configProvider.loadCached()
            downloadRepository.recoverInterrupted()
        }
    }

    private var lastForegroundSyncAt = 0L

    /**
     * Catches up on what was played or changed elsewhere each time the app comes back to the
     * screen, not only when its process starts, which can be days apart. Nothing on screen waits
     * for it, quick app switches share one pass, and signed out it does nothing at all.
     */
    fun onForeground() {
        // Looks for a new version (at most every few hours), or finishes an install the user left
        // to allow installs from this app.
        appUpdater.onForeground()
        if (authRepository.account.value == null) return
        val now = SystemClock.elapsedRealtime()
        if (lastForegroundSyncAt != 0L && now - lastForegroundSyncAt < FOREGROUND_SYNC_GAP_MS) return
        lastForegroundSyncAt = now
        syncScheduler.syncNow()
    }

    val settings: StateFlow<UserSettings> = preferences.settings.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
        initialValue = DEFAULT_SETTINGS,
    )

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
        const val FOREGROUND_SYNC_GAP_MS = 2 * 60_000L
        val DEFAULT_SETTINGS = UserSettings.DEFAULT
    }
}
