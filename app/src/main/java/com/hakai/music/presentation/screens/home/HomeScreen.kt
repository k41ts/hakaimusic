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
import androidx.compose.material.icons.filled.MoreVert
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hakai.music.R
import com.hakai.music.core.util.formatDuration
import com.hakai.music.domain.model.RecommendationSection
import com.hakai.music.domain.model.Track
import com.hakai.music.presentation.UiState
import com.hakai.music.presentation.components.Artwork
import com.hakai.music.presentation.components.EmptyState
import com.hakai.music.presentation.components.ErrorState
import com.hakai.music.presentation.components.FilterChipRow
import com.hakai.music.presentation.components.ShelfSkeleton
import com.hakai.music.presentation.components.TrackRowSkeleton
import com.hakai.music.presentation.components.loadingSemantics
import com.hakai.music.presentation.components.SectionHeader
import com.hakai.music.presentation.components.TrackActionsHost
import com.hakai.music.presentation.components.TrackRow
import com.hakai.music.presentation.messageRes
import com.hakai.music.presentation.theme.HakaiTheme

@Composable
fun HomeScreen(
    contentPadding: PaddingValues,
    onPlay: (List<Track>, Int) -> Unit,
    onSeeAllClick: () -> Unit,
    onSearchClick: () -> Unit,
    onPlayRadio: (Track) -> Unit = { onPlay(listOf(it), 0) },
    viewModel: HomeViewModel = hiltViewModel(),
) {
    if (HakaiTheme.decor.stage) {
        StageHomeScreen(contentPadding, onPlay, onPlayRadio, onSeeAllClick, onSearchClick, viewModel)
        return
    }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val mood by viewModel.mood.collectAsStateWithLifecycle()
    val alsoLike by viewModel.alsoLike.collectAsStateWithLifecycle()

    Column(modifier = Modifier.fillMaxWidth().hero().statusBarsPadding()) {
        HomeHeader(onSearchClick = onSearchClick, modifier = Modifier.padding(HakaiTheme.spacing.lg))

        FilterChipRow(
            options = HomeMood.entries,
            selected = mood,
            label = { it.label },
            onSelect = viewModel::selectMood,
            contentPadding = PaddingValues(horizontal = HakaiTheme.spacing.lg),
        )

        when (val current = state) {
            UiState.Loading -> {
                val label = stringResource(R.string.state_loading)
                Column(
                    modifier = Modifier.loadingSemantics(label).padding(top = HakaiTheme.spacing.lg),
                    verticalArrangement = Arrangement.spacedBy(HakaiTheme.spacing.md),
                ) {
                    ShelfSkeleton(card = FEATURED_CARD_WIDTH, gutter = HakaiTheme.spacing.lg)
                    repeat(5) {
                        TrackRowSkeleton(Modifier.padding(horizontal = HakaiTheme.spacing.md), cover = 52.dp)
                    }
                }
            }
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
                alsoLike = alsoLike,
                contentPadding = contentPadding,
                onPlay = onPlay,
                onSeeAllClick = onSeeAllClick,
            )
        }
    }
}

/**
 * The gradient wash behind the top of Home in the Aurora theme. Monochrome supplies a flat pair of
 * background colours for the same brush, so this is one code path rather than a theme branch.
 */
@Composable
private fun Modifier.hero(): Modifier {
    val colors = HakaiTheme.colors
    return if (!HakaiTheme.decor.heroHeader) {
        this
    } else {
        background(Brush.verticalGradient(colors.heroGradient, endY = HERO_GRADIENT_END))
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
            style = HakaiTheme.decor.wordmark,
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 1,
            // Tracking adds trailing space after the last letter; trimming it keeps the mark
            // optically aligned with the content below rather than sitting a few pixels left.
            modifier = Modifier.weight(1f, fill = false),
        )
        IconButton(
            onClick = onSearchClick,
            modifier = Modifier
                .size(HakaiTheme.spacing.minTouchTarget)
                .clip(MaterialTheme.shapes.extraLarge)
                .background(HakaiTheme.colors.control),
        ) {
            Icon(
                imageVector = Icons.Outlined.Search,
                contentDescription = stringResource(R.string.nav_search),
                tint = HakaiTheme.colors.onControl,
            )
        }
    }
}

@Composable
private fun HomeContentList(
    content: HomeContent,
    alsoLike: AlsoLike?,
    contentPadding: PaddingValues,
    onPlay: (List<Track>, Int) -> Unit,
    onSeeAllClick: () -> Unit,
) {
    TrackActionsHost { onTrackMenu ->
        LazyColumn(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = contentPadding,
            verticalArrangement = Arrangement.spacedBy(HakaiTheme.spacing.md),
        ) {
            // One item, present whether or not there is anything in it. A section that comes and
            // goes as a *key* is inserted above the lazy list's scroll anchor and lands off-screen;
            // a section that comes and goes as content simply grows in place.
            item(key = "curated") {
                if (content.curated.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(HakaiTheme.spacing.md)) {
                        SectionHeader(title = "Curated for you")
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(HakaiTheme.spacing.md)) {
                            itemsIndexed(
                                content.curated,
                                key = { _, track -> "curated-" + track.id },
                            ) { index, track ->
                                FeaturedCard(
                                    track = track,
                                    onClick = { onPlay(content.curated, index) },
                                    onMenuClick = {
                                        onTrackMenu(track, RecommendationSection.CURATED)
                                    },
                                )
                            }
                        }
                    }
                }
            }

            // Context, not history: seeded by what is playing, so it follows the sitting.
            item(key = "also-like") {
                if (alsoLike != null) {
                    Column(verticalArrangement = Arrangement.spacedBy(HakaiTheme.spacing.md)) {
                        SectionHeader(title = "You might also like")
                        Text(
                            text = "Because you played ${alsoLike.seedTitle}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(HakaiTheme.spacing.md)) {
                            itemsIndexed(
                                alsoLike.tracks,
                                key = { _, track -> "also-" + track.id },
                            ) { index, track ->
                                FeaturedCard(
                                    track = track,
                                    onClick = { onPlay(alsoLike.tracks, index) },
                                    onMenuClick = {
                                        onTrackMenu(track, RecommendationSection.YOU_MIGHT_ALSO_LIKE)
                                    },
                                )
                            }
                        }
                    }
                }
            }

            item(key = "tracks-header") {
                SectionHeader(
                    // Nothing generic is ever called Top Daily: until this device has enough
                    // listening to rank, the row says exactly what it is.
                    title = if (content.personalized) "Top Daily" else "Popular right now",
                    actionLabel = "See all",
                    onActionClick = onSeeAllClick,
                )
            }

            itemsIndexed(content.topDaily, key = { _, track -> "track-" + track.id }) { index, track ->
                TrackRow(
                    track = track,
                    subtitle = listOfNotNull(
                        track.artist,
                        track.durationMs?.let { formatDuration(it) },
                    ).joinToString(" • "),
                    onClick = { onPlay(content.topDaily, index) },
                    // The one row whose section the feedback is actually about; a rejection here
                    // says "not in my Top Daily", not "never play this".
                    onMenuClick = { onTrackMenu(track, RecommendationSection.TOP_DAILY) },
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
                        // History is a record of what was played, not a recommendation. Rejecting
                        // it would mean nothing, so the action is not offered.
                        onMenuClick = { onTrackMenu(entry.track, null) },
                    )
                }
            }
        }
    }
}

@Composable
private fun FeaturedCard(track: Track, onClick: () -> Unit, onMenuClick: () -> Unit) {
    val colors = HakaiTheme.colors
    Column(
        modifier = Modifier
            .width(FEATURED_CARD_WIDTH)
            .clip(MaterialTheme.shapes.large)
            .border(1.dp, colors.border, MaterialTheme.shapes.large)
            .background(Brush.linearGradient(colors.featureGradient))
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
                tint = colors.onAccent,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(HakaiTheme.spacing.sm)
                    .clip(MaterialTheme.shapes.extraLarge)
                    .background(colors.accent)
                    .padding(HakaiTheme.spacing.xs),
            )
            IconButton(
                onClick = onMenuClick,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(HakaiTheme.spacing.minTouchTarget),
            ) {
                Icon(
                    imageVector = Icons.Filled.MoreVert,
                    contentDescription = stringResource(R.string.cd_track_actions, track.title),
                    tint = colors.onFeature,
                )
            }
        }
        Text(
            text = track.title,
            style = MaterialTheme.typography.titleMedium,
            color = colors.onFeature,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = track.artist.orEmpty(),
            style = MaterialTheme.typography.labelMedium,
            color = colors.onFeature,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private val FEATURED_CARD_WIDTH = 220.dp
private val FEATURED_ART_HEIGHT = 120.dp

/** The wash fades out well before the list starts, so rows sit on the plain background. */
private const val HERO_GRADIENT_END = 900f
