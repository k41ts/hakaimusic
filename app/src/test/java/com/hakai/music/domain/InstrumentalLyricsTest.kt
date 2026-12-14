package com.hakai.music.domain

import com.hakai.music.domain.lyrics.Instrumental
import com.hakai.music.domain.lyrics.LyricsCandidate
import com.hakai.music.domain.lyrics.LyricsMatcher
import com.hakai.music.domain.lyrics.LyricsQuery
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InstrumentalLyricsTest {

    @Test
    fun `piano covers and karaoke are instrumentals`() {
        assertTrue(Instrumental.looksInstrumental("Someone Like You - Piano Cover", "Rousseau"))
        assertTrue(Instrumental.looksInstrumental("Someone Like You (Piano Version)", "Adele"))
        assertTrue(Instrumental.looksInstrumental("Lemon 【Piano】", "Animenz"))
        assertTrue(Instrumental.looksInstrumental("Hati-Hati di Jalan (Karaoke)", "Tulus"))
        assertTrue(Instrumental.looksInstrumental("Interstellar Main Theme", "Patrik Pietschmann Piano"))
        assertTrue(Instrumental.looksInstrumental("Pretender (Instrumental)", "Official HIGE DANdism"))
    }

    @Test
    fun `songs that only mention an instrument still have words`() {
        assertFalse(Instrumental.looksInstrumental("Piano Man", "Billy Joel"))
        assertFalse(Instrumental.looksInstrumental("While My Guitar Gently Weeps", "The Beatles"))
        assertFalse(Instrumental.looksInstrumental("Hati-Hati di Jalan", "Tulus"))
    }

    private val query = LyricsQuery("id", "Someone Like You", "Adele", 285_000L)

    private fun sheet(instrumental: Boolean = false, artist: String = "Adele") = LyricsCandidate(
        source = "test",
        title = "Someone Like You",
        artist = artist,
        album = null,
        durationMs = 285_000L,
        plain = if (instrumental) null else "I heard that you're settled down",
        synced = null,
        instrumental = instrumental,
    )

    @Test
    fun `a provider's instrumental record for this recording means no lyrics`() {
        assertNull(LyricsMatcher.best(query, listOf(sheet(), sheet(instrumental = true))))
    }

    @Test
    fun `an instrumental record for another artist does not hide the song`() {
        val other = sheet(instrumental = true, artist = "Piano Guys").copy(durationMs = 200_000L)
        assertNotNull(LyricsMatcher.best(query, listOf(sheet(), other)))
    }
}
