package com.hakai.music.core.error

import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeoutException

/** Maps low-level failures onto the user-facing error model. */
fun Throwable.toAppError(): AppError = when (this) {
    is AppException -> error
    is UnknownHostException -> AppError.NetworkUnavailable
    is SocketTimeoutException, is TimeoutException -> AppError.Timeout
    is IOException -> AppError.NetworkUnavailable
    else -> AppError.Unknown(this)
}

/** Maps an HTTP status onto the error model. Returns null when the status is not an error. */
fun appErrorForHttpStatus(code: Int): AppError? = when {
    code in 200..299 -> null
    code == 404 -> AppError.NotFound
    code == 429 -> AppError.RateLimited
    code in 500..599 -> AppError.ResolverBroken
    else -> AppError.Unknown(IllegalStateException("HTTP $code"))
}
