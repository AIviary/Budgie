package io.github.oorgalorg.budgie

import org.junit.Assert.assertEquals
import org.junit.Test

class HelpLinksTest {

    @Test
    fun `the report row opens the issues list`() {
        assertEquals("${HelpActivity.REPO_URL}/issues", HelpActivity.REPORT_URL)
    }
}
