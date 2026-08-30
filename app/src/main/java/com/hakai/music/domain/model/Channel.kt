package com.hakai.music.domain.model

data class Channel(
    val id: String,
    val name: String,
    val avatarUrl: String?,
    val subscriberLabel: String?,
    val tracks: List<Track>,
    val continuation: String?,
)
