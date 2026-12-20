package com.hakai.music.playback.engines

import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import com.hakai.music.core.logging.PlaybackTrace
import java.util.concurrent.ConcurrentHashMap

/**
 * Decides when a failed read is worth repeating.
 *
 * A refused URL (403 and friends) is never asked again: [ResolvingStreamDataSourceFactory] has
 * already forgotten it, so the retry opens a newly resolved one and the song carries on from the
 * same byte. That is what a phone moving between Wi-Fi and mobile data needs mid-song. Only when
 * new URLs keep being refused too does this give up, quickly, so the WebView fallback can start.
 *
 * Everything else keeps the default behaviour: an ordinary network hiccup still deserves a retry.
 */
@UnstableApi
class GiveUpOnRejectedStreamPolicy : DefaultLoadErrorHandlingPolicy() {

    /**
     * Refusals per load, counted apart from [LoadErrorHandlingPolicy.LoadErrorInfo.errorCount]: a
     * network switch fails a few connections first, and those must not use up the new URLs.
     */
    private val refusals = ConcurrentHashMap<Long, Int>()

    override fun onLoadTaskConcluded(loadTaskId: Long) {
        refusals.remove(loadTaskId)
    }

    override fun getRetryDelayMsFor(info: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        // The resolver has already retried inside itself. Retrying it again here is what stacked
        // into minutes of spinner; failing now lets the screen say why and NetworkRecovery take
        // over the waiting.
        if (info.exception is StreamResolveException) return C.TIME_UNSET
        val rejected = info.exception as? HttpDataSource.InvalidResponseCodeException
        if (rejected == null || rejected.responseCode !in STALE_URL_CODES) return super.getRetryDelayMsFor(info)
        val task = info.loadEventInfo.loadTaskId
        // A count of one means the load had been making progress again since its last error.
        val refused = if (info.errorCount == 1) 1 else (refusals[task] ?: 0) + 1
        refusals[task] = refused
        if (refused <= FRESH_URL_RETRIES) return FRESH_URL_DELAY_MS
        PlaybackTrace.warn(
            PlaybackTrace.Stage.RESOLVE_FAILED,
            null,
            "new urls refused with ${rejected.responseCode} too, giving up",
        )
        return C.TIME_UNSET
    }

    /**
     * A shaky connection gets more patience than the default three tries before the player gives
     * up; with the backing-off delay this rides out roughly half a minute of dropouts.
     */
    override fun getMinimumLoadableRetryCount(dataType: Int): Int = NETWORK_RETRIES

    private companion object {
        const val NETWORK_RETRIES = 8
        const val FRESH_URL_RETRIES = 2
        const val FRESH_URL_DELAY_MS = 250L
    }
}
