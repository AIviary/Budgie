package com.evilknivel.phonewhisper

import org.junit.Assert.*
import org.junit.Test

class DictationTest {
    private val audio = RetryPayload.Audio(byteArrayOf(1, 2))
    private val text = RetryPayload.Text("hello")

    @Test fun `idle starts a recording and nothing else`() {
        assertTrue(Dictation.Idle.canEnter(Dictation.Recording(1)))
        assertFalse(Dictation.Idle.canEnter(Dictation.Transcribing(1)))
        assertFalse(Dictation.Idle.canEnter(Dictation.Retry(audio)))
    }

    @Test fun `recording stops into transcribing or abort`() {
        val recording = Dictation.Recording(1)
        assertTrue(recording.canEnter(Dictation.Transcribing(1, audio)))
        assertTrue(recording.canEnter(Dictation.Idle))
        assertFalse(recording.canEnter(Dictation.Inserting(1)))
        assertFalse(recording.canEnter(Dictation.Retry(audio)))
    }

    @Test fun `transcribing can polish, insert, retry or finish`() {
        val transcribing = Dictation.Transcribing(1, audio)
        assertTrue(transcribing.canEnter(transcribing.copy(isPolishing = true)))
        assertTrue(transcribing.canEnter(Dictation.Inserting(1)))
        assertTrue(transcribing.canEnter(Dictation.Retry(text)))
        assertTrue(transcribing.canEnter(Dictation.Idle))
        assertFalse(transcribing.canEnter(Dictation.Recording(2)))
    }

    @Test fun `inserting only finishes, and a hold cannot retry it`() {
        val inserting = Dictation.Inserting(1)
        assertTrue(inserting.canEnter(Dictation.Idle))
        assertFalse(inserting.canEnter(Dictation.Retry(text)))
        assertFalse(inserting.canEnter(Dictation.Transcribing(1, text)))
    }

    @Test fun `retry starts the kept step or discards it`() {
        val retry = Dictation.Retry(audio)
        assertTrue(retry.canEnter(Dictation.Transcribing(2, audio)))
        assertTrue(retry.canEnter(Dictation.Idle))
        assertFalse(retry.canEnter(Dictation.Recording(2)))
    }

    @Test fun `a later payload stays when polishing is applied`() {
        val started = Dictation.Transcribing(1, text)
        val polishing = Dictation.Transcribing(1, isPolishing = true)
        assertEquals(started.copy(isPolishing = true), keepPayload(started, polishing))
        assertEquals(polishing, keepPayload(Dictation.Recording(1), polishing))
    }

    @Test fun `destroy can force idle from any state`() {
        assertTrue(Dictation.Inserting(1).canEnter(Dictation.Idle, force = true))
        assertTrue(Dictation.Recording(1).holdsNative)
        assertTrue(Dictation.Transcribing(1).holdsNative)
        assertTrue(Dictation.Inserting(1).holdsNative)
        assertFalse(Dictation.Retry(audio).holdsNative)
        assertTrue(Dictation.Retry(audio).overlayBusy)
        assertFalse(Dictation.Idle.overlayBusy)
    }
}
