package io.github.oorgalorg.budgie

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.InputMethod
import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.EditorInfo
import androidx.annotation.AnyThread
import androidx.annotation.MainThread
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import io.github.oorgalorg.budgie.Prefs.cleanupMode
import io.github.oorgalorg.budgie.Prefs.overlayKeyboardOnly

/**
 * The floating button path: overlay, window reads, and the current insert path. Recording, the
 * local model, silence detection, transcription, cleanup, and dictation state live in
 * [DictationOwner]. The class name stays: renaming it turns the service off for every user on update.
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
    }

    private val handler: Handler = Handler(Looper.getMainLooper())
    private var owner: DictationOwner? = null
    private val dictation: Dictation get() = owner?.dictation ?: Dictation.Idle
    private val destroyed: Boolean get() = owner == null || owner?.destroyed == true

    /** False while keyboard voice typing owns the dictation: the button neither shows nor changes it. */
    private fun controlsDictation(): Boolean =
        pathControlsDictation(owner?.dictationPath, DictationPath.FLOATING_BUTTON, dictation)

    private fun tellBusyElsewhere() = showFeedback(getString(R.string.finish_the_dictation_on_the))

    private val haptics = Haptics(this) { prefs()[Prefs.HAPTICS] }

    /** The button and its satellite windows (docs/specs/05-button-and-arc.md). */
    private val overlay = ButtonOverlay(this, haptics, object : ButtonOverlay.Host {
        // The voice screen shows its own dictation; the button stays idle through it.
        override val state: Dictation get() = buttonState(owner?.dictationPath, dictation)
        override val controlsDictation: Boolean get() = controlsDictation()
        override val cleanupThisDictation: Boolean get() = owner?.cleanupThisDictation == true
        override val translateTo: String? get() = owner?.translateTo
        override val cleanupMode: String get() = prefs().cleanupMode()
        override val pickLabel: String?
            get() = Perch.label(owner?.pickThisDictation, owner?.translateTo)?.let(::text)
        override val spokenActions: List<PerchPick>
            get() {
                val live = owner
                if (!controlsDictation()) return emptyList()
                return if (live?.dictation is Dictation.Recording) {
                    Perch.recordingActions(prefs(), currentApp(), live.pickThisDictation, live.cleanupThisDictation, live.translateTo)
                } else Perch.actions(prefs(), currentApp())
            }
        override fun onTap() = this@WhisperAccessibilityService.onTap()
        override fun onHold() = this@WhisperAccessibilityService.onHold()
        override fun onPerchRelease(pick: PerchPick?) = this@WhisperAccessibilityService.onPerchRelease(pick)
        override fun onDiscard() { if (controlsDictation()) owner?.discardFailed() }
        override fun onAccessibilityLongClick() = this@WhisperAccessibilityService.onAccessibilityLongClick()
        override fun onSpokenAction(pick: PerchPick): Boolean {
            val live = owner ?: return false
            if (!controlsDictation()) return false
            if (live.dictation is Dictation.Idle) DictationRuntime.takeFloatingHost()
            return live.onSpokenAction(pick)
        }
        override fun evaluateVisibility() = requestEvaluate()
    })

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
                Intent.ACTION_SCREEN_OFF -> requestEvaluate()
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

    /** Overlay prefs only: model, VAD, idle release and folder sync belong to the owner. */
    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == null || key == Prefs.OVERLAY_MODE.key || key == Prefs.KEEP_BUTTON_WITH_KEYBOARD.key ||
            key in AppFilter.KEYS || key in HotBar.MODE_KEYS
        ) {
            configureEvents()
            requestEvaluate()
        }
        // Every overlay size follows the button's, read when the overlay is built.
        if (key == Prefs.BUTTON_SIZE_DP.key || key == Prefs.BUTTON_DISPLAY.key) {
            handler.post {
                if (destroyed) return@post
                displayRotation = overlayDisplay()?.rotation ?: -1
                overlay.rebuild()
            }
        }
        if (key == null || key in BUTTON_LOOK_KEYS) handler.post { if (!destroyed) overlay.render() }
        else if (key in BUTTON_ACTION_KEYS) handler.post {
            if (!destroyed && (dictation is Dictation.Idle || dictation is Dictation.Recording)) overlay.render()
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        getSystemService(NotificationManager::class.java)?.cancel(UpdateNotice.NOTIFICATION_ID)
        onRunningChanged?.invoke()
        owner = DictationRuntime.attachFloatingButton(this, host)
        configureEvents()
        overlay.attach()
        val screenEvents = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        ContextCompat.registerReceiver(this, screenReceiver, screenEvents, ContextCompat.RECEIVER_NOT_EXPORTED)
        prefs().registerOnSharedPreferenceChangeListener(prefsListener)
        densityDpi = resources.configuration.densityDpi
        textStyle = resources.configuration.textStyle()
        val displays = getSystemService(DisplayManager::class.java)
        displayRotation = overlayDisplay()?.rotation ?: -1
        displays.registerDisplayListener(displayListener, handler)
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
                Log.i(TAG, "Input ${typing.inputId} started: restarting=$restarting textField=${typing.hasTextField()}")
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

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || askedEvents == 0) return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) return requestFieldCheck()
        if (event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            val changes = event.windowChanges
            if (changesKeyboard(changes)) imeDirty = true
            else if (!followsApp || !changesFrontApp(changes)) return
            requestFieldCheck()
        }
        requestEvaluate()
    }

    private var appFilter = AppFilter(onlyListed = false, apps = emptySet())
    private var followsApp = false
    private var askedEvents = 0

    private fun configureEvents() {
        val prefs = prefs()
        val onlyWhileTyping = prefs.overlayKeyboardOnly()
        val hasHooks = Build.VERSION.SDK_INT >= 33
        appFilter = AppFilter.from(prefs)
        followsApp = followsFrontApp(onlyWhileTyping, hasHooks, appFilter, HotBar.remembersByApp(prefs))
        if (!followsApp) frontApp = null
        askEvents(wantedEvents(onlyWhileTyping, hasHooks, followsApp, watchesField, watchesKeyboard()))
        imeDirty = true
    }

    /** Hide-with-keyboard needs window events even in "always" mode. */
    private fun watchesKeyboard(): Boolean = !prefs()[Prefs.KEEP_BUTTON_WITH_KEYBOARD]

    private fun askEvents(events: Int) {
        askedEvents = events
        val info = serviceInfo ?: return
        info.eventTypes = events
        serviceInfo = info
    }

    private var watchesField = false

    private fun watchField(watch: Boolean) {
        if (watch == watchesField) return
        watchesField = watch
        askEvents(wantedEvents(prefs().overlayKeyboardOnly(), Build.VERSION.SDK_INT >= 33, followsApp, watch, watchesKeyboard()))
        if (watch) requestFieldCheck()
    }

    private val fieldLookup = CoalescedRequest()
    private val fieldCheck = Runnable { checkField() }

    private fun requestFieldCheck() {
        if (!handler.hasCallbacks(fieldCheck)) handler.postDelayed(fieldCheck, FIELD_CHECK_MS)
    }

    private fun checkField() {
        if (destroyed || !typing.hasTextField() || !prefs().overlayKeyboardOnly()) return
        if (!typing.hooksActive) return requestEvaluate()
        if (!fieldLookup.request()) return
        val id = typing.inputId
        inserter.lookupFieldPresence(typing.inputSnapshot().first, onStart = fieldLookup::begin) { present ->
            handler.post {
                if (destroyed) return@post
                if (typing.onFieldLookup(id, present)) requestFieldCheck()
                if (present != null) requestEvaluate()
            }
        }
    }

    override fun onInterrupt() = Unit

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (destroyed) return
        // The overlay's text is styled when it is built, so a font size or Bold text change builds it again too.
        if (newConfig.densityDpi != densityDpi || newConfig.textStyle() != textStyle) {
            densityDpi = newConfig.densityDpi
            textStyle = newConfig.textStyle()
            handler.post { if (!destroyed) overlay.rebuild() }
            return
        }
        overlay.setColors(OverlayColors.from(this))
        handler.post { if (!destroyed) overlay.place(rotated = false) }
    }

    override fun onDestroy() {
        instance = null
        onRunningChanged?.invoke()
        handler.removeCallbacksAndMessages(null)
        prefs().unregisterOnSharedPreferenceChangeListener(prefsListener)
        try {
            unregisterReceiver(screenReceiver)
        } catch (_: IllegalArgumentException) {
        }
        getSystemService(DisplayManager::class.java).unregisterDisplayListener(displayListener)
        overlay.detach()
        inserter.close()
        owner = null
        // Leaves the owner alive when keyboard voice typing still uses it, or for the idle-release window.
        DictationRuntime.detachFloatingButton()
        super.onDestroy()
    }

    private var densityDpi = 0
    private var textStyle = 0f to 0
    private fun Configuration.textStyle() = fontScale to if (Build.VERSION.SDK_INT >= 31) fontWeightAdjustment else 0
    private var displayRotation = -1
    private fun overlayDisplay(): Display? =
        OverlayDisplays.chosen(this, prefs()[Prefs.BUTTON_DISPLAY])

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {
            handler.post { if (!destroyed) overlay.rebuild() }
        }
        override fun onDisplayRemoved(displayId: Int) {
            handler.post { if (!destroyed) overlay.rebuild() }
        }
        override fun onDisplayChanged(displayId: Int) {
            val display = overlayDisplay() ?: return
            if (displayId != display.displayId) return
            val rotation = display.rotation
            if (rotation == displayRotation) {
                handler.post { if (!destroyed) overlay.place(rotated = false) }
                return
            }
            displayRotation = rotation
            handler.post { if (!destroyed) overlay.place(rotated = true) }
        }
    }

    private fun updateOverlayVisibility(graceOver: Boolean = false, startLookup: Boolean = true) {
        val onlyWhileTyping = prefs().overlayKeyboardOnly()
        val keyboardOwns = owner?.dictationPath == DictationPath.KEYBOARD_VOICE_TYPING
        val busy = (!keyboardOwns && dictation.overlayBusy) || overlay.perchOpen
        val typingNow = onlyWhileTyping && !busy && isTyping(startLookup)
        if (followsApp && startLookup) requestFrontApp()
        refreshActions()
        val allowed = appFilter.allows(if (onlyWhileTyping) typing.inputSnapshot().first ?: frontApp else frontApp)
        val locked = !busy && allowed && (!onlyWhileTyping || typingNow) && isLocked()
        val keepWithKeyboard = prefs().let { it[Prefs.KEEP_BUTTON_WITH_KEYBOARD] }
        if (!keepWithKeyboard && imeDirty) {
            imeDirty = false
            typing.imeVisible = queryImeVisible()
        }
        // Asked only where the answer can hide the button: it is a call to the input method manager.
        val bothPathsOn = !keepWithKeyboard && typing.imeVisible && VoiceInputMethodService.isEnabled(this)
        val show = shouldShowButton(
            onlyWhileTyping = onlyWhileTyping, busy = busy, locked = locked, typing = typingNow, allowedInApp = allowed,
            bothPathsOn = bothPathsOn, keyboardOpen = typing.imeVisible, keepButtonWithKeyboard = keepWithKeyboard,
            busyKeepsButton = !keyboardOwns,
        )
        watchField(show && !busy && onlyWhileTyping && typing.mayVanish() && !typing.imeVisible)
        if (show) {
            handler.removeCallbacks(hideAfterGrace)
        } else if (overlay.isShown && !graceOver) {
            if (!handler.hasCallbacks(hideAfterGrace)) handler.postDelayed(hideAfterGrace, HIDE_GRACE_MS)
            return
        }
        overlay.setShown(show)
    }

    private fun isTyping(startLookup: Boolean = true): Boolean {
        if (!typing.hooksActive && startLookup) requestLegacyFocus()
        if ((typing.needsImeVisibility() || typing.hasTextField()) && imeDirty) {
            imeDirty = false
            typing.imeVisible = queryImeVisible()
        }
        return typing.isTyping()
    }

    private val legacyFocusLookup = CoalescedRequest()
    private var legacyFocus: FocusedInput? = null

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

    private val frontAppLookup = CoalescedRequest()
    private var frontApp: String? = null

    @MainThread
    private fun currentApp(): String? = typing.inputSnapshot().first ?: frontApp

    private var actionsApp: String? = null

    private fun refreshActions() {
        val app = currentApp()
        if (app == actionsApp) return
        actionsApp = app
        if (dictation is Dictation.Idle && prefs()[Prefs.HOT_BAR_APPS] != null) overlay.render()
    }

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

    @MainThread
    private fun queryImeVisible(): Boolean = try {
        allInteractiveWindows().any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
    } catch (e: Exception) {
        Log.w(TAG, "Couldn't read the windows: ${e.javaClass.simpleName}")
        false
    }

    @AnyThread
    private fun showFeedback(text: String, durationMs: Long = 2000L) = overlay.showFeedback(text, durationMs)

    private val host = object : DictationHost {
        override fun showFeedback(text: String, durationMs: Long) = this@WhisperAccessibilityService.showFeedback(text, durationMs)
        override fun clearFeedback(text: String) = overlay.clearFeedback(text)
        override fun setLevel(level: Float) = overlay.setLevel(level)
        override fun onOwnerStateChanged() {
            overlay.render()
            updateOverlayVisibility(graceOver = false)
        }
        override fun dismissPerch() {
            overlay.dismissPerch()
        }
        override fun captureTarget() {
            inserter.captureTarget(hooksInput())
        }
        override fun inPassword(onResult: (Boolean) -> Unit) = inserter.inPassword(onResult)
        override fun currentApp(): String? = this@WhisperAccessibilityService.currentApp()
        override fun insert(text: String, onResult: (InsertResult) -> Unit) {
            inserter.insert(text, onResult)
        }
        override fun reportInsert(result: InsertResult, feedback: UiText?) {
            val (message, durationMs) = insertMessage(result, feedback)
            message?.let { showFeedback(text(it), durationMs) }
        }
    }

    @MainThread
    private fun onTap() {
        val live = owner ?: return
        if (!controlsDictation()) return tellBusyElsewhere()
        when (live.dictation) {
            Dictation.Idle -> {
                DictationRuntime.takeFloatingHost()
                live.startRecording(cleanup = prefs().cleanupMode() == Prefs.CLEANUP_ALWAYS)
            }
            is Dictation.Recording -> live.stopAndTranscribe()
            is Dictation.Transcribing, is Dictation.Inserting -> Unit
            is Dictation.Retry -> live.retry()
        }
    }

    @MainThread
    private fun onHold() {
        val live = owner ?: return
        if (!controlsDictation()) return tellBusyElsewhere()
        when (live.dictation) {
            Dictation.Idle -> {
                // Recording waits for the finger to lift, after the hot bar pick.
                overlay.showPerch(Perch.menu(prefs(), currentApp()))
            }
            is Dictation.Recording -> overlay.showPerch(
                Perch.recordingMenu(
                    prefs(), live.appThisDictation, live.pickThisDictation, live.cleanupThisDictation, live.translateTo,
                ),
            )
            is Dictation.Retry -> live.discardFailed()
            is Dictation.Transcribing -> {
                haptics.play(Haptic.DISCARD)
                live.stopWaiting(UiText(R.string.stopped_waiting))
            }
            is Dictation.Inserting -> {
                haptics.play(Haptic.DISCARD)
                live.stopInserting()
            }
        }
    }

    @MainThread
    private fun onAccessibilityLongClick() {
        val live = owner ?: return
        if (!controlsDictation()) return tellBusyElsewhere()
        when (live.dictation) {
            Dictation.Idle -> {
                DictationRuntime.takeFloatingHost()
                live.startHeldRecording()
            }
            // TalkBack uses the recording actions. A long click does not open a menu it cannot slide.
            is Dictation.Recording -> Unit
            else -> onHold()
        }
    }

    @MainThread
    private fun onPerchRelease(pick: PerchPick?) {
        val live = owner ?: return
        if (!controlsDictation()) return
        if (live.dictation is Dictation.Recording) {
            pick?.takeIf(::recordingHotBarApplies)?.let { live.applyPick(it, remember = false) }
            return
        }
        if (live.dictation !is Dictation.Idle) return
        if (!Perch.startsHoldRecording(pick)) {
            when {
                pick?.style == PerchStyle.Settings -> openSettings(MainActivity::class.java)
                pick?.language == PerchLanguage.Add -> openSettings(TranslationSettingsActivity::class.java)
            }
            return
        }
        val chosen = pick ?: return
        DictationRuntime.takeFloatingHost()
        live.startHeldRecording()
        val recording = live.dictation as? Dictation.Recording ?: return
        if ("en" in Translation.offered(prefs()) && !prefs().postProcessingTarget().isConfigured) {
            live.requestWhisperCheck(recording.sessionId)
        }
        if (chosen == PerchPick(null)) {
            if (live.cleanupThisDictation) showFeedback(getString(R.string.recording_with_ai_cleanup), 1500)
        } else {
            live.applyPick(chosen)
        }
    }

    @MainThread
    private fun openSettings(screen: Class<*>) {
        owner?.abortRecording()
        startActivity(Intent(this, screen).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
    }

    private val inserter = TextInserter(this, ::hooksInput)

    private fun hooksInput(): Pair<String?, Boolean> =
        if (typing.hooksActive) typing.inputSnapshot() else null to false

    private fun prefs(): SharedPreferences = Prefs.of(this)
}

/** Keep a retry payload that [DictationState.setPending] stored after [next] was built. */
internal fun keepPayload(current: Dictation, next: Dictation): Dictation {
    if (current is Dictation.Transcribing && next is Dictation.Transcribing && current.sessionId == next.sessionId) {
        return next.copy(payload = current.payload ?: next.payload)
    }
    return next
}

/**
 * When a recording stops by itself: at the limit, and with or without one once the audio fills an
 * eighth of the heap ([maxHeapBytes]). A non-live transcription holds about 5 times the PCM at once,
 * so a larger recording would end in "Not enough memory". About 17 minutes on a 256 MB heap.
 */
internal fun recordingLimitMs(minutes: Int, maxHeapBytes: Long): Long {
    val ceiling = maxHeapBytes / 8 / (Audio.SAMPLE_RATE * 2) * 1000
    return if (minutes > 0) minOf(minutes * 60_000L, ceiling) else ceiling
}

/** Multipart fields and boundaries sit beside the WAV; keep this much of the limit free. */
internal const val CLOUD_UPLOAD_SLACK_BYTES = 4_096L

/**
 * How long a 16 kHz mono PCM16 WAV may be and still fit [uploadLimitBytes] after the header
 * and [CLOUD_UPLOAD_SLACK_BYTES]. Whole seconds, like [recordingLimitMs].
 */
internal fun cloudRecordingMs(uploadLimitBytes: Long): Long {
    val pcmBudget = (uploadLimitBytes - WavWriter.HEADER_SIZE - CLOUD_UPLOAD_SLACK_BYTES).coerceAtLeast(0L)
    return pcmBudget / (Audio.SAMPLE_RATE * 2L) * 1000L
}

/**
 * The recording limit. Local mode keeps [recordingLimitMs]. Cloud mode also stops before the
 * provider's upload limit, so a long recording is not sent and then kept for a Retry that cannot
 * succeed. A missing provider uses OpenAI's limit.
 */
internal fun recordingLimitMs(
    minutes: Int,
    maxHeapBytes: Long,
    useLocal: Boolean,
    provider: CloudProvider?,
): Long {
    val limit = recordingLimitMs(minutes, maxHeapBytes)
    if (useLocal) return limit
    val bytes = (provider ?: CloudProvider.OPENAI).transcriptionUploadLimitBytes ?: return limit
    return minOf(limit, cloudRecordingMs(bytes))
}

internal fun recordingWarningMs(limitMs: Long): Long? =
    if (limitMs > 2 * RECORDING_WARNING_MS) limitMs - RECORDING_WARNING_MS else null

internal const val RECORDING_WARNING_MS = 30_000L

@Suppress("DEPRECATION")
internal fun shouldTrimModels(level: Int): Boolean =
    level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
        level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
        level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL

/** The levels at which Android is about to end processes: a kept recording is given up then. */
@Suppress("DEPRECATION")
internal fun isSevereTrim(level: Int): Boolean =
    level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL || level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE

internal fun isListed(setting: String?, packageName: String, className: String): Boolean {
    if (setting.isNullOrEmpty()) return false
    return setting.split(':').any { entry ->
        val slash = entry.indexOf('/')
        if (slash <= 0 || slash == entry.lastIndex) return@any false
        val pkg = entry.substring(0, slash)
        val cls = entry.substring(slash + 1)
        pkg == packageName && (if (cls.startsWith('.')) pkg + cls else cls) == className
    }
}
