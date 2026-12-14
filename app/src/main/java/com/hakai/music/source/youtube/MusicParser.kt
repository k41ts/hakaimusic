package com.hakai.music.source.youtube

import com.hakai.music.domain.model.SearchResult
import com.hakai.music.domain.model.Track
import com.hakai.music.domain.model.TrackSource
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Reads song rows out of YouTube Music (WEB_REMIX) responses: search rows
 * (`musicResponsiveListItemRenderer`) and radio rows (`playlistPanelVideoRenderer`) alike.
 *
 * What YouTube Music adds over the plain YouTube search is the reason it is asked at all: the
 * artist split out from the title, the real duration, and square album art on
 * `googleusercontent.com` instead of a video frame.
 */
object MusicParser {

    private val DURATION = Regex("""^\d{1,2}(:\d{2}){1,2}$""")
    private val SIZED_ART = Regex("""=w\d+-h\d+[^/]*$""")
    private val NOT_SONGS = setOf("Video", "Episode", "Podcast")
    private val ARTIST_PAGES = setOf("MUSIC_PAGE_TYPE_ARTIST", "MUSIC_PAGE_TYPE_USER_CHANNEL")

    fun tracks(root: JsonObject): List<Track> {
        val out = LinkedHashMap<String, Track>()
        fun visit(node: JsonElement, depth: Int) {
            if (depth > MAX_DEPTH) return
            when (node) {
                is JsonArray -> node.forEach { visit(it, depth + 1) }
                is JsonObject -> node.forEach { (key, value) ->
                    val track = (value as? JsonObject)?.let {
                        when (key) {
                            "musicResponsiveListItemRenderer" -> listItem(it)
                            "playlistPanelVideoRenderer" -> panelItem(it)
                            else -> null
                        }
                    }
                    if (track != null) out.putIfAbsent(track.id, track) else visit(value, depth + 1)
                }
                else -> Unit
            }
        }
        visit(root, 0)
        return out.values.toList()
    }

    private fun listItem(renderer: JsonObject): Track? {
        val columns = renderer["flexColumns"] as? JsonArray ?: return null
        fun column(index: Int): List<JsonObject> =
            ((columns.getOrNull(index) as? JsonObject)
                ?.obj("musicResponsiveListItemFlexColumnRenderer")
                ?.obj("text"))
                .runs()
        val id = renderer.obj("playlistItemData")?.string("videoId") ?: return null
        val title = column(0).joinToString("") { it.string("text").orEmpty() }.trim()
        if (title.isEmpty()) return null
        val byline = column(1)
        // A song's byline reads "Artist • Album • 3:33"; another kind of row starts "Video • ".
        if (byline.firstOrNull()?.string("text")?.trim() in NOT_SONGS) return null
        // Search rows end their byline with the length; playlist and album rows keep it in a column
        // of its own on the right.
        val fixed = (renderer["fixedColumns"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
            .flatMap { it.obj("musicResponsiveListItemFixedColumnRenderer")?.obj("text").runs() }
        val duration = (byline + fixed).reversed()
            .mapNotNull { it.string("text")?.trim() }
            .firstOrNull { DURATION.matches(it) }
        val (artist, channelId) = credits(byline)
        return Track(
            id = id,
            title = title,
            artist = artist,
            channelId = channelId,
            thumbnailUrl = lastThumbnail(renderer["thumbnail"]),
            durationMs = duration?.let(::durationMs),
            source = TrackSource.YOUTUBE,
            addedAt = null,
        )
    }

    private fun panelItem(renderer: JsonObject): Track? {
        val id = renderer.string("videoId") ?: return null
        val title = renderer.obj("title").runs().joinToString("") { it.string("text").orEmpty() }.trim()
        if (title.isEmpty()) return null
        val (artist, channelId) = credits(renderer.obj("longBylineText").runs())
        val length = renderer.obj("lengthText").runs().firstOrNull()?.string("text")?.trim()
        return Track(
            id = id,
            title = title,
            artist = artist,
            channelId = channelId,
            thumbnailUrl = lastThumbnail(renderer["thumbnail"]),
            durationMs = length?.takeIf { DURATION.matches(it) }?.let(::durationMs),
            source = TrackSource.YOUTUBE,
            addedAt = null,
        )
    }

    /**
     * The artists are the byline runs that link to an artist page. An upload with none credits the
     * byline's first segment, the text before the first " • ".
     */
    private fun credits(byline: List<JsonObject>): Pair<String?, String?> {
        val artists = byline.filter { pageType(it) in ARTIST_PAGES }
        if (artists.isNotEmpty()) {
            val names = artists.mapNotNull { it.string("text")?.takeIf(String::isNotBlank) }
            return names.joinToString(", ").ifBlank { null } to browseId(artists.first())
        }
        val head = byline.takeWhile { it.string("text")?.trim() != "•" }
            .joinToString("") { it.string("text").orEmpty() }
            .trim()
        return head.takeIf { it.isNotEmpty() && !DURATION.matches(it) } to null
    }

    private fun pageType(run: JsonObject): String? =
        run.obj("navigationEndpoint")?.obj("browseEndpoint")
            ?.obj("browseEndpointContextSupportedConfigs")
            ?.obj("browseEndpointContextMusicConfig")
            ?.string("pageType")

    private fun browseId(run: JsonObject): String? =
        run.obj("navigationEndpoint")?.obj("browseEndpoint")?.string("browseId")

    /** The largest thumbnail, asked for at a square size big enough for the full player. */
    private fun lastThumbnail(node: JsonElement?, raw: Boolean = false): String? {
        fun find(value: JsonElement?, depth: Int): String? {
            if (depth > THUMB_DEPTH || value !is JsonObject) return null
            (value["thumbnails"] as? JsonArray)?.let { list ->
                return (list.lastOrNull() as? JsonObject)?.string("url")
            }
            return value.values.firstNotNullOfOrNull { find(it, depth + 1) }
        }
        val url = find(node, 0) ?: return null
        if (raw) return url
        return if (SIZED_ART.containsMatchIn(url)) url.replace(SIZED_ART, "=w544-h544-l90-rj") else url
    }

    /**
     * The photo on an artist's YouTube Music page, the one the YouTube Music app shows: the page's
     * wide banner, which Google crops to a square around the face when asked (`-p`), or the square
     * portrait of a page without one. Null when the page has no such header.
     */
    fun artistPhoto(root: JsonObject): String? {
        val header = root.obj("header") ?: return null
        fun find(value: JsonElement?, depth: Int): String? {
            if (depth > MAX_DEPTH) return null
            return when (value) {
                is JsonObject -> {
                    val list = value["thumbnails"] as? JsonArray
                    val url = (list?.lastOrNull() as? JsonObject)?.string("url")
                    if (url != null && PHOTO_HOST.containsMatchIn(url)) url
                    else value.values.firstNotNullOfOrNull { find(it, depth + 1) }
                }
                is JsonArray -> value.firstNotNullOfOrNull { find(it, depth + 1) }
                else -> null
            }
        }
        val url = find(header, 0) ?: return null
        return url.replace(SIZE_SUFFIX, "") + "=w$PHOTO_SIZE-h$PHOTO_SIZE-p-l90-rj"
    }

    /** The artist page, from an artist search, whose name is [name]; loosely, ignoring case and spacing. */
    fun artistPageNamed(root: JsonObject, name: String): String? {
        val wanted = looseName(name)
        var match: String? = null
        fun visit(node: JsonElement, depth: Int) {
            if (match != null || depth > MAX_DEPTH) return
            when (node) {
                is JsonArray -> node.forEach { visit(it, depth + 1) }
                is JsonObject -> {
                    val item = node.obj("musicResponsiveListItemRenderer")
                    if (item == null) {
                        node.values.forEach { visit(it, depth + 1) }
                        return
                    }
                    val first = (item["flexColumns"] as? JsonArray)?.firstOrNull() as? JsonObject
                    val title = first?.obj("musicResponsiveListItemFlexColumnRenderer")?.obj("text").runs()
                        .joinToString("") { it.string("text").orEmpty() }
                    val id = item.obj("navigationEndpoint")?.obj("browseEndpoint")?.string("browseId")
                    if (id != null && CHANNEL_ID.matches(id) && looseName(title) == wanted) match = id
                }
                else -> Unit
            }
        }
        visit(root, 0)
        return match
    }

    /**
     * Artists, from an artist search, whose name is the search or part of it ("tulus", "tulus teh
     * hijau"): what Spotify puts first. A search for a song or a soundtrack names no artist and
     * gets none, and a page that only shares a song's name, with no listeners, is left out.
     */
    fun matchingArtists(root: JsonObject, query: String, max: Int = 3): List<SearchResult.ChannelResult> {
        val wanted = looseName(query)
        val found = mutableListOf<SearchResult.ChannelResult>()
        fun visit(node: JsonElement, depth: Int) {
            if (found.size >= max || depth > MAX_DEPTH) return
            when (node) {
                is JsonArray -> node.forEach { visit(it, depth + 1) }
                is JsonObject -> {
                    val item = node.obj("musicResponsiveListItemRenderer")
                    if (item == null) {
                        node.values.forEach { visit(it, depth + 1) }
                        return
                    }
                    val columns = (item["flexColumns"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
                    fun column(index: Int) = columns.getOrNull(index)
                        ?.obj("musicResponsiveListItemFlexColumnRenderer")?.obj("text").runs()
                        .joinToString("") { it.string("text").orEmpty() }.trim()
                    val id = item.obj("navigationEndpoint")?.obj("browseEndpoint")?.string("browseId")
                    val name = column(0)
                    val key = looseName(name)
                    val byline = column(1)
                    if (id == null || !CHANNEL_ID.matches(id) || key.isEmpty()) return
                    if (!(wanted.contains(key) || key.contains(wanted))) return
                    if (!byline.contains("monthly", ignoreCase = true)) return
                    val photo = lastThumbnail(item["thumbnail"], raw = true)
                    found += SearchResult.ChannelResult(
                        id = id,
                        name = name,
                        avatarUrl = photo?.let {
                            if (PHOTO_HOST.containsMatchIn(it)) it.replace(SIZE_SUFFIX, "") + "=w320-h320-p-l90-rj" else it
                        },
                        subscriberLabel = byline.replace(ARTIST_PREFIX, "").ifBlank { null },
                        isArtist = true,
                    )
                }
                else -> Unit
            }
        }
        visit(root, 0)
        return found
    }

    private fun looseName(name: String): String =
        java.text.Normalizer.normalize(name.lowercase(), java.text.Normalizer.Form.NFKC)
            .replace(TOPIC, "")
            .filter { it.isLetterOrDigit() }

    private fun durationMs(label: String): Long =
        label.split(':').fold(0L) { total, part -> total * 60 + (part.toLongOrNull() ?: 0L) } * 1000L

    private fun JsonObject?.runs(): List<JsonObject> =
        (this?.get("runs") as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()

    private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private val PHOTO_HOST = Regex("""^https://(yt3|lh3)\.googleusercontent\.com/""")
    private val SIZE_SUFFIX = Regex("""=[^/=]*$""")
    private val TOPIC = Regex("""\s*-\s*topic$""")
    private val ARTIST_PREFIX = Regex("""^Artist\s*•\s*""")
    val CHANNEL_ID = Regex("""^UC[A-Za-z0-9_-]{22}$""")
    private const val PHOTO_SIZE = 800

    /** YouTube Music's search, artists only. */
    const val ARTISTS_PARAMS = "EgWKAQIgAWoKEAkQBRAKEAMQBA=="

    private const val MAX_DEPTH = 40
    private const val THUMB_DEPTH = 8
}
