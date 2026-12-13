package com.hakai.music.domain

import com.hakai.music.domain.model.ListeningEvent
import com.hakai.music.domain.model.ListeningRecord
import com.hakai.music.domain.model.Track
import com.hakai.music.domain.model.TrackSource
import com.hakai.music.domain.recommendation.Candidate
import com.hakai.music.domain.recommendation.CandidateSource
import com.hakai.music.domain.recommendation.QueueContext
import com.hakai.music.domain.recommendation.RecommendationRanker
import com.hakai.music.domain.recommendation.RecommendationWeights
import com.hakai.music.domain.recommendation.TasteInputs
import com.hakai.music.domain.recommendation.TasteProfileBuilder
import com.hakai.music.domain.recommendation.TrackMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What a queue plays after the track in hand.
 *
 * The behaviour these pin down is the difference between "what does this listener like" and "what
 * follows *this song*". A queue that opens with a globally personalised shuffle is diverse and
 * wrong.
 */
class QueueContextTest {

    private val now = 1_800_000_000_000L
    private val hour = 60L * 60 * 1000
    private val day = 24 * hour

    private fun track(id: String, title: String, uploader: String? = "Channel $id") = Track(
        id = id,
        title = title,
        artist = uploader,
        channelId = uploader?.lowercase()?.replace(' ', '-'),
        thumbnailUrl = null,
        durationMs = 200_000L,
        source = TrackSource.YOUTUBE,
        addedAt = null,
    )

    private fun record(track: Track, agoMs: Long) = ListeningRecord(
        event = ListeningEvent(track.id, now - agoMs, 180_000L, completed = true),
        track = track,
    )

    /** Someone whose long-term taste is western pop, now listening to something else entirely. */
    private fun longTermPopListener() = TasteProfileBuilder.build(
        TasteInputs(
            listening = (1..6).map { record(track("j$it", "Joji - Song $it"), 10 * day) } +
                (1..6).map { record(track("c$it", "Clean Bandit - Song $it"), 12 * day) },
        ),
        nowMillis = now,
    )

    /** The parameters the QUEUE surface uses, mirrored here so the test pins the real shape. */
    private fun queueWeights() = RecommendationWeights(
        recentArtist = 1.2,
        longTermArtist = 0.5,
        musicClassificationThreshold = 0.5,
        sameArtistQueuePenalty = 0.25,
        maxPerArtist = 6,
        currentArtist = 6.0,
        currentTrackSimilarity = 1.5,
        queueContextWindow = 6,
        queueContextFade = 12,
        queueContextTail = 0.25,
        currentArtistRun = 5,
    )

    private fun pool() = listOf(
        Candidate(track("y1", "YOASOBI - 群青 (Official Audio)"), setOf(CandidateSource.RELATED_ARTIST)),
        Candidate(track("y2", "YOASOBI - アイドル (Official Audio)"), setOf(CandidateSource.RELATED_ARTIST)),
        Candidate(track("y3", "YOASOBI - 怪物 (Official Audio)"), setOf(CandidateSource.RELATED_ARTIST)),
        Candidate(track("y4", "YOASOBI - 夜に駆ける (Official Audio)"), setOf(CandidateSource.RELATED_ARTIST)),
        Candidate(track("y5", "YOASOBI - 優しい彗星 (Official Audio)"), setOf(CandidateSource.RELATED_ARTIST)),
        Candidate(track("a1", "Ado - Usseewa (Official Audio)"), setOf(CandidateSource.RELATED_TRACK)),
        Candidate(track("e1", "Eve - Kaikai Kitan (Official Audio)"), setOf(CandidateSource.RELATED_TRACK)),
        Candidate(track("j9", "Joji - LOVE YOU LESS (Official Audio)"), setOf(CandidateSource.LIBRARY)),
        Candidate(track("c9", "Clean Bandit - Baby (Official Audio)"), setOf(CandidateSource.LIBRARY)),
        Candidate(track("p9", "Phyllis Hyman - If You Want Me (Official Audio)"), setOf(CandidateSource.LIBRARY)),
    )

    private fun artistsOf(tracks: List<Track>) = tracks.map { TrackMetadata.of(it).primaryArtist }

    @Test
    fun `the currently playing artist leads the queue`() {
        val seed = track("seed", "YOASOBI - たぶん (Official Audio)")
        val ranked = RecommendationRanker.rank(
            candidates = pool(),
            profile = longTermPopListener(),
            limit = 10,
            weights = queueWeights(),
            excludeTrackIds = setOf(seed.id),
            excludeNormalizedIds = setOf(TrackMetadata.of(seed).normalizedTrackId),
            context = QueueContext.of(seed),
        )

        val leading = artistsOf(ranked.tracks).take(5)
        assertEquals(
            "the first five should all be the artist that is playing, got $leading",
            5,
            leading.count { it == "yoasobi" },
        )
    }

    /**
     * The real-device symptom: an official artist channel publishes most of that artist's
     * catalogue, so a per-uploader cap counts their own songs against them.
     */
    @Test
    fun `an artist's own channel does not break their run`() {
        val seed = track("seed", "YOASOBI - 怪物 (Official Audio)", uploader = "YOASOBI and Echoes")
        // Eight of the artist's songs, all from the one channel they actually publish on.
        val official = (1..8).map {
            Candidate(
                track("y$it", "YOASOBI - Song $it (Official Audio)", uploader = "YOASOBI and Echoes"),
                setOf(CandidateSource.RELATED_ARTIST),
            )
        }
        val longTerm = listOf(
            Candidate(track("j1", "Joji - Sanctuary (Official Audio)", uploader = "88rising"), setOf(CandidateSource.LIBRARY)),
            Candidate(track("z1", "Zayn Malik - Pillowtalk (Official Audio)", uploader = "ZaynVEVO"), setOf(CandidateSource.LIBRARY)),
        )

        val ranked = RecommendationRanker.rank(
            candidates = official + longTerm,
            profile = longTermPopListener(),
            limit = 8,
            weights = queueWeights(),
            excludeTrackIds = setOf(seed.id),
            context = QueueContext.of(seed),
        )
        val artists = artistsOf(ranked.tracks)

        assertEquals(
            "an unrelated artist broke into the opening run: $artists",
            5,
            artists.take(5).count { it == "yoasobi" },
        )
    }

    @Test
    fun `an explanation says where diversity moved a candidate`() {
        val seed = track("seed", "YOASOBI - たぶん (Official Audio)")
        val ranked = RecommendationRanker.rank(
            candidates = pool(),
            profile = longTermPopListener(),
            limit = 10,
            weights = queueWeights(),
            context = QueueContext.of(seed),
        )

        // Every explanation carries its score-only rank, so "did it out-rank them or was it moved"
        // has an answer without re-running anything.
        assertTrue(ranked.explanations.all { it.rankBeforeDiversity > 0 })
        assertEquals(1, ranked.explanations.first().rankBeforeDiversity)
    }

    @Test
    fun `long-term taste does not lead but is still there`() {
        val seed = track("seed", "YOASOBI - たぶん (Official Audio)")
        val ranked = RecommendationRanker.rank(
            candidates = pool(),
            profile = longTermPopListener(),
            limit = 10,
            weights = queueWeights(),
            context = QueueContext.of(seed),
        )
        val artists = artistsOf(ranked.tracks)

        // Joji and Clean Bandit are this listener's whole history, and must not open the queue…
        assertTrue("long-term taste opened the queue: $artists", artists.take(4).none { it == "joji" })
        // …but the tail is still personal to them.
        assertTrue("long-term taste vanished entirely: $artists", artists.contains("joji"))
    }

    @Test
    fun `related artists come after the current artist, before long-term taste`() {
        val seed = track("seed", "YOASOBI - たぶん (Official Audio)")
        val ranked = RecommendationRanker.rank(
            candidates = pool(),
            profile = longTermPopListener(),
            limit = 10,
            weights = queueWeights(),
            context = QueueContext.of(seed),
        )
        val artists = artistsOf(ranked.tracks)

        val lastYoasobi = artists.indexOfLast { it == "yoasobi" }
        val firstRelated = minOf(
            artists.indexOf("ado").nonNegativeOr(Int.MAX_VALUE),
            artists.indexOf("eve").nonNegativeOr(Int.MAX_VALUE),
        )
        val firstLongTerm = minOf(
            artists.indexOf("joji").nonNegativeOr(Int.MAX_VALUE),
            artists.indexOf("clean bandit").nonNegativeOr(Int.MAX_VALUE),
        )

        assertTrue("related artists should follow the current one: $artists", firstRelated > lastYoasobi)
        assertTrue("long-term should follow related: $artists", firstLongTerm > firstRelated)
    }

    @Test
    fun `the queue follows the track, not the listener's history`() {
        val yoasobiSeed = track("s1", "YOASOBI - たぶん (Official Audio)")
        val jojiSeed = track("s2", "Joji - Glimpse Of Us (Official Audio)")
        val profile = longTermPopListener()

        val afterYoasobi = RecommendationRanker.rank(
            pool(), profile, limit = 6, weights = queueWeights(),
            context = QueueContext.of(yoasobiSeed),
        )
        val afterJoji = RecommendationRanker.rank(
            pool(), profile, limit = 6, weights = queueWeights(),
            context = QueueContext.of(jojiSeed),
        )

        assertEquals("yoasobi", artistsOf(afterYoasobi.tracks).first())
        assertEquals("joji", artistsOf(afterJoji.tracks).first())
        assertNotEquals(afterYoasobi.tracks.first().id, afterJoji.tracks.first().id)
    }

    @Test
    fun `a run of the current artist is allowed, and then the cap applies`() {
        val seed = track("seed", "YOASOBI - たぶん (Official Audio)")
        val many = (1..10).map {
            Candidate(track("y$it", "YOASOBI - Song $it (Official Audio)"), setOf(CandidateSource.RELATED_ARTIST))
        }

        val ranked = RecommendationRanker.rank(
            candidates = many,
            profile = longTermPopListener(),
            limit = 10,
            weights = queueWeights(),
            context = QueueContext.of(seed),
        )
        val yoasobi = artistsOf(ranked.tracks).count { it == "yoasobi" }

        // Several in a row is the point of a queue…
        assertTrue("expected a run of the current artist, got $yoasobi", yoasobi >= 5)
        // …but the cap still exists.
        assertTrue("the cap stopped applying, got $yoasobi", yoasobi <= queueWeights().maxPerArtist)
    }

    @Test
    fun `session taste outranks long-term taste in a queue`() {
        // Long term is western pop; this sitting is Japanese.
        val profile = TasteProfileBuilder.build(
            TasteInputs(
                listening = (1..6).map { record(track("j$it", "Joji - Song $it"), 10 * day) } +
                    listOf(record(track("s1", "Ado - Usseewa"), 5 * 60 * 1000)),
                sessionStartedAtMillis = now - 10 * 60 * 1000,
            ),
            nowMillis = now,
        )

        // Seeded by a track with no parsable artist, so only session and long-term can decide.
        val seed = track("seed", "たぶん", uploader = "YOASOBI - Topic")
        val ranked = RecommendationRanker.rank(
            candidates = listOf(
                Candidate(track("a2", "Ado - Odo (Official Audio)"), setOf(CandidateSource.RELATED_ARTIST)),
                Candidate(track("j9", "Joji - LOVE YOU LESS (Official Audio)"), setOf(CandidateSource.LIBRARY)),
            ),
            profile = profile,
            limit = 2,
            weights = queueWeights(),
            context = QueueContext.of(seed),
        )

        assertEquals("session taste should lead", "ado", artistsOf(ranked.tracks).first())
    }

    @Test
    fun `home is unaffected by the queue context parameters`() {
        val profile = longTermPopListener()
        // Home's defaults carry no context weights at all.
        val home = RecommendationRanker.rank(pool(), profile, limit = 6)
        val artists = artistsOf(home.tracks)

        // Home answers "what does this listener like", so their own artists belong at the top.
        assertTrue("Home lost its personalisation: $artists", artists.take(3).any { it == "joji" })
    }

    @Test
    fun `deduplication still applies inside a queue`() {
        val seed = track("seed", "YOASOBI - たぶん (Official Audio)")
        val ranked = RecommendationRanker.rank(
            candidates = listOf(
                Candidate(track("g1", "YOASOBI - 群青 (Official Audio)"), setOf(CandidateSource.RELATED_ARTIST)),
                Candidate(track("g2", "YOASOBI - 群青 (Lyrics)"), setOf(CandidateSource.RELATED_TRACK)),
                Candidate(track("g3", "YOASOBI - 群青", uploader = "YOASOBI - Topic"), setOf(CandidateSource.LIBRARY)),
            ),
            profile = longTermPopListener(),
            limit = 5,
            weights = queueWeights(),
            context = QueueContext.of(seed),
        )

        assertEquals("three uploads of one song should collapse", 1, ranked.tracks.size)
        assertEquals("the Topic upload should win", "g3", ranked.tracks.single().id)
    }

    @Test
    fun `the debug explanation reports the queue context`() {
        val seed = track("seed", "YOASOBI - たぶん (Official Audio)")
        val ranked = RecommendationRanker.rank(
            candidates = pool(),
            profile = longTermPopListener(),
            limit = 10,
            weights = queueWeights(),
            context = QueueContext.of(seed),
        )

        val head = ranked.explanations.first()
        assertEquals("yoasobi", head.queueContextArtist)
        assertEquals("the head of the queue is stage 1", 1, head.queueContextStage)
        assertTrue(head.queueContextScore > 0.0)
        assertTrue(head.contributions.any { it.signal == "currentArtist" })
        assertTrue(head.reasons.any { it.contains("Same artist") })

        val tail = ranked.explanations.last()
        assertTrue("the tail should have widened out", tail.queueContextStage > 1)
    }

    private fun Int.nonNegativeOr(fallback: Int) = if (this < 0) fallback else this
}
