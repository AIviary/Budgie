package io.github.oorgalorg.budgie

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.accessibility.AccessibilityManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.MainThread
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import com.google.android.material.R as MR
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors

private const val TAG = "Budgie"

/**
 * Auxiliary voice input method. A keyboard microphone key opens this screen.
 * Recording, transcription, and cleanup run on the shared [DictationOwner].
 * Insert uses `commitText` on the live input connection.
 */
class VoiceInputMethodService : InputMethodService() {

    private val main = Handler(Looper.getMainLooper())
    private var owner: DictationOwner? = null
    private var sessionClosed = false
    private var startedDictation = false
    private var lastFeedback: String? = null
        set(value) {
            // An earlier timed message must not clear this one early.
            main.removeCallbacks(clearFeedback)
            field = value
        }

    /** Ends a timed message; a newer message cancels it and posts its own. */
    private val clearFeedback = Runnable {
        lastFeedback = null
        refreshUi()
    }

    /** True when this input session started in a password editor. Never cleared mid-session. */
    private var startedInPassword = false

    private var statusView: TextView? = null
    private var pickLabelView: TextView? = null
    private var recordButton: MaterialButton? = null
    private var retryButton: MaterialButton? = null
    private var budgieView: BudgieView? = null

    private val host = object : DictationHost {
        override fun showFeedback(text: String, durationMs: Long) {
            main.post {
                lastFeedback = text
                statusView?.text = text
                // As above the floating button: Android's "Time to take action" may ask for longer.
                val readingMs = getSystemService(AccessibilityManager::class.java)
                    ?.getRecommendedTimeoutMillis(durationMs.toInt(), AccessibilityManager.FLAG_CONTENT_TEXT) ?: durationMs.toInt()
                main.postDelayed(clearFeedback, readingMs.toLong())
            }
        }

        // The owner already posts the latest level to the main thread, at most one update at a time.
        override fun setLevel(level: Float) {
            budgieView?.takeIf { it.isVisible }?.setLevel(level)
        }

        override fun onOwnerStateChanged() {
            // Read now: the owner forgets the path right after this call when the dictation ends.
            val ended = startedDictation && ownsDictation() &&
                owner?.dictation?.let(::keyboardReturnsAfter) == true
            main.post {
                // A stop from a hide or Close has cleared startedDictation by now: no return then.
                // A retry passes through Idle and is recording again by now: no return either.
                if (ended && startedDictation && owner?.dictation is Dictation.Idle) {
                    startedDictation = false
                    closeSession()
                    return@post
                }
                if (ownsDictation() && owner?.dictation is Dictation.Recording) lastFeedback = null
                refreshUi()
            }
        }

        override fun dismissPerch() = Unit

        override fun captureTarget() = Unit

        override fun currentApp(): String? = keyboardEditorApp(currentInputEditorInfo?.packageName)

        override fun insert(text: String, onResult: (InsertResult) -> Unit) {
            main.post { onResult(insertDictatedText(text)) }
        }

        override fun reportInsert(result: InsertResult, feedback: String?) {
            val (message, _) = insertMessage(result, feedback)
            // The screen returns to the previous keyboard in this turn, so its status line is gone.
            message?.let { Toast.makeText(this@VoiceInputMethodService, it, Toast.LENGTH_LONG).show() }
        }
    }

    override fun onCreate() {
        super.onCreate()
        owner = DictationRuntime.attachKeyboardVoiceTyping(this)
    }

    override fun onDestroy() {
        main.removeCallbacks(clearFeedback)
        stopIfBusy()
        DictationRuntime.hideKeyboardVoiceHost()
        DictationRuntime.detachKeyboardVoiceTyping()
        owner = null
        super.onDestroy()
    }

    override fun onCreateInputView(): View {
        val themed = ContextThemeWrapper(this, R.style.Theme_PhoneWhisper)
        val pad = dp(16)
        val icon = ImageView(themed).apply {
            setImageDrawable(packageManager.getApplicationIcon(applicationInfo))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(ContextCompat.getColor(themed, R.color.budgie_navy))
            }
            val inset = dp(6)
            setPadding(inset, inset, inset, inset)
            contentDescription = getString(R.string.app_name)
        }
        val title = TextView(themed).apply {
            setTextAppearance(MR.style.TextAppearance_Material3_TitleMedium)
            setTextColor(themeColor(themed, MR.attr.colorOnSurface))
            text = getString(R.string.app_name)
            setPadding(pad, 0, 0, 0)
        }
        val pick = TextView(themed).apply {
            setTextAppearance(MR.style.TextAppearance_Material3_BodyMedium)
            setTextColor(themeColor(themed, MR.attr.colorOnSurfaceVariant))
            setPadding(pad, 0, 0, 0)
            visibility = View.GONE
        }
        pickLabelView = pick
        val header = LinearLayout(themed).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(icon, LinearLayout.LayoutParams(dp(40), dp(40)))
            addView(title, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(pick, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        val bird = BudgieView(themed).apply {
            inset = dp(8).toFloat()
            glyphColor = themeColor(themed, MR.attr.colorOnSurface)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            visibility = View.GONE
        }
        budgieView = bird
        val status = TextView(themed).apply {
            setTextAppearance(MR.style.TextAppearance_Material3_BodyMedium)
            setTextColor(themeColor(themed, MR.attr.colorOnSurfaceVariant))
            setPadding(0, pad / 2, 0, 0)
        }
        statusView = status
        val record = MaterialButton(themed).apply {
            setOnClickListener { onRecordTap() }
        }
        recordButton = record
        val retry = MaterialButton(themed).apply {
            text = getString(R.string.voice_screen_retry)
            setOnClickListener { retryOwned() }
        }
        retryButton = retry
        val close = MaterialButton(themed).apply {
            text = getString(R.string.voice_screen_close)
            setOnClickListener {
                stopIfBusy()
                closeSession()
            }
        }
        return LinearLayout(themed).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            minimumHeight = dp(280)
            setPadding(pad, pad, pad, pad)
            setBackgroundColor(themeColor(themed, MR.attr.colorSurfaceContainer))
            addView(header, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(bird, LinearLayout.LayoutParams(dp(72), dp(72)).apply { topMargin = pad })
            addView(status, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(record, buttonParams(pad))
            addView(retry, buttonParams(pad / 2))
            addView(close, buttonParams(pad / 2))
            contentDescription = getString(R.string.app_name)
        }
    }

    override fun onStartInput(info: EditorInfo?, restarting: Boolean) {
        super.onStartInput(info, restarting)
        if (!restarting) {
            startedInPassword = info != null && InputTypes.isPassword(info.inputType)
        } else if (info != null && InputTypes.isPassword(info.inputType)) {
            enterPassword()
        }
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        sessionClosed = false
        if (info != null && InputTypes.isPassword(info.inputType)) enterPassword()
        super.onStartInputView(info, restarting)
        DictationRuntime.showKeyboardVoiceHost(host)
        if (startedInPassword) {
            lastFeedback = getString(R.string.voice_screen_password)
            refreshUi()
            return
        }
        if (!restarting) tryStart()
        else refreshUi()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        // Hidden or finished: stop this path's dictation. A later keyboard switch is the same.
        stopIfBusy()
        DictationRuntime.hideKeyboardVoiceHost()
        if (finishingInput) closeSession()
    }

    override fun onFinishInput() {
        stopIfBusy()
        super.onFinishInput()
    }

    override fun onWindowHidden() {
        stopIfBusy()
        super.onWindowHidden()
    }

    /**
     * Type [text] into the editor this input method has. Call this on the main thread.
     * A password input type gets no text and no clipboard copy. A failed commit copies the text.
     */
    @MainThread
    internal fun insertDictatedText(text: String): InsertResult {
        val editor = currentInputEditorInfo
        val connection = currentInputConnection
        val step = imeInsert(
            startedInPassword = startedInPassword,
            currentInputType = editor?.inputType,
            hasConnection = connection != null,
        )
        if (step is FirstStep.Stop) {
            if (step.copy) copyFailed(text)
            Log.i(TAG, "Keyboard insert: ${step.result}")
            return step.result
        }
        if (commit(connection, text)) {
            Log.i(TAG, "Keyboard insert: ${InsertResult.COMMITTED}")
            return InsertResult.COMMITTED
        }
        val after = imeInsert(
            startedInPassword = startedInPassword,
            currentInputType = currentInputEditorInfo?.inputType,
            hasConnection = false,
        )
        if (after is FirstStep.Stop && after.result == InsertResult.PASSWORD) {
            Log.i(TAG, "Keyboard insert: ${InsertResult.PASSWORD}")
            return InsertResult.PASSWORD
        }
        copyFailed(text)
        Log.i(TAG, "Keyboard insert: ${InsertResult.FAILED}")
        return InsertResult.FAILED
    }

    /** The field became a password field: its text would be dropped, so a recording stops unsent. */
    private fun enterPassword() {
        if (!startedInPassword) stopIfBusy()
        startedInPassword = true
    }

    private fun tryStart() {
        val live = owner ?: return
        // Nothing is recorded or sent for a password field: the text would be dropped anyway.
        if (startedInPassword) return
        if (!dictationCanStart(live.dictation)) {
            if (!pathControlsDictation(live.dictationPath, DictationPath.KEYBOARD_VOICE_TYPING, live.dictation)) {
                lastFeedback = getString(R.string.voice_screen_busy)
            }
            refreshUi()
            return
        }
        val prefs = Prefs.of(this)
        val mic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        val hasModel = LocalTranscriber.availableModels(this).isNotEmpty()
        if (keyboardNeedsSettings(mic, prefs[Prefs.USE_LOCAL], hasModel)) {
            openBudgieSettings()
            lastFeedback = getString(R.string.voice_screen_open_settings)
            refreshUi()
            closeSession()
            return
        }
        live.startKeyboardRecording()
        startedDictation = live.dictation !is Dictation.Idle &&
            live.dictationPath == DictationPath.KEYBOARD_VOICE_TYPING
        refreshUi()
    }

    private fun onRecordTap() {
        val live = owner ?: return
        if (!pathControlsDictation(live.dictationPath, DictationPath.KEYBOARD_VOICE_TYPING, live.dictation)) return
        when (live.dictation) {
            Dictation.Idle -> tryStart()
            is Dictation.Recording -> live.stopAndTranscribe()
            is Dictation.Retry -> retryOwned()
            is Dictation.Transcribing, is Dictation.Inserting -> Unit
        }
    }

    private fun retryOwned() {
        val live = owner ?: return
        val retry = live.dictation as? Dictation.Retry ?: return
        if (!ownsDictation() || startedInPassword) return
        try {
            DictationRuntime.takeKeyboardHost()
            if (keyboardRetryListens(retry.payload)) {
                lastFeedback = null
                live.retryKeyboardRecording()
                startedDictation = live.dictation !is Dictation.Idle &&
                    live.dictationPath == DictationPath.KEYBOARD_VOICE_TYPING
            } else {
                live.retry()
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Keyboard retry failed", t)
            lastFeedback = getString(R.string.voice_screen_retry_hint)
        }
        refreshUi()
    }

    private fun refreshUi() {
        val live = owner
        val dictation = live?.dictation ?: Dictation.Idle
        val mine = ownsDictation()
        val recording = mine && dictation is Dictation.Recording
        val retry = mine && dictation is Dictation.Retry
        val busy = mine && (dictation is Dictation.Transcribing || dictation is Dictation.Inserting)
        val otherBusy = !mine && dictation !is Dictation.Idle
        statusView?.text = lastFeedback ?: when {
            startedInPassword -> getString(R.string.voice_screen_password)
            otherBusy -> getString(R.string.voice_screen_busy)
            recording -> getString(R.string.voice_screen_recording)
            busy -> getString(R.string.voice_screen_working)
            retry -> getString(R.string.voice_screen_retry_hint)
            else -> getString(R.string.voice_screen_ready)
        }
        recordButton?.text = if (recording) getString(R.string.voice_screen_stop) else getString(R.string.voice_screen_record)
        recordButton?.isEnabled = !busy && !otherBusy && !retry && !startedInPassword
        recordButton?.isVisible = !retry
        retryButton?.isVisible = retry && !startedInPassword
        val label = if (mine && dictation !is Dictation.Idle) voicePickLabel() else null
        pickLabelView?.text = label
        pickLabelView?.isVisible = label != null
        renderBudgie(if (mine) dictation else Dictation.Idle)
    }

    /** Style and tone in use for this dictation, with the floating-button label names. */
    private fun voicePickLabel(): String? {
        val live = owner ?: return null
        live.pickThisDictation?.let { return keyboardPickLabel(it) }
        if (!live.cleanupThisDictation) return null
        val prefs = Prefs.of(this)
        val app = live.appThisDictation ?: keyboardEditorApp(currentInputEditorInfo?.packageName)
        val inUse = HotBar.inUse(prefs, app)
        val option = CleanupPrompts.options(prefs, inUse.style, inUse.tone).firstOrNull { it.selected } ?: return null
        val tone = inUse.tone.takeIf { option.settings != null }
        return keyboardPickLabel(PerchPick(PerchStyle.Cleanup(option), tone = tone))
    }

    private fun renderBudgie(dictation: Dictation) {
        val bird = budgieView ?: return
        val mode = buttonLook(dictation, owner?.cleanupThisDictation == true).budgie
        if (mode == null) {
            bird.visibility = View.GONE
            return
        }
        val appearing = !bird.isVisible
        val changed = bird.mode != mode
        bird.mode = mode
        if (appearing) bird.visibility = View.VISIBLE
        if (appearing || changed) bird.reset()
    }

    private fun stopIfBusy() {
        val live = owner ?: return
        if (!ownsDictation()) {
            startedDictation = false
            return
        }
        when (keyboardDismissStop(owns = true, live.dictation)) {
            KeyboardDismissStop.ABORT -> live.abortRecording()
            KeyboardDismissStop.STOP_WAITING -> live.stopWaiting("Stopped")
            KeyboardDismissStop.DISCARD -> live.discardFailed()
            KeyboardDismissStop.STOP_INSERT -> live.stopInserting()
            KeyboardDismissStop.NONE -> Unit
        }
        startedDictation = false
    }

    private fun ownsDictation(): Boolean {
        val live = owner ?: return false
        return live.dictationPath == DictationPath.KEYBOARD_VOICE_TYPING
    }

    private fun openBudgieSettings() {
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        )
    }

    private fun commit(connection: InputConnection?, text: String): Boolean = try {
        connection != null && connection.commitText(text, 1)
    } catch (e: Exception) {
        Log.w(TAG, "Keyboard commit failed", e)
        false
    }

    private fun copyFailed(text: String) {
        try {
            copySensitiveText(this, text)
        } catch (e: Exception) {
            Log.w(TAG, "Copy failed", e)
        }
    }

    override fun onEvaluateInputViewShown(): Boolean {
        super.onEvaluateInputViewShown()
        return true
    }

    override fun onEvaluateFullscreenMode(): Boolean = false

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            stopIfBusy()
            closeSession()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    /** Give the previous keyboard back. Hide this screen if Android has no previous method. */
    private fun closeSession() {
        if (sessionClosed) return
        sessionClosed = true
        if (!switchToPreviousInputMethod()) requestHideSelf(0)
    }

    private fun buttonParams(top: Int) =
        LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = top
        }

    private fun themeColor(context: Context, attr: Int): Int =
        MaterialColors.getColor(context, attr, javaClass.simpleName)

    private fun dp(n: Int): Int = (n * resources.displayMetrics.density + 0.5f).toInt()

    companion object {
        /**
         * Whether the user turned keyboard voice typing on in Android keyboard settings.
         * Apps that target SDK 34+ cannot read `Settings.Secure.ENABLED_INPUT_METHODS`.
         */
        fun isEnabled(context: Context): Boolean {
            val methods = context.getSystemService(InputMethodManager::class.java)
                ?.enabledInputMethodList
                ?: return false
            val pkg = context.packageName
            val cls = VoiceInputMethodService::class.java.name
            return methods.any { isThisInputMethod(it.packageName, it.serviceName, pkg, cls) }
        }
    }
}
