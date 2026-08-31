package com.hakai.music.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.hakai.music.data.local.entity.FavoriteEntity
import com.hakai.music.data.local.entity.HistoryEntity
import com.hakai.music.data.local.entity.ListeningEventEntity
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

    /** Keeps the log from growing without bound; the ranking only ever looks at a recent window. */
    @Query("DELETE FROM listening_events WHERE startedAt < :before")
    suspend fun deleteBefore(before: Long)

    @Query("DELETE FROM listening_events")
    suspend fun clear()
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

    @Query(
        "SELECT tracks.* FROM playlist_tracks " +
            "INNER JOIN tracks ON tracks.id = playlist_tracks.trackId " +
            "WHERE playlist_tracks.playlistId = :playlistId " +
            "ORDER BY playlist_tracks.position ASC",
    )
    fun observeTracks(playlistId: String): Flow<List<TrackEntity>>

    @Query("SELECT COUNT(*) FROM playlist_tracks WHERE playlistId = :playlistId")
    suspend fun countTracks(playlistId: String): Int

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

    @Upsert
    suspend fun put(setting: SettingEntity)
}
