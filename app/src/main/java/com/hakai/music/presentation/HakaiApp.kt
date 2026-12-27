package com.hakai.music.presentation

import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.EnterTransition
import androidx.compose.foundation.background
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.hakai.music.core.util.DeepLink
import com.hakai.music.domain.model.SearchFilter
import com.hakai.music.presentation.components.HakaiBottomBar
import com.hakai.music.presentation.components.MiniPlayer
import com.hakai.music.presentation.navigation.ChannelRoute
import com.hakai.music.presentation.navigation.MoodRoute
import com.hakai.music.presentation.screens.mood.MoodScreen
import com.hakai.music.presentation.navigation.DownloadsRoute
import com.hakai.music.presentation.navigation.HomeRoute
import com.hakai.music.presentation.navigation.LibraryRoute
import com.hakai.music.presentation.navigation.WrappedRoute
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
import com.hakai.music.presentation.screens.wrapped.WrappedScreen
import com.hakai.music.presentation.screens.player.NowPlayingScreen
import com.hakai.music.presentation.screens.playlist.PlaylistScreen
import com.hakai.music.presentation.screens.queue.QueueScreen
import com.hakai.music.presentation.screens.search.SearchResultsScreen
import com.hakai.music.presentation.screens.search.SearchScreen
import com.hakai.music.presentation.screens.settings.SettingsScreen
import com.hakai.music.presentation.update.AppUpdateDialog
import androidx.compose.runtime.CompositionLocalProvider
import com.hakai.music.presentation.theme.HakaiTheme
import com.hakai.music.presentation.theme.LocalPlayingAccent
import com.hakai.music.presentation.theme.rememberCoverAccent
import com.hakai.music.presentation.theme.rememberMotionScale
import com.hakai.music.presentation.theme.scaledDuration
import com.hakai.music.presentation.theme.LocalChromeInset
import com.hakai.music.presentation.theme.LocalIsTv
import com.hakai.music.presentation.components.TV_RAIL_WIDTH
import com.hakai.music.presentation.components.TvRail
import androidx.compose.animation.fadeIn as enterFade
import androidx.compose.animation.fadeOut as exitFade
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.delay

@Composable
fun HakaiApp(
    deepLink: DeepLink? = null,
    onDeepLinkHandled: () -> Unit = {},
) {
    val navController = rememberNavController()
    val playbackViewModel: PlaybackViewModel = hiltViewModel()
    // Deliberately the boolean and not the whole state: [PlaybackState] changes twice a second
    // while playing, and reading it here recomposed this function — and with it the NavHost and
    // every song row on screen — on every tick.
    val hasTrack by playbackViewModel.hasTrack.collectAsStateWithLifecycle()
    val currentTrack by playbackViewModel.currentTrack.collectAsStateWithLifecycle()
    val playingAccent = rememberCoverAccent(currentTrack?.thumbnailUrl)

    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = backStackEntry?.destination
    val selected = TopLevelDestination.entries.firstOrNull { destination ->
        currentDestination?.hierarchyHasRoute(destination) == true
    }
    // The bottom bar belongs to the five tabs; a detail screen reached from one of them is not a
    // tab and must not light one up.
    val showBottomBar = selected != null

    // The player and the queue are the full player; a strip in front of them is noise.
    val isFullPlayerRoute = currentDestination?.hierarchy?.any { node ->
        node.hasRoute(NowPlayingRoute::class) || node.hasRoute(QueueRoute::class)
    } == true
    // Wrapped is a full-screen story; the strip would sit on top of it.
    val isWrappedRoute = currentDestination?.hierarchy?.any { it.hasRoute(WrappedRoute::class) } == true

    /**
     * Driven by the session, not by whichever screen happened to start playback — which is what
     * lets the strip survive moving between tabs and appear for a track started from a playlist or
     * a search result just as it does for one started from Home.
     */
    val showMiniPlayer = hasTrack && !isFullPlayerRoute && !isWrappedRoute

    // Durations follow the device's own animation scale, so "Remove animations" in Android's
    // accessibility settings takes the shell's movement with it. See rememberMotionScale.
    val motionScale = rememberMotionScale()
    val tv = LocalIsTv.current
    // A television swaps screens outright: its GPU is weak, and the remote can only move to the new
    // screen once the old one is gone.
    val playerTransitionMs = if (tv) 0 else scaledDuration(PLAYER_TRANSITION_MS, motionScale)
    val chromeExitMs = scaledDuration(CHROME_EXIT_MS, motionScale)

    fun openNowPlaying() {
        navController.navigate(NowPlayingRoute)
    }

    // Back on the first screen, with nothing left to pop, puts the app away rather than closing
    // it: the task goes to the background and comes back as it was, player and all. Before it
    // goes, the app slides down out of sight, following the finger during a back swipe, so
    // leaving looks like the player sheet closing rather than the launcher's shrink-into-icon.
    // The launcher still animates the (now empty) window afterwards; an app cannot change that.
    val activity = LocalActivity.current
    val exitScope = rememberCoroutineScope()
    val exitOffset = remember { Animatable(0f) }
    var screenHeight by remember { mutableFloatStateOf(0f) }
    val exitMs = scaledDuration(ROOT_EXIT_MS, motionScale)
    PredictiveBackHandler(
        enabled = backStackEntry != null && navController.previousBackStackEntry == null,
    ) { progress ->
        try {
            progress.collect { event ->
                exitOffset.snapTo(event.progress * screenHeight * ROOT_EXIT_PREVIEW)
            }
            if (exitMs > 0) exitOffset.animateTo(screenHeight, tween(exitMs, easing = FastOutLinearInEasing))
            // A television has no swipe to close an app with, so Back out of Home is how one is
            // closed, and the music goes with it. The remote's Home button keeps it playing.
            if (tv) playbackViewModel.closePlayback()
            // Nothing to move back to (rare): show the app again instead of a blank screen.
            if (activity?.moveTaskToBack(true) != true) exitOffset.snapTo(0f)
        } catch (e: CancellationException) {
            // The swipe was taken back; this coroutine is already cancelled, so settle elsewhere.
            exitScope.launch {
                exitOffset.animateTo(0f, tween(scaledDuration(PLAYER_TRANSITION_MS, motionScale)))
            }
            throw e
        }
    }
    // The composition outlives the trip to the background; without this the app would reopen
    // slid off screen, showing only black.
    LifecycleEventEffect(Lifecycle.Event.ON_START) {
        exitScope.launch { exitOffset.snapTo(0f) }
    }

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

    // A remote always needs something selected, and a screen takes its focus with it when it goes.
    val screenFocus = remember { FocusRequester() }
    var screenHasFocus by remember { mutableStateOf(false) }
    LaunchedEffect(backStackEntry?.id, tv) {
        if (!tv || backStackEntry == null) return@LaunchedEffect
        repeat(TV_FOCUS_TRIES) { attempt ->
            delay(TV_FOCUS_RETRY_MS)
            val focused = screenHasFocus || screenFocus.requestFocus()
            // Not the first time: that can still be the old screen, about to go.
            if (focused && attempt >= TV_FOCUS_SETTLE) return@LaunchedEffect
        }
    }

    fun openTab(destination: TopLevelDestination) {
        // Home is the graph's start destination, so every other tab's back stack is saved *under*
        // it. Navigating to Home with restoreState therefore restored the very tab the user was
        // trying to leave, and the Home button looked dead. Popping back to it says the same
        // thing without the aliasing.
        if (destination == TopLevelDestination.HOME) {
            navController.popBackStack(HomeRoute, inclusive = false)
        } else {
            navController.navigate(destination.route) {
                popUpTo(HomeRoute) { saveState = true }
                launchSingleTop = true
                restoreState = true
            }
        }
    }

    CompositionLocalProvider(LocalPlayingAccent provides playingAccent) {
    Surface(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { screenHeight = it.height.toFloat() }
            .graphicsLayer { translationY = exitOffset.value },
        color = MaterialTheme.colorScheme.background,
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            CompositionLocalProvider(
                LocalChromeInset provides chromeInset(showBottomBar && !tv, showMiniPlayer && !tv),
            ) {
                NavHost(
                    navController = navController,
                    startDestination = HomeRoute,
                    modifier = Modifier
                        .fillMaxSize()
                        .then(
                            if (tv) {
                                Modifier
                                    .padding(start = if (isWrappedRoute) 0.dp else TV_RAIL_WIDTH)
                                    .onFocusChanged { screenHasFocus = it.hasFocus }
                                    .focusRequester(screenFocus)
                                    .focusGroup()
                            } else {
                                Modifier
                            },
                        ),
                    enterTransition = { if (tv) EnterTransition.None else enterFade(tween(SCREEN_FADE_MS)) },
                    exitTransition = { if (tv) ExitTransition.None else exitFade(tween(SCREEN_FADE_MS)) },
                    // Going back slides the screen down and away, over the one underneath, which
                    // is already in place. A back swipe drags it down with the finger.
                    popEnterTransition = { EnterTransition.None },
                    popExitTransition = {
                        if (tv) ExitTransition.None else slideOutVertically(tween(playerTransitionMs)) { it }
                    },
                    predictivePopEnterTransition = { EnterTransition.None },
                    predictivePopExitTransition = { slideOutVertically { it } },
                ) {
                    screen<HomeRoute> {
                        HomeScreen(
                            contentPadding = shellPadding(showBottomBar, showMiniPlayer),
                            onPlay = { tracks, index -> playbackViewModel.playFromShelf(tracks, index) },
                            onSeeAllClick = { navController.navigate(LibraryRoute) },
                            onSearchClick = { navController.navigate(SearchRoute) },
                            onPlayRadio = playbackViewModel::playWithRecommendations,
                        )
                    }

                    screen<SearchRoute> {
                        SearchScreen(
                            contentPadding = shellPadding(showBottomBar, showMiniPlayer),
                            onSubmit = { query, filter -> navController.navigate(SearchResultsRoute(query, filter.name)) },
                            onPlayTrack = playbackViewModel::playWithRecommendations,
                            onPlaylistClick = { id -> navController.navigate(PlaylistRoute(id, isLocal = false)) },
                            onArtistClick = { id -> navController.navigate(ChannelRoute(id)) },
                            onMoodClick = { mood -> navController.navigate(MoodRoute(mood.params, mood.title)) },
                        )
                    }

                    screen<MoodRoute> { entry ->
                        val route = entry.toRoute<MoodRoute>()
                        MoodScreen(
                            params = route.params,
                            title = route.title,
                            onBack = navController::popUnlessLast,
                            onPlaylistClick = { id -> navController.navigate(PlaylistRoute(id, isLocal = false)) },
                        )
                    }

                    screen<SearchResultsRoute> { entry ->
                        val route = entry.toRoute<SearchResultsRoute>()
                        SearchResultsScreen(
                            query = route.query,
                            filter = SearchFilter.entries.firstOrNull { it.name == route.filter }
                                ?: SearchFilter.ALL,
                            onBack = navController::popUnlessLast,
                            onPlayTrack = playbackViewModel::playWithRecommendations,
                            onPlaylistClick = { id -> navController.navigate(PlaylistRoute(id, isLocal = false)) },
                            onChannelClick = { id -> navController.navigate(ChannelRoute(id)) },
                        )
                    }

                    screen<LibraryRoute> {
                        LibraryScreen(
                            contentPadding = shellPadding(showBottomBar, showMiniPlayer),
                            onPlay = { tracks, index -> playbackViewModel.play(tracks, index) },
                            onPlaylistClick = { id -> navController.navigate(PlaylistRoute(id, isLocal = true)) },
                            onWrappedClick = { navController.navigate(WrappedRoute) },
                        )
                    }

                    screen<WrappedRoute> {
                        WrappedScreen(
                            onClose = navController::popUnlessLast,
                            onPlay = { tracks, index -> playbackViewModel.play(tracks, index) },
                        )
                    }

                    screen<DownloadsRoute> {
                        DownloadsScreen(
                            contentPadding = shellPadding(showBottomBar, showMiniPlayer),
                            onPlay = { tracks, index -> playbackViewModel.play(tracks, index) },
                        )
                    }

                    screen<SettingsRoute> {
                        SettingsScreen(
                            contentPadding = shellPadding(showBottomBar, showMiniPlayer),
                        )
                    }

                    // The full player enters from below and leaves the same way, so going back reads as
                    // the player being put down rather than as one screen swapped for another. The
                    // strip's own entrance is timed to meet it (see the chrome below).
                    composable<NowPlayingRoute>(
                        enterTransition = { slideInVertically(tween(playerTransitionMs)) { it } },
                        exitTransition = { slideOutVertically(tween(playerTransitionMs)) { it } },
                        popEnterTransition = { slideInVertically(tween(playerTransitionMs)) { it } },
                        popExitTransition = { slideOutVertically(tween(playerTransitionMs)) { it } },
                    ) {
                        NowPlayingScreen(
                            onBack = navController::popUnlessLast,
                            onOpenQueue = { navController.navigate(QueueRoute) },
                        )
                    }

                    screen<QueueRoute> {
                        QueueScreen(onBack = navController::popUnlessLast)
                    }

                    screen<PlaylistRoute> { entry ->
                        val route = entry.toRoute<PlaylistRoute>()
                        PlaylistScreen(
                            playlistId = route.playlistId,
                            isLocal = route.isLocal,
                            onBack = navController::popUnlessLast,
                            onPlay = { tracks, index -> playbackViewModel.play(tracks, index) },
                        )
                    }

                    screen<ChannelRoute> { entry ->
                        val route = entry.toRoute<ChannelRoute>()
                        ChannelScreen(
                            channelId = route.channelId,
                            onBack = navController::popUnlessLast,
                            onPlay = { tracks, index -> playbackViewModel.play(tracks, index) },
                            onPlaylistClick = { id -> navController.navigate(PlaylistRoute(id, isLocal = false)) },
                            onArtistClick = { id -> navController.navigate(ChannelRoute(id)) },
                        )
                    }
                }
            }

            if (tv && !isWrappedRoute) {
                TvRail(
                    destinations = TopLevelDestination.entries,
                    selected = selected,
                    playing = currentTrack.takeIf { hasTrack },
                    onSelect = ::openTab,
                    onOpenPlayer = { if (!isFullPlayerRoute) openNowPlaying() },
                )
            }

            // Over every screen: a new version found on launch or from Settings.
            AppUpdateDialog()

            // The chrome lives outside the NavHost, so navigation flips its visibility the instant
            // back is pressed — while the full player is still on screen sliding away. Delaying its
            // entrance by exactly one transition is what stops the bottom bar from appearing
            // underneath a player that has not started moving yet.
            AnimatedVisibility(
                visible = !tv && (showBottomBar || showMiniPlayer),
                modifier = Modifier.align(Alignment.BottomCenter),
                enter = slideInVertically(
                    tween(playerTransitionMs, delayMillis = playerTransitionMs),
                ) { it } + fadeIn(tween(playerTransitionMs, delayMillis = playerTransitionMs)),
                // Leaving is not delayed: the opening player slides up over the top of it anyway.
                exit = fadeOut(tween(chromeExitMs)),
            ) {
                Column(
                    modifier = Modifier
                        // The window is edge-to-edge, so the IME does not resize it. Padding by the
                        // union of the two insets is what lifts the strip and the pill above an
                        // open keyboard instead of leaving them buried underneath it.
                        // Stage's tab bar paints its own black under the gesture area (see StageBottomBar),
                        // so with the bar showing, only the keyboard lifts the chrome.
                        .windowInsetsPadding(
                            if (HakaiTheme.decor.stage && showBottomBar) {
                                WindowInsets.ime
                            } else {
                                WindowInsets.navigationBars.union(WindowInsets.ime)
                            },
                        )
                        // Stage's tab bar runs edge to edge; only the strip above it is inset.
                        .then(
                            if (HakaiTheme.decor.stage) {
                                Modifier
                            } else {
                                Modifier.padding(horizontal = HakaiTheme.spacing.lg, vertical = HakaiTheme.spacing.md)
                            },
                        ),
                    verticalArrangement = Arrangement.spacedBy(HakaiTheme.spacing.sm),
                ) {
                    // Inside the chrome, the strip has its own entrance and exit: closing playback
                    // takes it away while the bar stays put.
                    AnimatedVisibility(
                        visible = showMiniPlayer,
                        enter = slideInVertically(tween(playerTransitionMs)) { it } + fadeIn(),
                        exit = slideOutVertically(tween(playerTransitionMs)) { it } + fadeOut(),
                    ) {
                        Box(Modifier.padding(horizontal = if (HakaiTheme.decor.stage) HakaiTheme.spacing.sm else 0.dp)) {
                            MiniPlayerHost(
                                viewModel = playbackViewModel,
                                onExpand = ::openNowPlaying,
                            )
                        }
                    }
                    if (showBottomBar) {
                        HakaiBottomBar(
                            destinations = TopLevelDestination.entries,
                            selected = selected,
                            onSelect = ::openTab,
                        )
                    }
                }
            }
        }
    }
    }
}

/**
 * The strip is the only thing that needs the moving parts of playback, so it is the only thing that
 * reads them. Collecting here rather than in [HakaiApp] keeps each position tick inside this
 * composable instead of invalidating the whole shell.
 */
@Composable
private fun MiniPlayerHost(viewModel: PlaybackViewModel, onExpand: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    MiniPlayer(
        state = state,
        onExpand = onExpand,
        onTogglePlayPause = viewModel::togglePlayPause,
        onNext = viewModel::next,
        onClose = viewModel::closePlayback,
    )
}

/** Bottom inset so list content is not hidden behind the floating chrome. */
@Composable
private fun shellPadding(showBottomBar: Boolean, showMiniPlayer: Boolean): PaddingValues {
    val spacing = HakaiTheme.spacing
    val bottom = chromeInset(showBottomBar, showMiniPlayer)
    // Memoised so the screens keep receiving the same instance. A fresh PaddingValues on every
    // recomposition is a changed parameter, which is enough to recompose an entire list.
    val tv = LocalIsTv.current
    return remember(spacing, bottom, tv) {
        PaddingValues(
            start = spacing.screenPadding,
            end = if (tv) 40.dp else spacing.screenPadding, // some televisions cut the edge off
            top = spacing.lg,
            bottom = bottom,
        )
    }
}

/**
 * How tall the floating chrome currently is.
 *
 * Published through [LocalChromeInset] as well as folded into [shellPadding], because a screen's
 * own overlays — the recommendation confirmation strip, for one — sit outside its scrolling content
 * and would otherwise be drawn underneath the navigation pill.
 */
@Composable
private fun chromeInset(showBottomBar: Boolean, showMiniPlayer: Boolean): Dp {
    val spacing = HakaiTheme.spacing
    if (LocalIsTv.current) return spacing.xl // the rail is at the side
    val bar = if (showBottomBar) spacing.xxl * 2 + spacing.md else 0.dp
    val strip = if (showMiniPlayer) spacing.xxl * 2 else 0.dp
    return (bar + strip).takeIf { it > 0.dp } ?: spacing.lg
}

/** One duration for the whole minimize, so the two halves of it stay in step. */
private const val PLAYER_TRANSITION_MS = 260
/** What Navigation uses when a transition is left out; only the television needs another. */
private const val SCREEN_FADE_MS = 700
private const val TV_FOCUS_RETRY_MS = 60L
private const val TV_FOCUS_TRIES = 40
private const val TV_FOCUS_SETTLE = 5

/** Putting the app away from the first screen: the slide down and out. */
private const val ROOT_EXIT_MS = 240
/** How far down, as a share of the screen, a back swipe drags the app before it is let go. */
private const val ROOT_EXIT_PREVIEW = 0.2f

/** The chrome gets out of the way quickly; the opening player covers it either way. */
private const val CHROME_EXIT_MS = 90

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

/**
 * A destination with the app's background under it. Screens draw straight onto the shell, which is
 * fine while one stands still, but sliding one down over another would show both at once.
 */
private inline fun <reified T : Any> NavGraphBuilder.screen(
    noinline content: @Composable AnimatedContentScope.(NavBackStackEntry) -> Unit,
) {
    composable<T> { entry ->
        val scope = this
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
        ) {
            scope.content(entry)
        }
    }
}

/**
 * Back from the arrow on a screen. The last screen stays: quick taps on the arrow can arrive after
 * it has already gone back, and closing Home as well left nothing but black behind the tabs.
 */
private fun NavController.popUnlessLast() {
    if (previousBackStackEntry != null) popBackStack()
}
