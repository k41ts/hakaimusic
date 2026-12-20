package com.hakai.music.presentation.screens.home

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.hakai.music.R
import com.hakai.music.domain.model.Track
import com.hakai.music.domain.model.RecommendationSection
import com.hakai.music.domain.recommendation.ContentClassifier
import com.hakai.music.presentation.UiState
import com.hakai.music.presentation.messageRes
import com.hakai.music.presentation.components.Artwork
import com.hakai.music.presentation.components.CoverWash
import com.hakai.music.presentation.components.rememberTrackNames
import com.hakai.music.presentation.components.EmptyState
import com.hakai.music.presentation.components.ErrorState
import com.hakai.music.presentation.components.FilterChipRow
import com.hakai.music.presentation.components.ShelfSkeleton
import com.hakai.music.presentation.components.SkeletonBlock
import com.hakai.music.presentation.components.SkeletonLine
import com.hakai.music.presentation.components.TrackRowSkeleton
import com.hakai.music.presentation.components.loadingSemantics
import com.hakai.music.presentation.components.TrackActionsHost
import com.hakai.music.presentation.components.TrackRow
import com.hakai.music.presentation.components.squareCover
import com.hakai.music.presentation.theme.HakaiTheme
import com.hakai.music.presentation.theme.PillShape
import com.hakai.music.presentation.theme.LocalIsTv
import com.hakai.music.presentation.theme.tvFocusRing
import androidx.compose.foundation.combinedClickable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import java.util.Calendar

/**
 * Home in the Stage theme, after the web app: a billboard of the song you last played, its cover
 * blurred behind it and sinking into black, then shelves of square covers.
 *
 * A card plays its song alone and lets that song's radio follow ([onPlayRadio]); shelves are loose
 * picks, not albums, and walking the rest of a shelf is what playing "from search" used to do wrong.
 */
@Composable
internal fun StageHomeScreen(
    contentPadding: PaddingValues,
    onPlay: (List<Track>, Int) -> Unit,
    onPlayRadio: (Track) -> Unit,
    onSeeAllClick: () -> Unit,
    onSearchClick: () -> Unit,
    viewModel: HomeViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val mood by viewModel.mood.collectAsStateWithLifecycle()
    val alsoLike by viewModel.alsoLike.collectAsStateWithLifecycle()
    val content = (state as? UiState.Content)?.value
    // The billboard features a song: the last one played, skipping hour-long compilations.
    val featured = remember(content) {
        content?.recent?.map { it.track }?.firstOrNull { ContentClassifier.classify(it).type.isMusic }
            ?: content?.curated?.firstOrNull()
            ?: content?.topDaily?.firstOrNull()
    }
    val gutter = HakaiTheme.spacing.lg

    // Television: the remote starts on Play. Once only, or scrolling back up would yank it there.
    val tv = LocalIsTv.current
    val playFocus = remember { FocusRequester() }
    var greeted by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(tv, featured != null) {
        if (tv && !greeted && featured != null) {
            greeted = true
            playFocus.requestFocus()
        }
    }

    TrackActionsHost { onTrackMenu ->
        LazyColumn(
            contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding()),
            verticalArrangement = Arrangement.spacedBy(28.dp),
        ) {
            item(key = "billboard") {
                Billboard(
                    track = featured,
                    loading = state == UiState.Loading,
                    returning = content?.recent?.isNotEmpty() == true,
                    playFocus = playFocus,
                    onSearchClick = onSearchClick,
                    onPlay = { featured?.let(onPlayRadio) },
                    onMore = { featured?.let { onTrackMenu(it, null) } },
                )
            }

            item(key = "moods") {
                FilterChipRow(
                    options = HomeMood.entries,
                    selected = mood,
                    label = { it.label },
                    onSelect = viewModel::selectMood,
                    contentPadding = PaddingValues(horizontal = gutter),
                )
            }

            when (val current = state) {
                // The page's own shape while it loads: a shelf of covers and the start of the
                // chart, where the real ones will land.
                UiState.Loading -> item(key = "loading") {
                    val label = stringResource(R.string.state_loading)
                    Column(
                        modifier = Modifier.loadingSemantics(label),
                        verticalArrangement = Arrangement.spacedBy(28.dp),
                    ) {
                        ShelfSkeleton(card = CARD, gutter = gutter)
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            SkeletonLine(0.36f, Modifier.padding(horizontal = gutter).padding(bottom = 8.dp), height = 18.dp)
                            repeat(LOADING_ROWS) {
                                TrackRowSkeleton(Modifier.padding(horizontal = gutter - HakaiTheme.spacing.xs))
                            }
                        }
                    }
                }
                UiState.Empty -> item(key = "empty") { EmptyState(stringResource(R.string.state_nothing_here)) }
                UiState.Offline -> item(key = "offline") {
                    ErrorState(stringResource(R.string.error_network_unavailable), onRetry = viewModel::retry)
                }
                is UiState.Failed -> item(key = "failed") {
                    ErrorState(stringResource(current.error.messageRes), onRetry = viewModel::retry)
                }
                is UiState.Content -> {
                    val home = current.value
                    if (home.recent.isNotEmpty()) {
                        item(key = "recent") {
                            Shelf("Jump back in", null, home.recent.map { it.track }, onPlayRadio) { onTrackMenu(it, null) }
                        }
                    }
                    if (home.curated.isNotEmpty()) {
                        item(key = "curated") {
                            Shelf("Curated for you", null, home.curated, onPlayRadio) {
                                onTrackMenu(it, RecommendationSection.CURATED)
                            }
                        }
                    }
                    alsoLike?.let { also ->
                        item(key = "also") {
                            Shelf("You might also like", "Because you played ${also.seedTitle}", also.tracks, onPlayRadio) {
                                onTrackMenu(it, RecommendationSection.YOU_MIGHT_ALSO_LIKE)
                            }
                        }
                    }
                    item(key = "top-header") {
                        ShelfHeader(
                            title = if (home.personalized) "Top Daily" else "Popular right now",
                            subtitle = null,
                            action = "See all" to onSeeAllClick,
                        )
                    }
                    itemsIndexed(home.topDaily, key = { _, t -> "top-" + t.id }) { index, track ->
                        TrackRow(
                            track = track,
                            onClick = { onPlay(home.topDaily, index) },
                            onMenuClick = { onTrackMenu(track, RecommendationSection.TOP_DAILY) },
                            modifier = Modifier.padding(horizontal = gutter - HakaiTheme.spacing.xs),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Billboard(
    track: Track?,
    loading: Boolean,
    returning: Boolean,
    playFocus: FocusRequester,
    onSearchClick: () -> Unit,
    onPlay: () -> Unit,
    onMore: () -> Unit,
) {
    val tv = LocalIsTv.current
    Box(modifier = Modifier.fillMaxWidth()) {
        if (track?.thumbnailUrl != null) {
            // The cover, blurred across the whole billboard and sinking to black: the light of Home.
            CoverWash(track.thumbnailUrl, alpha = 0.7f, modifier = Modifier.matchParentSize())
            Box(
                Modifier
                    .matchParentSize()
                    .background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.35f), 0.55f to Color.Black.copy(alpha = 0.6f), 1f to Color.Black)),
            )
        }
        Column(modifier = Modifier.statusBarsPadding().padding(horizontal = HakaiTheme.spacing.lg)) {
            Row(
                modifier = Modifier.fillMaxWidth().height(52.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("HAKAI", style = HakaiTheme.decor.wordmark, color = Color.White, modifier = Modifier.weight(1f))
                // On a television, Search is in the rail.
                if (!tv) {
                    IconButton(onClick = onSearchClick) {
                        Icon(Icons.Outlined.Search, contentDescription = stringResource(R.string.nav_search), tint = Color.White)
                    }
                }
            }
            if (track == null && loading) {
                BillboardSkeleton()
            }
            if (track != null) {
                val cover: @Composable (Modifier) -> Unit = { size ->
                    Artwork(
                        url = track.thumbnailUrl,
                        fallbackText = track.title,
                        shape = MaterialTheme.shapes.medium,
                        large = true,
                        modifier = size.aspectRatio(1f).shadow(24.dp, MaterialTheme.shapes.medium),
                    )
                }
                if (tv) {
                    // Wide and short: the cover stands beside the words, so the first shelf shows.
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(24.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        cover(Modifier.width(TV_COVER))
                        Column(Modifier.weight(1f)) { BillboardText(track, returning, playFocus, onPlay, onMore) }
                    }
                } else {
                    Spacer(Modifier.height(12.dp))
                    cover(Modifier.fillMaxWidth(0.6f))
                    Spacer(Modifier.height(20.dp))
                    BillboardText(track, returning, playFocus, onPlay, onMore)
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun BillboardText(
    track: Track,
    returning: Boolean,
    playFocus: FocusRequester,
    onPlay: () -> Unit,
    onMore: () -> Unit,
) {
    val names = rememberTrackNames(track)
    Text(
        text = "${greeting()}. " + if (returning) "Pick up where you left off." else "Something to start with.",
        style = MaterialTheme.typography.bodyMedium,
        color = HakaiTheme.colors.textSecondary,
    )
    Spacer(Modifier.height(6.dp))
    Text(
        text = names.title,
        style = MaterialTheme.typography.displayLarge,
        color = Color.White,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
    Text(
        text = names.artist,
        style = MaterialTheme.typography.titleMedium,
        color = Color.White,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
    Spacer(Modifier.height(18.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(
            modifier = Modifier
                .focusRequester(playFocus)
                .tvFocusRing(PillShape)
                .clip(PillShape)
                .background(Color.White)
                .clickable(onClick = onPlay)
                .padding(horizontal = 22.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = Color.Black, modifier = Modifier.size(20.dp))
            Text("Play", color = Color.Black, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
        }
        Text(
            text = "More",
            color = Color.White,
            fontWeight = FontWeight.SemiBold,
            fontSize = 15.sp,
            modifier = Modifier
                .tvFocusRing(PillShape)
                .clip(PillShape)
                .border(1.dp, Color(0xFF444444), PillShape)
                .clickable(onClick = onMore)
                .padding(horizontal = 22.dp, vertical = 11.dp),
        )
    }
}

/** The billboard's layout before its song is known: cover, greeting, title, artist, buttons. */
@Composable
private fun BillboardSkeleton() {
    Column {
        Spacer(Modifier.height(12.dp))
        SkeletonBlock(Modifier.fillMaxWidth(0.6f).aspectRatio(1f), MaterialTheme.shapes.medium)
        Spacer(Modifier.height(20.dp))
        SkeletonLine(0.5f, height = 12.dp)
        Spacer(Modifier.height(12.dp))
        SkeletonLine(0.78f, height = 30.dp)
        Spacer(Modifier.height(10.dp))
        SkeletonLine(0.4f, height = 16.dp)
        Spacer(Modifier.height(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SkeletonBlock(Modifier.width(96.dp).height(42.dp), PillShape)
            SkeletonBlock(Modifier.width(84.dp).height(42.dp), PillShape)
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun ShelfHeader(title: String, subtitle: String?, action: Pair<String, () -> Unit>? = null) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = HakaiTheme.spacing.lg),
        verticalAlignment = Alignment.Bottom,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleLarge, color = HakaiTheme.colors.textPrimary)
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = HakaiTheme.colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (action != null) {
            Text(
                text = action.first,
                style = MaterialTheme.typography.labelLarge,
                color = HakaiTheme.colors.textSecondary,
                modifier = Modifier.clickable(onClick = action.second).padding(8.dp),
            )
        }
    }
}

@Composable
private fun Shelf(
    title: String,
    subtitle: String?,
    tracks: List<Track>,
    onPlay: (Track) -> Unit,
    onMenu: (Track) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ShelfHeader(title, subtitle)
        // Playing a song moves its card to the front of "Jump back in", which on a television takes
        // the remote's focus out of sight with it. Follow it there.
        val listState = rememberLazyListState()
        val tv = LocalIsTv.current
        var first by remember { mutableStateOf(tracks.firstOrNull()?.id) }
        LaunchedEffect(tracks) {
            val now = tracks.firstOrNull()?.id
            if (tv && now != first) listState.scrollToItem(0)
            first = now
        }
        LazyRow(
            state = listState,
            contentPadding = PaddingValues(horizontal = HakaiTheme.spacing.lg),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            items(tracks, key = { it.id }) { track -> SquareCard(track, { onPlay(track) }, { onMenu(track) }) }
        }
    }
}

@Composable
private fun SquareCard(track: Track, onClick: () -> Unit, onMenu: () -> Unit) {
    val names = rememberTrackNames(track)
    val tv = LocalIsTv.current
    Column(
        modifier = Modifier
            .width(CARD)
            // A button inside a card is a second stop on every step along the shelf, so on a
            // television holding OK opens the menu instead.
            .then(
                if (tv) Modifier.combinedClickable(onClick = onClick, onLongClick = onMenu) else Modifier.clickable(onClick = onClick),
            ),
    ) {
        Box {
            Artwork(
                url = track.thumbnailUrl,
                fallbackText = track.title,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.size(CARD),
            )
            // A 48dp touch target around a 30dp dot: IconButton would draw the dot at its own 48dp.
            if (!tv) Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(48.dp)
                    .clickable(onClick = onMenu),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier.size(30.dp).clip(PillShape).background(Color.Black.copy(alpha = 0.55f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Filled.MoreHoriz,
                        contentDescription = stringResource(R.string.cd_track_actions, track.title),
                        tint = Color.White,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = names.title,
            style = MaterialTheme.typography.titleMedium,
            color = HakaiTheme.colors.textPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = names.artist,
            style = MaterialTheme.typography.bodyMedium,
            color = HakaiTheme.colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun greeting(): String = when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
    in 5..11 -> "Good morning"
    in 12..17 -> "Good afternoon"
    else -> "Good evening"
}

private val CARD = 148.dp
private val TV_COVER = 168.dp
private const val LOADING_ROWS = 5

