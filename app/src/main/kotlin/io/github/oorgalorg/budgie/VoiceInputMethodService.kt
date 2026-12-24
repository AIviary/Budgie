package io.github.oorgalorg.budgie

import android.content.Context
import android.inputmethodservice.InputMethodService
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.R as MR
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors

/**
 * Auxiliary voice input method. A keyboard microphone key can open this screen.
 * This part shows the screen and returns to the previous keyboard. It does not record.
 * It does not read the selected text field.
 */
class VoiceInputMethodService : InputMethodService() {

    private var sessionClosed = false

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

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        sessionClosed = false
        super.onStartInputView(info, restarting)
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
