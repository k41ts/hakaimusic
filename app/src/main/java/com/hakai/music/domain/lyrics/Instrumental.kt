package com.hakai.music.domain.lyrics

/**
 * Whether a recording is plainly an instrumental, judged from its raw upload title and uploader.
 *
 * A piano cover of a song shares its title, and often its length, with the original, so a lyrics
 * database answers it with the singer's words. The raw title is read here rather than the cleaned
 * one, because cleaning strips exactly the brackets that say "(Piano Cover)".
 *
 * "Piano" alone is not enough ("Piano Man" has words); it has to come with cover, version, solo
 * and the like, sit inside brackets, or be in the uploader's name.
 */
object Instrumental {

    private const val INSTRUMENTS =
        "piano|violin|cello|guitar|harp|orchestra|orchestral|strings|kalimba|ocarina|flute|" +
            "saxophone|sax|music box|marimba|koto|erhu"

    private val PLAIN = Regex(
        """\b(instrumental|inst\.|karaoke|off[ -]?vocal|no vocals?|without vocals|backing track|""" +
            """minus ?one|orgel|8[ -]?bit|bgm|lo-?fi beats|sleep music|study music|relaxing music|""" +
            """meditation music)\b""",
        RegexOption.IGNORE_CASE,
    )

    private val INSTRUMENT_VERSION = Regex(
        """\b($INSTRUMENTS)\s+(cover|version|ver\.?|solo|arrangement|arr\.?|tutorial|instrumental|""" +
            """medley|collection|ost|theme)\b""",
        RegexOption.IGNORE_CASE,
    )

    private val INSTRUMENT_IN_BRACKETS = Regex(
        """[(\[【「|｜]\s*[^)\]】」]*\b($INSTRUMENTS)\b""",
        RegexOption.IGNORE_CASE,
    )

    private val INSTRUMENT_WORD = Regex("""\b($INSTRUMENTS)\b""", RegexOption.IGNORE_CASE)

    fun looksInstrumental(rawTitle: String, uploader: String?): Boolean =
        PLAIN.containsMatchIn(rawTitle) ||
            INSTRUMENT_VERSION.containsMatchIn(rawTitle) ||
            INSTRUMENT_IN_BRACKETS.containsMatchIn(rawTitle) ||
            (uploader != null && INSTRUMENT_WORD.containsMatchIn(uploader))
}
