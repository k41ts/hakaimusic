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
import com.hakai.music.core.network.isTransient
import com.hakai.music.core.util.Clock
import com.hakai.music.data.local.dao.DownloadDao
import com.hakai.music.data.local.dao.TrackDao
import com.hakai.music.data.local.entity.DownloadEntity
import com.hakai.music.domain.model.DownloadStatus
import com.hakai.music.download.storage.DownloadStorage
import com.hakai.music.source.api.ResolvePurpose
import com.hakai.music.source.api.StreamResolver
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.io.File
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
        } catch (throwable: Throwable) {
            val error = throwable.toAppError()
            markFailed(trackId, error)
            if (error.isTransient() && runAttemptCount < MAX_ATTEMPTS) Result.retry() else Result.failure()
        }
    }

    private suspend fun download(trackId: String) {
        val stream = streamResolver.resolve(trackId, ResolvePurpose.DOWNLOAD)
        storage.requireFreeSpace(stream.contentLength)

        val partial = storage.partialFile(trackId)
        val alreadyHave = if (partial.exists()) partial.length() else 0L

        setStatus(trackId, DownloadStatus.RUNNING, downloaded = alreadyHave, total = stream.contentLength)

        val request = Request.Builder()
            .url(stream.url)
            .apply { if (alreadyHave > 0L) header("Range", "bytes=$alreadyHave-") }
            .build()

        okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw AppException(AppError.DownloadUnavailable)
            val body = response.body ?: throw AppException(AppError.DownloadUnavailable)
            val resumed = response.code == HTTP_PARTIAL_CONTENT
            val total = body.contentLength().takeIf { it > 0L }?.plus(if (resumed) alreadyHave else 0L)
                ?: stream.contentLength

            var written = if (resumed) alreadyHave else 0L
            var lastReported = written

            body.byteStream().use { input ->
                java.io.FileOutputStream(partial, resumed).use { output ->
                    val buffer = ByteArray(BUFFER_BYTES)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        written += read
                        if (written - lastReported >= PROGRESS_STEP_BYTES) {
                            lastReported = written
                            setStatus(trackId, DownloadStatus.RUNNING, written, total)
                            setProgress(workDataOf(KEY_PROGRESS to written))
                        }
                    }
                }
            }

            finish(trackId, partial, stream.mimeType, written)
        }
    }

    private suspend fun finish(trackId: String, partial: File, mimeType: String, written: Long) {
        val track = trackDao.findById(trackId)
        val target = storage.finalFile(
            trackId = trackId,
            title = track?.title ?: trackId,
            extension = storage.extensionFor(mimeType),
        )
        if (!partial.renameTo(target)) {
            partial.copyTo(target, overwrite = true)
            partial.delete()
        }
        downloadDao.upsert(
            DownloadEntity(
                trackId = trackId,
                status = DownloadStatus.COMPLETED.name,
                downloadedBytes = written,
                totalBytes = written,
                fileUri = target.toURI().toString(),
                mimeType = mimeType,
                failureReason = null,
                updatedAt = clock.nowMillis(),
            ),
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

    private suspend fun markFailed(trackId: String, error: AppError) {
        val existing = downloadDao.find(trackId) ?: return
        downloadDao.upsert(
            existing.copy(
                status = DownloadStatus.FAILED.name,
                failureReason = error::class.simpleName,
                updatedAt = clock.nowMillis(),
            ),
        )
        HakaiLog.warn(LogArea.DOWNLOAD, "download failed: ${error::class.simpleName}")
    }

    companion object {
        const val KEY_TRACK_ID = "trackId"
        const val KEY_PROGRESS = "downloadedBytes"

        private const val BUFFER_BYTES = 64 * 1024
        private const val PROGRESS_STEP_BYTES = 256L * 1024
        private const val HTTP_PARTIAL_CONTENT = 206
        private const val MAX_ATTEMPTS = 4

        fun workName(trackId: String) = "hakai-download-$trackId"
    }
}
