package com.hakai.music.presentation.screens.channel

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.hakai.music.R
import com.hakai.music.domain.model.ArtistPage
import com.hakai.music.domain.model.ArtistRelease
import com.hakai.music.domain.model.RecommendationSection
import com.hakai.music.domain.model.Track
import com.hakai.music.presentation.components.Artwork
import com.hakai.music.presentation.components.FilterChipRow
import com.hakai.music.presentation.components.TrackRow
import com.hakai.music.presentation.theme.HakaiTheme
import com.hakai.music.presentation.theme.LocalChromeInset

private const val POPULAR_SHOWN = 5
private const val POPULAR_MORE = 10

private enum class Discography(val label: String) { ALBUMS("Albums"), SINGLES("Singles and EPs") }

/**
 * An artist's page, laid out the way Spotify lays one out: the artist's picture with their name
 * over it, Play and Shuffle, Popular, Discography, then what surrounds them. The web app's artist
 * page has the same sections in the same order.
 */
@Composable
fun ArtistContent(
    artist: ArtistPage,
    onBack: () -> Unit,
    onPlay: (List<Track>, Int) -> Unit,
    onTrackMenu: (Track, RecommendationSection?) -> Unit,
    onPlaylistClick: (String) -> Unit,
    onArtistClick: (String) -> Unit,
) {
    var showMore by rememberSaveable(artist.id) { mutableStateOf(false) }
    var discography by rememberSaveable(artist.id) {
        mutableStateOf(if (artist.albums.isNotEmpty()) Discography.ALBUMS else Discography.SINGLES)
    }
    var aboutOpen by rememberSaveable(artist.id) { mutableStateOf(false) }

    // Past the five with play counts, "See more" goes on down the artist's songs.
    val popularIds = artist.popular.map { it.track.id }.toSet()
    val rest = artist.songs.filterNot { it.id in popularIds }
    val popular = if (showMore) {
        (artist.popular.map { it.track to it.plays } + rest.map { it to null }).take(POPULAR_MORE)
    } else {
        artist.popular.take(POPULAR_SHOWN).map { it.track to it.plays }
    }
    val canShowMore = artist.popular.size + rest.size > POPULAR_SHOWN
    val songs = artist.songs.ifEmpty { artist.popular.map { it.track } }
    // A song played from Popular goes on with the rest of the artist's songs, not with whatever the
    // recommendations would pick after five of them.
    val popularQueue = popular.map { it.first }.let { shown ->
        val ids = shown.map { it.id }.toSet()
        shown + songs.filterNot { it.id in ids }
    }
    val padding = HakaiTheme.spacing.screenPadding

    val listState = rememberLazyListState()
    // Past the picture, a bar with the name takes its place, as on Spotify, so the list never
    // runs under the status bar.
    val pastHero by remember { derivedStateOf { listState.firstVisibleItemIndex > 0 } }
    val barAlpha by animateFloatAsState(if (pastHero) 1f else 0f, label = "artist-bar")

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            // Clear of the mini player and the bottom bar, whichever are showing.
            contentPadding = PaddingValues(bottom = 32.dp + LocalChromeInset.current),
        ) {
            item(key = "hero") { Hero(artist) }

            item(key = "actions") {
                Row(
                    modifier = Modifier.padding(horizontal = padding, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    IconButton(
                        onClick = { if (songs.isNotEmpty()) onPlay(songs, 0) },
                        modifier = Modifier.size(56.dp).clip(CircleShape).background(Color.White),
                    ) {
                        Icon(
                            Icons.Filled.PlayArrow,
                            contentDescription = stringResource(R.string.cd_play),
                            tint = Color.Black,
                            modifier = Modifier.size(30.dp),
                        )
                    }
                    IconButton(
                        onClick = { if (songs.isNotEmpty()) onPlay(songs.shuffled(), 0) },
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            Icons.Filled.Shuffle,
                            contentDescription = stringResource(R.string.cd_shuffle),
                            tint = HakaiTheme.colors.textSecondary,
                        )
                    }
                }
            }

            if (popular.isNotEmpty()) {
                item(key = "popular-title") { Title("Popular", padding) }
                itemsIndexed(popular, key = { _, row -> "popular-${row.first.id}" }) { index, (track, plays) ->
                    Row(
                        modifier = Modifier.padding(start = padding, end = padding - 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "${index + 1}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = HakaiTheme.colors.textSecondary,
                            modifier = Modifier.width(24.dp),
                        )
                        TrackRow(
                            track = track,
                            subtitle = plays,
                            onClick = { onPlay(popularQueue, index) },
                            onMenuClick = { onTrackMenu(track, null) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                if (canShowMore) {
                    item(key = "popular-more") {
                        TextAction(if (showMore) "Show less" else "See more", padding) { showMore = !showMore }
                    }
                }
            }

            if (artist.albums.isNotEmpty() || artist.singles.isNotEmpty()) {
                item(key = "discography") {
                    Column {
                        Title("Discography", padding)
                        val options = Discography.entries.filter {
                            if (it == Discography.ALBUMS) artist.albums.isNotEmpty() else artist.singles.isNotEmpty()
                        }
                        FilterChipRow(
                            options = options,
                            selected = discography,
                            label = { it.label },
                            onSelect = { discography = it },
                            contentPadding = PaddingValues(horizontal = padding),
                        )
                        Spacer(Modifier.height(12.dp))
                        val releases = if (discography == Discography.ALBUMS) artist.albums else artist.singles
                        CardRow(padding) {
                            items(releases, key = { it.playlistId }) { release ->
                                ReleaseCard(release) { onPlaylistClick(release.playlistId) }
                            }
                        }
                    }
                }
            }

            if (artist.videos.isNotEmpty()) {
                item(key = "videos") {
                    Column {
                        Title("Music videos", padding)
                        CardRow(padding) {
                            itemsIndexed(artist.videos, key = { _, video -> video.id }) { index, video ->
                                Card(video.title, artist.name, video.thumbnailUrl) { onPlay(artist.videos, index) }
                            }
                        }
                    }
                }
            }

            if (artist.featuredOn.isNotEmpty()) {
                item(key = "featuring") {
                    Column {
                        Title("Featuring ${artist.name}", padding)
                        CardRow(padding) {
                            items(artist.featuredOn, key = { it.id }) { playlist ->
                                Card(playlist.title, playlist.author, playlist.thumbnailUrl) { onPlaylistClick(playlist.id) }
                            }
                        }
                    }
                }
            }

            if (artist.related.isNotEmpty()) {
                item(key = "related") {
                    Column {
                        Title("Fans also like", padding)
                        CardRow(padding) {
                            items(artist.related, key = { it.id }) { other ->
                                Card(other.name, "Artist", other.photoUrl, round = true) { onArtistClick(other.id) }
                            }
                        }
                    }
                }
            }

            if (artist.playlists.isNotEmpty()) {
                item(key = "playlists") {
                    Column {
                        Title("Artist playlists", padding)
                        CardRow(padding) {
                            items(artist.playlists, key = { it.id }) { playlist ->
                                Card(playlist.title, playlist.author, playlist.thumbnailUrl) { onPlaylistClick(playlist.id) }
                            }
                        }
                    }
                }
            }

            if (artist.about != null || artist.monthlyListeners != null) {
                item(key = "about") {
                    Column {
                        Title("About", padding)
                        About(artist, aboutOpen, padding) { aboutOpen = !aboutOpen }
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.background.copy(alpha = barAlpha))
                .statusBarsPadding()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    // A dark disc over the picture; over the bar it is not needed.
                    .background(Color.Black.copy(alpha = 0.45f * (1f - barAlpha))),
            ) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.cd_back), tint = Color.White)
            }
            Text(
                text = artist.name,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = Color.White.copy(alpha = barAlpha),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun Hero(artist: ArtistPage) {
    val picture = artist.bannerUrl ?: artist.photoUrl
    Box(modifier = Modifier.fillMaxWidth().height(HERO_HEIGHT)) {
        if (picture != null) {
            AsyncImage(
                model = picture,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alignment = Alignment.TopCenter,
                // No banner: the square photo, blurred into a glow, as a playlist header does.
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (artist.bannerUrl == null) Modifier.blur(48.dp) else Modifier),
            )
        } else {
            Box(Modifier.fillMaxSize().background(HakaiTheme.colors.elevatedSurface))
        }
        // A scrim so the name reads over any photo, sinking into the page.
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.3f to Color.Black.copy(alpha = 0.05f),
                        0.7f to Color.Black.copy(alpha = 0.55f),
                        1f to MaterialTheme.colorScheme.background,
                    ),
                ),
        )
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(horizontal = HakaiTheme.spacing.screenPadding, vertical = 12.dp),
        ) {
            Text("Artist", style = MaterialTheme.typography.labelLarge, color = Color.White)
            Text(
                text = artist.name,
                style = MaterialTheme.typography.displaySmall.copy(fontSize = 44.sp, lineHeight = 46.sp, fontWeight = FontWeight.ExtraBold),
                color = Color.White,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            artist.monthlyListeners?.let {
                Spacer(Modifier.height(4.dp))
                Text("$it monthly listeners", style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.8f))
            }
        }
    }
}

@Composable
private fun Title(text: String, padding: Dp) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
        color = HakaiTheme.colors.textPrimary,
        modifier = Modifier.padding(start = padding, end = padding, top = 28.dp, bottom = 10.dp),
    )
}

@Composable
private fun TextAction(text: String, padding: Dp, onClick: () -> Unit) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = HakaiTheme.colors.textSecondary,
        modifier = Modifier
            .padding(horizontal = padding - 8.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 12.dp),
    )
}

@Composable
private fun CardRow(padding: Dp, content: LazyListScope.() -> Unit) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = padding),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        content = content,
    )
}

@Composable
private fun ReleaseCard(release: ArtistRelease, onClick: () -> Unit) {
    Card(release.title, listOfNotNull(release.year, release.kind).joinToString(" • "), release.thumbnailUrl, onClick = onClick)
}

@Composable
private fun Card(title: String, subtitle: String?, imageUrl: String?, round: Boolean = false, onClick: () -> Unit) {
    Column(
        modifier = Modifier.width(CARD).clickable(onClick = onClick),
        horizontalAlignment = if (round) Alignment.CenterHorizontally else Alignment.Start,
    ) {
        Artwork(
            url = imageUrl,
            fallbackText = title,
            shape = if (round) CircleShape else MaterialTheme.shapes.small,
            modifier = Modifier.size(CARD),
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = HakaiTheme.colors.textPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (!subtitle.isNullOrBlank()) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = HakaiTheme.colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun About(artist: ArtistPage, open: Boolean, padding: Dp, onToggle: () -> Unit) {
    Column(
        modifier = Modifier
            .padding(horizontal = padding)
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(HakaiTheme.colors.elevatedSurface)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (artist.photoUrl != null) {
            Artwork(
                url = artist.photoUrl,
                fallbackText = artist.name,
                shape = CircleShape,
                modifier = Modifier.size(120.dp),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            artist.monthlyListeners?.let { Stat("Monthly listeners", it) }
            artist.subscribers?.let { Stat("Subscribers", it) }
        }
        artist.views?.let { Stat("Views", it.replace(VIEWS_SUFFIX, "")) }
        artist.about?.let { bio ->
            Text(
                text = bio,
                style = MaterialTheme.typography.bodyMedium,
                color = HakaiTheme.colors.textSecondary,
                maxLines = if (open) Int.MAX_VALUE else 4,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (open) "Show less" else "Read more",
                style = MaterialTheme.typography.labelLarge,
                color = HakaiTheme.colors.textPrimary,
                modifier = Modifier.clip(CircleShape).clickable(onClick = onToggle).padding(vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun Stat(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.bodySmall, color = HakaiTheme.colors.textSecondary)
        Text(value, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold), color = HakaiTheme.colors.textPrimary)
    }
}

private val HERO_HEIGHT = 340.dp
private val CARD = 148.dp
private val VIEWS_SUFFIX = Regex("""\s*views$""", RegexOption.IGNORE_CASE)
