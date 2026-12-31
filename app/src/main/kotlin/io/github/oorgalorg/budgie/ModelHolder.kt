package io.github.oorgalorg.budgie

import android.util.Log
import java.util.concurrent.atomic.AtomicInteger

// The one loaded local model: its load, the failed-load memory and its release, plus the rules
// for releasing the native models (docs/specs/09-service-and-final-check.md, "The local model").

/** What [ModelHolder] needs from the service (Android side); a fake in the JVM tests. */
internal interface LocalModelSource<M : Any> {
    fun useLocal(): Boolean

    /** PR 6's key for the current settings; null when no model is installed. */
    fun wantedKey(): ModelLoadKey?

    /** May throw; pins and unpins the model thread itself. */
    fun load(key: ModelLoadKey): M?

    fun release(model: M)

    /** Its load depends on the language setting. */
    fun usesLanguage(model: M): Boolean

    /** The service: `CpuPin.clear()`. */
    fun afterUnload()
}

/**
 * Loads, unloads and decodes happen on the model thread only, through [submit]. The queued
 * operations may be called from any thread: each checks what is loaded when its task runs, never
 * in the caller, so an unload that is already queued is followed by the load.
 */
internal class ModelHolder<M : Any>(
    private val submit: (task: () -> Unit) -> Boolean,
    private val source: LocalModelSource<M>,
    private val isDestroyed: () -> Boolean,
    private val onLoadSettled: () -> Unit,
) {
    /** A model and the key it was loaded with, always stored together. */
    private class Held<M>(val model: M, val key: ModelLoadKey)

    /**
     * Written on the model thread only, whose tasks run one at a time, so no unload can free the
     * model during a decode and no lock is needed; volatile for [loaded] and [loadedKey] elsewhere.
     */
    @Volatile private var held: Held<M>? = null
    @Volatile private var failed: ModelLoadKey? = null
    private val pending = AtomicInteger()

    val loaded: Boolean get() = held != null
    /** A load or sync is queued or running: a release asked for meanwhile has something to free. */
    val loading: Boolean get() = pending.get() > 0
    val loadedKey: ModelLoadKey? get() = held?.key
    /** The key whose load failed last; it isn't tried again until [forgetFailure]. */
    val failedKey: ModelLoadKey? get() = failed

    /** Loads the wanted model if none is loaded (local mode only); the idle countdown restarts after. */
    fun ensureLoaded() {
        queue(restartIdle = true) {
            if (source.useLocal() && held == null) loadKey(source.wantedKey()) else false
        }
    }

    /** PR 6's sync: compares what is loaded with what the settings want, and acts on the model thread. */
    fun sync(allowLoad: Boolean, retryFailed: Boolean = false) {
        queue(restartIdle = false) {
            val local = source.useLocal()
            val wanted = if (local) source.wantedKey() else null
            // Here, not in the caller: loads write the failure on this thread too.
            if (retryFailed || wanted != failed) failed = null
            val now = held
            val usesLanguage = now != null && source.usesLanguage(now.model)
            when (modelSyncAction(local, now?.key, usesLanguage, wanted, allowLoad)) {
                ModelSyncAction.NONE -> false
                ModelSyncAction.LOAD -> loadKey(wanted)
                ModelSyncAction.UNLOAD -> {
                    unload()
                    false
                }
                // Free first: two large models must never be in memory at once.
                ModelSyncAction.RELOAD -> {
                    unload()
                    loadKey(wanted)
                }
            }
        }
    }

    /** The selected model now, even one that failed before (a fresh download, the service start). */
    fun loadNow() = sync(allowLoad = true, retryFailed = true)

    /**
     * Model thread, from a task already running there (a Whisper translation): loads the wanted
     * model now if none is loaded, in local mode. True when the wanted key's load ran here, or was
     * skipped because that key failed already: whether it worked or not, that folder has had its
     * try. False when nothing was tried (cloud mode, destroyed, a model loaded, none installed).
     * Counted like a queued load, so a release or a hold meanwhile sees it, and a model it brings
     * starts the idle countdown.
     */
    fun loadWantedHere(): Boolean {
        pending.incrementAndGet()
        var tried = false
        var brought = false
        try {
            if (!isDestroyed() && source.useLocal() && held == null) {
                val key = source.wantedKey()
                tried = key != null
                brought = loadKey(key)
            }
        } finally {
            pending.decrementAndGet()
            if (brought && !isDestroyed()) onLoadSettled()
        }
        return tried
    }

    /** Each dictation and retry may try a model that failed to load once more. */
    fun forgetFailure() {
        failed = null
    }

    /** Model thread. Afterwards nothing is loaded; [LocalModelSource.afterUnload] runs either way. */
    fun unload() {
        try {
            val gone = held ?: return
            held = null
            source.release(gone.model)
        } finally {
            source.afterUnload()
        }
    }

    /** Model thread: [block] runs with the model (or null); an unload can only come after it. */
    fun <T> use(block: (M?) -> T): T = block(held?.model)

    /**
     * Counts the task as a pending load from now until it ends. Afterwards, unless the service is
     * gone, the idle countdown restarts if [restartIdle] or the task loaded a model.
     */
    private fun queue(restartIdle: Boolean, work: () -> Boolean) {
        pending.incrementAndGet()
        val accepted = submit {
            var brought = false
            try {
                if (!isDestroyed()) brought = work()
            } finally {
                pending.decrementAndGet()
                if (!isDestroyed() && (restartIdle || brought)) onLoadSettled()
            }
        }
        if (!accepted) pending.decrementAndGet()
    }

    /** Model thread. True when [key]'s model is now loaded and kept. */
    private fun loadKey(key: ModelLoadKey?): Boolean {
        if (key == null) {
            Log.i(TAG, "No usable local model")
            return false
        }
        // A failing load can take seconds: the start and the end of a recording would both try it.
        if (key == failed) return false
        val model = try {
            source.load(key)
        } catch (t: Throwable) {
            // An Error too: the task must end normally, or nothing settles.
            Log.e(TAG, "Model load failed", t)
            null
        }
        if (model == null) {
            failed = key
            return false
        }
        failed = null
        if (isDestroyed()) {
            freeQuietly(model)
            return false
        }
        held = Held(model, key)
        Log.i(TAG, "Local model loaded")
        return true
    }

    private fun freeQuietly(model: M) {
        try {
            source.release(model)
        } catch (t: Throwable) {
            Log.w(TAG, "Releasing a model loaded after destroy failed", t)
        }
    }

    private companion object {
        const val TAG = "Budgie"
    }
}

internal const val REASON_INACTIVITY = "inactivity"
internal const val REASON_SCREEN_OFF = "screen off"

internal enum class ReleaseDecision { NOTHING, LATER, NOW }

/**
 * Whether to free the native models for [reason] now, after the dictation that holds them, or
 * not at all. A pending load counts as something to free.
 */
internal fun releaseDecision(
    reason: String,
    destroyed: Boolean,
    hasNative: Boolean,
    loading: Boolean,
    holdsNative: Boolean,
): ReleaseDecision = when {
    destroyed || (!hasNative && !loading) -> ReleaseDecision.NOTHING
    // An idle timer that fires as a dictation starts has nothing to catch up on later.
    holdsNative -> if (reason == REASON_INACTIVITY) ReleaseDecision.NOTHING else ReleaseDecision.LATER
    else -> ReleaseDecision.NOW
}

/**
 * The reason kept for the end of the dictation when [next] arrives while [deferred] waits: the
 * later one, except that "screen off" never replaces another reason, since [releaseAtEnd] drops
 * it once the screen is on again (review round 1).
 */
internal fun mergeDeferred(deferred: String?, next: String): String =
    if (next == REASON_SCREEN_OFF && deferred != null) deferred else next

/** A reason to release now, or null. A screen-off release is dropped once the screen is on again. */
internal fun releaseAtEnd(deferred: String?, screenOn: Boolean): String? =
    deferred?.takeUnless { it == REASON_SCREEN_OFF && screenOn }

internal fun idleReleaseDelayMs(minutes: Int, hasNative: Boolean, holdsNative: Boolean): Long? =
    if (minutes <= 0 || !hasNative || holdsNative) null else minutes * 60_000L
