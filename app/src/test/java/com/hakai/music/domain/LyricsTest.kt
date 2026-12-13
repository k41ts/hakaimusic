package com.hakai.music.domain

import com.hakai.music.domain.lyrics.LrcParser
import com.hakai.music.domain.lyrics.LyricsCandidate
import com.hakai.music.domain.lyrics.LyricsMatcher
import com.hakai.music.domain.lyrics.LyricsQuery
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsTest {

    // --- LRC parsing ---------------------------------------------------------------------------

    @Test
    fun `a timestamp becomes a start in milliseconds`() {
        val lines = LrcParser.parse("[00:12.34]First line")
        assertEquals(1, lines.size)
        assertEquals(12_340L, lines.first().startMs)
        assertEquals("First line", lines.first().text)
    }

    @Test
    fun `the fraction is read at the width it is written`() {
        assertEquals(12_300L, LrcParser.parse("[00:12.3]x").first().startMs)
        assertEquals(12_340L, LrcParser.parse("[00:12.34]x").first().startMs)
        assertEquals(12_345L, LrcParser.parse("[00:12.345]x").first().startMs)
        assertEquals(12_000L, LrcParser.parse("[00:12]x").first().startMs)
    }

    @Test
    fun `minutes past an hour still count`() {
        assertEquals(3_723_000L, LrcParser.parse("[62:03.00]x").first().startMs)
    }

    @Test
    fun `a line repeated at several times becomes several lines`() {
        val lines = LrcParser.parse("[00:20.00][01:04.00]A line that repeats")
        assertEquals(2, lines.size)
        assertEquals(listOf(20_000L, 64_000L), lines.map { it.startMs })
        assertTrue(lines.all { it.text == "A line that repeats" })
    }

    @Test
    fun `metadata tags are not lyrics`() {
        val lines = LrcParser.parse(
            """
            [ar:YOASOBI]
            [ti:Tabun]
            [00:12.00]Real line
            """.trimIndent(),
        )
        assertEquals(listOf("Real line"), lines.map { it.text })
    }

    @Test
    fun `an offset shifts every timestamp`() {
        val lines = LrcParser.parse("[offset:500]\n[00:12.00]Line")
        assertEquals(11_500L, lines.first().startMs)
    }

    @Test
    fun `an offset can never push a line before the song starts`() {
        val lines = LrcParser.parse("[offset:5000]\n[00:01.00]Line")
        assertEquals(0L, lines.first().startMs)
    }

    @Test
    fun `brackets inside the words are part of the line`() {
        val lines = LrcParser.parse("[00:12.00]Chorus [x2]")
        assertEquals("Chorus [x2]", lines.first().text)
    }

    @Test
    fun `lines come back in time order whatever order they were written in`() {
        val lines = LrcParser.parse("[01:00.00]Second\n[00:10.00]First")
        assertEquals(listOf("First", "Second"), lines.map { it.text })
    }

    @Test
    fun `an untimed sheet parses as nothing timed`() {
        assertTrue(LrcParser.parse("Just some words\nAnd more").isEmpty())
    }

    @Test
    fun `plain lyrics keep their lines and drop the blanks`() {
        val lines = LrcParser.parsePlain("One\n\n  Two  \n")
        assertEquals(listOf("One", "Two"), lines.map { it.text })
        assertTrue(lines.all { it.startMs == null })
    }

    // --- choosing the right sheet --------------------------------------------------------------

    @Test
    fun `the matching sheet is chosen`() {
        val lyrics = LyricsMatcher.best(query(), listOf(good()))
        assertNotNull(lyrics)
        assertTrue(lyrics!!.synced)
        assertEquals("LRCLIB", lyrics.source)
    }

    @Test
    fun `synced is preferred over plain for the same song`() {
        val plain = good().copy(synced = null, plain = "Words\nMore words")
        val lyrics = LyricsMatcher.best(query(), listOf(plain, good()))
        assertTrue(lyrics!!.synced)
    }

    @Test
    fun `plain is still offered when nothing synced exists`() {
        val plain = good().copy(synced = null, plain = "Words\nMore words")
        val lyrics = LyricsMatcher.best(query(), listOf(plain))
        assertNotNull(lyrics)
        assertFalse(lyrics!!.synced)
    }

    @Test
    fun `a sheet for a much longer recording is not this song`() {
        val wrong = good().copy(durationMs = 400_000L)
        assertNull(LyricsMatcher.best(query(), listOf(wrong)))
    }

    @Test
    fun `a truncated sheet is rejected rather than shown stalling`() {
        val stub = good().copy(synced = "[00:05.00]Only the first verse\n[00:20.00]And that is all")
        assertNull(LyricsMatcher.best(query(), listOf(stub)))
    }

    @Test
    fun `a different song with the same duration is not matched`() {
        val other = good().copy(title = "Something Else", artist = "Another Band")
        assertNull(LyricsMatcher.best(query(), listOf(other)))
    }

    @Test
    fun `decoration in the title does not stop a match`() {
        val decorated = good().copy(title = "Tabun (Single Version)")
        assertNotNull(LyricsMatcher.best(query(), listOf(decorated)))
    }

    @Test
    fun `one credit in common is enough`() {
        val extraCredit = good().copy(artist = "YOASOBI feat. Someone Else")
        assertNotNull(LyricsMatcher.best(query(), listOf(extraCredit)))
    }

    @Test
    fun `a sheet that is mostly shouting is not lyrics`() {
        val shouting = good().copy(
            synced = (0..9).joinToString("\n") { "[00:%02d.00]AAAAAH".format(it * 20) },
        )
        assertNull(LyricsMatcher.best(query(), listOf(shouting)))
    }

    @Test
    fun `an instrumental with no text at all is not offered`() {
        val nothing = good().copy(synced = null, plain = null)
        assertNull(LyricsMatcher.best(query(), listOf(nothing)))
    }

    @Test
    fun `nothing offered means no lyrics, not a wrong guess`() {
        assertNull(LyricsMatcher.best(query(), emptyList()))
    }

    // --- following the song --------------------------------------------------------------------

    @Test
    fun `the highlighted line is the last one whose time has passed`() {
        val lyrics = LyricsMatcher.best(query(), listOf(good()))!!
        assertNull(lyrics.lineIndexAt(0L))
        assertEquals(0, lyrics.lineIndexAt(15_000L))
        assertEquals(1, lyrics.lineIndexAt(65_000L))
        assertEquals(2, lyrics.lineIndexAt(999_000L))
    }

    @Test
    fun `an unsynced sheet has no line to highlight`() {
        val plain = good().copy(synced = null, plain = "Words\nMore words")
        val lyrics = LyricsMatcher.best(query(), listOf(plain))!!
        assertNull(lyrics.lineIndexAt(30_000L))
    }

    private fun query() = LyricsQuery(
        trackId = "abc",
        title = "Tabun",
        artist = "YOASOBI",
        durationMs = 200_000L,
    )

    private fun good() = LyricsCandidate(
        source = "LRCLIB",
        title = "Tabun",
        artist = "YOASOBI",
        album = "The Book",
        durationMs = 201_000L,
        plain = null,
        synced = "[00:12.00]First line\n[01:00.00]Second line\n[03:10.00]Last line",
    )
}
