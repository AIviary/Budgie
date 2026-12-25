package io.github.oorgalorg.budgie

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.PowerManager
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.view.isVisible
import io.github.oorgalorg.budgie.Prefs.overlayKeyboardOnly

/** "Button & insertion": when the button shows, its feedback, and how the text gets into the field. */
internal class ButtonSettingsActivity : SettingsScreen() {

    /** Battery Saver turned on or off from the shade while this screen is open: the Vibrate text follows. */
    private val powerSaveChanges = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) = refresh()
    }

    override fun buildScreen(savedInstanceState: Bundle?) {
        setScreen("Button & insertion") {
            addView(sectionHeader("Button"))
            val showOptions = listOf(
                Pair(Prefs.OVERLAY_KEYBOARD, "Only while typing in a text field"),
                Pair(Prefs.OVERLAY_ALWAYS, "Always"),
            )
            addView(choiceRow(
                "Show the button", showOptions, R.drawable.ic_sym_touch_app,
                // Any value but "keyboard" shows the button always, as the service reads it.
                current = { if (prefs().overlayKeyboardOnly()) Prefs.OVERLAY_KEYBOARD else Prefs.OVERLAY_ALWAYS },
                onPick = { mode -> prefs().edit { put(Prefs.OVERLAY_MODE, mode) } },
            ))
            addView(note(
                "The button shows while a text field is focused, even if you close the keyboard. It never shows " +
                    "over password fields or on the lock screen. While recording, transcribing or offering a " +
                    "retry, it stays visible. If it never shows in an app, choose \"Always\"."
            ))
            addView(switchRow(
                "Keep the floating button while the keyboard is open",
                "When the floating button and keyboard voice typing are both on, the button stays visible " +
                    "while the keyboard is open. This is on by default.",
                Prefs.KEEP_BUTTON_WITH_KEYBOARD, R.drawable.ic_sym_touch_app,
            ))
            val apps = navRow("Apps", "", AppListActivity::class.java, R.drawable.ic_sym_tune)
            val appsSummary = apps.subtitle()
            appsSummary.isVisible = true
            onRefresh { appsSummary.text = AppFilter.from(prefs()).summary() }
            addView(apps)

            val vibrate = switchRow("Vibrate", VIBRATE_NOTE, Prefs.HAPTICS, R.drawable.ic_sym_vibration)
            val vibrateNote = vibrate.subtitle()
            onRefresh {
                // Android mutes app vibrations under Battery Saver; without this the switch looks broken.
                val saving = getSystemService(PowerManager::class.java)?.isPowerSaveMode == true
                vibrateNote.text = if (saving) VIBRATE_MUTED else VIBRATE_NOTE
            }
            addView(vibrate)

            addView(switchRow(
                "Glowing screen edge",
                "While recording, the screen edges glow red (purple with AI cleanup), so you see it even " +
                    "when your thumb covers the button",
                Prefs.EDGE_GLOW, R.drawable.ic_sym_crop_free,
            ))
            addView(switchRow(
                "Keep the screen on while dictating",
                "The screen doesn't time out while you speak or the text is transcribed",
                Prefs.KEEP_SCREEN_ON, R.drawable.ic_sym_brightness_high,
            ))
            addView(switchRow(
                "Cancel when the screen turns off",
                "Discards the recording, so audio from a pocket isn't transcribed",
                Prefs.CANCEL_ON_SCREEN_OFF, R.drawable.ic_sym_lock,
            ))
            val stepOptions = Perch.STEP_CHOICES.map { dp ->
                Pair(dp, when (dp) {
                    32 -> "Short (32 dp)"
                    56 -> "Long (56 dp)"
                    else -> "Medium (40 dp)"
                })
            }
            addView(choiceRow(
                "Hot bar slide", stepOptions, R.drawable.ic_sym_touch_app,
                current = { Perch.stepDp(prefs()[Prefs.PERCH_STEP_DP]) },
                onPick = { dp -> prefs().edit { put(Prefs.PERCH_STEP_DP, dp) } },
            ))
            addView(note(
                "How far you slide to move to the next hot bar option. A longer slide is easier to stop on the name you want."
            ))

            addView(sectionHeader("Insertion"))
            addView(note(
                "On Android 13 and later, Budgie types the text into the focused field the way a keyboard does. " +
                    "Where that isn't possible, it writes the text at the cursor, and pastes it from the clipboard " +
                    "only as a last resort. Copied text is marked sensitive, so Android hides it in the clipboard " +
                    "preview. If you switch to another app or field while Budgie transcribes, the text is only " +
                    "copied. Text dictated in a password field is never typed or copied."
            ))
        }
    }

    override fun onResume() {
        // Registered only while the screen is in front.
        ContextCompat.registerReceiver(
            this, powerSaveChanges, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        super.onResume()
    }

    override fun onPause() {
        unregisterReceiver(powerSaveChanges)
        super.onPause()
    }

    private companion object Texts {
        const val VIBRATE_NOTE = "Click when recording starts and stops, double pulse for AI cleanup, long buzz " +
            "when discarding. Battery Saver mutes it."
        const val VIBRATE_MUTED = "Muted while Battery Saver is on: Android silences app vibrations to save " +
            "battery. Turn Battery Saver off to feel the clicks again."
    }
}
