package io.github.oorgalorg.budgie

/**
 * Keyboard voice typing rules that the JVM tests can run. The voice screen has no hot bar and no
 * extra cleanup control. Hold cleanup and the hot bar are the same choice: a keyboard dictation
 * uses the saved style, tone, language, and cleanup defaults, plus hot bar memory when the editor
 * package name is known.
 */
internal fun keyboardCleansUp(mode: String): Boolean = mode != Prefs.CLEANUP_NEVER

/** The editor package name for Hot Bar, or null when the keyboard path does not know the app. */
internal fun keyboardEditorApp(packageName: String?): String? =
    packageName?.trim()?.takeIf { it.isNotEmpty() }

/** Open Budgie settings when the microphone or the local model is missing. */
internal fun keyboardNeedsSettings(
    micGranted: Boolean,
    useLocal: Boolean,
    hasLocalModel: Boolean,
): Boolean = !micGranted || (useLocal && !hasLocalModel)

/** After a finished insert, give the previous keyboard back. Retry stays on the voice screen. */
internal fun keyboardReturnsAfter(dictation: Dictation): Boolean = dictation is Dictation.Idle

/** A new start is allowed only when no dictation is under way, including a retry offer. */
internal fun dictationCanStart(dictation: Dictation): Boolean = dictation is Dictation.Idle

/** The model may unload only when no dictation still needs the native models. */
internal fun idleUnloadAllowed(dictation: Dictation): Boolean = !dictation.holdsNative

/** The voice screen takes insert and feedback only while no dictation is under way. */
internal fun keyboardHostTakesOver(dictation: Dictation): Boolean = dictation is Dictation.Idle

/** True when this path may start, stop, retry or discard the current dictation. */
internal fun pathControlsDictation(owner: DictationPath?, path: DictationPath, dictation: Dictation): Boolean =
    dictation is Dictation.Idle || owner == path

/** What the floating button shows and acts on: idle through a dictation of the voice screen. */
internal fun buttonState(owner: DictationPath?, dictation: Dictation): Dictation =
    if (pathControlsDictation(owner, DictationPath.FLOATING_BUTTON, dictation)) dictation else Dictation.Idle

/**
 * A kept recording is a failed decode: Retry records again.
 * Kept text is a failed cleanup or translation: Retry sends that text again.
 */
internal fun keyboardRetryListens(payload: RetryPayload): Boolean = payload is RetryPayload.Audio

/** Style and tone beside the voice-screen icon. Same names as the floating-button label. */
internal fun keyboardPickLabel(pick: PerchPick?): String? = Perch.label(pick, languageCode = null)

/** What a path does to its own dictation when it goes away: the voice screen dismissed, hidden or finished, the service ended. */
internal enum class PathStop { NONE, ABORT, STOP_WAITING, DISCARD, STOP_INSERT }

/**
 * A path stops only a dictation it started. Hide, finish, Close, Back, a keyboard switch and the
 * end of the accessibility service all use this rule. Each step ends in Idle; after
 * [PathStop.STOP_WAITING] the kept recording or text is discarded too.
 */
internal fun pathStop(owns: Boolean, dictation: Dictation): PathStop {
    if (!owns) return PathStop.NONE
    return when (dictation) {
        is Dictation.Recording -> PathStop.ABORT
        is Dictation.Transcribing -> PathStop.STOP_WAITING
        is Dictation.Retry -> PathStop.DISCARD
        is Dictation.Inserting -> PathStop.STOP_INSERT
        Dictation.Idle -> PathStop.NONE
    }
}
