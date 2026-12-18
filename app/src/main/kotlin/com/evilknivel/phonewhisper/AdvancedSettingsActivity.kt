package com.evilknivel.phonewhisper

import android.os.Bundle
import android.view.View
import com.evilknivel.phonewhisper.Prefs.idleReleaseMinutes
import com.evilknivel.phonewhisper.Prefs.idleTimerMode
import com.evilknivel.phonewhisper.Prefs.micSource
import com.evilknivel.phonewhisper.Prefs.numThreads

class AdvancedSettingsActivity : SettingsScreen() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val cores = Runtime.getRuntime().availableProcessors()
        setScreen("Advanced") {
            addView(sectionHeader("Local models"))
            addView(choiceRow(
                "CPU threads",
                (1..cores).map { it to if (it == LocalTranscriber.DEFAULT_THREADS) "$it of $cores (default)" else "$it of $cores" },
                R.drawable.ic_sym_memory,
                current = { prefs().numThreads().coerceIn(1, cores) },
                onPick = {
                    prefs().edit().putInt(Prefs.NUM_THREADS, it).apply()
                    WhisperAccessibilityService.instance?.reloadModel()
                },
            ))
            addView(note("More threads transcribe faster but use more battery."))
            addView(choiceRow(
                "Free model memory when idle",
                Prefs.IDLE_RELEASE_CHOICES.map { it to if (it == 0) "Never" else "After $it minutes" },
                R.drawable.ic_sym_memory_alt,
                current = { prefs().idleReleaseMinutes() },
                onPick = { prefs().edit().putInt(Prefs.IDLE_RELEASE_MINUTES, it).apply() },
            ))
            addView(note(
                "Large models use several hundred MB while loaded, which makes Android more likely to stop " +
                    "the service. Once freed, the model loads again while you speak; the first dictation " +
                    "after a pause can take a few seconds longer."
            ))
            val timerRow = choiceRow(
                "Idle timer clock",
                Prefs.IDLE_TIMER_CHOICES,
                R.drawable.ic_sym_battery_full,
                current = { prefs().idleTimerMode() },
                onPick = { prefs().edit().putString(Prefs.IDLE_TIMER_MODE, it).apply() },
            )
            onRefresh { timerRow.visibility = if (prefs().idleReleaseMinutes() > 0) View.VISIBLE else View.GONE }
            addView(timerRow)
            addView(switchRow(
                "Release model when screen turns off",
                "Frees loaded model memory on lock. The next dictation reloads the model.",
                Prefs.RELEASE_ON_SCREEN_OFF, false, R.drawable.ic_sym_lock
            ))
            addView(switchRow(
                "Load model on first dictation",
                "Saves memory at start. The first dictation takes a few seconds longer.",
                Prefs.LAZY_MODEL_LOAD, false, R.drawable.ic_sym_rocket_launch
            ))

            addView(switchRow(
                "Transcribe while you speak",
                "Each part is transcribed after a pause while you keep talking, so the text is ready sooner. Needs \"Trim silence\"",
                Prefs.LIVE_TRANSCRIPTION, false, R.drawable.ic_sym_speed
            ))

            addView(sectionHeader("Audio"))
            addView(switchRow(
                "Trim silence",
                "Cuts pauses before transcribing: faster, cheaper, and fewer invented words",
                Prefs.TRIM_SILENCE, true, R.drawable.ic_sym_content_cut
            ))
            addView(choiceRow(
                "Microphone",
                listOf(
                    Prefs.MIC_VOICE_RECOGNITION to "Speech recognition (recommended)",
                    Prefs.MIC_RAW to "Standard microphone",
                ),
                R.drawable.ic_sym_mic,
                current = { prefs().micSource() },
                onPick = { prefs().edit().putString(Prefs.MIC_SOURCE, it).apply() },
            ))
            addView(note("Try \"Standard microphone\" if recordings are too quiet on your phone."))
        }
    }
}
