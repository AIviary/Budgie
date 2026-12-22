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
 */
class Vocabulary(val entries: List<VocabularyEntry>) {

    /** The key of each spelling, mapped to the term it becomes; the first entry to claim it wins. */
    private val replacements = LinkedHashMap<String, String>()

    /** Each key's spelling as typed (trimmed, one space between words), for the pattern. */
    private val spellingsByKey = LinkedHashMap<String, String>()

    init {
        for (entry in entries) {
            // The bare term is matched too where its casing carries meaning ("iphone" -> "iPhone").
            val spellings = if (enforcesCase(entry.term)) entry.heard + entry.term else entry.heard
            for (spelling in spellings) {
                val typed = spelling.trim().replace(SPACES, " ")
                val key = keyOf(typed)
                if (key.isEmpty() || key in replacements) continue
                replacements[key] = entry.term
                spellingsByKey[key] = typed
            }
        }
    }

    /** Compiled once per list; null without anything to match. */
    private val matcher: Pattern? by lazy {
        if (replacements.isEmpty()) return@lazy null
        // From the spellings as typed, not their keys; the pattern is case-insensitive anyway.
        val choices = spellingsByKey.values
            .sortedByDescending { it.length }
            .joinToString("|") { spelling -> spelling.split(' ').joinToString("\\s+") { word -> Pattern.quote(word) } }
        Pattern.compile("$NOT_AFTER_WORD(?:$choices)$NOT_BEFORE_WORD", Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE)
    }

    fun apply(text: String): String {
        val found = (matcher ?: return text).matcher(text)
        if (!found.find()) return text
        val out = StringBuilder(text.length)
        var copied = 0
        do {
            out.append(text, copied, found.start())
            val heard = found.group()
            // The key folds as the pattern compares, so a match always has one; never guess.
            out.append(replacements[keyOf(heard)] ?: heard)
            copied = found.end()
        } while (found.find())
        return out.append(text, copied, text.length).toString()
    }

    /** For the cleanup prompt; only the parsed entries. */
    fun promptHint(): String? {
        if (entries.isEmpty()) return null
        return "Spell these words and names exactly as written here: " + entries.joinToString(", ") { it.term } + "."
    }

    companion object {
        const val MAX_ENTRIES = 500

        val EMPTY = Vocabulary(emptyList())

        /**
         * No letter, combining mark or digit, in any script, right before or after a match: a
         * vowel sign (Devanagari, Thai), an Arabic haraka or a decomposed accent is part of its word.
         */
        private const val NOT_AFTER_WORD = "(?<![\\p{L}\\p{M}\\p{N}])"
        private const val NOT_BEFORE_WORD = "(?![\\p{L}\\p{M}\\p{N}])"
        private val LINE_BREAK = Regex("\r\n|\r|\n")
        private val SPACES = Regex("\\s+")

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

        fun appendEntry(text: String?, entry: VocabularyEntry): String {
            val before = text.orEmpty().trimEnd()
            return if (before.isEmpty()) lineFor(entry) else before + "\n" + lineFor(entry)
        }

        /** A capital after the first character, or a digit: then the bare term's casing carries meaning. */
        fun enforcesCase(term: String): Boolean = term.drop(1).any(Char::isUpperCase) || term.any(Char::isDigit)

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

        /**
         * Trimmed, inner whitespace runs as one space, each character folded as the
         * case-insensitive pattern compares it (upper, then lower case). Unlike `lowercase()`,
         * this never changes the length, so "İzmir", "IZMIR" and "izmir" share one key.
         */
        private fun keyOf(spelling: String): String {
            val spaced = spelling.trim().replace(SPACES, " ")
            val folded = StringBuilder(spaced.length)
            var at = 0
            while (at < spaced.length) {
                val point = spaced.codePointAt(at)
                folded.appendCodePoint(Character.toLowerCase(Character.toUpperCase(point)))
                at += Character.charCount(point)
            }
            return folded.toString()
        }
    }
}
