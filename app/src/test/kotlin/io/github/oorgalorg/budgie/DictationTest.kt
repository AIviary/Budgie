package io.github.oorgalorg.budgie

import android.content.ComponentCallbacks2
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

    @Test fun `native work and a busy overlay follow the state`() {
        assertTrue(Dictation.Recording(1).holdsNative)
        assertTrue(Dictation.Transcribing(1).holdsNative)
        assertTrue(Dictation.Inserting(1).holdsNative)
        assertFalse(Dictation.Retry(audio).holdsNative)
        assertTrue(Dictation.Retry(audio).overlayBusy)
        assertFalse(Dictation.Idle.overlayBusy)
    }

    @Test fun `warning comes 30 seconds before the limit`() {
        assertEquals(600_000L - RECORDING_WARNING_MS, recordingWarningMs(600_000L))
        assertEquals(120_000L - RECORDING_WARNING_MS, recordingWarningMs(120_000L))
        assertNull(recordingWarningMs(60_000L))
    }

    @Suppress("DEPRECATION")
    @Test fun `shouldTrimModels ignores UI hidden and trims on real pressure`() {
        assertFalse(shouldTrimModels(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN))
        assertFalse(shouldTrimModels(ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE))
        assertTrue(shouldTrimModels(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW))
        assertTrue(shouldTrimModels(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL))
        assertTrue(shouldTrimModels(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND))
        assertTrue(shouldTrimModels(ComponentCallbacks2.TRIM_MEMORY_COMPLETE))
    }

    @Suppress("DEPRECATION")
    @Test fun `only an audio retry above the floor is dropped, and only at the severe levels`() {
        val floor = Dictation.OUT_OF_MEMORY_FLOOR_BYTES
        assertFalse(Dictation.Retry(RetryPayload.Audio(ByteArray(2))).dropsWhenOutOfMemory)
        assertFalse(Dictation.Retry(RetryPayload.Audio(ByteArray(floor))).dropsWhenOutOfMemory)
        assertTrue(Dictation.Retry(RetryPayload.Audio(ByteArray(floor + 2))).dropsWhenOutOfMemory)
        assertFalse(Dictation.Retry(RetryPayload.Text("kept")).dropsWhenOutOfMemory)
        assertFalse(Dictation.Idle.dropsWhenOutOfMemory)
        assertFalse(Dictation.Recording(1).dropsWhenOutOfMemory)
        assertFalse(Dictation.Transcribing(1, RetryPayload.Audio(ByteArray(floor + 2))).dropsWhenOutOfMemory)

        assertTrue(isSevereTrim(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL))
        assertTrue(isSevereTrim(ComponentCallbacks2.TRIM_MEMORY_COMPLETE))
        assertFalse(isSevereTrim(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW))
        assertFalse(isSevereTrim(ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE))
        assertFalse(isSevereTrim(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN))
        assertFalse(isSevereTrim(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND))
        assertFalse(isSevereTrim(ComponentCallbacks2.TRIM_MEMORY_MODERATE))
    }
}
