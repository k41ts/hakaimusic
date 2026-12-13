package com.hakai.music.presentation.theme

import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

/**
 * How long this device's user wants animations to last.
 *
 * Android already asks the question — Settings → Accessibility → Remove animations, and the
 * developer options animation scales — and stores the answer in
 * [Settings.Global.ANIMATOR_DURATION_SCALE]. Reading it is better than adding an in-app toggle
 * beside it: someone who has turned animations off system-wide has already said what they want,
 * and should not have to say it again here.
 *
 * A scale of `0` means no animation at all, and every duration multiplied by it becomes an instant
 * change rather than a movement.
 */
@Composable
fun rememberMotionScale(): Float {
    val resolver = LocalContext.current.contentResolver
    return remember(resolver) {
        // Some devices report this as unset rather than 1. Absent is not "no animations".
        val scale = Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        scale.coerceIn(0f, MAX_SCALE)
    }
}

/** @return [durationMs] adjusted for [scale], never negative. */
fun scaledDuration(durationMs: Int, scale: Float): Int = (durationMs * scale).toInt().coerceAtLeast(0)

/** Developer options offer up to 10×; past that something has gone wrong, not slow. */
private const val MAX_SCALE = 10f
