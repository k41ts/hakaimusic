package com.hakai.music.presentation.screens.search

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hakai.music.domain.model.ExplorePage
import com.hakai.music.domain.model.Mood
import com.hakai.music.domain.model.Track
import com.hakai.music.presentation.components.Artwork
import com.hakai.music.presentation.components.TrackRow
import com.hakai.music.presentation.theme.HakaiTheme

private const val TRENDING_SHOWN = 10
private const val MOOD_COLUMNS = 2
private const val MOODS_SHOWN = 8

/**
 * What Search shows before anything is typed, like Spotify's "Browse all": moods and genres to
 * open, what is trending, new releases, charts and top artists. The web app's Search shows the same.
 */
internal fun LazyListScope.browseAll(
    page: ExplorePage,
    onPlayTrack: (Track) -> Unit,
    onPlaylistClick: (String) -> Unit,
    onArtistClick: (String) -> Unit,
    onMoodClick: (Mood) -> Unit,
    allMoods: Boolean,
    onToggleMoods: () -> Unit,
) {
    if (page.moods.isNotEmpty()) {
        item(key = "browse-title") { Heading("Browse all") }
        // A few to start with, so what is trending is not pushed a screen down; the rest on request.
        val moods = if (allMoods) page.moods else page.moods.take(MOODS_SHOWN)
        // Two tiles a row, laid out as rows so the whole page stays one scrolling list.
        moods.chunked(MOOD_COLUMNS).forEachIndexed { index, row ->
            item(key = "moods-$index") {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    row.forEach { mood -> MoodTile(mood, Modifier.weight(1f)) { onMoodClick(mood) } }
                    repeat(MOOD_COLUMNS - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
        if (page.moods.size > MOODS_SHOWN) {
            item(key = "moods-toggle") {
                Text(
                    text = if (allMoods) "Show less" else "See all ${page.moods.size}",
                    style = MaterialTheme.typography.labelLarge,
                    color = HakaiTheme.colors.textSecondary,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable(onClick = onToggleMoods)
                        .padding(vertical = 10.dp, horizontal = 4.dp),
                )
            }
        }
    }

    if (page.trending.isNotEmpty()) {
        item(key = "trending-title") { Heading("Trending now") }
        itemsIndexed(page.trending.take(TRENDING_SHOWN), key = { _, track -> "trending-${track.id}" }) { index, track ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "${index + 1}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = HakaiTheme.colors.textSecondary,
                    modifier = Modifier.width(24.dp),
                )
                TrackRow(track = track, onClick = { onPlayTrack(track) }, modifier = Modifier.weight(1f))
            }
        }
    }

    if (page.newReleases.isNotEmpty()) {
        item(key = "releases") {
            CardShelf("New releases") {
                items(page.newReleases, key = { it.playlistId }) { release ->
                    Card(release.title, release.kind, release.thumbnailUrl) { onPlaylistClick(release.playlistId) }
                }
            }
        }
    }

    if (page.charts.isNotEmpty()) {
        item(key = "charts") {
            CardShelf("Charts") {
                items(page.charts, key = { it.id }) { chart ->
                    Card(chart.title, chart.author, chart.thumbnailUrl) { onPlaylistClick(chart.id) }
                }
            }
        }
    }

    if (page.topArtists.isNotEmpty()) {
        item(key = "artists") {
            CardShelf("Top artists") {
                items(page.topArtists, key = { it.id }) { artist ->
                    Card(artist.name, "Artist", artist.photoUrl, round = true) { onArtistClick(artist.id) }
                }
            }
        }
    }
}

@Composable
private fun Heading(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
        color = HakaiTheme.colors.textPrimary,
        modifier = Modifier.padding(top = 24.dp, bottom = 12.dp),
    )
}

/** A mood as a tile with YouTube Music's colour down its edge. */
@Composable
private fun MoodTile(mood: Mood, modifier: Modifier, onClick: () -> Unit) {
    val stripe = mood.color?.let { Color(0xFF000000 or it) } ?: HakaiTheme.colors.textSecondary
    Box(
        modifier = modifier
            .height(64.dp)
            .clip(MaterialTheme.shapes.medium)
            .background(HakaiTheme.colors.elevatedSurface)
            .clickable(onClick = onClick),
    ) {
        Box(Modifier.width(5.dp).fillMaxHeight().background(stripe))
        Text(
            text = mood.title,
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
            color = HakaiTheme.colors.textPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.BottomStart).padding(start = 16.dp, end = 10.dp, bottom = 10.dp),
        )
    }
}

@Composable
private fun CardShelf(title: String, content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit) {
    Column {
        Heading(title)
        LazyRow(
            contentPadding = PaddingValues(end = HakaiTheme.spacing.screenPadding),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            content = content,
        )
    }
}

@Composable
internal fun Card(title: String, subtitle: String?, imageUrl: String?, round: Boolean = false, onClick: () -> Unit) {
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

private val CARD = 140.dp
