package com.hakai.music.presentation.screens.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hakai.music.R
import com.hakai.music.core.util.formatDuration
import com.hakai.music.domain.model.Track
import com.hakai.music.presentation.UiState
import com.hakai.music.presentation.components.Artwork
import com.hakai.music.presentation.components.EmptyState
import com.hakai.music.presentation.components.ErrorState
import com.hakai.music.presentation.components.FilterChipRow
import com.hakai.music.presentation.components.LoadingState
import com.hakai.music.presentation.components.SectionHeader
import com.hakai.music.presentation.components.TrackRow
import com.hakai.music.presentation.messageRes
import com.hakai.music.presentation.theme.HakaiTheme

@Composable
fun HomeScreen(
    contentPadding: PaddingValues,
    onPlay: (List<Track>, Int) -> Unit,
    onSeeAllClick: () -> Unit,
    onSearchClick: () -> Unit,
    viewModel: HomeViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val mood by viewModel.mood.collectAsStateWithLifecycle()

    Column(modifier = Modifier.fillMaxWidth().statusBarsPadding()) {
        HomeHeader(onSearchClick = onSearchClick, modifier = Modifier.padding(HakaiTheme.spacing.lg))

        FilterChipRow(
            options = HomeMood.entries,
            selected = mood,
            label = { it.label },
            onSelect = viewModel::selectMood,
            contentPadding = PaddingValues(horizontal = HakaiTheme.spacing.lg),
        )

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

            is UiState.Content -> HomeContentList(
                content = current.value,
                contentPadding = contentPadding,
                onPlay = onPlay,
                onSeeAllClick = onSeeAllClick,
            )
        }
    }
}

@Composable
private fun HomeHeader(onSearchClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = "HAKAI",
            style = MaterialTheme.typography.displayLarge,
            color = MaterialTheme.colorScheme.onBackground,
        )
        IconButton(
            onClick = onSearchClick,
            modifier = Modifier.size(HakaiTheme.spacing.minTouchTarget),
        ) {
            Icon(
                imageVector = Icons.Outlined.Search,
                contentDescription = stringResource(R.string.nav_search),
                tint = MaterialTheme.colorScheme.onBackground,
            )
        }
    }
}

@Composable
private fun HomeContentList(
    content: HomeContent,
    contentPadding: PaddingValues,
    onPlay: (List<Track>, Int) -> Unit,
    onSeeAllClick: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(HakaiTheme.spacing.md),
    ) {
        item(key = "featured-header") {
            SectionHeader(title = "Curated")
        }

        item(key = "featured-row") {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(HakaiTheme.spacing.md)) {
                itemsIndexed(
                    content.trending.take(FEATURED_COUNT),
                    key = { _, track -> "featured-" + track.id },
                ) { index, track ->
                    FeaturedCard(track = track, onClick = { onPlay(content.trending, index) })
                }
            }
        }

        item(key = "tracks-header") {
            SectionHeader(
                title = if (content.personalized) "Top daily" else "Popular right now",
                actionLabel = "See all",
                onActionClick = onSeeAllClick,
            )
        }

        itemsIndexed(content.trending, key = { _, track -> "track-" + track.id }) { index, track ->
            TrackRow(
                track = track,
                subtitle = listOfNotNull(
                    track.artist,
                    track.durationMs?.let { formatDuration(it) },
                ).joinToString(" • "),
                onClick = { onPlay(content.trending, index) },
            )
        }

        if (content.recent.isNotEmpty()) {
            item(key = "recent-header") {
                SectionHeader(title = "Recently played")
            }
            items(content.recent, key = { "recent-" + it.track.id }) { entry ->
                TrackRow(
                    track = entry.track,
                    onClick = { onPlay(listOf(entry.track), 0) },
                )
            }
        }
    }
}

@Composable
private fun FeaturedCard(track: Track, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .width(FEATURED_CARD_WIDTH)
            .clip(MaterialTheme.shapes.large)
            .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surface)
            .clickable(onClick = onClick)
            .padding(HakaiTheme.spacing.md),
        verticalArrangement = Arrangement.spacedBy(HakaiTheme.spacing.sm),
    ) {
        Box {
            Artwork(
                url = track.thumbnailUrl,
                fallbackText = track.title,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth().height(FEATURED_ART_HEIGHT),
            )
            Icon(
                imageVector = Icons.Filled.PlayArrow,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(HakaiTheme.spacing.sm)
                    .clip(MaterialTheme.shapes.small)
                    .background(MaterialTheme.colorScheme.primary)
                    .padding(HakaiTheme.spacing.xs),
            )
        }
        Text(
            text = track.title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = track.artist.orEmpty(),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private val FEATURED_CARD_WIDTH = 220.dp
private val FEATURED_ART_HEIGHT = 120.dp
private const val FEATURED_COUNT = 6
