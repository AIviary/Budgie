package io.github.oorgalorg.budgie

import android.content.SharedPreferences
import androidx.annotation.StringRes
import androidx.core.content.edit

/**
 * "Battery and speed": each preset is one value for every setting on that screen. Settings that
 * match no preset are the user's own mix. A preset writes them all in one edit, so the service
 * reloads the model at most once.
 */
internal enum class SpeedPreset(
    @StringRes val title: Int, @StringRes val subtitle: Int,
    private val idleMinutes: Int, private val freeOnScreenOff: Boolean, private val lazyLoad: Boolean,
    private val role: CpuRole?,
) {
    // shortcut: values not measured on phones, adjust them once battery and speed were compared there.
    SAVE_BATTERY(R.string.save_battery, R.string.slower_and_frees_memory_quickly, 2, true, true, CpuRole.LITTLE),
    BALANCED(R.string.balanced, R.string.ready_soon_after_a_pause, 5, false, true, null),
    ALWAYS_READY(R.string.always_ready, R.string.keeps_the_model_in_memory, 0, false, false, null);

    private fun threads(cores: Int): Int = when (this) {
        SAVE_BATTERY -> 2
        BALANCED -> LocalTranscriber.defaultThreadsForInstall(cores)
        ALWAYS_READY -> 4
    }.coerceAtMost(cores.coerceAtLeast(1))

    fun apply(prefs: SharedPreferences, cores: Int, clusters: List<CpuCluster>) = prefs.edit {
        put(Prefs.NUM_THREADS, threads(cores))
        put(Prefs.CPU_CLUSTER, CpuClusters.choiceFor(role, clusters))
        put(Prefs.IDLE_RELEASE_MINUTES, idleMinutes)
        put(Prefs.RELEASE_ON_SCREEN_OFF, freeOnScreenOff)
        put(Prefs.LAZY_MODEL_LOAD, lazyLoad)
        put(Prefs.LIVE_TRANSCRIPTION, true)
    }

    private fun matches(prefs: SharedPreferences, cores: Int, clusters: List<CpuCluster>): Boolean {
        // A cluster this phone doesn't have runs as Automatic.
        val cluster = CpuClusters.selectedCluster(prefs[Prefs.CPU_CLUSTER], clusters)?.index?.toString() ?: CpuClusters.AUTO
        return CpuClusters.cappedThreads(prefs[Prefs.NUM_THREADS], cores, null) == threads(cores) &&
            cluster == CpuClusters.choiceFor(role, clusters) &&
            prefs[Prefs.IDLE_RELEASE_MINUTES] == idleMinutes &&
            prefs[Prefs.RELEASE_ON_SCREEN_OFF] == freeOnScreenOff &&
            prefs[Prefs.LAZY_MODEL_LOAD] == lazyLoad &&
            prefs[Prefs.LIVE_TRANSCRIPTION]
    }

    companion object {
        val OWN_MIX: Int = R.string.my_mix

        /** The preset the settings match, or null for the user's own mix. */
        fun of(prefs: SharedPreferences, cores: Int, clusters: List<CpuCluster>): SpeedPreset? =
            entries.firstOrNull { it.matches(prefs, cores, clusters) }
    }
}
