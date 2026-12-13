package com.hakai.music.domain.recommendation

/**
 * The writing system a track's own text is in.
 *
 * This is the only language/region signal the catalogue actually carries: YouTube search results
 * have no language, region or genre field, but the title is real text and the script it is written
 * in is a genuine property of it. It separates Japanese, Korean, Chinese, Cyrillic, Thai, Arabic and
 * Devanagari listening from Latin-script listening. It cannot separate two languages that share a
 * script — Indonesian from English, say — and nothing here pretends it can.
 */
enum class LanguageSignal {
    JAPANESE,
    KOREAN,
    CHINESE,
    CYRILLIC,
    ARABIC,
    THAI,
    DEVANAGARI,
    LATIN,
    ;

    /**
     * Whether two titles look like they come from the same scene.
     *
     * Script equality is not the question. A Japanese catalogue writes one song in kanji, the next
     * in kana and the next in romaji, so [detect] hands back CHINESE, JAPANESE and LATIN for three
     * songs by one artist — which is why a queue seeded on a kanji title found no language
     * resemblance anywhere else in that artist's own scene. Han on its own is genuinely ambiguous
     * between the CJK languages and is treated as compatible with them, while LATIN is the bucket
     * everything unscripted falls into and so is evidence of nothing.
     */
    fun relatesTo(other: LanguageSignal): Boolean = when {
        this == LATIN || other == LATIN -> false
        this == other -> true
        else -> this in CJK && other in CJK
    }

    companion object {

        /** The dominant script across [texts], or [LATIN] when nothing else is present. */
        fun detect(vararg texts: String?): LanguageSignal {
            val counts = mutableMapOf<LanguageSignal, Int>()
            texts.filterNotNull().forEach { text ->
                text.forEach { char ->
                    val signal = char.signal()
                    if (signal != null) counts[signal] = (counts[signal] ?: 0) + 1
                }
            }
            // Kana settles it on its own: Japanese titles mix kana with Han characters, and the Han
            // characters alone would otherwise read as Chinese.
            counts[JAPANESE]?.let { if (it > 0) return JAPANESE }
            return counts.maxByOrNull { it.value }?.key ?: LATIN
        }


        private val CJK = setOf(JAPANESE, CHINESE, KOREAN)

        private fun Char.signal(): LanguageSignal? = when (code) {
            in 0x3040..0x30FF -> JAPANESE
            in 0xAC00..0xD7AF, in 0x1100..0x11FF -> KOREAN
            in 0x4E00..0x9FFF, in 0x3400..0x4DBF -> CHINESE
            in 0x0400..0x04FF -> CYRILLIC
            in 0x0600..0x06FF -> ARABIC
            in 0x0E00..0x0E7F -> THAI
            in 0x0900..0x097F -> DEVANAGARI
            else -> null
        }
    }
}

/**
 * Style words that appear in the track text itself.
 *
 * The catalogue exposes no genre field, so this is what stands in for one: a fixed vocabulary of
 * words people actually put in music titles. It is a weak signal and it is weighted as one, but
 * "the last twenty things you played all said *phonk*" is real information.
 */
object StyleTags {

    private val VOCABULARY = setOf(
        "acoustic", "ambient", "ballad", "bass", "blues", "bossa", "chill", "classical", "cover",
        "dangdut", "disco", "drill", "edm", "electronic", "folk", "funk", "gospel", "hiphop",
        "house", "indie", "instrumental", "jazz", "jpop", "keroncong", "kpop", "lofi", "mashup",
        "metal", "opm", "orchestra", "phonk", "piano", "pop", "punk", "rap", "reggae", "remix",
        "rnb", "rock", "shoegaze", "ska", "slowed", "soul", "techno", "trap", "unplugged",
    )

    /** Tokens from [texts] that are in the vocabulary. Empty for most tracks, which is fine. */
    fun of(vararg texts: String?): Set<String> = texts.filterNotNull()
        .flatMap { text -> text.lowercase().split(NON_WORD).filter { it.isNotBlank() } }
        .filter { it in VOCABULARY }
        .toSet()

    /** A style worth turning into a search, for genre-driven candidate generation. */
    fun searchQuery(style: String): String = when (style) {
        "jpop" -> "j-pop"
        "kpop" -> "k-pop"
        "rnb" -> "r&b"
        else -> style
    }

    private val NON_WORD = Regex("[^a-z0-9]+")
}

/**
 * What this device has learned about the person using it.
 *
 * Three horizons, kept apart on purpose:
 *
 *  - **long term** — months of listening, decaying slowly;
 *  - **recent** — the last few days;
 *  - **session** — what is being listened to right now.
 *
 * Ranking reads all three, which is what lets an evening of J-pop lead the recommendations without
 * erasing a year of Indonesian jazz underneath it.
 *
 * [uploaderAffinity] is deliberately its own field and deliberately weak. The catalogue's "artist"
 * is really the uploading channel (see [TrackIdentity]), and letting that stand in for taste is what
 * turned recommendations into a list of one channel's uploads. It is kept because a channel is a
 * real, mild signal — not because it is a substitute for knowing the artist.
 *
 * Every field is derived: the profile is a pure function of the listening log, favourites, playlists
 * and feedback, and can be rebuilt from them at any time.
 */
data class TasteProfile(
    val artistAffinity: Map<String, Double>,
    val recentArtistAffinity: Map<String, Double>,
    /** What is playing in this sitting. Empty until something is played. */
    val sessionArtistAffinity: Map<String, Double>,
    val sessionLanguageAffinity: Map<LanguageSignal, Double>,
    val sessionStyleAffinity: Map<String, Double>,
    val languageAffinity: Map<LanguageSignal, Double>,
    val recentLanguageAffinity: Map<LanguageSignal, Double>,
    val styleAffinity: Map<String, Double>,
    /** A weak metadata signal, never an artist. */
    val uploaderAffinity: Map<String, Double>,
    /**
     * How much of this listener's *deliberate* listening went to each kind of content.
     *
     * A music app leads with music by default, but somebody who repeatedly sits through interviews
     * has told us something. Only meaningful plays count, so a few accidental opens cannot move it.
     */
    val contentTypeAffinity: Map<ContentType, Double>,
    /** Per-track weight from repeated, completed listening. */
    val trackAffinity: Map<String, Double>,
    /** Deliberate curation: favourites and playlist membership, by artist key. */
    val curatedArtistAffinity: Map<String, Double>,
    /** Artists named in the user's own searches — intent, not exposure. */
    val searchedArtistAffinity: Map<String, Double>,
    val rejectedTracks: Map<String, Double>,
    val rejectedArtists: Map<String, Double>,
    /** Tracks abandoned within seconds, repeatedly. A weak negative, not a verdict. */
    val skippedTracks: Map<String, Double>,
    /** Recently and meaningfully played tracks, newest first — the seeds for related lookups. */
    val seedTrackIds: List<String>,
    /** Everything with any listening at all, so discovery can exclude what is already known. */
    val heardTrackIds: Set<String>,
    val meaningfulPlays: Int,
) {

    /**
     * Below this there is not enough listening to call anything personal, and Home says so rather
     * than dressing up a generic search as the user's own taste.
     */
    val isPersonal: Boolean get() = meaningfulPlays >= MIN_MEANINGFUL_PLAYS

    /**
     * The artists worth asking the catalogue about, most influential first.
     *
     * Session leads, then recent, then long term — the questions to ask are about now. Artists only
     * ever come from parsed titles, so a seed is never an uploader name.
     */
    fun seedArtists(limit: Int): List<String> =
        (sessionArtistAffinity.keys + recentArtistAffinity.keys + artistAffinity.keys)
            .distinct()
            .filterNot { (rejectedArtists[it] ?: 0.0) >= ARTIST_SEED_VETO }
            .sortedByDescending { artist ->
                SESSION_SEED_WEIGHT * (sessionArtistAffinity[artist] ?: 0.0) +
                    RECENT_SEED_WEIGHT * (recentArtistAffinity[artist] ?: 0.0) +
                    (artistAffinity[artist] ?: 0.0) +
                    CURATED_SEED_WEIGHT * (curatedArtistAffinity[artist] ?: 0.0) +
                    SEARCH_SEED_WEIGHT * (searchedArtistAffinity[artist] ?: 0.0)
            }
            .take(limit)

    /** The styles worth turning into genre queries. */
    fun seedStyles(limit: Int): List<String> =
        (sessionStyleAffinity.keys + styleAffinity.keys)
            .distinct()
            .sortedByDescending { style ->
                SESSION_SEED_WEIGHT * (sessionStyleAffinity[style] ?: 0.0) +
                    (styleAffinity[style] ?: 0.0)
            }
            .take(limit)

    /** The dominant script of what is being listened to now, falling back to the long view. */
    fun seedLanguage(): LanguageSignal? =
        sessionLanguageAffinity.maxByOrNull { it.value }?.key
            ?: languageAffinity.maxByOrNull { it.value }?.key

    /** True while the verdict on [trackId] is recent enough to keep it out of the pool entirely. */
    fun isRejected(trackId: String): Boolean =
        (rejectedTracks[trackId] ?: 0.0) >= EXCLUSION_THRESHOLD

    companion object {
        const val MIN_MEANINGFUL_PLAYS = 5

        /**
         * Half of one rejection's strength. A single "not interested" starts at 1.0 and crosses
         * back under this after one half-life, at which point the track may resurface — ranked
         * lower than it was, because the remainder is still subtracted.
         */
        const val EXCLUSION_THRESHOLD = 0.5

        /** An artist rejected this firmly is not worth asking the catalogue for more of. */
        const val ARTIST_SEED_VETO = 0.6

        private const val SESSION_SEED_WEIGHT = 3.0
        private const val RECENT_SEED_WEIGHT = 2.0
        private const val CURATED_SEED_WEIGHT = 1.5
        private const val SEARCH_SEED_WEIGHT = 1.0

        val EMPTY = TasteProfile(
            artistAffinity = emptyMap(),
            recentArtistAffinity = emptyMap(),
            sessionArtistAffinity = emptyMap(),
            sessionLanguageAffinity = emptyMap(),
            sessionStyleAffinity = emptyMap(),
            languageAffinity = emptyMap(),
            recentLanguageAffinity = emptyMap(),
            styleAffinity = emptyMap(),
            uploaderAffinity = emptyMap(),
            contentTypeAffinity = emptyMap(),
            trackAffinity = emptyMap(),
            curatedArtistAffinity = emptyMap(),
            searchedArtistAffinity = emptyMap(),
            rejectedTracks = emptyMap(),
            rejectedArtists = emptyMap(),
            skippedTracks = emptyMap(),
            seedTrackIds = emptyList(),
            heardTrackIds = emptySet(),
            meaningfulPlays = 0,
        )
    }
}
