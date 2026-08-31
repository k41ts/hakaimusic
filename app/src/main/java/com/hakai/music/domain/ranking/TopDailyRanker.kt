package com.hakai.music.domain.ranking

import com.hakai.music.domain.model.ListeningEvent
import com.hakai.music.domain.model.Track
import kotlin.math.min

/**
 * Ranks a listening log into the Top Daily row.
 *
 * Deliberately arithmetic rather than learned: every number here is one a person can be shown and
 * argue with. The score is the sum of four independent signals, each capped so no single one can
 * dominate:
 *
 *  - **recency** — how recently the track was last heard, decaying linearly over [WINDOW_MS];
 *  - **frequency** — how often it was played in the window;
 *  - **engagement** — how many of those plays were meaningful rather than skipped past;
 *  - **artist affinity** — how much of the window's meaningful listening went to its artist.
 *
 * A play is meaningful when it ran for [MEANINGFUL_MS] or reached the end. That is what separates
 * "listened to" from "skipped through while looking for something else".
 */
object TopDailyRanker {

    const val WINDOW_MS: Long = 7L * 24 * 60 * 60 * 1000
    const val MEANINGFUL_MS: Long = 30_000

    private const val RECENCY_WEIGHT = 1.0
    private const val FREQUENCY_WEIGHT = 1.0
    private const val ENGAGEMENT_WEIGHT = 1.0
    private const val AFFINITY_WEIGHT = 0.5
    private const val FREQUENCY_SATURATION = 8.0
    private const val ENGAGEMENT_SATURATION = 5.0

    fun isMeaningful(event: ListeningEvent): Boolean =
        event.completed || event.playDurationMs >= MEANINGFUL_MS

    /**
     * @param events the log window, in any order.
     * @param tracks the track each event refers to, keyed by id. Events with no track are dropped.
     */
    fun rank(
        events: List<ListeningEvent>,
        tracks: Map<String, Track>,
        nowMillis: Long,
        limit: Int,
    ): List<Track> {
        val known = events.filter { tracks.containsKey(it.trackId) }
        if (known.isEmpty()) return emptyList()

        val meaningfulByArtist = known.filter(::isMeaningful)
            .groupingBy { tracks.getValue(it.trackId).artist.orEmpty() }
            .eachCount()
        val meaningfulTotal = meaningfulByArtist.values.sum().toDouble()

        return known.groupBy { it.trackId }
            .map { (trackId, forTrack) ->
                val track = tracks.getValue(trackId)
                val artist = track.artist.orEmpty()
                val affinity = if (artist.isBlank() || meaningfulTotal == 0.0) {
                    0.0
                } else {
                    (meaningfulByArtist[artist] ?: 0) / meaningfulTotal
                }
                track to score(forTrack, affinity, nowMillis)
            }
            .sortedWith(compareByDescending<Pair<Track, Double>> { it.second }.thenBy { it.first.title })
            .take(limit)
            .map { it.first }
    }

    private fun score(events: List<ListeningEvent>, artistAffinity: Double, nowMillis: Long): Double {
        val lastPlayed = events.maxOf { it.startedAtMillis }
        val age = (nowMillis - lastPlayed).coerceAtLeast(0L)
        val recency = 1.0 - min(1.0, age.toDouble() / WINDOW_MS)
        val frequency = min(1.0, events.size / FREQUENCY_SATURATION)
        val engagement = min(1.0, events.count(::isMeaningful) / ENGAGEMENT_SATURATION)
        return RECENCY_WEIGHT * recency +
            FREQUENCY_WEIGHT * frequency +
            ENGAGEMENT_WEIGHT * engagement +
            AFFINITY_WEIGHT * artistAffinity
    }
}
