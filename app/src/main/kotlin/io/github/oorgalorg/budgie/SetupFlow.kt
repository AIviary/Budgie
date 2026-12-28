package io.github.oorgalorg.budgie

// The setup assistant's pure rules (docs/specs/07-main-screen-and-setup.md, D1 (b)): its steps and
// navigation, when it starts and where, the key drafts, the cleanup page and the last page's texts.
// No Android types at runtime (constants only); SetupFlowTest pins them.

/** The numbered steps first, then the two optional pages reached from [DONE]. */
internal enum class SetupStep {
    WELCOME, MICROPHONE, MODE, LOCAL_MODEL, CLOUD, PATHS, ACCESSIBILITY, KEYBOARD, DONE, CLEANUP, BACKGROUND,
}

/**
 * Which dictation paths setup walks through. The stored value is the pref. An unknown or absent
 * value is [FLOATING], so an older install keeps the accessibility service as the required path.
 */
internal enum class InputPaths(val stored: String) {
    FLOATING("floating"),
    KEYBOARD("keyboard"),
    BOTH("both");

    val needsFloating: Boolean get() = this != KEYBOARD
    val needsKeyboard: Boolean get() = this != FLOATING
}

internal fun parseInputPaths(stored: String?): InputPaths =
    InputPaths.entries.firstOrNull { it.stored == stored } ?: InputPaths.FLOATING

/** A saved or passed step name; unknown, empty or null gives [SetupStep.WELCOME]. */
internal fun parseSetupStep(name: String?): SetupStep =
    SetupStep.entries.firstOrNull { it.name == name } ?: SetupStep.WELCOME

/** The numbered sequence: the model step in local mode, the cloud step in cloud mode, then the picked paths. */
internal fun setupSteps(useLocal: Boolean, paths: InputPaths = InputPaths.FLOATING): List<SetupStep> = buildList {
    add(SetupStep.WELCOME)
    add(SetupStep.MICROPHONE)
    add(SetupStep.MODE)
    add(if (useLocal) SetupStep.LOCAL_MODEL else SetupStep.CLOUD)
    add(SetupStep.PATHS)
    if (paths.needsFloating) add(SetupStep.ACCESSIBILITY)
    if (paths.needsKeyboard) add(SetupStep.KEYBOARD)
    add(SetupStep.DONE)
}

/** [SetupStep.CLEANUP] and [SetupStep.BACKGROUND]. */
internal fun isOptionalStep(step: SetupStep): Boolean = step == SetupStep.CLEANUP || step == SetupStep.BACKGROUND

/**
 * The model and cloud steps follow the mode. A path step that the pick skipped moves to the
 * matching remaining path step, or to [SetupStep.PATHS] when neither path step is in the sequence.
 * Every other step is itself.
 */
internal fun resolveSetupStep(
    step: SetupStep, useLocal: Boolean, paths: InputPaths = InputPaths.FLOATING,
): SetupStep = when (step) {
    SetupStep.LOCAL_MODEL, SetupStep.CLOUD -> if (useLocal) SetupStep.LOCAL_MODEL else SetupStep.CLOUD
    SetupStep.ACCESSIBILITY -> when {
        paths.needsFloating -> SetupStep.ACCESSIBILITY
        paths.needsKeyboard -> SetupStep.KEYBOARD
        else -> SetupStep.PATHS
    }
    SetupStep.KEYBOARD -> when {
        paths.needsKeyboard -> SetupStep.KEYBOARD
        paths.needsFloating -> SetupStep.ACCESSIBILITY
        else -> SetupStep.PATHS
    }
    else -> step
}

/** Where [step] sits in the numbered sequence; -1 for an optional page. */
private fun sequenceIndex(step: SetupStep, useLocal: Boolean, paths: InputPaths): Int =
    setupSteps(useLocal, paths).indexOf(resolveSetupStep(step, useLocal, paths))

/** Null after the last step; an optional page leads to [SetupStep.DONE]. */
internal fun nextSetupStep(
    step: SetupStep, useLocal: Boolean, paths: InputPaths = InputPaths.FLOATING,
): SetupStep? =
    if (isOptionalStep(step)) SetupStep.DONE
    else setupSteps(useLocal, paths).getOrNull(sequenceIndex(step, useLocal, paths) + 1)

/** Null before the first step; an optional page leads to [SetupStep.DONE]. */
internal fun previousSetupStep(
    step: SetupStep, useLocal: Boolean, paths: InputPaths = InputPaths.FLOATING,
): SetupStep? =
    if (isOptionalStep(step)) SetupStep.DONE
    else setupSteps(useLocal, paths).getOrNull(sequenceIndex(step, useLocal, paths) - 1)

/** 1-based; null for an optional page. */
internal fun setupStepNumber(
    step: SetupStep, useLocal: Boolean, paths: InputPaths = InputPaths.FLOATING,
): Int? =
    if (isOptionalStep(step)) null else sequenceIndex(step, useLocal, paths) + 1

/** The pages with key fields: [SetupStep.CLOUD] and [SetupStep.CLEANUP]. */
internal fun securesWindow(step: SetupStep): Boolean = step == SetupStep.CLOUD || step == SetupStep.CLEANUP

/**
 * One read of the setup state, made by the screen: the entry rules, the resume step, the status
 * card and the next steps all look at it. [shown] is the service as displayed (switched on but
 * not running reads as starting for a moment); [vendorLabel] names the phone maker's settings.
 */
internal data class SetupReading(
    val micGranted: Boolean,
    val micBlocked: Boolean,
    val shown: ServiceShown,
    val useLocal: Boolean,
    val hasLocalModel: Boolean,
    val modelDownloading: Boolean,
    val transcription: CloudTarget,
    val cleanupMode: String,
    val cleanup: CloudTarget,
    val vendorLabel: String,
    val keyboardVoiceTypingOn: Boolean = false,
    val paths: InputPaths = InputPaths.FLOATING,
    val pathsPicked: Boolean = true,
) {
    val cleanupAlways: Boolean get() = cleanupMode == Prefs.CLEANUP_ALWAYS
}

/**
 * A dictation path is ready, and the mode's transcription is in place. The floating button is
 * ready when the service is switched on. Keyboard voice typing is ready when Android lists it.
 * An unset pick still needs the floating button.
 */
internal fun isConfigured(now: SetupReading): Boolean {
    val paths = if (now.pathsPicked) now.paths else InputPaths.FLOATING
    // Switched on is enough: the service may connect a moment after the screen starts.
    val floatingReady = !paths.needsFloating || now.shown != ServiceShown.OFF
    val keyboardReady = !paths.needsKeyboard || now.keyboardVoiceTypingOn
    val transcribes = if (now.useLocal) now.hasLocalModel else now.transcription.isConfigured
    return floatingReady && keyboardReady && transcribes
}

/** The first step whose work isn't done, for a first run started again. */
internal fun resumeSetupStep(now: SetupReading): SetupStep = when {
    !now.micGranted -> SetupStep.MICROPHONE
    // A download that is running finishes by itself; the model step has nothing left to do.
    now.useLocal && !now.hasLocalModel && !now.modelDownloading -> SetupStep.LOCAL_MODEL
    !now.useLocal && !now.transcription.isConfigured -> SetupStep.CLOUD
    !now.pathsPicked -> SetupStep.PATHS
    now.paths.needsFloating && now.shown != ServiceShown.ON -> SetupStep.ACCESSIBILITY
    now.paths.needsKeyboard && !now.keyboardVoiceTypingOn -> SetupStep.KEYBOARD
    else -> SetupStep.DONE
}

/** How the main screen was entered. */
internal enum class EntryKind { FRESH, FROM_HISTORY, RECREATED, NEW_INTENT }

/**
 * The kind of a creation; `onNewIntent` is always [EntryKind.NEW_INTENT]. A tap on the download
 * notification ([action] `ACTION_OPEN_FROM_DOWNLOAD`) that creates the screen counts as a new
 * intent too: it returns to an app in use, so a first run resumes where it stopped instead of
 * starting over.
 */
internal fun entryKind(hasSavedState: Boolean, flags: Int, action: String?): EntryKind = when {
    hasSavedState -> EntryKind.RECREATED
    // Checked before the action: a relaunch from recents repeats the first intent's action.
    flags and LAUNCHED_FROM_HISTORY != 0 -> EntryKind.FROM_HISTORY
    action == DownloadService.ACTION_OPEN_FROM_DOWNLOAD -> EntryKind.NEW_INTENT
    else -> EntryKind.FRESH
}

/** `Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY`; a constant, so this file stays free of Android types. */
private const val LAUNCHED_FROM_HISTORY = android.content.Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY

/** What the main screen does on an entry, in order. */
internal sealed interface EntryAction {
    data object MarkSetupDone : EntryAction

    data class StartAssistant(val step: SetupStep) : EntryAction

    data object OpenDisclosure : EntryAction

    data object AskMicrophone : EntryAction
}

/** The entry rules; [disclosureAsked] is the update notice's extra. */
internal fun entryActions(kind: EntryKind, setupDone: Boolean, now: SetupReading, disclosureAsked: Boolean): List<EntryAction> {
    if (kind == EntryKind.RECREATED) return emptyList()
    // A relaunch from recents carries the old intent's extras: the notice was handled back then.
    val notice = disclosureAsked && kind != EntryKind.FROM_HISTORY
    val actions = mutableListOf<EntryAction>()
    if (!setupDone) {
        if (!isConfigured(now)) {
            val start = when {
                notice && now.paths.needsFloating -> SetupStep.ACCESSIBILITY
                notice -> resumeSetupStep(now)
                kind == EntryKind.NEW_INTENT -> resumeSetupStep(now)
                else -> SetupStep.WELCOME
            }
            // The assistant asks for the microphone in its own step.
            return listOf(EntryAction.StartAssistant(start))
        }
        // Installed before the assistant existed, or set up by hand: nothing to walk through.
        actions += EntryAction.MarkSetupDone
    }
    when {
        notice -> actions += EntryAction.OpenDisclosure
        kind != EntryKind.NEW_INTENT && !now.micGranted -> actions += EntryAction.AskMicrophone
    }
    return actions
}

/**
 * Typed keys and the typed custom address, per provider, in memory only for as long as the
 * assistant lives. Never written to saved state or prefs.
 */
internal class KeyDrafts {
    private val typedKeys = HashMap<CloudProvider, String>()
    private var typedAddress: String? = null

    /** A null [key] or [address] is a field that isn't on the page: its draft stays. */
    fun capture(provider: CloudProvider?, key: String?, address: String?) {
        // Typed before any provider was picked: there is nowhere for it to go.
        if (provider == null) return
        if (key != null) typedKeys[provider] = key
        if (address != null && provider == CloudProvider.CUSTOM) typedAddress = address
    }

    /** "" when there is none. */
    fun key(provider: CloudProvider?): String = provider?.let { typedKeys[it] }.orEmpty()

    /** The custom server address draft; null when there is none. */
    fun address(): String? = typedAddress

    /** After a save stored what was typed for [provider]. */
    fun clear(provider: CloudProvider?) {
        if (provider == null) return
        typedKeys.remove(provider)
        // The custom address is saved together with the custom key.
        if (provider == CloudProvider.CUSTOM) typedAddress = null
    }

    /**
     * A page with key fields for [provider] is left or rebuilt: what they hold becomes the drafts,
     * unless a save [stored] it since the page was built. The fields still show the stored key
     * then; as a draft it would be joined to the next paste, and it would count as typed, so a new
     * custom address would skip the key question.
     */
    fun leavePage(provider: CloudProvider?, key: String?, address: String?, stored: Boolean) {
        if (stored) clear(provider) else capture(provider, key, address)
    }
}

/** The cleanup provider the page shows as checked; it writes nothing (Done writes it, see [writesProposal]). */
internal fun proposedCleanupProvider(
    stored: CloudProvider?, prefSet: Boolean, useLocal: Boolean, transcription: CloudProvider?,
): CloudProvider? = when {
    prefSet -> stored
    // Online users most likely want one key for both.
    !useLocal && transcription != null && transcription in CloudTask.POST_PROCESSING.providers -> transcription
    else -> CloudTask.POST_PROCESSING.defaultProvider
}

/** Done writes the proposal: the pref unset, the mode not Never, and the proposal not the default. */
internal fun writesProposal(prefSet: Boolean, mode: String, proposal: CloudProvider?): Boolean =
    !prefSet && mode != Prefs.CLEANUP_NEVER && proposal != null && proposal != CloudTask.POST_PROCESSING.defaultProvider

/**
 * The provider Done on the cleanup page writes, or null for none: the one picked on the page, else
 * the proposal when [writesProposal] says so. Never with mode Never, which shows no provider.
 */
internal fun cleanupProviderOnDone(mode: String, picked: CloudProvider?, prefSet: Boolean, proposal: CloudProvider?): CloudProvider? =
    if (mode == Prefs.CLEANUP_NEVER) null else picked ?: proposal.takeIf { writesProposal(prefSet, mode, it) }

/** How the assistant's save of a provider and key ended. */
internal enum class CloudSave {
    /** Stored, and the provider is ready. */
    SAVED,

    /** Stored, but something is still missing (`CloudTarget.missingSetup` says what). */
    INCOMPLETE,

    /** Nothing stored: a refused address, or the custom key question is open. */
    REFUSED,
}

internal enum class CleanupNext { PROCEED, STAY, PROCEED_WITH_NOTE }

/** The cleanup page's Next, after `saveCloud` ([saved] is null when nothing was saved). */
internal fun cleanupNext(mode: String, saved: CloudSave?): CleanupNext = when (mode) {
    Prefs.CLEANUP_NEVER -> CleanupNext.PROCEED
    // Every dictation needs the provider: no way past it without one.
    Prefs.CLEANUP_ALWAYS -> if (saved == CloudSave.SAVED) CleanupNext.PROCEED else CleanupNext.STAY
    // Hold, and modes this version doesn't know: a held dictation without a key is just inserted raw.
    else -> when (saved) {
        CloudSave.SAVED -> CleanupNext.PROCEED
        CloudSave.REFUSED -> CleanupNext.STAY
        CloudSave.INCOMPLETE, null -> CleanupNext.PROCEED_WITH_NOTE
    }
}

/** A stored cleanup mode as the screens show it: one this version doesn't know acts as Hold. */
internal fun knownCleanupMode(mode: String): String =
    if (Prefs.CLEANUP_CHOICES.any { it.first == mode }) mode else Prefs.CLEANUP_HOLD

/** "All set", or "Almost done" while [toDo] isn't empty. */
internal fun doneTitle(toDo: List<String>): String = if (toDo.isEmpty()) "All set" else "Almost done"

/** The last page's text; [toDo] holds the titles of the main screen's next steps. */
internal fun donePageText(
    mode: String, cleanupReady: Boolean, toDo: List<String>, paths: InputPaths = InputPaths.FLOATING,
): String {
    val howTo = when (paths) {
        InputPaths.FLOATING ->
            "Open any app and tap into a text field. The Budgie button appears next to the keyboard. " +
                "Tap it, speak, and tap again to stop."
        InputPaths.KEYBOARD ->
            "Open any app and tap into a text field. Tap the keyboard microphone key. " +
                "Close the voice screen to give the previous keyboard back."
        InputPaths.BOTH ->
            "Open any app and tap into a text field. Use the floating button, or tap the keyboard microphone key."
    }
    val unready = " AI cleanup isn't set up yet, so dictations are inserted as recognized until you set it up below."
    val cleanup = Prefs.cleanupHint(mode) + if (mode != Prefs.CLEANUP_NEVER && !cleanupReady) unready else ""
    val retry = "Orange button: something went wrong. Tap it to retry, or tap the ✕ next to it to discard."
    val closing = if (toDo.isEmpty()) "You can run this assistant again from the settings."
        else "Still to do:" + toDo.joinToString("") { "\n• $it" }
    val parts = mutableListOf(howTo, cleanup)
    if (paths.needsFloating) parts += retry
    parts += closing
    return parts.joinToString("\n\n")
}

/** The subtitle of the last page's "AI cleanup" row. */
internal fun cleanupSummary(mode: String, providerLabel: String?, configured: Boolean): String {
    if (mode == Prefs.CLEANUP_NEVER) return "Never"
    val shown = knownCleanupMode(mode)
    val modeLabel = Prefs.CLEANUP_CHOICES.first { it.first == shown }.second
    val where = if (configured && providerLabel != null) providerLabel else "not set up yet"
    return "$modeLabel · $where"
}

/** The subtitle of the last page's "Keep running" row. */
internal fun keepRunningSummary(vendorLabel: String, makerHasOwnSettings: Boolean): String =
    if (makerHasOwnSettings) "Recommended for $vendorLabel" else "Battery settings for this phone"

/**
 * The restricted-settings row: Android 13+ only, only while the service isn't running, and never
 * in a Play build, since Android doesn't restrict apps installed from Play.
 */
internal fun showsRestrictedSettings(sdkInt: Int, shown: ServiceShown, play: Boolean): Boolean =
    !play && sdkInt >= 33 && (shown == ServiceShown.OFF || shown == ServiceShown.NOT_RUNNING)

internal fun turnOnTitle(restrictedShown: Boolean): String = (if (restrictedShown) "2. " else "") + "Turn on Budgie"

/** The accessibility step's "Turn on Budgie" subtitle; "on but not running" gets its own advice. */
internal fun assistantServiceSubtitle(shown: ServiceShown): String = when (shown) {
    ServiceShown.ON -> "On"
    ServiceShown.STARTING -> "Starting…"
    ServiceShown.NOT_RUNNING -> "On, but not running. Turn it off and on again in the accessibility settings."
    ServiceShown.OFF -> "Opens the accessibility settings: find \"Budgie\" under installed apps and turn it on"
}

/**
 * The model the assistant marks "(recommended)": the small English model on a phone set to
 * English, else the multilingual Parakeet. A test checks that the catalog has both names.
 */
internal fun recommendedModelName(language: String): String =
    if (language == "en") "Parakeet 110M" else "Parakeet 0.6B"

/** The sizes of the smallest and the largest model the assistant offers, as "min–max" in MB. */
internal fun downloadSizeRangeMb(): String {
    val sizes = MODEL_CATALOG.filter { !it.legacy }.map { it.sizeMb }
    return "${sizes.min()}–${sizes.max()}"
}

/** Whether a cloud page's save changes a pref: only then is the page rebuilt, which takes the focus and the keyboard. */
internal fun cloudSaveWrites(typedKey: String, removeKey: Boolean, typedAddress: String?, storedAddress: String): Boolean =
    typedKey.isNotEmpty() || removeKey || (typedAddress != null && typedAddress != storedAddress)
