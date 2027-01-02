package io.github.oorgalorg.budgie

import android.annotation.SuppressLint
import android.Manifest
import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.annotation.AnyThread
import androidx.annotation.MainThread
import androidx.annotation.WorkerThread
import androidx.core.content.ContextCompat
import io.github.oorgalorg.budgie.Prefs.cleanupMode
import io.github.oorgalorg.budgie.Prefs.geminiThinkingLevel
import java.util.concurrent.CompletableFuture
import java.io.File
import java.time.Instant
import java.util.concurrent.ExecutorService
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.math.log10

/**
 * Overlay, window reads, and insert stay on the accessibility service. The owner asks [DictationHost]
 * to show messages, capture the field, and insert text.
 */
internal interface DictationHost {
    /** [durationMs] [UNTIL_CLEARED]: the message stays until [clearFeedback] with the same text. */
    fun showFeedback(text: String, durationMs: Long = 2000L)
    /** Removes [text] if it is still the message shown; any thread. */
    fun clearFeedback(text: String)
    fun setLevel(level: Float)
    fun onOwnerStateChanged()
    fun dismissPerch()
    fun captureTarget()
    /** Whether the dictation started in a password field or is in one now; true when unknown. Any thread. */
    fun inPassword(onResult: (Boolean) -> Unit)
    fun currentApp(): String?
    fun insert(text: String, onResult: (InsertResult) -> Unit)
    fun reportInsert(result: InsertResult, feedback: UiText?)

    companion object {
        const val UNTIL_CLEARED = Long.MAX_VALUE

        /**
         * How long a message shows: [recommend] is Android's "Time to take action" for a time in ms.
         * [UNTIL_CLEARED] stays as it is: as an Int it is -1, which would end the message at once.
         */
        fun readingMs(durationMs: Long, recommend: (Int) -> Int): Long =
            if (durationMs == UNTIL_CLEARED) UNTIL_CLEARED else recommend(durationMs.toInt()).toLong()
    }
}

/** [bound] is true while the voice input method is attached, so folder sync runs for it too. */
internal object KeyboardVoiceTyping {
    @Volatile var bound: Boolean = false
}

/**
 * Process owner of recording, local model load, silence detection, transcription, cleanup, and
 * dictation state. It outlives each input path while the other path uses it, and after the last
 * path leaves it stays for the idle-release window while a model, a VAD, a load, or a dictation remains.
 */
internal class DictationOwner(private val context: Context) {

    companion object {
        private const val TAG = "Budgie"
        private const val LEVEL_UPDATE_MS: Long = 50
        private const val RECORDER_BUFFER_BYTES = 32_000
        private const val SEGMENTER_JOIN_MS = 2000L
        private const val MAX_EMPTY_READS = 100
        private const val EMPTY_READ_WAIT_MS = 10L
        private val MODEL_TASK_REFUSED: UiText = UiText(R.string.couldnt_start)
        private val MIC_SILENCED: UiText = UiText(R.string.no_sound_the_microphone_is)
        private val WHISPER_CHECK_TOO_LATE: UiText = UiText(R.string.not_translated_the_recording_ended)
    }

    @Volatile var host: DictationHost? = null
    private var started = false
    private var screenRegistered = false

    @MainThread
    fun attachHost(next: DictationHost?) {
        host = next
    }

    @MainThread
    fun start() {
        if (started) return
        started = true
        val screenEvents = IntentFilter(Intent.ACTION_SCREEN_OFF)
        ContextCompat.registerReceiver(context, screenReceiver, screenEvents, ContextCompat.RECEIVER_NOT_EXPORTED)
        screenRegistered = true
        prefs().registerOnSharedPreferenceChangeListener(prefsListener)
        updateFolderSync()
        val prefs = prefs()
        val diedLoading = runCatching { loadMarker().readText() }.getOrNull()
        if (diedLoading != null) Log.w(TAG, "The last model load ended the process")
        if (loadsAtStart(prefs[Prefs.USE_LOCAL], prefs[Prefs.LAZY_MODEL_LOAD], diedLoading, prefs[Prefs.MODEL_NAME])) loadSelectedModelNow()
    }

    /** After the last path leaves, keep the idle countdown that frees the model. */
    @MainThread
    fun armIdleRelease() {
        if (!destroyed) scheduleIdleRelease()
    }

    /** A kept owner applies model settings that changed while no path was attached. */
    @MainThread
    fun applyModelSettings() {
        if (destroyed) return
        val prefs = prefs()
        modelSyncRequest(null, prefs[Prefs.USE_LOCAL], prefs[Prefs.LAZY_MODEL_LOAD])?.let(::requestModelSync)
    }

    /**
     * There while a model loads, holding its name. A damaged model file, or one too big for the phone, ends the
     * process inside the native load, where nothing can be caught; the file is then still there
     * at the next start.
     */
    private fun loadMarker(): File = File(context.filesDir, "model-loading")

    @MainThread
    fun updateFolderSync() {
        if (folderSyncOn()) promptSync.update() else promptSync.stop()
    }

    @MainThread
    fun onMemoryPressure(reason: String, severe: Boolean = false) {
        handler.post {
            if (destroyed) return@post
            if (severe && dictation.dropsWhenOutOfMemory) discardFailed(UiText(R.string.recording_discarded_the_phone_is))
            releaseIdleResources(reason)
        }
    }

    /**
     * [path] is going away or its screen is dismissed: its own dictation ends in Idle, without
     * unloading the model. A Retry left behind would have no control that may retry or discard
     * it, and would keep the other path waiting. Another path's dictation is left alone.
     */
    @MainThread
    fun abandonDictationOf(path: DictationPath) {
        if (destroyed) return
        when (pathStop(owns = dictationPath == path, dictation)) {
            PathStop.ABORT -> abortRecording()
            PathStop.STOP_WAITING -> {
                stopWaiting(UiText(R.string.stopped))
                discardFailed()
            }
            PathStop.DISCARD -> discardFailed()
            PathStop.STOP_INSERT -> stopInserting()
            PathStop.NONE -> Unit
        }
    }

    @MainThread
    fun shutdown() {
        if (!started && destroyed) return
        state.destroy()?.cancel()
        host = null
        translateTo = null
        pickThisDictation = null
        cleanupThisDictation = false
        cancelIdleRelease()
        handler.removeCallbacksAndMessages(null)
        prefs().unregisterOnSharedPreferenceChangeListener(prefsListener)
        promptSync.stop()
        if (screenRegistered) {
            try {
                context.unregisterReceiver(screenReceiver)
            } catch (_: IllegalArgumentException) {
            }
            screenRegistered = false
        }
        releaseRecorder()?.live?.cancelLive()
        val freeNative = Runnable {
            try {
                try {
                    models.unload()
                } finally {
                    vadPool.close()
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Cleanup after destroy failed", t)
            }
        }
        modelExecutor.execute(freeNative)
        started = false
    }

    private fun floatingButtonAttached(): Boolean = DictationRuntime.attached(DictationPath.FLOATING_BUTTON)

    /**
     * Folder sync runs with "Keep in sync" on while the floating button or keyboard voice typing is on.
     * The cheap answers first: [keyboardPathOn] may ask the input method manager, per changed pref.
     */
    private fun folderSyncOn(): Boolean =
        prefs()[Prefs.PROMPT_FILE_SYNC] && (floatingButtonAttached() || keyboardPathOn())

    /** Keyboard voice typing counts while the input method is bound or Android still lists it. */
    private fun keyboardPathOn(): Boolean =
        KeyboardVoiceTyping.bound || VoiceInputMethodService.isEnabled(context)

    // --- The dictation and its sessions (DictationState.kt) ---

    /** The dictation, its sessions and the current network step's call, behind one lock. */
    val state = DictationState()
    val dictation: Dictation get() = state.current
    val destroyed: Boolean get() = state.destroyed

    /** A new dictation or retry: every older session's callbacks are dropped from now on. */
    @AnyThread
    private fun advanceSession(): Long {
        val sessionId = state.advance()
        // Each dictation and retry may try a model that failed to load once more.
        models.forgetFailure()
        return sessionId
    }

    /**
     * One recording: the recorder, its reader thread and the latest level. The PCM buffer and the
     * live-segmenter thread are [live].
     */
    private class CaptureSession(val recorder: AudioRecord) {
        val active = AtomicBoolean(true)
        @Volatile var thread: Thread? = null
        @Volatile var latestLevel = 0f
        val levelPosted = AtomicBoolean(false)
        val live = LiveCapture<LiveSegmenter>(joinTimeoutMs = SEGMENTER_JOIN_MS)
    }

    private var captureSession: CaptureSession? = null
    /** The main thread: state changes, the watchdog, timers and every view. */
    private val handler: Handler = Handler(Looper.getMainLooper())

    /**
     * This dictation's text goes through the cleanup model: set when it starts (Always, or a hold
     * outside Never), changed by a pick on the Perch, kept for its retry.
     */
    @Volatile
    var cleanupThisDictation: Boolean = false

    /** The language picked or remembered for this dictation and its retry; null leaves the text as spoken. */
    @Volatile
    var translateTo: String? = null

    /**
     * The style and tone picked on the Perch, or remembered for the app ([HotBar.startPick]), for
     * this dictation and its retry; null uses those in the settings.
     */
    @Volatile
    var pickThisDictation: PerchPick? = null

    /** Main thread only: the app this dictation started in, which its picks are remembered for. */
    var appThisDictation: String? = null

    /** The path that started this dictation, kept for its retry. Null while idle. */
    @Volatile
    var dictationPath: DictationPath? = null

    private val haptics = Haptics(context) { prefs()[Prefs.HAPTICS] }

    // --- Local model ---

    private val modelExecutor: ExecutorService get() = DictationRuntime.modelExecutor

    /** The service's side of [ModelHolder]; every method runs on the model thread. */
    private val modelSource = object : LocalModelSource<LocalTranscriber> {
        override fun useLocal(): Boolean = prefs()[Prefs.USE_LOCAL]
        override fun wantedKey(): ModelLoadKey? = wantedLoadKey()
        override fun load(key: ModelLoadKey): LocalTranscriber? = loadModel(key)
        override fun release(model: LocalTranscriber) = model.release()
        override fun usesLanguage(model: LocalTranscriber): Boolean = model.usesLanguage
        override fun afterUnload() = CpuPin.clear()
    }

    /** The loaded model, its failed-load memory and its release. */
    private val models = ModelHolder(
        submit = ::submitModelTask,
        source = modelSource,
        isDestroyed = { state.destroyed },
        onLoadSettled = {
            runOnMain {
                if (destroyed) return@runOnMain
                scheduleIdleRelease()
                DictationRuntime.releaseOwnerIfIdle()
            }
        },
    )

    /** The one VAD for live parts and trimming, kept between dictations. */
    private val vadPool = VadPool { SileroDetector.load(SilenceTrimmer.modelFile(context)) }

    internal fun hasLoadedNative(): Boolean = models.loaded || vadPool.loaded

    internal val loadingNative: Boolean get() = models.loading

    // --- Releasing the native models ---

    /** Main thread only: a release asked for during a dictation, applied when it ends ([enter]). */
    private var releaseAfterDictation: String? = null

    /** Stands in for the alarm when there is no [AlarmManager]. */
    private val idleRelease = Runnable { releaseIdleResources(REASON_INACTIVITY) }
    private val idleAlarmLock = Any()
    /** Guarded by [idleAlarmLock]: [cancelIdleRelease] makes its binder call only while one is set. */
    private var idleAlarmSet = false
    private val idleAlarmListener = AlarmManager.OnAlarmListener {
        synchronized(idleAlarmLock) { idleAlarmSet = false }
        releaseIdleResources(REASON_INACTIVITY)
    }

    /** Screen off: drop a pocket recording and free idle models. Overlay hide stays on the service. */
    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(ignored: Context?, intent: Intent?) {
            if (destroyed) return
            if (intent?.action != Intent.ACTION_SCREEN_OFF) return
            val prefs = prefs()
            if (dictation.recording && prefs[Prefs.CANCEL_ON_SCREEN_OFF]) cancelRecording()
            if (prefs[Prefs.RELEASE_ON_SCREEN_OFF]) handler.post { releaseIdleResources(REASON_SCREEN_OFF) }
        }
    }

    /** Android calls it on the main thread, once per key whose value changed (null: all were cleared). */
    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
        if (folderSyncOn()) {
            promptSync.onPrefChanged(key)
        } else {
            promptSync.stop()
        }
        if (key == null || key == Prefs.IDLE_RELEASE_MINUTES.key) scheduleIdleRelease()
        if (key == null || key == Prefs.TRIM_SILENCE.key) vadPool.retryLoad()
        // A kept owner with no path does not load or reload a model that nothing can use.
        if (DictationRuntime.pathAttached) {
            modelSyncRequest(key, prefs[Prefs.USE_LOCAL], prefs[Prefs.LAZY_MODEL_LOAD])?.let(::requestModelSync)
        }
    }

    /** Keeps the prompts and the vocabulary the same as the file in the picked folder, if the user asked for it. */
    internal val promptSync = PromptVocabularySync(context)

    /** Main thread only: the model sync asked for in this turn of the main loop, merged. */
    private var pendingSync: ModelSyncRequest? = null
    private val postedSync = Runnable {
        val request = pendingSync
        pendingSync = null
        if (request != null && !destroyed) models.sync(request.allowLoad)
    }

    /** Merges the requests of one turn (a preset writing several keys in one edit) into one sync. */
    @MainThread
    private fun requestModelSync(request: ModelSyncRequest) {
        val first = pendingSync == null
        pendingSync = pendingSync.merge(request)
        if (first) handler.post(postedSync)
    }

    /**
     * Queues [task] on the model thread; false once destroyed, or with no memory for the queue entry.
     * An exception escaping a pool thread would end the process, so it is logged here.
     */
    @AnyThread
    private fun submitModelTask(task: () -> Unit): Boolean {
        if (destroyed) return false
        return try {
            modelExecutor.execute {
                try {
                    task()
                } catch (t: Throwable) {
                    Log.e(TAG, "Model task failed", t)
                }
            }
            true
        } catch (t: Throwable) {
            // No memory for the queue entry: the caller must learn it, so a counted load gives
            // its count back.
            Log.w(TAG, "Model task refused (${t.javaClass.simpleName})")
            false
        }
    }

    /** The selected model, loaded now even if it failed before (DownloadService on Done, the service start). */
    @AnyThread
    fun loadSelectedModelNow() = models.loadNow()

    /** A dictation needs the model: the load-if-missing is queued, and checked there. */
    @AnyThread
    private fun ensureModelLoaded() {
        cancelIdleRelease()
        models.ensureLoaded()
    }

    /** The model folder the load would use (the selected one if installed, else the first), and its settings. */
    @WorkerThread
    private fun wantedLoadKey(): ModelLoadKey? {
        val prefs = prefs()
        val installed = LocalTranscriber.availableModels(context)
        val folder = prefs[Prefs.MODEL_NAME].takeIf { it in installed } ?: installed.firstOrNull() ?: return null
        return modelLoadKey(folder, prefs[Prefs.NUM_THREADS], cores(), prefs[Prefs.CPU_CLUSTER], prefs[Prefs.LANGUAGE])
    }

    /**
     * Pinned while it loads: afterwards the native workers stay on the cluster. A failed load, an
     * [Error] included, must not leave the model thread pinned.
     */
    @WorkerThread
    private fun loadModel(key: ModelLoadKey): LocalTranscriber? {
        CpuPin.prepareLoad(key.cluster)
        var model: LocalTranscriber? = null
        val marker = loadMarker()
        try {
            runCatching { marker.writeText(key.model) }
            model = LocalTranscriber.create(
                File(LocalTranscriber.modelsDir(context), key.model), threadsForLoad(key.threads, key.cluster), key.language,
            )
        } finally {
            runCatching { marker.delete() }
            if (model != null) {
                CpuPin.afterLoad(key.cluster)
                // Only the workers stay pinned: this thread is unpinned now, and the next decode pins it again.
                CpuPin.afterDecode()
            } else {
                CpuPin.clear()
            }
        }
        return model
    }

    /** The key's stored count, capped to the cluster's usable cores as they are at load time. */
    @WorkerThread
    private fun threadsForLoad(threads: Int, cluster: String): Int =
        CpuClusters.cappedThreads(threads, cores(), CpuPin.maskFor(cluster)?.size)

    private fun cores(): Int = Runtime.getRuntime().availableProcessors()

    /**
     * Frees the model and the VAD for [reason] now, after the dictation that holds them, or not
     * at all ([releaseDecision]). The model thread checks again before it frees anything.
     */
    @MainThread
    private fun releaseIdleResources(reason: String) {
        when (releaseDecision(reason, destroyed, hasLoadedNative(), models.loading, dictation.holdsNative)) {
            ReleaseDecision.NOTHING -> Unit
            // Memory pressure outranks a screen-off reason that the screen coming back would drop.
            ReleaseDecision.LATER -> releaseAfterDictation = mergeDeferred(releaseAfterDictation, reason)
            ReleaseDecision.NOW -> {
                cancelIdleRelease()
                // Queued behind any load, so a release asked for during a load frees what it brought.
                submitModelTask {
                    if (destroyed) return@submitModelTask
                    if (dictation.holdsNative) {
                        // A recording started after this was queued: it keeps the models, and the
                        // release waits for its end. The idle timer's own restart covers inactivity;
                        // a screen-off release is dropped if the screen is on again, as at the end.
                        if (reason != REASON_INACTIVITY) runOnMain {
                            if (releaseAtEnd(reason, screenOn = isInteractive()) != null) releaseIdleResources(reason)
                        }
                        return@submitModelTask
                    }
                    Log.i(TAG, "Releasing native models ($reason)")
                    models.unload()
                    vadPool.release()
                    // After the last path left, idle release is the end of the keep window.
                    runOnMain { if (!destroyed) DictationRuntime.releaseOwnerIfIdle() }
                }
            }
        }
    }

    /** Starts the idle countdown again, if something is loaded and no dictation holds it. */
    @MainThread
    private fun scheduleIdleRelease() {
        cancelIdleRelease()
        val delayMs = idleReleaseDelayMs(prefs()[Prefs.IDLE_RELEASE_MINUTES], hasLoadedNative(), dictation.holdsNative) ?: return
        scheduleIdleAlarm(delayMs)
    }

    /**
     * Inexact and on elapsed time: sleep counts, and the phone isn't woken from Doze for this; the
     * release runs when it next wakes.
     */
    @MainThread
    private fun scheduleIdleAlarm(delayMs: Long) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        if (alarms == null) {
            handler.postDelayed(idleRelease, delayMs)
            return
        }
        synchronized(idleAlarmLock) {
            alarms.set(
                AlarmManager.ELAPSED_REALTIME, SystemClock.elapsedRealtime() + delayMs,
                "Budgie:idleRelease", idleAlarmListener, handler,
            )
            idleAlarmSet = true
        }
    }

    /** Runs on every state change and load, so it calls [AlarmManager] only while an alarm is set. */
    @AnyThread
    private fun cancelIdleRelease() {
        handler.removeCallbacks(idleRelease)
        synchronized(idleAlarmLock) {
            if (!idleAlarmSet) return
            idleAlarmSet = false
            context.getSystemService(AlarmManager::class.java)?.cancel(idleAlarmListener)
        }
    }

    private fun isInteractive(): Boolean = (context.getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive

    /** Messages go through the host overlay or voice screen; any thread. */
    @AnyThread
    private fun showFeedback(text: UiText, durationMs: Long = 2000L) {
        host?.showFeedback(context.text(text), durationMs)
    }

    // Callers on any thread use this hop. The action runs on the main thread.
    // Lint does not treat Handler.post as a hop onto the main thread.
    @AnyThread
    private fun runOnMain(@MainThread action: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            // The caller is already on the main thread. Lint still reads this method as @AnyThread.
            @SuppressLint("ThreadConstraint")
            action()
        } else handler.post(action)
    }

    // --- State machine ---

    /**
     * Moves to [next] on the main thread if [DictationState.enter] accepts it for [sessionId]
     * (null: any session): a legal transition, from the active session, and never a second
     * Inserting. Idle and Retry end the session. [onEnter] (the message that goes with it) runs
     * only when the transition happened.
     */
    @AnyThread
    private fun enter(next: Dictation, sessionId: Long? = null, onEnter: () -> Unit = {}) {
        runOnMain {
            val before = dictation
            val written = state.enter(next, sessionId) ?: return@runOnMain
            onEnter()
            if (written !is Dictation.Recording) {
                handler.removeCallbacks(recordingWarning)
                handler.removeCallbacks(recordingLimit)
                // A recording that ended by itself takes the Perch along. A hold opens it while Idle.
                if (before is Dictation.Recording) {
                    host?.dismissPerch()
                    host?.clearFeedback(context.text(MIC_SILENCED))
                }
            }
            // A polishing copy is still Transcribing: its network step goes on.
            if (written !is Dictation.Transcribing) clearWatchdog()
            host?.onOwnerStateChanged()
            if (written is Dictation.Idle) dictationPath = null
            if (written is Dictation.Idle || written is Dictation.Retry) {
                val waited = releaseAfterDictation
                releaseAfterDictation = null
                // The power service is asked only when a release waited for this end.
                val reason = waited?.let { releaseAtEnd(it, screenOn = isInteractive()) }
                if (reason != null) releaseIdleResources(reason) else scheduleIdleRelease()
            } else {
                cancelIdleRelease()
            }
        }
    }

    /** Applies an ending from [DictationFlow]: its state, and its message if there is one. */
    @AnyThread
    private fun conclude(outcome: Outcome, sessionId: Long?) {
        enter(outcome.next, sessionId) {
            outcome.message?.let { showFeedback(it, outcome.durationMs) }
            archiveEnding(outcome)
        }
    }

    // --- The dictation archive (only the lab flavor has one) ---

    private val archive: DictationArchive? = Store.archive(context)
    /** The current dictation, kept over its retries. Written on the main thread; null without an [archive]. */
    @Volatile private var record: DictationRecord? = null
    /** When the last stop or retry began transcribing. */
    @Volatile private var transcribingSince = 0L

    @AnyThread
    private fun recordOf(sessionId: Long): DictationRecord? = record?.takeIf { it.sessionId == sessionId }

    @MainThread
    private fun checkRecordField() {
        val checked = record ?: return
        host?.inPassword(checked::sawField)
    }

    /** An ending without an insert. A retry goes on with the same record, so a later save replaces this one. */
    @MainThread
    private fun archiveEnding(outcome: Outcome) {
        val ended = record ?: return
        if (outcome.next is Dictation.Idle) record = null
        ended.status = if (outcome.message === DictationFlow.NO_SPEECH) DictationRecord.NO_SPEECH else DictationRecord.FAILED
        ended.message = outcome.message?.let(context::text)
        // Nothing was inserted, so no insert looked for a password field.
        val place = host ?: return store(ended.apply { forbid() })
        place.inPassword { password ->
            ended.sawField(password)
            store(ended)
        }
    }

    @AnyThread
    private fun store(record: DictationRecord) {
        if (record.mayBeSaved) archive?.save(record) else archive?.delete(record.id)
    }

    /** The user discarded the dictation, so what an earlier failure saved goes too. */
    @MainThread
    private fun discardRecord() {
        val discarded = record ?: return
        record = null
        discarded.forbid()
        store(discarded)
    }

    @WorkerThread
    private fun recordSpeech(into: DictationRecord, trim: Boolean) {
        val prefs = prefs()
        val local = prefs[Prefs.USE_LOCAL]
        val cloud = prefs.transcriptionTarget()
        into.speech = mapOf(
            "local" to local,
            "provider" to if (local) null else cloud.provider?.label,
            "model" to if (local) wantedLoadKey()?.model else cloud.model,
            "language" to prefs[Prefs.LANGUAGE],
            "trim_silence" to trim,
            "live_transcription" to prefs[Prefs.LIVE_TRANSCRIPTION],
            "even_out_sound" to prefs[Prefs.CLEAN_AUDIO],
        )
    }

    // --- Network steps and the watchdog ---

    /** Main thread only: the pending watchdog of the current network step. */
    private var watchdog: Runnable? = null

    @MainThread
    private fun clearWatchdog() {
        watchdog?.let(handler::removeCallbacks)
        watchdog = null
    }

    /**
     * Starts a network step of [sessionId]: its requests go through the returned handle, so a stop
     * can cancel them. With a deadline, a watchdog stops waiting past it plus a margin, in case a
     * reply is lost; a stale step sends nothing and leaves the newer dictation's watchdog alone.
     */
    @AnyThread
    private fun startNetworkStep(sessionId: Long, deadlineMs: Long?): Http.CallHandle {
        val handle = Http.CallHandle()
        if (!state.attachCall(sessionId, handle)) handle.cancel()
        runOnMain {
            if (!state.isActive(sessionId)) return@runOnMain
            clearWatchdog()
            val delayMs = DictationFlow.watchdogDelayMs(deadlineMs) ?: return@runOnMain
            val guard = Runnable {
                watchdog = null
                if (state.isActive(sessionId) && dictation is Dictation.Transcribing) stopWaiting(UiText(R.string.no_reply_from_the_server))
            }
            watchdog = guard
            handler.postDelayed(guard, delayMs)
        }
        return handle
    }

    /** A recording started by a hold: cleaned up unless the mode is Never. */
    @MainThread
    fun startHeldRecording() {
        startRecording(cleanup = prefs().cleanupMode() != Prefs.CLEANUP_NEVER, held = true)
    }

    /**
     * A keyboard dictation uses the same Hold cleanup and Hot Bar defaults as a hold.
     * The voice screen has no Perch and no extra cleanup control.
     */
    @MainThread
    fun startKeyboardRecording() {
        DictationRuntime.takeKeyboardHost()
        startRecording(cleanup = keyboardCleansUp(prefs().cleanupMode()), held = true, path = DictationPath.KEYBOARD_VOICE_TYPING)
    }

    /**
     * Voice-screen Retry of a kept recording: drop the silent or failed audio and listen again.
     * The user stops it. A text retry still uses [retry].
     */
    @MainThread
    fun retryKeyboardRecording() {
        val retry = dictation as? Dictation.Retry ?: return
        if (!keyboardRetryListens(retry.payload)) return
        if (dictationPath != DictationPath.KEYBOARD_VOICE_TYPING) return
        val sessionId = advanceSession()
        enter(Dictation.Idle, sessionId)
        startKeyboardRecording()
    }

    /**
     * For this dictation, and remembered as the hot bar's settings say ([HotBar]) unless [remember]
     * is false (a pick on the recording menu). As spoken is for this dictation only, and the
     * cleanup mode stays as it is.
     */
    @MainThread
    fun applyPick(pick: PerchPick, remember: Boolean = true) {
        if (pick.style != null) {
            pickThisDictation = HotBar.withTone(prefs(), appThisDictation, pick)
            HotBar.rememberPick(prefs(), appThisDictation, pick, remember)
            cleanupThisDictation = pick.style is PerchStyle.Cleanup
            host?.onOwnerStateChanged()
            if (cleanupThisDictation && !prefs().postProcessingTarget().isConfigured) {
                showFeedback(UiText(R.string.ai_cleanup_is_not_set), 4000)
            }
        }
        when (val language = pick.language) {
            is PerchLanguage.Into -> pickTranslation(language.code, remember)
            PerchLanguage.Original -> {
                HotBar.rememberLanguage(prefs(), appThisDictation, null, remember)
                translateTo = null
                // An answer for the remembered language must not bring it back.
                whisperCheck?.waitingPick = null
                host?.onOwnerStateChanged()
            }
            PerchLanguage.Add, null -> Unit
        }
    }

    /**
     * Starts a recording as a hold does, then applies [pick] as letting go on it would. During a
     * recording, applies [pick] for this dictation only. False when nothing happened, so TalkBack
     * reports the action failed.
     */
    @MainThread
    fun onSpokenAction(pick: PerchPick): Boolean {
        if (dictation is Dictation.Recording) {
            applyPick(pick, remember = false)
            return dictation is Dictation.Recording
        }
        if (dictation !is Dictation.Idle) return false
        // With or without cleanup from the start, so the vibration fits.
        if (pick.style == null) startHeldRecording() else startRecording(cleanup = pick.style is PerchStyle.Cleanup, held = true)
        if (dictation !is Dictation.Recording) return false
        applyPick(pick)
        return true
    }

    /**
     * Main thread only: the answer of the `Budgie:whisper-check` lookup for one session, and an
     * English pick that waits for it.
     */
    private class WhisperCheck(val sessionId: Long) {
        var installed: Boolean? = null
        var waitingPick: String? = null
        /** False when the waiting pick came from the recording menu. */
        var waitingRemember: Boolean = true
    }
    private var whisperCheck: WhisperCheck? = null

    /** Looks for an installed multilingual Whisper on a short-lived thread; the answer comes back here. */
    @MainThread
    private fun checkWhisper(sessionId: Long): WhisperCheck {
        whisperCheck?.takeIf { it.sessionId == sessionId }?.let { return it }
        val check = WhisperCheck(sessionId)
        whisperCheck = check
        try {
            thread(name = "Budgie:whisper-check") {
                val found = try {
                    LocalTranscriber.whisperTranslators(context).isNotEmpty()
                } catch (t: Throwable) {
                    Log.w(TAG, "Looking for a Whisper model failed", t)
                    false
                }
                handler.post { whisperChecked(check, found) }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Couldn't start the Whisper lookup", t)
            check.installed = false
        }
        return check
    }

    /** Starts the Whisper lookup for a Perch English pick; the answer stays on this owner. */
    @MainThread
    fun requestWhisperCheck(sessionId: Long) {
        checkWhisper(sessionId)
    }

    @MainThread
    private fun whisperChecked(check: WhisperCheck, found: Boolean) {
        check.installed = found
        val code = check.waitingPick ?: return
        val remember = check.waitingRemember
        check.waitingPick = null
        check.waitingRemember = true
        if (destroyed) return
        val current = dictation as? Dictation.Recording
        if (current != null && current.sessionId == check.sessionId && state.isActive(check.sessionId)) {
            pickTranslation(code, remember)
            return
        }
        // A newer dictation is under way: a message about the old one would land in it.
        val now = when (val state = dictation) {
            is Dictation.Recording -> state.sessionId
            is Dictation.Transcribing -> state.sessionId
            is Dictation.Inserting -> state.sessionId
            Dictation.Idle, is Dictation.Retry -> null
        }
        if (now != null && now > check.sessionId) return
        // The recording that asked has ended: its text went out untranslated, and the user hears why.
        if (!found) {
            val (text, duration) = Translation.pickMessage(code, null)
            showFeedback(text, duration)
        } else {
            showFeedback(WHISPER_CHECK_TOO_LATE, 4000)
        }
    }

    /** Decides a language pick, or the remembered language, while recording; English without a provider asks the model folders off the main thread. */
    @MainThread
    fun pickTranslation(code: String, remember: Boolean = true) {
        val recording = dictation as? Dictation.Recording ?: return
        val aiConfigured = prefs().postProcessingTarget().isConfigured
        val known = whisperCheck?.takeIf { it.sessionId == recording.sessionId }?.installed
        when (val pick = Translation.pick(code, aiConfigured, known)) {
            Translation.Pick.CheckWhisper -> {
                val check = checkWhisper(recording.sessionId)
                // A lookup that couldn't start has answered already: decide now rather than wait for nothing.
                if (check.installed != null) pickTranslation(code, remember) else {
                    check.waitingPick = code
                    check.waitingRemember = remember
                }
            }
            Translation.Pick.Refuse -> {
                // The dictation goes on untranslated.
                val (text, duration) = Translation.pickMessage(code, null)
                showFeedback(text, duration)
            }
            is Translation.Pick.Use -> {
                // Only a language that works; the remembered one stays as it is.
                HotBar.rememberLanguage(prefs(), appThisDictation, code, remember)
                translateTo = code
                host?.onOwnerStateChanged()
                // Whisper translates the whole recording after the stop: the live parts aren't needed.
                if (pick.method == Translation.Method.WHISPER) captureSession?.live?.cancelLive()
                // The label beside the button names the language; only who translates it is news.
                if (pick.method == Translation.Method.WHISPER) {
                    val (text, duration) = Translation.pickMessage(code, pick.method)
                    showFeedback(text, duration)
                }
            }
        }
    }

    /** Drop an active recording without starting transcription. Must run on the main thread. */
    fun abortRecording(): Boolean {
        if (!dictation.recording) return false
        val sessionId = advanceSession()
        translateTo = null
        pickThisDictation = null
        cleanupThisDictation = false
        record = null
        enter(Dictation.Idle, sessionId)
        releaseRecorder()?.live?.cancelLive()
        return true
    }

    /**
     * The ✕ (or a hold in Retry): drop what was kept for the retry. [message] replaces the usual one
     * and marks a discard the user didn't ask for, which doesn't buzz.
     */
    @MainThread
    fun discardFailed(message: UiText? = null) {
        val kept = (dictation as? Dictation.Retry)?.payload ?: return
        val sessionId = advanceSession()
        translateTo = null
        pickThisDictation = null
        cleanupThisDictation = false
        if (message == null) discardRecord() else record = null
        if (message == null) haptics.play(Haptic.DISCARD)
        enter(Dictation.Idle, sessionId) {
            if (message != null) showFeedback(message, 4000)
            else showFeedback(if (kept is RetryPayload.Text) UiText(R.string.text_discarded) else UiText(R.string.recording_discarded))
        }
    }

    /**
     * Opens the microphone and starts a dictation. [cleanup]: this dictation is cleaned up;
     * [held]: a hold started it (it then vibrates with the cleanup pattern). What the hot bar
     * remembers applies to a dictation that is held or cleaned up; a plain tap stays plain.
     */
    @MainThread
    fun startRecording(cleanup: Boolean, held: Boolean = false, path: DictationPath = DictationPath.FLOATING_BUTTON) {
        if (!dictationCanStart(dictation)) return
        // Only posts a delayed check: a provider whose process died reports no change of the folder any more.
        promptSync.check()
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            showFeedback(UiText(R.string.allow_the_microphone_in_the), 3000)
            return
        }
        val readBytes = AudioRecord.getMinBufferSize(
            Audio.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
        )
        if (readBytes <= 0) {
            showFeedback(UiText(R.string.microphone_not_available), 3000)
            return
        }
        // VOICE_RECOGNITION is meant for speech recognition: no call processing on it.
        val source = if (prefs()[Prefs.MIC_SOURCE] == Prefs.MIC_RAW) MediaRecorder.AudioSource.MIC
            else MediaRecorder.AudioSource.VOICE_RECOGNITION
        val recorder = try {
            // Reads stay small, for the level and the live parts; the recorder itself holds a
            // second, so a reader that is briefly held up loses nothing.
            AudioRecord(
                source, Audio.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                maxOf(2 * readBytes, RECORDER_BUFFER_BYTES),
            )
        } catch (_: SecurityException) {
            showFeedback(UiText(R.string.microphone_not_allowed), 3000)
            return
        } catch (_: IllegalArgumentException) {
            showFeedback(UiText(R.string.microphone_not_available), 3000)
            return
        }
        val recording = recorder.state == AudioRecord.STATE_INITIALIZED && try {
            recorder.startRecording()
            recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING
        } catch (_: IllegalStateException) {
            false
        }
        if (!recording) {
            // Another app or a call holds the microphone.
            releaseQuietly(recorder)
            showFeedback(UiText(R.string.microphone_is_busy), 3000)
            return
        }

        val limitMs = recordingLimitMs(
            prefs()[Prefs.MAX_RECORDING_MINUTES],
            Runtime.getRuntime().maxMemory(),
            prefs()[Prefs.USE_LOCAL],
            prefs().transcriptionTarget().provider,
        )
        val session = CaptureSession(recorder)
        captureSession = session
        val app = host?.currentApp()
        appThisDictation = app
        cleanupThisDictation = cleanup
        translateTo = null
        pickThisDictation = if (cleanup) HotBar.startPick(prefs(), app) else null
        host?.captureTarget()
        val sessionId = advanceSession()
        dictationPath = path
        record = archive?.let {
            DictationRecord(Instant.now(), UpdateCheck.installed(context).versionName).also { new -> new.sessionId = sessionId }
        }
        checkRecordField()
        enter(Dictation.Recording(sessionId), sessionId)
        haptics.play(if (held && cleanup) Haptic.CLEANUP else Haptic.CLICK)
        handler.postDelayed(recordingLimit, limitMs)
        recordingWarningMs(limitMs)?.let { handler.postDelayed(recordingWarning, it) }
        // A model released for inactivity loads while the user speaks.
        if (prefs()[Prefs.USE_LOCAL]) ensureModelLoaded()
        val highPass = if (prefs()[Prefs.CLEAN_AUDIO]) Audio.HighPass() else null
        val showLevel = Runnable {
            session.levelPosted.set(false)
            if (captureSession !== session || !state.isActive(sessionId)) return@Runnable
            host?.setLevel(session.latestLevel)
        }
        try {
            session.thread = thread(name = "Budgie:recorder") {
                readMicrophone(session, readBytes, highPass, showLevel)
            }
            if (wantsLiveSegmenter()) {
                session.live.startLive { stillWanted -> createLiveSegmenter(sessionId, stillWanted) }
            }
        } catch (t: Throwable) {
            // Out of memory for a thread: give the microphone back instead of crashing.
            Log.e(TAG, "Couldn't start recording", t)
            if (captureSession === session) captureSession = null
            session.live.cancelLive()
            session.active.set(false)
            try { recorder.stop() } catch (_: IllegalStateException) {}
            if (session.thread == null) releaseQuietly(recorder)
            enter(Dictation.Idle, sessionId)
            showFeedback(UiText(R.string.microphone_not_available), 3000)
            return
        }
        // Last: it may stop the live parts.
        if (held || cleanup) HotBar.inUse(prefs(), app).language?.let(::pickTranslation)
    }

    /** A release that throws must not skip the message that follows it. */
    private fun releaseQuietly(recorder: AudioRecord) {
        try {
            recorder.release()
        } catch (t: Throwable) {
            Log.w(TAG, "Releasing the microphone failed", t)
        }
    }

    /**
     * The `Budgie:recorder` thread: reads whole samples, filters them, stores them and posts the
     * level. It never waits on the VAD, and it releases the recorder itself, so the recorder is
     * never freed while it is being read.
     */
    @WorkerThread
    private fun readMicrophone(session: CaptureSession, readBytes: Int, highPass: Audio.HighPass?, showLevel: Runnable) {
        val recorder = session.recorder
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            val buf = ByteArray(readBytes)
            var emptyReads = 0
            var levelAt = 0L
            var zeroRun = 0
            while (session.active.get()) {
                val got = recorder.read(buf, 0, buf.size)
                if (got < 0) {
                    Log.w(TAG, "Microphone read failed ($got)")
                    break
                }
                if (got == 0) {
                    // A recorder that returns nothing must not spin at audio priority.
                    if (++emptyReads >= MAX_EMPTY_READS) {
                        Log.w(TAG, "No audio from the microphone for $emptyReads reads")
                        break
                    }
                    Thread.sleep(EMPTY_READ_WAIT_MS)
                    continue
                }
                emptyReads = 0
                // AudioRecord copies whole frames, so this drops nothing. It only keeps a half sample
                // out of the filter, the level and the buffer; a read that did end mid-sample would
                // still shift the samples after it, which is why it must never happen.
                val whole = got and 1.inv()
                if (whole > 0) {
                    // Android doesn't end a capture that a call or another app silenced: it reads zeros.
                    val zerosBefore = zeroRun
                    zeroRun = MicLevel.zeroRun(buf, whole, zerosBefore)
                    when (MicLevel.silencedChange(zerosBefore, zeroRun)) {
                        true -> {
                            Log.w(TAG, "The microphone delivers silence")
                            handler.post {
                                if (captureSession === session && dictation.recording) showFeedback(MIC_SILENCED, DictationHost.UNTIL_CLEARED)
                            }
                        }
                        false -> {
                            Log.i(TAG, "The microphone delivers sound again")
                            // Through the same handler as the show, so it can't overtake it.
                            handler.post { host?.clearFeedback(context.text(MIC_SILENCED)) }
                        }
                        null -> Unit
                    }
                    highPass?.process(buf, whole)
                    session.live.append(buf, whole)
                    val now = SystemClock.uptimeMillis()
                    if (now - levelAt >= LEVEL_UPDATE_MS) {
                        levelAt = now
                        session.latestLevel = MicLevel.of(buf, whole)
                        // At most one update waits; it reads the latest level when it runs.
                        if (session.levelPosted.compareAndSet(false, true)) handler.post(showLevel)
                    }
                }
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Recording thread failed", t)
        } finally {
            releaseQuietly(recorder)
            // Still active: the loop ended by itself (the microphone was taken away, say by a
            // call). What was captured is transcribed.
            if (session.active.get()) {
                Log.i(TAG, "The recording ended by itself")
                handler.post { if (captureSession === session && dictation.recording) stopAndTranscribe() }
            }
        }
    }

    /** Local dictations with silence trimming are transcribed in parts while recording, unless that is switched off. */
    private fun wantsLiveSegmenter(): Boolean =
        prefs()[Prefs.USE_LOCAL] && prefs()[Prefs.TRIM_SILENCE] && prefs()[Prefs.LIVE_TRANSCRIPTION]

    /**
     * On the segmenter thread. Null when the dictation ended meanwhile, no local model is
     * installed, the capture no longer wants it ([stillWanted]: the stop gave up waiting, or it was
     * cancelled), or the pool has no VAD (its load failed, or the service is going away).
     */
    @WorkerThread
    private fun createLiveSegmenter(sessionId: Long, stillWanted: () -> Boolean): LiveSegmenter? {
        if (!state.isActive(sessionId)) return null
        if (LocalTranscriber.availableModels(context).isEmpty()) return null
        // Checked last before the pool, so a late thread doesn't hold or load the kept VAD while
        // trimming needs it.
        if (!stillWanted()) return null
        val detector = vadPool.checkout() ?: return null
        val normalize = prefs()[Prefs.CLEAN_AUDIO]
        return try {
            LiveSegmenter(detector, onClosed = { vadPool.giveBack(detector) }) { part ->
                decodeLivePart(part, normalize, sessionId)
            }
        } catch (t: Throwable) {
            vadPool.giveBack(detector)
            Log.e(TAG, "Couldn't set up live transcription", t)
            null
        }
    }

    /**
     * Queues one live part behind any model load and returns at once. The result is null when the
     * part was skipped (dictation over, cancelled, no model) and exceptional when the decode threw.
     */
    private fun decodeLivePart(part: FloatArray, normalize: Boolean, sessionId: Long): CompletableFuture<String?> {
        val result = CompletableFuture<String?>()
        val queued = submitModelTask {
            try {
                if (result.isCancelled || !state.isActive(sessionId)) {
                    result.complete(null)
                } else {
                    // Each part gets its own level, as a whole recording would.
                    if (normalize) Audio.normalize(part)
                    result.complete(decodeWithLoadedModel(part))
                }
            } catch (t: Throwable) {
                result.completeExceptionally(t)
            }
        }
        if (!queued) result.complete(null)
        return result
    }

    /** Main thread; removed by [enter] when the state leaves RECORDING. */
    private val recordingWarning = Runnable {
        if (!dictation.recording) return@Runnable
        haptics.play(Haptic.WARNING)
        showFeedback(UiText.Plural(R.plurals.seconds_left, (RECORDING_WARNING_MS / 1000).toInt()), 3000)
    }

    /** The recording limit (`max_recording_minutes`): stop and transcribe what was said so far. */
    private val recordingLimit = Runnable {
        if (!dictation.recording) return@Runnable
        stopAndTranscribe()
        showFeedback(UiText(R.string.recording_limit_reached), 2500)
    }

    /** Stop the recorder. The reader thread releases it. Join on a worker so the last buffer is not lost. */
    private fun releaseRecorder(): CaptureSession? {
        val session = captureSession ?: return null
        captureSession = null
        session.active.set(false)
        try { session.recorder.stop() } catch (_: IllegalStateException) {}
        return session
    }

    private fun joinReader(session: CaptureSession?) {
        session?.thread?.join(1000)
        if (session?.thread?.isAlive == true) Log.w(TAG, "The recorder thread is still running after the stop")
        session?.thread = null
    }

    @MainThread
    fun stopAndTranscribe() {
        if (!dictation.recording) return
        val sessionId = state.activeSession
        transcribingSince = SystemClock.elapsedRealtime()
        enter(Dictation.Transcribing(sessionId), sessionId)
        val session = releaseRecorder()
        haptics.play(Haptic.CLICK)
        val trim = prefs()[Prefs.TRIM_SILENCE]
        try {
            thread(name = "Budgie:transcribe") { transcribeCapture(session, trim, sessionId) }
        } catch (t: Throwable) {
            Log.e(TAG, "Couldn't start transcribing", t)
            session?.live?.cancelLive()
            finish(UiText(R.string.something_went_wrong), sessionId)
        }
    }

    /** The transcribe worker of [stopAndTranscribe]. */
    @WorkerThread
    private fun transcribeCapture(session: CaptureSession?, trim: Boolean, sessionId: Long) {
        var pcm: ByteArray? = null
        var segmenter: LiveSegmenter? = null
        try {
            joinReader(session)
            val audio = session?.live?.snapshot() ?: ByteArray(0)
            // Stored before waiting for the segmenter, so a hold meanwhile stops with the recording.
            if (audio.isNotEmpty()) {
                pcm = audio
                state.setPending(sessionId, RetryPayload.Audio(audio))
            }
            recordOf(sessionId)?.let {
                it.pcm = pcm
                recordSpeech(it, trim)
            }
            // Decided before the segmenter is taken, so nothing between the two can throw.
            val whisper = whisperTranslates()
            segmenter = session?.live?.takeSegmenter()
            // The copy above is what gets transcribed; a long recording isn't held twice.
            session?.live?.drop()
            val live = segmenter.takeIf { audio.isNotEmpty() && !whisper }
            if (live == null) segmenter?.cancel()
            when {
                audio.isEmpty() -> finish(UiText(R.string.no_audio_captured), sessionId)
                live != null -> transcribeLive(live, audio, sessionId)
                else -> transcribe(audio, trim, sessionId)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Transcription failed", t)
            // Whatever happened, the segmenter thread must not wait on its pump for good, holding
            // the buffer and the VAD; both cancels are no-ops for a segmenter already finished.
            session?.live?.cancelLive()
            segmenter?.cancel()
            fail(pcm, UiText(R.string.something_went_wrong_cause, t.javaClass.simpleName), sessionId)
        }
    }

    /**
     * The live path after the stop: only the last part is left to decode. If a part failed, the
     * whole recording goes through the normal path, trimmed, with the VAD the segmenter gave back.
     */
    @WorkerThread
    private fun transcribeLive(segmenter: LiveSegmenter, pcm: ByteArray, sessionId: Long) {
        val whileRecording = segmenter.partCount
        val stoppedAt = SystemClock.elapsedRealtime()
        when (val result = segmenter.finish()) {
            is LiveSegmenter.Result.Text -> {
                val waited = SystemClock.elapsedRealtime() - stoppedAt
                Log.i(TAG, "Live transcription: ${result.parts} part(s), $whileRecording while recording, $waited ms after stop")
                handleTranscriptionResult(result.text, TranscriptSource.RECOGNIZED, sessionId)
            }
            LiveSegmenter.Result.NoSpeech -> conclude(DictationFlow.noSpeech(), sessionId)
            LiveSegmenter.Result.Failed -> if (state.isActive(sessionId)) {
                Log.w(TAG, "Live transcription failed; transcribing the whole recording")
                transcribe(pcm, trim = true, sessionId = sessionId)
            }
        }
    }

    /** The screen went off during a recording ("Cancel when the screen turns off"): drop it. */
    @AnyThread
    fun cancelRecording() {
        runOnMain {
            // Announced through the button window, so TalkBack users hear it too.
            if (abortRecording()) showFeedback(UiText(R.string.screen_off_recording_cancelled), 3000)
        }
    }

    /** A tap in Retry: the kept recording or transcript goes through again, into the field tapped now. */
    @MainThread
    fun retry() {
        val kept = (dictation as? Dictation.Retry)?.payload
        if (kept == null) return
        val sessionId = advanceSession()
        host?.captureTarget()
        transcribingSince = SystemClock.elapsedRealtime()
        record?.sessionId = sessionId
        checkRecordField()
        // The payload stays on the state: a hold or the watchdog during the retry keeps it.
        enter(Dictation.Transcribing(sessionId, kept), sessionId)
        showFeedback(UiText(R.string.retrying), 1200)
        when (kept) {
            // With a language still picked it translates again; otherwise it is cleaned up again.
            is RetryPayload.Text -> handleTranscriptionResult(kept.text, TranscriptSource.KEPT_TEXT, sessionId)
            // Untrimmed: a failed transcription retries the raw recording.
            is RetryPayload.Audio -> worker(kept.pcm, sessionId) {
                recordOf(sessionId)?.let { recordSpeech(it, trim = false) }
                transcribe(kept.pcm, trim = false, sessionId = sessionId)
            }
        }
    }

    /**
     * Runs [block] on a new `Budgie:transcribe` thread. Whatever escapes it offers a retry of [pcm]
     * instead of leaving the button in Transcribing.
     */
    @AnyThread
    private fun worker(pcm: ByteArray, sessionId: Long, @WorkerThread block: () -> Unit) {
        val onFailure = { t: Throwable ->
            Log.e(TAG, "Transcription worker failed", t)
            fail(pcm, UiText(R.string.something_went_wrong_cause, t.javaClass.simpleName), sessionId)
        }
        try {
            thread(name = "Budgie:transcribe") {
                try {
                    block()
                } catch (t: Throwable) {
                    onFailure(t)
                }
            }
        } catch (t: Throwable) {
            // No memory for another thread.
            onFailure(t)
        }
    }

    /**
     * The recording on its way to text: cloud as recorded, normalized or prepared, Whisper
     * translation, or local. [pcm] is what a failure keeps, never a trimmed or normalized copy.
     */
    @WorkerThread
    private fun transcribe(pcm: ByteArray, trim: Boolean, sessionId: Long) {
        if (!state.isActive(sessionId)) return
        val prefs = prefs()
        val normalize = prefs[Prefs.CLEAN_AUDIO]
        val route = DictationFlow.route(trim, whisperTranslates(), prefs[Prefs.USE_LOCAL], normalize)
        if (route == Route.CLOUD_AS_RECORDED) return transcribeApi(pcm, pcm, sessionId)
        if (route == Route.CLOUD_NORMALIZED) {
            // PCM to PCM: no float round trip for an upload that isn't trimmed.
            val level = pcm.copyOf()
            val gain = Audio.normalizePcm(level)
            Log.i(TAG, "Normalized level: gain %.1f dB".format(20 * log10(gain)))
            // A long recording takes a moment; a hold meanwhile means nothing is sent.
            if (!state.isActive(sessionId)) return
            return transcribeApi(pcm, level, sessionId)
        }
        val samples = prepareSamples(pcm, trim, normalize) ?: return conclude(DictationFlow.noSpeech(), sessionId)
        // Trimming can take a moment.
        if (!state.isActive(sessionId)) return
        when (route) {
            Route.CLOUD_PREPARED -> transcribeApi(pcm, Audio.floatsToPcm(samples), sessionId)
            Route.WHISPER_TRANSLATION -> {
                showFeedback(UiText(R.string.translating_with_whisper), 1500)
                if (!submitModelTask { translateWithWhisper(pcm, samples, sessionId) }) fail(pcm, MODEL_TASK_REFUSED, sessionId)
            }
            Route.LOCAL -> transcribeOnPhone(pcm, samples, sessionId)
            // Sent above, before the samples were prepared.
            Route.CLOUD_AS_RECORDED, Route.CLOUD_NORMALIZED -> Unit
        }
    }

    /** Local mode never falls back to the cloud: a missing model is reported, a loading one waited for. */
    @WorkerThread
    private fun transcribeOnPhone(pcm: ByteArray, samples: FloatArray, sessionId: Long) {
        val modelAhead = models.loaded || models.loading
        if (!modelAhead && LocalTranscriber.availableModels(context).isEmpty()) {
            // A retry can't succeed without a model, so the recording isn't kept.
            fail(null, UiText(R.string.no_local_model_download_one), sessionId)
            return
        }
        ensureModelLoaded()
        if (!models.loaded && state.isActive(sessionId)) showFeedback(UiText(R.string.loading_model), 1500)
        // Queued behind the load: it runs as soon as the model is ready.
        if (!submitModelTask { transcribeLocal(pcm, samples, sessionId) }) fail(pcm, MODEL_TASK_REFUSED, sessionId)
    }

    /** Model thread. The result is reported once the decode has returned. */
    @WorkerThread
    private fun transcribeLocal(pcm: ByteArray, samples: FloatArray, sessionId: Long) {
        if (!state.isActive(sessionId)) return
        val text = try {
            decodeWithLoadedModel(samples)
        } catch (t: Throwable) {
            // Out of memory too, from a long recording with a large model: it has its own message.
            Log.e(TAG, "Local transcription failed", t)
            fail(pcm, ErrorMessages.local(t), sessionId)
            return
        }
        if (text == null) return fail(pcm, UiText(R.string.couldnt_load_the_local_model), sessionId)
        try {
            handleTranscriptionResult(text, TranscriptSource.RECOGNIZED, sessionId)
        } catch (t: Throwable) {
            // Reading the vocabulary or prompt, or setting up the cleanup request: without this the
            // button would stay in Transcribing, with no watchdog yet. Ignored once the state moved on.
            Log.e(TAG, "Handling the local transcript failed", t)
            fail(pcm, UiText(R.string.something_went_wrong_cause, t.javaClass.simpleName), sessionId)
        }
    }

    /**
     * Model thread: the recording translated into English by a multilingual Whisper. Never two
     * models in memory: when the loaded model can't translate, it is freed, a Whisper is loaded for
     * this dictation only, and the selected model is queued to load again after the insert.
     */
    @WorkerThread
    private fun translateWithWhisper(pcm: ByteArray, samples: FloatArray, sessionId: Long) {
        if (!state.isActive(sessionId)) return
        var swapped = false
        try {
            val translators = LocalTranscriber.whisperTranslators(context)
            var loadedTranslates = translateWithLoadedModel(samples)
            // The folder whose load as the model ran below; it isn't tried again as a temporary Whisper.
            var triedAsModel: String? = null
            val wanted = wantedLoadKey()?.model
            if (loadedTranslates == null && !models.loaded && wanted != null && wanted in translators) {
                // The selected model is the translator, freed meanwhile (say, while in Retry): it
                // loads as the model, so it isn't loaded once for this and again after (review round 1).
                // In cloud mode nothing loads here, and the folder stays free for the temporary path.
                if (models.loadWantedHere()) triedAsModel = wanted
                if (!state.isActive(sessionId)) return
                loadedTranslates = translateWithLoadedModel(samples)
            }
            val text = loadedTranslates ?: run {
                val whisper = translators.firstOrNull { it != triedAsModel }
                if (whisper == null) {
                    // One dictation, one failing load of a folder (review round 2).
                    val message = if (triedAsModel != null) UiText(R.string.couldnt_load_the_whisper_model)
                        else UiText(R.string.no_whisper_model_for_offline)
                    fail(pcm, message, sessionId)
                    return
                }
                swapped = true
                models.unload()
                if (!state.isActive(sessionId)) return
                translateWithTemporaryWhisper(whisper, samples, sessionId) ?: run {
                    if (state.isActive(sessionId)) fail(pcm, UiText(R.string.couldnt_load_whisper_for_translation), sessionId)
                    return
                }
            }
            handleTranscriptionResult(text, TranscriptSource.WHISPER_TRANSLATION, sessionId)
        } catch (t: Throwable) {
            Log.e(TAG, "Whisper translation failed", t)
            fail(pcm, ErrorMessages.local(t), sessionId)
        } finally {
            // Queued after this task, so the text goes in before the selected model loads again.
            if (swapped) ensureModelLoaded()
        }
    }

    /** Model thread: the loaded model's English translation, or null if it can't translate (or none is loaded). */
    @WorkerThread
    private fun translateWithLoadedModel(samples: FloatArray): String? = models.use { model ->
        model?.takeIf { it.canTranslateToEnglish }?.let {
            pinnedDecode { it.transcribe(samples, Audio.SAMPLE_RATE, translateToEnglish = true) }
        }
    }

    /**
     * Model thread: loads [folder] for one translation and frees it after. Only this task holds it,
     * and model-thread tasks are serialized, so it needs no lock. Null when it can't be loaded, or
     * when the dictation was stopped during the load (then nothing is decoded).
     */
    @WorkerThread
    private fun translateWithTemporaryWhisper(folder: String, samples: FloatArray, sessionId: Long): String? {
        val prefs = prefs()
        val cluster = prefs[Prefs.CPU_CLUSTER]
        val whisper = loadModel(
            modelLoadKey(folder, prefs[Prefs.NUM_THREADS], cores(), cluster, prefs[Prefs.LANGUAGE]),
        ) ?: return null
        try {
            if (!state.isActive(sessionId)) return null
            CpuPin.beforeDecode(cluster)
            return whisper.transcribe(samples, Audio.SAMPLE_RATE, translateToEnglish = true)
        } finally {
            // A release that throws must still leave the model thread unpinned.
            try {
                whisper.release()
            } finally {
                CpuPin.clear()
            }
        }
    }

    /** The decode on the cluster's cores; the model thread is unpinned after it, whatever happens. */
    private inline fun <T> pinnedDecode(decode: () -> T): T {
        CpuPin.beforeDecode(prefs()[Prefs.CPU_CLUSTER])
        try {
            return decode()
        } finally {
            CpuPin.afterDecode()
        }
    }

    /** Worker: [upload] (the recording as sent) to the cloud provider; a failure keeps [pcm]. */
    @WorkerThread
    private fun transcribeApi(pcm: ByteArray, upload: ByteArray, sessionId: Long) {
        val prefs = prefs()
        val target = prefs.transcriptionTarget()
        target.missingSetup?.let { missing ->
            fail(pcm, UiText(R.string.missing_set_it_in_budgie, missing), sessionId)
            return
        }
        // Custom servers too: their transcription keeps its deadline and the watchdog.
        val handle = startNetworkStep(sessionId, TranscriberClient.callTimeoutForPcm(upload.size))
        TranscriberClient.transcribe(upload, target, prefs[Prefs.LANGUAGE], handle) { result ->
            if (!state.isActive(sessionId)) return@transcribe
            when (val outcome = DictationFlow.afterCloudTranscription(result)) {
                is CloudOutcome.Transcript -> handleTranscriptionResult(outcome.text, TranscriptSource.RECOGNIZED, sessionId)
                is CloudOutcome.Failed -> fail(pcm, outcome.message, sessionId)
            }
        }
    }

    /** The recording as the model or the upload gets it: trimmed, then normalized. Null: no speech. */
    @WorkerThread
    private fun prepareSamples(pcm: ByteArray, trim: Boolean, normalize: Boolean): FloatArray? {
        val samples = if (trim) {
            val speech = trimSilence(pcm) ?: return null
            Log.i(TAG, "Trimmed silence: %.1fs -> %.1fs".format(
                pcm.size / 2 / Audio.SAMPLE_RATE.toFloat(), speech.size / Audio.SAMPLE_RATE.toFloat(),
            ))
            speech
        } else {
            Audio.pcmToFloats(pcm)
        }
        // After trimming, so the level is measured on the speech that is sent.
        if (normalize) {
            val gain = Audio.normalize(samples)
            Log.i(TAG, "Normalized level: gain %.1f dB".format(20 * log10(gain)))
        }
        return samples
    }

    /**
     * On the model thread: [samples] decoded by the loaded model, or null when none is loaded.
     * Logs how long the decode took for how much audio, never the text.
     */
    @WorkerThread
    private fun decodeWithLoadedModel(samples: FloatArray): String? = models.use { model ->
        model?.let {
            val began = SystemClock.elapsedRealtime()
            val text = pinnedDecode { it.transcribe(samples, Audio.SAMPLE_RATE) }
            val seconds = samples.size / Audio.SAMPLE_RATE.toFloat()
            Log.i(TAG, "Decoded %.1f s of audio in %d ms".format(seconds, SystemClock.elapsedRealtime() - began))
            text
        }
    }

    /** English picked on the Perch without a cleanup provider, and a multilingual Whisper installed. */
    @AnyThread
    private fun whisperTranslates(): Boolean {
        val language = translateTo ?: return false
        val aiConfigured = prefs().postProcessingTarget().isConfigured
        // With a provider the answer is AI whatever is installed: no need to look at the folders.
        val whisperInstalled = !aiConfigured && LocalTranscriber.whisperTranslators(context).isNotEmpty()
        return Translation.method(language, aiConfigured, whisperInstalled) == Translation.Method.WHISPER
    }

    /**
     * [pcm] without its silence, or null when there is no speech. Without a VAD (its load
     * failed, or the service is going away), or if the pass throws, the recording is used as it is.
     */
    @WorkerThread
    private fun trimSilence(pcm: ByteArray): FloatArray? {
        val detector = vadPool.checkout() ?: run {
            Log.w(TAG, "No VAD; the recording is used untrimmed")
            return Audio.pcmToFloats(pcm)
        }
        return try {
            SilenceTrimmer.trim(detector, pcm)
        } catch (e: Exception) {
            Log.e(TAG, "Trimming failed; the recording is used untrimmed", e)
            Audio.pcmToFloats(pcm)
        } finally {
            vadPool.giveBack(detector)
        }
    }

    // --- Results and endings (DictationFlow.kt) ---

    /** The recording ([pcm]) is kept for a retry; without one the dictation ends. */
    @AnyThread
    private fun fail(pcm: ByteArray?, message: UiText, sessionId: Long) {
        conclude(DictationFlow.stoppedWaiting(pcm?.let(RetryPayload::Audio), message), sessionId)
    }

    /** Nothing is inserted; the transcript is kept, and a tap repeats only the translation or cleanup. */
    @AnyThread
    private fun failPostProcessing(text: String, message: UiText, sessionId: Long) {
        conclude(DictationFlow.keptText(text, message), sessionId)
    }

    @AnyThread
    private fun finish(message: UiText? = null, sessionId: Long) {
        conclude(DictationFlow.finished(message), sessionId)
    }

    /**
     * A transcript of this session, from any thread (worker, model thread, OkHttp, or main for a
     * retried text): inserted, translated, cleaned up or kept, as [DictationFlow.afterTranscript] says.
     */
    @AnyThread
    private fun handleTranscriptionResult(raw: String?, source: TranscriptSource, sessionId: Long) {
        if (!state.isActive(sessionId)) return
        val words = vocabulary()
        val aiConfigured = prefs().postProcessingTarget().isConfigured
        // A kept text was recorded when it was first heard.
        if (source != TranscriptSource.KEPT_TEXT) recordOf(sessionId)?.let {
            it.source = source
            it.transcriptRaw = raw
            it.transcript = if (source == TranscriptSource.RECOGNIZED) raw?.let(words::apply) else raw
            it.transcribeMs = SystemClock.elapsedRealtime() - transcribingSince
        }
        follow(DictationFlow.afterTranscript(raw, source, translateTo, cleanupThisDictation, aiConfigured, words), words, sessionId)
    }

    @AnyThread
    private fun follow(step: TextStep, words: Vocabulary, sessionId: Long) {
        when (step) {
            is TextStep.Finish -> finish(step.message, sessionId)
            is TextStep.Insert -> deliver(step.text, sessionId, step.feedback)
            is TextStep.KeepText -> failPostProcessing(step.text, step.message, sessionId)
            is TextStep.Translate -> translate(step.text, step.language, words, sessionId)
            is TextStep.CleanUp -> askModel(step.text, currentCleanupPrompt(words, step.text), words, sessionId) { reply ->
                DictationFlow.afterCleanup(step.text, reply, words)
            }
        }
    }

    @AnyThread
    private fun translate(text: String, language: String, words: Vocabulary, sessionId: Long) {
        // Without cleanup the words stay as spoken: only errors are fixed on the way into the other language.
        val style = if (cleanupThisDictation) currentCleanupPrompt(words, text)
            else CleanupPrompts.requestPrompt(prefs(), words.promptHint(text), CleanupComposer.compose(CleanupStyle.QUICK_FIX.settings))
        val prompt = Translation.prompt(style, prefs()[Prefs.LANGUAGE], language)
        askModel(text, prompt, words, sessionId) { reply -> DictationFlow.afterTranslation(text, reply) }
    }

    /**
     * The model step of a cleanup or a translation: from here on a stop or the watchdog keeps
     * [text], not the recording. [read] turns the reply into an insert or a kept text.
     */
    @AnyThread
    private fun askModel(
        text: String, prompt: String, words: Vocabulary, sessionId: Long, read: (PostProcessor.Result) -> TextStep,
    ) {
        startPolishing(sessionId)
        state.setPending(sessionId, RetryPayload.Text(text))
        val prefs = prefs()
        val target = prefs.postProcessingTarget()
        val thinking = prefs.geminiThinkingLevel()
        // Every request the step may send; none on a custom server (a slow model on the user's computer).
        val handle = startNetworkStep(sessionId, PostProcessor.cleanupCallTimeoutMs(target, text, thinking))
        val sentAt = SystemClock.elapsedRealtime()
        val request = mapOf(
            "provider" to target.provider?.label,
            "model" to target.model,
            "thinking_level" to thinking,
            "translate_to" to translateTo,
            "system" to "${PostProcessor.TRANSCRIPT_NOTE}\n\n$prompt",
            "user" to PostProcessor.wrapTranscript(text),
        )
        recordOf(sessionId)?.cleanup = request
        PostProcessor.process(text, prompt, target, handle, thinking) { reply ->
            recordOf(sessionId)?.cleanup =
                request + mapOf("reply" to reply.text, "error" to reply.error, "ms" to SystemClock.elapsedRealtime() - sentAt)
            if (state.isActive(sessionId)) follow(read(reply), words, sessionId)
        }
    }

    /** The budgie stops pecking and preens: the text went to the cleanup or translation model. */
    @AnyThread
    private fun startPolishing(sessionId: Long) {
        runOnMain {
            val now = dictation as? Dictation.Transcribing ?: return@runOnMain
            if (now.sessionId == sessionId) enter(now.copy(isPolishing = true), sessionId)
        }
    }

    /**
     * The picked or selected prompt, then the vocabulary hint, then extra instructions. Used for cleanup
     * and, inside [Translation.prompt], for translation, so the extra text still sits before
     * the closing translate instruction.
     */
    private fun currentCleanupPrompt(words: Vocabulary, transcript: String): String =
        CleanupPrompts.requestPrompt(prefs(), words.promptHint(transcript), pickedPrompt())

    private fun pickedPrompt(): String? =
        pickThisDictation?.let { pick -> (pick.style as? PerchStyle.Cleanup)?.option?.prompt(pick.tone) }

    /** Parsed once per change of the pref (the parse is cached by the raw text). */
    private fun vocabulary(): Vocabulary = Vocabulary.parse(prefs()[Prefs.VOCABULARY])

    /**
     * A hold while transcribing, or the watchdog: the requests are cancelled, and the recording,
     * or the transcript once a cleanup or translation started, is kept for a retry. Results of the
     * abandoned session that arrive later are dropped.
     */
    @MainThread
    fun stopWaiting(message: UiText) {
        val abandoned = state.abandonTranscribing() ?: return
        // It advanced the session: like every advance, the next try may load a failed model again.
        models.forgetFailure()
        abandoned.call?.cancel()
        // No session: it has already moved on, and the transition is legal from Transcribing.
        conclude(DictationFlow.stoppedWaiting(abandoned.payload, message), null)
    }

    /** A hold while inserting frees the button from an app that doesn't answer; the insert may still land. */
    @MainThread
    fun stopInserting() {
        if (destroyed || dictation !is Dictation.Inserting) return
        advanceSession()
        enter(Dictation.Idle) { showFeedback(UiText(R.string.stopped_waiting_for_the_app), 3000) }
    }

    // --- Where the text goes: the host inserts; dictation state stays here ---

    /**
     * Inserts [text] where the dictation started. Any thread. [Dictation.Inserting] is entered
     * before the insert is posted and has no retry payload, so a hold during the insert can't
     * offer the text for a retry and insert it twice; a hold only frees the button
     * ([stopInserting]). The result is reported even then, since the text did go somewhere.
     * [feedback] replaces the message of an insert that went in.
     */
    @AnyThread
    private fun deliver(text: String, sessionId: Long, feedback: UiText? = null) {
        runOnMain {
            if (!state.isActive(sessionId)) return@runOnMain
            // Only from this session's Transcribing: a second deliver finds Inserting (or the end)
            // and must not insert the text again (review round 1).
            val before = dictation
            val fromTranscribing = before is Dictation.Transcribing && before.sessionId == sessionId
            if (fromTranscribing) enter(Dictation.Inserting(sessionId), sessionId)
            if (!fromTranscribing || dictation != Dictation.Inserting(sessionId)) {
                // A failure already posted (Retry still holds the text) or the dictation finished:
                // a second insert could double the text. Only the kind: the payload is the dictation.
                Log.w(TAG, "Insert skipped: the dictation is ${dictation.kind}")
                return@runOnMain
            }
            val inserter = host
            if (inserter == null) {
                // Without a host the text is not typed.
                finish(sessionId = sessionId)
                return@runOnMain
            }
            // Taken here: a hold during the insert frees the button for a new dictation.
            val inserted = record
            record = null
            inserter.insert(text) { result ->
                inserted?.let {
                    it.finalText = text
                    it.insertResult = result
                    it.status = if (result.inserted) DictationRecord.INSERTED else DictationRecord.NOT_INSERTED
                    it.message = feedback?.let(context::text)
                    it.sawField(result == InsertResult.PASSWORD)
                    store(it)
                }
                handler.post {
                    if (!destroyed) inserter.reportInsert(result, feedback)
                    finish(sessionId = sessionId)
                }
            }
        }
    }


    private fun prefs(): SharedPreferences = Prefs.of(context)
}

/**
 * The one process owner. Paths attach and detach. After the last detach the owner stays
 * while idle release would still keep native resources, then shuts down.
 */
internal object DictationRuntime {
    private val lock = Any()
    private val paths = LinkedHashSet<DictationPath>()
    @Volatile var owner: DictationOwner? = null
        private set

    private var floatingHost: DictationHost? = null
    private var keyboardHost: DictationHost? = null

    /**
     * The one model thread of the process, with an idle timeout so it isn't held when unused.
     * Shared by every owner and never shut down: an owner that ends queues its unload here, so
     * the next owner's load runs after it. With a thread each, the two models were in memory
     * together, and the old unload's [CpuPin.clear] unpinned the new model's workers.
     */
    val modelExecutor: ExecutorService = ThreadPoolExecutor(
        1, 1, 60L, TimeUnit.SECONDS, LinkedBlockingQueue(),
        { runnable -> Thread(runnable, CpuPin.MODEL_THREAD) },
    ).apply { allowCoreThreadTimeOut(true) }

    fun attached(path: DictationPath): Boolean = synchronized(lock) { path in paths }

    /** True while the floating button or keyboard voice typing is attached. A kept owner alone is not enough. */
    val pathAttached: Boolean get() = synchronized(lock) { paths.isNotEmpty() }

    @MainThread
    fun attachFloatingButton(context: Context, host: DictationHost): DictationOwner {
        floatingHost = host
        return attach(context, DictationPath.FLOATING_BUTTON, host)
    }

    @MainThread
    fun detachFloatingButton() = detach(DictationPath.FLOATING_BUTTON)

    /** The voice input method started. The voice screen takes the host while it shows. */
    @MainThread
    fun attachKeyboardVoiceTyping(context: Context, host: DictationHost? = null): DictationOwner {
        KeyboardVoiceTyping.bound = true
        if (host != null) keyboardHost = host
        return attach(context, DictationPath.KEYBOARD_VOICE_TYPING, host)
    }

    @MainThread
    fun showKeyboardVoiceHost(host: DictationHost) {
        keyboardHost = host
        // A dictation that already runs keeps the host that started it.
        val live = owner
        if (live != null && (keyboardHostTakesOver(live.dictation) || live.dictationPath == DictationPath.KEYBOARD_VOICE_TYPING)) {
            live.attachHost(host)
        }
    }

    @MainThread
    fun hideKeyboardVoiceHost() {
        keyboardHost = null
        val live = owner ?: return
        if (live.dictation is Dictation.Idle) live.attachHost(floatingHost)
    }

    @MainThread
    fun takeKeyboardHost() {
        keyboardHost?.let { owner?.attachHost(it) }
    }

    @MainThread
    fun takeFloatingHost() {
        floatingHost?.let { owner?.attachHost(it) }
    }

    @MainThread
    fun detachKeyboardVoiceTyping() {
        KeyboardVoiceTyping.bound = false
        keyboardHost = null
        detach(DictationPath.KEYBOARD_VOICE_TYPING)
    }

    @AnyThread
    fun loadSelectedModelNow() {
        owner?.loadSelectedModelNow()
    }

    val promptSync: PromptVocabularySync? get() = owner?.promptSync

    /** Set by the Backup and sync screen while it is in front (main thread); here, so an owner made later reports to it too. */
    var onSyncProblemChanged: (() -> Unit)? = null

    @MainThread
    private fun attach(context: Context, path: DictationPath, host: DictationHost?): DictationOwner {
        val reused: Boolean
        val live = synchronized(lock) {
            paths += path
            reused = owner != null
            owner ?: DictationOwner(context.applicationContext).also { owner = it }
        }
        if (host != null) live.attachHost(host)
        live.start()
        if (reused) live.applyModelSettings()
        live.updateFolderSync()
        return live
    }

    /**
     * After idle release, screen off, or memory pressure: shut the owner down when no path
     * remains and nothing loaded, loading, or held by a dictation.
     */
    @MainThread
    fun releaseOwnerIfIdle() {
        val live: DictationOwner
        synchronized(lock) {
            val current = owner ?: return
            if (keepDictationOwner(paths, current.hasLoadedNative(), current.loadingNative, current.dictation.holdsNative)) return
            owner = null
            live = current
        }
        floatingHost = null
        keyboardHost = null
        live.shutdown()
    }

    @MainThread
    private fun detach(path: DictationPath) {
        val remaining: Set<DictationPath>
        val live: DictationOwner?
        synchronized(lock) {
            paths -= path
            remaining = paths.toSet()
            live = owner
        }
        if (live == null) return
        if (path == DictationPath.FLOATING_BUTTON) floatingHost = null
        // Without a host while the leaving path's dictation ends: its messages belong to no screen
        // that stays, and its text must not go to the other path's editor.
        live.attachHost(null)
        live.abandonDictationOf(path)
        live.attachHost(if (path == DictationPath.FLOATING_BUTTON) keyboardHost else floatingHost)
        live.updateFolderSync()
        if (keepDictationOwner(remaining, live.hasLoadedNative(), live.loadingNative, live.dictation.holdsNative)) {
            if (remaining.isEmpty()) live.armIdleRelease()
            return
        }
        synchronized(lock) {
            if (owner !== live || paths.isNotEmpty()) return
            owner = null
        }
        floatingHost = null
        keyboardHost = null
        live.shutdown()
    }
}
