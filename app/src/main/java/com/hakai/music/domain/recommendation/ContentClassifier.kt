package com.hakai.music.domain.recommendation

import com.hakai.music.domain.model.Track
import kotlin.math.abs

/** What a candidate actually is. A music app has to be able to tell these apart. */
enum class ContentType(val isMusic: Boolean) {
    SONG(true),
    MUSIC_VIDEO(true),
    LIVE(true),
    COVER(true),
    REMIX(true),
    OTHER_MUSIC(true),

    /**
     * A full album, a "Top 50" or "nonstop" playlist upload, a megamix: music, but hours of it in
     * one video. Not a song, so it does not belong in a song radio or on Home, where Spotify would
     * show the songs rather than the compilation.
     */
    COMPILATION(false),
    INTERVIEW(false),
    VLOG(false),
    REACTION(false),
    PODCAST(false),
    NEWS_DOCUMENTARY(false),
    SHORT_CLIP(false),
    NON_MUSIC(false),
    UNKNOWN(false),
}

/**
 * The verdict on one candidate.
 *
 * [musicScore] is how much of the evidence points at music, 0 to 1. [confidence] is how much
 * evidence there was at all — a title with no signal either way scores 0.5 music with low
 * confidence, which is very different from a title that positively says "Interview".
 */
data class ContentClassification(
    val type: ContentType,
    val musicScore: Double,
    val confidence: Double,
    val reasons: List<String>,
)

/**
 * Decides whether a candidate is music, and what kind.
 *
 * The catalogue is ordinary YouTube, so an artist's related videos contain interviews, vlogs,
 * reactions and documentaries alongside the songs. Without this, "related to YOASOBI" and "a YOASOBI
 * song" are the same thing to the ranker, and the queue fills with talking.
 *
 * No single signal decides the answer. Title keywords carry most of the weight because they are the
 * only rich text available; the uploader contributes only the two things a channel genuinely tells
 * us (a `- Topic` channel is YouTube's own canonical music upload, VEVO is a music distributor); and
 * duration is a nudge, never a rule — a 90-second song and a 40-minute live set are both music.
 */
object ContentClassifier {

    /** Phrases that name the kind of upload outright, strongest evidence first. */
    private val TYPE_MARKERS: List<Pair<Regex, ContentType>> = listOf(
        // First: "Full Album (Official Audio)" is a compilation however it is labelled.
        marker(
            "full album", "compilation", "nonstop", "non stop", "non-stop", "playlist", "greatest hits",
            "best songs", "hits collection", "songs collection", "top hits",
            "megamix", "medley", "lagu terbaik", "kumpulan lagu", "lagu hits",
        ) to ContentType.COMPILATION,
        // "Top 20 …", "Best 100 English Songs": a ranked list is a playlist, whatever follows.
        Regex("""\b(top|best)\s+\d{2,3}\b""") to ContentType.COMPILATION,
        marker("official audio", "official music video", "official video", "official mv") to ContentType.MUSIC_VIDEO,
        marker("music video") to ContentType.MUSIC_VIDEO,
        marker("lyric video", "lyrics video", "lyrics", "lyric", "letra", "vietsub", "sub indo") to ContentType.SONG,
        marker("audio", "album", "single", "visualizer", "topic") to ContentType.SONG,
        // Deliberately concrete. A bare "tour" or "festival" appears in tour vlogs and festival
        // documentaries just as often as in live recordings, and guessing wrong sends talk content
        // into a music queue.
        marker("live at", "live in", "live performance", "live session", "live version", "concert") to ContentType.LIVE,
        marker("cover", "covered by") to ContentType.COVER,
        marker("remix", "bootleg", "mashup", "edit", "flip") to ContentType.REMIX,
        marker("instrumental", "karaoke", "off vocal", "acoustic", "piano version") to ContentType.OTHER_MUSIC,
        marker("interview", "talk show", "press conference", "q&a", "qanda") to ContentType.INTERVIEW,
        marker("vlog", "behind the scenes", "making of", "bts of", "day in the life", "diary") to ContentType.VLOG,
        marker("reaction", "reacts", "reacting", "react to", "first listen") to ContentType.REACTION,
        marker("podcast", "episode", "ep.") to ContentType.PODCAST,
        marker("documentary", "news", "announcement", "commentary", "review", "explained", "analysis") to ContentType.NEWS_DOCUMENTARY,
        marker("shorts", "short clip", "teaser", "trailer", "preview", "snippet") to ContentType.SHORT_CLIP,
    )

    /** A YouTube auto-generated music channel. The strongest non-title music signal available. */
    private const val TOPIC_SUFFIX = " - topic"

    private const val NEUTRAL_MUSIC_SCORE = 0.5

    /** Below this a track is short enough to be a clip rather than a song — a nudge, not a rule. */
    private const val SHORT_MS = 70_000L

    /** Above this it is long enough to be a set, a mix or a talk — again only a nudge. */
    private const val LONG_MS = 20L * 60 * 1000

    /** Long enough that it is many songs, not one. */
    private const val COMPILATION_MS = 30L * 60 * 1000

    fun classify(track: Track): ContentClassification {
        val title = track.title.lowercase()
        val uploader = track.artist?.lowercase().orEmpty()
        val reasons = mutableListOf<String>()

        var musicEvidence = 0.0
        var nonMusicEvidence = 0.0
        var type: ContentType? = null

        // 1. What the title says it is. First match wins, so the list is ordered by specificity.
        TYPE_MARKERS.forEach { (pattern, candidateType) ->
            val hit = pattern.find(title) ?: return@forEach
            if (type == null) {
                type = candidateType
                reasons += "title says \"${hit.value}\" → ${candidateType.name}"
            }
            if (candidateType.isMusic) musicEvidence += MARKER_WEIGHT else nonMusicEvidence += MARKER_WEIGHT
        }

        // 2. What the channel is. A Topic channel is generated by YouTube for a music release, and
        //    that is a fact about the upload rather than a guess about the words in its title.
        if (uploader.endsWith(TOPIC_SUFFIX)) {
            musicEvidence += TOPIC_WEIGHT
            reasons += "uploaded by a - Topic channel"
            if (type == null) type = ContentType.SONG
        } else if (uploader.contains("vevo")) {
            musicEvidence += VEVO_WEIGHT
            reasons += "VEVO channel"
            if (type == null) type = ContentType.MUSIC_VIDEO
        }

        // 3. An artist credit in the title is itself weak evidence of a music upload: talk content
        //    is rarely titled "Artist - Something". So is YouTube Music crediting an artist.
        val identity = TrackMetadata.of(track)
        if (identity.confidence != MetadataConfidence.UNKNOWN) {
            musicEvidence += CREDIT_WEIGHT
            reasons += if (identity.confidence == MetadataConfidence.PARSED_TITLE) {
                "title carries an artist credit"
            } else {
                "YouTube Music credits an artist"
            }
        }

        // 4. Style words — the same weak genre stand-in the profile uses.
        if (identity.styles.isNotEmpty()) {
            musicEvidence += STYLE_WEIGHT
            reasons += "style words ${identity.styles}"
        }

        // 5. Duration, last and lightest. Never decisive on its own.
        track.durationMs?.let { duration ->
            when {
                duration < SHORT_MS -> {
                    nonMusicEvidence += DURATION_WEIGHT
                    reasons += "very short (${duration / 1000}s)"
                }

                duration > LONG_MS -> {
                    nonMusicEvidence += DURATION_WEIGHT
                    reasons += "very long (${duration / 60_000}m)"
                }

                else -> {
                    musicEvidence += DURATION_WEIGHT
                    reasons += "song-length"
                }
            }
        }

        // 6. Past half an hour, an upload that does not say it is a concert is a compilation.
        val duration = track.durationMs
        if (duration != null && duration > COMPILATION_MS &&
            (type == null || type == ContentType.SONG || type == ContentType.MUSIC_VIDEO)
        ) {
            type = ContentType.COMPILATION
            reasons += "over ${COMPILATION_MS / 60_000} minutes → COMPILATION"
        }

        val total = musicEvidence + nonMusicEvidence
        val musicScore = if (total <= 0.0) NEUTRAL_MUSIC_SCORE else musicEvidence / total
        val confidence = minOf(1.0, total / CONFIDENCE_SATURATION)

        val resolved = type ?: when {
            // No marker at all. Only commit to a type when the surrounding evidence is one-sided.
            musicScore >= COMMIT_THRESHOLD -> ContentType.SONG
            musicScore <= 1.0 - COMMIT_THRESHOLD -> ContentType.NON_MUSIC
            else -> ContentType.UNKNOWN
        }

        return ContentClassification(
            type = resolved,
            musicScore = musicScore,
            confidence = confidence,
            reasons = reasons,
        )
    }

    /** True when two durations are close enough to be the same recording. */
    fun durationsMatch(a: Long?, b: Long?): Boolean {
        if (a == null || b == null) return true
        return abs(a - b) <= DURATION_TOLERANCE_MS
    }

    private fun marker(vararg phrases: String): Regex =
        Regex(phrases.joinToString("|") { Regex.escape(it) })

    private const val MARKER_WEIGHT = 1.0
    private const val TOPIC_WEIGHT = 1.2
    private const val VEVO_WEIGHT = 0.8
    private const val CREDIT_WEIGHT = 0.5
    private const val STYLE_WEIGHT = 0.3
    private const val DURATION_WEIGHT = 0.25

    /** Evidence needed before the verdict is called confident. */
    private const val CONFIDENCE_SATURATION = 2.0

    /** How one-sided the evidence must be to name a type with no marker to go on. */
    private const val COMMIT_THRESHOLD = 0.75

    /** Two uploads of one song rarely differ by more than a few seconds of lead-in. */
    const val DURATION_TOLERANCE_MS = 8_000L
}
