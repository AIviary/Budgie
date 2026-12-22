package io.github.oorgalorg.budgie

// The dictation state, its sessions and the call of its current network step, behind one lock
// (docs/specs/09-service-and-final-check.md, "The dictation state and sessions").

/** What [DictationState.abandonTranscribing] took: the payload to keep for a retry, and the call to cancel. */
internal data class Abandoned(val payload: RetryPayload?, val call: Http.CallHandle?)

internal class DictationState {
    val current: Dictation get() = TODO("PR 9")
    val destroyed: Boolean get() = TODO("PR 9")
    val activeSession: Long get() = TODO("PR 9")

    fun advance(): Long = TODO("PR 9")

    fun isActive(sessionId: Long): Boolean = TODO("PR 9")

    fun setPending(sessionId: Long, payload: RetryPayload): Boolean = TODO("PR 9")

    /** The value written, or null when nothing was written. */
    fun enter(next: Dictation, sessionId: Long?): Dictation? = TODO("PR 9")

    fun attachCall(sessionId: Long, call: Http.CallHandle): Boolean = TODO("PR 9")

    fun abandonTranscribing(): Abandoned? = TODO("PR 9")

    fun destroy(): Http.CallHandle? = TODO("PR 9")
}

/** What the service does after [DictationState.enter] wrote [Dictation] values of each kind. */
internal data class TransitionEffects(val stopRecordingTimers: Boolean, val endNetworkStep: Boolean, val dictationEnded: Boolean)

internal fun transitionEffects(written: Dictation): TransitionEffects = TODO("PR 9")
