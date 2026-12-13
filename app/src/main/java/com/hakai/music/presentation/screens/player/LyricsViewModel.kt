package com.hakai.music.presentation.screens.player

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hakai.music.core.config.UserPreferences
import com.hakai.music.domain.model.Lyrics
import com.hakai.music.domain.repository.LyricsRepository
import com.hakai.music.domain.repository.PlaybackController
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * What the lyrics panel knows.
 *
 * [Unavailable] is a first-class outcome, not an error: most of a YouTube catalogue has no sheet
 * anywhere, and a panel that shows an error for the normal case is worse than one that says
 * plainly there are none.
 */
sealed interface LyricsUiState {
    data object Off : LyricsUiState
    data object Loading : LyricsUiState
    data object Unavailable : LyricsUiState
    data class Ready(val lyrics: Lyrics) : LyricsUiState
}

@HiltViewModel
class LyricsViewModel @Inject constructor(
    private val lyricsRepository: LyricsRepository,
    private val playbackController: PlaybackController,
    preferences: UserPreferences,
) : ViewModel() {

    /** Bumped by [refresh] so a discarded match is looked up again. */
    private val retries = MutableStateFlow(0)

    /**
     * Only the track, the settings and an explicit retry drive a lookup. Position changes several
     * times a second and must not restart one, which is why it is a separate flow below.
     *
     * The romanisation setting is in here because the repository applies it: turning it on has to
     * re-read the sheet, not wait for the next track.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val state: StateFlow<LyricsUiState> = combine(
        playbackController.state.map { it.track }.distinctUntilChanged { old, new -> old?.id == new?.id },
        preferences.settings.map { it.lyricsEnabled to it.romanizeLyrics }.distinctUntilChanged(),
        retries,
    ) { track, (enabled, _), _ -> track.takeIf { enabled } }
        .flatMapLatest { track ->
            flow {
                if (track == null) {
                    emit(LyricsUiState.Off)
                    return@flow
                }
                emit(LyricsUiState.Loading)
                val lyrics = lyricsRepository.lyricsFor(track)
                emit(
                    if (lyrics == null || lyrics.isEmpty) {
                        LyricsUiState.Unavailable
                    } else {
                        LyricsUiState.Ready(lyrics)
                    },
                )
            }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = LyricsUiState.Off,
        )

    val positionMs: StateFlow<Long> = playbackController.state
        .map { it.positionMs }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = 0L,
        )

    /** Seeking from a lyric line is the one thing a synced sheet is uniquely good for. */
    fun seekTo(positionMs: Long) = playbackController.seekTo(positionMs)

    /**
     * Throws away what was cached for this track and looks again. The panel is the only place a
     * wrong match is visible, so it is the only place that can undo one.
     */
    fun refresh() {
        val trackId = playbackController.state.value.track?.id ?: return
        viewModelScope.launch {
            lyricsRepository.forget(trackId)
            retries.value += 1
        }
    }

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
