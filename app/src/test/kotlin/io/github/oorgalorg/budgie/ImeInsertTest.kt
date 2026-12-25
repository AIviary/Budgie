package io.github.oorgalorg.budgie

import android.text.InputType
import org.junit.Assert.assertEquals
import org.junit.Test

/** Keyboard voice typing insert rules, from issue 105 and docs/specs/01-text-insertion.md. */
class ImeInsertTest {

    private val plainText = InputType.TYPE_CLASS_TEXT
    private val textPassword = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
    private val visiblePassword = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
    private val webPassword = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
    private val numberPassword = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD

    private val passwordStop = FirstStep.Stop(InsertResult.PASSWORD, copy = false)
    private val failedCopy = FirstStep.Stop(InsertResult.FAILED, copy = true)

    @Test fun `a plain field with a live connection may commit`() {
        assertEquals(FirstStep.TryCommit, imeInsert(startedInPassword = false, currentInputType = plainText, hasConnection = true))
        assertEquals(
            FirstStep.TryCommit,
            imeInsert(startedInPassword = false, currentInputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, hasConnection = true),
        )
        assertEquals(FirstStep.TryCommit, imeInsert(startedInPassword = false, currentInputType = InputType.TYPE_NULL, hasConnection = true))
    }

    @Test fun `every password input type gets no text and no copy`() {
        for (type in listOf(textPassword, visiblePassword, webPassword, numberPassword)) {
            assertEquals("$type", passwordStop, imeInsert(false, type, hasConnection = true))
            assertEquals("$type", passwordStop, imeInsert(false, type, hasConnection = false))
        }
        // Flags on top of a password variation still count.
        assertEquals(
            passwordStop,
            imeInsert(false, textPassword or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, hasConnection = true),
        )
    }

    @Test fun `a dictation started in a password field is never typed or copied`() {
        assertEquals(passwordStop, imeInsert(startedInPassword = true, currentInputType = plainText, hasConnection = true))
        assertEquals(passwordStop, imeInsert(startedInPassword = true, currentInputType = textPassword, hasConnection = true))
        assertEquals(passwordStop, imeInsert(startedInPassword = true, currentInputType = null, hasConnection = false))
        assertEquals(passwordStop, imeInsert(startedInPassword = true, currentInputType = plainText, hasConnection = false))
    }

    @Test fun `a missing connection copies the text unless the start was a password`() {
        assertEquals(failedCopy, imeInsert(startedInPassword = false, currentInputType = plainText, hasConnection = false))
        assertEquals(failedCopy, imeInsert(startedInPassword = false, currentInputType = null, hasConnection = false))
        assertEquals(passwordStop, imeInsert(startedInPassword = true, currentInputType = null, hasConnection = false))
    }

    @Test fun `Termux char-based input is not a password`() {
        val charBased = InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        assertEquals(FirstStep.TryCommit, imeInsert(false, charBased, hasConnection = true))
    }

    @Test fun `a date field with a password variation number is not a password`() {
        val date = InputType.TYPE_CLASS_DATETIME or InputType.TYPE_TEXT_VARIATION_PASSWORD
        assertEquals(FirstStep.TryCommit, imeInsert(false, date, hasConnection = true))
    }
}
