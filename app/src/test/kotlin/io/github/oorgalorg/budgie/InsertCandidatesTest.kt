package io.github.oorgalorg.budgie

import org.junit.Assert.*
import org.junit.Test

class InsertCandidatesTest {
    @Test fun `insert reuses the node fetched in the same call`() {
        var walked = false
        val focused = "now"
        val targets = reuseFocusedField(focused) {
            walked = true
            listOf("other")
        }
        assertEquals(listOf("now"), targets)
        assertFalse(walked)
    }

    @Test fun `insert walks windows only when the same call found no field`() {
        var walked = false
        val targets = reuseFocusedField<String>(null) {
            walked = true
            listOf("found")
        }
        assertEquals(listOf("found"), targets)
        assertTrue(walked)
    }

    @Test fun `a missing focused node does not allow the keyboard commit`() {
        assertTrue(mayCommitViaInputMethod(true))
        assertFalse(mayCommitViaInputMethod(false))
    }
}
