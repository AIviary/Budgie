package io.github.oorgalorg.budgie

/**
 * The accessibility service as the status card sees it: switched off in system settings, switched
 * on but not running (Android stopped it, or a cleaner app killed it), or running.
 */
enum class AccessibilityState {
    OFF, ENABLED_NOT_RUNNING, RUNNING
}

/**
 * What is still missing before a dictation works, in the order the status line names it. Cleanup
 * counts only when it is part of every dictation ([usePostProcessing], "always"): with "hold", a
 * missing cleanup key or provider just leaves held dictations raw.
 *
 * [paths] is the setup pick. The floating button is required unless the pick is keyboard only.
 * Keyboard voice typing is required when the pick includes it. An unset pick acts as the floating
 * button, so an older install still needs the accessibility service.
 */
internal fun missingSetup(
    audioGranted: Boolean, accessibility: AccessibilityState, useLocal: Boolean, hasLocalModel: Boolean,
    transcription: CloudTarget, usePostProcessing: Boolean, postProcessing: CloudTarget,
    keyboardVoiceTypingOn: Boolean = false, paths: InputPaths = InputPaths.FLOATING,
): List<UiText> = buildList {
    if (!audioGranted) add(UiText(R.string.microphone_permission))
    // On but not running isn't missing: setupStatusLine gives it a sentence of its own.
    if (paths.needsFloating && accessibility == AccessibilityState.OFF) add(UiText(R.string.accessibility_service))
    if (paths.needsKeyboard && !keyboardVoiceTypingOn) add(UiText(R.string.keyboard_voice_typing_in_list))
    if (useLocal) {
        if (!hasLocalModel) add(UiText(R.string.a_local_model_download_one))
    } else {
        transcription.missingSetup?.let(::add)
    }
    if (usePostProcessing) postProcessing.missingSetup?.let { add(UiText(R.string.for_ai_cleanup, it)) }
}

/** The status line while setup is incomplete ([missing] is from [missingSetup]); null when Budgie is ready. */
internal fun setupStatusLine(missing: List<UiText>, accessibility: AccessibilityState): UiText? {
    val sentences = buildList {
        if (missing.isNotEmpty()) add(UiText(R.string.missing_list, missing.joined(", ")))
        if (accessibility == AccessibilityState.ENABLED_NOT_RUNNING) add(UiText(R.string.the_accessibility_service_is_on))
    }
    return if (sentences.isEmpty()) null else sentences.joined(" ")
}
