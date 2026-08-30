package com.hakai.music.core.network

import com.hakai.music.core.error.AppError
import com.hakai.music.core.error.AppException
import com.hakai.music.core.util.Clock
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class CircuitBreakerTest {

    private class FakeClock(var now: Long = 0L) : Clock {
        override fun nowMillis(): Long = now
        override fun elapsedRealtimeMillis(): Long = now
    }

    @Test
    fun `opens after repeated transient failures and then short circuits`() = runTest {
        val clock = FakeClock()
        val breaker = CircuitBreaker(clock, failureThreshold = 2, openDurationMs = 1_000L)

        var calls = 0
        suspend fun failing(): Nothing = breaker.guard {
            calls += 1
            throw AppException(AppError.Timeout)
        }

        runCatching { failing() }
        runCatching { failing() }
        assertEquals(2, calls)

        val error = runCatching { failing() }.exceptionOrNull()
        assertEquals(2, calls) // the third call never reached the block
        assertEquals(AppError.ResolverBroken, (error as AppException).error)
    }

    @Test
    fun `closes again once the open window elapses`() = runTest {
        val clock = FakeClock()
        val breaker = CircuitBreaker(clock, failureThreshold = 1, openDurationMs = 1_000L)

        runCatching { breaker.guard { throw AppException(AppError.Timeout) } }
        clock.now = 1_001L

        val value = breaker.guard { "ok" }
        assertEquals("ok", value)
    }

    @Test
    fun `permanent failures do not trip the breaker`() = runTest {
        val clock = FakeClock()
        val breaker = CircuitBreaker(clock, failureThreshold = 2, openDurationMs = 1_000L)

        repeat(5) {
            runCatching { breaker.guard { throw AppException(AppError.NotFound) } }
        }

        assertEquals("ok", breaker.guard { "ok" })
    }
}
