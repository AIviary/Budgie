package com.evilknivel.phonewhisper

import android.text.InputType
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TypingSignalsTest {
    private val own = "io.github.oorgalorg.budgie"
    private val text = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
    private val password = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD

    private fun hooked() = TypingSignals().apply { hooksActive = true }

    @Test fun `a focused text field shows the button before the keyboard arrives`() {
        val t = hooked()
        t.onStartInput("com.slack", text)
        assertTrue(t.isTyping(own))
    }

    @Test fun `the button stays while the field keeps focus with the keyboard closed`() {
        val t = hooked()
        t.onStartInput("com.slack", text)
        t.imeVisible = true
        assertTrue(t.isTyping(own))
        t.imeVisible = false
        assertTrue(t.isTyping(own))
    }

    @Test fun `input ending hides it even while the keyboard slides away`() {
        val t = hooked()
        t.imeVisible = true
        t.onStartInput("com.slack", text)
        t.onFinishInput()
        assertFalse(t.isTyping(own))
        assertNull(t.activeInputPackage)
    }

    @Test fun `never for password fields, keyboard or not`() {
        val t = hooked()
        t.onStartInput("com.bank", password)
        assertFalse(t.isTyping(own))
        t.imeVisible = true
        assertFalse(t.isTyping(own))
        assertTrue(t.activeInputIsPassword)
    }

    @Test fun `a field the caller knows is a password counts as one`() {
        val t = hooked()
        t.onStartInput("com.bank", text, password = true)
        assertFalse(t.isTyping(own))
    }

    @Test fun `never over our own settings`() {
        val t = hooked()
        t.onStartInput(own, text)
        t.imeVisible = true
        assertFalse(t.isTyping(own))
    }

    @Test fun `a window without a field shows nothing until a keyboard opens`() {
        val t = hooked()
        t.onStartInput("com.termux", InputType.TYPE_NULL)
        assertFalse(t.isTyping(own))
        t.imeVisible = true
        assertTrue(t.isTyping(own))
    }

    @Test fun `without hooks the keyboard alone decides`() {
        val t = TypingSignals()
        assertFalse(t.isTyping(own))
        t.imeVisible = true
        assertTrue(t.isTyping(own))
    }

    @Test fun `password input types`() {
        assertTrue(InputTypes.isPassword(password))
        assertTrue(InputTypes.isPassword(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD))
        assertTrue(InputTypes.isPassword(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD))
        assertTrue(InputTypes.isPassword(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD))
        assertFalse(InputTypes.isPassword(text))
        assertFalse(InputTypes.isPassword(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS))
        assertFalse(InputTypes.isPassword(InputType.TYPE_CLASS_NUMBER))
    }

    @Test fun `button rule`() {
        // Busy always shows, even locked.
        assertTrue(shouldShowButton(onlyWhileTyping = true, busy = true, locked = true, typing = false))
        // Never on the lock screen otherwise, whatever the mode.
        assertFalse(shouldShowButton(onlyWhileTyping = false, busy = false, locked = true, typing = true))
        assertFalse(shouldShowButton(onlyWhileTyping = true, busy = false, locked = true, typing = true))
        assertTrue(shouldShowButton(onlyWhileTyping = true, busy = false, locked = false, typing = true))
        assertFalse(shouldShowButton(onlyWhileTyping = true, busy = false, locked = false, typing = false))
        assertTrue(shouldShowButton(onlyWhileTyping = false, busy = false, locked = false, typing = false))
    }

    @Test fun `needsImeVisibility is true only when imeVisible can change isTyping`() {
        val h = hooked()
        assertFalse(h.needsImeVisibility(own))
        h.onStartInput("com.slack", text)
        assertFalse(h.needsImeVisibility(own))
        h.onStartInput(own, InputType.TYPE_NULL)
        assertFalse(h.needsImeVisibility(own))
        h.onStartInput("com.bank", password)
        assertFalse(h.needsImeVisibility(own))
        h.onStartInput("com.termux", InputType.TYPE_NULL)
        assertTrue(h.needsImeVisibility(own))

        val legacy = TypingSignals()
        assertTrue(legacy.needsImeVisibility(own))
        legacy.onStartInput("com.slack", text)
        assertFalse(legacy.needsImeVisibility(own))
    }
}
