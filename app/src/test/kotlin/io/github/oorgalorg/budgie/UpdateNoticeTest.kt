package io.github.oorgalorg.budgie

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
}
