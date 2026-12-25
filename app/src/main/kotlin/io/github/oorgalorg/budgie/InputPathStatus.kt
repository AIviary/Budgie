package io.github.oorgalorg.budgie

// Pure rules of keyboard voice typing in the settings. No Android types.

internal const val KEYBOARD_VOICE_TYPING_WARNING =
    "When voice typing is on, Budgie can see the selected text field. Budgie does not read that field. The permission is required."

/**
 * Settings actions to try, in order. Input-method settings list voice methods so the user can
 * turn them on. Voice-input settings are the fallback when a phone has no input-method page.
 */
internal val KEYBOARD_VOICE_TYPING_SETTINGS_ACTIONS = listOf(
    "android.settings.INPUT_METHOD_SETTINGS",
    "android.settings.VOICE_INPUT_SETTINGS",
)

internal const val KEYBOARD_VOICE_TYPING_SETTINGS_FAILED =
    "Can't open the keyboard settings on this phone"

/** Subtitle of the row that opens keyboard settings. Android holds the only switch. */
internal fun keyboardVoiceTypingRowSubtitle(on: Boolean): String =
    if (on) "On" else "Tap to turn on in keyboard settings"

/**
 * Whether an enabled input method is this package and class.
 * A class that starts with `.` is relative to the package.
 */
internal fun isThisInputMethod(
    enabledPackage: String,
    enabledClass: String,
    packageName: String,
    className: String,
): Boolean {
    if (enabledPackage != packageName) return false
    val cls = if (enabledClass.startsWith('.')) enabledPackage + enabledClass else enabledClass
    return cls == className
}
