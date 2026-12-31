package io.github.oorgalorg.budgie

import java.util.concurrent.ConcurrentHashMap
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
        if (replacements.isEmpty()) null else wholeWords(replacements.keys.sortedByDescending { it.length })
    }

    fun apply(text: String): String {
        val pattern = matcher ?: return text
        // Same length as the text, index for index, so a match's bounds hold for both.
        val folded = fold(text)
        var out: StringBuilder? = null
        var copied = 0
        eachMatch(pattern, folded) { start, end ->
            val built = out ?: StringBuilder(text.length).also { out = it }
            built.append(text, copied, start)
            // The match is folded text: with its spaces collapsed it is exactly one of the keys.
            val key = folded.substring(start, end).replace(SPACES, " ")
            built.append(replacements[key] ?: text.substring(start, end))
            copied = end
        }
        return out?.append(text, copied, text.length)?.toString() ?: text
    }

    /**
     * For the cleanup prompt: only entries whose term or a heard spelling is in [transcript],
     * with their heard spellings. Null when none of them is in this transcript.
     */
    fun promptHint(transcript: String): String? {
        val folded = fold(transcript)
        // Not one pass of [spellingMatcher]: its longest-first choice hides "York" in "New York".
        val relevant = entries.filter { entry -> has(folded, entry.term) || entry.heard.any { has(folded, it) } }
        if (relevant.isEmpty()) return null
        return HINT_START + format(relevant).replace("\n", "; ") + HINT_END
    }

    /**
     * [cleaned] with the vocabulary applied. A term that cleanup wrote where [sent] had neither
     * that term nor one of its heard spellings goes back to the words [sent] had there. Other
     * cleanup edits stay.
     */
    fun withoutInventedTerms(sent: String, cleaned: String): String {
        val applied = apply(cleaned)
        // Only a chunk that holds a term is ever changed, so without one there is nothing to undo.
        if (spellingSpans(applied).isEmpty()) return applied
        val undone = undoInvented(sent, applied)
        return if (undone == applied) applied else apply(undone)
    }

    /** Whole-word match of [spelling] in [text], with the same fold and bounds as [apply]. */
    internal fun containsSpelling(text: String, spelling: String): Boolean = has(fold(text), spelling)

    /** Each spelling's own pattern by its key, compiled once: the hint and the alignment ask often. */
    private val spellingPatterns = ConcurrentHashMap<String, Pattern>()

    /** [containsSpelling] over text that is [fold]ed already. */
    private fun has(folded: String, spelling: String): Boolean {
        val key = keyOf(spelling)
        if (key.isEmpty()) return false
        eachMatch(spellingPatterns.getOrPut(key) { wholeWords(listOf(key)) }, folded) { _, _ -> return true }
        return false
    }

    /** Each term and heard spelling, longest first, for aligning [sent] with the cleanup reply. */
    private val spellingMatcher: Pattern? by lazy {
        val keys = LinkedHashSet<String>()
        for (entry in entries) {
            keyOf(entry.term).takeIf { it.isNotEmpty() }?.let(keys::add)
            for (heard in entry.heard) keyOf(heard).takeIf { it.isNotEmpty() }?.let(keys::add)
        }
        if (keys.isEmpty()) null else wholeWords(keys.sortedByDescending { it.length })
    }

    private data class Token(val start: Int, val end: Int, val folded: String)

    private fun undoInvented(sent: String, cleaned: String): String {
        val sentTokens = tokens(sent)
        val cleanedTokens = tokens(cleaned)
        // shortcut: no alignment past MAX_ALIGN_CELLS (its table would take too much memory), so an
        // invented term stays there; upgrade to a linear-space diff if long dictations need the check.
        if ((sentTokens.size + 1L) * (cleanedTokens.size + 1) > MAX_ALIGN_CELLS) return cleaned
        val pairs = lcsPairs(sentTokens, cleanedTokens)
        val out = StringBuilder(cleaned.length)
        var copied = 0
        var sentAt = 0
        var cleanedAt = 0
        fun takeChunk(sentTo: Int, cleanedTo: Int) {
            if (cleanedAt >= cleanedTo) return
            val start = cleanedTokens[cleanedAt].start
            val end = cleanedTokens[cleanedTo - 1].end
            out.append(cleaned, copied, start)
            val cleanedChunk = cleaned.substring(start, end)
            val sentChunk =
                if (sentAt < sentTo) sent.substring(sentTokens[sentAt].start, sentTokens[sentTo - 1].end) else ""
            if (keepsTerms(sentChunk, cleanedChunk)) {
                out.append(cleanedChunk)
                copied = end
            } else if (sentChunk.isEmpty()) {
                copied = dropInserted(cleaned, end, out)
            } else {
                out.append(sentChunk)
                copied = end
            }
        }
        for ((sentIndex, cleanedIndex) in pairs) {
            takeChunk(sentIndex, cleanedIndex)
            sentAt = sentIndex + 1
            cleanedAt = cleanedIndex + 1
        }
        takeChunk(sentTokens.size, cleanedTokens.size)
        return out.append(cleaned, copied, cleaned.length).toString()
    }

    /** True when every term in [cleanedChunk] is the term or a heard spelling from [sentChunk]. */
    private fun keepsTerms(sentChunk: String, cleanedChunk: String): Boolean {
        val sentFolded = fold(sentChunk)
        return entries.none { entry ->
            writesTerm(cleanedChunk, entry.term) && !has(sentFolded, entry.term) && entry.heard.none { has(sentFolded, it) }
        }
    }

    /** [term] in [chunk]. A short word in capitals ("AM") counts only as written: "am" is an everyday word. */
    private fun writesTerm(chunk: String, term: String): Boolean {
        if (!shortCapitals(term)) return containsSpelling(chunk, term)
        // A key ([keyOf]) is trimmed, so none starts with the line break of this cache key.
        eachMatch(spellingPatterns.getOrPut("\n$term") { wholeWords(listOf(term)) }, chunk) { _, _ -> return true }
        return false
    }

    /** Drop an invented term that cleanup inserted, and one leftover space. */
    private fun dropInserted(cleaned: String, end: Int, out: StringBuilder): Int {
        if (end < cleaned.length && cleaned[end] == ' ' && (out.isEmpty() || out.last() == ' ')) return end + 1
        if (out.isNotEmpty() && out.last() == ' ' && end == cleaned.length) {
            out.setLength(out.length - 1)
        }
        return end
    }

    private fun tokens(text: String): List<Token> {
        val spans = spellingSpans(text)
        val out = ArrayList<Token>()
        var at = 0
        for (span in spans) {
            addWords(text, at, span.first, out)
            out.add(Token(span.first, span.second, fold(text.substring(span.first, span.second))))
            at = span.second
        }
        addWords(text, at, text.length, out)
        return out
    }

    private fun addWords(text: String, from: Int, to: Int, out: MutableList<Token>) {
        var at = from
        while (at < to) {
            val point = text.codePointAt(at)
            val size = Character.charCount(point)
            if (!isWordChar(point)) {
                at += size
                continue
            }
            val start = at
            at += size
            while (at < to) {
                val next = text.codePointAt(at)
                if (!isWordChar(next)) break
                at += Character.charCount(next)
            }
            out.add(Token(start, at, fold(text.substring(start, at))))
        }
    }

    /** Non-overlapping whole-word spans of a term or a heard spelling, longest first. */
    private fun spellingSpans(text: String): List<Pair<Int, Int>> {
        val pattern = spellingMatcher ?: return emptyList()
        val spans = ArrayList<Pair<Int, Int>>()
        eachMatch(pattern, fold(text)) { start, end -> spans.add(start to end) }
        return spans
    }

    private fun lcsPairs(sent: List<Token>, cleaned: List<Token>): List<Pair<Int, Int>> {
        val n = sent.size
        val m = cleaned.size
        val dp = Array(n + 1) { IntArray(m + 1) }
        for (i in n - 1 downTo 0) {
            for (j in m - 1 downTo 0) {
                dp[i][j] = if (sent[i].folded == cleaned[j].folded) dp[i + 1][j + 1] + 1
                else maxOf(dp[i + 1][j], dp[i][j + 1])
            }
        }
        val pairs = ArrayList<Pair<Int, Int>>()
        var i = 0
        var j = 0
        while (i < n && j < m) {
            when {
                sent[i].folded == cleaned[j].folded -> {
                    pairs.add(i to j)
                    i++
                    j++
                }
                dp[i + 1][j] >= dp[i][j + 1] -> i++
                else -> j++
            }
        }
        return pairs
    }

    companion object {
        const val MAX_ENTRIES = 500

        /** The largest alignment table, in cells: that of 2,000 sent × 2,000 reply words, 16 MB. */
        internal const val MAX_ALIGN_CELLS = 2_001L * 2_001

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

        /** One whole-word pattern for the folded [keys], tried in their order. */
        private fun wholeWords(keys: List<String>): Pattern {
            // Keys are folded already, so no case flag: the engine compares code points as they are.
            val choices = keys.joinToString("|") { key -> key.split(' ').joinToString("$WHITESPACE+") { Pattern.quote(it) } }
            return Pattern.compile("$NOT_AFTER_WORD(?:$choices)$NOT_BEFORE_WORD")
        }

        /** Each whole-word match of [pattern] in [folded], left to right, none overlapping. */
        private inline fun eachMatch(pattern: Pattern, folded: String, onMatch: (start: Int, end: Int) -> Unit) {
            val found = pattern.matcher(folded)
            var from = 0
            while (found.find(from)) {
                val start = found.start()
                // The JVM's lookbehind sees one UTF-16 unit, so a letter outside the BMP (a surrogate
                // pair) right before the match is checked here, by code point (deep review).
                if (start > 0 && isWordChar(Character.codePointBefore(folded, start))) {
                    from = start + 1
                    continue
                }
                onMatch(start, found.end())
                from = found.end()
            }
        }

        /** The last raw text and its parse: the service parses on every dictation. */
        @Volatile private var last: Pair<String, Vocabulary>? = null

        fun format(entries: List<VocabularyEntry>): String = entries.joinToString("\n", transform = ::lineFor)

        /** Why the editor can't save this entry, or null. */
        fun editorError(existing: List<VocabularyEntry>, editingIndex: Int?, term: String, heard: List<String>): UiText? {
            val name = term.trim()
            when {
                name.isEmpty() -> return UiText(R.string.enter_the_correct_spelling)
                '=' in name -> return UiText(R.string.the_correct_spelling_cant_contain)
                ',' in name -> return UiText(R.string.the_correct_spelling_cant_contain_a)
                // The line would read as a comment.
                name.startsWith('#') -> return UiText(R.string.the_correct_spelling_cant_start)
                editingIndex == null && existing.size >= MAX_ENTRIES -> return UiText(R.string.at_most_words_fit_in, MAX_ENTRIES)
            }
            val taken = existing.withIndex().any { (index, entry) -> index != editingIndex && entry.term.equals(name, ignoreCase = true) }
            if (taken) return UiText(R.string.that_spelling_is_already_in)
            val keys = HashSet<String>()
            for (spelling in heard.map(String::trim).filter(String::isNotEmpty)) {
                if (',' in spelling) return UiText(R.string.a_heard_spelling_cant_contain)
                if (!keys.add(keyOf(spelling))) return UiText(R.string.each_heard_spelling_can_appear)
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
            if (shortCapitals(term)) return false
            return term.drop(1).any(Char::isUpperCase) || term.any(Char::isDigit)
        }

        private fun shortCapitals(term: String): Boolean =
            term.length <= SHORT_CAPITALS && term.all(Char::isUpperCase)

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
