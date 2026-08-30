package com.hakai.music.core.util

import org.junit.Assert.assertEquals
import org.junit.Test

class DurationsTest {

    @Test
    fun `formats minutes and seconds`() {
        assertEquals("3:33", formatDuration(213_000L))
        assertEquals("0:05", formatDuration(5_000L))
    }

    @Test
    fun `formats hours once past an hour`() {
        assertEquals("1:02:03", formatDuration(3_723_000L))
    }

    @Test
    fun `a non positive duration reads as zero`() {
        assertEquals("0:00", formatDuration(0L))
        assertEquals("0:00", formatDuration(-1L))
    }

    @Test
    fun `remaining time never goes negative`() {
        assertEquals("-0:30", formatRemaining(positionMs = 30_000L, durationMs = 60_000L))
        assertEquals("0:00", formatRemaining(positionMs = 90_000L, durationMs = 60_000L))
    }
}
