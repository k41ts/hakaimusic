package com.hakai.music.source.fake

import com.hakai.music.domain.model.Channel
import com.hakai.music.domain.model.Playlist
import com.hakai.music.domain.model.SearchFilter
import com.hakai.music.domain.model.SearchPage
import com.hakai.music.domain.model.SearchResult
import com.hakai.music.domain.model.Track
import com.hakai.music.domain.model.TrackSource
import com.hakai.music.source.api.MediaSource
import kotlinx.coroutines.delay

/**
 * Deterministic in-memory source for tests and local UI development.
 *
 * This class is never wired into a release build: [com.hakai.music.di.SourceModule] binds the
 * YouTube implementation, and this one is only bound from test components.
 */
class FakeMediaSource(
    private val latencyMs: Long = 0L,
    private val catalogue: List<Track> = defaultCatalogue(),
    private val pageSize: Int = 10,
) : MediaSource {

    override suspend fun search(
        query: String,
        continuation: String?,
        filter: SearchFilter,
    ): SearchPage {
        delay(latencyMs)
        val matches = catalogue.filter { track ->
            query.isBlank() ||
                track.title.contains(query, ignoreCase = true) ||
                track.artist.orEmpty().contains(query, ignoreCase = true)
        }
        return matches.pageFrom(continuation)
    }

    override suspend fun suggestions(query: String): List<String> =
        catalogue.map { it.title }.filter { it.contains(query, ignoreCase = true) }.distinct()

    override suspend fun getTrack(id: String): Track? {
        delay(latencyMs)
        return catalogue.firstOrNull { it.id == id }
    }

    override suspend fun getPlaylist(id: String, continuation: String?): Playlist {
        delay(latencyMs)
        val offset = continuation?.toIntOrNull() ?: 0
        val window = catalogue.drop(offset).take(pageSize)
        return Playlist(
            id = id,
            title = "Fake playlist $id",
            author = "HakaiMusic",
            thumbnailUrl = window.firstOrNull()?.thumbnailUrl,
            trackCount = catalogue.size,
            tracks = window,
            continuation = (offset + pageSize).takeIf { it < catalogue.size }?.toString(),
            isLocal = false,
        )
    }

    override suspend fun getChannel(id: String, continuation: String?): Channel {
        delay(latencyMs)
        val offset = continuation?.toIntOrNull() ?: 0
        val window = catalogue.filter { it.channelId == id }.drop(offset).take(pageSize)
        return Channel(
            id = id,
            name = window.firstOrNull()?.artist ?: "Fake channel",
            avatarUrl = null,
            subscriberLabel = null,
            tracks = window,
            continuation = null,
        )
    }

    override suspend fun getRelated(id: String, continuation: String?): SearchPage {
        delay(latencyMs)
        return catalogue.filterNot { it.id == id }.pageFrom(continuation)
    }

    private fun List<Track>.pageFrom(continuation: String?): SearchPage {
        val offset = continuation?.toIntOrNull() ?: 0
        val window = drop(offset).take(pageSize)
        val nextOffset = offset + pageSize
        return SearchPage(
            results = window.map { SearchResult.TrackResult(it) },
            continuation = nextOffset.takeIf { it < size }?.toString(),
        )
    }

    companion object {

        fun defaultCatalogue(size: Int = 40): List<Track> = List(size) { index ->
            Track(
                id = "fake-%03d".format(index),
                title = FAKE_TITLES[index % FAKE_TITLES.size] + " " + (index + 1),
                artist = FAKE_ARTISTS[index % FAKE_ARTISTS.size],
                channelId = "fake-channel-${index % FAKE_ARTISTS.size}",
                thumbnailUrl = null,
                durationMs = (120_000L + index * 7_000L),
                source = TrackSource.YOUTUBE,
                addedAt = null,
            )
        }

        private val FAKE_TITLES = listOf(
            "Starlit Reverie", "Midnight Confessions", "Lost in the Echo",
            "Letters I Never Sent", "Breaking the Silence", "Tears on the Vinyl",
        )

        private val FAKE_ARTISTS = listOf("Budiarti", "Alexiao", "Lil Magrib", "Nocturne")
    }
}
