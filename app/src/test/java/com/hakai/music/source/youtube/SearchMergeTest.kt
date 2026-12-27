package com.hakai.music.source.youtube

import com.hakai.music.domain.model.Track
import com.hakai.music.domain.model.TrackSource
import org.junit.Assert.assertEquals
import org.junit.Test

class SearchMergeTest {

    private fun track(id: String, title: String, artist: String? = null, durationMs: Long? = 200_000L) = Track(
        id = id,
        title = title,
        artist = artist,
        channelId = null,
        thumbnailUrl = null,
        durationMs = durationMs,
        source = TrackSource.YOUTUBE,
        addedAt = null,
    )

    private fun ids(query: String, songs: List<Track>, videos: List<Track>) =
        SearchMerge.merge(query, songs, videos).map { it.id }

    @Test
    fun `a video-only song appears`() {
        val videos = listOf(track("v1", "Right Now (sped up)"))
        assertEquals(listOf("v1"), ids("right now sped up", emptyList(), videos))
    }

    @Test
    fun `three matching songs lead, then videos and songs take turns`() {
        val songs = (1..5).map { track("s$it", "Blood $it", "Tove Lo") }
        val videos = (1..3).map { track("v$it", "Upload $it") }
        assertEquals(
            listOf("s1", "s2", "s3", "v1", "s4", "v2", "s5", "v3"),
            ids("blood tove lo", songs, videos),
        )
    }

    @Test
    fun `songs missing a word of the query go last`() {
        val songs = listOf(
            track("other", "Fredo", "Sum 41"),
            track("match", "Blood In Your Eyes", "Tove Lo"),
        )
        val videos = listOf(track("v1", "Tove Lo - Blood In Your Eyes"))
        assertEquals(listOf("match", "v1", "other"), ids("blood tove lo", songs, videos))
    }

    @Test
    fun `a query with no words matches nothing`() {
        val songs = listOf(track("s1", "Song"))
        val videos = listOf(track("v1", "Video"))
        assertEquals(listOf("v1", "s1"), ids("!!", songs, videos))
    }

    @Test
    fun `an id found by both uses the song, in the earlier place`() {
        val songs = listOf(track("both", "Fredo", "Sum 41"))
        val videos = listOf(track("both", "fredo official video"), track("v2", "Another"))
        val merged = SearchMerge.merge("blood", songs, videos)
        assertEquals(listOf("both", "v2"), merged.map { it.id })
        assertEquals("Sum 41", merged.first().artist)
    }

    @Test
    fun `a live stream is dropped`() {
        val videos = listOf(track("live", "Radio 24-7", durationMs = null), track("v1", "Radio"))
        assertEquals(listOf("v1"), ids("radio", emptyList(), videos))
    }

    @Test
    fun `accents do not stop a match`() {
        val songs = listOf(track("s1", "Halo", "Beyoncé"))
        val videos = listOf(track("v1", "Halo cover"))
        assertEquals(listOf("s1", "v1"), ids("beyonce", songs, videos))
        assertEquals(listOf("s1", "v1"), ids("Beyoncé", listOf(track("s1", "Halo", "Beyonce")), videos))
    }

    @Test
    fun `brackets and quotes are dropped from the music query`() {
        assertEquals("Right now sped up", SearchMerge.musicQuery("Right now (sped up)"))
        assertEquals("a b c", SearchMerge.musicQuery("[a] {b} \u201Cc\u201D"))
        assertEquals("()", SearchMerge.musicQuery("()"))
    }
}
