package com.hakai.music.presentation.screens.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hakai.music.domain.recommendation.RecommendationExplanation
import com.hakai.music.domain.repository.RecommendationRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** Reads the same engine Home reads, and shows its working. */
@HiltViewModel
class RecommendationDebugViewModel @Inject constructor(
    recommendationRepository: RecommendationRepository,
) : ViewModel() {

    /** The last queue that was built, which is the surface whose ordering is hardest to read. */
    val queueExplanations: StateFlow<List<RecommendationExplanation>> =
        recommendationRepository.lastQueueExplanations

    val explanations: StateFlow<List<RecommendationExplanation>> = recommendationRepository
        .observeRecommendations(TOP_DAILY_LIMIT, CURATED_LIMIT)
        .map { it.explanations }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = emptyList(),
        )

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L

        /** The same limits Home asks for, so the debug view explains the list actually on screen. */
        const val TOP_DAILY_LIMIT = 25
        const val CURATED_LIMIT = 12
    }
}
