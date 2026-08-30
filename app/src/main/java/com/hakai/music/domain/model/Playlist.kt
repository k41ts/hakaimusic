package com.hakai.music.domain.model

data class Playlist(
    val id: String,
    val title: String,
    val author: String?,
    val thumbnailUrl: String?,
    val trackCount: Int,
    val tracks: List<Track>,
    val continuation: String?,
    val isLocal: Boolean,
)
