package com.hakai.music.data.sync

import com.hakai.music.core.logging.HakaiLog
import com.hakai.music.core.logging.LogArea
import com.hakai.music.core.util.Clock
import com.hakai.music.data.cloud.CloudDeletion
import com.hakai.music.data.cloud.CloudListeningEvent
import com.hakai.music.data.cloud.CloudNotInterested
import com.hakai.music.data.cloud.CloudPlaylist
import com.hakai.music.data.cloud.CloudTrack
import com.hakai.music.data.cloud.FirestoreUserDataSource
import com.hakai.music.data.local.dao.DeletionDao
import com.hakai.music.data.local.dao.HistoryDao
import com.hakai.music.data.local.dao.ListeningEventDao
import com.hakai.music.data.local.dao.NotInterestedDao
import com.hakai.music.data.local.dao.PlaylistDao
import com.hakai.music.data.local.dao.SettingDao
import com.hakai.music.data.repository.RoomRecommendationFeedbackRepository
import com.hakai.music.data.local.dao.TrackDao
import com.hakai.music.data.local.entity.DeletionEntity
import com.hakai.music.data.local.entity.HistoryEntity
import com.hakai.music.data.local.entity.ListeningEventEntity
import com.hakai.music.data.local.entity.NotInterestedEntity
import com.hakai.music.data.local.entity.PlaylistEntity
import com.hakai.music.data.local.entity.SettingEntity
import com.hakai.music.data.local.entity.TrackEntity
import com.hakai.music.di.IoDispatcher
import com.hakai.music.domain.model.TrackSource
import com.hakai.music.domain.repository.AuthRepository
import com.hakai.music.domain.repository.CloudSyncRepository
import com.hakai.music.domain.repository.SyncStatus
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The reconciliation pass: pull what the cloud has, then push what this device has.
 *
 * **Conflict strategy — last write wins, per playlist, on `updatedAt`.** A playlist is one document
 * including its ordered membership, so two devices editing the same playlist resolve to whichever
 * edit is newer, whole. That is deliberate for a prototype: per-track merging of two divergent
 * orderings needs either operational transforms or a change log, and both are far more machinery
 * than this app has any use for. Two devices editing *different* playlists never conflict at all.
 *
 * The listening log and the feedback log never conflict: both are append-only, and both carry
 * client-generated ids, so the same record is always the same document.
 *
 * **First sign-in** runs this same pass. Local rows have never been pushed, so all of them go up;
 * cloud rows come down and only overwrite a local playlist that is genuinely older. Nothing local is
 * discarded to make room for the cloud copy.
 */
@Singleton
class DefaultCloudSyncRepository @Inject constructor(
    private val authRepository: AuthRepository,
    private val remote: FirestoreUserDataSource,
    private val playlistDao: PlaylistDao,
    private val trackDao: TrackDao,
    private val listeningEventDao: ListeningEventDao,
    private val historyDao: HistoryDao,
    private val notInterestedDao: NotInterestedDao,
    private val deletionDao: DeletionDao,
    private val settingDao: SettingDao,
    private val clock: Clock,
    @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : CloudSyncRepository {

    private val _status = MutableStateFlow(SyncStatus.DISABLED)
    override val status: StateFlow<SyncStatus> = _status.asStateFlow()

    private val _lastSyncedAtMillis = MutableStateFlow<Long?>(null)
    override val lastSyncedAtMillis: StateFlow<Long?> = _lastSyncedAtMillis.asStateFlow()

    /** One pass at a time. Two overlapping passes would push the same rows twice over. */
    private val lock = Mutex()

    override suspend fun syncNow(): Boolean = lock.withLock {
        val uid = authRepository.account.value?.uid
        if (uid == null || !remote.isAvailable) {
            _status.value = SyncStatus.DISABLED
            return@withLock false
        }

        _status.value = SyncStatus.SYNCING
        try {
            withContext(ioDispatcher) {
                pull(uid)
                push(uid)
            }
            _lastSyncedAtMillis.value = clock.nowMillis()
            _status.value = SyncStatus.SYNCED
            HakaiLog.info(LogArea.CLOUD) { "sync complete" }
            true
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (failure: Exception) {
            // A failed sync is a non-event for the user: the local database is untouched and the
            // app carries on. The next attempt picks up exactly where this one stopped.
            HakaiLog.warn(LogArea.CLOUD, "sync failed", failure)
            _status.value = SyncStatus.FAILED
            false
        }
    }

    private suspend fun pull(uid: String) {
        // Deletions first, so a playlist deleted elsewhere is not written back a moment later.
        remote.deletions(uid).forEach { deletion ->
            when (deletion.entityType) {
                FirestoreUserDataSource.TYPE_PLAYLIST -> playlistDao.delete(deletion.entityId)
                FirestoreUserDataSource.TYPE_NOT_INTERESTED ->
                    notInterestedDao.delete(deletion.entityId)
            }
            // Recorded locally as already-synced: this device now agrees, and has nothing to say.
            deletionDao.upsert(
                DeletionEntity(
                    entityId = deletion.entityId,
                    entityType = deletion.entityType,
                    deletedAt = deletion.deletedAt,
                    syncedAt = clock.nowMillis(),
                ),
            )
        }

        // A recommendations reset made elsewhere: forget what this device learned before it,
        // including anything not pushed yet, so none of it comes back on the push below. A reset
        // made here and not yet in the cloud wins when it is newer, and is written up now.
        val remoteResetAt = remote.tasteResetAt(uid) ?: 0L
        val localResetAt = settingDao.get(RoomRecommendationFeedbackRepository.TASTE_RESET_AT_KEY)
            ?.toLongOrNull() ?: 0L
        if (localResetAt > remoteResetAt) remote.writeTasteResetAt(uid, localResetAt)
        if (remoteResetAt > localResetAt) {
            settingDao.put(
                SettingEntity(RoomRecommendationFeedbackRepository.TASTE_RESET_AT_KEY, remoteResetAt.toString()),
            )
        }
        val resetAt = maxOf(remoteResetAt, localResetAt)
        // Listening before the reset stays for Wrapped; the taste profile skips it by itself.
        if (resetAt > 0L) notInterestedDao.deleteBefore(resetAt)

        val deletedLocally = deletionDao.idsOfType(FirestoreUserDataSource.TYPE_PLAYLIST).toSet()
        remote.playlists(uid).forEach { cloud ->
            if (cloud.id in deletedLocally) return@forEach
            val local = playlistDao.findById(cloud.id)
            if (local != null && local.updatedAt >= cloud.updatedAt) return@forEach
            applyPlaylist(cloud)
        }

        pullListening(uid)

        val deletedFeedback = deletionDao
            .idsOfType(FirestoreUserDataSource.TYPE_NOT_INTERESTED)
            .toSet()
        notInterestedDao.insertAllIgnoring(
            remote.notInterested(uid)
                .filterNot { it.id in deletedFeedback || it.createdAt < resetAt }
                .map { feedback ->
                    NotInterestedEntity(
                        id = feedback.id,
                        trackId = feedback.trackId,
                        artist = feedback.artist,
                        createdAt = feedback.createdAt,
                        section = feedback.section,
                        syncedAt = clock.nowMillis(),
                    )
                },
        )
    }

    /**
     * Plays made on the web or on another phone.
     *
     * After the first pull only what started since the last one is read, less a margin for a
     * device that was offline and uploads its plays late. Those plays also go into this phone's
     * history, which is a separate table from the log: without that, songs played elsewhere count
     * for Wrapped and recommendations here but never show up under Recently played.
     */
    private suspend fun pullListening(uid: String) {
        val watermarkKey = "$EVENTS_PULLED_THROUGH_KEY:$uid"
        val pulledThrough = settingDao.get(watermarkKey)?.toLongOrNull()
        val cloudEvents = remote.listeningEvents(
            uid,
            EVENT_PULL_LIMIT,
            since = pulledThrough?.let { it - LATE_UPLOAD_MARGIN_MS },
        )
        if (cloudEvents.isEmpty()) return

        // The track has to exist before the event that points at it: the log is foreign-keyed to
        // it, and an insert for a missing track is an error rather than a skipped row. An event
        // with no track snapshot and no local row is left out instead of failing the whole pass.
        trackDao.upsertAll(cloudEvents.mapNotNull { it.track?.toEntity() })
        val knownTracks = trackDao.findByIds(cloudEvents.map { it.trackId }.distinct())
            .mapTo(HashSet()) { it.id }
        val usable = cloudEvents.filter { it.trackId in knownTracks }
        listeningEventDao.insertAllIgnoring(
            usable.map { event ->
                ListeningEventEntity(
                    eventId = event.eventId,
                    trackId = event.trackId,
                    startedAt = event.startedAt,
                    playDurationMs = event.playDurationMs,
                    completed = event.completed,
                    syncedAt = clock.nowMillis(),
                )
            },
        )
        foldListeningIntoHistory(historyDao, listeningEventDao, usable.map { it.trackId }.distinct())
        settingDao.put(SettingEntity(watermarkKey, cloudEvents.maxOf { it.startedAt }.toString()))
    }

    private suspend fun applyPlaylist(cloud: CloudPlaylist) {
        trackDao.upsertAll(cloud.tracks.map { it.toEntity() })
        playlistDao.upsert(
            PlaylistEntity(
                id = cloud.id,
                title = cloud.title,
                createdAt = cloud.createdAt,
                updatedAt = cloud.updatedAt,
                syncedAt = clock.nowMillis(),
            ),
        )
        // Deduplicated here as well as on the way up, so playlistId + trackId stays unique whatever
        // an older client may have written.
        playlistDao.replaceCrossRefs(cloud.id, cloud.trackIds.distinct(), cloud.updatedAt)
        playlistDao.markSynced(listOf(cloud.id), clock.nowMillis())
    }

    private suspend fun push(uid: String) {
        val now = clock.nowMillis()

        val playlists = playlistDao.unsynced()
        playlists.forEach { playlist ->
            val trackIds = playlistDao.crossRefs(playlist.id).map { it.trackId }.distinct()
            val tracks = trackDao.findByIds(trackIds)
            remote.writePlaylist(
                uid,
                CloudPlaylist(
                    id = playlist.id,
                    title = playlist.title,
                    createdAt = playlist.createdAt,
                    updatedAt = playlist.updatedAt,
                    trackIds = trackIds,
                    tracks = tracks.map { it.toCloudTrack() },
                ),
            )
        }
        if (playlists.isNotEmpty()) playlistDao.markSynced(playlists.map { it.id }, now)

        val events = listeningEventDao.unsynced(EVENT_PUSH_LIMIT)
        if (events.isNotEmpty()) {
            val tracks = trackDao.findByIds(events.map { it.trackId }.distinct()).associateBy { it.id }
            remote.writeListeningEvents(
                uid,
                events.map { event ->
                    CloudListeningEvent(
                        eventId = event.eventId,
                        trackId = event.trackId,
                        startedAt = event.startedAt,
                        playDurationMs = event.playDurationMs,
                        completed = event.completed,
                        track = tracks[event.trackId]?.toCloudTrack(),
                    )
                },
            )
            listeningEventDao.markSynced(events.map { it.eventId }, now)
        }

        val feedback = notInterestedDao.unsynced()
        if (feedback.isNotEmpty()) {
            remote.writeNotInterested(
                uid,
                feedback.map {
                    CloudNotInterested(it.id, it.trackId, it.artist, it.createdAt, it.section)
                },
            )
            notInterestedDao.markSynced(feedback.map { it.id }, now)
        }

        val deletions = deletionDao.unsynced()
        if (deletions.isNotEmpty()) {
            remote.writeDeletions(
                uid,
                deletions.map { CloudDeletion(it.entityId, it.entityType, it.deletedAt) },
            )
            deletionDao.markSynced(deletions.map { it.entityId }, now)
        }
    }

    private fun CloudTrack.toEntity() = TrackEntity(
        id = id,
        title = title,
        artist = artist,
        channelId = channelId,
        thumbnailUrl = thumbnailUrl,
        durationMs = durationMs,
        source = TrackSource.YOUTUBE.name,
        addedAt = null,
    )

    private fun TrackEntity.toCloudTrack() = CloudTrack(
        id = id,
        title = title,
        artist = artist,
        channelId = channelId,
        thumbnailUrl = thumbnailUrl,
        durationMs = durationMs,
    )

    private companion object {
        /** A batch, not the whole history: a sync is meant to finish, not to page forever. */
        const val EVENT_PUSH_LIMIT = 400
        const val EVENT_PULL_LIMIT = 1_000L

        /** Where the last pull stopped, per account, so the next one reads only newer plays. */
        const val EVENTS_PULLED_THROUGH_KEY = "cloud_events_pulled_through"

        /** How far before that point a pull reaches back, for plays a device uploaded late. */
        const val LATE_UPLOAD_MARGIN_MS = 3L * 24 * 60 * 60 * 1000
    }
}

/**
 * Brings the history rows of [trackIds] up to what the listening log holds. Taking the larger of
 * each value keeps it idempotent: running it again, or over plays this phone already counted when
 * they started, changes nothing.
 */
internal suspend fun foldListeningIntoHistory(
    historyDao: HistoryDao,
    listeningEventDao: ListeningEventDao,
    trackIds: List<String>,
) {
    // Below SQLite's bound-variable limit on the oldest supported Android versions.
    trackIds.chunked(500).forEach { ids ->
        val existing = historyDao.findByIds(ids).associateBy { it.trackId }
        val updated = listeningEventDao.tallies(ids).mapNotNull { tally ->
            val row = existing[tally.trackId]
            val playedAt = maxOf(row?.playedAt ?: 0L, tally.lastPlayedAt)
            val playCount = maxOf(row?.playCount ?: 0, tally.plays)
            if (row != null && row.playedAt == playedAt && row.playCount == playCount) return@mapNotNull null
            HistoryEntity(trackId = tally.trackId, playedAt = playedAt, playCount = playCount)
        }
        if (updated.isNotEmpty()) historyDao.upsertAll(updated)
    }
}
