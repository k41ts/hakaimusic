package com.hakai.music.presentation.theme

import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.ColorUtils
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The playing song's own colour. It marks only what is playing — the seek fill, the playing row's
 * title, the equaliser — and never goes on buttons, tabs or navigation (web/DESIGN.md).
 */
val LocalPlayingAccent = staticCompositionLocalOf { StagePalette.Lime }

private val cache = HashMap<String, Color>()

/**
 * Reads the cover at [url] and returns its most saturated common hue, lifted to a lightness that
 * reads on black. Grey covers, and covers that fail to load, give the brand lime instead.
 */
@Composable
fun rememberCoverAccent(url: String?): Color {
    val context = LocalContext.current
    var accent by remember { mutableStateOf(url?.let { cache[it] } ?: StagePalette.Lime) }
    LaunchedEffect(url) {
        if (url == null) {
            accent = StagePalette.Lime
            return@LaunchedEffect
        }
        cache[url]?.let {
            accent = it
            return@LaunchedEffect
        }
        val request = ImageRequest.Builder(context)
            .data(url)
            .size(32, 18)
            .allowHardware(false) // the pixels have to be readable
            .build()
        val result = SingletonImageLoader.get(context).execute(request)
        val bitmap = (result as? SuccessResult)?.image?.toBitmap()
        val hue = bitmap?.let { withContext(Dispatchers.Default) { dominantHue(it) } } ?: StagePalette.Lime
        cache[url] = hue
        accent = hue
    }
    return accent
}

/** 12 hue buckets weighted by saturation, so a small vivid patch beats a large dull field. */
private fun dominantHue(bitmap: Bitmap): Color? {
    val weights = FloatArray(12)
    val hsl = FloatArray(3)
    val pixels = IntArray(bitmap.width * bitmap.height)
    bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
    for (pixel in pixels) {
        ColorUtils.colorToHSL(pixel, hsl)
        val (h, s, l) = Triple(hsl[0], hsl[1], hsl[2])
        if (s < 0.25f || l < 0.12f || l > 0.92f) continue
        weights[(h / 30f).toInt() % 12] += s
    }
    val best = weights.indices.maxBy { weights[it] }
    if (weights[best] <= 6f) return null
    // Fixed saturation and lightness: every hue at 70% / 66% holds 6:1 or better on black.
    return Color(ColorUtils.HSLToColor(floatArrayOf(best * 30f + 15f, 0.70f, 0.66f)))
}
