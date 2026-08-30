package com.hakai.music.source.youtube

import com.hakai.music.domain.model.SearchResult
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RendererParserTest {

    private val json = Json { ignoreUnknownKeys = true }

    private fun parse(raw: String): JsonObject = json.parseToJsonElement(raw) as JsonObject

    @Test
    fun `finds a video renderer nested under arbitrary shelves`() {
        val response = parse(
            """
            {"contents":{"twoColumnSearchResultsRenderer":{"primaryContents":{"sectionListRenderer":
            {"contents":[{"itemSectionRenderer":{"contents":[{"videoRenderer":{
              "videoId":"dQw4w9WgXcQ",
              "title":{"runs":[{"text":"Never Gonna Give You Up"}]},
              "ownerText":{"runs":[{"text":"Rick Astley","navigationEndpoint":{"browseEndpoint":{"browseId":"UCuAXFkgsw1L7xaCfnd5JJOw"}}}]},
              "lengthText":{"simpleText":"3:33"},
              "thumbnail":{"thumbnails":[{"url":"https://i.ytimg.com/s.jpg","width":120},{"url":"https://i.ytimg.com/l.jpg","width":480}]}
            }}]}}]}}}}}
            """.trimIndent(),
        )

        val results = RendererParser.parseResults(response)
        assertEquals(1, results.size)
        val track = (results.single() as SearchResult.TrackResult).track
        assertEquals("dQw4w9WgXcQ", track.id)
        assertEquals("Never Gonna Give You Up", track.title)
        assertEquals("Rick Astley", track.artist)
        assertEquals("UCuAXFkgsw1L7xaCfnd5JJOw", track.channelId)
        assertEquals(213_000L, track.durationMs)
        assertEquals("https://i.ytimg.com/l.jpg", track.thumbnailUrl)
    }

    @Test
    fun `deduplicates the same video appearing in two shelves`() {
        val response = parse(
            """
            {"a":{"videoRenderer":{"videoId":"dQw4w9WgXcQ","title":{"simpleText":"One"}}},
             "b":{"videoRenderer":{"videoId":"dQw4w9WgXcQ","title":{"simpleText":"One"}}}}
            """.trimIndent(),
        )
        assertEquals(1, RendererParser.parseResults(response).size)
    }

    @Test
    fun `parses playlist and channel renderers`() {
        val response = parse(
            """
            {"x":{"playlistRenderer":{"playlistId":"PL123","title":{"simpleText":"Mix"},"videoCount":"25"}},
             "y":{"channelRenderer":{"channelId":"UC123","title":{"simpleText":"Artist"}}}}
            """.trimIndent(),
        )
        val results = RendererParser.parseResults(response)
        val playlist = results.filterIsInstance<SearchResult.PlaylistResult>().single()
        val channel = results.filterIsInstance<SearchResult.ChannelResult>().single()
        assertEquals("PL123", playlist.id)
        assertEquals(25, playlist.trackCount)
        assertEquals("Artist", channel.name)
    }

    @Test
    fun `skips a renderer that has no video id`() {
        val response = parse("""{"a":{"videoRenderer":{"title":{"simpleText":"No id"}}}}""")
        assertTrue(RendererParser.parseResults(response).isEmpty())
    }

    @Test
    fun `skips a renderer that has no title`() {
        val response = parse("""{"a":{"videoRenderer":{"videoId":"dQw4w9WgXcQ"}}}""")
        assertTrue(RendererParser.parseResults(response).isEmpty())
    }

    @Test
    fun `finds a continuation token`() {
        val response = parse(
            """{"c":{"continuationItemRenderer":{"continuationEndpoint":
               {"continuationCommand":{"token":"TOKEN123"}}}}}""",
        )
        assertEquals("TOKEN123", RendererParser.findContinuation(response))
    }

    @Test
    fun `returns null when there is no continuation`() {
        assertNull(RendererParser.findContinuation(parse("""{"contents":[]}""")))
    }

    @Test
    fun `parses duration labels`() {
        assertEquals(213_000L, RendererParser.parseDurationLabel("3:33"))
        assertEquals(3_723_000L, RendererParser.parseDurationLabel("1:02:03"))
        assertNull(RendererParser.parseDurationLabel("LIVE"))
        assertNull(RendererParser.parseDurationLabel("1:2:3:4"))
    }

    @Test
    fun `an empty response yields no results rather than throwing`() {
        assertTrue(RendererParser.parseResults(parse("{}")).isEmpty())
    }
}
