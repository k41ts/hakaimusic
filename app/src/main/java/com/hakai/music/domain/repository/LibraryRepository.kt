package com.hakai.music.domain.repository

import com.hakai.music.domain.model.HistoryEntry
import com.hakai.music.domain.model.Playlist
import com.hakai.music.domain.model.QueueSnapshot
import com.hakai.music.domain.model.Track
import kotlinx.coroutines.flow.Flow

/** Local library state. Works entirely without an account. */
interface LibraryRepository {

    fun observeFavorites(): Flow<List<Track>>

    fun observeIsFavorite(trackId: String): Flow<Boolean>

    suspend fun setFavorite(track: Track, favorite: Boolean)

    fun observeHistory(limit: Int): Flow<List<HistoryEntry>>

    suspend fun recordPlayback(track: Track, playedAtMillis: Long)

    suspend fun clearHistory()

    fun observePlaylists(): Flow<List<Playlist>>

    fun observePlaylist(playlistId: String): Flow<Playlist?>

    suspend fun createPlaylist(title: String, tracks: List<Track> = emptyList()): String

    suspend fun renamePlaylist(playlistId: String, title: String)

    suspend fun deletePlaylist(playlistId: String)

    suspend fun addToPlaylist(playlistId: String, tracks: List<Track>)

    suspend fun removeFromPlaylist(playlistId: String, trackId: String)

    suspend fun movePlaylistTrack(playlistId: String, from: Int, to: Int)

    suspend fun saveQueue(snapshot: QueueSnapshot)

    suspend fun loadQueue(): QueueSnapshot
}
