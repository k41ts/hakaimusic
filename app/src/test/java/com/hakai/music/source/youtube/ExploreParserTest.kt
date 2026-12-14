package com.hakai.music.source.youtube

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

/** The same page shapes the web app's `server/explore.test.ts` reads. */
class ExploreParserTest {

    private fun json(text: String) = Json.parseToJsonElement(text) as JsonObject

    private fun page(sections: String) = json(
        """{"contents":{"singleColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":
           {"sectionListRenderer":{"contents":[$sections]}}}}]}}}""",
    )

    private val moods = """
        {"gridRenderer":{"items":[
          {"musicNavigationButtonRenderer":{"buttonText":{"runs":[{"text":"New releases"}]},
            "clickCommand":{"browseEndpoint":{"browseId":"FEmusic_new_releases"}}}},
          {"musicNavigationButtonRenderer":{"buttonText":{"runs":[{"text":"Chill"}]},
            "solid":{"leftStripeColor":4288988671},
            "clickCommand":{"browseEndpoint":{"browseId":"FEmusic_moods_and_genres_category","params":"ggMPOg1uX1JOQWZFeDByc2Jm"}}}}]}}
    """

    private val releases = """
        {"musicCarouselShelfRenderer":{"header":{"musicCarouselShelfBasicHeaderRenderer":{"title":{"runs":[{"text":"New albums & singles"}]}}},
          "contents":[{"musicTwoRowItemRenderer":{"title":{"runs":[{"text":"Pulung"}]},"subtitle":{"runs":[{"text":"Single"},{"text":" • "},{"text":"Tulus"}]},
            "navigationEndpoint":{"browseEndpoint":{"browseId":"MPREb_1","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_ALBUM"}}}},
            "thumbnailOverlay":{"content":{"playNavigationEndpoint":{"watchPlaylistEndpoint":{"playlistId":"OLAK5uy_single"}}}}}}]}}
    """

    private val artists = """
        {"musicCarouselShelfRenderer":{"header":{"musicCarouselShelfBasicHeaderRenderer":{"title":{"runs":[{"text":"Top artists"}]}}},
          "contents":[{"musicResponsiveListItemRenderer":{
            "navigationEndpoint":{"browseEndpoint":{"browseId":"UCrXRY_7SVVmc6TykwhRGUNQ"}},
            "flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Denny Caknan"}]}}}]}}]}}
    """

    @Test
    fun `reads moods with their colour, new releases and top artists`() {
        val explore = ExploreParser.explore(page("$moods,$releases"), page(artists))
        assertEquals(listOf("Chill"), explore.moods.map { it.title })
        assertEquals("ggMPOg1uX1JOQWZFeDByc2Jm", explore.moods.single().params)
        assertEquals(0xA4C5FFL, explore.moods.single().color)
        assertEquals(listOf("OLAK5uy_single" to "Single"), explore.newReleases.map { it.playlistId to it.kind })
        assertEquals(listOf("Denny Caknan"), explore.topArtists.map { it.name })
    }

    @Test
    fun `a mood page is its playlists, shelf by shelf`() {
        val root = json(
            """{"header":{"musicHeaderRenderer":{"title":{"runs":[{"text":"Chill"}]}}},
               "contents":{"singleColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[
                 {"musicCarouselShelfRenderer":{"header":{"musicCarouselShelfBasicHeaderRenderer":{"title":{"runs":[{"text":"Coffee shop blends"}]}}},
                   "contents":[{"musicTwoRowItemRenderer":{"title":{"runs":[{"text":"Hits Café"}]},
                     "navigationEndpoint":{"browseEndpoint":{"browseId":"VLRDCLAK5uy_cafe"}}}}]}}]}}}}]}}}""",
        )
        val mood = ExploreParser.moodPage(root)
        assertEquals("Chill", mood.title)
        assertEquals(listOf("Coffee shop blends" to listOf("RDCLAK5uy_cafe")), mood.sections.map { it.title to it.playlists.map { p -> p.id } })
    }
}
