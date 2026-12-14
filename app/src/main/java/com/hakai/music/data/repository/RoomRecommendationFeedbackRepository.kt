package com.hakai.music.data.repository

import com.hakai.music.core.util.Clock
import com.hakai.music.data.local.dao.CandidatePoolDao
import com.hakai.music.data.local.dao.ListeningEventDao
import com.hakai.music.data.local.dao.NotInterestedDao
import com.hakai.music.data.local.dao.SettingDao
import com.hakai.music.data.local.entity.SettingEntity
import com.hakai.music.data.local.entity.DeletionEntity
import com.hakai.music.data.local.dao.DeletionDao
import com.hakai.music.data.local.entity.NotInterestedEntity
import com.hakai.music.di.IoDispatcher
import com.hakai.music.domain.model.NotInterestedFeedback
import com.hakai.music.domain.model.RecommendationSection
import com.hakai.music.domain.model.Track
import com.hakai.music.domain.repository.RecommendationFeedbackRepository
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

@Singleton
class RoomRecommendationFeedbackRepository @Inject constructor(
    private val notInterestedDao: NotInterestedDao,
    private val deletionDao: DeletionDao,
    private val listeningEventDao: ListeningEventDao,
    private val candidatePoolDao: CandidatePoolDao,
    private val settingDao: SettingDao,
    private val clock: Clock,
    @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : RecommendationFeedbackRepository {

    override fun observeNotInterested(): Flow<List<NotInterestedFeedback>> =
        notInterestedDao.observeAll()
            .map { rows -> rows.map { it.toDomain() } }
            .flowOn(ioDispatcher)

    override suspend fun resetTaste() = withContext(ioDispatcher) {
        val now = clock.nowMillis()
        // Written first: if the wipe below is interrupted, the next sync still applies the reset.
        settingDao.put(SettingEntity(TASTE_RESET_AT_KEY, now.toString()))
        listeningEventDao.deleteBefore(now + 1)
        notInterestedDao.deleteAll()
        // The stored pool was fetched for the old taste; Home rebuilds it from the fresh start.
        candidatePoolDao.clear()
    }

    override suspend fun markNotInterested(
        track: Track,
        section: RecommendationSection,
    ): NotInterestedFeedback = withContext(ioDispatcher) {
        val feedback = NotInterestedFeedback(
            id = UUID.randomUUID().toString(),
            trackId = track.id,
            artist = track.artist,
            createdAtMillis = clock.nowMillis(),
            section = section,
        )
        notInterestedDao.upsert(
            NotInterestedEntity(
                id = feedback.id,
                trackId = feedback.trackId,
                artist = feedback.artist,
                createdAt = feedback.createdAtMillis,
                section = feedback.section.name,
                syncedAt = null,
            ),
        )
        feedback
    }

    /**
     * An undo has to travel too. Deleting the row alone would leave the verdict standing in the
     * cloud, and the next pull would hand it back.
     */
    override suspend fun undo(feedbackId: String) = withContext(ioDispatcher) {
        notInterestedDao.delete(feedbackId)
        deletionDao.upsert(
            DeletionEntity(
                entityId = feedbackId,
                entityType = DELETION_TYPE,
                deletedAt = clock.nowMillis(),
                syncedAt = null,
            ),
        )
    }

    private fun NotInterestedEntity.toDomain() = NotInterestedFeedback(
        id = id,
        trackId = trackId,
        artist = artist,
        createdAtMillis = createdAt,
        section = RecommendationSection.entries.firstOrNull { it.name == section }
            ?: RecommendationSection.DISCOVERY,
    )

    companion object {
        const val DELETION_TYPE = "not_interested"

        /** The last reset made on this device, kept until the cloud has it. Read by the sync pass. */
        const val TASTE_RESET_AT_KEY = "taste_reset_at"
    }
}
