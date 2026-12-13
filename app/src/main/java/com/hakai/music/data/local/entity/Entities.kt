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
    /**
     * When this playlist was last pushed. A playlist with `updatedAt > syncedAt` — or no
     * `syncedAt` at all — is what the push half of a sync looks for.
     */
    val syncedAt: Long? = null,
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
    // The membership invariant, enforced by the database rather than by every caller that
    // remembers to check: a track appears in a playlist at most once.
    indices = [
        Index("playlistId", "position"),
        Index("trackId"),
        Index(value = ["playlistId", "trackId"], unique = true),
    ],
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
    indices = [Index("trackId"), Index("startedAt"), Index(value = ["eventId"], unique = true)],
)
data class ListeningEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    /**
     * Client-generated, stable, and the cloud document id. A rowid is unique to one database, so
     * uploading by rowid would file the same act of listening again under a new id on every device
     * and after every reinstall.
     */
    val eventId: String,
    val trackId: String,
    val startedAt: Long,
    val playDurationMs: Long,
    val completed: Boolean,
    /** Null until pushed. Always null while signed out. */
    val syncedAt: Long?,
)

/**
 * One "not interested" verdict on a recommendation.
 *
 * Deliberately **not** foreign-keyed to `tracks`: a recommendation the user rejects is usually a
 * track they never played, so it has no row there and never will. The artist is copied in for the
 * same reason — the penalty has to survive without the track ever being stored.
 *
 * [id] is a client-generated UUID rather than a rowid so the same verdict is the same document in
 * the cloud, whichever device recorded it.
 */
@Entity(tableName = "not_interested", indices = [Index("trackId"), Index("createdAt")])
data class NotInterestedEntity(
    @PrimaryKey val id: String,
    val trackId: String,
    val artist: String?,
    val createdAt: Long,
    val section: String,
    /** Null until the row has been pushed to the cloud. Always null while signed out. */
    val syncedAt: Long?,
)

/**
 * A lyric sheet already looked up for a track.
 *
 * Cached because the answer does not change and the lookup does: replaying a track should not
 * mean another request, and a track heard once should still show its words with no network at
 * all — which is the same standard downloads are held to.
 *
 * `lines` holds the sheet in its provider's own LRC text, re-parsed on read. Storing the parsed
 * form would mean a schema migration every time the parser learns something.
 *
 * A miss is cached too, as a row with no `lines`. Without it every replay of the very many tracks
 * that have no lyrics anywhere would ask again, forever.
 */
@Entity(tableName = "lyrics")
data class LyricsEntity(
    @PrimaryKey val trackId: String,
    val source: String,
    val synced: Boolean,
    val lines: String?,
    val fetchedAt: Long,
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

/**
 * A tombstone.
 *
 * Deleting a row locally is not enough once the same data lives in the cloud: the next pull would
 * hand the deleted playlist straight back. This table remembers what was deleted and when, so the
 * deletion can travel like any other change.
 */
@Entity(tableName = "deletions")
data class DeletionEntity(
    @PrimaryKey val entityId: String,
    val entityType: String,
    val deletedAt: Long,
    val syncedAt: Long?,
)

/**
 * The last candidate pool the recommendation engine fetched, kept so a cold start has something to
 * rank before the network answers.
 *
 * The pool is the expensive half of Home: a personalised profile asks the catalogue up to ten
 * questions, and nothing could be shown until the slowest of them returned. Storing the answers
 * turns the second and every later launch into a database read.
 *
 * Track columns are copied rather than referenced: a candidate is something the user has *not*
 * played, so it has no row in `tracks` to point at.
 */
@Entity(tableName = "candidate_pool", indices = [Index("position")])
data class CandidatePoolEntity(
    @PrimaryKey val trackId: String,
    val position: Int,
    val title: String,
    val artist: String?,
    val channelId: String?,
    val thumbnailUrl: String?,
    val durationMs: Long?,
    val trackSource: String,
    /** [com.hakai.music.domain.recommendation.CandidateSource] names, comma separated. */
    val sources: String,
    /** What produced the candidate, tab separated — artist names and styles may contain commas. */
    val seeds: String,
)
