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

    private const val PLAYLIST_RENDERER = "playlistRenderer"
    private const val GRID_PLAYLIST_RENDERER = "gridPlaylistRenderer"
    private const val CHANNEL_RENDERER = "channelRenderer"

    fun parseResults(root: JsonObject): List<SearchResult> {
        val results = mutableListOf<SearchResult>()
        val seen = mutableSetOf<String>()
        walk(root) { key, value ->
            val result = when (key) {
                in TRACK_RENDERERS -> parseTrack(value)?.let(SearchResult::TrackResult)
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
        return SearchResult.ChannelResult(
            id = id,
            name = renderer.readText("title") ?: return null,
            avatarUrl = renderer.bestThumbnail(),
            subscriberLabel = renderer.readText("videoCountText")
                ?: renderer.readText("subscriberCountText"),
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
