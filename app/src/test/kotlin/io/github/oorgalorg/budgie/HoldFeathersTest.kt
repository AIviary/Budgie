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
    fun `a feather stays inside the ring's window`() {
        // 64 dp, less the 40 dp start, the 4 dp flick, the 2 dp stub and half the 5 dp stroke, over 13 dp.
        for (step in steps) for (i in 0..1000) {
            assertTrue(HoldFeathers.fill(step, i / 1000f) in 0f..1.19f)
        }
    }
}
