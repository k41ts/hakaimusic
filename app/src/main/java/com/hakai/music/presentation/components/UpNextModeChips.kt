package com.hakai.music.presentation.components

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.hakai.music.domain.model.QueueItem
import com.hakai.music.domain.model.Track
import com.hakai.music.domain.model.UpNextMode
import com.hakai.music.domain.recommendation.TrackMetadata

/**
 * The switch at the top of Up next: songs like this one, or more by this song's artist. A song
 * whose artist cannot be read offers only the first, since there is no artist to follow.
 */
@Composable
fun UpNextModeChips(
    mode: UpNextMode,
    track: Track?,
    onSelect: (UpNextMode) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
) {
    val artist = remember(track) { track?.let { TrackMetadata.of(it).displayArtist } }
    val options = if (artist == null) listOf(UpNextMode.SIMILAR) else UpNextMode.entries
    FilterChipRow(
        options = options,
        selected = if (artist == null) UpNextMode.SIMILAR else mode,
        label = { option ->
            when (option) {
                UpNextMode.SIMILAR -> "Similar songs"
                UpNextMode.ARTIST -> "More from $artist"
            }
        },
        onSelect = onSelect,
        modifier = modifier,
        contentPadding = contentPadding,
    )
}

/**
 * Said when the switch has nothing to swap yet: everything ahead was chosen by the listener (a
 * playlist, an album, songs they queued), and that stays. Without this the switch looks broken.
 */
@Composable
fun UpNextModeNote(upcoming: List<QueueItem>, modifier: Modifier = Modifier) {
    if (upcoming.isEmpty() || upcoming.any { it.suggested }) return
    Text(
        "Your list plays first. After it, Up next follows this choice.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(bottom = 8.dp),
    )
}
