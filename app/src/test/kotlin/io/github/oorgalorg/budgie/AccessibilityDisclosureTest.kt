package io.github.oorgalorg.budgie

import org.junit.Assert.assertEquals
import org.junit.Test

class AccessibilityDisclosureTest {

    /** D2 (a), as the owner approved it: the text Google Play's prominent-disclosure rule is about. */
    @Test fun `the disclosure text`() {
        val parts = listOf(
            "Budgie uses Android's accessibility service for two things:",
            "• to put your dictation into the text field you are typing in, after you use the button\n" +
                "• to notice when a text field takes input or a keyboard is open, so the button can appear " +
                "only then and never over a password field",
            "Apart from noticing text fields and the keyboard, it does nothing until you use the button. " +
                "To place your text at the cursor and check that it arrived, it reads the text of that one " +
                "field, in memory only. It never logs, saves or sends what your text fields or your screen " +
                "contain. Your recording goes only where you chose: nowhere in offline mode, to your chosen " +
                "provider in online mode. AI cleanup and translation send the text, not the recording, to " +
                "your chosen provider.",
        )
        assertEquals(parts.joinToString("\n\n"), AccessibilityDisclosure.TEXT)
    }
}
