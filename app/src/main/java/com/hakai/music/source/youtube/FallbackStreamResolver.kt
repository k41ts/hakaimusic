package com.hakai.music.source.youtube

import com.hakai.music.core.error.AppException
import com.hakai.music.core.logging.HakaiLog
import com.hakai.music.core.logging.LogArea
import com.hakai.music.core.logging.PlaybackTrace
import com.hakai.music.di.DirectResolver
import com.hakai.music.di.PageResolver
import com.hakai.music.source.api.ResolvePurpose
import com.hakai.music.source.api.ResolvedStream
import com.hakai.music.source.api.StreamResolver
import java.io.IOException
import java.net.UnknownHostException
import kotlinx.coroutines.delay
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Tries the direct InnerTube resolve first and falls back to the page-driven one.
 *
 * The order matters both ways. Direct first, because it needs no WebView and so returns a URL that
 * ExoPlayer and the downloader can both use — and because audio taken from a stream URL carries
 * none of the ads the watch page's own player inserts. The WebView resolver stays behind it
 * untouched, so anything the VR client refuses (and every case that made the page path necessary)
 * still resolves exactly as it does today.
 */
@Singleton
class FallbackStreamResolver @Inject constructor(
    @param:DirectResolver private val direct: StreamResolver,
    @param:PageResolver private val page: StreamResolver,
) : StreamResolver {

    override suspend fun resolve(trackId: String, purpose: ResolvePurpose): ResolvedStream =
        try {
            direct.resolve(trackId, purpose)
        } catch (failure: AppException) {
            PlaybackTrace.warn(
                PlaybackTrace.Stage.RESOLVE_FAILED,
                trackId,
                "direct resolve failed (${failure.error}), trying the page",
            )
            page.resolve(trackId, purpose)
        } catch (failure: IOException) {
            // The direct path is one HTTP call, so a transport failure is the common way it loses.
            // On a shaky connection one more try usually lands, and it is far cheaper than loading
            // the watch page. With no connection at all the page cannot load either, so the failure
            // goes up as it is and playback waits for the network.
            // No DNS means no network at all: say so now instead of after a retry.
            if (failure is UnknownHostException) throw failure
            HakaiLog.warn(LogArea.RESOLVE, "direct resolve transport failure", failure)
            PlaybackTrace.warn(PlaybackTrace.Stage.RESOLVE_FAILED, trackId, "direct resolve I/O failure")
            delay(RETRY_DELAY_MS)
            try {
                direct.resolve(trackId, purpose)
            } catch (again: IOException) {
                // Twice in a row every identity failed on the wire: the connection is the problem.
                // The watch page rides the same connection and would only add its own long wait
                // before failing too, so this goes up as the network failure it is.
                throw again
            } catch (again: AppException) {
                page.resolve(trackId, purpose)
            }
        }

    override suspend fun invalidate(trackId: String) {
        direct.invalidate(trackId)
        page.invalidate(trackId)
    }

    private companion object {
        const val RETRY_DELAY_MS = 1_200L
    }
}
