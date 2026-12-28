package io.github.oorgalorg.budgie

// Process-owner rules for the floating button and keyboard voice typing. No Android types:
// the JVM tests run these off the phone.

/** The two input paths that share recording, the model, and dictation. */
internal enum class DictationPath { FLOATING_BUTTON, KEYBOARD_VOICE_TYPING }

/**
 * Whether the voice input method is in the manifest. Issue 102 registered it.
 * [keyboardVoiceTypingOn] follows the bound input method, so folder sync runs while either path is on.
 */
internal const val KEYBOARD_VOICE_TYPING_REGISTERED: Boolean = true

/** True when the shared owner must stay alive. */
internal fun ownerShouldStayAlive(attached: Set<DictationPath>): Boolean = attached.isNotEmpty()

/** True when the loaded model must stay in memory: a path still needs it. */
internal fun modelNeededByPaths(attached: Set<DictationPath>): Boolean = attached.isNotEmpty()

/** Keyboard voice typing counts only after it is registered. Until then this is false. */
internal fun keyboardVoiceTypingOn(
    registered: Boolean = KEYBOARD_VOICE_TYPING_REGISTERED,
    bound: Boolean,
): Boolean = registered && bound



/** A finished download loads the selected model when the shared owner is alive. */
internal fun downloadShouldLoadModel(ownerAlive: Boolean, selectedArchive: Boolean): Boolean =
    ownerAlive && selectedArchive

/** Stopping one path unloads the model only when no path remains. */
internal fun shouldUnloadOnDetach(remaining: Set<DictationPath>): Boolean = remaining.isEmpty()
