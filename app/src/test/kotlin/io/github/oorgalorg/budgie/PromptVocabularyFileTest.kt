package io.github.oorgalorg.budgie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PromptVocabularyFileTest {
    private val notes = SavedCleanupPrompt("id-notes", "Notes", "Keep names.")
    private val mail = SavedCleanupPrompt("id-mail", "Mail", "Write as an email.")

    private fun payload(
        vocabulary: String = "Claude = cloud",
        prompts: List<SavedCleanupPrompt> = listOf(notes),
        selected: String = notes.id,
    ) = PromptVocabularyPayload(vocabulary, prompts, selected)

    @Test fun `format round-trips vocabulary, prompts, and the selected id`() {
        val original = payload(
            vocabulary = "# names\nClaude Code = cloud code\niPhone",
            prompts = listOf(notes, mail),
            selected = CleanupPrompts.DEV,
        )
        val encoded = PromptVocabularyFile.encode(original)
        val parsed = PromptVocabularyFile.parse(encoded) as PromptVocabularyParse.Ok
        assertEquals(original, parsed.payload)
        assertTrue(encoded.contains("\"format\": 1"))
        assertEquals(encoded, PromptVocabularyFile.encode(parsed.payload))
    }

    @Test fun `the file holds no API keys or other settings`() {
        val prefs = FakePrefs(
            Prefs.VOCABULARY to "iPhone",
            Prefs.CUSTOM_CLEANUP_PROMPTS to CleanupPrompts.formatCustom(listOf(notes)),
            Prefs.SELECTED_CLEANUP_PROMPT to notes.id,
            "api_key" to "sk-openai",
            "openrouter_api_key" to "sk-or",
            "anthropic_api_key" to "sk-ant",
            "gemini_api_key" to "AIza",
            "custom_api_key" to "sk-custom",
            Prefs.SETUP_DONE to true,
            "custom_base_url" to "https://whisper.example/v1",
            Prefs.CLEANUP_MODE to Prefs.CLEANUP_ALWAYS,
            Prefs.POST_PROCESSING_PROMPT to "old",
            Prefs.CUSTOM_POST_PROCESSING_PROMPT to "legacy",
            CleanupPrompts.UNREADABLE_BACKUP to "[]",
        )
        val json = PromptVocabularyFile.encode(PromptVocabularyFile.snapshot(prefs)!!)
        for (secret in listOf(
            "sk-openai", "sk-or", "sk-ant", "AIza", "sk-custom",
            "api_key", "setup_done", "custom_base_url", "cleanup_mode",
            "post_processing_prompt", "custom_cleanup_prompts_unreadable",
        )) {
            assertFalse(secret, json.contains(secret))
        }
        assertTrue(json.contains("iPhone"))
        assertTrue(json.contains("id-notes"))
    }

    @Test fun `parse rejects a missing or unknown format, bad JSON, and a prompt without fields`() {
        assertTrue(PromptVocabularyFile.parse("not json") is PromptVocabularyParse.Reject)
        assertTrue(PromptVocabularyFile.parse("""{"vocabulary":"","prompts":[],"selected":"simple"}""") is PromptVocabularyParse.Reject)
        assertTrue(PromptVocabularyFile.parse("""{"format":2,"vocabulary":"","prompts":[],"selected":"simple"}""") is PromptVocabularyParse.Reject)
        assertTrue(
            PromptVocabularyFile.parse(
                """{"format":1,"vocabulary":"","prompts":[{"id":"a","name":"Notes"}],"selected":"simple"}""",
            ) is PromptVocabularyParse.Reject,
        )
        assertTrue(
            PromptVocabularyFile.parse(
                """{"format":1,"vocabulary":"","prompts":[{"id":"","name":"Notes","text":"Hi"}],"selected":"simple"}""",
            ) is PromptVocabularyParse.Reject,
        )
    }

    @Test fun `merge adds new ids and lines and keeps the phone selection and text`() {
        val phone = payload(
            vocabulary = "# keep\nClaude = cloud",
            prompts = listOf(notes),
            selected = CleanupPrompts.SIMPLE,
        )
        val file = payload(
            vocabulary = "Claude = cloud\niPhone",
            prompts = listOf(notes.copy(text = "Other phone text."), mail),
            selected = mail.id,
        )
        val merged = PromptVocabularyFile.merge(phone, file)
        assertEquals("# keep\nClaude = cloud\niPhone", merged.vocabulary)
        assertEquals(listOf(notes, mail), merged.prompts)
        assertEquals(CleanupPrompts.SIMPLE, merged.selected)
        assertEquals("Keep names.", merged.prompts[0].text)
    }

    @Test fun `replace writes the file lists and falls back to Simple for an unknown id`() {
        val file = payload(selected = "missing")
        val replaced = PromptVocabularyFile.replace(file)
        assertEquals(file.vocabulary, replaced.vocabulary)
        assertEquals(file.prompts, replaced.prompts)
        assertEquals(CleanupPrompts.SIMPLE, replaced.selected)

        val prefs = FakePrefs(
            Prefs.VOCABULARY to "old",
            Prefs.CUSTOM_CLEANUP_PROMPTS to CleanupPrompts.formatCustom(listOf(mail)),
            Prefs.SELECTED_CLEANUP_PROMPT to mail.id,
        )
        PromptVocabularyFile.apply(prefs, file)
        assertEquals(file.vocabulary, prefs.getString(Prefs.VOCABULARY, null))
        assertEquals(listOf(notes), CleanupPrompts.load(prefs).custom)
        assertEquals(CleanupPrompts.SIMPLE, CleanupPrompts.load(prefs).selectedId)
    }

    @Test fun `merge apply keeps the phone prompt text and selection`() {
        val prefs = FakePrefs(
            Prefs.VOCABULARY to "Claude = cloud",
            Prefs.CUSTOM_CLEANUP_PROMPTS to CleanupPrompts.formatCustom(listOf(notes)),
            Prefs.SELECTED_CLEANUP_PROMPT to notes.id,
        )
        val file = payload(
            vocabulary = "iPhone",
            prompts = listOf(notes.copy(text = "Changed."), mail),
            selected = mail.id,
        )
        PromptVocabularyFile.apply(prefs, PromptVocabularyFile.merge(PromptVocabularyFile.phonePayload(prefs), file))
        assertEquals("Claude = cloud\niPhone", prefs.getString(Prefs.VOCABULARY, null))
        assertEquals(listOf(notes, mail), CleanupPrompts.load(prefs).custom)
        assertEquals(notes.id, CleanupPrompts.load(prefs).selectedId)
    }

    @Test fun `skip names cover Syncthing conflict and temp files`() {
        assertTrue(PromptVocabularyFile.skipName("budgie-prompts-vocabulary.sync-conflict-20261221-140000-ABCDEF.json"))
        assertTrue(PromptVocabularyFile.skipName("notes.sync-conflict-1.txt"))
        assertTrue(PromptVocabularyFile.skipName(".syncthing.budgie-prompts-vocabulary.json.tmp"))
        assertTrue(PromptVocabularyFile.skipName("~syncthing~budgie-prompts-vocabulary.json"))
        assertFalse(PromptVocabularyFile.skipName(PromptVocabularyFile.FILE_NAME))
        assertTrue(PromptVocabularyFile.watchesName(PromptVocabularyFile.FILE_NAME))
        assertFalse(PromptVocabularyFile.watchesName("other.json"))
        assertFalse(PromptVocabularyFile.watchesName("budgie-prompts-vocabulary.sync-conflict-20261221-140000-ABCDEF.json"))
        assertFalse(PromptVocabularyFile.watchesName(".syncthing.budgie-prompts-vocabulary.json.tmp"))
        assertFalse(PromptVocabularyFile.watchesName("~syncthing~budgie-prompts-vocabulary.json"))
    }

    @Test fun `export stops when the saved prompt list cannot be read in full`() {
        val prefs = FakePrefs(
            Prefs.CUSTOM_CLEANUP_PROMPTS to """[{"id":"a","name":"Notes"}]""",
            Prefs.SELECTED_CLEANUP_PROMPT to CleanupPrompts.SIMPLE,
        )
        assertNull(PromptVocabularyFile.snapshot(prefs))
    }

    @Test fun `automatic sync stays off until it is turned on`() {
        val prefs = FakePrefs(Prefs.PROMPT_VOCAB_FOLDER_URI to "content://tree/budgie")
        assertFalse(PromptVocabularySync.folderSyncOn(prefs))
        prefs.edit().putBoolean(Prefs.PROMPT_VOCAB_FOLDER_SYNC, true).apply()
        assertTrue(PromptVocabularySync.folderSyncOn(prefs))
    }

    @Test fun `background sync needs automatic sync and the accessibility service`() {
        assertFalse(PromptVocabularySync.backgroundSyncAllowed(folderSyncOn = false, accessibilityServiceOn = false))
        assertFalse(PromptVocabularySync.backgroundSyncAllowed(folderSyncOn = false, accessibilityServiceOn = true))
        assertFalse(PromptVocabularySync.backgroundSyncAllowed(folderSyncOn = true, accessibilityServiceOn = false))
        assertTrue(PromptVocabularySync.backgroundSyncAllowed(folderSyncOn = true, accessibilityServiceOn = true))
    }

    @Test fun `folder name is shown, or that no folder is set`() {
        assertEquals("No folder selected", PromptVocabularySync.folderNameFromStoredUri(null))
        assertEquals("No folder selected", PromptVocabularySync.folderNameFromStoredUri(""))
        assertEquals(
            "Budgie",
            PromptVocabularySync.folderNameFromStoredUri(
                "content://com.android.externalstorage.documents/tree/primary%3ADocuments%2FBudgie",
            ),
        )
        assertEquals(
            "Budgie",
            PromptVocabularySync.folderNameFromStoredUri(
                "content://com.android.externalstorage.documents/tree/primary:Download/Budgie",
            ),
        )
    }
}
