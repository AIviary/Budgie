package io.github.oorgalorg.budgie

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.edit
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executor

// docs/specs/04-models-and-downloads.md, "The download", "The end of a download", "Cancel, stop,
// refused start", "Deleting a model", "Cleaning up", "Events" and "Queries".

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

/** The whole percent of a download's [progress], 0 to 100: what the rows and the notification show. */
internal fun wholePercent(progress: Float): Int = (progress * 100f).toInt().coerceIn(0, 100)

/**
 * The registry of running downloads and the threads that run them. Downloads outlive the screen
 * that started them; screens read [state], [lastError] and [pausedProgress] and listen for events.
 *
 * Everything below is guarded by [lock], which is held only for map updates and renames: never
 * while a file is deleted, a request is cancelled or a listener runs.
 */
public object ModelDownloader {
    private const val TAG = "ModelDownloader"

    /** Partial downloads stay for up to [PARTIAL_KEEP_MS] and continue on a tap (decision D1 (b)). */
    private const val KEEP_PARTIALS = true

    /** A model in the running set: reserved, then downloading on its own thread. */
    private class Running(val model: Model, val generation: Int) {
        var state: DownloadState = DownloadState.Downloading(0f)
        /** A cancel that came before the thread started. */
        var cancelled = false
        /** Set when the thread starts; null while the model is only reserved. */
        var control: DownloadControl? = null
        /** A progress event is waiting on [callbackExecutor]. */
        var progressQueued = false
    }

    private val lock = Any()
    private val running = LinkedHashMap<String, Running>()
    private val lastErrors = HashMap<String, String>()
    private val paused = HashMap<String, Float>()
    private var pending: String? = null
    /** Bumped by [resetForTest], so a thread of an earlier test reports nothing. */
    private var generation = 0
    private val listeners = CopyOnWriteArrayList<(Model, DownloadState) -> Unit>()

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    /** Where listeners are called: the main looper in the app, a direct executor in tests. */
    var callbackExecutor: Executor = Executor { mainHandler.post(it) }

    fun modelDir(ctx: Context, model: Model): File = File(LocalTranscriber.modelsDir(ctx), model.archive)

    fun isInstalled(ctx: Context, model: Model): Boolean = isInstalled(ctx.filesDir, model)

    /** The root-based form: `filesDir/models/<archive>` has the marker or a detectable model. */
    fun isInstalled(filesDir: File, model: Model): Boolean {
        val dir = installedDir(filesDir, model)
        // Installs from before the marker count when their files are complete.
        return File(dir, INSTALLED_MARKER).exists() || (dir.isDirectory && LocalTranscriber.hasModelFiles(dir, model.archive))
    }

    private fun installedDir(filesDir: File, model: Model) = File(filesDir, "models/${model.archive}")

    fun state(model: Model): DownloadState? = synchronized(lock) { running[model.archive]?.state }

    fun activeDownloads(): Map<String, DownloadState> = synchronized(lock) { running.mapValues { it.value.state } }

    fun activeCount(): Int = synchronized(lock) { running.size }

    fun lastError(model: Model): String? = synchronized(lock) { lastErrors[model.archive] }

    fun pausedProgress(model: Model): Float? = synchronized(lock) { paused[model.archive] }

    /**
     * (tests prep) Steps 1–3 of "Starting a download", without Android: the space check against
     * [freeBytes] of [filesDir], the reservation and, with [select], selectWhenDone. Returns
     * [StartResult.STARTED] when the caller should now start the service.
     */
    fun prepareStart(filesDir: File, model: Model, select: Boolean, freeBytes: (File) -> Long): StartResult {
        // A running model needs no space check: it would only put an error on a row that still downloads.
        if (state(model) == null) {
            val needed = requiredBytes(model, presentBytes(model, stagingRoot(filesDir, model)))
            val free = freeBytes(filesDir)
            if (needed > free) {
                Log.w(TAG, "${model.archive}: $needed bytes needed, $free free")
                recordError(model, ErrorMessages.download(DownloadFailure.NoSpace(needed, free), kept = true))
                return StartResult.NO_SPACE
            }
        }
        val reserved = reserve(model)
        if (select) selectWhenDone(model)
        return if (reserved) StartResult.STARTED else StartResult.ALREADY_RUNNING
    }

    fun reserve(model: Model): Boolean = synchronized(lock) {
        if (model.archive in running) return false
        running[model.archive] = Running(model, generation)
        lastErrors -= model.archive
        true
    }

    fun cancelReservation(model: Model): Unit = synchronized(lock) {
        if (running[model.archive]?.control == null) running -= model.archive
    }

    fun refuseStart(model: Model, failure: DownloadFailure) {
        val message = ErrorMessages.download(failure, kept = true)
        synchronized(lock) {
            val entry = running[model.archive]
            // Its own thread runs: a refused second start mustn't show an error on a row that downloads.
            if (entry?.control != null) return
            if (entry != null) running -= model.archive
            if (pending == model.archive) pending = null
            lastErrors[model.archive] = message
        }
        Log.w(TAG, "${model.archive}: start refused ($failure)")
        post(model, DownloadState.Error(message))
    }

    fun selectWhenDone(model: Model): Unit = synchronized(lock) { pending = model.archive }

    fun pendingSelection(): String? = synchronized(lock) { pending }

    fun clearPendingSelection(): Unit = synchronized(lock) { pending = null }

    fun takePendingSelection(archive: String): Boolean = synchronized(lock) {
        if (pending != archive) return false
        pending = null
        true
    }

    fun addListener(listener: (Model, DownloadState) -> Unit) {
        listeners += listener
    }

    fun removeListener(listener: (Model, DownloadState) -> Unit) {
        listeners -= listener
    }

    /** Builds the app's [DownloadEnv] and calls the other form. */
    fun download(ctx: Context, model: Model): Boolean {
        val app = ctx.applicationContext
        return download(DownloadEnv(app.filesDir, Prefs.of(app)), model)
    }

    /** Starts [model]'s download thread; false if it is already running. Main thread. */
    fun download(env: DownloadEnv, model: Model): Boolean {
        val starting: Running? = synchronized(lock) {
            val existing = running[model.archive]
            when {
                existing?.control != null -> return false
                existing != null && existing.cancelled -> {
                    // Cancelled while it waited for the service: no thread, and its selection goes too.
                    running -= model.archive
                    if (pending == model.archive) pending = null
                    null
                }
                else -> (existing ?: Running(model, generation).also {
                    running[model.archive] = it
                    lastErrors -= model.archive
                }).also { it.control = env.newControl() }
            }
        }
        if (starting == null) {
            Log.i(TAG, "${model.archive}: cancelled before it started")
            post(model, DownloadState.Cancelled)
            return false
        }
        val control = starting.control!!
        Thread({ runDownload(env, starting, control) }, "Budgie:download").start()
        return true
    }

    fun cancel(model: Model) {
        val control = synchronized(lock) {
            val entry = running[model.archive] ?: return
            entry.cancelled = true
            entry.control
        }
        control?.cancel()
    }

    fun cancelAll() {
        val models = synchronized(lock) { running.values.map { it.model } }
        models.forEach(::cancel)
    }

    fun stopAll(failure: DownloadFailure) {
        val controls = mutableListOf<DownloadControl>()
        val unstarted = mutableListOf<Model>()
        synchronized(lock) {
            for (entry in running.values) {
                val control = entry.control
                if (control != null) controls += control else unstarted += entry.model
            }
        }
        controls.forEach { it.stop(failure) }
        // A reservation whose thread never started would otherwise wait for a start that won't come.
        unstarted.forEach { refuseStart(it, failure) }
    }

    fun delete(ctx: Context, model: Model): Boolean = delete(ctx.filesDir, model)

    fun delete(filesDir: File, model: Model): Boolean {
        val dir = installedDir(filesDir, model)
        val trashed = synchronized(lock) {
            if (model.archive in running) return false
            if (!dir.exists()) return true
            // A rename: gone for isInstalled and the next load at once, so no dictation loads half of it.
            moveToTrash(filesDir, dir)
        }
        if (trashed != null) {
            trashed.deleteRecursively()
            return true
        }
        // The marker first, so a delete cut short never leaves a folder that counts as installed.
        File(dir, INSTALLED_MARKER).delete()
        dir.deleteRecursively()
        return !dir.exists()
    }

    fun discardPartial(ctx: Context, model: Model) = discardPartial(ctx.filesDir, model)

    /** (tests prep) The root-based form of [discardPartial]. */
    fun discardPartial(filesDir: File, model: Model) {
        val staging = stagingRoot(filesDir, model)
        val trashed = synchronized(lock) {
            if (model.archive in running) return
            paused -= model.archive
            lastErrors -= model.archive
            if (staging.exists()) moveToTrash(filesDir, staging) else null
        }
        (trashed ?: staging).deleteRecursively()
    }

    fun pruneInstalled(ctx: Context) = pruneInstalled(ctx.filesDir, ctx.cacheDir)

    fun pruneInstalled(filesDir: File, cacheDir: File) {
        try {
            pruneModels(filesDir)
            pruneLeftovers(filesDir)
            // Earlier versions downloaded archives into the cache.
            cacheDir.listFiles().orEmpty().filter { it.isFile && it.name.endsWith(".tar.bz2") }.forEach { it.delete() }
            trashDir(filesDir).listFiles().orEmpty().forEach { it.deleteRecursively() }
        } catch (e: Exception) {
            Log.w(TAG, "Cleaning up failed: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    /** Prunes installed catalog models, and marks older installs that are complete. */
    private fun pruneModels(filesDir: File) {
        for (model in MODEL_CATALOG) {
            val dir = installedDir(filesDir, model)
            if (!dir.isDirectory || state(model) != null) continue
            val marked = File(dir, INSTALLED_MARKER).exists()
            if (!marked && !LocalTranscriber.hasModelFiles(dir, model.archive)) continue
            pruneUnusedFiles(dir, model.archive)
            // From now on isInstalled is a single file check for it.
            if (!marked) writeMarker(dir)
        }
    }

    /** Trashes staging folders nobody needs; keeps running and recent paused ones. */
    private fun pruneLeftovers(filesDir: File) {
        val now = System.currentTimeMillis()
        val trashed = mutableListOf<File>()
        for (folder in stagingParent(filesDir).listFiles().orEmpty()) {
            val model = MODEL_CATALOG.firstOrNull { it.archive == folder.name && folder.isDirectory }
            val installed = model != null && isInstalled(filesDir, model)
            val age = now - folder.walk().maxOf { it.lastModified() }
            val fraction = model?.let { presentBytes(it, folder).toFloat() / totalBytes(it) }
            synchronized(lock) {
                val isRunning = folder.name in running
                when (leftoverAction(model != null, installed, isRunning, age, KEEP_PARTIALS)) {
                    LeftoverAction.KEEP -> if (!isRunning && fraction != null && fraction > 0f) paused[folder.name] = fraction
                    LeftoverAction.TRASH -> {
                        paused -= folder.name
                        trashed += moveToTrash(filesDir, folder) ?: folder
                    }
                }
            }
        }
        trashed.forEach { it.deleteRecursively() }
    }

    fun copyWithSha256(
        src: InputStream,
        dst: OutputStream,
        isCancelled: () -> Boolean = { false },
        maxBytes: Long = Long.MAX_VALUE,
        onProgress: (Long) -> Unit = {},
    ): String = io.github.oorgalorg.budgie.copyWithSha256(src, dst, isCancelled, maxBytes, onProgress)

    fun extractTarBz2(archive: File, outDir: File, checkCancelled: () -> Unit = {}) =
        io.github.oorgalorg.budgie.extractTarBz2(archive, outDir, checkCancelled)

    fun installArchive(staging: File, archive: String, target: File) =
        io.github.oorgalorg.budgie.installArchive(staging, archive, target)

    /** Clears every map and mark; the object is global, so tests call it between cases. */
    internal fun resetForTest() {
        val controls = synchronized(lock) {
            generation++
            val all = running.values.mapNotNull { it.control }
            running.clear()
            lastErrors.clear()
            paused.clear()
            pending = null
            all
        }
        listeners.clear()
        controls.forEach { it.cancel() }
    }

    // --- The download thread ---

    /** Runs on the download thread; nothing thrown leaves it. */
    private fun runDownload(env: DownloadEnv, entry: Running, control: DownloadControl) {
        val model = entry.model
        // Null once installed; otherwise why it ended. A cancel is told apart by the marks.
        var failure: DownloadFailure? = DownloadFailure.Unknown
        try {
            fetchAndInstall(env, entry, control)
            failure = null
        } catch (e: DownloadCancelledException) {
            Log.i(TAG, "${model.archive}: ${e.message}")
        } catch (t: Throwable) {
            // A stop cancels the call, whose own exception would otherwise be taken for the cause.
            failure = control.stopFailure ?: DownloadFailure.of(t)
            if (!control.isEnded) Log.w(TAG, "${model.archive}: $failure (${t.javaClass.simpleName}: ${t.message})")
        }
        try {
            finish(env, entry, control, failure)
        } catch (t: Throwable) {
            Log.e(TAG, "${model.archive}: ending the download failed", t)
        }
    }

    private fun fetchAndInstall(env: DownloadEnv, entry: Running, control: DownloadControl) {
        val model = entry.model
        val staging = stagingRoot(env.filesDir, model)
        if (!staging.isDirectory && !staging.mkdirs()) throw java.io.IOException("Can't create the staging folder")
        // Again on this thread: the staging folder may have changed since the tap.
        val needed = requiredBytes(model, presentBytes(model, staging))
        val free = env.freeBytes(env.filesDir)
        if (needed > free) throw DownloadException(DownloadFailure.NoSpace(needed, free))

        val files = model.downloads
        val total = files.sumOf { it.size }.coerceAtLeast(1)
        var before = 0L
        Log.i(TAG, "${model.archive}: downloading ${files.size} file(s), $total bytes")
        for (file in files) {
            val offset = before
            fetchFile(env.fetcher, file, staging, Sha256Counter(), control) { bytes ->
                progress(entry, (offset + bytes).toFloat() / total)
            }
            before += file.size
        }
        control.throwIfEnded()

        val target = installedDir(env.filesDir, model)
        if (model.source is ModelSource.Archive) {
            setState(entry, DownloadState.Extracting)
            val unpacked = File(staging, "unpacked")
            unpacked.deleteRecursively() // what an earlier, interrupted extraction left
            extractTarBz2(File(staging, files.single().fileName), unpacked) { control.throwIfEnded() }
            control.throwIfEnded()
            val nested = File(unpacked, model.archive)
            installFolder(if (nested.isDirectory) nested else unpacked, model.archive, target, env.syncDirectory)
        } else {
            // The finished files are the model: the staging root itself moves into place.
            installFolder(staging, model.archive, target, env.syncDirectory)
        }
    }

    /** One block under the lock fixes the result; files, selection and events follow outside it. */
    private fun finish(env: DownloadEnv, entry: Running, control: DownloadControl, failure: DownloadFailure?) {
        val model = entry.model
        val staging = stagingRoot(env.filesDir, model)
        // Damaged data, or a folder that didn't install, is no use to a later attempt.
        val kept = KEEP_PARTIALS && failure != DownloadFailure.Damaged && failure != DownloadFailure.InstallFailed
        // Read before the lock: until the end block the folder is this thread's alone.
        val heldFraction = if (failure != null && kept) presentBytes(model, staging).toFloat() / totalBytes(model) else 0f

        val result: DownloadState
        val select: Boolean
        var trashed: File? = null
        synchronized(lock) {
            if (entry.generation != generation) return
            if (running[model.archive] === entry) running -= model.archive
            result = when {
                // Installed is installed, whatever came in the last moment.
                failure == null -> DownloadState.Done
                control.isCancelled || entry.cancelled -> DownloadState.Cancelled
                else -> DownloadState.Error(ErrorMessages.download(failure, kept))
            }
            if (result is DownloadState.Error) lastErrors[model.archive] = result.message
            if (result is DownloadState.Error && kept && heldFraction > 0f) {
                paused[model.archive] = heldFraction
            } else {
                paused -= model.archive
                if (result !is DownloadState.Error || !kept) {
                    if (staging.exists()) trashed = moveToTrash(env.filesDir, staging) ?: staging
                }
            }
            select = pending == model.archive
            if (select) pending = null
        }
        trashed?.deleteRecursively()
        if (result == DownloadState.Done && select) {
            // Before the events, so every listener already sees the new selection.
            env.prefs.edit { putString(Prefs.MODEL_NAME.key, model.archive) }
        }
        Log.i(TAG, "${model.archive}: ${result.javaClass.simpleName}")
        post(model, result)
    }

    private fun totalBytes(model: Model): Long = model.downloads.sumOf { it.size }.coerceAtLeast(1)

    // --- Events ---

    /** Records [message] as the model's last error and tells the listeners. */
    private fun recordError(model: Model, message: String) {
        synchronized(lock) { lastErrors[model.archive] = message }
        post(model, DownloadState.Error(message))
    }

    private fun setState(entry: Running, state: DownloadState) {
        synchronized(lock) { entry.state = state }
        post(entry.model, state)
    }

    /**
     * New progress for [entry]. Only a change of the whole percent is published, and only one
     * progress event per model waits on the executor: it reads the latest value when it runs.
     */
    private fun progress(entry: Running, fraction: Float) {
        synchronized(lock) {
            val current = entry.state as? DownloadState.Downloading
            if (current != null && wholeOf(current.progress) == wholeOf(fraction)) return
            entry.state = DownloadState.Downloading(fraction)
            if (entry.progressQueued) return
            entry.progressQueued = true
        }
        callbackExecutor.execute {
            val latest = synchronized(lock) {
                entry.progressQueued = false
                // After the end, or once it extracts, a late progress event would be wrong.
                if (running[entry.model.archive] === entry) entry.state as? DownloadState.Downloading else null
            }
            if (latest != null) deliver(entry.model, latest)
        }
    }

    /** The percent a published progress stands for; the first value is always published. */
    private fun wholeOf(fraction: Float): Int = (fraction * 100f).toInt()

    /** A state change: always delivered, in order. */
    private fun post(model: Model, state: DownloadState) {
        callbackExecutor.execute { deliver(model, state) }
    }

    private fun deliver(model: Model, state: DownloadState) {
        for (listener in listeners) {
            try {
                listener(model, state)
            } catch (e: Exception) {
                Log.e(TAG, "A download listener failed", e)
            }
        }
    }
}
