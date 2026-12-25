package io.github.oorgalorg.budgie

import android.os.Bundle
import androidx.core.content.edit

/** "Recording": the microphone, when a recording ends, and what is done to the sound. */
internal class RecordingSettingsActivity : StatusScreen() {

    override fun buildScreen(savedInstanceState: Bundle?) {
        setScreen("Recording") {
            addView(sectionHeader("Microphone"))
            addView(reportAsButton(valueRow(
                "Microphone access", R.drawable.ic_sym_mic, { micRowSubtitle(mic.granted, mic.memory == MicMemory.BLOCKED) },
            ) { mic.tap() }))
            val micOptions = listOf(
                Pair(Prefs.MIC_VOICE_RECOGNITION, "Tuned for speech (recommended)"),
                Pair(Prefs.MIC_RAW, "Standard microphone"),
            )
            addView(choiceRow(
                "Microphone mode", micOptions, R.drawable.ic_sym_tune,
                // Only "mic" picks the raw microphone; anything else records for speech recognition.
                current = { if (prefs()[Prefs.MIC_SOURCE] == Prefs.MIC_RAW) Prefs.MIC_RAW else Prefs.MIC_VOICE_RECOGNITION },
                onPick = { source -> prefs().edit { put(Prefs.MIC_SOURCE, source) } },
            ))
            addView(note("Try \"Standard microphone\" if recordings are too quiet on your phone."))

            addView(sectionHeader("While you talk"))
            val limitOptions = Prefs.MAX_RECORDING_CHOICES.map { Pair(it, if (it == 0) "Off" else "$it minutes") }
            addView(choiceRow("Recording limit", limitOptions, R.drawable.ic_sym_timer, Prefs.MAX_RECORDING_MINUTES))
            addView(note(
                "A recording stops and is transcribed after this long, with a warning 30 seconds before. " +
                    "OpenAI accepts about 13 minutes of audio."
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

            addView(sectionHeader("Sound"))
            addView(switchRow(
                "Skip silence", "Cuts pauses before transcribing: faster, cheaper, and fewer invented words",
                Prefs.TRIM_SILENCE, R.drawable.ic_sym_content_cut,
            ))
            addView(switchRow(
                "Even out the sound", "Filters out low rumble and balances the volume before transcribing",
                Prefs.CLEAN_AUDIO, R.drawable.ic_sym_speed,
            ))
        }
    }
}
