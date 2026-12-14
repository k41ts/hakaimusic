package com.hakai.music.playback.engines

import android.content.Context
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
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
        DefaultDataSource.Factory(context, OkHttpDataSource.Factory(okHttpClient))

    override fun createDataSource(): DataSource =
        ResolvingDataSource(upstreamFactory.createDataSource(), ::resolve)

    private fun resolve(dataSpec: DataSpec): DataSpec {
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
            runBlocking { streamResolver.resolve(trackId, ResolvePurpose.PLAYBACK) }
        } catch (throwable: Throwable) {
            PlaybackTrace.warn(
                PlaybackTrace.Stage.RESOLVE_FAILED,
                trackId,
                "resolver threw ${throwable::class.simpleName}",
                throwable,
            )
            throw if (throwable.isConnectivityFailure()) {
                // Reported as a network failure, not a broken stream: NetworkRecovery retries when
                // the connection is back, instead of the player switching to the heavier WebView.
                DataSourceException(throwable, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED)
            } else {
                throwable.asIoException()
            }
        }
        if (resolved.url.isBlank()) {
            HakaiLog.warn(LogArea.RESOLVE, "empty stream url for track")
            throw IOException("empty stream url", AppException(AppError.PlaybackUnavailable))
        }
        val out = dataSpec.buildUpon()
            .setUri(resolved.url.toUri())
            .setHttpRequestHeaders(dataSpec.httpRequestHeaders + resolved.requiresProxyHeaders)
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
 * Media3 only understands [IOException] from a resolver. An [AppException] escaping as-is is
 * reported as an unexpected runtime failure, which loses the real reason and skips the engine
 * fallback that a source failure is supposed to trigger.
 */
private fun Throwable.isConnectivityFailure(): Boolean =
    generateSequence(this) { it.cause }.take(6).any {
        it is java.net.UnknownHostException ||
            it is java.net.ConnectException ||
            it is java.net.SocketTimeoutException ||
            it is java.net.NoRouteToHostException ||
            (it is AppException && (it.error == AppError.NetworkUnavailable || it.error == AppError.Timeout))
    }

private fun Throwable.asIoException(): IOException =
    this as? IOException ?: IOException(this::class.simpleName ?: "resolve failed", this)
