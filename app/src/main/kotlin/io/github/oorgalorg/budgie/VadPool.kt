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
    /** A load failed: none is tried again until [retryLoad] (each try can take a while). */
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
            val fresh = loadOne() ?: return null
            if (kept == null) {
                kept = fresh
                keptInUse = true
            } else {
                freeWhenBack += fresh
            }
            return fresh
        }
    }

    fun giveBack(detector: VoiceDetector) {
        synchronized(lock) {
            if (detector === kept) {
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

    private fun loadOne(): VoiceDetector? {
        val detector = try {
            load()
        } catch (t: Throwable) {
            Log.e(TAG, "Loading the VAD failed", t)
            null
        }
        if (detector == null) loadFailed.set(true)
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
