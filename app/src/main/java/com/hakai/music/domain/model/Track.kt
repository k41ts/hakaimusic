package com.hakai.music.domain.model

data class Track(
    val id: String,
    val title: String,
    val artist: String?,
    val channelId: String?,
    val thumbnailUrl: String?,
    val durationMs: Long?,
    val source: TrackSource,
    val addedAt: Long?,
)

enum class TrackSource {
    YOUTUBE,
    LOCAL,
}
