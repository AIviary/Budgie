package com.evilknivel.phonewhisper

import org.junit.Assert.*
import org.junit.Test

class VocabularyTest {
    private val vocab = Vocabulary.parse(
        """
        # names
        Claude Code = cloud code, clawed code
        Claude = cloud
        iPhone
        Will
        GPT4 = gpt for
        Ståle = stolen
        """.trimIndent()
    )

    @Test fun `parses terms and heard spellings, skips comments and blanks`() {
        assertEquals(6, vocab.entries.size)
        assertEquals(VocabularyEntry("Claude Code", listOf("cloud code", "clawed code")), vocab.entries[0])
        assertEquals(VocabularyEntry("iPhone"), vocab.entries[2])
        assertTrue(Vocabulary.parse("  \n# only a comment\n").isEmpty)
        assertTrue(Vocabulary.parse(" = nothing").isEmpty)
    }

    @Test fun `replaces heard spellings case-insensitively with the term`() {
        assertEquals("Open Claude Code now", vocab.apply("Open cloud code now"))
        assertEquals("Claude Code and Claude Code", vocab.apply("Clawed Code and cloud   code"))
    }

    @Test fun `longest match wins and replacements don't chain`() {
        // "cloud code" must not become "Claude code" via the shorter "cloud".
        assertEquals("Claude Code", vocab.apply("cloud code"))
        assertEquals("Ask Claude", vocab.apply("Ask cloud"))
    }

    @Test fun `only whole words match`() {
        assertEquals("clouds and cloudy", vocab.apply("clouds and cloudy"))
        assertEquals("encloud", vocab.apply("encloud"))
    }

    @Test fun `bare term casing is enforced only where it carries meaning`() {
        assertEquals("my iPhone", vocab.apply("my iphone"))
        assertEquals("I will go", vocab.apply("I will go"))
        assertEquals("GPT4 and GPT4", vocab.apply("gpt4 and gpt for"))
        assertTrue(Vocabulary.enforcesCase("iPhone"))
        assertTrue(Vocabulary.enforcesCase("GPT4"))
        assertFalse(Vocabulary.enforcesCase("Will"))
        assertFalse(Vocabulary.enforcesCase("Claude"))
    }

    @Test fun `non-latin letters count as word characters`() {
        assertEquals("Ståle came", vocab.apply("stolen came"))
        assertEquals("stolenå", vocab.apply("stolenå"))
    }

    @Test fun `regex characters in spellings are literal`() {
        val v = Vocabulary.parse("C++ = c plus plus\nNode.js = node js")
        assertEquals("I like C++ and Node.js", v.apply("I like c plus plus and node js"))
        assertEquals("nodexjs", v.apply("nodexjs"))
    }

    @Test fun `prompt hint lists the terms`() {
        assertEquals(
            "Spell these words and names exactly as written here: Claude Code, Claude, iPhone, Will, GPT4, Ståle.",
            vocab.promptHint()
        )
        assertNull(Vocabulary.EMPTY.promptHint())
        assertEquals("unchanged", Vocabulary.EMPTY.apply("unchanged"))
    }

    @Test fun `format writes the same lines parse reads`() {
        val formatted = Vocabulary.format(vocab.entries)
        assertEquals(
            listOf(
                "Claude Code = cloud code, clawed code",
                "Claude = cloud",
                "iPhone",
                "Will",
                "GPT4 = gpt for",
                "Ståle = stolen",
            ),
            formatted.lines()
        )
        assertEquals(vocab.entries, Vocabulary.parse(formatted).entries)
        assertEquals("", Vocabulary.format(emptyList()))
    }

    @Test fun `editor rejects a blank or duplicate term and a repeated heard spelling`() {
        val existing = listOf(VocabularyEntry("Claude Code", listOf("cloud code")))
        assertEquals("Enter the correct spelling", Vocabulary.editorError(existing, null, "  ", emptyList()))
        assertEquals(
            "That spelling is already in the list",
            Vocabulary.editorError(existing, null, "claude code", emptyList())
        )
        assertNull(Vocabulary.editorError(existing, 0, "Claude Code", listOf("cloud code")))
        assertEquals(
            "Each heard spelling can appear only once",
            Vocabulary.editorError(existing, null, "Budgie", listOf("budgy", "Budgy"))
        )
        assertEquals(
            "A heard spelling cannot contain a comma",
            Vocabulary.editorError(existing, null, "Budgie", listOf("budgy, bird"))
        )
        assertNull(Vocabulary.editorError(existing, null, "Budgie", listOf("budgy", "birdy")))
    }

    @Test fun `normalizeEntry drops blank and repeated heard spellings`() {
        assertEquals(
            VocabularyEntry("Claude Code", listOf("cloud code", "clawed code")),
            Vocabulary.normalizeEntry("  Claude Code  ", listOf("cloud code", " ", "clawed code", "Claude Code", "Cloud Code"))
        )
        assertEquals(VocabularyEntry("iPhone"), Vocabulary.normalizeEntry("iPhone", listOf("iPhone")))
    }

    @Test fun `parse caches the last raw vocabulary string`() {
        val raw = "Budgie = budgy\nClaude Code = cloud code"
        val first = Vocabulary.parse(raw)
        val second = Vocabulary.parse(raw)
        assertSame(first, second)
        assertNotSame(first, Vocabulary.parse("Other"))
        assertSame(Vocabulary.EMPTY, Vocabulary.parse("   "))
    }
}
