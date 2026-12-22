package io.github.oorgalorg.budgie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** When a denied microphone request leads to app info (docs/specs/07-main-screen-and-setup.md, §6.8). */
class MicPermissionTest {

    private val fresh = MicMemory()
    private val unclear = MicMemory(unclear = true)
    private val blocked = MicMemory(blocked = true)
    private val reset = MicOutcome(MicMemory(), openAppInfo = false, message = null)

    private val blockedNote = "Microphone blocked. Tap again to allow it in app info."
    private val unclearNote = "Microphone not allowed. Tap again if no prompt appeared."
    private val appInfoNote = "Allow the microphone under Permissions"

    // --- The answer ---

    @Test
    fun `granted wins whatever the rationale says`() {
        for (before in listOf(true, false)) for (after in listOf(true, false)) {
            assertEquals(MicAnswer.GRANTED, micAnswer(granted = true, rationaleBefore = before, rationaleAfter = after))
        }
    }

    @Test
    fun `a rationale now means denied once`() {
        assertEquals(MicAnswer.DENIED, micAnswer(granted = false, rationaleBefore = false, rationaleAfter = true))
        assertEquals(MicAnswer.DENIED, micAnswer(granted = false, rationaleBefore = true, rationaleAfter = true))
    }

    @Test
    fun `a rationale that went away means blocked`() {
        assertEquals(MicAnswer.BLOCKED, micAnswer(granted = false, rationaleBefore = true, rationaleAfter = false))
    }

    @Test
    fun `no rationale before or after is unclear`() {
        assertEquals(MicAnswer.UNCLEAR, micAnswer(granted = false, rationaleBefore = false, rationaleAfter = false))
    }

    // --- A tap on the row ---

    @Test
    fun `a tap with the permission does nothing`() {
        for (memory in listOf(fresh, unclear, blocked)) assertEquals(MicTap.NOTHING, micTap(granted = true, memory = memory))
    }

    @Test
    fun `a tap on a blocked permission opens app info`() {
        assertEquals(MicTap.OPEN_APP_INFO, micTap(granted = false, memory = blocked))
        assertEquals(MicTap.OPEN_APP_INFO, micTap(granted = false, memory = MicMemory(blocked = true, unclear = true)))
    }

    @Test
    fun `any other tap asks`() {
        assertEquals(MicTap.REQUEST, micTap(granted = false, memory = fresh))
        assertEquals(MicTap.REQUEST, micTap(granted = false, memory = unclear))
    }

    // --- A result ---

    @Test
    fun `granted and denied reset the memory without a message`() {
        for (fromTap in listOf(true, false)) for (memory in listOf(fresh, unclear, blocked)) {
            assertEquals(reset, micResult(MicAnswer.GRANTED, memory, fromTap))
            assertEquals(reset, micResult(MicAnswer.DENIED, memory, fromTap))
        }
    }

    @Test
    fun `blocked from a tap is remembered and explained, without opening app info yet`() {
        assertEquals(MicOutcome(blocked, openAppInfo = false, message = blockedNote), micResult(MicAnswer.BLOCKED, fresh, fromTap = true))
        assertEquals(MicOutcome(blocked, openAppInfo = false, message = blockedNote), micResult(MicAnswer.BLOCKED, unclear, fromTap = true))
    }

    @Test
    fun `blocked from the launch request is remembered quietly`() {
        assertEquals(MicOutcome(blocked, openAppInfo = false, message = null), micResult(MicAnswer.BLOCKED, fresh, fromTap = false))
        assertEquals(MicOutcome(blocked, openAppInfo = false, message = null), micResult(MicAnswer.BLOCKED, unclear, fromTap = false))
    }

    @Test
    fun `a first unclear answer from a tap is noted, not acted on`() {
        assertEquals(MicOutcome(unclear, openAppInfo = false, message = unclearNote), micResult(MicAnswer.UNCLEAR, fresh, fromTap = true))
    }

    @Test
    fun `a second unclear answer from a tap opens app info`() {
        assertEquals(MicOutcome(blocked, openAppInfo = true, message = appInfoNote), micResult(MicAnswer.UNCLEAR, unclear, fromTap = true))
    }

    @Test
    fun `an unclear answer to the launch request changes nothing`() {
        assertEquals(MicOutcome(fresh, openAppInfo = false, message = null), micResult(MicAnswer.UNCLEAR, fresh, fromTap = false))
        assertEquals(MicOutcome(unclear, openAppInfo = false, message = null), micResult(MicAnswer.UNCLEAR, unclear, fromTap = false))
    }

    // --- Sequences, as the screen runs them ---

    /** A tap on the row, then the answer Android gives; returns the memory after it and whether app info opened. */
    private fun tap(memory: MicMemory, answer: MicAnswer): Pair<MicMemory, Boolean> =
        when (micTap(granted = false, memory = memory)) {
            MicTap.OPEN_APP_INFO -> memory to true
            MicTap.REQUEST -> micResult(answer, memory, fromTap = true).let { it.memory to it.openAppInfo }
            MicTap.NOTHING -> memory to false
        }

    @Test
    fun `one dismissal never opens app info`() {
        val (memory, opened) = tap(fresh, MicAnswer.UNCLEAR)
        assertFalse(opened)
        assertEquals(unclear, memory)
    }

    @Test
    fun `a dismissal followed by a grant starts over`() {
        val (afterDismissal, _) = tap(fresh, MicAnswer.UNCLEAR)
        val (afterGrant, opened) = tap(afterDismissal, MicAnswer.GRANTED)
        assertFalse(opened)
        assertEquals(fresh, afterGrant)
        // The next dismissal is a first one again.
        assertEquals(unclear, tap(afterGrant, MicAnswer.UNCLEAR).first)
    }

    @Test
    fun `denied twice, the second tap explains and the third opens app info`() {
        val (once, openedOnce) = tap(fresh, MicAnswer.DENIED)
        assertFalse(openedOnce)
        val (twice, openedTwice) = tap(once, MicAnswer.BLOCKED)
        assertFalse(openedTwice)
        assertEquals(MicTap.OPEN_APP_INFO, micTap(granted = false, memory = twice))
    }

    @Test
    fun `blocked from before opens app info on the second tap`() {
        val (first, openedFirst) = tap(fresh, MicAnswer.UNCLEAR)
        assertFalse(openedFirst)
        assertEquals(true to true, tap(first, MicAnswer.UNCLEAR).let { (memory, opened) -> memory.blocked to opened })
    }

    @Test
    fun `the launch request never opens app info`() {
        for (answer in MicAnswer.entries) for (memory in listOf(fresh, unclear, blocked)) {
            val outcome = micResult(answer, memory, fromTap = false)
            assertFalse("$answer $memory", outcome.openAppInfo)
            assertEquals("$answer $memory", null, outcome.message)
        }
    }
}
