package io.github.oorgalorg.budgie

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.UUID

/** The cleanup style keys the file carries. Null: the file has none, so import leaves the phone's. */
internal data class PromptVocabularyStyle(
    val rewriteLevel: String,
    val fixRecognition: Boolean,
    val questionMarks: Boolean,
    val dropRestarts: Boolean,
    val keepCorrections: Boolean,
    val removeFillers: Boolean,
    val formatLists: Boolean,
    val spokenPunctuation: Boolean,
    val tone: String,
    val technical: Boolean,
    val customStyle: String?,
    val compactLength: String,
) {
    companion object {
        /** The pref defaults: Everyday, My tone. */
        val DEFAULT = PromptVocabularyStyle(
            rewriteLevel = Prefs.SIMPLE_REWRITE_LEVEL.default,
            fixRecognition = Prefs.SIMPLE_FIX_RECOGNITION.default,
            questionMarks = Prefs.SIMPLE_QUESTION_MARKS.default,
            dropRestarts = Prefs.SIMPLE_DROP_RESTARTS.default,
            keepCorrections = Prefs.SIMPLE_KEEP_CORRECTIONS.default,
            removeFillers = Prefs.SIMPLE_REMOVE_FILLERS.default,
            formatLists = Prefs.SIMPLE_FORMAT_LISTS.default,
            spokenPunctuation = Prefs.SIMPLE_SPOKEN_PUNCTUATION.default,
            tone = Prefs.CLEANUP_TONE.default,
            technical = Prefs.CLEANUP_TECHNICAL.default,
            customStyle = null,
            compactLength = Prefs.COMPACT_LENGTH.default,
        )

        fun fromPhone(prefs: SharedPreferences) = PromptVocabularyStyle(
            rewriteLevel = prefs[Prefs.SIMPLE_REWRITE_LEVEL],
            fixRecognition = prefs[Prefs.SIMPLE_FIX_RECOGNITION],
            questionMarks = prefs[Prefs.SIMPLE_QUESTION_MARKS],
            dropRestarts = prefs[Prefs.SIMPLE_DROP_RESTARTS],
            keepCorrections = prefs[Prefs.SIMPLE_KEEP_CORRECTIONS],
            removeFillers = prefs[Prefs.SIMPLE_REMOVE_FILLERS],
            formatLists = prefs[Prefs.SIMPLE_FORMAT_LISTS],
            spokenPunctuation = prefs[Prefs.SIMPLE_SPOKEN_PUNCTUATION],
            tone = prefs[Prefs.CLEANUP_TONE],
            technical = prefs[Prefs.CLEANUP_TECHNICAL],
            customStyle = prefs[Prefs.CLEANUP_CUSTOM_STYLE],
            compactLength = prefs[Prefs.COMPACT_LENGTH],
        )
    }
}

/** What the file holds: vocabulary text, saved prompts, the selection, extra instructions, and the cleanup style. */
internal data class PromptVocabularyLists(
    val vocabulary: String,
    val prompts: List<SavedCleanupPrompt>,
    val selected: String,
    val extraInstructions: String = "",
    val style: PromptVocabularyStyle? = null,
)

/** What a file holds. */
internal sealed interface PromptVocabularyContent {
    /** [history]: hashes of the versions this one was made from, and its own ([PromptVocabularyFile.syncStep]). */
    data class Lists(val lists: PromptVocabularyLists, val history: List<String> = emptyList()) : PromptVocabularyContent
    /** Nothing in it yet: a sync may write it. */
    data object Empty : PromptVocabularyContent
    /** Not a file this version can read, for [reason]. It is never overwritten by a sync. */
    data class Unreadable(val reason: UiText) : PromptVocabularyContent
}

/**
 * The file that carries the vocabulary and the cleanup prompts to another phone: UTF-8 JSON,
 * without API keys or any other setting. Everything here is pure or works on the prefs; the file
 * access is in [SharedFolder] and the automatic sync in [PromptVocabularySync].
 */
internal object PromptVocabularyFile {
    const val NAME = "budgie-prompts-vocabulary.json"
    const val MIME_TYPE = "application/json"
    /** Larger files are refused, so a wrong pick can't fill the memory. */
    const val MAX_BYTES = 1_048_576
    private const val FORMAT = 1
    /** A phone that missed more versions than this merges instead of taking the file's lists over. */
    private const val MAX_HISTORY = 50
    /** Style keys: one present key means the file has a style. */
    private val STYLE_KEYS = listOf(
        "simple_rewrite_level", "simple_fix_recognition", "simple_question_marks", "simple_drop_restarts",
        "simple_keep_corrections", "simple_remove_fillers", "simple_format_lists", "simple_spoken_punctuation",
        "cleanup_tone", "cleanup_technical", "cleanup_custom_style", "cleanup_compact_length",
    )

    /** Indented for reading, with a trailing newline. The same lists always give the same text. */
    fun encode(lists: PromptVocabularyLists, history: List<String> = emptyList()): String {
        val rows = lists.prompts.joinToString(",") { prompt ->
            val fields = listOfNotNull(
                "id" to prompt.id, "name" to prompt.name, "text" to prompt.text, prompt.settings?.let { "settings" to it.encode() },
            )
            "\n    {\n" + fields.joinToString(",\n") { (key, value) -> "      \"$key\": ${JSONObject.quote(value)}" } + "\n    }"
        }
        // By hand: JSONObject keeps no key order, and the order must not change between writes.
        return "{\n  \"format\": $FORMAT,\n" +
            "  \"vocabulary\": ${JSONObject.quote(lists.vocabulary)},\n" +
            "  \"prompts\": [${if (rows.isEmpty()) "" else "$rows\n  "}],\n" +
            "  \"selected\": ${JSONObject.quote(lists.selected)},\n" +
            "  \"selected_cleanup_prompt\": ${JSONObject.quote(lists.selected)},\n" +
            "  \"extra_instructions\": ${JSONObject.quote(lists.extraInstructions)}" +
            encodeStyle(lists.style) +
            (if (history.isEmpty()) "" else ",\n  \"history\": [${history.joinToString(", ", transform = JSONObject::quote)}]") + "\n}\n"
    }

    private fun encodeStyle(style: PromptVocabularyStyle?): String {
        if (style == null) return ""
        val custom = style.customStyle?.let(JSONObject::quote) ?: "null"
        return ",\n  \"simple_rewrite_level\": ${JSONObject.quote(style.rewriteLevel)},\n" +
            "  \"simple_fix_recognition\": ${style.fixRecognition},\n" +
            "  \"simple_question_marks\": ${style.questionMarks},\n" +
            "  \"simple_drop_restarts\": ${style.dropRestarts},\n" +
            "  \"simple_keep_corrections\": ${style.keepCorrections},\n" +
            "  \"simple_remove_fillers\": ${style.removeFillers},\n" +
            "  \"simple_format_lists\": ${style.formatLists},\n" +
            "  \"simple_spoken_punctuation\": ${style.spokenPunctuation},\n" +
            "  \"cleanup_tone\": ${JSONObject.quote(style.tone)},\n" +
            "  \"cleanup_technical\": ${style.technical},\n" +
            "  \"cleanup_custom_style\": $custom,\n" +
            "  \"cleanup_compact_length\": ${JSONObject.quote(style.compactLength)}"
    }

    /** The lists' identity for the sync: the hash of [encode], however the file itself is laid out. */
    fun hash(lists: PromptVocabularyLists): String =
        MessageDigest.getInstance("SHA-256").digest(encode(lists).toByteArray()).joinToString("") { "%02x".format(it) }

    /** Reads a whole file or nothing: a prompt that isn't complete makes it unreadable. Unknown keys are ignored. */
    fun parse(bytes: ByteArray): PromptVocabularyContent {
        // Some editors put a byte order mark in front.
        val text = String(bytes, Charsets.UTF_8).removePrefix("\uFEFF")
        if (text.isBlank()) return PromptVocabularyContent.Empty
        return try {
            parse(JSONObject(text))
        } catch (_: Exception) {
            PromptVocabularyContent.Unreadable(UiText(R.string.this_is_not_a_prompts))
        } catch (_: StackOverflowError) {
            // Android's parser recurses into nested JSON.
            PromptVocabularyContent.Unreadable(UiText(R.string.this_is_not_a_prompts))
        }
    }

    private fun parse(root: JSONObject): PromptVocabularyContent {
        when (root.opt("format")) {
            null, JSONObject.NULL -> return PromptVocabularyContent.Unreadable(UiText(R.string.this_is_not_a_prompts))
            FORMAT -> Unit
            else -> return PromptVocabularyContent.Unreadable(UiText(R.string.this_file_needs_a_newer))
        }
        val vocabulary = when (val value = root.opt("vocabulary")) {
            null, JSONObject.NULL -> ""
            is String -> value
            else -> return PromptVocabularyContent.Unreadable(UiText(R.string.the_vocabulary_in_this_file))
        }
        val prompts = when (val value = root.opt("prompts")) {
            null, JSONObject.NULL -> emptyList()
            is JSONArray -> CleanupPrompts.parseCustom(value.toString()).takeIf { parsed ->
                parsed.size == value.length() && parsed.distinctBy { it.id }.size == parsed.size
            }
            else -> null
        } ?: return PromptVocabularyContent.Unreadable(UiText(R.string.the_prompts_in_this_file))
        // An id that is neither built in nor in the file means Simple, as in the app.
        val selectedRaw = when {
            root.has("selected_cleanup_prompt") -> root.opt("selected_cleanup_prompt")
            else -> root.opt("selected")
        }
        val selected = CleanupPrompts.resolve(selectedRaw as? String, prompts).selectedId
        val extra = when (val value = root.opt("extra_instructions")) {
            null, JSONObject.NULL -> ""
            is String -> value
            else -> return PromptVocabularyContent.Unreadable(UiText(R.string.the_extra_instructions_in_this))
        }
        val style = parseStyle(root) ?: if (STYLE_KEYS.any { root.has(it) }) {
            return PromptVocabularyContent.Unreadable(UiText(R.string.the_cleanup_style_in_this))
        } else null
        val history = root.optJSONArray("history")?.let { list -> (0 until list.length()).mapNotNull { list.opt(it) as? String } }
        return PromptVocabularyContent.Lists(PromptVocabularyLists(vocabulary, prompts, selected, extra, style), history.orEmpty())
    }

    /** Null when no style key is present, or when a present key has the wrong type. */
    private fun parseStyle(root: JSONObject): PromptVocabularyStyle? {
        if (STYLE_KEYS.none { root.has(it) }) return null
        val defaults = PromptVocabularyStyle.DEFAULT
        fun string(key: String, fallback: String): String? = when (val value = root.opt(key)) {
            null, JSONObject.NULL -> if (root.has(key) && value != JSONObject.NULL) null else fallback
            is String -> value
            else -> null
        }
        fun flag(key: String, fallback: Boolean): Boolean? = when (val value = root.opt(key)) {
            null, JSONObject.NULL -> if (root.has(key) && value != JSONObject.NULL) null else fallback
            is Boolean -> value
            else -> null
        }
        val custom = when (val value = root.opt("cleanup_custom_style")) {
            null, JSONObject.NULL -> null
            is String -> value
            else -> return null
        }
        return PromptVocabularyStyle(
            rewriteLevel = string("simple_rewrite_level", defaults.rewriteLevel) ?: return null,
            fixRecognition = flag("simple_fix_recognition", defaults.fixRecognition) ?: return null,
            questionMarks = flag("simple_question_marks", defaults.questionMarks) ?: return null,
            dropRestarts = flag("simple_drop_restarts", defaults.dropRestarts) ?: return null,
            keepCorrections = flag("simple_keep_corrections", defaults.keepCorrections) ?: return null,
            removeFillers = flag("simple_remove_fillers", defaults.removeFillers) ?: return null,
            formatLists = flag("simple_format_lists", defaults.formatLists) ?: return null,
            spokenPunctuation = flag("simple_spoken_punctuation", defaults.spokenPunctuation) ?: return null,
            tone = string("cleanup_tone", defaults.tone) ?: return null,
            technical = flag("cleanup_technical", defaults.technical) ?: return null,
            customStyle = custom,
            compactLength = string("cleanup_compact_length", defaults.compactLength) ?: return null,
        )
    }

    /** This phone's lists, or null while its saved prompts can't be read in full: a file would miss some. */
    fun fromPhone(prefs: SharedPreferences): PromptVocabularyLists? {
        if (CleanupPrompts.losesData(CleanupPrompts.customJson(prefs))) return null
        val store = CleanupPrompts.load(prefs)
        return PromptVocabularyLists(
            prefs[Prefs.VOCABULARY].orEmpty(), store.custom, store.selectedId,
            prefs[Prefs.CLEANUP_EXTRA_INSTRUCTIONS].orEmpty(),
            PromptVocabularyStyle.fromPhone(prefs),
        )
    }

    /**
     * Replaces this phone's lists in one edit. [syncedHash]: the file content the phone has now
     * seen; null for an import by hand, which the sync then treats like any other change here.
     * A file without a cleanup style leaves this phone's style as it is.
     */
    fun store(prefs: SharedPreferences, lists: PromptVocabularyLists, syncedHash: String? = null) {
        CleanupPrompts.save(prefs, CleanupPromptStore(lists.selected, lists.prompts)) {
            put(Prefs.VOCABULARY, lists.vocabulary)
            put(Prefs.CLEANUP_EXTRA_INSTRUCTIONS, lists.extraInstructions.ifEmpty { null })
            lists.style?.let { writeStyle(it) }
            if (syncedHash != null) put(Prefs.PROMPT_FILE_SYNCED_HASH, syncedHash)
        }
        // The file of an older version holds its Custom as loose settings.
        CleanupPrompts.moveCustom(prefs)
    }

    private fun SharedPreferences.Editor.writeStyle(style: PromptVocabularyStyle) {
        put(Prefs.SIMPLE_REWRITE_LEVEL, style.rewriteLevel)
        put(Prefs.SIMPLE_FIX_RECOGNITION, style.fixRecognition)
        put(Prefs.SIMPLE_QUESTION_MARKS, style.questionMarks)
        put(Prefs.SIMPLE_DROP_RESTARTS, style.dropRestarts)
        put(Prefs.SIMPLE_KEEP_CORRECTIONS, style.keepCorrections)
        put(Prefs.SIMPLE_REMOVE_FILLERS, style.removeFillers)
        put(Prefs.SIMPLE_FORMAT_LISTS, style.formatLists)
        put(Prefs.SIMPLE_SPOKEN_PUNCTUATION, style.spokenPunctuation)
        put(Prefs.CLEANUP_TONE, style.tone)
        put(Prefs.CLEANUP_TECHNICAL, style.technical)
        put(Prefs.CLEANUP_CUSTOM_STYLE, style.customStyle)
        put(Prefs.COMPACT_LENGTH, style.compactLength)
    }

    /**
     * [phone]'s lists with what only [file] has, and the phone's selection and cleanup style.
     * A prompt that differs keeps the phone's text; the file's text comes along as a prompt of
     * its own, so none is lost.
     */
    fun merge(phone: PromptVocabularyLists, file: PromptVocabularyLists): PromptVocabularyLists {
        val mine = phone.prompts.associateBy { it.id }
        val added = file.prompts.mapNotNull { theirs ->
            val here = mine[theirs.id] ?: return@mapNotNull theirs
            if (here == theirs) return@mapNotNull null
            // The id comes from the content: merging the same file again adds nothing.
            val id = UUID.nameUUIDFromBytes("${theirs.id}\n${theirs.name}\n${theirs.text}".toByteArray()).toString()
            theirs.copy(id = id, name = "${theirs.name} (from the file)")
        }
        return PromptVocabularyLists(
            mergeVocabulary(phone.vocabulary, file.vocabulary),
            (phone.prompts + added).distinctBy { it.id },
            phone.selected,
            phone.extraInstructions.ifBlank { file.extraInstructions },
            phone.style ?: file.style,
        )
    }

    /**
     * Terms that both have keep one line, with the heard spellings of both. New terms and new
     * comments go at the end. A line of the phone that needs no change stays as it was typed. Terms
     * are the same whatever their case, as in the editor.
     */
    private fun mergeVocabulary(phone: String, file: String): String {
        val lines = if (phone.isBlank()) mutableListOf() else phone.trimEnd().lines().toMutableList()
        val entries = HashMap<String, Pair<Int, VocabularyEntry>>()
        lines.forEachIndexed { at, line -> entryOf(line)?.let { entries.putIfAbsent(it.term.lowercase(), at to it) } }
        val seen = lines.toHashSet()
        for (line in file.lines()) {
            if (line.isBlank() || line in seen) continue
            val entry = entryOf(line)
            val here = entry?.let { entries[it.term.lowercase()] }
            if (here == null) {
                if (entry != null) entries[entry.term.lowercase()] = lines.size to entry
                seen += line
                lines += line
                continue
            }
            val (at, mine) = here
            val added = entry.heard.filter { new -> mine.heard.none { it.equals(new, ignoreCase = true) } }
            if (added.isEmpty()) continue
            val both = mine.copy(heard = mine.heard + added)
            entries[mine.term.lowercase()] = at to both
            lines[at] = Vocabulary.format(listOf(both))
        }
        return lines.joinToString("\n")
    }

    private fun entryOf(line: String): VocabularyEntry? = Vocabulary.acceptedEntries(line).firstOrNull()

    /** What a sync does next. */
    sealed interface SyncStep {
        /** Both have the same lists. */
        data object InSync : SyncStep
        /** Nothing on either side: the folder's file may just not have arrived yet. */
        data object Wait : SyncStep
        data class WriteFile(val history: List<String>) : SyncStep
        data class LoadFile(val lists: PromptVocabularyLists) : SyncStep
        /** Both changed: store [lists] here; they are then a change of this phone and get written. */
        data class Merge(val lists: PromptVocabularyLists) : SyncStep
    }

    /**
     * [syncedHash] is the version this phone last had in common with the file. The file's lists
     * replace the phone's only when nothing changed here and the file was made from that version
     * (its history says so). Otherwise, as when two phones wrote the file at once and a sync app
     * kept one, both are merged, so neither side loses an entry.
     */
    fun syncStep(syncedHash: String?, phone: PromptVocabularyLists, file: PromptVocabularyContent.Lists?): SyncStep {
        val phoneHash = hash(phone)
        if (file == null) {
            // An empty file from a new phone would only compete with the real one.
            if (syncedHash == null && phone.isUntouched()) return SyncStep.Wait
            return SyncStep.WriteFile(listOfNotNull(syncedHash, phoneHash).distinct())
        }
        val fileHash = hash(file.lists)
        return when {
            phoneHash == fileHash -> SyncStep.InSync
            // A new phone has nothing to add. Merged, its default style and selection would go into
            // the file and from there to every other phone.
            syncedHash == null && phone.isUntouched() -> SyncStep.LoadFile(file.lists)
            fileHash == syncedHash -> SyncStep.WriteFile((file.history + fileHash + phoneHash).distinct().takeLast(MAX_HISTORY))
            phoneHash == syncedHash && syncedHash in file.history -> SyncStep.LoadFile(file.lists)
            else -> SyncStep.Merge(merge(phone, file.lists))
        }
    }

    /** A phone never synced, with no lists and the default style: it takes the file, or waits for one. */
    private fun PromptVocabularyLists.isUntouched(): Boolean =
        vocabulary.isBlank() && prompts.isEmpty() && extraInstructions.isBlank() &&
            (style == null || style == PromptVocabularyStyle.DEFAULT)

    /** What the import dialog says about [lists]. */
    fun describe(lists: PromptVocabularyLists): UiText {
        val words = Vocabulary.acceptedEntries(lists.vocabulary).size
        val selected = lists.prompts.firstOrNull { it.id == lists.selected }?.let { UiText.Raw(it.name) }
            ?: when (lists.selected) {
                CleanupPrompts.DEV -> UiText(CleanupStyle.DEV.title)
                else -> lists.style?.let { style ->
                    val settings = CleanupSettings(
                        wording = Wording.of(style.rewriteLevel),
                        tone = Tone.of(style.tone),
                        punctuation = style.fixRecognition,
                        questionMarks = style.questionMarks,
                        dropRestarts = style.dropRestarts,
                        keepCorrections = style.keepCorrections,
                        removeFillers = style.removeFillers,
                        formatLists = style.formatLists,
                        spokenPunctuation = style.spokenPunctuation,
                        technical = style.technical,
                    )
                    UiText(settings.style()?.title ?: CleanupPrompts.CUSTOM_TITLE)
                } ?: UiText(R.string.a_built_in_style)
            }
        val (styles, prompts) = lists.prompts.partition { it.settings != null }
        return listOfNotNull(
            UiText(R.string.what_the_file_has),
            UiText(R.string.vocabulary_words, words),
            if (styles.isEmpty()) null else UiText(R.string.styles_of_your_own, styles.size),
            UiText(R.string.saved_prompts, prompts.size),
            UiText(R.string.selected, selected),
        ).joined("\n")
    }
}
