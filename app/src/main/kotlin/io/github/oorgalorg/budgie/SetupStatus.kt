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
): List<String> = buildList {
    if (!audioGranted) add("microphone permission")
    // On but not running isn't missing: setupStatusLine gives it a sentence of its own.
    if (paths.needsFloating && accessibility == AccessibilityState.OFF) add("accessibility service")
    if (paths.needsKeyboard && !keyboardVoiceTypingOn) add("keyboard voice typing")
    if (useLocal) {
        if (!hasLocalModel) add("a local model (download one under Speech to text)")
    } else {
        transcription.missingSetup?.let(::add)
    }
    if (usePostProcessing) postProcessing.missingSetup?.let { add("$it for cleanup") }
}

/** The status line while setup is incomplete ([missing] is from [missingSetup]); null when Budgie is ready. */
fun setupStatusLine(missing: List<String>, accessibility: AccessibilityState): String? {
    val notRunning = "The accessibility service is on but not running"
    return when {
        accessibility != AccessibilityState.ENABLED_NOT_RUNNING ->
            if (missing.isEmpty()) null else "Missing: ${missing.joinToString()}"
        missing.isEmpty() -> notRunning
        else -> "Missing: ${missing.joinToString()}. $notRunning."
    }
}
