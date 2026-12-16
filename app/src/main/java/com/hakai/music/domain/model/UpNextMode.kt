package com.hakai.music.domain.model

/**
 * What the songs added to Up next on their own are about. The listener picks it in Up next; the
 * songs they added themselves are never touched by it.
 */
enum class UpNextMode {
    /** Songs like this one, by other artists. */
    SIMILAR,

    /** More songs by the artist of the song playing. */
    ARTIST,
}
