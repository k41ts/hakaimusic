package com.hakai.music.source.youtube

import com.hakai.music.core.error.AppException
import com.hakai.music.core.logging.HakaiLog
import com.hakai.music.core.logging.LogArea
import com.hakai.music.core.logging.PlaybackTrace
import com.hakai.music.di.ApplicationScope
import com.hakai.music.di.DirectResolver
import com.hakai.music.di.PageResolver
import com.hakai.music.playback.loudness.TrackLoudness
import com.hakai.music.source.api.ResolvePurpose
import com.hakai.music.source.api.ResolvedStream
import com.hakai.music.source.api.StreamResolver
import java.io.IOException
import java.net.UnknownHostException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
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
 *
 * Between the two, for playback only, come [OtherUploads] of the same song: the page's player tends
 * to stop about a minute in, where another upload's stream plays through.
 */
@Singleton
class FallbackStreamResolver @Inject constructor(
    @param:DirectResolver private val direct: StreamResolver,
    @param:PageResolver private val page: StreamResolver,
    private val otherUploads: OtherUploads,
    @param:ApplicationScope private val scope: CoroutineScope,
) : StreamResolver {

    override suspend fun resolve(trackId: String, purpose: ResolvePurpose): ResolvedStream {
        if (purpose == ResolvePurpose.PLAYBACK && otherUploads.isDistrusted(trackId)) {
            otherUpload(trackId)?.let { return it }
        }
        return try {
            direct.resolve(trackId, purpose)
        } catch (failure: AppException) {
            PlaybackTrace.warn(
                PlaybackTrace.Stage.RESOLVE_FAILED,
                trackId,
                "direct resolve failed (${failure.error}), trying another upload, then the page",
            )
            instead(trackId, purpose)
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
                instead(trackId, purpose)
            }
        }
    }

    private suspend fun instead(trackId: String, purpose: ResolvePurpose): ResolvedStream =
        (if (purpose == ResolvePurpose.PLAYBACK) otherUpload(trackId) else null) ?: page.resolve(trackId, purpose)

    /** Null when there is none, or none that plays: the caller then goes on as without it. */
    private suspend fun otherUpload(trackId: String): ResolvedStream? {
        // In a scope of its own, because a request already under way does not stop for a timeout:
        // the wait has to end on time even when the request does not.
        val attempt = scope.async { runCatching { findOtherUpload(trackId) } }
        return withTimeoutOrNull(OTHER_UPLOAD_MS) { attempt.await() }?.getOrThrow()
    }

    private suspend fun findOtherUpload(trackId: String): ResolvedStream? {
        val ids = otherUploads.of(trackId)
        for (id in ids) {
            val stream = try {
                direct.resolve(id, ResolvePurpose.PLAYBACK)
            } catch (failure: AppException) {
                PlaybackTrace.warn(PlaybackTrace.Stage.RESOLVE_FAILED, trackId, "upload $id refused (${failure.error})")
                continue
            }
            PlaybackTrace.log(PlaybackTrace.Stage.STREAM_READY, trackId, "from another upload, $id")
            otherUploads.settle(trackId, played = id)
            TrackLoudness.copy(from = id, to = trackId)
            return stream
        }
        if (ids.isNotEmpty()) otherUploads.settle(trackId, played = null)
        return null
    }

    override suspend fun invalidate(trackId: String) {
        direct.invalidate(trackId)
        // Only looked up when it is in use: a refusal of the song's own URL must not start a search.
        otherUploads.playing(trackId)?.let { direct.invalidate(it) }
        page.invalidate(trackId)
    }

    private companion object {
        const val RETRY_DELAY_MS = 1_200L

        /** Leaves the page enough of the player's overall resolve deadline. */
        const val OTHER_UPLOAD_MS = 10_000L
    }
}
