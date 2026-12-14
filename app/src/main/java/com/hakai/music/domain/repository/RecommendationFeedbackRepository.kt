package com.hakai.music.domain.repository

import com.hakai.music.domain.model.NotInterestedFeedback
import com.hakai.music.domain.model.RecommendationSection
import com.hakai.music.domain.model.Track
import kotlinx.coroutines.flow.Flow

/**
 * Negative recommendation feedback.
 *
 * Kept apart from [LibraryRepository] on purpose: a rejection is not a library action. Nothing here
 * plays, pauses, queues or stores a track — it only records that a recommendation was unwanted, and
 * the ranking reads it back.
 */
interface RecommendationFeedbackRepository {

    /** The whole feedback log. The taste profile is rebuilt from it, so it is never summarised. */
    fun observeNotInterested(): Flow<List<NotInterestedFeedback>>

    /** @return the recorded feedback, so the caller can offer to undo exactly this one. */
    suspend fun markNotInterested(track: Track, section: RecommendationSection): NotInterestedFeedback

    /** Undo. The track becomes eligible again on the next ranking pass. */
    suspend fun undo(feedbackId: String)

    /**
     * Forgets everything the recommendations learned: the listening log and every "Not
     * interested". Playlists, liked songs and downloads stay. The moment is remembered so the next
     * cloud sync carries the reset to the account, and from there to the web app.
     */
    suspend fun resetTaste()
}
