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
        assertTrue(t.isTyping())
    }

    @Test fun `the field keeps counting after the keyboard is dismissed`() {
        val t = withHooks()
        t.onStartInput("com.chat", plainText)
        t.imeVisible = true
        assertTrue(t.isTyping())
        t.imeVisible = false
        assertTrue(t.isTyping())
    }

    @Test fun `input ending stops it even while the keyboard window is still listed`() {
        val t = withHooks()
        t.onStartInput("com.chat", plainText)
        t.imeVisible = true
        t.onFinishInput()
        assertFalse(t.isTyping())
    }

    @Test fun `with hooks and no input nothing counts`() {
        val t = withHooks()
        assertFalse(t.isTyping())
        t.imeVisible = true
        assertFalse(t.isTyping())
    }

    @Test fun `a password field never counts, keyboard or not`() {
        val t = withHooks()
        t.onStartInput("com.bank", textPassword)
        assertFalse(t.isTyping())
        t.imeVisible = true
        assertFalse(t.isTyping())
    }

    @Test fun `a field the caller knows to be a password never counts`() {
        val t = withHooks()
        t.onStartInput("com.bank", plainText, password = true)
        t.imeVisible = true
        assertFalse(t.isTyping())
    }

    @Test fun `Budgie's own fields count like any other app's, its key fields don't`() {
        val t = withHooks()
        t.onStartInput(budgie, plainText)
        assertTrue(t.isTyping())
        t.onStartInput(budgie, textPassword)
        t.imeVisible = true
        assertFalse(t.isTyping())
    }

    @Test fun `an editor without text counts only while a keyboard is on screen`() {
        val t = withHooks()
        t.onStartInput("com.termux", InputType.TYPE_NULL)
        assertFalse(t.isTyping())
        t.imeVisible = true
        assertTrue(t.isTyping())
    }

    @Test fun `without hooks and without a field the keyboard decides`() {
        val t = TypingSignals()
        assertFalse(t.isTyping())
        t.imeVisible = true
        assertTrue(t.isTyping())
    }

    @Test fun `without hooks a field found by the focus lookup counts`() {
        val t = TypingSignals()
        t.onStartInput("com.chat", plainText)
        assertTrue(t.isTyping())
        t.onFinishInput()
        assertFalse(t.isTyping())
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

    /** Telegram, Discord: the chat list replaces the chat inside one window, and no input end comes. */
    @Test fun `a field that was seen and then disappears stops counting after two misses`() {
        val t = withHooks()
        t.onStartInput("com.chat", plainText)
        assertFalse(t.onFieldLookup(t.inputId, present = true))
        assertTrue("one miss is checked again", t.onFieldLookup(t.inputId, present = false))
        assertTrue(t.isTyping())
        assertFalse(t.onFieldLookup(t.inputId, present = false))
        assertFalse(t.isTyping())
        assertFalse(t.mayVanish())
        // The insert still knows which app had input.
        assertEquals("com.chat" to false, t.inputSnapshot())
    }

    @Test fun `a field found again between two misses keeps counting`() {
        val t = withHooks()
        t.onStartInput("com.chat", plainText)
        for (present in listOf(true, false, true, false)) t.onFieldLookup(t.inputId, present)
        assertTrue(t.isTyping())
    }

    @Test fun `a field no lookup ever finds is not missed`() {
        val t = withHooks()
        t.onStartInput("com.game", plainText)
        repeat(5) { assertFalse(t.onFieldLookup(t.inputId, present = false)) }
        assertTrue(t.isTyping())
    }

    @Test fun `an unclear lookup is tried again a few times and never hides the button`() {
        val t = withHooks()
        t.onStartInput("com.chat", plainText)
        t.onFieldLookup(t.inputId, present = true)
        repeat(3) { assertTrue(t.onFieldLookup(t.inputId, present = null)) }
        repeat(2) { assertFalse(t.onFieldLookup(t.inputId, present = null)) }
        assertTrue(t.isTyping())
        t.onFieldLookup(t.inputId, present = true)
        assertTrue("a clear answer starts the count again", t.onFieldLookup(t.inputId, present = null))
        repeat(2) { t.onFieldLookup(t.inputId, present = false) }
        assertFalse("a field that is gone isn't looked for again", t.onFieldLookup(t.inputId, present = null))
    }

    @Test fun `a field that comes back counts with the keyboard, and without it once found`() {
        val t = withHooks()
        t.onStartInput("com.chat", plainText)
        for (present in listOf(true, false, false)) t.onFieldLookup(t.inputId, present)
        assertTrue(t.needsImeVisibility())
        t.imeVisible = true
        assertTrue(t.isTyping())
        t.onFieldLookup(t.inputId, present = true)
        t.imeVisible = false
        assertTrue(t.isTyping())
    }

    @Test fun `new input starts over, and a lookup made for the old one is ignored`() {
        val t = withHooks()
        t.onStartInput("com.chat", plainText)
        val old = t.inputId
        for (present in listOf(true, false)) t.onFieldLookup(old, present)
        t.onStartInput("com.chat", plainText)
        assertFalse(t.onFieldLookup(old, present = false))
        assertTrue(t.isTyping())
        t.onFinishInput()
        assertFalse(t.onFieldLookup(t.inputId, present = true))
        assertFalse(t.isTyping())
    }

    @Test fun `only a text field that isn't a password is looked for`() {
        val t = withHooks()
        assertFalse(t.mayVanish())
        t.onStartInput("com.bank", textPassword)
        assertFalse(t.hasTextField() || t.mayVanish())
        t.onStartInput("com.termux", InputType.TYPE_NULL)
        assertFalse(t.hasTextField() || t.mayVanish())
        t.onStartInput("com.chat", plainText)
        assertTrue(t.hasTextField() && t.mayVanish())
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
                val hidden = t.isTyping()
                t.imeVisible = true
                val shown = t.isTyping()
                assertEquals("hooks=$hooks input=$input", hidden != shown, t.needsImeVisibility())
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
        // Busy stays visible even on the lock screen or in a hidden app.
        assertTrue(shouldShowButton(onlyWhileTyping = true, busy = true, locked = true, typing = false, allowedInApp = false))
        assertTrue(shouldShowButton(onlyWhileTyping = false, busy = true, locked = false, typing = false, allowedInApp = true))
        // Idle hides on the lock screen and in a hidden app.
        assertFalse(shouldShowButton(onlyWhileTyping = false, busy = false, locked = true, typing = true, allowedInApp = true))
        assertFalse(shouldShowButton(onlyWhileTyping = false, busy = false, locked = false, typing = true, allowedInApp = false))
        // Always mode shows while idle and allowed; typing-only waits for a field.
        assertTrue(shouldShowButton(onlyWhileTyping = false, busy = false, locked = false, typing = false, allowedInApp = true))
        assertFalse(shouldShowButton(onlyWhileTyping = true, busy = false, locked = false, typing = false, allowedInApp = true))
        assertTrue(shouldShowButton(onlyWhileTyping = true, busy = false, locked = false, typing = true, allowedInApp = true))
    }

    @Test fun `both paths can hide the button while the keyboard is open`() {
        assertTrue(shouldShowButton(
            onlyWhileTyping = true, busy = false, locked = false, typing = true, allowedInApp = true,
            bothPathsOn = true, keyboardOpen = true, keepButtonWithKeyboard = true,
        ))
        assertFalse(shouldShowButton(
            onlyWhileTyping = true, busy = false, locked = false, typing = true, allowedInApp = true,
            bothPathsOn = true, keyboardOpen = true, keepButtonWithKeyboard = false,
        ))
        // A busy dictation still shows the button.
        assertTrue(shouldShowButton(
            onlyWhileTyping = true, busy = true, locked = false, typing = true, allowedInApp = true,
            bothPathsOn = true, keyboardOpen = true, keepButtonWithKeyboard = false,
        ))
        // One path on: the setting does not hide the button.
        assertTrue(shouldShowButton(
            onlyWhileTyping = true, busy = false, locked = false, typing = true, allowedInApp = true,
            bothPathsOn = false, keyboardOpen = true, keepButtonWithKeyboard = false,
        ))
        // Keyboard voice typing must not pull the button into a hidden app.
        assertFalse(shouldShowButton(
            onlyWhileTyping = true, busy = true, locked = false, typing = true, allowedInApp = false,
            busyKeepsButton = false,
        ))
    }
}
