package io.github.oorgalorg.budgie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsLayoutTest {

    private val row = Any()
    private fun shape(first: Boolean, last: Boolean) = RowShape(first, last)

    // --- Row shapes ---

    @Test fun `one row is both first and last`() {
        assertEquals(listOf(shape(first = true, last = true)), rowShapes(listOf(row)))
    }

    @Test fun `a run of three rows`() {
        assertEquals(
            listOf(shape(true, false), shape(false, false), shape(false, true)),
            rowShapes(listOf(row, row, row)),
        )
    }

    @Test fun `a break in the middle makes two groups`() {
        assertEquals(
            listOf(shape(true, false), shape(false, true), null, shape(true, true)),
            rowShapes(listOf(row, row, null, row)),
        )
    }

    @Test fun `leading, trailing and doubled breaks`() {
        assertEquals(
            listOf(null, shape(true, false), shape(false, true), null, null, shape(true, true), null),
            rowShapes(listOf(null, row, row, null, null, row, null)),
        )
        assertEquals(listOf(null, null), rowShapes(listOf(null, null)))
        assertEquals(emptyList<RowShape?>(), rowShapes(emptyList()))
    }

    @Test fun `any object is a row`() {
        assertEquals(listOf(shape(true, false), shape(false, true)), rowShapes(listOf("a", 1)))
    }

    // --- Saved dialogs ---

    @Test fun `dialog tags are the ones earlier versions saved`() {
        assertEquals("model", DialogTags.MODEL)
        assertEquals("builtin", DialogTags.BUILTIN)
        assertEquals("prompt", DialogTags.PROMPT)
        assertEquals("entry", DialogTags.ENTRY)
        assertEquals("text", DialogTags.TEXT)
        assertEquals("disclosure", DialogTags.DISCLOSURE)
        assertEquals("address", DialogTags.ADDRESS)
        assertEquals("import", DialogTags.IMPORT)
        assertEquals("extra", DialogTags.EXTRA)
        assertEquals("button_look", DialogTags.BUTTON_LOOK)
        assertEquals("task", DialogTags.ARG_TASK)
        assertEquals("title", DialogTags.ARG_TITLE)
        assertEquals("id", DialogTags.ARG_ID)
        assertEquals("line", DialogTags.ARG_LINE)
        assertEquals("uri", DialogTags.ARG_URI)
    }

    @Test fun `saved-state keys and the draft limit`() {
        assertEquals("dialog", DialogState.KEY_TAG)
        assertEquals("dialog_args", DialogState.KEY_ARGS)
        assertEquals("dialog_drafts", DialogState.KEY_DRAFTS)
        assertEquals(100_000, DialogState.MAX_DRAFT_CHARS)
    }

    @Test fun `drafts fit up to the limit, counted together`() {
        assertTrue(DialogState.draftsFit(emptyList()))
        assertTrue(DialogState.draftsFit(listOf("", "")))
        assertTrue(DialogState.draftsFit(listOf("x".repeat(100_000))))
        assertTrue(DialogState.draftsFit(listOf("x".repeat(60_000), "y".repeat(40_000))))
        assertFalse(DialogState.draftsFit(listOf("x".repeat(100_001))))
        assertFalse(DialogState.draftsFit(listOf("x".repeat(60_000), "y".repeat(40_001))))
    }

    // --- Request codes ---

    @Test fun `permission request codes are unique and map as the screens expect`() {
        val codes = listOf(
            SettingsScreen.REQUEST_MIC_ON_LAUNCH,
            SettingsScreen.REQUEST_NOTIFICATIONS,
            SettingsScreen.REQUEST_LOCAL_NETWORK,
            SettingsScreen.REQUEST_MIC_ROW,
        )
        assertEquals(codes.size, codes.toSet().size)
    }

    @Test fun `a Gemini level goes stale only when the cleanup provider or model changes (review round 1)`() {
        val flashLite = CloudTarget(CloudProvider.GEMINI, apiKey = "k", model = "gemini-3.1-flash-lite")
        val task = CloudTask.POST_PROCESSING
        assertFalse(thinkingLevelGoesStale(task, flashLite, flashLite))
        // Another key or address is no other model.
        assertFalse(thinkingLevelGoesStale(task, flashLite, flashLite.copy(apiKey = "other")))
        assertTrue(thinkingLevelGoesStale(task, flashLite, flashLite.copy(model = "gemini-3.8-flash")))
        assertTrue(thinkingLevelGoesStale(task, flashLite, CloudTarget(CloudProvider.OPENAI, "k", "gpt-4o-mini")))
        assertTrue(thinkingLevelGoesStale(task, flashLite, CloudTarget(null, "", "")))
        // Transcription writes never touch the cleanup level.
        assertFalse(thinkingLevelGoesStale(CloudTask.TRANSCRIPTION, flashLite, flashLite.copy(model = "gemini-3.8-flash")))
    }
}
