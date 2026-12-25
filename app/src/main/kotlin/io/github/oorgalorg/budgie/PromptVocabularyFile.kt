package io.github.oorgalorg.budgie

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.UUID

/** What the file holds: vocabulary text, saved prompts, the selection, and extra instructions. */
internal data class PromptVocabularyLists(
    val vocabulary: String,
    val prompts: List<SavedCleanupPrompt>,
    val selected: String,
    val extraInstructions: String = "",
)

/** What a file holds. */
internal sealed interface PromptVocabularyContent {
    /** [history]: hashes of the versions this one was made from, and its own ([PromptVocabularyFile.syncStep]). */
    data class Lists(val lists: PromptVocabularyLists, val history: List<String> = emptyList()) : PromptVocabularyContent
    /** Nothing in it yet: a sync may write it. */
    data object Empty : PromptVocabularyContent
    /** Not a file this version can read, for [reason]. It is never overwritten by a sync. */
    data class Unreadable(val reason: String) : PromptVocabularyContent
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

    /** Indented for reading, with a trailing newline. The same lists always give the same text. */
    fun encode(lists: PromptVocabularyLists, history: List<String> = emptyList()): String {
        val rows = lists.prompts.joinToString(",") { prompt ->
            val fields = listOf("id" to prompt.id, "name" to prompt.name, "text" to prompt.text)
            "\n    {\n" + fields.joinToString(",\n") { (key, value) -> "      \"$key\": ${JSONObject.quote(value)}" } + "\n    }"
        }
        // By hand: JSONObject keeps no key order, and the order must not change between writes.
        return "{\n  \"format\": $FORMAT,\n" +
            "  \"vocabulary\": ${JSONObject.quote(lists.vocabulary)},\n" +
            "  \"prompts\": [${if (rows.isEmpty()) "" else "$rows\n  "}],\n" +
            "  \"selected\": ${JSONObject.quote(lists.selected)},\n" +
            "  \"extra_instructions\": ${JSONObject.quote(lists.extraInstructions)}" +
            (if (history.isEmpty()) "" else ",\n  \"history\": [${history.joinToString(", ", transform = JSONObject::quote)}]") + "\n}\n"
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
            PromptVocabularyContent.Unreadable("This is not a prompts and vocabulary file")
        } catch (_: StackOverflowError) {
            // Android's parser recurses into nested JSON.
            PromptVocabularyContent.Unreadable("This is not a prompts and vocabulary file")
        }
    }

    private fun parse(root: JSONObject): PromptVocabularyContent {
        when (root.opt("format")) {
            null, JSONObject.NULL -> return PromptVocabularyContent.Unreadable("This is not a prompts and vocabulary file")
            FORMAT -> Unit
            else -> return PromptVocabularyContent.Unreadable("This file needs a newer version of Budgie")
        }
        val vocabulary = when (val value = root.opt("vocabulary")) {
            null, JSONObject.NULL -> ""
            is String -> value
            else -> return PromptVocabularyContent.Unreadable("The vocabulary in this file is damaged")
        }
        val prompts = when (val value = root.opt("prompts")) {
            null, JSONObject.NULL -> emptyList()
            is JSONArray -> CleanupPrompts.parseCustom(value.toString()).takeIf { parsed ->
                parsed.size == value.length() && parsed.distinctBy { it.id }.size == parsed.size
            }
            else -> null
        } ?: return PromptVocabularyContent.Unreadable("The prompts in this file are damaged")
        // An id that is neither built in nor in the file means Simple, as in the app.
        val selected = CleanupPrompts.resolve(root.opt("selected") as? String, prompts).selectedId
        val extra = when (val value = root.opt("extra_instructions")) {
            null, JSONObject.NULL -> ""
            is String -> value
            else -> return PromptVocabularyContent.Unreadable("The extra instructions in this file are damaged")
        }
        val history = root.optJSONArray("history")?.let { list -> (0 until list.length()).mapNotNull { list.opt(it) as? String } }
        return PromptVocabularyContent.Lists(PromptVocabularyLists(vocabulary, prompts, selected, extra), history.orEmpty())
    }

    /** This phone's lists, or null while its saved prompts can't be read in full: a file would miss some. */
    fun fromPhone(prefs: SharedPreferences): PromptVocabularyLists? {
        if (CleanupPrompts.losesData(CleanupPrompts.customJson(prefs))) return null
        val store = CleanupPrompts.load(prefs)
        return PromptVocabularyLists(
            prefs[Prefs.VOCABULARY].orEmpty(), store.custom, store.selectedId,
            prefs[Prefs.CLEANUP_EXTRA_INSTRUCTIONS].orEmpty(),
        )
    }

    /**
     * Replaces this phone's lists in one edit. [syncedHash]: the file content the phone has now
     * seen; null for an import by hand, which the sync then treats like any other change here.
     */
    fun store(prefs: SharedPreferences, lists: PromptVocabularyLists, syncedHash: String? = null) {
        CleanupPrompts.save(prefs, CleanupPromptStore(lists.selected, lists.prompts)) {
            put(Prefs.VOCABULARY, lists.vocabulary)
            put(Prefs.CLEANUP_EXTRA_INSTRUCTIONS, lists.extraInstructions.ifEmpty { null })
            if (syncedHash != null) put(Prefs.PROMPT_FILE_SYNCED_HASH, syncedHash)
        }
    }

    /**
     * [phone]'s lists with what only [file] has, and the phone's selection. A prompt that differs
     * keeps the phone's text; the file's text comes along as a prompt of its own, so none is lost.
     */
    fun merge(phone: PromptVocabularyLists, file: PromptVocabularyLists): PromptVocabularyLists {
        val mine = phone.prompts.associateBy { it.id }
        val added = file.prompts.mapNotNull { theirs ->
            val here = mine[theirs.id] ?: return@mapNotNull theirs
            if (here == theirs) return@mapNotNull null
            // The id comes from the content: merging the same file again adds nothing.
            val id = UUID.nameUUIDFromBytes("${theirs.id}\n${theirs.name}\n${theirs.text}".toByteArray()).toString()
            SavedCleanupPrompt(id, "${theirs.name} (from the file)", theirs.text)
        }
        return PromptVocabularyLists(
            mergeVocabulary(phone.vocabulary, file.vocabulary),
            (phone.prompts + added).distinctBy { it.id },
            phone.selected,
            phone.extraInstructions.ifBlank { file.extraInstructions },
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
            if (syncedHash == null && phone.vocabulary.isBlank() && phone.prompts.isEmpty() &&
                phone.extraInstructions.isBlank()
            ) return SyncStep.Wait
            return SyncStep.WriteFile(listOfNotNull(syncedHash, phoneHash).distinct())
        }
        val fileHash = hash(file.lists)
        return when {
            phoneHash == fileHash -> SyncStep.InSync
            fileHash == syncedHash -> SyncStep.WriteFile((file.history + fileHash + phoneHash).distinct().takeLast(MAX_HISTORY))
            phoneHash == syncedHash && syncedHash in file.history -> SyncStep.LoadFile(file.lists)
            else -> SyncStep.Merge(merge(phone, file.lists))
        }
    }

    /** What the import dialog says about [lists]. */
    fun describe(lists: PromptVocabularyLists): String {
        fun count(n: Int, one: String) = if (n == 1) "1 $one" else "$n ${one}s"
        val words = Vocabulary.acceptedEntries(lists.vocabulary).size
        // Which built-in style it is stays on the phone, with its settings.
        val selected = lists.prompts.firstOrNull { it.id == lists.selected }?.name
            ?: if (lists.selected == CleanupPrompts.DEV) "the ${CleanupStyle.DEV.title} style" else "a built-in style"
        return "The file has ${count(words, "vocabulary word")} and ${count(lists.prompts.size, "saved prompt")}, " +
            "with $selected selected."
    }
}
