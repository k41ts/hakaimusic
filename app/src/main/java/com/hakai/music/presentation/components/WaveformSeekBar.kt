package com.hakai.music.presentation.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * The seek control from the visual reference: a bar chart instead of a track line.
 *
 * The bar heights are a stable pseudo-random silhouette seeded from [seed] — a streaming URL gives
 * us no decoded PCM to analyse, so this is deliberately decorative and never claims to be the real
 * amplitude envelope. Position, not shape, is the information the control carries.
 */
@Composable
fun WaveformSeekBar(
    positionMs: Long,
    durationMs: Long,
    seed: String,
    onSeek: (Long) -> Unit,
    contentDescription: String,
    modifier: Modifier = Modifier,
    height: Dp = 44.dp,
    barWidth: Dp = 2.dp,
    barGap: Dp = 2.dp,
) {
    val density = LocalDensity.current
    var dragFraction by remember(seed) { mutableFloatStateOf(-1f) }

    val playedColor = MaterialTheme.colorScheme.onSurface
    val pendingColor = MaterialTheme.colorScheme.outline

    val progress = when {
        dragFraction >= 0f -> dragFraction
        durationMs > 0L -> (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)
        else -> 0f
    }

    fun seekTo(fraction: Float) {
        if (durationMs > 0L) onSeek((durationMs * fraction.coerceIn(0f, 1f)).toLong())
    }

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .semantics {
                this.contentDescription = contentDescription
                progressBarRangeInfo = ProgressBarRangeInfo(progress, 0f..1f)
            }
            .pointerInput(seed, durationMs) {
                detectTapGestures { offset ->
                    seekTo(offset.x / size.width)
                }
            }
            .pointerInput(seed, durationMs) {
                detectHorizontalDragGestures(
                    onDragStart = { offset -> dragFraction = (offset.x / size.width).coerceIn(0f, 1f) },
                    onDragEnd = {
                        if (dragFraction >= 0f) seekTo(dragFraction)
                        dragFraction = -1f
                    },
                    onDragCancel = { dragFraction = -1f },
                ) { change, _ ->
                    dragFraction = (change.position.x / size.width).coerceIn(0f, 1f)
                }
            },
    ) {
        val stepPx = with(density) { (barWidth + barGap).toPx() }
        val barPx = with(density) { barWidth.toPx() }
        val barCount = (size.width / stepPx).roundToInt().coerceAtLeast(1)
        val amplitudes = waveformAmplitudes(seed, barCount)
        val playedBars = (barCount * progress).roundToInt()

        amplitudes.forEachIndexed { index, amplitude ->
            val barHeight = size.height * amplitude
            val x = index * stepPx + barPx / 2f
            val top = (size.height - barHeight) / 2f
            drawLine(
                color = if (index < playedBars) playedColor else pendingColor,
                start = Offset(x, top),
                end = Offset(x, top + barHeight),
                strokeWidth = barPx,
                cap = StrokeCap.Square,
            )
        }

        val cursorX = (size.width * progress).coerceIn(0f, size.width)
        drawLine(
            color = playedColor,
            start = Offset(cursorX, 0f),
            end = Offset(cursorX, size.height),
            strokeWidth = barPx,
            cap = StrokeCap.Square,
        )
    }
}

/**
 * Deterministic per-seed silhouette: the same track always draws the same waveform, so the control
 * does not shimmer on recomposition.
 */
internal fun waveformAmplitudes(seed: String, count: Int): FloatArray {
    val random = Random(seed.hashCode())
    return FloatArray(count) { index ->
        val envelope = 0.35f + 0.4f * abs(sin(index * 0.21f))
        (envelope + random.nextFloat() * 0.3f).coerceIn(0.12f, 1f)
    }
}
