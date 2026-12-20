package io.github.oorgalorg.budgie

import org.junit.Assert.*
import org.junit.Test

class BudgieViewTest {
    @Test fun `nextFrameDelayMs returns 0 during motion and sleeps during rest`() {
        val frames = floatArrayOf(0f, 0f, 0.5f, -8f, 0.7f, 0f, 1f, 0f)
        assertEquals(0L, BudgieView.nextFrameDelayMs(0L, 1000L, frames))
        assertEquals(0L, BudgieView.nextFrameDelayMs(250L, 1000L, frames))
        assertEquals(300L, BudgieView.nextFrameDelayMs(700L, 1000L, frames))
        assertEquals(100L, BudgieView.nextFrameDelayMs(1900L, 1000L, frames))
    }
}
