package io.github.oorgalorg.budgie

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class HelpLinksTest {

    @Test
    fun `the report row opens an issue template that exists`() {
        val name = HelpActivity.REPORT_URL.substringAfter("template=")
        assertTrue(name, File("../.github/ISSUE_TEMPLATE/$name").isFile)
    }
}
