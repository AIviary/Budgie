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
import android.content.ClipData
import android.content.ClipboardManager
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
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.PersistableBundle
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.text.InputType
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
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
import io.github.oorgalorg.budgie.Prefs.cancelOnScreenOff
import io.github.oorgalorg.budgie.Prefs.cpuCluster
import io.github.oorgalorg.budgie.Prefs.cleanAudio
import io.github.oorgalorg.budgie.Prefs.cleanupMode
import io.github.oorgalorg.budgie.Prefs.edgeGlow
import io.github.oorgalorg.budgie.Prefs.geminiThinkingLevel
import io.github.oorgalorg.budgie.Prefs.haptics
import io.github.oorgalorg.budgie.Prefs.idleReleaseMinutes
import io.github.oorgalorg.budgie.Prefs.keepScreenOn
import io.github.oorgalorg.budgie.Prefs.language
import io.github.oorgalorg.budgie.Prefs.lazyModelLoad
import io.github.oorgalorg.budgie.Prefs.liveTranscription
import io.github.oorgalorg.budgie.Prefs.maxRecordingMinutes
import io.github.oorgalorg.budgie.Prefs.micSource
import io.github.oorgalorg.budgie.Prefs.modelName
import io.github.oorgalorg.budgie.Prefs.numThreads
import io.github.oorgalorg.budgie.Prefs.overlayKeyboardOnly
import io.github.oorgalorg.budgie.Prefs.putButtonPosition
import io.github.oorgalorg.budgie.Prefs.releaseOnScreenOff
import io.github.oorgalorg.budgie.Prefs.translationLanguages
import io.github.oorgalorg.budgie.Prefs.trimSilence
import io.github.oorgalorg.budgie.Prefs.useLocal
import com.k2fsa.sherpa.onnx.Vad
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
     * Owns one audio capture; the reader thread releases [recorder] in its finally block. The live
     * segmenter is created while the reader already records. PCM is stored under [pcmLock]. The
     * reader only offers a wakeup to [liveFeed]. One segmenter thread converts unseen bytes
     * (`pcmToFloats` with an offset) and feeds the VAD under [segmenterLock]. Each sample is fed
     * once: [fedBytes] is the next byte the segmenter still needs.
     */
    private class CaptureSession(val recorder: AudioRecord) {
        /** A typical dictation, so the PCM buffer does not grow from a few bytes. */
        private var pcm = ByteArray(Audio.SAMPLE_RATE * 2 * 60)
        private var size = 0
        private var fedBytes = 0
        private val pcmLock = Any()
        private val segmenterLock = Any()
        val active = AtomicBoolean(true)
        private var segmenterClosed = false
        private var segmenter: LiveSegmenter? = null
        private var floatBuf = FloatArray(0)
        private val liveFeed = LiveFeedPump()
        @Volatile private var liveFeedStarted = false
        @Volatile var thread: Thread? = null
        @Volatile var latestLevel = 0f
        val levelPosted = AtomicBoolean(false)

        fun startLiveFeed(body: () -> Unit) {
            liveFeedStarted = true
            liveFeed.start("Budgie:segmenter", body)
        }

        /** Drain unseen PCM on the segmenter thread until [takeSegmenter] closes the pump. */
        fun runLiveFeedLoop() {
            while (liveFeed.awaitDrain()) {
                synchronized(segmenterLock) {
                    if (!segmenterClosed) segmenter?.let(::feedPending)
                }
            }
        }

        /** Hand the new segmenter the audio so far. False if there is none or the recording ended. */
        fun attachSegmenter(candidate: LiveSegmenter?): Boolean {
            if (candidate == null) {
                liveFeedStarted = false
                return false
            }
            val accepted = synchronized(segmenterLock) {
                if (!active.get() || segmenterClosed) false
                else {
                    feedPending(candidate)
                    segmenter = candidate
                    true
                }
            }
            if (!accepted) candidate.cancel()
            return accepted
        }

        /**
         * End the live feed and hand over the segmenter. Waits for the segmenter thread (up to
         * [SEGMENTER_JOIN_MS]) and for a feed that is running, so never call it on the main thread.
         * [feedRest] feeds the audio the segmenter hasn't seen; a cancel has no use for it.
         */
        fun takeSegmenter(feedRest: Boolean = true): LiveSegmenter? {
            synchronized(segmenterLock) { segmenterClosed = true }
            liveFeed.close()
            if (!liveFeed.join(SEGMENTER_JOIN_MS)) {
                Log.w(TAG, "Live segmenter thread did not stop in time")
                synchronized(segmenterLock) {
                    segmenter?.cancel()
                    segmenter = null
                }
                return null
            }
            return synchronized(segmenterLock) {
                val taken = segmenter
                segmenter = null
                if (feedRest) taken?.let(::feedPending)
                taken
            }
        }

        /** Blocks like [takeSegmenter]: not on the main thread. */
        fun cancelSegmenter() {
            takeSegmenter(feedRest = false)?.cancel()
        }

        fun appendAudio(buf: ByteArray, count: Int) {
            synchronized(pcmLock) {
                val need = size + count
                if (need > pcm.size) pcm = pcm.copyOf(maxOf(pcm.size * 2, need))
                buf.copyInto(pcm, size, 0, count)
                size += count
            }
            if (liveFeedStarted) liveFeed.offerAudio()
        }

        fun snapshotAudio(): ByteArray = synchronized(pcmLock) { pcm.copyOf(size) }

        /**
         * Free the capture buffer once its audio was copied and the segmenter has taken what it
         * needs, so a long recording isn't held twice while it is transcribed.
         */
        fun dropAudio() = synchronized(pcmLock) {
            pcm = ByteArray(0)
            size = 0
            fedBytes = 0
        }

        /** Feed PCM the segmenter has not seen. Call under [segmenterLock]. */
        private fun feedPending(target: LiveSegmenter) {
            val buf: ByteArray
            val from: Int
            val len: Int
            synchronized(pcmLock) {
                if (size <= fedBytes) return
                // Growth copies into a new array. Bytes already stored are not rewritten.
                buf = pcm
                from = fedBytes
                len = size - fedBytes
                fedBytes = size
            }
            val count = len / 2
            if (floatBuf.size < count) floatBuf = FloatArray(count)
            Audio.pcmToFloats(buf, len, floatBuf, offset = from)
            target.feed(floatBuf, count)
        }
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

    private val trimmerLock = Any()
    /** True while a silence trim holds the trimmer. The VAD pass runs outside [trimmerLock]. */
    private var trimmerBusy = false
    @Volatile private var silenceTrimmer: SilenceTrimmer? = null
    private val liveVadLock = Any()
    @Volatile private var liveVad: Vad? = null
    /** True while a [LiveSegmenter] holds [liveVad]. A second checkout gets its own VAD. */
    private var liveVadInUse = false
    /** Idle release asked to free [liveVad] while a segmenter still held it. */
    private var releaseLiveVadWhenFree = false
    /** The VAD didn't load: recordings are used untrimmed. Tried again when "Trim silence" is switched. */
    @Volatile private var trimmerFailed = false

    private fun hasLoadedNative(): Boolean = localTranscriber != null || silenceTrimmer != null || liveVad != null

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
                unloadTrimmer()
            }
        }
    }

    // --- When the button shows (see [TypingSignals]) ---

    private val typing = TypingSignals()
    private var imeDirty = true
    private var evaluatePosted = false
    private val evaluateVisibility = Runnable { evaluatePosted = false; updateOverlayVisibility() }
    /** Hides after [HIDE_GRACE_MS] if nothing brought the button back meanwhile. */
    private val hideAfterGrace = Runnable { updateOverlayVisibility(graceOver = true) }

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
                    if (dictation.recording && prefs().cancelOnScreenOff()) cancelRecording()
                    if (prefs().releaseOnScreenOff()) handler.post { releaseIdleResources(REASON_SCREEN_OFF) }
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

    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        when (key) {
            Prefs.OVERLAY_MODE -> handler.post { configureEvents(); requestEvaluate() }
            Prefs.IDLE_RELEASE_MINUTES -> handler.post { scheduleIdleRelease() }
            Prefs.LANGUAGE -> reloadWhisperForLanguage()
            Prefs.TRIM_SILENCE -> trimmerFailed = false
        }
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
        if (prefs().useLocal() && !prefs().lazyModelLoad()) reloadModel()
        PromptVocabularySync.onServiceConnected(this)
    }

    /**
     * Android 13+: the system calls these whenever a text field gains or loses input, before the
     * keyboard animates in, and the same input connection lets [commitText] type into the field.
     * Needs flagInputMethodEditor in accessibility_service_config.xml.
     */
    @RequiresApi(33)
    override fun onCreateInputMethod(): InputMethod {
        typing.hooksActive = true
        return object : InputMethod(this) {
            override fun onStartInput(attribute: EditorInfo, restarting: Boolean) {
                super.onStartInput(attribute, restarting)
                val pkg = attribute.packageName
                val inputType = attribute.inputType
                handler.post { typing.onStartInput(pkg, inputType); requestEvaluate() }
            }

            override fun onFinishInput() {
                super.onFinishInput()
                handler.post { typing.onFinishInput(); requestEvaluate() }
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
        PromptVocabularySync.onServiceDestroyed()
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
        val session = releaseRecorder()
        // The insert thread may still be using the node: free it there, after a queued insert.
        val dropTarget = Runnable {
            recycleNode(targetField)
            targetField = null
        }
        if (insertHandler?.post(dropTarget) != true) dropTarget.run()
        removeOverlay()
        insertHandler?.looper?.quitSafely()
        insertHandler = null
        try {
            modelExecutor.execute {
                // Not through submitModelTask (it refuses work once destroyed), so guard here:
                // an exception from a native release would end the process.
                try {
                    joinReader(session)
                    session?.cancelSegmenter()
                    unloadModel()
                    unloadTrimmer()
                } catch (t: Throwable) {
                    Log.e(TAG, "Cleanup after destroy failed", t)
                }
            }
        } catch (_: RejectedExecutionException) {
            session?.cancelSegmenter()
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
     * (Re)load the selected local model, or just free the current one in cloud mode. The old model
     * is released before the new one loads, so two large models are never in memory at once.
     * Called from MainActivity when the model, the thread count or the mode changes.
     */
    fun reloadModel() {
        // Asked for (a setting changed, or a model was downloaded again): try even a failed model.
        failedLoad = null
        queueLoad(replace = true)
    }

    /**
     * Load the model if it isn't loaded by the time this runs on the model thread. Queued, not
     * checked here, so an idle release already running on that thread is followed by a load.
     */
    private fun ensureModelLoaded() {
        cancelIdleRelease()
        queueLoad(replace = false)
    }

    /** On the model thread: load the selected model if none is loaded; [replace] frees the current one first. */
    private fun queueLoad(replace: Boolean) {
        if (destroyed) return
        pendingLoads.incrementAndGet()
        val submitted = submitModelTask {
            try {
                if (destroyed) return@submitModelTask
                if (replace) unloadModel()
                if (!destroyed && localTranscriber == null && prefs().useLocal()) {
                    val loaded = loadSelectedModel()
                    if (destroyed) { loaded?.release(); return@submitModelTask }
                    synchronized(transcriberLock) { localTranscriber = loaded }
                    Log.i(TAG, if (loaded != null) "Local model loaded" else "No usable local model")
                }
            } finally {
                pendingLoads.decrementAndGet()
                if (!destroyed) runOnMain { if (!destroyed) scheduleIdleRelease() }
            }
        }
        if (!submitted) pendingLoads.decrementAndGet()
    }

    /**
     * Whisper takes the language at load time; the other models ignore it. Checked on the model
     * thread, after any load already queued, and an unloaded model reads the new language when the
     * next dictation loads it.
     */
    private fun reloadWhisperForLanguage() {
        submitModelTask {
            val loaded = localTranscriber
            if (!destroyed && loaded != null && loaded.isWhisper && loaded.language != prefs().language()) reloadModel()
        }
    }

    private fun unloadModel() {
        synchronized(transcriberLock) {
            localTranscriber?.release()
            localTranscriber = null
        }
        CpuPin.clear()
    }

    private fun unloadTrimmer() {
        synchronized(trimmerLock) {
            while (trimmerBusy) waitOnTrimmerLock()
            silenceTrimmer?.release()
            silenceTrimmer = null
        }
        synchronized(liveVadLock) {
            if (liveVadInUse) releaseLiveVadWhenFree = true
            else {
                liveVad?.release()
                liveVad = null
            }
        }
    }

    /**
     * Check out the live VAD. It stays loaded between dictations; [Vad.reset] clears the last
     * recording. If a previous segmenter still holds it, this returns a fresh VAD instead of
     * touching the native object from two threads.
     */
    private fun reuseLiveVad(): Vad? {
        synchronized(liveVadLock) {
            if (destroyed) return null
            val pooled = liveVad
            if (pooled != null && !liveVadInUse) {
                liveVadInUse = true
                pooled.reset()
                return pooled
            }
            if (pooled == null) {
                val created = SilenceTrimmer.createVad(SilenceTrimmer.modelFile(this), minSilence = LiveSegmenter.PAUSE_S)
                    ?: return null
                liveVad = created
                liveVadInUse = true
                return created
            }
        }
        return SilenceTrimmer.createVad(SilenceTrimmer.modelFile(this), minSilence = LiveSegmenter.PAUSE_S)
    }

    /** Return a VAD checked out by [reuseLiveVad]. An extra VAD is released. */
    private fun returnLiveVad(vad: Vad) {
        synchronized(liveVadLock) {
            if (vad !== liveVad) {
                vad.release()
                return
            }
            liveVadInUse = false
            if (releaseLiveVadWhenFree || destroyed) {
                liveVad?.release()
                liveVad = null
                releaseLiveVadWhenFree = false
            }
        }
    }

    /** What failed to load in this session (model, threads, language, cluster); see [loadSelectedModel]. */
    @Volatile private var failedLoad: List<Any>? = null

    /**
     * Thread count for a local model. An active cluster pin caps the count to the cores it can
     * use; without one (Automatic, or no usable core) the saved count applies.
     */
    private fun transcriptionThreads(): Int =
        CpuClusters.cappedThreads(prefs().numThreads(), CpuPin.maskFor(prefs().cpuCluster())?.size)

    /**
     * Load the selected model, or null. A load that failed isn't tried again with the same settings
     * until the next dictation or retry ([advanceSession]): it can take seconds to fail, and the
     * start and the end of a recording would both try it.
     */
    private fun loadSelectedModel(): LocalTranscriber? {
        val available = LocalTranscriber.availableModels(this)
        val selected = prefs().modelName()
        val name = selected.takeIf { it in available } ?: available.firstOrNull() ?: return null
        val threads = transcriptionThreads()
        val cluster = prefs().cpuCluster()
        val attempt = listOf(name, threads, prefs().language(), cluster)
        if (attempt == failedLoad) return null
        CpuPin.prepareLoad(cluster)
        var loaded: LocalTranscriber? = null
        try {
            loaded = LocalTranscriber.create(File(LocalTranscriber.modelsDir(this), name), threads, prefs().language())
            return loaded
        } finally {
            // Also when the load throws an Error (out of memory, a missing native library), which
            // create doesn't catch: the model thread must not stay pinned.
            failedLoad = if (loaded == null) attempt else null
            if (loaded != null) CpuPin.afterLoad(cluster) else CpuPin.clear()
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
        val minutes = prefs().idleReleaseMinutes()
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
    private fun updateOverlayVisibility(graceOver: Boolean = false) {
        val view = overlayView ?: return
        val params = layoutParams ?: return
        val onlyWhileTyping = prefs().overlayKeyboardOnly()
        val busy = dictation.overlayBusy
        // With the input-method hooks (Android 13+) the typing state is in memory, and the keyguard
        // is an IPC: it is asked only when the button would show otherwise. Before 13 the typing
        // check asks the foreground app, so there the keyguard still goes first.
        val hooks = onlyWhileTyping && typing.hooksActive
        val typingByHooks = hooks && !busy && isTyping()
        val locked = !busy && (!hooks || typingByHooks) && isLocked()
        val show = shouldShowButton(
            onlyWhileTyping = onlyWhileTyping,
            busy = busy,
            locked = locked,
            typing = if (hooks) typingByHooks && !locked else !busy && !locked && onlyWhileTyping && isTyping(),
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

    private fun isTyping(): Boolean {
        if (!typing.hooksActive) updateLegacyFocus()
        if (typing.needsImeVisibility(packageName) && imeDirty) {
            imeDirty = false
            typing.imeVisible = queryImeVisible()
        }
        return typing.isTyping(packageName)
    }

    /** Before Android 13 there are no input-method hooks: the focused field stands in for them. */
    private fun updateLegacyFocus() {
        val focus = focusedField()
        if (focus != null && focus.isEditable) {
            val inputType = focus.inputType.takeIf { it != InputType.TYPE_NULL } ?: InputType.TYPE_CLASS_TEXT
            typing.onStartInput(focus.packageName?.toString(), inputType, focus.isPassword || InputTypes.isPassword(inputType))
        } else {
            typing.onFinishInput()
        }
        recycleNode(focus)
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
        setKeepScreenOn(current.holdsNative && prefs().keepScreenOn())
        languageBadge?.apply {
            val target = translateTo
            visibility = if (target != null && current.overlayBusy) View.VISIBLE else View.GONE
            text = target?.uppercase().orEmpty()
        }
        setDiscardVisible(current.retrying && overlayView?.isVisible == true)
        val showGlow = current.recording && prefs().edgeGlow()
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
        val languages = Translation.arcLanguages(prefs().translationLanguages(), prefs().language())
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
        // On a worker: the cancel waits for the segmenter thread. The stop path finds no segmenter
        // then (or cancels it itself, see whisperTranslates) and takes the normal path.
        if (method == Translation.Method.WHISPER) captureSession?.let { session ->
            thread(name = "Budgie:cancel-live") { session.cancelSegmenter() }
        }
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
        val session = releaseRecorder()
        thread(name = "Budgie:abort") {
            joinReader(session)
            session?.cancelSegmenter()
        }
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

    private fun startRecording(cleanup: Boolean, held: Boolean = false) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED) {
            showFeedback("Allow the microphone in the Budgie app", 3000); return
        }

        val readSize = AudioRecord.getMinBufferSize(
            Audio.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        if (readSize <= 0) { showFeedback("Microphone not available", 3000); return }
        // Reads stay small (level updates, live parts), but the recorder holds a second of audio, so
        // a reader thread that is briefly held up (a busy CPU, the live segmenter catching up) loses nothing.
        val recorderBuffer = maxOf(readSize * 2, RECORDER_BUFFER_BYTES)

        // VOICE_RECOGNITION is the source meant for speech recognition (no voice-call processing).
        val source = if (prefs().micSource() == Prefs.MIC_RAW) MediaRecorder.AudioSource.MIC
            else MediaRecorder.AudioSource.VOICE_RECOGNITION

        // Creating or starting the recorder fails when another app (or a call) holds the microphone.
        val recorder = try {
            AudioRecord(source, Audio.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, recorderBuffer)
        } catch (_: SecurityException) { showFeedback("Microphone not allowed", 3000); return }
        catch (_: IllegalArgumentException) { showFeedback("Microphone not available", 3000); return }

        val started = recorder.state == AudioRecord.STATE_INITIALIZED && try {
            recorder.startRecording()
            recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING
        } catch (_: IllegalStateException) { false }
        if (!started) {
            recorder.release()
            showFeedback("Microphone is busy", 3000)
            return
        }

        val session = CaptureSession(recorder)
        captureSession = session
        cleanupThisDictation = cleanup
        translateTo = null
        captureTargetField()
        val sessionId = advanceSession()
        enter(Dictation.Recording(sessionId), sessionId)
        vibrate(if (held && cleanup) Haptic.CLEANUP else Haptic.CLICK)

        recordingLimitMs(prefs().maxRecordingMinutes())?.let { limit ->
            handler.postDelayed(recordingLimit, limit)
            recordingWarningMs(limit)?.let { handler.postDelayed(recordingWarning, it) }
        }

        // Load the local model while the user speaks if it was released for inactivity.
        if (prefs().useLocal()) ensureModelLoaded()

        // Filtered as it comes in, so the VAD, the live parts, uploads and retries all get the same audio.
        val highPass = if (prefs().cleanAudio()) Audio.HighPass() else null

        try {
            session.thread = thread(name = "Budgie:recorder") {
                try {
                    Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
                    val buf = ByteArray(readSize)
                    var lastLevelAt = 0L
                    var emptyReads = 0
                    while (session.active.get()) {
                        val n = recorder.read(buf, 0, buf.size)
                        if (n > 0) {
                            emptyReads = 0
                            highPass?.process(buf, n)
                            session.appendAudio(buf, n)
                            val now = SystemClock.elapsedRealtime()
                            if (now - lastLevelAt >= LEVEL_UPDATE_MS) {
                                lastLevelAt = now
                                session.latestLevel = MicLevel.of(buf, n)
                                if (session.levelPosted.compareAndSet(false, true)) {
                                    handler.post {
                                        session.levelPosted.set(false)
                                        if (isSessionActive(sessionId)) {
                                            val level = session.latestLevel
                                            budgie?.setLevel(level)
                                            edgeGlows.forEach { it.setLevel(level) }
                                        }
                                    }
                                }
                            }
                        } else if (n < 0) {
                            Log.w(TAG, "Recorder read failed: $n")
                            break
                        } else if (++emptyReads >= MAX_EMPTY_READS) {
                            // A recorder that keeps returning nothing would spin this loop at audio priority.
                            Log.w(TAG, "Recorder returns no audio")
                            break
                        } else {
                            Thread.sleep(EMPTY_READ_WAIT_MS)
                        }
                    }
                } catch (t: Throwable) {
                    Log.e(TAG, "Recording failed", t)
                } finally {
                    try { recorder.release() } catch (_: Exception) {}
                    // Ended by itself (the microphone was taken away): transcribe what was captured.
                    if (session.active.get()) runOnMain {
                        if (captureSession === session && dictation.recording) stopAndTranscribe()
                    }
                }
            }
            // Loading the VAD takes a moment; the reader records meanwhile and the segmenter catches up.
            // One segmenter thread loads the VAD, then feeds it. The reader does not wait on that work.
            if (wantsLiveSegmenter()) session.startLiveFeed {
                val segmenter = try {
                    createLiveSegmenter(sessionId)
                } catch (t: Throwable) {
                    Log.e(TAG, "Live transcription unavailable", t)
                    null
                }
                // Without a segmenter there is nothing to feed: end the thread instead of waking it per buffer.
                if (session.attachSegmenter(segmenter)) session.runLiveFeedLoop()
            }
        } catch (t: Throwable) {
            // Starting a thread failed (out of memory): give up on this recording, don't crash.
            Log.e(TAG, "Could not start recording", t)
            if (captureSession === session) captureSession = null
            session.active.set(false)
            session.cancelSegmenter()
            try { recorder.stop() } catch (_: IllegalStateException) {}
            if (session.thread == null) try { recorder.release() } catch (_: Exception) {}
            enter(Dictation.Idle, sessionId)
            showFeedback("Microphone not available", 3000)
        }
    }

    /** Local dictations with silence trimming are transcribed in parts while recording, unless that is switched off. */
    private fun wantsLiveSegmenter(): Boolean =
        prefs().useLocal() && prefs().trimSilence() && prefs().liveTranscription()

    /**
     * Runs on a thread of its own. A part whose dictation was cancelled or discarded meanwhile is
     * skipped when its turn on [modelExecutor] comes.
     */
    private fun createLiveSegmenter(sessionId: Long): LiveSegmenter? {
        if (!isSessionActive(sessionId)) return null
        if (LocalTranscriber.availableModels(this).isEmpty()) return null
        val vad = reuseLiveVad() ?: return null
        val normalize = prefs().cleanAudio()
        return LiveSegmenter(vad, onClosed = { returnLiveVad(vad) }) { part ->
            try {
                // Queued behind a model load, like a whole recording.
                modelExecutor.submit<String?> {
                    if (!isSessionActive(sessionId)) null
                    else {
                        // Each part gets its own level, like a whole recording would.
                        if (normalize) Audio.normalize(part)
                        pinnedDecode {
                            synchronized(transcriberLock) { localTranscriber?.transcribe(part, Audio.SAMPLE_RATE) }
                        }
                    }
                }
            } catch (_: RejectedExecutionException) {
                CompletableFuture.completedFuture(null)
            }
        }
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
        val sessionId = activeSessionId
        enter(Dictation.Transcribing(sessionId), sessionId)
        val session = releaseRecorder()
        vibrate()
        thread(name = "Budgie:transcribe") {
            var pcm: ByteArray? = null
            try {
                joinReader(session)
                val audio = session?.snapshotAudio() ?: ByteArray(0)
                pcm = audio
                // Keep the recording for a retry before waiting for the segmenter (up to
                // SEGMENTER_JOIN_MS), so a hold meanwhile stops with the recording, not without it.
                if (audio.isNotEmpty()) setPending(sessionId, RetryPayload.Audio(audio))
                val segmenter = session?.takeSegmenter()
                session?.dropAudio()
                if (audio.isEmpty()) {
                    segmenter?.cancel()
                    finish("No audio captured", sessionId)
                    return@thread
                }
                if (segmenter != null && !whisperTranslates()) transcribeLive(segmenter, audio, sessionId)
                else { segmenter?.cancel(); transcribe(audio, trim = prefs().trimSilence(), sessionId = sessionId) }
            } catch (t: Throwable) {
                Log.e(TAG, "Transcription failed", t)
                fail(pcm?.takeIf { it.isNotEmpty() }, "Something went wrong (${t.javaClass.simpleName})", sessionId)
            }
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
     * Runs on a worker thread: waits for the parts transcribed while recording plus the last one.
     * If a part failed, the whole recording goes through the normal path, which reports the error.
     */
    @WorkerThread
    private fun transcribeLive(segmenter: LiveSegmenter, pcm: ByteArray, sessionId: Long) {
        val t0 = SystemClock.elapsedRealtime()
        val earlyParts = segmenter.partCount
        when (val result = segmenter.finish()) {
            is LiveSegmenter.Result.Text -> {
                Log.i(TAG, "Live transcription: ${result.parts} part(s), $earlyParts while recording, ${SystemClock.elapsedRealtime() - t0}ms after stop")
                handleTranscriptionResult(result.text, sessionId = sessionId)
            }
            LiveSegmenter.Result.NoSpeech -> fail(pcm, "No speech detected", sessionId)
            LiveSegmenter.Result.Failed -> {
                if (!isSessionActive(sessionId)) return
                Log.w(TAG, "Live transcription failed, transcribing the whole recording")
                transcribe(pcm, trim = true, sessionId = sessionId)
            }
        }
    }

    /** Screen turned off while recording: drop the audio so a pocket recording isn't sent anywhere. */
    @AnyThread
    private fun cancelRecording() {
        runOnMain {
            if (abortRecording()) showFeedback("Recording cancelled: screen turned off", 3000)
        }
    }

    private fun retry() {
        val payload = (dictation as? Dictation.Retry)?.payload ?: run { enter(Dictation.Idle); return }
        val sessionId = advanceSession()
        // A retry is tapped where the text should go now.
        captureTargetField()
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
        val useLocal = prefs().useLocal()
        val normalize = prefs().cleanAudio()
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
        var samples = Audio.pcmToFloats(pcm)
        if (trim) {
            val trimmed = trimSilence(samples)
            if (trimmed == null) { fail(pcm, "No speech detected", sessionId); return }
            Log.i(TAG, "Trimmed silence: ${samples.size / Audio.SAMPLE_RATE}s -> ${trimmed.size / Audio.SAMPLE_RATE}s")
            samples = trimmed
        }
        // After trimming, so the level is measured on the speech that is sent.
        if (normalize) {
            val gain = Audio.normalize(samples)
            Log.i(TAG, "Normalized level: gain %.1f dB".format(20 * log10(gain)))
        }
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
        CpuPin.beforeDecode(prefs().cpuCluster())
        try {
            return decode()
        } finally {
            CpuPin.afterDecode()
        }
    }

    private fun transcribeLocal(pcm: ByteArray, samples: FloatArray, sessionId: Long) {
        if (!isSessionActive(sessionId)) return
        try {
            val text = synchronized(transcriberLock) {
                val transcriber = localTranscriber ?: return fail(pcm, "Couldn't load the local model", sessionId)
                pinnedDecode {
                    val t0 = SystemClock.elapsedRealtime()
                    transcriber.transcribe(samples, Audio.SAMPLE_RATE).also {
                        val ms = SystemClock.elapsedRealtime() - t0
                        Log.i(TAG, "Local transcription: ${ms}ms, ${samples.size / Audio.SAMPLE_RATE}s audio")
                    }
                }
            }
            handleTranscriptionResult(text, sessionId = sessionId)
        } catch (e: Throwable) {
            // Also OutOfMemoryError (a long recording with a large model), which gets a message of its own.
            Log.e(TAG, "Local transcription failed", e)
            fail(pcm, ErrorMessages.local(e), sessionId)
        }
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
                val cluster = prefs().cpuCluster()
                CpuPin.prepareLoad(cluster)
                val whisper = try {
                    LocalTranscriber.create(
                        File(LocalTranscriber.modelsDir(this), name), transcriptionThreads(), prefs().language()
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
        TranscriberClient.transcribe(upload, target, prefs().language(), handle) { result ->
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

    private fun trimSilence(samples: FloatArray): FloatArray? {
        // After onDestroy nothing would release a trimmer made now (unloadTrimmer has run).
        if (destroyed) return null
        var failed = false
        val trimmer = synchronized(trimmerLock) {
            while (trimmerBusy) waitOnTrimmerLock()
            if (destroyed) return null
            if (silenceTrimmer == null && !trimmerFailed) {
                silenceTrimmer = SilenceTrimmer.create(SilenceTrimmer.modelFile(this))
                trimmerFailed = silenceTrimmer == null
            }
            // Read under the lock: the pref listener may reset it right after.
            failed = trimmerFailed
            silenceTrimmer?.also { trimmerBusy = true }
        }
        // Without a working VAD the recording is used as is. The VAD pass runs outside the lock.
        if (trimmer == null) return if (failed) samples else null
        return try {
            trimmer.trim(samples)
        } finally {
            synchronized(trimmerLock) {
                trimmerBusy = false
                @Suppress("PLATFORM_CLASS_MAPPED_TO_KOTLIN")
                (trimmerLock as java.lang.Object).notifyAll()
            }
        }
    }

    /** Call under [trimmerLock]. */
    private fun waitOnTrimmerLock() {
        try {
            @Suppress("PLATFORM_CLASS_MAPPED_TO_KOTLIN")
            (trimmerLock as java.lang.Object).wait()
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw e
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
        val prompt = Translation.prompt(currentCleanupPrompt(), prefs().language(), language)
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

    private fun vocabulary() = Vocabulary.parse(prefs().getString(Prefs.VOCABULARY, null))

    /** Distinct patterns, so the thumb that covers the button still feels what happened. */
    private enum class Haptic { CLICK, CLEANUP, DISCARD, TICK, WARNING }

    private fun vibrate(kind: Haptic = Haptic.CLICK) {
        if (!prefs().haptics()) return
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

    // --- Text injection ---

    /**
     * The app the dictation started in: the text goes there or only to the clipboard. Written by
     * [captureTargetField] and read by the insert, both on [insertHandler].
     */
    @Volatile private var targetPackage: String? = null

    /** Created on first use, on the main thread; quit in [onDestroy]. */
    private var insertHandler: Handler? = null

    private fun insertHandler(): Handler =
        insertHandler ?: Handler(HandlerThread("Budgie:insert").apply { start() }.looper).also { insertHandler = it }

    /** On [insertHandler]: without a field that has input, this asks the foreground app and waits for it. */
    private fun currentInputPackage(): String? = typing.activeInputPackage ?: activeWindowPackage()

    private fun activeWindowPackage(): String? = try {
        rootInActiveWindow?.let { root -> root.packageName?.toString().also { recycleNode(root) } }
    } catch (_: Exception) { null }

    /**
     * Any thread. Insert [text] into the focused field and end the dictation. [insert] runs on
     * [insertHandler]: finding the field and writing to it wait for the target app, so an app whose
     * UI thread hangs can't freeze the button. [feedback] replaces the default message after a
     * successful insert.
     */
    @AnyThread
    private fun deliver(text: String, sessionId: Long, feedback: String? = null) {
        runOnMain {
            if (!isSessionActive(sessionId)) return@runOnMain
            // The text is on its way: a hold now ends without a retry (that could insert it twice),
            // and the watchdog has nothing left to wait for (enter drops it and the call).
            enter(Dictation.Inserting(sessionId), sessionId)
            insertHandler().post {
                val method = try {
                    insert(text)
                } catch (t: Throwable) {
                    Log.e(TAG, "Insert failed", t)
                    try { copyToClipboard(text) } catch (_: Exception) {}
                    InsertResult.FAILED
                }
                handler.post {
                    if (destroyed) return@post
                    // Shown even if a hold ended the dictation meanwhile: the text did go somewhere.
                    reportInsert(method, feedback)
                    finish(sessionId = sessionId)
                }
            }
        }
    }

    /** Main thread. */
    private fun reportInsert(method: InsertResult, feedback: String?) {
        Log.i(TAG, "Insert: $method")
        val message = when (method) {
            InsertResult.COMMITTED, InsertResult.SET_TEXT -> feedback
            InsertResult.PASTED -> feedback ?: "Pasted (also on the clipboard)"
            InsertResult.OTHER_APP -> "You switched apps: copied to the clipboard"
            InsertResult.NO_FIELD -> "No text field focused: copied to the clipboard"
            InsertResult.PASSWORD -> "Not typed into a password field"
            InsertResult.FIELD_CHANGED -> "You switched to another field: copied to the clipboard"
            InsertResult.UNCONFIRMED -> "Couldn't confirm the text went in: also copied to the clipboard"
            InsertResult.FAILED -> "Couldn't insert: copied to the clipboard"
        }
        message?.let { showFeedback(it, if (method.inserted && feedback == null) 2000 else 3500) }
    }

    private enum class InsertResult(val inserted: Boolean) {
        COMMITTED(true), SET_TEXT(true), PASTED(true),
        OTHER_APP(false), FIELD_CHANGED(false), NO_FIELD(false), PASSWORD(false), UNCONFIRMED(false), FAILED(false),
    }

    /**
     * The input-focused field when the dictation started (or a retry was tapped). Read and written
     * on [insertHandler] only, so the capture always comes before the insert that checks it.
     */
    private var targetField: AccessibilityNodeInfo? = null

    /**
     * Main thread. Notes the app and the field the text should go to. The app with input is read
     * here, at the tap; only when no field has input (always so before Android 13 in "always"
     * mode) is the foreground app asked, on [insertHandler], since that call waits for the app.
     */
    private fun captureTargetField() {
        val inputPackage = typing.activeInputPackage
        insertHandler().post {
            targetPackage = inputPackage ?: activeWindowPackage()
            recycleNode(targetField)
            targetField = focusedField()
        }
    }

    private fun focusedField(): AccessibilityNodeInfo? =
        try { findFocus(AccessibilityNodeInfo.FOCUS_INPUT) } catch (_: Exception) { null }

    /**
     * On [insertHandler]. In this order:
     * 1. The text goes only to the app the dictation started in, and only to the same field: two
     *    nodes are equal only when they are the same view in the same window, so moving to another
     *    chat of the same app (a new screen, a new field) only copies the text.
     * 2. Android 13+: commit it through the input connection the system gives the service, like a
     *    keyboard does ([commitViaInputMethod]). Formatting, cursor and undo stay intact.
     * 3. Write it at the caret with `ACTION_SET_TEXT`, only where the caret is known, and read the
     *    field back to confirm ([setTextAtCaret]).
     * 4. Copy it to the clipboard and paste.
     * Never into a password field, and never onto the clipboard for one either.
     */
    private fun insert(text: String): InsertResult {
        if (!sameTargetApp(targetPackage, currentInputPackage())) {
            copyToClipboard(text); return InsertResult.OTHER_APP
        }
        val started = targetField
        val now = focusedField()
        val held = mutableListOf<AccessibilityNodeInfo>()
        try {
            // Nothing focused now (or the app didn't answer) is no proof of a change: the steps below check.
            if (started != null && now != null && started != now) {
                if (isPasswordNode(now)) return InsertResult.PASSWORD
                copyToClipboard(text); return InsertResult.FIELD_CHANGED
            }
            // Before the keyboard commit, which only knows the editor's input type: an app can
            // flag a field as a password for accessibility and still report a plain text type.
            if (now != null && isPasswordNode(now)) return InsertResult.PASSWORD
            // A missing focused node cannot prove the field is not a password. Skip the commit.
            if (mayCommitViaInputMethod(now != null) && commitViaInputMethod(text)) return InsertResult.COMMITTED

            // Reuse the node from this insert() call. Do not write with targetField from dictation start.
            val walked = now == null
            val found = reuseFocusedField(now) { findInjectionCandidates() }
            if (walked) held.addAll(found)
            val all = if (walked) found else found.filter(::isTextTarget)
            Log.i(TAG, "Focused text fields: ${all.size}")
            val candidates = all.filterNot(::isPasswordNode)
            if (candidates.isEmpty()) {
                if (all.isNotEmpty()) return InsertResult.PASSWORD
                copyToClipboard(text)
                return InsertResult.NO_FIELD
            }
            for (node in candidates) {
                when (setTextAtCaret(node, text)) {
                    SetText.CONFIRMED -> return InsertResult.SET_TEXT
                    // The app took the action but shows something else: pasting now could double the text.
                    SetText.UNCONFIRMED -> { copyToClipboard(text); return InsertResult.UNCONFIRMED }
                    SetText.NOT_DONE -> {}
                }
            }
            copyToClipboard(text)
            return if (candidates.any { pasteInto(it) }) InsertResult.PASTED else InsertResult.FAILED
        } finally {
            if (now !== started) recycleNode(now)
            held.forEach { if (it !== started && it !== now) recycleNode(it) }
        }
    }

    /**
     * On [insertHandler]; the connection's calls are one-way, so any thread will do.
     * Android 13+: type [text] like a keyboard through the input connection of the field that has
     * input. The system wraps the commit in a batch edit and finishes any half-typed word first.
     * The call reports nothing back, so it counts as done once the checks before it pass: the field
     * belongs to the app the dictation started in, takes text, and isn't a password field.
     */
    private fun commitViaInputMethod(text: String): Boolean {
        if (Build.VERSION.SDK_INT < 33) return false
        val ime = inputMethod ?: return false
        if (!ime.currentInputStarted) return false
        val info = ime.currentInputEditorInfo ?: return false
        val pkg = info.packageName
        if (pkg == null || pkg == packageName || !sameTargetApp(targetPackage, pkg)) return false
        if (!InputTypes.acceptsText(info.inputType) || InputTypes.isPassword(info.inputType)) return false
        val connection = ime.currentInputConnection ?: return false
        return try {
            connection.commitText(text, 1, null)
            true
        } catch (e: Exception) {
            Log.w(TAG, "commitText failed: ${e.javaClass.simpleName}")
            false
        }
    }

    /** Copy the transcript, marked sensitive so Android hides it in the clipboard preview. */
    private fun copyToClipboard(text: String) {
        val clip = ClipData.newPlainText("budgie", text)
        clip.description.extras = PersistableBundle().apply {
            // ClipDescription.EXTRA_IS_SENSITIVE, a constant since API 33; older versions read the same key.
            putBoolean("android.content.extra.IS_SENSITIVE", true)
        }
        (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(clip)
    }

    /**
     * Only the field with input focus is a target, in the active or focused window. Trying other
     * text fields could put the text into an unrelated one (a search bar, say).
     */
    private fun findInjectionCandidates(): List<AccessibilityNodeInfo> {
        val roots = buildList {
            rootInActiveWindow?.let { add(it) }
            windows?.filter { it.isActive || it.isFocused }?.forEach { window -> window.root?.let { add(it) } }
        }
        val candidates = mutableListOf<AccessibilityNodeInfo>()
        for (root in roots) {
            val node = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT).also { recycleNode(root) } ?: continue
            // A node that isn't used (no text target, or the same field found twice) goes back too.
            if (isTextTarget(node) && node !in candidates) candidates += node else recycleNode(node)
        }
        return candidates.sortedByDescending(::candidateScore)
    }

    /** The node says so, or its input type does (some apps only set the latter). */
    private fun isPasswordNode(node: AccessibilityNodeInfo) = node.isPassword || InputTypes.isPassword(node.inputType)

    /** Before Android 13 nodes come from a pool and should go back; since 13 this does nothing. */
    private fun recycleNode(node: AccessibilityNodeInfo?) {
        @Suppress("DEPRECATION")
        if (Build.VERSION.SDK_INT < 33) node?.recycle()
    }

    private fun isTextTarget(node: AccessibilityNodeInfo): Boolean {
        val className = node.className?.toString().orEmpty()
        return node.isEditable ||
            className.contains("EditText") ||
            className.contains("TerminalView") ||
            findCustomPasteAction(node) != null
    }

    private fun candidateScore(node: AccessibilityNodeInfo): Int {
        val className = node.className?.toString().orEmpty()
        var score = 0
        if (findCustomPasteAction(node) != null) score += 100
        if (className.contains("TerminalView")) score += 80
        if (node.isEditable) score += 60
        if (className.contains("EditText")) score += 20
        return score
    }

    private fun pasteInto(node: AccessibilityNodeInfo): Boolean {
        logNode("Paste into", node)
        findCustomPasteAction(node)?.let { action ->
            val ok = node.performAction(action.id)
            Log.i(TAG, "Custom action '${action.label}' (${action.id}) => $ok")
            if (ok) return true
        }
        val ok = node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        Log.i(TAG, "ACTION_PASTE => $ok")
        return ok
    }

    private enum class SetText { CONFIRMED, UNCONFIRMED, NOT_DONE }

    /**
     * Write the field's new text directly, only when the caret position is known (see
     * [insertAtCaret]), then put the caret after the inserted text and read the field back.
     */
    private fun setTextAtCaret(node: AccessibilityNodeInfo, text: String): SetText {
        if (!node.isEditable && node.className?.toString()?.contains("EditText") != true) return SetText.NOT_DONE
        logNode("Set text in", node)
        val insertion = insertAtCaret(
            node.text?.toString().orEmpty(), node.hintText?.toString(), node.isShowingHintText,
            node.textSelectionStart, node.textSelectionEnd, text
        ) ?: return SetText.NOT_DONE
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, insertion.text)
        }
        val ok = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        Log.i(TAG, "ACTION_SET_TEXT => $ok")
        if (!ok) return SetText.NOT_DONE
        node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, insertion.caret)
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, insertion.caret)
        })
        val confirmed = try { node.refresh() && node.text?.toString()?.contains(text) == true } catch (_: Exception) { false }
        Log.i(TAG, "Set text read back: $confirmed")
        return if (confirmed) SetText.CONFIRMED else SetText.UNCONFIRMED
    }

    private fun findCustomPasteAction(node: AccessibilityNodeInfo): AccessibilityNodeInfo.AccessibilityAction? =
        node.actionList.firstOrNull { action ->
            action.label?.toString()?.contains("paste", ignoreCase = true) == true
        }

    /** Logs the field's shape, never its content: the text belongs to other apps. */
    private fun logNode(prefix: String, node: AccessibilityNodeInfo) {
        val actions = node.actionList.joinToString { action ->
            action.label?.toString() ?: action.id.toString()
        }
        Log.i(
            TAG,
            "$prefix package=${node.packageName} class=${node.className} focused=${node.isFocused} editable=${node.isEditable} textLength=${node.text?.length ?: 0} actions=[$actions]"
        )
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

/** Use the node already fetched in this insert. Walk windows only when that fetch found none. */
internal fun <T> reuseFocusedField(focused: T?, find: () -> List<T>): List<T> =
    if (focused != null) listOf(focused) else find()

/**
 * The keyboard commit cannot read the accessibility password flag. Allow it only when
 * the focused node was found, so that flag was checked.
 */
internal fun mayCommitViaInputMethod(focusedNodeFound: Boolean): Boolean = focusedNodeFound

/** Button window. It overrides [performClick] because a touch listener handles taps. */
private class OverlayButton(context: Context) : FrameLayout(context) {
    override fun performClick(): Boolean = super.performClick()
}
