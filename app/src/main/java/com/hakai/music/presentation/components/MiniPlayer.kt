package com.hakai.music.presentation.components

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.hakai.music.R
import com.hakai.music.domain.model.PlaybackState
import com.hakai.music.domain.model.PlaybackStatus
import com.hakai.music.presentation.messageRes
import com.hakai.music.presentation.theme.HakaiTheme
import com.hakai.music.presentation.theme.PillShape
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/**
 * The persistent player strip that sits above the navigation pill. It carries a thin progress rule
 * along its bottom edge so position is visible without opening the full player.
 *
 * A downward drag closes the listening session — [onClose] stops the audio, empties the queue and
 * takes the notification and lock-screen controls with it. It is a "I'm done" gesture, not a "hide
 * this" one, so the strip must never leave while the audio keeps going behind it.
 */
@Composable
fun MiniPlayer(
    state: PlaybackState,
    onExpand: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val track = state.track ?: return
    val isBuffering = state.status == PlaybackStatus.BUFFERING
    val progress = if (state.durationMs > 0L) {
        (state.positionMs.toFloat() / state.durationMs).coerceIn(0f, 1f)
    } else {
        0f
    }

    val scope = rememberCoroutineScope()
    val offsetY = remember { Animatable(0f) }
    var heightPx by remember { mutableFloatStateOf(0f) }
    val closeThresholdPx = with(LocalDensity.current) { CLOSE_DISTANCE.toPx() }

    // A new track re-arms the strip: an offset left over from a previous drag would otherwise show
    // the next track already half-swiped away.
    LaunchedEffect(track.id) { offsetY.snapTo(0f) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .onSizeChanged { heightPx = it.height.toFloat() }
            .offset { IntOffset(0, offsetY.value.roundToInt()) }
            .draggable(
                orientation = Orientation.Vertical,
                state = rememberDraggableState { delta ->
                    // Downward only, and the strip never travels above its resting place.
                    scope.launch { offsetY.snapTo((offsetY.value + delta).coerceAtLeast(0f)) }
                },
                onDragStopped = { velocity ->
                    val closing = offsetY.value >= closeThresholdPx || velocity >= CLOSE_VELOCITY
                    if (closing) {
                        // Animating past its own height is what makes it leave rather than blink out.
                        offsetY.animateTo(maxOf(heightPx * 2f, closeThresholdPx * 2f))
                        onClose()
                        offsetY.snapTo(0f)
                    } else {
                        offsetY.animateTo(0f)
                    }
                },
            )
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.large)
            .clickable(onClick = onExpand),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = HakaiTheme.spacing.sm, vertical = HakaiTheme.spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(HakaiTheme.spacing.md),
        ) {
            Artwork(
                url = track.thumbnailUrl,
                fallbackText = track.title,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.size(40.dp),
            )

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                // A failure replaces the artist line rather than adding a row: a track that could
                // not be started used to look exactly like one that simply was not playing yet.
                val failure = state.error.takeIf { state.status == PlaybackStatus.FAILED }
                Text(
                    text = failure?.let { stringResource(it.messageRes) } ?: track.artist.orEmpty(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (failure != null) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            IconButton(
                onClick = onTogglePlayPause,
                modifier = Modifier.size(HakaiTheme.spacing.minTouchTarget),
            ) {
                if (isBuffering) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(SPINNER_SIZE),
                        strokeWidth = SPINNER_STROKE,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                } else {
                    Icon(
                        imageVector = if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = stringResource(
                            if (state.isPlaying) R.string.cd_pause else R.string.cd_play,
                        ),
                        tint = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }

            IconButton(onClick = onNext, modifier = Modifier.size(HakaiTheme.spacing.minTouchTarget)) {
                Icon(
                    imageVector = Icons.Filled.SkipNext,
                    contentDescription = stringResource(R.string.cd_next),
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
        }

        if (isBuffering) {
            // While the stream is still being resolved or refilled there is no honest progress to
            // draw, so the same strip carries the wait instead of sitting frozen.
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().height(2.dp),
                color = MaterialTheme.colorScheme.onSurface,
                trackColor = MaterialTheme.colorScheme.outlineVariant,
            )
        } else Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp)
                .background(MaterialTheme.colorScheme.outlineVariant),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(progress)
                    .height(2.dp)
                    .clip(PillShape)
                    .background(MaterialTheme.colorScheme.onSurface),
            )
        }
    }
}

/** Far enough that a tap or a scroll nudge cannot reach it. */
private val CLOSE_DISTANCE = 72.dp
private val SPINNER_SIZE = 20.dp
private val SPINNER_STROKE = 2.dp

/** A flick counts even when it is short; pixels per second. */
private const val CLOSE_VELOCITY = 1_000f
