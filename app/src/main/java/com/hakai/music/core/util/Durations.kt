package com.hakai.music.core.util

import java.util.Locale
import kotlin.time.Duration.Companion.milliseconds

/** Formats a duration as m:ss, or h:mm:ss once it passes an hour. */
fun formatDuration(millis: Long): String {
    if (millis <= 0L) return "0:00"
    val duration = millis.milliseconds
    val hours = duration.inWholeHours
    val minutes = duration.inWholeMinutes % 60
    val seconds = duration.inWholeSeconds % 60
    return if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%d:%02d", duration.inWholeMinutes, seconds)
    }
}

/** Formats the time left on a track, matching the trailing readout on the player screen. */
fun formatRemaining(positionMs: Long, durationMs: Long): String {
    val remaining = (durationMs - positionMs).coerceAtLeast(0L)
    // "-0:00" reads as a bug at the end of a track, so the sign is dropped once nothing is left.
    return if (remaining <= 0L) formatDuration(0L) else "-" + formatDuration(remaining)
}
