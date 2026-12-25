package io.github.oorgalorg.budgie

import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import androidx.core.content.edit
import androidx.core.view.isVisible
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.radiobutton.MaterialRadioButton
import io.github.oorgalorg.budgie.Prefs.threadChoiceDefault

/**
 * "Battery and speed": the presets ([SpeedPreset]) and the settings they are made of. The thread
 * rules are the pure functions in [CpuClusters]. Screens only write prefs; the service reloads the
 * model itself when one of these changes what it was loaded with.
 */
internal class BatterySettingsActivity : SettingsScreen() {

    /** The count the backup and the service use too. */
    private val cores = Runtime.getRuntime().availableProcessors()

    /** The phone's core layout, read once per screen (a few sysfs files per core). */
    private val clusters: List<CpuCluster> by lazy { CpuLayout.clusters() }

    /**
     * Usable cores of the selected cluster, or null for Automatic or a cluster with none usable
     * (the service doesn't pin then). Read once per refresh: it reads /proc/self/status.
     */
    private var clusterSize: Int? = null

    /** The preset the settings match as of the last refresh; null for the user's own mix. */
    private var shownPreset: SpeedPreset? = null

    override fun refresh() {
        shownPreset = SpeedPreset.of(prefs(), cores, clusters)
        val selected = CpuClusters.selectedCluster(prefs()[Prefs.CPU_CLUSTER], clusters)
        clusterSize = selected?.let { CpuLayout.usableCores(it) }?.takeIf { it > 0 }
        super.refresh()
    }

    override fun buildScreen(savedInstanceState: Bundle?) {
        setScreen("Battery and speed") {
            addView(note("These settings are for speech to text on this phone. The cloud doesn't use them."))
            for (preset in SpeedPreset.entries) addView(presetRow(preset))
            val own = settingsRow(SpeedPreset.OWN_MIX, "The settings below, as you set them", radio(checked = true))
            markCheckable(own, CheckableKind.RADIO, true)
            onRefresh { own.isVisible = shownPreset == null }
            addView(own)
            addView(sectionHeader("What it is made of"))
            val threads = settingsRow("CPU threads", "", icon = R.drawable.ic_sym_memory) { pickThreads() }
            val threadsShown = threads.subtitle()
            onRefresh {
                val shown = shownThreads()
                threadsShown.text = threadChoices().firstOrNull { it.first == shown }?.second.orEmpty()
                threadsShown.visibility = View.VISIBLE
            }
            addView(threads)
            addView(note("More threads transcribe faster but use more battery."))
            val capNote = note("")
            onRefresh { showCap(capNote) }
            addView(capNote)

            if (clusters.size >= 2) {
                val coreOptions = listOf(Pair(CpuClusters.AUTO, "Automatic")) +
                    clusters.map { Pair(it.index.toString(), it.label) }
                addView(choiceRow(
                    "CPU cores", coreOptions, R.drawable.ic_sym_memory,
                    // A stored cluster this phone doesn't have runs as Automatic, and shows so.
                    current = { prefs()[Prefs.CPU_CLUSTER].takeIf { stored -> coreOptions.any { it.first == stored } } ?: CpuClusters.AUTO },
                    onPick = { choice -> prefs().edit { put(Prefs.CPU_CLUSTER, choice) } },
                ))
                addView(note(
                    "Automatic lets Android spread transcription over all cores. Little cores use less battery " +
                        "but transcribe slower; big cores are fastest."
                ))
            }

            val idleOptions = Prefs.IDLE_RELEASE_CHOICES.map { Pair(it, if (it == 0) "Never" else "After $it minutes") }
            addView(choiceRow("Free model memory when idle", idleOptions, R.drawable.ic_sym_memory_alt, Prefs.IDLE_RELEASE_MINUTES))
            addView(note(
                "Large models use several hundred MB while loaded, which makes Android more likely to stop the " +
                    "service. Once freed, the model loads again while you speak; the first dictation after a pause " +
                    "can take a few seconds longer. Sleep time counts. Budgie frees the model when the phone next " +
                    "wakes, and it doesn't wake the phone for this."
            ))
            addView(switchRow(
                "Free the model when the screen turns off",
                "Saves memory while the phone is locked. The next dictation loads it again and can take a few " +
                    "seconds longer.",
                Prefs.RELEASE_ON_SCREEN_OFF, R.drawable.ic_sym_lock,
            ))
            addView(switchRow(
                "Load the model at the first dictation",
                "Saves memory after the phone starts until you first dictate; that dictation takes a few seconds longer",
                Prefs.LAZY_MODEL_LOAD, R.drawable.ic_sym_rocket_launch,
            ))
            val live = switchRow(
                "Transcribe while you speak",
                "Each part is transcribed after a pause while you keep talking, so the text is ready sooner. " +
                    "Needs \"Skip silence\" under Recording.",
                Prefs.LIVE_TRANSCRIPTION, R.drawable.ic_sym_speed,
            )
            onRefresh {
                // Without trimming there are no pauses to cut at, so the switch does nothing then.
                val usable = prefs()[Prefs.TRIM_SILENCE]
                live.isEnabled = usable
                live.alpha = if (usable) 1f else DISABLED_ALPHA
            }
            addView(live)

        }
    }

    private fun radio(checked: Boolean) = MaterialRadioButton(this).also {
        it.isClickable = false
        it.isFocusable = false
        it.isChecked = checked
    }

    private fun presetRow(preset: SpeedPreset): LinearLayout {
        val radio = radio(checked = false)
        val row = settingsRow(preset.title, preset.subtitle, radio) { pick(preset) }
        onRefresh {
            radio.isChecked = shownPreset == preset
            markCheckable(row, CheckableKind.RADIO, radio.isChecked)
        }
        return row
    }

    /** A mix of the user's own is stored nowhere else, so replacing it asks first. */
    private fun pick(preset: SpeedPreset) {
        fun use() {
            preset.apply(prefs(), cores, clusters)
            refresh()
        }
        if (shownPreset != null) return use()
        showDialog(MaterialAlertDialogBuilder(this)
            .setTitle("Use ${preset.title}?")
            .setMessage("This replaces the settings below, which you set yourself.")
            .setPositiveButton("Replace") { _, _ -> use() }
            .setNegativeButton("Cancel", null)
            .create())
    }

    private fun shownThreads(): Int = CpuClusters.shownThreads(prefs()[Prefs.NUM_THREADS], cores, clusterSize)

    private fun threadChoices(): List<Pair<Int, String>> =
        CpuClusters.threadChoices(cores, clusterSize, prefs().threadChoiceDefault(cores))

    private fun pickThreads() {
        val choices = threadChoices()
        val shown = shownThreads()
        chooseOne("CPU threads", choices.map { it.second }, choices.indexOfFirst { it.first == shown }) { index ->
            val stored = prefs()[Prefs.NUM_THREADS]
            CpuClusters.threadsToStore(choices[index].first, stored, cores, clusterSize)?.let { count ->
                prefs().edit { put(Prefs.NUM_THREADS, count) }
            }
        }
    }

    /** Says why fewer threads run than are saved, while a small cluster caps them. */
    private fun showCap(capNote: android.widget.TextView) {
        val usable = clusterSize
        val saved = prefs()[Prefs.NUM_THREADS].coerceIn(1, cores.coerceAtLeast(1))
        val shown = shownThreads()
        if (usable == null || shown >= saved) {
            capNote.visibility = View.GONE
            return
        }
        capNote.text = getString(R.string.cluster_thread_cap, counted(usable, "core"), counted(shown, "thread"), saved)
        capNote.visibility = View.VISIBLE
    }

    private fun counted(n: Int, noun: String) = if (n == 1) "1 $noun" else "$n ${noun}s"

    private companion object {
        /** Material's opacity for disabled content. */
        const val DISABLED_ALPHA = 0.38f
    }
}
