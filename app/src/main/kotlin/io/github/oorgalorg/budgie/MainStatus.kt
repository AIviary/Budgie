package io.github.oorgalorg.budgie

// The main screen's pure rules (docs/specs/07-main-screen-and-setup.md, D2 (b)): the service as
// shown, the status card, the next steps, the row subtitles and the model pick. No Android types;
// MainStatusTest pins them. The bodies are PR 7's to write.

/** The accessibility service as the screens show it; [STARTING] is a short grace after a resume. */
internal enum class ServiceShown { OFF, STARTING, NOT_RUNNING, ON }

/** How long a service that is switched on but not running reads as starting after the screen resumed. */
internal const val SERVICE_START_GRACE_MS: Long = 2_000L

internal fun shownService(state: AccessibilityState, msSinceResume: Long): ServiceShown = TODO("PR 7")

internal enum class StatusTone { READY, NEUTRAL, ATTENTION }

internal data class StatusCard(val title: String, val line: String, val tone: StatusTone)

/** [missing] is `missingSetup(...)`, with cleanup counted only in Always. */
internal fun statusCard(missing: List<String>, shown: ServiceShown): StatusCard = TODO("PR 7")

internal enum class NextStepKind { MICROPHONE, TURN_ON, RESTART, KEEP_RUNNING, MODEL, TRANSCRIPTION, CLEANUP }

/** What a next step's tap does. */
internal enum class NextStepTarget {
    MIC_ROW, DISCLOSURE, BACKGROUND_SCREEN, MODEL_LIST, TRANSCRIPTION_PROVIDER, CLEANUP_PROVIDER, API_KEYS,
}

internal data class NextStep(val kind: NextStepKind, val title: String, val subtitle: String, val target: NextStepTarget)

/** One row per thing to do, in the order of `missingSetup`; empty when nothing is left. */
internal fun nextSteps(
    micGranted: Boolean, micBlocked: Boolean, shown: ServiceShown, useLocal: Boolean,
    hasLocalModel: Boolean, modelDownloading: Boolean, transcription: CloudTarget,
    cleanupAlways: Boolean, cleanup: CloudTarget, vendorLabel: String,
): List<NextStep> = TODO("PR 7")

internal fun micRowSubtitle(granted: Boolean, blocked: Boolean): String = TODO("PR 7")

internal fun serviceRowSubtitle(shown: ServiceShown): String = TODO("PR 7")

/** The archive to select, or null to leave `model_name` as it is. */
internal fun modelToSelect(
    selected: String, installed: List<String>, downloading: Set<String>, catalogOrder: List<String>,
): String? = TODO("PR 7")
