package com.hakai.music.presentation.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hakai.music.R
import com.hakai.music.domain.model.Track
import com.hakai.music.presentation.theme.HakaiTheme
import com.hakai.music.presentation.theme.LocalPlayingAccent

/**
 * @param isCurrent draws an equaliser glyph and bumps the title weight, so the currently playing
 * row stays distinguishable without relying on colour.
 * @param onMenuClick when given, the row ends in an overflow button that opens the track's action
 * menu. It is a button of its own, so it never starts playback the way tapping the row does.
 * @param trailing replaces the row's own trailing control outright — for the queue, which has its
 * own reorder and remove affordances.
 */
@Composable
fun TrackRow(
    track: Track,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    isCurrent: Boolean = false,
    onMenuClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val stage = HakaiTheme.decor.stage
    val names = rememberTrackNames(track)
    // Stage marks the playing row with the song's own colour, as the web app does.
    val currentColor = if (stage) LocalPlayingAccent.current else MaterialTheme.colorScheme.onSurface
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = HakaiTheme.spacing.sm, horizontal = HakaiTheme.spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(HakaiTheme.spacing.md),
    ) {
        Artwork(
            url = track.thumbnailUrl,
            fallbackText = track.title,
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.size(if (stage) 48.dp else 52.dp),
        )

        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(HakaiTheme.spacing.xs),
            ) {
                if (isCurrent) {
                    Icon(
                        imageVector = Icons.Filled.GraphicEq,
                        contentDescription = null,
                        tint = currentColor,
                        modifier = Modifier.size(14.dp),
                    )
                }
                Text(
                    text = names.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                    color = if (isCurrent) currentColor else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = subtitle ?: names.artist,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        when {
            trailing != null -> trailing()

            onMenuClick != null -> IconButton(
                onClick = onMenuClick,
                modifier = Modifier.size(HakaiTheme.spacing.minTouchTarget),
            ) {
                Icon(
                    imageVector = Icons.Filled.MoreVert,
                    contentDescription = stringResource(R.string.cd_track_actions, track.title),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            else -> IconButton(
                onClick = onClick,
                modifier = Modifier.size(HakaiTheme.spacing.minTouchTarget),
            ) {
                Icon(
                    imageVector = Icons.Filled.PlayArrow,
                    contentDescription = stringResource(R.string.cd_play),
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}
