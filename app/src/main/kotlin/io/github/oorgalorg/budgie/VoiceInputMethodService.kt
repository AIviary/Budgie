package io.github.oorgalorg.budgie

import android.content.Context
import android.inputmethodservice.InputMethodService
import android.util.Log
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.MainThread
import com.google.android.material.R as MR
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors

private const val TAG = "Budgie"

/**
 * Auxiliary voice input method. A keyboard microphone key can open this screen.
 * This part shows the screen and returns to the previous keyboard. It does not record.
 * Insert uses `commitText` on the live input connection. Issue 104 calls that insert.
 */
class VoiceInputMethodService : InputMethodService() {

    private var sessionClosed = false

    /** True when this input session started in a password editor. Never cleared mid-session. */
    private var startedInPassword = false

    override fun onCreateInputView(): View {
        // InputMethodService keeps the system IME theme. Material views need Theme.PhoneWhisper.
        val themed = ContextThemeWrapper(this, R.style.Theme_PhoneWhisper)
        val pad = dp(16)
        val title = TextView(themed).apply {
            setTextAppearance(MR.style.TextAppearance_Material3_TitleMedium)
            setTextColor(themeColor(themed, MR.attr.colorOnSurface))
            text = getString(R.string.keyboard_voice_typing)
        }
        val close = MaterialButton(themed).apply {
            text = getString(R.string.voice_screen_close)
            setOnClickListener { closeSession() }
        }
        return LinearLayout(themed).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(pad, pad, pad, pad)
            setBackgroundColor(themeColor(themed, MR.attr.colorSurfaceContainer))
            addView(title, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(close, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = pad
            })
            contentDescription = getString(R.string.keyboard_voice_typing)
        }
    }

    override fun onStartInput(info: EditorInfo?, restarting: Boolean) {
        super.onStartInput(info, restarting)
        if (!restarting) {
            startedInPassword = info != null && InputTypes.isPassword(info.inputType)
        } else if (info != null && InputTypes.isPassword(info.inputType)) {
            startedInPassword = true
        }
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        sessionClosed = false
        if (info != null && InputTypes.isPassword(info.inputType)) startedInPassword = true
        super.onStartInputView(info, restarting)
    }

    /**
     * Type [text] into the editor this input method has. Issue 104 calls this after a dictation.
     * Call this on the main thread. A password input type gets no text and no clipboard copy.
     * A failed commit copies the text. This path does not walk accessibility fields.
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
            closeSession()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        if (finishingInput) closeSession()
    }

    /** Give the previous keyboard back. Hide this screen if Android has no previous method. */
    private fun closeSession() {
        if (sessionClosed) return
        sessionClosed = true
        if (!switchToPreviousInputMethod()) requestHideSelf(0)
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
