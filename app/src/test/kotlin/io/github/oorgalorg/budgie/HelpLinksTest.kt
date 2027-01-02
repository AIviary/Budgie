package io.github.oorgalorg.budgie

import org.junit.Assert.assertEquals
import org.junit.Test

class HelpLinksTest {

    @Test
    fun `the report row opens the issues list`() {
        assertEquals("https://github.com/AIviary/Budgie", HelpActivity.REPO_URL)
        assertEquals("https://github.com/AIviary/Budgie/issues", HelpActivity.REPORT_URL)
        assertEquals("https://aiviary.github.io/Budgie/PRIVACY.html", HelpActivity.PRIVACY_URL)
    }
}
