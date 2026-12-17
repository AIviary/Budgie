package com.evilknivel.phonewhisper

import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import com.evilknivel.phonewhisper.Prefs.overlayKeyboardOnly
import com.evilknivel.phonewhisper.Prefs.voiceInputPauseSeconds

/** How the floating button behaves and how dictated text gets into the field. */
class ButtonSettingsActivity : SettingsScreen() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setScreen("Button & insertion") {
            addView(sectionHeader("Button"))
            addView(choiceRow(
                "Show the button",
                listOf(
                    Prefs.OVERLAY_KEYBOARD to "Only while typing in a text field",
                    Prefs.OVERLAY_ALWAYS to "Always",
                ),
                current = { if (prefs().overlayKeyboardOnly()) Prefs.OVERLAY_KEYBOARD else Prefs.OVERLAY_ALWAYS },
                onPick = { prefs().edit().putString(Prefs.OVERLAY_MODE, it).apply() },
            ))
            addView(note(
                "The button shows while a text field is focused, even if you close the keyboard. It never " +
                    "shows over password fields or on the lock screen. While recording, transcribing or " +
                    "offering a retry, it stays visible. If it never shows in an app, choose \"Always\"."
            ))
            addView(switchRow(
                "Vibrate",
                "Click when recording starts and stops, double pulse for AI cleanup, long buzz when discarding",
                Prefs.HAPTICS, true
            ))
            addView(switchRow(
                "Glowing screen edge",
                "While recording, the screen edges glow red (purple with AI cleanup), so you see it even when your thumb covers the button",
                Prefs.EDGE_GLOW, false
            ))
            addView(switchRow(
                "Keep the screen on while dictating",
                "The screen doesn't time out while you speak or the text is transcribed",
                Prefs.KEEP_SCREEN_ON, true
            ))
            addView(switchRow(
                "Cancel when the screen turns off",
                "Discards the recording, so audio from a pocket isn't transcribed",
                Prefs.CANCEL_ON_SCREEN_OFF, true
            ))

            addView(sectionHeader("Gboard's mic button"))
            addView(settingsRow("Use Budgie for Gboard's mic", "") { openVoiceInputSettings() }.also { row ->
                val sub = row.subtitle()
                onRefresh {
                    sub.text = when (isVoiceInput()) {
                        true -> "On: Gboard's mic dictates through Budgie"
                        false -> "Off: tap to choose Budgie as the voice input"
                        null -> "Choose Budgie as the voice input in Android's settings"
                    }
                    sub.visibility = android.view.View.VISIBLE
                }
            })
            addView(choiceRow(
                "Stop recording",
                Prefs.VOICE_INPUT_PAUSE_CHOICES.map {
                    it to if (it == 0) "Only when I tap the mic again" else "When I tap the mic again or after $it seconds of silence"
                },
                current = { prefs().voiceInputPauseSeconds() },
                onPick = { prefs().edit().putInt(Prefs.VOICE_INPUT_PAUSE_S, it).apply() },
            ))
            addView(note(
                "With Budgie as the phone's voice input, Gboard's mic records with Budgie and goes through " +
                    "the same steps as a tap on the button: your model, your vocabulary, and AI cleanup when " +
                    "it is set to \"Always\". Gboard then inserts the text. Budgie's accessibility service must " +
                    "be on. On Samsung the setting is under General management → Keyboard list and default → " +
                    "Default voice input. Other apps that ask Android for speech recognition use Budgie too."
            ))

            addView(sectionHeader("Insertion"))
            addView(note(
                "Budgie types the text into the focused field the way a keyboard does. Where an app " +
                    "doesn't allow that, it writes the text at the cursor, and only then pastes it from the " +
                    "clipboard. Copied text is marked sensitive, so Android hides it in the clipboard preview. " +
                    "If you switch apps while Budgie transcribes, the text is only copied."
            ))
        }
    }

    /** Whether Budgie is the phone's voice input, or null if Android doesn't say. */
    private fun isVoiceInput(): Boolean? = try {
        Settings.Secure.getString(contentResolver, "voice_recognition_service")
            ?.let { ComponentName.unflattenFromString(it)?.packageName == packageName }
    } catch (_: Exception) { null }

    private fun openVoiceInputSettings() {
        val opened = listOf(
            Settings.ACTION_VOICE_INPUT_SETTINGS,
            Settings.ACTION_INPUT_METHOD_SETTINGS,
            Settings.ACTION_SETTINGS,
        ).any { action ->
            try { startActivity(Intent(action)); true } catch (_: android.content.ActivityNotFoundException) { false }
        }
        if (!opened) return
        Toast.makeText(this, "Choose Budgie as the voice input (speech recognition)", Toast.LENGTH_LONG).show()
    }
}
