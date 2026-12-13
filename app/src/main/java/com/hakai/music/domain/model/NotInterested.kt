package com.hakai.music.domain.model

/** Where a recommendation was shown when the user rejected it. */
enum class RecommendationSection {
    TOP_DAILY,
    CURATED,
    YOU_MIGHT_ALSO_LIKE,
    DISCOVERY,
}

/**
 * One "not interested" verdict.
 *
 * This is recommendation feedback and nothing else: it never touches playback, the queue or the
 * library. [id] is generated on the device and is also the cloud document id, so the same verdict
 * cannot be filed twice.
 */
data class NotInterestedFeedback(
    val id: String,
    val trackId: String,
    val artist: String?,
    val createdAtMillis: Long,
    val section: RecommendationSection,
)
