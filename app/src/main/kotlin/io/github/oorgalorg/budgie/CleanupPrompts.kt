package io.github.oorgalorg.budgie

import android.content.SharedPreferences
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** A prompt the user saved. [id] is stable; [name] is the list title. */
data class SavedCleanupPrompt(val id: String, val name: String, val text: String)

/**
 * The selected cleanup prompt and the user's saved prompts, as [CleanupPrompts.load] reads them
 * from the prefs.
 */
data class CleanupPromptStore(
    val selectedId: String,
    val custom: List<SavedCleanupPrompt>,
) {
    fun selectedText(): String = CleanupPrompts.builtinText(selectedId)
        ?: custom.firstOrNull { it.id == selectedId }?.text
        ?: PostProcessor.SIMPLE_PROMPT
}

/**
 * Saved cleanup prompts and the selected one.
 * Older installs stored only the active text and one custom slot; [migrate] turns those into this store.
 */
object CleanupPrompts {
    /** Stored as the selection: the built-in prompt with the settings in the prefs, whichever style they match. */
    const val SIMPLE = "simple"
    /** Stored as the selection: [CleanupStyle.DEV]. Older versions, and phones that share the list file, know it too. */
    const val DEV = "dev"
    /** The [StyleOption.id] of settings that match no [CleanupStyle]; never stored as the selection. */
    const val CUSTOM_ID = "custom"
    /** The title of settings that match no [CleanupStyle]. */
    const val CUSTOM_TITLE = "Custom"
    /** Pref that keeps a `custom_cleanup_prompts` value [parseCustom] could not read in full (declared in [Prefs]). */
    val UNREADABLE_BACKUP: String get() = Prefs.CUSTOM_CLEANUP_PROMPTS_UNREADABLE.key

    /** The selected prompt's text and the raw pref strings it was read from. */
    private class Cached(val selected: String?, val custom: String?, val settings: CleanupSettings, val text: String)
    @Volatile private var cache: Cached? = null

    fun builtinText(id: String): String? = when (id) {
        SIMPLE -> PostProcessor.SIMPLE_PROMPT
        DEV -> PostProcessor.DEV_PROMPT
        else -> null
    }

    /** The settings in the prefs. While Dev or a saved prompt is selected they wait for their return. */
    private fun storedSettings(prefs: SharedPreferences) = CleanupSettings(
        wording = Wording.of(prefs[Prefs.SIMPLE_REWRITE_LEVEL]),
        tone = Tone.of(prefs[Prefs.CLEANUP_TONE]),
        punctuation = prefs[Prefs.SIMPLE_FIX_RECOGNITION],
        questionMarks = prefs[Prefs.SIMPLE_QUESTION_MARKS],
        dropRestarts = prefs[Prefs.SIMPLE_DROP_RESTARTS],
        keepCorrections = prefs[Prefs.SIMPLE_KEEP_CORRECTIONS],
        removeFillers = prefs[Prefs.SIMPLE_REMOVE_FILLERS],
        formatLists = prefs[Prefs.SIMPLE_FORMAT_LISTS],
        spokenPunctuation = prefs[Prefs.SIMPLE_SPOKEN_PUNCTUATION],
        technical = prefs[Prefs.CLEANUP_TECHNICAL],
    )

    /** The tone in use; it stays when the style changes. */
    fun tone(prefs: SharedPreferences): Tone = Tone.of(prefs[Prefs.CLEANUP_TONE])

    /** Uses [tone] with whatever style is selected. */
    fun selectTone(prefs: SharedPreferences, tone: Tone) = prefs.edit { put(Prefs.CLEANUP_TONE, tone.stored) }

    /** The settings in use; for a saved prompt, which has none, those that apply once it isn't selected. */
    fun settings(prefs: SharedPreferences): CleanupSettings =
        if (prefs[Prefs.SELECTED_CLEANUP_PROMPT] == DEV) CleanupStyle.DEV.settings.copy(tone = tone(prefs)) else storedSettings(prefs)

    /** The user's own settings, in use or remembered, with the tone in use; null if there are none. */
    fun customSettings(prefs: SharedPreferences): CleanupSettings? =
        storedSettings(prefs).takeIf { it.style() == null }
            ?: CleanupSettings.parse(prefs[Prefs.CLEANUP_CUSTOM_STYLE])?.copy(tone = tone(prefs))

    /** The length picked for Compact. */
    fun compactLength(prefs: SharedPreferences): Wording =
        Wording.of(prefs[Prefs.COMPACT_LENGTH]).takeIf { it in Wording.COMPACT } ?: Wording.SHORTEN

    /** Uses [length] whenever Compact is, now or later. */
    fun setCompactLength(prefs: SharedPreferences, length: Wording) {
        val now = settings(prefs)
        val inUse = selectedId(prefs) == CleanupStyle.COMPACT.id
        prefs.edit { put(Prefs.COMPACT_LENGTH, length.stored) }
        if (inUse) changeSettings(prefs, now.copy(wording = length))
    }

    /** What [style] sets, in the tone in use and, for Compact, the picked length. */
    fun preset(prefs: SharedPreferences, style: CleanupStyle): CleanupSettings {
        val inTone = style.settings.copy(tone = tone(prefs))
        return if (style == CleanupStyle.COMPACT) inTone.copy(wording = compactLength(prefs)) else inTone
    }

    /** Uses [style] in the tone in use. Settings of the user's own that it replaces are remembered for [selectCustom]. */
    fun selectStyle(prefs: SharedPreferences, style: CleanupStyle) {
        val own = storedSettings(prefs).takeIf { it.style() == null }
        changeSettings(prefs, preset(prefs, style)) {
            if (own != null) put(Prefs.CLEANUP_CUSTOM_STYLE, own.encode())
        }
    }

    fun selectCustom(prefs: SharedPreferences) {
        changeSettings(prefs, customSettings(prefs) ?: return)
    }

    /** Uses [settings], stored so that [DEV] is selected exactly when they are Dev's. */
    fun changeSettings(prefs: SharedPreferences, settings: CleanupSettings, alsoWrite: SharedPreferences.Editor.() -> Unit = {}) {
        if (settings.style() == CleanupStyle.DEV) {
            // The other settings stay as they were, so Custom can come back.
            save(prefs, load(prefs).copy(selectedId = DEV)) { put(Prefs.CLEANUP_TONE, settings.tone.stored) }
            return
        }
        save(prefs, load(prefs).copy(selectedId = SIMPLE)) {
            put(Prefs.SIMPLE_REWRITE_LEVEL, settings.wording.stored)
            // Changed in Advanced, the length counts for Compact from then on.
            if (settings.style() == CleanupStyle.COMPACT) put(Prefs.COMPACT_LENGTH, settings.wording.stored)
            put(Prefs.CLEANUP_TONE, settings.tone.stored)
            put(Prefs.SIMPLE_FIX_RECOGNITION, settings.punctuation)
            put(Prefs.SIMPLE_QUESTION_MARKS, settings.questionMarks)
            put(Prefs.SIMPLE_DROP_RESTARTS, settings.dropRestarts)
            put(Prefs.SIMPLE_KEEP_CORRECTIONS, settings.keepCorrections)
            put(Prefs.SIMPLE_REMOVE_FILLERS, settings.removeFillers)
            put(Prefs.SIMPLE_FORMAT_LISTS, settings.formatLists)
            put(Prefs.SIMPLE_SPOKEN_PUNCTUATION, settings.spokenPunctuation)
            put(Prefs.CLEANUP_TECHNICAL, settings.technical)
            alsoWrite()
        }
    }

    /** The [StyleOption.id] in use: a saved prompt's, a [CleanupStyle.id] or [CUSTOM_ID]. */
    fun selectedId(prefs: SharedPreferences): String {
        val store = load(prefs)
        return store.custom.firstOrNull { it.id == store.selectedId }?.id ?: settings(prefs).style()?.id ?: CUSTOM_ID
    }

    /** Uses the option with this [StyleOption.id]; nothing happens for one that is gone. */
    fun selectId(prefs: SharedPreferences, id: String) {
        val style = CleanupStyle.entries.firstOrNull { it.id == id }
        when {
            style != null -> selectStyle(prefs, style)
            id == CUSTOM_ID -> selectCustom(prefs)
            load(prefs).custom.any { it.id == id } -> select(prefs, id)
        }
    }

    /** The saved prompt's name, the style's title or [CUSTOM_TITLE]. */
    fun selectedName(prefs: SharedPreferences): String {
        val store = load(prefs)
        return store.custom.firstOrNull { it.id == store.selectedId }?.name
            ?: settings(prefs).style()?.title ?: CUSTOM_TITLE
    }

    /** True unless a saved prompt, which is sent as written, or Quick fix is selected. */
    fun takesTone(prefs: SharedPreferences): Boolean {
        val store = load(prefs)
        return store.custom.none { it.id == store.selectedId } && settings(prefs).takesTone
    }

    /** [selectedName] and the tone, if the style takes one: "Everyday · Casual". */
    fun selectedStyleAndTone(prefs: SharedPreferences): String =
        selectedName(prefs) + if (takesTone(prefs)) " · ${tone(prefs).label}" else ""

    /**
     * What the Perch offers: the presets, Custom if there is one, and the saved prompts, in the
     * screen's order. [inUse] is the [StyleOption.id] in use and [tone] the tone: those of the
     * settings, unless the hot bar remembers others ([HotBar.inUse]).
     */
    internal fun options(
        prefs: SharedPreferences, inUse: String = selectedId(prefs), tone: Tone = tone(prefs),
    ): List<StyleOption> {
        fun option(id: String, title: String, settings: CleanupSettings) =
            StyleOption(id, title, CleanupComposer.compose(settings), id == inUse, settings.takeIf { it.takesTone })
        return buildList {
            for (style in CleanupStyle.entries) add(option(style.id, style.title, preset(prefs, style).copy(tone = tone)))
            customSettings(prefs)?.let { add(option(CUSTOM_ID, CUSTOM_TITLE, it.copy(tone = tone))) }
            load(prefs).custom.forEach { add(StyleOption(it.id, it.name, it.text, it.id == inUse)) }
        }
    }

    /**
     * The prompt sent for cleanup or translation: [picked] for one dictation, else the selected text, then [hint] when present,
     * then extra instructions when they are not blank. Extra text is never placed after
     * [Translation.prompt], so the closing translate instruction stays last.
     */
    fun requestPrompt(prefs: SharedPreferences, hint: String?, picked: String? = null): String {
        val prompt = picked ?: selectedText(prefs)
        val withHint = if (hint.isNullOrBlank()) prompt else "$prompt\n\n$hint"
        val extra = prefs[Prefs.CLEANUP_EXTRA_INSTRUCTIONS]?.trim().orEmpty()
        return if (extra.isEmpty()) withHint else "$withHint\n\n$extra"
    }

    /** The first line of [text] that says something, for a list row. */
    fun preview(text: String): String = text.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()

    /** A name for a saved prompt copied from the style called [title]. */
    fun copyName(title: String, existing: List<SavedCleanupPrompt>): String = uniqueName("$title copy", existing)

    /** [base], or [base] with the first number from 2 that no prompt in [existing] has. */
    private fun uniqueName(base: String, existing: List<SavedCleanupPrompt>): String {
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
        val selected = prefs[Prefs.SELECTED_CLEANUP_PROMPT]
        val custom = parseCustom(customJson(prefs))
        return resolve(selected, custom)
    }

    /**
     * The saved list to parse. When the live value cannot be read in full, read the copy
     * under [UNREADABLE_BACKUP] and keep that copy. A read does not write either key.
     */
    fun customJson(prefs: SharedPreferences): String? {
        val live = prefs[Prefs.CUSTOM_CLEANUP_PROMPTS]
        if (!losesData(live)) return live
        val backup = prefs[Prefs.CUSTOM_CLEANUP_PROMPTS_UNREADABLE]
        return if (!backup.isNullOrBlank()) backup else live
    }

    /**
     * Text of the prompt the screens stored. Cached by the raw pref strings. [BudgieApp] runs
     * [migratePrefs] at process start, before the service or a screen can read this.
     */
    fun selectedText(prefs: SharedPreferences): String {
        val selected = prefs[Prefs.SELECTED_CLEANUP_PROMPT]
        val custom = customJson(prefs)
        val settings = settings(prefs)
        cache?.let { if (it.selected == selected && it.custom == custom && it.settings == settings) return it.text }
        val store = load(prefs)
        val text = if (store.selectedId == SIMPLE || store.selectedId == DEV) CleanupComposer.compose(settings) else store.selectedText()
        cache = Cached(selected, custom, settings, text)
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

        val active = normalized(activePrompt) ?: PostProcessor.SIMPLE_PROMPT
        val legacy = normalized(legacyCustom)
        val custom = parseCustom(customJson).toMutableList()

        fun addCustom(text: String) {
            if (isBuiltinText(text)) return
            if (custom.any { it.text == text }) return
            custom += SavedCleanupPrompt(newId(), uniqueName("Custom", custom), text)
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
     * is kept under [UNREADABLE_BACKUP], so it can still be recovered. [alsoWrite] adds to the same edit.
     */
    fun save(prefs: SharedPreferences, store: CleanupPromptStore, alsoWrite: SharedPreferences.Editor.() -> Unit = {}) {
        val resolved = resolve(store.selectedId, store.custom)
        val stored = prefs[Prefs.CUSTOM_CLEANUP_PROMPTS]
        prefs.edit {
            if (losesData(stored) && !prefs.contains(UNREADABLE_BACKUP)) put(Prefs.CUSTOM_CLEANUP_PROMPTS_UNREADABLE, stored)
            // Keep the unreadable copy. A later load reads it while the live list still loses data.
            put(Prefs.CUSTOM_CLEANUP_PROMPTS, formatCustom(resolved.custom))
            put(Prefs.SELECTED_CLEANUP_PROMPT, resolved.selectedId)
            alsoWrite()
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

    /** Remove a saved prompt. If it was selected, the built-in prompt with the stored settings is used. */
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
        val selected = prefs[Prefs.SELECTED_CLEANUP_PROMPT]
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
                activePrompt = prefs[Prefs.POST_PROCESSING_PROMPT],
                legacyCustom = prefs[Prefs.CUSTOM_POST_PROCESSING_PROMPT],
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
}
