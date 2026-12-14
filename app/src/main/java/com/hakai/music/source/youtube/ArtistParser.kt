package com.hakai.music.source.youtube

import com.hakai.music.domain.model.ArtistPage
import com.hakai.music.domain.model.ArtistRelease
import com.hakai.music.domain.model.ArtistSummary
import com.hakai.music.domain.model.PopularTrack
import com.hakai.music.domain.model.SearchResult
import com.hakai.music.domain.model.Track
import com.hakai.music.domain.model.TrackSource
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Reads an artist's YouTube Music page into what Spotify shows on one; the web app's
 * `server/artist.ts` reads the same page the same way.
 *
 * The page is a header and a list of shelves: Top songs, Albums, Singles & EPs, Videos, Featured
 * on, Playlists by…, Fans might also like, and About. None is required, since which shelves a page
 * has depends on the artist. A page with none of the music shelves is a plain channel (a vlogger,
 * a label, a lyrics channel) and is not an artist, whatever its header.
 */
object ArtistParser {

    /** The page, and the playlist of all the artist's songs that its Top songs title links to. */
    data class Parsed(val page: ArtistPage, val songsPlaylistId: String?)

    fun parse(id: String, root: JsonObject): Parsed? {
        val headers = root.obj("header")
        val immersive = headers?.obj("musicImmersiveHeaderRenderer")
        val header = immersive ?: headers?.obj("musicVisualHeaderRenderer") ?: return null
        val name = header.obj("title").text() ?: return null

        val popular = mutableListOf<PopularTrack>()
        var songsPlaylistId: String? = null
        val albums = mutableListOf<ArtistRelease>()
        val singles = mutableListOf<ArtistRelease>()
        val videos = mutableListOf<Track>()
        var featuredOn = emptyList<SearchResult.PlaylistResult>()
        val playlists = mutableListOf<SearchResult.PlaylistResult>()
        var related = emptyList<ArtistSummary>()
        var about: String? = null
        var views: String? = null
        var musicShelves = 0

        val sections = root.obj("contents")?.obj("singleColumnBrowseResultsRenderer")
            ?.array("tabs")?.firstObj()?.obj("tabRenderer")?.obj("content")
            ?.obj("sectionListRenderer")?.array("contents").orEmpty()
        for (section in sections.filterIsInstance<JsonObject>()) {
            section.obj("musicShelfRenderer")?.let { shelf ->
                musicShelves++
                val contents = shelf.array("contents").orEmpty()
                val plays = contents.filterIsInstance<JsonObject>()
                    .mapNotNull { it.obj("musicResponsiveListItemRenderer") }
                    .associate { row -> row.obj("playlistItemData")?.string("videoId") to playsOf(row) }
                val tracks = MusicParser.tracks(JsonObject(mapOf("contents" to JsonArray(contents))))
                popular += tracks.map { PopularTrack(it, plays[it.id]) }
                songsPlaylistId = shelf.obj("title")?.array("runs")?.firstObj()
                    ?.obj("navigationEndpoint")?.obj("browseEndpoint")?.string("browseId")
                    ?.takeIf { it.startsWith("VL") }
                continue
            }
            section.obj("musicDescriptionShelfRenderer")?.let { shelf ->
                about = shelf.obj("description").text()
                views = shelf.obj("subheader").text()
                continue
            }
            val carousel = section.obj("musicCarouselShelfRenderer") ?: continue
            val title = carousel.obj("header")?.obj("musicCarouselShelfBasicHeaderRenderer")?.obj("title").text().orEmpty()
            val items = carousel.array("contents").orEmpty().filterIsInstance<JsonObject>()
                .mapNotNull { it.obj("musicTwoRowItemRenderer") }
            val first = items.firstOrNull() ?: continue
            when {
                pageType(first) == "MUSIC_PAGE_TYPE_ALBUM" -> {
                    musicShelves++
                    val single = SINGLES.containsMatchIn(title)
                    val releases = items.mapNotNull { release(it, if (single) "Single" else "Album") }
                    if (single) singles += releases else albums += releases
                }
                pageType(first) == "MUSIC_PAGE_TYPE_ARTIST" -> related = items.mapNotNull(::relatedArtist)
                pageType(first) == "MUSIC_PAGE_TYPE_PLAYLIST" -> {
                    val lists = items.mapNotNull(::playlist)
                    if (title.startsWith("Featured", ignoreCase = true)) featuredOn = lists else playlists += lists
                }
                // Videos and Live performances: both are videos by this artist.
                first.obj("navigationEndpoint")?.obj("watchEndpoint") != null ->
                    videos += items.mapNotNull { video(it, id, name) }
            }
        }
        if (musicShelves == 0) return null

        // An immersive header carries a wide banner; a visual one a square portrait.
        val photo = (lastThumbnail(header["thumbnail"]) ?: lastThumbnail(header["foregroundThumbnail"]))
            ?.takeIf { PERSON_PHOTO.containsMatchIn(it) }
        return Parsed(
            ArtistPage(
                id = id,
                name = name,
                photoUrl = photo?.let { sized(it, 800, 800) },
                bannerUrl = photo?.takeIf { immersive != null }?.let { sized(it, 1440, 600) },
                monthlyListeners = header.obj("monthlyListenerCount").text()?.replace(AUDIENCE, ""),
                subscribers = header.obj("subscriptionButton")?.obj("subscribeButtonRenderer")
                    ?.obj("subscriberCountText").text(),
                about = about,
                views = views,
                popular = popular,
                songs = emptyList(),
                albums = albums,
                singles = singles,
                videos = videos,
                featuredOn = featuredOn,
                playlists = playlists,
                related = related,
            ),
            songsPlaylistId,
        )
    }

    internal fun release(item: JsonObject, shelfKind: String): ArtistRelease? {
        val title = item.obj("title").text() ?: return null
        val playlistId = findString(item["thumbnailOverlay"], "playlistId") ?: return null
        val subtitle = item.obj("subtitle").text().orEmpty()
        // "Single • 2026", "EP • 2020", or just "2022" on the Albums shelf.
        val parts = subtitle.split('•').map(String::trim)
        val kind = if (parts.size > 1 && !YEAR.containsMatchIn(parts[0])) parts[0] else shelfKind
        return ArtistRelease(
            playlistId = playlistId,
            title = title,
            kind = kind,
            year = YEAR.find(subtitle)?.value,
            thumbnailUrl = lastThumbnail(item["thumbnailRenderer"])?.let(::squareArt),
        )
    }

    internal fun playlist(item: JsonObject): SearchResult.PlaylistResult? {
        val title = item.obj("title").text() ?: return null
        val browseId = item.obj("navigationEndpoint")?.obj("browseEndpoint")?.string("browseId")
            ?.takeIf { it.startsWith("VL") } ?: return null
        return SearchResult.PlaylistResult(
            id = browseId.removePrefix("VL"),
            title = title,
            // "Playlist • YouTube Music" says nothing the shelf title has not; keep who made it.
            author = item.obj("subtitle").text()?.replace(PLAYLIST_PREFIX, "")?.ifBlank { null },
            thumbnailUrl = lastThumbnail(item["thumbnailRenderer"])?.let(::squareArt),
            trackCount = null,
        )
    }

    private fun relatedArtist(item: JsonObject): ArtistSummary? {
        val name = item.obj("title").text() ?: return null
        val id = item.obj("navigationEndpoint")?.obj("browseEndpoint")?.string("browseId")
            ?.takeIf { MusicParser.CHANNEL_ID.matches(it) } ?: return null
        val thumb = lastThumbnail(item["thumbnailRenderer"])
        return ArtistSummary(id, name, thumb?.let { if (PERSON_PHOTO.containsMatchIn(it)) sized(it, 320, 320) else it })
    }

    private fun video(item: JsonObject, artistId: String, artistName: String): Track? {
        val title = item.obj("title").text() ?: return null
        val videoId = item.obj("navigationEndpoint")?.obj("watchEndpoint")?.string("videoId") ?: return null
        return Track(
            id = videoId,
            title = title,
            artist = artistName,
            channelId = artistId,
            thumbnailUrl = lastThumbnail(item["thumbnailRenderer"]),
            durationMs = null,
            source = TrackSource.YOUTUBE,
            addedAt = null,
        )
    }

    /** "274M plays", which a Top songs row has where a search row has the album. */
    private fun playsOf(row: JsonObject): String? =
        row.array("flexColumns").orEmpty().filterIsInstance<JsonObject>()
            .mapNotNull { it.obj("musicResponsiveListItemFlexColumnRenderer")?.obj("text").text() }
            .firstOrNull { PLAYS.containsMatchIn(it) }

    internal fun pageType(item: JsonObject): String? =
        item.obj("navigationEndpoint")?.obj("browseEndpoint")
            ?.obj("browseEndpointContextSupportedConfigs")
            ?.obj("browseEndpointContextMusicConfig")
            ?.string("pageType")

    /** Google's image server crops around the face when asked for a size with `-p`. */
    private fun sized(url: String, width: Int, height: Int): String =
        url.replace(SIZE_SUFFIX, "") + "=w$width-h$height-p-l90-rj"

    private fun squareArt(url: String): String =
        if (SIZED_ART.containsMatchIn(url)) url.replace(SIZED_ART, "=w544-h544-l90-rj") else url

    internal fun lastThumbnail(node: JsonElement?, depth: Int = 0): String? {
        if (depth > THUMB_DEPTH) return null
        return when (node) {
            is JsonObject -> (node["thumbnails"] as? JsonArray)?.let { (it.lastOrNull() as? JsonObject)?.string("url") }
                ?: node.values.firstNotNullOfOrNull { lastThumbnail(it, depth + 1) }
            is JsonArray -> node.firstNotNullOfOrNull { lastThumbnail(it, depth + 1) }
            else -> null
        }
    }

    private fun findString(node: JsonElement?, key: String, depth: Int = 0): String? {
        if (depth > THUMB_DEPTH * 2) return null
        return when (node) {
            is JsonObject -> node.string(key) ?: node.values.firstNotNullOfOrNull { findString(it, key, depth + 1) }
            is JsonArray -> node.firstNotNullOfOrNull { findString(it, key, depth + 1) }
            else -> null
        }
    }

    internal fun JsonObject?.text(): String? =
        (this?.get("runs") as? JsonArray)?.filterIsInstance<JsonObject>()
            ?.joinToString("") { it.string("text").orEmpty() }?.trim()?.ifEmpty { null }

    private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
    private fun JsonObject.array(key: String): JsonArray? = this[key] as? JsonArray
    private fun JsonArray.firstObj(): JsonObject? = firstOrNull() as? JsonObject
    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private val YEAR = Regex("""\b(19|20)\d{2}\b""")
    private val SINGLES = Regex("""single|\bep\b""", RegexOption.IGNORE_CASE)
    private val PLAYS = Regex("""\bplays?$""", RegexOption.IGNORE_CASE)
    private val AUDIENCE = Regex("""\s*monthly audience$""", RegexOption.IGNORE_CASE)
    private val PLAYLIST_PREFIX = Regex("""^Playlist\s*•\s*""")
    private val PERSON_PHOTO = Regex("""^https://(yt3|lh3)\.googleusercontent\.com/""")
    private val SIZE_SUFFIX = Regex("""=[^/=]*$""")
    private val SIZED_ART = Regex("""=w\d+-h\d+[^/]*$""")
    private const val THUMB_DEPTH = 8
}
