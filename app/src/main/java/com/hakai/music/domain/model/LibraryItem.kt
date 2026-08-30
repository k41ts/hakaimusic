package com.hakai.music.domain.model

sealed interface LibraryItem {
    data class TrackItem(val track: Track, val isFavorite: Boolean) : LibraryItem
    data class PlaylistItem(val playlist: Playlist) : LibraryItem
    data class DownloadItem(val download: Download) : LibraryItem
}

data class HistoryEntry(
    val track: Track,
    val playedAt: Long,
    val playCount: Int,
)
