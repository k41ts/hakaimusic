package com.hakai.music.source.youtube

import com.hakai.music.domain.model.ArtistPage
import com.hakai.music.domain.model.Channel
import com.hakai.music.domain.model.ExplorePage
import com.hakai.music.domain.model.MoodPage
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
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
        if (filter == SearchFilter.ALL || filter == SearchFilter.TRACKS) {
            musicSearch(query, continuation, filter)?.let { return it }
        }
        // A YouTube Music page's token means nothing to the plain search; start that one fresh.
        val webContinuation = continuation?.takeUnless { it.startsWith(MUSIC_TOKEN) }
        val response = client.search(query, webContinuation, filter.innerTubeParams())
        return SearchPage(
            results = RendererParser.parseResults(response),
            continuation = RendererParser.findContinuation(response),
        )
    }

    /**
     * Songs from YouTube Music: the real artist, duration and square album art, instead of uploads
     * titled however the uploader liked. "All" keeps the plain search's playlists and channels
     * after the songs. Null sends the caller to the plain search.
     */
    private suspend fun musicSearch(query: String, continuation: String?, filter: SearchFilter): SearchPage? {
        if (continuation != null && !continuation.startsWith(MUSIC_TOKEN)) return null
        return try {
            coroutineScope {
                val others = if (filter == SearchFilter.ALL && continuation == null) {
                    async { runCatching { client.search(query, null, null) }.getOrNull() }
                } else {
                    null
                }
                val artists = if (filter == SearchFilter.ALL && continuation == null) {
                    async { runCatching { matchingArtists(query) }.getOrNull() }
                } else {
                    null
                }
                val response = client.music(
                    "search",
                    buildJsonObject {
                        if (continuation != null) {
                            put("continuation", continuation.removePrefix(MUSIC_TOKEN))
                        } else {
                            put("query", query)
                            put("params", MUSIC_SONGS_PARAMS)
                        }
                    },
                )
                val songs = MusicParser.tracks(response)
                if (songs.isEmpty()) {
                    others?.cancel()
                    artists?.cancel()
                    return@coroutineScope null
                }
                val extras = others?.await()
                    ?.let(RendererParser::parseResults)
                    ?.filterNot { it is SearchResult.TrackResult }
                    .orEmpty()
                SearchPage(
                    // The artist the search names comes first, as on Spotify.
                    results = artists?.await().orEmpty() + songs.map(SearchResult::TrackResult) + extras,
                    continuation = RendererParser.findContinuation(response)?.let { MUSIC_TOKEN + it },
                )
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (failure: Exception) {
            HakaiLog.warn(LogArea.SEARCH, "music search failed, using the plain search", failure)
            null
        }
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
            // YouTube titles an album's playlist "Album - Teh Hijau".
            title = response.headerTitle()?.replace(ALBUM_PREFIX, "") ?: id,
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
        if (continuation == null) musicRadio(id)?.let { return it }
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
     * YouTube Music's "start radio" for one song (`RDAMVM<id>`): it leans on the song's artist and
     * carries album art. Too short an answer is treated as none.
     */
    override suspend fun explore(): ExplorePage = coroutineScope {
        val charts = async {
            runCatching { client.music("browse", buildJsonObject { put("browseId", "FEmusic_charts") }) }.getOrNull()
        }
        val explore = client.music("browse", buildJsonObject { put("browseId", "FEmusic_explore") })
        ExploreParser.explore(explore, charts.await())
    }

    override suspend fun mood(params: String): MoodPage = ExploreParser.moodPage(
        client.music(
            "browse",
            buildJsonObject {
                put("browseId", ExploreParser.MOODS_CATEGORY)
                put("params", params)
            },
        ),
    )

    override suspend fun getArtist(id: String): ArtistPage? {
        val parsed = ArtistParser.parse(id, artistPage(id)) ?: return null
        val songs = parsed.songsPlaylistId?.let { playlistId ->
            // Top songs rows carry plays but no length; the whole songs list has the lengths.
            try {
                MusicParser.tracks(client.music("browse", buildJsonObject { put("browseId", playlistId) }))
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (failure: Exception) {
                HakaiLog.warn(LogArea.SEARCH, "artist songs list failed", failure)
                null
            }
        }.orEmpty()
        val lengths = songs.associate { it.id to it.durationMs }
        val page = parsed.page
        return page.copy(
            popular = page.popular.map { popular ->
                popular.copy(track = popular.track.copy(durationMs = popular.track.durationMs ?: lengths[popular.track.id]))
            },
            songs = songs.ifEmpty { page.popular.map { it.track } },
        )
    }

    override suspend fun artistPhoto(channelId: String?, name: String): String? {
        val pageId = channelId?.takeIf { MusicParser.CHANNEL_ID.matches(it) }
        if (pageId != null) {
            val photo = runCatching { MusicParser.artistPhoto(artistPage(pageId)) }.getOrNull()
            if (photo != null) return photo
        }
        val found = MusicParser.artistPageNamed(
            client.music(
                "search",
                buildJsonObject {
                    put("query", name)
                    put("params", MusicParser.ARTISTS_PARAMS)
                },
            ),
            name,
        ) ?: return null
        return MusicParser.artistPhoto(artistPage(found))
    }

    /** Artists whose name is the search or part of it, with listeners; see [MusicParser.matchingArtists]. */
    private suspend fun matchingArtists(query: String): List<SearchResult.ChannelResult> =
        MusicParser.matchingArtists(
            client.music(
                "search",
                buildJsonObject {
                    put("query", query)
                    put("params", MusicParser.ARTISTS_PARAMS)
                },
            ),
            query,
        )

    private suspend fun artistPage(id: String) = client.music("browse", buildJsonObject { put("browseId", id) })

    private suspend fun musicRadio(id: String): SearchPage? = try {
        val response = client.music(
            "next",
            buildJsonObject {
                put("videoId", id)
                put("playlistId", "RDAMVM$id")
            },
        )
        MusicParser.tracks(response)
            .filter { it.id != id }
            .takeIf { it.size >= MIN_RADIO }
            ?.let { tracks -> SearchPage(tracks.map(SearchResult::TrackResult), continuation = null) }
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (failure: Exception) {
        HakaiLog.warn(LogArea.SEARCH, "music radio failed, using related videos", failure)
        null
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

        /** The "Songs" filter of YouTube Music search. */
        const val MUSIC_SONGS_PARAMS = "EgWKAQIIAWoKEAkQBRAKEAMQBA=="

        /** Marks a continuation as YouTube Music's, so the next page goes back to the same place. */
        const val MUSIC_TOKEN = "m:"
        const val MIN_RADIO = 5
        val ALBUM_PREFIX = Regex("""^Album\s+-\s+""")
    }
}
