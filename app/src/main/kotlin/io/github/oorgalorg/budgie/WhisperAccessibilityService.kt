package io.github.oorgalorg.budgie

import android.annotation.SuppressLint
import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.InputMethod
import android.app.AlarmManager
import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.EditorInfo
import androidx.annotation.AnyThread
import androidx.annotation.MainThread
import androidx.annotation.RequiresApi
import androidx.annotation.WorkerThread
import androidx.core.content.ContextCompat
import io.github.oorgalorg.budgie.Prefs.cleanupMode
import io.github.oorgalorg.budgie.Prefs.geminiThinkingLevel
import io.github.oorgalorg.budgie.Prefs.overlayKeyboardOnly
import io.github.oorgalorg.budgie.Prefs.translationLanguages
import java.util.concurrent.CompletableFuture
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.math.log10

/**
 * Where the app runs: the button, the dictation from the microphone to the inserted text, and
 * the local model's lifecycle. The class name stays: renaming it turns the service off for every
 * user on update.
 */
class WhisperAccessibilityService : AccessibilityService() {

    companion object Shared {
        /** The running service: set when it connects and cleared when it is destroyed (main thread). */
        @Volatile var instance: WhisperAccessibilityService? = null; private set

        /** Called on the main thread when the service starts and when it stops; the status screens set it. */
        @Volatile var onRunningChanged: (() -> Unit)? = null

        /** Whether the user turned Budgie on in the accessibility settings, running or not. Any thread. */
        fun isEnabled(context: Context): Boolean = isListed(
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES),
            context.packageName,
            WhisperAccessibilityService::class.java.name,
        )

        private const val TAG = "Budgie"
        /** Moving from one field to the next ends input and starts it again; don't flicker in between. */
        private const val HIDE_GRACE_MS = 150L
        /** From a change on screen to the check whether the field is still there; a burst shares one check. */
        private const val FIELD_CHECK_MS = 300L
        /** The microphone level goes to the button at most this often. */
        private const val LEVEL_UPDATE_MS: Long = 50
        /** One second of 16 kHz PCM16. */
        private const val RECORDER_BUFFER_BYTES = 32_000
        /** Stop waiting for the live segmenter thread after this many milliseconds. */
        private const val SEGMENTER_JOIN_MS = 2000L
        /** Reads without audio in a row (a second of them) after which the recording counts as ended. */
        private const val MAX_EMPTY_READS = 100
        private const val EMPTY_READ_WAIT_MS = 10L
        /** An English pick whose Whisper lookup answered after its recording had ended. */
        private const val WHISPER_CHECK_TOO_LATE = "Not translated: the recording ended before Budgie had checked for a Whisper model"

    }

    // --- The dictation and its sessions (DictationState.kt) ---

    /** The dictation, its sessions and the current network step's call, behind one lock. */
    private val state = DictationState()
    private val dictation: Dictation get() = state.current
    private val destroyed: Boolean get() = state.destroyed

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
    private var cleanupThisDictation: Boolean = false

    /** The language picked or remembered for this dictation and its retry; null leaves the text as spoken. */
    @Volatile
    private var translateTo: String? = null

    /**
     * The style and tone picked on the Perch, or remembered for the app ([HotBar.startPick]), for
     * this dictation and its retry; null uses those in the settings.
     */
    @Volatile
    private var pickThisDictation: PerchPick? = null

    /** Main thread only: the app this dictation started in, which its picks are remembered for. */
    private var appThisDictation: String? = null

    // Declared before the overlay, which shares it.
    private val haptics = Haptics(this) { prefs()[Prefs.HAPTICS] }

    /** The button and its satellite windows (docs/specs/05-button-and-arc.md). */
    private val overlay = ButtonOverlay(this, haptics, object : ButtonOverlay.Host {
        override val state: Dictation get() = dictation
        override val cleanupThisDictation: Boolean get() = this@WhisperAccessibilityService.cleanupThisDictation
        override val translateTo: String? get() = this@WhisperAccessibilityService.translateTo
        override val cleanupMode: String get() = prefs().cleanupMode()
        override val pickLabel: String?
            get() = Perch.label(pickThisDictation, this@WhisperAccessibilityService.translateTo)
        override val spokenActions: List<PerchPick> get() = Perch.actions(prefs(), currentApp())
        override fun onTap() = this@WhisperAccessibilityService.onTap()
        override fun onHold() = this@WhisperAccessibilityService.onHold()
        override fun onPerchRelease(pick: PerchPick?) = this@WhisperAccessibilityService.onPerchRelease(pick)
        override fun onDiscard() = discardFailed()
        override fun onAccessibilityLongClick() = this@WhisperAccessibilityService.onAccessibilityLongClick()
        override fun onSpokenAction(pick: PerchPick): Boolean = this@WhisperAccessibilityService.onSpokenAction(pick)
        override fun evaluateVisibility() = requestEvaluate()
    })

    // --- Local model ---

    // Single worker thread with idle timeout; prevents holding a thread when idle.
    private val modelExecutor: ExecutorService = ThreadPoolExecutor(
        1, 1, 60L, TimeUnit.SECONDS, LinkedBlockingQueue(),
        { runnable -> Thread(runnable, CpuPin.MODEL_THREAD) },
    ).apply { allowCoreThreadTimeOut(true) }

    /** The service's side of [ModelHolder]; every method runs on the model thread. */
    private val modelSource = object : LocalModelSource<LocalTranscriber> {
        override fun useLocal(): Boolean = prefs()[Prefs.USE_LOCAL]
        override fun wantedKey(): ModelLoadKey? = wantedLoadKey()
        override fun load(key: ModelLoadKey): LocalTranscriber? = loadModel(key)
        override fun release(model: LocalTranscriber) = model.release()
        override fun isWhisper(model: LocalTranscriber): Boolean = model.isWhisper
        override fun afterUnload() = CpuPin.clear()
    }

    /** The loaded model, its failed-load memory and its release. */
    private val models = ModelHolder(
        submit = ::submitModelTask,
        source = modelSource,
        isDestroyed = { state.destroyed },
        onLoadSettled = { runOnMain { if (!destroyed) scheduleIdleRelease() } },
    )

    /** The one VAD for live parts and trimming, kept between dictations. */
    private val vadPool = VadPool { SileroDetector.load(SilenceTrimmer.modelFile(this)) }

    private fun hasLoadedNative(): Boolean = models.loaded || vadPool.loaded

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

    // --- When the button shows (see [TypingSignals]) ---

    private val typing = TypingSignals()
    private var imeDirty = true
    private var evaluatePosted = false
    private val evaluateVisibility = Runnable { evaluatePosted = false; updateOverlayVisibility() }
    /** Hides after [HIDE_GRACE_MS] if nothing brought the button back meanwhile. */
    private val hideAfterGrace = Runnable { updateOverlayVisibility(graceOver = true, startLookup = false) }

    /** Coalesces a burst of events into one check on the next turn of the main loop. */
    private fun requestEvaluate() {
        if (evaluatePosted) return
        evaluatePosted = true
        handler.post(evaluateVisibility)
    }

    /** Screen off, screen on and unlock; registered while the service runs (main thread). */
    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (destroyed) return
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    val prefs = prefs()
                    // A recording in a pocket is dropped.
                    if (dictation.recording && prefs[Prefs.CANCEL_ON_SCREEN_OFF]) cancelRecording()
                    if (prefs[Prefs.RELEASE_ON_SCREEN_OFF]) handler.post { releaseIdleResources(REASON_SCREEN_OFF) }
                    // The keyguard hides the button.
                    requestEvaluate()
                }
                // With a lock delay the keyguard comes up after the screen went off; "always" mode
                // follows no events, so this is its only chance to hide the button there.
                Intent.ACTION_SCREEN_ON -> requestEvaluate()
                // Keyboard and focus events around the unlock may have come while still locked.
                Intent.ACTION_USER_PRESENT -> handler.post {
                    imeDirty = true
                    requestEvaluate()
                }
            }
        }
    }

    /** Android calls it on the main thread, once per key whose value changed (null: all were cleared). */
    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
        // A null key (every pref cleared) counts as each of these.
        if (key == null || key == Prefs.OVERLAY_MODE.key || key in AppFilter.KEYS || key in HotBar.MODE_KEYS) {
            configureEvents()
            requestEvaluate()
        }
        promptSync.onPrefChanged(key)
        if (key == null || key == Prefs.IDLE_RELEASE_MINUTES.key) scheduleIdleRelease()
        // A VAD that failed to load is tried again.
        if (key == null || key == Prefs.TRIM_SILENCE.key) vadPool.retryLoad()
        // The keep-screen-on flag and the glow apply at once, mid-dictation too; D2's actions follow
        // the offered languages and the cleanup mode, and exist only while Idle.
        if (key == null || key in BUTTON_LOOK_KEYS) handler.post { if (!destroyed) overlay.render() }
        else if (key in BUTTON_ACTION_KEYS) handler.post { if (!destroyed && dictation is Dictation.Idle) overlay.render() }
        // Screens only write the model settings; the service decides what that means for the model.
        modelSyncRequest(key, prefs[Prefs.USE_LOCAL], prefs[Prefs.LAZY_MODEL_LOAD])?.let(::requestModelSync)
    }

    /** Keeps the prompts and the vocabulary the same as the file in the picked folder, if the user asked for it. */
    internal val promptSync = PromptVocabularySync(this)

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

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        // The service is on again: the notice that asked for it has done its job.
        getSystemService(NotificationManager::class.java)?.cancel(UpdateNotice.NOTIFICATION_ID)
        onRunningChanged?.invoke()
        configureEvents()
        overlay.attach()
        val screenEvents = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        ContextCompat.registerReceiver(this, screenReceiver, screenEvents, ContextCompat.RECEIVER_NOT_EXPORTED)
        prefs().registerOnSharedPreferenceChangeListener(prefsListener)
        promptSync.update()
        densityDpi = resources.configuration.densityDpi
        val displays = getSystemService(DisplayManager::class.java)
        displayRotation = displays.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: -1
        displays.registerDisplayListener(displayListener, handler)
        // Nothing else at start: with lazy load (the default) the first dictation loads the model.
        val prefs = prefs()
        if (prefs[Prefs.USE_LOCAL] && !prefs[Prefs.LAZY_MODEL_LOAD]) loadSelectedModelNow()
    }

    /**
     * Android 13+ (flagInputMethodEditor): the system says when an editor starts and stops taking
     * input, before the keyboard animates in, so "only while typing" needs no lookups into the
     * foreground app. The same input method types the text in [TextInserter]. Its callbacks come
     * on the main thread.
     */
    @RequiresApi(33)
    override fun onCreateInputMethod(): InputMethod {
        typing.hooksActive = true
        return object : InputMethod(this) {
            override fun onStartInput(attribute: EditorInfo, restarting: Boolean) {
                super.onStartInput(attribute, restarting)
                typing.onStartInput(attribute.packageName, attribute.inputType)
                requestEvaluate()
                requestFieldCheck()
            }

            override fun onFinishInput() {
                super.onFinishInput()
                typing.onFinishInput()
                requestEvaluate()
            }
        }
    }

    /** Only the events [configureEvents] asked for arrive; each may change whether the button shows. */
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || askedEvents == 0) return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) return requestFieldCheck()
        if (event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            val changes = event.windowChanges
            if (changesKeyboard(changes)) imeDirty = true
            // A window only moved or changed its title.
            else if (!followsApp || !changesFrontApp(changes)) return
            // The keyboard opened or closed: the field may have come back, or left with it.
            requestFieldCheck()
        }
        requestEvaluate()
    }

    // Main thread only; read again by [configureEvents] whenever a pref behind them changes.
    private var appFilter = AppFilter(onlyListed = false, apps = emptySet())
    private var followsApp = false
    private var askedEvents = 0

    /**
     * Reads the app list and subscribes only to the events that the mode, the list and the Android
     * version require ([wantedEvents]): none in "always" mode without a list.
     */
    private fun configureEvents() {
        val prefs = prefs()
        val onlyWhileTyping = prefs.overlayKeyboardOnly()
        val hasHooks = Build.VERSION.SDK_INT >= 33
        appFilter = AppFilter.from(prefs)
        followsApp = followsFrontApp(onlyWhileTyping, hasHooks, appFilter, HotBar.remembersByApp(prefs))
        // Not followed, it goes stale.
        if (!followsApp) frontApp = null
        askEvents(wantedEvents(onlyWhileTyping, hasHooks, followsApp, watchesField))
        imeDirty = true
    }

    private fun askEvents(events: Int) {
        askedEvents = events
        val info = serviceInfo ?: return
        info.eventTypes = events
        serviceInfo = info
    }

    /** Main thread only: whether content changes are asked for, to notice that the field disappeared. */
    private var watchesField = false

    /** Starting to watch also checks once: the field may have left just before. */
    private fun watchField(watch: Boolean) {
        if (watch == watchesField) return
        watchesField = watch
        askEvents(wantedEvents(prefs().overlayKeyboardOnly(), Build.VERSION.SDK_INT >= 33, followsApp, watch))
        if (watch) requestFieldCheck()
    }

    private val fieldLookup = CoalescedRequest()
    private val fieldCheck = Runnable { checkField() }

    /** Not put off by further events, or a screen that keeps changing would never be checked. */
    private fun requestFieldCheck() {
        if (!handler.hasCallbacks(fieldCheck)) handler.postDelayed(fieldCheck, FIELD_CHECK_MS)
    }

    /** Looks for the field on the insert thread, since that waits for the app in front. */
    private fun checkField() {
        if (destroyed || !typing.hasTextField() || !prefs().overlayKeyboardOnly()) return
        // Before 13 each evaluation asks for the focused field anyway.
        if (!typing.hooksActive) return requestEvaluate()
        if (!fieldLookup.request()) return
        val id = typing.inputId
        inserter.lookupFieldPresence(typing.inputSnapshot().first, onStart = fieldLookup::begin) { present ->
            if (present != null) handler.post {
                if (destroyed) return@post
                if (typing.onFieldLookup(id, present)) requestFieldCheck()
                requestEvaluate()
            }
        }
    }

    /** Budgie gives no spoken or haptic feedback that Android could interrupt. */
    override fun onInterrupt() = Unit

    // --- Memory pressure ---
    // Since Android 14 the system may send neither callback to a bound accessibility service;
    // there the idle timer and the screen-off release are what free the models.

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (shouldTrimModels(level)) releaseForMemory("memory trim $level")
    }

    @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
    override fun onLowMemory() {
        super.onLowMemory()
        releaseForMemory("low memory")
    }

    @MainThread
    private fun releaseForMemory(reason: String) {
        handler.post { releaseIdleResources(reason) }
    }

    /** Places or rebuilds the overlay and reads its colors again; calls super first. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (destroyed) return
        if (newConfig.densityDpi != densityDpi) {
            // Every size was computed in dp: build the overlay anew (it reads the colors again),
            // once the new metrics apply; the overlay ignores it unless it was attached.
            densityDpi = newConfig.densityDpi
            handler.post { if (!destroyed) overlay.rebuild() }
            return
        }
        // Dark mode or a new wallpaper; an open Perch has its own colors and stays.
        overlay.setColors(OverlayColors.from(this))
        // The window metrics follow the new configuration a moment later.
        handler.post { if (!destroyed) overlay.place(rotated = false) }
    }

    override fun onDestroy() {
        // Under the state lock: destroyed, a new session and Idle together (review §8.7).
        state.destroy()?.cancel()
        instance = null
        onRunningChanged?.invoke()
        translateTo = null
        pickThisDictation = null
        cleanupThisDictation = false
        cancelIdleRelease()
        // Also drops the watchdog and the recording timers.
        handler.removeCallbacksAndMessages(null)
        prefs().unregisterOnSharedPreferenceChangeListener(prefsListener)
        promptSync.stop()
        try {
            unregisterReceiver(screenReceiver)
        } catch (_: IllegalArgumentException) {
            // Never registered: the service didn't get as far as connecting.
        }
        getSystemService(DisplayManager::class.java).unregisterDisplayListener(displayListener)
        overlay.detach()
        // The reader thread releases the recorder; nothing is joined here.
        releaseRecorder()?.live?.cancelLive()
        inserter.close()
        // Straight to the executor: submitModelTask refuses work once destroyed. Tasks still
        // queued find the service destroyed and do nothing.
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
        try {
            modelExecutor.execute(freeNative)
        } catch (_: RejectedExecutionException) {
            // Practically unreachable: only onDestroy shuts the executor down, after this. The VAD
            // is closed here on the main thread because that is quick (one still in use is freed
            // when it comes back); the model is not, since only the model thread may free it.
            Log.w(TAG, "The model thread is gone; closing the VAD here")
            vadPool.close()
        }
        modelExecutor.shutdown()
        super.onDestroy()
    }

    private var densityDpi = 0

    /**
     * A 180° turn (landscape to the other landscape) changes no configuration, but moves the
     * navigation bar and the cutout to the other side.
     */
    private var displayRotation = -1
    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {}
        override fun onDisplayRemoved(displayId: Int) {}
        override fun onDisplayChanged(displayId: Int) {
            if (displayId != Display.DEFAULT_DISPLAY) return
            val rotation = getSystemService(DisplayManager::class.java).getDisplay(displayId)?.rotation ?: return
            if (rotation == displayRotation) return
            displayRotation = rotation
            // The window metrics follow the rotation a moment later.
            handler.post { if (!destroyed) overlay.place(rotated = true) }
        }
    }

    /**
     * Queues [task] on the model thread; false once destroyed or when the executor refuses it.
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
            // Rejected after shutdown, or no memory for the queue entry: either way the caller
            // must learn it, so a counted load gives its count back.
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
        val installed = LocalTranscriber.availableModels(this)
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
        try {
            model = LocalTranscriber.create(
                File(LocalTranscriber.modelsDir(this), key.model), threadsForLoad(key.threads, key.cluster), key.language,
            )
        } finally {
            if (model != null) CpuPin.afterLoad(key.cluster) else CpuPin.clear()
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
        val alarms = getSystemService(AlarmManager::class.java)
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
            getSystemService(AlarmManager::class.java)?.cancel(idleAlarmListener)
        }
    }

    private fun isInteractive(): Boolean = (getSystemService(POWER_SERVICE) as PowerManager).isInteractive

    /**
     * Shows the button per [shouldShowButton]: while recording, transcribing or offering a retry;
     * otherwise never on the lock screen or where the app list hides it ([AppFilter]), and in "only
     * while typing" mode only while a text field has input ([TypingSignals]). It is hidden, not removed, so it keeps its place; the hidden
     * window is made untouchable, or it would swallow taps meant for the app below. Driven by
     * events, with no polling.
     */
    private fun updateOverlayVisibility(graceOver: Boolean = false, startLookup: Boolean = true) {
        val onlyWhileTyping = prefs().overlayKeyboardOnly()
        val busy = dictation.overlayBusy
        // The typing state is in memory (before 13 a lookup refreshes it on the insert thread),
        // and the keyguard is an IPC: it is asked only when the button would show otherwise.
        val typingNow = onlyWhileTyping && !busy && isTyping(startLookup)
        if (followsApp && startLookup) requestFrontApp()
        refreshActions()
        val allowed = appFilter.allows(if (onlyWhileTyping) typing.inputSnapshot().first ?: frontApp else frontApp)
        val locked = !busy && allowed && (!onlyWhileTyping || typingNow) && isLocked()
        val show = shouldShowButton(
            onlyWhileTyping = onlyWhileTyping, busy = busy, locked = locked, typing = typingNow, allowedInApp = allowed,
        )
        // With the keyboard open, its closing is the event to wait for.
        watchField(show && !busy && onlyWhileTyping && typing.mayVanish() && !typing.imeVisible)
        if (show) {
            handler.removeCallbacks(hideAfterGrace)
        } else if (overlay.isShown && !graceOver) {
            // Started once: re-posting on every event could put the hide off for as long as events come.
            if (!handler.hasCallbacks(hideAfterGrace)) handler.postDelayed(hideAfterGrace, HIDE_GRACE_MS)
            return
        }
        overlay.setShown(show)
    }

    /**
     * [startLookup]: before Android 13, whether this check asks for the focused field again.
     * Events and the button's own checks do; the check a lookup's result triggers doesn't, or
     * every changed result would cost one more lookup that only confirms it.
     */
    private fun isTyping(startLookup: Boolean = true): Boolean {
        if (!typing.hooksActive && startLookup) requestLegacyFocus()
        // Also asked for a text field: it is watched only while the keyboard is closed.
        if ((typing.needsImeVisibility() || typing.hasTextField()) && imeDirty) {
            imeDirty = false
            typing.imeVisible = queryImeVisible()
        }
        return typing.isTyping()
    }

    /** At most one Android 11–12 focus lookup is queued; a burst of focus events shares it. */
    private val legacyFocusLookup = CoalescedRequest()
    /** Main thread only: the last lookup's result, so only a change evaluates the button again. */
    private var legacyFocus: FocusedInput? = null

    /**
     * Android 11–12 has no input-method callbacks: the input-focused field stands in for them.
     * Asking for it waits for the foreground app's UI thread, so it runs on the insert thread and
     * its result comes back here; until then the last known state holds, and [HIDE_GRACE_MS]
     * covers the short delay.
     */
    private fun requestLegacyFocus() {
        if (!legacyFocusLookup.request()) return
        inserter.lookupFocusedInput(onStart = legacyFocusLookup::begin) { found ->
            handler.post { applyLegacyFocus(found) }
        }
    }

    private fun applyLegacyFocus(found: FocusedInput?) {
        if (destroyed || found == legacyFocus) return
        legacyFocus = found
        if (found == null) typing.onFinishInput() else typing.onStartInput(found.app, found.inputType, found.password)
        updateOverlayVisibility(startLookup = false)
    }

    /** At most one lookup of the app in front is queued; a burst of window events shares it. */
    private val frontAppLookup = CoalescedRequest()
    /** Main thread only: the app last seen in front, while [followsApp]. */
    private var frontApp: String? = null

    /** The app a dictation would go into now: the one whose field takes input, else the one in front. */
    @MainThread
    private fun currentApp(): String? = typing.inputSnapshot().first ?: frontApp

    /** Main thread only: the app the idle button's actions were last made for. */
    private var actionsApp: String? = null

    /** TalkBack's actions name the choices other than the ones in use, which the app may decide. */
    private fun refreshActions() {
        val app = currentApp()
        if (app == actionsApp) return
        actionsApp = app
        if (dictation is Dictation.Idle && prefs()[Prefs.HOT_BAR_APPS] != null) overlay.render()
    }

    /**
     * Asking for a window's app can wait for that app, so it runs on the insert thread like the
     * focus lookup. While no app has focus (the notification shade is open) the last one stays.
     */
    private fun requestFrontApp() {
        if (!frontAppLookup.request()) return
        inserter.lookupFrontApp(onStart = frontAppLookup::begin) { found ->
            handler.post {
                if (destroyed || !followsApp || found == null || found == frontApp) return@post
                frontApp = found
                updateOverlayVisibility(startLookup = false)
            }
        }
    }

    private fun isLocked() = (getSystemService(KEYGUARD_SERVICE) as KeyguardManager).isKeyguardLocked

    /** Whether a keyboard window is on screen; needs flagRetrieveInteractiveWindows. */
    @MainThread
    private fun queryImeVisible(): Boolean = try {
        windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
    } catch (e: Exception) {
        Log.w(TAG, "Couldn't read the windows: ${e.javaClass.simpleName}")
        false
    }

    /** Messages go through the overlay; any thread. */
    @AnyThread
    private fun showFeedback(text: String, durationMs: Long = 2000L) = overlay.showFeedback(text, durationMs)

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
            val written = state.enter(next, sessionId) ?: return@runOnMain
            onEnter()
            if (written !is Dictation.Recording) {
                handler.removeCallbacks(recordingWarning)
                handler.removeCallbacks(recordingLimit)
                // The Perch belongs to a recording; one that ended by itself takes it along.
                overlay.dismissPerch()
            }
            // A polishing copy is still Transcribing: its network step goes on.
            if (written !is Dictation.Transcribing) clearWatchdog()
            showStateOnButton()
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
        enter(outcome.next, sessionId) { outcome.message?.let { showFeedback(it, outcome.durationMs) } }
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
                if (state.isActive(sessionId) && dictation is Dictation.Transcribing) stopWaiting("No reply from the server")
            }
            watchdog = guard
            handler.postDelayed(guard, delayMs)
        }
        return handle
    }

    // --- Taps, holds and the Perch (docs/specs/05-button-and-arc.md, 11-perch.md) ---

    /** The button shows the new state first; the visibility rule then decides whether it shows at all. */
    @MainThread
    private fun showStateOnButton() {
        overlay.render()
        updateOverlayVisibility(graceOver = false)
    }

    /** Idle starts a recording (cleaned up in Always), Recording stops it, Retry retries. */
    @MainThread
    private fun onTap() {
        when (dictation) {
            Dictation.Idle -> startRecording(cleanup = prefs().cleanupMode() == Prefs.CLEANUP_ALWAYS)
            is Dictation.Recording -> stopAndTranscribe()
            // Perhaps the second tap of a double tap on stop: nothing to do.
            is Dictation.Transcribing, is Dictation.Inserting -> Unit
            is Dictation.Retry -> retry()
        }
    }

    /** The hold fired for the state the press began in; from Idle it opens the Perch. */
    @MainThread
    private fun onHold() {
        when (dictation) {
            Dictation.Idle -> {
                startHeldRecording()
                val recording = dictation as? Dictation.Recording ?: return
                if (!overlay.showPerch(Perch.menu(prefs(), appThisDictation))) return
                // English may be picked without a provider: ask the model folders now, off the main thread.
                if ("en" in Translation.offered(prefs()) && !prefs().postProcessingTarget().isConfigured) checkWhisper(recording.sessionId)
            }
            is Dictation.Retry -> discardFailed()
            is Dictation.Transcribing -> {
                haptics.play(Haptic.DISCARD)
                stopWaiting("Stopped waiting")
            }
            is Dictation.Inserting -> {
                // A hung app may hold the insert; there is no payload, so nothing is inserted twice.
                haptics.play(Haptic.DISCARD)
                stopInserting()
            }
            is Dictation.Recording -> stopAndTranscribe()
        }
    }

    /** A recording started by a hold: cleaned up unless the mode is Never. */
    @MainThread
    private fun startHeldRecording() {
        startRecording(cleanup = prefs().cleanupMode() != Prefs.CLEANUP_NEVER, held = true)
    }

    /** TalkBack's double tap and hold: a hold without the Perch. */
    @MainThread
    private fun onAccessibilityLongClick() {
        // No thumb to slide with, so Idle records without the Perch (its choices are actions of the button).
        if (dictation is Dictation.Idle) startHeldRecording() else onHold()
    }

    /** The thumb let go of the Perch on [pick], or the touch was cancelled (null). */
    @MainThread
    private fun onPerchRelease(pick: PerchPick?) {
        if (dictation !is Dictation.Recording) return
        when {
            pick?.style == PerchStyle.Settings -> openSettings(MainActivity::class.java)
            pick?.language == PerchLanguage.Add -> openSettings(TranslationSettingsActivity::class.java)
            pick == null || pick == PerchPick(null) -> if (cleanupThisDictation) showFeedback("Recording with AI cleanup", 1500)
            else -> applyPick(pick)
        }
    }

    /**
     * For this dictation, and remembered as the hot bar's settings say ([HotBar]). As spoken is for
     * this dictation only, and the cleanup mode stays as it is.
     */
    @MainThread
    private fun applyPick(pick: PerchPick) {
        if (pick.style != null) {
            pickThisDictation = HotBar.withTone(prefs(), appThisDictation, pick)
            HotBar.rememberPick(prefs(), appThisDictation, pick)
            cleanupThisDictation = pick.style is PerchStyle.Cleanup
            overlay.render()
            if (cleanupThisDictation && !prefs().postProcessingTarget().isConfigured) {
                showFeedback("AI cleanup is not set up: add a provider and API key in Budgie", 4000)
            }
        }
        when (val language = pick.language) {
            is PerchLanguage.Into -> pickTranslation(language.code)
            PerchLanguage.Original -> {
                HotBar.rememberLanguage(prefs(), appThisDictation, null)
                translateTo = null
                // An answer for the remembered language must not bring it back.
                whisperCheck?.waitingPick = null
                overlay.render()
            }
            PerchLanguage.Add, null -> Unit
        }
    }

    /**
     * Starts a recording as a hold does, then applies [pick] as letting go on it would. False when
     * nothing happened (not Idle, or the microphone refused), so TalkBack reports the action failed.
     */
    @MainThread
    private fun onSpokenAction(pick: PerchPick): Boolean {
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
                    LocalTranscriber.whisperTranslators(this).isNotEmpty()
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

    @MainThread
    private fun whisperChecked(check: WhisperCheck, found: Boolean) {
        check.installed = found
        val code = check.waitingPick ?: return
        check.waitingPick = null
        if (destroyed) return
        val current = dictation as? Dictation.Recording
        if (current != null && current.sessionId == check.sessionId && state.isActive(check.sessionId)) {
            pickTranslation(code)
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
    private fun pickTranslation(code: String) {
        val recording = dictation as? Dictation.Recording ?: return
        val aiConfigured = prefs().postProcessingTarget().isConfigured
        val known = whisperCheck?.takeIf { it.sessionId == recording.sessionId }?.installed
        when (val pick = Translation.pick(code, aiConfigured, known)) {
            Translation.Pick.CheckWhisper -> {
                val check = checkWhisper(recording.sessionId)
                // A lookup that couldn't start has answered already: decide now rather than wait for nothing.
                if (check.installed != null) pickTranslation(code) else check.waitingPick = code
            }
            Translation.Pick.Refuse -> {
                // The dictation goes on untranslated.
                val (text, duration) = Translation.pickMessage(code, null)
                showFeedback(text, duration)
            }
            is Translation.Pick.Use -> {
                // Only a language that works; the remembered one stays as it is.
                HotBar.rememberLanguage(prefs(), appThisDictation, code)
                translateTo = code
                overlay.render()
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
    private fun abortRecording(): Boolean {
        if (!dictation.recording) return false
        val sessionId = advanceSession()
        translateTo = null
        pickThisDictation = null
        cleanupThisDictation = false
        enter(Dictation.Idle, sessionId)
        releaseRecorder()?.live?.cancelLive()
        return true
    }

    /** Drops the recording, then opens [screen] ("Add more" and "Settings" on the Perch). */
    @MainThread
    private fun openSettings(screen: Class<*>) {
        abortRecording()
        startActivity(Intent(this, screen).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
    }

    /** The ✕ (or a hold in Retry): drop what was kept for the retry. */
    @MainThread
    private fun discardFailed() {
        val kept = (dictation as? Dictation.Retry)?.payload ?: return
        val sessionId = advanceSession()
        translateTo = null
        pickThisDictation = null
        cleanupThisDictation = false
        haptics.play(Haptic.DISCARD)
        enter(Dictation.Idle, sessionId) {
            showFeedback(if (kept is RetryPayload.Text) "Text discarded" else "Recording discarded")
        }
    }

    /**
     * Opens the microphone and starts a dictation. [cleanup]: this dictation is cleaned up;
     * [held]: a hold started it (it then vibrates with the cleanup pattern). What the hot bar
     * remembers applies to a dictation that is held or cleaned up; a plain tap stays plain.
     */
    @MainThread
    private fun startRecording(cleanup: Boolean, held: Boolean = false) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            showFeedback("Allow the microphone in the Budgie app", 3000)
            return
        }
        val readBytes = AudioRecord.getMinBufferSize(
            Audio.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
        )
        if (readBytes <= 0) {
            showFeedback("Microphone not available", 3000)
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
            showFeedback("Microphone not allowed", 3000)
            return
        } catch (_: IllegalArgumentException) {
            showFeedback("Microphone not available", 3000)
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
            showFeedback("Microphone is busy", 3000)
            return
        }

        val limitMs = recordingLimitMs(prefs()[Prefs.MAX_RECORDING_MINUTES])
        val session = CaptureSession(recorder)
        captureSession = session
        val app = currentApp()
        appThisDictation = app
        cleanupThisDictation = cleanup
        translateTo = null
        pickThisDictation = if (cleanup) HotBar.startPick(prefs(), app) else null
        captureTarget()
        val sessionId = advanceSession()
        enter(Dictation.Recording(sessionId), sessionId)
        haptics.play(if (held && cleanup) Haptic.CLEANUP else Haptic.CLICK)
        if (limitMs != null) {
            handler.postDelayed(recordingLimit, limitMs)
            recordingWarningMs(limitMs)?.let { handler.postDelayed(recordingWarning, it) }
        }
        // A model released for inactivity loads while the user speaks.
        if (prefs()[Prefs.USE_LOCAL]) ensureModelLoaded()
        val highPass = if (prefs()[Prefs.CLEAN_AUDIO]) Audio.HighPass() else null
        val showLevel = Runnable {
            session.levelPosted.set(false)
            if (captureSession !== session || !state.isActive(sessionId)) return@Runnable
            overlay.setLevel(session.latestLevel)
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
            showFeedback("Microphone not available", 3000)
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
        if (LocalTranscriber.availableModels(this).isEmpty()) return null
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
        showFeedback("${RECORDING_WARNING_MS / 1000} seconds left", 3000)
    }

    /** The recording limit (`max_recording_minutes`): stop and transcribe what was said so far. */
    private val recordingLimit = Runnable {
        if (!dictation.recording) return@Runnable
        stopAndTranscribe()
        showFeedback("Recording limit reached", 2500)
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
        session?.thread = null
    }

    @MainThread
    private fun stopAndTranscribe() {
        if (!dictation.recording) return
        val sessionId = state.activeSession
        enter(Dictation.Transcribing(sessionId), sessionId)
        val session = releaseRecorder()
        haptics.play(Haptic.CLICK)
        val trim = prefs()[Prefs.TRIM_SILENCE]
        try {
            thread(name = "Budgie:transcribe") { transcribeCapture(session, trim, sessionId) }
        } catch (t: Throwable) {
            Log.e(TAG, "Couldn't start transcribing", t)
            session?.live?.cancelLive()
            finish("Something went wrong", sessionId)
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
            // Decided before the segmenter is taken, so nothing between the two can throw.
            val whisper = whisperTranslates()
            segmenter = session?.live?.takeSegmenter()
            // The copy above is what gets transcribed; a long recording isn't held twice.
            session?.live?.drop()
            val live = segmenter.takeIf { audio.isNotEmpty() && !whisper }
            if (live == null) segmenter?.cancel()
            when {
                audio.isEmpty() -> finish("No audio captured", sessionId)
                live != null -> transcribeLive(live, audio, sessionId)
                else -> transcribe(audio, trim, sessionId)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Transcription failed", t)
            // Whatever happened, the segmenter thread must not wait on its pump for good, holding
            // the buffer and the VAD; both cancels are no-ops for a segmenter already finished.
            session?.live?.cancelLive()
            segmenter?.cancel()
            fail(pcm, "Something went wrong (${t.javaClass.simpleName})", sessionId)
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
            LiveSegmenter.Result.NoSpeech -> fail(pcm, "No speech detected", sessionId)
            LiveSegmenter.Result.Failed -> if (state.isActive(sessionId)) {
                Log.w(TAG, "Live transcription failed; transcribing the whole recording")
                transcribe(pcm, trim = true, sessionId = sessionId)
            }
        }
    }

    /** The screen went off during a recording ("Cancel when the screen turns off"): drop it. */
    @AnyThread
    private fun cancelRecording() {
        runOnMain {
            // Announced through the button window, so TalkBack users hear it too.
            if (abortRecording()) showFeedback("Screen off: recording cancelled", 3000)
        }
    }

    /** A tap in Retry: the kept recording or transcript goes through again, into the field tapped now. */
    @MainThread
    private fun retry() {
        val kept = (dictation as? Dictation.Retry)?.payload
        if (kept == null) {
            enter(Dictation.Idle)
            return
        }
        val sessionId = advanceSession()
        captureTarget()
        // The payload stays on the state: a hold or the watchdog during the retry keeps it.
        enter(Dictation.Transcribing(sessionId, kept), sessionId)
        showFeedback("Retrying…", 1200)
        when (kept) {
            // With a language still picked it translates again; otherwise it is cleaned up again.
            is RetryPayload.Text -> handleTranscriptionResult(kept.text, TranscriptSource.KEPT_TEXT, sessionId)
            // Untrimmed: if the VAD heard no speech, the user wants the raw audio tried.
            is RetryPayload.Audio -> worker(kept.pcm, sessionId) { transcribe(kept.pcm, trim = false, sessionId = sessionId) }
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
            fail(pcm, "Something went wrong (${t.javaClass.simpleName})", sessionId)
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
        val samples = prepareSamples(pcm, trim, normalize) ?: return fail(pcm, DictationFlow.NO_SPEECH, sessionId)
        // Trimming can take a moment.
        if (!state.isActive(sessionId)) return
        when (route) {
            Route.CLOUD_PREPARED -> transcribeApi(pcm, Audio.floatsToPcm(samples), sessionId)
            Route.WHISPER_TRANSLATION -> {
                showFeedback("Translating with Whisper…", 1500)
                submitModelTask { translateWithWhisper(pcm, samples, sessionId) }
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
        if (!modelAhead && LocalTranscriber.availableModels(this).isEmpty()) {
            // A retry can't succeed without a model, so the recording isn't kept.
            fail(null, "No local model. Download one in the Budgie app.", sessionId)
            return
        }
        ensureModelLoaded()
        if (!models.loaded && state.isActive(sessionId)) showFeedback("Loading model…", 1500)
        // Queued behind the load: it runs as soon as the model is ready.
        submitModelTask { transcribeLocal(pcm, samples, sessionId) }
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
        if (text == null) return fail(pcm, "Couldn't load the local model", sessionId)
        try {
            handleTranscriptionResult(text, TranscriptSource.RECOGNIZED, sessionId)
        } catch (t: Throwable) {
            // Reading the vocabulary or prompt, or setting up the cleanup request: without this the
            // button would stay in Transcribing, with no watchdog yet. Ignored once the state moved on.
            Log.e(TAG, "Handling the local transcript failed", t)
            fail(pcm, "Something went wrong (${t.javaClass.simpleName})", sessionId)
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
            val translators = LocalTranscriber.whisperTranslators(this)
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
                    val message = if (triedAsModel != null) "Couldn't load the Whisper model for translation"
                        else "No Whisper model for offline translation"
                    fail(pcm, message, sessionId)
                    return
                }
                swapped = true
                models.unload()
                if (!state.isActive(sessionId)) return
                translateWithTemporaryWhisper(whisper, samples, sessionId) ?: run {
                    if (state.isActive(sessionId)) fail(pcm, "Couldn't load Whisper for translation", sessionId)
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
        CpuPin.prepareLoad(cluster)
        val whisper = try {
            val threads = threadsForLoad(prefs[Prefs.NUM_THREADS], cluster)
            LocalTranscriber.create(File(LocalTranscriber.modelsDir(this), folder), threads, prefs[Prefs.LANGUAGE])
        } catch (t: Throwable) {
            // create catches only exceptions: an Error must not leave the thread pinned.
            CpuPin.clear()
            throw t
        }
        if (whisper == null) {
            CpuPin.clear()
            return null
        }
        try {
            CpuPin.afterLoad(cluster)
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
            fail(pcm, "Set the $missing in Budgie", sessionId)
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
        var samples = Audio.pcmToFloats(pcm)
        if (trim) {
            val speech = trimSilence(samples) ?: return null
            Log.i(TAG, "Trimmed silence: %.1fs -> %.1fs".format(
                samples.size / Audio.SAMPLE_RATE.toFloat(), speech.size / Audio.SAMPLE_RATE.toFloat(),
            ))
            samples = speech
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
        val whisperInstalled = !aiConfigured && LocalTranscriber.whisperTranslators(this).isNotEmpty()
        return Translation.method(language, aiConfigured, whisperInstalled) == Translation.Method.WHISPER
    }

    /**
     * [samples] without their silence, or null when there is no speech. Without a VAD (its load
     * failed, or the service is going away), or if the pass throws, the recording is used as it is.
     */
    @WorkerThread
    private fun trimSilence(samples: FloatArray): FloatArray? {
        val detector = vadPool.checkout() ?: run {
            Log.w(TAG, "No VAD; the recording is used untrimmed")
            return samples
        }
        return try {
            SilenceTrimmer.trim(detector, samples)
        } catch (e: Exception) {
            Log.e(TAG, "Trimming failed; the recording is used untrimmed", e)
            samples
        } finally {
            vadPool.giveBack(detector)
        }
    }

    // --- Results and endings (DictationFlow.kt) ---

    /** The recording ([pcm]) is kept for a retry; without one the dictation ends. */
    @AnyThread
    private fun fail(pcm: ByteArray?, message: String, sessionId: Long) {
        conclude(DictationFlow.stoppedWaiting(pcm?.let(RetryPayload::Audio), message), sessionId)
    }

    /** Nothing is inserted; the transcript is kept, and a tap repeats only the translation or cleanup. */
    @AnyThread
    private fun failPostProcessing(text: String, message: String, sessionId: Long) {
        conclude(DictationFlow.keptText(text, message), sessionId)
    }

    @AnyThread
    private fun finish(message: String? = null, sessionId: Long) {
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
        follow(DictationFlow.afterTranscript(raw, source, translateTo, cleanupThisDictation, aiConfigured, words), words, sessionId)
    }

    @AnyThread
    private fun follow(step: TextStep, words: Vocabulary, sessionId: Long) {
        when (step) {
            is TextStep.Finish -> finish(step.message, sessionId)
            is TextStep.Insert -> deliver(step.text, sessionId, step.feedback)
            is TextStep.KeepText -> failPostProcessing(step.text, step.message, sessionId)
            is TextStep.Translate -> translate(step.text, step.language, words, sessionId)
            is TextStep.CleanUp -> askModel(step.text, currentCleanupPrompt(words), words, sessionId) { reply ->
                DictationFlow.afterCleanup(step.text, reply, words)
            }
        }
    }

    @AnyThread
    private fun translate(text: String, language: String, words: Vocabulary, sessionId: Long) {
        // Without cleanup the words stay as spoken: only errors are fixed on the way into the other language.
        val style = if (cleanupThisDictation) currentCleanupPrompt(words)
            else CleanupPrompts.requestPrompt(prefs(), words.promptHint(), CleanupComposer.compose(CleanupStyle.QUICK_FIX.settings))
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
        PostProcessor.process(text, prompt, target, handle, thinking) { reply ->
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
    private fun currentCleanupPrompt(words: Vocabulary = vocabulary()): String =
        CleanupPrompts.requestPrompt(prefs(), words.promptHint(), pickedPrompt())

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
    private fun stopWaiting(message: String) {
        val abandoned = state.abandonTranscribing() ?: return
        // It advanced the session: like every advance, the next try may load a failed model again.
        models.forgetFailure()
        abandoned.call?.cancel()
        // No session: it has already moved on, and the transition is legal from Transcribing.
        conclude(DictationFlow.stoppedWaiting(abandoned.payload, message), null)
    }

    /** A hold while inserting frees the button from an app that doesn't answer; the insert may still land. */
    @MainThread
    private fun stopInserting() {
        if (destroyed || dictation !is Dictation.Inserting) return
        advanceSession()
        enter(Dictation.Idle) { showFeedback("Stopped waiting for the app", 3000) }
    }

    // --- Where the text goes (docs/specs/01-text-insertion.md) ---

    /**
     * Owns the insert thread, the captured field and every accessibility call into the target app.
     * An insert reads the hooks' state (Android 13+) on the insert thread when it runs.
     */
    private val inserter = TextInserter(this, ::hooksInput)

    /**
     * The hooks' (app, password) now, from one snapshot, or (null, false) without the hooks: before
     * Android 13 the typing state comes from the last focus lookup, which stops while the button is
     * busy, so the inserter asks for the focused field instead.
     */
    private fun hooksInput(): Pair<String?, Boolean> =
        if (typing.hooksActive) typing.inputSnapshot() else null to false

    /**
     * Main thread, when a recording starts or a retry is tapped (the user taps where the text
     * should go now). The hooks' state is taken here, not when the capture runs on the insert
     * thread: behind an insert to an app that hangs, input may have moved to another field by then.
     */
    private fun captureTarget() {
        inserter.captureTarget(hooksInput())
    }

    /**
     * Inserts [text] where the dictation started. Any thread. [Dictation.Inserting] is entered
     * before the insert is posted and has no retry payload, so a hold during the insert can't
     * offer the text for a retry and insert it twice; a hold only frees the button
     * ([stopInserting]). The result is reported even then, since the text did go somewhere.
     * [feedback] replaces the message of an insert that went in.
     */
    @AnyThread
    private fun deliver(text: String, sessionId: Long, feedback: String? = null) {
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
            inserter.insert(text) { result ->
                handler.post {
                    if (!destroyed) reportInsert(result, feedback)
                    finish(sessionId = sessionId)
                }
            }
        }
    }

    private fun reportInsert(result: InsertResult, feedback: String?) {
        val (message, durationMs) = insertMessage(result, feedback)
        message?.let { showFeedback(it, durationMs) }
    }

    private fun prefs(): SharedPreferences = Prefs.of(this)
}

/** Keep a retry payload that [DictationState.setPending] stored after [next] was built. */
internal fun keepPayload(current: Dictation, next: Dictation): Dictation {
    if (current is Dictation.Transcribing && next is Dictation.Transcribing && current.sessionId == next.sessionId) {
        return next.copy(payload = current.payload ?: next.payload)
    }
    return next
}

/** How long a recording may run, or null without a limit (0 minutes). */
internal fun recordingLimitMs(minutes: Int): Long? = if (minutes > 0) minutes * 60_000L else null

/** When the "seconds left" warning comes; none for a limit too short to need one. */
internal fun recordingWarningMs(limitMs: Long): Long? =
    if (limitMs > 2 * RECORDING_WARNING_MS) limitMs - RECORDING_WARNING_MS else null

internal const val RECORDING_WARNING_MS = 30_000L

/** Return true when Android memory pressure requires release of idle native models. */
@Suppress("DEPRECATION")
internal fun shouldTrimModels(level: Int): Boolean =
    level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
        level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
        level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL

/** Whether [setting] (ENABLED_ACCESSIBILITY_SERVICES: "pkg/cls:pkg/.Cls:…") lists this component. */
internal fun isListed(setting: String?, packageName: String, className: String): Boolean {
    if (setting.isNullOrEmpty()) return false
    return setting.split(':').any { entry ->
        val slash = entry.indexOf('/')
        if (slash <= 0 || slash == entry.lastIndex) return@any false
        val pkg = entry.substring(0, slash)
        val cls = entry.substring(slash + 1)
        // The short form names the class relative to the entry's own package.
        pkg == packageName && (if (cls.startsWith('.')) pkg + cls else cls) == className
    }
}
