package com.hakai.music.playback

import android.net.Uri
import android.os.Bundle
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.hakai.music.domain.model.Track
import com.hakai.music.domain.model.TrackSource

/**
 * Internal scheme handed to the player. The real stream URL is resolved lazily when the item is
 * opened, so nothing expires while it sits further down the queue.
 */
const val HAKAI_TRACK_SCHEME = "hakai"

private const val EXTRA_SOURCE = "hakai.source"
private const val EXTRA_CHANNEL_ID = "hakai.channelId"
private const val EXTRA_DURATION_MS = "hakai.durationMs"
private const val EXTRA_SUGGESTED = "hakai.suggested"

fun trackUri(trackId: String): Uri = "$HAKAI_TRACK_SCHEME://track/$trackId".toUri()

fun trackIdFromUri(uri: Uri): String? =
    if (uri.scheme == HAKAI_TRACK_SCHEME) uri.lastPathSegment?.takeIf { it.isNotBlank() } else null

/**
 * [suggested] marks a song Up next added on its own rather than one the listener queued, so a change
 * of Up next's mode can swap exactly those.
 */
fun Track.toMediaItem(suggested: Boolean = false): MediaItem {
    val extras = Bundle().apply {
        if (suggested) putBoolean(EXTRA_SUGGESTED, true)
        putString(EXTRA_SOURCE, source.name)
        channelId?.let { putString(EXTRA_CHANNEL_ID, it) }
        durationMs?.let { putLong(EXTRA_DURATION_MS, it) }
    }
    return MediaItem.Builder()
        .setMediaId(id)
        .setUri(trackUri(id))
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setArtist(artist)
                .setArtworkUri(thumbnailUrl?.toUri())
                .setIsBrowsable(false)
                .setIsPlayable(true)
                .setExtras(extras)
                .build(),
        )
        .build()
}

val MediaItem.isSuggested: Boolean
    get() = mediaMetadata.extras?.getBoolean(EXTRA_SUGGESTED) == true

fun MediaItem.toTrack(): Track {
    val extras = mediaMetadata.extras
    return Track(
        id = mediaId,
        title = mediaMetadata.title?.toString().orEmpty(),
        artist = mediaMetadata.artist?.toString(),
        channelId = extras?.getString(EXTRA_CHANNEL_ID),
        thumbnailUrl = mediaMetadata.artworkUri?.toString(),
        durationMs = extras?.getLong(EXTRA_DURATION_MS)?.takeIf { it > 0L },
        source = extras?.getString(EXTRA_SOURCE)
            ?.let { stored -> TrackSource.entries.firstOrNull { it.name == stored } }
            ?: TrackSource.YOUTUBE,
        addedAt = null,
    )
}
