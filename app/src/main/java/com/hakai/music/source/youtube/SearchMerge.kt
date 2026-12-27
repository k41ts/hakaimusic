package com.hakai.music.source.youtube

import com.hakai.music.domain.model.Track
import java.text.Normalizer

/** What the "All" search does with YouTube Music's songs and the plain search's videos. */
internal object SearchMerge {

    /**
     * The query as YouTube Music should see it: it misses songs when the words are bracketed or
     * quoted ("Right now (sped up)"). A query that is nothing but those is left alone.
     */
    fun musicQuery(query: String): String =
        query.replace(BRACKETS, " ").replace(SPACES, " ").trim().ifEmpty { query }

    /**
     * One list out of both. The best matching songs lead, then videos take turns with the rest, so
     * an upload only YouTube has is near the top. Songs that miss a word of the query go last:
     * they are YouTube Music's guess at a query it handled badly.
     */
    fun merge(query: String, songs: List<Track>, videos: List<Track>): List<Track> {
        val wanted = words(query)
        val (matching, others) = songs.partition { song ->
            val found = words("${song.title} ${song.artist.orEmpty()}")
            wanted.isNotEmpty() && wanted.all { word -> found.any { it.startsWith(word) } }
        }
        // A live stream has no length, and is not a song to queue.
        val uploads = videos.filter { it.durationMs != null }
        val rest = matching.drop(LEADING_SONGS)
        val turns = (0 until maxOf(uploads.size, rest.size)).flatMap {
            listOfNotNull(uploads.getOrNull(it), rest.getOrNull(it))
        }
        // The song's copy of an id has the better art and artist, wherever the id lands first.
        val byId = songs.associateBy { it.id }
        return (matching.take(LEADING_SONGS) + turns + others)
            .map { byId[it.id] ?: it }
            .distinctBy { it.id }
    }

    /** Lowercase words without accents, so "Beyoncé" is found by "beyonce". */
    private fun words(text: String): List<String> =
        Normalizer.normalize(text, Normalizer.Form.NFKD)
            .replace(MARKS, "")
            .lowercase()
            .split(SEPARATORS)
            .filter { it.isNotEmpty() }

    private const val LEADING_SONGS = 3
    private val BRACKETS = Regex("[()\\[\\]\\{\\}\"\u201C\u201D]")
    private val SPACES = Regex("\\s+")
    private val MARKS = Regex("\\p{M}+")
    private val SEPARATORS = Regex("[^\\p{L}\\p{N}]+")
}
