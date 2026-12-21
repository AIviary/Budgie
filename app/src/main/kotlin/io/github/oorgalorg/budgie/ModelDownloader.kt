package io.github.oorgalorg.budgie

import android.content.Context
import android.content.SharedPreferences
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.Executor

// PR 4 (docs/specs/04-models-and-downloads.md, "The download", "The end of a download", "Cancel,
// stop, refused start", "Deleting a model", "Cleaning up", "Events" and "Queries"): written from
// the description. Only the interface is left here; bodies are TODO("PR 4").

/** What the rows and the notification show of a download. */
sealed interface DownloadState {
    data class Downloading(val progress: Float) : DownloadState
    data object Extracting : DownloadState
    data object Done : DownloadState
    data class Error(val message: String) : DownloadState
    data object Cancelled : DownloadState
}

/** What a download thread works with: the app's in the app, temporary folders and fakes in the tests. */
class DownloadEnv(
    val filesDir: File,
    val prefs: SharedPreferences,
    val fetcher: RangeFetcher = OkHttpFetcher(),
    val freeBytes: (File) -> Long = { it.usableSpace },
    val syncDirectory: (File) -> Unit = ::syncDirectoryBestEffort,
    /** (tests prep) A new download's control; tests skip the retry waits with their own. */
    val newControl: () -> DownloadControl = { DownloadControl() },
)

/**
 * The registry of running downloads and the threads that run them. Downloads outlive the screen
 * that started them; screens read [state], [lastError] and [pausedProgress] and listen for events.
 */
public object ModelDownloader {
    /** Where listeners are called: the main looper in the app, a direct executor in tests. */
    var callbackExecutor: Executor = Executor { TODO("PR 4") }

    fun modelDir(ctx: Context, model: Model): File = TODO("PR 4")

    fun isInstalled(ctx: Context, model: Model): Boolean = TODO("PR 4")

    /** The root-based form: `filesDir/models/<archive>` has the marker or a detectable model. */
    fun isInstalled(filesDir: File, model: Model): Boolean = TODO("PR 4")

    fun state(model: Model): DownloadState? = TODO("PR 4")

    fun activeDownloads(): Map<String, DownloadState> = TODO("PR 4")

    fun activeCount(): Int = TODO("PR 4")

    fun lastError(model: Model): String? = TODO("PR 4")

    fun pausedProgress(model: Model): Float? = TODO("PR 4")

    /**
     * (tests prep) Steps 1–3 of "Starting a download", without Android: the space check against
     * [freeBytes] of [filesDir], the reservation and, with [select], selectWhenDone. Returns
     * [StartResult.STARTED] when the caller should now start the service.
     */
    fun prepareStart(filesDir: File, model: Model, select: Boolean, freeBytes: (File) -> Long): StartResult =
        TODO("PR 4")

    fun reserve(model: Model): Boolean = TODO("PR 4")

    fun cancelReservation(model: Model): Unit = TODO("PR 4")

    fun refuseStart(model: Model, failure: DownloadFailure): Unit = TODO("PR 4")

    fun selectWhenDone(model: Model): Unit = TODO("PR 4")

    fun pendingSelection(): String? = TODO("PR 4")

    fun clearPendingSelection(): Unit = TODO("PR 4")

    fun takePendingSelection(archive: String): Boolean = TODO("PR 4")

    fun addListener(listener: (Model, DownloadState) -> Unit): Unit = TODO("PR 4")

    fun removeListener(listener: (Model, DownloadState) -> Unit): Unit = TODO("PR 4")

    /** Builds the app's [DownloadEnv] and calls the other form. */
    fun download(ctx: Context, model: Model): Boolean = TODO("PR 4")

    /** Starts [model]'s download thread; false if it is already running. Main thread. */
    fun download(env: DownloadEnv, model: Model): Boolean = TODO("PR 4")

    fun cancel(model: Model): Unit = TODO("PR 4")

    fun cancelAll(): Unit = TODO("PR 4")

    fun stopAll(failure: DownloadFailure): Unit = TODO("PR 4")

    fun delete(ctx: Context, model: Model): Boolean = TODO("PR 4")

    fun delete(filesDir: File, model: Model): Boolean = TODO("PR 4")

    fun discardPartial(ctx: Context, model: Model): Unit = TODO("PR 4")

    /** (tests prep) The root-based form of [discardPartial]. */
    fun discardPartial(filesDir: File, model: Model): Unit = TODO("PR 4")

    fun pruneInstalled(ctx: Context): Unit = TODO("PR 4")

    fun pruneInstalled(filesDir: File, cacheDir: File): Unit = TODO("PR 4")

    fun copyWithSha256(
        src: InputStream,
        dst: OutputStream,
        isCancelled: () -> Boolean = { false },
        maxBytes: Long = Long.MAX_VALUE,
        onProgress: (Long) -> Unit = {},
    ): String = TODO("PR 4")

    fun extractTarBz2(archive: File, outDir: File, checkCancelled: () -> Unit = {}): Unit = TODO("PR 4")

    fun installArchive(staging: File, archive: String, target: File): Unit = TODO("PR 4")

    /** Clears every map and mark; the object is global, so tests call it between cases. */
    internal fun resetForTest(): Unit = TODO("PR 4")
}
