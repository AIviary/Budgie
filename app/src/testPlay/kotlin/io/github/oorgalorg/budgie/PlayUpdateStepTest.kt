package io.github.oorgalorg.budgie

import com.google.android.play.core.install.model.InstallStatus
import com.google.android.play.core.install.model.UpdateAvailability
import org.junit.Assert.assertEquals
import org.junit.Test

class PlayUpdateStepTest {

    private val now = 10 * UpdateCheck.DAY_MS
    private val available = UpdateAvailability.UPDATE_AVAILABLE

    @Test
    fun `a downloaded update offers a restart`() {
        assertEquals(PlayUpdateStep.RESTART, playUpdateStep(available, true, InstallStatus.DOWNLOADED, now, now))
        assertEquals(PlayUpdateStep.RESTART, playUpdateStep(UpdateAvailability.UPDATE_NOT_AVAILABLE, false, InstallStatus.DOWNLOADED, null, now))
    }

    @Test
    fun `an available update is asked for at most once a day`() {
        assertEquals(PlayUpdateStep.ASK, playUpdateStep(available, true, InstallStatus.UNKNOWN, null, now))
        assertEquals(PlayUpdateStep.ASK, playUpdateStep(available, true, InstallStatus.CANCELED, now - UpdateCheck.DAY_MS, now))
        assertEquals(PlayUpdateStep.NONE, playUpdateStep(available, true, InstallStatus.UNKNOWN, now - 1, now))
    }

    @Test
    fun `nothing is asked while an update downloads, or without a flexible update`() {
        for (status in listOf(InstallStatus.PENDING, InstallStatus.DOWNLOADING, InstallStatus.INSTALLING)) {
            assertEquals(PlayUpdateStep.NONE, playUpdateStep(available, true, status, null, now))
        }
        assertEquals(PlayUpdateStep.NONE, playUpdateStep(available, false, InstallStatus.UNKNOWN, null, now))
        assertEquals(PlayUpdateStep.NONE, playUpdateStep(UpdateAvailability.UPDATE_NOT_AVAILABLE, true, InstallStatus.UNKNOWN, null, now))
    }
}
