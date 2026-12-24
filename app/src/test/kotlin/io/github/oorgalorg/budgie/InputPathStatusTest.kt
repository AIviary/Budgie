package io.github.oorgalorg.budgie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Status lines for the two input paths, and the enabled-IME setting parser. */
class InputPathStatusTest {

    @Test
    fun `on and off lines use the user-facing names`() {
        val bothOn = inputPathStatus(floatingButtonOn = true, keyboardVoiceTypingOn = true)
        assertEquals("Floating button is on", bothOn.floatingButton)
        assertEquals("Keyboard voice typing is on", bothOn.keyboardVoiceTyping)
        assertEquals(KEYBOARD_VOICE_TYPING_WARNING, bothOn.fieldWarning)

        val bothOff = inputPathStatus(floatingButtonOn = false, keyboardVoiceTypingOn = false)
        assertEquals("Floating button is off", bothOff.floatingButton)
        assertEquals("Keyboard voice typing is off", bothOff.keyboardVoiceTyping)
        assertNull(bothOff.fieldWarning)
    }

    @Test
    fun `the field warning shows only when keyboard voice typing is on`() {
        assertNull(inputPathStatus(floatingButtonOn = true, keyboardVoiceTypingOn = false).fieldWarning)
        assertEquals(
            "When voice typing is on, Budgie can see the selected text field. Budgie does not read that field. The permission is required.",
            inputPathStatus(floatingButtonOn = false, keyboardVoiceTypingOn = true).fieldWarning,
        )
    }

    @Test
    fun `enabled input methods ignore subtype ids`() {
        val pkg = "io.github.oorgalorg.budgie"
        val cls = "io.github.oorgalorg.budgie.VoiceInputMethodService"
        assertTrue(isEnabledInputMethodListed("$pkg/$cls", pkg, cls))
        assertTrue(isEnabledInputMethodListed("$pkg/$cls;12345", pkg, cls))
        assertTrue(isEnabledInputMethodListed("com.example/.LatinIME;1:$pkg/.VoiceInputMethodService;99", pkg, cls))
        assertFalse(isEnabledInputMethodListed("com.example/.LatinIME;1", pkg, cls))
        assertFalse(isEnabledInputMethodListed(null, pkg, cls))
        assertFalse(isEnabledInputMethodListed("", pkg, cls))
        assertFalse(isEnabledInputMethodListed("io.github.oorgalorg.budgie.test/$cls;1", pkg, cls))
    }

    @Test
    fun `the input method XML is an auxiliary voice subtype`() {
        val xml = File("src/main/res/xml/voice_input_method.xml").readText()
        assertTrue(xml.contains("android:imeSubtypeMode=\"voice\""))
        assertTrue(xml.contains("android:isAuxiliary=\"true\""))
        assertFalse(xml.contains("imeSubtypeMode=\"keyboard\""))
    }
}
