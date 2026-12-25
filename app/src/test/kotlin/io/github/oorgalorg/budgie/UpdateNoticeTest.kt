package io.github.oorgalorg.budgie

import io.github.oorgalorg.budgie.Prefs.seedInstallThreads
import org.junit.Assert.*
import org.junit.Test

class UpdateNoticeTest {
    @Test fun `posts only after setup when the service is off and notifications are allowed`() {
        assertTrue(UpdateNotice.shouldNotify(true, false, false, true))
        assertTrue(UpdateNotice.shouldNotify(false, true, false, true))
        assertFalse(UpdateNotice.shouldNotify(false, false, false, true))
        assertFalse(UpdateNotice.shouldNotify(true, true, true, true))
        assertFalse(UpdateNotice.shouldNotify(true, true, false, false))
    }

    @Test fun `posts at most once`() {
        assertFalse(UpdateNotice.shouldNotify(true, true, false, true, alreadyHandled = true))
    }

    @Test fun `keyboard-only setup does not ask to turn the accessibility service back on`() {
        assertFalse(UpdateNotice.shouldNotify(true, false, false, true, floatingRequired = false))
        assertTrue(UpdateNotice.shouldNotify(true, false, false, true, floatingRequired = true))
    }

    @Test fun `a fresh install of this version never posts, an older install does`() {
        // What PackageReplacedReceiver reads at the first update after setup, with the service off.
        fun notifies(prefs: FakePrefs) = UpdateNotice.shouldNotify(
            setupDone = true, accessibilityConsent = true, serviceEnabled = false, notificationPermissionGranted = true,
            alreadyHandled = prefs.getBoolean(Prefs.RENAME_NOTICE_DONE.key, false),
        )
        assertFalse(notifies(FakePrefs().apply { seedInstallThreads(cores = 8) }))
        assertTrue(notifies(FakePrefs(Prefs.SETUP_DONE.key to true).apply { seedInstallThreads(cores = 8) }))
    }
}
