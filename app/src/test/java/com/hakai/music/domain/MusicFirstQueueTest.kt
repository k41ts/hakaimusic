package com.hakai.music.domain

import com.hakai.music.domain.model.ListeningEvent
import com.hakai.music.domain.model.ListeningRecord
import com.hakai.music.domain.model.Track
import com.hakai.music.domain.model.TrackSource
import com.hakai.music.domain.recommendation.Candidate
import com.hakai.music.domain.recommendation.CandidateSource
import com.hakai.music.domain.recommendation.ContentClassifier
import com.hakai.music.domain.recommendation.ContentType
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
 * Music-first behaviour and same-track collapsing.
 *
 * The scenario throughout is the one that motivated this work: several YouTube uploads of
 * `YOASOBI - たぶん` are one song, and an artist's related videos are full of things that are not
 * music at all.
 */
class MusicFirstQueueTest {

    private val now = 1_800_000_000_000L
    private val hour = 60L * 60 * 1000

    private fun track(
        id: String,
        title: String,
        uploader: String? = "Some Channel",
        durationMs: Long? = 200_000L,
    ) = Track(
        id = id,
        title = title,
        artist = uploader,
        channelId = uploader?.lowercase()?.replace(' ', '-'),
        thumbnailUrl = null,
        durationMs = durationMs,
        source = TrackSource.YOUTUBE,
        addedAt = null,
    )

    private fun profileOfYoasobiListener() = TasteProfileBuilder.build(
        TasteInputs(
            listening = (1..8).map {
                ListeningRecord(
                    event = ListeningEvent("h$it", now - hour, 180_000L, completed = true),
                    track = track("h$it", "YOASOBI - Song $it"),
                )
            },
        ),
        nowMillis = now,
    )

    // --- classification -------------------------------------------------------------------------

    @Test
    fun `music uploads are recognised as music`() {
        val song = ContentClassifier.classify(track("a", "YOASOBI - たぶん (Official Audio)"))
        assertTrue(song.type.isMusic)
        assertTrue(song.musicScore > 0.7)

        val mv = ContentClassifier.classify(track("b", "YOASOBI - Idol (Official Music Video)"))
        assertEquals(ContentType.MUSIC_VIDEO, mv.type)

        val live = ContentClassifier.classify(track("c", "YOASOBI - Gunjou (Live at Budokan)"))
        assertEquals(ContentType.LIVE, live.type)
        assertTrue(live.type.isMusic)
    }

    @Test
    fun `talk uploads are recognised as non-music`() {
        listOf(
            "YOASOBI Interview with Billboard" to ContentType.INTERVIEW,
            "YOASOBI Vlog in New York" to ContentType.VLOG,
            "YOASOBI Reaction - first listen" to ContentType.REACTION,
            // "making of" would read as a vlog, which is also non-music; this checks the
            // documentary marker on its own.
            "YOASOBI Documentary: a year on tour" to ContentType.NEWS_DOCUMENTARY,
        ).forEach { (title, expected) ->
            val result = ContentClassifier.classify(track("x", title))
            assertEquals(title, expected, result.type)
            assertTrue(title, !result.type.isMusic)
            assertTrue(title, result.musicScore < 0.5)
        }
    }

    @Test
    fun `an unmarked title is unknown rather than guessed`() {
        val result = ContentClassifier.classify(
            track("u", "だれか", uploader = "Random Channel", durationMs = null),
        )
        assertEquals(ContentType.UNKNOWN, result.type)
        // Neutral evidence must not masquerade as a confident verdict.
        assertTrue(result.confidence < 0.6)
    }

    @Test
    fun `a topic channel is a music signal, and duration alone never decides`() {
        val topic = ContentClassifier.classify(track("t", "たぶん", uploader = "YOASOBI - Topic"))
        assertTrue(topic.type.isMusic)

        // Long, but plainly a song by every other signal: duration must not overrule that.
        val longSong = ContentClassifier.classify(
            track("l", "YOASOBI - Tabun (Official Audio)", durationMs = 25L * 60 * 1000),
        )
        assertTrue(longSong.type.isMusic)
    }

    // --- track identity -------------------------------------------------------------------------

    @Test
    fun `different uploads of the same song share one identity`() {
        val ids = listOf(
            "YOASOBI - たぶん",
            "YOASOBI - たぶん (Official Audio)",
            "YOASOBI - たぶん (Lyrics)",
            "YOASOBI - たぶん (Official Music Video) HD",
            "YOASOBI - たぶん [re-upload]",
        ).map { TrackMetadata.of(track("x", it)).normalizedTrackId }

        assertEquals("all five uploads should share one identity", 1, ids.distinct().size)
    }

    @Test
    fun `meaningful variants keep their own identity`() {
        val studio = TrackMetadata.of(track("a", "YOASOBI - たぶん")).normalizedTrackId
        val live = TrackMetadata.of(track("b", "YOASOBI - たぶん (Live)")).normalizedTrackId
        val acoustic = TrackMetadata.of(track("c", "YOASOBI - たぶん (Acoustic)")).normalizedTrackId
        val remix = TrackMetadata.of(track("d", "YOASOBI - たぶん (Remix)")).normalizedTrackId

        assertEquals(4, listOf(studio, live, acoustic, remix).distinct().size)
        assertNotEquals(studio, live)
        assertTrue(live.endsWith("::live"))
    }

    @Test
    fun `a featured-artist clause does not split a song in two`() {
        // Straight from a real queue: these two uploads are one song and were appearing twice.
        val official = TrackMetadata.of(
            track("a", "Clean Bandit - Rockabye (feat. Sean Paul & Anne-Marie) [Official Video]"),
        )
        val lyrics = TrackMetadata.of(
            track("b", "Clean Bandit - Rockabye (Lyrics) feat. Sean Paul & Anne-Marie"),
        )
        assertEquals(official.normalizedTrackId, lyrics.normalizedTrackId)
    }

    @Test
    fun `japanese bracket titles carry a credit too`() {
        // YOASOBI「アイドル」 is the same shape as "YOASOBI - Idol". Without this every
        // official Japanese upload read as having no artist, and a queue seeded from one got no
        // artist affinity at all.
        val identity = TrackMetadata.of(
            track("a", "YOASOBI「アイドル」 Official Music Video", uploader = "YOASOBI"),
        )
        assertEquals(listOf("yoasobi"), identity.artists)
        assertEquals("yoasobi::アイドル", identity.normalizedTrackId)
    }

    @Test
    fun `a bilingual title is the same song as the original`() {
        // From a real queue: these two are one recording, and appeared twice because one upload
        // carries the English title alongside the Japanese one.
        val withEnglish = TrackMetadata.of(
            track("a", "YOASOBI「あの夢をなぞって・Tracing that Dream」 Official Music Video"),
        )
        val original = TrackMetadata.of(track("b", "YOASOBI「あの夢をなぞって」 Official Video"))
        assertEquals(withEnglish.normalizedTrackId, original.normalizedTrackId)

        // A slash form does the same thing.
        assertEquals(
            TrackMetadata.of(track("c", "YOASOBI「群青 / Gunjou」")).normalizedTrackId,
            TrackMetadata.of(track("d", "YOASOBI「群青」")).normalizedTrackId,
        )
    }

    @Test
    fun `a queue seeded on a song excludes its own live and acoustic takes`() {
        // Straight from a device queue: seeded on 群青, the live take turned up three tracks later.
        val seed = track("seed", "YOASOBI「群青」Official Music Video")
        val seedIdentity = TrackMetadata.of(seed)

        val ranked = RecommendationRanker.rank(
            candidates = listOf(
                Candidate(track("live", "YOASOBI「群青」(Blue) from LIVE IN SEOUL"), setOf(CandidateSource.RELATED_TRACK)),
                Candidate(track("other", "YOASOBI「怪物」Official Music Video"), setOf(CandidateSource.RELATED_ARTIST)),
            ),
            profile = profileOfYoasobiListener(),
            limit = 5,
            excludeTrackIds = setOf(seed.id),
            excludeNormalizedIds = setOf(seedIdentity.normalizedTrackId, seedIdentity.baseTrackId),
        )

        assertEquals(listOf("other"), ranked.tracks.map { it.id })
    }

    @Test
    fun `a bilingual title answers to both of its halves`() {
        val bilingual = TrackMetadata.of(
            track("a", "YOASOBI「あの夢をなぞって・Tracing That Dream」 Official Music Video"),
        )
        assertEquals(2, bilingual.aliasTrackIds.size)
        // The original language stays canonical; the English half is an alias.
        assertTrue(bilingual.normalizedTrackId.contains("あの夢をなぞって"))
        assertTrue(bilingual.aliasTrackIds.any { it.endsWith("::tracingthatdream") })
    }

    @Test
    fun `two bilingual uploads of one song are the same track`() {
        val dot = TrackMetadata.of(track("a", "YOASOBI「あの夢をなぞって・Tracing That Dream」"))
        val slash = TrackMetadata.of(track("b", "YOASOBI「あの夢をなぞって / Tracing That Dream」"))
        assertEquals(dot.normalizedTrackId, slash.normalizedTrackId)
    }

    @Test
    fun `a bilingual upload matches an english-only upload of the same song`() {
        // Exactly the pair that appeared twice in a device queue.
        val bilingual = TrackMetadata.of(
            track("a", "YOASOBI「あの夢をなぞって・Tracing That Dream」 Official Music Video"),
        )
        val englishOnly = TrackMetadata.of(
            track("b", "YOASOBI - Tracing That Dream Lyrics (JPN_ROM_ENG)"),
        )

        assertTrue(
            "no shared alias between ${bilingual.aliasTrackIds} and ${englishOnly.aliasTrackIds}",
            bilingual.aliasTrackIds.any { it in englishOnly.aliasTrackIds },
        )
        assertTrue(bilingual.isSameTrackAs(englishOnly, durationsMatch = false))
    }

    @Test
    fun `a queue collapses the bilingual and english uploads into one entry`() {
        val ranked = RecommendationRanker.rank(
            candidates = listOf(
                Candidate(
                    track("bi", "YOASOBI「あの夢をなぞって・Tracing That Dream」 Official Music Video", uploader = "YOASOBI and Echoes"),
                    setOf(CandidateSource.RELATED_ARTIST),
                ),
                Candidate(
                    track("en", "YOASOBI - Tracing That Dream Lyrics (JPN_ROM_ENG)", uploader = "rin rin"),
                    setOf(CandidateSource.RELATED_TRACK),
                ),
            ),
            profile = profileOfYoasobiListener(),
            limit = 5,
        )

        assertEquals("one song, not two", 1, ranked.tracks.size)
        // Provenance still decides which upload survives.
        assertEquals("bi", ranked.tracks.single().id)
    }

    @Test
    fun `a romanisation with no shared text stays a separate track`() {
        // Deliberate: nothing in the source says 群青 and Gunjou are the same, and guessing
        // transliteration would silently hide songs.
        val kanji = TrackMetadata.of(track("a", "YOASOBI「群青」Official Music Video"))
        val romaji = TrackMetadata.of(track("b", "YOASOBI - Gunjou"))
        assertNotEquals(kanji.normalizedTrackId, romaji.normalizedTrackId)
        assertTrue(kanji.aliasTrackIds.none { it in romaji.aliasTrackIds })
    }

    @Test
    fun `a slash between two titles in one language is not a bilingual split`() {
        // "Rock / Pop Mix" is one title containing a slash, not a song named twice.
        val identity = TrackMetadata.of(track("a", "Some Artist - Rock / Pop Mix"))
        assertEquals(1, identity.aliasTrackIds.size)
    }

    @Test
    fun `aliases do not collapse a live take into the studio version`() {
        val studio = TrackMetadata.of(track("a", "YOASOBI「あの夢をなぞって・Tracing That Dream」"))
        val live = TrackMetadata.of(track("b", "YOASOBI - Tracing That Dream (Live at Budokan)"))
        assertTrue(studio.aliasTrackIds.none { it in live.aliasTrackIds })
        assertEquals("live", live.variant)
    }

    @Test
    fun `identity ignores the uploader entirely`() {
        val a = TrackMetadata.of(track("a", "Joji - Glimpse Of Us", uploader = "LatinHype"))
        val b = TrackMetadata.of(track("b", "Joji - Glimpse Of Us", uploader = "88rising"))
        assertEquals(a.normalizedTrackId, b.normalizedTrackId)
        assertEquals("joji", a.primaryArtist)
        assertNotEquals(a.uploader, b.uploader)
    }

    // --- deduplication --------------------------------------------------------------------------

    @Test
    fun `a queue never contains two uploads of the same song`() {
        val profile = profileOfYoasobiListener()

        val candidates = listOf(
            Candidate(track("t1", "YOASOBI - たぶん", uploader = "Fan Uploads"), setOf(CandidateSource.RELATED_TRACK)),
            Candidate(track("t2", "YOASOBI - たぶん (Official Audio)", uploader = "YOASOBI"), setOf(CandidateSource.RELATED_TRACK)),
            Candidate(track("t3", "YOASOBI - たぶん (Lyrics)", uploader = "Lyric Channel"), setOf(CandidateSource.RELATED_TRACK)),
            Candidate(track("t4", "YOASOBI - たぶん", uploader = "YOASOBI - Topic"), setOf(CandidateSource.RELATED_TRACK)),
            Candidate(track("o1", "YOASOBI - 夜に駆ける", uploader = "YOASOBI"), setOf(CandidateSource.RELATED_ARTIST)),
            Candidate(track("o2", "YOASOBI - 群青", uploader = "YOASOBI"), setOf(CandidateSource.RELATED_ARTIST)),
            Candidate(track("o3", "YOASOBI - アイドル", uploader = "YOASOBI"), setOf(CandidateSource.RELATED_ARTIST)),
        )

        val ranked = RecommendationRanker.rank(candidates, profile, limit = 10)
        val identities = ranked.tracks.map { TrackMetadata.of(it).normalizedTrackId }

        assertEquals("no duplicate songs", identities.size, identities.distinct().size)
        assertEquals("only one Tabun upload survives", 1, ranked.tracks.count { it.id.startsWith("t") })
    }

    @Test
    fun `the canonical upload wins when duplicates collapse`() {
        val profile = profileOfYoasobiListener()
        val candidates = listOf(
            // The re-upload is found by more strategies, and still must not win.
            Candidate(
                track("fan", "YOASOBI - たぶん [re-upload]", uploader = "Fan Uploads"),
                setOf(CandidateSource.RELATED_TRACK, CandidateSource.GENRE, CandidateSource.LANGUAGE),
            ),
            Candidate(
                track("topic", "YOASOBI - たぶん", uploader = "YOASOBI - Topic"),
                setOf(CandidateSource.RELATED_ARTIST),
            ),
        )

        val ranked = RecommendationRanker.rank(candidates, profile, limit = 5)
        assertEquals(listOf("topic"), ranked.tracks.map { it.id })
        assertEquals(1, ranked.explanations.single().collapsedDuplicates)
    }

    @Test
    fun `a seed track excludes every other upload of itself`() {
        val profile = profileOfYoasobiListener()
        val seed = track("seed", "YOASOBI - たぶん (Official Audio)", uploader = "YOASOBI")

        val ranked = RecommendationRanker.rank(
            candidates = listOf(
                Candidate(track("dup", "YOASOBI - たぶん (Lyrics)", uploader = "Other"), setOf(CandidateSource.RELATED_TRACK)),
                Candidate(track("next", "YOASOBI - 夜に駆ける", uploader = "YOASOBI"), setOf(CandidateSource.RELATED_TRACK)),
            ),
            profile = profile,
            limit = 5,
            excludeTrackIds = setOf(seed.id),
            excludeNormalizedIds = setOf(TrackMetadata.of(seed).normalizedTrackId),
        )

        assertEquals(listOf("next"), ranked.tracks.map { it.id })
    }

    // --- music-first ranking --------------------------------------------------------------------

    @Test
    fun `songs outrank interviews by the same artist`() {
        val profile = profileOfYoasobiListener()
        val candidates = listOf(
            Candidate(track("i", "YOASOBI Interview with Billboard"), setOf(CandidateSource.RELATED_ARTIST)),
            Candidate(track("v", "YOASOBI Vlog in New York"), setOf(CandidateSource.RELATED_ARTIST)),
            Candidate(track("s", "YOASOBI - 群青 (Official Audio)"), setOf(CandidateSource.RELATED_ARTIST)),
        )

        val ranked = RecommendationRanker.rank(candidates, profile, limit = 3)
        assertEquals("s", ranked.tracks.first().id)
    }

    @Test
    fun `a queue floor removes non-music that a search would keep`() {
        val profile = profileOfYoasobiListener()
        val candidates = listOf(
            Candidate(track("i", "YOASOBI Interview with Billboard"), setOf(CandidateSource.RELATED_ARTIST)),
            Candidate(track("s", "YOASOBI - 群青 (Official Audio)"), setOf(CandidateSource.RELATED_ARTIST)),
        )

        // Search: explicit intent is respected, so nothing is filtered out.
        val search = RecommendationRanker.rank(
            candidates, profile, limit = 5,
            weights = RecommendationWeights(musicClassificationThreshold = null),
        )
        assertEquals(2, search.tracks.size)

        // Queue: it plays without being chosen, so it holds a higher bar.
        val queue = RecommendationRanker.rank(
            candidates, profile, limit = 5,
            weights = RecommendationWeights(musicClassificationThreshold = 0.5),
        )
        assertEquals(listOf("s"), queue.tracks.map { it.id })
    }

    @Test
    fun `repeated deliberate listening softens the penalty on a content type`() {
        val interviews = (1..8).map {
            ListeningRecord(
                event = ListeningEvent("v$it", now - hour, 600_000L, completed = true),
                track = track("v$it", "YOASOBI Interview part $it"),
            )
        }
        val talkListener = TasteProfileBuilder.build(TasteInputs(listening = interviews), nowMillis = now)
        val musicListener = profileOfYoasobiListener()

        assertTrue(
            "an interview habit should be learned",
            (talkListener.contentTypeAffinity[ContentType.INTERVIEW] ?: 0.0) > 0.5,
        )
        assertEquals(
            "a music listener has no interview affinity",
            0.0,
            musicListener.contentTypeAffinity[ContentType.INTERVIEW] ?: 0.0,
            0.001,
        )

        val candidate = listOf(
            Candidate(track("i", "YOASOBI Interview with Billboard"), setOf(CandidateSource.RELATED_ARTIST)),
        )
        val weights = RecommendationWeights(musicClassificationThreshold = null)
        val forTalk = RecommendationRanker.rank(candidate, talkListener, limit = 1, weights = weights)
        val forMusic = RecommendationRanker.rank(candidate, musicListener, limit = 1, weights = weights)

        val talkPenalty = forTalk.explanations.single()
            .contributions.firstOrNull { it.signal == "contentTypePenalty" }?.value ?: 0.0
        val musicPenalty = forMusic.explanations.single()
            .contributions.firstOrNull { it.signal == "contentTypePenalty" }?.value ?: 0.0

        assertTrue("the habit should soften the penalty", talkPenalty > musicPenalty)
    }

    // --- diversity ------------------------------------------------------------------------------

    @Test
    fun `a queue spreads one artist out instead of stacking them`() {
        val profile = profileOfYoasobiListener()
        val candidates = (1..8).map {
            Candidate(track("y$it", "YOASOBI - Song $it", uploader = "YOASOBI"), setOf(CandidateSource.RELATED_ARTIST))
        } + listOf(
            Candidate(track("a1", "Ado - Usseewa", uploader = "Ado"), setOf(CandidateSource.RELATED_TRACK)),
            Candidate(track("e1", "Eve - Kaikai Kitan", uploader = "Eve"), setOf(CandidateSource.RELATED_TRACK)),
            Candidate(track("z1", "ZUTOMAYO - Kan Saete Kuyashiiwa", uploader = "ZUTOMAYO"), setOf(CandidateSource.RELATED_TRACK)),
        )

        val ranked = RecommendationRanker.rank(
            candidates = candidates,
            profile = profile,
            limit = 8,
            weights = RecommendationWeights(maxPerArtist = 4, sameArtistQueuePenalty = 0.25),
        )

        val yoasobi = ranked.tracks.count { TrackMetadata.of(it).primaryArtist == "yoasobi" }
        assertTrue("YOASOBI took $yoasobi of 8 slots", yoasobi <= 4)
        assertTrue("other artists should appear", ranked.tracks.size - yoasobi >= 3)
    }

    @Test
    fun `the debug explanation reports real classification data`() {
        val profile = profileOfYoasobiListener()
        val ranked = RecommendationRanker.rank(
            listOf(
                Candidate(
                    track("s", "YOASOBI - 群青 (Official Audio)", uploader = "YOASOBI - Topic"),
                    setOf(CandidateSource.RELATED_ARTIST),
                ),
            ),
            profile,
            limit = 1,
        )

        val explanation = ranked.explanations.single()
        assertEquals("yoasobi::", explanation.normalizedTrackId.take("yoasobi::".length))
        assertTrue(explanation.contentType.isMusic)
        assertTrue(explanation.musicScore > 0.7)
        assertTrue(explanation.classificationConfidence > 0.0)
        assertTrue(explanation.classificationReasons.isNotEmpty())
        assertTrue(explanation.contributions.any { it.signal == "musicPriority" && it.value > 0.0 })
    }
}
