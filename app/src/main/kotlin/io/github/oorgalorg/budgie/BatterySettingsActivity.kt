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
        setScreen(getString(R.string.battery_and_speed)) {
            addView(note(getString(R.string.these_settings_are_for_speech)))
            for (preset in SpeedPreset.entries) addView(presetRow(preset))
            val own = settingsRow(getString(SpeedPreset.OWN_MIX), getString(R.string.the_settings_below_as_you), radio(checked = true))
            markCheckable(own, CheckableKind.RADIO, true)
            onRefresh { own.isVisible = shownPreset == null }
            addView(own)
            addView(sectionHeader(getString(R.string.what_it_is_made_of)))
            val threads = settingsRow(getString(R.string.cpu_threads), "", icon = R.drawable.ic_sym_memory) { pickThreads() }
            val threadsShown = threads.subtitle()
            onRefresh {
                val shown = shownThreads()
                threadsShown.text = threadChoices().firstOrNull { it.first == shown }?.second.orEmpty()
                threadsShown.visibility = View.VISIBLE
            }
            addView(threads)
            addView(note(getString(R.string.more_threads_transcribe_faster_but)))
            val capNote = note("")
            onRefresh { showCap(capNote) }
            addView(capNote)

            if (clusters.size >= 2) {
                val coreOptions = listOf(Pair(CpuClusters.AUTO, getString(R.string.automatic))) +
                    clusters.map { Pair(it.index.toString(), text(it.label)) }
                addView(choiceRow(
                    getString(R.string.cpu_cores), coreOptions, R.drawable.ic_sym_memory,
                    // A stored cluster this phone doesn't have runs as Automatic, and shows so.
                    current = { prefs()[Prefs.CPU_CLUSTER].takeIf { stored -> coreOptions.any { it.first == stored } } ?: CpuClusters.AUTO },
                    onPick = { choice -> prefs().edit { put(Prefs.CPU_CLUSTER, choice) } },
                ))
                addView(note(
                    getString(R.string.automatic_lets_android_spread_transcription)
                ))
            }

            val idleOptions = Prefs.IDLE_RELEASE_CHOICES.map { Pair(it, if (it == 0) getString(R.string.never) else resources.getQuantityString(R.plurals.after_minutes, it, it)) }
            addView(choiceRow(getString(R.string.free_model_memory_when_idle), idleOptions, R.drawable.ic_sym_memory_alt, Prefs.IDLE_RELEASE_MINUTES))
            addView(note(
                getString(R.string.large_models_use_several_hundred)
            ))
            addView(switchRow(
                getString(R.string.free_the_model_when_the),
                getString(R.string.saves_memory_while_the_phone),
                Prefs.RELEASE_ON_SCREEN_OFF, R.drawable.ic_sym_lock,
            ))
            addView(switchRow(
                getString(R.string.load_the_model_at_the),
                getString(R.string.saves_memory_after_the_phone),
                Prefs.LAZY_MODEL_LOAD, R.drawable.ic_sym_rocket_launch,
            ))
            val live = switchRow(
                getString(R.string.transcribe_while_you_speak),
                getString(R.string.each_part_is_transcribed_after),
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
        val row = settingsRow(getString(preset.title), getString(preset.subtitle), radio) { pick(preset) }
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
            .setTitle(getString(R.string.use_question, getString(preset.title)))
            .setMessage(getString(R.string.this_replaces_the_settings_below))
            .setPositiveButton(getString(R.string.replace)) { _, _ -> use() }
            .setNegativeButton(getString(R.string.cancel), null)
            .create())
    }

    private fun shownThreads(): Int = CpuClusters.shownThreads(prefs()[Prefs.NUM_THREADS], cores, clusterSize)

    private fun threadChoices(): List<Pair<Int, String>> =
        CpuClusters.threadChoices(cores, clusterSize, prefs().threadChoiceDefault(cores)).map { (n, label) -> n to text(label) }

    private fun pickThreads() {
        val choices = threadChoices()
        val shown = shownThreads()
        chooseOne(getString(R.string.cpu_threads), choices.map { it.second }, choices.indexOfFirst { it.first == shown }) { index ->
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
        capNote.text = getString(R.string.cluster_thread_cap, resources.getQuantityString(R.plurals.cores, usable, usable),
            resources.getQuantityString(R.plurals.threads, shown, shown), saved)
        capNote.visibility = View.VISIBLE
    }

    private companion object {
        /** Material's opacity for disabled content. */
        const val DISABLED_ALPHA = 0.38f
    }
}
