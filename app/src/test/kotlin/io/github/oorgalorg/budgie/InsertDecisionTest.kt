package io.github.oorgalorg.budgie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The insert's decisions, from docs/specs/01-text-insertion.md. Fields are plain strings here. */
class InsertDecisionTest {

    private fun start(app: String? = "com.chat", field: String? = "f1", password: Boolean = false) =
        StartTarget(app, field, password)

    private fun now(app: String? = "com.chat", focused: String? = "f1", focusedPassword: Boolean = false) =
        InsertContext(app, focused, focusedPassword)

    // --- Steps 1–4: firstStep ---

    @Test fun `same app and same field may try the keyboard commit`() {
        assertEquals(FirstStep.TryCommit, firstStep(start(), now()))
    }

    @Test fun `no focused field found now goes to the fallback fields`() {
        assertEquals(FirstStep.Fallback, firstStep(start(), now(focused = null)))
    }

    @Test fun `a dictation started in a password field is never typed or copied`() {
        val stop = FirstStep.Stop(InsertResult.PASSWORD, copy = false)
        assertEquals(stop, firstStep(start(password = true), now()))
        // Whatever happened since: another app, another field, or no field.
        assertEquals(stop, firstStep(start(password = true), now(app = "com.other")))
        assertEquals(stop, firstStep(start(password = true), now(focused = "f2")))
        assertEquals(stop, firstStep(start(password = true), now(focused = null)))
        assertEquals(stop, firstStep(start(password = true, app = null, field = null), now(app = null, focused = null)))
    }

    @Test fun `a password field focused now is never typed or copied`() {
        val stop = FirstStep.Stop(InsertResult.PASSWORD, copy = false)
        assertEquals(stop, firstStep(start(), now(focusedPassword = true)))
        // Switching to a password field is PASSWORD, not FIELD_CHANGED: nothing is copied.
        assertEquals(stop, firstStep(start(), now(focused = "f2", focusedPassword = true)))
        // Even in another app.
        assertEquals(stop, firstStep(start(), now(app = "com.other", focused = "f9", focusedPassword = true)))
    }

    @Test fun `another app only gets the text on the clipboard`() {
        assertEquals(FirstStep.Stop(InsertResult.OTHER_APP, copy = true), firstStep(start(), now(app = "com.other")))
        assertEquals(
            FirstStep.Stop(InsertResult.OTHER_APP, copy = true),
            firstStep(start(), now(app = "com.other", focused = null)),
        )
    }

    @Test fun `an unknown app on either side counts as the same app`() {
        assertEquals(FirstStep.TryCommit, firstStep(start(app = null), now()))
        assertEquals(FirstStep.TryCommit, firstStep(start(), now(app = null)))
        assertEquals(FirstStep.Fallback, firstStep(start(app = null), now(app = null, focused = null)))
    }

    @Test fun `another field in the same app only gets the text on the clipboard`() {
        assertEquals(FirstStep.Stop(InsertResult.FIELD_CHANGED, copy = true), firstStep(start(), now(focused = "f2")))
    }

    @Test fun `no captured field is no proof of a change`() {
        assertEquals(FirstStep.TryCommit, firstStep(start(field = null), now(focused = "f2")))
        assertEquals(FirstStep.Fallback, firstStep(start(field = null), now(focused = null)))
    }

    // --- Step 5: mayCommit ---

    private fun commit(
        sdkInt: Int = 33,
        editorApp: String? = "com.chat",
        ownApp: String = "io.github.oorgalorg.budgie",
        startApp: String? = "com.chat",
        acceptsText: Boolean = true,
        editorPassword: Boolean = false,
        focusedFound: Boolean = true,
    ) = mayCommit(sdkInt, editorApp, ownApp, startApp, acceptsText, editorPassword, focusedFound)

    @Test fun `keyboard commit when every condition holds`() {
        assertTrue(commit())
        assertTrue(commit(sdkInt = 36))
        assertTrue(commit(startApp = null))
    }

    @Test fun `keyboard commit refused when any condition fails`() {
        assertFalse(commit(sdkInt = 32))
        assertFalse(commit(sdkInt = 30))
        assertFalse(commit(editorApp = null))
        assertFalse(commit(editorApp = "io.github.oorgalorg.budgie"))
        assertFalse(commit(editorApp = "com.other"))
        assertFalse(commit(acceptsText = false))
        assertFalse(commit(editorPassword = true))
        // Without the focused field its accessibility password flag wasn't checked.
        assertFalse(commit(focusedFound = false))
    }

    // --- Step 6: chooseFields ---

    private fun field(
        id: String,
        app: String? = "com.chat",
        password: Boolean = false,
        takesText: Boolean = true,
        editable: Boolean = true,
    ) = Candidate(id, app, password, takesText, editable)

    @Test fun `the focused field is tried when it takes text`() {
        assertEquals(FieldChoice.Fields(listOf("f1")), chooseFields(start(), listOf(field("f1"))))
    }

    @Test fun `fields that take no text are not candidates`() {
        assertEquals(
            FieldChoice.Stop(InsertResult.NO_FIELD, copy = true),
            chooseFields(start(), listOf(field("f1", takesText = false))),
        )
    }

    @Test fun `no field gives NO_FIELD with a copy`() {
        assertEquals(FieldChoice.Stop(InsertResult.NO_FIELD, copy = true), chooseFields(start(), emptyList<Candidate<String>>()))
    }

    @Test fun `fields of another app are dropped`() {
        assertEquals(
            FieldChoice.Fields(listOf("f1")),
            chooseFields(start(field = null), listOf(field("x", app = "com.other"), field("f1"))),
        )
        assertEquals(
            FieldChoice.Stop(InsertResult.NO_FIELD, copy = true),
            chooseFields(start(field = null), listOf(field("x", app = "com.other"))),
        )
    }

    @Test fun `a field of unknown app is kept`() {
        assertEquals(FieldChoice.Fields(listOf("f1")), chooseFields(start(field = null), listOf(field("f1", app = null))))
        assertEquals(FieldChoice.Fields(listOf("f1")), chooseFields(start(app = null, field = null), listOf(field("f1"))))
    }

    @Test fun `with a captured field only that field is tried`() {
        assertEquals(
            FieldChoice.Fields(listOf("f1")),
            chooseFields(start(), listOf(field("f2"), field("f1"))),
        )
    }

    @Test fun `only a different field than the captured one gives FIELD_CHANGED`() {
        assertEquals(
            FieldChoice.Stop(InsertResult.FIELD_CHANGED, copy = true),
            chooseFields(start(), listOf(field("f2"))),
        )
    }

    @Test fun `a password field among the candidates is never typed or copied`() {
        assertEquals(
            FieldChoice.Stop(InsertResult.PASSWORD, copy = false),
            chooseFields(start(field = null), listOf(field("f1"), field("p", password = true))),
        )
        assertEquals(
            FieldChoice.Stop(InsertResult.PASSWORD, copy = false),
            chooseFields(start(), listOf(field("f1", password = true))),
        )
    }

    @Test fun `a password field of another app also stops the insert`() {
        // Step 2 asks nothing about the app: a focused password field anywhere means no copy.
        assertEquals(
            FieldChoice.Stop(InsertResult.PASSWORD, copy = false),
            chooseFields(start(field = null), listOf(field("p", app = "com.other", password = true), field("f1"))),
        )
        assertEquals(
            FieldChoice.Stop(InsertResult.PASSWORD, copy = false),
            chooseFields(start(), listOf(field("p", app = "com.other", password = true))),
        )
    }

    @Test fun `a password field stops the insert even when it isn't the captured field`() {
        assertEquals(
            FieldChoice.Stop(InsertResult.PASSWORD, copy = false),
            chooseFields(start(), listOf(field("f1"), field("p", password = true))),
        )
        assertEquals(
            FieldChoice.Stop(InsertResult.PASSWORD, copy = false),
            chooseFields(start(), listOf(field("p", password = true))),
        )
        // Even one that takes no text.
        assertEquals(
            FieldChoice.Stop(InsertResult.PASSWORD, copy = false),
            chooseFields(start(), listOf(field("f1"), field("p", password = true, takesText = false))),
        )
    }

    @Test fun `duplicates are removed`() {
        assertEquals(
            FieldChoice.Fields(listOf("f1")),
            chooseFields(start(field = null), listOf(field("f1"), field("f1"))),
        )
    }

    @Test fun `editable fields come first and order is otherwise kept`() {
        val choice = chooseFields(
            start(field = null),
            listOf(field("a", editable = false), field("b"), field("c", editable = false), field("d")),
        )
        assertEquals(FieldChoice.Fields(listOf("b", "d", "a", "c")), choice)
    }

    // --- Field classes ---

    @Test fun `EditText and terminal views are matched by the end of the class name`() {
        assertTrue(isEditTextClass("android.widget.EditText"))
        assertTrue(isEditTextClass("androidx.appcompat.widget.AppCompatEditText"))
        assertFalse(isEditTextClass("android.widget.TextView"))
        assertFalse(isEditTextClass(null))
        assertTrue(isTerminalClass("com.termux.view.TerminalView"))
        assertFalse(isTerminalClass("android.view.View"))
        assertFalse(isTerminalClass(null))
    }

    // --- Step 7: set-text read-back ---

    @Test fun `set-text is confirmed only when the field holds the text`() {
        assertTrue(setTextConfirmed(before = "", after = "hello", text = "hello", fieldEmpty = true))
        assertTrue(setTextConfirmed(before = "Type a message", after = "hello", text = "hello", fieldEmpty = true))
        assertTrue(setTextConfirmed(before = "start ", after = "start hello", text = "hello", fieldEmpty = false))
        assertFalse(setTextConfirmed(before = "", after = "", text = "hello", fieldEmpty = true))
        assertFalse(setTextConfirmed(before = "", after = null, text = "hello", fieldEmpty = true))
        assertFalse(setTextConfirmed(before = "start ", after = "start ", text = "hello", fieldEmpty = false))
    }

    @Test fun `a field that already held the text and didn't change is not confirmed`() {
        assertFalse(setTextConfirmed(before = "hello", after = "hello", text = "hello", fieldEmpty = false))
    }

    // --- Steps 7 and 8: writeOrder (D1: set-text first, paste as the fallback) ---

    @Test fun `an empty editable field gets set-text, then paste`() {
        assertEquals(listOf(WriteStep.SET_TEXT, WriteStep.PASTE), writeOrder(editable = true, fieldEmpty = true, caretKnown = false))
        assertEquals(listOf(WriteStep.SET_TEXT, WriteStep.PASTE), writeOrder(editable = true, fieldEmpty = true, caretKnown = true))
    }

    @Test fun `a field with text and a known caret gets set-text, then paste`() {
        assertEquals(listOf(WriteStep.SET_TEXT, WriteStep.PASTE), writeOrder(editable = true, fieldEmpty = false, caretKnown = true))
    }

    @Test fun `a field with text and no known caret is only pasted into`() {
        assertEquals(listOf(WriteStep.PASTE), writeOrder(editable = true, fieldEmpty = false, caretKnown = false))
    }

    @Test fun `a field that isn't editable is only pasted into`() {
        assertEquals(listOf(WriteStep.PASTE), writeOrder(editable = false, fieldEmpty = true, caretKnown = true))
        assertEquals(listOf(WriteStep.PASTE), writeOrder(editable = false, fieldEmpty = false, caretKnown = true))
    }

    // --- Step 8: the custom paste label ---

    @Test fun `only a label that is exactly Paste counts`() {
        assertTrue(isPasteLabel("Paste"))
        assertTrue(isPasteLabel(" paste "))
        assertTrue(isPasteLabel("PASTE"))
        assertFalse(isPasteLabel("Paste and send"))
        assertFalse(isPasteLabel("Copy"))
        assertFalse(isPasteLabel(""))
        assertFalse(isPasteLabel(null))
    }

    // --- Messages ---

    @Test fun `a typed insert says nothing unless the caller has a message`() {
        assertNull(insertMessage(InsertResult.COMMITTED, null).first)
        assertNull(insertMessage(InsertResult.SET_TEXT, null).first)
        assertEquals("Cleanup failed" to 3500L, insertMessage(InsertResult.COMMITTED, "Cleanup failed"))
        assertEquals("Cleanup failed" to 3500L, insertMessage(InsertResult.SET_TEXT, "Cleanup failed"))
    }

    @Test fun `a paste says so unless the caller has a message`() {
        assertEquals("Pasted (also on the clipboard)" to 2000L, insertMessage(InsertResult.PASTED, null))
        assertEquals("Cleanup failed" to 3500L, insertMessage(InsertResult.PASTED, "Cleanup failed"))
    }

    @Test fun `every result that did not insert has its own message, whatever the caller passed`() {
        val expected = mapOf(
            InsertResult.OTHER_APP to "You switched apps: copied to the clipboard",
            InsertResult.FIELD_CHANGED to "You switched to another field: copied to the clipboard",
            InsertResult.NO_FIELD to "No text field focused: copied to the clipboard",
            InsertResult.PASSWORD to "Not typed into a password field",
            InsertResult.UNCONFIRMED to "Couldn't confirm the text went in: also copied to the clipboard",
            InsertResult.FAILED to "Couldn't insert: copied to the clipboard",
        )
        for ((result, message) in expected) {
            assertEquals(result.name, message to 3500L, insertMessage(result, null))
            assertEquals(result.name, message to 3500L, insertMessage(result, "Cleanup failed"))
        }
    }

    @Test fun `results say whether the text was inserted`() {
        val inserted = InsertResult.entries.filter { it.inserted }.toSet()
        assertEquals(setOf(InsertResult.COMMITTED, InsertResult.SET_TEXT, InsertResult.PASTED), inserted)
    }
}
