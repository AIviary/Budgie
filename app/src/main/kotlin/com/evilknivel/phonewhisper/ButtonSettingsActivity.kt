package com.evilknivel.phonewhisper

import android.os.Bundle
import android.os.PowerManager
import androidx.core.content.edit
import com.evilknivel.phonewhisper.Prefs.cancelOnScreenOff
import com.evilknivel.phonewhisper.Prefs.edgeGlow
import com.evilknivel.phonewhisper.Prefs.haptics
import com.evilknivel.phonewhisper.Prefs.keepScreenOn
import com.evilknivel.phonewhisper.Prefs.overlayKeyboardOnly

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
                R.drawable.ic_sym_touch_app,
                current = { if (prefs().overlayKeyboardOnly()) Prefs.OVERLAY_KEYBOARD else Prefs.OVERLAY_ALWAYS },
                onPick = { prefs().edit { putString(Prefs.OVERLAY_MODE, it) } },
            ))
            addView(note(
                "The button shows while a text field is focused, even if you close the keyboard. It never " +
                    "shows over password fields or on the lock screen. While recording, transcribing or " +
                    "offering a retry, it stays visible. If it never shows in an app, choose \"Always\"."
            ))
            val vibrate = switchRow(
                "Vibrate", VIBRATE_SUBTITLE, Prefs.HAPTICS, { haptics() }, R.drawable.ic_sym_vibration
            )
            // Android mutes app vibrations in power saving mode; say so while it's on.
            onRefresh {
                val saving = getSystemService(PowerManager::class.java)?.isPowerSaveMode == true
                vibrate.subtitle().text = if (saving) VIBRATE_POWER_SAVING else VIBRATE_SUBTITLE
            }
            addView(vibrate)
            addView(switchRow(
                "Glowing screen edge",
                "While recording, the screen edges glow red (purple with AI cleanup), so you see it even when your thumb covers the button",
                Prefs.EDGE_GLOW, { edgeGlow() }, R.drawable.ic_sym_crop_free
            ))
            addView(switchRow(
                "Keep the screen on while dictating",
                "The screen doesn't time out while you speak or the text is transcribed",
                Prefs.KEEP_SCREEN_ON, { keepScreenOn() }, R.drawable.ic_sym_brightness_high
            ))
            addView(switchRow(
                "Cancel when the screen turns off",
                "Discards the recording, so audio from a pocket isn't transcribed",
                Prefs.CANCEL_ON_SCREEN_OFF, { cancelOnScreenOff() }, R.drawable.ic_sym_lock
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

    private companion object {
        const val VIBRATE_SUBTITLE =
            "Click when recording starts and stops, double pulse for AI cleanup, long buzz when discarding. " +
                "Power saving mode mutes it."
        const val VIBRATE_POWER_SAVING =
            "Muted while power saving is on: Android silences app vibrations to save battery. Turn power " +
                "saving off to feel the clicks again."
    }
}
