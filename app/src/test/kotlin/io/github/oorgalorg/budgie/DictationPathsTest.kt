package io.github.oorgalorg.budgie

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DictationPathsTest {
    @Test fun `stopping one path keeps the model while the other stays`() {
        assertFalse(shouldUnloadOnDetach(setOf(DictationPath.KEYBOARD_VOICE_TYPING)))
        assertFalse(shouldUnloadOnDetach(setOf(DictationPath.FLOATING_BUTTON)))
        assertTrue(shouldUnloadOnDetach(emptySet()))
    }

    @Test fun `folder sync follows either path and stops only when both are off`() {
        assertTrue(folderSyncShouldRun(true, floatingButtonOn = true, keyboardVoiceTypingOn = false))
        assertTrue(folderSyncShouldRun(true, floatingButtonOn = false, keyboardVoiceTypingOn = true))
        assertTrue(folderSyncShouldRun(true, floatingButtonOn = true, keyboardVoiceTypingOn = true))
        assertFalse(folderSyncShouldRun(true, floatingButtonOn = false, keyboardVoiceTypingOn = false))
        assertFalse(folderSyncShouldRun(false, floatingButtonOn = true, keyboardVoiceTypingOn = true))
    }

    @Test fun `a finished download loads the model only while the owner is alive`() {
        assertTrue(downloadShouldLoadModel(ownerAlive = true, selectedArchive = true))
        assertFalse(downloadShouldLoadModel(ownerAlive = false, selectedArchive = true))
        assertFalse(downloadShouldLoadModel(ownerAlive = true, selectedArchive = false))
    }
}
