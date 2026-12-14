package com.hakai.music.presentation.screens.library

import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.AlertDialog
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hakai.music.R
import com.hakai.music.domain.model.Track
import com.hakai.music.presentation.components.Artwork
import com.hakai.music.presentation.components.EmptyState
import com.hakai.music.presentation.components.FilterChipRow
import com.hakai.music.presentation.components.TrackActionsHost
import com.hakai.music.presentation.components.TrackRow
import com.hakai.music.presentation.theme.HakaiTheme

@Composable
fun LibraryScreen(
    contentPadding: PaddingValues,
    onPlay: (List<Track>, Int) -> Unit,
    onPlaylistClick: (String) -> Unit,
    onWrappedClick: () -> Unit,
    viewModel: LibraryViewModel = hiltViewModel(),
) {
    val content by viewModel.content.collectAsStateWithLifecycle()
    val tab by viewModel.tab.collectAsStateWithLifecycle()
    val tasteReset by viewModel.tasteReset.collectAsStateWithLifecycle()
    var naming by remember { mutableStateOf<String?>(null) }
    var confirmingReset by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
        Text(
            // Stage sets page titles in sentence case, as the web app does.
            text = if (HakaiTheme.decor.stage) "Library" else "LIBRARY",
            style = if (HakaiTheme.decor.stage) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.displayMedium,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.padding(HakaiTheme.spacing.lg),
        )

        WrappedEntry(onClick = onWrappedClick)

        FilterChipRow(
            options = LibraryTab.entries,
            selected = tab,
            label = { it.label },
            onSelect = viewModel::selectTab,
            contentPadding = PaddingValues(horizontal = HakaiTheme.spacing.lg),
        )

        TrackActionsHost { onTrackMenu ->
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = contentPadding,
                verticalArrangement = Arrangement.spacedBy(HakaiTheme.spacing.xs),
            ) {
                when (tab) {
                    LibraryTab.FAVORITES -> if (content.favorites.isEmpty()) {
                        item { EmptyState(stringResource(R.string.state_nothing_here)) }
                    } else {
                        itemsIndexed(content.favorites, key = { _, track -> track.id }) { index, track ->
                            TrackRow(
                                track = track,
                                onClick = { onPlay(content.favorites, index) },
                                onMenuClick = { onTrackMenu(track, null) },
                            )
                        }
                    }

                    LibraryTab.PLAYLISTS -> {
                        // Spotify's first row: making a playlist is always one tap away.
                        item(key = "create") { CreatePlaylistRow(onClick = { naming = "" }) }
                        if (content.playlists.isEmpty()) {
                            item(key = "hint") {
                                Text(
                                    text = "Make a playlist here, then add songs from any song's ⋯ menu.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(vertical = HakaiTheme.spacing.md),
                                )
                            }
                        }
                        items(content.playlists, key = { it.id }) { playlist ->
                            PlaylistRow(
                                title = playlist.title,
                                subtitle = "${playlist.trackCount} ${if (playlist.trackCount == 1) "song" else "songs"}",
                                thumbnailUrl = playlist.thumbnailUrl,
                                onClick = { onPlaylistClick(playlist.id) },
                            )
                        }
                    }

                    LibraryTab.HISTORY -> if (content.history.isEmpty()) {
                        item(key = "reset") { ResetTasteRow(done = tasteReset, onClick = { confirmingReset = true }) }
                        item { EmptyState(stringResource(R.string.state_nothing_here)) }
                    } else {
                        item(key = "reset") { ResetTasteRow(done = tasteReset, onClick = { confirmingReset = true }) }
                        val tracks = content.history.map { it.track }
                        itemsIndexed(content.history, key = { _, entry -> entry.track.id }) { index, entry ->
                            TrackRow(
                                track = entry.track,
                                subtitle = "Played ${entry.playCount}×",
                                onClick = { onPlay(tracks, index) },
                                onMenuClick = { onTrackMenu(entry.track, null) },
                            )
                        }
                    }
                }
            }
        }
    }

    if (confirmingReset) {
        AlertDialog(
            onDismissRequest = { confirmingReset = false },
            title = { Text("Reset recommendations?") },
            text = {
                Text(
                    "Home and radios forget what you've played and every \"Not interested\". If you're " +
                        "signed in, the web app resets too. Playlists, liked songs, history and downloads stay.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.resetTaste()
                        confirmingReset = false
                    },
                ) { Text("Reset") }
            },
            dismissButton = {
                TextButton(onClick = { confirmingReset = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }

    naming?.let { title ->
        AlertDialog(
            onDismissRequest = { naming = null },
            title = { Text(stringResource(R.string.playlist_new)) },
            text = {
                OutlinedTextField(
                    value = title,
                    onValueChange = { naming = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.playlist_name_hint)) },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.createPlaylist(title)
                        naming = null
                    },
                    enabled = title.isNotBlank(),
                ) { Text(stringResource(R.string.action_create)) }
            },
            dismissButton = {
                TextButton(onClick = { naming = null }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}

/** The way into Wrapped: a lime band, the one loud thing on the Library page. */
@Composable
private fun WrappedEntry(onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .padding(start = HakaiTheme.spacing.lg, end = HakaiTheme.spacing.lg, bottom = HakaiTheme.spacing.md)
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(Color(0xFFC6F24E))
            .clickable(onClick = onClick)
            .padding(horizontal = HakaiTheme.spacing.lg, vertical = HakaiTheme.spacing.md),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = "Your Wrapped",
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Black),
                color = Color(0xFF0B0B0B),
            )
            Text(
                text = "Your day, week, month and year in music",
                style = MaterialTheme.typography.bodyMedium,
                color = Color(0xFF0B0B0B).copy(alpha = 0.75f),
            )
        }
        Icon(Icons.AutoMirrored.Outlined.ArrowForward, contentDescription = null, tint = Color(0xFF0B0B0B))
    }
}

@Composable
private fun ResetTasteRow(done: Boolean, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = !done, onClick = onClick)
            .padding(vertical = HakaiTheme.spacing.md),
    ) {
        Text(
            text = if (done) "Recommendations reset" else "Reset recommendations",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Text(
            text = if (done) {
                "Home starts fresh from the next songs you play."
            } else {
                "Start Home and radios over. Your playlists stay."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun CreatePlaylistRow(onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = HakaiTheme.spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(HakaiTheme.spacing.md),
    ) {
        Box(
            modifier = Modifier
                .size(52.dp)
                .clip(MaterialTheme.shapes.small)
                .background(HakaiTheme.colors.elevatedSurface),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.Add, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface)
        }
        Text(
            text = stringResource(R.string.playlist_new),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun PlaylistRow(
    title: String,
    subtitle: String,
    thumbnailUrl: String?,
    onClick: () -> Unit,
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
            shape = MaterialTheme.shapes.small,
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
            )
        }
    }
}
