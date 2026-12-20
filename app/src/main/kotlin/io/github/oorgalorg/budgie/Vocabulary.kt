package io.github.oorgalorg.budgie

import java.util.Locale
import java.util.regex.Pattern

/**
 * Your own words and names: a term, and optionally what the recognizer writes instead.
 * Stored in the `vocabulary` pref, one entry per line: `Term = heard1, heard2` or just `Term`.
 * The data model follows SGudbrandsson/phone-whisper; the single-pass replacement follows
 * saltchang/phone-whisper, so one replacement never feeds another.
 */
data class VocabularyEntry(val term: String, val heard: List<String> = emptyList())

class Vocabulary(val entries: List<VocabularyEntry>) {

    /** Lowercased spelling with collapsed spaces → term. */
    private val replacements: Map<String, String>
    private val pattern: Pattern?

    init {
        val map = LinkedHashMap<String, String>()
        for (entry in entries) {
            for (heard in entry.heard) map.putIfAbsent(key(heard), entry.term)
            // The bare term is matched too when its casing carries meaning ("iPhone", "GPT4"), so
            // "iphone" becomes "iPhone". A term like "Will" is left alone: "will" is a word.
            if (enforcesCase(entry.term)) map.putIfAbsent(key(entry.term), entry.term)
        }
        map.keys.removeAll { it.isEmpty() }
        replacements = map
        pattern = if (map.isEmpty()) null else {
            // Longest first, so "Claude Code" wins over "Claude".
            val alternatives = map.keys.sortedByDescending { it.length }.joinToString("|") { spelling ->
                spelling.split(' ').joinToString("\\s+") { Pattern.quote(it) }
            }
            Pattern.compile(
                "(?<![\\p{L}\\p{N}])(?:$alternatives)(?![\\p{L}\\p{N}])",
                Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE,
            )
        }
    }

    val isEmpty get() = entries.isEmpty()

    /** Replaces every heard spelling with its term in one pass over [text]. */
    fun apply(text: String): String {
        val p = pattern ?: return text
        val matcher = p.matcher(text)
        val out = StringBuilder()
        var last = 0
        while (matcher.find()) {
            out.append(text, last, matcher.start())
            out.append(replacements[key(matcher.group())] ?: matcher.group())
            last = matcher.end()
        }
        out.append(text, last, text.length)
        return out.toString()
    }

    /** Appended to the cleanup and translation prompt, or null without entries. */
    fun promptHint(): String? {
        if (entries.isEmpty()) return null
        return "Spell these words and names exactly as written here: " +
            entries.joinToString(", ") { it.term } + "."
    }

    companion object {
        const val MAX_ENTRIES = 500

        val EMPTY = Vocabulary(emptyList())

        private val WHITESPACE = Regex("\\s+")
        @Volatile private var cached: Pair<String, Vocabulary>? = null

        /** One line per entry: `Term` or `Term = heard1, heard2`. */
        fun format(entries: List<VocabularyEntry>): String =
            entries.joinToString("\n") { entry ->
                if (entry.heard.isEmpty()) entry.term
                else entry.term + " = " + entry.heard.joinToString(", ")
            }

        /**
         * Why this term and heard list cannot be saved, or null when they can.
         * [editingIndex] is the entry being changed, or null when adding.
         */
        fun editorError(
            existing: List<VocabularyEntry>,
            editingIndex: Int?,
            term: String,
            heard: List<String>,
        ): String? {
            val spelling = term.trim()
            if (spelling.isEmpty()) return "Enter the correct spelling"
            if ('=' in spelling) return "The correct spelling cannot contain ="
            if (',' in spelling) return "The correct spelling cannot contain a comma"
            // A line starting with # is a comment: the word would vanish from the list.
            if (spelling.startsWith("#")) return "The correct spelling cannot start with #"
            if (editingIndex == null && existing.size >= MAX_ENTRIES) {
                return "At most $MAX_ENTRIES words fit in the vocabulary"
            }
            val duplicateTerm = existing.withIndex().any { (i, entry) ->
                i != editingIndex && entry.term.equals(spelling, ignoreCase = true)
            }
            if (duplicateTerm) return "That spelling is already in the list"

            val seen = mutableSetOf<String>()
            for (raw in heard) {
                val heardSpelling = raw.trim()
                if (heardSpelling.isEmpty()) continue
                if (',' in heardSpelling) return "A heard spelling cannot contain a comma"
                val key = heardSpelling.lowercase(java.util.Locale.ROOT)
                if (!seen.add(key)) return "Each heard spelling can appear only once"
            }
            return null
        }

        /** Trim the term and drop blank or repeated heard spellings. */
        fun normalizeEntry(term: String, heard: List<String>): VocabularyEntry {
            val spelling = term.trim()
            val cleaned = mutableListOf<String>()
            val seen = mutableSetOf<String>()
            for (raw in heard) {
                val heardSpelling = raw.trim()
                if (heardSpelling.isEmpty()) continue
                if (heardSpelling.equals(spelling, ignoreCase = false)) continue
                if (!seen.add(heardSpelling.lowercase(java.util.Locale.ROOT))) continue
                cleaned += heardSpelling
            }
            return VocabularyEntry(spelling, cleaned)
        }

        fun parse(text: String?): Vocabulary {
            if (text.isNullOrBlank()) return EMPTY
            cached?.let { if (it.first == text) return it.second }
            val entries = acceptedEntries(text).take(MAX_ENTRIES)
            return Vocabulary(entries).also { cached = text to it }
        }

        /** Every parsed entry, including those past [MAX_ENTRIES]. Comments and blank lines are skipped. */
        fun acceptedEntries(text: String?): List<VocabularyEntry> {
            if (text.isNullOrBlank()) return emptyList()
            return text.lineSequence().mapNotNull { parseLine(it) }.toList()
        }

        /**
         * Replace the [entryIndex]-th parsed entry and keep every other stored line as typed.
         * Comment lines, blank lines, and entries past [MAX_ENTRIES] stay in the pref.
         */
        fun replaceEntry(text: String?, entryIndex: Int, entry: VocabularyEntry): String {
            val lines = storedLines(text)
            val lineIndex = lineIndexOfEntry(lines, entryIndex)
                ?: return appendEntry(text, entry)
            lines[lineIndex] = format(listOf(entry))
            return lines.joinToString("\n")
        }

        /** Remove the [entryIndex]-th parsed entry and keep every other stored line. */
        fun removeEntry(text: String?, entryIndex: Int): String {
            val lines = storedLines(text)
            val lineIndex = lineIndexOfEntry(lines, entryIndex) ?: return text.orEmpty()
            lines.removeAt(lineIndex)
            return lines.joinToString("\n")
        }

        /** Add one entry at the end and keep the lines already stored. */
        fun appendEntry(text: String?, entry: VocabularyEntry): String {
            val line = format(listOf(entry))
            val raw = text.orEmpty().trimEnd()
            return if (raw.isEmpty()) line else "$raw\n$line"
        }

        private fun parseLine(line: String): VocabularyEntry? {
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) return null
            val term = trimmed.substringBefore('=').trim()
            if (term.isEmpty()) return null
            val heard = if ('=' in trimmed) {
                trimmed.substringAfter('=').split(',').map { it.trim() }
                    .filter { it.isNotEmpty() && !it.equals(term, ignoreCase = false) }
            } else emptyList()
            return VocabularyEntry(term, heard)
        }

        private fun storedLines(text: String?): MutableList<String> {
            if (text.isNullOrEmpty()) return mutableListOf()
            // Split as [acceptedEntries] does (\n, \r\n or a lone \r), so an entry's index finds its line.
            return text.lines().toMutableList()
        }

        private fun lineIndexOfEntry(lines: List<String>, entryIndex: Int): Int? {
            var seen = 0
            for ((i, line) in lines.withIndex()) {
                if (parseLine(line) == null) continue
                if (seen == entryIndex) return i
                seen++
            }
            return null
        }

        /**
         * A term whose casing a plain "first letter capitalized" can't produce: a capital after
         * the first letter, or a digit.
         */
        fun enforcesCase(term: String): Boolean =
            term.drop(1).any { it.isUpperCase() } || term.any { it.isDigit() }

        private fun key(spelling: String) = spelling.trim().split(WHITESPACE).joinToString(" ").lowercase(Locale.ROOT)
    }
}
