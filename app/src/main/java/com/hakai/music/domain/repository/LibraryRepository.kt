package com.hakai.music.domain.repository

import com.hakai.music.domain.model.HistoryEntry
import com.hakai.music.domain.model.ListeningEvent
import com.hakai.music.domain.model.ListeningRecord
import com.hakai.music.domain.model.Playlist
import com.hakai.music.domain.model.QueueSnapshot
import com.hakai.music.domain.model.SearchHistoryEntry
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

    /**
     * Appends one act of listening. Called by the playback layer only — a screen has no way of
     * knowing how long something actually played for.
     */
    suspend fun recordListeningEvent(event: ListeningEvent)

    /**
     * The listening log since [sinceMillis], joined to its tracks. This is the raw material the
     * taste profile is built from, and the reason the profile never needs a store of its own.
     */
    fun observeListeningLog(sinceMillis: Long): Flow<List<ListeningRecord>>

    /**
     * Everything played since [sinceMillis], including what a recommendations reset told the
     * taste profile to forget. Wrapped counts what was actually heard.
     */
    fun observeWholeListeningLog(sinceMillis: Long): Flow<List<ListeningRecord>>

    /** The locally ranked Top Daily row. Empty until there is enough listening to rank. */
    fun observeTopDaily(limit: Int): Flow<List<Track>>

    fun observeSearchHistory(limit: Int): Flow<List<SearchHistoryEntry>>

    /** Call on submission only. Re-searching a known query promotes it instead of duplicating it. */
    suspend fun recordSearch(query: String)

    suspend fun deleteSearch(id: Long)

    suspend fun clearSearchHistory()

    fun observePlaylists(): Flow<List<Playlist>>

    /** Every track across every local playlist, for the taste profile. */
    fun observeAllPlaylistTracks(): Flow<List<Track>>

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
