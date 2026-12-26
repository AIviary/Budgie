package io.github.oorgalorg.budgie

import android.os.Bundle
import androidx.core.view.isVisible

/** "Keyboard voice typing": dictating with a keyboard's microphone key. Android settings hold its only switch. */
internal class KeyboardSettingsActivity : SettingsScreen() {

    override fun buildScreen(savedInstanceState: Bundle?) {
        setScreen("Keyboard voice typing") {
            addView(note("Dictate with the microphone key of your keyboard. Budgie opens its voice screen in the keyboard's place."))
            addView(note("Keyboard voice typing does not work with Gboard. The Floating button still works with Gboard."))
            addView(reportAsButton(valueRow(
                "Keyboard voice typing", R.drawable.ic_sym_mic,
                { keyboardVoiceTypingRowSubtitle(VoiceInputMethodService.isEnabled(this@KeyboardSettingsActivity)) },
            ) { openKeyboardVoiceTypingSettings() }))
            val warning = note(KEYBOARD_VOICE_TYPING_WARNING)
            onRefresh { warning.isVisible = VoiceInputMethodService.isEnabled(this@KeyboardSettingsActivity) }
            addView(warning)
            addView(switchRow(
                "Keep the floating button while the keyboard is open",
                "Matters only while the floating button and keyboard voice typing are both on",
                Prefs.KEEP_BUTTON_WITH_KEYBOARD, R.drawable.ic_sym_touch_app,
            ))
            addView(note(
                "A keyboard dictation uses your style, tone, language and cleanup settings, and what an app has of its " +
                    "own under App by app. The voice screen has no hot bar."
            ))
        }
    }
}
