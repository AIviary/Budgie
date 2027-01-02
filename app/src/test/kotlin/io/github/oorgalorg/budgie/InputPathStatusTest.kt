package io.github.oorgalorg.budgie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The status lines of the two input paths, the keyboard voice typing row, and the enabled input-method match. */
class InputPathStatusTest {

    @Test
    fun `on and off lines use the user-facing names`() {
        assertEquals(
            InputPathStatus(R.string.floating_button_is_on, R.string.keyboard_voice_typing_is_off),
            inputPathStatus(floatingButtonOn = true, keyboardVoiceTypingOn = false),
        )
        assertEquals(
            InputPathStatus(R.string.floating_button_is_off, R.string.keyboard_voice_typing_is_on),
            inputPathStatus(floatingButtonOn = false, keyboardVoiceTypingOn = true),
        )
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
        assertEquals(R.string.cant_open_the_keyboard_settings, KEYBOARD_VOICE_TYPING_SETTINGS_FAILED)
        assertEquals(UiText(R.string.on), keyboardVoiceTypingRowSubtitle(on = true))
        assertEquals(UiText(R.string.tap_to_turn_on_in_keyboard), keyboardVoiceTypingRowSubtitle(on = false))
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
        assertTrue(xml.contains("android:label=\"@string/ime_subtype_label\""))
        assertFalse(xml.contains("imeSubtypeMode=\"keyboard\""))
        val manifest = File("src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains("android:name=\".VoiceInputMethodService\""))
        val service = manifest.substringAfter("android:name=\".VoiceInputMethodService\"")
            .substringBefore("</service>")
        assertTrue(service.contains("android.permission.BIND_INPUT_METHOD"))
        assertTrue(service.contains("android.view.InputMethod"))
    }
}
