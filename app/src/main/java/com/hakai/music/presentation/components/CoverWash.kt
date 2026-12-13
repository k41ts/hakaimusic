package com.hakai.music.presentation.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import coil3.compose.AsyncImage
import coil3.request.ImageRequest

/**
 * A cover blurred into a wash of its own colours, for behind Now playing, the Home billboard and
 * collection headers.
 *
 * Decoded at 24 pixels and stretched, rather than blurred at full size: a live `Modifier.blur`
 * across the whole screen is a GPU pass every frame, which on ordinary phones made the player
 * stutter. A 24-pixel image scaled up is already as soft as that blur, and costs nothing to draw.
 */
@Composable
fun CoverWash(url: String, modifier: Modifier = Modifier, alpha: Float = 0.6f) {
    val context = LocalContext.current
    val cover = remember(url) { squareCover(url, large = false) }
    val request = remember(url) {
        ImageRequest.Builder(context)
            .data(cover.url)
            .size(WASH_PX, WASH_PX)
            // Its own cache entry: otherwise Coil hands back the sharp full-size copy it already
            // holds for the same address, and the wash shows the picture instead of its colours.
            .memoryCacheKey("wash:${cover.url}")
            .build()
    }
    AsyncImage(
        model = request,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        alpha = alpha,
        filterQuality = FilterQuality.High,
        // A video thumbnail carries black bars above and below; enlarge past them, as covers do.
        modifier = modifier
            .clipToBounds()
            .then(
                if (cover.letterboxed) {
                    Modifier.graphicsLayer {
                        scaleX = LETTERBOX_WASH_SCALE
                        scaleY = LETTERBOX_WASH_SCALE
                    }
                } else {
                    Modifier
                },
            ),
    )
}

private const val WASH_PX = 24

/** The bars are a quarter of the frame's height; the wash is taller than wide, so go a bit further. */
private const val LETTERBOX_WASH_SCALE = 1.6f
