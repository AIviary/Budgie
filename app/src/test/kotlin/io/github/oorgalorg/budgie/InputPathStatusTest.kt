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
        assertShown(
            "Can't open the keyboard settings on this phone",
            KEYBOARD_VOICE_TYPING_SETTINGS_FAILED.shown,
        )
        assertShown("On", keyboardVoiceTypingRowSubtitle(on = true))
        assertShown("Tap to turn on in keyboard settings", keyboardVoiceTypingRowSubtitle(on = false))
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
        assertTrue(xml.contains("android:icon=\"@drawable/ic_ime_budgie\""))
        assertFalse(xml.contains("imeSubtypeMode=\"keyboard\""))
        assertFalse(xml.contains("Keyboard voice typing"))
        val manifest = File("src/main/AndroidManifest.xml").readText()
        val service = manifest.substringAfter("android:name=\".VoiceInputMethodService\"")
            .substringBefore("</service>")
        assertTrue(service.contains("android:icon=\"\${appIcon}\""))
        assertTrue(service.contains("android:label=\"\${appLabel}\""))
        val icon = File("src/main/res/drawable/ic_ime_budgie.xml").readText()
        assertTrue(icon.contains("android:width=\"24dp\""))
        val fills = Regex("""android:fillColor="([^"]+)"""").findAll(icon).map { it.groupValues[1] }.toList()
        assertTrue(fills.isNotEmpty())
        assertTrue(fills.all { it == "#FFFFFFFF" })
        assertFalse(icon.contains("M0,0h108v108h-108z"))
        assertFalse(icon.contains("M0,0h24v24h-24z"))
        assertFalse(File("src/testApp/res/drawable/ic_ime_budgie.xml").exists())
        val gradle = File("build.gradle.kts").readText()
        assertTrue(gradle.contains("""resValue("string", "ime_subtype_label", if (testBuild) "Budgie Test" else "Budgie")"""))
    }
}
