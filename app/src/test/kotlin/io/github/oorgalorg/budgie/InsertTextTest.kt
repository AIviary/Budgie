package io.github.oorgalorg.budgie

import org.junit.Assert.*
import org.junit.Test

class InsertTextTest {
    @Test fun `inserts at the caret and replaces a selection`() {
        assertEquals("Hello big world", insertAtCaret("Hello world", null, false, 6, 6, "big ")?.text)
        assertEquals("Hello there", insertAtCaret("Hello world", null, false, 6, 11, "there")?.text)
    }

    @Test fun `placeholder counts as empty`() {
        assertEquals("hi", insertAtCaret("Message", "Message", false, -1, -1, "hi")?.text)
        assertEquals("hi", insertAtCaret("Type here", null, true, 0, 0, "hi")?.text)
        assertEquals("hi", insertAtCaret("", null, false, -1, -1, "hi")?.text)
    }

    @Test fun `unknown caret in a non-empty field means paste instead`() {
        // Telegram reports its placeholder as text without hint info; guessing would keep it.
        assertNull(insertAtCaret("Message", null, false, -1, -1, "hi")?.text)
        assertNull(insertAtCaret("abc", null, false, 5, 5, "hi")?.text)
    }

    @Test fun `caret goes after the inserted text`() {
        assertEquals(Insertion("Hello big world", 10), insertAtCaret("Hello world", null, false, 6, 6, "big "))
        assertEquals(Insertion("Hello there", 11), insertAtCaret("Hello world", null, false, 11, 6, "there"))
        assertEquals(Insertion("hi", 2), insertAtCaret("Message", "Message", false, -1, -1, "hi"))
    }

    @Test fun `text only goes to the app the dictation started in`() {
        assertTrue(sameTargetApp("com.whatsapp", "com.whatsapp"))
        assertFalse(sameTargetApp("com.whatsapp", "org.telegram.messenger"))
        assertTrue(sameTargetApp(null, "com.whatsapp"))
        assertTrue(sameTargetApp("com.whatsapp", null))
    }
}
