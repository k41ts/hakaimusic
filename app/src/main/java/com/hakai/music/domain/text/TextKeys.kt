package com.hakai.music.domain.text

/**
 * Turning written text into something two strings can be compared on.
 *
 * Track identity and lyrics matching both need the same two operations — drop the decoration a
 * title carries, then reduce what is left to letters and digits — and they need to agree. Two
 * private copies drifting apart would mean a title that resolves to one song for the recommender
 * and to another for the lyrics lookup.
 */
object TextKeys {

    /** Bracketed decoration: `(Official Video)`, `[Lyrics]`, `(Slowed + Reverb)` and friends. */
    private val BRACKETS = Regex("""[\(\[\{][^\)\]\}]*[\)\]\}]""")

    private val WHITESPACE = Regex("""\s+""")

    private val NON_ALNUM = Regex("""[^\p{L}\p{N}]+""")

    /** Removes bracketed decoration and collapses the spacing it leaves behind. */
    fun undecorated(text: String): String =
        text.replace(BRACKETS, " ").replace(WHITESPACE, " ").trim()

    /**
     * Lowercased with punctuation and spacing removed, so typography alone cannot split a song:
     * `Don't Stop Me Now` and `Dont Stop Me Now` land on one key.
     */
    fun canonical(text: String): String = text.lowercase().replace(NON_ALNUM, "").trim()
}
