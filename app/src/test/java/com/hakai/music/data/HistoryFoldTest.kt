package com.hakai.music.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.hakai.music.data.local.HakaiDatabase
import com.hakai.music.data.local.entity.HistoryEntity
import com.hakai.music.data.local.entity.ListeningEventEntity
import com.hakai.music.data.local.entity.TrackEntity
import com.hakai.music.data.sync.foldListeningIntoHistory
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Plays pulled from the cloud have to reach this phone's Recently played, not only the log. */
@RunWith(RobolectricTestRunner::class)
class HistoryFoldTest {

    private lateinit var database: HakaiDatabase

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(),
            HakaiDatabase::class.java,
        ).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    private suspend fun track(id: String) = database.trackDao().upsertAll(
        listOf(TrackEntity(id, "Title $id", "Artist", null, null, 180_000L, "YOUTUBE", null)),
    )

    private suspend fun play(eventId: String, trackId: String, at: Long) =
        database.listeningEventDao().insertAllIgnoring(
            listOf(ListeningEventEntity(eventId = eventId, trackId = trackId, startedAt = at, playDurationMs = 60_000L, completed = true, syncedAt = at)),
        )

    private suspend fun fold(vararg ids: String) =
        foldListeningIntoHistory(database.historyDao(), database.listeningEventDao(), ids.toList())

    private suspend fun history() =
        database.historyDao().observeHistory(50).first().associate { it.id to (it.playedAt to it.playCount) }

    @Test
    fun `a song played only on the web shows up in history`() = runTest {
        track("web")
        play("e1", "web", at = 5_000L)
        play("e2", "web", at = 9_000L)

        fold("web")

        assertEquals(mapOf("web" to (9_000L to 2)), history())
    }

    @Test
    fun `a newer play elsewhere moves a song up, an older one leaves it where it is`() = runTest {
        track("a")
        track("b")
        database.historyDao().upsert(HistoryEntity("a", playedAt = 1_000L, playCount = 7))
        database.historyDao().upsert(HistoryEntity("b", playedAt = 50_000L, playCount = 1))
        play("e1", "a", at = 20_000L)
        play("e2", "b", at = 10_000L)

        fold("a", "b")

        assertEquals(mapOf("a" to (20_000L to 7), "b" to (50_000L to 1)), history())
    }

    @Test
    fun `folding the same plays twice changes nothing`() = runTest {
        track("a")
        play("e1", "a", at = 3_000L)
        fold("a")
        fold("a")

        assertEquals(mapOf("a" to (3_000L to 1)), history())
    }
}
