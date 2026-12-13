package com.hakai.music.domain.repository

import kotlinx.coroutines.flow.StateFlow

/** What the account section shows about synchronisation, and nothing the app's behaviour depends on. */
enum class SyncStatus {
    /** No Firebase configuration in this build, or nobody signed in. */
    DISABLED,
    IDLE,
    SYNCING,
    SYNCED,

    /** The last attempt did not reach the cloud. Local data is unaffected and the app carries on. */
    FAILED,
}

/**
 * Two-way synchronisation of the user's own data: playlists, the listening log and recommendation
 * feedback.
 *
 * Local-first, deliberately. The device database is the source of truth the app reads and writes;
 * this repository only reconciles it with the cloud copy in the background. Playback, downloads,
 * search, the queue and the recommendation engine all run identically when this never succeeds.
 *
 * Downloaded audio is never part of a sync. Only metadata leaves the device.
 */
interface CloudSyncRepository {

    val status: StateFlow<SyncStatus>

    /** When the last successful sync finished, or null if there has not been one this session. */
    val lastSyncedAtMillis: StateFlow<Long?>

    /**
     * Pull, then push. Safe to call repeatedly: every record carries a stable id, so a repeat
     * lands on the same document rather than creating a second one.
     *
     * @return true when the whole pass reached the cloud.
     */
    suspend fun syncNow(): Boolean
}
