package io.github.oorgalorg.budgie

import android.util.Log
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The one voice detector kept between dictations, shared by the live path and trimming
 * (docs/specs/03-live-transcription.md, "The voice detector and the pool"). A checkout while it
 * is in use gets a temporary one, so a native object is never used by two threads.
 *
 * The lock may be held during a load, so only background threads call [checkout], [giveBack],
 * [release] and [close]; [loaded] and [retryLoad] take no lock and are safe on the main thread.
 */
internal class VadPool(private val load: () -> VoiceDetector?) {
    private val lock = Any()
    @Volatile private var kept: VoiceDetector? = null
    private var keptInUse = false
    /** Checked-out detectors to free when they come back: temporaries, and a kept one released meanwhile. */
    private val freeWhenBack = ArrayList<VoiceDetector>()
    @Volatile private var closed = false
    /** A load failed: none is tried again until [retryLoad] or [release] (each try can take a while). */
    private val loadFailed = AtomicBoolean(false)

    val loaded: Boolean get() = kept != null

    fun checkout(): VoiceDetector? {
        synchronized(lock) {
            if (closed || loadFailed.get()) return null
            val current = kept
            if (current != null && !keptInUse) {
                try {
                    current.reset()
                    keptInUse = true
                    return current
                } catch (t: Throwable) {
                    Log.w(TAG, "Resetting the VAD failed; loading a new one", t)
                    kept = null
                    free(current)
                }
            }
            // Only a failed load of the kept detector is remembered: a temporary one that fails
            // (memory is short while two are in use) says nothing about the next dictation.
            val forKeeping = kept == null
            val fresh = loadOne(rememberFailure = forKeeping) ?: return null
            if (forKeeping) {
                kept = fresh
                keptInUse = true
            } else {
                freeWhenBack += fresh
            }
            return fresh
        }
    }

    /**
     * Callers give back exactly once per checkout: a second give-back after someone else checked
     * the kept detector out again can't be told apart from theirs.
     */
    fun giveBack(detector: VoiceDetector) {
        synchronized(lock) {
            if (detector === kept) {
                if (!keptInUse) return // not checked out: a second give-back
                keptInUse = false
                return
            }
            val index = freeWhenBack.indexOfFirst { it === detector }
            if (index < 0) return // given back twice, or not ours
            freeWhenBack.removeAt(index)
            free(detector)
        }
    }

    /** Frees the kept detector now, or when it comes back. The next checkout loads a new one. */
    fun release() {
        // A load that failed while memory was short gets another try after the release.
        retryLoad()
        synchronized(lock) { releaseKept() }
    }

    /** Like [release], and every later checkout returns null. */
    fun close() {
        synchronized(lock) {
            closed = true
            releaseKept()
        }
    }

    fun retryLoad() {
        loadFailed.set(false)
    }

    private fun releaseKept() {
        val current = kept ?: return
        kept = null
        if (keptInUse) {
            keptInUse = false
            freeWhenBack += current
        } else {
            free(current)
        }
    }

    private fun loadOne(rememberFailure: Boolean): VoiceDetector? {
        val detector = try {
            load()
        } catch (t: Throwable) {
            Log.e(TAG, "Loading the VAD failed", t)
            null
        }
        if (detector == null && rememberFailure) loadFailed.set(true)
        return detector
    }

    private fun free(detector: VoiceDetector) {
        try {
            detector.release()
        } catch (t: Throwable) {
            Log.w(TAG, "Releasing a VAD failed", t)
        }
    }

    private companion object {
        const val TAG = "Budgie"
    }
}
