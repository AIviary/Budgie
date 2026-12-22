package io.github.oorgalorg.budgie

import android.text.InputType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Typing detection for "only while typing in a text field", from docs/specs/01-text-insertion.md. */
class TypingSignalsTest {
    private val budgie = "io.github.oorgalorg.budgie"
    private val plainText = InputType.TYPE_CLASS_TEXT
    private val textPassword = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD

    /** Android 13+: the input-method callbacks are active. */
    private fun withHooks() = TypingSignals().apply { hooksActive = true }

    @Test fun `a text field taking input counts before the keyboard shows`() {
        val t = withHooks()
        t.onStartInput("com.chat", plainText)
        assertTrue(t.isTyping(budgie))
    }

    @Test fun `the field keeps counting after the keyboard is dismissed`() {
        val t = withHooks()
        t.onStartInput("com.chat", plainText)
        t.imeVisible = true
        assertTrue(t.isTyping(budgie))
        t.imeVisible = false
        assertTrue(t.isTyping(budgie))
    }

    @Test fun `input ending stops it even while the keyboard window is still listed`() {
        val t = withHooks()
        t.onStartInput("com.chat", plainText)
        t.imeVisible = true
        t.onFinishInput()
        assertFalse(t.isTyping(budgie))
    }

    @Test fun `with hooks and no input nothing counts`() {
        val t = withHooks()
        assertFalse(t.isTyping(budgie))
        t.imeVisible = true
        assertFalse(t.isTyping(budgie))
    }

    @Test fun `a password field never counts, keyboard or not`() {
        val t = withHooks()
        t.onStartInput("com.bank", textPassword)
        assertFalse(t.isTyping(budgie))
        t.imeVisible = true
        assertFalse(t.isTyping(budgie))
    }

    @Test fun `a field the caller knows to be a password never counts`() {
        val t = withHooks()
        t.onStartInput("com.bank", plainText, password = true)
        t.imeVisible = true
        assertFalse(t.isTyping(budgie))
    }

    @Test fun `Budgie's own screens never count`() {
        val t = withHooks()
        t.onStartInput(budgie, plainText)
        t.imeVisible = true
        assertFalse(t.isTyping(budgie))
    }

    @Test fun `an editor without text counts only while a keyboard is on screen`() {
        val t = withHooks()
        t.onStartInput("com.termux", InputType.TYPE_NULL)
        assertFalse(t.isTyping(budgie))
        t.imeVisible = true
        assertTrue(t.isTyping(budgie))
    }

    @Test fun `without hooks and without a field the keyboard decides`() {
        val t = TypingSignals()
        assertFalse(t.isTyping(budgie))
        t.imeVisible = true
        assertTrue(t.isTyping(budgie))
    }

    @Test fun `without hooks a field found by the focus lookup counts`() {
        val t = TypingSignals()
        t.onStartInput("com.chat", plainText)
        assertTrue(t.isTyping(budgie))
        t.onFinishInput()
        assertFalse(t.isTyping(budgie))
    }

    @Test fun `the input snapshot follows input start and end`() {
        val t = withHooks()
        assertEquals(null to false, t.inputSnapshot())
        t.onStartInput("com.bank", textPassword)
        assertEquals("com.bank" to true, t.inputSnapshot())
        t.onStartInput("com.chat", plainText)
        assertEquals("com.chat" to false, t.inputSnapshot())
        t.onStartInput("com.chat", plainText, password = true)
        assertEquals("com.chat" to true, t.inputSnapshot())
        t.onFinishInput()
        assertEquals(null to false, t.inputSnapshot())
    }

    /** The capture takes the snapshot when the dictation starts; its insert-thread work may run later. */
    @Test fun `a snapshot taken in a password field stays a password field after input moves on`() {
        val t = withHooks()
        t.onStartInput("com.bank", textPassword)
        val atCapture = t.inputSnapshot()
        t.onStartInput("com.chat", plainText)
        assertEquals("com.bank" to true, atCapture)
    }

    /** needsImeVisibility must be true exactly when imeVisible can change isTyping. */
    @Test fun `keyboard visibility is asked exactly when it can change the answer`() {
        val inputs: List<Triple<String, Int, Boolean>?> = listOf(
            null,
            Triple("com.chat", plainText, false),
            Triple("com.chat", plainText, true),
            Triple("com.bank", textPassword, false),
            Triple("com.termux", InputType.TYPE_NULL, false),
            Triple(budgie, plainText, false),
            Triple(budgie, InputType.TYPE_NULL, false),
        )
        for (hooks in listOf(true, false)) {
            for (input in inputs) {
                val t = TypingSignals().apply { hooksActive = hooks }
                if (input != null) t.onStartInput(input.first, input.second, input.third)
                t.imeVisible = false
                val hidden = t.isTyping(budgie)
                t.imeVisible = true
                val shown = t.isTyping(budgie)
                assertEquals("hooks=$hooks input=$input", hidden != shown, t.needsImeVisibility(budgie))
            }
        }
    }

    @Test fun `password input types`() {
        assertTrue(InputTypes.isPassword(textPassword))
        assertTrue(InputTypes.isPassword(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD))
        assertTrue(InputTypes.isPassword(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD))
        assertTrue(InputTypes.isPassword(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD))
        // Flags on top of a password variation don't hide it.
        assertTrue(InputTypes.isPassword(textPassword or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS))
        assertFalse(InputTypes.isPassword(plainText))
        assertFalse(InputTypes.isPassword(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS))
        assertFalse(InputTypes.isPassword(InputType.TYPE_CLASS_NUMBER))
        assertFalse(InputTypes.isPassword(InputType.TYPE_CLASS_PHONE))
        assertFalse(InputTypes.isPassword(InputType.TYPE_NULL))
        // The password variation numbers mean something else outside the text and number classes.
        assertFalse(InputTypes.isPassword(InputType.TYPE_CLASS_DATETIME or InputType.TYPE_TEXT_VARIATION_PASSWORD))
    }

    @Test fun `only TYPE_NULL takes no text`() {
        assertFalse(InputTypes.acceptsText(InputType.TYPE_NULL))
        assertTrue(InputTypes.acceptsText(plainText))
        assertTrue(InputTypes.acceptsText(textPassword))
        assertTrue(InputTypes.acceptsText(InputType.TYPE_CLASS_NUMBER))
        // A terminal with "enforce char-based input" (Termux) reports flags and a variation but no
        // class. That still takes typed text, and isn't a password field.
        val charBased = InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        assertTrue(InputTypes.acceptsText(charBased))
        assertFalse(InputTypes.isPassword(charBased))
    }

    @Test fun `when the button shows`() {
        // A busy dictation always shows it, even on the lock screen.
        assertTrue(shouldShowButton(onlyWhileTyping = true, busy = true, locked = true, typing = false))
        assertTrue(shouldShowButton(onlyWhileTyping = false, busy = true, locked = true, typing = false))
        // Otherwise never on the lock screen.
        assertFalse(shouldShowButton(onlyWhileTyping = false, busy = false, locked = true, typing = true))
        assertFalse(shouldShowButton(onlyWhileTyping = true, busy = false, locked = true, typing = true))
        // "Always" mode shows it; "only while typing" shows it only while typing.
        assertTrue(shouldShowButton(onlyWhileTyping = false, busy = false, locked = false, typing = false))
        assertTrue(shouldShowButton(onlyWhileTyping = true, busy = false, locked = false, typing = true))
        assertFalse(shouldShowButton(onlyWhileTyping = true, busy = false, locked = false, typing = false))
    }
}
