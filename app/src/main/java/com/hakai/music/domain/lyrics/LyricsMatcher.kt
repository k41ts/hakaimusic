package com.hakai.music.domain.lyrics

import com.hakai.music.domain.model.Lyrics
import com.hakai.music.domain.model.LyricsLine
import com.hakai.music.domain.text.TextKeys
import kotlin.math.abs

/** What is known about the track lyrics are wanted for. */
data class LyricsQuery(
    val trackId: String,
    val title: String,
    val artist: String?,
    val durationMs: Long?,
)

/** One sheet a provider offered, before anything has decided whether it is the right one. */
data class LyricsCandidate(
    val source: String,
    val title: String,
    val artist: String?,
    val album: String?,
    val durationMs: Long?,
    val plain: String?,
    val synced: String?,
    /** The provider's own record that this recording has no words. */
    val instrumental: Boolean = false,
)

/**
 * Picks the sheet that actually belongs to the track.
 *
 * A lyrics provider answers a text query with whatever is closest, and "closest" routinely means a
 * cover, a remix, a different song with the same name, or the right song truncated to its first
 * verse. Fetching is the easy half; this is the half that decides whether what comes back is shown.
 *
 * The rules, in the order they matter:
 *
 *  - **A duration well outside the track's is not the track.** Discarded outright rather than
 *    ranked down — a three-minute sheet for a nine-minute recording is a different piece of music.
 *  - **Synced beats plain, by a lot.** A plain sheet is a fallback, never a preference.
 *  - **Truncated sheets are rejected.** A sheet whose last line lands in the first half of the song
 *    is a stub, and a stub that stops moving is worse than no lyrics at all.
 *  - **Title and artist agreement** decide between the survivors, compared with decoration removed
 *    so `Rockabye (Lyrics) feat. Sean Paul` matches `Rockabye`.
 *
 * The weights are a starting point, calibrated to prefer *nothing* over *wrong*: every penalty is
 * large enough to sink a candidate outright rather than to nudge it.
 */
object LyricsMatcher {

    /** Inside this, the sheet is for this recording. */
    private const val CLOSE_DURATION_MS = 3_000L

    /** Past this, it is a different one. */
    private const val WRONG_DURATION_MS = 10_000L

    /** A sheet ending before this share of the song has been read is a stub, not lyrics. */
    private const val MIN_COVERAGE = 0.6

    private const val SCORE_SYNCED = 200
    private const val SCORE_TITLE = 40
    private const val SCORE_ARTIST = 30
    private const val SCORE_CLOSE_DURATION = 25
    private const val PENALTY_TRUNCATED = -500

    /** Splits a credit list the way a provider might have written it differently from YouTube. */
    private val ARTIST_SPLIT = Regex("""\s*(?:,|&|;|/|\bfeat\.?\b|\bft\.?\b|\bwith\b|\bx\b)\s*""")

    /** Everything from a dash onwards: `Rockabye - Single Version` is still Rockabye. */
    private val TRAILING_QUALIFIER = Regex("""\s+[-–—]\s+.*$""")

    private val SHOUT = Regex("""^[^\p{Ll}]*$""")
    private val REPEATED_CHARACTER = Regex("""(\p{L})\1{2,}""")

    /** Above this share of shouty filler, the sheet is transcription noise rather than lyrics. */
    private const val MAX_SHOUT_SHARE = 0.17
    private const val MIN_SHOUTS_TO_REJECT = 3

    /**
     * @return the best usable sheet, or null when nothing offered was good enough. Returning null
     *   is a real outcome, not a failure: most of the catalogue has no lyrics anywhere.
     */
    fun best(query: LyricsQuery, candidates: List<LyricsCandidate>): Lyrics? {
        // A provider saying this very recording is an instrumental outranks any sheet sharing its
        // title: the sheets are for the sung original.
        // A record titled "(Instrumental)" is only the artist's other version and says nothing about
        // this one; the title has to name nothing but the song.
        if (candidates.any {
                it.instrumental && !Instrumental.looksInstrumental(it.title, null) && isThisRecording(query, it)
            }
        ) {
            return null
        }
        return candidates
            .filter { !it.instrumental && plausible(query, it) && identifies(query, it) }
            .map { candidate -> candidate to score(query, candidate) }
            .filter { (_, score) -> score > 0 }
            .maxByOrNull { (_, score) -> score }
            ?.first
            ?.toLyrics(query.trackId)
    }

    private fun isThisRecording(query: LyricsQuery, candidate: LyricsCandidate): Boolean =
        alike(query.title, candidate.title) &&
            (artistsOverlap(query.artist, candidate.artist) || durationsAgree(query, candidate))

    private fun plausible(query: LyricsQuery, candidate: LyricsCandidate): Boolean {
        if (candidate.synced.isNullOrBlank() && candidate.plain.isNullOrBlank()) return false
        val queryDuration = query.durationMs
        val candidateDuration = candidate.durationMs
        if (queryDuration != null && candidateDuration != null &&
            abs(queryDuration - candidateDuration) > WRONG_DURATION_MS
        ) {
            return false
        }
        return !isLowQuality(candidate)
    }

    /**
     * Whether this sheet is for *this song*, as opposed to merely being a well-formed sheet.
     *
     * Scoring alone cannot answer that: a perfectly synced sheet for a different song of the same
     * length out-scores everything on quality and is still wrong. Agreement has to be a gate.
     *
     * A title alone is not enough: many songs share one, so the artist or the length has to agree
     * with it. The artist agreeing with a near-identical length is enough on its own — a provider
     * that spells a title differently is common, two songs by one artist that run to within three
     * seconds of each other much less so.
     */
    private fun identifies(query: LyricsQuery, candidate: LyricsCandidate): Boolean {
        val sameArtist = artistsOverlap(query.artist, candidate.artist)
        val sameLength = durationsAgree(query, candidate)
        return (alike(query.title, candidate.title) && (sameArtist || sameLength)) || (sameArtist && sameLength)
    }

    private fun durationsAgree(query: LyricsQuery, candidate: LyricsCandidate): Boolean {
        val queryDuration = query.durationMs ?: return false
        val candidateDuration = candidate.durationMs ?: return false
        return abs(queryDuration - candidateDuration) <= CLOSE_DURATION_MS
    }

    private fun score(query: LyricsQuery, candidate: LyricsCandidate): Int {
        var score = 0
        if (alike(query.title, candidate.title)) score += SCORE_TITLE
        if (artistsOverlap(query.artist, candidate.artist)) score += SCORE_ARTIST

        val synced = candidate.syncedLines()
        if (synced.isNotEmpty()) {
            score += SCORE_SYNCED
            if (isTruncated(query.durationMs, synced)) score += PENALTY_TRUNCATED
        }

        if (durationsAgree(query, candidate)) score += SCORE_CLOSE_DURATION
        return score
    }

    /**
     * A sheet whose last line arrives long before the song ends. Providers carry plenty of these —
     * a first verse someone typed in and never finished — and on screen they read as the song
     * having stopped.
     */
    private fun isTruncated(durationMs: Long?, lines: List<LyricsLine>): Boolean {
        if (durationMs == null || durationMs <= 0L) return false
        val last = lines.lastOrNull()?.startMs ?: return true
        return last < durationMs * MIN_COVERAGE
    }

    /**
     * Rejects sheets that are mostly transcribed shouting — `AAAAH`, `WOOOOO`. They match a song's
     * duration and title perfectly well and tell the reader nothing.
     */
    private fun isLowQuality(candidate: LyricsCandidate): Boolean {
        val lines = (candidate.synced ?: candidate.plain).orEmpty()
            .lineSequence()
            .map { it.replace(Regex("""\[[^]]*]"""), "").trim() }
            .filter { it.isNotEmpty() }
            .toList()
        if (lines.isEmpty()) return true
        val shouts = lines.count { line ->
            SHOUT.matches(line) && REPEATED_CHARACTER.containsMatchIn(line.lowercase())
        }
        return shouts >= MIN_SHOUTS_TO_REJECT && shouts.toDouble() / lines.size >= MAX_SHOUT_SHARE
    }

    /** Same title once decoration, a trailing qualifier and punctuation are out of the way. */
    private fun alike(left: String, right: String): Boolean {
        val a = comparable(left)
        val b = comparable(right)
        return a.isNotEmpty() && a == b
    }

    private fun comparable(text: String): String =
        TextKeys.canonical(TextKeys.undecorated(text).replace(TRAILING_QUALIFIER, ""))

    /**
     * Any credit in common is enough. YouTube writes `Clean Bandit`, a provider writes
     * `Clean Bandit feat. Sean Paul`, and demanding the whole list match would reject the sheet.
     */
    private fun artistsOverlap(left: String?, right: String?): Boolean {
        if (left.isNullOrBlank() || right.isNullOrBlank()) return false
        val names = left.split(ARTIST_SPLIT).map { TextKeys.canonical(it) }.filter { it.isNotEmpty() }
        val others = right.split(ARTIST_SPLIT).map { TextKeys.canonical(it) }.filter { it.isNotEmpty() }
        return names.any { it in others }
    }

    private fun LyricsCandidate.syncedLines(): List<LyricsLine> =
        synced?.takeIf { it.isNotBlank() }?.let(LrcParser::parse).orEmpty()

    private fun LyricsCandidate.toLyrics(trackId: String): Lyrics? {
        val timed = syncedLines()
        if (timed.isNotEmpty()) {
            return Lyrics(trackId = trackId, source = source, synced = true, lines = timed)
        }
        val plainLines = plain?.takeIf { it.isNotBlank() }?.let(LrcParser::parsePlain).orEmpty()
        if (plainLines.isEmpty()) return null
        return Lyrics(trackId = trackId, source = source, synced = false, lines = plainLines)
    }
}
