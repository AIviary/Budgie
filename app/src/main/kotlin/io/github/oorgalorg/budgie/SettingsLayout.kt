package io.github.oorgalorg.budgie

// The pure parts of the settings screens (docs/specs/06-settings-and-prefs.md): row shapes,
// dialog tags and saved-state keys, and when a Gemini thinking level goes stale. The tag and
// key strings are in the saved state of earlier versions, so a screen recreated after an update
// still reopens its dialog; SettingsLayoutTest pins them.

/** A row's place in its group: rounder outer corners at the [first] and [last] row. */
data class RowShape(val first: Boolean, val last: Boolean)

/**
 * The shape of each item: a non-null item is a row, a null item a group break (which gives null).
 * Consecutive breaks count as one; the result has one entry per item.
 */
fun rowShapes(items: List<Any?>): List<RowShape?> = items.indices.map { i ->
    if (items[i] == null) null
    else RowShape(first = items.getOrNull(i - 1) == null, last = items.getOrNull(i + 1) == null)
}

/** How a row reports itself to accessibility in `SettingsScreen.markCheckable`. */
enum class CheckableKind { SWITCH, RADIO }

/** The tags and argument keys of the dialogs that come back after the screen is recreated. */
object DialogTags {
    const val MODEL: String = "model"
    const val BUILTIN: String = "builtin"
    const val PROMPT: String = "prompt"
    const val STYLE_NAME: String = "style_name"
    const val ENTRY: String = "entry"
    const val TEXT: String = "text"
    const val DISCLOSURE: String = "disclosure"
    const val ADDRESS: String = "address"
    const val IMPORT: String = "import"
    const val EXTRA: String = "extra"
    const val HOT_BAR_ADD: String = "hot_bar_add"
    const val HOT_BAR_PICK: String = "hot_bar_pick"
    const val HOT_BAR_TYPE: String = "hot_bar_type"
    const val HOT_BAR_APP: String = "hot_bar_app"
    const val BUTTON_LOOK: String = "button_look"

    const val ARG_TASK: String = "task"
    const val ARG_TITLE: String = "title"
    const val ARG_ID: String = "id"
    const val ARG_LINE: String = "line"
    const val ARG_URI: String = "uri"
}

/** Where an open tagged dialog is kept in the saved instance state. */
object DialogState {
    const val KEY_TAG: String = "dialog"
    const val KEY_ARGS: String = "dialog_args"
    const val KEY_DRAFTS: String = "dialog_drafts"
    /** Saved state has a size limit (about 1 MB for the whole app); longer drafts are given up. */
    const val MAX_DRAFT_CHARS: Int = 100_000

    /** True when the drafts together are at most [MAX_DRAFT_CHARS] characters. */
    fun draftsFit(texts: List<String>): Boolean = texts.sumOf { it.length.toLong() } <= MAX_DRAFT_CHARS
}

/**
 * True when a write of [task]'s provider or model changed the cleanup provider or model from
 * [before] to [after]: a Gemini thinking level picked for one cleanup model must not carry over to
 * another. Transcription choices never make it stale.
 */
fun thinkingLevelGoesStale(task: CloudTask, before: CloudTarget, after: CloudTarget): Boolean =
    task == CloudTask.POST_PROCESSING && (before.provider != after.provider || before.model != after.model)
