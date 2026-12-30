package io.github.oorgalorg.budgie

import android.content.SharedPreferences
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * A prompt the user saved, or with [settings] a style of their own. [id] is stable; [name] is the
 * list title. A style's prompt is written from its settings, in the tone in use; its [text] is for
 * versions up to 2.1.1, which share the list file and know only prompts.
 */
data class SavedCleanupPrompt(val id: String, val name: String, val text: String, val settings: CleanupSettings? = null)

/**
 * The selected cleanup prompt and the user's saved prompts, as [CleanupPrompts.load] reads them
 * from the prefs.
 */
data class CleanupPromptStore(
    val selectedId: String,
    val custom: List<SavedCleanupPrompt>,
)

/**
 * Saved cleanup prompts and the selected one.
 * Older installs stored only the active text and one custom slot; [migrate] turns those into this store.
 */
object CleanupPrompts {
    /** Stored as the selection: the built-in prompt with the settings in the prefs, whichever style they match. */
    const val SIMPLE = "simple"
    /** Stored as the selection: [CleanupStyle.DEV]. Older versions, and phones that share the list file, know it too. */
    const val DEV = "dev"
    /**
     * The id of the one unnamed style of versions up to 2.1.1. [moveCustom] gives it to the saved
     * style it makes of that one, so an app that remembers Custom on the hot bar keeps it.
     */
    const val CUSTOM_ID = "custom"
    /** The first name of that style. */
    const val CUSTOM_TITLE = "Custom"
    /** Pref that keeps a `custom_cleanup_prompts` value [parseCustom] could not read in full (declared in [Prefs]). */
    val UNREADABLE_BACKUP: String get() = Prefs.CUSTOM_CLEANUP_PROMPTS_UNREADABLE.key
    /**
     * Shown on the setup cleanup question and on the Cleanup screen. A third-party model can
     * return text that the instructions did not ask for.
     */
    const val DISCLAIMER =
        "AI cleanup and translation use a third-party model. Results can be incomplete, incorrect, or unexpected. " +
            "Budgie sends instructions that aim to keep your meaning. The model may not follow those instructions. " +
            "Review the text before you use it."

    /** The selected prompt's text and the raw pref strings it was read from. */
    private class Cached(val selected: String?, val custom: String?, val settings: CleanupSettings, val text: String)
    @Volatile private var cache: Cached? = null

    /** The settings in the prefs: those of the preset in use or, for Dev and everything saved, of the one before. */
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
    fun settings(prefs: SharedPreferences): CleanupSettings = when (val selected = prefs[Prefs.SELECTED_CLEANUP_PROMPT]) {
        SIMPLE -> storedSettings(prefs)
        DEV -> CleanupStyle.DEV.settings.copy(tone = tone(prefs))
        else -> load(prefs).custom.firstOrNull { it.id == selected }?.settings?.copy(tone = tone(prefs)) ?: storedSettings(prefs)
    }

    /** A style of the user's own; it goes with every tone, so none is kept in it. */
    fun ownStyle(name: String, settings: CleanupSettings, id: String = UUID.randomUUID().toString()): SavedCleanupPrompt {
        val toneless = settings.copy(tone = Tone.MINE)
        return SavedCleanupPrompt(id, name.trim(), CleanupComposer.compose(toneless), toneless)
    }

    /**
     * Makes a saved style of Custom, the one style of their own that a user of versions up to 2.1.1
     * could have, in use or remembered. Also after an import of their list file.
     */
    fun moveCustom(prefs: SharedPreferences) {
        val live = storedSettings(prefs).takeIf { it.style() == null }
        val custom = (live ?: CleanupSettings.parse(prefs[Prefs.CLEANUP_CUSTOM_STYLE]) ?: return).copy(tone = Tone.MINE)
        val store = load(prefs)
        val existing = store.custom.firstOrNull { it.settings == custom }
        val style = existing ?: ownStyle(uniqueName(CUSTOM_TITLE, store.custom), custom).let { new ->
            if (store.custom.none { it.id == CUSTOM_ID }) new.copy(id = CUSTOM_ID) else new
        }
        val inUse = live != null && store.selectedId == SIMPLE
        save(prefs, CleanupPromptStore(if (inUse) style.id else store.selectedId, if (existing == null) store.custom + style else store.custom)) {
            if (live != null) putSettings(CleanupStyle.EVERYDAY.settings.copy(tone = tone(prefs)))
            put(Prefs.CLEANUP_CUSTOM_STYLE, null)
        }
    }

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

    /** Uses [style] in the tone in use. */
    fun selectStyle(prefs: SharedPreferences, style: CleanupStyle) = changeSettings(prefs, preset(prefs, style))

    /** Uses a preset's [settings], stored so that [DEV] is selected exactly when they are Dev's. */
    fun changeSettings(prefs: SharedPreferences, settings: CleanupSettings) {
        if (settings.style() == CleanupStyle.DEV) {
            save(prefs, load(prefs).copy(selectedId = DEV)) { put(Prefs.CLEANUP_TONE, settings.tone.stored) }
            return
        }
        save(prefs, load(prefs).copy(selectedId = SIMPLE)) {
            putSettings(settings)
            if (settings.style() == CleanupStyle.COMPACT) put(Prefs.COMPACT_LENGTH, settings.wording.stored)
        }
    }

    private fun SharedPreferences.Editor.putSettings(settings: CleanupSettings) {
        put(Prefs.SIMPLE_REWRITE_LEVEL, settings.wording.stored)
        put(Prefs.CLEANUP_TONE, settings.tone.stored)
        put(Prefs.SIMPLE_FIX_RECOGNITION, settings.punctuation)
        put(Prefs.SIMPLE_QUESTION_MARKS, settings.questionMarks)
        put(Prefs.SIMPLE_DROP_RESTARTS, settings.dropRestarts)
        put(Prefs.SIMPLE_KEEP_CORRECTIONS, settings.keepCorrections)
        put(Prefs.SIMPLE_REMOVE_FILLERS, settings.removeFillers)
        put(Prefs.SIMPLE_FORMAT_LISTS, settings.formatLists)
        put(Prefs.SIMPLE_SPOKEN_PUNCTUATION, settings.spokenPunctuation)
        put(Prefs.CLEANUP_TECHNICAL, settings.technical)
    }

    /** The [StyleOption.id] in use: a saved style's or prompt's, or a [CleanupStyle.id] ([CUSTOM_ID] only before [moveCustom]). */
    fun selectedId(prefs: SharedPreferences): String = selectedId(load(prefs), prefs)

    /** Same as [selectedId], from a store already loaded. */
    fun selectedId(store: CleanupPromptStore, prefs: SharedPreferences): String =
        store.custom.firstOrNull { it.id == store.selectedId }?.id ?: settings(prefs).style()?.id ?: CUSTOM_ID

    /** Uses the option with this [StyleOption.id]; nothing happens for one that is gone. */
    fun selectId(prefs: SharedPreferences, id: String) {
        val style = CleanupStyle.entries.firstOrNull { it.id == id }
        when {
            style != null -> selectStyle(prefs, style)
            load(prefs).custom.any { it.id == id } -> select(prefs, id)
        }
    }

    /** The name of the saved style or prompt, or the preset's title. */
    fun selectedName(prefs: SharedPreferences): String {
        val store = load(prefs)
        return store.custom.firstOrNull { it.id == store.selectedId }?.name
            ?: settings(prefs).style()?.title ?: CUSTOM_TITLE
    }

    /** True unless a saved prompt, which is sent as written, or Quick fix is selected. */
    fun takesTone(prefs: SharedPreferences): Boolean {
        val store = load(prefs)
        return store.custom.none { it.id == store.selectedId && it.settings == null } && settings(prefs).takesTone
    }

    /** [selectedName] and the tone, if the style takes one: "Everyday · Casual". */
    fun selectedStyleAndTone(prefs: SharedPreferences): String =
        selectedName(prefs) + if (takesTone(prefs)) " · ${tone(prefs).label}" else ""

    /**
     * What the Perch offers: the presets, the user's own styles and the saved prompts, in the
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
            val (styles, prompts) = load(prefs).custom.partition { it.settings != null }
            for (own in styles) add(option(own.id, own.name, own.settings!!.copy(tone = tone)))
            for (prompt in prompts) add(StyleOption(prompt.id, prompt.name, prompt.text, prompt.id == inUse))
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

    /** A name for a style of the user's own that starts from [preset]. */
    fun ownName(preset: CleanupStyle, existing: List<SavedCleanupPrompt>): String = uniqueName("My ${preset.title}", existing)

    /** [base], or [base] with the first number from 2 that no prompt in [existing] has. */
    private fun uniqueName(base: String, existing: List<SavedCleanupPrompt>): String {
        if (existing.none { it.name == base }) return base
        var n = 2
        while (existing.any { it.name == "$base $n" }) n++
        return "$base $n"
    }

    /** A raw list value with what [parseCustom] and [losesData] say of it. */
    private class Parsed(val raw: String, val prompts: List<SavedCleanupPrompt>, val losesData: Boolean)
    /** The last two raw values and their parses (the live list and its unreadable copy): every read asks several times. */
    @Volatile private var parsed: List<Parsed> = emptyList()

    private fun parsed(json: String): Parsed {
        parsed.firstOrNull { it.raw == json }?.let { return it }
        val array = try { JSONArray(json) } catch (_: Exception) { null }
        val prompts = if (array == null) emptyList() else try {
            // buildList gives a read-only list, so the shared copy can't be changed.
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val id = obj.stringOrNull("id")?.trim().orEmpty()
                    val name = obj.stringOrNull("name")?.trim().orEmpty()
                    val text = obj.stringOrNull("text")?.trim().orEmpty()
                    if (id.isEmpty() || name.isEmpty() || text.isEmpty()) continue
                    // Settings this version can't read leave the text, which says the same.
                    add(SavedCleanupPrompt(id, name, text, CleanupSettings.parse(obj.stringOrNull("settings"))))
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
        return Parsed(json, prompts, array == null || prompts.size < array.length()).also { parsed = listOf(it) + parsed.take(1) }
    }

    fun parseCustom(json: String?): List<SavedCleanupPrompt> = if (json.isNullOrBlank()) emptyList() else parsed(json).prompts

    /**
     * True if [json] holds something [parseCustom] does not return: it is no JSON array, or it
     * has entries that are skipped. Saving the parsed list over it would lose that for good.
     */
    fun losesData(json: String?): Boolean = !json.isNullOrBlank() && parsed(json).losesData

    fun formatCustom(prompts: List<SavedCleanupPrompt>): String {
        val array = JSONArray()
        for (prompt in prompts) {
            array.put(
                JSONObject()
                    .put("id", prompt.id)
                    .put("name", prompt.name)
                    .put("text", prompt.text)
                    .put("settings", prompt.settings?.encode())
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
     * The saved list to parse. When the live value cannot be read in full, read the kept copy
     * (the newest one, then the first one under [UNREADABLE_BACKUP]) that more can be read from,
     * and keep the copies. They are never removed, so they may be older than the live value:
     * one must not replace a list that reads as much. A read writes none of the keys.
     */
    fun customJson(prefs: SharedPreferences): String? {
        val live = prefs[Prefs.CUSTOM_CLEANUP_PROMPTS]
        if (!losesData(live)) return live
        // maxBy keeps the first of equals: the live value, then the newer copy.
        return listOf(live, prefs[Prefs.CUSTOM_CLEANUP_PROMPTS_UNREADABLE_NEWEST], prefs[Prefs.CUSTOM_CLEANUP_PROMPTS_UNREADABLE])
            .maxBy { parseCustom(it).size }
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
        val own = store.custom.firstOrNull { it.id == store.selectedId }
        val text = if (own == null || own.settings != null) CleanupComposer.compose(settings) else own.text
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
     * is kept under [UNREADABLE_BACKUP] and the newest later one beside it, so both can still be recovered. [alsoWrite] adds to the same edit.
     */
    fun save(prefs: SharedPreferences, store: CleanupPromptStore, alsoWrite: SharedPreferences.Editor.() -> Unit = {}) {
        val resolved = resolve(store.selectedId, store.custom)
        val stored = prefs[Prefs.CUSTOM_CLEANUP_PROMPTS]
        prefs.edit {
            // Keep the unreadable copies. A later load reads them while the live list still loses data.
            if (losesData(stored)) put(
                if (prefs.contains(UNREADABLE_BACKUP)) Prefs.CUSTOM_CLEANUP_PROMPTS_UNREADABLE_NEWEST
                else Prefs.CUSTOM_CLEANUP_PROMPTS_UNREADABLE,
                stored,
            )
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

    /** Remove a saved style or prompt. If it was selected, the built-in prompt with the stored settings is used. */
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
        } else {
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
        moveCustom(prefs)
    }

    fun newPrompt(name: String, text: String) =
        SavedCleanupPrompt(UUID.randomUUID().toString(), name.trim(), text.trim())

    /** Trimmed before the lookup: an old preset stored with a trailing newline is still that preset. */
    private fun normalized(stored: String?): String? =
        PostProcessor.migratePrompt(stored?.trim())?.takeIf { it.isNotEmpty() }

    private fun isBuiltinText(text: String) =
        text == PostProcessor.SIMPLE_PROMPT || text == PostProcessor.DEV_PROMPT
}
