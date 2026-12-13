package com.hakai.music.domain.model

/**
 * One line of a lyric sheet.
 *
 * [startMs] is null for a sheet that carries no timings — plain lyrics are still worth showing,
 * they just cannot follow the music.
 */
data class LyricsLine(
    val startMs: Long?,
    val text: String,
    /**
     * A Latin reading of [text], when the line is in a script
     * [com.hakai.music.domain.recommendation.Romanizer] can read and the user asked for one.
     * Kept beside the line rather than replacing it: the original is what the song is.
     */
    val romanized: String? = null,
)

/**
 * Lyrics for one track, as chosen from whatever the providers offered.
 *
 * [source] is kept so the UI can say where a sheet came from, and so a wrong match can be
 * attributed rather than guessed at.
 */
data class Lyrics(
    val trackId: String,
    val source: String,
    val synced: Boolean,
    val lines: List<LyricsLine>,
) {
    val isEmpty: Boolean get() = lines.isEmpty()

    /**
     * The line that should be highlighted at [positionMs], or null before the first timed line.
     *
     * Lines are in ascending time order, so this is the last line whose start has passed. A binary
     * search rather than a scan: this is called on every position tick.
     */
    fun lineIndexAt(positionMs: Long): Int? {
        if (!synced || lines.isEmpty()) return null
        var low = 0
        var high = lines.lastIndex
        var found: Int? = null
        while (low <= high) {
            val mid = (low + high) / 2
            val start = lines[mid].startMs
            if (start != null && start <= positionMs) {
                found = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return found
    }
}
