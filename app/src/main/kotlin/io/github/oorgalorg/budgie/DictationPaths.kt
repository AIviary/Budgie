package io.github.oorgalorg.budgie

// Process-owner rules for the floating button and keyboard voice typing. No Android types:
// the JVM tests run these off the phone.

/** The two input paths that share recording, the model, and dictation. */
internal enum class DictationPath { FLOATING_BUTTON, KEYBOARD_VOICE_TYPING }

/** A finished download loads the selected model only while an input path is attached. */
internal fun downloadShouldLoadModel(pathAttached: Boolean, selectedArchive: Boolean): Boolean =
    pathAttached && selectedArchive

/**
 * Keep the owner after a detach while a path remains, or while idle release would still
 * hold the model, the VAD, a load, or a dictation. [idle_release_minutes] then frees them.
 * With nothing loaded, the last detach shuts the owner down at once. [lazy_model_load]
 * decides whether a start loads, so an unused lazy owner has nothing to keep.
 */
internal fun keepDictationOwner(
    remaining: Set<DictationPath>,
    hasLoadedNative: Boolean,
    loading: Boolean,
    holdsNative: Boolean,
): Boolean = remaining.isNotEmpty() || hasLoadedNative || loading || holdsNative
