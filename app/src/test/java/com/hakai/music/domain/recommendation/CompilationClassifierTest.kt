package com.hakai.music.domain.recommendation

import com.hakai.music.domain.model.Track
import com.hakai.music.domain.model.TrackSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class CompilationClassifierTest {

    private fun track(title: String, minutes: Long, artist: String = "Someone") = Track(
        id = title.hashCode().toString(),
        title = title,
        artist = artist,
        channelId = null,
        thumbnailUrl = null,
        durationMs = minutes * 60_000,
        source = TrackSource.YOUTUBE,
        addedAt = null,
    )

    private fun typeOf(title: String, minutes: Long) = ContentClassifier.classify(track(title, minutes)).type

    @Test
    fun `playlist and top-N uploads are compilations, not songs`() {
        assertEquals(ContentType.COMPILATION, typeOf("Top 50 Hits Music Spotify 2026 || Best Trending Songs", 115))
        assertEquals(ContentType.COMPILATION, typeOf("TULUS FULL ALBUM (Official Audio)", 45))
        assertEquals(ContentType.COMPILATION, typeOf("Kumpulan Lagu Tulus Terbaik", 60))
        assertEquals(ContentType.COMPILATION, typeOf("Best 100 English Songs | TikTok Viral 2026", 0))
        assertEquals(false, ContentType.COMPILATION.isMusic)
    }

    @Test
    fun `an untitled hour-long upload is a compilation`() {
        assertEquals(ContentType.COMPILATION, typeOf("Weekend Vibes", 95))
    }

    @Test
    fun `songs and concerts are left alone`() {
        assertEquals(ContentType.MUSIC_VIDEO, typeOf("Foo Fighters - Best of You (Official Music Video)", 4))
        assertEquals(ContentType.LIVE, typeOf("Coldplay - Live in Buenos Aires (Full Concert)", 110))
        assertNotEquals(ContentType.COMPILATION, typeOf("TULUS - Teh Hijau (Official Music Video)", 4))
    }
}
