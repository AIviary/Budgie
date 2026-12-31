package io.github.oorgalorg.budgie

import androidx.annotation.StringRes

// Pure status lines of the two input paths and rules of keyboard voice typing in the settings. No Android types.

internal val FLOATING_BUTTON_ON: Int = R.string.floating_button_is_on
internal val FLOATING_BUTTON_OFF: Int = R.string.floating_button_is_off
internal val KEYBOARD_VOICE_TYPING_ON: Int = R.string.keyboard_voice_typing_is_on
internal val KEYBOARD_VOICE_TYPING_OFF: Int = R.string.keyboard_voice_typing_is_off
internal val KEYBOARD_VOICE_TYPING_WARNING: Int =
    R.string.when_voice_typing_is_on
internal val KEYBOARD_VOICE_TYPING_GBOARD: Int =
    R.string.keyboard_voice_typing_does_not

/**
 * Settings actions to try, in order. Input-method settings list voice methods so the user can
 * turn them on. Voice-input settings are the fallback when a phone has no input-method page.
 */
internal val KEYBOARD_VOICE_TYPING_SETTINGS_ACTIONS = listOf(
    "android.settings.INPUT_METHOD_SETTINGS",
    "android.settings.VOICE_INPUT_SETTINGS",
)

internal val KEYBOARD_VOICE_TYPING_SETTINGS_FAILED: Int =
    R.string.cant_open_the_keyboard_settings

internal data class InputPathStatus(@StringRes val floatingButton: Int, @StringRes val keyboardVoiceTyping: Int)

/** The lines at the top of main settings. [floatingButtonOn] is true while the accessibility service is switched on. */
internal fun inputPathStatus(floatingButtonOn: Boolean, keyboardVoiceTypingOn: Boolean): InputPathStatus =
    InputPathStatus(
        floatingButton = if (floatingButtonOn) FLOATING_BUTTON_ON else FLOATING_BUTTON_OFF,
        keyboardVoiceTyping = if (keyboardVoiceTypingOn) KEYBOARD_VOICE_TYPING_ON else KEYBOARD_VOICE_TYPING_OFF,
    )

/** Subtitle of the row that opens keyboard settings. Android holds the only switch. */
internal fun keyboardVoiceTypingRowSubtitle(on: Boolean): UiText =
    if (on) UiText(R.string.on) else UiText(R.string.tap_to_turn_on_in_keyboard)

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
