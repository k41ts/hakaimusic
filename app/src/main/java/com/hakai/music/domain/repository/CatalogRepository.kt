package com.hakai.music.domain.repository

import com.hakai.music.domain.model.ArtistPage
import com.hakai.music.domain.model.Channel
import com.hakai.music.domain.model.ExplorePage
import com.hakai.music.domain.model.MoodPage
import com.hakai.music.domain.model.Playlist
import com.hakai.music.domain.model.SearchFilter
import com.hakai.music.domain.model.SearchPage
import com.hakai.music.domain.model.Track

/**
 * Read-through access to remote catalogue content. The repository owns caching and error mapping
 * so that view models never talk to a [com.hakai.music.source.api.MediaSource] directly.
 */
interface CatalogRepository {

    suspend fun search(query: String, continuation: String?, filter: SearchFilter): SearchPage

    suspend fun suggestions(query: String): List<String>

    suspend fun getTrack(id: String): Track?

    suspend fun getPlaylist(id: String, continuation: String?): Playlist?

    suspend fun getChannel(id: String, continuation: String?): Channel?

    suspend fun getRelated(id: String, continuation: String?): SearchPage

    /** The artist page for a channel, or null when the channel is not an artist's. */
    suspend fun getArtist(id: String): ArtistPage? = null

    suspend fun explore(): ExplorePage? = null

    suspend fun mood(params: String): MoodPage? = null

    /** The artist's own photo, as YouTube Music shows it; null when there is none or it failed. */
    suspend fun artistPhoto(channelId: String?, name: String): String? = null
}
