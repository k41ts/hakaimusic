package com.hakai.music.domain

import com.hakai.music.domain.model.ListeningEvent
import com.hakai.music.domain.model.ListeningRecord
import com.hakai.music.domain.model.Track
import com.hakai.music.domain.model.TrackSource
import com.hakai.music.domain.recommendation.Candidate
import com.hakai.music.domain.recommendation.CandidateSource
import com.hakai.music.domain.recommendation.LanguageSignal
import com.hakai.music.domain.recommendation.QueueContext
import com.hakai.music.domain.recommendation.RecommendationRanker
import com.hakai.music.domain.recommendation.RecommendationWeights
import com.hakai.music.domain.recommendation.TasteInputs
import com.hakai.music.domain.recommendation.TasteProfileBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The failure this covers: on a real device a YOASOBI queue filled with Creepy Nuts, Joji and
 * phonk. The cause was not a weight — it was that nothing in the ranking asked whether a candidate
 * had anything to do with the track playing. An unrelated long-term favourite only had to out-score
 * the small bonus a relevant candidate earned, and it did.
 */
class QueueRelevanceTest {

    private val now = 1_800_000_000_000L
    private val day = 24 * 60 * 60 * 1000L

    private fun track(id: String, title: String, uploader: String) = Track(
        id = id, title = title, artist = uploader, channelId = uploader.lowercase(),
        thumbnailUrl = null, durationMs = 210_000L, source = TrackSource.YOUTUBE, addedAt = null,
    )

    private fun queueWeights() = RecommendationWeights(
        recentArtist = 1.2,
        longTermArtist = 0.5,
        musicClassificationThreshold = 0.5,
        sameArtistQueuePenalty = 0.25,
        maxPerArtist = 6,
        currentArtist = 6.0,
        currentTrackSimilarity = 1.5,
        unrelatedContextPenalty = 2.0,
        queueContextWindow = 6,
        queueContextFade = 12,
        queueContextTail = 0.25,
        currentArtistRun = 5,
    )

    /** A history dominated by phonk and western pop — the shape that produced the real failure. */
    private fun phonkHeavyProfile() = TasteProfileBuilder.build(
        TasteInputs(
            listening = (1..6).map {
                ListeningRecord(
                    ListeningEvent("p$it", now - 8 * day, 190_000L, completed = true),
                    track("p$it", "Phonk Club - Phonk Track $it", "Phonk Club"),
                )
            } + (1..6).map {
                ListeningRecord(
                    ListeningEvent("j$it", now - 10 * day, 190_000L, completed = true),
                    track("j$it", "Joji - Song $it", "88rising"),
                )
            },
        ),
        nowMillis = now,
    )

    private val seed = track("seed", "YOASOBI - 群青 (Official Audio)", "YOASOBI and Echoes")

    private fun candidates() = listOf(
        Candidate(track("y1", "YOASOBI - 怪物 (Official Audio)", "YOASOBI and Echoes"), setOf(CandidateSource.RELATED_ARTIST)),
        Candidate(track("a1", "Ado - Usseewa (Official Audio)", "Ado"), setOf(CandidateSource.RELATED_TRACK)),
        Candidate(track("k1", "Kordhell - Murder In My Mind (Official Video)", "Kordhell"), setOf(CandidateSource.GENRE)),
        Candidate(track("jo", "Joji - Sanctuary (Official Video)", "88rising"), setOf(CandidateSource.LIBRARY)),
    )

    private fun rank(limit: Int, weights: RecommendationWeights = queueWeights()) =
        RecommendationRanker.rank(
            candidates = candidates(),
            profile = phonkHeavyProfile(),
            limit = limit,
            weights = weights,
            context = QueueContext.of(seed),
        )

    @Test
    fun `an unrelated long-term favourite does not reach the head of a queue`() {
        val explanations = rank(limit = 4).explanations
        val heads = explanations.take(2).map { it.artist }
        assertEquals(listOf("YOASOBI", "Ado"), heads)
    }

    @Test
    fun `a candidate with no tie to the playing track is charged for it`() {
        val explanations = rank(limit = 4).explanations
        val kordhell = explanations.first { it.artist == "Kordhell" }
        val ado = explanations.first { it.artist == "Ado" }

        assertEquals(-2.0, kordhell.contribution("unrelatedToContext"), 0.001)
        assertEquals(0.0, ado.contribution("unrelatedToContext"), 0.001)
        // The gap has to be wide enough that a slightly stronger taste score cannot close it,
        // which is exactly what happened before: 1.2 points apart.
        assertTrue(
            "relevant candidate should lead by a clear margin, was " +
                "${ado.effectiveScore} vs ${kordhell.effectiveScore}",
            ado.effectiveScore - kordhell.effectiveScore > 3.0,
        )
    }

    @Test
    fun `the charge is not applied outside a queue`() {
        val ranked = RecommendationRanker.rank(
            candidates = candidates(),
            profile = phonkHeavyProfile(),
            limit = 4,
            weights = RecommendationWeights(musicClassificationThreshold = 0.35),
        )
        assertTrue(ranked.explanations.all { it.contribution("unrelatedToContext") == 0.0 })
    }

    @Test
    fun `exploration is still reachable once the queue has widened out`() {
        // By the tail the context weight has faded to a quarter, so the charge is 0.5 rather than
        // 2.0 and breadth is available again — a queue that only ever plays one scene is the
        // opposite failure.
        val explanations = rank(limit = 4).explanations
        assertTrue(
            "unrelated material should still be reachable, got ${explanations.map { it.artist }}",
            explanations.any { it.artist == "Kordhell" || it.artist == "Joji" },
        )
    }

    @Test
    fun `one artist written in kanji and in kana is the same scene`() {
        val kanji = LanguageSignal.detect("群青")
        val kana = LanguageSignal.detect("アイドル")

        assertEquals(LanguageSignal.CHINESE, kanji)
        assertEquals(LanguageSignal.JAPANESE, kana)
        assertTrue("Han and kana titles should read as one scene", kanji.relatesTo(kana))
    }

    @Test
    fun `latin script is evidence of nothing`() {
        // Romaji Japanese, English and Indonesian all land in LATIN, so matching on it handed a
        // relevance bonus to candidates that had none.
        assertFalse(LanguageSignal.LATIN.relatesTo(LanguageSignal.LATIN))
        assertFalse(LanguageSignal.LATIN.relatesTo(LanguageSignal.JAPANESE))
    }
}
