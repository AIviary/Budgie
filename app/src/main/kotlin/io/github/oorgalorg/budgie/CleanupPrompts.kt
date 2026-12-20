package io.github.oorgalorg.budgie

import android.content.SharedPreferences
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** A prompt the user saved. [id] is stable; [name] is the list title. */
data class SavedCleanupPrompt(val id: String, val name: String, val text: String)

/**
 * The selected cleanup prompt and the user's saved prompts.
 * The service reads [selectedText] from these keys.
 */
data class CleanupPromptStore(
    val selectedId: String,
    val custom: List<SavedCleanupPrompt>,
) {
    fun selectedName(): String = when (selectedId) {
        CleanupPrompts.SIMPLE -> CleanupPrompts.SIMPLE_TITLE
        CleanupPrompts.DEV -> CleanupPrompts.DEV_TITLE
        else -> custom.firstOrNull { it.id == selectedId }?.name ?: CleanupPrompts.SIMPLE_TITLE
    }

    fun selectedText(): String = CleanupPrompts.builtinText(selectedId)
        ?: custom.firstOrNull { it.id == selectedId }?.text
        ?: PostProcessor.SIMPLE_PROMPT

    fun preview(text: String): String = text.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
}

/**
 * Saved cleanup prompts and the selected one.
 * Older installs stored only the active text and one custom slot; [migrate] turns those into this store.
 */
object CleanupPrompts {
    const val SIMPLE = "simple"
    const val DEV = "dev"
    const val SIMPLE_TITLE = "Simple cleanup"
    const val DEV_TITLE = "Dev cleanup"
    const val SIMPLE_SUBTITLE = "Punctuation and grammar, applies your corrections, formats lists"
    const val DEV_SUBTITLE = "For coding, CLI, and project names"
    /** Pref that keeps a `custom_cleanup_prompts` value [parseCustom] could not read in full. */
    const val UNREADABLE_BACKUP = "custom_cleanup_prompts_unreadable"

    /** The selected prompt's text and the raw pref strings it was read from. */
    private class Cached(val selected: String?, val custom: String?, val text: String)
    @Volatile private var cache: Cached? = null

    fun isBuiltin(id: String) = id == SIMPLE || id == DEV

    fun builtinText(id: String): String? = when (id) {
        SIMPLE -> PostProcessor.SIMPLE_PROMPT
        DEV -> PostProcessor.DEV_PROMPT
        else -> null
    }

    fun builtinTitle(id: String): String? = when (id) {
        SIMPLE -> SIMPLE_TITLE
        DEV -> DEV_TITLE
        else -> null
    }

    /** A name for a custom prompt copied from a built-in prompt. */
    fun copyName(builtinId: String, existing: List<SavedCleanupPrompt>): String {
        val title = builtinTitle(builtinId) ?: "Custom"
        val base = "$title copy"
        if (existing.none { it.name == base }) return base
        var n = 2
        while (existing.any { it.name == "$base $n" }) n++
        return "$base $n"
    }

    fun parseCustom(json: String?): List<SavedCleanupPrompt> {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            val array = JSONArray(json)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val id = obj.stringOrNull("id")?.trim().orEmpty()
                    val name = obj.stringOrNull("name")?.trim().orEmpty()
                    val text = obj.stringOrNull("text")?.trim().orEmpty()
                    if (id.isEmpty() || name.isEmpty() || text.isEmpty()) continue
                    add(SavedCleanupPrompt(id, name, text))
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    /**
     * True if [json] holds something [parseCustom] does not return: it is no JSON array, or it
     * has entries that are skipped. Saving the parsed list over it would lose that for good.
     */
    fun losesData(json: String?): Boolean {
        if (json.isNullOrBlank()) return false
        val entries = try { JSONArray(json).length() } catch (_: Exception) { return true }
        return parseCustom(json).size < entries
    }

    fun formatCustom(prompts: List<SavedCleanupPrompt>): String {
        val array = JSONArray()
        for (prompt in prompts) {
            array.put(
                JSONObject()
                    .put("id", prompt.id)
                    .put("name", prompt.name)
                    .put("text", prompt.text)
            )
        }
        return array.toString()
    }

    fun load(prefs: SharedPreferences): CleanupPromptStore {
        val selected = prefs.getString(Prefs.SELECTED_CLEANUP_PROMPT, null)
        val custom = parseCustom(customJson(prefs))
        return resolve(selected, custom)
    }

    /**
     * The saved list to parse. When the live value cannot be read in full, read the copy
     * under [UNREADABLE_BACKUP] and keep that copy. A read does not write either key.
     */
    fun customJson(prefs: SharedPreferences): String? {
        val live = prefs.getString(Prefs.CUSTOM_CLEANUP_PROMPTS, null)
        if (!losesData(live)) return live
        val backup = prefs.getString(UNREADABLE_BACKUP, null)
        return if (!backup.isNullOrBlank()) backup else live
    }

    /**
     * Text of the prompt the screens stored. Cached by the raw pref strings. [BudgieApp] runs
     * [migratePrefs] at process start, before the service or a screen can read this.
     */
    fun selectedText(prefs: SharedPreferences): String {
        val selected = prefs.getString(Prefs.SELECTED_CLEANUP_PROMPT, null)
        val custom = customJson(prefs)
        cache?.let { if (it.selected == selected && it.custom == custom) return it.text }
        val text = load(prefs).selectedText()
        cache = Cached(selected, custom, text)
        return text
    }

    fun resolve(selectedId: String?, custom: List<SavedCleanupPrompt>): CleanupPromptStore {
        val id = when {
            selectedId == SIMPLE || selectedId == DEV -> selectedId
            custom.any { it.id == selectedId } -> selectedId!!
            else -> SIMPLE
        }
        return CleanupPromptStore(id, custom)
    }

    /**
     * Build the store from the old string prefs. [selectedId] already set means the new keys
     * exist: keep them, and fall back to Simple if the selected custom prompt is gone. Without
     * it, the prompts already saved in [customJson] (a restore that brought only that key) are
     * kept and the old ones are added to them.
     */
    fun migrate(
        selectedId: String?,
        customJson: String?,
        activePrompt: String?,
        legacyCustom: String?,
        newId: () -> String = { UUID.randomUUID().toString() },
    ): CleanupPromptStore {
        if (!selectedId.isNullOrBlank()) return resolve(selectedId, parseCustom(customJson))

        val active = normalized(activePrompt) ?: PostProcessor.DEFAULT_PROMPT
        val legacy = normalized(legacyCustom)
        val custom = parseCustom(customJson).toMutableList()

        fun addCustom(text: String) {
            if (isBuiltinText(text)) return
            if (custom.any { it.text == text }) return
            custom += SavedCleanupPrompt(newId(), nextName(custom), text)
        }

        val selected = when (active) {
            PostProcessor.SIMPLE_PROMPT -> SIMPLE
            PostProcessor.DEV_PROMPT -> DEV
            else -> {
                addCustom(active)
                custom.first { it.text == active }.id
            }
        }
        if (legacy != null) addCustom(legacy)
        return CleanupPromptStore(selected, custom)
    }

    /**
     * Write the keys the prompt screens and the service share. A stored list that could not be
     * read in full ([losesData]) is about to be replaced by what was read: the first such value
     * is kept under [UNREADABLE_BACKUP], so it can still be recovered.
     */
    fun save(prefs: SharedPreferences, store: CleanupPromptStore) {
        val resolved = resolve(store.selectedId, store.custom)
        val stored = prefs.getString(Prefs.CUSTOM_CLEANUP_PROMPTS, null)
        prefs.edit {
            if (losesData(stored) && !prefs.contains(UNREADABLE_BACKUP)) putString(UNREADABLE_BACKUP, stored)
            // Keep the unreadable copy. A later load reads it while the live list still loses data.
            putString(Prefs.CUSTOM_CLEANUP_PROMPTS, formatCustom(resolved.custom))
            putString(Prefs.SELECTED_CLEANUP_PROMPT, resolved.selectedId)
        }
        cache = null
    }

    fun select(prefs: SharedPreferences, id: String) {
        save(prefs, load(prefs).copy(selectedId = id))
    }

    /** Add [prompt] and select it, or update a saved one and keep the current selection. */
    fun upsert(prefs: SharedPreferences, prompt: SavedCleanupPrompt) {
        val store = load(prefs)
        val custom = store.custom.toMutableList()
        val index = custom.indexOfFirst { it.id == prompt.id }
        if (index >= 0) custom[index] = prompt else custom += prompt
        save(prefs, CleanupPromptStore(if (index >= 0) store.selectedId else prompt.id, custom))
    }

    /** Remove a saved prompt. If it was selected, Simple becomes the active prompt. */
    fun delete(prefs: SharedPreferences, id: String) {
        val store = load(prefs)
        val custom = store.custom.filter { it.id != id }
        val selected = if (store.selectedId == id) SIMPLE else store.selectedId
        save(prefs, CleanupPromptStore(selected, custom))
    }

    /**
     * Fill the new keys once from the old ones (old preset versions are upgraded on the way, in
     * [migrate]). Reads `post_processing_prompt` only for that one-time upgrade.
     */
    fun migratePrefs(prefs: SharedPreferences) {
        val selected = prefs.getString(Prefs.SELECTED_CLEANUP_PROMPT, null)
        if (!selected.isNullOrBlank()) {
            val store = load(prefs)
            if (store.selectedId != selected) save(prefs, store)
            return
        }
        save(
            prefs,
            migrate(
                selectedId = null,
                customJson = customJson(prefs),
                activePrompt = prefs.getString(Prefs.POST_PROCESSING_PROMPT, null),
                legacyCustom = prefs.getString(Prefs.CUSTOM_POST_PROCESSING_PROMPT, null),
            )
        )
    }

    fun newPrompt(name: String, text: String) =
        SavedCleanupPrompt(UUID.randomUUID().toString(), name.trim(), text.trim())

    /** Trimmed before the lookup: an old preset stored with a trailing newline is still that preset. */
    private fun normalized(stored: String?): String? =
        PostProcessor.migratePrompt(stored?.trim())?.takeIf { it.isNotEmpty() }

    private fun isBuiltinText(text: String) =
        text == PostProcessor.SIMPLE_PROMPT || text == PostProcessor.DEV_PROMPT

    private fun nextName(existing: List<SavedCleanupPrompt>): String {
        if (existing.none { it.name == "Custom" }) return "Custom"
        var n = 2
        while (existing.any { it.name == "Custom $n" }) n++
        return "Custom $n"
    }
}
