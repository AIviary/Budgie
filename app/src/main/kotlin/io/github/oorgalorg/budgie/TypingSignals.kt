package io.github.oorgalorg.budgie

import android.text.InputType

/** Input-type checks shared by typing detection and the insert. */
internal object InputTypes {
    /**
     * A text or number field with a password variation. The variation bits mean other things in
     * the other classes (a date field), so the class is checked first; flags on top don't matter.
     */
    fun isPassword(inputType: Int): Boolean {
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        return when (inputType and InputType.TYPE_MASK_CLASS) {
            InputType.TYPE_CLASS_TEXT ->
                variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
            InputType.TYPE_CLASS_NUMBER -> variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
            else -> false
        }
    }

    /**
     * False only for exactly `TYPE_NULL`: an editor that takes no text (a terminal), which Android
     * also reports for windows without any field. Any other value takes text, even without an
     * input class: Termux with "enforce char-based input" reports only a variation and a flag.
     */
    fun acceptsText(inputType: Int): Boolean = inputType != InputType.TYPE_NULL
}

/**
 * Whether a text field is taking input, for "Show the button: only while typing
 * in a text field". Main thread: the input-method callbacks, the focus lookup's results and the
 * button's checks all arrive there.
 *
 * On Android 13+ ([hooksActive]) the system reports input start and end, with the editor's app and
 * input type, before the keyboard animates in. Before 13 the service's focus lookup feeds the same
 * [onStartInput] and [onFinishInput] with the input-focused field, and without such a field the
 * keyboard window ([imeVisible]) decides.
 *
 * Android doesn't say that input ended when the field only disappears inside its window (Telegram
 * and Discord go from a chat to the chat list that way). So the service looks for the field while
 * it [mayVanish], and [onFieldLookup] ends its input here once it is gone.
 */
internal class TypingSignals {
    /** True once the input-method callbacks are set up (Android 13+). The insert thread reads it too. */
    @Volatile var hooksActive = false

    /** Whether a keyboard window is on screen; asked only when [needsImeVisibility] says it matters. */
    var imeVisible = false

    /** The editor taking input now. One value, so its app and flags are always read together. */
    private class Input(val app: String?, val acceptsText: Boolean, val password: Boolean)

    @Volatile private var input: Input? = null

    /** Which input a field lookup was made for: a result that comes after the next one started is old. */
    var inputId = 0
        private set
    /** A lookup found this input's field. One it never finds (some terminals and games) isn't missed. */
    private var fieldSeen = false
    private var fieldMisses = 0
    private var unclearLookups = 0
    private val fieldGone get() = fieldMisses >= MISSES_UNTIL_GONE

    /**
     * The app and password flag of the field taking input, read together from one value: the
     * capture takes it on the main thread, the insert on the insert thread. (null, false) without
     * input.
     */
    fun inputSnapshot(): Pair<String?, Boolean> {
        val current = input
        return current?.app to (current?.password == true)
    }

    /** [password]: the caller knows the field is a password field whatever its input type says. */
    fun onStartInput(app: String?, inputType: Int, password: Boolean = false) {
        input = Input(app, InputTypes.acceptsText(inputType), password || InputTypes.isPassword(inputType))
        inputId++
        fieldSeen = false
        fieldMisses = 0
        unclearLookups = 0
    }

    fun onFinishInput() {
        input = null
    }

    /** Input goes to a text field that shows the button, so its field is worth looking for. */
    fun hasTextField(): Boolean = input?.let { it.acceptsText && !it.password } == true

    /** True while such a field counts: it can disappear without Android saying so. */
    fun mayVanish(): Boolean = hasTextField() && !fieldGone

    /**
     * Whether the field of input [id] is still on screen. A field that was seen and is then missed
     * [MISSES_UNTIL_GONE] times in a row is gone; one miss can be an app too busy to answer.
     * Null means the lookup couldn't tell. Returns true when another lookup must confirm a miss, or
     * try again after an unclear one, at most [MAX_UNCLEAR_RETRIES] times in a row.
     */
    fun onFieldLookup(id: Int, present: Boolean?): Boolean {
        if (id != inputId || input == null) return false
        if (present == null) return !fieldGone && unclearLookups++ < MAX_UNCLEAR_RETRIES
        unclearLookups = 0
        if (present) {
            fieldSeen = true
            fieldMisses = 0
            return false
        }
        if (!fieldSeen || fieldGone) return false
        fieldMisses++
        return !fieldGone
    }

    /**
     * A password field never counts. Budgie's own fields count like any other app's, so a cleanup
     * prompt can be dictated; its API key fields are password fields. An editor that takes no text
     * counts only with a keyboard on screen (a terminal). Once input ends nothing counts with the
     * hooks, even while the keyboard window is still listed as it slides out. A field that is gone
     * counts again with a keyboard: Android reports no new input when the same field comes back.
     */
    fun isTyping(): Boolean {
        val current = input ?: return !hooksActive && imeVisible
        return !current.password && (mayVanish() || imeVisible)
    }

    /** True exactly when [imeVisible] can change [isTyping], so the window list is asked only then. */
    fun needsImeVisibility(): Boolean {
        val current = input ?: return !hooksActive
        return !current.password && !mayVanish()
    }

    private companion object {
        const val MISSES_UNTIL_GONE = 2
        const val MAX_UNCLEAR_RETRIES = 3
    }
}

/**
 * A busy dictation always shows the button, even on the lock screen and in an app the app list
 * hides it in. Otherwise it never shows on the lock screen or in such an app ([allowedInApp]), and
 * in "only while typing" mode only while a field is taking input.
 */
internal fun shouldShowButton(
    onlyWhileTyping: Boolean, busy: Boolean, locked: Boolean, typing: Boolean, allowedInApp: Boolean,
    bothPathsOn: Boolean = false, keyboardOpen: Boolean = false, keepButtonWithKeyboard: Boolean = true,
    busyKeepsButton: Boolean = true,
): Boolean {
    // Keyboard voice typing does not pull the floating button into a hidden app.
    if (busy && busyKeepsButton) return true
    if (locked || !allowedInApp) return false
    if (onlyWhileTyping && !typing) return false
    // Both paths on: a setting can hide the button while the keyboard is open. Default keeps it.
    if (bothPathsOn && keyboardOpen && !keepButtonWithKeyboard) return false
    return true
}
