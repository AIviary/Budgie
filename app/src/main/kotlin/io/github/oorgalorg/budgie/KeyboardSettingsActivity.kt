package io.github.oorgalorg.budgie

import android.os.Bundle
import androidx.core.view.isVisible

/** "Keyboard voice typing": dictating with a keyboard's microphone key. Android settings hold its only switch. */
internal class KeyboardSettingsActivity : SettingsScreen() {

    override fun buildScreen(savedInstanceState: Bundle?) {
        setScreen(getString(R.string.keyboard_voice_typing)) {
            addView(note(getString(R.string.dictate_with_the_microphone_key)))
            addView(note(getString(KEYBOARD_VOICE_TYPING_GBOARD)))
            addView(reportAsButton(valueRow(
                getString(R.string.keyboard_voice_typing), R.drawable.ic_sym_mic,
                { text(keyboardVoiceTypingRowSubtitle(VoiceInputMethodService.isEnabled(this@KeyboardSettingsActivity))) },
            ) { openKeyboardVoiceTypingSettings() }))
            val warning = note(getString(KEYBOARD_VOICE_TYPING_WARNING))
            onRefresh { warning.isVisible = VoiceInputMethodService.isEnabled(this@KeyboardSettingsActivity) }
            addView(warning)
            addView(switchRow(
                getString(R.string.keep_the_floating_button_while),
                getString(R.string.matters_only_while_the_floating),
                Prefs.KEEP_BUTTON_WITH_KEYBOARD, R.drawable.ic_sym_touch_app,
            ))
            addView(note(
                getString(R.string.a_keyboard_dictation_uses_your)
            ))
        }
    }
}
