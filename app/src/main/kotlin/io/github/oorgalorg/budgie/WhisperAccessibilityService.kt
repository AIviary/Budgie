package io.github.oorgalorg.budgie

import android.annotation.SuppressLint
import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.InputMethod
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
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
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.inputmethod.EditorInfo
import androidx.annotation.AnyThread
import androidx.annotation.MainThread
import androidx.annotation.RequiresApi
import androidx.annotation.WorkerThread
import androidx.core.content.ContextCompat
import io.github.oorgalorg.budgie.Prefs.cleanupMode
import io.github.oorgalorg.budgie.Prefs.overlayKeyboardOnly
import io.github.oorgalorg.budgie.Prefs.translationLanguages
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutorService
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.math.log10

// PR 9: the class declaration and the companion are rewritten from the description.
class WhisperAccessibilityService :
    AccessibilityService() {

    companion object Shared {
        // PR 9: set by onServiceConnected and onDestroy.
        @Volatile var instance: WhisperAccessibilityService? = null; private set

        // PR 9: called on the main thread when the service starts and when it stops.
        @Volatile var onRunningChanged: (() -> Unit)? = null

        fun isEnabled(context: Context): Boolean = TODO("PR 9")

        private const val TAG = "Budgie"
        /** Moving from one field to the next ends input and starts it again; don't flicker in between. */
        private const val HIDE_GRACE_MS = 150L
        private const val LEVEL_UPDATE_MS: Long = 50 // PR 9 (PR 3's 50 ms)
        /** One second of 16 kHz PCM16. */
        private const val RECORDER_BUFFER_BYTES = 32_000
        /** Stop waiting for the live segmenter thread after this many milliseconds. */
        private const val SEGMENTER_JOIN_MS = 2000L
        /** Reads without audio in a row (a second of them) after which the recording counts as ended. */
        private const val MAX_EMPTY_READS = 100
        private const val EMPTY_READ_WAIT_MS = 10L
        /** Room in the capture buffer past the recording limit; see [startRecording]. */
        private const val LIMIT_SLACK_MS = 5_000L
        /** An English pick whose Whisper lookup answered after its recording had ended. */
        private const val WHISPER_CHECK_TOO_LATE = "Not translated: the recording ended before Budgie had checked for a Whisper model"

    }

    // PR 9: the dictation, its sessions and the network step's call live in [DictationState].
    private val state = DictationState()
    // PR 9: read-only views that the kept code (PRs 1, 3, 5, 6) reads.
    private val dictation: Dictation get() = state.current
    private val destroyed: Boolean get() = state.destroyed

    private fun advanceSession(): Long = TODO("PR 9")

    private fun isSessionActive(sessionId: Long): Boolean = TODO("PR 9")

    private fun setPending(sessionId: Long, payload: RetryPayload): Boolean = TODO("PR 9")

    /**
     * One recording: the recorder, its reader thread and the latest level. The PCM buffer and the
     * live-segmenter thread are [live]; [limitBytes] (0 = no limit) caps how far its buffer grows
     * ahead of need.
     */
    private class CaptureSession(val recorder: AudioRecord, limitBytes: Int) {
        val active = AtomicBoolean(true)
        @Volatile var thread: Thread? = null
        @Volatile var latestLevel = 0f
        val levelPosted = AtomicBoolean(false)
        val live = LiveCapture<LiveSegmenter>(joinTimeoutMs = SEGMENTER_JOIN_MS, capacityLimit = limitBytes)
    }

    private var captureSession: CaptureSession? = null
    private val handler: Handler = Handler(Looper.getMainLooper()) // PR 9

    /**
     * This dictation's text goes through the cleanup model: set when it starts (Always, or a hold
     * outside Never), cleared by the skip chip, kept for its retry.
     */
    @Volatile
    private var cleanupThisDictation: Boolean = false

    /** The language picked on the arc for this dictation and its retry; null leaves the text as spoken. */
    @Volatile
    private var translateTo: String? = null

    // Declared before the overlay, which shares it.
    private val haptics = Haptics(this) { prefs()[Prefs.HAPTICS] }

    /** The button and its satellite windows (docs/specs/05-button-and-arc.md). */
    private val overlay = ButtonOverlay(this, haptics, object : ButtonOverlay.Host {
        override val state: Dictation get() = dictation
        override val cleanupThisDictation: Boolean get() = this@WhisperAccessibilityService.cleanupThisDictation
        override val translateTo: String? get() = this@WhisperAccessibilityService.translateTo
        override val cleanupMode: String get() = prefs().cleanupMode()
        override val offeredLanguages: List<String> get() = offeredLanguages()
        override fun onTap() = this@WhisperAccessibilityService.onTap()
        override fun onHold() = this@WhisperAccessibilityService.onHold()
        override fun onArcRelease(choice: ArcChoice?) = this@WhisperAccessibilityService.onArcRelease(choice)
        override fun onDiscard() = discardFailed()
        override fun onAccessibilityLongClick() = this@WhisperAccessibilityService.onAccessibilityLongClick()
        override fun onTranslateAction(choice: ArcChoice): Boolean = this@WhisperAccessibilityService.onTranslateAction(choice)
        override fun evaluateVisibility() = requestEvaluate()
    })

    // Single worker thread with idle timeout; prevents holding a thread when idle.
    private val modelExecutor: ExecutorService = ThreadPoolExecutor(
        1, 1, 60L, TimeUnit.SECONDS, LinkedBlockingQueue(),
        { runnable -> Thread(runnable, CpuPin.MODEL_THREAD) },
    ).apply { allowCoreThreadTimeOut(true) }
    // PR 9: the loaded model, its failed-load memory and its release (built on a LocalModelSource
    // that the service implements).
    private lateinit var models: ModelHolder<LocalTranscriber>

    /** The one VAD for live parts and trimming, kept between dictations. */
    private val vadPool = VadPool { SileroDetector.load(SilenceTrimmer.modelFile(this)) }

    private fun hasLoadedNative(): Boolean = models.loaded || vadPool.loaded

    // PR 9: the idle timer, releaseIdleResources and the release after a dictation.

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
        override fun onReceive(context: Context?, intent: Intent?): Unit = TODO("PR 9")
    }

    /** Android calls it on the main thread, once per key whose value changed (null: all were cleared). */
    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
        // PR 9: the overlay_mode, idle_release_minutes and trim_silence branches.
        // The keep-screen-on flag and the glow apply at once, mid-dictation too; D2's actions follow
        // the offered languages and the cleanup mode, and exist only while Idle.
        if (key == null || key in BUTTON_LOOK_KEYS) handler.post { if (!destroyed) overlay.render() }
        else if (key in BUTTON_ACTION_KEYS) handler.post { if (!destroyed && dictation is Dictation.Idle) overlay.render() }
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

    override fun onServiceConnected(): Unit = TODO("PR 9")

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

    override fun onAccessibilityEvent(event: AccessibilityEvent?): Unit = TODO("PR 9")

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

    override fun onInterrupt(): Unit = TODO("PR 9")

    override fun onTrimMemory(level: Int): Unit = TODO("PR 9")

    @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
    override fun onLowMemory(): Unit = TODO("PR 9")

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
        // Dark mode or a new wallpaper; the arc, if open, is recolored and stays.
        overlay.setColors(OverlayColors.from(this))
        // The window metrics follow the new configuration a moment later.
        handler.post { if (!destroyed) overlay.place(rotated = false) }
    }

    override fun onDestroy(): Unit = TODO("PR 9")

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

    @AnyThread
    private fun submitModelTask(task: () -> Unit): Boolean = TODO("PR 9")

    /** PR 6's public method (DownloadService on Done); PR 9 rebuilds it on [ModelHolder.loadNow]. */
    @AnyThread
    fun loadSelectedModelNow(): Unit = TODO("PR 9")

    @AnyThread
    private fun syncModel(allowLoad: Boolean): Unit = TODO("PR 9")

    @AnyThread
    private fun ensureModelLoaded(): Unit = TODO("PR 9")

    private fun isInteractive(): Boolean = (getSystemService(POWER_SERVICE) as PowerManager).isInteractive

    /**
     * Shows the button per [shouldShowButton]: while recording, transcribing or offering a retry;
     * otherwise never on the lock screen, and in "only while typing" mode only while a text field
     * has input ([TypingSignals]). It is hidden, not removed, so it keeps its place; the hidden
     * window is made untouchable, or it would swallow taps meant for the app below. Driven by
     * events, with no polling.
     */
    private fun updateOverlayVisibility(graceOver: Boolean = false, startLookup: Boolean = true) {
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

    @MainThread
    private fun queryImeVisible(): Boolean = TODO("PR 9")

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

    @AnyThread
    private fun enter(next: Dictation, sessionId: Long? = null, onEnter: () -> Unit = {}): Unit = TODO("PR 9")

    // --- Taps, holds and the arc (docs/specs/05-button-and-arc.md) ---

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

    /** The hold fired for the state the press began in; from Idle it opens the arc. */
    @MainThread
    private fun onHold() {
        when (dictation) {
            Dictation.Idle -> {
                startHeldRecording()
                val recording = dictation as? Dictation.Recording ?: return
                val offered = offeredLanguages()
                val choices = RadialMenu.choices(offered, RadialMenu.skipCleanupOnArc(prefs().cleanupMode()))
                if (!overlay.showArc(choices)) return
                // English may be picked without a provider: ask the model folders now, off the main thread.
                if ("en" in offered && !prefs().postProcessingTarget().isConfigured) checkWhisper(recording.sessionId)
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

    /** TalkBack's double tap and hold: a hold without the arc. */
    @MainThread
    private fun onAccessibilityLongClick() {
        // No thumb to pick a chip with, so Idle records without the arc (D2's actions translate).
        if (dictation is Dictation.Idle) startHeldRecording() else onHold()
    }

    /** The arc was released over [choice], or over none. */
    @MainThread
    private fun onArcRelease(choice: ArcChoice?) {
        when (choice) {
            null -> if (cleanupThisDictation && dictation is Dictation.Recording) showFeedback("Recording with AI cleanup", 1500)
            is ArcChoice.Language -> pickTranslation(choice.code)
            ArcChoice.SkipCleanup -> skipCleanupThisDictation()
            ArcChoice.AddLanguage -> openSettings(TranslationSettingsActivity::class.java)
            ArcChoice.Settings -> openSettings(MainActivity::class.java)
        }
    }

    /**
     * D2: start a recording as a hold does, then apply [choice] as a release would. False when
     * nothing happened (not Idle, or the microphone refused), so TalkBack reports the action failed.
     */
    @MainThread
    private fun onTranslateAction(choice: ArcChoice): Boolean {
        if (dictation !is Dictation.Idle) return false
        when (choice) {
            is ArcChoice.Language -> startHeldRecording()
            // Without cleanup from the start, so the cleanup double pulse doesn't come first.
            ArcChoice.SkipCleanup -> startRecording(cleanup = false, held = true)
            // Never offered as actions.
            ArcChoice.AddLanguage, ArcChoice.Settings -> return false
        }
        if (dictation !is Dictation.Recording) return false
        if (choice is ArcChoice.Language) pickTranslation(choice.code) else skipCleanupThisDictation()
        return true
    }

    /** [Translation.offered] for the current prefs. */
    private fun offeredLanguages(): List<String> {
        val prefs = prefs()
        return Translation.offered(prefs.translationLanguages(), prefs[Prefs.LANGUAGE], prefs.postProcessingTarget().isConfigured)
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
        if (current != null && current.sessionId == check.sessionId && isSessionActive(check.sessionId)) {
            pickTranslation(code)
            return
        }
        // The recording that asked has ended: its text went out untranslated, and the user hears why.
        if (!found) {
            val (text, duration) = Translation.pickMessage(code, null)
            showFeedback(text, duration)
        } else {
            showFeedback(WHISPER_CHECK_TOO_LATE, 4000)
        }
    }

    /** Decides a language pick while recording; English without a provider asks the model folders off the main thread. */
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
                translateTo = code
                overlay.render()
                // Whisper translates the whole recording after the stop: the live parts aren't needed.
                if (pick.method == Translation.Method.WHISPER) captureSession?.live?.cancelLive()
                val (text, duration) = Translation.pickMessage(code, pick.method)
                showFeedback(text, duration)
            }
        }
    }

    /** This dictation only: the saved mode stays Always, and the next dictation is cleaned up again. */
    @MainThread
    private fun skipCleanupThisDictation() {
        if (dictation !is Dictation.Recording) return
        cleanupThisDictation = false
        overlay.render()
        showFeedback("Recording without AI cleanup", 1500)
    }

    /** Drop an active recording without starting transcription. Must run on the main thread. */
    private fun abortRecording(): Boolean {
        if (!dictation.recording) return false
        val sessionId = advanceSession()
        overlay.dismissArc()
        translateTo = null
        cleanupThisDictation = false
        enter(Dictation.Idle, sessionId)
        releaseRecorder()?.live?.cancelLive()
        return true
    }

    /** Drops the recording, then opens [screen] ("+" and "⚙" on the arc). */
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
        cleanupThisDictation = false
        haptics.play(Haptic.DISCARD)
        enter(Dictation.Idle, sessionId) {
            showFeedback(if (kept is RetryPayload.Text) "Text discarded" else "Recording discarded")
        }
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
        // How far the capture buffer may grow ahead of need: the limit as 16 kHz PCM16, plus a few
        // seconds for what arrives before the stop takes effect (the recorder holds a second).
        val limitBytes = limitMs?.let { ms ->
            ((ms + LIMIT_SLACK_MS) * Audio.SAMPLE_RATE * 2 / 1000).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        } ?: 0
        val session = CaptureSession(recorder, limitBytes)
        captureSession = session
        cleanupThisDictation = cleanup
        translateTo = null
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
            if (captureSession !== session || !isSessionActive(sessionId)) return@Runnable
            overlay.setLevel(session.latestLevel)
        }
        try {
            session.thread = thread(name = "Budgie:recorder") {
                readMicrophone(session, readBytes, highPass, showLevel)
            }
            if (wantsLiveSegmenter()) session.live.startLive { createLiveSegmenter(sessionId) }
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
            val aligner = SampleAligner()
            var emptyReads = 0
            var levelAt = 0L
            while (session.active.get()) {
                val start = aligner.readOffset
                val got = recorder.read(buf, start, buf.size - start)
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
                val whole = aligner.received(got)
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
                aligner.carry(buf)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Recording thread failed", t)
        } finally {
            try {
                recorder.release()
            } catch (t: Throwable) {
                Log.w(TAG, "Releasing the microphone failed", t)
            }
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
     * installed, or the pool has no VAD (its load failed, or the service is going away).
     */
    @WorkerThread
    private fun createLiveSegmenter(sessionId: Long): LiveSegmenter? {
        if (!isSessionActive(sessionId)) return null
        if (LocalTranscriber.availableModels(this).isEmpty()) return null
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
        haptics.play(Haptic.WARNING)
        showFeedback("${RECORDING_WARNING_MS / 1000} seconds left", 3000)
    }

    /** The recording limit (`max_recording_minutes`): stop and transcribe what was said so far. */
    private val recordingLimit = Runnable {
        if (!dictation.recording) return@Runnable
        overlay.dismissArc()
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

    @MainThread
    private fun retry(): Unit = TODO("PR 9")

    @WorkerThread
    private fun transcribe(pcm: ByteArray, trim: Boolean, sessionId: Long): Unit = TODO("PR 9")

    private inline fun <T> pinnedDecode(decode: () -> T): T = TODO("PR 9")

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

    @AnyThread
    private fun whisperTranslates(): Boolean = TODO("PR 9")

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

    @AnyThread
    private fun fail(pcm: ByteArray?, message: String, sessionId: Long): Unit = TODO("PR 9")

    @AnyThread
    private fun finish(message: String? = null, sessionId: Long): Unit = TODO("PR 9")

    @AnyThread
    private fun handleTranscriptionResult(raw: String?, source: TranscriptSource, sessionId: Long): Unit = TODO("PR 9")

    @MainThread
    private fun stopWaiting(message: String): Unit = TODO("PR 9")

    @MainThread
    private fun stopInserting(): Unit = TODO("PR 9")

    // --- Where the text goes (docs/specs/01-text-insertion.md) ---

    /**
     * Owns the insert thread, the captured field and every accessibility call into the target app.
     * It reads the hooks' state (Android 13+) on the insert thread when a capture or insert runs,
     * from one snapshot. Without the hooks the typing state comes from the last focus lookup,
     * which stops while the button is busy, so the inserter asks for the focused field instead.
     */
    private val inserter = TextInserter(this) {
        if (typing.hooksActive) typing.inputSnapshot() else null to false
    }

    /** Main thread, when a recording starts or a retry is tapped (the user taps where the text should go now). */
    private fun captureTarget() {
        inserter.captureTarget()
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

    private fun prefs(): SharedPreferences = Prefs.of(this) // PR 9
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

/** Whether [setting] (ENABLED_ACCESSIBILITY_SERVICES: "pkg/cls:pkg/.Cls:…") lists this component. */
internal fun isListed(setting: String?, packageName: String, className: String): Boolean = TODO("PR 9")
