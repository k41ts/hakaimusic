package com.hakai.music.source.youtube

import com.hakai.music.domain.model.ArtistSummary
import com.hakai.music.domain.model.ExplorePage
import com.hakai.music.domain.model.Mood
import com.hakai.music.domain.model.MoodPage
import com.hakai.music.domain.model.MoodSection
import com.hakai.music.domain.model.SearchResult
import com.hakai.music.domain.model.Track
import com.hakai.music.source.youtube.ArtistParser.text
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * YouTube Music's Explore, Charts and Moods & genres pages, read the way the web app's
 * `server/explore.ts` reads them. Every shelf is optional: which a region gets is up to YouTube.
 */
object ExploreParser {

    fun explore(explore: JsonObject, charts: JsonObject?): ExplorePage {
        val trending = mutableListOf<Track>()
        val releases = mutableListOf<com.hakai.music.domain.model.ArtistRelease>()
        val artists = mutableListOf<ArtistSummary>()
        val chartLists = mutableListOf<SearchResult.PlaylistResult>()
        val moods = mutableListOf<Mood>()

        for (section in sections(explore) + charts?.let(::sections).orEmpty()) {
            val (title, items) = shelf(section) ?: continue
            val found = items.mapNotNull(::moodButton)
            if (found.isNotEmpty()) {
                moods += found
                continue
            }
            val twoRows = items.mapNotNull { it.obj("musicTwoRowItemRenderer") }
            val firstType = twoRows.firstOrNull()?.let(ArtistParser::pageType)
            when {
                firstType == "MUSIC_PAGE_TYPE_ALBUM" -> releases += twoRows.mapNotNull { ArtistParser.release(it, "Album") }
                firstType == "MUSIC_PAGE_TYPE_PLAYLIST" -> chartLists += twoRows.mapNotNull(ArtistParser::playlist)
                title.contains("artist", ignoreCase = true) -> artists += items.mapNotNull(::topArtist)
                title.contains("trending", ignoreCase = true) ->
                    trending += MusicParser.tracks(JsonObject(mapOf("contents" to JsonArray(items))))
            }
        }
        return ExplorePage(trending, releases, artists, chartLists, moods)
    }

    fun moodPage(root: JsonObject): MoodPage {
        val title = root.obj("header")?.obj("musicHeaderRenderer")?.obj("title").text() ?: "Mood"
        val sections = sections(root).mapNotNull { section ->
            val (heading, items) = shelf(section) ?: return@mapNotNull null
            val playlists = items.mapNotNull { it.obj("musicTwoRowItemRenderer") }.mapNotNull(ArtistParser::playlist)
            playlists.takeIf { it.isNotEmpty() }?.let { MoodSection(heading, it) }
        }
        return MoodPage(title, sections)
    }

    private fun sections(root: JsonObject): List<JsonObject> =
        root.obj("contents")?.obj("singleColumnBrowseResultsRenderer")?.array("tabs")
            ?.firstOrNull()?.let { it as? JsonObject }?.obj("tabRenderer")?.obj("content")
            ?.obj("sectionListRenderer")?.array("contents").orEmpty().filterIsInstance<JsonObject>()

    /** A shelf's title and items, whether it is a carousel or a grid. */
    private fun shelf(section: JsonObject): Pair<String, List<JsonObject>>? {
        val body = section.obj("musicCarouselShelfRenderer") ?: section.obj("gridRenderer") ?: return null
        val title = body.obj("header")?.obj("musicCarouselShelfBasicHeaderRenderer")?.obj("title").text()
            ?: body.obj("header")?.obj("gridHeaderRenderer")?.obj("title").text()
            ?: ""
        val items = (body.array("contents") ?: body.array("items")).orEmpty().filterIsInstance<JsonObject>()
        return title to items
    }

    private fun moodButton(item: JsonObject): Mood? {
        val button = item.obj("musicNavigationButtonRenderer") ?: return null
        val endpoint = button.obj("clickCommand")?.obj("browseEndpoint") ?: return null
        if (endpoint.string("browseId") != MOODS_CATEGORY) return null
        val params = endpoint.string("params") ?: return null
        val title = button.obj("buttonText").text() ?: return null
        val stripe = (button.obj("solid")?.get("leftStripeColor") as? JsonPrimitive)?.longOrNull
        return Mood(title, params, stripe?.and(0xFFFFFF))
    }

    private fun topArtist(item: JsonObject): ArtistSummary? {
        val row = item.obj("musicResponsiveListItemRenderer") ?: return null
        val id = row.obj("navigationEndpoint")?.obj("browseEndpoint")?.string("browseId")
            ?.takeIf { MusicParser.CHANNEL_ID.matches(it) } ?: return null
        val name = (row.array("flexColumns")?.firstOrNull() as? JsonObject)
            ?.obj("musicResponsiveListItemFlexColumnRenderer")?.obj("text").text() ?: return null
        val photo = ArtistParser.lastThumbnail(row["thumbnail"])
        return ArtistSummary(
            id = id,
            name = name,
            photoUrl = photo?.let { if (PERSON_PHOTO.containsMatchIn(it)) it.replace(SIZE_SUFFIX, "") + "=w320-h320-p-l90-rj" else it },
        )
    }

    private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
    private fun JsonObject.array(key: String): JsonArray? = this[key] as? JsonArray
    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    const val MOODS_CATEGORY = "FEmusic_moods_and_genres_category"
    private val PERSON_PHOTO = Regex("""^https://(yt3|lh3)\.googleusercontent\.com/""")
    private val SIZE_SUFFIX = Regex("""=[^/=]*$""")
}
