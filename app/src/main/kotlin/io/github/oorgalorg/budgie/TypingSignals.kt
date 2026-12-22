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
 */
internal class TypingSignals {
    /** True once the input-method callbacks are set up (Android 13+). The insert thread reads it too. */
    @Volatile var hooksActive = false

    /** Whether a keyboard window is on screen; asked only when [needsImeVisibility] says it matters. */
    var imeVisible = false

    /** The editor taking input now. One value, so its app and flags are always read together. */
    private class Input(val app: String?, val acceptsText: Boolean, val password: Boolean)

    @Volatile private var input: Input? = null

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
    }

    fun onFinishInput() {
        input = null
    }

    /**
     * A password field never counts. Budgie's own fields count like any other app's, so a cleanup
     * prompt can be dictated; its API key fields are password fields. An editor that takes no text
     * counts only with a keyboard on screen (a terminal). Once input ends nothing counts with the
     * hooks, even while the keyboard window is still listed as it slides out.
     */
    fun isTyping(): Boolean {
        val current = input ?: return !hooksActive && imeVisible
        return !current.password && (current.acceptsText || imeVisible)
    }

    /** True exactly when [imeVisible] can change [isTyping], so the window list is asked only then. */
    fun needsImeVisibility(): Boolean {
        val current = input ?: return !hooksActive
        return !current.password && !current.acceptsText
    }
}

/**
 * A busy dictation always shows the button, even on the lock screen and in an app the app list
 * hides it in. Otherwise it never shows on the lock screen or in such an app ([allowedInApp]), and
 * in "only while typing" mode only while a field is taking input.
 */
internal fun shouldShowButton(
    onlyWhileTyping: Boolean, busy: Boolean, locked: Boolean, typing: Boolean, allowedInApp: Boolean,
): Boolean = busy || (!locked && allowedInApp && (!onlyWhileTyping || typing))
