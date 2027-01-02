package io.github.oorgalorg.budgie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HoldFeathersTest {
    private val steps = 0..HoldFeathers.LAST

    @Test
    fun `no feather is out at the start and all are out when the hold fires`() {
        for (step in steps) {
            assertEquals("$step", 0f, HoldFeathers.fill(step, 0f), 0f)
            assertEquals("$step", 1f, HoldFeathers.fill(step, 1f), 0f)
        }
    }

    @Test
    fun `halfway, the bottom is out and the top is not`() {
        assertEquals(1f, HoldFeathers.fill(0, 0.5f), 0f)
        assertEquals(0f, HoldFeathers.fill(HoldFeathers.LAST, 0.5f), 0f)
    }

    @Test
    fun `a feather stays inside a finite fill`() {
        for (step in steps) for (i in 0..1000) {
            val fill = HoldFeathers.fill(step, i / 1000f)
            assertTrue("$step $i: $fill", fill.isFinite() && fill >= 0f)
        }
    }
}
