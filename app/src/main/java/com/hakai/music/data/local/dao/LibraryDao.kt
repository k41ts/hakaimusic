package com.hakai.music.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RewriteQueriesToDropUnusedColumns
import androidx.room.Transaction
import androidx.room.Upsert
import com.hakai.music.data.local.entity.CandidatePoolEntity
import com.hakai.music.data.local.entity.DeletionEntity
import com.hakai.music.data.local.entity.FavoriteEntity
import com.hakai.music.data.local.entity.HistoryEntity
import com.hakai.music.data.local.entity.ListeningEventEntity
import com.hakai.music.data.local.entity.LyricsEntity
import com.hakai.music.data.local.entity.NotInterestedEntity
import com.hakai.music.data.local.entity.PlaylistEntity
import com.hakai.music.data.local.entity.PlaylistTrackEntity
import com.hakai.music.data.local.entity.QueueEntity
import com.hakai.music.data.local.entity.SearchHistoryEntity
import com.hakai.music.data.local.entity.SettingEntity
import com.hakai.music.data.local.entity.TrackEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface TrackDao {

    @Upsert
    suspend fun upsertAll(tracks: List<TrackEntity>)

    @Query("SELECT * FROM tracks WHERE id = :id")
    suspend fun findById(id: String): TrackEntity?

    @Query("SELECT * FROM tracks WHERE id IN (:ids)")
    suspend fun findByIds(ids: List<String>): List<TrackEntity>
}

@Dao
interface FavoriteDao {

    @Query(
        "SELECT tracks.* FROM tracks " +
            "INNER JOIN favorites ON favorites.trackId = tracks.id " +
            "ORDER BY favorites.addedAt DESC",
    )
    fun observeFavorites(): Flow<List<TrackEntity>>

    @Query("SELECT EXISTS(SELECT 1 FROM favorites WHERE trackId = :trackId)")
    fun observeIsFavorite(trackId: String): Flow<Boolean>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(favorite: FavoriteEntity)

    @Query("DELETE FROM favorites WHERE trackId = :trackId")
    suspend fun delete(trackId: String)
}

@Dao
interface HistoryDao {

    @Query(
        "SELECT tracks.*, history.playedAt AS playedAt, history.playCount AS playCount " +
            "FROM history INNER JOIN tracks ON tracks.id = history.trackId " +
            "ORDER BY history.playedAt DESC LIMIT :limit",
    )
    fun observeHistory(limit: Int): Flow<List<HistoryRow>>

    @Query("SELECT * FROM history WHERE trackId = :trackId")
    suspend fun findById(trackId: String): HistoryEntity?

    @Query("SELECT * FROM history WHERE trackId IN (:trackIds)")
    suspend fun findByIds(trackIds: List<String>): List<HistoryEntity>

    @Upsert
    suspend fun upsertAll(entries: List<HistoryEntity>)

    @Upsert
    suspend fun upsert(entry: HistoryEntity)

    @Query("DELETE FROM history")
    suspend fun clear()
}

/** A listening event joined onto the track it belongs to, which is all the ranking needs. */
data class ListeningEventRow(
    val trackId: String,
    val startedAt: Long,
    val playDurationMs: Long,
    val completed: Boolean,
    val title: String,
    val artist: String?,
    val channelId: String?,
    val thumbnailUrl: String?,
    val durationMs: Long?,
    val source: String,
    val addedAt: Long?,
)

@Dao
interface ListeningEventDao {

    @Insert
    suspend fun insert(event: ListeningEventEntity)

    @Query(
        "SELECT listening_events.trackId AS trackId, listening_events.startedAt AS startedAt, " +
            "listening_events.playDurationMs AS playDurationMs, " +
            "listening_events.completed AS completed, " +
            "tracks.title AS title, tracks.artist AS artist, tracks.channelId AS channelId, " +
            "tracks.thumbnailUrl AS thumbnailUrl, tracks.durationMs AS durationMs, " +
            "tracks.source AS source, tracks.addedAt AS addedAt " +
            "FROM listening_events INNER JOIN tracks ON tracks.id = listening_events.trackId " +
            "WHERE listening_events.startedAt >= :since " +
            "ORDER BY listening_events.startedAt DESC",
    )
    fun observeSince(since: Long): Flow<List<ListeningEventRow>>

    @Query("SELECT COUNT(*) FROM listening_events")
    suspend fun count(): Int

    /** The push side of a sync: everything recorded on this device that the cloud has not seen. */
    @Query("SELECT * FROM listening_events WHERE syncedAt IS NULL ORDER BY startedAt ASC LIMIT :limit")
    suspend fun unsynced(limit: Int): List<ListeningEventEntity>

    @Query("UPDATE listening_events SET syncedAt = :syncedAt WHERE eventId IN (:eventIds)")
    suspend fun markSynced(eventIds: List<String>, syncedAt: Long)

    /** The pull side. Ignoring a clash is what makes replaying the same cloud page harmless. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIgnoring(events: List<ListeningEventEntity>)

    /** Keeps the log from growing without bound; the ranking only ever looks at a recent window. */
    @Query("DELETE FROM listening_events WHERE startedAt < :before")
    suspend fun deleteBefore(before: Long)

    @Query("DELETE FROM listening_events")
    suspend fun clear()

    /** Per track: when it was last played and how many plays the log holds, for [ids] only. */
    @Query(
        "SELECT trackId, MAX(startedAt) AS lastPlayedAt, COUNT(*) AS plays FROM listening_events " +
            "WHERE trackId IN (:ids) GROUP BY trackId",
    )
    suspend fun tallies(ids: List<String>): List<ListeningTally>
}

data class ListeningTally(
    val trackId: String,
    val lastPlayedAt: Long,
    val plays: Int,
)

@Dao
interface LyricsDao {

    @Query("SELECT * FROM lyrics WHERE trackId = :trackId LIMIT 1")
    suspend fun find(trackId: String): LyricsEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: LyricsEntity)

    @Query("DELETE FROM lyrics WHERE trackId = :trackId")
    suspend fun delete(trackId: String)

    @Query("DELETE FROM lyrics")
    suspend fun deleteAll()

    /** Keeps the cache from growing without bound on a device that browses a lot. */
    @Query(
        "DELETE FROM lyrics WHERE trackId NOT IN " +
            "(SELECT trackId FROM lyrics ORDER BY fetchedAt DESC LIMIT :limit)",
    )
    suspend fun trimTo(limit: Int)
}

@Dao
interface SearchHistoryDao {

    @Query("SELECT * FROM search_history ORDER BY searchedAt DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<SearchHistoryEntity>>

    @Query("SELECT id FROM search_history WHERE `query` = :query COLLATE NOCASE LIMIT 1")
    suspend fun findIdMatching(query: String): Long?

    @Query("UPDATE search_history SET `query` = :query, searchedAt = :searchedAt WHERE id = :id")
    suspend fun promote(id: Long, query: String, searchedAt: Long)

    @Insert
    suspend fun insert(entry: SearchHistoryEntity)

    @Query(
        "DELETE FROM search_history WHERE id NOT IN " +
            "(SELECT id FROM search_history ORDER BY searchedAt DESC LIMIT :limit)",
    )
    suspend fun trimTo(limit: Int)

    @Query("DELETE FROM search_history WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM search_history")
    suspend fun clear()

    @Transaction
    suspend fun record(query: String, searchedAt: Long, limit: Int) {
        val existing = findIdMatching(query)
        if (existing == null) {
            insert(SearchHistoryEntity(query = query, searchedAt = searchedAt))
            trimTo(limit)
        } else {
            promote(existing, query, searchedAt)
        }
    }
}

data class PlaylistSummaryRow(
    val id: String,
    val title: String,
    val createdAt: Long,
    val updatedAt: Long,
    val trackCount: Int,
    val thumbnailUrl: String?,
)

data class HistoryRow(
    val id: String,
    val title: String,
    val artist: String?,
    val channelId: String?,
    val thumbnailUrl: String?,
    val durationMs: Long?,
    val source: String,
    val addedAt: Long?,
    val playedAt: Long,
    val playCount: Int,
)

@Dao
interface PlaylistDao {

    // The summary is for display; the sync marker on the row is of no interest to it.
    @RewriteQueriesToDropUnusedColumns
    @Query(
        "SELECT playlists.*, " +
            "(SELECT COUNT(*) FROM playlist_tracks WHERE playlist_tracks.playlistId = playlists.id) AS trackCount, " +
            "(SELECT tracks.thumbnailUrl FROM playlist_tracks " +
            "INNER JOIN tracks ON tracks.id = playlist_tracks.trackId " +
            "WHERE playlist_tracks.playlistId = playlists.id " +
            "ORDER BY playlist_tracks.position ASC LIMIT 1) AS thumbnailUrl " +
            "FROM playlists ORDER BY playlists.updatedAt DESC",
    )
    fun observePlaylistSummaries(): Flow<List<PlaylistSummaryRow>>

    @Query("SELECT * FROM playlists WHERE id = :playlistId")
    fun observePlaylist(playlistId: String): Flow<PlaylistEntity?>

    @Query("SELECT * FROM playlists WHERE id = :playlistId")
    suspend fun findById(playlistId: String): PlaylistEntity?

    /** Changed since the last push, or never pushed at all. */
    @Query("SELECT * FROM playlists WHERE syncedAt IS NULL OR updatedAt > syncedAt")
    suspend fun unsynced(): List<PlaylistEntity>

    @Query("UPDATE playlists SET syncedAt = :syncedAt WHERE id IN (:ids)")
    suspend fun markSynced(ids: List<String>, syncedAt: Long)

    @Query(
        "SELECT tracks.* FROM playlist_tracks " +
            "INNER JOIN tracks ON tracks.id = playlist_tracks.trackId " +
            "WHERE playlist_tracks.playlistId = :playlistId " +
            "ORDER BY playlist_tracks.position ASC",
    )
    fun observeTracks(playlistId: String): Flow<List<TrackEntity>>

    @Query("SELECT COUNT(*) FROM playlist_tracks WHERE playlistId = :playlistId")
    suspend fun countTracks(playlistId: String): Int

    /**
     * Every track in every local playlist. Playlist membership is deliberate curation, which is a
     * stronger taste signal than a play, so the recommendation profile reads it directly.
     */
    @Query(
        "SELECT DISTINCT tracks.* FROM playlist_tracks " +
            "INNER JOIN tracks ON tracks.id = playlist_tracks.trackId",
    )
    fun observeAllPlaylistTracks(): Flow<List<TrackEntity>>

    @Query("SELECT * FROM playlist_tracks WHERE playlistId = :playlistId ORDER BY position ASC")
    suspend fun crossRefs(playlistId: String): List<PlaylistTrackEntity>

    @Upsert
    suspend fun upsert(playlist: PlaylistEntity)

    @Query("UPDATE playlists SET title = :title, updatedAt = :updatedAt WHERE id = :playlistId")
    suspend fun rename(playlistId: String, title: String, updatedAt: Long)

    @Query("DELETE FROM playlists WHERE id = :playlistId")
    suspend fun delete(playlistId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCrossRefs(refs: List<PlaylistTrackEntity>)

    @Query("DELETE FROM playlist_tracks WHERE playlistId = :playlistId")
    suspend fun deleteCrossRefs(playlistId: String)

    @Query("DELETE FROM playlist_tracks WHERE playlistId = :playlistId AND trackId = :trackId")
    suspend fun deleteCrossRef(playlistId: String, trackId: String)

    @Transaction
    suspend fun replaceCrossRefs(playlistId: String, trackIds: List<String>, updatedAt: Long) {
        deleteCrossRefs(playlistId)
        insertCrossRefs(
            trackIds.mapIndexed { index, trackId ->
                PlaylistTrackEntity(playlistId = playlistId, trackId = trackId, position = index)
            },
        )
        touch(playlistId, updatedAt)
    }

    @Query("UPDATE playlists SET updatedAt = :updatedAt WHERE id = :playlistId")
    suspend fun touch(playlistId: String, updatedAt: Long)
}

@Dao
interface QueueDao {

    @Query("SELECT * FROM queue ORDER BY position ASC")
    suspend fun loadEntries(): List<QueueEntity>

    @Query("DELETE FROM queue")
    suspend fun clear()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(entries: List<QueueEntity>)

    @Transaction
    suspend fun replace(entries: List<QueueEntity>) {
        clear()
        insertAll(entries)
    }
}

@Dao
interface SettingDao {

    @Query("SELECT value FROM settings WHERE key = :key")
    suspend fun get(key: String): String?

    @Query("SELECT value FROM settings WHERE key = :key")
    fun observe(key: String): Flow<String?>

    @Upsert
    suspend fun put(setting: SettingEntity)
}


@Dao
interface NotInterestedDao {

    @Query("SELECT * FROM not_interested ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<NotInterestedEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(feedback: NotInterestedEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIgnoring(feedback: List<NotInterestedEntity>)

    @Query("DELETE FROM not_interested WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM not_interested WHERE createdAt < :before")
    suspend fun deleteBefore(before: Long)

    @Query("DELETE FROM not_interested")
    suspend fun deleteAll()

    @Query("SELECT * FROM not_interested WHERE syncedAt IS NULL")
    suspend fun unsynced(): List<NotInterestedEntity>

    @Query("UPDATE not_interested SET syncedAt = :syncedAt WHERE id IN (:ids)")
    suspend fun markSynced(ids: List<String>, syncedAt: Long)
}

@Dao
interface DeletionDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(deletion: DeletionEntity)

    @Query("SELECT * FROM deletions WHERE syncedAt IS NULL")
    suspend fun unsynced(): List<DeletionEntity>

    @Query("UPDATE deletions SET syncedAt = :syncedAt WHERE entityId IN (:ids)")
    suspend fun markSynced(ids: List<String>, syncedAt: Long)

    @Query("SELECT entityId FROM deletions WHERE entityType = :type")
    suspend fun idsOfType(type: String): List<String>
}

/** Reads and replaces the stored candidate pool. See [CandidatePoolEntity]. */
@Dao
interface CandidatePoolDao {

    @Query("SELECT * FROM candidate_pool ORDER BY position ASC")
    suspend fun load(): List<CandidatePoolEntity>

    @Query("DELETE FROM candidate_pool")
    suspend fun clear()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(candidates: List<CandidatePoolEntity>)

    /** The pool is one indivisible answer: half of an old pool next to half of a new one is not. */
    @Transaction
    suspend fun replace(candidates: List<CandidatePoolEntity>) {
        clear()
        insertAll(candidates)
    }
}
