package com.hakai.music.core.error

sealed interface AppError {
    data object NetworkUnavailable : AppError
    data object Timeout : AppError
    data object NotFound : AppError
    data object RateLimited : AppError
    data object GeoRestricted : AppError
    data object AgeRestricted : AppError
    data object PlaybackUnavailable : AppError
    data object ResolverBroken : AppError
    data object DownloadUnavailable : AppError
    data object InsufficientStorage : AppError
    data class Unknown(val cause: Throwable) : AppError
}

/** Thrown across layer boundaries so coroutine cancellation semantics stay intact. */
class AppException(val error: AppError) : Exception(error.toString(), (error as? AppError.Unknown)?.cause)
