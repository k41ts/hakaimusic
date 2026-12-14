package com.hakai.music.presentation.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.annotation.StringRes
import com.hakai.music.R
import kotlinx.serialization.Serializable

@Serializable
data object HomeRoute

@Serializable
data object SearchRoute

@Serializable
data class SearchResultsRoute(val query: String, val filter: String)

@Serializable
data object LibraryRoute

@Serializable
data object DownloadsRoute

@Serializable
data object SettingsRoute

@Serializable
data object QueueRoute

@Serializable
data object WrappedRoute

@Serializable
data object NowPlayingRoute

@Serializable
data class PlaylistRoute(val playlistId: String, val isLocal: Boolean)

@Serializable
data class ChannelRoute(val channelId: String)

@Serializable
data class MoodRoute(val params: String, val title: String)

/** The five destinations reachable from the floating bottom bar. */
enum class TopLevelDestination(
    val route: Any,
    val icon: ImageVector,
    @param:StringRes val labelRes: Int,
) {
    HOME(HomeRoute, Icons.Outlined.Home, R.string.nav_home),
    SEARCH(SearchRoute, Icons.Outlined.Search, R.string.nav_search),
    LIBRARY(LibraryRoute, Icons.Outlined.LibraryMusic, R.string.nav_library),
    DOWNLOADS(DownloadsRoute, Icons.Outlined.Download, R.string.nav_downloads),
    SETTINGS(SettingsRoute, Icons.Outlined.Settings, R.string.nav_settings),
}
