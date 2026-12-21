package io.github.oorgalorg.budgie

/** Whether the accessibility service is switched on in system settings, and whether it actually runs. */
enum class AccessibilityState { OFF, ENABLED_NOT_RUNNING, RUNNING }

// PR 2 (docs/specs/02-cloud-requests.md, "What is missing before dictation works"): rewritten.
fun missingSetup(
    audioGranted: Boolean,
    accessibility: AccessibilityState,
    useLocal: Boolean,
    hasLocalModel: Boolean,
    transcription: CloudTarget,
    usePostProcessing: Boolean,
    postProcessing: CloudTarget,
): List<String> = TODO("PR 2")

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
