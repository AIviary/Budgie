package io.github.oorgalorg.budgie

import java.util.regex.Pattern

// Your own words and names, stored in the `vocabulary` pref
// (docs/specs/09-service-and-final-check.md, "Vocabulary").

/** One stored line: the [term] as it should be written, and how the recognizer tends to hear it. */
data class VocabularyEntry(val term: String, val heard: List<String> = emptyList())

/**
 * The parsed list. [apply] replaces heard spellings with their terms in one left-to-right pass:
 * longest spelling first, whole words only (in any script), case-insensitive, and a replacement
 * is never matched again.
 *
 * Case is handled by Budgie, not by the regex engine: the pattern is built from the folded keys
 * and runs, case-sensitive, over a folded copy of the text ([fold]). Android's regex (ICU) and
 * the JVM's fold case differently with `CASE_INSENSITIVE` ("İ", "ß"); this way both match alike.
 */
class Vocabulary(val entries: List<VocabularyEntry>) {

    /** The key of each spelling, mapped to the term it becomes; the first entry to claim it wins. */
    private val replacements = LinkedHashMap<String, String>()

    init {
        for (entry in entries) {
            // The bare term is matched too where its casing carries meaning ("iphone" -> "iPhone").
            val spellings = if (enforcesCase(entry.term)) entry.heard + entry.term else entry.heard
            for (spelling in spellings) {
                val key = keyOf(spelling)
                if (key.isNotEmpty()) replacements.putIfAbsent(key, entry.term)
            }
        }
    }

    /** Compiled once per list; null without anything to match. */
    private val matcher: Pattern? by lazy {
        if (replacements.isEmpty()) return@lazy null
        // Keys are folded already, so no case flag: the engine compares code points as they are.
        val choices = replacements.keys
            .sortedByDescending { it.length }
            .joinToString("|") { key -> key.split(' ').joinToString("$WHITESPACE+") { word -> Pattern.quote(word) } }
        Pattern.compile("$NOT_AFTER_WORD(?:$choices)$NOT_BEFORE_WORD")
    }

    fun apply(text: String): String {
        val pattern = matcher ?: return text
        // Same length as the text, index for index, so a match's bounds hold for both.
        val folded = fold(text)
        val found = pattern.matcher(folded)
        var out: StringBuilder? = null
        var copied = 0
        var from = 0
        while (found.find(from)) {
            val start = found.start()
            // The JVM's lookbehind sees one UTF-16 unit, so a letter outside the BMP (a surrogate
            // pair) right before the match is checked here, by code point (deep review).
            if (start > 0 && isWordChar(Character.codePointBefore(folded, start))) {
                from = start + 1
                continue
            }
            val built = out ?: StringBuilder(text.length).also { out = it }
            built.append(text, copied, start)
            // The match is folded text: with its spaces collapsed it is exactly one of the keys.
            val key = found.group().replace(SPACES, " ")
            built.append(replacements[key] ?: text.substring(start, found.end()))
            copied = found.end()
            from = copied
        }
        return out?.append(text, copied, text.length)?.toString() ?: text
    }

    /** For the cleanup prompt; only the parsed entries, with their heard spellings. */
    fun promptHint(): String? {
        if (entries.isEmpty()) return null
        return HINT_START + format(entries).replace("\n", "; ") + HINT_END
    }

    /**
     * True when [cleaned] holds a term that [sent] did not hold, and [sent] also held none of
     * that term's heard spellings. Cleanup must not invent a vocabulary term for another word.
     */
    fun introducesTerm(sent: String, cleaned: String): Boolean {
        val applied = apply(cleaned)
        return entries.any { entry ->
            containsSpelling(applied, entry.term) &&
                !containsSpelling(sent, entry.term) &&
                entry.heard.none { containsSpelling(sent, it) }
        }
    }

    /** Whole-word match of [spelling] in [text], with the same fold and bounds as [apply]. */
    internal fun containsSpelling(text: String, spelling: String): Boolean {
        val key = keyOf(spelling)
        if (key.isEmpty()) return false
        val folded = fold(text)
        val pattern = Pattern.compile(
            "$NOT_AFTER_WORD(?:${key.split(' ').joinToString("$WHITESPACE+") { Pattern.quote(it) }})$NOT_BEFORE_WORD",
        )
        val found = pattern.matcher(folded)
        var from = 0
        while (found.find(from)) {
            val start = found.start()
            if (start > 0 && isWordChar(Character.codePointBefore(folded, start))) {
                from = start + 1
                continue
            }
            return true
        }
        return false
    }

    companion object {
        const val MAX_ENTRIES = 500

        private const val HINT_START = "Spell these words and names exactly as written here. Replace a word or phrase only " +
            "when it is a heard spelling listed with that term. Do not replace an unrelated word: "
        private const val HINT_END = ". Never add one that was not said."

        /** The longest all-capitals term that isn't matched by itself. */
        private const val SHORT_CAPITALS = 3

        val EMPTY = Vocabulary(emptyList())

        /**
         * No letter, combining mark or digit, in any script, right before or after a match: a
         * vowel sign (Devanagari, Thai), an Arabic haraka or a decomposed accent is part of its word.
         */
        private const val NOT_AFTER_WORD = "(?<![\\p{L}\\p{M}\\p{N}])"
        private const val NOT_BEFORE_WORD = "(?![\\p{L}\\p{M}\\p{N}])"
        private val LINE_BREAK = Regex("\r\n|\r|\n")
        /**
         * Unicode's White_Space, spelt out: `\\s` is ASCII-only on the JVM and Unicode-wide on
         * Android, and the two must agree.
         */
        private const val WHITESPACE =
            "[\\t\\n\\u000B\\f\\r \\u0085\\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000]"
        private val SPACES = Regex("$WHITESPACE+")

        /** The last raw text and its parse: the service parses on every dictation. */
        @Volatile private var last: Pair<String, Vocabulary>? = null

        fun format(entries: List<VocabularyEntry>): String = entries.joinToString("\n", transform = ::lineFor)

        /** Why the editor can't save this entry, or null. */
        fun editorError(existing: List<VocabularyEntry>, editingIndex: Int?, term: String, heard: List<String>): String? {
            val name = term.trim()
            when {
                name.isEmpty() -> return "Enter the correct spelling"
                '=' in name -> return "The correct spelling can't contain ="
                ',' in name -> return "The correct spelling can't contain a comma"
                // The line would read as a comment.
                name.startsWith('#') -> return "The correct spelling can't start with #"
                editingIndex == null && existing.size >= MAX_ENTRIES -> return "At most $MAX_ENTRIES words fit in the vocabulary"
            }
            val taken = existing.withIndex().any { (index, entry) -> index != editingIndex && entry.term.equals(name, ignoreCase = true) }
            if (taken) return "That spelling is already in the list"
            val keys = HashSet<String>()
            for (spelling in heard.map(String::trim).filter(String::isNotEmpty)) {
                if (',' in spelling) return "A heard spelling can't contain a comma"
                if (!keys.add(keyOf(spelling))) return "Each heard spelling can appear only once"
            }
            return null
        }

        /** The entry as the editor stores it: trimmed, without empty, repeated or redundant spellings. */
        fun normalizeEntry(term: String, heard: List<String>): VocabularyEntry {
            val name = term.trim()
            val keys = HashSet<String>()
            val spellings = heard.map(String::trim).filter { it.isNotEmpty() && it != name && keys.add(keyOf(it)) }
            return VocabularyEntry(name, spellings)
        }

        /** The first [MAX_ENTRIES] entries of [text]. */
        fun parse(text: String?): Vocabulary {
            if (text.isNullOrBlank()) return EMPTY
            last?.let { (raw, parsed) -> if (raw == text) return parsed }
            val parsed = Vocabulary(acceptedEntries(text).take(MAX_ENTRIES))
            last = text to parsed
            return parsed
        }

        /** Every entry in [text], past [MAX_ENTRIES] too. */
        fun acceptedEntries(text: String?): List<VocabularyEntry> =
            if (text.isNullOrBlank()) emptyList() else text.split(LINE_BREAK).mapNotNull(::parseLine)

        /** The [entryIndex]-th entry's line becomes [entry]; every other line stays as typed. */
        fun replaceEntry(text: String?, entryIndex: Int, entry: VocabularyEntry): String {
            val lines = linesOf(text)
            val at = lineOfEntry(lines, entryIndex) ?: return appendEntry(text, entry)
            lines[at] = lineFor(entry)
            return lines.joinToString("\n")
        }

        fun removeEntry(text: String?, entryIndex: Int): String {
            val lines = linesOf(text)
            val at = lineOfEntry(lines, entryIndex) ?: return text.orEmpty()
            lines.removeAt(at)
            return lines.joinToString("\n")
        }

        /**
         * [typed] was edited from [opened] while [stored] changed too (a sync): the lines that
         * [stored] gained are added and the ones it lost are taken out; the rest is as typed.
         */
        fun rebase(typed: String, opened: String, stored: String): String {
            if (opened == stored) return typed
            val before = opened.lines().toSet()
            val now = stored.lines()
            val lost = before - now.toSet()
            val kept = typed.lines().filter { it.isBlank() || it !in lost }
            val gained = now.filter { it.isNotBlank() && it !in before && it !in kept }
            return (kept + gained).joinToString("\n")
        }

        fun appendEntry(text: String?, entry: VocabularyEntry): String {
            val before = text.orEmpty().trimEnd()
            return if (before.isEmpty()) lineFor(entry) else before + "\n" + lineFor(entry)
        }

        /**
         * A capital after the first character, or a digit: then the bare term's casing carries
         * meaning. Not for a short word in capitals only ("US", "IT", "AM"): its lower case is an
         * everyday word, so only its heard spellings are matched (deep review).
         */
        fun enforcesCase(term: String): Boolean {
            if (term.length <= SHORT_CAPITALS && term.all(Char::isUpperCase)) return false
            return term.drop(1).any(Char::isUpperCase) || term.any(Char::isDigit)
        }

        /** `Term`, or `Term = a, b`; a comment, a blank line or an empty term gives null. */
        private fun parseLine(line: String): VocabularyEntry? {
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith('#')) return null
            val equals = trimmed.indexOf('=')
            if (equals < 0) return VocabularyEntry(trimmed)
            val name = trimmed.substring(0, equals).trim()
            if (name.isEmpty()) return null
            val heard = trimmed.substring(equals + 1).split(',').map(String::trim).filter { it.isNotEmpty() && it != name }
            return VocabularyEntry(name, heard)
        }

        private fun lineFor(entry: VocabularyEntry): String =
            if (entry.heard.isEmpty()) entry.term else entry.term + " = " + entry.heard.joinToString(", ")

        private fun linesOf(text: String?): MutableList<String> = text.orEmpty().split(LINE_BREAK).toMutableList()

        private fun lineOfEntry(lines: List<String>, entryIndex: Int): Int? {
            if (entryIndex < 0) return null
            var seen = 0
            for ((at, line) in lines.withIndex()) {
                if (parseLine(line) == null) continue
                if (seen == entryIndex) return at
                seen++
            }
            return null
        }

        /** Trimmed, inner whitespace runs as one space, then [fold]ed: how spellings are compared. */
        private fun keyOf(spelling: String): String = fold(spelling.trim().replace(SPACES, " "))

        /**
         * Each code point to the lower case of its upper case (simple, one-to-one mappings), so
         * "İzmir", "IZMIR" and "izmir" all become "izmir", while "ß" stays "ß" (no "ss"). A
         * mapping that would change the UTF-16 length, or turn a word character (letter, mark,
         * digit) into a non-word one or back, is skipped: the folded text then has the same
         * length as the original, index for index, and the whole-word checks see what the
         * original has.
         */
        internal fun fold(text: String): String {
            val out = StringBuilder(text.length)
            var at = 0
            while (at < text.length) {
                val point = text.codePointAt(at)
                val mapped = Character.toLowerCase(Character.toUpperCase(point))
                val keep = Character.charCount(mapped) != Character.charCount(point) || isWordChar(mapped) != isWordChar(point)
                out.appendCodePoint(if (keep) point else mapped)
                at += Character.charCount(point)
            }
            return out.toString()
        }

        /** The classes of [NOT_AFTER_WORD]: letters (L), marks (M) and numbers (N). */
        private fun isWordChar(point: Int): Boolean = when (Character.getType(point).toByte()) {
            Character.UPPERCASE_LETTER, Character.LOWERCASE_LETTER, Character.TITLECASE_LETTER,
            Character.MODIFIER_LETTER, Character.OTHER_LETTER,
            Character.NON_SPACING_MARK, Character.ENCLOSING_MARK, Character.COMBINING_SPACING_MARK,
            Character.DECIMAL_DIGIT_NUMBER, Character.LETTER_NUMBER, Character.OTHER_NUMBER -> true
            else -> false
        }
    }
}
