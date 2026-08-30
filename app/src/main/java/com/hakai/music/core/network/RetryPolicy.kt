package com.hakai.music.core.network

import com.hakai.music.core.error.AppError
import com.hakai.music.core.error.AppException
import com.hakai.music.core.error.toAppError
import java.io.IOException
import kotlin.math.pow
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * Exponential backoff with jitter. Jitter matters more than the backoff curve here: without it a
 * network blip makes every queued request retry in lockstep and rebuild the same spike.
 */
data class RetryPolicy(
    val maxAttempts: Int = 3,
    val baseDelayMs: Long = 400L,
    val maxDelayMs: Long = 5_000L,
) {
    fun delayForAttempt(attempt: Int, random: Random = Random.Default): Long {
        val exponential = baseDelayMs * 2.0.pow(attempt - 1)
        val capped = exponential.coerceAtMost(maxDelayMs.toDouble())
        return (capped * (0.5 + random.nextDouble() * 0.5)).toLong()
    }
}

/**
 * Only failures that a second attempt could plausibly fix are retried. A 403, a 404 or an invalid
 * id will fail identically forever, and retrying them only slows the error down.
 */
fun AppError.isTransient(): Boolean = when (this) {
    AppError.NetworkUnavailable,
    AppError.Timeout,
    AppError.RateLimited,
    AppError.ResolverBroken,
    -> true

    else -> false
}

suspend fun <T> retrying(
    policy: RetryPolicy = RetryPolicy(),
    block: suspend () -> T,
): T {
    var lastError: AppError? = null
    repeat(policy.maxAttempts) { index ->
        val attempt = index + 1
        try {
            return block()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (throwable: Throwable) {
            if (throwable !is IOException && throwable !is AppException) throw throwable
            val error = throwable.toAppError()
            if (!error.isTransient() || attempt == policy.maxAttempts) throw AppException(error)
            lastError = error
            delay(policy.delayForAttempt(attempt))
        }
    }
    throw AppException(lastError ?: AppError.ResolverBroken)
}
