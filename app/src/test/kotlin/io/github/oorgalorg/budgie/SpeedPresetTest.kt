package io.github.oorgalorg.budgie

import androidx.core.content.edit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpeedPresetTest {
    private val clusters = CpuClusters.group((0..7).map { CoreReading(it, capacity = if (it < 4) 200 else 1024) })

    @Test fun `a preset that was picked is the one that shows, on any phone`() {
        for (cores in listOf(1, 2, 4, 8)) for (layout in listOf(clusters, emptyList())) for (preset in SpeedPreset.entries) {
            val prefs = FakePrefs()
            preset.apply(prefs, cores, layout)
            assertEquals("$preset on $cores cores", preset, SpeedPreset.of(prefs, cores, layout))
        }
    }

    @Test fun `a fresh install is Balanced`() {
        for (cores in listOf(1, 4, 8)) {
            val fresh = FakePrefs(Prefs.NUM_THREADS.key to LocalTranscriber.defaultThreadsForInstall(cores))
            assertEquals(SpeedPreset.BALANCED, SpeedPreset.of(fresh, cores, clusters))
        }
    }

    @Test fun `any setting changed by hand makes it the user's own mix`() {
        val changes = listOf(
            Prefs.NUM_THREADS.key to 7, Prefs.CPU_CLUSTER.key to "1", Prefs.IDLE_RELEASE_MINUTES.key to 30,
            Prefs.RELEASE_ON_SCREEN_OFF.key to true, Prefs.LAZY_MODEL_LOAD.key to false, Prefs.LIVE_TRANSCRIPTION.key to false,
        )
        for ((key, value) in changes) {
            val prefs = FakePrefs()
            SpeedPreset.BALANCED.apply(prefs, 8, clusters)
            prefs.edit {
                when (value) {
                    is Int -> putInt(key, value)
                    is String -> putString(key, value)
                    is Boolean -> putBoolean(key, value)
                }
            }
            assertNull(key, SpeedPreset.of(prefs, 8, clusters))
        }
    }

    @Test fun `saving battery uses the little cores`() {
        val prefs = FakePrefs()
        SpeedPreset.SAVE_BATTERY.apply(prefs, 8, clusters)
        assertEquals("0", prefs[Prefs.CPU_CLUSTER])
    }
}
