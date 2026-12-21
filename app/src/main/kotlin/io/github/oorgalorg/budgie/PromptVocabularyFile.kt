package io.github.oorgalorg.budgie

import android.content.SharedPreferences
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/** The lists one prompts-and-vocabulary file holds. */
data class PromptVocabularyPayload(
    val vocabulary: String,
    val prompts: List<SavedCleanupPrompt>,
    val selected: String,
)

/** A parsed file, or the reason the import must leave the phone lists unchanged. */
sealed class PromptVocabularyParse {
    data class Ok(val payload: PromptVocabularyPayload) : PromptVocabularyParse()
    data class Reject(val reason: String) : PromptVocabularyParse()
}

/**
 * One UTF-8 JSON file for custom cleanup prompts and vocabulary.
 * The file holds no API keys and no other settings.
 */
object PromptVocabularyFile {
    const val FILE_NAME = "budgie-prompts-vocabulary.json"
    const val FORMAT = 1
    const val MIME_TYPE = "application/json"
    const val MAX_BYTES = 1_048_576

    /**
     * True for a Syncthing conflict copy or a Syncthing temporary file.
     * Auto-load skips these names. Manual Import can still open one.
     */
    fun skipName(name: String): Boolean {
        val base = name.substringAfterLast('/').substringAfterLast('\\')
        return base.contains(".sync-conflict-") ||
            base.startsWith(".syncthing.") ||
            base.startsWith("~syncthing~")
    }

    /** True when a folder event names the shared file and that name is not a skip name. */
    fun watchesName(name: String): Boolean {
        val base = name.substringAfterLast('/').substringAfterLast('\\')
        return base == FILE_NAME && !skipName(base)
    }

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { b -> "%02x".format(b) }
    }

    /** Stable UTF-8 JSON, with a trailing newline, so the same lists give the same bytes. */
    fun encode(payload: PromptVocabularyPayload): String {
        val sb = StringBuilder()
        sb.append("{\n")
        sb.append("  \"format\": ").append(FORMAT).append(",\n")
        sb.append("  \"vocabulary\": ").append(JSONObject.quote(payload.vocabulary)).append(",\n")
        sb.append("  \"prompts\": ")
        if (payload.prompts.isEmpty()) {
            sb.append("[],\n")
        } else {
            sb.append("[\n")
            payload.prompts.forEachIndexed { index, prompt ->
                sb.append("    {\n")
                sb.append("      \"id\": ").append(JSONObject.quote(prompt.id)).append(",\n")
                sb.append("      \"name\": ").append(JSONObject.quote(prompt.name)).append(",\n")
                sb.append("      \"text\": ").append(JSONObject.quote(prompt.text)).append('\n')
                sb.append("    }")
                if (index < payload.prompts.lastIndex) sb.append(',')
                sb.append('\n')
            }
            sb.append("  ],\n")
        }
        sb.append("  \"selected\": ").append(JSONObject.quote(payload.selected)).append('\n')
        sb.append("}\n")
        return sb.toString()
    }

    fun encodeBytes(payload: PromptVocabularyPayload): ByteArray =
        encode(payload).toByteArray(Charsets.UTF_8)

    /**
     * Read a file. Missing or unknown [FORMAT], invalid JSON, or a prompt without
     * `id`, `name`, or `text` is a reject. Extra keys are ignored.
     */
    fun parse(text: String): PromptVocabularyParse {
        val root = try {
            JSONObject(text)
        } catch (_: Exception) {
            return PromptVocabularyParse.Reject("This file is not valid JSON.")
        }
        if (!root.has("format")) return PromptVocabularyParse.Reject("This file has no format number.")
        val formatValue = root.opt("format")
        val format = (formatValue as? Number)?.toInt()
        if (format != FORMAT) return PromptVocabularyParse.Reject("This file uses an unknown format.")

        val vocabulary = when {
            !root.has("vocabulary") || root.isNull("vocabulary") -> ""
            else -> root.stringOrNull("vocabulary")
                ?: return PromptVocabularyParse.Reject("The vocabulary in this file is not text.")
        }

        val prompts = when {
            !root.has("prompts") || root.isNull("prompts") -> emptyList()
            else -> {
                val array = root.optJSONArray("prompts")
                    ?: return PromptVocabularyParse.Reject("The prompts in this file are not a list.")
                parsePrompts(array) ?: return PromptVocabularyParse.Reject(
                    "A prompt in this file is missing an id, a name, or text."
                )
            }
        }

        val selected = when {
            !root.has("selected") || root.isNull("selected") -> CleanupPrompts.SIMPLE
            else -> root.stringOrNull("selected")
                ?: return PromptVocabularyParse.Reject("The selected prompt in this file is not text.")
        }
        return PromptVocabularyParse.Ok(PromptVocabularyPayload(vocabulary, prompts, selected))
    }

    fun parseBytes(bytes: ByteArray): PromptVocabularyParse {
        if (bytes.size > MAX_BYTES) {
            return PromptVocabularyParse.Reject("This file is too large to import.")
        }
        val text = try {
            bytes.toString(Charsets.UTF_8)
        } catch (_: Exception) {
            return PromptVocabularyParse.Reject("This file is not valid UTF-8 text.")
        }
        return parse(text)
    }

    /**
     * The lists the screens already show. Null when the saved prompt list cannot
     * be read in full, even after the unreadable-list copy.
     */
    fun snapshot(prefs: SharedPreferences): PromptVocabularyPayload? {
        val json = CleanupPrompts.customJson(prefs)
        if (CleanupPrompts.losesData(json)) return null
        val store = CleanupPrompts.load(prefs)
        return PromptVocabularyPayload(
            vocabulary = prefs.getString(Prefs.VOCABULARY, null).orEmpty(),
            prompts = store.custom,
            selected = store.selectedId,
        )
    }

    fun phonePayload(prefs: SharedPreferences): PromptVocabularyPayload {
        val store = CleanupPrompts.load(prefs)
        return PromptVocabularyPayload(
            vocabulary = prefs.getString(Prefs.VOCABULARY, null).orEmpty(),
            prompts = store.custom,
            selected = store.selectedId,
        )
    }

    /**
     * Keep the phone lists. Add a file prompt when that id is new. Add a file
     * vocabulary line when that line is new. Keep the phone's selected prompt.
     */
    fun merge(phone: PromptVocabularyPayload, file: PromptVocabularyPayload): PromptVocabularyPayload {
        val ids = phone.prompts.map { it.id }.toMutableSet()
        val prompts = phone.prompts.toMutableList()
        for (prompt in file.prompts) {
            if (ids.add(prompt.id)) prompts += prompt
        }
        return PromptVocabularyPayload(
            vocabulary = mergeVocabulary(phone.vocabulary, file.vocabulary),
            prompts = prompts,
            selected = phone.selected,
        )
    }

    /** The file lists, with an unknown selected id resolved to Simple. */
    fun replace(file: PromptVocabularyPayload): PromptVocabularyPayload {
        val store = CleanupPrompts.resolve(file.selected, file.prompts)
        return PromptVocabularyPayload(file.vocabulary, store.custom, store.selectedId)
    }

    fun apply(prefs: SharedPreferences, payload: PromptVocabularyPayload) {
        val resolved = replace(payload)
        prefs.edit { putString(Prefs.VOCABULARY, resolved.vocabulary) }
        CleanupPrompts.save(prefs, CleanupPromptStore(resolved.selected, resolved.prompts))
    }

    fun selectedName(payload: PromptVocabularyPayload): String =
        CleanupPrompts.resolve(payload.selected, payload.prompts).let { store ->
            CleanupPromptStore(store.selectedId, store.custom).selectedName()
        }

    fun vocabularyWordCount(vocabulary: String): Int =
        Vocabulary.acceptedEntries(vocabulary).size

    fun mergeVocabulary(phone: String, file: String): String {
        val phoneLines = storedLines(phone)
        val seen = phoneLines.toMutableSet()
        val extra = storedLines(file).filter { seen.add(it) }
        if (extra.isEmpty()) return phone
        if (phoneLines.isEmpty()) return extra.joinToString("\n")
        return phone.trimEnd('\n', '\r') + "\n" + extra.joinToString("\n")
    }

    private fun storedLines(text: String): List<String> {
        if (text.isEmpty()) return emptyList()
        return text.lines().let { lines ->
            if (lines.isNotEmpty() && lines.last().isEmpty() && text.endsWith('\n')) lines.dropLast(1)
            else lines
        }
    }

    private fun parsePrompts(array: JSONArray): List<SavedCleanupPrompt>? {
        val prompts = ArrayList<SavedCleanupPrompt>(array.length())
        val ids = HashSet<String>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: return null
            val id = obj.stringOrNull("id")?.trim().orEmpty()
            val name = obj.stringOrNull("name")?.trim().orEmpty()
            val text = obj.stringOrNull("text")?.trim().orEmpty()
            if (id.isEmpty() || name.isEmpty() || text.isEmpty()) return null
            if (!ids.add(id)) return null
            prompts += SavedCleanupPrompt(id, name, text)
        }
        return prompts
    }
}
