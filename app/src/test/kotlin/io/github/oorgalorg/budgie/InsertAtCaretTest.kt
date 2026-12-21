package io.github.oorgalorg.budgie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Where the text goes in a field, from docs/specs/01-text-insertion.md. */
class InsertAtCaretTest {

    @Test fun `text goes in at the caret`() {
        assertEquals(Insertion("one two three", 8), insertAtCaret("one three", null, false, 4, 4, "two "))
        assertEquals(Insertion("start: one", 6), insertAtCaret("one", null, false, 0, 0, "start: "))
        assertEquals(Insertion("one, two", 8), insertAtCaret("one", null, false, 3, 3, ", two"))
    }

    @Test fun `text replaces the selection`() {
        assertEquals(Insertion("one 2 three", 5), insertAtCaret("one two three", null, false, 4, 7, "2"))
        assertEquals(Insertion("new", 3), insertAtCaret("old", null, false, 0, 3, "new"))
    }

    @Test fun `a selection given end first is the same selection`() {
        assertEquals(Insertion("one 2 three", 5), insertAtCaret("one two three", null, false, 7, 4, "2"))
    }

    @Test fun `an empty field gets just the text, wherever the caret claims to be`() {
        assertEquals(Insertion("hello", 5), insertAtCaret("", null, false, -1, -1, "hello"))
        assertEquals(Insertion("hello", 5), insertAtCaret("", null, false, 3, 3, "hello"))
    }

    @Test fun `a field showing its placeholder counts as empty`() {
        assertEquals(Insertion("hello", 5), insertAtCaret("Message", null, true, -1, -1, "hello"))
        assertEquals(Insertion("hello", 5), insertAtCaret("Message", null, true, 0, 0, "hello"))
    }

    @Test fun `text equal to the hint counts as the placeholder`() {
        assertEquals(Insertion("hello", 5), insertAtCaret("Message", "Message", false, -1, -1, "hello"))
        assertEquals(Insertion("hello", 5), insertAtCaret("Message", "Message", false, 7, 7, "hello"))
    }

    @Test fun `an empty hint is not a placeholder`() {
        assertNull(insertAtCaret("abc", "", false, -1, -1, "hello"))
    }

    @Test fun `text with an unknown caret gets no write`() {
        // Telegram reports its placeholder as text without saying it's a hint: guessing would keep it.
        assertNull(insertAtCaret("Message", null, false, -1, -1, "hello"))
        assertNull(insertAtCaret("abc", null, false, -1, 1, "hello"))
        assertNull(insertAtCaret("abc", null, false, 1, -1, "hello"))
    }

    @Test fun `a caret past the end gets no write`() {
        assertNull(insertAtCaret("abc", null, false, 4, 4, "hello"))
        assertNull(insertAtCaret("abc", null, false, 1, 9, "hello"))
    }

    @Test fun `the caret ends up right after the inserted text`() {
        val insertion = insertAtCaret("ab", null, false, 1, 1, "XYZ")!!
        assertEquals("aXYZb", insertion.text)
        assertEquals(4, insertion.caret)
    }
}
