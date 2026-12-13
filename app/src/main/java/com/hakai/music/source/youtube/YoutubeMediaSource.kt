package com.hakai.music.source.youtube

import com.hakai.music.domain.model.Channel
import com.hakai.music.domain.model.Playlist
import com.hakai.music.domain.model.SearchFilter
import com.hakai.music.core.logging.HakaiLog
import com.hakai.music.core.logging.LogArea
import com.hakai.music.domain.model.SearchPage
import com.hakai.music.domain.model.SearchResult
import com.hakai.music.domain.model.Track
import com.hakai.music.domain.model.TrackSource
import com.hakai.music.source.api.MediaSource
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

@Singleton
class YoutubeMediaSource @Inject constructor(
    private val client: InnerTubeClient,
) : MediaSource {

    override suspend fun search(
        query: String,
        continuation: String?,
        filter: SearchFilter,
    ): SearchPage {
        val response = client.search(query, continuation, filter.innerTubeParams())
        return SearchPage(
            results = RendererParser.parseResults(response),
            continuation = RendererParser.findContinuation(response),
        )
    }

    override suspend fun suggestions(query: String): List<String> =
        client.suggestions(query)

    override suspend fun getTrack(id: String): Track? {
        val response = client.player(id)
        val details = response["videoDetails"]?.jsonObject ?: return null
        return Track(
            id = details["videoId"]?.jsonPrimitive?.content ?: id,
            title = details["title"]?.jsonPrimitive?.content ?: return null,
            artist = details["author"]?.jsonPrimitive?.content,
            channelId = details["channelId"]?.jsonPrimitive?.content,
            thumbnailUrl = RendererParser.thumbnailOf(details),
            durationMs = details["lengthSeconds"]?.jsonPrimitive?.content?.toLongOrNull()?.times(1000L),
            source = TrackSource.YOUTUBE,
            addedAt = null,
        )
    }

    override suspend fun getPlaylist(id: String, continuation: String?): Playlist {
        val browseId = if (id.startsWith("VL")) id else "VL$id"
        val response = client.browse(browseId, continuation, params = null)
        val tracks = RendererParser.parseTracks(response)
        return Playlist(
            id = id,
            title = response.headerTitle() ?: id,
            author = null,
            thumbnailUrl = tracks.firstOrNull()?.thumbnailUrl,
            trackCount = tracks.size,
            tracks = tracks,
            continuation = RendererParser.findContinuation(response),
            isLocal = false,
        )
    }

    override suspend fun getChannel(id: String, continuation: String?): Channel {
        val response = client.browse(id, continuation, params = CHANNEL_VIDEOS_PARAMS)
        val tracks = RendererParser.parseTracks(response)
        return Channel(
            id = id,
            name = response.headerTitle() ?: id,
            avatarUrl = response.channelAvatar(),
            subscriberLabel = null,
            tracks = tracks,
            continuation = RendererParser.findContinuation(response),
        )
    }

    override suspend fun getRelated(id: String, continuation: String?): SearchPage {
        val response = client.next(videoId = id, playlistId = null, continuation = continuation)
        val results = RendererParser.parseResults(response)
            .filterNot { it is SearchResult.TrackResult && it.track.id == id }
        // A response that parses to nothing is the failure mode that hides: no exception, no empty
        // response, just a shape the parser does not know. Reporting the renderers it *did* contain
        // is what turned "related tracks contribute nothing" from a mystery into a one-line fix.
        if (results.isEmpty()) {
            HakaiLog.warn(
                LogArea.SEARCH,
                "related $id parsed 0 results from renderers=" +
                    RendererParser.rendererHistogram(response).entries
                        .sortedByDescending { it.value }
                        .take(8)
                        .joinToString(",") { "${it.key}=${it.value}" },
            )
        }
        return SearchPage(
            results = results,
            continuation = RendererParser.findContinuation(response),
        )
    }

    /**
     * The page's own name. The metadata renderers carry it as a plain field; the header is only a
     * fallback, because YouTube's newer channel header nests a subscribe dialog whose title
     * ("Want to subscribe to this channel?") comes before the channel's name in a blind search.
     */
    private fun JsonObject.headerTitle(): String? {
        val metadata = this["metadata"] as? JsonObject
        listOf("channelMetadataRenderer", "playlistMetadataRenderer").forEach { key ->
            (metadata?.get(key) as? JsonObject)?.plainString("title")?.let { return it }
        }
        val header = this["header"] as? JsonObject
        ((header?.get("pageHeaderRenderer") as? JsonObject)?.plainString("pageTitle"))?.let { return it }
        return RendererParser.findTitle(header ?: metadata ?: return null)
    }

    /** The channel's avatar, largest size, from its metadata. */
    private fun JsonObject.channelAvatar(): String? {
        val renderer = (this["metadata"] as? JsonObject)?.get("channelMetadataRenderer") as? JsonObject ?: return null
        val thumbnails = ((renderer["avatar"] as? JsonObject)?.get("thumbnails") as? JsonArray) ?: return null
        return (thumbnails.lastOrNull() as? JsonObject)?.plainString("url")
    }

    private fun JsonObject.plainString(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }

    /**
     * Search filter tokens. These are opaque protobuf-derived strings that YouTube expects
     * verbatim; they are stable across client versions but not derivable, so they are pinned here.
     */
    private fun SearchFilter.innerTubeParams(): String? = when (this) {
        SearchFilter.ALL -> null
        SearchFilter.TRACKS, SearchFilter.VIDEOS -> "EgIQAQ=="
        SearchFilter.PLAYLISTS -> "EgIQAw=="
        SearchFilter.CHANNELS -> "EgIQAg=="
    }

    private companion object {
        /** Channel "Videos" tab. */
        const val CHANNEL_VIDEOS_PARAMS = "EgZ2aWRlb3M="
    }
}
