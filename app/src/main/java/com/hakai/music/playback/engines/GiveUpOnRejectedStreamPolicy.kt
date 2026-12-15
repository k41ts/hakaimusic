package com.hakai.music.playback.engines

import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import com.hakai.music.core.logging.PlaybackTrace
import java.net.HttpURLConnection

/**
 * Stops ExoPlayer retrying a stream URL the server has refused outright.
 *
 * A `videoplayback` URL that answers 403 was minted under restrictions this app cannot satisfy, and
 * it will answer 403 to every identical retry. The default policy spends several seconds finding
 * that out, and every one of those seconds is time the WebView fallback — which can play the track
 * — is not yet starting. Giving up immediately is what turns a stalled start into a slow one.
 *
 * Everything else keeps the default behaviour: an ordinary network hiccup still deserves a retry.
 */
@UnstableApi
class GiveUpOnRejectedStreamPolicy : DefaultLoadErrorHandlingPolicy() {

    override fun getRetryDelayMsFor(info: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        // The resolver has already retried inside itself. Retrying it again here is what stacked
        // into minutes of spinner; failing now lets the screen say why and NetworkRecovery take
        // over the waiting.
        if (info.exception is StreamResolveException) return C.TIME_UNSET
        val rejected = info.exception as? HttpDataSource.InvalidResponseCodeException
        return when (rejected?.responseCode) {
            HttpURLConnection.HTTP_FORBIDDEN, HttpURLConnection.HTTP_GONE -> {
                PlaybackTrace.warn(
                    PlaybackTrace.Stage.RESOLVE_FAILED,
                    null,
                    "stream refused with ${rejected.responseCode}, not retrying",
                )
                C.TIME_UNSET
            }
            else -> super.getRetryDelayMsFor(info)
        }
    }

    /**
     * A shaky connection gets more patience than the default three tries before the player gives
     * up; with the backing-off delay this rides out roughly half a minute of dropouts.
     */
    override fun getMinimumLoadableRetryCount(dataType: Int): Int = NETWORK_RETRIES

    private companion object {
        const val NETWORK_RETRIES = 8
    }
}
