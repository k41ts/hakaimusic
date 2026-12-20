package com.hakai.music.playback.engines

import android.content.Context
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import com.hakai.music.core.error.AppError
import com.hakai.music.core.error.AppException
import com.hakai.music.core.logging.HakaiLog
import com.hakai.music.core.logging.LogArea
import com.hakai.music.core.logging.PlaybackTrace
import com.hakai.music.playback.trackIdFromUri
import com.hakai.music.source.api.ResolvePurpose
import com.hakai.music.source.api.StreamResolver
import androidx.core.net.toUri
import java.io.IOException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient

/**
 * Turns `hakai://track/<id>` into a real stream URL at the moment the player opens the item.
 *
 * Resolving late is what keeps a long queue valid: stream URLs expire, so resolving the whole queue
 * up front would guarantee failures further down it.
 */
@UnstableApi
class ResolvingStreamDataSourceFactory(
    context: Context,
    okHttpClient: OkHttpClient,
    private val streamResolver: StreamResolver,
) : DataSource.Factory {

    /**
     * Dispatches on the resolved scheme, so a downloaded track resolving to a local `file:` URI
     * opens off disk while everything else still goes out over the same OkHttp stack.
     */
    private val upstreamFactory =
        DefaultDataSource.Factory(context, OkHttpDataSource.Factory(streamingClient(okHttpClient)))

    override fun createDataSource(): DataSource =
        TrackDataSource(upstreamFactory.createDataSource())

    /**
     * One song's source. The player keeps using the same one when it reopens after a dropped
     * connection, which is what lets it notice two things the resolver alone cannot: that the URL
     * was refused, and that a fresh URL is for a different file than the one half read.
     */
    private inner class TrackDataSource(
        upstream: DataSource,
        private val opened: OpenedFile = OpenedFile(),
        private val source: ResolvingDataSource = ResolvingDataSource(upstream) { resolve(it, opened) },
    ) : DataSource by source {

        override fun open(dataSpec: DataSpec): Long = try {
            source.open(dataSpec)
        } catch (refused: HttpDataSource.InvalidResponseCodeException) {
            val trackId = trackIdFromUri(dataSpec.uri)
            if (trackId != null && refused.responseCode in STALE_URL_CODES) {
                // Typically the phone changed networks: the next open asks for a new URL.
                PlaybackTrace.warn(PlaybackTrace.Stage.RESOLVE_FAILED, trackId, "url refused with ${refused.responseCode}, forgetting it")
                runBlocking { streamResolver.invalidate(trackId) }
            }
            throw refused
        }
    }

    private class OpenedFile(var itag: Int? = null, var contentLength: Long? = null)

    private fun resolve(dataSpec: DataSpec, opened: OpenedFile): DataSpec {
        val trackId = trackIdFromUri(dataSpec.uri)
        PlaybackTrace.log(
            PlaybackTrace.Stage.DATASPEC_IN,
            trackId,
            "scheme=${dataSpec.uri.scheme} position=${dataSpec.position} length=${dataSpec.length} " +
                "thread=${Thread.currentThread().name}",
        )
        if (trackId == null) return dataSpec
        // Media3 opens sources on its own loading thread; blocking it here is the documented
        // contract for ResolvingDataSource.Resolver.
        val resolved = try {
            runBlocking {
                // One ceiling over the whole walk — every identity, the retry and the page. Without
                // it a weak connection could hold the spinner for minutes and never say why.
                withTimeoutOrNull(RESOLVE_DEADLINE_MS) {
                    streamResolver.resolve(trackId, ResolvePurpose.PLAYBACK)
                } ?: throw AppException(AppError.Timeout)
            }
        } catch (throwable: Throwable) {
            PlaybackTrace.warn(
                PlaybackTrace.Stage.RESOLVE_FAILED,
                trackId,
                "resolver threw ${throwable::class.simpleName}",
                throwable,
            )
            throw when {
                // Reported as a network failure, not a broken stream: NetworkRecovery retries when
                // the connection is back, instead of the player switching to the heavier WebView.
                // Slow and absent are told apart so the screen can say which one it is.
                throwable.isTimeout() ->
                    StreamResolveException(throwable, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT)
                throwable.isConnectivityFailure() ->
                    StreamResolveException(throwable, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED)
                else -> StreamResolveException(throwable, PlaybackException.ERROR_CODE_IO_UNSPECIFIED)
            }
        }
        if (resolved.url.isBlank()) {
            HakaiLog.warn(LogArea.RESOLVE, "empty stream url for track")
            throw IOException("empty stream url", AppException(AppError.PlaybackUnavailable))
        }
        // Byte offsets only mean something within one file. A different encoding continued from the
        // old offset would be noise, so the player is made to start this song's source over.
        if (dataSpec.position > 0L && opened.itag != null &&
            (opened.itag != resolved.itag || opened.contentLength != resolved.contentLength)
        ) {
            throw StreamResolveException(
                IOException("stream changed from itag ${opened.itag} to ${resolved.itag}"),
                PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
            )
        }
        opened.itag = resolved.itag
        opened.contentLength = resolved.contentLength
        val out = dataSpec.buildUpon()
            .setUri(resolved.url.toUri())
            .setHttpRequestHeaders(
                dataSpec.httpRequestHeaders + resolved.requiresProxyHeaders + openingRange(dataSpec, resolved.url),
            )
            .build()
        PlaybackTrace.log(
            PlaybackTrace.Stage.DATASPEC_OUT,
            trackId,
            "uri=${PlaybackTrace.safeUrl(out.uri.toString())} headers=${out.httpRequestHeaders.keys}",
        )
        return out
    }
}

/**
 * A failure to turn a track into a stream URL, as opposed to a failure reading one.
 *
 * The resolver already walked every identity, retried and tried the page before this is thrown, so
 * the load policy gives up on it at once instead of running that whole walk again eight times.
 */
@UnstableApi
class StreamResolveException(cause: Throwable, reason: Int) : DataSourceException(cause, reason)

private fun Throwable.isTimeout(): Boolean =
    generateSequence(this) { it.cause }.take(6).any {
        it is java.net.SocketTimeoutException ||
            it is java.io.InterruptedIOException ||
            (it is AppException && it.error == AppError.Timeout)
    }

/** Answers that mean "this URL", not "this moment": asking for a new one is what helps. */
internal val STALE_URL_CODES = setOf(403, 404, 410)

private const val RESOLVE_DEADLINE_MS = 35_000L

/**
 * An explicit `Range: bytes=0-` on a read from the start of a stream URL.
 *
 * Measured against the same URL: asked for with no Range header, YouTube trickles it at ~33 KB/s
 * after a slow start; asked for with `bytes=0-`, the whole file arrives in about a second. Media3
 * sends no Range when it reads from byte 0 with no length, which is every song's first open — so
 * every song started on the throttled lane and stalled every few seconds on a phone connection.
 * Reads from any other position already carry the player's own Range and are left alone.
 */
private fun openingRange(dataSpec: DataSpec, url: String): Map<String, String> =
    if (dataSpec.position == 0L && dataSpec.length == androidx.media3.common.C.LENGTH_UNSET.toLong() &&
        url.startsWith("http")
    ) {
        mapOf("Range" to "bytes=0-")
    } else {
        emptyMap()
    }

/**
 * The app client's 45 s call timeout is right for an API call and wrong for a song: it cut every
 * stream that took longer than that to arrive, mid-song, and a connection that went quiet held
 * the spinner until it fired. A song has no total deadline; a connection that delivers nothing
 * for a few seconds is dropped instead, and the player reopens it where it left off, which on a
 * stalled mobile link is usually what gets bytes moving again. Nothing is cached: these are
 * one-off ranged reads of URLs that expire.
 */
private fun streamingClient(base: OkHttpClient): OkHttpClient = base.newBuilder()
    .cache(null)
    .callTimeout(0, java.util.concurrent.TimeUnit.MILLISECONDS)
    .readTimeout(STREAM_READ_TIMEOUT_S, java.util.concurrent.TimeUnit.SECONDS)
    .build()

private const val STREAM_READ_TIMEOUT_S = 8L

private fun Throwable.isConnectivityFailure(): Boolean =
    generateSequence(this) { it.cause }.take(6).any {
        it is java.net.UnknownHostException ||
            it is java.net.ConnectException ||
            it is java.net.SocketTimeoutException ||
            it is java.net.NoRouteToHostException ||
            (it is AppException && (it.error == AppError.NetworkUnavailable || it.error == AppError.Timeout))
    }
