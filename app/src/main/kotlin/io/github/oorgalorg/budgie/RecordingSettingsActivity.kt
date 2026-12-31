package io.github.oorgalorg.budgie

import android.os.Bundle
import androidx.core.content.edit

/** "Recording": the microphone, when a recording ends, and what is done to the sound. */
internal class RecordingSettingsActivity : StatusScreen() {

    override fun buildScreen(savedInstanceState: Bundle?) {
        setScreen(getString(R.string.recording)) {
            addView(sectionHeader(getString(R.string.microphone)))
            addView(reportAsButton(valueRow(
                getString(R.string.microphone_access), R.drawable.ic_sym_mic, { text(micRowSubtitle(mic.granted, mic.memory == MicMemory.BLOCKED)) },
            ) { mic.tap() }))
            val micOptions = listOf(
                Pair(Prefs.MIC_VOICE_RECOGNITION, getString(R.string.tuned_for_speech_recommended)),
                Pair(Prefs.MIC_RAW, getString(R.string.standard_microphone)),
            )
            addView(choiceRow(
                getString(R.string.microphone_mode), micOptions, R.drawable.ic_sym_tune,
                // Only "mic" picks the raw microphone; anything else records for speech recognition.
                current = { if (prefs()[Prefs.MIC_SOURCE] == Prefs.MIC_RAW) Prefs.MIC_RAW else Prefs.MIC_VOICE_RECOGNITION },
                onPick = { source -> prefs().edit { put(Prefs.MIC_SOURCE, source) } },
            ))
            addView(note(getString(R.string.try_standard_microphone_if_recordings)))

            addView(sectionHeader(getString(R.string.while_you_talk)))
            val limitOptions = Prefs.MAX_RECORDING_CHOICES.map { Pair(it, if (it == 0) getString(R.string.off) else resources.getQuantityString(R.plurals.minutes, it, it)) }
            addView(choiceRow(getString(R.string.recording_limit), limitOptions, R.drawable.ic_sym_timer, Prefs.MAX_RECORDING_MINUTES))
            addView(note(
                getString(R.string.a_recording_stops_and_is)
            ))
            addView(switchRow(
                getString(R.string.keep_the_screen_on_while),
                getString(R.string.the_screen_doesnt_time_out),
                Prefs.KEEP_SCREEN_ON, R.drawable.ic_sym_brightness_high,
            ))
            addView(switchRow(
                getString(R.string.cancel_when_the_screen_turns),
                getString(R.string.discards_the_recording_so_audio),
                Prefs.CANCEL_ON_SCREEN_OFF, R.drawable.ic_sym_lock,
            ))

            addView(sectionHeader(getString(R.string.sound)))
            addView(switchRow(
                getString(R.string.skip_silence), getString(R.string.cuts_pauses_before_transcribing_faster),
                Prefs.TRIM_SILENCE, R.drawable.ic_sym_content_cut,
            ))
            addView(switchRow(
                getString(R.string.even_out_the_sound), getString(R.string.filters_out_low_rumble_and),
                Prefs.CLEAN_AUDIO, R.drawable.ic_sym_speed,
            ))
        }
    }
}
