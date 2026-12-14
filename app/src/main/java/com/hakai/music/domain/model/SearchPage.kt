package com.hakai.music.domain.model

data class SearchPage(
    val results: List<SearchResult>,
    val continuation: String?,
)

sealed interface SearchResult {
    val id: String

    data class TrackResult(val track: Track) : SearchResult {
        override val id: String get() = track.id
    }

    data class PlaylistResult(
        override val id: String,
        val title: String,
        val author: String?,
        val thumbnailUrl: String?,
        val trackCount: Int?,
    ) : SearchResult

    data class ChannelResult(
        override val id: String,
        val name: String,
        val avatarUrl: String?,
        val subscriberLabel: String?,
        /** An artist's official channel, or the "- Topic" channel YouTube makes for their releases. */
        val isArtist: Boolean = false,
    ) : SearchResult
}

enum class SearchFilter {
    ALL,
    TRACKS,
    VIDEOS,
    PLAYLISTS,
    CHANNELS,
}
