package com.hakai.music.playback

import com.hakai.music.playback.loudness.TrackLoudness
import kotlin.math.abs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackLoudnessTest {

    @After
    fun tearDown() = TrackLoudness.clear()

    @Test
    fun `a track at the reference level plays untouched`() {
        assertEquals(1f, TrackLoudness.gain(0.0), TOLERANCE)
    }

    @Test
    fun `a louder upload is attenuated by the amount it is louder`() {
        // 6 dB above the reference is a little over half the amplitude.
        assertTrue(abs(TrackLoudness.gain(6.0) - 0.501f) < 0.01f)
        assertTrue(TrackLoudness.gain(12.0) < TrackLoudness.gain(6.0))
    }

    @Test
    fun `a quieter upload is left alone rather than amplified`() {
        assertEquals(TrackLoudness.MAX_GAIN, TrackLoudness.gain(-3.0), TOLERANCE)
        assertEquals(TrackLoudness.MAX_GAIN, TrackLoudness.gain(-40.0), TOLERANCE)
    }

    @Test
    fun `an absurd measurement cannot mute a track`() {
        assertEquals(TrackLoudness.MIN_GAIN, TrackLoudness.gain(120.0), TOLERANCE)
    }

    @Test
    fun `a missing or unusable measurement means full level`() {
        assertEquals(TrackLoudness.MAX_GAIN, TrackLoudness.gain(null), TOLERANCE)
        assertEquals(TrackLoudness.MAX_GAIN, TrackLoudness.gain(Double.NaN), TOLERANCE)
        assertEquals(TrackLoudness.MAX_GAIN, TrackLoudness.gain(Double.POSITIVE_INFINITY), TOLERANCE)
    }

    @Test
    fun `an unmeasured track plays at full level`() {
        assertEquals(TrackLoudness.MAX_GAIN, TrackLoudness.gainFor("never-seen"), TOLERANCE)
        assertEquals(TrackLoudness.MAX_GAIN, TrackLoudness.gainFor(null), TOLERANCE)
    }

    @Test
    fun `a recorded measurement is what the player is given`() {
        TrackLoudness.record("abc", 6.0)
        assertEquals(TrackLoudness.gain(6.0), TrackLoudness.gainFor("abc"), TOLERANCE)
    }

    @Test
    fun `an unusable measurement is not recorded over a good one`() {
        TrackLoudness.record("abc", 6.0)
        TrackLoudness.record("abc", Double.NaN)
        assertEquals(TrackLoudness.gain(6.0), TrackLoudness.gainFor("abc"), TOLERANCE)
    }

    private companion object {
        const val TOLERANCE = 0.0001f
    }
}
