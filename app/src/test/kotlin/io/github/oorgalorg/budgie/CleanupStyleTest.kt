package io.github.oorgalorg.budgie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CleanupStyleTest {
    private fun compose(settings: CleanupSettings) = CleanupComposer.compose(settings)

    /** Every combination of the settings. */
    private val all: List<CleanupSettings> = Wording.entries.flatMap { wording ->
        Tone.entries.flatMap { tone ->
            (0 until 256).map { bits ->
                fun on(bit: Int) = bits shr bit and 1 == 1
                CleanupSettings(wording, tone, on(0), on(1), on(2), on(3), on(4), on(5), on(6), on(7))
            }
        }
    }

    // --- The prompt ---

    @Test fun `Everyday and Dev are the composer output`() {
        assertEquals(compose(CleanupStyle.EVERYDAY.settings), PostProcessor.SIMPLE_PROMPT)
        assertEquals(compose(CleanupStyle.DEV.settings), PostProcessor.DEV_PROMPT)
        assertTrue(PostProcessor.KEEP_LANGUAGE in PostProcessor.SIMPLE_PROMPT)
        assertTrue(PostProcessor.DEV_PROMPT.endsWith(PostProcessor.TECHNICAL_KEEP_LANGUAGE))
    }

    @Test fun `every prompt has one version of each rule`() {
        for (settings in all) {
            val text = compose(settings)
            assertTrue(PostProcessor.REPAIR_RULE in text)
            assertFalse("  " in text)
            val flipped = listOf(
                settings.copy(removeFillers = !settings.removeFillers),
                settings.copy(dropRestarts = !settings.dropRestarts),
                settings.copy(keepCorrections = !settings.keepCorrections),
                settings.copy(formatLists = !settings.formatLists),
                settings.copy(punctuation = !settings.punctuation),
            )
            for (other in flipped) assertNotEquals("$settings and $other", text, compose(other))
        }
    }

    @Test fun `every style but Quick fix has four tones`() {
        for (style in CleanupStyle.entries) {
            val prompts = Tone.entries.map { compose(style.settings.copy(tone = it)) }.toSet()
            assertEquals(style.name, if (style == CleanupStyle.QUICK_FIX) 1 else 4, prompts.size)
            assertEquals(style != CleanupStyle.QUICK_FIX, style.settings.takesTone)
        }
    }

    @Test fun `where the words stay, a tone replaces single words and never asks for other sentences`() {
        for (tone in Tone.entries - Tone.MINE) {
            val keep = compose(CleanupSettings(tone = tone))
            val mine = compose(CleanupSettings())
            val polish = compose(CleanupSettings(Wording.POLISH, tone))
            assertNotEquals(mine, keep)
            assertNotEquals(keep, polish)
            assertNotEquals(compose(CleanupSettings(Wording.POLISH)), polish)
        }
    }

    @Test fun `without the punctuation fix the model is told to leave punctuation, unless it writes new sentences`() {
        val plain = CleanupSettings(punctuation = false)
        assertNotEquals(compose(CleanupSettings()), compose(plain))
        assertNotEquals(compose(plain), compose(plain.copy(questionMarks = false)))
        assertNotEquals(compose(plain), compose(plain.copy(wording = Wording.POLISH)))
    }

    @Test fun `the technical rules come with their examples and keep the language last`() {
        val dev = PostProcessor.DEV_PROMPT
        assertTrue(PostProcessor.TECHNICAL_RULES in dev && PostProcessor.TECHNICAL_EXAMPLES in dev)
        assertTrue(dev.endsWith(PostProcessor.TECHNICAL_KEEP_LANGUAGE))
        assertFalse(PostProcessor.TECHNICAL_RULES in PostProcessor.SIMPLE_PROMPT)
    }

    @Test fun `a translation drops the rule to keep the language from every prompt and keeps the tone`() {
        for (settings in all) {
            val composed = compose(settings)
            val kept = PostProcessor.withoutKeepLanguageRule(composed)
            val prompt = Translation.prompt(composed, "de", "es")
            assertTrue(settings.toString(), "\n\n$kept\n\n" in prompt)
            assertNotEquals(settings.toString(), composed, kept)
        }
        val formal = compose(CleanupSettings(Wording.POLISH, Tone.FORMAL))
        val translated = Translation.prompt(formal, "de", "es")
        assertTrue(PostProcessor.withoutKeepLanguageRule(formal) in translated)
        assertNotEquals(formal, compose(CleanupSettings(Wording.POLISH, Tone.MINE)))
    }

    // --- Presets and Custom ---

    @Test fun `each style is found by its settings, and every other combination is none`() {
        for (style in CleanupStyle.entries) assertEquals(style, style.settings.style())
        assertEquals(6, CleanupStyle.entries.map { compose(it.settings) }.toSet().size)
        // Settings are a style exactly when they give its prompt in their tone.
        val prompts = Tone.entries.associateWith { tone -> CleanupStyle.entries.associateBy { compose(it.settings.copy(tone = tone)) } }
        for (settings in all.filter { it.wording != Wording.MINIMAL }) {
            assertEquals(settings.toString(), prompts.getValue(settings.tone)[compose(settings)], settings.style())
        }
    }

    @Test fun `Rewrite picked in Advanced before there was a style for it is now Reworked`() {
        val prefs = FakePrefs("selected_cleanup_prompt" to "simple", "simple_rewrite_level" to "rewrite", "cleanup_tone" to "professional")
        assertEquals(
            listOf(UiText(CleanupStyle.REWORKED.title), UiText(Tone.PROFESSIONAL.label)).joined(" · "),
            CleanupPrompts.selectedStyleAndTone(prefs),
        )
        CleanupPrompts.migratePrefs(prefs)
        assertTrue(CleanupPrompts.load(prefs).custom.isEmpty())
    }

    // --- Compact ---

    @Test fun `Compact comes in two lengths, both with every tone`() {
        for (settings in all.filter { it.wording == Wording.MINIMAL }) {
            assertEquals(settings.toString(), settings.copy(wording = Wording.SHORTEN).style(), settings.style())
        }
        val compact = CleanupStyle.COMPACT.settings
        val prompts = Wording.COMPACT.flatMap { length -> Tone.entries.map { compose(compact.copy(wording = length, tone = it)) } }
        assertEquals(8, prompts.toSet().size)
        // Fragments and "complete sentences" would contradict each other.
        for (tone in Tone.entries) {
            assertNotEquals(
                compose(compact.copy(wording = Wording.SHORTEN, tone = tone)),
                compose(compact.copy(wording = Wording.MINIMAL, tone = tone)),
            )
        }
    }

    @Test fun `the length stays with Compact, in use or not`() {
        val prefs = FakePrefs()
        CleanupPrompts.migratePrefs(prefs)
        CleanupPrompts.setCompactLength(prefs, Wording.MINIMAL)
        assertEquals(UiText(CleanupStyle.EVERYDAY.title), CleanupPrompts.selectedName(prefs))
        assertEquals(Wording.KEEP, CleanupPrompts.settings(prefs).wording)
        CleanupPrompts.selectTone(prefs, Tone.FORMAL)
        CleanupPrompts.selectStyle(prefs, CleanupStyle.COMPACT)
        val minimal = CleanupStyle.COMPACT.settings.copy(wording = Wording.MINIMAL, tone = Tone.FORMAL)
        assertEquals(
            listOf(UiText(CleanupStyle.COMPACT.title), UiText(Tone.FORMAL.label)).joined(" · "),
            CleanupPrompts.selectedStyleAndTone(prefs),
        )
        assertEquals(compose(minimal), CleanupPrompts.selectedText(prefs))
        assertEquals(compose(minimal), CleanupPrompts.options(prefs).single { it.selected }.text)

        CleanupPrompts.setCompactLength(prefs, Wording.SHORTEN)
        assertEquals(compose(minimal.copy(wording = Wording.SHORTEN)), CleanupPrompts.selectedText(prefs))
        CleanupPrompts.changeSettings(prefs, minimal)
        assertEquals(Wording.MINIMAL, CleanupPrompts.compactLength(prefs))
        CleanupPrompts.selectStyle(prefs, CleanupStyle.POLISHED)
        assertEquals(Wording.MINIMAL, CleanupPrompts.compactLength(prefs))
        assertEquals("unknown", Wording.SHORTEN, CleanupPrompts.compactLength(FakePrefs(Prefs.COMPACT_LENGTH to "polished")))
    }

    @Test fun `a saved prompt stays in use when the length changes`() {
        val prefs = FakePrefs()
        CleanupPrompts.migratePrefs(prefs)
        CleanupPrompts.selectStyle(prefs, CleanupStyle.COMPACT)
        CleanupPrompts.upsert(prefs, SavedCleanupPrompt("p1", "Mine", "Write as notes."))
        CleanupPrompts.setCompactLength(prefs, Wording.MINIMAL)
        assertEquals(UiText.Raw("Mine"), CleanupPrompts.selectedName(prefs))
    }

    @Test fun `settings round-trip through their pref, and anything else is no settings`() {
        for (settings in all) assertEquals(settings, CleanupSettings.parse(settings.encode()))
        for (bad in listOf(null, "", "standard,mine", "standard,mine,1,1,1,1,1,1,0,x", "standard,mine,1,1,1,1,1,1,0,0,0")) {
            assertNull(bad, CleanupSettings.parse(bad))
        }
    }

    @Test fun `a style of the user's own is used like a preset, and a preset leaves it as it is`() {
        val prefs = FakePrefs()
        CleanupPrompts.migratePrefs(prefs)
        val settings = CleanupStyle.POLISHED.settings.copy(formatLists = false)
        CleanupPrompts.upsert(prefs, CleanupPrompts.ownStyle("Letters", settings.copy(tone = Tone.FORMAL), "own"))
        assertEquals(
            listOf(UiText.Raw("Letters"), UiText(Tone.MINE.label)).joined(" · "),
            CleanupPrompts.selectedStyleAndTone(prefs),
        )
        assertEquals("own", CleanupPrompts.selectedId(prefs))
        assertEquals(compose(settings), CleanupPrompts.selectedText(prefs))
        for (style in CleanupStyle.entries) {
            CleanupPrompts.selectStyle(prefs, style)
            assertEquals(UiText(style.title), CleanupPrompts.selectedName(prefs))
            assertEquals(style.settings, CleanupPrompts.settings(prefs))
            assertEquals(compose(style.settings), CleanupPrompts.selectedText(prefs))
        }
        // It goes with the tone in use, not the one it was made in.
        CleanupPrompts.selectTone(prefs, Tone.CASUAL)
        CleanupPrompts.selectId(prefs, "own")
        assertEquals(compose(settings.copy(tone = Tone.CASUAL)), CleanupPrompts.selectedText(prefs))
        // A change counts at once, and a deleted one gives way to the preset before it.
        CleanupPrompts.upsert(prefs, CleanupPrompts.ownStyle("Letters", settings.copy(technical = true), "own"))
        assertEquals(compose(settings.copy(technical = true, tone = Tone.CASUAL)), CleanupPrompts.selectedText(prefs))
        CleanupPrompts.delete(prefs, "own")
        assertEquals(UiText(CleanupStyle.COMPACT.title), CleanupPrompts.selectedName(prefs))
    }

    @Test fun `Custom of an older version becomes a saved style, in use or remembered`() {
        val own = CleanupSettings(formatLists = false)
        val live = FakePrefs("selected_cleanup_prompt" to "simple", "simple_format_lists" to false, "cleanup_tone" to "casual")
        val sentBefore = CleanupPrompts.selectedText(live)
        CleanupPrompts.migratePrefs(live)
        assertEquals(
            listOf(UiText.Raw("Custom"), UiText(Tone.CASUAL.label)).joined(" · "),
            CleanupPrompts.selectedStyleAndTone(live),
        )
        assertEquals(sentBefore, CleanupPrompts.selectedText(live))
        assertEquals(listOf("custom" to own), CleanupPrompts.load(live).custom.map { it.id to it.settings })
        CleanupPrompts.delete(live, "custom")
        assertEquals(
            listOf(UiText(CleanupStyle.EVERYDAY.title), UiText(Tone.CASUAL.label)).joined(" · "),
            CleanupPrompts.selectedStyleAndTone(live),
        )

        val kept = FakePrefs(
            "selected_cleanup_prompt" to "simple", "simple_rewrite_level" to "polished", "cleanup_custom_style" to own.encode(),
        )
        CleanupPrompts.migratePrefs(kept)
        CleanupPrompts.migratePrefs(kept)
        assertEquals(UiText(CleanupStyle.POLISHED.title), CleanupPrompts.selectedName(kept))
        assertEquals("only once", listOf(own), CleanupPrompts.load(kept).custom.map { it.settings })
        assertNull(kept[Prefs.CLEANUP_CUSTOM_STYLE])

        // A saved prompt in use stays in use, and a name that is taken gets a number.
        val prompt = FakePrefs(
            "selected_cleanup_prompt" to "a", "simple_format_lists" to false,
            "custom_cleanup_prompts" to """[{"id":"a","name":"Custom","text":"Write as notes."}]""",
        )
        CleanupPrompts.migratePrefs(prompt)
        assertEquals("Write as notes.", CleanupPrompts.selectedText(prompt))
        assertEquals(listOf("Custom", "Custom 2"), CleanupPrompts.load(prompt).custom.map { it.name })
    }

    @Test fun `the tone is its own choice and stays when the style changes`() {
        val prefs = FakePrefs()
        CleanupPrompts.migratePrefs(prefs)
        assertEquals(
            listOf(UiText(CleanupStyle.EVERYDAY.title), UiText(Tone.MINE.label)).joined(" · "),
            CleanupPrompts.selectedStyleAndTone(prefs),
        )
        CleanupPrompts.upsert(prefs, CleanupPrompts.ownStyle("Own", CleanupSettings(removeFillers = false), "own"))
        CleanupPrompts.selectTone(prefs, Tone.CASUAL)
        assertEquals(
            listOf(UiText.Raw("Own"), UiText(Tone.CASUAL.label)).joined(" · "),
            CleanupPrompts.selectedStyleAndTone(prefs),
        )
        for (style in CleanupStyle.entries) {
            CleanupPrompts.selectStyle(prefs, style)
            assertEquals(UiText(style.title), CleanupPrompts.selectedName(prefs))
            assertEquals(compose(style.settings.copy(tone = Tone.CASUAL)), CleanupPrompts.selectedText(prefs))
        }
        assertEquals(
            listOf(UiText(CleanupStyle.DEV.title), UiText(Tone.CASUAL.label)).joined(" · "),
            CleanupPrompts.selectedStyleAndTone(prefs),
        )
        CleanupPrompts.selectStyle(prefs, CleanupStyle.QUICK_FIX)
        assertEquals(listOf(UiText(CleanupStyle.QUICK_FIX.title)).joined(" · "), CleanupPrompts.selectedStyleAndTone(prefs))
        // A style of the user's own comes back in the tone in use, not in the one it was left with.
        CleanupPrompts.selectTone(prefs, Tone.FORMAL)
        CleanupPrompts.selectId(prefs, "own")
        assertEquals(CleanupSettings(tone = Tone.FORMAL, removeFillers = false), CleanupPrompts.settings(prefs))
        CleanupPrompts.upsert(prefs, SavedCleanupPrompt("p1", "Mine", "Write as notes."))
        assertEquals(listOf(UiText.Raw("Mine")).joined(" · "), CleanupPrompts.selectedStyleAndTone(prefs))
        assertEquals("Write as notes.", CleanupPrompts.selectedText(prefs))
    }

    @Test fun `Professional of 2_0_0-beta_1 is now Polished in a professional tone`() {
        val prefs = FakePrefs(
            "selected_cleanup_prompt" to "simple", "simple_rewrite_level" to "polished", "cleanup_tone" to "professional",
        )
        CleanupPrompts.migratePrefs(prefs)
        assertEquals(
            listOf(UiText(CleanupStyle.POLISHED.title), UiText(Tone.PROFESSIONAL.label)).joined(" · "),
            CleanupPrompts.selectedStyleAndTone(prefs),
        )
        assertTrue(CleanupPrompts.load(prefs).custom.isEmpty())
    }

    @Test fun `Dev keeps the id that older versions and the shared file know`() {
        val prefs = FakePrefs()
        CleanupPrompts.selectStyle(prefs, CleanupStyle.DEV)
        assertEquals(CleanupPrompts.DEV, prefs[Prefs.SELECTED_CLEANUP_PROMPT])
    }

    @Test fun `a saved prompt is sent as written, and the style returns after it`() {
        val prefs = FakePrefs()
        CleanupPrompts.migratePrefs(prefs)
        CleanupPrompts.selectStyle(prefs, CleanupStyle.POLISHED)
        CleanupPrompts.upsert(prefs, SavedCleanupPrompt("p1", "Mine", "Write as notes."))
        assertEquals(UiText.Raw("Mine"), CleanupPrompts.selectedName(prefs))
        assertEquals("Write as notes.", CleanupPrompts.selectedText(prefs))
        CleanupPrompts.delete(prefs, "p1")
        assertEquals(UiText(CleanupStyle.POLISHED.title), CleanupPrompts.selectedName(prefs))
    }

    // --- Settings of 1.13.1 ---

    @Test fun `the levels and switches of 1_13_1 carry over`() {
        fun upgraded(vararg stored: Pair<String, Any>) =
            FakePrefs("selected_cleanup_prompt" to "simple", *stored).also { CleanupPrompts.migratePrefs(it) }
        for (level in listOf("light", "standard", "unknown")) {
            assertEquals(level, UiText(CleanupStyle.EVERYDAY.title), CleanupPrompts.selectedName(upgraded("simple_rewrite_level" to level)))
        }
        val polished = CleanupPrompts.settings(upgraded("simple_rewrite_level" to "polished"))
        assertEquals(CleanupSettings(Wording.POLISH, Tone.MINE), polished)

        val switched = upgraded("simple_remove_fillers" to false, "simple_spoken_punctuation" to true)
        assertEquals(UiText.Raw("Custom"), CleanupPrompts.selectedName(switched))
        assertEquals(CleanupSettings(removeFillers = false, spokenPunctuation = true), CleanupPrompts.settings(switched))

        // Dev ignored the switches; they are Custom now, and Dev stays selected.
        val dev = FakePrefs("selected_cleanup_prompt" to "dev", "simple_format_lists" to false)
        CleanupPrompts.migratePrefs(dev)
        assertEquals(UiText(CleanupStyle.DEV.title), CleanupPrompts.selectedName(dev))
        assertEquals(listOf(CleanupSettings(formatLists = false)), CleanupPrompts.load(dev).custom.map { it.settings })
    }

    // --- The example in the style editor ---

    @Test fun `with everything off the example is what was said`() {
        val off = CleanupSettings(
            punctuation = false, questionMarks = false, dropRestarts = false, keepCorrections = false, removeFillers = false, formatLists = false,
        )
        assertEquals(StyleExample.said(off), StyleExample.result(off))
        val everyday = StyleExample.result(CleanupSettings())
        assertNotEquals(StyleExample.said(CleanupSettings()), everyday)
        assertTrue("- " in everyday)
    }

    @Test fun `every setting shows in the example, whatever the others are`() {
        for (settings in all) {
            val shown = StyleExample.result(settings)
            val flipped = listOf(
                settings.copy(questionMarks = !settings.questionMarks), settings.copy(dropRestarts = !settings.dropRestarts),
                settings.copy(keepCorrections = !settings.keepCorrections), settings.copy(removeFillers = !settings.removeFillers),
                settings.copy(formatLists = !settings.formatLists), settings.copy(spokenPunctuation = !settings.spokenPunctuation),
                settings.copy(technical = !settings.technical), settings.copy(punctuation = !settings.punctuation),
            )
            // Rewritten sentences are punctuated either way (CleanupComposer).
            for (other in if (settings.wording == Wording.KEEP) flipped else flipped.dropLast(1)) {
                assertNotEquals("$settings and $other", shown, StyleExample.result(other))
            }
            assertEquals(Wording.entries.size, Wording.entries.map { StyleExample.result(settings.copy(wording = it)) }.toSet().size)
        }
    }

    // --- Extra instructions ---

    @Test fun `empty extra instructions add nothing`() {
        val prefs = FakePrefs()
        CleanupPrompts.migratePrefs(prefs)
        prefs.edit().put(Prefs.CLEANUP_EXTRA_INSTRUCTIONS, "   ").apply()
        val everyday = compose(CleanupStyle.EVERYDAY.settings)
        assertEquals(everyday, CleanupPrompts.requestPrompt(prefs, null))
        assertEquals("$everyday\n\nSpell Budgie.", CleanupPrompts.requestPrompt(prefs, "Spell Budgie."))
    }

    @Test fun `extra instructions follow the prompt and the vocabulary hint, before the translate instruction`() {
        val prefs = FakePrefs()
        CleanupPrompts.migratePrefs(prefs)
        prefs.edit().put(Prefs.CLEANUP_EXTRA_INSTRUCTIONS, "Keep my emoji.").apply()
        for (style in CleanupStyle.entries) {
            CleanupPrompts.selectStyle(prefs, style)
            val sent = CleanupPrompts.requestPrompt(prefs, "Spell Budgie.")
            assertEquals("${compose(style.settings)}\n\nSpell Budgie.\n\nKeep my emoji.", sent)
            val prompt = Translation.prompt(sent, "de", "es")
            val closing = Translation.prompt("x", "de", "es").substringAfterLast("\n\n")
            assertTrue(prompt.indexOf("Keep my emoji.") < prompt.lastIndexOf(closing))
            assertTrue(prompt.endsWith(closing))
        }
        CleanupPrompts.upsert(prefs, SavedCleanupPrompt("p1", "Mine", "Write as notes."))
        assertEquals("Write as notes.\n\nKeep my emoji.", CleanupPrompts.requestPrompt(prefs, null))
    }

    @Test fun `a copied style does not follow later changes`() {
        val prefs = FakePrefs()
        CleanupPrompts.migratePrefs(prefs)
        val copy = compose(CleanupStyle.POLISHED.settings)
        CleanupPrompts.upsert(prefs, SavedCleanupPrompt("copy", "Polished copy", copy))
        CleanupPrompts.selectStyle(prefs, CleanupStyle.EVERYDAY)
        assertNotEquals(copy, CleanupPrompts.selectedText(prefs))
        CleanupPrompts.select(prefs, "copy")
        assertEquals(copy, CleanupPrompts.selectedText(prefs))
    }

    @Test fun `the summary names what a style does`() {
        assertEquals(
            listOf(UiText(Wording.KEEP.label), UiText(R.string.no_filler_words), UiText(R.string.lists)).joined(", "),
            CleanupSettings().summary(),
        )
        assertEquals(
            listOf(
                UiText(Wording.POLISH.label), UiText(R.string.keeps_filler_words),
                UiText(R.string.no_lists), UiText(R.string.technical_terms_in_list),
            ).joined(", "),
            CleanupSettings(Wording.POLISH, Tone.FORMAL, removeFillers = false, formatLists = false, technical = true).summary(),
        )
    }

    @Test fun `wording labels stay with the stored values, and Compact uses the shorter descriptions`() {
        assertEquals(
            listOf("standard", "polished", "rewrite", "shorten", "minimal"),
            Wording.entries.map { it.stored },
        )
        assertEquals(
            listOf(
                R.string.keep_my_words,
                R.string.better_grammar_and_flow,
                R.string.rewrite_as_written_text,
                R.string.short_natural_sentences,
                R.string.as_few_words_as_possible,
            ),
            Wording.entries.map { it.label },
        )
        assertEquals(listOf(R.string.short_natural_sentences, R.string.as_few_words_as_possible), Wording.COMPACT.map { it.label })
        assertEquals(
            listOf(R.string.cuts_rambling_keeps_full_sentences, R.string.cuts_to_a_short_note_fragments),
            Wording.COMPACT.map { it.compactDescription },
        )
        assertEquals(R.string.cuts_rambling_repeats_and_side, Wording.SHORTEN.description)
        assertEquals(Wording.KEEP.description, Wording.KEEP.compactDescription)
    }
}
