package com.hakai.music.presentation.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.hakai.music.presentation.theme.HakaiTheme

/** Desaturates artwork so photography joins the monochrome system instead of fighting it. */
private val GrayscaleFilter = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })

private val VIDEO_THUMB = Regex("""^https?://i\d?\.ytimg\.com/vi(?:_webp)?/([\w-]{6,})/""")
private val SIZED_ART = Regex("""=w\d+-h\d+[^/]*$""")

/** hqdefault is 4:3 with black bars above and below the 16:9 frame; scaling by 4/3 crops them. */
private const val LETTERBOX_SCALE = 1.34f

/**
 * What to load for a square cover. Album art (googleusercontent) is asked for at a square size; a
 * video thumbnail is cropped to its centre — the 720p frame for large covers, which has no bars,
 * or the always-present hqdefault, scaled past its bars.
 */
internal data class SquareCover(val url: String, val letterboxed: Boolean)

internal fun squareCover(url: String, large: Boolean, fallback: Boolean = false): SquareCover {
    VIDEO_THUMB.find(url)?.let { match ->
        val id = match.groupValues[1]
        return if (large && !fallback) {
            SquareCover("https://i.ytimg.com/vi/$id/hq720.jpg", letterboxed = false)
        } else {
            SquareCover("https://i.ytimg.com/vi/$id/hqdefault.jpg", letterboxed = true)
        }
    }
    if (SIZED_ART.containsMatchIn(url)) {
        val px = if (large) 720 else 226
        return SquareCover(url.replace(SIZED_ART, "=w$px-h$px-l90-rj"), letterboxed = false)
    }
    return SquareCover(url, letterboxed = false)
}

/**
 * @param contentDescription null marks the artwork as decorative, which is correct whenever the
 * track title is already announced by the surrounding row.
 * @param large asks for the high-resolution picture (the full player's cover, the Home billboard).
 */
@Composable
fun Artwork(
    url: String?,
    fallbackText: String,
    shape: Shape,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    large: Boolean = false,
) {
    val bordered = HakaiTheme.decor.borderedArtwork
    Box(
        modifier = modifier
            .clip(shape)
            .then(if (bordered) Modifier.border(1.dp, MaterialTheme.colorScheme.outline, shape) else Modifier)
            .then(
                if (contentDescription == null) Modifier.clearAndSetSemantics {} else Modifier,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (url.isNullOrBlank()) {
            // A tile behind the initials, so an empty playlist reads as a cover and not loose text.
            Box(Modifier.matchParentSize().background(HakaiTheme.colors.elevatedSurface))
            Text(
                text = fallbackText.take(2).uppercase(),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            // An old upload has no 720p frame; the small one always exists.
            var failedLarge by remember(url) { mutableStateOf(false) }
            val cover = squareCover(url, large, fallback = failedLarge)
            AsyncImage(
                model = cover.url,
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                colorFilter = if (HakaiTheme.grayscaleArtwork) GrayscaleFilter else null,
                onError = { if (large && !failedLarge) failedLarge = true },
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (cover.letterboxed) {
                            Modifier.graphicsLayer {
                                scaleX = LETTERBOX_SCALE
                                scaleY = LETTERBOX_SCALE
                            }
                        } else {
                            Modifier
                        },
                    ),
            )
        }
    }
}
