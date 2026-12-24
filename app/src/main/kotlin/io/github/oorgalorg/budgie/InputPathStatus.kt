package io.github.oorgalorg.budgie

// Pure status lines for the two input paths. Main settings shows them. No Android types.

internal const val FLOATING_BUTTON_ON = "Floating button is on"
internal const val FLOATING_BUTTON_OFF = "Floating button is off"
internal const val KEYBOARD_VOICE_TYPING_ON = "Keyboard voice typing is on"
internal const val KEYBOARD_VOICE_TYPING_OFF = "Keyboard voice typing is off"
internal const val KEYBOARD_VOICE_TYPING_WARNING =
    "When voice typing is on, Budgie can see the selected text field. Budgie does not read that field. The permission is required."

internal data class InputPathStatus(
    val floatingButton: String,
    val keyboardVoiceTyping: String,
    val fieldWarning: String?,
)

/** [floatingButtonOn] is true while the accessibility service is switched on. */
internal fun inputPathStatus(floatingButtonOn: Boolean, keyboardVoiceTypingOn: Boolean): InputPathStatus =
    InputPathStatus(
        floatingButton = if (floatingButtonOn) FLOATING_BUTTON_ON else FLOATING_BUTTON_OFF,
        keyboardVoiceTyping = if (keyboardVoiceTypingOn) KEYBOARD_VOICE_TYPING_ON else KEYBOARD_VOICE_TYPING_OFF,
        fieldWarning = if (keyboardVoiceTypingOn) KEYBOARD_VOICE_TYPING_WARNING else null,
    )

/**
 * Whether [setting] (`ENABLED_INPUT_METHODS`) lists this input method.
 * Entries look like `pkg/cls;subtype:pkg/.Cls`. Subtype ids after `;` are ignored.
 */
internal fun isEnabledInputMethodListed(setting: String?, packageName: String, className: String): Boolean {
    if (setting.isNullOrEmpty()) return false
    val ids = setting.split(':').joinToString(":") { it.substringBefore(';') }
    return isListed(ids, packageName, className)
}
