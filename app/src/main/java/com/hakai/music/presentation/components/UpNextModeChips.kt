package com.hakai.music.presentation.components

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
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
