package io.github.oorgalorg.budgie

import android.annotation.SuppressLint
import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.InputMethod
import android.animation.ValueAnimator
import android.app.AlarmManager
import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks2
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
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
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.annotation.AnyThread
import androidx.annotation.MainThread
import androidx.annotation.RequiresApi
import androidx.annotation.WorkerThread
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.core.view.accessibility.AccessibilityViewCommand
import androidx.core.view.isVisible
import io.github.oorgalorg.budgie.Prefs.buttonPosition
import io.github.oorgalorg.budgie.Prefs.cleanupMode
import io.github.oorgalorg.budgie.Prefs.geminiThinkingLevel
import io.github.oorgalorg.budgie.Prefs.overlayKeyboardOnly
import io.github.oorgalorg.budgie.Prefs.putButtonPosition
import io.github.oorgalorg.budgie.Prefs.translationLanguages
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutorService
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.log10

class WhisperAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile var instance: WhisperAccessibilityService? = null
            private set

        /** True when the user turned this service on in the accessibility settings (running or not). */
        fun isEnabled(context: Context): Boolean {
            val self = ComponentName(context, WhisperAccessibilityService::class.java)
            return Settings.Secure.getString(
                context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            ).orEmpty().split(':').any { ComponentName.unflattenFromString(it) == self }
        }

        /** Called on the main thread when the service starts or stops; MainActivity uses it to refresh its status. */
        var onRunningChanged: (() -> Unit)? = null
        private const val TAG = "Budgie"
        /** Ends the message of a failure that left something to retry. */
        private const val RETRY_HINT = "\nTap to retry, ✕ to discard"
        private const val BTN_DP = 44
        private const val PAD_DP = 8
        private const val MARGIN_DP = 8
        private const val TAP_THRESHOLD_DP = 10
        /** The window of the button: the button plus room for its shadow. */
        private const val BUTTON_WINDOW_DP = 56
        private const val FEEDBACK_GAP_DP = 8
        private const val HOLD_RING_DP = 128
        private const val DISCARD_DP = 36
        /** The window of the ✕: 48 dp, the minimum touch target, around the 36 dp circle. */
        private const val DISCARD_TOUCH_DP = 48
        /** Taps are shorter than this, so the hold ring doesn't flash on every tap. */
        private const val HOLD_RING_DELAY_MS = 150L
        /**
         * How long the button must be held. Longer than Android's long-press timeout (~0.4 s), so
         * the ring visibly fills before the hold triggers.
         */
        private const val HOLD_MS = 800L
        /** Moving from one field to the next ends input and starts it again; don't flicker in between. */
        private const val HIDE_GRACE_MS = 150L
        private const val LEVEL_UPDATE_MS = 50L
        private const val REASON_SCREEN_OFF = "screen off"
        private const val REASON_INACTIVITY = "inactivity"
        /** One second of 16 kHz PCM16. */
        private const val RECORDER_BUFFER_BYTES = 32_000
        /** Past a request's own deadline, how long [startNetworkStep]'s watchdog still waits. */
        private const val WATCHDOG_MARGIN_MS = 15_000L
        /** Stop waiting for the live segmenter thread after this many milliseconds. */
        private const val SEGMENTER_JOIN_MS = 2000L
        /** Reads without audio in a row (a second of them) after which the recording counts as ended. */
        private const val MAX_EMPTY_READS = 100
        private const val EMPTY_READ_WAIT_MS = 10L

        // Fixed, because they carry meaning; everything else comes from [OverlayColors].
        internal const val COLOR_RECORDING = 0xFFE5484D.toInt()
        internal const val COLOR_RECORDING_CLEANUP = 0xFF8B5CF6.toInt()
        private const val COLOR_RETRY = 0xFFF59E0B.toInt()
        private const val COLOR_ON_FIXED = 0xFFFFFFFF.toInt()
    }

    /**
     * Retry: the recording (or, after a failed cleanup or translation, its transcript) is kept;
     * tap retries, the ✕ next to it (or a long press) discards it. Transcribing: holding the
     * button stops waiting ([stopWaiting]). Inserting has no retry payload. Written under
     * [sessionLock]: by [enter] on the main thread, and by [setPending] on worker threads.
     */
    @Volatile private var dictation: Dictation = Dictation.Idle
    @Volatile private var destroyed = false
    private val nextSessionId = AtomicLong(0L)
    @Volatile private var activeSessionId = 0L

    private val sessionLock = Any()
    private fun advanceSession(): Long = synchronized(sessionLock) {
        // Each dictation and each retry may try a model that failed to load once more.
        failedLoad = null
        nextSessionId.incrementAndGet().also { activeSessionId = it }
    }
    private fun isSessionActive(sessionId: Long): Boolean = !destroyed && activeSessionId == sessionId

    /** A callback that lost the race against a newer dictation can't overwrite its retry payload. */
    private fun setPending(sessionId: Long, payload: RetryPayload) = synchronized(sessionLock) {
        val current = dictation
        if (isSessionActive(sessionId) && current is Dictation.Transcribing && current.sessionId == sessionId) {
            dictation = current.copy(payload = payload)
        }
    }
    /** The requests of the current network step, so [stopWaiting] can cancel them. */
    @Volatile private var activeCall: Http.CallHandle? = null
    /** Main thread only: stops waiting if a network step outlives its deadline. */
    private var watchdog: Runnable? = null
    private var overlayView: FrameLayout? = null
    /** The pending hold of the current button window, so [removeOverlay] can cancel it. */
    private var overlayLongPress: Runnable? = null
    private var button: ImageView? = null
    /** The animated budgie on the button while recording and transcribing; the [button] shows it otherwise. */
    private var budgie: BudgieView? = null
    private var languageBadge: TextView? = null
    /** Wallpaper or Budgie colors; read in [onServiceConnected] and on every configuration change. */
    private lateinit var colors: OverlayColors
    private var feedbackView: TextView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var feedbackLayoutParams: WindowManager.LayoutParams? = null
    private var holdRing: HoldRingView? = null
    private var holdRingParams: WindowManager.LayoutParams? = null
    private var holdRingAnimator: ValueAnimator? = null
    private var holdRingFading = false
    private var discardView: TextView? = null
    private var discardParams: WindowManager.LayoutParams? = null
    /** One per screen edge; see [EdgeGlowView]. */
    private var edgeGlows: List<EdgeGlowView> = emptyList()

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
    private var edgeGlowParams: List<WindowManager.LayoutParams> = emptyList()
    /** Tracks satellite overlay windows currently attached to WindowManager. */
    private val attachedWindows = HashSet<View>()
    private val handler = Handler(Looper.getMainLooper())
    private val hideFeedback = Runnable {
        feedbackView?.animate()?.alpha(0f)?.setDuration(180)?.withEndAction {
            feedbackView?.visibility = View.GONE
            detachWindow(feedbackView)
        }?.start()
    }

    // Edge and height of the button in the current orientation, read from [Prefs.buttonPosition].
    private var onRightEdge = true
    private var yFraction = 0.5f

    /**
     * Whether the current dictation (and its retry) is cleaned up by the chat model: always in
     * "always" mode, and in "hold" mode when the recording was started by holding the button.
     */
    @Volatile private var cleanupThisDictation = false

    /** Target language of the current dictation (and its retry), picked on the arc; null = no translation. */
    @Volatile private var translateTo: String? = null

    private var radialMenu: RadialMenuView? = null
    private var radialParams: WindowManager.LayoutParams? = null
    private var arcChoices: List<ArcChoice> = emptyList()

    // Single worker thread with idle timeout; prevents holding a thread when idle.
    private val modelExecutor: ExecutorService = ThreadPoolExecutor(
        1, 1, 60L, TimeUnit.SECONDS, LinkedBlockingQueue(),
        { runnable -> Thread(runnable, CpuPin.MODEL_THREAD) },
    ).apply { allowCoreThreadTimeOut(true) }
    // Only the model thread takes it today; it guards the model against a caller on another thread.
    private val transcriberLock = Any()
    @Volatile private var localTranscriber: LocalTranscriber? = null
    private val pendingLoads = AtomicInteger()
    private val modelLoading get() = pendingLoads.get() > 0

    /** The one VAD for live parts and trimming, kept between dictations. */
    private val vadPool = VadPool { SileroDetector.load(SilenceTrimmer.modelFile(this)) }

    private fun hasLoadedNative(): Boolean = localTranscriber != null || vadPool.loaded

    private val idleRelease = Runnable {
        releaseIdleResources(REASON_INACTIVITY)
    }

    /**
     * True while [idleAlarmListener] is set with AlarmManager. [cancelIdleRelease] runs on every
     * state change and every load, from several threads, and makes its binder call only then.
     * Guarded by [idleAlarmLock], which also keeps a set and a cancel from crossing.
     */
    private var idleAlarmSet = false
    private val idleAlarmLock = Any()

    private val idleAlarmListener = AlarmManager.OnAlarmListener {
        synchronized(idleAlarmLock) { idleAlarmSet = false }
        idleRelease.run()
    }

    /** Main thread only: a release asked for during a dictation, done when it ends ([enter]). */
    private var releaseAfterDictation: String? = null

    /**
     * Main thread only. Checks the state again on the model thread: a recording that started after
     * this was queued keeps the model. [ensureModelLoaded] covers a recording that starts while it
     * unloads. During a dictation the release waits for its end.
     */
    private fun releaseIdleResources(reason: String) {
        // A load that is queued or running counts: the task below then runs after it and frees
        // what it loaded (screen off or a memory trim during a load).
        if (destroyed || (!hasLoadedNative() && !modelLoading)) return
        if (dictation.holdsNative) {
            // An idle timer that fires just as a dictation starts has nothing to catch up on.
            if (reason != REASON_INACTIVITY) releaseAfterDictation = reason
            return
        }
        cancelIdleRelease()
        submitModelTask {
            if (!destroyed && !dictation.holdsNative) {
                Log.i(TAG, "Releasing native models ($reason)")
                unloadModel()
                vadPool.release()
            }
        }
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

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    if (dictation.recording && prefs()[Prefs.CANCEL_ON_SCREEN_OFF]) cancelRecording()
                    if (prefs()[Prefs.RELEASE_ON_SCREEN_OFF]) handler.post { releaseIdleResources(REASON_SCREEN_OFF) }
                    requestEvaluate()
                }
                // With a lock delay the keyguard engages after SCREEN_OFF; check again when the
                // screen comes back, or "always" mode (which follows no events) shows the button on it.
                Intent.ACTION_SCREEN_ON -> requestEvaluate()
                // Keyboard and focus events around unlocking can arrive while still locked.
                Intent.ACTION_USER_PRESENT -> handler.post { imeDirty = true; requestEvaluate() }
            }
        }
    }

    /** Android calls it on the main thread, once per key whose value changed (null: all were cleared). */
    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
        when (key) {
            Prefs.OVERLAY_MODE.key -> handler.post { configureEvents(); requestEvaluate() }
            Prefs.IDLE_RELEASE_MINUTES.key -> handler.post { scheduleIdleRelease() }
            Prefs.TRIM_SILENCE.key -> vadPool.retryLoad()
        }
        // Screens only write the model settings; the service decides what that means for the model.
        modelSyncRequest(key, prefs[Prefs.USE_LOCAL], prefs[Prefs.LAZY_MODEL_LOAD])?.let(::requestModelSync)
    }

    /** Main thread only: the model sync asked for in this turn of the main loop, merged. */
    private var pendingSync: ModelSyncRequest? = null
    private val postedSync = Runnable {
        val request = pendingSync
        pendingSync = null
        if (request != null && !destroyed) syncModel(request.allowLoad)
    }

    /** Merges the requests of one turn (a preset writing several keys in one edit) into one sync. */
    @MainThread
    private fun requestModelSync(request: ModelSyncRequest) {
        val first = pendingSync == null
        pendingSync = pendingSync.merge(request)
        if (first) handler.post(postedSync)
    }

    private val dp get() = resources.displayMetrics.density

    /**
     * The screen without the status bar, the navigation bar (wherever it sits: at the bottom, or
     * at the side in landscape) and display cutouts. The button and its messages stay inside it,
     * so they never cover the system's back, home and recents buttons.
     */
    private val safeArea: Rect get() = screenLayout().safe

    /** [safe]: see [safeArea]. One read of the window metrics (an IPC) gives both. */
    private class ScreenLayout(val safe: Rect, val landscape: Boolean)

    private fun screenLayout(): ScreenLayout {
        val metrics = windowManager().currentWindowMetrics
        val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
            WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
        )
        val bounds = metrics.bounds
        val safe = Rect(bounds).apply {
            left += insets.left; top += insets.top; right -= insets.right; bottom -= insets.bottom
        }
        return ScreenLayout(safe, bounds.width() > bounds.height())
    }

    /** Overlay windows are placed in screen coordinates, the same ones [safeArea] uses. */
    private fun WindowManager.LayoutParams.inScreenCoordinates() = apply {
        flags = flags or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        setFitInsetsTypes(0)
    }

    override fun onServiceConnected() {
        instance = this
        // The service is on again: the update notice asking for that is done.
        getSystemService(NotificationManager::class.java)?.cancel(UpdateNotice.NOTIFICATION_ID)
        onRunningChanged?.invoke()
        configureEvents()
        colors = OverlayColors.from(this)
        showOverlay()
        ContextCompat.registerReceiver(
            this, screenReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        prefs().registerOnSharedPreferenceChangeListener(prefsListener)
        densityDpi = resources.configuration.densityDpi
        getSystemService(DisplayManager::class.java).let {
            // The rotation the overlay was just placed for, so the first event doesn't place it again.
            displayRotation = it.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: -1
            it.registerDisplayListener(displayListener, handler)
        }
        if (prefs()[Prefs.USE_LOCAL] && !prefs()[Prefs.LAZY_MODEL_LOAD]) loadSelectedModelNow()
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
            }

            override fun onFinishInput() {
                super.onFinishInput()
                typing.onFinishInput()
                requestEvaluate()
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return
        if (!prefs().overlayKeyboardOnly()) return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            val changes = event.windowChanges
            val mask = AccessibilityEvent.WINDOWS_CHANGE_ADDED or AccessibilityEvent.WINDOWS_CHANGE_REMOVED
            if (changes != 0 && (changes and mask) == 0) return
            imeDirty = true
        }
        requestEvaluate()
    }

    /**
     * Subscribe only to the events the active mode and Android version require.
     * In always mode, disable events because the button does not depend on focus.
     */
    private fun configureEvents() {
        val info = serviceInfo ?: return
        info.eventTypes = if (!prefs().overlayKeyboardOnly()) {
            0
        } else if (Build.VERSION.SDK_INT >= 33) {
            AccessibilityEvent.TYPE_WINDOWS_CHANGED
        } else {
            AccessibilityEvent.TYPE_WINDOWS_CHANGED or AccessibilityEvent.TYPE_VIEW_FOCUSED or
                AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        }
        serviceInfo = info
        imeDirty = true
    }

    override fun onInterrupt() {}

    /**
     * Since Android 14 the system sends an app only `TRIM_MEMORY_UI_HIDDEN` and
     * `TRIM_MEMORY_BACKGROUND`, and a bound accessibility service is rarely a background
     * process: there this may never ask for a release, and the idle timer and the screen-off
     * release are what free the models.
     */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (shouldTrimModels(level)) releaseForMemory("memory trim $level")
    }

    /**
     * The older signal for the same pressure, sent when no background process is left to stop.
     * It is deprecated like the trim levels above and newer Android versions may not send it
     * either; where it comes, it frees the models the same way.
     */
    @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
    override fun onLowMemory() {
        super.onLowMemory()
        releaseForMemory("low memory")
    }

    private fun releaseForMemory(reason: String) {
        handler.post { releaseIdleResources(reason) }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Display size changed: every window size was computed in dp, so build the overlay anew.
        if (newConfig.densityDpi != densityDpi) {
            densityDpi = newConfig.densityDpi
            handler.post { rebuildOverlay() }
            return
        }
        // Window metrics are updated after the configuration callback.
        handler.post {
            // Dark mode or a new wallpaper changes the colors.
            colors = OverlayColors.from(this)
            applyColors()
            placeOverlay()
        }
    }

    override fun onDestroy() {
        destroyed = true
        advanceSession()
        activeCall?.cancel()
        instance = null
        onRunningChanged?.invoke()
        dictation = Dictation.Idle
        translateTo = null
        cleanupThisDictation = false
        cancelIdleRelease()
        handler.removeCallbacksAndMessages(null)
        prefs().unregisterOnSharedPreferenceChangeListener(prefsListener)
        try { unregisterReceiver(screenReceiver) } catch (_: IllegalArgumentException) {}
        getSystemService(DisplayManager::class.java).unregisterDisplayListener(displayListener)
        dismissArc()
        releaseRecorder()?.live?.cancelLive()
        // After any queued insert: frees the captured field there, then ends the thread.
        inserter.close()
        removeOverlay()
        try {
            modelExecutor.execute {
                // Not through submitModelTask (it refuses work once destroyed), so guard here:
                // an exception from a native release would end the process.
                try {
                    unloadModel()
                    vadPool.close()
                } catch (t: Throwable) {
                    Log.e(TAG, "Cleanup after destroy failed", t)
                }
            }
        } catch (_: RejectedExecutionException) {
            vadPool.close()
        }
        modelExecutor.shutdown()
        super.onDestroy()
    }

    private var densityDpi = 0

    private fun rebuildOverlay() {
        if (destroyed || overlayView == null) return
        dismissArc()
        removeOverlay()
        colors = OverlayColors.from(this)
        showOverlay()
    }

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
            handler.post { if (!destroyed) placeOverlay() }
        }
    }

    // --- Local model ---

    /**
     * An exception escaping a task would kill the process (a pool thread's uncaught exception);
     * it is logged instead. Tasks that answer a dictation catch their own and report them.
     */
    private fun submitModelTask(task: () -> Unit): Boolean {
        if (destroyed) return false
        return try {
            modelExecutor.execute {
                try { task() } catch (t: Throwable) { Log.e(TAG, "Model task failed", t) }
            }
            true
        } catch (_: RejectedExecutionException) {
            false
        }
    }

    /**
     * Loads the selected model now if local mode wants one and it isn't loaded with the current
     * settings: for a model downloaded to be used, and at the service's start without lazy load.
     * A model that failed to load is tried again (it may have been downloaded again).
     */
    @AnyThread
    fun loadSelectedModelNow() = syncModel(allowLoad = true, retryFailed = true)

    /**
     * On the model thread, after any load already queued: compares what is loaded with what the
     * settings want now ([modelSyncAction]) and loads, reloads or frees the model. Without
     * [allowLoad] a model that isn't loaded stays unloaded; the next dictation loads it.
     * [retryFailed] forgets the last failed load first; a failed load of other settings than the
     * wanted ones is forgotten anyway, so going back to a model that failed tries it again.
     */
    @AnyThread
    private fun syncModel(allowLoad: Boolean, retryFailed: Boolean = false) = submitCountedLoad {
        if (destroyed) return@submitCountedLoad false
        val useLocal = prefs()[Prefs.USE_LOCAL]
        val wanted = if (useLocal) wantedLoadKey() else null
        // Here, not on the caller's thread: loads write failedLoad on this thread too.
        if (retryFailed || wanted != failedLoad) failedLoad = null
        when (modelSyncAction(useLocal, loadedKey, localTranscriber?.isWhisper == true, wanted, allowLoad)) {
            ModelSyncAction.NONE -> false
            ModelSyncAction.LOAD -> loadIfMissing()
            ModelSyncAction.UNLOAD -> {
                unloadModel()
                false
            }
            ModelSyncAction.RELOAD -> {
                // Freed first, so two large models are never in memory at once.
                unloadModel()
                loadIfMissing()
            }
        }
    }

    /**
     * Runs [load] on the model thread and counts it as a pending load until it ends, so an idle
     * release waits for it ([modelLoading]). Afterwards the idle countdown starts again when
     * [restartIdle] is set, even if [load] threw (the caller cancelled the countdown before), or
     * when [load] returned true. [syncModel]'s task returns true only when it loaded a model, so a
     * sync that changed nothing leaves the countdown running.
     */
    @AnyThread
    private fun submitCountedLoad(restartIdle: Boolean = false, load: () -> Boolean) {
        if (destroyed) return
        pendingLoads.getAndIncrement()
        val queued = submitModelTask {
            var loadedOne = false
            try {
                loadedOne = load()
            } finally {
                pendingLoads.getAndDecrement()
                if ((restartIdle || loadedOne) && !destroyed) runOnMain { if (!destroyed) scheduleIdleRelease() }
            }
        }
        if (!queued) pendingLoads.getAndDecrement()
    }

    /**
     * Load the model if it isn't loaded by the time this runs on the model thread. Queued, not
     * checked here, so an idle release already running on that thread is followed by a load.
     */
    private fun ensureModelLoaded() {
        cancelIdleRelease()
        queueLoad()
    }

    /**
     * On the model thread: load the selected model if none is loaded. The idle countdown restarts
     * after it whatever happened, even after a load that threw: [ensureModelLoaded] cancelled it.
     */
    private fun queueLoad() = submitCountedLoad(restartIdle = true) { loadIfMissing() }

    /**
     * Model thread: in local mode, loads the wanted model unless one is loaded. True when it loaded
     * one. The model and its key are stored together, so a loaded model always has its key.
     */
    @WorkerThread
    private fun loadIfMissing(): Boolean {
        if (destroyed || localTranscriber != null || !prefs()[Prefs.USE_LOCAL]) return false
        val key = wantedLoadKey()
        val model = key?.let(::loadModel)
        if (destroyed) {
            model?.release()
            return false
        }
        synchronized(transcriberLock) { keepLoaded(model, key) }
        Log.i(TAG, if (model != null) "Local model loaded" else "No usable local model")
        return model != null
    }

    /** The one place that stores a loaded model, always with the key it was loaded with. Holds [transcriberLock]. */
    private fun keepLoaded(model: LocalTranscriber?, key: ModelLoadKey?) {
        localTranscriber = model
        loadedKey = if (model != null) key else null
    }

    private fun unloadModel() {
        synchronized(transcriberLock) {
            localTranscriber?.release()
            localTranscriber = null
            loadedKey = null
        }
        CpuPin.clear()
    }

    /**
     * What the loaded model was loaded with: stored with it in [loadIfMissing] and cleared with it
     * in [unloadModel], so it is null exactly when no model is loaded. Model thread only.
     */
    @Volatile private var loadedKey: ModelLoadKey? = null

    /** What failed to load in this session; see [loadModel]. */
    @Volatile private var failedLoad: ModelLoadKey? = null

    /**
     * What a load would use now: the selected model if installed, else the first installed one,
     * with the stored thread count, the cluster and the language ([modelLoadKey]). Null with no
     * installed model.
     */
    @WorkerThread
    private fun wantedLoadKey(): ModelLoadKey? {
        val available = LocalTranscriber.availableModels(this)
        val name = prefs()[Prefs.MODEL_NAME].takeIf { it in available } ?: available.firstOrNull() ?: return null
        return modelLoadKey(
            name, prefs()[Prefs.NUM_THREADS], Runtime.getRuntime().availableProcessors(),
            prefs()[Prefs.CPU_CLUSTER], prefs()[Prefs.LANGUAGE],
        )
    }

    /**
     * Thread count for a local model. An active cluster pin caps the count to the cores it can
     * use; without one (Automatic, or no usable core) the saved count applies.
     */
    private fun transcriptionThreads(): Int = threadsForLoad(prefs()[Prefs.NUM_THREADS], prefs()[Prefs.CPU_CLUSTER])

    /** [threads] within the cores, and within the usable cores of [cluster] while it pins. Read at each load. */
    private fun threadsForLoad(threads: Int, cluster: String): Int =
        CpuClusters.cappedThreads(threads, Runtime.getRuntime().availableProcessors(), CpuPin.maskFor(cluster)?.size)

    /**
     * Loads [attempt]'s model, or null. A load that failed isn't tried again with the same settings
     * until the next dictation or retry ([advanceSession]), [loadSelectedModelNow], or a sync whose
     * wanted key differs from the failed one ([syncModel]): it can take seconds to fail, and the
     * start and the end of a recording would both try it.
     */
    private fun loadModel(attempt: ModelLoadKey): LocalTranscriber? {
        if (attempt == failedLoad) return null
        CpuPin.prepareLoad(attempt.cluster)
        var loaded: LocalTranscriber? = null
        try {
            loaded = LocalTranscriber.create(
                File(LocalTranscriber.modelsDir(this), attempt.model),
                threadsForLoad(attempt.threads, attempt.cluster), attempt.language,
            )
            return loaded
        } finally {
            // Also when the load throws an Error (out of memory, a missing native library), which
            // create doesn't catch: the model thread must not stay pinned.
            failedLoad = if (loaded == null) attempt else null
            if (loaded != null) CpuPin.afterLoad(attempt.cluster) else CpuPin.clear()
        }
    }

    private fun cancelIdleRelease() {
        handler.removeCallbacks(idleRelease)
        synchronized(idleAlarmLock) {
            if (!idleAlarmSet) return
            idleAlarmSet = false
            (getSystemService(ALARM_SERVICE) as? AlarmManager)?.cancel(idleAlarmListener)
        }
    }

    /** Free native models after the configured idle time; the next dictation loads them again. */
    private fun scheduleIdleRelease() {
        cancelIdleRelease()
        val minutes = prefs()[Prefs.IDLE_RELEASE_MINUTES]
        if (minutes <= 0 || !hasLoadedNative() || dictation.holdsNative) return
        val delayMs = minutes * 60_000L
        scheduleIdleAlarm(delayMs)
    }

    /**
     * An inexact alarm that fires when the phone next wakes, so sleep time counts and the phone
     * does not wake for the release. If AlarmManager is missing, a handler delay stands in.
     */
    private fun scheduleIdleAlarm(delayMs: Long) {
        val am = getSystemService(ALARM_SERVICE) as? AlarmManager
        if (am == null) {
            handler.postDelayed(idleRelease, delayMs)
            return
        }
        val at = SystemClock.elapsedRealtime() + delayMs
        synchronized(idleAlarmLock) {
            am.set(AlarmManager.ELAPSED_REALTIME, at, "Budgie:idleRelease", idleAlarmListener, handler)
            idleAlarmSet = true
        }
    }

    private fun isInteractive(): Boolean = (getSystemService(POWER_SERVICE) as PowerManager).isInteractive

    // --- Overlay ---

    private fun windowManager(): WindowManager = getSystemService(WINDOW_SERVICE) as WindowManager

    private fun attachWindow(view: View, params: WindowManager.LayoutParams): Boolean {
        if (!attachedWindows.add(view)) return false
        return try {
            windowManager().addView(view, params)
            true
        } catch (e: Exception) {
            attachedWindows.remove(view)
            Log.w(TAG, "addView failed: ${e.javaClass.simpleName}")
            false
        }
    }

    private fun detachWindow(view: View?) {
        if (view != null && attachedWindows.remove(view)) {
            try { windowManager().removeView(view) } catch (_: Exception) {}
        }
    }

    private fun updateAttachedLayout(view: View?, params: WindowManager.LayoutParams?) {
        if (view != null && params != null && view in attachedWindows) {
            windowManager().updateViewLayout(view, params)
        }
    }

    private fun ensureBudgie(): BudgieView? {
        budgie?.let { return it }
        val overlay = overlayView ?: return null
        val buttonSize = (BTN_DP * dp).toInt()
        val pad = (PAD_DP * dp).toInt()
        val bird = BudgieView(this).apply { visibility = View.GONE; elevation = 4 * dp; inset = pad.toFloat() }
        // Place between the static button and the language badge.
        overlay.addView(bird, 1, FrameLayout.LayoutParams(buttonSize, buttonSize, Gravity.CENTER))
        budgie = bird
        return bird
    }

    private fun showOverlay() {
        val wm = windowManager()
        val buttonSize = (BTN_DP * dp).toInt()
        val ringSize = (BUTTON_WINDOW_DP * dp).toInt()
        val pad = (PAD_DP * dp).toInt()

        val img = ImageView(this).apply {
            setImageResource(R.drawable.ic_budgie)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(pad, pad, pad, pad)
            elevation = 3 * dp
            outlineProvider = ViewOutlineProvider.BACKGROUND
        }

        // The target language of a translating dictation, at the bottom of the button.
        val badge = TextView(this).apply {
            textSize = 9f
            setTypeface(typeface, Typeface.BOLD)
            setPadding((4 * dp).toInt(), 0, (4 * dp).toInt(), 0)
            elevation = 4 * dp
            visibility = View.GONE
        }

        val overlay = OverlayButton(this).apply {
            addView(img, FrameLayout.LayoutParams(buttonSize, buttonSize, Gravity.CENTER))
            addView(badge, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ))
        }

        val params = WindowManager.LayoutParams(
            ringSize, ringSize,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }.inScreenCoordinates()

        var startX = 0; var startY = 0
        var touchX = 0f; var touchY = 0f
        // The long press fires while the finger is still down, so holding gives immediate feedback.
        var longPressed = false
        var dragged = false
        // What the press started on: if a transcription ends while the finger is down, the press
        // was meant for the old state and does nothing (no new recording, no arc).
        var pressState: Dictation = Dictation.Idle
        // Read once per press: the window metrics are an IPC, too slow for every move.
        var screen = ScreenLayout(Rect(), false)
        val longPress = Runnable {
            if (dictation::class != pressState::class) { stopHoldRing(); return@Runnable }
            longPressed = true
            onLongPress()
        }
        overlayLongPress = longPress

        overlay.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = params.x; startY = params.y
                    touchX = ev.rawX; touchY = ev.rawY
                    longPressed = false
                    dragged = false
                    pressState = dictation
                    screen = screenLayout()
                    handler.postDelayed(longPress, HOLD_MS)
                    startHoldRing()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val moved = abs(ev.rawX - touchX) + abs(ev.rawY - touchY)
                    if (!dragged && !longPressed && moved >= TAP_THRESHOLD_DP * dp) {
                        dragged = true
                        handler.removeCallbacks(longPress)
                        stopHoldRing()
                    }
                    if (longPressed) {
                        // From the button's center, where the arc is drawn, not from where the thumb landed.
                        trackArc(ev.rawX - (params.x + ringSize / 2f), ev.rawY - (params.y + ringSize / 2f))
                        return@setOnTouchListener true
                    }
                    if (dragged) {
                        val safe = screen.safe
                        params.x = startX + (ev.rawX - touchX).toInt()
                        params.y = (startY + (ev.rawY - touchY).toInt()).coerceIn(safe.top, maxOf(safe.top, safe.bottom - ringSize))
                        wm.updateViewLayout(v, params)
                        updateFeedbackPosition(safe)
                        updateSatellitePositions()
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val up = ev.actionMasked == MotionEvent.ACTION_UP
                    handler.removeCallbacks(longPress)
                    stopHoldRing()
                    if (longPressed) {
                        releaseArc(if (up) radialMenu?.highlighted ?: -1 else -1)
                    } else if (dragged && !up) {
                        placeOverlay()
                    } else if (dragged) {
                        val safe = screen.safe
                        val position = Prefs.ButtonPosition(
                            rightEdge = params.x + ringSize / 2 > safe.centerX(),
                            yFraction = (params.y + ringSize / 2f - safe.top) / maxOf(1, safe.height()),
                        )
                        prefs().edit { putButtonPosition(screen.landscape, position) }
                        placeOverlay()
                    } else if (up && dictation::class == pressState::class) {
                        v.performClick()
                    }
                    true
                }
                else -> false
            }
        }
        // performClick above, and TalkBack's double tap, both arrive here.
        overlay.setOnClickListener { onTap() }
        overlay.setOnLongClickListener { onAccessibilityLongClick(); true }

        val feedback = TextView(this).apply {
            textSize = 14f
            setPadding((16 * dp).toInt(), (10 * dp).toInt(), (16 * dp).toInt(), (10 * dp).toInt())
            alpha = 0f
            visibility = View.GONE
        }

        val feedbackParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }.inScreenCoordinates()

        positionOverlay(params)
        // The fields are set only once the window exists: an overlayView that was never added
        // would make every later updateViewLayout and removeView throw.
        try {
            wm.addView(overlay, params)
        } catch (e: Exception) {
            Log.e(TAG, "Could not add the button window", e)
            return
        }
        overlayView = overlay
        button = img
        budgie = null
        languageBadge = badge
        feedbackView = feedback
        layoutParams = params
        feedbackLayoutParams = feedbackParams

        initSatellites()
        applyColors()
        updateOverlayVisibility()
    }

    /** Create satellite windows without attaching them; each attaches only while visible. */
    private fun initSatellites() {
        val untouchable = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            // The ring may reach past the screen edge; without this Android would shift it off-center.
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS

        val ringSize = (HOLD_RING_DP * dp).toInt()
        val ring = HoldRingView(this).apply { visibility = View.GONE }
        val ringParams = WindowManager.LayoutParams(
            ringSize, ringSize, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, untouchable, PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START }.inScreenCoordinates()

        val discardSize = (DISCARD_TOUCH_DP * dp).toInt()
        val discard = TextView(this).apply {
            text = "✕"
            textSize = 16f
            gravity = Gravity.CENTER
            contentDescription = "Discard recording"
            visibility = View.GONE
            setOnClickListener { discardFailed() }
        }
        val discardLp = WindowManager.LayoutParams(
            discardSize, discardSize, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            // Starts hidden, so untouchable; setDiscardVisible switches both.
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START }.inScreenCoordinates()

        val thickness = (EdgeGlowView.THICKNESS_DP * dp).toInt()
        val full = WindowManager.LayoutParams.MATCH_PARENT
        val glows = EdgeGlowView.Edge.entries.map { EdgeGlowView(this, it).apply { visibility = View.GONE } }
        val glowParams = glows.map { glow ->
            val horizontal = glow.edge == EdgeGlowView.Edge.TOP || glow.edge == EdgeGlowView.Edge.BOTTOM
            WindowManager.LayoutParams(
                if (horizontal) full else thickness, if (horizontal) thickness else full,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                untouchable or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = when (glow.edge) {
                    EdgeGlowView.Edge.TOP, EdgeGlowView.Edge.LEFT -> Gravity.TOP or Gravity.START
                    EdgeGlowView.Edge.BOTTOM -> Gravity.BOTTOM or Gravity.START
                    EdgeGlowView.Edge.RIGHT -> Gravity.TOP or Gravity.END
                }
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                setFitInsetsTypes(0)
            }
        }

        val menuSize = (RadialMenuView.SIZE_DP * dp).toInt()
        val menu = RadialMenuView(this).apply {
            highlightColor = COLOR_RECORDING_CLEANUP
            visibility = View.GONE
        }
        val menuParams = WindowManager.LayoutParams(
            menuSize, menuSize, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, untouchable, PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START }.inScreenCoordinates()

        holdRing = ring; holdRingParams = ringParams
        discardView = discard; discardParams = discardLp
        edgeGlows = glows; edgeGlowParams = glowParams
        radialMenu = menu; radialParams = menuParams
        positionSatellites()
    }

    /** Center the hold ring on the button and put the discard button on its inner side. */
    private fun positionSatellites() {
        val bubble = layoutParams ?: return
        val buttonSize = (BUTTON_WINDOW_DP * dp).toInt()
        val cx = bubble.x + buttonSize / 2
        val cy = bubble.y + buttonSize / 2
        for (p in listOfNotNull(holdRingParams, radialParams)) {
            p.x = cx - p.width / 2
            p.y = cy - p.height / 2
        }
        discardParams?.let { p ->
            // The circle is inset in its window, so the windows can touch.
            p.x = if (onRightEdge) bubble.x - p.width else bubble.x + buttonSize
            p.y = cy - p.height / 2
        }
    }

    private fun updateSatellitePositions() {
        val ringAttached = holdRing?.let { it in attachedWindows } == true
        val menuAttached = radialMenu?.let { it in attachedWindows } == true
        val discardAttached = discardView?.let { it in attachedWindows } == true
        if (!ringAttached && !menuAttached && !discardAttached) return
        positionSatellites()
        if (ringAttached) updateAttachedLayout(holdRing, holdRingParams)
        if (menuAttached) updateAttachedLayout(radialMenu, radialParams)
        if (discardAttached) updateAttachedLayout(discardView, discardParams)
    }

    /**
     * Grow the ring while the button is held, in the color of what the hold will do: purple for a
     * dictation with AI cleanup (red without), orange for discarding a failed recording or for
     * no longer waiting while it transcribes or inserts. Nothing while recording. It starts after a short
     * delay so taps don't flash it.
     */
    private fun startHoldRing() {
        val ring = holdRing ?: return
        if (holdRingParams == null) return
        ring.color = when (dictation) {
            Dictation.Idle -> if (prefs().cleanupMode() != Prefs.CLEANUP_NEVER) COLOR_RECORDING_CLEANUP else COLOR_RECORDING
            is Dictation.Retry, is Dictation.Transcribing, is Dictation.Inserting -> COLOR_RETRY
            else -> return
        }
        holdRingAnimator?.cancel()
        ring.animate().cancel()
        holdRingFading = false
        ring.visibility = View.GONE
        ring.alpha = 1f
        // A handler delay, not the animator's start delay: cancelling an animator during its start
        // delay still runs onAnimationStart, which added the ring's window for every short tap.
        handler.removeCallbacks(showHoldRing)
        handler.postDelayed(showHoldRing, HOLD_RING_DELAY_MS)
    }

    private val showHoldRing = Runnable {
        val ring = holdRing ?: return@Runnable
        val params = holdRingParams ?: return@Runnable
        positionSatellites()
        ring.progress = 0f
        ring.alpha = 1f
        ring.visibility = View.VISIBLE
        if (!attachWindow(ring, params)) updateAttachedLayout(ring, params)
        holdRingAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = (HOLD_MS - HOLD_RING_DELAY_MS).coerceAtLeast(100)
            addUpdateListener { ring.progress = it.animatedValue as Float }
            start()
        }
    }

    /** The screen must not time out while the user dictates or waits for the text. */
    private fun setKeepScreenOn(on: Boolean) {
        val view = overlayView ?: return
        val params = layoutParams ?: return
        val flag = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        if ((params.flags and flag != 0) == on) return
        params.flags = if (on) params.flags or flag else params.flags and flag.inv()
        windowManager().updateViewLayout(view, params)
    }

    /** Attach the discard window while visible and detach it when hidden. */
    private fun setDiscardVisible(visible: Boolean) {
        val view = discardView ?: return
        val params = discardParams ?: return
        if (visible) {
            positionSatellites()
            view.visibility = View.VISIBLE
            params.flags = params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            if (!attachWindow(view, params)) updateAttachedLayout(view, params)
        } else {
            view.visibility = View.GONE
            params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            detachWindow(view)
        }
    }

    /** Hide the ring; after a completed hold it stays full for a moment as confirmation. */
    private fun stopHoldRing() {
        handler.removeCallbacks(showHoldRing)
        val ring = holdRing ?: return
        holdRingAnimator?.cancel()
        holdRingAnimator = null
        if (ring.visibility != View.VISIBLE) {
            detachWindow(ring)
            return
        }
        if (holdRingFading) return
        holdRingFading = true
        val delay = if (ring.progress >= 1f) 400L else 0L
        ring.animate().alpha(0f).setStartDelay(delay).setDuration(150).withEndAction {
            holdRingFading = false
            ring.visibility = View.GONE
            ring.alpha = 1f
            detachWindow(ring)
        }.start()
    }

    /**
     * Shows the button per [shouldShowButton]: while recording, transcribing or offering a retry;
     * otherwise never on the lock screen, and in "only while typing" mode only while a text field
     * has input ([TypingSignals]). It is hidden, not removed, so it keeps its place; the hidden
     * window is made untouchable, or it would swallow taps meant for the app below. Driven by
     * events, with no polling.
     */
    private fun updateOverlayVisibility(graceOver: Boolean = false, startLookup: Boolean = true) {
        val view = overlayView ?: return
        val params = layoutParams ?: return
        val onlyWhileTyping = prefs().overlayKeyboardOnly()
        val busy = dictation.overlayBusy
        // With the input-method hooks (Android 13+) the typing state is in memory, and the keyguard
        // is an IPC: it is asked only when the button would show otherwise. Before 13 the typing
        // check asks the foreground app, so there the keyguard still goes first.
        val hooks = onlyWhileTyping && typing.hooksActive
        val typingByHooks = hooks && !busy && isTyping(startLookup)
        val locked = !busy && (!hooks || typingByHooks) && isLocked()
        val show = shouldShowButton(
            onlyWhileTyping = onlyWhileTyping,
            busy = busy,
            locked = locked,
            typing = if (hooks) typingByHooks && !locked else !busy && !locked && onlyWhileTyping && isTyping(startLookup),
        )
        if (show) {
            handler.removeCallbacks(hideAfterGrace)
        } else if (view.isVisible && !graceOver) {
            // Started once: re-posting on every event could put the hide off for as long as events come.
            if (!handler.hasCallbacks(hideAfterGrace)) handler.postDelayed(hideAfterGrace, HIDE_GRACE_MS)
            return
        }
        val visibility = if (show) View.VISIBLE else View.GONE
        if (view.visibility != visibility) {
            view.visibility = visibility
            params.flags = if (show) params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
                else params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            windowManager().updateViewLayout(view, params)
        }
    }

    /**
     * [startLookup]: before Android 13, whether this check asks for the focused field again.
     * Events and the button's own checks do; the check a lookup's result triggers doesn't, or
     * every changed result would cost one more lookup that only confirms it.
     */
    private fun isTyping(startLookup: Boolean = true): Boolean {
        if (!typing.hooksActive && startLookup) requestLegacyFocus()
        if (typing.needsImeVisibility(packageName) && imeDirty) {
            imeDirty = false
            typing.imeVisible = queryImeVisible()
        }
        return typing.isTyping(packageName)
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

    private fun isLocked() = (getSystemService(KEYGUARD_SERVICE) as KeyguardManager).isKeyguardLocked

    /** Needs flagRetrieveInteractiveWindows, otherwise [getWindows] is empty. */
    private fun queryImeVisible(): Boolean = try {
        windows?.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD } == true
    } catch (_: Exception) { false }

    /**
     * Snap the button to its edge at its relative height, inside the [safeArea]: in landscape the
     * navigation bar sits at the side, and the button stays clear of it. Edge and height are
     * stored per orientation (see [Prefs.buttonPosition]).
     */
    private fun positionOverlay(params: WindowManager.LayoutParams) {
        val screen = screenLayout()
        prefs().buttonPosition(screen.landscape).let { onRightEdge = it.rightEdge; yFraction = it.yFraction }
        val safe = screen.safe
        val ringSize = (BUTTON_WINDOW_DP * dp).toInt()
        val margin = (MARGIN_DP * dp).toInt()
        params.x = if (onRightEdge) safe.right - ringSize - margin else safe.left + margin
        params.y = (safe.top + yFraction * safe.height() - ringSize / 2f).toInt()
            .coerceIn(safe.top + margin, maxOf(safe.top + margin, safe.bottom - ringSize - margin))
    }

    private fun placeOverlay() {
        val view = overlayView ?: return
        val params = layoutParams ?: return
        positionOverlay(params)
        windowManager().updateViewLayout(view, params)
        updateFeedbackPosition()
        updateSatellitePositions()
    }

    /** [safe]: the [safeArea] if the caller has it (a drag calls this for every move); read here otherwise. */
    private fun updateFeedbackPosition(safe: Rect? = null) {
        val view = feedbackView?.takeIf { it in attachedWindows } ?: return
        val params = feedbackLayoutParams ?: return
        val bubble = layoutParams ?: return
        positionFeedback(params, bubble, safe ?: safeArea)
        updateAttachedLayout(view, params)
    }

    private fun removeOverlay() {
        val wm = windowManager()
        overlayView?.let {
            // A throw here (the window is already gone) must not skip the rest of the cleanup.
            try {
                wm.removeView(it)
            } catch (e: Exception) {
                Log.w(TAG, "removeView failed: ${e.javaClass.simpleName}")
            } finally {
                overlayView = null
            }
        }
        holdRingAnimator?.cancel()
        holdRingAnimator = null
        // A finger that is down while the overlay is rebuilt must not fire the old window's hold.
        overlayLongPress?.let(handler::removeCallbacks)
        overlayLongPress = null
        feedbackView?.animate()?.cancel()
        holdRing?.animate()?.cancel()
        radialMenu?.animate()?.cancel()
        holdRingFading = false
        (listOf(feedbackView, holdRing, radialMenu, discardView) + edgeGlows).forEach(::detachWindow)
        attachedWindows.clear()
        feedbackView = null
        holdRing = null; holdRingParams = null
        radialMenu = null; radialParams = null
        languageBadge = null
        discardView = null; discardParams = null
        edgeGlows = emptyList(); edgeGlowParams = emptyList()
        button = null
        budgie = null
        layoutParams = null
        feedbackLayoutParams = null
    }

    /** Colors of everything but the button itself, which [applyAppearance] colors per state. */
    private fun applyColors() {
        feedbackView?.apply { background = pill(colors.bubble); setTextColor(colors.onBubble) }
        languageBadge?.apply { background = pill(colors.bubble); setTextColor(colors.onBubble) }
        discardView?.apply {
            background = InsetDrawable(circle(colors.bubble), ((DISCARD_TOUCH_DP - DISCARD_DP) / 2 * dp).toInt())
            setTextColor(colors.onBubble)
        }
        radialMenu?.apply {
            chipColor = colors.chip
            onChipColor = colors.onChip
            if (this in attachedWindows) invalidate()
        }
        applyAppearance()
    }

    private fun circle(color: Int) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL; setColor(color)
    }

    private fun pill(color: Int) = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = 16 * dp
        setColor(color)
    }

    /**
     * Messages go above the hold ring, clear of the thumb that holds the button (below it if the
     * button sits at the top), and run from the button's screen edge inwards.
     */
    private fun positionFeedback(
        feedbackParams: WindowManager.LayoutParams,
        bubbleParams: WindowManager.LayoutParams,
        safe: Rect = safeArea,
    ) {
        val view = feedbackView ?: return
        val margin = (MARGIN_DP * dp).toInt()
        view.maxWidth = (safe.width() * 0.8f).toInt()
        view.measure(
            View.MeasureSpec.makeMeasureSpec(safe.width() - 2 * margin, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val buttonCenterY = bubbleParams.y + (BUTTON_WINDOW_DP * dp).toInt() / 2
        val ringRadius = (HOLD_RING_DP * dp).toInt() / 2
        val gap = (FEEDBACK_GAP_DP * dp).toInt()
        val above = buttonCenterY - ringRadius - gap - view.measuredHeight
        feedbackParams.x = if (onRightEdge) safe.right - margin - view.measuredWidth else safe.left + margin
        // Near the top of the screen there is no room above: show it below the ring instead.
        feedbackParams.y = if (above >= safe.top + margin) above else buttonCenterY + ringRadius + gap
    }

    @AnyThread
    private fun showFeedback(text: String, durationMs: Long = 2000) {
        handler.post {
            if (destroyed) return@post
            val view = feedbackView ?: return@post
            val params = feedbackLayoutParams ?: return@post
            val bubble = layoutParams ?: return@post
            view.text = text
            // The message window is untouchable, so a screen reader never reaches its text; the
            // button's window says it instead. Deprecated since Android 16 in favour of live
            // regions, which need a window the reader can enter.
            @Suppress("DEPRECATION")
            overlayView?.announceForAccessibility(text)
            positionFeedback(params, bubble)
            if (!attachWindow(view, params)) updateAttachedLayout(view, params)

            handler.removeCallbacks(hideFeedback)
            view.animate().cancel()
            view.visibility = View.VISIBLE
            view.alpha = 0f
            view.animate().alpha(1f).setDuration(120).start()
            handler.postDelayed(hideFeedback, durationMs)
        }
    }

    // --- State machine ---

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

    /** Switch dictation and update the button to match. Safe to call from any thread. */
    @AnyThread
    private fun enter(next: Dictation, sessionId: Long? = null, onEnter: () -> Unit = {}) {
        runOnMain {
            if (destroyed) return@runOnMain
            if (sessionId != null && activeSessionId != sessionId) return@runOnMain
            if (!dictation.canEnter(next)) {
                Log.w(TAG, "Ignored dictation $dictation -> $next")
                return@runOnMain
            }
            onEnter()
            synchronized(sessionLock) {
                // A worker may store the retry payload after this polishing copy was built.
                val written = keepPayload(dictation, next)
                if (!dictation.canEnter(written)) {
                    Log.w(TAG, "Ignored dictation $dictation -> $written")
                    return@runOnMain
                }
                dictation = written
            }
            if (next !is Dictation.Recording) {
                handler.removeCallbacks(recordingWarning)
                handler.removeCallbacks(recordingLimit)
            }
            if (next !is Dictation.Transcribing) {
                activeCall = null
                watchdog?.let(handler::removeCallbacks)
                watchdog = null
            }
            applyAppearance()
            updateOverlayVisibility()
            if (next is Dictation.Idle || next is Dictation.Retry) {
                val deferred = releaseAfterDictation
                releaseAfterDictation = null
                // The screen went off mid-dictation: release now unless the user is back.
                if (deferred != null && (deferred != REASON_SCREEN_OFF || !isInteractive())) releaseIdleResources(deferred)
                else scheduleIdleRelease()
            } else cancelIdleRelease()
        }
    }

    private fun applyAppearance() {
        val img = button ?: return
        overlayView?.let(::describeForAccessibility)
        val current = dictation
        val (color, icon) = when (current) {
            Dictation.Idle -> colors.button to R.drawable.ic_budgie
            is Dictation.Recording -> (if (cleanupThisDictation) COLOR_RECORDING_CLEANUP else COLOR_RECORDING) to null
            is Dictation.Transcribing, is Dictation.Inserting -> colors.busy to null
            is Dictation.Retry -> COLOR_RETRY to R.drawable.ic_retry
        }
        val glyph = when (current) {
            Dictation.Idle -> colors.onButton
            is Dictation.Transcribing, is Dictation.Inserting -> colors.onBusy
            else -> COLOR_ON_FIXED
        }
        img.background = circle(color)
        if (icon != null) img.setImageResource(icon) else img.setImageDrawable(null)
        img.imageTintList = ColorStateList.valueOf(glyph)
        val animated = current.holdsNative
        val bird = if (animated) ensureBudgie() else budgie
        bird?.apply {
            val newMode = when {
                current.recording -> BudgieView.Mode.SING
                current.polishing -> BudgieView.Mode.FLAP
                else -> BudgieView.Mode.BOB
            }
            if (animated && (visibility != View.VISIBLE || mode != newMode)) reset()
            mode = newMode
            glyphColor = glyph
            visibility = if (animated) View.VISIBLE else View.GONE
        }
        setKeepScreenOn(current.holdsNative && prefs()[Prefs.KEEP_SCREEN_ON])
        languageBadge?.apply {
            val target = translateTo
            visibility = if (target != null && current.overlayBusy) View.VISIBLE else View.GONE
            text = target?.uppercase().orEmpty()
        }
        setDiscardVisible(current.retrying && overlayView?.isVisible == true)
        val showGlow = current.recording && prefs()[Prefs.EDGE_GLOW]
        edgeGlows.forEachIndexed { i, glow ->
            if (showGlow) {
                glow.setColor(if (cleanupThisDictation) COLOR_RECORDING_CLEANUP else COLOR_RECORDING)
                glow.setLevel(0f)
                glow.visibility = View.VISIBLE
                edgeGlowParams.getOrNull(i)?.let { attachWindow(glow, it) }
            } else {
                glow.visibility = View.GONE
                glow.setLevel(0f)
                detachWindow(glow)
            }
        }
    }

    private fun onTap() {
        when (dictation) {
            Dictation.Idle -> startRecording(cleanup = prefs().cleanupMode() == Prefs.CLEANUP_ALWAYS)
            is Dictation.Recording -> stopAndTranscribe()
            is Dictation.Transcribing, is Dictation.Inserting -> {}
            is Dictation.Retry -> retry()
        }
    }

    /**
     * Holding the button starts a dictation with AI cleanup (unless cleanup is set to "never") and
     * opens the arc: sliding the thumb onto a language translates the dictation. When cleanup is
     * Always, the crossed-out sparkle chip skips cleanup for this dictation. "+" and the gear open the settings.
     */
    private fun onLongPress() {
        when (dictation) {
            Dictation.Idle -> {
                val cleanup = prefs().cleanupMode() != Prefs.CLEANUP_NEVER
                startRecording(cleanup, held = true)
                if (dictation.recording) showArc()
            }
            // Kept as a shortcut; the visible way is the ✕ next to the button.
            is Dictation.Retry -> discardFailed()
            // A tap is ignored here (it could be a double tap on stop), a hold is meant.
            is Dictation.Transcribing -> { vibrate(Haptic.DISCARD); stopWaiting("Stopped waiting") }
            // A hung target app can hold the insert for a long time: a hold frees the button.
            // There is no payload, so nothing can be inserted twice; the insert itself may still land.
            is Dictation.Inserting -> { vibrate(Haptic.DISCARD); stopInserting() }
            // A hold that started on a recording stops it, as a tap does.
            is Dictation.Recording -> onTap()
        }
    }

    /**
     * TalkBack's double tap and hold. There is no thumb to pick from the arc, so from IDLE it
     * starts a dictation like a hold would, without the arc.
     */
    private fun onAccessibilityLongClick() {
        if (dictation is Dictation.Idle) startRecording(cleanup = prefs().cleanupMode() != Prefs.CLEANUP_NEVER, held = true)
        else onLongPress()
    }

    /** What TalkBack reads for the button and offers as its tap and hold actions in each state. */
    private fun describeForAccessibility(view: View) {
        val cleanupOnHold = prefs().cleanupMode() != Prefs.CLEANUP_NEVER
        // In Retry the kept payload says which step did not finish.
        val keptText = (dictation as? Dictation.Retry)?.payload is RetryPayload.Text
        view.contentDescription = when (dictation) {
            Dictation.Idle -> "Budgie dictation"
            is Dictation.Recording -> "Budgie, recording"
            is Dictation.Transcribing -> "Budgie, transcribing"
            is Dictation.Inserting -> "Budgie, inserting the text"
            is Dictation.Retry -> if (keptText) "Budgie, cleanup or translation failed" else "Budgie, transcription failed"
        }
        val click = when (dictation) {
            Dictation.Idle -> "start dictation"
            is Dictation.Recording -> "stop and transcribe"
            is Dictation.Transcribing, is Dictation.Inserting -> null
            is Dictation.Retry -> "retry"
        }
        val longClick = when (dictation) {
            Dictation.Idle -> if (cleanupOnHold) "dictate with AI cleanup" else null
            is Dictation.Recording -> null
            is Dictation.Transcribing, is Dictation.Inserting -> "stop waiting"
            is Dictation.Retry -> if (keptText) "discard the text" else "discard the recording"
        }
        ViewCompat.replaceAccessibilityAction(
            view, AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_CLICK, click,
            click?.let { AccessibilityViewCommand { _, _ -> onTap(); true } },
        )
        ViewCompat.replaceAccessibilityAction(
            view, AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_LONG_CLICK, longClick,
            longClick?.let { AccessibilityViewCommand { _, _ -> onAccessibilityLongClick(); true } },
        )
    }

    // --- Arc of choices around the held button ---

    /**
     * Languages that can be offered: all selected ones with a cleanup provider, otherwise only
     * English (an installed Whisper translates it; without one, picking it explains what is missing).
     */
    private fun showArc() {
        val menu = radialMenu ?: return
        val aiConfigured = prefs().postProcessingTarget().isConfigured
        val languages = Translation.arcLanguages(prefs().translationLanguages(), prefs()[Prefs.LANGUAGE])
            .filter { aiConfigured || it == "en" }
        val skipCleanup = RadialMenu.skipCleanupOnArc(prefs().cleanupMode())
        arcChoices = RadialMenu.choices(languages, skipCleanup)
        menu.labels = arcChoices.map(RadialMenu::chipLabel)
        menu.descriptions = arcChoices.map(RadialMenu::chipDescription)
        menu.skipCleanupIndex = arcChoices.indexOf(ArcChoice.SkipCleanup)
        val bubble = layoutParams ?: return
        val safe = safeArea
        val cy = bubble.y + (BUTTON_WINDOW_DP * dp) / 2
        val reach = menu.radius + RadialMenuView.CHIP_DP * dp
        val tilt = RadialMenu.tilt(roomAbove = cy - safe.top, roomBelow = safe.bottom - cy, reach = reach)
        menu.angles = RadialMenu.angles(arcChoices.size, onRightEdge, tilt)
        menu.highlighted = -1
        positionSatellites()
        radialParams?.let { params ->
            if (!attachWindow(menu, params)) updateAttachedLayout(menu, params)
        }
        menu.alpha = 0f
        menu.visibility = View.VISIBLE
        menu.animate().alpha(1f).setDuration(120).start()
    }

    /** Highlight the chip under the thumb; ([dx], [dy]) is the thumb's offset from the button's centre. */
    private fun trackArc(dx: Float, dy: Float) {
        val menu = radialMenu?.takeIf { it.isVisible } ?: return
        val index = RadialMenu.hit(dx, dy, menu.angles, deadZone = menu.radius * 0.5f)
        if (index != menu.highlighted) {
            menu.highlighted = index
            if (index >= 0) vibrate(Haptic.TICK)
        }
    }

    /** Hide the radial menu and clear its choices. Returns the prior choices if it was visible. */
    private fun dismissArc(): List<ArcChoice>? {
        val menu = radialMenu
        val wasVisible = menu?.isVisible == true
        menu?.animate()?.cancel()
        menu?.visibility = View.GONE
        menu?.highlighted = -1
        menu?.skipCleanupIndex = -1
        menu?.descriptions = emptyList()
        detachWindow(menu)
        val choices = arcChoices
        arcChoices = emptyList()
        return if (wasVisible) choices else null
    }

    /** The thumb was lifted over chip [index] (-1: near the button, a dictation without translation). */
    private fun releaseArc(index: Int) {
        val choices = dismissArc() ?: return
        val choice = choices.getOrNull(index)
        when (choice) {
            null -> if (cleanupThisDictation && dictation.recording) showFeedback("Recording with AI cleanup", 1500)
            is ArcChoice.Language -> pickTranslation(choice.code)
            ArcChoice.SkipCleanup -> skipCleanupThisDictation()
            ArcChoice.AddLanguage -> openSettings(TranslationSettingsActivity::class.java)
            ArcChoice.Settings -> openSettings(MainActivity::class.java)
        }
    }

    /**
     * Skip AI cleanup for this dictation only. The saved cleanup mode stays Always, so the next
     * dictation uses cleanup again. A language chip still translates, with or without cleanup.
     */
    private fun skipCleanupThisDictation() {
        if (!dictation.recording) return
        cleanupThisDictation = false
        applyAppearance()
        showFeedback("Recording without AI cleanup", 1500)
    }

    private fun pickTranslation(code: String) {
        if (!dictation.recording) return
        val method = Translation.method(
            code,
            aiConfigured = prefs().postProcessingTarget().isConfigured,
            whisperInstalled = LocalTranscriber.whisperTranslators(this).isNotEmpty(),
        )
        if (method == null) {
            showFeedback("Translation needs an AI cleanup provider, or Whisper Base or Small for English", 4000)
            return
        }
        translateTo = code
        // Whisper translates the whole recording after the stop, so the live parts are not needed.
        if (method == Translation.Method.WHISPER) captureSession?.live?.cancelLive()
        applyAppearance()
        val via = if (method == Translation.Method.WHISPER) " (Whisper, offline)" else ""
        showFeedback("Translating into ${Translation.languageName(code)}$via", 2000)
    }

    /** Drop an active recording without starting transcription. Must run on the main thread. */
    private fun abortRecording(): Boolean {
        if (!dictation.recording) return false
        val sessionId = advanceSession()
        dismissArc()
        translateTo = null
        cleanupThisDictation = false
        enter(Dictation.Idle, sessionId)
        releaseRecorder()?.live?.cancelLive()
        return true
    }

    /** Opening the settings from the arc drops the recording that the hold started. */
    private fun openSettings(screen: Class<*>) {
        abortRecording()
        startActivity(Intent(this, screen).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
    }

    private fun discardFailed() {
        if (!dictation.retrying) return
        advanceSession()
        translateTo = null
        cleanupThisDictation = false
        vibrate(Haptic.DISCARD)
        enter(Dictation.Idle)
        showFeedback("Recording discarded")
    }

    /**
     * Opens the microphone and starts a dictation. [cleanup]: this dictation is cleaned up;
     * [held]: a hold started it (it then vibrates with the cleanup pattern).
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
        cleanupThisDictation = cleanup
        translateTo = null
        captureTarget()
        val sessionId = advanceSession()
        enter(Dictation.Recording(sessionId), sessionId)
        vibrate(if (held && cleanup) Haptic.CLEANUP else Haptic.CLICK)
        if (limitMs != null) {
            handler.postDelayed(recordingLimit, limitMs)
            recordingWarningMs(limitMs)?.let { handler.postDelayed(recordingWarning, it) }
        }
        // A model released for inactivity loads while the user speaks.
        if (prefs()[Prefs.USE_LOCAL]) ensureModelLoaded()
        val highPass = if (prefs()[Prefs.CLEAN_AUDIO]) Audio.HighPass() else null
        val showLevel = Runnable {
            session.levelPosted.set(false)
            if (captureSession !== session || !isSessionActive(sessionId)) return@Runnable
            val level = session.latestLevel
            budgie?.setLevel(level)
            for (glow in edgeGlows) glow.setLevel(level)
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
        }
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
        if (!isSessionActive(sessionId)) return null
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
                if (result.isCancelled || !isSessionActive(sessionId)) {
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
        vibrate(Haptic.WARNING)
        showFeedback("${RECORDING_WARNING_MS / 1000} seconds left", 3000)
    }

    /** The recording limit (`max_recording_minutes`): stop and transcribe what was said so far. */
    private val recordingLimit = Runnable {
        if (!dictation.recording) return@Runnable
        dismissArc()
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
        val sessionId = activeSessionId
        enter(Dictation.Transcribing(sessionId), sessionId)
        val session = releaseRecorder()
        vibrate()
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
                setPending(sessionId, RetryPayload.Audio(audio))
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
     * Runs [block] on a thread of its own. An unexpected exception there would kill the process;
     * instead the dictation ends in RETRY with its recording.
     */
    private fun worker(pcm: ByteArray, sessionId: Long, block: () -> Unit) {
        thread(name = "Budgie:transcribe") {
            try {
                block()
            } catch (t: Throwable) {
                Log.e(TAG, "Transcription failed", t)
                fail(pcm, "Something went wrong (${t.javaClass.simpleName})", sessionId)
            }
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
                handleTranscriptionResult(result.text, sessionId = sessionId)
            }
            LiveSegmenter.Result.NoSpeech -> fail(pcm, "No speech detected", sessionId)
            LiveSegmenter.Result.Failed -> if (isSessionActive(sessionId)) {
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

    private fun retry() {
        val payload = (dictation as? Dictation.Retry)?.payload ?: run { enter(Dictation.Idle); return }
        val sessionId = advanceSession()
        // A retry is tapped where the text should go now.
        captureTarget()
        when (payload) {
            is RetryPayload.Text -> {
                enter(Dictation.Transcribing(sessionId, payload), sessionId)
                showFeedback("Retrying…", 1200)
                // The stored text already went through the vocabulary.
                handleTranscriptionResult(payload.text, vocabularyApplied = true, sessionId = sessionId)
            }
            is RetryPayload.Audio -> {
                enter(Dictation.Transcribing(sessionId, payload), sessionId)
                showFeedback("Retrying…", 1200)
                // No trimming on retry: if the VAD found no speech, the user wants the raw audio tried.
                worker(payload.pcm, sessionId) { transcribe(payload.pcm, trim = false, sessionId = sessionId) }
            }
        }
    }

    /**
     * Runs on a worker thread. Local mode never falls back to the cloud: if the model is still
     * loading it waits for it, and a missing model is reported instead.
     */
    @WorkerThread
    private fun transcribe(pcm: ByteArray, trim: Boolean, sessionId: Long) {
        if (!isSessionActive(sessionId)) return
        val useWhisper = whisperTranslates()
        val useLocal = prefs()[Prefs.USE_LOCAL]
        val normalize = prefs()[Prefs.CLEAN_AUDIO]
        if (!trim && !useWhisper && !useLocal) {
            if (!normalize) {
                transcribeApi(pcm, upload = pcm, sessionId = sessionId)
                return
            }
            val upload = pcm.copyOf()
            val gain = Audio.normalizePcm(upload)
            Log.i(TAG, "Normalized level: gain %.1f dB".format(20 * log10(gain)))
            if (!isSessionActive(sessionId)) return
            transcribeApi(pcm, upload = upload, sessionId = sessionId)
            return
        }
        val samples = prepareSamples(pcm, trim, normalize)
        if (samples == null) { fail(pcm, "No speech detected", sessionId); return }
        if (!isSessionActive(sessionId)) return

        if (useWhisper) {
            showFeedback("Translating with Whisper…", 1500)
            submitModelTask { translateWithWhisper(pcm, samples, sessionId) }
            return
        }

        if (!useLocal) {
            transcribeApi(pcm, upload = if (trim || normalize) Audio.floatsToPcm(samples) else pcm, sessionId = sessionId)
            return
        }

        if (localTranscriber == null && !modelLoading && LocalTranscriber.availableModels(this).isEmpty()) {
            fail(null, "No local model. Download one in the Budgie app.", sessionId)
            return
        }
        ensureModelLoaded()
        if (localTranscriber == null && isSessionActive(sessionId)) showFeedback("Loading model…", 1500)
        // Queued behind any load, so it runs as soon as the model is ready.
        submitModelTask { transcribeLocal(pcm, samples, sessionId) }
    }

    /** Runs [decode] on the model thread, pinned to the chosen CPU cluster for as long as it takes. */
    private inline fun <T> pinnedDecode(decode: () -> T): T {
        CpuPin.beforeDecode(prefs()[Prefs.CPU_CLUSTER])
        try {
            return decode()
        } finally {
            CpuPin.afterDecode()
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

    /** On the model thread, queued behind any load. */
    @WorkerThread
    private fun transcribeLocal(pcm: ByteArray, samples: FloatArray, sessionId: Long) {
        if (!isSessionActive(sessionId)) return
        val text = try {
            decodeWithLoadedModel(samples)
        } catch (t: Throwable) {
            Log.e(TAG, "Local transcription failed", t)
            fail(pcm, ErrorMessages.local(t), sessionId)
            return
        }
        if (text == null) {
            fail(pcm, "Couldn't load the local model", sessionId)
            return
        }
        // On the model thread an exception would only be logged, and the dictation would stay
        // in Transcribing: it ends with the recording kept instead.
        try {
            handleTranscriptionResult(text, sessionId = sessionId)
        } catch (t: Throwable) {
            Log.e(TAG, "Handling the local transcript failed", t)
            fail(pcm, "Something went wrong (${t.javaClass.simpleName})", sessionId)
        }
    }

    /**
     * On the model thread: [samples] decoded by the loaded model, or null when none is loaded.
     * Logs how long the decode took for how much audio, never the text.
     */
    @WorkerThread
    private fun decodeWithLoadedModel(samples: FloatArray): String? = synchronized(transcriberLock) {
        val model = localTranscriber ?: return null
        val began = SystemClock.elapsedRealtime()
        val text = pinnedDecode { model.transcribe(samples, Audio.SAMPLE_RATE) }
        val seconds = samples.size / Audio.SAMPLE_RATE.toFloat()
        Log.i(TAG, "Decoded %.1f s of audio in %d ms".format(seconds, SystemClock.elapsedRealtime() - began))
        text
    }

    /** English as target and no cleanup provider: an installed Whisper translates (see [Translation]). */
    private fun whisperTranslates(): Boolean {
        val target = translateTo ?: return false
        return Translation.method(
            target, prefs().postProcessingTarget().isConfigured,
            LocalTranscriber.whisperTranslators(this).isNotEmpty(),
        ) == Translation.Method.WHISPER
    }

    /**
     * Runs on [modelExecutor]. The selected model translates if it is a multilingual Whisper;
     * otherwise an installed Whisper is loaded for this dictation only, in place of the selected
     * model (never both in memory), which is loaded again afterwards.
     */
    private fun translateWithWhisper(pcm: ByteArray, samples: FloatArray, sessionId: Long) {
        if (!isSessionActive(sessionId)) return
        var swapped = false
        try {
            val text = synchronized(transcriberLock) {
                localTranscriber?.takeIf { it.canTranslateToEnglish }
                    ?.let {
                        return@synchronized pinnedDecode {
                            it.transcribe(samples, Audio.SAMPLE_RATE, translateToEnglish = true)
                        }
                    }
                val name = LocalTranscriber.whisperTranslators(this).firstOrNull()
                    ?: return fail(pcm, "No Whisper model for offline translation", sessionId)
                swapped = true
                unloadModel()
                if (!isSessionActive(sessionId)) return
                val cluster = prefs()[Prefs.CPU_CLUSTER]
                CpuPin.prepareLoad(cluster)
                val whisper = try {
                    LocalTranscriber.create(
                        File(LocalTranscriber.modelsDir(this), name), transcriptionThreads(), prefs()[Prefs.LANGUAGE]
                    )
                } catch (t: Throwable) {
                    // An Error from the load (create catches only exceptions) must not leave the pin.
                    CpuPin.clear()
                    throw t
                } ?: run {
                    CpuPin.clear()
                    return fail(pcm, "Couldn't load Whisper for translation", sessionId)
                }
                CpuPin.afterLoad(cluster)
                try {
                    CpuPin.beforeDecode(cluster)
                    whisper.transcribe(samples, Audio.SAMPLE_RATE, translateToEnglish = true)
                } finally {
                    whisper.release()
                    CpuPin.clear()
                }
            }
            handleTranscriptionResult(text, translated = true, sessionId = sessionId)
        } catch (e: Throwable) {
            Log.e(TAG, "Whisper translation failed", e)
            fail(pcm, ErrorMessages.local(e), sessionId)
        } finally {
            // Queued after this task, so the text is inserted before the selected model loads again.
            if (swapped) ensureModelLoaded()
        }
    }

    /** Sends [upload] (the recording as it will be transcribed); [pcm], the recording as captured, is kept for a retry. */
    private fun transcribeApi(pcm: ByteArray, upload: ByteArray, sessionId: Long) {
        val target = prefs().transcriptionTarget()
        target.missingSetup?.let { missing ->
            fail(pcm, "Set the $missing in Budgie", sessionId); return
        }

        val handle = startNetworkStep(sessionId, TranscriberClient.callTimeoutForPcm(upload.size))
        TranscriberClient.transcribe(upload, target, prefs()[Prefs.LANGUAGE], handle) { result ->
            if (!isSessionActive(sessionId)) return@transcribe
            if (result.text != null && result.text.isNotBlank()) {
                handleTranscriptionResult(result.text, sessionId = sessionId)
            } else if (result.error == null) {
                handleTranscriptionResult(null, sessionId = sessionId)
            } else {
                fail(pcm, ErrorMessages.cloud(result.error, result.statusCode), sessionId)
            }
        }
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

    /** Show [message]. With [pcm], the recording is kept and the button offers a retry. */
    @AnyThread
    private fun fail(pcm: ByteArray?, message: String, sessionId: Long) {
        if (pcm != null) {
            enter(Dictation.Retry(RetryPayload.Audio(pcm)), sessionId) {
                showFeedback(message + RETRY_HINT, 5000)
            }
        } else {
            enter(Dictation.Idle, sessionId) {
                showFeedback(message, 4000)
            }
        }
    }

    /** Cleanup or translation of [text] failed: keep it and offer to retry that step, insert nothing. */
    @AnyThread
    private fun failPostProcessing(text: String, message: String, sessionId: Long) {
        enter(Dictation.Retry(RetryPayload.Text(text)), sessionId) {
            showFeedback(message + RETRY_HINT, 6000)
        }
    }

    /** Back to idle, optionally with a short message. */
    @AnyThread
    private fun finish(message: String? = null, sessionId: Long) {
        enter(Dictation.Idle, sessionId) {
            message?.let { showFeedback(it) }
        }
    }

    /**
     * [translated]: Whisper already translated it; there is no cleanup provider to do more.
     * [vocabularyApplied]: [raw] is the kept text of a retry, which the vocabulary already changed.
     */
    @AnyThread
    private fun handleTranscriptionResult(
        raw: String?, translated: Boolean = false, vocabularyApplied: Boolean = false, sessionId: Long,
    ) {
        if (!isSessionActive(sessionId)) return
        if (raw.isNullOrBlank()) { finish("No speech detected", sessionId); return }
        // Your vocabulary fixes the transcript in its own language, not a Whisper translation.
        val vocabulary = vocabulary()
        val text = if (translated || vocabularyApplied) raw else vocabulary.apply(raw)

        val target = prefs().postProcessingTarget()
        val language = translateTo?.takeUnless { translated }

        if (language != null) { translate(text, language, target, sessionId); return }
        if (!cleanupThisDictation || translated) {
            deliver(text, sessionId)
            return
        }
        if (!target.isConfigured) {
            deliver(text, sessionId, feedback = "AI cleanup is not set up (provider or API key). Raw text inserted.")
            return
        }

        startPolishing(sessionId)
        setPending(sessionId, RetryPayload.Text(text))
        val handle = startNetworkStep(sessionId, cleanupDeadline(target, text))
        PostProcessor.process(
            text, currentCleanupPrompt(), target, handle, prefs().geminiThinkingLevel(),
        ) { result ->
            if (!isSessionActive(sessionId)) return@process
            if (result.text != null && result.text.isNotBlank()) {
                // The model may still respell a term; the list wins.
                val cleaned = vocabulary.apply(result.text)
                deliver(cleaned, sessionId)
            } else {
                // The dictation still lands; a cleanup that fails shouldn't cost the text.
                val reason = ErrorMessages.cloud(result.error, result.statusCode)
                deliver(text, sessionId, feedback = "AI cleanup failed ($reason). Raw text inserted.")
            }
        }
    }

    /**
     * The chat model cleans up and translates in one request. If that fails, the untranslated text
     * is kept for a retry instead of being inserted.
     */
    private fun translate(text: String, language: String, target: CloudTarget, sessionId: Long) {
        if (!isSessionActive(sessionId)) return
        if (!target.isConfigured) {
            failPostProcessing(text, "Translation needs an AI cleanup provider (API key)", sessionId)
            return
        }
        val prompt = Translation.prompt(currentCleanupPrompt(), prefs()[Prefs.LANGUAGE], language)
        startPolishing(sessionId)
        setPending(sessionId, RetryPayload.Text(text))
        val handle = startNetworkStep(sessionId, cleanupDeadline(target, text))
        PostProcessor.process(text, prompt, target, handle, prefs().geminiThinkingLevel()) { result ->
            if (!isSessionActive(sessionId)) return@process
            if (result.text != null && result.text.isNotBlank()) {
                deliver(result.text, sessionId)
            } else {
                failPostProcessing(text, "Translation failed: ${ErrorMessages.cloud(result.error, result.statusCode)}", sessionId)
            }
        }
    }

    /** A cleanup may be sent twice (again without a parameter the model rejects), each with its own deadline. */
    private fun cleanupDeadline(target: CloudTarget, text: String): Long? =
        PostProcessor.cleanupCallTimeoutMs(target, text, prefs().geminiThinkingLevel())

    /**
     * Starts a network step of [sessionId]: returns the handle its requests go through and, with a
     * [deadlineMs], arms a watchdog that stops waiting if no reply has come by then (plus a
     * margin). The requests have deadlines of their own; this is the backstop if a reply is lost.
     */
    @AnyThread
    private fun startNetworkStep(sessionId: Long, deadlineMs: Long?): Http.CallHandle {
        val handle = Http.CallHandle()
        // A step of a dictation that is no longer active sends nothing.
        synchronized(sessionLock) { if (isSessionActive(sessionId)) activeCall = handle else handle.cancel() }
        runOnMain {
            // A stale step must not replace the watchdog of the dictation that followed it.
            if (!isSessionActive(sessionId)) return@runOnMain
            watchdog?.let(handler::removeCallbacks)
            watchdog = deadlineMs?.let {
                Runnable {
                    if (isSessionActive(sessionId) && dictation is Dictation.Transcribing) stopWaiting("No reply from the server")
                }.also { r -> handler.postDelayed(r, it + WATCHDOG_MARGIN_MS) }
            }
        }
        return handle
    }

    /**
     * Stops waiting for the dictation in TRANSCRIBING (the button was held, or the watchdog
     * fired): its requests are cancelled and its results dropped. The recording, or its
     * transcript once there is one, is kept for a retry.
     */
    private fun stopWaiting(message: String) {
        val current = dictation as? Dictation.Transcribing ?: return
        if (destroyed) return
        val payload = current.payload
        advanceSession()
        activeCall?.cancel()
        if (payload != null) {
            enter(Dictation.Retry(payload)) {
                showFeedback(message + RETRY_HINT, 5000)
            }
        } else {
            enter(Dictation.Idle) {
                showFeedback(message, 4000)
            }
        }
    }

    /** Main thread. Stop waiting for an insert the target app doesn't answer; its result is still reported. */
    private fun stopInserting() {
        if (dictation !is Dictation.Inserting || destroyed) return
        advanceSession()
        enter(Dictation.Idle) {
            showFeedback("Stopped waiting for the app", 3000)
        }
    }

    /** The text goes to the cleanup model now: the budgie stops pecking and preens. */
    private fun startPolishing(sessionId: Long) {
        handler.post {
            val current = dictation as? Dictation.Transcribing ?: return@post
            if (!isSessionActive(sessionId) || current.sessionId != sessionId) return@post
            enter(current.copy(isPolishing = true), sessionId)
        }
    }

    /** The selected cleanup prompt, plus your vocabulary's spellings if you have any. */
    private fun currentCleanupPrompt(): String {
        val prompt = CleanupPrompts.selectedText(prefs())
        val hint = vocabulary().promptHint() ?: return prompt
        return "$prompt\n\n$hint"
    }

    private fun vocabulary() = Vocabulary.parse(prefs()[Prefs.VOCABULARY])

    /** Distinct patterns, so the thumb that covers the button still feels what happened. */
    private enum class Haptic { CLICK, CLEANUP, DISCARD, TICK, WARNING }

    private fun vibrate(kind: Haptic = Haptic.CLICK) {
        if (!prefs()[Prefs.HAPTICS]) return
        val vibrator = if (Build.VERSION.SDK_INT >= 31) {
            (getSystemService(VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION") getSystemService(VIBRATOR_SERVICE) as? Vibrator
        } ?: return
        val effect = when (kind) {
            Haptic.CLICK -> VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK)
            Haptic.CLEANUP -> VibrationEffect.createPredefined(VibrationEffect.EFFECT_DOUBLE_CLICK)
            Haptic.DISCARD -> VibrationEffect.createOneShot(180, VibrationEffect.DEFAULT_AMPLITUDE)
            Haptic.TICK -> VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)
            Haptic.WARNING -> VibrationEffect.createWaveform(longArrayOf(0, 70, 90, 70, 90, 70), -1)
        }
        // Without a usage, Android files short effects like these under touch feedback, which the
        // system's touch vibration setting (often off, e.g. Samsung's "Touch interaction") silences.
        // Accessibility feedback isn't turned off by any haptic feedback setting; it needs 13+.
        if (Build.VERSION.SDK_INT >= 33) {
            vibrator.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ACCESSIBILITY))
        } else {
            vibrator.vibrate(effect)
        }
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
            if (!isSessionActive(sessionId)) return@runOnMain
            enter(Dictation.Inserting(sessionId), sessionId)
            if (dictation != Dictation.Inserting(sessionId)) {
                // A failure already posted (Retry still holds the text) or the dictation finished:
                // a second insert could double the text. Only the kind: the payload is the dictation.
                Log.w(TAG, "Insert skipped: the dictation is ${dictationKind(dictation)}")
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

    /** A fixed name per state: class names don't survive R8, and the payload must never be logged. */
    private fun dictationKind(state: Dictation): String = when (state) {
        Dictation.Idle -> "Idle"
        is Dictation.Recording -> "Recording"
        is Dictation.Transcribing -> "Transcribing"
        is Dictation.Inserting -> "Inserting"
        is Dictation.Retry -> "Retry"
    }

    private fun reportInsert(result: InsertResult, feedback: String?) {
        val (message, durationMs) = insertMessage(result, feedback)
        message?.let { showFeedback(it, durationMs) }
    }


    private fun prefs() = Prefs.of(this)
}

/** Keep a retry payload that [setPending] stored after [next] was built. */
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

/** Button window. It overrides [performClick] because a touch listener handles taps. */
private class OverlayButton(context: Context) : FrameLayout(context) {
    override fun performClick(): Boolean = super.performClick()
}
