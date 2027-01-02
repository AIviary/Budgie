package io.github.oorgalorg.budgie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyboardDictationTest {
    @Test fun `hold and always clean up a keyboard dictation, never does not`() {
        assertTrue(keyboardCleansUp(Prefs.CLEANUP_HOLD))
        assertTrue(keyboardCleansUp(Prefs.CLEANUP_ALWAYS))
        assertFalse(keyboardCleansUp(Prefs.CLEANUP_NEVER))
        // An unknown stored mode acts as Hold, same as the floating button.
        assertTrue(keyboardCleansUp("sometimes"))
    }

    @Test fun `the editor package name is the Hot Bar app when it is present`() {
        assertEquals("com.example.chat", keyboardEditorApp("com.example.chat"))
        assertEquals("com.example.chat", keyboardEditorApp("  com.example.chat  "))
        assertNull(keyboardEditorApp(null))
        assertNull(keyboardEditorApp(""))
        assertNull(keyboardEditorApp("   "))
    }

    @Test fun `a missing microphone or local model opens Budgie settings`() {
        assertTrue(keyboardNeedsSettings(micGranted = false, useLocal = true, hasLocalModel = true))
        assertTrue(keyboardNeedsSettings(micGranted = true, useLocal = true, hasLocalModel = false))
        assertFalse(keyboardNeedsSettings(micGranted = true, useLocal = true, hasLocalModel = true))
        // Cloud mode does not need a local model.
        assertFalse(keyboardNeedsSettings(micGranted = true, useLocal = false, hasLocalModel = false))
        assertTrue(keyboardNeedsSettings(micGranted = false, useLocal = false, hasLocalModel = false))
    }

    @Test fun `a finished insert returns to the previous keyboard, a retry stays`() {
        assertTrue(keyboardReturnsAfter(Dictation.Idle))
        assertFalse(keyboardReturnsAfter(Dictation.Retry(RetryPayload.Text("hello"))))
        assertFalse(keyboardReturnsAfter(Dictation.Recording(1)))
        assertFalse(keyboardReturnsAfter(Dictation.Transcribing(1)))
        assertFalse(keyboardReturnsAfter(Dictation.Inserting(1)))
    }

    @Test fun `no speech ends idle, so keyboard voice typing returns to the previous keyboard`() {
        assertTrue(keyboardReturnsAfter(DictationFlow.noSpeech().next))
        assertFalse(keyboardReturnsAfter(Dictation.Retry(RetryPayload.Audio(ByteArray(4)))))
    }

    @Test fun `a second start is blocked unless the dictation is idle`() {
        assertTrue(dictationCanStart(Dictation.Idle))
        assertFalse(dictationCanStart(Dictation.Recording(1)))
        assertFalse(dictationCanStart(Dictation.Transcribing(1)))
        assertFalse(dictationCanStart(Dictation.Inserting(1)))
        assertFalse(dictationCanStart(Dictation.Retry(RetryPayload.Text("hello"))))
    }

    @Test fun `the keyboard view takes the host only while idle`() {
        assertTrue(keyboardHostTakesOver(Dictation.Idle))
        assertFalse(keyboardHostTakesOver(Dictation.Recording(1)))
        assertFalse(keyboardHostTakesOver(Dictation.Transcribing(1)))
        assertFalse(keyboardHostTakesOver(Dictation.Inserting(1)))
        assertFalse(keyboardHostTakesOver(Dictation.Retry(RetryPayload.Text("hello"))))
    }

    @Test fun `only the path that started a dictation may control it`() {
        val recording = Dictation.Recording(1)
        val retry = Dictation.Retry(RetryPayload.Text("hello"))
        assertTrue(pathControlsDictation(null, DictationPath.KEYBOARD_VOICE_TYPING, Dictation.Idle))
        assertTrue(pathControlsDictation(DictationPath.KEYBOARD_VOICE_TYPING, DictationPath.KEYBOARD_VOICE_TYPING, recording))
        assertFalse(pathControlsDictation(DictationPath.FLOATING_BUTTON, DictationPath.KEYBOARD_VOICE_TYPING, recording))
        assertFalse(pathControlsDictation(DictationPath.KEYBOARD_VOICE_TYPING, DictationPath.FLOATING_BUTTON, retry))
        assertTrue(pathControlsDictation(DictationPath.FLOATING_BUTTON, DictationPath.FLOATING_BUTTON, retry))
    }

    @Test fun `an audio retry listens again, a text retry sends the kept text`() {
        assertTrue(keyboardRetryListens(RetryPayload.Audio(ByteArray(4))))
        assertFalse(keyboardRetryListens(RetryPayload.Text("hello")))
    }

    @Test fun `the voice screen uses the floating-button style and tone names`() {
        val polishedOption = StyleOption(CleanupStyle.POLISHED.id, UiText(CleanupStyle.POLISHED.title), "", selected = true)
        val polished = PerchStyle.Cleanup(polishedOption)
        val withTone = PerchPick(polished, tone = Tone.FORMAL)
        assertEquals(Perch.label(withTone, null), keyboardPickLabel(withTone))
        assertEquals(
            listOf(polishedOption.title, UiText(Tone.FORMAL.label)).joined(" · "),
            keyboardPickLabel(withTone),
        )
        val everydayOption = StyleOption(CleanupStyle.EVERYDAY.id, UiText(CleanupStyle.EVERYDAY.title), "", selected = true)
        val everyday = PerchPick(PerchStyle.Cleanup(everydayOption))
        assertEquals(listOf(everydayOption.title).joined(" · "), keyboardPickLabel(everyday))
        assertNull(keyboardPickLabel(null))
    }

    @Test fun `the button is idle through a voice screen dictation and shows its own`() {
        val recording = Dictation.Recording(1)
        assertEquals(Dictation.Idle, buttonState(DictationPath.KEYBOARD_VOICE_TYPING, recording))
        assertEquals(recording, buttonState(DictationPath.FLOATING_BUTTON, recording))
        assertEquals(Dictation.Idle, buttonState(null, Dictation.Idle))
    }

    @Test fun `dismiss stops only a dictation this path started`() {
        assertEquals(PathStop.NONE, pathStop(owns = false, Dictation.Recording(1)))
        assertEquals(PathStop.NONE, pathStop(owns = true, Dictation.Idle))
        assertEquals(PathStop.ABORT, pathStop(owns = true, Dictation.Recording(1)))
        assertEquals(PathStop.STOP_WAITING, pathStop(owns = true, Dictation.Transcribing(1)))
        assertEquals(PathStop.DISCARD, pathStop(owns = true, Dictation.Retry(RetryPayload.Text("hello"))))
        assertEquals(PathStop.STOP_INSERT, pathStop(owns = true, Dictation.Inserting(1)))
    }

    @Test fun `a message until cleared keeps no timeout, a timed one takes Android's longer time`() {
        // Android returns the larger of the time given and the user's setting: -1 would end the message at once.
        val recommend = { ms: Int -> maxOf(ms, 10_000) }
        assertEquals(DictationHost.UNTIL_CLEARED, DictationHost.readingMs(DictationHost.UNTIL_CLEARED, recommend))
        assertEquals(10_000L, DictationHost.readingMs(1500L, recommend))
        assertEquals(1500L, DictationHost.readingMs(1500L) { it })
    }
}
