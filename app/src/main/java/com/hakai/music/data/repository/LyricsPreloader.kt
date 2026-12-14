package com.hakai.music.data.repository

import com.hakai.music.core.logging.HakaiLog
import com.hakai.music.core.logging.LogArea
import com.hakai.music.di.ApplicationScope
import com.hakai.music.domain.repository.LyricsRepository
import com.hakai.music.domain.repository.PlaybackController
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Looks up the next song's lyrics while the current one plays, so they are on screen the moment
 * it starts instead of after a lookup. The repository remembers the answer; this only asks early.
 *
 * One song ahead and no more: it costs a lookup or two per song, which the next song would have
 * cost anyway, and a skip only wastes that one.
 */
@Singleton
class LyricsPreloader @Inject constructor(
    private val playbackController: PlaybackController,
    private val lyricsRepository: LyricsRepository,
    @param:ApplicationScope private val scope: CoroutineScope,
) {

    private val started = java.util.concurrent.atomic.AtomicBoolean(false)

    /** Once per process; the screen that calls it can be created again. */
    fun start() {
        if (!started.compareAndSet(false, true)) return
        scope.launch {
            playbackController.queue
                .map { snapshot -> snapshot.items.getOrNull(snapshot.currentIndex + 1)?.track }
                .distinctUntilChanged { old, new -> old?.id == new?.id }
                .collectLatest { next ->
                    next ?: return@collectLatest
                    // The current song's own lookup goes first; a skip within this cancels it.
                    delay(PRELOAD_DELAY_MS)
                    try {
                        lyricsRepository.lyricsFor(next)
                    } catch (cancellation: CancellationException) {
                        throw cancellation
                    } catch (failure: Exception) {
                        HakaiLog.warn(LogArea.SEARCH, "lyrics preload failed", failure)
                    }
                }
        }
    }

    private companion object {
        const val PRELOAD_DELAY_MS = 8_000L
    }
}
