package com.hakai.music.domain.repository

import com.hakai.music.domain.model.Download
import com.hakai.music.domain.model.Track
import kotlinx.coroutines.flow.Flow

interface DownloadRepository {

    fun observeDownloads(): Flow<List<Download>>

    fun observeDownload(trackId: String): Flow<Download?>

    suspend fun enqueue(track: Track)

    suspend fun pause(trackId: String)

    suspend fun resume(trackId: String)

    suspend fun cancel(trackId: String)

    suspend fun retry(trackId: String)

    /** Removes the record and the file on disk. */
    suspend fun delete(trackId: String)

    /**
     * Requeues anything that was mid-flight when the process died, and sweeps partial files that
     * no longer belong to a live download. Called once per app start.
     */
    suspend fun recoverInterrupted()
}
