package com.hakai.music.presentation.screens.search

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hakai.music.R
import com.hakai.music.domain.model.SearchFilter
import com.hakai.music.domain.model.SearchResult
import com.hakai.music.domain.model.Track
import com.hakai.music.presentation.UiState
import com.hakai.music.presentation.components.Artwork
import com.hakai.music.presentation.components.EmptyState
import com.hakai.music.presentation.components.ErrorState
import com.hakai.music.presentation.components.LoadingState
import com.hakai.music.presentation.components.ScreenHeader
import com.hakai.music.presentation.components.TrackActionsHost
import com.hakai.music.presentation.components.TrackRow
import com.hakai.music.presentation.messageRes
import com.hakai.music.presentation.theme.HakaiTheme

@Composable
fun SearchResultsScreen(
    query: String,
    filter: SearchFilter,
    onBack: () -> Unit,
    onPlayTrack: (Track) -> Unit,
    onPlaylistClick: (String) -> Unit,
    onChannelClick: (String) -> Unit,
    viewModel: SearchResultsViewModel = hiltViewModel(),
) {
    LaunchedEffect(query, filter) { viewModel.start(query, filter) }
    val state by viewModel.state.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(horizontal = HakaiTheme.spacing.screenPadding),
    ) {
        ScreenHeader(title = query, onBack = onBack)

        when (val current = state) {
            UiState.Loading -> LoadingState()
            UiState.Empty -> EmptyState(stringResource(R.string.state_nothing_here))
            UiState.Offline -> ErrorState(
                message = stringResource(R.string.error_network_unavailable),
                onRetry = viewModel::retry,
            )

            is UiState.Failed -> ErrorState(
                message = stringResource(current.error.messageRes),
                onRetry = viewModel::retry,
            )

            is UiState.Content -> ResultList(
                content = current.value,
                onLoadMore = viewModel::loadMore,
                onPlayTrack = onPlayTrack,
                onPlaylistClick = onPlaylistClick,
                onChannelClick = onChannelClick,
            )
        }
    }
}

@Composable
private fun ResultList(
    content: SearchResultsContent,
    onLoadMore: () -> Unit,
    onPlayTrack: (Track) -> Unit,
    onPlaylistClick: (String) -> Unit,
    onChannelClick: (String) -> Unit,
) {
    val listState = rememberLazyListState()
    val tracks = remember(content.results) {
        content.results.filterIsInstance<SearchResult.TrackResult>().map { it.track }
    }

    val shouldLoadMore by remember {
        derivedStateOf {
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            lastVisible >= content.results.size - PREFETCH_DISTANCE
        }
    }

    LaunchedEffect(listState, content.hasMore) {
        snapshotFlow { shouldLoadMore }.collect { load -> if (load && content.hasMore) onLoadMore() }
    }

    TrackActionsHost { onTrackMenu ->
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = LIST_BOTTOM_PADDING),
            verticalArrangement = Arrangement.spacedBy(HakaiTheme.spacing.xs),
        ) {
            itemsIndexed(content.results, key = { _, result -> result.id }) { _, result ->
                when (result) {
                    is SearchResult.TrackResult -> TrackRow(
                        track = result.track,
                        // Deliberately not the whole result list: a search for one song lists
                        // several uploads of it, and queueing them all replays the same track.
                        onClick = { onPlayTrack(result.track) },
                        onMenuClick = { onTrackMenu(result.track, null) },
                    )

                    is SearchResult.PlaylistResult -> CompactRow(
                        title = result.title,
                        subtitle = listOfNotNull(
                            result.author,
                            result.trackCount?.let { "$it songs" },
                        ).joinToString(" • "),
                        thumbnailUrl = result.thumbnailUrl,
                        onClick = { onPlaylistClick(result.id) },
                    )

                    is SearchResult.ChannelResult -> CompactRow(
                        title = result.name,
                        subtitle = if (result.isArtist) {
                            "Artist"
                        } else {
                            listOfNotNull("Channel", result.subscriberLabel).joinToString(" • ")
                        },
                        thumbnailUrl = result.avatarUrl,
                        round = true,
                        onClick = { onChannelClick(result.id) },
                    )
                }
            }

            if (content.loadingMore) {
                item(key = "loading-more") { LoadingState() }
            }
        }
    }
}

@Composable
private fun CompactRow(
    title: String,
    subtitle: String,
    thumbnailUrl: String?,
    onClick: () -> Unit,
    round: Boolean = false,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = HakaiTheme.spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(HakaiTheme.spacing.md),
    ) {
        Artwork(
            url = thumbnailUrl,
            fallbackText = title,
            // People are round, as on the web app and on Spotify.
            shape = if (round) CircleShape else MaterialTheme.shapes.small,
            modifier = Modifier.size(52.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private const val PREFETCH_DISTANCE = 5
private val LIST_BOTTOM_PADDING = 96.dp
