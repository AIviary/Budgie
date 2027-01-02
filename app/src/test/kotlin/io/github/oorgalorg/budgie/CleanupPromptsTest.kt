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

    @Test fun `a list is parsed once per text, again when the text changes, and can't be changed`() {
        val a = CleanupPrompts.formatCustom(listOf(SavedCleanupPrompt("a", "Notes", "Keep names.")))
        val b = CleanupPrompts.formatCustom(listOf(SavedCleanupPrompt("b", "Mail", "Write as an email.")))
        val first = CleanupPrompts.parseCustom(a)
        assertEquals("b", CleanupPrompts.parseCustom(b).single().id)
        assertSame(first, CleanupPrompts.parseCustom(String(a.toCharArray())))
        assertEquals("a", first.single().id)
        @Suppress("UNCHECKED_CAST")
        assertThrows(UnsupportedOperationException::class.java) { (first as MutableList<SavedCleanupPrompt>).clear() }
    }

    @Test fun `Simple and Dev migrate to the matching preset`() {
        val simple = CleanupPrompts.migrate(null, null, PostProcessor.SIMPLE_PROMPT, null, ::ids)
        assertEquals(CleanupPrompts.SIMPLE, simple.selectedId)
        assertTrue(simple.custom.isEmpty())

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
    }

    @Test fun `a custom active prompt becomes a saved prompt and stays selected`() {
        val store = CleanupPrompts.migrate(null, null, "Write as notes.", "Write as notes.", ::ids)
        assertEquals(1, store.custom.size)
        assertEquals("Custom", store.custom[0].name)
        assertEquals("Write as notes.", store.custom[0].text)
        assertEquals(store.custom[0].id, store.selectedId)
        assertEquals("Custom", store.custom.single().name)
    }

    @Test fun `a leftover custom slot is kept when a preset is selected`() {
        val store = CleanupPrompts.migrate(
            null, null, PostProcessor.SIMPLE_PROMPT, "Keep product names.", ::ids,
        )
        assertEquals(CleanupPrompts.SIMPLE, store.selectedId)
        assertEquals(1, store.custom.size)
        assertEquals("Keep product names.", store.custom[0].text)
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

        val missing = CleanupPrompts.migrate("gone", json, "Do this.", null, ::ids)
        assertEquals(CleanupPrompts.SIMPLE, missing.selectedId)
    }

    @Test fun `select and delete change the stored prompt choice`() {
        val prefs = FakePrefs()
        CleanupPrompts.migratePrefs(prefs)
        assertEquals(CleanupPrompts.SIMPLE, prefs.getString(Prefs.SELECTED_CLEANUP_PROMPT.key, null))
        assertEquals(CleanupComposer.compose(CleanupStyle.EVERYDAY.settings), CleanupPrompts.selectedText(prefs))

        val prompt = SavedCleanupPrompt("p1", "Mail", "Write as an email.")
        CleanupPrompts.upsert(prefs, prompt)
        assertEquals("p1", prefs.getString(Prefs.SELECTED_CLEANUP_PROMPT.key, null))
        assertEquals("Write as an email.", CleanupPrompts.selectedText(prefs))
        assertEquals(listOf(prompt), CleanupPrompts.load(prefs).custom)

        CleanupPrompts.select(prefs, CleanupPrompts.DEV)
        assertEquals(CleanupPrompts.DEV, prefs.getString(Prefs.SELECTED_CLEANUP_PROMPT.key, null))
        assertEquals(CleanupComposer.compose(CleanupStyle.DEV.settings), CleanupPrompts.selectedText(prefs))

        CleanupPrompts.select(prefs, "p1")
        CleanupPrompts.delete(prefs, "p1")
        assertEquals(CleanupPrompts.SIMPLE, prefs.getString(Prefs.SELECTED_CLEANUP_PROMPT.key, null))
        assertEquals(CleanupComposer.compose(CleanupStyle.EVERYDAY.settings), CleanupPrompts.selectedText(prefs))
        assertTrue(CleanupPrompts.load(prefs).custom.isEmpty())
    }

    @Test fun `selectedText follows the stored choice and ignores a stale copy`() {
        val prefs = FakePrefs(
            Prefs.SELECTED_CLEANUP_PROMPT.key to CleanupPrompts.DEV,
            Prefs.POST_PROCESSING_PROMPT.key to PostProcessor.SIMPLE_PROMPT,
        )
        assertEquals(CleanupComposer.compose(CleanupStyle.DEV.settings), CleanupPrompts.selectedText(prefs))
    }

    @Test fun `copy names`() {
        assertEquals("Everyday copy", CleanupPrompts.uniqueName("Everyday copy", emptyList()))
        val taken = listOf(SavedCleanupPrompt("p1", "Everyday copy", "Hi."))
        assertEquals("Everyday copy 2", CleanupPrompts.uniqueName("Everyday copy", taken))
    }

    @Test fun `saving a copied built-in prompt selects the custom prompt`() {
        val prefs = FakePrefs()
        CleanupPrompts.migratePrefs(prefs)
        val copied = SavedCleanupPrompt("copy", "Everyday copy", PostProcessor.SIMPLE_PROMPT)
        CleanupPrompts.upsert(prefs, copied)
        assertEquals("copy", prefs.getString(Prefs.SELECTED_CLEANUP_PROMPT.key, null))
        assertEquals(CleanupComposer.compose(CleanupStyle.EVERYDAY.settings), CleanupPrompts.selectedText(prefs))
        assertEquals(UiText.Raw("Everyday copy"), CleanupPrompts.selectedName(prefs))
    }

    @Test fun `migratePrefs keeps an old custom prompt from the string keys`() {
        val prefs = FakePrefs(
            Prefs.POST_PROCESSING_PROMPT.key to "Use short sentences.",
            Prefs.CUSTOM_POST_PROCESSING_PROMPT.key to "Use short sentences.",
        )
        CleanupPrompts.migratePrefs(prefs)
        val store = CleanupPrompts.load(prefs)
        assertEquals("Custom", store.custom.single().name)
        assertEquals("Use short sentences.", prefs.getString(Prefs.POST_PROCESSING_PROMPT.key, null))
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
        assertEquals(CleanupPrompts.DEV, prefs.getString(Prefs.SELECTED_CLEANUP_PROMPT.key, null))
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
    }

    @Test fun `migratePrefs does not overwrite saved prompts when the selection is missing`() {
        val saved = listOf(SavedCleanupPrompt("a", "Notes", "Keep names."))
        val prefs = FakePrefs(Prefs.CUSTOM_CLEANUP_PROMPTS.key to CleanupPrompts.formatCustom(saved))
        CleanupPrompts.migratePrefs(prefs)
        assertEquals(saved, CleanupPrompts.load(prefs).custom)
        assertEquals(CleanupPrompts.SIMPLE, prefs.getString(Prefs.SELECTED_CLEANUP_PROMPT.key, null))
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
            Prefs.SELECTED_CLEANUP_PROMPT.key to CleanupPrompts.SIMPLE,
            Prefs.CUSTOM_CLEANUP_PROMPTS.key to broken,
        )
        // Reading alone changes nothing.
        CleanupPrompts.migratePrefs(prefs)
        assertEquals(CleanupComposer.compose(CleanupStyle.EVERYDAY.settings), CleanupPrompts.selectedText(prefs))
        assertEquals(broken, prefs.getString(Prefs.CUSTOM_CLEANUP_PROMPTS.key, null))
        assertFalse(prefs.contains(CleanupPrompts.UNREADABLE_BACKUP))

        CleanupPrompts.select(prefs, CleanupPrompts.DEV)
        assertEquals("[]", prefs.getString(Prefs.CUSTOM_CLEANUP_PROMPTS.key, null))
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
        val prefs = FakePrefs(
            Prefs.SELECTED_CLEANUP_PROMPT.key to "a",
            Prefs.CUSTOM_CLEANUP_PROMPTS.key to broken,
            CleanupPrompts.UNREADABLE_BACKUP to backup,
        )
        assertEquals(saved, CleanupPrompts.load(prefs).custom)
        assertEquals("Keep names.", CleanupPrompts.selectedText(prefs))
        assertEquals(broken, prefs.getString(Prefs.CUSTOM_CLEANUP_PROMPTS.key, null))
        assertEquals(backup, prefs.getString(CleanupPrompts.UNREADABLE_BACKUP, null))
    }

    @Test fun `an older unreadable copy does not replace a newer list that reads as much`() {
        val old = """[{"id":"a","name":"Notes","text":"Keep names."},{"id":"x"}]"""
        val newer = """[{"id":"b","name":"Mail","text":"Write as an email."},{"id":"y"}]"""
        val prefs = FakePrefs(
            Prefs.SELECTED_CLEANUP_PROMPT.key to "b",
            Prefs.CUSTOM_CLEANUP_PROMPTS.key to newer,
            CleanupPrompts.UNREADABLE_BACKUP to old,
        )
        assertEquals(listOf("b"), CleanupPrompts.load(prefs).custom.map { it.id })
        CleanupPrompts.upsert(prefs, SavedCleanupPrompt("c", "Short", "Be brief."))
        assertEquals(listOf("b", "c"), CleanupPrompts.load(prefs).custom.map { it.id })
        assertEquals(old, prefs.getString(CleanupPrompts.UNREADABLE_BACKUP, null))
    }

    @Test fun `a later unreadable list is kept too, beside the first one`() {
        val first = """[{"id":"a","name":"Notes","text":"Keep names."},{"id":"x"}]"""
        val later = """[{"id":"b","name":"Mail","text":"Write as an email."},{"id":"c","name":"Short","text":"Be brief."},{"id":"y"}]"""
        val newest = Prefs.CUSTOM_CLEANUP_PROMPTS_UNREADABLE_NEWEST.key
        val prefs = FakePrefs(Prefs.CUSTOM_CLEANUP_PROMPTS.key to later, CleanupPrompts.UNREADABLE_BACKUP to first)
        CleanupPrompts.select(prefs, CleanupPrompts.DEV)
        assertEquals(first, prefs.getString(CleanupPrompts.UNREADABLE_BACKUP, null))
        assertEquals(later, prefs.getString(newest, null))
        // A readable list touches neither copy.
        CleanupPrompts.select(prefs, CleanupPrompts.SIMPLE)
        assertEquals(later, prefs.getString(newest, null))
        // A live list that reads less gives way to the copy that reads most.
        prefs.edit().putString(Prefs.CUSTOM_CLEANUP_PROMPTS.key, "broken").commit()
        assertEquals(listOf("b", "c"), CleanupPrompts.load(prefs).custom.map { it.id })
    }

    @Test fun `an old preset with stray whitespace is still that preset`() {
        val oldSimple = "Clean up this speech-to-text transcript. Fix punctuation, capitalization, and obvious " +
            "speech-to-text errors. Keep the original meaning. Return only the cleaned text."
        val store = CleanupPrompts.migrate(null, null, "$oldSimple\n", "  ${PostProcessor.DEV_PROMPT}\n\n", ::ids)
        assertEquals(CleanupPrompts.SIMPLE, store.selectedId)
        assertTrue(store.custom.isEmpty())
    }

    @Test fun `the Simple prompt before 'can be wrong' is an old preset`() {
        // SIMPLE_PROMPT_RESTARTS: the 1.13.0 text with the earlier wording of one sentence.
        val current113 = oldSimplePrompts113
        val restarts = current113.replace("own punctuation can be wrong", "own punctuation is often wrong")
        assertNotEquals(PostProcessor.SIMPLE_PROMPT, restarts)
        assertEquals(PostProcessor.SIMPLE_PROMPT, PostProcessor.migratePrompt(restarts))
        val store = CleanupPrompts.migrate(null, null, restarts, null, ::ids)
        assertEquals(CleanupPrompts.SIMPLE, store.selectedId)
        assertTrue(store.custom.isEmpty())
    }

    /** Simple as of 1.13.0. An install that stored this exact text moves to the composed Simple. */
    private val oldSimplePrompts113 =
        "Clean up this speech-to-text transcript. Fix punctuation, capitalization, and obvious speech-to-text errors. " +
            "The recognizer's own punctuation can be wrong: a sentence that asks something ends with a question mark, even a casual or trailing question such as \"anything else I'm missing\". " +
            "When the speaker breaks off and restarts a phrase, keep only the restart (\"I need, I know we need eggs\" becomes \"I know we need eggs\"); keep repetition that is meant, such as \"very, very good\". " +
            "When the speaker corrects themselves (for example \"at five, no wait, six\" or \"Tuesday, I mean Wednesday\"), keep only the correction: \"at six\", \"Wednesday\". " +
            "When the speaker lists three or more items, steps or options, put each on its own line: numbered (1., 2., 3.) when the order matters or the speaker counts them, otherwise bulleted with \"- \". " +
            "A list that is part of a sentence or a question stays in it, separated by commas. Keep everything else as ordinary sentences. " +
            "Keep the original meaning and the original language: never translate. Return only the cleaned text."

    /**
     * Earlier versions of the built-in Simple prompt. An install that picked Simple then stored
     * exactly one of these texts, so each must stay byte for byte as it was: [PostProcessor.migratePrompt]
     * knows them by their SHA-256. Built from their shared sentences; the joins add single spaces.
     */
    private val oldSimplePrompts: List<String> = run {
        val opening = listOf(
            "Clean up this speech-to-text transcript.",
            "Fix punctuation, capitalization, and obvious speech-to-text errors.",
        )
        val closing = "Return only the cleaned text."
        val keepMeaning = "Keep the original meaning."
        val keepLanguage = "Keep the original meaning and the original language: never translate."
        val questions = "The recognizer's own punctuation is often wrong: a sentence that asks something ends " +
            "with a question mark, even a casual or trailing question such as \"anything else I'm missing\"."
        val corrections = "When the speaker corrects themselves (for example \"at five, no wait, six\" or " +
            "\"Tuesday, I mean Wednesday\"), keep only the correction: \"at six\", \"Wednesday\"."
        val lists = "When the speaker lists three or more items, steps or options, put each on its own line: " +
            "numbered (1., 2., 3.) when the order matters or the speaker counts them, otherwise bulleted with \"- \"."
        val inlineLists = "A list that is part of a sentence or a question stays in it, separated by commas."
        val plainRest = "Keep everything else as ordinary sentences."
        listOf(
            // The original (1.3.0 and before).
            opening + keepMeaning + closing,
            // "Never translate" added.
            opening + keepLanguage + closing,
            // Self-corrections and lists.
            opening + listOf(corrections, lists, plainRest, keepLanguage) + closing,
            // The question-mark sentence and lists inside a sentence.
            opening + listOf(questions, corrections, lists, inlineLists, plainRest, keepLanguage) + closing,
        ).map { it.joinToString(" ") }
    }

    @Test fun `every old Simple text becomes the current Simple prompt`() {
        assertEquals(4, oldSimplePrompts.size)
        assertEquals(4, oldSimplePrompts.toSet().size)
        for (old in oldSimplePrompts + oldSimplePrompts113) {
            assertNotEquals(PostProcessor.SIMPLE_PROMPT, old)
            assertEquals(old.take(40), CleanupComposer.compose(CleanupStyle.EVERYDAY.settings), PostProcessor.migratePrompt(old))
        }
    }

    @Test fun `both old Dev texts become the current Dev prompt`() {
        for (file in listOf("legacy_dev_prompt.txt", "legacy_dev_prompt_rule0.txt")) {
            val old = javaClass.classLoader!!.getResource(file)!!.readText()
            assertNotEquals(PostProcessor.DEV_PROMPT, old)
            assertEquals(file, CleanupComposer.compose(CleanupStyle.DEV.settings), PostProcessor.migratePrompt(old))
        }
    }

    @Test fun `a prompt of your own, the current presets and null pass through`() {
        assertEquals("A prompt I wrote.", PostProcessor.migratePrompt("A prompt I wrote."))
        // One character more than an old text is a prompt of your own.
        val edited = oldSimplePrompts.first() + "!"
        assertEquals(edited, PostProcessor.migratePrompt(edited))
        assertEquals(PostProcessor.SIMPLE_PROMPT, PostProcessor.migratePrompt(PostProcessor.SIMPLE_PROMPT))
        assertEquals(PostProcessor.DEV_PROMPT, PostProcessor.migratePrompt(PostProcessor.DEV_PROMPT))
        assertEquals(null, PostProcessor.migratePrompt(null))
        assertEquals("", PostProcessor.migratePrompt(""))
    }

    @Test fun `the current Simple prompt is the Everyday composer output`() {
        assertEquals(CleanupComposer.compose(CleanupStyle.EVERYDAY.settings), PostProcessor.SIMPLE_PROMPT)
        assertEquals(CleanupComposer.compose(CleanupStyle.DEV.settings), PostProcessor.DEV_PROMPT)
        assertTrue(PostProcessor.KEEP_LANGUAGE in PostProcessor.SIMPLE_PROMPT)
        assertTrue(PostProcessor.DEV_PROMPT.endsWith(PostProcessor.TECHNICAL_KEEP_LANGUAGE))
    }
}
