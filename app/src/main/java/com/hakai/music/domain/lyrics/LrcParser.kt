package com.hakai.music.domain.lyrics

import com.hakai.music.domain.model.LyricsLine

/**
 * Reads the LRC format that every lyrics provider speaks.
 *
 *     [ar:YOASOBI]
 *     [offset:-500]
 *     [00:12.34]First line
 *     [00:20.00][01:04.00]A line that repeats
 *
 * Deliberately total: a malformed timestamp costs that one line, never the sheet. A provider's
 * output is remote text, and a sheet that is 90% right is still worth showing.
 */
object LrcParser {

    /** `[mm:ss.xx]`, `[mm:ss.xxx]` and `[mm:ss]` — the hundredths are optional in the wild. */
    private val TIMESTAMP = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")

    /** `[ar:…]`, `[ti:…]`, `[by:…]` — metadata, not a line. */
    private val METADATA = Regex("""^\[[a-zA-Z#]+:.*]$""")

    private val OFFSET = Regex("""^\[offset:\s*([+-]?\d+)\s*]$""", RegexOption.IGNORE_CASE)

    private const val MILLIS_PER_MINUTE = 60_000L
    private const val MILLIS_PER_SECOND = 1_000L

    /** @return timed lines in ascending order, or empty when nothing timed could be read. */
    fun parse(lrc: String): List<LyricsLine> {
        // An offset is the sheet's own correction, in milliseconds, and is subtracted from every
        // timestamp — that is the convention the format defines, not a choice made here.
        val offsetMs = lrc.lineSequence()
            .mapNotNull { OFFSET.find(it.trim())?.groupValues?.get(1)?.toLongOrNull() }
            .firstOrNull() ?: 0L

        return lrc.lineSequence()
            .flatMap { raw -> linesFrom(raw.trim(), offsetMs) }
            .sortedBy { it.startMs ?: 0L }
            .toList()
    }

    /** Plain lyrics: no timings, so nothing to sort and nothing to follow. */
    fun parsePlain(text: String): List<LyricsLine> =
        text.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { LyricsLine(startMs = null, text = it) }
            .toList()

    private fun linesFrom(raw: String, offsetMs: Long): Sequence<LyricsLine> {
        if (raw.isEmpty() || METADATA.matches(raw)) return emptySequence()
        val stamps = TIMESTAMP.findAll(raw).toList()
        if (stamps.isEmpty()) return emptySequence()

        // Only the run of timestamps at the front is a timestamp; a bracketed `[x]` inside the
        // words is part of the line.
        val prefixEnd = stamps
            .fold(0) { end, match -> if (match.range.first == end) match.range.last + 1 else end }
        val text = raw.substring(prefixEnd).trim()
        if (text.isEmpty()) return emptySequence()

        return stamps.asSequence()
            .filter { it.range.first < prefixEnd }
            .mapNotNull { match -> millisOf(match)?.minus(offsetMs)?.coerceAtLeast(0L) }
            .map { start -> LyricsLine(startMs = start, text = text) }
    }

    private fun millisOf(match: MatchResult): Long? {
        val minutes = match.groupValues[1].toLongOrNull() ?: return null
        val seconds = match.groupValues[2].toLongOrNull() ?: return null
        val fraction = match.groupValues[3]
        // "34" is 340 ms, "3" is 300 ms, "345" is 345 ms — the field is a decimal fraction, so its
        // width decides its scale.
        val fractionMs = when (fraction.length) {
            0 -> 0L
            1 -> (fraction.toLongOrNull() ?: 0L) * 100L
            2 -> (fraction.toLongOrNull() ?: 0L) * 10L
            else -> fraction.take(3).toLongOrNull() ?: 0L
        }
        return minutes * MILLIS_PER_MINUTE + seconds * MILLIS_PER_SECOND + fractionMs
    }
}
