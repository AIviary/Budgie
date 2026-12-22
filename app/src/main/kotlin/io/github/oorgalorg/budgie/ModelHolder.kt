package io.github.oorgalorg.budgie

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

    fun isWhisper(model: M): Boolean

    /** The service: `CpuPin.clear()`. */
    fun afterUnload()
}

internal class ModelHolder<M : Any>(
    submit: (task: () -> Unit) -> Boolean,
    source: LocalModelSource<M>,
    isDestroyed: () -> Boolean,
    onLoadSettled: () -> Unit,
) {
    val loaded: Boolean get() = TODO("PR 9")
    val loading: Boolean get() = TODO("PR 9")
    val loadedKey: ModelLoadKey? get() = TODO("PR 9")
    val failedKey: ModelLoadKey? get() = TODO("PR 9")

    fun ensureLoaded(): Unit = TODO("PR 9")

    fun sync(allowLoad: Boolean, retryFailed: Boolean = false): Unit = TODO("PR 9")

    fun loadNow(): Unit = TODO("PR 9")

    fun forgetFailure(): Unit = TODO("PR 9")

    /** Model thread. */
    fun unload(): Unit = TODO("PR 9")

    /** Model thread. */
    fun <T> use(block: (M?) -> T): T = TODO("PR 9")
}

internal const val REASON_INACTIVITY = "inactivity"
internal const val REASON_SCREEN_OFF = "screen off"

internal enum class ReleaseDecision { NOTHING, LATER, NOW }

internal fun releaseDecision(
    reason: String,
    destroyed: Boolean,
    hasNative: Boolean,
    loading: Boolean,
    holdsNative: Boolean,
): ReleaseDecision = TODO("PR 9")

/** A reason to release now, or null. */
internal fun releaseAtEnd(deferred: String?, screenOn: Boolean): String? = TODO("PR 9")

internal fun idleReleaseDelayMs(minutes: Int, hasNative: Boolean, holdsNative: Boolean): Long? = TODO("PR 9")
