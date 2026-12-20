package io.github.oorgalorg.budgie

/** Whether the accessibility service is switched on in system settings, and whether it actually runs. */
enum class AccessibilityState { OFF, ENABLED_NOT_RUNNING, RUNNING }

/**
 * What is still missing before dictation works, in the order the settings screen lists it.
 * Shown after "Missing:" in the status line ([setupStatusLine]), so the user sees *what* is
 * missing instead of just "Setup required". A service that is switched on but not running is
 * not in this list: it isn't missing, and [setupStatusLine] gives it a sentence of its own.
 */
fun missingSetup(
    audioGranted: Boolean,
    accessibility: AccessibilityState,
    useLocal: Boolean,
    hasLocalModel: Boolean,
    transcription: CloudTarget,
    usePostProcessing: Boolean,
    postProcessing: CloudTarget,
): List<String> = buildList {
    if (!audioGranted) add("microphone permission")
    if (accessibility == AccessibilityState.OFF) add("accessibility service")
    if (useLocal && !hasLocalModel) add("a local model (download one below)")
    if (!useLocal) transcription.missingSetup?.let { add(it) }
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
