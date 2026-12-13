package com.hakai.music.domain.recommendation

import com.hakai.music.domain.model.Track

/** Which surface is asking. One engine serves them all; only the parameters differ. */
enum class RecommendationSurface {
    TOP_DAILY,
    CURATED,
    YOU_MIGHT_ALSO_LIKE,

    /** What plays after the current track. The strictest surface: it plays without being chosen. */
    QUEUE,
}

/** How a candidate was found. Several strategies can contribute the same track. */
enum class CandidateSource {
    /** The catalogue's own "related to this" for a recently played track. */
    RELATED_TRACK,

    /** A search for an artist read out of a title the user actually played. */
    RELATED_ARTIST,

    /** A search built from a style word the user's listening is full of. */
    GENRE,

    /** A search built from the dominant script of what is being listened to. */
    LANGUAGE,

    /** Already in the listening history, favourites or a playlist. */
    LIBRARY,

    /** Generic popularity, used only when there is not enough history to rank anything. */
    FALLBACK,
}

/**
 * A track under consideration, with everything known about why it is here.
 *
 * [sources] is a set because the strategies overlap, and a track found by three of them is better
 * evidenced than one found by a single search.
 */
data class Candidate(
    val track: Track,
    val sources: Set<CandidateSource>,
    /** What produced it — an artist name, a style, a seed track id. For explanations. */
    val seeds: Set<String> = emptySet(),
) {
    fun merge(other: Candidate) = copy(sources = sources + other.sources, seeds = seeds + other.seeds)
}

/**
 * How good a representation of a song an upload is.
 *
 * When four video ids turn out to be the same track, this decides which one survives. The order is
 * about provenance, not popularity: YouTube's own Topic upload beats a fan re-upload even if the
 * re-upload was found by more strategies.
 */
object SourceQuality {

    fun of(track: Track, classification: ContentClassification): Double {
        val uploader = track.artist?.lowercase().orEmpty()
        val title = track.title.lowercase()
        var quality = 0.0
        if (uploader.endsWith(" - topic")) quality += TOPIC
        if (uploader.contains("vevo")) quality += VEVO
        if (title.contains("official audio")) quality += OFFICIAL_AUDIO
        if (title.contains("official")) quality += OFFICIAL
        if (title.contains("re-upload") || title.contains("reupload")) quality -= REUPLOAD
        quality += classification.musicScore * MUSIC
        quality += when (classification.type) {
            ContentType.SONG -> SONG_TYPE
            ContentType.MUSIC_VIDEO -> MUSIC_VIDEO_TYPE
            else -> 0.0
        }
        return quality
    }

    private const val TOPIC = 3.0
    private const val VEVO = 2.0
    private const val OFFICIAL_AUDIO = 2.0
    private const val OFFICIAL = 1.0
    private const val REUPLOAD = 2.0
    private const val MUSIC = 1.5
    private const val SONG_TYPE = 1.0
    private const val MUSIC_VIDEO_TYPE = 0.8
}

/**
 * What is playing right now, for the surface that has to answer "what comes next".
 *
 * A queue is a different question from Home. Home asks what this listener generally likes; a queue
 * asks what follows *this track*. Without that distinction the queue is a personalised shuffle —
 * technically diverse, and nothing to do with the song that is playing.
 */
data class QueueContext(
    val trackId: String,
    val normalizedTrackId: String,
    /** Artist keys read from the title. Empty when the title carried no credit. */
    val artists: Set<String>,
    val language: LanguageSignal,
    val styles: Set<String>,
) {
    val hasArtist: Boolean get() = artists.isNotEmpty()

    companion object {
        fun of(track: com.hakai.music.domain.model.Track): QueueContext {
            val identity = TrackMetadata.of(track)
            return QueueContext(
                trackId = identity.trackId,
                normalizedTrackId = identity.normalizedTrackId,
                artists = identity.artists.toSet(),
                language = identity.language,
                styles = identity.styles,
            )
        }
    }
}

/** One signal's contribution to a score. Positive or negative; both are recorded. */
data class SignalContribution(val signal: String, val value: Double)

/**
 * Why a candidate ended up where it did.
 *
 * Built for the debug surface and for future "Because you listen to …" labels. Scores are never
 * shown to users — [reasons] is the part meant for human eyes.
 */
data class RecommendationExplanation(
    val trackId: String,
    val title: String,
    val artist: String?,
    val uploader: String?,
    val score: Double,
    val sources: Set<CandidateSource>,
    val contributions: List<SignalContribution>,
    val reasons: List<String>,
    /**
     * Whether a reserved exploration slot is what let this in.
     *
     * Not the same question as "has the listener heard it" ([isUnheard]): in a fresh pool almost
     * nothing has been heard, so reading the two as one made every slot look like exploration and
     * hid the handful that genuinely were.
     */
    val isExploration: Boolean,
    /** Whether this track is new to the listener, which is what qualifies it for those slots. */
    val isUnheard: Boolean = isExploration,
    /** The song this upload is of. Two entries sharing one of these would be a duplicate. */
    val normalizedTrackId: String = "",
    val contentType: ContentType = ContentType.UNKNOWN,
    val musicScore: Double = 0.0,
    val classificationConfidence: Double = 0.0,
    val classificationReasons: List<String> = emptyList(),
    /** Uploads of this same song that were collapsed into this one. */
    val collapsedDuplicates: Int = 0,
    /** The artist of the track this queue was built around, if any. */
    val queueContextArtist: String? = null,
    /** Which stage of the queue this landed in: 1 is the contextual head, 3 the broad tail. */
    val queueContextStage: Int = 0,
    /** The context part of the score, before the positional weighting was applied. */
    val queueContextScore: Double = 0.0,
    /**
     * Where this candidate stood on score alone, before any cap or repetition penalty.
     *
     * Comparing it with the final position separates "it genuinely scored higher" from "diversity
     * moved it", which is the question that matters when a queue looks wrong.
     */
    val rankBeforeDiversity: Int = 0,
    /**
     * The number this slot was actually won with.
     *
     * [score] omits the context signals, because those are weighted by the position a candidate is
     * being considered for rather than folded in once. Reading [score] as the final number is what
     * made a queue head look wrong on paper: the current artist's six points lived entirely in the
     * part that was not being printed.
     */
    val effectiveScore: Double = 0.0,
    /** How much of [queueContextScore] counted at this position. */
    val contextWeight: Double = 0.0,
    /** What diversity charged this candidate at the moment it was taken. */
    val repetitionPenalty: Double = 0.0,
    /** What produced this candidate: an artist name, a style, or the track id it was related to. */
    val seeds: Set<String> = emptySet(),
    /**
     * Whether a RELATED_TRACK relationship is to the track actually playing.
     *
     * The pool asks the catalogue for related tracks twice over — once for the seed, and once for
     * each of the listener's own top tracks — and both answers carry the same source. Without this
     * the two are indistinguishable, and "related to something you played last week" reads as
     * "related to what is playing now".
     */
    val relatedToContextSeed: Boolean = false,
) {
    val positives: List<SignalContribution> get() = contributions.filter { it.value > 0.0 }
    val negatives: List<SignalContribution> get() = contributions.filter { it.value < 0.0 }

    /** One named signal's contribution, or zero when it did not fire. */
    fun contribution(signal: String): Double =
        contributions.firstOrNull { it.signal == signal }?.value ?: 0.0

    /**
     * The whole reasoning for one queue slot on a single line.
     *
     * Written for reading a real queue in logcat, where the question is always "why did *that* out
     * rank the relevant candidates" — so every term that could answer it is present, including the
     * ones that are zero.
     */
    fun debugLine(position: Int): String = buildString {
        append("#%02d ".format(position))
        append("final=%.2f base=%.2f ctx=%.2fx%.2f pen=%.2f preRank=%d ".format(
            effectiveScore, score, queueContextScore, contextWeight, repetitionPenalty,
            rankBeforeDiversity,
        ))
        append("cur=%.2f rel=%.2f ".format(contribution("currentArtist"), contribution("relatedArtist")))
        append(
            "style=%.2f lang=%.2f ".format(
                contribution("sessionStyle") + contribution("longTermStyle") + contribution("genre"),
                contribution("sessionLanguage") + contribution("recentLanguage") +
                    contribution("longTermLanguage") + contribution("language"),
            ),
        )
        append("sim=%.2f unrel=%.2f ".format(
            contribution("currentTrackSimilarity"), contribution("unrelatedToContext"),
        ))
        append(
            "long=%.2f rec=%.2f ".format(
                contribution("longTermArtist"),
                contribution("recentArtist"),
            ),
        )
        append("disc=%.2f ".format(contribution("discovery")))
        append("music=%.2f ctPen=%.2f ".format(contribution("musicPriority"), contribution("contentTypePenalty")))
        append("[$contentType] ")
        append(sources.joinToString("+") { it.name })
        if (CandidateSource.RELATED_TRACK in sources) {
            append(if (relatedToContextSeed) " relOf=SEED" else " relOf=HISTORY")
        }
        if (seeds.isNotEmpty()) append(" seeds=" + seeds.joinToString(",") { it.take(14) })
        if (isExploration) append(" EXPLORE")
        if (isUnheard && !isExploration) append(" new")
        append(" | ")
        append(artist ?: "unknown")
        append(" — ")
        append(title.take(46))
    }
}

/** A ranked result: the tracks, plus the reasoning behind them for anyone who wants to look. */
data class RankedRecommendations(
    val tracks: List<Track>,
    val explanations: List<RecommendationExplanation>,
)

/**
 * Every tunable number in the ranking, in one place.
 *
 * They are values rather than constants so the model can be tuned — per surface, in a test, or from
 * a future remote config — without editing the scoring function. The defaults are a starting point
 * chosen to keep any single signal from dominating, not a tuned result: real weights need real usage
 * data, and none of these are claimed to be optimal.
 */
data class RecommendationWeights(
    /** Artist read from a title, in the current sitting. The strongest short-term signal. */
    val sessionArtist: Double = 3.0,
    /** Artist over the last few days. */
    val recentArtist: Double = 2.0,
    /** Artist over months. Keeps long-term taste alive under a strong session. */
    val longTermArtist: Double = 1.2,
    /** Favourited or added to a playlist: a decision, not an accident. */
    val curatedArtist: Double = 1.5,
    /** Named in the user's own searches. */
    val searchedArtist: Double = 0.8,
    val sessionLanguage: Double = 0.9,
    val recentLanguage: Double = 0.6,
    val longTermLanguage: Double = 0.35,
    val sessionStyle: Double = 0.7,
    val longTermStyle: Double = 0.4,
    /** How much a track's own repeat history is worth, where the surface allows familiarity. */
    val trackAffinity: Double = 0.8,
    /** Found through the catalogue's related-tracks endpoint: real adjacency, not a name match. */
    val relatedTrackSource: Double = 0.7,
    val relatedArtistSource: Double = 0.35,
    val genreSource: Double = 0.25,
    val languageSource: Double = 0.15,
    /** Evidence bonus per additional strategy that independently found the same track. */
    val sourceAgreement: Double = 0.3,
    /** What an unheard track is worth on its own, before exploration slots are reserved. */
    val discovery: Double = 0.6,

    /**
     * The uploading channel. Small on purpose: it is metadata about who posted a file, not about
     * who made the music, and treating it as taste is the defect this model was rewritten to fix.
     */
    val uploader: Double = 0.25,

    /**
     * Charged once an uploader is over-represented in the profile. Without it, a listener whose
     * history is dominated by one big channel gets that channel back forever.
     */
    val excessiveUploaderPenalty: Double = 1.2,
    val excessiveUploaderThreshold: Double = 0.25,

    val rejectedTrack: Double = 2.0,
    val rejectedArtist: Double = 2.5,
    /** Repeated near-instant abandons. Weak by design — a skip is not a verdict. */
    val skipped: Double = 0.5,
    /** Charged per track already chosen from the same artist. */
    val artistRepetition: Double = 0.6,
    /** Charged per track already chosen from the same uploader. */
    val uploaderRepetition: Double = 0.45,

    /** Hard caps applied while picking, on top of the graded penalties above. */
    val maxPerArtist: Int = 2,
    val maxPerUploader: Int = 3,

    /**
     * The share of slots reserved for tracks the user has never played. Exploration candidates are
     * still ranked by taste, so this widens the pool without making it random.
     */
    val explorationRatio: Double = 0.2,

    /**
     * How much being music is worth. Applied to [ContentClassification.musicScore] scaled by its
     * confidence, so a confident "this is an interview" costs far more than an uncertain guess.
     */
    val musicPriority: Double = 2.5,

    /** Charged on top for the types a music app should actively push down. */
    val contentTypePenalty: Map<ContentType, Double> = mapOf(
        ContentType.INTERVIEW to 1.5,
        ContentType.VLOG to 1.8,
        ContentType.REACTION to 2.0,
        ContentType.PODCAST to 1.8,
        ContentType.NEWS_DOCUMENTARY to 1.5,
        ContentType.SHORT_CLIP to 1.2,
        ContentType.NON_MUSIC to 2.0,
        ContentType.COMPILATION to 2.0,
    ),

    /**
     * Below this music score a candidate is dropped outright rather than ranked low. Null leaves
     * everything in the running, which is what a search surface wants.
     */
    val musicClassificationThreshold: Double? = null,

    /**
     * Charged when a candidate is another upload of a song already in the list, or of the track the
     * surface was seeded from. Duplicates are normally removed outright; this covers what is left.
     */
    val duplicateTrackPenalty: Double = 3.0,

    /**
     * An extra, queue-specific brake on hearing the same artist repeatedly in a row. Home can show
     * two tracks by one artist side by side; a queue playing them back to back is more noticeable.
     */
    val sameArtistQueuePenalty: Double = 0.0,

    /**
     * How much repeated, deliberate listening to a non-music type is allowed to lift it. Small: a
     * few accidental plays must not turn a music app into a talk-show app.
     */
    val learnedContentTypeWeight: Double = 1.5,

    /**
     * Another track by the artist that is playing right now.
     *
     * Zero everywhere except the queue, and by far the largest weight there: "more of this artist"
     * is the single most likely answer to "what should follow this song". It is added to the score
     * rather than multiplied through it, so a rejected or non-music candidate by the same artist is
     * still held back by its own penalties.
     */
    val currentArtist: Double = 0.0,

    /**
     * A candidate that resembles the track playing now without being by the same artist — same
     * language, same style words, or found through that track's own related-tracks lookup.
     */
    val currentTrackSimilarity: Double = 0.0,
    /**
     * Charged to a candidate that shows no resemblance whatsoever to the track playing.
     *
     * Zero everywhere but a queue: Home and Curated are not answering "what follows this song", so
     * there is nothing for a candidate there to be unrelated to.
     */
    val unrelatedContextPenalty: Double = 0.0,

    /**
     * How many opening positions carry the context signals at full strength. After this the
     * weighting fades, so the queue opens close to the current track and widens as it goes.
     */
    val queueContextWindow: Int = 0,

    /** The position by which the context weighting has faded to [queueContextTail]. */
    val queueContextFade: Int = 0,

    /** What is left of the context weighting in the broad tail of the queue. */
    val queueContextTail: Double = 0.25,

    /**
     * How many tracks by the currently playing artist may run before the repetition penalty and the
     * artist cap start applying to them.
     *
     * For a queue, hearing the same artist several times running is the point, not a defect. The
     * cap still exists — it just starts after this run rather than at [maxPerArtist].
     */
    val currentArtistRun: Int = 0,
)
