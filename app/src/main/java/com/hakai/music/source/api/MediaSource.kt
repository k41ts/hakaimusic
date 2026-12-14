package com.hakai.music.source.api

import com.hakai.music.domain.model.ArtistPage
import com.hakai.music.domain.model.Channel
import com.hakai.music.domain.model.Playlist
import com.hakai.music.domain.model.SearchFilter
import com.hakai.music.domain.model.SearchPage
import com.hakai.music.domain.model.Track

/**
 * Content discovery abstraction. Every browse and search path in the app goes through this
 * interface so that the YouTube implementation stays replaceable and testable.
 */
interface MediaSource {

    suspend fun search(
        query: String,
        continuation: String? = null,
        filter: SearchFilter = SearchFilter.ALL,
    ): SearchPage

    /** Autocomplete for a partial query. Empty when the source has nothing to offer. */
    suspend fun suggestions(query: String): List<String>

    suspend fun getTrack(id: String): Track?

    suspend fun getPlaylist(id: String, continuation: String? = null): Playlist?

    suspend fun getChannel(id: String, continuation: String? = null): Channel?

    /** The artist page for a channel, or null when the channel is not an artist's. */
    suspend fun getArtist(id: String): ArtistPage? = null

    /** The artist's photo, by artist page or else by name; null when there is none to show. */
    suspend fun artistPhoto(channelId: String?, name: String): String? = null

    suspend fun getRelated(id: String, continuation: String? = null): SearchPage
}
