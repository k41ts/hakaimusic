package com.hakai.music.source.youtube

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class MusicParserTest {

    private fun parse(text: String) = MusicParser.tracks(Json.parseToJsonElement(text) as JsonObject)

    private val artistRun = """
        {"text":"Tulus","navigationEndpoint":{"browseEndpoint":{"browseId":"UCtulus",
         "browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":
         {"pageType":"MUSIC_PAGE_TYPE_ARTIST"}}}}}
    """.trimIndent()

    @Test
    fun `a search row gives the artist, duration and square album art`() {
        val tracks = parse(
            """
            {"contents":[{"musicResponsiveListItemRenderer":{
              "playlistItemData":{"videoId":"abc123"},
              "thumbnail":{"musicThumbnailRenderer":{"thumbnail":{"thumbnails":[
                {"url":"https://lh3.googleusercontent.com/x=w60-h60-l90-rj"},
                {"url":"https://lh3.googleusercontent.com/x=w120-h120-l90-rj"}]}}},
              "flexColumns":[
                {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Hati-Hati di Jalan"}]}}},
                {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[
                  $artistRun,{"text":" • "},{"text":"Manusia"},{"text":" • "},{"text":"4:02"}]}}}]
            }}]}
            """,
        )
        val track = tracks.single()
        assertEquals("abc123", track.id)
        assertEquals("Hati-Hati di Jalan", track.title)
        assertEquals("Tulus", track.artist)
        assertEquals("UCtulus", track.channelId)
        assertEquals(242_000L, track.durationMs)
        assertEquals("https://lh3.googleusercontent.com/x=w544-h544-l90-rj", track.thumbnailUrl)
    }

    @Test
    fun `video rows are not songs`() {
        val tracks = parse(
            """
            {"contents":[{"musicResponsiveListItemRenderer":{
              "playlistItemData":{"videoId":"vid1"},
              "flexColumns":[
                {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Some video"}]}}},
                {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Video"},{"text":" • "},{"text":"Tulus"}]}}}]
            }}]}
            """,
        )
        assertEquals(0, tracks.size)
    }

    @Test
    fun `a radio row reads its byline and length`() {
        val tracks = parse(
            """
            {"contents":{"playlistPanelRenderer":{"contents":[{"playlistPanelVideoRenderer":{
              "videoId":"r1","title":{"runs":[{"text":"Monokrom"}]},
              "longBylineText":{"runs":[$artistRun,{"text":" • "},{"text":"Gajah"}]},
              "lengthText":{"runs":[{"text":"3:32"}]}
            }}]}}}
            """,
        )
        assertEquals(listOf("Monokrom"), tracks.map { it.title })
        assertEquals("Tulus", tracks.single().artist)
        assertEquals(212_000L, tracks.single().durationMs)
    }
}
