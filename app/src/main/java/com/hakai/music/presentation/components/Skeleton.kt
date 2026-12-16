package com.hakai.music.presentation.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.hakai.music.presentation.theme.HakaiTheme
import com.hakai.music.presentation.theme.rememberMotionScale

/**
 * Grey stand-ins in the shape of what is coming, with one soft band of light passing over them.
 *
 * A screen that loads its sections draws them as these while it waits, so the page has its layout
 * from the first frame and the real covers and titles land where the eye already is, instead of a
 * spinner in an empty page that jumps when everything arrives. With animations turned off in
 * Android's settings the band stands still.
 */
@Composable
fun SkeletonBlock(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(6.dp),
) {
    val base = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
    val light = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f)
    val moving = rememberMotionScale() > 0f
    val progress by if (moving) {
        rememberInfiniteTransition(label = "skeleton").animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(SWEEP_MS, easing = LinearEasing), RepeatMode.Restart),
            label = "sweep",
        )
    } else {
        remember { mutableFloatStateOf(0.5f) }
    }
    Box(
        modifier
            .clip(shape)
            .background(base)
            .drawWithCache {
                // At least 240px wide, so a short line gets a soft glow rather than a hard stripe.
                val band = size.width.coerceAtLeast(240f)
                onDrawBehind {
                    val x = -band + progress * (size.width + band * 2)
                    drawRect(
                        Brush.linearGradient(
                            colors = listOf(base, light, base),
                            start = Offset(x, 0f),
                            end = Offset(x + band, size.height),
                        ),
                    )
                }
            },
    )
}

/** A line of text that has not arrived: [width] of its row, one line of [height] tall. */
@Composable
fun SkeletonLine(width: Float, modifier: Modifier = Modifier, height: Dp = 12.dp) {
    SkeletonBlock(modifier.fillMaxWidth(width).height(height), RoundedCornerShape(height / 2))
}

/** A song row while it loads: cover, title, artist. Same height as [TrackRow]. */
@Composable
fun TrackRowSkeleton(modifier: Modifier = Modifier, cover: Dp = 48.dp) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = HakaiTheme.spacing.sm, horizontal = HakaiTheme.spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SkeletonBlock(Modifier.size(cover), MaterialTheme.shapes.small)
        Spacer(Modifier.width(HakaiTheme.spacing.md))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SkeletonLine(0.62f, height = 13.dp)
            SkeletonLine(0.38f, height = 11.dp)
        }
    }
}

/** A titled row of square cards while it loads. */
@Composable
fun ShelfSkeleton(card: Dp, gutter: Dp, modifier: Modifier = Modifier, cards: Int = 3) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SkeletonLine(0.42f, Modifier.padding(horizontal = gutter), height = 18.dp)
        // Cards keep their size and run off the edge like the real shelf, instead of being squeezed
        // to fit: a row that cannot be scrolled by hand, only clipped.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState(), enabled = false)
                .padding(PaddingValues(start = gutter)),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            repeat(cards) {
                Column(Modifier.width(card), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SkeletonBlock(Modifier.size(card), MaterialTheme.shapes.small)
                    SkeletonLine(0.85f, height = 13.dp)
                    SkeletonLine(0.55f, height = 11.dp)
                }
            }
        }
    }
}

/** What a loading section says to a screen reader: the shapes themselves say nothing. */
fun Modifier.loadingSemantics(label: String): Modifier = semantics { contentDescription = label }

private const val SWEEP_MS = 1_300
