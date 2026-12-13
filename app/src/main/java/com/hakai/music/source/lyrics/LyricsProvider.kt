package com.hakai.music.source.lyrics

import com.hakai.music.domain.lyrics.LyricsCandidate
import com.hakai.music.domain.lyrics.LyricsQuery

/**
 * One place lyrics can be asked for.
 *
 * Providers are asked in order and their answers pooled, because coverage is uneven and
 * complementary: a catalogue that is thin in one place is thick in another. A provider that fails
 * or has nothing returns an empty list — it never decides for the rest.
 */
interface LyricsProvider {

    /** A short name, shown in the UI so a wrong sheet can be attributed rather than guessed at. */
    val name: String

    suspend fun search(query: LyricsQuery): List<LyricsCandidate>
}
