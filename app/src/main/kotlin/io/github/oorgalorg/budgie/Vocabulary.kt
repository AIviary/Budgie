package io.github.oorgalorg.budgie

// Your own words and names, stored in the `vocabulary` pref
// (docs/specs/09-service-and-final-check.md, "Vocabulary").

data class VocabularyEntry(val term: String, val heard: List<String> = emptyList())

class Vocabulary(val entries: List<VocabularyEntry>) {

    fun apply(text: String): String = TODO("PR 9")

    fun promptHint(): String? = TODO("PR 9")

    companion object Words {
        const val MAX_ENTRIES = 500

        val EMPTY: Vocabulary get() = TODO("PR 9")

        fun format(entries: List<VocabularyEntry>): String = TODO("PR 9")

        fun editorError(existing: List<VocabularyEntry>, editingIndex: Int?, term: String, heard: List<String>): String? =
            TODO("PR 9")

        fun normalizeEntry(term: String, heard: List<String>): VocabularyEntry = TODO("PR 9")

        fun parse(text: String?): Vocabulary = TODO("PR 9")

        fun acceptedEntries(text: String?): List<VocabularyEntry> = TODO("PR 9")

        fun replaceEntry(text: String?, entryIndex: Int, entry: VocabularyEntry): String = TODO("PR 9")

        fun removeEntry(text: String?, entryIndex: Int): String = TODO("PR 9")

        fun appendEntry(text: String?, entry: VocabularyEntry): String = TODO("PR 9")

        fun enforcesCase(term: String): Boolean = TODO("PR 9")
    }
}
