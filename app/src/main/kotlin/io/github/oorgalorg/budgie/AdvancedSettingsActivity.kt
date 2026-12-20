package io.github.oorgalorg.budgie

import android.os.Bundle
import android.view.View
import androidx.core.content.edit
import io.github.oorgalorg.budgie.Prefs.cleanAudio
import io.github.oorgalorg.budgie.Prefs.cpuCluster
import io.github.oorgalorg.budgie.Prefs.idleReleaseMinutes
import io.github.oorgalorg.budgie.Prefs.lazyModelLoad
import io.github.oorgalorg.budgie.Prefs.liveTranscription
import io.github.oorgalorg.budgie.Prefs.maxRecordingMinutes
import io.github.oorgalorg.budgie.Prefs.micSource
import io.github.oorgalorg.budgie.Prefs.numThreads
import io.github.oorgalorg.budgie.Prefs.threadChoiceDefault
import io.github.oorgalorg.budgie.Prefs.releaseOnScreenOff
import io.github.oorgalorg.budgie.Prefs.trimSilence

class AdvancedSettingsActivity : SettingsScreen() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val cores = Runtime.getRuntime().availableProcessors()
        setScreen("Advanced") {
            addView(sectionHeader("Local models"))
            addView(choiceRow(
                "CPU threads",
                (1..cores).map { it to if (it == prefs().threadChoiceDefault(cores)) "$it of $cores (default)" else "$it of $cores" },
                R.drawable.ic_sym_memory,
                current = { prefs().numThreads().coerceIn(1, cores) },
                onPick = {
                    prefs().edit { putInt(Prefs.NUM_THREADS, it) }
                    WhisperAccessibilityService.instance?.reloadModel()
                },
            ))
            addView(note("More threads transcribe faster but use more battery."))
            val clusters = CpuLayout.detect()
            val clusterChoices = listOf(CpuClusters.AUTO to "Automatic") +
                clusters.map { it.index.toString() to it.label }
            val clusterRow = choiceRow(
                "CPU cores",
                clusterChoices,
                R.drawable.ic_sym_memory,
                current = {
                    val stored = prefs().cpuCluster()
                    if (clusterChoices.any { it.first == stored }) stored else CpuClusters.AUTO
                },
                onPick = {
                    prefs().edit { putString(Prefs.CPU_CLUSTER, it) }
                    WhisperAccessibilityService.instance?.reloadModel()
                },
            )
            val clusterNote = note(
                "A cluster choice can make transcription slower. Use this setting for testing."
            )
            val showClusters = clusters.size >= 2
            clusterRow.visibility = if (showClusters) View.VISIBLE else View.GONE
            clusterNote.visibility = if (showClusters) View.VISIBLE else View.GONE
            addView(clusterRow)
            addView(clusterNote)
            addView(choiceRow(
                "Free model memory when idle",
                Prefs.IDLE_RELEASE_CHOICES.map { it to if (it == 0) "Never" else "After $it minutes" },
                R.drawable.ic_sym_memory_alt,
                current = { prefs().idleReleaseMinutes() },
                onPick = { prefs().edit { putInt(Prefs.IDLE_RELEASE_MINUTES, it) } },
            ))
            addView(note(
                "Large models use several hundred MB while loaded, which makes Android more likely to stop " +
                    "the service. Once freed, the model loads again while you speak; the first dictation " +
                    "after a pause can take a few seconds longer. Sleep time counts. Budgie frees the model " +
                    "when the phone next wakes, and it does not wake the phone for this."
            ))
            addView(switchRow(
                "Free the model when the screen turns off",
                "Saves memory while the phone is locked. The next dictation loads it again and can take a few seconds longer.",
                Prefs.RELEASE_ON_SCREEN_OFF, { releaseOnScreenOff() }, R.drawable.ic_sym_lock
            ))
            addView(switchRow(
                "Load the model at the first dictation",
                "Saves memory after the phone starts until you first dictate; that dictation takes a few seconds longer.",
                Prefs.LAZY_MODEL_LOAD, { lazyModelLoad() }, R.drawable.ic_sym_rocket_launch
            ))

            addView(switchRow(
                "Transcribe while you speak",
                "Each part is transcribed after a pause while you keep talking, so the text is ready sooner. Needs \"Trim silence\"",
                Prefs.LIVE_TRANSCRIPTION, { liveTranscription() }, R.drawable.ic_sym_speed
            ))

            addView(sectionHeader("Audio"))
            addView(switchRow(
                "Trim silence",
                "Cuts pauses before transcribing: faster, cheaper, and fewer invented words",
                Prefs.TRIM_SILENCE, { trimSilence() }, R.drawable.ic_sym_content_cut
            ))
            addView(switchRow(
                "Clean up audio",
                "Filters out low rumble and evens out the volume before transcribing",
                Prefs.CLEAN_AUDIO, { cleanAudio() }, R.drawable.ic_sym_tune
            ))
            addView(choiceRow(
                "Recording limit",
                Prefs.MAX_RECORDING_CHOICES.map { it to if (it == 0) "Off" else "$it minutes" },
                R.drawable.ic_sym_timer,
                current = { prefs().maxRecordingMinutes() },
                onPick = { prefs().edit { putInt(Prefs.MAX_RECORDING_MINUTES, it) } },
            ))
            addView(note(
                "A recording stops and is transcribed after this long, with a warning 30 seconds before. " +
                    "OpenAI accepts about 13 minutes of audio."
            ))
            addView(choiceRow(
                "Microphone",
                listOf(
                    Prefs.MIC_VOICE_RECOGNITION to "Speech recognition (recommended)",
                    Prefs.MIC_RAW to "Standard microphone",
                ),
                R.drawable.ic_sym_mic,
                current = { prefs().micSource() },
                onPick = { prefs().edit { putString(Prefs.MIC_SOURCE, it) } },
            ))
            addView(note("Try \"Standard microphone\" if recordings are too quiet on your phone."))
        }
    }
}
