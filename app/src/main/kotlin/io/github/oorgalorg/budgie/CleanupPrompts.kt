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

    @Volatile private var cacheSelected: String? = null
    @Volatile private var cacheCustom: String? = null
    @Volatile private var cacheText: String? = null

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
        val custom = parseCustom(prefs.getString(Prefs.CUSTOM_CLEANUP_PROMPTS, null))
        return resolve(selected, custom)
    }

    /**
     * Text of the prompt the screens stored. Cached by the raw pref strings.
     * Runs [migratePrefs] first so an older install still resolves.
     */
    fun selectedText(prefs: SharedPreferences): String {
        migratePrefs(prefs)
        val selected = prefs.getString(Prefs.SELECTED_CLEANUP_PROMPT, null)
        val custom = prefs.getString(Prefs.CUSTOM_CLEANUP_PROMPTS, null)
        val cached = cacheText
        if (cached != null && selected == cacheSelected && custom == cacheCustom) return cached
        val text = load(prefs).selectedText()
        cacheSelected = selected
        cacheCustom = custom
        cacheText = text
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
     * exist: keep them, and fall back to Simple if the selected custom prompt is gone.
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
        val custom = mutableListOf<SavedCleanupPrompt>()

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

    /** Write the keys the prompt screens and the service share. */
    fun save(prefs: SharedPreferences, store: CleanupPromptStore) {
        val resolved = resolve(store.selectedId, store.custom)
        prefs.edit {
            putString(Prefs.CUSTOM_CLEANUP_PROMPTS, formatCustom(resolved.custom))
            putString(Prefs.SELECTED_CLEANUP_PROMPT, resolved.selectedId)
        }
        cacheSelected = null
        cacheCustom = null
        cacheText = null
    }

    fun select(prefs: SharedPreferences, id: String) {
        save(prefs, load(prefs).copy(selectedId = id))
    }

    fun upsert(prefs: SharedPreferences, prompt: SavedCleanupPrompt) {
        val store = load(prefs)
        val custom = store.custom.toMutableList()
        val index = custom.indexOfFirst { it.id == prompt.id }
        if (index >= 0) custom[index] = prompt else custom += prompt
        save(prefs, CleanupPromptStore(prompt.id, custom))
    }

    /** Remove a saved prompt. If it was selected, Simple becomes the active prompt. */
    fun delete(prefs: SharedPreferences, id: String) {
        val store = load(prefs)
        val custom = store.custom.filter { it.id != id }
        val selected = if (store.selectedId == id) SIMPLE else store.selectedId
        save(prefs, CleanupPromptStore(selected, custom))
    }

    /**
     * Upgrade stored preset copies, then fill the new keys once.
     * Reads `post_processing_prompt` only for that one-time upgrade.
     */
    fun migratePrefs(prefs: SharedPreferences) {
        val edit = prefs.edit()
        for (key in listOf(Prefs.POST_PROCESSING_PROMPT, Prefs.CUSTOM_POST_PROCESSING_PROMPT)) {
            val stored = prefs.getString(key, null)
            val migrated = PostProcessor.migratePrompt(stored)
            if (migrated != stored) edit.putString(key, migrated)
        }
        edit.apply()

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
                customJson = prefs.getString(Prefs.CUSTOM_CLEANUP_PROMPTS, null),
                activePrompt = prefs.getString(Prefs.POST_PROCESSING_PROMPT, null),
                legacyCustom = prefs.getString(Prefs.CUSTOM_POST_PROCESSING_PROMPT, null),
            )
        )
    }

    fun newPrompt(name: String, text: String) =
        SavedCleanupPrompt(UUID.randomUUID().toString(), name.trim(), text.trim())

    private fun normalized(stored: String?): String? =
        PostProcessor.migratePrompt(stored)?.trim()?.takeIf { it.isNotEmpty() }

    private fun isBuiltinText(text: String) =
        text == PostProcessor.SIMPLE_PROMPT || text == PostProcessor.DEV_PROMPT

    private fun nextName(existing: List<SavedCleanupPrompt>): String {
        if (existing.none { it.name == "Custom" }) return "Custom"
        var n = 2
        while (existing.any { it.name == "Custom $n" }) n++
        return "Custom $n"
    }
}
