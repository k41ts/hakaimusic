package com.hakai.music.download.worker

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.hakai.music.core.error.AppError
import com.hakai.music.core.error.AppException
import com.hakai.music.core.error.toAppError
import com.hakai.music.core.logging.HakaiLog
import com.hakai.music.core.logging.LogArea
import com.hakai.music.core.logging.PlaybackTrace
import com.hakai.music.core.network.isTransient
import com.hakai.music.core.util.Clock
import com.hakai.music.data.local.dao.DownloadDao
import com.hakai.music.data.local.dao.TrackDao
import com.hakai.music.data.local.entity.DownloadEntity
import com.hakai.music.domain.model.DownloadStatus
import com.hakai.music.download.storage.DownloadStorage
import com.hakai.music.source.api.ResolvePurpose
import com.hakai.music.source.api.ResolvedStream
import com.hakai.music.source.api.StreamResolver
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Fetches one track to disk, resuming from whatever is already in the partial file.
 *
 * Progress and the partial file are the recovery state: after process death the worker restarts and
 * continues from the byte count on disk instead of starting over.
 */
@HiltWorker
class DownloadWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val okHttpClient: OkHttpClient,
    private val streamResolver: StreamResolver,
    private val downloadDao: DownloadDao,
    private val trackDao: TrackDao,
    private val storage: DownloadStorage,
    private val clock: Clock,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val trackId = inputData.getString(KEY_TRACK_ID) ?: return Result.failure()
        val record = downloadDao.find(trackId) ?: return Result.failure()
        if (record.status == DownloadStatus.PAUSED.name || record.status == DownloadStatus.CANCELLED.name) {
            return Result.success()
        }

        return try {
            download(trackId)
            Result.success()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (failure: DownloadFailure) {
            markFailed(trackId, failure.error, failure.stage, failure.detail)
            if (failure.error.isTransient() && runAttemptCount < MAX_ATTEMPTS) {
                Result.retry()
            } else {
                Result.failure()
            }
        } catch (throwable: Throwable) {
            val error = throwable.toAppError()
            markFailed(trackId, error, Stage.UNKNOWN, throwable::class.simpleName)
            if (error.isTransient() && runAttemptCount < MAX_ATTEMPTS) Result.retry() else Result.failure()
        }
    }

    private suspend fun download(trackId: String) {
        var stream = resolveStream(trackId)
        try {
            storage.requireFreeSpace(stream.contentLength)
        } catch (failure: AppException) {
            throw DownloadFailure(failure.error, Stage.STORAGE, "need=${stream.contentLength}")
        }

        val partial = storage.partialFile(trackId, stream.itag)
        val total = stream.contentLength

        // Fetched in bounded chunks rather than as one open-ended GET.
        //
        // googlevideo trickles an unbounded read, so a whole track cannot finish inside the shared
        // client's call timeout, and some stream URLs refuse an unbounded range outright. A bounded
        // range is served at full speed and each request is short-lived, which makes the download
        // both faster and resumable at chunk granularity.
        val client = okHttpClient.newBuilder()
            .callTimeout(CHUNK_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()

        // Asked before a single byte is written, because the alternative is what this download used
        // to do: stream a few hundred kilobytes, hit 403 partway, and leave a partial file behind
        // that poisons every later attempt with an offset the server will never serve.
        if (total != null && total > 0L) {
            requireWholeStreamIsReachable(client, trackId, stream, total, partial)
        }

        var written = if (partial.exists()) partial.length() else 0L
        setStatus(trackId, DownloadStatus.RUNNING, downloaded = written, total = total)

        var lastReported = written
        var reResolved = false
        var chunkAttempts = 0
        while (total == null || written < total) {
            val end = if (total != null) minOf(written + CHUNK_BYTES, total) - 1 else written + CHUNK_BYTES - 1
            val outcome = fetchChunk(client, trackId, stream, partial, written, end, total)

            if (outcome.refused) {
                // The preflight said the whole file was reachable, so a refusal now is the URL
                // going stale rather than the stream being restricted. One fresh URL is worth
                // trying from the same offset; a second refusal is a real answer, not a retry.
                if (reResolved) {
                    discard(partial)
                    throw DownloadFailure(
                        error = AppError.DownloadUnavailable,
                        stage = Stage.EXPIRED,
                        detail = "HTTP ${outcome.code} at byte $written on a fresh URL",
                    )
                }
                reResolved = true
                // Forgotten first, or the resolver answers with the very URL that was refused.
                streamResolver.invalidate(trackId)
                val fresh = resolveStream(trackId)
                if (fresh.itag != stream.itag || fresh.contentLength != stream.contentLength) {
                    // Another encoding: what is on disk is not the start of it.
                    discard(partial)
                    throw DownloadFailure(AppError.NetworkUnavailable, Stage.EXPIRED, "stream changed format")
                }
                stream = fresh
                PlaybackTrace.log(
                    PlaybackTrace.Stage.DOWNLOAD_HTTP,
                    trackId,
                    "re-resolved after HTTP ${outcome.code} at byte $written",
                )
                continue
            }

            if (outcome.bytes <= 0L) {
                // A range answered with nothing would otherwise spin this loop forever.
                chunkAttempts += 1
                if (chunkAttempts > CHUNK_RETRIES) {
                    discard(partial)
                    throw DownloadFailure(
                        error = AppError.DownloadUnavailable,
                        stage = Stage.TRUNCATED,
                        detail = "no bytes at $written after $CHUNK_RETRIES retries",
                    )
                }
                continue
            }

            chunkAttempts = 0
            written += outcome.bytes
            if (written - lastReported >= PROGRESS_STEP_BYTES) {
                lastReported = written
                setStatus(trackId, DownloadStatus.RUNNING, written, total)
                setProgress(workDataOf(KEY_PROGRESS to written))
            }
            // A short chunk on an unbounded download means the file ended.
            if (total == null && outcome.bytes < CHUNK_BYTES) break
        }

        // A file shorter than the stream is a truncated file, whatever the loop thinks. Renaming it
        // into place would leave something that plays for seconds and looks downloaded.
        val onDisk = if (partial.exists()) partial.length() else 0L
        if (total != null && total > 0L && onDisk < total) {
            discard(partial)
            throw DownloadFailure(
                error = AppError.DownloadUnavailable,
                stage = Stage.TRUNCATED,
                detail = "$onDisk of $total bytes",
            )
        }

        finish(trackId, partial, stream.mimeType, onDisk)
    }

    private suspend fun resolveStream(trackId: String): ResolvedStream {
        val stream = try {
            streamResolver.resolve(trackId, ResolvePurpose.DOWNLOAD)
        } catch (failure: Throwable) {
            if (failure is CancellationException) throw failure
            throw DownloadFailure(
                error = failure.toAppError(),
                stage = Stage.RESOLVE,
                detail = failure::class.simpleName,
            )
        }
        PlaybackTrace.log(
            PlaybackTrace.Stage.DOWNLOAD_RESOLVE,
            trackId,
            "itag=${stream.itag} mime=${stream.mimeType} contentLength=${stream.contentLength} " +
                "url=${PlaybackTrace.safeUrl(stream.url)}",
        )
        return stream
    }

    /**
     * Asks for the stream's last byte, and refuses to start unless it is served.
     *
     * Some videos are served under a token-gated regime that hands out only an opening slice of the
     * file: ranges inside the slice are answered with a correct `206` and `Content-Range`, and every
     * range reaching past it — including one on a freshly resolved URL — is answered `403`. There is
     * no offset, chunk size, header or delay that gets past it, so the only honest thing to do is
     * find out in one cheap request and say so, rather than writing a file that can never finish.
     */
    private suspend fun requireWholeStreamIsReachable(
        client: OkHttpClient,
        trackId: String,
        stream: ResolvedStream,
        total: Long,
        partial: File,
    ) {
        val last = total - 1
        val request = Request.Builder()
            .url(stream.url)
            .apply { stream.requiresProxyHeaders.forEach { (name, value) -> header(name, value) } }
            .header("Range", "bytes=$last-$last")
            .build()
        val code = try {
            client.newCall(request).execute().use { response ->
                response.body?.byteStream()?.use { it.readBytes() }
                response.code
            }
        } catch (failure: IOException) {
            throw DownloadFailure(failure.toAppError(), Stage.HTTP, "tail probe: ${failure::class.simpleName}")
        }
        PlaybackTrace.log(
            PlaybackTrace.Stage.DOWNLOAD_HTTP,
            trackId,
            "tailProbe requested=bytes=$last-$last code=$code of=$total",
        )
        if (code == HTTP_PARTIAL || code == HTTP_OK) return
        discard(partial)
        throw DownloadFailure(
            error = AppError.DownloadUnavailable,
            stage = if (code == HTTP_FORBIDDEN) Stage.RESTRICTED else Stage.HTTP,
            detail = "server refused the end of the stream (HTTP $code)",
        )
    }

    /** One ranged request, appended to [partial]. Never throws for a refusal; the caller decides. */
    private fun fetchChunk(
        client: OkHttpClient,
        trackId: String,
        stream: ResolvedStream,
        partial: File,
        from: Long,
        to: Long,
        total: Long?,
    ): ChunkOutcome {
        val request = Request.Builder()
            .url(stream.url)
            // Same headers the player sends: the URL was minted for the client that resolved it
            // and is answered with 403 for anything else.
            .apply { stream.requiresProxyHeaders.forEach { (name, value) -> header(name, value) } }
            .header("Range", "bytes=$from-$to")
            .build()

        return try {
            client.newCall(request).execute().use { response ->
                PlaybackTrace.log(
                    PlaybackTrace.Stage.DOWNLOAD_HTTP,
                    trackId,
                    "requested=bytes=$from-$to code=${response.code} " +
                        "contentLength=${response.header("Content-Length")} " +
                        "contentRange=${response.header("Content-Range")} " +
                        "acceptRanges=${response.header("Accept-Ranges")} " +
                        "contentType=${response.header("Content-Type")} of=$total",
                )
                if (!response.isSuccessful) return ChunkOutcome(0L, response.code, refused = true)
                val body = response.body ?: return ChunkOutcome(0L, response.code, refused = false)

                var chunk = 0L
                body.byteStream().use { input ->
                    FileOutputStream(partial, /* append = */ true).use { output ->
                        val buffer = ByteArray(BUFFER_BYTES)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            chunk += read
                        }
                    }
                }
                PlaybackTrace.log(
                    PlaybackTrace.Stage.DOWNLOAD_HTTP,
                    trackId,
                    "receivedBytes=$chunk nextOffset=${from + chunk} of=$total",
                )
                ChunkOutcome(chunk, response.code, refused = false)
            }
        } catch (failure: IOException) {
            // A connection cut mid-chunk is worth another go from wherever the file now ends; the
            // bytes already appended are valid, so this is a resume, not a restart.
            PlaybackTrace.warn(
                PlaybackTrace.Stage.DOWNLOAD_HTTP,
                trackId,
                "chunk $from-$to failed: ${failure::class.simpleName}",
            )
            val landed = (if (partial.exists()) partial.length() else 0L) - from
            ChunkOutcome(landed.coerceAtLeast(0L), code = 0, refused = false)
        }
    }

    /** A partial that can never be finished is worse than none: it becomes the next attempt's offset. */
    private fun discard(partial: File) {
        if (partial.exists()) partial.delete()
    }

    private class ChunkOutcome(val bytes: Long, val code: Int, val refused: Boolean)

    private suspend fun finish(trackId: String, partial: File, mimeType: String, written: Long) {
        val track = trackDao.findById(trackId)
        val previous = downloadDao.find(trackId)?.fileUri
        val fileUri = try {
            storage.publish(partial, trackId, track?.title ?: trackId, track?.artist, mimeType)
        } catch (failure: IOException) {
            throw DownloadFailure(AppError.DownloadUnavailable, Stage.SAVE, failure::class.simpleName)
        }
        previous?.takeIf { it != fileUri }?.let(storage::delete)
        downloadDao.upsert(
            DownloadEntity(
                trackId = trackId,
                status = DownloadStatus.COMPLETED.name,
                downloadedBytes = written,
                totalBytes = written,
                fileUri = fileUri,
                mimeType = mimeType,
                failureReason = null,
                updatedAt = clock.nowMillis(),
            ),
        )
        PlaybackTrace.log(
            PlaybackTrace.Stage.DOWNLOAD_STORED,
            trackId,
            "bytes=$written uri=$fileUri",
        )
        HakaiLog.info(LogArea.DOWNLOAD) { "download completed" }
    }

    private suspend fun setStatus(
        trackId: String,
        status: DownloadStatus,
        downloaded: Long,
        total: Long?,
    ) {
        val existing = downloadDao.find(trackId) ?: return
        downloadDao.upsert(
            existing.copy(
                status = status.name,
                downloadedBytes = downloaded,
                totalBytes = total ?: existing.totalBytes,
                updatedAt = clock.nowMillis(),
            ),
        )
    }

    /**
     * Records *where* the download died, not just that it did.
     *
     * The stored reason is what the downloads list shows, and a bare error-class name there told
     * the user "PlaybackUnavailable" about a download — true inside the resolver, meaningless on
     * screen. The stage is what separates "this track has no downloadable format" from "the URL
     * expired" and from "the disk is full".
     */
    private suspend fun markFailed(
        trackId: String,
        error: AppError,
        stage: Stage,
        detail: String?,
    ) {
        val reason = listOfNotNull(stage.label(error), detail).joinToString(" — ")
        PlaybackTrace.warn(PlaybackTrace.Stage.DOWNLOAD_FAILED, trackId, "stage=$stage reason=$reason")
        val existing = downloadDao.find(trackId) ?: return
        downloadDao.upsert(
            existing.copy(
                status = DownloadStatus.FAILED.name,
                failureReason = reason,
                updatedAt = clock.nowMillis(),
            ),
        )
        HakaiLog.warn(LogArea.DOWNLOAD, "download failed at $stage: ${error::class.simpleName}")
    }

    /** The stage a download can die in. Each one is a different thing to tell the user. */
    private enum class Stage {
        RESOLVE,
        STORAGE,
        RESTRICTED,
        HTTP,
        EXPIRED,
        TRUNCATED,
        SAVE,
        UNKNOWN,
        ;

        fun label(error: AppError): String = when (this) {
            RESOLVE -> when (error) {
                AppError.DownloadUnavailable -> "No downloadable audio"
                AppError.NetworkUnavailable -> "No connection"
                AppError.Timeout -> "Resolver timed out"
                AppError.AgeRestricted -> "Age restricted"
                AppError.GeoRestricted -> "Not available in this region"
                AppError.NotFound -> "Track unavailable"
                else -> "Could not resolve a stream"
            }

            STORAGE -> "Not enough storage"
            RESTRICTED -> "Only a preview of this stream is available"
            EXPIRED -> "Stream link expired"
            HTTP -> "Stream refused"
            TRUNCATED -> "Stream cut short"
            SAVE -> "Couldn't save to the Music folder"
            UNKNOWN -> "Download failed"
        }
    }

    private class DownloadFailure(
        val error: AppError,
        val stage: Stage,
        val detail: String?,
    ) : Exception("$stage: $error")

    companion object {
        const val KEY_TRACK_ID = "trackId"
        const val KEY_PROGRESS = "downloadedBytes"

        private const val BUFFER_BYTES = 64 * 1024
        private const val PROGRESS_STEP_BYTES = 256L * 1024
        /**
         * 384 KiB, because that is the largest bounded range the token-gated stream regime will
         * answer. A larger chunk is refused outright there and gains nothing elsewhere: a ranged
         * request is served at full speed regardless of its size.
         */
        private const val CHUNK_BYTES = 384L * 1024
        private const val CHUNK_TIMEOUT_SECONDS = 60L

        /** How many times one chunk may be re-requested before the download is called off. */
        private const val CHUNK_RETRIES = 3
        private const val HTTP_OK = 200
        private const val HTTP_PARTIAL = 206
        private const val HTTP_FORBIDDEN = 403
        private const val MAX_ATTEMPTS = 4

        fun workName(trackId: String) = "hakai-download-$trackId"
    }
}
