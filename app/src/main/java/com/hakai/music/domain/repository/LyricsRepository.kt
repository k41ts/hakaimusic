package com.hakai.music.domain.repository

import com.hakai.music.domain.model.Lyrics
import com.hakai.music.domain.model.Track

interface LyricsRepository {

    /**
     * @return the lyrics for [track], or null when nothing good enough was found. Null is a normal
     *   answer — most of a YouTube catalogue has no sheet anywhere — and is remembered so the same
     *   track is not looked up again on every replay.
     */
    suspend fun lyricsFor(track: Track): Lyrics?

    /** Forgets what was cached for a track, so a wrong match can be looked up again. */
    suspend fun forget(trackId: String)
}
