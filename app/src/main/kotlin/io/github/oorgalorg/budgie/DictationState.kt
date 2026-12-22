package io.github.oorgalorg.budgie

import android.util.Log

// The dictation state, its sessions and the call of its current network step, behind one lock
// (docs/specs/09-service-and-final-check.md, "The dictation state and sessions").

/** What [DictationState.abandonTranscribing] took: the payload to keep for a retry, and the call to cancel. */
internal data class Abandoned(val payload: RetryPayload?, val call: Http.CallHandle?)

/**
 * Every write happens under [lock], a leaf: nothing is called out while it is held (no cancel,
 * no callback, no log). Reads of [current], [destroyed] and [activeSession] are volatile and free.
 */
internal class DictationState {
    private val lock = Any()

    @Volatile private var dictation: Dictation = Dictation.Idle
    @Volatile private var ended = false
    /** Written under [lock] only. */
    @Volatile private var active = 0L
    /** The current network step's call; guarded by [lock]. */
    private var call: Http.CallHandle? = null
    /** The session whose dictation last ended (Idle or Retry); guarded by [lock]. */
    private var endedSession = -1L

    val current: Dictation get() = dictation
    val destroyed: Boolean get() = ended
    /** 0 until the first [advance]. */
    val activeSession: Long get() = active

    /** The next session; every older ID is stale from now on. */
    fun advance(): Long = synchronized(lock) { nextSessionLocked() }

    fun isActive(sessionId: Long): Boolean = !ended && sessionId == active

    /**
     * Stores [payload] for a retry, only in this session's Transcribing: a callback that lost the
     * race against a newer dictation can't overwrite that one's payload.
     */
    fun setPending(sessionId: Long, payload: RetryPayload): Boolean = synchronized(lock) {
        val now = dictation
        if (!isActive(sessionId) || now !is Dictation.Transcribing || now.sessionId != sessionId) return false
        dictation = now.copy(payload = payload)
        true
    }

    /**
     * Writes [next] if it is a real transition for this session ([sessionId] null skips that
     * check), keeping a payload a worker stored after [next] was built. Returns what was written.
     * Beyond [canEnter] (review round 1): a session whose dictation ended can't write again (a
     * second ending would turn its Retry into Idle and lose the payload), and Inserting is never
     * entered twice (a second insert of the same text).
     */
    fun enter(next: Dictation, sessionId: Long?): Dictation? {
        var refusedFrom: Dictation? = null
        val written = synchronized(lock) {
            if (ended) return null
            // A late callback, or a second ending of a finished session: silently dropped.
            if (sessionId != null && (sessionId != active || sessionId == endedSession)) return null
            val before = dictation
            val kept = keepPayload(before, next)
            val again = before is Dictation.Inserting && next is Dictation.Inserting
            if (again || !before.canEnter(next) || !before.canEnter(kept)) {
                refusedFrom = before
                null
            } else {
                dictation = kept
                // The step is over; whoever ran it lets its call finish or fail by itself.
                if (kept !is Dictation.Transcribing) call = null
                // Only a new session (a recording, a retry, a discard) moves on from here.
                if (kept is Dictation.Idle || kept is Dictation.Retry) endedSession = active
                kept
            }
        }
        refusedFrom?.let { Log.w(TAG, "Ignored dictation ${it.kind} -> ${next.kind}") }
        return written
    }

    /** The call of this session's network step, replacing an earlier step's; false for a stale session. */
    fun attachCall(sessionId: Long, call: Http.CallHandle): Boolean = synchronized(lock) {
        if (!isActive(sessionId)) return false
        this.call = call
        true
    }

    /**
     * Stops waiting for the current transcription: advances the session and takes the payload and
     * the call in one hold, so a payload stored just before is never lost. Leaves [current] (and
     * the call) for the caller to deal with after the lock.
     */
    fun abandonTranscribing(): Abandoned? = synchronized(lock) {
        val now = dictation as? Dictation.Transcribing
        if (ended || now == null) return null
        nextSessionLocked()
        val taken = call
        call = null
        Abandoned(now.payload, taken)
    }

    /** Ends everything (review §8.7: Idle is written under the lock); the caller cancels the returned call. */
    fun destroy(): Http.CallHandle? = synchronized(lock) {
        ended = true
        nextSessionLocked()
        dictation = Dictation.Idle
        val taken = call
        call = null
        taken
    }

    private fun nextSessionLocked(): Long {
        val next = active + 1
        active = next
        return next
    }

    private companion object {
        const val TAG = "Budgie"
    }
}

/** A fixed name per kind: class names don't survive R8, and a payload must never reach the log. */
internal val Dictation.kind: String
    get() = when (this) {
        Dictation.Idle -> "Idle"
        is Dictation.Recording -> "Recording"
        is Dictation.Transcribing -> if (isPolishing) "Transcribing (polishing)" else "Transcribing"
        is Dictation.Inserting -> "Inserting"
        is Dictation.Retry -> "Retry"
    }

/** What the service does after [DictationState.enter] wrote [Dictation] values of each kind. */
internal data class TransitionEffects(val stopRecordingTimers: Boolean, val endNetworkStep: Boolean, val dictationEnded: Boolean)

internal fun transitionEffects(written: Dictation): TransitionEffects = TransitionEffects(
    stopRecordingTimers = written !is Dictation.Recording,
    // A polishing copy is still the same network step's dictation.
    endNetworkStep = written !is Dictation.Transcribing,
    dictationEnded = written is Dictation.Idle || written is Dictation.Retry,
)
