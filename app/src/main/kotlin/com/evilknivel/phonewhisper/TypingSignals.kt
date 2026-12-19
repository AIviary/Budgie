package com.evilknivel.phonewhisper

import android.text.InputType

/**
 * Whether the button should offer dictation right now, from the Android 13+ input-method
 * callbacks and the keyboard window. Plain state with no Android calls, so it can be unit tested.
 * The input-method hooks come from SGudbrandsson/phone-whisper; unlike there, a field that keeps
 * input focus keeps the button after the keyboard closes (isaacweber613/phone-whisper's rule).
 *
 * - A text field taking input shows the button, keyboard open or not.
 * - The button never shows for a password field, for this app's own screens, or for an editor
 *   that takes no text (`TYPE_NULL`, which Android also reports for windows without a field)
 *   unless a keyboard is open for it, as in a terminal app.
 * - With the hooks active, input ending hides the button even while the keyboard window is still
 *   listed during its slide-out animation.
 */
class TypingSignals {
    /** A keyboard window is on screen. */
    var imeVisible = false

    /** Set once the system gives the service input-method callbacks (Android 13+). */
    var hooksActive = false

    /** Volatile: the service also reads [activeInputPackage] on its insert thread. */
    @Volatile private var input: ActiveInput? = null

    private data class ActiveInput(val packageName: String?, val inputType: Int, val password: Boolean)

    /** Package of the app whose field has input, if any. */
    val activeInputPackage: String? get() = input?.packageName

    /** The field with input is a password field. */
    val activeInputIsPassword: Boolean get() = input?.password == true

    /** [password]: from the input type, or from the field itself where the caller knows more. */
    fun onStartInput(packageName: String?, inputType: Int, password: Boolean = InputTypes.isPassword(inputType)) {
        input = ActiveInput(packageName, inputType, password)
    }

    fun onFinishInput() {
        input = null
    }

    /** Return true if [imeVisible] can change the result of [isTyping]. */
    fun needsImeVisibility(ownPackage: String): Boolean {
        val active = input
        if (active != null) {
            if (active.packageName == ownPackage || active.password) return false
            if (InputTypes.acceptsText(active.inputType)) return false
        } else if (hooksActive) {
            return false
        }
        return true
    }

    fun isTyping(ownPackage: String): Boolean {
        val active = input
        if (active != null) {
            if (active.packageName == ownPackage || active.password) return false
            if (InputTypes.acceptsText(active.inputType)) return true
        } else if (hooksActive) {
            return false
        }
        return imeVisible
    }
}

/** Reading an `EditorInfo.inputType` / `AccessibilityNodeInfo.inputType`. */
object InputTypes {
    fun acceptsText(inputType: Int) = inputType != InputType.TYPE_NULL

    fun isPassword(inputType: Int): Boolean {
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        return when (inputType and InputType.TYPE_MASK_CLASS) {
            InputType.TYPE_CLASS_TEXT -> variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
            InputType.TYPE_CLASS_NUMBER -> variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
            else -> false
        }
    }
}

/**
 * The button shows while it records, transcribes or offers a retry ([busy]). Otherwise never on
 * the lock screen, and in "only while typing" mode only while [typing].
 */
fun shouldShowButton(onlyWhileTyping: Boolean, busy: Boolean, locked: Boolean, typing: Boolean): Boolean =
    busy || (!locked && (!onlyWhileTyping || typing))
