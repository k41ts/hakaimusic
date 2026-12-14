package com.hakai.music.domain

import com.hakai.music.domain.model.ListeningEvent
import com.hakai.music.domain.model.ListeningRecord
import com.hakai.music.domain.model.NotInterestedFeedback
import com.hakai.music.domain.model.RecommendationSection
import com.hakai.music.domain.model.Track
import com.hakai.music.domain.model.TrackSource
import com.hakai.music.domain.recommendation.Candidate
import com.hakai.music.domain.recommendation.CandidateSource
import com.hakai.music.domain.recommendation.LanguageSignal
import com.hakai.music.domain.recommendation.MetadataConfidence
import com.hakai.music.domain.recommendation.RecommendationRanker
import com.hakai.music.domain.recommendation.RecommendationWeights
import com.hakai.music.domain.recommendation.StyleTags
import com.hakai.music.domain.recommendation.TasteInputs
import com.hakai.music.domain.recommendation.TasteProfile
import com.hakai.music.domain.recommendation.TasteProfileBuilder
import com.hakai.music.domain.recommendation.TrackMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The acceptance behaviour of the recommendation engine.
 *
 * The uploader tests are the important ones: the catalogue fills `Track.artist` with the uploading
 * channel, and treating that as an artist is what made recommendations one channel deep.
 */
class RecommendationEngineTest {

    private val now = 1_800_000_000_000L
    private val hour = 60L * 60 * 1000
    private val day = 24 * hour

    /** [uploader] lands in `Track.artist`, exactly as the YouTube parser fills it. */
    private fun track(id: String, title: String, uploader: String? = "Some Channel") = Track(
        id = id,
        title = title,
        artist = uploader,
        channelId = uploader?.lowercase()?.replace(' ', '-'),
        thumbnailUrl = null,
        durationMs = 200_000L,
        source = TrackSource.YOUTUBE,
        addedAt = null,
    )

    private fun record(track: Track, agoMs: Long, playedMs: Long = 120_000L) = ListeningRecord(
        event = ListeningEvent(track.id, now - agoMs, playedMs, completed = true),
        track = track,
    )

    private fun profile(
        listening: List<ListeningRecord> = emptyList(),
        favorites: List<Track> = emptyList(),
        rejections: List<NotInterestedFeedback> = emptyList(),
        sessionStartedAt: Long = Long.MAX_VALUE,
    ) = TasteProfileBuilder.build(
        TasteInputs(
            listening = listening,
            favorites = favorites,
            rejections = rejections,
            sessionStartedAtMillis = sessionStartedAt,
        ),
        nowMillis = now,
    )

    // --- metadata -------------------------------------------------------------------------------

    @Test
    fun `artist is read from the title, not from the uploading channel`() {
        val identity = TrackMetadata.of(
            track("a", "Ado - Usseewa (Official Video)", uploader = "Golden Network"),
        )
        assertEquals(listOf("ado"), identity.artists)
        assertEquals("Ado", identity.displayArtist)
        assertEquals("Golden Network", identity.uploader)
        assertEquals("Usseewa", identity.cleanTitle)
        assertEquals(MetadataConfidence.PARSED_TITLE, identity.confidence)
    }

    @Test
    fun `a YouTube Music song or a Topic upload keeps the artist it credits`() {
        // YouTube Music's own album art: the artist field is the credited artist, not a channel.
        val song = TrackMetadata.of(
            track("m", "Glimpse of Us", uploader = "Joji")
                .copy(thumbnailUrl = "https://lh3.googleusercontent.com/abc=w544-h544-l90-rj"),
        )
        assertEquals(listOf("joji"), song.artists)
        assertEquals("Joji", song.displayArtist)
        assertEquals(MetadataConfidence.CREDITED, song.confidence)

        val topic = TrackMetadata.of(track("t", "Sanctuary", uploader = "Joji - Topic"))
        assertEquals("Joji", topic.displayArtist)

        // The same title on a plain upload, with a video frame for a thumbnail, is still unknown.
        val upload = TrackMetadata.of(
            track("u", "Glimpse of Us", uploader = "Lyrics Hub")
                .copy(thumbnailUrl = "https://i.ytimg.com/vi/u/hqdefault.jpg"),
        )
        assertNull(upload.displayArtist)
    }

    @Test
    fun `an unattributable title reports unknown rather than borrowing the uploader`() {
        val identity = TrackMetadata.of(track("b", "BARUDAK PHONK TERROR", uploader = "Phonk Club"))
        assertTrue(identity.artists.isEmpty())
        assertNull(identity.displayArtist)
        assertEquals(MetadataConfidence.UNKNOWN, identity.confidence)
        // The uploader is still known — it is just never promoted into an artist.
        assertEquals("Phonk Club", identity.uploader)
    }

    @Test
    fun `collaborations and compilations are read correctly`() {
        assertEquals(
            listOf("rich brian", "niki", "warren hue"),
            TrackMetadata.of(track("c", "Rich Brian, NIKI & Warren Hue - California")).artists,
        )
        // "Top 50" is not a credit, and must not become an artist.
        assertTrue(TrackMetadata.of(track("d", "Top 50 - Best Hits 2025")).artists.isEmpty())
    }

    @Test
    fun `script and style are read from the track text`() {
        assertEquals(LanguageSignal.JAPANESE, LanguageSignal.detect("うっせぇわ"))
        // "live" is a format, not a style, and is deliberately not in the vocabulary.
        assertEquals(setOf("jazz"), StyleTags.of("Indonesian Jazz (Live)"))
    }

    // --- TEST A: uploader independence ----------------------------------------------------------

    @Test
    fun `one uploader cannot fill the list`() {
        val history = (1..8).map {
            record(track("h$it", "Artist $it - Song $it", uploader = "Golden Network"), agoMs = hour)
        }
        val taste = profile(history)

        val candidates = (1..10).map {
            Candidate(
                track("g$it", "Someone $it - Track $it", uploader = "Golden Network"),
                setOf(CandidateSource.RELATED_ARTIST),
            )
        } + (1..10).map {
            Candidate(
                track("o$it", "Other $it - Track $it", uploader = "Different Channel"),
                setOf(CandidateSource.RELATED_TRACK),
            )
        }

        val ranked = RecommendationRanker.rank(candidates, taste, limit = 10)
        val fromOneChannel = ranked.tracks.count { it.artist == "Golden Network" }

        assertTrue(
            "a single uploader took $fromOneChannel of 10 slots",
            fromOneChannel <= RecommendationWeights().maxPerUploader,
        )
    }

    @Test
    fun `an over-represented uploader is penalised rather than rewarded`() {
        val history = (1..8).map {
            record(track("h$it", "Artist $it - Song $it", uploader = "Big Channel"), agoMs = hour)
        }
        val taste = profile(history)

        // Two different songs, equal on every signal but the channel. (Identical titles would be
        // collapsed as one song by the deduplication layer, which is a different behaviour.)
        val candidates = listOf(
            Candidate(track("x", "Newcomer - Song One", uploader = "Big Channel"), setOf(CandidateSource.GENRE)),
            Candidate(track("y", "Newcomer - Song Two", uploader = "Small Channel"), setOf(CandidateSource.GENRE)),
        )

        assertEquals("y", RecommendationRanker.rank(candidates, taste, limit = 1).tracks.single().id)
    }

    // --- TEST B and C: session vs long term -----------------------------------------------------

    @Test
    fun `the session leads without erasing long-term taste`() {
        val jazz = (1..6).map { record(track("j$it", "Indo Jazz - Tune $it"), agoMs = 10 * day) }
        val session = listOf(
            record(track("s1", "Ado - Usseewa"), agoMs = 5 * 60 * 1000),
            record(track("s2", "YOASOBI - Idol"), agoMs = 4 * 60 * 1000),
            record(track("s3", "Eve - Kaikai Kitan"), agoMs = 3 * 60 * 1000),
        )
        val taste = profile(jazz + session, sessionStartedAt = now - 10 * 60 * 1000)

        assertEquals(setOf("ado", "yoasobi", "eve"), taste.sessionArtistAffinity.keys)
        // The long view still remembers the jazz, so it is not forgotten.
        assertTrue(taste.artistAffinity.containsKey("indo jazz"))

        val candidates = listOf(
            Candidate(track("n1", "Ado - Odo"), setOf(CandidateSource.RELATED_ARTIST)),
            Candidate(track("n2", "Indo Jazz - Another"), setOf(CandidateSource.RELATED_ARTIST)),
        )
        val ranked = RecommendationRanker.rank(candidates, taste, limit = 2)

        assertEquals("n1", ranked.tracks.first().id)
        assertEquals(2, ranked.tracks.size)
    }

    // --- TEST D: negative feedback --------------------------------------------------------------

    @Test
    fun `a fresh rejection removes the track and dents its artist`() {
        val history = (1..6).map { record(track("h$it", "Ado - Song $it"), agoMs = hour) }
        val taste = profile(
            history,
            rejections = listOf(
                NotInterestedFeedback("f1", "reject-me", "Ado", now - hour, RecommendationSection.TOP_DAILY),
            ),
        )

        val candidates = listOf(
            Candidate(track("reject-me", "Ado - Rejected"), setOf(CandidateSource.RELATED_ARTIST)),
            Candidate(track("keep-me", "Ado - Kept"), setOf(CandidateSource.RELATED_ARTIST)),
        )

        assertEquals(
            listOf("keep-me"),
            RecommendationRanker.rank(candidates, taste, limit = 10).tracks.map { it.id },
        )
        assertTrue(taste.rejectedArtists.getValue("ado") > 0.0)
    }

    @Test
    fun `an old rejection fades instead of banning the track forever`() {
        val old = profile(
            rejections = listOf(
                NotInterestedFeedback("f", "t", "Artist", now - 200 * day, RecommendationSection.TOP_DAILY),
            ),
        )
        assertFalse(old.isRejected("t"))
        assertTrue((old.rejectedTracks["t"] ?: 0.0) > 0.0)
    }

    @Test
    fun `a rejection does not blacklist a language or a style`() {
        val taste = profile(
            rejections = listOf(
                NotInterestedFeedback("f", "t", "Artist", now - hour, RecommendationSection.TOP_DAILY),
            ),
        )
        assertTrue(taste.languageAffinity.isEmpty())
        assertTrue(taste.styleAffinity.isEmpty())
    }

    @Test
    fun `a five second play is a weak negative, not a verdict`() {
        val taste = profile(
            listOf(
                ListeningRecord(
                    event = ListeningEvent("t", now - hour, 5_000L, completed = false),
                    track = track("t", "Artist - Song"),
                ),
            ),
        )
        assertEquals(0, taste.meaningfulPlays)
        assertTrue((taste.skippedTracks["t"] ?: 0.0) > 0.0)
        // One short play must not reach the strength of an explicit rejection.
        assertTrue(taste.skippedTracks.getValue("t") < TasteProfile.EXCLUSION_THRESHOLD)
    }

    // --- TEST E and F: exploration and diversity ------------------------------------------------

    @Test
    fun `exploration slots are reserved for tracks never played`() {
        val history = (1..8).map { record(track("h$it", "Artist $it - Song $it"), agoMs = hour) }
        val taste = profile(history)

        val familiar = history.map { Candidate(it.track, setOf(CandidateSource.LIBRARY)) }
        val fresh = (1..6).map {
            Candidate(track("f$it", "Newcomer $it - Song"), setOf(CandidateSource.GENRE))
        }

        val ranked = RecommendationRanker.rank(
            candidates = familiar + fresh,
            profile = taste,
            limit = 10,
            weights = RecommendationWeights(explorationRatio = 0.3),
        )
        val unheard = ranked.tracks.count { it.id !in taste.heardTrackIds }

        assertTrue("only $unheard of 10 were new", unheard >= 3)
    }

    @Test
    fun `one artist cannot take the whole row`() {
        val history = (1..6).map { record(track("h$it", "Ado - Song $it"), agoMs = hour) }
        val taste = profile(history)

        // Distinct uploaders, so this measures the artist cap rather than the uploader cap.
        val candidates = (1..8).map {
            Candidate(
                track("a$it", "Ado - Track $it", uploader = "Channel A$it"),
                setOf(CandidateSource.RELATED_ARTIST),
            )
        } + (1..4).map {
            Candidate(
                track("b$it", "Eve - Track $it", uploader = "Channel B$it"),
                setOf(CandidateSource.RELATED_ARTIST),
            )
        }

        val ranked = RecommendationRanker.rank(candidates, taste, limit = 6)

        assertEquals(2, ranked.tracks.count { TrackMetadata.of(it).primaryArtist == "ado" })
        assertEquals(2, ranked.tracks.count { TrackMetadata.of(it).primaryArtist == "eve" })
    }

    // --- explanations ---------------------------------------------------------------------------

    @Test
    fun `every recommendation can say why it is there`() {
        val history = (1..6).map { record(track("h$it", "Ado - Song $it"), agoMs = hour) }
        val taste = profile(history)

        val ranked = RecommendationRanker.rank(
            listOf(Candidate(track("n", "Ado - New"), setOf(CandidateSource.RELATED_TRACK))),
            taste,
            limit = 1,
        )

        val explanation = ranked.explanations.single()
        assertEquals("n", explanation.trackId)
        assertTrue(explanation.positives.any { it.signal == "longTermArtist" })
        assertTrue(explanation.reasons.any { it.contains("Ado") })
        assertTrue(explanation.sources.contains(CandidateSource.RELATED_TRACK))
    }

    @Test
    fun `agreement between strategies is worth something`() {
        val taste = profile((1..6).map { record(track("h$it", "Ado - Song $it"), agoMs = hour) })

        // Distinct songs: two uploads of the same one would be collapsed rather than compared.
        val single = Candidate(track("x", "Someone - Song One"), setOf(CandidateSource.GENRE))
        val agreed = Candidate(
            track("y", "Someone - Song Two"),
            setOf(CandidateSource.GENRE, CandidateSource.RELATED_TRACK, CandidateSource.LANGUAGE),
        )

        assertEquals("y", RecommendationRanker.rank(listOf(single, agreed), taste, limit = 2).tracks.first().id)
    }

    @Test
    fun `favourites count as taste even without a play`() {
        val taste = profile(favorites = listOf(track("f", "Vaundy - Odoriko")))
        assertTrue(taste.curatedArtistAffinity.containsKey("vaundy"))
    }
}
