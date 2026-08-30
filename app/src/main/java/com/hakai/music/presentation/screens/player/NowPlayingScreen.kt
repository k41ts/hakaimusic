package com.hakai.music.presentation.screens.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hakai.music.R
import com.hakai.music.core.util.formatDuration
import com.hakai.music.core.util.formatRemaining
import com.hakai.music.domain.model.PlaybackState
import com.hakai.music.domain.model.RepeatMode
import com.hakai.music.presentation.PlaybackViewModel
import com.hakai.music.presentation.components.Artwork
import com.hakai.music.presentation.components.EmptyState
import com.hakai.music.presentation.components.ScreenHeader
import com.hakai.music.presentation.components.WaveformSeekBar
import com.hakai.music.presentation.theme.HakaiTheme

@Composable
fun NowPlayingScreen(
    onBack: () -> Unit,
    onOpenQueue: () -> Unit,
    viewModel: PlaybackViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val isFavorite by viewModel.isCurrentTrackFavorite.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = HakaiTheme.spacing.screenPadding),
        verticalArrangement = Arrangement.spacedBy(HakaiTheme.spacing.lg),
    ) {
        ScreenHeader(
            title = "Now Playing",
            onBack = onBack,
            trailing = {
                IconButton(
                    onClick = viewModel::toggleFavorite,
                    enabled = state.track != null,
                    modifier = Modifier.size(HakaiTheme.spacing.minTouchTarget),
                ) {
                    Icon(
                        imageVector = if (isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                        contentDescription = stringResource(
                            if (isFavorite) R.string.cd_unfavorite else R.string.cd_favorite,
                        ),
                        tint = MaterialTheme.colorScheme.onBackground,
                    )
                }
            },
        )

        val track = state.track
        if (track == null) {
            EmptyState(stringResource(R.string.state_nothing_here))
            return@Column
        }

        Artwork(
            url = track.thumbnailUrl,
            fallbackText = track.title,
            shape = CircleShape,
            contentDescription = stringResource(R.string.cd_artwork),
            modifier = Modifier
                .fillMaxWidth(ARTWORK_WIDTH_FRACTION)
                .aspectRatio(1f)
                .align(Alignment.CenterHorizontally),
        )

        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(HakaiTheme.spacing.xs),
        ) {
            Text(
                text = track.title,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onBackground,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = track.artist.orEmpty(),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        WaveformSeekBar(
            positionMs = state.positionMs,
            durationMs = state.durationMs,
            seed = track.id,
            onSeek = viewModel::seekTo,
            contentDescription = stringResource(R.string.cd_seek_bar),
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = formatDuration(state.positionMs),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = formatRemaining(state.positionMs, state.durationMs),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        TransportControls(
            state = state,
            onShuffle = viewModel::toggleShuffle,
            onPrevious = viewModel::previous,
            onTogglePlayPause = viewModel::togglePlayPause,
            onNext = viewModel::next,
            onRepeat = viewModel::cycleRepeatMode,
            onOpenQueue = onOpenQueue,
        )
    }
}

@Composable
private fun TransportControls(
    state: PlaybackState,
    onShuffle: () -> Unit,
    onPrevious: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onNext: () -> Unit,
    onRepeat: () -> Unit,
    onOpenQueue: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        ToggleIconButton(
            active = state.shuffleEnabled,
            icon = Icons.Filled.Shuffle,
            contentDescription = stringResource(R.string.cd_shuffle),
            onClick = onShuffle,
        )

        IconButton(onClick = onPrevious, modifier = Modifier.size(HakaiTheme.spacing.minTouchTarget)) {
            Icon(
                imageVector = Icons.Filled.SkipPrevious,
                contentDescription = stringResource(R.string.cd_previous),
                tint = MaterialTheme.colorScheme.onBackground,
            )
        }

        IconButton(
            onClick = onTogglePlayPause,
            modifier = Modifier
                .size(PLAY_BUTTON_SIZE)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary),
        ) {
            Icon(
                imageVector = if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                contentDescription = stringResource(
                    if (state.isPlaying) R.string.cd_pause else R.string.cd_play,
                ),
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(PLAY_ICON_SIZE),
            )
        }

        IconButton(onClick = onNext, modifier = Modifier.size(HakaiTheme.spacing.minTouchTarget)) {
            Icon(
                imageVector = Icons.Filled.SkipNext,
                contentDescription = stringResource(R.string.cd_next),
                tint = MaterialTheme.colorScheme.onBackground,
            )
        }

        ToggleIconButton(
            active = state.repeatMode != RepeatMode.OFF,
            icon = if (state.repeatMode == RepeatMode.ONE) Icons.Filled.RepeatOne else Icons.Filled.Repeat,
            contentDescription = stringResource(R.string.cd_repeat),
            onClick = onRepeat,
        )

        IconButton(onClick = onOpenQueue, modifier = Modifier.size(HakaiTheme.spacing.minTouchTarget)) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.QueueMusic,
                contentDescription = stringResource(R.string.cd_queue),
                tint = MaterialTheme.colorScheme.onBackground,
            )
        }
    }
}

/**
 * Active state is carried by both the tint and an underline rule, so it survives the monochrome
 * palette where a colour change alone would be nearly invisible.
 */
@Composable
private fun ToggleIconButton(
    active: Boolean,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
) {
    IconButton(onClick = onClick, modifier = Modifier.size(HakaiTheme.spacing.minTouchTarget)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = if (active) {
                    MaterialTheme.colorScheme.onBackground
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            if (active) {
                Text(
                    text = "—",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                )
            }
        }
    }
}

private const val ARTWORK_WIDTH_FRACTION = 0.72f
private val PLAY_BUTTON_SIZE = 72.dp
private val PLAY_ICON_SIZE = 36.dp
