package io.github.oorgalorg.budgie

import androidx.core.content.edit
import io.github.oorgalorg.budgie.PromptVocabularyFile.SyncStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The prompts and vocabulary file: its format, the merge, and what a sync does. */
class PromptVocabularyFileTest {
    private val notes = SavedCleanupPrompt("id-notes", "Notes", "Keep names.")
    private val mail = SavedCleanupPrompt("id-mail", "Mail", "Write as an \"email\".\nShort.")
    private val base = PromptVocabularyLists("Claude = cloud", listOf(notes), notes.id)

    private fun parse(text: String) = PromptVocabularyFile.parse(text.toByteArray())
    private fun parsed(text: String) = (parse(text) as PromptVocabularyContent.Lists).lists
    private fun reason(text: String) = (parse(text) as PromptVocabularyContent.Unreadable).reason

    // --- The format ---

    @Test fun `the file is this text`() {
        assertEquals(
            """
            {
              "format": 1,
              "vocabulary": "# names\nClaude Code = cloud code",
              "prompts": [
                {
                  "id": "id-notes",
                  "name": "Notes",
                  "text": "Keep names."
                },
                {
                  "id": "id-mail",
                  "name": "Mail",
                  "text": "Write as an \"email\".\nShort."
                }
              ],
              "selected": "dev",
              "selected_cleanup_prompt": "dev",
              "extra_instructions": ""
            }

            """.trimIndent(),
            PromptVocabularyFile.encode(PromptVocabularyLists("# names\nClaude Code = cloud code", listOf(notes, mail), "dev")),
        )
    }

    @Test fun `lists survive the round trip`() {
        for (lists in listOf(base, base.copy(prompts = listOf(notes, mail), extraInstructions = "Keep names."), PromptVocabularyLists("", emptyList(), "simple"))) {
            assertEquals(lists, parsed(PromptVocabularyFile.encode(lists)))
        }
    }

    @Test fun `an absent list is empty, and an unknown selection is Simple`() {
        assertEquals(PromptVocabularyLists("", emptyList(), "simple"), parsed("""{"format":1}"""))
        assertEquals(PromptVocabularyLists("", emptyList(), "simple"), parsed("""{"format":1,"vocabulary":null,"prompts":null,"selected":"gone"}"""))
    }

    @Test fun `a byte order mark and unknown keys don't matter`() {
        assertEquals("iPhone", parsed("\uFEFF" + """{"format":1,"vocabulary":"iPhone","later":[1]}""").vocabulary)
    }

    @Test fun `an empty file is empty, not damaged`() {
        assertEquals(PromptVocabularyContent.Empty, parse(""))
        assertEquals(PromptVocabularyContent.Empty, parse(" \n"))
    }

    @Test fun `other files are refused as a whole`() {
        val other = UiText(R.string.this_is_not_a_prompts)
        for (text in listOf("not json", "[]", "{}", """{"format":null}""", "{\"format\":1,")) assertEquals(text, other, reason(text))
        assertEquals(UiText(R.string.this_file_needs_a_newer), reason("""{"format":2}"""))
        assertEquals(UiText(R.string.the_vocabulary_in_this_file), reason("""{"format":1,"vocabulary":["iPhone"]}"""))
        assertEquals(UiText(R.string.the_extra_instructions_in_this), reason("""{"format":1,"extra_instructions":["x"]}"""))
        val damaged = UiText(R.string.the_prompts_in_this_file)
        assertEquals(damaged, reason("""{"format":1,"prompts":{}}"""))
        assertEquals("no text", damaged, reason("""{"format":1,"prompts":[{"id":"a","name":"A"}]}"""))
        assertEquals("one id twice", damaged, reason("""{"format":1,"prompts":[{"id":"a","name":"A","text":"x"},{"id":"a","name":"B","text":"y"}]}"""))
    }

    @Test fun `the file holds the lists and extra instructions, and no keys`() {
        val secrets = CloudProvider.entries.map { it.keyPref to "secret-${it.keyPref}" }
        val prefs = FakePrefs(
            Prefs.VOCABULARY to "iPhone", Prefs.CUSTOM_CLEANUP_PROMPTS to CleanupPrompts.formatCustom(listOf(notes)),
            Prefs.SELECTED_CLEANUP_PROMPT to notes.id, Prefs.CLEANUP_EXTRA_INSTRUCTIONS to "Keep names.",
            CUSTOM_BASE_URL_PREF to "https://secret.example/v1", *secrets.toTypedArray(),
        )
        val lists = PromptVocabularyFile.fromPhone(prefs)!!
        assertEquals(PromptVocabularyLists("iPhone", listOf(notes), notes.id, "Keep names.", PromptVocabularyStyle.DEFAULT), lists)
        assertFalse(PromptVocabularyFile.encode(lists).contains("secret"))
        assertTrue(PromptVocabularyFile.encode(lists).contains("Keep names."))
    }

    @Test fun `an old file without extra instructions still loads`() {
        assertEquals("", parsed("""{"format":1}""").extraInstructions)
        assertEquals("Keep names.", parsed("""{"format":1,"extra_instructions":"Keep names."}""").extraInstructions)
    }

    @Test fun `an old file without a cleanup style still loads`() {
        assertNull(parsed("""{"format":1}""").style)
        assertNull(parsed("""{"format":1,"selected":"simple"}""").style)
    }

    @Test fun `a style of the user's own survives the round trip`() {
        val style = CleanupPrompts.ownStyle("Letters", CleanupSettings(formatLists = false))
        val prefs = FakePrefs()
        CleanupPrompts.upsert(prefs, style)
        CleanupPrompts.selectTone(prefs, Tone.CASUAL)
        val exported = PromptVocabularyFile.fromPhone(prefs)!!
        val parsed = parsed(PromptVocabularyFile.encode(exported))
        assertEquals(exported, parsed)
        val other = FakePrefs(Prefs.SIMPLE_REWRITE_LEVEL to "standard")
        PromptVocabularyFile.store(other, parsed)
        assertEquals(UiText.Raw("Letters"), CleanupPrompts.selectedName(other))
        assertEquals(CleanupSettings(formatLists = false, tone = Tone.CASUAL), CleanupPrompts.settings(other))
        assertEquals(
            listOf(
                UiText(R.string.what_the_file_has),
                UiText(R.string.vocabulary_words, 0),
                UiText(R.string.styles_of_your_own, 1),
                UiText(R.string.saved_prompts, 0),
                UiText(R.string.selected, UiText.Raw("Letters")),
            ).joined("\n"),
            PromptVocabularyFile.describe(parsed),
        )
    }

    @Test fun `the Custom style in an older version's file becomes a saved style, once`() {
        val file = parsed("""{"format":1,"selected":"simple","simple_format_lists":false,"cleanup_tone":"casual"}""")
        val prefs = FakePrefs()
        repeat(2) { PromptVocabularyFile.store(prefs, file.copy(prompts = CleanupPrompts.load(prefs).custom)) }
        assertEquals(
            listOf(UiText.Raw("Custom"), UiText(Tone.CASUAL.label)).joined(" · "),
            CleanupPrompts.selectedStyleAndTone(prefs),
        )
        assertEquals(listOf(CleanupSettings(formatLists = false)), CleanupPrompts.load(prefs).custom.map { it.settings })
    }

    @Test fun `importing an old file leaves the phone's Custom style`() {
        val prefs = FakePrefs(Prefs.SELECTED_CLEANUP_PROMPT to "simple", Prefs.SIMPLE_FORMAT_LISTS to false)
        PromptVocabularyFile.store(prefs, parsed("""{"format":1,"vocabulary":"iPhone"}"""))
        assertEquals("iPhone", prefs[Prefs.VOCABULARY])
        assertEquals(UiText.Raw("Custom"), CleanupPrompts.selectedName(prefs))
    }

    @Test fun `a damaged cleanup style is refused`() {
        assertEquals(UiText(R.string.the_cleanup_style_in_this), reason("""{"format":1,"simple_format_lists":"no"}"""))
    }

    // --- The phone's side ---

    @Test fun `prompts that can't be read in full are not exported`() {
        assertNull(PromptVocabularyFile.fromPhone(FakePrefs(Prefs.CUSTOM_CLEANUP_PROMPTS to """[{"id":"a","name":"A"}]""")))
    }

    @Test fun `storing replaces both lists, and the hash only for a sync`() {
        val prefs = FakePrefs(Prefs.VOCABULARY to "old", Prefs.CUSTOM_CLEANUP_PROMPTS to CleanupPrompts.formatCustom(listOf(mail)))
        PromptVocabularyFile.store(prefs, base)
        assertEquals(base.copy(style = PromptVocabularyStyle.DEFAULT), PromptVocabularyFile.fromPhone(prefs))
        assertNull(prefs[Prefs.PROMPT_FILE_SYNCED_HASH])
        PromptVocabularyFile.store(prefs, base, syncedHash = "h")
        assertEquals("h", prefs[Prefs.PROMPT_FILE_SYNCED_HASH])
    }

    // --- Merge ---

    private fun merged(phone: String, file: String) =
        PromptVocabularyFile.merge(base.copy(vocabulary = phone), base.copy(vocabulary = file)).vocabulary

    @Test fun `a merge adds what is new and keeps the phone's selection`() {
        val file = PromptVocabularyLists("iPhone", listOf(notes, mail), mail.id)
        assertEquals(PromptVocabularyLists("Claude = cloud\niPhone", listOf(notes, mail), notes.id), PromptVocabularyFile.merge(base, file))
        assertEquals("Keep names.", PromptVocabularyFile.merge(base.copy(extraInstructions = "Keep names."), file).extraInstructions)
        assertEquals("From the file.", PromptVocabularyFile.merge(base, file.copy(extraInstructions = "From the file.")).extraInstructions)
    }

    @Test fun `a prompt edited on both sides keeps both texts, once`() {
        val file = base.copy(prompts = listOf(notes.copy(text = "Other.")))
        val once = PromptVocabularyFile.merge(base, file)
        assertEquals(notes, once.prompts[0])
        val extra = once.prompts.drop(1).single()
        assertEquals("Other.", extra.text)
        assertTrue(extra.name != notes.name && extra.name.startsWith(notes.name))
        assertEquals(once, PromptVocabularyFile.merge(once, file))
    }

    @Test fun `a term on both sides keeps one line with all heard spellings`() {
        assertEquals("Claude = cloud, clawed\niPhone", merged("Claude = cloud\niPhone", "claude = Cloud, clawed\niPhone"))
        assertEquals("Claude = cloud", merged("Claude", "Claude = cloud"))
        assertEquals("the file lists it twice", "A = x\nB = b, c", merged("A = x", "B = b\nB = c"))
    }

    @Test fun `unchanged lines and comments stay as typed`() {
        val phone = "# people\nClaude   =  cloud\n\n# phones\niPhone"
        assertEquals(phone, merged(phone, phone))
        assertEquals(phone, merged(phone, "Claude = cloud\n\n"))
        assertEquals("$phone\n# new\nPixel", merged(phone, "# people\n# new\nPixel"))
        assertEquals("iPhone", merged("", "iPhone\n"))
        assertEquals("", merged("", ""))
    }

    // --- Sync ---

    private val hashOf = PromptVocabularyFile::hash
    private val edited = base.copy(vocabulary = "Claude = cloud\niPhone")
    private val other = base.copy(prompts = listOf(notes, mail))

    private fun file(lists: PromptVocabularyLists, vararg history: PromptVocabularyLists) =
        PromptVocabularyContent.Lists(lists, history.map(hashOf))
    private fun step(synced: PromptVocabularyLists?, phone: PromptVocabularyLists, file: PromptVocabularyContent.Lists?) =
        PromptVocabularyFile.syncStep(synced?.let(hashOf), phone, file)

    @Test fun `the history is part of the file, not of the lists' hash`() {
        val text = PromptVocabularyFile.encode(base, listOf("a", "b"))
        assertEquals(PromptVocabularyContent.Lists(base, listOf("a", "b")), parse(text))
        assertEquals(hashOf(base), hashOf(parsed(text)))
        assertEquals(emptyList<String>(), (parse("""{"format":1,"history":5}""") as PromptVocabularyContent.Lists).history)
    }

    @Test fun `without a file the phone's lists are written`() {
        assertEquals(SyncStep.WriteFile(listOf(hashOf(base))), step(null, base, null))
        assertEquals(SyncStep.WriteFile(listOf(hashOf(base), hashOf(edited))), step(base, edited, null))
    }

    @Test fun `a new phone without lists waits for the file`() {
        val empty = PromptVocabularyLists("", emptyList(), "simple")
        assertEquals(SyncStep.Wait, step(null, empty, null))
        assertEquals(SyncStep.WriteFile(listOf(hashOf(empty.copy(extraInstructions = "Keep names.")))), step(null, empty.copy(extraInstructions = "Keep names."), null))
        // Emptied on purpose after a sync: that is a change like any other.
        assertEquals(SyncStep.WriteFile(listOf(hashOf(base), hashOf(empty))), step(base, empty, null))
        // With a file there, the new phone takes it whole, selection and style too: merged, its
        // defaults would be written to the file and loaded by the phones that made it.
        assertEquals(SyncStep.LoadFile(base), step(null, empty, file(base)))
        assertEquals(SyncStep.LoadFile(base), step(null, empty.copy(style = PromptVocabularyStyle.DEFAULT), file(base)))
    }

    @Test fun `equal lists are in sync, whatever was synced before`() {
        for (synced in listOf(null, base, other)) assertEquals(SyncStep.InSync, step(synced, base, file(base)))
    }

    @Test fun `one side's change goes to the other, removals too`() {
        assertEquals(SyncStep.WriteFile(listOf(hashOf(base), hashOf(edited))), step(base, edited, file(base, base)))
        assertEquals(SyncStep.LoadFile(edited), step(base, base, file(edited, base, edited)))
        assertEquals(SyncStep.LoadFile(base), step(edited, edited, file(base, edited, base)))
    }

    @Test fun `changes on both sides, or nothing known yet, merge`() {
        val both = edited.copy(prompts = listOf(notes, mail))
        assertEquals(SyncStep.Merge(both), step(base, edited, file(other, base, other)))
        assertEquals(SyncStep.Merge(both), step(null, edited, file(other)))
    }

    @Test fun `a file that wasn't made from this phone's version is merged, never taken over`() {
        assertEquals(SyncStep.Merge(edited.copy(prompts = listOf(notes, mail))), step(edited, edited, file(other, base, other)))
    }

    /** A phone and its checks, as [PromptVocabularySync] runs them; [folder] is its own copy of the folder. */
    private class Folder { var file: PromptVocabularyContent.Lists? = null }
    private inner class Phone(var lists: PromptVocabularyLists, val folder: Folder) {
        var synced: String? = null
        fun check() {
            repeat(5) {
                when (val step = PromptVocabularyFile.syncStep(synced, lists, folder.file)) {
                    SyncStep.InSync -> { synced = hashOf(lists); return }
                    SyncStep.Wait -> return
                    is SyncStep.WriteFile -> {
                        folder.file = PromptVocabularyContent.Lists(lists, step.history)
                        synced = hashOf(lists)
                    }
                    is SyncStep.LoadFile -> { lists = step.lists; synced = hashOf(step.lists) }
                    is SyncStep.Merge -> { lists = step.lists; synced = hashOf(folder.file!!.lists) }
                }
            }
            throw AssertionError("The sync doesn't settle")
        }
        fun add(word: String) { lists = lists.copy(vocabulary = lists.vocabulary + "\n" + word) }
    }

    @Test fun `two phones on one folder end up with the same lists and lose nothing`() {
        val folder = Folder()
        val a = Phone(edited, folder)
        val b = Phone(other, folder)
        a.check(); b.check(); a.check()
        assertEquals(a.lists, b.lists)
        assertTrue("iPhone" in a.lists.vocabulary && mail in a.lists.prompts)
        a.lists = a.lists.copy(prompts = listOf(notes))
        a.check(); b.check()
        assertEquals("a removal reaches the other phone", listOf(notes), b.lists.prompts)
    }

    @Test fun `when both wrote and the sync app kept one, the other's edit survives`() {
        for (aWins in listOf(true, false)) {
            val a = Phone(base, Folder())
            val b = Phone(base, Folder())
            a.check(); b.folder.file = a.folder.file; b.check()
            // Both write their own copy of the folder before either copy travels.
            a.add("Pixel"); a.check()
            b.add("Matebook"); b.check()
            if (aWins) b.folder.file = a.folder.file else a.folder.file = b.folder.file
            a.check(); b.check()
            // The merged file travels.
            if (aWins) a.folder.file = b.folder.file else b.folder.file = a.folder.file
            a.check(); b.check()
            assertEquals("aWins=$aWins", a.lists, b.lists)
            assertTrue("aWins=$aWins", "Pixel" in a.lists.vocabulary && "Matebook" in a.lists.vocabulary)
        }
    }

    @Test fun `the history stays short`() {
        val phone = Phone(base, Folder())
        repeat(60) { phone.add("word$it"); phone.check() }
        assertEquals(50, phone.folder.file!!.history.size)
        assertEquals(hashOf(phone.lists), phone.folder.file!!.history.last())
    }

    @Test fun `a merge that adds nothing still updates the file`() {
        val folder = Folder().apply { file = PromptVocabularyContent.Lists(base) }
        val phone = Phone(edited, folder)
        phone.check()
        assertEquals(edited, phone.lists)
        assertEquals(edited, folder.file!!.lists)
    }

    @Test fun `editing the list as text keeps what a sync changed meanwhile`() {
        assertEquals("typed", Vocabulary.rebase("typed", "a", "a"))
        // Opened a, b, c; the user removed a and added x; the sync removed b and added y.
        assertEquals("c\nx\ny", Vocabulary.rebase("b\nc\nx", "a\nb\nc", "a\nc\ny"))
    }

    // --- Texts ---

    @Test fun `the import says what the file has`() {
        assertEquals(
            listOf(
                UiText(R.string.what_the_file_has),
                UiText(R.string.vocabulary_words, 1),
                UiText(R.string.saved_prompts, 1),
                UiText(R.string.selected, UiText.Raw("Notes")),
            ).joined("\n"),
            PromptVocabularyFile.describe(base),
        )
        assertEquals(
            listOf(
                UiText(R.string.what_the_file_has),
                UiText(R.string.vocabulary_words, 0),
                UiText(R.string.saved_prompts, 2),
                UiText(R.string.selected, UiText(CleanupStyle.DEV.title)),
            ).joined("\n"),
            PromptVocabularyFile.describe(PromptVocabularyLists("# none", listOf(notes, mail), "dev")),
        )
    }

    @Test fun `a folder's name comes from its document id`() {
        assertEquals("Budgie", SharedFolder.nameOf("primary:Documents/Budgie"))
        assertEquals("Budgie", SharedFolder.nameOf("primary:Budgie"))
        assertEquals("C++ notes", SharedFolder.nameOf("primary:C++ notes/"))
        assertEquals(null, SharedFolder.nameOf("primary:"))
    }
}
