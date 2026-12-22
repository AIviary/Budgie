package io.github.oorgalorg.budgie

// The setup assistant's pure rules (docs/specs/07-main-screen-and-setup.md, D1 (b)): its steps and
// navigation, when it starts and where, the key drafts, the cleanup page and the last page's texts.
// No Android types; SetupFlowTest pins them. The bodies are PR 7's to write.

/** The numbered steps first, then the two optional pages reached from [DONE]. */
internal enum class SetupStep { WELCOME, MICROPHONE, MODE, LOCAL_MODEL, CLOUD, ACCESSIBILITY, DONE, CLEANUP, BACKGROUND }

/** A saved or passed step name; unknown, empty or null gives [SetupStep.WELCOME]. */
internal fun parseSetupStep(name: String?): SetupStep = TODO("PR 7")

/** The numbered sequence: the model step in local mode, the cloud step in cloud mode. */
internal fun setupSteps(useLocal: Boolean): List<SetupStep> = TODO("PR 7")

/** [SetupStep.CLEANUP] and [SetupStep.BACKGROUND]. */
internal fun isOptionalStep(step: SetupStep): Boolean = TODO("PR 7")

/** The model and cloud steps follow the mode; every other step is itself. */
internal fun resolveSetupStep(step: SetupStep, useLocal: Boolean): SetupStep = TODO("PR 7")

/** Null after the last step; an optional page leads to [SetupStep.DONE]. */
internal fun nextSetupStep(step: SetupStep, useLocal: Boolean): SetupStep? = TODO("PR 7")

/** Null before the first step; an optional page leads to [SetupStep.DONE]. */
internal fun previousSetupStep(step: SetupStep, useLocal: Boolean): SetupStep? = TODO("PR 7")

/** 1-based; null for an optional page. */
internal fun setupStepNumber(step: SetupStep, useLocal: Boolean): Int? = TODO("PR 7")

/** The pages with key fields: [SetupStep.CLOUD] and [SetupStep.CLEANUP]. */
internal fun securesWindow(step: SetupStep): Boolean = TODO("PR 7")

/** What the entry rules and the resume step look at, read once by the screen. */
internal data class SetupFacts(
    val micGranted: Boolean,
    val service: AccessibilityState,
    val useLocal: Boolean,
    val hasLocalModel: Boolean,
    val modelDownloading: Boolean,
    val transcriptionConfigured: Boolean,
)

/** The service switched on, and the mode's transcription in place (an installed model, or the cloud target). */
internal fun isConfigured(facts: SetupFacts): Boolean = TODO("PR 7")

/** The first step whose work isn't done, for a first run started again. */
internal fun resumeSetupStep(facts: SetupFacts): SetupStep = TODO("PR 7")

/** How the main screen was entered. */
internal enum class EntryKind { FRESH, FROM_HISTORY, RECREATED, NEW_INTENT }

/** What the main screen does on an entry, in order. */
internal sealed interface EntryAction {
    data object MarkSetupDone : EntryAction

    data class StartAssistant(val step: SetupStep) : EntryAction

    data object OpenDisclosure : EntryAction

    data object AskMicrophone : EntryAction
}

/** The entry rules; [disclosureAsked] is the update notice's extra. */
internal fun entryActions(kind: EntryKind, setupDone: Boolean, facts: SetupFacts, disclosureAsked: Boolean): List<EntryAction> =
    TODO("PR 7")

/**
 * Typed keys and the typed custom address, per provider, in memory only for as long as the
 * assistant lives. Never written to saved state or prefs.
 */
internal class KeyDrafts {
    /** A null [key] or [address] is a field that isn't on the page: its draft stays. */
    fun capture(provider: CloudProvider?, key: String?, address: String?): Unit = TODO("PR 7")

    /** "" when there is none. */
    fun key(provider: CloudProvider?): String = TODO("PR 7")

    /** The custom server address draft; null when there is none. */
    fun address(): String? = TODO("PR 7")

    /** After a save stored what was typed for [provider]. */
    fun clear(provider: CloudProvider?): Unit = TODO("PR 7")
}

/** The cleanup provider the page shows as checked; it writes nothing (§6.1). */
internal fun proposedCleanupProvider(
    stored: CloudProvider?, prefSet: Boolean, useLocal: Boolean, transcription: CloudProvider?,
): CloudProvider? = TODO("PR 7")

/** Done writes the proposal: the pref unset, the mode not Never, and the proposal not the default. */
internal fun writesProposal(prefSet: Boolean, mode: String, proposal: CloudProvider?): Boolean = TODO("PR 7")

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
internal fun cleanupNext(mode: String, saved: CloudSave?): CleanupNext = TODO("PR 7")

/** "All set", or "Almost done" while [toDo] isn't empty. */
internal fun doneTitle(toDo: List<String>): String = TODO("PR 7")

/** The last page's text; [toDo] holds the titles of the main screen's next steps. */
internal fun donePageText(mode: String, cleanupReady: Boolean, toDo: List<String>): String = TODO("PR 7")

/** The subtitle of the last page's "AI cleanup" row. */
internal fun cleanupSummary(mode: String, providerLabel: String?, configured: Boolean): String = TODO("PR 7")

/** The subtitle of the last page's "Keep running" row. */
internal fun keepRunningSummary(vendorLabel: String, makerHasOwnSettings: Boolean): String = TODO("PR 7")

/** The restricted-settings row: Android 13+ only, and only while the service isn't running. */
internal fun showsRestrictedSettings(sdkInt: Int, shown: ServiceShown): Boolean = TODO("PR 7")

internal fun turnOnTitle(restrictedShown: Boolean): String = TODO("PR 7")

/** The accessibility step's "Turn on Budgie" subtitle (§6.5). */
internal fun assistantServiceSubtitle(shown: ServiceShown): String = TODO("PR 7")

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
