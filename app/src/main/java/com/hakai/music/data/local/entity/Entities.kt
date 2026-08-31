package com.hakai.music.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "tracks")
data class TrackEntity(
    @PrimaryKey val id: String,
    val title: String,
    val artist: String?,
    val channelId: String?,
    val thumbnailUrl: String?,
    val durationMs: Long?,
    val source: String,
    val addedAt: Long?,
)

@Entity(tableName = "playlists")
data class PlaylistEntity(
    @PrimaryKey val id: String,
    val title: String,
    val createdAt: Long,
    val updatedAt: Long,
)

@Entity(
    tableName = "playlist_tracks",
    foreignKeys = [
        ForeignKey(
            entity = PlaylistEntity::class,
            parentColumns = ["id"],
            childColumns = ["playlistId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = TrackEntity::class,
            parentColumns = ["id"],
            childColumns = ["trackId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("playlistId", "position"), Index("trackId")],
)
data class PlaylistTrackEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0L,
    val playlistId: String,
    val trackId: String,
    val position: Int,
)

@Entity(
    tableName = "favorites",
    foreignKeys = [
        ForeignKey(
            entity = TrackEntity::class,
            parentColumns = ["id"],
            childColumns = ["trackId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class FavoriteEntity(
    @PrimaryKey val trackId: String,
    val addedAt: Long,
)

@Entity(
    tableName = "history",
    foreignKeys = [
        ForeignKey(
            entity = TrackEntity::class,
            parentColumns = ["id"],
            childColumns = ["trackId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("playedAt")],
)
data class HistoryEntity(
    @PrimaryKey val trackId: String,
    val playedAt: Long,
    val playCount: Int,
)

/**
 * One act of listening.
 *
 * Separate from [HistoryEntity], which is a per-track running tally: this is the append-only event
 * log the ranking reads, and it is what a future account sync would upload. The playback layer
 * writes it; no UI ever does.
 */
@Entity(
    tableName = "listening_events",
    foreignKeys = [
        ForeignKey(
            entity = TrackEntity::class,
            parentColumns = ["id"],
            childColumns = ["trackId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("trackId"), Index("startedAt")],
)
data class ListeningEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val trackId: String,
    val startedAt: Long,
    val playDurationMs: Long,
    val completed: Boolean,
)

/** `query` keeps the user's own casing; matching is done case-insensitively at the DAO. */
@Entity(tableName = "search_history", indices = [Index("searchedAt")])
data class SearchHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val query: String,
    val searchedAt: Long,
)

@Entity(tableName = "queue", indices = [Index("position")])
data class QueueEntity(
    @PrimaryKey val uid: Long,
    val position: Int,
    val trackId: String,
)

@Entity(tableName = "downloads")
data class DownloadEntity(
    @PrimaryKey val trackId: String,
    val status: String,
    val downloadedBytes: Long,
    val totalBytes: Long?,
    val fileUri: String?,
    val mimeType: String?,
    val failureReason: String?,
    val updatedAt: Long,
)

/** Key/value rows for singleton state that has no natural table: queue cursor, cached config. */
@Entity(tableName = "settings")
data class SettingEntity(
    @PrimaryKey val key: String,
    val value: String,
)
