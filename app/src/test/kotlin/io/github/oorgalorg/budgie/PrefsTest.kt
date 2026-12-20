package io.github.oorgalorg.budgie

import io.github.oorgalorg.budgie.Prefs.idleReleaseMinutes
import io.github.oorgalorg.budgie.Prefs.keepScreenOn
import io.github.oorgalorg.budgie.Prefs.lazyModelLoad
import io.github.oorgalorg.budgie.Prefs.liveTranscription
import io.github.oorgalorg.budgie.Prefs.maxRecordingMinutes
import io.github.oorgalorg.budgie.Prefs.releaseOnScreenOff
import io.github.oorgalorg.budgie.Prefs.seedInstallThreads
import io.github.oorgalorg.budgie.Prefs.threadChoiceDefault
import org.junit.Assert.*
import org.junit.Test

class PrefsTest {
    @Test fun `old on-off switch maps to the new cleanup modes`() {
        with(Prefs) {
            assertEquals(Prefs.CLEANUP_ALWAYS, FakePrefs("use_post_processing" to true).cleanupMode())
            assertEquals(Prefs.CLEANUP_HOLD, FakePrefs("use_post_processing" to false).cleanupMode())
            assertEquals(Prefs.CLEANUP_HOLD, FakePrefs().cleanupMode())
            assertEquals(Prefs.CLEANUP_NEVER, FakePrefs(Prefs.CLEANUP_MODE to "never", "use_post_processing" to true).cleanupMode())
        }
    }

    @Test fun `limit defaults to 10 minutes and 0 turns it off`() {
        assertEquals(10, FakePrefs().maxRecordingMinutes())
        assertEquals(600_000L, recordingLimitMs(10))
        assertEquals(null, recordingLimitMs(0))
        assertTrue(10 in Prefs.MAX_RECORDING_CHOICES && 0 in Prefs.MAX_RECORDING_CHOICES)
    }

    @Test fun `model release prefs keep the new defaults`() {
        val empty = FakePrefs()
        assertEquals(5, empty.idleReleaseMinutes())
        assertFalse(empty.releaseOnScreenOff())
        assertTrue(empty.lazyModelLoad())
        assertTrue(empty.liveTranscription())

        assertTrue(FakePrefs(Prefs.RELEASE_ON_SCREEN_OFF to true).releaseOnScreenOff())
        assertFalse(FakePrefs(Prefs.LAZY_MODEL_LOAD to false).lazyModelLoad())
        assertFalse(FakePrefs(Prefs.LIVE_TRANSCRIPTION to false).liveTranscription())
        assertEquals(0, FakePrefs(Prefs.IDLE_RELEASE_MINUTES to 0).idleReleaseMinutes())
    }

    @Test fun `keep screen on is the default`() {
        assertTrue(FakePrefs().keepScreenOn())
        assertFalse(FakePrefs(Prefs.KEEP_SCREEN_ON to false).keepScreenOn())
    }

    @Test fun `thread default label follows the install fallback`() {
        assertEquals(LocalTranscriber.DEFAULT_THREADS.coerceIn(1, 6), FakePrefs().threadChoiceDefault(6))
        assertEquals(
            LocalTranscriber.defaultThreadsForInstall(6),
            FakePrefs(Prefs.INSTALL_THREAD_DEFAULT to true).threadChoiceDefault(6),
        )
        assertEquals(3, LocalTranscriber.defaultThreadsForInstall(6))
    }

    @Test fun `a fresh install stores its thread default and counts the rename notice as handled`() {
        val prefs = FakePrefs()
        prefs.seedInstallThreads(cores = 6)
        assertEquals(
            mapOf(Prefs.NUM_THREADS to 3, Prefs.INSTALL_THREAD_DEFAULT to true, Prefs.RENAME_NOTICE_DONE to true),
            prefs.all,
        )
        assertEquals(3, prefs.threadChoiceDefault(6))
    }

    @Test fun `an install that already has prefs is not seeded`() {
        val prefs = FakePrefs(Prefs.SETUP_DONE to true)
        prefs.seedInstallThreads(cores = 6)
        assertEquals(mapOf<String, Any>(Prefs.SETUP_DONE to true), prefs.all)
        // Seeding is not repeated at the next start either, when the prefs hold only what it wrote.
        val seeded = FakePrefs().apply { seedInstallThreads(cores = 6) }
        seeded.seedInstallThreads(cores = 16)
        assertEquals(3, seeded.getInt(Prefs.NUM_THREADS, 0))
    }
}
