package io.github.oorgalorg.budgie

/*
 * The insert's decisions (docs/specs/01-text-insertion.md), as pure functions. Fields are a type
 * parameter compared with `==`: on the phone they wrap AccessibilityNodeInfo, whose equality means
 * "the same view in the same window"; the JVM tests use strings.
 */

/** How an insert ended. [inserted] is true when the text went into the field. */
internal enum class InsertResult(val inserted: Boolean) {
    /** Typed through the service's input connection (Android 13+). */
    COMMITTED(true),
    /** Written with ACTION_SET_TEXT and read back. */
    SET_TEXT(true),
    PASTED(true),
    OTHER_APP(false),
    FIELD_CHANGED(false),
    NO_FIELD(false),
    PASSWORD(false),
    /** Set-text was accepted but the field doesn't show the text; a paste could insert it twice. */
    UNCONFIRMED(false),
    FAILED(false),
}

/** Where a dictation started: noted when the recording starts, and again when a retry is tapped. */
internal data class StartTarget<out F>(val app: String?, val field: F?, val password: Boolean)

/** What the insert finds when the text is ready. [focused] is null when no input-focused field was found. */
internal data class InsertContext<out F>(val app: String?, val focused: F?, val focusedPassword: Boolean)

/** Steps 1–4: stop here, try the keyboard commit, or go straight to the fields of step 6. */
internal sealed class FirstStep {
    data class Stop(val result: InsertResult, val copy: Boolean) : FirstStep()
    data object TryCommit : FirstStep()
    data object Fallback : FirstStep()
}

/**
 * Steps 1–4, in order. A password wins over everything else, so text meant for a password field
 * never reaches another field or the clipboard, and nothing is copied while one has focus. An
 * unknown app or field on either side is no proof of a change: the field checks after it decide.
 */
internal fun <F> firstStep(start: StartTarget<F>, now: InsertContext<F>): FirstStep {
    if (start.password || now.focusedPassword) return FirstStep.Stop(InsertResult.PASSWORD, copy = false)
    if (start.app != null && now.app != null && start.app != now.app) {
        return FirstStep.Stop(InsertResult.OTHER_APP, copy = true)
    }
    if (start.field != null && now.focused != null && start.field != now.focused) {
        return FirstStep.Stop(InsertResult.FIELD_CHANGED, copy = true)
    }
    return if (now.focused != null) FirstStep.TryCommit else FirstStep.Fallback
}

/**
 * Step 5: whether the text may be typed through the service's input connection. The editor only
 * reports its input type, and some apps flag a password field for accessibility alone, so the
 * commit needs a focused field whose flag was checked ([focusedFound]). [editorApp] is null while
 * no input has started.
 */
internal fun mayCommit(
    sdkInt: Int,
    editorApp: String?,
    startApp: String?,
    acceptsText: Boolean,
    editorPassword: Boolean,
    focusedFound: Boolean,
): Boolean = sdkInt >= 33 &&
    editorApp != null &&
    (startApp == null || startApp == editorApp) &&
    acceptsText &&
    !editorPassword &&
    focusedFound

/** A field the insert could write to, with its properties read once. */
internal data class Candidate<out F>(
    val field: F,
    val app: String?,
    val password: Boolean,
    val takesText: Boolean,
    val editable: Boolean,
)

/** Step 6: the fields to write to, in order, or why there are none. */
internal sealed class FieldChoice<out F> {
    data class Fields<F>(val fields: List<F>) : FieldChoice<F>()
    data class Stop(val result: InsertResult, val copy: Boolean) : FieldChoice<Nothing>()
}

/**
 * Step 6. A password field among the candidates stops the insert first, whatever its app and
 * whether or not it takes text: as in step 2, nothing is copied while one has focus. Then only the
 * app and field where the dictation started get the text: another app's fields are dropped, and so
 * are fields other than the captured one (another chat in the same app).
 */
internal fun <F> chooseFields(start: StartTarget<F>, candidates: List<Candidate<F>>): FieldChoice<F> {
    if (candidates.any { it.password }) return FieldChoice.Stop(InsertResult.PASSWORD, copy = false)
    val texty = candidates
        .filter { it.takesText && (start.app == null || it.app == null || it.app == start.app) }
        .distinctBy { it.field }
    val kept = if (start.field == null) texty else texty.filter { it.field == start.field }
    if (kept.isEmpty()) {
        return if (texty.isNotEmpty()) FieldChoice.Stop(InsertResult.FIELD_CHANGED, copy = true)
        else FieldChoice.Stop(InsertResult.NO_FIELD, copy = true)
    }
    val (editable, other) = kept.partition { it.editable }
    return FieldChoice.Fields((editable + other).map { it.field })
}

/**
 * Step 7: whether set-text is tried before paste (decision D1 (a)). Paste always remains the
 * fallback, and the clipboard the last resort, because keyboards may keep it in their history or
 * sync it to other devices. [editable] means set-text can run at all (an editable field, or an
 * EditText). A field with text needs a known caret, or the write would have to guess where the
 * dictation goes.
 */
internal fun maySetText(editable: Boolean, fieldEmpty: Boolean, caretKnown: Boolean): Boolean =
    editable && (fieldEmpty || caretKnown)

/**
 * Step 8: a custom action counts as paste only when its label is exactly "Paste". A label that
 * merely contains the word could be "Paste and send".
 */
internal fun isPasteLabel(label: String?): Boolean = label?.trim().equals("paste", ignoreCase = true)

/** Set-text is offered to EditText classes even when the node doesn't say it is editable. */
internal fun isEditTextClass(className: String?): Boolean = className?.endsWith("EditText") == true

/** Terminal views take typed text without being editable fields. */
internal fun isTerminalClass(className: String?): Boolean = className?.endsWith("TerminalView") == true

/** A field's new text and the caret position after the inserted text. */
internal data class Insertion(val text: String, val caret: Int)

/**
 * True when a field holds no text of its own: it is empty or shows its placeholder, either by
 * saying so or by holding text equal to its hint.
 */
internal fun isPlaceholderOrEmpty(current: String?, hint: String?, showingHint: Boolean): Boolean =
    current.isNullOrEmpty() || showingHint || (!hint.isNullOrEmpty() && current == hint)

/**
 * The field's text with [insert] replacing the selection, or put in at the caret. An empty field,
 * or one showing its placeholder, gets just [insert], so "Message" isn't kept in front of it.
 * Null when the field has text and the caret is unknown or out of range: Telegram reports its
 * placeholder as text without saying it is a hint, and a guess would keep it.
 */
internal fun insertAtCaret(
    current: String?,
    hint: String?,
    showingHint: Boolean,
    selectionStart: Int,
    selectionEnd: Int,
    insert: String,
): Insertion? {
    if (current == null || isPlaceholderOrEmpty(current, hint, showingHint)) return Insertion(insert, insert.length)
    val from = minOf(selectionStart, selectionEnd)
    val to = maxOf(selectionStart, selectionEnd)
    if (from < 0 || to > current.length) return null
    return Insertion(current.substring(0, from) + insert + current.substring(to), from + insert.length)
}

/**
 * Step 7's read-back: the field holds the text, and a field that had text of its own changed. A
 * field that already held the same words would otherwise read back the same whether or not it
 * took the write. A missing read-back ([after] null) confirms nothing.
 */
internal fun setTextConfirmed(before: String?, after: String?, text: String, fieldEmpty: Boolean): Boolean =
    after != null && after.contains(text) && (fieldEmpty || after != before)

/**
 * What the user sees after an insert, as (text, milliseconds); null text shows nothing. The
 * caller's [feedback] replaces the message of an insert that went in, never that of one that
 * didn't, so the user always learns where the text went.
 */
internal fun insertMessage(result: InsertResult, feedback: String?): Pair<String?, Long> = when (result) {
    InsertResult.COMMITTED, InsertResult.SET_TEXT -> feedback to (if (feedback != null) FEEDBACK_MS else 0L)
    InsertResult.PASTED -> if (feedback != null) feedback to FEEDBACK_MS else "Pasted (also on the clipboard)" to 2000L
    InsertResult.OTHER_APP -> "You switched apps: copied to the clipboard" to FEEDBACK_MS
    InsertResult.FIELD_CHANGED -> "You switched to another field: copied to the clipboard" to FEEDBACK_MS
    InsertResult.NO_FIELD -> "No text field focused: copied to the clipboard" to FEEDBACK_MS
    InsertResult.PASSWORD -> "Not typed into a password field" to FEEDBACK_MS
    InsertResult.UNCONFIRMED -> "Couldn't confirm the text went in: also copied to the clipboard" to FEEDBACK_MS
    InsertResult.FAILED -> "Couldn't insert: copied to the clipboard" to FEEDBACK_MS
}

private const val FEEDBACK_MS = 3500L

/**
 * Keyboard voice typing insert (issue 105). The input method types with `commitText` into the
 * editor it already has. It does not walk accessibility fields. That walk belongs to the floating
 * button path. This path must work with the accessibility service off.
 *
 * [startedInPassword] is the editor at the start of this input session. A password type then
 * never types and never copies, even if the editor is a plain field now. A password type now
 * is the same refusal. No accessibility password flag is needed. [InputTypes.isPassword] is the
 * check: password, visible password, web password, and number password.
 *
 * [hasConnection] is false when the input method has no live connection, or when `commitText`
 * failed. Copy the text then, same as a failed floating-button insert.
 */
internal fun imeInsert(
    startedInPassword: Boolean,
    currentInputType: Int?,
    hasConnection: Boolean,
): FirstStep {
    val nowPassword = currentInputType != null && InputTypes.isPassword(currentInputType)
    if (startedInPassword || nowPassword) {
        return FirstStep.Stop(InsertResult.PASSWORD, copy = false)
    }
    if (!hasConnection) return FirstStep.Stop(InsertResult.FAILED, copy = true)
    return FirstStep.TryCommit
}

/**
 * Lets a burst of requests run one background job: [request] is true only for the request that
 * must schedule it, and [begin], called when the job starts, lets the next request schedule again.
 * A request made after [begin] gets a new run, so it sees the state the job reads afresh.
 */
internal class CoalescedRequest {
    private val pending = java.util.concurrent.atomic.AtomicBoolean(false)

    fun request(): Boolean = pending.compareAndSet(false, true)

    fun begin() {
        pending.set(false)
    }
}
