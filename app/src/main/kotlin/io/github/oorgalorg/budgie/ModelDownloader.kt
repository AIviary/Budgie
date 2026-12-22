package io.github.oorgalorg.budgie

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.edit
import java.io.File
import java.io.IOException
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

    /**
     * Only ever an event, never a running state: the cleanup found [progress] of this model kept
     * from an earlier attempt, so rows that are already bound show it (review round 2).
     */
    data class Paused(val progress: Float) : DownloadState
}

/** What a download thread works with: the app's in the app, temporary folders and fakes in the tests. */
class DownloadEnv(
    val filesDir: File,
    val prefs: SharedPreferences,
    val fetcher: RangeFetcher = OkHttpFetcher(),
    val freeBytes: (File) -> Long = { it.usableSpace },
    val syncDirectory: (File) -> Unit = ::syncDirectoryBestEffort,
    /** A new download's control: one whose retry waits return at once keeps the tests fast. */
    val newControl: () -> DownloadControl = { DownloadControl() },
)

/** The whole percent of a download's [progress], 0 to 100: what the rows and the notification show. */
internal fun wholePercent(progress: Float): Int = (progress * 100f).toInt().coerceIn(0, 100)

/**
 * The registry of running downloads and the threads that run them. Downloads outlive the screen
 * that started them; screens read [state], [lastError] and [pausedProgress] and listen for events.
 *
 * Everything below is guarded by [lock], which is held for map updates, renames and a few file
 * checks, never for deleting a tree: when a folder can't be renamed into the trash, its model is
 * put in [deleting] under the lock, deleted outside it, and counts as busy until that ends.
 */
object ModelDownloader {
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
        /** How it ended, once the end block fixed it. */
        var result: DownloadState? = null
        /** The download thread has handed [result] to the listeners. */
        var resultPosted = false
    }

    private val lock = Any()
    private val running = LinkedHashMap<String, Running>()
    private val lastErrors = HashMap<String, String>()
    private val paused = HashMap<String, Float>()
    /** Models whose folder is being deleted in place: no start, delete or discard until it's gone. */
    private val deleting = HashSet<String>()
    private var pending: String? = null
    /** Bumped by [resetForTest]: a thread of an earlier test then leaves the shared state alone. */
    private var generation = 0
    private val listeners = CopyOnWriteArrayList<(Model, DownloadState) -> Unit>()

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    /** Where listeners are called: the main looper in the app, a direct executor in tests. */
    @Volatile var callbackExecutor: Executor = Executor { mainHandler.post(it) }

    fun modelDir(ctx: Context, model: Model): File = File(LocalTranscriber.modelsDir(ctx), model.archive)

    fun isInstalled(ctx: Context, model: Model): Boolean = isInstalled(ctx.filesDir, model)

    /** The root-based form: `filesDir/models/<archive>` has the marker or a detectable model. */
    fun isInstalled(filesDir: File, model: Model): Boolean {
        // A folder being deleted in place is on its way out, whatever is left of it (review round 3).
        if (synchronized(lock) { model.archive in deleting }) return false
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
     * Steps 1–3 of "Starting a download", apart from Android so they can be tested: the space
     * check against [freeBytes] of [filesDir], the reservation and, with [select], selectWhenDone.
     * Returns [StartResult.STARTED] when the caller should now start the service.
     */
    fun prepareStart(filesDir: File, model: Model, select: Boolean, freeBytes: (File) -> Long): StartResult {
        // Its folder is going away right now; a tap a moment later starts it.
        if (synchronized(lock) { model.archive in deleting }) return StartResult.ALREADY_RUNNING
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
        // One block (review round 3): a delete that starts after the check above makes this a
        // refusal that leaves the selection alone. A model that already runs is still picked.
        return synchronized(lock) {
            if (model.archive in deleting) return StartResult.ALREADY_RUNNING
            val reserved = reserve(model)
            if (select) pending = model.archive
            if (reserved) StartResult.STARTED else StartResult.ALREADY_RUNNING
        }
    }

    fun reserve(model: Model): Boolean = synchronized(lock) {
        if (isBusy(model.archive)) return false
        running[model.archive] = Running(model, generation)
        lastErrors -= model.archive
        true
    }

    /** With [lock] held: the model runs, or one of its folders is being deleted in place. */
    private fun isBusy(archive: String) = archive in running || archive in deleting

    fun cancelReservation(model: Model): Unit = synchronized(lock) {
        if (running[model.archive]?.control == null) running -= model.archive
    }

    /** A start that can't happen. A reservation the user already cancelled ends as Cancelled. */
    fun refuseStart(model: Model, failure: DownloadFailure) {
        val message = ErrorMessages.download(failure, kept = true)
        val outcome = synchronized(lock) {
            val entry = running[model.archive]
            // Its own thread runs: a refused second start mustn't show an error on a row that downloads.
            if (entry?.control != null) return
            if (entry != null) running -= model.archive
            if (pending == model.archive) pending = null
            if (entry?.cancelled == true) {
                DownloadState.Cancelled
            } else {
                lastErrors[model.archive] = message
                DownloadState.Error(message)
            }
        }
        Log.w(TAG, "${model.archive}: start refused ($failure)")
        post(model, outcome)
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

    /**
     * Starts the download thread of a reserved [model]. False when it already runs, and when there
     * is no reservation: a late service start for a reservation that was dropped starts nothing.
     */
    fun download(env: DownloadEnv, model: Model): Boolean {
        val archive = model.archive
        val starting: Running? = synchronized(lock) {
            val existing = running[archive]
            when {
                existing == null -> {
                    Log.i(TAG, "$archive: not reserved any more, nothing to start")
                    return false
                }
                existing.control != null -> return false
                existing.cancelled -> {
                    // Cancelled while it waited for the service: no thread, and its selection goes too.
                    running -= archive
                    if (pending == archive) pending = null
                    null
                }
                else -> existing.also { it.control = env.newControl() }
            }
        }
        if (starting == null) {
            Log.i(TAG, "$archive: cancelled before it started")
            post(model, DownloadState.Cancelled)
            return false
        }
        val control = starting.control!!
        try {
            Thread({ runDownload(env, starting, control) }, "Budgie:download").start()
        } catch (t: Throwable) {
            // No thread (out of memory, say): without this the row would show 0 % for ever.
            Log.e(TAG, "$archive: the download thread didn't start", t)
            val message = ErrorMessages.download(DownloadFailure.CantStart, kept = true)
            synchronized(lock) {
                if (running[archive] === starting) running -= archive
                if (pending == archive) pending = null
                lastErrors[archive] = message
            }
            post(model, DownloadState.Error(message))
            return false
        }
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
        val removal = synchronized(lock) {
            if (isBusy(model.archive)) return false
            if (!dir.exists()) return true
            // A rename: gone for isInstalled and the next load at once, so no dictation loads half of it.
            // Without it, the marker goes first, so a delete cut short never leaves an installed-looking folder.
            trashLocked(filesDir, dir, model.archive, dropMarker = true)
        }
        removal.carryOut()
        return !dir.exists()
    }

    fun discardPartial(ctx: Context, model: Model) = discardPartial(ctx.filesDir, model)

    /** The root-based form of [discardPartial], for callers that have no Context. */
    fun discardPartial(filesDir: File, model: Model) {
        val staging = stagingRoot(filesDir, model)
        val removal = synchronized(lock) {
            if (isBusy(model.archive)) return
            paused -= model.archive
            lastErrors -= model.archive
            if (staging.exists()) trashLocked(filesDir, staging, model.archive) else null
        }
        removal?.carryOut()
    }

    fun pruneInstalled(ctx: Context) = pruneInstalled(ctx.filesDir, ctx.cacheDir)

    /** Each step on its own: one that fails doesn't keep the others from running. */
    fun pruneInstalled(filesDir: File, cacheDir: File) {
        cleanupStep("installed models") { pruneModels(filesDir) }
        cleanupStep("unfinished downloads") { pruneLeftovers(filesDir) }
        // Earlier versions downloaded archives into the cache.
        cleanupStep("old archives") {
            cacheDir.listFiles().orEmpty().filter { it.isFile && it.name.endsWith(".tar.bz2") }.forEach { it.delete() }
        }
        cleanupStep("trash") { trashDir(filesDir).listFiles().orEmpty().forEach { it.deleteRecursively() } }
    }

    private inline fun cleanupStep(what: String, step: () -> Unit) {
        try {
            step()
        } catch (t: Throwable) {
            // Errors too (a stack overflow in a deep tree, say): the next step still runs.
            Log.w(TAG, "Cleaning up $what failed: ${t.javaClass.simpleName}: ${t.message}")
        }
    }

    /** Prunes installed catalog models, and marks older installs that are complete. */
    private fun pruneModels(filesDir: File) {
        for (model in MODEL_CATALOG) {
            val dir = installedDir(filesDir, model)
            if (!dir.isDirectory || state(model) != null) continue
            // Only unused files go; at worst it races with a delete that took the folder already.
            pruneUnusedFiles(dir, model.archive)
            // A tiny file, written under the lock so a delete can't take the folder in between.
            synchronized(lock) {
                if (isBusy(model.archive) || !dir.isDirectory) return@synchronized
                if (File(dir, INSTALLED_MARKER).exists() || !LocalTranscriber.hasModelFiles(dir, model.archive)) return@synchronized
                // From now on isInstalled is a single file check for it.
                writeMarker(dir)
            }
        }
    }

    /** Trashes staging folders nobody needs; keeps running and recent paused ones. */
    private fun pruneLeftovers(filesDir: File) {
        val removals = mutableListOf<Removal>()
        val found = mutableListOf<Pair<Model, Float>>()
        // Every removal taken is carried out, even if a later folder throws (review round 3):
        // otherwise its model would stay in deleting, and busy, until the process ends.
        try {
            collectLeftovers(filesDir, removals, found)
            // A screen bound its rows before this ran (a rotation, a restore): they learn of it here.
            for ((model, fraction) in found) post(model, DownloadState.Paused(fraction))
        } finally {
            removals.forEach { removal ->
                runCatching { removal.carryOut() }.onFailure { Log.w(TAG, "Deleting ${removal.dir.name} failed", it) }
            }
        }
    }

    private fun collectLeftovers(filesDir: File, removals: MutableList<Removal>, found: MutableList<Pair<Model, Float>>) {
        for (folder in stagingParent(filesDir).listFiles().orEmpty()) {
            val model = MODEL_CATALOG.firstOrNull { it.archive == folder.name }
            // Decided under the lock from what is on disk now: a download may have ended a moment ago.
            synchronized(lock) {
                if (!folder.exists() || folder.name in deleting) return@synchronized
                val isRunning = folder.name in running
                val installed = model != null && isInstalled(filesDir, model)
                val age = System.currentTimeMillis() - folder.walk().maxOf { it.lastModified() }
                when (leftoverAction(model != null && folder.isDirectory, installed, isRunning, age, KEEP_PARTIALS)) {
                    LeftoverAction.KEEP -> if (!isRunning && model != null) {
                        val fraction = presentBytes(model, folder).toFloat() / totalBytes(model)
                        if (fraction > 0f) {
                            paused[folder.name] = fraction
                            found += model to fraction
                        }
                    }
                    LeftoverAction.TRASH -> {
                        paused -= folder.name
                        removals += trashLocked(filesDir, folder, folder.name)
                    }
                }
            }
        }
    }

    /** A folder to delete after the lock is released; [inPlaceOf] is the model it keeps busy until then. */
    private class Removal(val dir: File, val inPlaceOf: String?)

    /**
     * With [lock] held and [archive] not busy: renames [dir] into the trash, which is enough for
     * everyone else. If that rename fails, [dir] is deleted where it is, so [archive] is put in
     * [deleting] until [carryOut] is done; with [dropMarker] its install marker goes first, still here.
     */
    private fun trashLocked(filesDir: File, dir: File, archive: String, dropMarker: Boolean = false): Removal {
        moveToTrash(filesDir, dir)?.let { return Removal(it, null) }
        Log.w(TAG, "Couldn't move ${dir.name} to the trash; deleting it in place")
        if (dropMarker) File(dir, INSTALLED_MARKER).delete()
        deleting += archive
        return Removal(dir, archive)
    }

    /** Outside [lock]: deletes the folder, then frees its model if it was deleted in place. */
    private fun Removal.carryOut() {
        try {
            if (inPlaceOf != null) beforeInPlaceDelete?.invoke()
            dir.deleteRecursively()
        } finally {
            if (inPlaceOf != null) synchronized(lock) { deleting -= inPlaceOf }
        }
    }

    /** Tests only: runs on the deleting thread just before an in-place delete starts. */
    @Volatile internal var beforeInPlaceDelete: (() -> Unit)? = null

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
            deleting.clear()
            pending = null
            all
        }
        beforeInPlaceDelete = null
        listeners.clear()
        controls.forEach { it.cancel() }
    }

    // --- The download thread ---

    /** Runs on the download thread; nothing thrown leaves it, and the download always ends. */
    private fun runDownload(env: DownloadEnv, entry: Running, control: DownloadControl) {
        val model = entry.model
        // Null once installed; otherwise why it ended. A cancel is told apart by the marks.
        var failure: DownloadFailure? = DownloadFailure.Unknown
        try {
            fetchAndInstall(env, entry, control)
            failure = null
        } catch (e: DownloadCancelledException) {
            // Also thrown when a stop interrupts a hash: then the stop's failure is the outcome.
            failure = control.stopFailure ?: DownloadFailure.Unknown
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
            endAnyway(entry)
        }
    }

    private fun fetchAndInstall(env: DownloadEnv, entry: Running, control: DownloadControl) {
        val model = entry.model
        val staging = stagingRoot(env.filesDir, model)
        // Again on this thread, and before the folder exists: a refused start leaves no empty folder.
        val present = presentBytes(model, staging)
        val needed = requiredBytes(model, present)
        val free = env.freeBytes(env.filesDir)
        if (needed > free) throw DownloadException(DownloadFailure.NoSpace(needed, free))
        if (!staging.isDirectory && !staging.mkdirs()) throw IOException("Can't create the staging folder")
        // The 7 days a paused download is kept count from its last attempt.
        staging.setLastModified(System.currentTimeMillis())

        val files = model.downloads
        val total = files.sumOf { it.size }.coerceAtLeast(1)
        var before = 0L
        Log.i(TAG, "${model.archive}: downloading ${files.size} file(s), $total bytes")
        // What an earlier attempt left shows at once, not only after its files are hashed again
        // (review round 2), and the bar doesn't go back below it while they are.
        if (present > 0) progress(entry, present.toFloat() / total)
        for (file in files) {
            val offset = before
            // Files kept from an earlier attempt are hashed once before they are trusted.
            fetchFile(env.fetcher, file, staging, Sha256Counter(), control, checkFinished = present > 0) { bytes ->
                progress(entry, maxOf(present, offset + bytes).toFloat() / total)
            }
            before += file.size
        }
        control.throwIfEnded()

        val target = installedDir(env.filesDir, model)
        if (model.source is ModelSource.Archive) {
            setState(entry, DownloadState.Extracting)
            val archiveFile = File(staging, files.single().fileName)
            val unpacked = File(staging, "unpacked")
            unpacked.deleteRecursively() // what an earlier, interrupted extraction left
            try {
                extractTarBz2(archiveFile, unpacked) { control.throwIfEnded() }
            } catch (e: Exception) {
                if (DownloadFailure.of(e) == DownloadFailure.Damaged && !control.isEnded) {
                    // The archive is what is damaged: only it and its unpacked tree go.
                    archiveFile.delete()
                    unpacked.deleteRecursively()
                }
                throw e
            }
            control.throwIfEnded()
            val nested = File(unpacked, model.archive)
            installFolder(if (nested.isDirectory) nested else unpacked, model.archive, target, env.syncDirectory)
        } else {
            // The finished files are the model: the staging root itself moves into place.
            installFolder(staging, model.archive, target, env.syncDirectory)
        }
    }

    /**
     * One block under the lock fixes the result; then the selection is written and taken, the
     * listeners hear of it, and only then are files deleted (which may take a while).
     */
    private fun finish(env: DownloadEnv, entry: Running, control: DownloadControl, failure: DownloadFailure?) {
        val model = entry.model
        val archive = model.archive
        val staging = stagingRoot(env.filesDir, model)
        // A failed install's folder is of no use to a later attempt; for every other failure the
        // verified files stay (a damaged file already deleted itself).
        val mayKeep = KEEP_PARTIALS && failure != null && failure != DownloadFailure.InstallFailed
        // Read before the lock: until the end block the folder is this thread's alone.
        val held = if (mayKeep) presentBytes(model, staging).toFloat() / totalBytes(model) else 0f

        val result: DownloadState
        var removal: Removal? = null
        synchronized(lock) {
            result = when {
                // Installed is installed, whatever came in the last moment.
                failure == null -> DownloadState.Done
                control.isCancelled || entry.cancelled -> DownloadState.Cancelled
                else -> DownloadState.Error(ErrorMessages.download(failure, kept = held > 0f))
            }
            entry.result = result
            val keepsFolder = result is DownloadState.Error && held > 0f
            // A thread from an earlier test only cleans up its own folder.
            if (entry.generation == generation) {
                if (running[archive] === entry) running -= archive
                if (result is DownloadState.Error) lastErrors[archive] = result.message
                if (keepsFolder) paused[archive] = held else paused -= archive
                // A failed download's selection goes with it; an installed one's is taken below.
                if (result != DownloadState.Done && pending == archive) pending = null
            }
            // Nothing worth keeping, an empty folder included.
            if (!keepsFolder && staging.exists()) removal = trashLocked(env.filesDir, staging, archive)
        }
        // In a finally (review round 3): a folder deleted in place keeps its model busy until done.
        try {
            if (entry.generation == generation) {
                if (result == DownloadState.Done) {
                    try {
                        // Before the events, so every listener already sees the new selection.
                        if (pendingSelection() == archive) env.prefs.edit { putString(Prefs.MODEL_NAME, archive) }
                    } catch (t: Throwable) {
                        Log.e(TAG, "$archive: selecting it failed", t)
                    }
                    // Only now: until the write is done, a screen still shows the pick as pending.
                    takePendingSelection(archive)
                }
                Log.i(TAG, "$archive: ${result.javaClass.simpleName}")
                entry.resultPosted = true
                post(model, result)
            }
        } finally {
            removal?.carryOut()
        }
    }

    /** What must happen even when [finish] threw: the model leaves the running set and the rows hear of it. */
    private fun endAnyway(entry: Running) {
        val archive = entry.model.archive
        val result = synchronized(lock) {
            if (entry.generation != generation) return
            if (running[archive] === entry) running -= archive
            entry.result ?: DownloadState.Error(ErrorMessages.download(DownloadFailure.Unknown, kept = false)).also {
                lastErrors[archive] = it.message
                if (pending == archive) pending = null
            }
        }
        if (entry.resultPosted) return
        entry.resultPosted = true
        post(entry.model, result)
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

    /** The whole percent [fraction] falls in, unclamped: two values in the same one are one event. */
    private fun wholeOf(fraction: Float): Int = (fraction * 100f).toInt()

    /** A state change: always delivered, in order. */
    private fun post(model: Model, state: DownloadState) {
        callbackExecutor.execute { deliver(model, state) }
    }

    private fun deliver(model: Model, state: DownloadState) {
        for (listener in listeners) {
            try {
                listener(model, state)
            } catch (t: Throwable) {
                // A broken screen must not keep the others, or the service, from hearing of it.
                Log.e(TAG, "A download listener failed", t)
            }
        }
    }
}
