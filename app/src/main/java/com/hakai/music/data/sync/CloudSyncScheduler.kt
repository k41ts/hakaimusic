package com.hakai.music.data.sync

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.hakai.music.domain.repository.AuthRepository
import com.hakai.music.domain.repository.CloudSyncRepository
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Runs a sync pass under WorkManager.
 *
 * WorkManager rather than a plain coroutine because it is what already carries the network
 * constraint and the retry: a pass attempted with no connection is not run at all, and a pass that
 * fails is retried when there is one. That is the whole of "changes sync when the connection
 * returns" — no queue of our own, no connectivity listener.
 */
@HiltWorker
class CloudSyncWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val cloudSyncRepository: CloudSyncRepository,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result =
        if (cloudSyncRepository.syncNow()) Result.success() else Result.retry()
}

/**
 * When a sync happens.
 *
 * Nothing in the app waits on any of this: playback, the library and the recommendation engine read
 * the local database, which is already up to date by the time a sync is even scheduled.
 */
@Singleton
class CloudSyncScheduler @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val authRepository: AuthRepository,
) {

    private val workManager: WorkManager by lazy { WorkManager.getInstance(context) }

    /** Called on sign-in, and each time the app comes back to the screen while signed in. */
    fun syncNow() {
        workManager.enqueueUniqueWork(
            ONE_OFF_WORK,
            ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<CloudSyncWorker>()
                .setConstraints(networkConstraints())
                .build(),
        )
        workManager.enqueueUniquePeriodicWork(
            PERIODIC_WORK,
            ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<CloudSyncWorker>(PERIOD_HOURS, TimeUnit.HOURS)
                .setConstraints(networkConstraints())
                .build(),
        )
    }

    /**
     * A sync a little later, after a song was played here, so the web and other phones see it
     * without waiting for the next app start. Songs played in that window share one pass, because
     * a pending request is kept rather than replaced. Signed out, there is nowhere to send them.
     */
    fun syncSoon() {
        if (authRepository.account.value == null) return
        workManager.enqueueUniqueWork(
            SOON_WORK,
            ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<CloudSyncWorker>()
                .setConstraints(networkConstraints())
                .setInitialDelay(SOON_DELAY_SECONDS, TimeUnit.SECONDS)
                .build(),
        )
    }

    /** Signing out stops the schedule. It deletes nothing, locally or in the cloud. */
    fun stop() {
        workManager.cancelUniqueWork(ONE_OFF_WORK)
        workManager.cancelUniqueWork(PERIODIC_WORK)
        workManager.cancelUniqueWork(SOON_WORK)
    }

    private fun networkConstraints() = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .build()

    private companion object {
        const val ONE_OFF_WORK = "hakai.cloud.sync.now"
        const val PERIODIC_WORK = "hakai.cloud.sync.periodic"
        const val SOON_WORK = "hakai.cloud.sync.soon"
        const val SOON_DELAY_SECONDS = 60L
        const val PERIOD_HOURS = 6L
    }
}
