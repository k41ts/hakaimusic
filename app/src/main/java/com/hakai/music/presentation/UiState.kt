package com.hakai.music.presentation

import androidx.annotation.StringRes
import com.hakai.music.R
import com.hakai.music.core.error.AppError

/** The five states every screen in the app must be able to show, per the product spec. */
sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data object Empty : UiState<Nothing>
    data object Offline : UiState<Nothing>
    data class Failed(val error: AppError) : UiState<Nothing>
    data class Content<T>(val value: T) : UiState<T>
}

@get:StringRes
val AppError.messageRes: Int
    get() = when (this) {
        AppError.NetworkUnavailable -> R.string.error_network_unavailable
        AppError.Timeout -> R.string.error_timeout
        AppError.NotFound -> R.string.error_not_found
        AppError.RateLimited -> R.string.error_rate_limited
        AppError.GeoRestricted -> R.string.error_geo_restricted
        AppError.AgeRestricted -> R.string.error_age_restricted
        AppError.PlaybackUnavailable -> R.string.error_playback_unavailable
        AppError.ResolverBroken -> R.string.error_resolver_broken
        AppError.DownloadUnavailable -> R.string.error_download_unavailable
        AppError.InsufficientStorage -> R.string.error_insufficient_storage
        is AppError.Unknown -> R.string.error_unknown
    }
