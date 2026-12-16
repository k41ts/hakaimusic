package com.hakai.music.domain.repository

import com.hakai.music.domain.model.Track
import com.hakai.music.domain.model.UpNextMode
import com.hakai.music.domain.recommendation.RankedRecommendations
import com.hakai.music.domain.recommendation.RecommendationExplanation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * What Home shows, and how honest it is allowed to be about it.
 *
 * [personalized] is false until there is enough listening to rank anything by, and the UI must say
 * so: a fallback row of generally popular music is not this listener's Top Daily and is never
 * labelled as if it were.
 */
data class Recommendations(
    val topDaily: List<Track>,
    val curated: List<Track>,
    val personalized: Boolean,
    /**
     * Why each recommendation is there. Carried for the debug surface and for future
     * "Because you listen to …" labels; raw scores are never shown to users.
     */
    val explanations: List<RecommendationExplanation> = emptyList(),
)

/**
 * The local recommendation engine.
 *
 * One pipeline serves every surface — signals → taste profile → candidate generation → filtering →
 * ranking → diversity and exploration. Surfaces differ only in their parameters, never in their
 * algorithm.
 *
 * Everything it needs is on the device: the listening log, favourites, playlists, searches and
 * feedback, plus the catalogue the app already searches. No account, no sync, no remote ranking
 * service, and no data about other listeners — see `docs/reference/recommendations.md` for what
 * that rules out.
 */
interface RecommendationRepository {

    /**
     * Recomputes whenever any signal moves. Playing a track from a new artist updates the log, which
     * updates the profile, which refreshes the candidate pool — with no restart and no manual
     * refresh anywhere in the chain.
     */
    fun observeRecommendations(topDailyLimit: Int, curatedLimit: Int): Flow<Recommendations>

    /**
     * Context-aware recommendations for one track: what to listen to after this.
     *
     * The same engine, ranked with the seed's own artist, language and style as session context, so
     * the answer follows what is playing now rather than the long-term profile alone.
     */
    suspend fun youMightAlsoLike(seed: Track, limit: Int): RankedRecommendations

    /**
     * What should play after [seed].
     *
     * The strictest surface, because a queue plays without being chosen: other uploads of the same
     * song are removed, non-music is held to a higher bar, and the same artist is spread out rather
     * than stacked. It is a recommendation surface, not a mirror of whatever list the user tapped.
     */
    suspend fun queueFor(seed: Track, limit: Int): RankedRecommendations

    /**
     * What should play after [seed], narrowed by what the listener asked Up next for:
     * [UpNextMode.SIMILAR] keeps the queue's picks by other artists, [UpNextMode.ARTIST] is more by
     * the seed's own artist. A seed whose artist cannot be read gets the similar picks either way.
     */
    suspend fun queueFor(seed: Track, limit: Int, mode: UpNextMode): RankedRecommendations

    /**
     * The reasoning behind the most recent queue that was built.
     *
     * A queue is generated on demand rather than observed, so without this the debug surface could
     * only ever explain Home — and the queue is the surface whose ordering is hardest to reason
     * about from the outside.
     */
    val lastQueueExplanations: StateFlow<List<RecommendationExplanation>>
}
