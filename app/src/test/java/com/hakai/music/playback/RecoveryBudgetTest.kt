package com.hakai.music.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecoveryBudgetTest {

    @Test
    fun `a song may recover again only after it got further`() {
        val budget = RecoveryBudget()

        assertTrue(budget.allow("a", 45_000))
        assertFalse(budget.allow("a", 45_000))
        assertFalse(budget.allow("a", 47_000))
        assertTrue(budget.allow("a", 90_000))
        assertTrue(budget.allow("b", 90_000))
        assertFalse(budget.allow(null, 0))
    }
}
