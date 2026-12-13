package com.hakai.music.presentation.components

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
}
