package io.github.oorgalorg.budgie

import android.content.SharedPreferences

// The main screen's pure rules (docs/specs/07-main-screen-and-setup.md, D2 (b)): the service as
// shown, the status card, the next steps, the row subtitles and the model pick. No Android types;
// MainStatusTest pins them.

/** The accessibility service as the screens show it; [STARTING] is a short grace after a resume. */
internal enum class ServiceShown { OFF, STARTING, NOT_RUNNING, ON }

/** How long a service that is switched on but not running reads as starting after the screen resumed. */
internal const val SERVICE_START_GRACE_MS: Long = 2_000L

internal fun shownService(state: AccessibilityState, msSinceResume: Long): ServiceShown = when (state) {
    AccessibilityState.RUNNING -> ServiceShown.ON
    AccessibilityState.OFF -> ServiceShown.OFF
    // Back from the accessibility settings, the service often connects a moment later.
    AccessibilityState.ENABLED_NOT_RUNNING ->
        if (msSinceResume < SERVICE_START_GRACE_MS) ServiceShown.STARTING else ServiceShown.NOT_RUNNING
}

/**
 * Whether a resume starts the "starting" grace again. Not when the screen already showed "not
 * running" before it paused and the service is still switched on but not running, unless the
 * accessibility settings were opened from it meanwhile: the service may connect any moment then.
 * Without this, every return to a screen whose service crashed showed "Starting", then pushed
 * the restart rows in under the finger. [shownBeforePause] is null before anything was shown.
 */
internal fun graceOnResume(shownBeforePause: ServiceShown?, stateNow: AccessibilityState, settingsOpened: Boolean): Boolean =
    settingsOpened || shownBeforePause != ServiceShown.NOT_RUNNING || stateNow != AccessibilityState.ENABLED_NOT_RUNNING

/** The state the status line is worded for: starting counts as running there. */
private fun lineState(shown: ServiceShown): AccessibilityState = when (shown) {
    ServiceShown.ON, ServiceShown.STARTING -> AccessibilityState.RUNNING
    ServiceShown.NOT_RUNNING -> AccessibilityState.ENABLED_NOT_RUNNING
    ServiceShown.OFF -> AccessibilityState.OFF
}

internal enum class StatusTone { READY, NEUTRAL, ATTENTION }

internal data class StatusCard(val title: String, val line: String, val tone: StatusTone)

/** Ready line of the status card, by the setup pick. */
internal fun readyLine(paths: InputPaths): String = when (paths) {
    InputPaths.FLOATING -> "Tap the Budgie button in any text field to dictate"
    InputPaths.KEYBOARD -> "Tap the keyboard microphone key in any text field to dictate"
    InputPaths.BOTH -> "Use the floating button or the keyboard microphone key to dictate"
}

/**
 * [missing] is `missingSetup(...)`, with cleanup counted only in Always.
 * When the pick does not need the floating button, [shown] is ignored for Starting and Not running.
 */
internal fun statusCard(
    missing: List<String>, shown: ServiceShown, paths: InputPaths = InputPaths.FLOATING,
): StatusCard {
    val cardShown = if (paths.needsFloating) shown else ServiceShown.OFF
    val line = setupStatusLine(missing, lineState(cardShown))
    return when {
        line != null && missing.isNotEmpty() -> StatusCard("Setup needed", line, StatusTone.ATTENTION)
        line != null -> StatusCard("Not running", line, StatusTone.ATTENTION)
        cardShown == ServiceShown.STARTING -> StatusCard("Starting", "Budgie is starting. This takes a moment.", StatusTone.NEUTRAL)
        else -> StatusCard("Ready", readyLine(paths), StatusTone.READY)
    }
}

/** The card for what [now] read. */
internal fun statusCard(now: SetupReading): StatusCard = statusCard(
    missingSetup(
        now.micGranted, lineState(now.shown), now.useLocal, now.hasLocalModel, now.transcription,
        now.cleanupAlways, now.cleanup, now.keyboardVoiceTypingOn, now.paths,
    ),
    now.shown,
    now.paths,
)

internal enum class NextStepKind {
    MICROPHONE, TURN_ON, RESTART, KEEP_RUNNING, TURN_ON_KEYBOARD, MODEL, TRANSCRIPTION, CLEANUP,
}

/** What a next step's tap does. */
internal enum class NextStepTarget {
    MIC_ROW, DISCLOSURE, BACKGROUND_SCREEN, KEYBOARD_SETTINGS, MODEL_LIST, TRANSCRIPTION_PROVIDER,
    CLEANUP_PROVIDER, API_KEYS,
}

internal data class NextStep(val kind: NextStepKind, val title: String, val subtitle: String, val target: NextStepTarget)

/** One row per thing to do, in the order of `missingSetup`; empty when nothing is left. */
internal fun nextSteps(now: SetupReading): List<NextStep> = buildList {
    if (!now.micGranted) {
        add(NextStep(NextStepKind.MICROPHONE, "Allow the microphone", micRowSubtitle(false, now.micBlocked), NextStepTarget.MIC_ROW))
    }
    // The service's place in missingSetup's order; STARTING adds nothing.
    if (now.paths.needsFloating) when (now.shown) {
        ServiceShown.OFF -> add(NextStep(
            NextStepKind.TURN_ON, "Turn on the floating button",
            "In the accessibility settings. Budgie needs it to insert your text.", NextStepTarget.DISCLOSURE,
        ))
        ServiceShown.NOT_RUNNING -> {
            add(NextStep(
                NextStepKind.RESTART, "Turn Budgie off and on again",
                "Android stopped the service. Opens the accessibility settings.", NextStepTarget.DISCLOSURE,
            ))
            add(NextStep(
                NextStepKind.KEEP_RUNNING, "Keep Budgie running",
                "So Android doesn't stop it again: settings for ${now.vendorLabel}", NextStepTarget.BACKGROUND_SCREEN,
            ))
        }
        ServiceShown.STARTING, ServiceShown.ON -> Unit
    }
    if (now.paths.needsKeyboard && !now.keyboardVoiceTypingOn) add(NextStep(
        NextStepKind.TURN_ON_KEYBOARD, "Turn on keyboard voice typing",
        "In Android keyboard settings. Budgie has no in-app switch.", NextStepTarget.KEYBOARD_SETTINGS,
    ))
    if (now.useLocal) {
        if (!now.hasLocalModel) add(
            if (now.modelDownloading) NextStep(
                NextStepKind.MODEL, "Wait for the model download",
                "A download is running: see Speech to text", NextStepTarget.MODEL_LIST,
            ) else NextStep(NextStepKind.MODEL, "Download a model", "Pick one under Speech to text", NextStepTarget.MODEL_LIST)
        )
    } else {
        now.transcription.missingSetup?.let { what ->
            val target = if (now.transcription.provider == null) NextStepTarget.TRANSCRIPTION_PROVIDER else NextStepTarget.API_KEYS
            add(NextStep(NextStepKind.TRANSCRIPTION, "Finish cloud transcription", "Missing: $what", target))
        }
    }
    // In Hold a missing cleanup key only leaves held dictations raw: not a step.
    if (now.cleanupAlways) now.cleanup.missingSetup?.let { what ->
        val target = if (now.cleanup.provider == null) NextStepTarget.CLEANUP_PROVIDER else NextStepTarget.API_KEYS
        add(NextStep(NextStepKind.CLEANUP, "Finish AI cleanup", "Missing: $what. Cleanup is set to Always.", target))
    }
}

internal fun micRowSubtitle(granted: Boolean, blocked: Boolean): String = when {
    granted -> "Allowed"
    blocked -> "Blocked: tap to allow it in app info"
    else -> "Tap to allow"
}

internal fun serviceRowSubtitle(shown: ServiceShown): String = when (shown) {
    ServiceShown.ON -> "On"
    ServiceShown.STARTING -> "Starting…"
    ServiceShown.NOT_RUNNING ->
        "On, but not running. Turn it off and on again, then check \"Keep running\" so it doesn't happen again."
    ServiceShown.OFF -> "Tap to turn on in settings"
}

// The values of the main screen's rows.

internal fun speechSummary(now: SetupReading, selectedModel: String): String = when {
    !now.useLocal -> now.transcription.provider?.let { "In the cloud, ${it.label}" } ?: "In the cloud, no service picked"
    !now.hasLocalModel -> "On this phone, no model yet"
    else -> "On this phone, ${MODEL_CATALOG.firstOrNull { it.archive == selectedModel }?.name ?: selectedModel}"
}

internal fun cleanupSummary(mode: String, styleAndTone: String): String = when (mode) {
    Prefs.CLEANUP_NEVER -> "Off"
    Prefs.CLEANUP_ALWAYS -> "Always: $styleAndTone"
    // An unknown stored mode acts as Hold.
    else -> "When you hold the button: $styleAndTone"
}

internal fun recordingSummary(micGranted: Boolean, limitMinutes: Int): String = when {
    !micGranted -> "The microphone isn't allowed yet"
    limitMinutes == 0 -> "No time limit"
    else -> "Stops after $limitMinutes minutes"
}

internal fun appsSummary(apps: Set<String>): String = when (apps.size) {
    0 -> "Every app works the same"
    1 -> "1 app has settings of its own"
    else -> "${apps.size} apps have settings of their own"
}

/** The services with a key, and the custom server once it has an address. */
internal fun servicesSummary(prefs: SharedPreferences): String = CloudProvider.entries.filter {
    val pref = if (it == CloudProvider.CUSTOM) CUSTOM_BASE_URL_PREF else it.keyPref
    !prefs.getString(pref, null).isNullOrBlank()
}.joinToString(", ") { it.label }.ifEmpty { "None added" }

/** The archive to select, or null to leave `model_name` as it is. */
internal fun modelToSelect(
    selected: String, installed: List<String>, downloading: Set<String>, catalogOrder: List<String>,
): String? {
    if (selected in installed) return null
    // Installed soon: the download selects it when it is done.
    if (selected in catalogOrder && selected in downloading) return null
    return catalogOrder.firstOrNull { it in installed } ?: installed.firstOrNull()
}
