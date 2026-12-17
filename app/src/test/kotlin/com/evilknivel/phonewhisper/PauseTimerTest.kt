package com.evilknivel.phonewhisper

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PauseTimerTest {
    @Test
    fun `stops after the pause`() {
        val timer = PauseTimer(1000)
        assertFalse(timer.update(speech = false, samples = 600))
        assertTrue(timer.update(speech = false, samples = 400))
    }

    @Test
    fun `speech starts the pause over`() {
        val timer = PauseTimer(1000)
        assertFalse(timer.update(speech = false, samples = 900))
        assertFalse(timer.update(speech = true, samples = 500))
        assertFalse(timer.update(speech = false, samples = 900))
        assertTrue(timer.update(speech = false, samples = 100))
    }

    @Test
    fun `zero means tap only`() {
        val timer = PauseTimer(0)
        repeat(100) { assertFalse(timer.update(speech = false, samples = 16000)) }
    }
}
