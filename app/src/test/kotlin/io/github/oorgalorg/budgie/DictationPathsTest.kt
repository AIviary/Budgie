package io.github.oorgalorg.budgie

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DictationPathsTest {
    @Test fun `stopping one path keeps the owner while the other stays`() {
        assertTrue(keepDictationOwner(setOf(DictationPath.KEYBOARD_VOICE_TYPING), hasLoadedNative = false, loading = false, holdsNative = false))
        assertTrue(keepDictationOwner(setOf(DictationPath.FLOATING_BUTTON), hasLoadedNative = false, loading = false, holdsNative = false))
    }

    @Test fun `the last detach keeps a loaded model, a load, or a dictation for idle release`() {
        val none = emptySet<DictationPath>()
        assertTrue(keepDictationOwner(none, hasLoadedNative = true, loading = false, holdsNative = false))
        assertTrue(keepDictationOwner(none, hasLoadedNative = false, loading = true, holdsNative = false))
        assertTrue(keepDictationOwner(none, hasLoadedNative = false, loading = false, holdsNative = true))
    }

    @Test fun `the last detach shuts the owner down when idle release has nothing to free`() {
        assertFalse(keepDictationOwner(emptySet(), hasLoadedNative = false, loading = false, holdsNative = false))
    }

    @Test fun `a finished download loads the model only while a path is attached`() {
        assertTrue(downloadShouldLoadModel(pathAttached = true, selectedArchive = true))
        assertFalse(downloadShouldLoadModel(pathAttached = false, selectedArchive = true))
        assertFalse(downloadShouldLoadModel(pathAttached = true, selectedArchive = false))
    }
}
