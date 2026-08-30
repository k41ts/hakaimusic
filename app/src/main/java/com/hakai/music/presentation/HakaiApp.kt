package com.hakai.music.presentation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.hakai.music.core.util.DeepLink
import com.hakai.music.domain.model.SearchFilter
import com.hakai.music.presentation.components.HakaiBottomBar
import com.hakai.music.presentation.components.MiniPlayer
import com.hakai.music.presentation.navigation.ChannelRoute
import com.hakai.music.presentation.navigation.DownloadsRoute
import com.hakai.music.presentation.navigation.HomeRoute
import com.hakai.music.presentation.navigation.LibraryRoute
import com.hakai.music.presentation.navigation.NowPlayingRoute
import com.hakai.music.presentation.navigation.PlaylistRoute
import com.hakai.music.presentation.navigation.QueueRoute
import com.hakai.music.presentation.navigation.SearchResultsRoute
import com.hakai.music.presentation.navigation.SearchRoute
import com.hakai.music.presentation.navigation.SettingsRoute
import com.hakai.music.presentation.navigation.TopLevelDestination
import com.hakai.music.presentation.screens.channel.ChannelScreen
import com.hakai.music.presentation.screens.downloads.DownloadsScreen
import com.hakai.music.presentation.screens.home.HomeScreen
import com.hakai.music.presentation.screens.library.LibraryScreen
import com.hakai.music.presentation.screens.player.NowPlayingScreen
import com.hakai.music.presentation.screens.playlist.PlaylistScreen
import com.hakai.music.presentation.screens.queue.QueueScreen
import com.hakai.music.presentation.screens.search.SearchResultsScreen
import com.hakai.music.presentation.screens.search.SearchScreen
import com.hakai.music.presentation.screens.settings.SettingsScreen
import com.hakai.music.presentation.theme.HakaiTheme

@Composable
fun HakaiApp(
    deepLink: DeepLink? = null,
    onDeepLinkHandled: () -> Unit = {},
) {
    val navController = rememberNavController()
    val playbackViewModel: PlaybackViewModel = hiltViewModel()
    val playbackState by playbackViewModel.state.collectAsStateWithLifecycle()

    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = backStackEntry?.destination
    val selected = TopLevelDestination.entries.firstOrNull { destination ->
        currentDestination?.hierarchyHasRoute(destination) == true
    }
    // The player and the queue own the whole screen; the shell chrome would only be in the way.
    val showChrome = selected != null

    LaunchedEffect(deepLink) {
        when (deepLink) {
            null -> Unit
            is DeepLink.Track -> {
                playbackViewModel.playTrackById(deepLink.videoId, deepLink.startSeconds)
                navController.navigate(NowPlayingRoute)
            }

            is DeepLink.Playlist ->
                navController.navigate(PlaylistRoute(deepLink.playlistId, isLocal = false))

            is DeepLink.Channel -> navController.navigate(ChannelRoute(deepLink.channelId))
            is DeepLink.Search ->
                navController.navigate(SearchResultsRoute(deepLink.query, SearchFilter.ALL.name))
        }
        if (deepLink != null) onDeepLinkHandled()
    }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(modifier = Modifier.fillMaxSize()) {
            NavHost(
                navController = navController,
                startDestination = HomeRoute,
                modifier = Modifier.fillMaxSize(),
            ) {
                composable<HomeRoute> {
                    HomeScreen(
                        contentPadding = shellPadding(showChrome, playbackState.track != null),
                        onPlay = { tracks, index -> playbackViewModel.play(tracks, index) },
                        onSeeAllClick = { navController.navigate(LibraryRoute) },
                        onSearchClick = { navController.navigate(SearchRoute) },
                    )
                }

                composable<SearchRoute> {
                    SearchScreen(
                        contentPadding = shellPadding(showChrome, playbackState.track != null),
                        onSubmit = { query, filter -> navController.navigate(SearchResultsRoute(query, filter.name)) },
                    )
                }

                composable<SearchResultsRoute> { entry ->
                    val route = entry.toRoute<SearchResultsRoute>()
                    SearchResultsScreen(
                        query = route.query,
                        filter = SearchFilter.entries.firstOrNull { it.name == route.filter }
                            ?: SearchFilter.ALL,
                        onBack = navController::popBackStack,
                        onPlay = { tracks, index -> playbackViewModel.play(tracks, index) },
                        onPlaylistClick = { id -> navController.navigate(PlaylistRoute(id, isLocal = false)) },
                        onChannelClick = { id -> navController.navigate(ChannelRoute(id)) },
                    )
                }

                composable<LibraryRoute> {
                    LibraryScreen(
                        contentPadding = shellPadding(showChrome, playbackState.track != null),
                        onPlay = { tracks, index -> playbackViewModel.play(tracks, index) },
                        onPlaylistClick = { id -> navController.navigate(PlaylistRoute(id, isLocal = true)) },
                    )
                }

                composable<DownloadsRoute> {
                    DownloadsScreen(
                        contentPadding = shellPadding(showChrome, playbackState.track != null),
                        onPlay = { tracks, index -> playbackViewModel.play(tracks, index) },
                    )
                }

                composable<SettingsRoute> {
                    SettingsScreen(
                        contentPadding = shellPadding(showChrome, playbackState.track != null),
                    )
                }

                composable<NowPlayingRoute> {
                    NowPlayingScreen(
                        onBack = navController::popBackStack,
                        onOpenQueue = { navController.navigate(QueueRoute) },
                    )
                }

                composable<QueueRoute> {
                    QueueScreen(onBack = navController::popBackStack)
                }

                composable<PlaylistRoute> { entry ->
                    val route = entry.toRoute<PlaylistRoute>()
                    PlaylistScreen(
                        playlistId = route.playlistId,
                        isLocal = route.isLocal,
                        onBack = navController::popBackStack,
                        onPlay = { tracks, index -> playbackViewModel.play(tracks, index) },
                    )
                }

                composable<ChannelRoute> { entry ->
                    val route = entry.toRoute<ChannelRoute>()
                    ChannelScreen(
                        channelId = route.channelId,
                        onBack = navController::popBackStack,
                        onPlay = { tracks, index -> playbackViewModel.play(tracks, index) },
                    )
                }
            }

            if (showChrome) {
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(horizontal = HakaiTheme.spacing.lg, vertical = HakaiTheme.spacing.md),
                    verticalArrangement = Arrangement.spacedBy(HakaiTheme.spacing.sm),
                ) {
                    MiniPlayer(
                        state = playbackState,
                        onExpand = { navController.navigate(NowPlayingRoute) },
                        onTogglePlayPause = playbackViewModel::togglePlayPause,
                        onNext = playbackViewModel::next,
                    )
                    HakaiBottomBar(
                        destinations = TopLevelDestination.entries,
                        selected = selected,
                        onSelect = { destination ->
                            navController.navigate(destination.route) {
                                popUpTo(HomeRoute) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                    )
                }
            }
        }
    }
}

/** Bottom inset so list content is not hidden behind the floating chrome. */
@Composable
private fun shellPadding(showChrome: Boolean, hasMiniPlayer: Boolean): PaddingValues {
    val spacing = HakaiTheme.spacing
    val bottom = when {
        !showChrome -> spacing.lg
        hasMiniPlayer -> spacing.xxl * 4
        else -> spacing.xxl * 2 + spacing.md
    }
    return PaddingValues(
        start = spacing.screenPadding,
        end = spacing.screenPadding,
        top = spacing.lg,
        bottom = bottom,
    )
}

private fun NavDestination.hierarchyHasRoute(destination: TopLevelDestination): Boolean =
    hierarchy.any { node ->
        when (destination) {
            TopLevelDestination.HOME -> node.hasRoute(HomeRoute::class)
            TopLevelDestination.SEARCH -> node.hasRoute(SearchRoute::class)
            TopLevelDestination.LIBRARY -> node.hasRoute(LibraryRoute::class)
            TopLevelDestination.DOWNLOADS -> node.hasRoute(DownloadsRoute::class)
            TopLevelDestination.SETTINGS -> node.hasRoute(SettingsRoute::class)
        }
    }
