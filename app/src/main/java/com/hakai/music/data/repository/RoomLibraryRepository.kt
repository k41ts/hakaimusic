package com.hakai.music.data.repository

import com.hakai.music.core.util.Clock
import com.hakai.music.data.local.dao.DeletionDao
import com.hakai.music.data.local.dao.FavoriteDao
import com.hakai.music.data.local.dao.HistoryDao
import com.hakai.music.data.local.dao.ListeningEventDao
import com.hakai.music.data.local.dao.PlaylistDao
import com.hakai.music.data.local.dao.PlaylistSummaryRow
import com.hakai.music.data.local.dao.QueueDao
import com.hakai.music.data.local.dao.SearchHistoryDao
import com.hakai.music.data.local.dao.SettingDao
import com.hakai.music.data.local.dao.TrackDao
import com.hakai.music.data.local.entity.DeletionEntity
import com.hakai.music.data.local.entity.FavoriteEntity
import com.hakai.music.data.local.entity.HistoryEntity
import com.hakai.music.data.local.entity.ListeningEventEntity
import com.hakai.music.data.local.entity.PlaylistEntity
import com.hakai.music.data.local.entity.PlaylistTrackEntity
import com.hakai.music.data.local.entity.QueueEntity
import com.hakai.music.data.local.entity.SettingEntity
import com.hakai.music.data.mapper.toDomain
import com.hakai.music.data.mapper.toEntity
import com.hakai.music.data.mapper.toTrack
import com.hakai.music.di.IoDispatcher
import com.hakai.music.domain.model.HistoryEntry
import com.hakai.music.domain.model.ListeningEvent
import com.hakai.music.domain.model.ListeningRecord
import com.hakai.music.domain.model.Playlist
import com.hakai.music.domain.model.QueueItem
import com.hakai.music.domain.model.QueueSnapshot
import com.hakai.music.domain.model.RepeatMode
import com.hakai.music.domain.model.SearchHistoryEntry
import com.hakai.music.domain.model.Track
import com.hakai.music.domain.ranking.TopDailyRanker
import com.hakai.music.domain.repository.LibraryRepository
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Singleton
class RoomLibraryRepository @Inject constructor(
    private val trackDao: TrackDao,
    private val favoriteDao: FavoriteDao,
    private val historyDao: HistoryDao,
    private val listeningEventDao: ListeningEventDao,
    private val playlistDao: PlaylistDao,
    private val queueDao: QueueDao,
    private val deletionDao: DeletionDao,
    private val searchHistoryDao: SearchHistoryDao,
    private val settingDao: SettingDao,
    private val clock: Clock,
    private val json: Json,
    @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : LibraryRepository {

    override fun observeFavorites(): Flow<List<Track>> =
        favoriteDao.observeFavorites().map { rows -> rows.map { it.toDomain() } }.flowOn(ioDispatcher)

    override fun observeIsFavorite(trackId: String): Flow<Boolean> =
        favoriteDao.observeIsFavorite(trackId).flowOn(ioDispatcher)

    override suspend fun setFavorite(track: Track, favorite: Boolean) = withContext(ioDispatcher) {
        if (favorite) {
            trackDao.upsertAll(listOf(track.toEntity()))
            favoriteDao.insert(FavoriteEntity(trackId = track.id, addedAt = clock.nowMillis()))
        } else {
            favoriteDao.delete(track.id)
        }
    }

    override fun observeHistory(limit: Int): Flow<List<HistoryEntry>> =
        historyDao.observeHistory(limit).map { rows -> rows.map { it.toDomain() } }.flowOn(ioDispatcher)

    override suspend fun recordPlayback(track: Track, playedAtMillis: Long) = withContext(ioDispatcher) {
        trackDao.upsertAll(listOf(track.toEntity()))
        val previous = historyDao.findById(track.id)
        historyDao.upsert(
            HistoryEntity(
                trackId = track.id,
                playedAt = playedAtMillis,
                playCount = (previous?.playCount ?: 0) + 1,
            ),
        )
    }

    override suspend fun clearHistory() = withContext(ioDispatcher) { historyDao.clear() }

    override suspend fun recordListeningEvent(event: ListeningEvent) = withContext(ioDispatcher) {
        listeningEventDao.insert(
            ListeningEventEntity(
                // Generated here, once, and never regenerated: this id is what the cloud files the
                // event under, so re-uploading it must land on the same document.
                eventId = UUID.randomUUID().toString(),
                trackId = event.trackId,
                startedAt = event.startedAtMillis,
                playDurationMs = event.playDurationMs,
                completed = event.completed,
                syncedAt = null,
            ),
        )
        listeningEventDao.deleteBefore(clock.nowMillis() - EVENT_RETENTION_MS)
    }

    /** When recommendations were last reset, here or on another device; 0 when never. */
    private fun observeTasteResetAt(): Flow<Long> =
        settingDao.observe(RoomRecommendationFeedbackRepository.TASTE_RESET_AT_KEY)
            .map { it?.toLongOrNull() ?: 0L }

    override fun observeListeningLog(sinceMillis: Long): Flow<List<ListeningRecord>> =
        combine(observeWholeListeningLog(sinceMillis), observeTasteResetAt()) { records, resetAt ->
            records.filter { it.event.startedAtMillis >= resetAt }
        }

    override fun observeWholeListeningLog(sinceMillis: Long): Flow<List<ListeningRecord>> =
        listeningEventDao.observeSince(sinceMillis)
            .map { rows ->
                rows.map { row ->
                    ListeningRecord(
                        event = ListeningEvent(
                            trackId = row.trackId,
                            startedAtMillis = row.startedAt,
                            playDurationMs = row.playDurationMs,
                            completed = row.completed,
                        ),
                        track = row.toTrack(),
                    )
                }
            }
            .flowOn(ioDispatcher)

    override fun observeTopDaily(limit: Int): Flow<List<Track>> =
        combine(
            listeningEventDao.observeSince(clock.nowMillis() - TopDailyRanker.WINDOW_MS),
            observeTasteResetAt(),
        ) { all, resetAt -> all.filter { it.startedAt >= resetAt } }
            .map { rows ->
                TopDailyRanker.rank(
                    events = rows.map {
                        ListeningEvent(it.trackId, it.startedAt, it.playDurationMs, it.completed)
                    },
                    tracks = rows.associate { it.trackId to it.toTrack() },
                    nowMillis = clock.nowMillis(),
                    limit = limit,
                )
            }
            .flowOn(ioDispatcher)

    override fun observeSearchHistory(limit: Int): Flow<List<SearchHistoryEntry>> =
        searchHistoryDao.observeRecent(limit)
            .map { rows -> rows.map { SearchHistoryEntry(it.id, it.query, it.searchedAt) } }
            .flowOn(ioDispatcher)

    override suspend fun recordSearch(query: String) = withContext(ioDispatcher) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@withContext
        searchHistoryDao.record(trimmed, clock.nowMillis(), SEARCH_HISTORY_LIMIT)
    }

    override suspend fun deleteSearch(id: Long) = withContext(ioDispatcher) {
        searchHistoryDao.delete(id)
    }

    override suspend fun clearSearchHistory() = withContext(ioDispatcher) { searchHistoryDao.clear() }

    override fun observePlaylists(): Flow<List<Playlist>> =
        playlistDao.observePlaylistSummaries()
            .map { rows -> rows.map { it.toDomain() } }
            .flowOn(ioDispatcher)

    override fun observeAllPlaylistTracks(): Flow<List<Track>> =
        playlistDao.observeAllPlaylistTracks()
            .map { rows -> rows.map { it.toDomain() } }
            .flowOn(ioDispatcher)

    override fun observePlaylist(playlistId: String): Flow<Playlist?> =
        combine(
            playlistDao.observePlaylist(playlistId),
            playlistDao.observeTracks(playlistId),
        ) { entity, tracks ->
            entity?.toDomain(tracks.map { it.toDomain() })
        }.flowOn(ioDispatcher)

    override suspend fun createPlaylist(title: String, tracks: List<Track>): String =
        withContext(ioDispatcher) {
            val now = clock.nowMillis()
            val id = UUID.randomUUID().toString()
            playlistDao.upsert(PlaylistEntity(id = id, title = title, createdAt = now, updatedAt = now))
            if (tracks.isNotEmpty()) addTracksInternal(id, tracks, now)
            id
        }

    override suspend fun renamePlaylist(playlistId: String, title: String) = withContext(ioDispatcher) {
        playlistDao.rename(playlistId, title, clock.nowMillis())
    }

    /**
     * A deletion has to be remembered, not just performed. Without a tombstone the next cloud pull
     * would find the playlist still there and hand it straight back.
     */
    override suspend fun deletePlaylist(playlistId: String) = withContext(ioDispatcher) {
        playlistDao.delete(playlistId)
        deletionDao.upsert(
            DeletionEntity(
                entityId = playlistId,
                entityType = PLAYLIST_DELETION_TYPE,
                deletedAt = clock.nowMillis(),
                syncedAt = null,
            ),
        )
    }

    override suspend fun addToPlaylist(playlistId: String, tracks: List<Track>) =
        withContext(ioDispatcher) { addTracksInternal(playlistId, tracks, clock.nowMillis()) }

    override suspend fun removeFromPlaylist(playlistId: String, trackId: String) =
        withContext(ioDispatcher) {
            playlistDao.deleteCrossRef(playlistId, trackId)
            val remaining = playlistDao.crossRefs(playlistId).map { it.trackId }
            playlistDao.replaceCrossRefs(playlistId, remaining, clock.nowMillis())
        }

    override suspend fun movePlaylistTrack(playlistId: String, from: Int, to: Int) =
        withContext(ioDispatcher) {
            val ids = playlistDao.crossRefs(playlistId).map { it.trackId }.toMutableList()
            if (from !in ids.indices || to !in ids.indices) return@withContext
            ids.add(to, ids.removeAt(from))
            playlistDao.replaceCrossRefs(playlistId, ids, clock.nowMillis())
        }

    override suspend fun saveQueue(snapshot: QueueSnapshot) = withContext(ioDispatcher) {
        trackDao.upsertAll(snapshot.items.map { it.track.toEntity() })
        queueDao.replace(
            snapshot.items.mapIndexed { index, item ->
                QueueEntity(uid = item.uid, position = index, trackId = item.track.id)
            },
        )
        settingDao.put(
            SettingEntity(
                key = KEY_QUEUE_CURSOR,
                value = json.encodeToString(snapshot.toCursor()),
            ),
        )
    }

    override suspend fun loadQueue(): QueueSnapshot = withContext(ioDispatcher) {
        val entries = queueDao.loadEntries()
        if (entries.isEmpty()) return@withContext QueueSnapshot.EMPTY
        val tracksById = trackDao.findByIds(entries.map { it.trackId }).associateBy { it.id }
        val cursor = settingDao.get(KEY_QUEUE_CURSOR)
            ?.let { runCatching { json.decodeFromString<QueueCursor>(it) }.getOrNull() }
            ?: QueueCursor()
        val suggested = cursor.suggestedUids.toSet()
        val items = entries.mapNotNull { entry ->
            tracksById[entry.trackId]?.let {
                QueueItem(uid = entry.uid, track = it.toDomain(), suggested = entry.uid in suggested)
            }
        }
        QueueSnapshot(
            items = items,
            currentIndex = cursor.currentIndex.coerceIn(-1, items.lastIndex),
            positionMs = cursor.positionMs,
            repeatMode = RepeatMode.entries.firstOrNull { it.name == cursor.repeatMode } ?: RepeatMode.OFF,
            shuffleEnabled = cursor.shuffleEnabled,
        )
    }

    /**
     * Adding a track already in the playlist is a no-op, not a second row. The database enforces
     * the same rule with a unique index; filtering here is what turns "already there" into silence
     * instead of a constraint failure.
     */
    private suspend fun addTracksInternal(playlistId: String, tracks: List<Track>, now: Long) {
        val existing = playlistDao.crossRefs(playlistId).map { it.trackId }.toSet()
        val fresh = tracks.distinctBy { it.id }.filterNot { it.id in existing }
        if (fresh.isEmpty()) return
        trackDao.upsertAll(fresh.map { it.toEntity() })
        val start = playlistDao.countTracks(playlistId)
        playlistDao.insertCrossRefs(
            fresh.mapIndexed { index, track ->
                PlaylistTrackEntity(playlistId = playlistId, trackId = track.id, position = start + index)
            },
        )
        playlistDao.touch(playlistId, now)
    }

    private fun PlaylistSummaryRow.toDomain() = Playlist(
        id = id,
        title = title,
        author = null,
        thumbnailUrl = thumbnailUrl,
        trackCount = trackCount,
        tracks = emptyList(),
        continuation = null,
        isLocal = true,
    )

    private fun PlaylistEntity.toDomain(tracks: List<Track>) = Playlist(
        id = id,
        title = title,
        author = null,
        thumbnailUrl = tracks.firstOrNull()?.thumbnailUrl,
        trackCount = tracks.size,
        tracks = tracks,
        continuation = null,
        isLocal = true,
    )

    private fun QueueSnapshot.toCursor() = QueueCursor(
        currentIndex = currentIndex,
        positionMs = positionMs,
        repeatMode = repeatMode.name,
        shuffleEnabled = shuffleEnabled,
        suggestedUids = items.filter { it.suggested }.map { it.uid },
    )

    @Serializable
    private data class QueueCursor(
        val currentIndex: Int = -1,
        val positionMs: Long = 0L,
        val repeatMode: String = RepeatMode.OFF.name,
        val shuffleEnabled: Boolean = false,
        /** Uids of the songs Up next added on its own, so a restored queue can still swap them. */
        val suggestedUids: List<Long> = emptyList(),
    )

    private companion object {
        /** Matches `FirestoreUserDataSource.TYPE_PLAYLIST`; kept as a constant to avoid a data-layer
         * dependency on the cloud source from the local one. */
        const val PLAYLIST_DELETION_TYPE = "playlist"

        const val KEY_QUEUE_CURSOR = "queue_cursor"
        const val SEARCH_HISTORY_LIMIT = 200

        /** Two ranking windows of log. Older events can no longer influence any score. */
        /** A little over a year, so the yearly Wrapped has the whole year to count. */
        const val EVENT_RETENTION_MS = 400L * 24 * 60 * 60 * 1000
    }
}
