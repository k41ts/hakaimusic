package com.hakai.music.domain

import com.hakai.music.domain.model.Track
import com.hakai.music.domain.model.TrackSource
import com.hakai.music.domain.recommendation.Romanizer
import com.hakai.music.domain.recommendation.TrackMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RomanizerTest {

    @Test
    fun `hiragana reads as romaji`() {
        assertTrue("tabun" in Romanizer.romanize("たぶん"))
    }

    @Test
    fun `katakana reads the same as its hiragana`() {
        assertEquals(Romanizer.romanize("アイドル"), Romanizer.romanize("あいどる"))
    }

    @Test
    fun `a small y kana is one sound, not two`() {
        assertTrue("kyou" in Romanizer.romanize("きょう"))
        assertFalse(Romanizer.romanize("きょう").any { it.startsWith("kiyo") })
    }

    @Test
    fun `the sokuon doubles the consonant after it`() {
        assertTrue("motto" in Romanizer.romanize("もっと"))
    }

    @Test
    fun `the object particle is offered both ways uploads spell it`() {
        val readings = Romanizer.romanize("をどる")
        assertTrue("wodoru" in readings)
        assertTrue("odoru" in readings)
    }

    @Test
    fun `a long vowel mark is offered both lengthened and dropped`() {
        val readings = Romanizer.romanize("ラーメン")
        assertTrue("raamen" in readings)
        assertTrue("ramen" in readings)
    }

    @Test
    fun `hangul reads by revised romanization`() {
        assertTrue("hangug" in Romanizer.romanize("한국") || "hanguk" in Romanizer.romanize("한국"))
        assertTrue("sarang" in Romanizer.romanize("사랑"))
    }

    @Test
    fun `cyrillic reads to latin`() {
        assertTrue("moskva" in Romanizer.romanize("Москва").map { it.lowercase() })
    }

    @Test
    fun `latin text has nothing to romanise`() {
        assertTrue(Romanizer.romanize("Tracing That Dream").isEmpty())
        assertTrue(Romanizer.romanize("").isEmpty())
    }

    /**
     * The whole point of the restriction. A kanji reading is not derivable, and answering pinyin
     * for a Japanese title would merge songs that are not the same.
     */
    @Test
    fun `a title containing kanji is refused rather than half read`() {
        assertTrue(Romanizer.romanize("群青").isEmpty())
        assertTrue(Romanizer.romanize("あの夢をなぞって").isEmpty())
    }

    @Test
    fun `a script this cannot read is refused`() {
        assertTrue(Romanizer.romanize("مرحبا").isEmpty())
        assertTrue(Romanizer.romanize("สวัสดี").isEmpty())
    }

    @Test
    fun `punctuation and latin around kana do not disqualify a title`() {
        assertTrue(Romanizer.romanize("YOASOBI「たぶん」").any { it.contains("tabun") })
    }

    // --- how this lands in track identity -----------------------------------------------------

    @Test
    fun `a kana title and its romaji upload are the same song`() {
        val kana = identity("YOASOBI「たぶん」")
        val romaji = identity("YOASOBI - Tabun (Official Audio)")
        assertTrue(kana.isSameTrackAs(romaji, durationsMatch = false))
    }

    @Test
    fun `the published title still carries the identity, not the reading`() {
        val kana = identity("YOASOBI「たぶん」")
        assertEquals("yoasobi::たぶん", kana.normalizedTrackId)
        assertTrue("yoasobi::tabun" in kana.aliasTrackIds)
    }

    @Test
    fun `a kanji title stays separate from its romaji upload`() {
        val kanji = identity("YOASOBI「群青」")
        val romaji = identity("YOASOBI - Gunjou")
        assertFalse(kanji.isSameTrackAs(romaji, durationsMatch = true))
    }

    /** Two different songs by one artist must not meet just because a reading was invented. */
    @Test
    fun `different kanji songs by the same artist do not collapse`() {
        val one = identity("YOASOBI「群青」")
        val other = identity("YOASOBI「怪物」")
        assertFalse(one.isSameTrackAs(other, durationsMatch = true))
    }

    @Test
    fun `a live take does not merge into the studio version through its reading`() {
        val studio = identity("YOASOBI「たぶん」")
        val live = identity("YOASOBI - Tabun (Live)")
        assertFalse(studio.isSameTrackAs(live, durationsMatch = true))
    }

    private fun identity(title: String) = TrackMetadata.of(
        Track(
            id = title.hashCode().toString(),
            title = title,
            artist = "YOASOBI and Echoes",
            channelId = "UCchannel",
            thumbnailUrl = null,
            durationMs = 200_000L,
            source = TrackSource.YOUTUBE,
            addedAt = null,
        ),
    )
}
