package com.hakai.music.domain.model

/**
 * One act of listening: a track was started, played for a while, and either finished or did not.
 *
 * Distinct from [HistoryEntry], which is a running per-track tally. This is the append-only log the
 * Top Daily ranking reads, and the shape a future account sync would upload. Only the playback layer
 * produces these; no screen ever does.
 */
data class ListeningEvent(
    val trackId: String,
    val startedAtMillis: Long,
    val playDurationMs: Long,
    val completed: Boolean,
)

/**
 * A listening event joined to the track it was about.
 *
 * The log alone is only ids; the taste profile needs the metadata that goes with them, and joining
 * once at the data layer is cheaper than looking every track up again per event.
 */
data class ListeningRecord(
    val event: ListeningEvent,
    val track: Track,
)
