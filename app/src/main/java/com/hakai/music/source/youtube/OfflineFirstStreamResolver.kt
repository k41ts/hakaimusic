package com.hakai.music.source.youtube

import com.hakai.music.core.logging.PlaybackTrace
import com.hakai.music.di.NetworkResolver
import com.hakai.music.domain.model.DownloadStatus
import com.hakai.music.domain.repository.DownloadRepository
import com.hakai.music.download.storage.DownloadStorage
import com.hakai.music.source.api.ResolvePurpose
import com.hakai.music.source.api.ResolvedStream
import com.hakai.music.source.api.StreamResolver
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton
import kotlinx.coroutines.flow.firstOrNull

/**
 * Answers with the file on disk when a track has been downloaded, and goes to the network otherwise.
 *
 * This is what makes a downloaded track independent of the internet, the WebView and the YouTube
 * resolver: the player asks for a stream exactly as it always does and gets a local URI back, so
 * nothing above this class needs to know whether a track is offline.
 *
 * Only [ResolvePurpose.PLAYBACK] is served from disk. A download must always resolve over the
 * network, or retrying one would hand the downloader the half-written file it is trying to replace.
 */
@Singleton
class OfflineFirstStreamResolver @Inject constructor(
    private val downloads: Provider<DownloadRepository>,
    @param:NetworkResolver private val network: StreamResolver,
    private val storage: DownloadStorage,
) : StreamResolver {

    override suspend fun resolve(trackId: String, purpose: ResolvePurpose): ResolvedStream {
        if (purpose == ResolvePurpose.PLAYBACK) {
            localStream(trackId)?.let { local ->
                PlaybackTrace.log(
                    PlaybackTrace.Stage.STREAM_READY,
                    trackId,
                    "offline=true mime=${local.mimeType}",
                )
                return local
            }
        }
        return network.resolve(trackId, purpose)
    }

    override suspend fun invalidate(trackId: String) = network.invalidate(trackId)

    private suspend fun localStream(trackId: String): ResolvedStream? {
        val download = downloads.get().observeDownload(trackId).firstOrNull() ?: return null
        if (download.status != DownloadStatus.COMPLETED) return null
        val fileUri = download.fileUri ?: return null
        // Saved songs sit in the phone's Music folder, where any file manager can delete them.
        if (!storage.isReadable(fileUri)) return null
        return ResolvedStream(
            url = fileUri,
            mimeType = download.mimeType ?: "audio/mp4",
            itag = null,
            contentLength = download.totalBytes,
            bitrate = null,
            // A local file does not expire, so nothing may evict it mid-playback.
            expiresAtMillis = null,
            requiresProxyHeaders = emptyMap(),
        )
    }
}
