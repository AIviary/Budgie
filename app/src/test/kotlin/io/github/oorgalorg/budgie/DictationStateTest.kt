package io.github.oorgalorg.budgie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

// docs/specs/09-service-and-final-check.md, "The dictation state and sessions".
class DictationStateTest {

    /** A state in Transcribing of a fresh session, as the service gets there. */
    private fun transcribing(state: DictationState = DictationState()): Pair<DictationState, Long> {
        val id = state.advance()
        assertNotNull(state.enter(Dictation.Recording(id), id))
        assertNotNull(state.enter(Dictation.Transcribing(id), id))
        return state to id
    }

    @Test fun `a new state is idle, alive and has no active session`() {
        val state = DictationState()
        assertSame(Dictation.Idle, state.current)
        assertFalse(state.destroyed)
        assertFalse(state.isActive(1))
    }

    @Test fun `advance hands out 1, 2, 3 and only the newest is active`() {
        val state = DictationState()
        assertEquals(1L, state.advance())
        assertEquals(2L, state.advance())
        assertEquals(3L, state.advance())
        assertEquals(3L, state.activeSession)
        assertTrue(state.isActive(3))
        assertFalse(state.isActive(2))
        assertFalse(state.isActive(1))
        assertFalse(state.isActive(4))
    }

    @Test fun `setPending stores the payload for the active session's Transcribing`() {
        val (state, id) = transcribing()
        val text = RetryPayload.Text("hello")
        assertTrue(state.setPending(id, text))
        assertSame(text, (state.current as Dictation.Transcribing).payload)
        val audio = RetryPayload.Audio(byteArrayOf(1, 2))
        assertTrue(state.setPending(id, audio))
        assertSame(audio, (state.current as Dictation.Transcribing).payload)
    }

    @Test fun `setPending keeps the polishing flag`() {
        val (state, id) = transcribing()
        assertNotNull(state.enter(Dictation.Transcribing(id, isPolishing = true), id))
        val text = RetryPayload.Text("hello")
        assertTrue(state.setPending(id, text))
        assertEquals(Dictation.Transcribing(id, text, isPolishing = true), state.current)
    }

    @Test fun `setPending is refused for a stale session`() {
        val (state, id) = transcribing()
        val newer = state.advance()
        assertFalse(state.setPending(id, RetryPayload.Text("late")))
        assertNull((state.current as Dictation.Transcribing).payload)
        // The active session doesn't own this Transcribing either.
        assertFalse(state.setPending(newer, RetryPayload.Text("other")))
        assertNull((state.current as Dictation.Transcribing).payload)
    }

    @Test fun `setPending is refused in any state but Transcribing`() {
        val state = DictationState()
        val id = state.advance()
        assertFalse(state.setPending(id, RetryPayload.Text("idle")))
        assertSame(Dictation.Idle, state.current)
        state.enter(Dictation.Recording(id), id)
        assertFalse(state.setPending(id, RetryPayload.Text("recording")))
        assertEquals(Dictation.Recording(id), state.current)
        state.enter(Dictation.Transcribing(id), id)
        state.enter(Dictation.Inserting(id), id)
        assertFalse(state.setPending(id, RetryPayload.Text("inserting")))
        assertEquals(Dictation.Inserting(id), state.current)
    }

    @Test fun `setPending is refused after destroy`() {
        val (state, id) = transcribing()
        state.destroy()
        assertFalse(state.setPending(id, RetryPayload.Text("late")))
        assertSame(Dictation.Idle, state.current)
    }

    @Test fun `enter writes a legal transition and returns what it wrote`() {
        val state = DictationState()
        val id = state.advance()
        val recording = Dictation.Recording(id)
        assertEquals(recording, state.enter(recording, id))
        assertEquals(recording, state.current)
    }

    @Test fun `enter refuses a stale session and leaves the state as it was`() {
        val state = DictationState()
        val old = state.advance()
        state.advance()
        assertNull(state.enter(Dictation.Recording(old), old))
        assertSame(Dictation.Idle, state.current)
    }

    @Test fun `enter refuses an illegal transition and leaves the state as it was`() {
        val state = DictationState()
        val id = state.advance()
        assertNull(state.enter(Dictation.Transcribing(id), id))
        assertSame(Dictation.Idle, state.current)
        state.enter(Dictation.Recording(id), id)
        assertNull(state.enter(Dictation.Inserting(id), id))
        assertEquals(Dictation.Recording(id), state.current)
    }

    @Test fun `enter without a session writes a legal transition`() {
        val (state, id) = transcribing()
        val retry = Dictation.Retry(RetryPayload.Text("kept"))
        assertSame(retry, state.enter(retry, null))
        assertSame(retry, state.current)
        assertEquals(Dictation.Idle, state.enter(Dictation.Idle, null))
        // The dictation ended, and with it the session (deep review).
        assertFalse(state.isActive(id))
    }

    @Test fun `enter keeps a payload stored after next was built`() {
        val (state, id) = transcribing()
        // The service builds the polishing copy from what it read before a worker stored the text.
        val polishing = (state.current as Dictation.Transcribing).copy(isPolishing = true)
        val text = RetryPayload.Text("hello")
        assertTrue(state.setPending(id, text))
        val written = state.enter(polishing, id)
        assertEquals(Dictation.Transcribing(id, text, isPolishing = true), written)
        assertEquals(written, state.current)
    }

    @Test fun `leaving Transcribing forgets the call without cancelling it`() {
        val (state, id) = transcribing()
        val call = Http.CallHandle()
        assertTrue(state.attachCall(id, call))
        state.enter(Dictation.Inserting(id), id)
        assertFalse(call.cancelled)
        assertNull(state.destroy())
        assertFalse(call.cancelled)
    }

    @Test fun `a polishing copy keeps the call`() {
        val (state, id) = transcribing()
        val call = Http.CallHandle()
        assertTrue(state.attachCall(id, call))
        state.enter(Dictation.Transcribing(id, isPolishing = true), id)
        assertSame(call, state.abandonTranscribing()?.call)
    }

    @Test fun `a forgotten call is not handed to abandonTranscribing`() {
        val state = DictationState()
        val first = state.advance()
        state.enter(Dictation.Recording(first), first)
        state.enter(Dictation.Transcribing(first), first)
        assertTrue(state.attachCall(first, Http.CallHandle()))
        state.enter(Dictation.Retry(RetryPayload.Text("kept")), first)
        // The retry starts a new Transcribing without a network step yet.
        val second = state.advance()
        state.enter(Dictation.Transcribing(second, RetryPayload.Text("kept")), second)
        val abandoned = state.abandonTranscribing()
        assertNotNull(abandoned)
        assertNull(abandoned!!.call)
    }

    @Test fun `attachCall accepts the active session and refuses a stale one`() {
        val (state, id) = transcribing()
        val first = Http.CallHandle()
        assertTrue(state.attachCall(id, first))
        val stale = Http.CallHandle()
        state.advance()
        assertFalse(state.attachCall(id, stale))
        // The caller cancels a refused call; the state never takes it.
        assertFalse(stale.cancelled)
        assertTrue(state.destroy() !== stale)
    }

    @Test fun `a later step's call replaces the earlier one`() {
        val (state, id) = transcribing()
        state.attachCall(id, Http.CallHandle())
        val second = Http.CallHandle()
        assertTrue(state.attachCall(id, second))
        assertSame(second, state.abandonTranscribing()?.call)
    }

    @Test fun `abandonTranscribing is null outside Transcribing`() {
        val state = DictationState()
        assertNull(state.abandonTranscribing())
        val id = state.advance()
        state.enter(Dictation.Recording(id), id)
        assertNull(state.abandonTranscribing())
        state.enter(Dictation.Transcribing(id), id)
        state.enter(Dictation.Inserting(id), id)
        assertNull(state.abandonTranscribing())
        assertTrue(state.isActive(id))
        state.enter(Dictation.Idle, id)
        val next = state.advance()
        state.enter(Dictation.Recording(next), next)
        state.enter(Dictation.Transcribing(next), next)
        state.enter(Dictation.Retry(RetryPayload.Text("kept")), next)
        assertNull(state.abandonTranscribing())
        // Retry ended that session (deep review).
        assertFalse(state.isActive(next))
    }

    @Test fun `abandonTranscribing is null once destroyed`() {
        val (state, _) = transcribing()
        state.destroy()
        assertNull(state.abandonTranscribing())
    }

    @Test fun `abandonTranscribing takes the payload and the call and advances the session`() {
        val (state, id) = transcribing()
        val text = RetryPayload.Text("hello")
        val call = Http.CallHandle()
        assertTrue(state.setPending(id, text))
        assertTrue(state.attachCall(id, call))
        val abandoned = state.abandonTranscribing()
        assertEquals(Abandoned(text, call), abandoned)
        assertSame(text, abandoned!!.payload)
        // It doesn't cancel: the caller does, after the lock.
        assertFalse(call.cancelled)
        assertFalse(state.isActive(id))
        assertEquals(id + 1, state.activeSession)
        assertFalse(state.setPending(id, RetryPayload.Text("late")))
        assertFalse(state.attachCall(id, Http.CallHandle()))
        // The state itself is left for the service's enter.
        assertEquals(Dictation.Transcribing(id, text), state.current)
        assertEquals(Dictation.Retry(text), state.enter(Dictation.Retry(text), null))
    }

    @Test fun `abandonTranscribing without a payload or call`() {
        val (state, id) = transcribing()
        assertEquals(Abandoned(null, null), state.abandonTranscribing())
        assertFalse(state.isActive(id))
    }

    @Test fun `destroy goes idle, returns the call and refuses everything after (the review's 8_7 fix)`() {
        val (state, id) = transcribing()
        val call = Http.CallHandle()
        state.attachCall(id, call)
        assertSame(call, state.destroy())
        assertFalse(call.cancelled)
        assertSame(Dictation.Idle, state.current)
        assertTrue(state.destroyed)
        for (any in 0L..id + 2) assertFalse("session $any", state.isActive(any))
        val next = state.advance()
        assertFalse(state.isActive(next))
        assertNull(state.enter(Dictation.Recording(next), next))
        assertNull(state.enter(Dictation.Recording(next), null))
        assertSame(Dictation.Idle, state.current)
        assertFalse(state.setPending(next, RetryPayload.Text("late")))
        assertFalse(state.attachCall(next, Http.CallHandle()))
        assertNull(state.abandonTranscribing())
    }

    @Test fun `destroy without a call returns null`() {
        val state = DictationState()
        assertNull(state.destroy())
        assertTrue(state.destroyed)
    }

    @Test fun `destroy from Recording writes Idle`() {
        val state = DictationState()
        val id = state.advance()
        state.enter(Dictation.Recording(id), id)
        state.destroy()
        assertSame(Dictation.Idle, state.current)
    }

    @Test fun `destroy from Inserting and Retry writes Idle`() {
        val (inserting, id) = transcribing()
        inserting.enter(Dictation.Inserting(id), id)
        inserting.destroy()
        assertSame(Dictation.Idle, inserting.current)
        val (retrying, _) = transcribing()
        retrying.enter(Dictation.Retry(RetryPayload.Text("kept")), null)
        retrying.destroy()
        assertSame(Dictation.Idle, retrying.current)
    }

    @Test fun `a payload stored before the stop is always the one abandoned, and none lands after it`() {
        repeat(400) { round ->
            val (state, id) = transcribing()
            val start = CountDownLatch(1)
            val lastStored = AtomicReference<RetryPayload?>(null)
            val storedAfterRefusal = AtomicReference<String?>(null)
            val writer = thread(name = "writer-$round") {
                start.await()
                var refused = false
                for (i in 0 until 200) {
                    val payload = RetryPayload.Text("t$i")
                    val stored = state.setPending(id, payload)
                    if (stored) {
                        if (refused) storedAfterRefusal.set("t$i")
                        lastStored.set(payload)
                    } else {
                        refused = true
                    }
                }
            }
            val abandoned = AtomicReference<Abandoned?>(null)
            val stopper = thread(name = "stopper-$round") {
                start.await()
                // Let the writer get going in most rounds.
                if (round % 2 == 0) Thread.yield()
                abandoned.set(state.abandonTranscribing())
            }
            start.countDown()
            writer.join()
            stopper.join()
            val taken = abandoned.get()
            assertNotNull("round $round", taken)
            assertNull("round $round: stored after a refusal", storedAfterRefusal.get())
            assertSame("round $round", lastStored.get(), taken!!.payload)
            assertSame("round $round: nothing written after the stop", taken.payload, (state.current as Dictation.Transcribing).payload)
        }
    }

    // --- Review round 1 ---

    @Test fun `Inserting is never entered twice`() {
        val (state, id) = transcribing()
        assertEquals(Dictation.Inserting(id), state.enter(Dictation.Inserting(id), id))
        assertNull(state.enter(Dictation.Inserting(id), id))
        assertNull(state.enter(Dictation.Inserting(id), null))
        assertEquals(Dictation.Inserting(id), state.current)
    }

    @Test fun `a second ending of a session leaves its Retry and payload alone`() {
        val (state, id) = transcribing()
        val kept = Dictation.Retry(RetryPayload.Audio(byteArrayOf(1)))
        assertSame(kept, state.enter(kept, id))
        // A late finish or fail of the same session.
        assertNull(state.enter(Dictation.Idle, id))
        assertNull(state.enter(Dictation.Retry(RetryPayload.Text("other")), id))
        assertSame(kept, state.current)
        // A new session moves on: a discard, or a retry.
        val discard = state.advance()
        assertEquals(Dictation.Idle, state.enter(Dictation.Idle, discard))
    }

    @Test fun `a session that ended in Idle can't write again, a new one can`() {
        val (state, id) = transcribing()
        state.enter(Dictation.Inserting(id), id)
        assertEquals(Dictation.Idle, state.enter(Dictation.Idle, id))
        assertNull(state.enter(Dictation.Idle, id))
        assertNull(state.enter(Dictation.Recording(id), id))
        val next = state.advance()
        assertEquals(Dictation.Recording(next), state.enter(Dictation.Recording(next), next))
    }

    @Test fun `isActive is the active ID itself, 0 before the first advance`() {
        val state = DictationState()
        assertTrue(state.isActive(0))
        assertFalse(state.isActive(1))
        state.advance()
        assertFalse(state.isActive(0))
    }

    // --- Deep review ---

    @Test fun `ending in Idle or Retry ends the session, so its late callbacks change nothing`() {
        for (ending in listOf(Dictation.Idle, Dictation.Retry(RetryPayload.Audio(byteArrayOf(1))))) {
            val (state, id) = transcribing()
            assertEquals(ending, state.enter(ending, id))
            assertFalse(state.isActive(id))
            // A late transcript can't store its text, a late step can't keep a call.
            assertFalse(state.setPending(id, RetryPayload.Text("late")))
            assertFalse(state.attachCall(id, Http.CallHandle()))
            assertEquals(ending, state.current)
        }
    }

    @Test fun `a retry still reads the payload kept by the ended session`() {
        val (state, id) = transcribing()
        val audio = RetryPayload.Audio(byteArrayOf(7))
        state.enter(Dictation.Retry(audio), id)
        val kept = (state.current as Dictation.Retry).payload
        assertSame(audio, kept)
        val retry = state.advance()
        assertEquals(Dictation.Transcribing(retry, kept), state.enter(Dictation.Transcribing(retry, kept), retry))
    }
}
