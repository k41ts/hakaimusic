package com.hakai.music.data.repository

import com.hakai.music.core.config.UserPreferences
import com.hakai.music.core.logging.HakaiLog
import com.hakai.music.core.logging.LogArea
import com.hakai.music.di.ApplicationScope
import com.hakai.music.domain.model.Track
import com.hakai.music.domain.model.UpNextMode
import com.hakai.music.domain.recommendation.TrackMetadata
import com.hakai.music.domain.repository.PlaybackController
import com.hakai.music.domain.repository.RecommendationRepository
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Keeps the queue from running out.
 *
 * A queue generated once and never revisited stops being a recommendation the moment the listener's
 * behaviour moves. This watches how much is left ahead of the current track and, when it runs low,
 * asks the engine for more — seeded by what is playing now, so each extension reflects the listening
 * that has happened since the last one.
 *
 * It adds nothing to the playback layer: it observes the queue the session already publishes and
 * appends through the same [PlaybackController.addToQueue] any screen would use. A failure is
 * silent by design — playback carries on with what it has.
 *
 * What it adds follows the listener's [UpNextMode]: songs like this one, or more by this artist.
 * Changing the mode swaps the songs it added that have not played yet; the ones the listener queued
 * themselves stay where they are.
 */
@Singleton
class QueueAutoExtender @Inject constructor(
    private val playbackController: PlaybackController,
    private val recommendationRepository: RecommendationRepository,
    private val userPreferences: UserPreferences,
    @param:ApplicationScope private val scope: CoroutineScope,
) {

    /** What Up next fills itself with, for the switch in Up next. */
    val mode: StateFlow<UpNextMode> =
        userPreferences.upNextMode.stateIn(scope, SharingStarted.Eagerly, UpNextMode.SIMILAR)

    private val lock = Mutex()

    /** Songs already appended, by normalised identity, so a top-up cannot repeat one. */
    private val alreadyQueued = mutableSetOf<String>()

    /** Queue length at the last check, to notice when a fresh queue replaces the old one. */
    private var lastKnownSize = 0

    private val started = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * Once per process. The screen that calls it is created again on every rotation, and each
     * extra watcher would ask for its own extension of the same queue.
     */
    fun start() {
        if (!started.compareAndSet(false, true)) return
        scope.launch {
            playbackController.queue
                .map { snapshot ->
                    val remaining = snapshot.items.size - (snapshot.currentIndex + 1)
                    Trigger(snapshot.currentItem?.track?.id, remaining, snapshot.items.size)
                }
                .distinctUntilChanged()
                .collect { trigger -> onQueueChanged(trigger) }
        }
        scope.launch {
            // The first value is what was stored, not a change.
            userPreferences.upNextMode.distinctUntilChanged().drop(1).collect { refill() }
        }
    }

    fun setMode(mode: UpNextMode) {
        scope.launch { userPreferences.setUpNextMode(mode) }
    }

    /** Plays-next for a song started on its own: fills Up next behind it in the current mode. */
    fun fillAfter(seed: Track) {
        scope.launch {
            lock.withLock {
                val picks = generate(seed, START_SIZE) ?: return@withLock
                playbackController.addSuggestions(unqueued(picks))
            }
        }
    }

    /**
     * After a change of mode: the songs added here that have not played yet make way for picks in
     * the new mode, around the song playing now.
     */
    private suspend fun refill() = lock.withLock {
        val snapshot = playbackController.queue.value
        val current = snapshot.currentItem?.track ?: return@withLock
        val upcoming = snapshot.items.drop(snapshot.currentIndex + 1)
        val stale = upcoming.filter { it.suggested }
        if (stale.isEmpty() && upcoming.size > LOW_WATER_MARK) return@withLock

        val picks = generate(current, START_SIZE) ?: return@withLock
        // The swapped-out songs may come back in the new mode: they were never played.
        val staleIds = stale.map { TrackMetadata.of(it.track).normalizedTrackId }
        alreadyQueued.removeAll(staleIds.toSet())
        val kept = snapshot.items.filterNot { it in stale }.map { it.track }
        val additions = unqueued(picks, kept)
        // Nothing found for the new mode: keep what is there rather than leave Up next empty.
        if (additions.isEmpty()) {
            alreadyQueued.addAll(staleIds)
            return@withLock
        }
        HakaiLog.info(LogArea.SEARCH) {
            "up next is now ${mode.value}: ${stale.size} swapped for ${additions.size}"
        }
        playbackController.replaceSuggestions(additions)
    }

    private suspend fun generate(seed: Track, size: Int): List<Track>? = try {
        recommendationRepository.queueFor(seed, size, userPreferences.upNextMode.first()).tracks
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (failure: Exception) {
        HakaiLog.warn(LogArea.SEARCH, "queue extension failed", failure)
        null
    }

    /** The picks not already in [queue] nor added before, remembered as added. */
    private fun unqueued(
        picks: List<Track>,
        queue: List<Track> = playbackController.queue.value.items.map { it.track },
    ): List<Track> {
        val existing = queue.map { TrackMetadata.of(it).normalizedTrackId }.toSet()
        val existingIds = queue.map { it.id }.toSet()
        return picks.filter { track ->
            val id = TrackMetadata.of(track).normalizedTrackId
            id !in existing && track.id !in existingIds && alreadyQueued.add(id)
        }
    }

    private suspend fun onQueueChanged(trigger: Trigger) {
        // A shorter queue than last time means it was replaced, not consumed — a new sitting. What
        // was appended to the old one must not be barred from the new one.
        if (trigger.size < lastKnownSize) alreadyQueued.clear()
        lastKnownSize = trigger.size

        if (trigger.currentTrackId == null || trigger.size == 0) return
        if (trigger.remaining > LOW_WATER_MARK) return

        lock.withLock {
            val snapshot = playbackController.queue.value
            val current = snapshot.currentItem?.track ?: return
            // Re-read inside the lock: the queue may have moved on while waiting.
            if (snapshot.items.size - (snapshot.currentIndex + 1) > LOW_WATER_MARK) return

            val generated = generate(current, EXTENSION_SIZE) ?: return

            // Read the queue *after* the generation, not before it. Building candidates takes a
            // network round trip, and starting a track kicks off its own queue build at the same
            // moment — filtering against the pre-call snapshot let both batches land, which put the
            // same song in the queue twice.
            val additions = unqueued(generated)

            if (additions.isEmpty()) return
            HakaiLog.info(LogArea.SEARCH) {
                // The context is re-read from the session every time, so a top-up follows whatever
                // is playing now rather than whatever seeded the queue originally.
                "queue extended by ${additions.size} around ${current.title.take(40)}"
            }
            playbackController.addSuggestions(additions)
        }
    }

    /** Only the parts that decide whether to top up, so position ticks do not wake this. */
    private data class Trigger(
        val currentTrackId: String?,
        val remaining: Int,
        val size: Int,
    )

    private companion object {
        /** Top up once there are this few tracks left after the current one. */
        const val LOW_WATER_MARK = 3
        const val EXTENSION_SIZE = 10

        /** What a song started on its own, or a change of mode, puts behind the current song. */
        const val START_SIZE = 20
    }
}
