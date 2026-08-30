package com.hakai.music.core.network

import com.hakai.music.core.error.AppError
import com.hakai.music.core.error.AppException
import java.io.IOException
import kotlin.random.Random
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RetryPolicyTest {

    private val policy = RetryPolicy(maxAttempts = 3, baseDelayMs = 100L, maxDelayMs = 1_000L)

    @Test
    fun `backoff grows and stays within the jitter window`() {
        val first = policy.delayForAttempt(1, Random(1))
        val second = policy.delayForAttempt(2, Random(1))
        assertTrue(first in 50L..100L)
        assertTrue(second in 100L..200L)
    }

    @Test
    fun `backoff is capped`() {
        val late = policy.delayForAttempt(20, Random(7))
        assertTrue(late <= 1_000L)
    }

    @Test
    fun `transient classification matches the retry rules`() {
        assertTrue(AppError.Timeout.isTransient())
        assertTrue(AppError.RateLimited.isTransient())
        assertTrue(AppError.NetworkUnavailable.isTransient())
        assertTrue(AppError.ResolverBroken.isTransient())
        assertFalse(AppError.NotFound.isTransient())
        assertFalse(AppError.AgeRestricted.isTransient())
        assertFalse(AppError.GeoRestricted.isTransient())
    }

    @Test
    fun `retries a transient failure and then succeeds`() = runTest {
        var attempts = 0
        val result = retrying(policy) {
            attempts += 1
            if (attempts < 3) throw IOException("reset") else "done"
        }
        assertEquals("done", result)
        assertEquals(3, attempts)
    }

    @Test
    fun `does not retry a permanent failure`() = runTest {
        var attempts = 0
        val error = runCatching {
            retrying(policy) {
                attempts += 1
                throw AppException(AppError.NotFound)
            }
        }.exceptionOrNull()
        assertEquals(1, attempts)
        assertEquals(AppError.NotFound, (error as AppException).error)
    }

    @Test
    fun `gives up after the attempt budget`() = runTest {
        var attempts = 0
        runCatching {
            retrying(policy) {
                attempts += 1
                throw AppException(AppError.Timeout)
            }
        }
        assertEquals(3, attempts)
    }
}
