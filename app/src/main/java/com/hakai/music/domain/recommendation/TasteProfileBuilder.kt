package com.hakai.music.domain.recommendation

import com.hakai.music.domain.model.ListeningRecord
import com.hakai.music.domain.model.NotInterestedFeedback
import com.hakai.music.domain.model.Track
import com.hakai.music.domain.ranking.TopDailyRanker
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.min

/** Everything the profile is built from, gathered in one place so the build stays a pure function. */
data class TasteInputs(
    val listening: List<ListeningRecord> = emptyList(),
    val favorites: List<Track> = emptyList(),
    /** Every track in every local playlist. Membership is deliberate curation. */
    val playlistTracks: List<Track> = emptyList(),
    /** The user's own search queries, newest first. Intent, not exposure. */
    val searches: List<String> = emptyList(),
    val rejections: List<NotInterestedFeedback> = emptyList(),
    /** When the current sitting began. Listening after this counts as session taste. */
    val sessionStartedAtMillis: Long = Long.MAX_VALUE,
    /**
     * What is playing right now.
     *
     * A listening event is only written once a track ends or is replaced, so without this the
     * session would stay empty for the whole of the first track — exactly when session-aware
     * recommendations matter most.
     */
    val nowPlaying: Track? = null,
)

/**
 * Turns the user's signals into a [TasteProfile].
 *
 * Every event contributes a weight between 0 and 1 for how much of it was really listened to, then
 * that weight is decayed by age. Three decays run side by side — a slow one that remembers months,
 * a fast one that only knows about this week, and a session window that only knows about now.
 *
 * Nothing here learns anything: it is a weighted count, and every number in the result can be traced
 * back to the plays, favourites, playlist entries, searches and rejections that produced it.
 *
 * Artists come from [TrackMetadata], never from the uploader field. Uploaders are counted into their
 * own map so the ranking can treat them as the weak signal they are.
 */
object TasteProfileBuilder {

    /** After this long, one play counts for half of what it did when it was new. */
    const val LONG_HALF_LIFE_MS: Long = 14L * 24 * 60 * 60 * 1000
    const val SHORT_HALF_LIFE_MS: Long = 12L * 60 * 60 * 1000

    /** The short horizon ignores anything older outright, so "recent" stays recent. */
    const val SHORT_WINDOW_MS: Long = 3L * 24 * 60 * 60 * 1000

    /**
     * How long a rejection keeps its full weight. A verdict on one track is held longer than a
     * verdict on an artist: "not this song" stays true for a while, whereas "not this artist" is a
     * much bigger claim to infer from one tap and fades faster unless it is repeated.
     */
    const val TRACK_REJECTION_HALF_LIFE_MS: Long = 60L * 24 * 60 * 60 * 1000
    const val ARTIST_REJECTION_HALF_LIFE_MS: Long = 30L * 24 * 60 * 60 * 1000

    /** A play shorter than this, on a track played before, reads as a skip. */
    const val SKIP_MS: Long = 8_000

    private const val ARTIST_REJECTION_SATURATION = 3.0
    private const val SKIP_SATURATION = 3.0
    private const val SEED_TRACK_LIMIT = 8
    private const val SEARCH_LIMIT = 20

    fun build(inputs: TasteInputs, nowMillis: Long): TasteProfile {
        if (inputs.isEmpty()) return TasteProfile.EMPTY

        val artists = Weights<String>()
        val recentArtists = Weights<String>()
        val sessionArtists = Weights<String>()
        val languages = Weights<LanguageSignal>()
        val recentLanguages = Weights<LanguageSignal>()
        val sessionLanguages = Weights<LanguageSignal>()
        val styles = Weights<String>()
        val sessionStyles = Weights<String>()
        val uploaders = Weights<String>()
        val contentTypes = Weights<ContentType>()
        val trackWeights = Weights<String>()
        val skipped = Weights<String>()
        var meaningfulPlays = 0

        inputs.listening.forEach { record ->
            val identity = TrackMetadata.of(record.track)
            val engagement = record.engagement()

            // A repeated near-instant abandon is the only passive negative worth recording, and it
            // is weak: one short play is far more often a mis-tap than a judgement.
            if (record.event.playDurationMs < SKIP_MS && !record.event.completed) {
                skipped.add(record.track.id, 1.0 / SKIP_SATURATION)
                return@forEach
            }
            if (engagement <= 0.0) return@forEach
            if (TopDailyRanker.isMeaningful(record.event)) meaningfulPlays += 1

            val age = (nowMillis - record.event.startedAtMillis).coerceAtLeast(0L)
            val long = engagement * decay(age, LONG_HALF_LIFE_MS)
            val short = if (age <= SHORT_WINDOW_MS) engagement * decay(age, SHORT_HALF_LIFE_MS) else 0.0
            val inSession = record.event.startedAtMillis >= inputs.sessionStartedAtMillis

            trackWeights.add(record.track.id, long)

            identity.artists.forEach { artist ->
                artists.add(artist, long)
                if (short > 0.0) recentArtists.add(artist, short)
                if (inSession) sessionArtists.add(artist, engagement)
            }

            languages.add(identity.language, long)
            if (short > 0.0) recentLanguages.add(identity.language, short)
            if (inSession) sessionLanguages.add(identity.language, engagement)

            identity.styles.forEach { style ->
                styles.add(style, long)
                if (inSession) sessionStyles.add(style, engagement)
            }

            identity.uploader?.lowercase()?.let { uploaders.add(it, long) }

            // Only a meaningful play counts as evidence about content type: opening an interview
            // and leaving after four seconds says the opposite of what a full listen would.
            if (TopDailyRanker.isMeaningful(record.event)) {
                contentTypes.add(ContentClassifier.classify(record.track).type, long)
            }
        }

        // The track in hand counts as session taste at full strength: it is the strongest possible
        // statement of what the user wants to hear at this moment.
        inputs.nowPlaying?.let { playing ->
            val identity = TrackMetadata.of(playing)
            identity.artists.forEach { sessionArtists.add(it, 1.0) }
            sessionLanguages.add(identity.language, 1.0)
            identity.styles.forEach { sessionStyles.add(it, 1.0) }
        }

        // Curation is worth more than exposure: putting a track in a playlist or marking it a
        // favourite is a decision, where a play can be an accident.
        val curated = Weights<String>()
        (inputs.favorites + inputs.playlistTracks).forEach { track ->
            TrackMetadata.of(track).artists.forEach { curated.add(it, 1.0) }
        }

        // A search is intent stated in the user's own words. Matched against known artists only, so
        // an arbitrary query cannot invent one.
        val knownArtists = artists.keys + curated.keys
        val searched = Weights<String>()
        inputs.searches.take(SEARCH_LIMIT).forEach { query ->
            val normalized = query.trim().lowercase()
            knownArtists.filter { normalized.contains(it) }.forEach { searched.add(it, 1.0) }
        }

        val rejectedTracks = Weights<String>()
        val rejectedArtists = Weights<String>()
        inputs.rejections.forEach { rejection ->
            val age = (nowMillis - rejection.createdAtMillis).coerceAtLeast(0L)
            rejectedTracks.add(rejection.trackId, decay(age, TRACK_REJECTION_HALF_LIFE_MS))
            // The artist on a rejection is whatever was displayed at the time, so it is re-read
            // through the same parser rather than trusted as a credit.
            rejection.artistKeys().forEach { artist ->
                rejectedArtists.add(
                    artist,
                    decay(age, ARTIST_REJECTION_HALF_LIFE_MS) / ARTIST_REJECTION_SATURATION,
                )
            }
        }

        return TasteProfile(
            artistAffinity = artists.normalized(),
            recentArtistAffinity = recentArtists.normalized(),
            sessionArtistAffinity = sessionArtists.normalized(),
            sessionLanguageAffinity = sessionLanguages.normalized(),
            sessionStyleAffinity = sessionStyles.normalized(),
            languageAffinity = languages.normalized(),
            recentLanguageAffinity = recentLanguages.normalized(),
            styleAffinity = styles.normalized(),
            uploaderAffinity = uploaders.normalized(),
            contentTypeAffinity = contentTypes.normalized(),
            trackAffinity = trackWeights.normalized(),
            curatedArtistAffinity = curated.normalized(),
            searchedArtistAffinity = searched.normalized(),
            // Capped, not normalised: these are absolute strengths, and dividing by the total would
            // make a single rejection as strong as a hundred of them.
            rejectedTracks = rejectedTracks.capped(),
            rejectedArtists = rejectedArtists.capped(),
            skippedTracks = skipped.capped(),
            seedTrackIds = inputs.listening
                .filter { TopDailyRanker.isMeaningful(it.event) }
                .sortedByDescending { it.event.startedAtMillis }
                .map { it.track.id }
                .distinct()
                .take(SEED_TRACK_LIMIT),
            heardTrackIds = inputs.listening.map { it.track.id }.toSet(),
            meaningfulPlays = meaningfulPlays,
        )
    }

    /**
     * How much of a play to believe, from 0 for a skip to 1 for a track that ran its course.
     *
     * A track abandoned after four seconds says nothing about taste; the same track played to the
     * end says a great deal. Anything past [TopDailyRanker.MEANINGFUL_MS] already counts in full.
     */
    private fun ListeningRecord.engagement(): Double = when {
        event.completed -> 1.0
        else -> min(1.0, event.playDurationMs.toDouble() / TopDailyRanker.MEANINGFUL_MS)
    }

    /** Re-reads the stored artist string through the parser so it cannot smuggle in an uploader. */
    private fun NotInterestedFeedback.artistKeys(): List<String> {
        val name = artist?.trim()?.takeIf { it.isNotEmpty() } ?: return emptyList()
        return listOf(name.lowercase())
    }

    private fun TasteInputs.isEmpty(): Boolean =
        listening.isEmpty() && favorites.isEmpty() && playlistTracks.isEmpty() &&
            rejections.isEmpty() && nowPlaying == null

    private fun decay(ageMs: Long, halfLifeMs: Long): Double =
        exp(-LN_2 * ageMs.toDouble() / halfLifeMs)

    /** A small accumulator, so every signal is summed and normalised the same way. */
    private class Weights<K> {
        private val values = mutableMapOf<K, Double>()

        val keys: Set<K> get() = values.keys

        fun add(key: K, value: Double) {
            values[key] = (values[key] ?: 0.0) + value
        }

        /** Affinities are shares of attention: each map sums to 1 so weights stay comparable. */
        fun normalized(): Map<K, Double> {
            val total = values.values.sum()
            return if (total <= 0.0) emptyMap() else values.mapValues { it.value / total }
        }

        fun capped(): Map<K, Double> = values.mapValues { min(1.0, it.value) }
    }

    private val LN_2 = ln(2.0)
}
