package com.hakai.music.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.hakai.music.core.util.Clock
import com.hakai.music.data.local.HakaiDatabase
import com.hakai.music.data.repository.RoomLibraryRepository
import com.hakai.music.domain.model.QueueItem
import com.hakai.music.domain.model.QueueSnapshot
import com.hakai.music.domain.model.RepeatMode
import com.hakai.music.domain.model.Track
import com.hakai.music.domain.model.TrackSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RoomLibraryRepositoryTest {

    private class FixedClock(var now: Long = 1_000L) : Clock {
        override fun nowMillis(): Long = now++
        override fun elapsedRealtimeMillis(): Long = now
    }

    private lateinit var database: HakaiDatabase
    private lateinit var repository: RoomLibraryRepository

    private fun track(id: String) = Track(
        id = id,
        title = "Title $id",
        artist = "Artist",
        channelId = null,
        thumbnailUrl = null,
        durationMs = 180_000L,
        source = TrackSource.YOUTUBE,
        addedAt = null,
    )

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, HakaiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = RoomLibraryRepository(
            trackDao = database.trackDao(),
            favoriteDao = database.favoriteDao(),
            historyDao = database.historyDao(),
            listeningEventDao = database.listeningEventDao(),
            playlistDao = database.playlistDao(),
            queueDao = database.queueDao(),
            deletionDao = database.deletionDao(),
            searchHistoryDao = database.searchHistoryDao(),
            settingDao = database.settingDao(),
            clock = FixedClock(),
            json = Json,
            ioDispatcher = Dispatchers.Unconfined,
        )
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `favourites round trip`() = runTest {
        repository.setFavorite(track("a"), favorite = true)
        assertEquals(listOf("a"), repository.observeFavorites().first().map { it.id })
        assertTrue(repository.observeIsFavorite("a").first())

        repository.setFavorite(track("a"), favorite = false)
        assertTrue(repository.observeFavorites().first().isEmpty())
        assertFalse(repository.observeIsFavorite("a").first())
    }

    @Test
    fun `history counts repeated plays`() = runTest {
        repository.recordPlayback(track("a"), 10L)
        repository.recordPlayback(track("a"), 20L)
        val history = repository.observeHistory(10).first()
        assertEquals(1, history.size)
        assertEquals(2, history.single().playCount)
        assertEquals(20L, history.single().playedAt)
    }

    @Test
    fun `search history lists the newest query first`() = runTest {
        repository.recordSearch("lofi")
        repository.recordSearch("jazz")
        assertEquals(
            listOf("jazz", "lofi"),
            repository.observeSearchHistory(10).first().map { it.query },
        )
    }

    @Test
    fun `re-searching promotes the existing row instead of duplicating it`() = runTest {
        repository.recordSearch("lofi")
        repository.recordSearch("jazz")
        repository.recordSearch("  LoFi  ")

        val recent = repository.observeSearchHistory(10).first()
        assertEquals(2, recent.size)
        // Stored as typed on the most recent submission, not as first seen.
        assertEquals(listOf("LoFi", "jazz"), recent.map { it.query })
    }

    @Test
    fun `a blank query is not recorded`() = runTest {
        repository.recordSearch("   ")
        assertTrue(repository.observeSearchHistory(10).first().isEmpty())
    }

    @Test
    fun `search history is capped at its limit and drops the oldest`() = runTest {
        repeat(205) { repository.recordSearch("query $it") }
        val recent = repository.observeSearchHistory(1_000).first()
        assertEquals(200, recent.size)
        assertEquals("query 204", recent.first().query)
        assertEquals("query 5", recent.last().query)
    }

    @Test
    fun `a single search entry can be deleted`() = runTest {
        repository.recordSearch("lofi")
        repository.recordSearch("jazz")
        val target = repository.observeSearchHistory(10).first().single { it.query == "lofi" }

        repository.deleteSearch(target.id)
        assertEquals(listOf("jazz"), repository.observeSearchHistory(10).first().map { it.query })
    }

    @Test
    fun `clearing search history removes every entry`() = runTest {
        repository.recordSearch("lofi")
        repository.recordSearch("jazz")
        repository.clearSearchHistory()
        assertTrue(repository.observeSearchHistory(10).first().isEmpty())
    }

    @Test
    fun `playlist keeps insertion order and reports its size`() = runTest {
        val id = repository.createPlaylist("Mix", listOf(track("a"), track("b"), track("c")))
        val summary = repository.observePlaylists().first().single()
        assertEquals("Mix", summary.title)
        assertEquals(3, summary.trackCount)

        val full = repository.observePlaylist(id).first()
        assertEquals(listOf("a", "b", "c"), full?.tracks?.map { it.id })
    }

    @Test
    fun `moving a playlist track reorders it`() = runTest {
        val id = repository.createPlaylist("Mix", listOf(track("a"), track("b"), track("c")))
        repository.movePlaylistTrack(id, from = 0, to = 2)
        assertEquals(
            listOf("b", "c", "a"),
            repository.observePlaylist(id).first()?.tracks?.map { it.id },
        )
    }

    @Test
    fun `removing a playlist track closes the position gap`() = runTest {
        val id = repository.createPlaylist("Mix", listOf(track("a"), track("b"), track("c")))
        repository.removeFromPlaylist(id, "b")
        assertEquals(
            listOf("a", "c"),
            repository.observePlaylist(id).first()?.tracks?.map { it.id },
        )
    }

    @Test
    fun `deleting a playlist removes its cross references`() = runTest {
        val id = repository.createPlaylist("Mix", listOf(track("a")))
        repository.deletePlaylist(id)
        assertTrue(repository.observePlaylists().first().isEmpty())
        assertEquals(null, repository.observePlaylist(id).first())
    }

    @Test
    fun `queue survives a save and load cycle`() = runTest {
        val snapshot = QueueSnapshot(
            items = listOf(
                QueueItem(1L, track("a")),
                QueueItem(2L, track("b")),
            ),
            currentIndex = 1,
            positionMs = 42_000L,
            repeatMode = RepeatMode.ALL,
            shuffleEnabled = true,
        )
        repository.saveQueue(snapshot)

        val restored = repository.loadQueue()
        assertEquals(listOf("a", "b"), restored.items.map { it.track.id })
        assertEquals(1, restored.currentIndex)
        assertEquals(42_000L, restored.positionMs)
        assertEquals(RepeatMode.ALL, restored.repeatMode)
        assertTrue(restored.shuffleEnabled)
    }

    @Test
    fun `an empty queue loads as the empty snapshot`() = runTest {
        assertEquals(QueueSnapshot.EMPTY, repository.loadQueue())
    }

    @Test
    fun `a restored cursor is clamped to the items that survived`() = runTest {
        repository.saveQueue(
            QueueSnapshot(
                items = listOf(QueueItem(1L, track("a"))),
                currentIndex = 9,
                positionMs = 0L,
                repeatMode = RepeatMode.OFF,
                shuffleEnabled = false,
            ),
        )
        assertEquals(0, repository.loadQueue().currentIndex)
    }
}
