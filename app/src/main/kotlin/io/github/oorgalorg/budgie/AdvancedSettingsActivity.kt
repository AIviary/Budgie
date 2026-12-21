package io.github.oorgalorg.budgie

import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import androidx.core.content.edit
import com.google.android.material.dialog.MaterialAlertDialogBuilder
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

    private val clusters by lazy { CpuLayout.clusters() }

    /** [selectedClusterSize] as of the last [refresh]: finding it out reads /proc/self/status. */
    private var clusterSize: Int? = null

    override fun refresh() {
        clusterSize = selectedClusterSize(clusters)
        super.refresh()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val cores = Runtime.getRuntime().availableProcessors()
        setScreen("Advanced") {
            addView(sectionHeader("Local models"))
            addView(threadChoiceRow(cores, clusters))
            addView(note("More threads transcribe faster but use more battery."))
            val capNote = note("").apply { visibility = View.GONE }
            onRefresh {
                val saved = prefs().numThreads().coerceIn(1, cores)
                val shown = CpuClusters.shownThreads(saved, cores, clusterSize)
                if (clusterSize != null && shown < saved) {
                    capNote.text = getString(
                        R.string.cluster_thread_cap,
                        counted(clusterSize ?: 0, "core"),
                        counted(shown, "thread"),
                        saved,
                    )
                    capNote.visibility = View.VISIBLE
                } else {
                    capNote.visibility = View.GONE
                }
            }
            addView(capNote)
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
                    // The choice already in use needs no reload (it frees and loads the model again).
                    if (it != prefs().cpuCluster()) {
                        prefs().edit { putString(Prefs.CPU_CLUSTER, it) }
                        WhisperAccessibilityService.instance?.reloadModel()
                    }
                },
            )
            val clusterNote = note(
                "Automatic lets Android spread transcription over all cores. Little cores use less battery " +
                    "but transcribe slower; big cores are fastest."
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
                    "when the phone next wakes, and it doesn't wake the phone for this."
            ))
            addView(switchRow(
                "Free the model when the screen turns off",
                "Saves memory while the phone is locked. The next dictation loads it again and can take a few seconds longer.",
                Prefs.RELEASE_ON_SCREEN_OFF, { releaseOnScreenOff() }, R.drawable.ic_sym_lock
            ))
            addView(switchRow(
                "Load the model at the first dictation",
                "Saves memory after the phone starts until you first dictate; that dictation takes a few seconds longer",
                Prefs.LAZY_MODEL_LOAD, { lazyModelLoad() }, R.drawable.ic_sym_rocket_launch
            ))

            val liveRow = switchRow(
                "Transcribe while you speak",
                "Each part is transcribed after a pause while you keep talking, so the text is ready sooner. Needs \"Trim silence\".",
                Prefs.LIVE_TRANSCRIPTION, { liveTranscription() }, R.drawable.ic_sym_speed
            )
            // Without "Trim silence" it does nothing: greyed out, and it can't be switched.
            onRefresh {
                val trims = prefs().trimSilence()
                liveRow.isEnabled = trims
                liveRow.alpha = if (trims) 1f else 0.38f
            }
            addView(liveRow)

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
                "Microphone source",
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

    /** "1 core", "2 cores". */
    private fun counted(n: Int, noun: String) = if (n == 1) "1 $noun" else "$n ${noun}s"

    /** Cores the selected cluster pin can use now, as the service counts them; null if none would pin. */
    private fun selectedClusterSize(clusters: List<CpuCluster>): Int? =
        CpuClusters.selectedCluster(prefs().cpuCluster(), clusters)
            ?.let { CpuLayout.usableCores(it) }?.takeIf { it > 0 }

    private fun threadOptions(cores: Int, clusterSize: Int?): List<Pair<Int, String>> {
        val max = CpuClusters.threadChoiceMax(cores, clusterSize)
        val default = prefs().threadChoiceDefault(cores)
        return (1..max).map { count ->
            val label = if (count == default && clusterSize == null) {
                "$count of $cores (default)"
            } else {
                "$count of $max"
            }
            count to label
        }
    }

    /**
     * CPU threads row. Choices follow the selected cluster, but a pick writes [Prefs.NUM_THREADS]
     * only when the user chooses a count other than the capped value of a higher saved count.
     */
    private fun threadChoiceRow(cores: Int, clusters: List<CpuCluster>): LinearLayout {
        fun shown(clusterSize: Int?): Int = CpuClusters.shownThreads(prefs().numThreads(), cores, clusterSize)
        val row = settingsRow("CPU threads", "", icon = R.drawable.ic_sym_memory) {
            val clusterSize = selectedClusterSize(clusters)
            val options = threadOptions(cores, clusterSize)
            val current = shown(clusterSize)
            val index = options.indexOfFirst { it.first == current }
            showDialog(MaterialAlertDialogBuilder(this)
                .setTitle("CPU threads")
                .setSingleChoiceItems(options.map { it.second }.toTypedArray(), index) { dialog, which ->
                    val picked = options[which].first
                    val saved = prefs().numThreads().coerceIn(1, cores)
                    val keepSaved = clusterSize != null && picked == current && saved > picked
                    if (!keepSaved && picked != saved) {
                        prefs().edit { putInt(Prefs.NUM_THREADS, picked) }
                        WhisperAccessibilityService.instance?.reloadModel()
                    }
                    dialog.dismiss()
                    refresh()
                }
                .setNegativeButton("Cancel", null)
                .create())
        }
        val sub = row.subtitle()
        onRefresh {
            val current = shown(clusterSize)
            sub.text = threadOptions(cores, clusterSize).firstOrNull { it.first == current }?.second.orEmpty()
            sub.visibility = View.VISIBLE
        }
        return row
    }
}
