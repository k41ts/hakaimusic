package com.hakai.music.presentation.components

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.animation.core.AnimationVector2D
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Velocity
import kotlin.math.abs
import com.hakai.music.R
import com.hakai.music.domain.model.PlaybackState
import com.hakai.music.domain.model.PlaybackStatus
import com.hakai.music.presentation.messageRes
import com.hakai.music.presentation.theme.HakaiTheme
import com.hakai.music.presentation.theme.LocalPlayingAccent
import com.hakai.music.presentation.theme.PillShape
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/**
 * The persistent player strip that sits above the navigation pill. It carries a thin progress rule
 * along its bottom edge so position is visible without opening the full player.
 *
 * A drag in any of three directions — down, left or right — closes the listening session: [onClose]
 * stops the audio, empties the queue and takes the notification and lock-screen controls with it.
 * It is an "I'm done" gesture, not a "hide this" one, so the strip must never leave while the audio
 * keeps going behind it.
 *
 * The strip follows the finger, and the gesture has exactly two endings: past the distance or
 * velocity threshold it flies off the way it was pushed and closes, and short of it springs back to
 * rest. It is never left sitting at some in-between offset.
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
    val names = rememberTrackNames(track)
    val stage = HakaiTheme.decor.stage
    val playing = LocalPlayingAccent.current
    val isBuffering = state.status == PlaybackStatus.BUFFERING
    val progress = if (state.durationMs > 0L) {
        (state.positionMs.toFloat() / state.durationMs).coerceIn(0f, 1f)
    } else {
        0f
    }

    val scope = rememberCoroutineScope()
    val offset = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    var sizePx by remember { mutableStateOf(IntSize.Zero) }
    val density = LocalDensity.current
    val closeThresholdPx = with(density) { CLOSE_DISTANCE.toPx() }
    val touchSlopPx = with(density) { TOUCH_SLOP.toPx() }

    // A new track re-arms the strip: an offset left over from a previous drag would otherwise show
    // the next track already half-swiped away.
    LaunchedEffect(track.id) { offset.snapTo(Offset.Zero) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .onSizeChanged { sizePx = it }
            .offset { IntOffset(offset.value.x.roundToInt(), offset.value.y.roundToInt()) }
            .pointerInput(track.id) {
                val velocityTracker = VelocityTracker()
                detectDragGestures(
                    onDragStart = { velocityTracker.resetTracking() },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        velocityTracker.addPosition(change.uptimeMillis, change.position)
                        scope.launch {
                            val next = offset.value + dragAmount
                            // Sideways travels freely; upward does not, because there is nothing
                            // above the strip to drag it into.
                            offset.snapTo(Offset(next.x, next.y.coerceAtLeast(0f)))
                        }
                    },
                    onDragCancel = { scope.launch { offset.animateTo(Offset.Zero) } },
                    onDragEnd = {
                        val velocity = velocityTracker.calculateVelocity()
                        scope.launch {
                            settle(offset, sizePx, closeThresholdPx, velocity, onClose)
                        }
                    },
                )
            }
            .clip(MaterialTheme.shapes.large)
            .background(if (stage) HakaiTheme.colors.surface else MaterialTheme.colorScheme.surfaceContainerHigh)
            .then(
                if (stage) Modifier else Modifier.border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.large),
            )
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
                modifier = Modifier.size(if (stage) 44.dp else 40.dp),
            )

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = names.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                // A failure replaces the artist line rather than adding a row: a track that could
                // not be started used to look exactly like one that simply was not playing yet.
                val failure = state.error.takeIf { state.status == PlaybackStatus.FAILED }
                Text(
                    text = failure?.let { stringResource(it.messageRes) } ?: names.artist,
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
                color = if (stage) playing else MaterialTheme.colorScheme.onSurface,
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
                    .background(if (stage) playing else MaterialTheme.colorScheme.onSurface),
            )
        }
    }
}

/** Far enough that a tap or a scroll nudge cannot reach it. */
/**
 * Decides how a drag ends, and guarantees it ends somewhere.
 *
 * Either the strip flies off in the direction it was pushed and the session closes, or it springs
 * back to rest. The reset is in a `finally` so that even a cancelled animation — a recomposition
 * mid-flight, a new track arriving — cannot leave the strip parked at an arbitrary offset, which is
 * what made it stick half-swiped.
 */
private suspend fun settle(
    offset: Animatable<Offset, AnimationVector2D>,
    size: IntSize,
    thresholdPx: Float,
    velocity: Velocity,
    onClose: () -> Unit,
) {
    val current = offset.value
    val horizontal = abs(current.x) >= thresholdPx || abs(velocity.x) >= CLOSE_VELOCITY
    val vertical = current.y >= thresholdPx || velocity.y >= CLOSE_VELOCITY
    // Whichever axis the finger committed to wins; a diagonal follows the larger displacement.
    val closingSideways = horizontal && (!vertical || abs(current.x) >= current.y)

    if (!horizontal && !vertical) {
        offset.animateTo(Offset.Zero, SpringSpec(dampingRatio = Spring.DampingRatioMediumBouncy))
        return
    }

    val target = if (closingSideways) {
        val direction = if (current.x < 0f || velocity.x < 0f) -1f else 1f
        Offset(direction * (size.width + thresholdPx), current.y)
    } else {
        Offset(current.x, size.height + thresholdPx)
    }
    try {
        offset.animateTo(target, tween(EXIT_DURATION_MS))
        onClose()
    } finally {
        offset.snapTo(Offset.Zero)
    }
}

private val CLOSE_DISTANCE = 72.dp

/** Below this the movement is a tap or a scroll, not a dismissal. */
private val TOUCH_SLOP = 8.dp
private val SPINNER_SIZE = 20.dp
private val SPINNER_STROKE = 2.dp

/** A flick counts even when it is short; pixels per second. */
private const val CLOSE_VELOCITY = 1_000f
private const val EXIT_DURATION_MS = 180
