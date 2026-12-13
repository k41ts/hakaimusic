package com.hakai.music.data.local

import com.hakai.music.core.logging.HakaiLog
import com.hakai.music.core.logging.LogArea
import com.hakai.music.core.util.Clock
import com.hakai.music.data.local.dao.CandidatePoolDao
import com.hakai.music.data.local.dao.SettingDao
import com.hakai.music.data.local.entity.CandidatePoolEntity
import com.hakai.music.data.local.entity.SettingEntity
import com.hakai.music.domain.model.Track
import com.hakai.music.domain.model.TrackSource
import com.hakai.music.domain.recommendation.Candidate
import com.hakai.music.domain.recommendation.CandidateSource
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The candidate pool as it survives a restart.
 *
 * The pool is what makes Home slow to appear: on a personalised profile it costs up to ten
 * catalogue requests, and until the slowest returned there was nothing to rank and nothing to
 * show. Kept on disk, a relaunch ranks the stored pool immediately and only goes back to the
 * network when the pool no longer answers the questions the profile is asking, or has gone stale.
 *
 * The signature it was stored under is kept alongside it, because a pool fetched for one set of
 * seeds says nothing about a different set.
 */
@Singleton
class CandidatePoolStore @Inject constructor(
    private val dao: CandidatePoolDao,
    private val settingDao: SettingDao,
    private val clock: Clock,
) {

    /** What was stored, or null when there is nothing usable for [signature]. */
    suspend fun load(signature: String): StoredPool? {
        if (settingDao.get(KEY_SIGNATURE) != signature) return null
        val fetchedAt = settingDao.get(KEY_FETCHED_AT)?.toLongOrNull() ?: return null
        val candidates = dao.load().map { it.toCandidate() }
        if (candidates.isEmpty()) return null
        val age = clock.nowMillis() - fetchedAt
        HakaiLog.info(LogArea.SEARCH) { "candidate pool restored: ${candidates.size} age=${age}ms" }
        return StoredPool(candidates = candidates, stale = age !in 0..<MAX_AGE_MS)
    }

    suspend fun save(signature: String, candidates: List<Candidate>) {
        dao.replace(candidates.mapIndexed { index, candidate -> candidate.toEntity(index) })
        settingDao.put(SettingEntity(KEY_SIGNATURE, signature))
        settingDao.put(SettingEntity(KEY_FETCHED_AT, clock.nowMillis().toString()))
    }

    /**
     * A stored pool and whether it is old enough to be worth replacing. Stale is not unusable: it
     * is shown first and refreshed behind, which is the whole point of storing it.
     */
    data class StoredPool(val candidates: List<Candidate>, val stale: Boolean)

    private fun Candidate.toEntity(position: Int) = CandidatePoolEntity(
        trackId = track.id,
        position = position,
        title = track.title,
        artist = track.artist,
        channelId = track.channelId,
        thumbnailUrl = track.thumbnailUrl,
        durationMs = track.durationMs,
        trackSource = track.source.name,
        sources = sources.joinToString(",") { it.name },
        seeds = seeds.joinToString("\t"),
    )

    private fun CandidatePoolEntity.toCandidate() = Candidate(
        track = Track(
            id = trackId,
            title = title,
            artist = artist,
            channelId = channelId,
            thumbnailUrl = thumbnailUrl,
            durationMs = durationMs,
            source = runCatching { TrackSource.valueOf(trackSource) }.getOrDefault(TrackSource.YOUTUBE),
            addedAt = null,
        ),
        // An unknown name means the enum changed under a stored row; dropping it costs the
        // candidate one source, which the ranker already tolerates.
        sources = sources.split(",")
            .mapNotNull { name -> CandidateSource.entries.firstOrNull { it.name == name } }
            .toSet(),
        seeds = seeds.split("\t").filter { it.isNotEmpty() }.toSet(),
    )

    private companion object {
        const val KEY_SIGNATURE = "candidate_pool_signature"
        const val KEY_FETCHED_AT = "candidate_pool_fetched_at"

        /**
         * How long a stored pool is served without going back to the catalogue. Long enough that
         * a few launches in an evening cost nothing, short enough that the catalogue's own idea of
         * what is new still reaches Home the same day.
         */
        const val MAX_AGE_MS = 6 * 60 * 60 * 1000L
    }
}
