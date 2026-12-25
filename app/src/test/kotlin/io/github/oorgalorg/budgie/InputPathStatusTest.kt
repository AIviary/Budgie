package io.github.oorgalorg.budgie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Status lines for the two input paths, and the enabled input-method match. */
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
    fun `keyboard settings open input-method settings first, then voice-input settings`() {
        assertEquals(
            listOf(
                "android.settings.INPUT_METHOD_SETTINGS",
                "android.settings.VOICE_INPUT_SETTINGS",
            ),
            KEYBOARD_VOICE_TYPING_SETTINGS_ACTIONS,
        )
        assertEquals(
            "Can't open the keyboard settings on this phone",
            KEYBOARD_VOICE_TYPING_SETTINGS_FAILED,
        )
        assertEquals("On", keyboardVoiceTypingRowSubtitle(on = true))
        assertEquals("Tap to turn on in keyboard settings", keyboardVoiceTypingRowSubtitle(on = false))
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
    fun `an enabled input method matches this package and class`() {
        val pkg = "io.github.oorgalorg.budgie"
        val cls = "io.github.oorgalorg.budgie.VoiceInputMethodService"
        assertTrue(isThisInputMethod(pkg, cls, pkg, cls))
        assertTrue(isThisInputMethod(pkg, ".VoiceInputMethodService", pkg, cls))
        assertFalse(isThisInputMethod("com.example", "com.example.LatinIME", pkg, cls))
        assertFalse(isThisInputMethod("io.github.oorgalorg.budgie.test", cls, pkg, cls))
        assertFalse(isThisInputMethod(pkg, "io.github.oorgalorg.budgie.OtherService", pkg, cls))
    }

    @Test
    fun `the input method XML is an auxiliary voice subtype`() {
        val xml = File("src/main/res/xml/voice_input_method.xml").readText()
        assertTrue(xml.contains("android:imeSubtypeMode=\"voice\""))
        assertTrue(xml.contains("android:isAuxiliary=\"true\""))
        assertTrue(xml.contains("android:label=\"@string/app_name\""))
        assertTrue(xml.contains("android:icon=\"@drawable/ic_ime_budgie\""))
        assertFalse(xml.contains("imeSubtypeMode=\"keyboard\""))
        assertFalse(xml.contains("Keyboard voice typing"))
        val manifest = File("src/main/AndroidManifest.xml").readText()
        val service = manifest.substringAfter("android:name=\".VoiceInputMethodService\"")
            .substringBefore("</service>")
        assertTrue(service.contains("android:icon=\"@drawable/ic_ime_budgie\""))
        val icon = File("src/main/res/drawable/ic_ime_budgie.xml").readText()
        assertTrue(icon.contains("android:width=\"24dp\""))
        val fills = Regex("""android:fillColor="([^"]+)"""").findAll(icon).map { it.groupValues[1] }.toList()
        assertTrue(fills.isNotEmpty())
        assertTrue(fills.all { it == "#FFFFFFFF" })
        assertFalse(icon.contains("M0,0h108v108h-108z"))
        assertFalse(icon.contains("M0,0h24v24h-24z"))
        val overlay = File("src/testApp/res/drawable/ic_ime_budgie.xml")
        if (overlay.exists()) {
            val testIcon = overlay.readText()
            val testFills = Regex("""android:fillColor="([^"]+)"""").findAll(testIcon).map { it.groupValues[1] }.toList()
            assertTrue(testFills.isNotEmpty())
            assertTrue(testFills.all { it == "#FFFFFFFF" })
            assertFalse(testIcon.contains("M0,0h108v108h-108z"))
            assertFalse(testIcon.contains("M0,0h24v24h-24z"))
        }
    }
}
