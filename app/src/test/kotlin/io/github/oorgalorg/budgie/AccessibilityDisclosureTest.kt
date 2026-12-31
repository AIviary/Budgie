package io.github.oorgalorg.budgie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccessibilityDisclosureTest {

    /** D2 (a), as the owner approved it, with the app list's words added in 1.13.1 and the hot bar's in 2.0.2, and the recording sentences moved to the mode page (issue 149): the text Google Play's prominent-disclosure rule is about. */
    @Test fun `the disclosure text`() {
        val parts = listOf(
            "Budgie uses Android's accessibility service for three things:",
            "• to put your dictation into the text field you are typing in, after you use the button\n" +
                "• to notice when a text field takes input or a keyboard is open, so the button can appear " +
                "only then and never over a password field, and which app is in front, if you pick apps " +
                "for the button\n" +
                "• to see which app you are dictating into, so the style, tone and language you pick there can be " +
                "used there again; only the name of an app you pick them in, or set up on the App by app screen, is saved, " +
                "on your phone and in your Android backup",
            "Apart from noticing text fields and the keyboard, it does nothing until you use the button. " +
                "To place your text at the cursor and check that it arrived, it reads the text of that one " +
                "field, in memory only. It never logs, saves or sends what your text fields or your screen " +
                "contain.",
        )
        assertShown(parts.joinToString("\n\n"), AccessibilityDisclosure.TEXT)
    }

    /** Play wants the disclosure about the accessibility use only; the setup's mode page says where audio goes. */
    @Test fun `the disclosure says nothing about audio`() {
        for (word in listOf("record", "audio", "microphone", "provider")) {
            assertFalse(word, AccessibilityDisclosure.TEXT.shown.contains(word, ignoreCase = true))
        }
    }

    @Test fun `consent is the stored pref, absent means none (review round 1)`() {
        val prefs = FakePrefs()
        assertFalse(AccessibilityDisclosure.hasConsent(prefs))
        AccessibilityDisclosure.storeConsent(prefs, true)
        assertTrue(AccessibilityDisclosure.hasConsent(prefs))
        assertEquals(true, prefs.getBoolean(Prefs.ACCESSIBILITY_CONSENT.key, false))
        AccessibilityDisclosure.storeConsent(prefs, false)
        assertFalse(AccessibilityDisclosure.hasConsent(prefs))
    }
}
