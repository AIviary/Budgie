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

internal data class StatusCard(val title: UiText, val line: UiText, val tone: StatusTone)

/** Ready line of the status card, by the setup pick. */
internal fun readyLine(paths: InputPaths): UiText = when (paths) {
    InputPaths.FLOATING -> UiText(R.string.tap_the_budgie_button_in)
    InputPaths.KEYBOARD -> UiText(R.string.tap_the_keyboard_microphone_key)
    InputPaths.BOTH -> UiText(R.string.use_the_floating_button_or)
}

/**
 * [missing] is `missingSetup(...)`, with cleanup counted only in Always.
 * When the pick does not need the floating button, [shown] is ignored for Starting and Not running.
 */
internal fun statusCard(
    missing: List<UiText>, shown: ServiceShown, paths: InputPaths = InputPaths.FLOATING,
): StatusCard {
    val cardShown = if (paths.needsFloating) shown else ServiceShown.OFF
    val line = setupStatusLine(missing, lineState(cardShown))
    return when {
        line != null && missing.isNotEmpty() -> StatusCard(UiText(R.string.setup_needed), line, StatusTone.ATTENTION)
        line != null -> StatusCard(UiText(R.string.not_running), line, StatusTone.ATTENTION)
        cardShown == ServiceShown.STARTING -> StatusCard(UiText(R.string.starting_title), UiText(R.string.budgie_is_starting_this_takes), StatusTone.NEUTRAL)
        else -> StatusCard(UiText(R.string.ready), readyLine(paths), StatusTone.READY)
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

internal data class NextStep(val kind: NextStepKind, val title: UiText, val subtitle: UiText, val target: NextStepTarget)

/** One row per thing to do, in the order of `missingSetup`; empty when nothing is left. */
internal fun nextSteps(now: SetupReading): List<NextStep> = buildList {
    if (!now.micGranted) {
        add(NextStep(NextStepKind.MICROPHONE, UiText(R.string.allow_the_microphone), micRowSubtitle(false, now.micBlocked), NextStepTarget.MIC_ROW))
    }
    // The service's place in missingSetup's order; STARTING adds nothing.
    if (now.paths.needsFloating) when (now.shown) {
        ServiceShown.OFF -> add(NextStep(
            NextStepKind.TURN_ON, UiText(R.string.turn_on_the_floating_button),
            UiText(R.string.in_the_accessibility_settings_budgie), NextStepTarget.DISCLOSURE,
        ))
        ServiceShown.NOT_RUNNING -> {
            add(NextStep(
                NextStepKind.RESTART, UiText(R.string.turn_budgie_off_and_on),
                UiText(R.string.android_stopped_the_service_opens), NextStepTarget.DISCLOSURE,
            ))
            add(NextStep(
                NextStepKind.KEEP_RUNNING, UiText(R.string.keep_budgie_running),
                UiText(R.string.so_android_doesnt_stop_it, now.vendorLabel), NextStepTarget.BACKGROUND_SCREEN,
            ))
        }
        ServiceShown.STARTING, ServiceShown.ON -> Unit
    }
    if (now.paths.needsKeyboard && !now.keyboardVoiceTypingOn) add(NextStep(
        NextStepKind.TURN_ON_KEYBOARD, UiText(R.string.turn_on_keyboard_voice_typing),
        UiText(R.string.in_android_keyboard_settings_budgie), NextStepTarget.KEYBOARD_SETTINGS,
    ))
    if (now.useLocal) {
        if (!now.hasLocalModel) add(
            if (now.modelDownloading) NextStep(
                NextStepKind.MODEL, UiText(R.string.wait_for_the_model_download),
                UiText(R.string.a_download_is_running_see), NextStepTarget.MODEL_LIST,
            ) else NextStep(NextStepKind.MODEL, UiText(R.string.download_a_model), UiText(R.string.pick_one_under_speech_to), NextStepTarget.MODEL_LIST)
        )
    } else {
        now.transcription.missingSetup?.let { what ->
            val target = if (now.transcription.provider == null) NextStepTarget.TRANSCRIPTION_PROVIDER else NextStepTarget.API_KEYS
            add(NextStep(NextStepKind.TRANSCRIPTION, UiText(R.string.finish_cloud_transcription), UiText(R.string.missing_list, listOf(what).joined(", ")), target))
        }
    }
    // In Hold a missing cleanup key only leaves held dictations raw: not a step.
    if (now.cleanupAlways) now.cleanup.missingSetup?.let { what ->
        val target = if (now.cleanup.provider == null) NextStepTarget.CLEANUP_PROVIDER else NextStepTarget.API_KEYS
        add(NextStep(NextStepKind.CLEANUP, UiText(R.string.finish_ai_cleanup), UiText(R.string.missing_cleanup_is_set_to, what), target))
    }
}

internal fun micRowSubtitle(granted: Boolean, blocked: Boolean): UiText = when {
    granted -> UiText(R.string.allowed)
    blocked -> UiText(R.string.blocked_tap_to_allow_it)
    else -> UiText(R.string.tap_to_allow)
}

internal fun serviceRowSubtitle(shown: ServiceShown): UiText = when (shown) {
    ServiceShown.ON -> UiText(R.string.on)
    ServiceShown.STARTING -> UiText(R.string.starting_ellipsis)
    ServiceShown.NOT_RUNNING ->
        UiText(R.string.on_but_not_running_turn)
    ServiceShown.OFF -> UiText(R.string.tap_to_turn_on_in)
}

// The values of the main screen's rows.

internal fun speechSummary(now: SetupReading, selectedModel: String): UiText = when {
    !now.useLocal -> now.transcription.provider?.let { UiText(R.string.in_the_cloud_with, it.label) } ?: UiText(R.string.in_the_cloud_no_service)
    !now.hasLocalModel -> UiText(R.string.on_this_phone_no_model)
    else -> UiText(R.string.on_this_phone_with, MODEL_CATALOG.firstOrNull { it.archive == selectedModel }?.name ?: selectedModel)
}

internal fun cleanupSummary(mode: String, styleAndTone: UiText): UiText = when (mode) {
    Prefs.CLEANUP_NEVER -> UiText(R.string.off)
    Prefs.CLEANUP_ALWAYS -> UiText(R.string.always_with, styleAndTone)
    // An unknown stored mode acts as Hold.
    else -> UiText(R.string.when_you_hold_the_button, styleAndTone)
}

internal fun recordingSummary(micGranted: Boolean, limitMinutes: Int): UiText = when {
    !micGranted -> UiText(R.string.the_microphone_isnt_allowed_yet)
    limitMinutes == 0 -> UiText(R.string.no_time_limit)
    else -> UiText.Plural(R.plurals.stops_after_minutes, limitMinutes)
}

internal fun appsSummary(apps: Set<String>): UiText =
    if (apps.isEmpty()) UiText(R.string.every_app_works_the_same) else UiText.Plural(R.plurals.apps_with_settings, apps.size)

/** The services with a key, and the custom server once it has an address. */
internal fun servicesSummary(prefs: SharedPreferences): UiText = CloudProvider.entries.filter {
    val pref = if (it == CloudProvider.CUSTOM) CUSTOM_BASE_URL_PREF else it.keyPref
    !prefs.getString(pref, null).isNullOrBlank()
}.ifEmpty { return UiText(R.string.none_added) }.map { UiText.Raw(it.label) }.joined(", ")

/** The archive to select, or null to leave `model_name` as it is. */
internal fun modelToSelect(
    selected: String, installed: List<String>, downloading: Set<String>, catalogOrder: List<String>,
): String? {
    if (selected in installed) return null
    // Installed soon: the download selects it when it is done.
    if (selected in catalogOrder && selected in downloading) return null
    return catalogOrder.firstOrNull { it in installed } ?: installed.firstOrNull()
}
