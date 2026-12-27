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
     * titled however the uploader liked. "All" merges in the plain search's videos, for what only
     * YouTube has, and keeps its playlists and channels after them; its token is
     * `m:<music>|<web>`, either side of which may be empty. Null sends the caller to the plain search.
     */
    private suspend fun musicSearch(query: String, continuation: String?, filter: SearchFilter): SearchPage? {
        if (continuation != null && !continuation.startsWith(MUSIC_TOKEN)) return null
        val all = filter == SearchFilter.ALL
        val firstPage = continuation == null
        val tokens = continuation?.removePrefix(MUSIC_TOKEN).orEmpty()
        val musicToken = tokens.substringBefore('|')
        val webToken = tokens.substringAfter('|', "")
        return coroutineScope {
            // Each side catches its own failure, so that one cannot cancel the other.
            val music = if (firstPage || musicToken.isNotEmpty()) {
                async {
                    attempt("music search") {
                        val response = client.music(
                            "search",
                            buildJsonObject {
                                if (continuation != null) {
                                    put("continuation", musicToken)
                                } else {
                                    put("query", SearchMerge.musicQuery(query))
                                    put("params", MUSIC_SONGS_PARAMS)
                                }
                            },
                        )
                        MusicParser.tracks(response) to RendererParser.findContinuation(response)
                    }
                }
            } else {
                null
            }
            val web = if (all && (firstPage || webToken.isNotEmpty())) {
                async {
                    attempt("plain search") {
                        val response = client.search(query, webToken.ifEmpty { null }, null)
                        RendererParser.parseResults(response) to RendererParser.findContinuation(response)
                    }
                }
            } else {
                null
            }
            val artists = if (all && firstPage) {
                async { attempt("artist search") { matchingArtists(query) } }
            } else {
                null
            }
            val found = music?.await()
            val plain = web?.await()
            val songs = found?.first.orEmpty()
            val (videos, extras) = plain?.first.orEmpty().partition { it is SearchResult.TrackResult }
            val tracks = if (all) {
                SearchMerge.merge(query, songs, videos.filterIsInstance<SearchResult.TrackResult>().map { it.track })
            } else {
                songs
            }
            // A later page of "All" may bring only playlists, or nothing: still not a reason to start over.
            val useless = if (all && !firstPage) {
                found == null && plain == null
            } else {
                tracks.isEmpty() && extras.isEmpty()
            }
            if (useless) {
                artists?.cancel()
                return@coroutineScope null
            }
            val musicNext = found?.second.orEmpty()
            val webNext = plain?.second.orEmpty()
            SearchPage(
                // The artist the search names comes first, as on Spotify.
                results = artists?.await().orEmpty() + tracks.map(SearchResult::TrackResult) + extras,
                continuation = when {
                    musicNext.isEmpty() && webNext.isEmpty() -> null
                    all -> "$MUSIC_TOKEN$musicNext|$webNext"
                    else -> MUSIC_TOKEN + musicNext
                },
            )
        }
    }

    /** Null when [block] fails, leaving the rest of the search to carry on. */
    private suspend fun <T> attempt(what: String, block: suspend () -> T): T? = try {
        block()
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (failure: Exception) {
        HakaiLog.warn(LogArea.SEARCH, "$what failed", failure)
        null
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
