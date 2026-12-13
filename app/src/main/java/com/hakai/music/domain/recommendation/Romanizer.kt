package com.hakai.music.domain.recommendation

/**
 * Latin-script readings for titles written in another script.
 *
 * This exists for one recorded defect: `YOASOBI「あの夢をなぞって」` and a romaji upload of the same
 * song share no characters, so [TrackMetadata] gave them different keys and a queue could show one
 * song twice. A reading in Latin is the missing alias.
 *
 * **What is covered and why only this much.** Kana, hangul and Cyrillic are *phonetic*: the reading
 * follows from the characters, by table for kana and Cyrillic and by formula for hangul. Han is not.
 * `群青` is *gunjou* in Japanese and *qúnqīng* in Chinese, and which one it is depends on the song,
 * not the string — a general transliterator (ICU's `Any-Latin`, and every library built on the same
 * data) answers pinyin for both. That is a wrong reading dressed up as a right one, and merging two
 * different songs is a worse failure than leaving one song split, so a title containing Han yields
 * nothing here. `群青` and `Gunjou` therefore stay separate, as they already did.
 *
 * The same rule applies to every script not listed: a title is romanised **only if all of it can
 * be**, so a partial reading never becomes a key.
 *
 * Where a glyph has more than one common spelling, every spelling is produced rather than one being
 * picked — uploads are not consistent, and an alias set costs nothing to widen.
 */
object Romanizer {

    /** More than a handful of ambiguous glyphs means the title is not worth this much guessing. */
    private const val MAX_VARIANTS = 8

    /**
     * @return the Latin readings of [text], or empty when there is nothing to romanise (the text is
     *   already Latin) or when part of it cannot be read (Han, or any script not handled here).
     */
    fun romanize(text: String): Set<String> {
        if (text.isEmpty()) return emptySet()
        val kanaNormalised = buildString(text.length) {
            text.forEach { append(katakanaToHiragana(it)) }
        }
        if (!kanaNormalised.any { it.isRomanisableScript() }) return emptySet()
        if (kanaNormalised.any { it.isUnsupportedScript() }) return emptySet()

        var readings = listOf(StringBuilder())
        var index = 0
        while (index < kanaNormalised.length) {
            val consumed = appendAt(kanaNormalised, index, readings)
            if (consumed.count > MAX_VARIANTS) return emptySet()
            readings = consumed.readings
            index += consumed.width
        }
        return readings.map { it.toString() }.filter { it.isNotBlank() }.toSet()
    }

    private class Step(val readings: List<StringBuilder>, val width: Int) {
        val count: Int get() = readings.size
    }

    private fun appendAt(text: String, index: Int, readings: List<StringBuilder>): Step {
        val char = text[index]

        // Yōon first: きゃ is one sound, and reading き and ゃ separately gives "kiya".
        if (index + 1 < text.length) {
            YOON[text.substring(index, index + 2)]?.let { reading ->
                return Step(readings.appendAll(listOf(reading)), 2)
            }
        }

        // The sokuon has no sound of its own; it doubles the consonant that follows.
        if (char == SOKUON) {
            val next = nextConsonant(text, index + 1)
            return Step(if (next == null) readings else readings.appendAll(listOf(next.toString())), 1)
        }

        // The chōonpu lengthens the vowel before it. Uploads write that both ways, so both are kept.
        if (char == CHOONPU) {
            val previousVowel = readings.firstOrNull()?.lastOrNull()?.takeIf { it in VOWELS }
            val options = if (previousVowel == null) listOf("") else listOf(previousVowel.toString(), "")
            return Step(readings.appendAll(options), 1)
        }

        AMBIGUOUS[char]?.let { options -> return Step(readings.appendAll(options), 1) }
        KANA[char]?.let { reading -> return Step(readings.appendAll(listOf(reading)), 1) }
        CYRILLIC[char.lowercaseChar()]?.let { reading ->
            return Step(readings.appendAll(listOf(reading)), 1)
        }
        hangulSyllable(char)?.let { reading -> return Step(readings.appendAll(listOf(reading)), 1) }

        // Latin, digits, spacing and punctuation pass through untouched; the caller strips
        // punctuation when it turns a reading into a key.
        return Step(readings.appendAll(listOf(char.toString())), 1)
    }

    /**
     * Grows every reading in progress by one option each. With a single option this is an append;
     * with several it forks, which is how one title yields several spellings.
     */
    private fun List<StringBuilder>.appendAll(options: List<String>): List<StringBuilder> {
        if (options.size == 1) {
            forEach { it.append(options.first()) }
            return this
        }
        return flatMap { reading ->
            options.map { option -> StringBuilder(reading).append(option) }
        }
    }

    private fun nextConsonant(text: String, index: Int): Char? {
        if (index >= text.length) return null
        val reading = YOON[text.substring(index, minOf(index + 2, text.length))]
            ?: KANA[text[index]]
            ?: return null
        return reading.firstOrNull()?.takeIf { it !in VOWELS }
    }

    /** Hangul syllables decompose by arithmetic, so Revised Romanization needs no dictionary. */
    private fun hangulSyllable(char: Char): String? {
        val offset = char.code - HANGUL_BASE
        if (offset < 0 || offset >= HANGUL_COUNT) return null
        val initial = offset / (MEDIAL_COUNT * FINAL_COUNT)
        val medial = offset % (MEDIAL_COUNT * FINAL_COUNT) / FINAL_COUNT
        val final = offset % FINAL_COUNT
        return HANGUL_INITIALS[initial] + HANGUL_MEDIALS[medial] + HANGUL_FINALS[final]
    }

    private fun katakanaToHiragana(char: Char): Char =
        if (char.code in KATAKANA_START..KATAKANA_END) Char(char.code - KANA_OFFSET) else char

    private fun Char.isRomanisableScript(): Boolean =
        this in KANA || this in AMBIGUOUS || this == SOKUON || this == CHOONPU ||
            lowercaseChar() in CYRILLIC || code in HANGUL_BASE until (HANGUL_BASE + HANGUL_COUNT)

    /**
     * A letter this object cannot read. Punctuation and symbols are not letters and are allowed
     * through, so `「」`, `・` and `!` never disqualify a title.
     */
    private fun Char.isUnsupportedScript(): Boolean =
        isLetter() && code > LATIN_1_END && !isRomanisableScript()

    private const val LATIN_1_END = 0x00FF
    private const val KATAKANA_START = 0x30A1
    private const val KATAKANA_END = 0x30F6
    private const val KANA_OFFSET = 0x60
    private const val SOKUON = 'っ'
    private const val CHOONPU = 'ー'
    private val VOWELS = setOf('a', 'i', 'u', 'e', 'o')

    private const val HANGUL_BASE = 0xAC00
    private const val MEDIAL_COUNT = 21
    private const val FINAL_COUNT = 28
    private const val HANGUL_COUNT = 19 * MEDIAL_COUNT * FINAL_COUNT

    private val HANGUL_INITIALS = listOf(
        "g", "kk", "n", "d", "tt", "r", "m", "b", "pp", "s", "ss", "", "j", "jj", "ch", "k", "t",
        "p", "h",
    )
    private val HANGUL_MEDIALS = listOf(
        "a", "ae", "ya", "yae", "eo", "e", "yeo", "ye", "o", "wa", "wae", "oe", "yo", "u", "wo",
        "we", "wi", "yu", "eu", "ui", "i",
    )
    private val HANGUL_FINALS = listOf(
        "", "k", "k", "ks", "n", "nj", "nh", "t", "l", "lk", "lm", "lb", "ls", "lt", "lp", "lh",
        "m", "p", "ps", "s", "ss", "ng", "j", "ch", "k", "t", "p", "h",
    )

    /**
     * Glyphs uploads spell more than one way. `を` is the object particle: Hepburn writes it *o*,
     * romaji titles overwhelmingly write it *wo*, and both appear in the wild.
     */
    private val AMBIGUOUS: Map<Char, List<String>> = mapOf(
        'を' to listOf("wo", "o"),
        'づ' to listOf("zu", "du"),
        'ぢ' to listOf("ji", "di"),
    )

    private val YOON: Map<String, String> = mapOf(
        "きゃ" to "kya", "きゅ" to "kyu", "きょ" to "kyo",
        "ぎゃ" to "gya", "ぎゅ" to "gyu", "ぎょ" to "gyo",
        "しゃ" to "sha", "しゅ" to "shu", "しょ" to "sho",
        "じゃ" to "ja", "じゅ" to "ju", "じょ" to "jo",
        "ちゃ" to "cha", "ちゅ" to "chu", "ちょ" to "cho",
        "ぢゃ" to "ja", "ぢゅ" to "ju", "ぢょ" to "jo",
        "にゃ" to "nya", "にゅ" to "nyu", "にょ" to "nyo",
        "ひゃ" to "hya", "ひゅ" to "hyu", "ひょ" to "hyo",
        "びゃ" to "bya", "びゅ" to "byu", "びょ" to "byo",
        "ぴゃ" to "pya", "ぴゅ" to "pyu", "ぴょ" to "pyo",
        "みゃ" to "mya", "みゅ" to "myu", "みょ" to "myo",
        "りゃ" to "rya", "りゅ" to "ryu", "りょ" to "ryo",
        "ふぁ" to "fa", "ふぃ" to "fi", "ふぇ" to "fe", "ふぉ" to "fo",
        "うぃ" to "wi", "うぇ" to "we", "うぉ" to "wo",
        "ゔぁ" to "va", "ゔぃ" to "vi", "ゔぇ" to "ve", "ゔぉ" to "vo",
        "てぃ" to "ti", "でぃ" to "di", "とぅ" to "tu", "どぅ" to "du",
        "しぇ" to "she", "じぇ" to "je", "ちぇ" to "che",
    )

    private val KANA: Map<Char, String> = mapOf(
        'あ' to "a", 'い' to "i", 'う' to "u", 'え' to "e", 'お' to "o",
        'ぁ' to "a", 'ぃ' to "i", 'ぅ' to "u", 'ぇ' to "e", 'ぉ' to "o",
        'か' to "ka", 'き' to "ki", 'く' to "ku", 'け' to "ke", 'こ' to "ko",
        'が' to "ga", 'ぎ' to "gi", 'ぐ' to "gu", 'げ' to "ge", 'ご' to "go",
        'さ' to "sa", 'し' to "shi", 'す' to "su", 'せ' to "se", 'そ' to "so",
        'ざ' to "za", 'じ' to "ji", 'ず' to "zu", 'ぜ' to "ze", 'ぞ' to "zo",
        'た' to "ta", 'ち' to "chi", 'つ' to "tsu", 'て' to "te", 'と' to "to",
        'だ' to "da", 'で' to "de", 'ど' to "do",
        'な' to "na", 'に' to "ni", 'ぬ' to "nu", 'ね' to "ne", 'の' to "no",
        'は' to "ha", 'ひ' to "hi", 'ふ' to "fu", 'へ' to "he", 'ほ' to "ho",
        'ば' to "ba", 'び' to "bi", 'ぶ' to "bu", 'べ' to "be", 'ぼ' to "bo",
        'ぱ' to "pa", 'ぴ' to "pi", 'ぷ' to "pu", 'ぺ' to "pe", 'ぽ' to "po",
        'ま' to "ma", 'み' to "mi", 'む' to "mu", 'め' to "me", 'も' to "mo",
        'や' to "ya", 'ゆ' to "yu", 'よ' to "yo",
        'ゃ' to "ya", 'ゅ' to "yu", 'ょ' to "yo",
        'ら' to "ra", 'り' to "ri", 'る' to "ru", 'れ' to "re", 'ろ' to "ro",
        'わ' to "wa", 'ゐ' to "wi", 'ゑ' to "we", 'ん' to "n",
        'ゔ' to "vu", 'ゎ' to "wa",
    )

    private val CYRILLIC: Map<Char, String> = mapOf(
        'а' to "a", 'б' to "b", 'в' to "v", 'г' to "g", 'д' to "d", 'е' to "e", 'ё' to "yo",
        'ж' to "zh", 'з' to "z", 'и' to "i", 'й' to "y", 'к' to "k", 'л' to "l", 'м' to "m",
        'н' to "n", 'о' to "o", 'п' to "p", 'р' to "r", 'с' to "s", 'т' to "t", 'у' to "u",
        'ф' to "f", 'х' to "kh", 'ц' to "ts", 'ч' to "ch", 'ш' to "sh", 'щ' to "shch",
        'ъ' to "", 'ы' to "y", 'ь' to "", 'э' to "e", 'ю' to "yu", 'я' to "ya",
        'і' to "i", 'ї' to "yi", 'є' to "ye", 'ґ' to "g",
    )
}
