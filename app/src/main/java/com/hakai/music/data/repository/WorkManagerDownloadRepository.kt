package com.hakai.music.data.repository

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.hakai.music.core.util.Clock
import com.hakai.music.data.local.dao.DownloadDao
import com.hakai.music.data.local.dao.TrackDao
import com.hakai.music.data.local.entity.DownloadEntity
import com.hakai.music.data.mapper.toDomain
import com.hakai.music.data.mapper.toEntity
import com.hakai.music.di.IoDispatcher
import com.hakai.music.domain.model.Download
import com.hakai.music.domain.model.DownloadStatus
import com.hakai.music.domain.model.Track
import com.hakai.music.domain.repository.DownloadRepository
import com.hakai.music.download.storage.DownloadStorage
import com.hakai.music.download.worker.DownloadWorker
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

@Singleton
class WorkManagerDownloadRepository @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val downloadDao: DownloadDao,
    private val trackDao: TrackDao,
    private val storage: DownloadStorage,
    private val clock: Clock,
    @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : DownloadRepository {

    private val workManager: WorkManager by lazy { WorkManager.getInstance(context) }

    override fun observeDownloads(): Flow<List<Download>> =
        downloadDao.observeAll()
            .map { rows ->
                val tracks = trackDao.findByIds(rows.map { it.trackId }).associateBy { it.id }
                rows.map { row -> row.toDomain(tracks[row.trackId]?.toDomain()) }
            }
            .flowOn(ioDispatcher)

    override fun observeDownload(trackId: String): Flow<Download?> =
        downloadDao.observe(trackId)
            .map { row -> row?.toDomain(trackDao.findById(trackId)?.toDomain()) }
            .flowOn(ioDispatcher)

    override suspend fun enqueue(track: Track) = withContext(ioDispatcher) {
        trackDao.upsertAll(listOf(track.toEntity()))
        downloadDao.upsert(
            DownloadEntity(
                trackId = track.id,
                status = DownloadStatus.QUEUED.name,
                downloadedBytes = 0L,
                totalBytes = null,
                fileUri = null,
                mimeType = null,
                failureReason = null,
                updatedAt = clock.nowMillis(),
            ),
        )
        startWork(track.id, replace = true)
    }

    override suspend fun pause(trackId: String): Unit = withContext(ioDispatcher) {
        setStatus(trackId, DownloadStatus.PAUSED)
        workManager.cancelUniqueWork(DownloadWorker.workName(trackId))
    }

    override suspend fun resume(trackId: String) = withContext(ioDispatcher) {
        setStatus(trackId, DownloadStatus.QUEUED)
        startWork(trackId, replace = true)
    }

    override suspend fun cancel(trackId: String): Unit = withContext(ioDispatcher) {
        setStatus(trackId, DownloadStatus.CANCELLED)
        workManager.cancelUniqueWork(DownloadWorker.workName(trackId))
        storage.deletePartials(trackId)
    }

    override suspend fun retry(trackId: String) = resume(trackId)

    override suspend fun delete(trackId: String) = withContext(ioDispatcher) {
        workManager.cancelUniqueWork(DownloadWorker.workName(trackId))
        downloadDao.find(trackId)?.fileUri?.let(storage::delete)
        storage.deletePartials(trackId)
        downloadDao.delete(trackId)
    }

    override suspend fun recoverInterrupted() = withContext(ioDispatcher) {
        val interrupted = downloadDao.findByStatus(
            listOf(DownloadStatus.QUEUED.name, DownloadStatus.RUNNING.name),
        )
        interrupted.forEach { startWork(it.trackId, replace = false) }
        val paused = downloadDao.findByStatus(listOf(DownloadStatus.PAUSED.name))
        storage.cleanupPartials(keepTrackIds = (interrupted + paused).map { it.trackId }.toSet())
        // A song deleted in a file manager must not go on claiming to be saved.
        downloadDao.findByStatus(listOf(DownloadStatus.COMPLETED.name))
            .filter { row -> row.fileUri?.let(storage::isReadable) != true }
            .forEach { row ->
                downloadDao.upsert(
                    row.copy(
                        status = DownloadStatus.FAILED.name,
                        downloadedBytes = 0L,
                        failureReason = "File was removed from this phone",
                        updatedAt = clock.nowMillis(),
                    ),
                )
            }
    }

    private suspend fun setStatus(trackId: String, status: DownloadStatus) {
        val existing = downloadDao.find(trackId) ?: return
        downloadDao.upsert(existing.copy(status = status.name, updatedAt = clock.nowMillis()))
    }

    private fun startWork(trackId: String, replace: Boolean) {
        val request = OneTimeWorkRequestBuilder<DownloadWorker>()
            .setInputData(workDataOf(DownloadWorker.KEY_TRACK_ID to trackId))
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build(),
            )
            .build()
        workManager.enqueueUniqueWork(
            DownloadWorker.workName(trackId),
            if (replace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
            request,
        )
    }
}
