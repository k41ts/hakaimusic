package com.hakai.music.domain

import com.hakai.music.domain.model.ListeningEvent
import com.hakai.music.domain.model.Track
import com.hakai.music.domain.model.TrackSource
import com.hakai.music.domain.ranking.TopDailyRanker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TopDailyRankerTest {

    private val now = 1_000_000_000L

    private fun track(id: String, artist: String) = Track(
        id = id,
        title = "Title $id",
        artist = artist,
        channelId = null,
        thumbnailUrl = null,
        durationMs = 200_000L,
        source = TrackSource.YOUTUBE,
        addedAt = null,
    )

    private fun event(id: String, agoMs: Long, playedMs: Long = 60_000L, completed: Boolean = false) =
        ListeningEvent(id, now - agoMs, playedMs, completed)

    @Test
    fun `a skipped play is not meaningful`() {
        assertFalse(TopDailyRanker.isMeaningful(event("a", 0L, playedMs = 5_000L)))
        assertTrue(TopDailyRanker.isMeaningful(event("a", 0L, playedMs = 5_000L, completed = true)))
        assertTrue(TopDailyRanker.isMeaningful(event("a", 0L, playedMs = 30_000L)))
    }

    @Test
    fun `frequent recent listening outranks a single old play`() {
        val tracks = mapOf("a" to track("a", "A"), "b" to track("b", "B"))
        val events = listOf(
            event("a", 60_000L), event("a", 120_000L), event("a", 180_000L),
            event("b", TopDailyRanker.WINDOW_MS - 1),
        )
        assertEquals(listOf("a", "b"), TopDailyRanker.rank(events, tracks, now, 10).map { it.id })
    }

    @Test
    fun `artist affinity separates two otherwise equal tracks`() {
        val tracks = mapOf(
            "a" to track("a", "Loved"),
            "b" to track("b", "Unknown"),
            "c" to track("c", "Loved"),
        )
        val events = listOf(
            event("a", 60_000L), event("b", 60_000L),
            event("c", 60_000L), event("c", 70_000L), event("c", 80_000L),
        )
        val ranked = TopDailyRanker.rank(events, tracks, now, 10).map { it.id }
        assertEquals("c", ranked.first())
        assertTrue(ranked.indexOf("a") < ranked.indexOf("b"))
    }

    @Test
    fun `events with no known track are dropped`() {
        assertEquals(emptyList<Track>(), TopDailyRanker.rank(listOf(event("gone", 0L)), emptyMap(), now, 10))
    }

    @Test
    fun `limit is respected`() {
        val tracks = (1..5).associate { "t$it" to track("t$it", "A") }
        val events = (1..5).map { event("t$it", it * 1_000L) }
        assertEquals(3, TopDailyRanker.rank(events, tracks, now, 3).size)
    }
}
