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
 */
internal fun missingSetup(
    audioGranted: Boolean, accessibility: AccessibilityState, useLocal: Boolean, hasLocalModel: Boolean,
    transcription: CloudTarget, usePostProcessing: Boolean, postProcessing: CloudTarget,
): List<String> = buildList {
    if (!audioGranted) add("microphone permission")
    // On but not running isn't missing: setupStatusLine gives it a sentence of its own.
    if (accessibility == AccessibilityState.OFF) add("accessibility service")
    if (useLocal) {
        if (!hasLocalModel) add("a local model (download one below)")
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
