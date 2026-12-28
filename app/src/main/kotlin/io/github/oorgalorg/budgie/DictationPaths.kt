package io.github.oorgalorg.budgie

// Process-owner rules for the floating button and keyboard voice typing. No Android types:
// the JVM tests run these off the phone.

/** The two input paths that share recording, the model, and dictation. */
internal enum class DictationPath { FLOATING_BUTTON, KEYBOARD_VOICE_TYPING }

/** A finished download loads the selected model when the shared owner is alive. */
internal fun downloadShouldLoadModel(ownerAlive: Boolean, selectedArchive: Boolean): Boolean =
    ownerAlive && selectedArchive

/** Stopping one path unloads the model only when no path remains. */
internal fun shouldUnloadOnDetach(remaining: Set<DictationPath>): Boolean = remaining.isEmpty()
