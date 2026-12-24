package io.github.oorgalorg.budgie

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DictationPathsTest {
    @Test fun `the owner stays while a path is attached`() {
        assertFalse(ownerShouldStayAlive(emptySet()))
        assertTrue(ownerShouldStayAlive(setOf(DictationPath.FLOATING_BUTTON)))
        assertTrue(ownerShouldStayAlive(setOf(DictationPath.KEYBOARD_VOICE_TYPING)))
        assertTrue(ownerShouldStayAlive(setOf(DictationPath.FLOATING_BUTTON, DictationPath.KEYBOARD_VOICE_TYPING)))
    }

    @Test fun `stopping one path keeps the model while the other stays`() {
        assertFalse(shouldUnloadOnDetach(setOf(DictationPath.KEYBOARD_VOICE_TYPING)))
        assertFalse(shouldUnloadOnDetach(setOf(DictationPath.FLOATING_BUTTON)))
        assertTrue(shouldUnloadOnDetach(emptySet()))
        assertTrue(modelNeededByPaths(setOf(DictationPath.KEYBOARD_VOICE_TYPING)))
        assertFalse(modelNeededByPaths(emptySet()))
    }

    @Test fun `folder sync follows either path and stops only when both are off`() {
        assertTrue(folderSyncShouldRun(true, floatingButtonOn = true, keyboardVoiceTypingOn = false))
        assertTrue(folderSyncShouldRun(true, floatingButtonOn = false, keyboardVoiceTypingOn = true))
        assertTrue(folderSyncShouldRun(true, floatingButtonOn = true, keyboardVoiceTypingOn = true))
        assertFalse(folderSyncShouldRun(true, floatingButtonOn = false, keyboardVoiceTypingOn = false))
        assertFalse(folderSyncShouldRun(false, floatingButtonOn = true, keyboardVoiceTypingOn = true))
    }

    @Test fun `until the voice input method is registered, keyboard voice typing is off`() {
        assertFalse(KEYBOARD_VOICE_TYPING_REGISTERED)
        assertFalse(keyboardVoiceTypingOn(registered = false, bound = true))
        assertFalse(keyboardVoiceTypingOn(registered = false, bound = false))
        assertTrue(keyboardVoiceTypingOn(registered = true, bound = true))
        assertFalse(keyboardVoiceTypingOn(registered = true, bound = false))
        // Current sync: accessibility service only, because the hook reports keyboard off.
        assertTrue(folderSyncShouldRun(true, floatingButtonOn = true, keyboardVoiceTypingOn = keyboardVoiceTypingOn(bound = true)))
        assertFalse(folderSyncShouldRun(true, floatingButtonOn = false, keyboardVoiceTypingOn = keyboardVoiceTypingOn(bound = true)))
    }

    @Test fun `a finished download loads the model only while the owner is alive`() {
        assertTrue(downloadShouldLoadModel(ownerAlive = true, selectedArchive = true))
        assertFalse(downloadShouldLoadModel(ownerAlive = false, selectedArchive = true))
        assertFalse(downloadShouldLoadModel(ownerAlive = true, selectedArchive = false))
    }
}
