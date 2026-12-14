package com.hakai.music.source.youtube

import com.hakai.music.domain.model.SearchResult
import com.hakai.music.domain.model.Track
import com.hakai.music.domain.model.TrackSource
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Reads results out of an InnerTube response by scanning the whole renderer tree for the renderer
 * types we understand, instead of walking fixed paths.
 *
 * YouTube reshuffles the shelf/section layout around renderers far more often than it renames the
 * renderers themselves, so a scan degrades (fewer results) where a fixed path breaks (zero results).
 * The reference app reaches the same conclusion from the other direction — it ships generic
 * comma-separated path expressions rather than typed models. See `docs/reference/youtube-source.md`.
 */
object RendererParser {

    private val TRACK_RENDERERS = setOf(
        "videoRenderer",
        "compactVideoRenderer",
        "gridVideoRenderer",
        "playlistVideoRenderer",
        "playlistPanelVideoRenderer",
    )

    /**
     * The replacement for `compactVideoRenderer`.
     *
     * YouTube moved related videos onto a view-model format, and because this parser only knew the
     * old renderer names the related-tracks strategy silently returned nothing at all — measured on
     * a device as `related <id> -> 0 results` against a response holding 24 `lockupViewModel`
     * entries. Being additive, the old renderers keep working wherever they still appear.
     */
    private const val LOCKUP_VIEW_MODEL = "lockupViewModel"

    private const val PLAYLIST_RENDERER = "playlistRenderer"
    private const val GRID_PLAYLIST_RENDERER = "gridPlaylistRenderer"
    private const val CHANNEL_RENDERER = "channelRenderer"
    private val TOPIC_SUFFIX = Regex("""\s+-\s+Topic$""")

    fun parseResults(root: JsonObject): List<SearchResult> {
        val results = mutableListOf<SearchResult>()
        val seen = mutableSetOf<String>()
        walk(root) { key, value ->
            val result = when (key) {
                in TRACK_RENDERERS -> parseTrack(value)?.let(SearchResult::TrackResult)
                LOCKUP_VIEW_MODEL -> if (value.stringOrNull("contentType")?.contains("PLAYLIST") == true) {
                    parseLockupPlaylist(value)
                } else {
                    parseLockup(value)?.let(SearchResult::TrackResult)
                }
                PLAYLIST_RENDERER, GRID_PLAYLIST_RENDERER -> parsePlaylist(value)
                CHANNEL_RENDERER -> parseChannel(value)
                else -> null
            }
            if (result != null && seen.add(result.id)) results += result
        }
        return results
    }

    fun parseTracks(root: JsonObject): List<Track> =
        parseResults(root).filterIsInstance<SearchResult.TrackResult>().map { it.track }

    /** The first continuation token anywhere in the response, in document order. */
    fun findContinuation(root: JsonObject): String? {
        var token: String? = null
        walk(root) { key, value ->
            if (token != null) return@walk
            when (key) {
                "continuationCommand" -> token = value.stringOrNull("token")
                "nextContinuationData", "reloadContinuationData" -> token = value.stringOrNull("continuation")
            }
        }
        return token
    }

    fun parseTrack(renderer: JsonObject): Track? {
        val id = renderer.stringOrNull("videoId") ?: return null
        val title = renderer.readText("title") ?: return null
        val channel = renderer["ownerText"]?.asObject()
            ?: renderer["longBylineText"]?.asObject()
            ?: renderer["shortBylineText"]?.asObject()
        return Track(
            id = id,
            title = title,
            artist = channel?.readRuns() ?: renderer.readText("author"),
            channelId = channel?.let { findChannelId(it) },
            thumbnailUrl = renderer.bestThumbnail(),
            durationMs = renderer.readText("lengthText")?.let(::parseDurationLabel)
                ?: renderer.stringOrNull("lengthSeconds")?.toLongOrNull()?.times(1000L),
            source = TrackSource.YOUTUBE,
            addedAt = null,
        )
    }

    /**
     * A video in the view-model format.
     *
     * The id is looked for in three places because the field moved once already: `contentId` on the
     * lockup, any nested `videoId`, and failing both the `/vi/<id>/` segment of the thumbnail URL,
     * which is stable regardless of how the surrounding JSON is arranged.
     */
    private fun parseLockup(renderer: JsonObject): Track? {
        // Playlists and channels use the same wrapper; only videos are tracks.
        val contentType = renderer.stringOrNull("contentType")
        if (contentType != null && !contentType.contains("VIDEO")) return null

        val metadata = renderer.findFirst("lockupMetadataViewModel") ?: return null
        val title = metadata["title"]?.asObject()?.stringOrNull("content") ?: return null
        val id = renderer.stringOrNull("contentId")
            ?: renderer.findFirstValue("videoId")
            ?: renderer.lockupThumbnail()?.videoIdFromThumbnailUrl()
            ?: return null

        val uploader = metadata.findFirst("contentMetadataViewModel")
            ?.get("metadataRows")?.asArray()?.firstOrNull()?.asObject()
            ?.get("metadataParts")?.asArray()?.firstOrNull()?.asObject()
            ?.get("text")?.asObject()?.stringOrNull("content")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

        return Track(
            id = id,
            title = title,
            artist = uploader,
            channelId = findChannelId(metadata),
            thumbnailUrl = renderer.lockupThumbnail(),
            durationMs = renderer.lockupDuration(),
            source = TrackSource.YOUTUBE,
            addedAt = null,
        )
    }

    /**
     * A playlist in the lockup wrapper YouTube now uses for search results. Before this, every
     * lockup that was not a video was dropped, which is why the Playlists filter came back empty.
     */
    private fun parseLockupPlaylist(renderer: JsonObject): SearchResult.PlaylistResult? {
        val id = renderer.stringOrNull("contentId") ?: return null
        val metadata = renderer.findFirst("lockupMetadataViewModel") ?: return null
        val title = metadata["title"]?.asObject()?.stringOrNull("content") ?: return null
        val author = metadata.findFirst("contentMetadataViewModel")
            ?.get("metadataRows")?.asArray()?.firstOrNull()?.asObject()
            ?.get("metadataParts")?.asArray()?.firstOrNull()?.asObject()
            ?.get("text")?.asObject()?.stringOrNull("content")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
        // The count rides on the thumbnail as a badge: "12 videos".
        var count: Int? = null
        walk(renderer) { key, value ->
            if (count == null && key == "thumbnailBadgeViewModel") {
                count = value.stringOrNull("text")?.takeWhile { !it.isWhitespace() }?.filter { it.isDigit() }?.toIntOrNull()
            }
        }
        return SearchResult.PlaylistResult(
            id = id,
            title = title,
            author = author,
            thumbnailUrl = renderer.lockupThumbnail(),
            trackCount = count,
        )
    }

    private fun parsePlaylist(renderer: JsonObject): SearchResult.PlaylistResult? {
        val id = renderer.stringOrNull("playlistId") ?: return null
        return SearchResult.PlaylistResult(
            id = id,
            title = renderer.readText("title") ?: return null,
            author = renderer["longBylineText"]?.asObject()?.readRuns()
                ?: renderer["shortBylineText"]?.asObject()?.readRuns(),
            thumbnailUrl = renderer.bestThumbnail(),
            trackCount = renderer.stringOrNull("videoCount")?.toIntOrNull()
                ?: renderer.readText("videoCountText")?.filter { it.isDigit() }?.toIntOrNull(),
        )
    }

    private fun parseChannel(renderer: JsonObject): SearchResult.ChannelResult? {
        val id = renderer.stringOrNull("channelId") ?: return null
        val name = renderer.readText("title") ?: return null
        val badges = (renderer["ownerBadges"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
        val verifiedArtist = badges.any {
            (it["metadataBadgeRenderer"] as? JsonObject)?.stringOrNull("style") == "BADGE_STYLE_TYPE_VERIFIED_ARTIST"
        }
        return SearchResult.ChannelResult(
            id = id,
            name = name.replace(TOPIC_SUFFIX, ""),
            avatarUrl = renderer.bestThumbnail(),
            subscriberLabel = renderer.readText("videoCountText")
                ?: renderer.readText("subscriberCountText"),
            isArtist = verifiedArtist || TOPIC_SUFFIX.containsMatchIn(name),
        )
    }

    /** Largest thumbnail URL directly on a node such as `videoDetails`. */
    fun thumbnailOf(node: JsonObject): String? = node.bestThumbnail()

    /** First human-readable `title` found under a header or metadata node. */
    fun findTitle(root: JsonObject): String? {
        var title: String? = null
        walk(root) { key, value ->
            if (title == null && key == "title") title = value.readRuns()
        }
        return title
    }

    /** `12:34` or `1:02:03` as rendered by YouTube; anything else yields null rather than zero. */
    fun parseDurationLabel(label: String): Long? {
        val parts = label.trim().split(':').map { it.trim() }
        if (parts.isEmpty() || parts.size > 3) return null
        val numbers = parts.map { it.toIntOrNull() ?: return null }
        val seconds = numbers.fold(0L) { acc, value -> acc * 60L + value }
        return seconds * 1000L
    }

    /** The first object under [node] stored at [key], at any depth. */
    private fun findFirst(node: JsonObject, key: String): JsonObject? {
        var found: JsonObject? = null
        walk(node) { foundKey, value ->
            if (found == null && foundKey == key) found = value
        }
        return found
    }

    private fun findChannelId(node: JsonObject): String? {
        var found: String? = null
        walk(node) { key, value ->
            if (found == null && key == "browseEndpoint") found = value.stringOrNull("browseId")
        }
        return found?.takeIf { it.startsWith("UC") }
    }

    /**
     * Depth-first walk over every object in the tree, reporting each `key -> object` pair.
     * Depth is bounded because these responses are machine-generated and can nest deeply.
     */
    /**
     * Every renderer-shaped key in a response, with counts.
     *
     * A diagnostic, not a parsing path: YouTube renames and replaces renderers, and when a strategy
     * silently returns nothing this is what says whether the response was empty or merely shaped
     * differently than the parser expects.
     */
    fun rendererHistogram(root: JsonObject): Map<String, Int> {
        val counts = mutableMapOf<String, Int>()
        walk(root) { key, _ ->
            if (key.endsWith("Renderer") || key.endsWith("ViewModel")) {
                counts[key] = (counts[key] ?: 0) + 1
            }
        }
        return counts
    }

    internal fun firstObject(root: JsonObject, key: String): JsonObject? = findFirst(root, key)

    internal fun firstValue(root: JsonObject, key: String): String? {
        var found: String? = null
        walk(root) { _, value ->
            if (found == null) found = value.stringOrNull(key)
        }
        return found
    }

    private fun walk(node: JsonElement, depth: Int = 0, visit: (String, JsonObject) -> Unit) {
        if (depth > MAX_DEPTH) return
        when (node) {
            is JsonObject -> node.forEach { (key, value) ->
                if (value is JsonObject) visit(key, value)
                walk(value, depth + 1, visit)
            }

            is JsonArray -> node.forEach { walk(it, depth + 1, visit) }
            else -> Unit
        }
    }

    private const val MAX_DEPTH = 40
}

private fun JsonElement.asObject(): JsonObject? = this as? JsonObject

private fun JsonElement.asArray(): JsonArray? = this as? JsonArray

private fun JsonObject.stringOrNull(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.takeIf { it.isNotBlank() }

/** InnerTube text nodes are either `{simpleText}` or `{runs:[{text}]}`. */
private fun JsonObject.readText(key: String): String? = this[key]?.asObject()?.readRuns()

private fun JsonObject.readRuns(): String? {
    stringOrNull("simpleText")?.let { return it }
    val runs = this["runs"] as? JsonArray ?: return null
    val joined = runs.mapNotNull { (it as? JsonObject)?.stringOrNull("text") }.joinToString("")
    return joined.takeIf { it.isNotBlank() }
}

private fun JsonObject.findFirst(key: String): JsonObject? = RendererParser.firstObject(this, key)

private fun JsonObject.findFirstValue(key: String): String? = RendererParser.firstValue(this, key)

/** Largest `image.sources[].url` in a view-model subtree. */
private fun JsonObject.lockupThumbnail(): String? =
    findFirst("image")
        ?.get("sources")?.asArray()
        ?.mapNotNull { it.asObject()?.stringOrNull("url") }
        ?.lastOrNull()

/** The `12:34` overlay badge a video lockup carries. */
private fun JsonObject.lockupDuration(): Long? =
    findFirst("thumbnailBadgeViewModel")
        ?.stringOrNull("text")
        ?.let(RendererParser::parseDurationLabel)

/** `https://i.ytimg.com/vi/<id>/…` — the id survives whatever shape the JSON takes. */
private fun String.videoIdFromThumbnailUrl(): String? =
    Regex("/vi/([A-Za-z0-9_-]{11})/").find(this)?.groupValues?.get(1)

private fun JsonObject.bestThumbnail(): String? {
    val containers = listOfNotNull(
        this["thumbnail"]?.asObject(),
        this["thumbnail"]?.asObject()?.get("movingThumbnailDetails")?.asObject(),
        this,
    )
    return containers
        .mapNotNull { it["thumbnails"] as? JsonArray }
        .flatten()
        .mapNotNull { element ->
            val thumb = element as? JsonObject ?: return@mapNotNull null
            val url = thumb.stringOrNull("url") ?: return@mapNotNull null
            val width = (thumb["width"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0
            width to url
        }
        .maxByOrNull { it.first }
        ?.second
}
