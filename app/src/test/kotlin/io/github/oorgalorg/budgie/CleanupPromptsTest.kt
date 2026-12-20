package io.github.oorgalorg.budgie

import org.junit.Assert.*
import org.junit.Test

class CleanupPromptsTest {
    private var nextId = 0
    private fun ids() = "id-${++nextId}"

    @Test fun `custom prompts round-trip through JSON`() {
        val prompts = listOf(
            SavedCleanupPrompt("a", "Notes", "Keep names."),
            SavedCleanupPrompt("b", "Mail", "Write as an email."),
        )
        assertEquals(prompts, CleanupPrompts.parseCustom(CleanupPrompts.formatCustom(prompts)))
        assertTrue(CleanupPrompts.parseCustom(null).isEmpty())
        assertTrue(CleanupPrompts.parseCustom("not json").isEmpty())
        assertTrue(CleanupPrompts.parseCustom("""[{"id":"x","name":"","text":"Hi"}]""").isEmpty())
    }

    @Test fun `Simple and Dev migrate to the matching preset`() {
        val simple = CleanupPrompts.migrate(null, null, PostProcessor.SIMPLE_PROMPT, null, ::ids)
        assertEquals(CleanupPrompts.SIMPLE, simple.selectedId)
        assertTrue(simple.custom.isEmpty())
        assertEquals(PostProcessor.SIMPLE_PROMPT, simple.selectedText())

        val unset = CleanupPrompts.migrate(null, null, null, null, ::ids)
        assertEquals(CleanupPrompts.SIMPLE, unset.selectedId)
        assertTrue(unset.custom.isEmpty())

        val oldSimple = CleanupPrompts.migrate(
            null, null,
            "Clean up this speech-to-text transcript. Fix punctuation, capitalization, and obvious speech-to-text errors. Keep the original meaning. Return only the cleaned text.",
            null, ::ids,
        )
        assertEquals(CleanupPrompts.SIMPLE, oldSimple.selectedId)

        val dev = CleanupPrompts.migrate(null, null, PostProcessor.DEV_PROMPT, PostProcessor.SIMPLE_PROMPT, ::ids)
        assertEquals(CleanupPrompts.DEV, dev.selectedId)
        assertTrue(dev.custom.isEmpty())
        assertEquals("Dev cleanup", dev.selectedName())
    }

    @Test fun `a custom active prompt becomes a saved prompt and stays selected`() {
        val store = CleanupPrompts.migrate(null, null, "Write as notes.", "Write as notes.", ::ids)
        assertEquals(1, store.custom.size)
        assertEquals("Custom", store.custom[0].name)
        assertEquals("Write as notes.", store.custom[0].text)
        assertEquals(store.custom[0].id, store.selectedId)
        assertEquals("Write as notes.", store.selectedText())
        assertEquals("Custom", store.selectedName())
    }

    @Test fun `a leftover custom slot is kept when a preset is selected`() {
        val store = CleanupPrompts.migrate(
            null, null, PostProcessor.SIMPLE_PROMPT, "Keep product names.", ::ids,
        )
        assertEquals(CleanupPrompts.SIMPLE, store.selectedId)
        assertEquals(1, store.custom.size)
        assertEquals("Keep product names.", store.custom[0].text)
        assertEquals(PostProcessor.SIMPLE_PROMPT, store.selectedText())
    }

    @Test fun `two different custom texts become two saved prompts`() {
        val store = CleanupPrompts.migrate(null, null, "Active custom.", "Older custom.", ::ids)
        assertEquals(listOf("Active custom.", "Older custom."), store.custom.map { it.text })
        assertEquals(listOf("Custom", "Custom 2"), store.custom.map { it.name })
        assertEquals(store.custom[0].id, store.selectedId)
    }

    @Test fun `an existing selection is kept and a missing id falls back to Simple`() {
        val custom = listOf(SavedCleanupPrompt("keep", "Mine", "Do this."))
        val json = CleanupPrompts.formatCustom(custom)
        val kept = CleanupPrompts.migrate("keep", json, "ignored", "ignored", ::ids)
        assertEquals("keep", kept.selectedId)
        assertEquals("Do this.", kept.selectedText())

        val missing = CleanupPrompts.migrate("gone", json, "Do this.", null, ::ids)
        assertEquals(CleanupPrompts.SIMPLE, missing.selectedId)
        assertEquals(PostProcessor.SIMPLE_PROMPT, missing.selectedText())
    }

    @Test fun `select and delete change the stored prompt choice`() {
        val prefs = FakePrefs()
        CleanupPrompts.migratePrefs(prefs)
        assertEquals(CleanupPrompts.SIMPLE, prefs.getString(Prefs.SELECTED_CLEANUP_PROMPT, null))
        assertEquals(PostProcessor.SIMPLE_PROMPT, CleanupPrompts.selectedText(prefs))

        val prompt = SavedCleanupPrompt("p1", "Mail", "Write as an email.")
        CleanupPrompts.upsert(prefs, prompt)
        assertEquals("p1", prefs.getString(Prefs.SELECTED_CLEANUP_PROMPT, null))
        assertEquals("Write as an email.", CleanupPrompts.selectedText(prefs))
        assertEquals(listOf(prompt), CleanupPrompts.load(prefs).custom)

        CleanupPrompts.select(prefs, CleanupPrompts.DEV)
        assertEquals(CleanupPrompts.DEV, prefs.getString(Prefs.SELECTED_CLEANUP_PROMPT, null))
        assertEquals(PostProcessor.DEV_PROMPT, CleanupPrompts.selectedText(prefs))

        CleanupPrompts.select(prefs, "p1")
        CleanupPrompts.delete(prefs, "p1")
        assertEquals(CleanupPrompts.SIMPLE, prefs.getString(Prefs.SELECTED_CLEANUP_PROMPT, null))
        assertEquals(PostProcessor.SIMPLE_PROMPT, CleanupPrompts.selectedText(prefs))
        assertTrue(CleanupPrompts.load(prefs).custom.isEmpty())
    }

    @Test fun `selectedText follows the stored choice and ignores a stale copy`() {
        val prefs = FakePrefs(
            Prefs.SELECTED_CLEANUP_PROMPT to CleanupPrompts.DEV,
            Prefs.POST_PROCESSING_PROMPT to PostProcessor.SIMPLE_PROMPT,
        )
        assertEquals(PostProcessor.DEV_PROMPT, CleanupPrompts.selectedText(prefs))
    }

    @Test fun `built-in prompt text and copy names`() {
        assertEquals(PostProcessor.SIMPLE_PROMPT, CleanupPrompts.builtinText(CleanupPrompts.SIMPLE))
        assertEquals(PostProcessor.DEV_PROMPT, CleanupPrompts.builtinText(CleanupPrompts.DEV))
        assertNull(CleanupPrompts.builtinText("custom"))
        assertEquals("Simple cleanup copy", CleanupPrompts.copyName(CleanupPrompts.SIMPLE, emptyList()))
        val taken = listOf(SavedCleanupPrompt("p1", "Simple cleanup copy", "Hi."))
        assertEquals("Simple cleanup copy 2", CleanupPrompts.copyName(CleanupPrompts.SIMPLE, taken))
    }

    @Test fun `saving a copied built-in prompt selects the custom prompt`() {
        val prefs = FakePrefs()
        CleanupPrompts.migratePrefs(prefs)
        val copied = SavedCleanupPrompt("copy", "Simple cleanup copy", PostProcessor.SIMPLE_PROMPT)
        CleanupPrompts.upsert(prefs, copied)
        assertEquals("copy", prefs.getString(Prefs.SELECTED_CLEANUP_PROMPT, null))
        assertEquals(PostProcessor.SIMPLE_PROMPT, CleanupPrompts.selectedText(prefs))
        assertEquals("Simple cleanup copy", CleanupPrompts.load(prefs).selectedName())
    }

    @Test fun `migratePrefs keeps an old custom prompt from the string keys`() {
        val prefs = FakePrefs(
            Prefs.POST_PROCESSING_PROMPT to "Use short sentences.",
            Prefs.CUSTOM_POST_PROCESSING_PROMPT to "Use short sentences.",
        )
        CleanupPrompts.migratePrefs(prefs)
        val store = CleanupPrompts.load(prefs)
        assertEquals("Use short sentences.", store.selectedText())
        assertEquals("Custom", store.selectedName())
        assertEquals("Use short sentences.", prefs.getString(Prefs.POST_PROCESSING_PROMPT, null))
        // A second call does not add another copy.
        CleanupPrompts.migratePrefs(prefs)
        assertEquals(1, CleanupPrompts.load(prefs).custom.size)
    }

    @Test fun `editing a saved prompt keeps the current selection`() {
        val prefs = FakePrefs()
        CleanupPrompts.migratePrefs(prefs)
        val mail = SavedCleanupPrompt("p1", "Mail", "Write as an email.")
        CleanupPrompts.upsert(prefs, mail)
        CleanupPrompts.select(prefs, CleanupPrompts.DEV)
        CleanupPrompts.upsert(prefs, mail.copy(text = "Write as a short email."))
        assertEquals(CleanupPrompts.DEV, prefs.getString(Prefs.SELECTED_CLEANUP_PROMPT, null))
        assertEquals("Write as a short email.", CleanupPrompts.load(prefs).custom.single().text)
    }

    @Test fun `a blank selection keeps the prompts already saved`() {
        val saved = listOf(SavedCleanupPrompt("a", "Notes", "Keep names."), SavedCleanupPrompt("b", "Custom", "Write as an email."))
        val json = CleanupPrompts.formatCustom(saved)

        // Nothing in the old keys: Simple is selected and the saved prompts stay.
        val plain = CleanupPrompts.migrate(null, json, null, null, ::ids)
        assertEquals(CleanupPrompts.SIMPLE, plain.selectedId)
        assertEquals(saved, plain.custom)
        assertEquals(saved, CleanupPrompts.migrate("  ", json, null, null, ::ids).custom)

        // An old active prompt that is already saved selects that one, without a second copy.
        val same = CleanupPrompts.migrate(null, json, "Keep names.", "Keep names.", ::ids)
        assertEquals("a", same.selectedId)
        assertEquals(saved, same.custom)

        // A new one is added after them, with a name that is still free.
        val added = CleanupPrompts.migrate(null, json, "Use short sentences.", null, ::ids)
        assertEquals(saved, added.custom.take(2))
        assertEquals("Custom 2", added.custom[2].name)
        assertEquals("Use short sentences.", added.selectedText())
    }

    @Test fun `migratePrefs does not overwrite saved prompts when the selection is missing`() {
        val saved = listOf(SavedCleanupPrompt("a", "Notes", "Keep names."))
        val prefs = FakePrefs(Prefs.CUSTOM_CLEANUP_PROMPTS to CleanupPrompts.formatCustom(saved))
        CleanupPrompts.migratePrefs(prefs)
        assertEquals(saved, CleanupPrompts.load(prefs).custom)
        assertEquals(CleanupPrompts.SIMPLE, prefs.getString(Prefs.SELECTED_CLEANUP_PROMPT, null))
        assertFalse(prefs.contains(CleanupPrompts.UNREADABLE_BACKUP))
    }

    @Test fun `an unreadable saved list is kept aside before it is overwritten`() {
        val broken = """[{"id":"a","name":"Notes","text":"Keep names."}"""
        assertTrue(CleanupPrompts.losesData(broken))
        assertTrue(CleanupPrompts.losesData("not json"))
        assertTrue(CleanupPrompts.losesData("""[{"id":"a","name":"Notes","text":"Keep names."},{"id":"b","name":"No text"}]"""))
        assertFalse(CleanupPrompts.losesData(null))
        assertFalse(CleanupPrompts.losesData(" "))
        assertFalse(CleanupPrompts.losesData("[]"))
        assertFalse(CleanupPrompts.losesData(CleanupPrompts.formatCustom(listOf(SavedCleanupPrompt("a", "Notes", "Keep names.")))))

        val prefs = FakePrefs(
            Prefs.SELECTED_CLEANUP_PROMPT to CleanupPrompts.SIMPLE,
            Prefs.CUSTOM_CLEANUP_PROMPTS to broken,
        )
        // Reading alone changes nothing.
        CleanupPrompts.migratePrefs(prefs)
        assertEquals(PostProcessor.SIMPLE_PROMPT, CleanupPrompts.selectedText(prefs))
        assertEquals(broken, prefs.getString(Prefs.CUSTOM_CLEANUP_PROMPTS, null))
        assertFalse(prefs.contains(CleanupPrompts.UNREADABLE_BACKUP))

        CleanupPrompts.select(prefs, CleanupPrompts.DEV)
        assertEquals("[]", prefs.getString(Prefs.CUSTOM_CLEANUP_PROMPTS, null))
        assertEquals(broken, prefs.getString(CleanupPrompts.UNREADABLE_BACKUP, null))

        // Only the first unreadable value is kept; a readable list never touches the backup.
        CleanupPrompts.upsert(prefs, SavedCleanupPrompt("p1", "Mail", "Write as an email."))
        assertEquals(broken, prefs.getString(CleanupPrompts.UNREADABLE_BACKUP, null))
        assertEquals(1, CleanupPrompts.load(prefs).custom.size)
    }

    @Test fun `load reads the unreadable backup and keeps that copy`() {
        val saved = listOf(SavedCleanupPrompt("a", "Notes", "Keep names."))
        val broken = """[{"id":"a","name":"Notes","text":"Keep names."}"""
        val backup = CleanupPrompts.formatCustom(saved)
        val prefs = MutablePrefs(
            Prefs.SELECTED_CLEANUP_PROMPT to "a",
            Prefs.CUSTOM_CLEANUP_PROMPTS to broken,
            CleanupPrompts.UNREADABLE_BACKUP to backup,
        )
        assertEquals(saved, CleanupPrompts.load(prefs).custom)
        assertEquals("Keep names.", CleanupPrompts.selectedText(prefs))
        assertEquals(broken, prefs.getString(Prefs.CUSTOM_CLEANUP_PROMPTS, null))
        assertEquals(backup, prefs.getString(CleanupPrompts.UNREADABLE_BACKUP, null))
    }

    @Test fun `an old preset with stray whitespace is still that preset`() {
        val oldSimple = "Clean up this speech-to-text transcript. Fix punctuation, capitalization, and obvious " +
            "speech-to-text errors. Keep the original meaning. Return only the cleaned text."
        val store = CleanupPrompts.migrate(null, null, "$oldSimple\n", "  ${PostProcessor.DEV_PROMPT}\n\n", ::ids)
        assertEquals(CleanupPrompts.SIMPLE, store.selectedId)
        assertTrue(store.custom.isEmpty())
    }

    @Test fun `the Simple prompt before 'can be wrong' is an old preset`() {
        // SIMPLE_PROMPT_RESTARTS: the current text with the earlier wording of one sentence.
        val restarts = PostProcessor.SIMPLE_PROMPT.replace("own punctuation can be wrong", "own punctuation is often wrong")
        assertNotEquals(PostProcessor.SIMPLE_PROMPT, restarts)
        assertEquals(PostProcessor.SIMPLE_PROMPT, PostProcessor.migratePrompt(restarts))
        val store = CleanupPrompts.migrate(null, null, restarts, null, ::ids)
        assertEquals(CleanupPrompts.SIMPLE, store.selectedId)
        assertTrue(store.custom.isEmpty())
    }

    @Test fun `old preset versions become the current presets`() {
        val oldDev = javaClass.classLoader!!.getResource("legacy_dev_prompt.txt")!!.readText()
        assertEquals(PostProcessor.DEV_PROMPT, PostProcessor.migratePrompt(oldDev))
        assertEquals(
            PostProcessor.SIMPLE_PROMPT,
            PostProcessor.migratePrompt("Clean up this speech-to-text transcript. Fix punctuation, capitalization, and obvious speech-to-text errors. Keep the original meaning. Return only the cleaned text.")
        )
        assertEquals(
            PostProcessor.SIMPLE_PROMPT,
            PostProcessor.migratePrompt("Clean up this speech-to-text transcript. Fix punctuation, capitalization, and obvious speech-to-text errors. Keep the original meaning and the original language: never translate. Return only the cleaned text.")
        )
        assertEquals(PostProcessor.SIMPLE_PROMPT, PostProcessor.migratePrompt("Clean up this speech-to-text transcript. Fix punctuation, capitalization, and obvious speech-to-text errors. When the speaker corrects themselves (for example \"at five, no wait, six\" or \"Tuesday, I mean Wednesday\"), keep only the correction: \"at six\", \"Wednesday\". When the speaker lists three or more items, steps or options, put each on its own line: numbered (1., 2., 3.) when the order matters or the speaker counts them, otherwise bulleted with \"- \". Keep everything else as ordinary sentences. Keep the original meaning and the original language: never translate. Return only the cleaned text."))
        assertEquals(PostProcessor.SIMPLE_PROMPT, PostProcessor.migratePrompt("Clean up this speech-to-text transcript. Fix punctuation, capitalization, and obvious speech-to-text errors. The recognizer's own punctuation is often wrong: a sentence that asks something ends with a question mark, even a casual or trailing question such as \"anything else I'm missing\". When the speaker corrects themselves (for example \"at five, no wait, six\" or \"Tuesday, I mean Wednesday\"), keep only the correction: \"at six\", \"Wednesday\". When the speaker lists three or more items, steps or options, put each on its own line: numbered (1., 2., 3.) when the order matters or the speaker counts them, otherwise bulleted with \"- \". A list that is part of a sentence or a question stays in it, separated by commas. Keep everything else as ordinary sentences. Keep the original meaning and the original language: never translate. Return only the cleaned text."))
        assertTrue("restarts a phrase" in PostProcessor.SIMPLE_PROMPT)
        assertTrue("question mark" in PostProcessor.SIMPLE_PROMPT)
        assertTrue("corrects themselves" in PostProcessor.SIMPLE_PROMPT)
        assertTrue("numbered" in PostProcessor.SIMPLE_PROMPT && "bulleted" in PostProcessor.SIMPLE_PROMPT)
        assertEquals("my own prompt", PostProcessor.migratePrompt("my own prompt"))
        assertNull(PostProcessor.migratePrompt(null))
    }
}
