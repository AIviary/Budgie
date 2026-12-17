package com.evilknivel.phonewhisper

/** A field's text after an insertion, and where the caret goes: right after the inserted text. */
data class Insertion(val text: String, val caret: Int)

/**
 * The text a field should hold after inserting [insert] at its caret, for `ACTION_SET_TEXT`.
 *
 * A field that shows its placeholder ([showingHint], or text equal to [hint]) counts as empty, so
 * "Message" isn't kept in front of the dictation. Returns null when the field has text but the
 * caret position is unknown: guessing could put the text in the wrong place or keep a placeholder
 * that isn't marked as one (Telegram does this), so the caller should paste instead.
 */
fun insertAtCaret(
    current: String,
    hint: String?,
    showingHint: Boolean,
    selectionStart: Int,
    selectionEnd: Int,
    insert: String,
): Insertion? {
    val existing = if (showingHint || (!hint.isNullOrEmpty() && current == hint)) "" else current
    if (existing.isEmpty()) return Insertion(insert, insert.length)
    if (selectionStart < 0 || selectionEnd < 0 || selectionStart > existing.length || selectionEnd > existing.length) return null
    val start = minOf(selectionStart, selectionEnd)
    return Insertion(existing.replaceRange(start, maxOf(selectionStart, selectionEnd), insert), start + insert.length)
}

fun textAfterInsert(
    current: String,
    hint: String?,
    showingHint: Boolean,
    selectionStart: Int,
    selectionEnd: Int,
    insert: String,
): String? = insertAtCaret(current, hint, showingHint, selectionStart, selectionEnd, insert)?.text

/**
 * The app whose field gets the text must be the one the dictation started in. Unknown on either
 * side counts as the same app: then only the focused-field checks decide.
 */
fun sameTargetApp(startedIn: String?, now: String?) = startedIn == null || now == null || startedIn == now
