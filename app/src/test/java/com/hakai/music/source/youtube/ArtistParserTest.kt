package com.hakai.music.source.youtube

import com.hakai.music.domain.model.SearchResult
import com.hakai.music.presentation.screens.search.artistsFirst
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The same page shapes the web app's `server/artist.test.ts` reads. */
class ArtistParserTest {

    private fun json(text: String) = Json.parseToJsonElement(text) as JsonObject

    private fun nav(browseId: String, pageType: String) = """
        {"browseEndpoint":{"browseId":"$browseId","browseEndpointContextSupportedConfigs":
          {"browseEndpointContextMusicConfig":{"pageType":"$pageType"}}}}
    """

    private fun column(runs: String) = """{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[$runs]}}}"""

    private fun carousel(title: String, items: String) = """
        {"musicCarouselShelfRenderer":{"header":{"musicCarouselShelfBasicHeaderRenderer":
          {"title":{"runs":[{"text":"$title"}]}}},"contents":[$items]}}
    """

    private fun page(sections: String) = json(
        """
        {"header":{"musicImmersiveHeaderRenderer":{
           "title":{"runs":[{"text":"Tulus"}]},
           "monthlyListenerCount":{"runs":[{"text":"51.7M monthly audience"}]},
           "subscriptionButton":{"subscribeButtonRenderer":{"subscriberCountText":{"runs":[{"text":"2.4M"}]}}},
           "thumbnail":{"musicThumbnailRenderer":{"thumbnail":{"thumbnails":[
             {"url":"https://lh3.googleusercontent.com/banner=w1440-h600"}]}}}}},
         "contents":{"singleColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":
           {"sectionListRenderer":{"contents":[$sections]}}}}]}}}
        """,
    )

    private val topSongs = """
        {"musicShelfRenderer":{
          "title":{"runs":[{"text":"Top songs","navigationEndpoint":${nav("VLOLAK5uy_songs", "MUSIC_PAGE_TYPE_PLAYLIST")}}]},
          "contents":[{"musicResponsiveListItemRenderer":{
            "playlistItemData":{"videoId":"aaaaaaaaaaa"},
            "flexColumns":[
              ${column("""{"text":"Teh Hijau"}""")},
              ${column("""{"text":"Tulus","navigationEndpoint":${nav("UC_DHlXllTSMB8pTC38_leFg", "MUSIC_PAGE_TYPE_ARTIST")}}""")},
              ${column("""{"text":"274M plays"}""")}]}}]}}
    """

    @Test
    fun `reads the header, popular songs with plays, releases, playlists, related artists and about`() {
        val parsed = ArtistParser.parse(
            "UC_DHlXllTSMB8pTC38_leFg",
            page(
                listOf(
                    topSongs,
                    carousel(
                        "Albums",
                        """{"musicTwoRowItemRenderer":{"title":{"runs":[{"text":"Manusia"}]},
                            "subtitle":{"runs":[{"text":"2022"}]},
                            "navigationEndpoint":${nav("MPREb_1", "MUSIC_PAGE_TYPE_ALBUM")},
                            "thumbnailOverlay":{"content":{"playNavigationEndpoint":
                              {"watchPlaylistEndpoint":{"playlistId":"OLAK5uy_album"}}}}}}""",
                    ),
                    carousel(
                        "Singles & EPs",
                        """{"musicTwoRowItemRenderer":{"title":{"runs":[{"text":"Adaptasi"}]},
                            "subtitle":{"runs":[{"text":"EP"},{"text":" • "},{"text":"2020"}]},
                            "navigationEndpoint":${nav("MPREb_2", "MUSIC_PAGE_TYPE_ALBUM")},
                            "thumbnailOverlay":{"content":{"playNavigationEndpoint":
                              {"watchPlaylistEndpoint":{"playlistId":"OLAK5uy_ep"}}}}}}""",
                    ),
                    carousel(
                        "Featured on",
                        """{"musicTwoRowItemRenderer":{"title":{"runs":[{"text":"Presenting Tulus"}]},
                            "subtitle":{"runs":[{"text":"Playlist • YouTube Music"}]},
                            "navigationEndpoint":${nav("VLRDCLAK5uy_x", "MUSIC_PAGE_TYPE_PLAYLIST")}}}""",
                    ),
                    carousel(
                        "Fans might also like",
                        """{"musicTwoRowItemRenderer":{"title":{"runs":[{"text":"Hivi!"}]},
                            "navigationEndpoint":${nav("UCm3MpJ0pxWLTeQA1xHPQFwA", "MUSIC_PAGE_TYPE_ARTIST")}}}""",
                    ),
                    """{"musicDescriptionShelfRenderer":{"description":{"runs":[{"text":"An Indonesian singer."}]},
                        "subheader":{"runs":[{"text":"1,948,486,397 views"}]}}}""",
                ).joinToString(","),
            ),
        )!!
        val artist = parsed.page
        assertEquals("Tulus", artist.name)
        assertEquals("51.7M", artist.monthlyListeners)
        assertEquals("2.4M", artist.subscribers)
        assertTrue(artist.bannerUrl!!.endsWith("=w1440-h600-p-l90-rj"))
        assertEquals("VLOLAK5uy_songs", parsed.songsPlaylistId)
        assertEquals(listOf("aaaaaaaaaaa" to "274M plays"), artist.popular.map { it.track.id to it.plays })
        assertEquals("Tulus", artist.popular.single().track.artist)
        assertEquals(listOf(Triple("OLAK5uy_album", "Album", "2022")), artist.albums.map { Triple(it.playlistId, it.kind, it.year) })
        assertEquals(listOf(Triple("OLAK5uy_ep", "EP", "2020")), artist.singles.map { Triple(it.playlistId, it.kind, it.year) })
        assertEquals(listOf("RDCLAK5uy_x" to "YouTube Music"), artist.featuredOn.map { it.id to it.author })
        assertEquals(listOf("Hivi!"), artist.related.map { it.name })
        assertEquals("An Indonesian singer.", artist.about)
    }

    @Test
    fun `a page with no music on it is not an artist`() {
        val videosOnly = page(
            carousel(
                "Videos",
                """{"musicTwoRowItemRenderer":{"title":{"runs":[{"text":"Vlog"}]},
                    "navigationEndpoint":{"watchEndpoint":{"videoId":"bbbbbbbbbbb"}}}}""",
            ),
        )
        assertNull(ArtistParser.parse("UC_DHlXllTSMB8pTC38_leFg", videosOnly))
        assertNull(ArtistParser.parse("UC_DHlXllTSMB8pTC38_leFg", json("{}")))
    }

    @Test
    fun `a playlist row takes its length from the column on the right`() {
        val track = MusicParser.tracks(
            json(
                """{"musicResponsiveListItemRenderer":{"playlistItemData":{"videoId":"aaaaaaaaaaa"},
                    "flexColumns":[${column("""{"text":"Teh Hijau"}""")},${column("""{"text":"Tulus"}""")}],
                    "fixedColumns":[{"musicResponsiveListItemFixedColumnRenderer":{"text":{"runs":[{"text":"3:33"}]}}}]}}""",
            ),
        ).single()
        assertEquals(213_000L, track.durationMs)
    }

    private fun artistRow(name: String, byline: String) = """
        {"musicResponsiveListItemRenderer":{
          "navigationEndpoint":${nav("UC" + name.padEnd(22, 'x').take(22).replace(' ', 'x'), "MUSIC_PAGE_TYPE_ARTIST")},
          "flexColumns":[${column("""{"text":"$name"}""")},${column("""{"text":"$byline"}""")}]}}
    """

    @Test
    fun `only artists the search names, with listeners, come first`() {
        val root = json(
            """{"contents":[${artistRow("Tulus", "Artist • 51.7M monthly audience")},
                ${artistRow("Teh hijau", "Artist • 4 subscribers")},
                ${artistRow("Raisa", "Artist • 9M monthly audience")}]}""",
        )
        assertEquals(listOf("Tulus"), MusicParser.matchingArtists(root, "tulus teh hijau").map { it.name })
        assertEquals(emptyList<String>(), MusicParser.matchingArtists(root, "teh hijau").map { it.name })
        assertEquals(emptyList<String>(), MusicParser.matchingArtists(root, "ost gta 6").map { it.name })
    }

    @Test
    fun `artists go before other results, each one once`() {
        val song = SearchResult.PlaylistResult("p", "Playlist", null, null, null)
        val channel = SearchResult.ChannelResult("c1", "Tulus TV", null, "412 subscribers", isArtist = false)
        val official = SearchResult.ChannelResult("c2", "Tulus", null, null, isArtist = true)
        val topic = SearchResult.ChannelResult("c3", "Tulus", null, null, isArtist = true)
        assertEquals(listOf("c2", "p", "c1"), artistsFirst(listOf(song, channel, official, topic)).map { it.id })
    }
}
