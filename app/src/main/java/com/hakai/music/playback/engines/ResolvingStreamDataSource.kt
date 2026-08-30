package com.hakai.music.playback.engines

import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import com.hakai.music.core.error.AppError
import com.hakai.music.core.error.AppException
import com.hakai.music.core.logging.HakaiLog
import com.hakai.music.core.logging.LogArea
import com.hakai.music.playback.trackIdFromUri
import com.hakai.music.source.api.ResolvePurpose
import com.hakai.music.source.api.StreamResolver
import androidx.core.net.toUri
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
    okHttpClient: OkHttpClient,
    private val streamResolver: StreamResolver,
) : DataSource.Factory {

    private val upstreamFactory = OkHttpDataSource.Factory(okHttpClient)

    override fun createDataSource(): DataSource =
        ResolvingDataSource(upstreamFactory.createDataSource(), ::resolve)

    private fun resolve(dataSpec: DataSpec): DataSpec {
        val trackId = trackIdFromUri(dataSpec.uri) ?: return dataSpec
        // Media3 opens sources on its own loading thread; blocking it here is the documented
        // contract for ResolvingDataSource.Resolver.
        val resolved = runBlocking { streamResolver.resolve(trackId, ResolvePurpose.PLAYBACK) }
        if (resolved.url.isBlank()) {
            HakaiLog.warn(LogArea.RESOLVE, "empty stream url for track")
            throw AppException(AppError.PlaybackUnavailable)
        }
        return dataSpec.buildUpon()
            .setUri(resolved.url.toUri())
            .setHttpRequestHeaders(dataSpec.httpRequestHeaders + resolved.requiresProxyHeaders)
            .build()
    }
}
