package com.hakai.music.core.network

import com.hakai.music.core.error.AppError
import com.hakai.music.core.error.AppException
import com.hakai.music.core.util.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Stops hammering a source that is clearly down.
 *
 * After [failureThreshold] consecutive transient failures the breaker opens for [openDurationMs] and
 * calls fail immediately, which turns a stuck screen into an error state the user can act on.
 */
class CircuitBreaker(
    private val clock: Clock,
    private val failureThreshold: Int = 4,
    private val openDurationMs: Long = 30_000L,
) {

    private val lock = Mutex()
    private var consecutiveFailures = 0
    private var openedUntilMs = 0L

    suspend fun <T> guard(block: suspend () -> T): T {
        lock.withLock {
            if (clock.nowMillis() < openedUntilMs) throw AppException(AppError.ResolverBroken)
        }
        return try {
            block().also { recordSuccess() }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (throwable: Throwable) {
            recordFailure(throwable)
            throw throwable
        }
    }

    private suspend fun recordSuccess() = lock.withLock {
        consecutiveFailures = 0
        openedUntilMs = 0L
    }

    private suspend fun recordFailure(throwable: Throwable) {
        val error = (throwable as? AppException)?.error
        if (error != null && !error.isTransient()) return
        lock.withLock {
            consecutiveFailures += 1
            if (consecutiveFailures >= failureThreshold) {
                openedUntilMs = clock.nowMillis() + openDurationMs
                consecutiveFailures = 0
            }
        }
    }
}
