package com.hakai.music.domain

import com.hakai.music.domain.model.ListeningEvent
import com.hakai.music.domain.model.ListeningRecord
import com.hakai.music.domain.model.Track
import com.hakai.music.domain.model.TrackSource
import com.hakai.music.domain.wrapped.Wrapped
import com.hakai.music.domain.wrapped.WrappedPeriod
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WrappedTest {

    private val zone = ZoneId.of("Asia/Jakarta")

    /** Wednesday 10 June 2026, 20:00. */
    private val now = at(2026, 6, 10, 20)

    private fun at(y: Int, m: Int, d: Int, h: Int, min: Int = 0): Long =
        LocalDateTime.of(y, m, d, h, min).atZone(zone).toInstant().toEpochMilli()

    private fun track(id: String, title: String, artist: String) =
        Track(id, title, artist, null, null, 200_000, TrackSource.YOUTUBE, null)

    private fun play(track: Track, startedAt: Long, ms: Long = 200_000) =
        ListeningRecord(ListeningEvent(track.id, startedAt, ms, ms >= 200_000), track)

    private val tabun = track("a", "Tabun", "YOASOBI")
    private val tabunLyrics = track("b", "YOASOBI - Tabun (Lyrics)", "Lyric Channel")
    private val idol = track("c", "Idol", "YOASOBI")
    private val gajah = track("d", "Gajah", "Tulus")
    private val monokrom = track("e", "Monokrom", "Tulus, Sal Priadi")

    @Test
    fun `weeks start on Monday and months on the first`() {
        val week = Wrapped.rangeOf(WrappedPeriod.WEEK, now, zone = zone)
        assertEquals(LocalDate.of(2026, 6, 8), week.firstDay)
        assertEquals(at(2026, 6, 15, 0), week.end)
        val lastMonth = Wrapped.rangeOf(WrappedPeriod.MONTH, now, offset = -1, zone = zone)
        assertEquals(LocalDate.of(2026, 5, 1), lastMonth.firstDay)
        assertEquals(at(2026, 6, 1, 0), lastMonth.end)
    }

    @Test
    fun `counts minutes, plays and ranks songs and artists`() {
        val log = listOf(
            play(tabun, at(2026, 6, 8, 22)),
            play(tabunLyrics, at(2026, 6, 9, 22)),
            play(idol, at(2026, 6, 9, 23)),
            play(gajah, at(2026, 6, 10, 9)),
            play(monokrom, at(2026, 6, 10, 10)),
            play(gajah, at(2026, 6, 10, 11), ms = 10_000), // a skip
        )
        val stats = Wrapped.of(log, WrappedPeriod.WEEK, now, zone = zone)
        assertEquals(5, stats.plays)
        assertEquals(4, stats.songs)
        assertEquals("Tabun", stats.topSongs.first().track.title)
        assertEquals(2, stats.topSongs.first().plays)
        assertEquals(listOf("YOASOBI", "Tulus"), stats.topArtists.map { it.name })
        assertEquals(22, stats.peakHour)
        assertEquals(3, stats.streak)
        assertNull("no history before this week", stats.newArtists)
        assertNull(stats.previousMinutes)
    }

    @Test
    fun `new artists and the previous week need earlier history`() {
        val log = listOf(
            play(gajah, at(2026, 6, 2, 9)),
            play(gajah, at(2026, 6, 9, 9)),
            play(idol, at(2026, 6, 9, 10)),
        )
        val stats = Wrapped.of(log, WrappedPeriod.WEEK, now, zone = zone)
        assertEquals(listOf("YOASOBI"), stats.newArtists)
        assertEquals(200_000 / 60_000.0, stats.previousMinutes!!, 0.001)
    }

    @Test
    fun `an empty range is empty`() {
        val stats = Wrapped.of(emptyList(), WrappedPeriod.DAY, now, zone = zone)
        assertEquals(0, stats.plays)
        assertNull(stats.peakHour)
        assertEquals(0, stats.streak)
        assertNull(stats.biggestDay)
    }

    @Test
    fun `keeps artists from one lyrics channel apart and joins an artist across channels`() {
        val lyrics = "UCaaaaaaaaaaaaaaaaaaaaaa"
        val jojiOwn = "UCbbbbbbbbbbbbbbbbbbbbbb"
        fun upload(id: String, title: String, channel: String, channelId: String) =
            Track(id, title, channel, channelId, null, 200_000, TrackSource.YOUTUBE, null)
        val day = at(2026, 6, 10, 9)
        val stats = Wrapped.of(
            listOf(
                play(upload("w", "Alan Walker - Faded (Lyrics)", "7clouds", lyrics), day, 240_000),
                play(upload("m", "Marshmello - Alone (Lyrics)", "7clouds", lyrics), day + 1, 220_000),
                play(upload("j1", "Glimpse of Us", "Joji", jojiOwn), day + 2, 200_000),
                play(upload("j2", "Joji - Slow Dancing in the Dark (Lyrics)", "7clouds", lyrics), day + 3, 200_000),
            ),
            WrappedPeriod.DAY, now, zone = zone,
        )
        assertEquals(
            listOf("Joji" to 2, "Alan Walker" to 1, "Marshmello" to 1),
            stats.topArtists.map { it.name to it.plays },
        )
        assertEquals(3, stats.artists)
    }
}
