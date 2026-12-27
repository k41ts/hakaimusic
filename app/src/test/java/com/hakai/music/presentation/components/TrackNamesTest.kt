package com.hakai.music.presentation.components

import com.hakai.music.domain.model.Track
import com.hakai.music.domain.model.TrackSource
import org.junit.Assert.assertEquals
import org.junit.Test

class TrackNamesTest {

    @Test
    fun `an Artist - Title upload keeps its order`() {
        assertEquals(TrackNames("Teh Hijau", "TULUS"), displayNames("Teh Hijau", "TULUS", "Tulus"))
    }

    @Test
    fun `a Title - Artist upload is turned round when the title side names the uploader`() {
        assertEquals(
            TrackNames("Andai Aku Bisa", "Tulus, Erwin Gutawa Orchestra"),
            displayNames("Tulus, Erwin Gutawa Orchestra", "Andai Aku Bisa", "Erwin Gutawa Productions"),
        )
    }

    @Test
    fun `channel boilerplate alone does not swap`() {
        assertEquals(TrackNames("Music Box", "Someone"), displayNames("Music Box", "Someone", "Some Official Music"))
    }

    @Test
    fun `no parsed artist falls back to the uploader`() {
        assertEquals(TrackNames("Untitled", "Uploader"), displayNames("Untitled", null, "Uploader"))
    }

    @Test
    fun `a version keeps the upload's own title`() {
        fun names(title: String, uploader: String, art: String? = null) = stageNames(
            Track(
                id = title,
                title = title,
                artist = uploader,
                channelId = null,
                thumbnailUrl = art,
                durationMs = null,
                source = TrackSource.YOUTUBE,
                addedAt = null,
            ),
        )

        val upload = "right now - one direction | speed up [ tiktok version ]"
        assertEquals(TrackNames(upload, "demondrknes"), names(upload, "demondrknes"))
        assertEquals(
            TrackNames("Right Now (Na Na Na) (Sped Up)", "Akon"),
            names("Right Now (Na Na Na) (Sped Up)", "Akon", "https://lh3.googleusercontent.com/x"),
        )
        assertEquals(TrackNames("Teh Hijau", "TULUS"), names("TULUS - Teh Hijau (Official Music Video)", "Tulus"))
    }
}
