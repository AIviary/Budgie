package io.github.oorgalorg.budgie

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
        assertTrue(Vocabulary.parse("  \n# only a comment\n").entries.isEmpty())
        assertTrue(Vocabulary.parse(" = nothing").entries.isEmpty())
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

    @Test fun `prompt hint has the terms only, in order, up to the limit`() {
        val v = Vocabulary.parse("# names\nFastHTML = fast html, fast h t m l\n\nnbdev\nHetzner = hetsner")
        val said = "FastHTML nbdev Hetzner"
        val hintAll = v.promptHint(said)!!
        for (entry in listOf("FastHTML = fast html, fast h t m l", "nbdev", "Hetzner = hetsner")) {
            assertTrue(entry, entry in hintAll)
        }
        assertNull(Vocabulary.parse("# only a comment\n\n").promptHint(said))
        val many = Vocabulary.parse((1..Vocabulary.MAX_ENTRIES + 5).joinToString("\n") { "Term$it" })
        val spoken = (1..Vocabulary.MAX_ENTRIES).joinToString(" ") { "Term$it" }
        val hint = many.promptHint(spoken)!!
        assertTrue("Term${Vocabulary.MAX_ENTRIES}" in hint)
        assertFalse("Term${Vocabulary.MAX_ENTRIES + 1}" in hint)
    }

    @Test fun `prompt hint lists the terms and their heard spellings`() {
        val said = "Claude Code Claude iPhone Will GPT4 Ståle"
        val hint = vocab.promptHint(said)!!
        for (entry in listOf(
            "Claude Code = cloud code, clawed code", "Claude = cloud", "iPhone", "Will",
            "GPT4 = gpt for", "Ståle = stolen",
        )) assertTrue(entry, entry in hint)
        assertNull(Vocabulary.EMPTY.promptHint(said))
        assertEquals("unchanged", Vocabulary.EMPTY.apply("unchanged"))
        assertTrue(hint.indexOf("Claude Code") < hint.indexOf("Ståle"))
    }

    @Test fun `prompt hint sends only entries that appear in this transcript`() {
        val v = Vocabulary.parse("Claude = cloud\nHetzner = hetsner\niPhone")
        val cloud = v.promptHint("I told cloud.")!!
        assertTrue("Claude = cloud" in cloud)
        assertFalse("Hetzner" in cloud)
        assertFalse("iPhone" in cloud)
        val claude = v.promptHint("I told Claude.")!!
        assertTrue("Claude = cloud" in claude)
        assertFalse("Hetzner" in claude)
        val phone = v.promptHint("my iphone")!!
        assertTrue("iPhone" in phone)
        assertFalse("Claude" in phone)
        assertNull(v.promptHint("I told his brother."))
        assertEquals("Open Claude Code now", vocab.apply("Open cloud code now"))
    }

    @Test fun `the exact replacer leaves an unrelated word unchanged`() {
        val v = Vocabulary.parse("Claude = cloud")
        assertEquals("I told his brother.", v.apply("I told his brother."))
        assertEquals("I told Claude brother.", v.apply("I told cloud brother."))
    }

    @Test fun `cleanup may not invent a term for an unrelated word`() {
        val v = Vocabulary.parse("Claude = cloud")
        assertEquals("I told his brother.", v.withoutInventedTerms("I told his brother.", "I told Claude brother."))
        assertEquals("I told Claude brother.", v.withoutInventedTerms("I told cloud brother.", "I told Claude brother."))
        assertEquals("I told Claude.", v.withoutInventedTerms("I told Claude.", "I told Claude."))
        assertEquals(
            "I told Claude brother.",
            Vocabulary.EMPTY.withoutInventedTerms("I told his brother.", "I told Claude brother."),
        )
    }

    @Test fun `the everyday word of a short capitals term is not an invented term`() {
        val v = Vocabulary.parse("AM = a m")
        assertEquals("I am going to the store.", v.withoutInventedTerms("going to the store", "I am going to the store."))
        assertEquals("So I am here.", v.withoutInventedTerms("so i was here", "So I am here."))
        // The term itself, written where nothing of it was said, still goes back.
        assertEquals("Tune to the radio.", v.withoutInventedTerms("tune to the radio", "Tune to AM the radio."))
    }

    @Test fun `an invented term goes back and the other cleanup edits stay`() {
        val v = Vocabulary.parse("Claude = cloud")
        assertEquals(
            "I told his brother.",
            v.withoutInventedTerms("i told his brother", "I told Claude brother."),
        )
        assertEquals(
            "Ask Claude about his project.",
            v.withoutInventedTerms("Ask Claude about his project.", "Ask Claude about Claude project."),
        )
        val code = Vocabulary.parse("Claude Code = cloud code")
        assertEquals(
            "I asked his team.",
            code.withoutInventedTerms("i asked his team", "I asked Claude Code team."),
        )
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
        assertEquals(UiText(R.string.enter_the_correct_spelling), Vocabulary.editorError(existing, null, "  ", emptyList()))
        assertEquals(UiText(R.string.the_correct_spelling_cant_start), Vocabulary.editorError(existing, null, "#general", emptyList()))
        assertEquals(
            UiText(R.string.that_spelling_is_already_in),
            Vocabulary.editorError(existing, null, "claude code", emptyList())
        )
        assertNull(Vocabulary.editorError(existing, 0, "Claude Code", listOf("cloud code")))
        assertEquals(
            UiText(R.string.each_heard_spelling_can_appear),
            Vocabulary.editorError(existing, null, "Budgie", listOf("budgy", "Budgy"))
        )
        assertEquals(
            UiText(R.string.a_heard_spelling_cant_contain),
            Vocabulary.editorError(existing, null, "Budgie", listOf("budgy, bird"))
        )
        assertEquals(
            UiText(R.string.each_heard_spelling_can_appear),
            Vocabulary.editorError(existing, null, "Budgie", listOf("bud  gy", "bud gy"))
        )
        assertNull(Vocabulary.editorError(existing, null, "Budgie", listOf("budgy", "birdy")))
    }

    @Test fun `normalizeEntry drops blank and repeated heard spellings`() {
        assertEquals(
            VocabularyEntry("Claude Code", listOf("cloud code", "clawed code")),
            Vocabulary.normalizeEntry("  Claude Code  ", listOf("cloud code", " ", "clawed code", "Claude Code", "Cloud Code"))
        )
        assertEquals(VocabularyEntry("iPhone"), Vocabulary.normalizeEntry("iPhone", listOf("iPhone")))
        assertEquals(
            VocabularyEntry("Budgie", listOf("bud  gy")),
            Vocabulary.normalizeEntry("Budgie", listOf("bud  gy", "bud gy"))
        )
    }

    @Test fun `editing one entry keeps comments and entries past the runtime cap`() {
        val raw = buildString {
            append("# names\n")
            append("Claude Code = cloud code\n")
            append("\n")
            repeat(Vocabulary.MAX_ENTRIES) { append("Word$it\n") }
            append("KeptPastCap = kept past cap")
        }
        val edited = Vocabulary.replaceEntry(raw, 0, VocabularyEntry("Claude Code", listOf("clawed code")))
        assertTrue(edited.startsWith("# names\n"))
        assertTrue("Claude Code = clawed code" in edited)
        assertTrue("\n\nWord0\n" in edited)
        assertTrue(edited.endsWith("KeptPastCap = kept past cap"))
        assertEquals(Vocabulary.MAX_ENTRIES, Vocabulary.parse(edited).entries.size)

        val removed = Vocabulary.removeEntry(edited, 0)
        assertTrue(removed.startsWith("# names\n"))
        assertFalse("Claude Code" in removed)
        assertTrue(removed.endsWith("KeptPastCap = kept past cap"))

        val added = Vocabulary.appendEntry("# keep\niPhone", VocabularyEntry("Budgie", listOf("budgy")))
        assertEquals("# keep\niPhone\nBudgie = budgy", added)
    }

    @Test fun `list edits find entries behind other line endings`() {
        // Pasted text can hold \r\n or a lone \r: each is a line end for the list and for edits.
        val raw = "Budgie = budgy\rClaude Code = cloud code\r\niPhone"
        assertEquals(listOf("Budgie", "Claude Code", "iPhone"), Vocabulary.acceptedEntries(raw).map { it.term })
        val edited = Vocabulary.replaceEntry(raw, 1, VocabularyEntry("Claude Code", listOf("clawed code")))
        assertEquals("Budgie = budgy\nClaude Code = clawed code\niPhone", edited)
        assertEquals("Budgie = budgy\niPhone", Vocabulary.removeEntry(raw, 1))
        assertEquals("Budgie = budgy\nClaude Code = cloud code", Vocabulary.removeEntry(raw, 2))
    }

    @Test fun `parse caches the last raw vocabulary string`() {
        val raw = "Budgie = budgy\nClaude Code = cloud code"
        val first = Vocabulary.parse(raw)
        val second = Vocabulary.parse(raw)
        assertSame(first, second)
        assertNotSame(first, Vocabulary.parse("Other"))
        assertSame(Vocabulary.EMPTY, Vocabulary.parse("   "))
    }

    // --- Added for docs/specs/09-service-and-final-check.md, "Vocabulary" ---

    private fun numbered(count: Int) = (1..count).joinToString("\n") { "Term$it" }

    @Test fun `parse keeps 500 entries, acceptedEntries all of them`() {
        val raw = numbered(Vocabulary.MAX_ENTRIES + 1)
        assertEquals(Vocabulary.MAX_ENTRIES, Vocabulary.parse(raw).entries.size)
        assertEquals("Term500", Vocabulary.parse(raw).entries.last().term)
        assertEquals(501, Vocabulary.acceptedEntries(raw).size)
        val spoken = (1..Vocabulary.MAX_ENTRIES).joinToString(" ") { "Term$it" }
        val hint = Vocabulary.parse(raw).promptHint(spoken)!!
        for (i in 1..500) assertTrue("Term$i", "Term$i" in hint)
        assertFalse("Term501" in hint)
    }

    @Test fun `an entry past the limit is not matched`() {
        val raw = numbered(Vocabulary.MAX_ENTRIES) + "\nBudgie = budgy"
        assertEquals("budgy", Vocabulary.parse(raw).apply("budgy"))
    }

    @Test fun `editor at 500 entries refuses adding and allows editing`() {
        val full = Vocabulary.acceptedEntries(numbered(500))
        assertEquals(UiText(R.string.at_most_words_fit_in, Vocabulary.MAX_ENTRIES), Vocabulary.editorError(full, null, "Budgie", emptyList()))
        assertNull(Vocabulary.editorError(full, 3, "Budgie", listOf("budgy")))
        assertNull(Vocabulary.editorError(full.take(499), null, "Budgie", emptyList()))
    }

    @Test fun `editor messages come in their order`() {
        val full = Vocabulary.acceptedEntries(numbered(500))
        assertEquals(UiText(R.string.enter_the_correct_spelling), Vocabulary.editorError(full, null, "", listOf("a, b")))
        assertEquals(UiText(R.string.the_correct_spelling_cant_contain), Vocabulary.editorError(emptyList(), null, "a=b, c", emptyList()))
        assertEquals(UiText(R.string.the_correct_spelling_cant_contain), Vocabulary.editorError(emptyList(), null, "#a=b", emptyList()))
        assertEquals(UiText(R.string.the_correct_spelling_cant_contain_a), Vocabulary.editorError(emptyList(), null, "#a, b", emptyList()))
        assertEquals(UiText(R.string.the_correct_spelling_cant_start), Vocabulary.editorError(full, null, " #tag", emptyList()))
        assertEquals(UiText(R.string.at_most_words_fit_in, Vocabulary.MAX_ENTRIES), Vocabulary.editorError(full, null, "Term1", listOf("x, y")))
        assertEquals(UiText(R.string.that_spelling_is_already_in), Vocabulary.editorError(full, 0, "TERM2", listOf("x, y")))
        assertNull(Vocabulary.editorError(full, 0, "term1", emptyList()))
        assertEquals(UiText(R.string.a_heard_spelling_cant_contain), Vocabulary.editorError(emptyList(), null, "Budgie", listOf("x, y", "a", "a")))
        assertEquals(UiText(R.string.each_heard_spelling_can_appear), Vocabulary.editorError(emptyList(), null, "Budgie", listOf("a", "A", "x, y")))
        assertNull(Vocabulary.editorError(emptyList(), null, "  Budgie  ", listOf("", "  ", "budgy")))
    }

    @Test fun `the first entry wins a heard spelling claimed twice`() {
        val v = Vocabulary.parse("Alpha = shared\nBeta = shared, beta one")
        assertEquals("Alpha and Beta", v.apply("shared and beta one"))
    }

    @Test fun `a heard spelling split by a line break or several spaces still matches`() {
        assertEquals("Open Claude Code now", vocab.apply("Open cloud\ncode now"))
        assertEquals("Open Claude Code now", vocab.apply("Open cloud \t  code now"))
        assertEquals("Open Claude Code now", vocab.apply("Open CLOUD\r\nCODE now"))
    }

    @Test fun `a spelling stored with extra spaces matches single spaces`() {
        val v = Vocabulary.parse("Claude Code =   cloud    code  ")
        assertEquals("Claude Code", v.apply("cloud code"))
    }

    @Test fun `whole words count digits and accented letters`() {
        val v = Vocabulary.parse("V2 = v two, vee2\nCafe = caf")
        assertEquals("V2 v23 2v2 V2.", v.apply("v2 v23 2v2 v2."))
        assertEquals("Cafe café cafx Cafe", v.apply("caf café cafx caf"))
        assertEquals("V2", v.apply("vee2"))
        assertEquals("vee23", v.apply("vee23"))
    }

    @Test fun `a match whose lower case has another length does not throw`() {
        val v = Vocabulary.parse("Istanbul = istanbul")
        val result = v.apply("İSTANBUL")
        assertTrue(result, result == "İSTANBUL" || result == "Istanbul")
        assertEquals("Istanbul", v.apply("ISTANBUL"))
    }

    @Test fun `parse skips and trims lines as the description says`() {
        assertTrue(Vocabulary.acceptedEntries("= x").isEmpty())
        assertTrue(Vocabulary.acceptedEntries("  =x, y").isEmpty())
        assertEquals(listOf(VocabularyEntry("Term")), Vocabulary.acceptedEntries("Term ="))
        assertEquals(listOf(VocabularyEntry("Term", listOf("t"))), Vocabulary.acceptedEntries("Term = Term, t"))
        assertEquals(listOf(VocabularyEntry("Term", listOf("term"))), Vocabulary.acceptedEntries("Term = term"))
        assertEquals(listOf(VocabularyEntry("Term", listOf("a", "b", "a"))), Vocabulary.acceptedEntries("  Term = a, , b ,a  "))
        assertEquals(listOf(VocabularyEntry("Term", listOf("a = b"))), Vocabulary.acceptedEntries("Term = a = b"))
        assertTrue(Vocabulary.acceptedEntries("#x").isEmpty())
        assertTrue(Vocabulary.acceptedEntries("   # x = y").isEmpty())
        assertEquals(listOf(VocabularyEntry("A#b")), Vocabulary.acceptedEntries("A#b"))
        assertTrue(Vocabulary.acceptedEntries(null).isEmpty())
        assertTrue(Vocabulary.acceptedEntries(" \n ").isEmpty())
    }

    @Test fun `replaceEntry past the last entry appends`() {
        val raw = "# names\nBudgie = budgy\n"
        assertEquals("# names\nBudgie = budgy\nClaude = cloud", Vocabulary.replaceEntry(raw, 1, VocabularyEntry("Claude", listOf("cloud"))))
        assertEquals("Claude", Vocabulary.replaceEntry(null, 0, VocabularyEntry("Claude")))
    }

    @Test fun `removeEntry past the last entry changes nothing`() {
        val raw = "# names\nBudgie = budgy\n\n"
        assertEquals(raw, Vocabulary.removeEntry(raw, 1))
        assertEquals("", Vocabulary.removeEntry(null, 0))
        assertEquals("# names\n\n", Vocabulary.removeEntry(raw, 0))
    }

    @Test fun `appendEntry drops trailing blank lines first`() {
        assertEquals("Budgie\nClaude", Vocabulary.appendEntry("Budgie\n\n  \n", VocabularyEntry("Claude")))
        assertEquals("Claude = cloud", Vocabulary.appendEntry("", VocabularyEntry("Claude", listOf("cloud"))))
        assertEquals("Claude", Vocabulary.appendEntry(null, VocabularyEntry("Claude")))
        assertEquals("Claude", Vocabulary.appendEntry(" \n ", VocabularyEntry("Claude")))
    }

    // Review round 1: combining marks belong to their word.

    @Test fun `a Devanagari vowel sign after the match keeps the word whole`() {
        val v = Vocabulary.parse("Raam = राम")
        assertEquals("Raam", v.apply("राम"))
        assertEquals("Raam और सीता", v.apply("राम और सीता"))
        // रामायण: the next character is the vowel sign ा, part of the same word.
        assertEquals("रामायण", v.apply("रामायण"))
    }

    @Test fun `a combining mark before the match keeps the word whole`() {
        val v = Vocabulary.parse("Rate = rat")
        // "e" plus a combining acute (NFD): the "rat" after it is the end of one word.
        assertEquals("e\u0301rat", v.apply("e\u0301rat"))
        assertEquals("cafe\u0301 Rate", v.apply("cafe\u0301 rat"))
        // An NFD accent right after the match belongs to it too.
        assertEquals("rat\u0301", v.apply("rat\u0301"))
    }

    @Test fun `a heard spelling with a dotted capital I matches in any case`() {
        val v = Vocabulary.parse("Izmir City = İzmir")
        assertEquals("Izmir City", v.apply("İzmir"))
        assertEquals("Izmir City is warm", v.apply("izmir is warm"))
        assertEquals("Izmir City", v.apply("İZMİR"))
        assertEquals("İzmirli", v.apply("İzmirli"))
    }

    // Review round 2: matching folds case itself, the same on Android (ICU) and on the JVM.

    @Test fun `fold maps each code point to the lower case of its upper case`() {
        assertEquals("izmir", Vocabulary.fold("İzmir"))
        assertEquals("izmir", Vocabulary.fold("IZMIR"))
        assertEquals("σσ", Vocabulary.fold("Σς"))
        // Simple mappings only: no "ss" for the sharp s, whatever the regex engine would do.
        assertEquals("straße", Vocabulary.fold("STRAßE"))
        assertEquals("straße", Vocabulary.fold("STRAẞE"))
    }

    @Test fun `fold keeps the length and the word classes of every code point`() {
        // The regex classes the look-arounds use, not Character's: what the matcher sees.
        val word = Regex("[\\p{L}\\p{M}\\p{N}]")
        var point = 0
        while (point <= Character.MAX_CODE_POINT) {
            if (Character.getType(point) != Character.SURROGATE.toInt()) {
                val one = String(Character.toChars(point))
                val folded = Vocabulary.fold(one)
                assertEquals("U+%04X".format(point), one.length, folded.length)
                val wordBefore = one.matches(word)
                val wordAfter = folded.matches(word)
                assertEquals("U+%04X".format(point), wordBefore, wordAfter)
            }
            point++
        }
    }

    @Test fun `sharp s matches its own spellings only, never ss`() {
        val v = Vocabulary.parse("Straße = strasse x")
        assertEquals("Straße", v.apply("STRASSE X"))
        val sharp = Vocabulary.parse("Big Street = straße")
        assertEquals("Big Street", sharp.apply("STRAẞE"))
        assertEquals("Big Street", sharp.apply("Straße"))
        assertEquals("strasse", sharp.apply("strasse"))
    }

    @Test fun `the replacement is copied in and the rest of the text keeps its case`() {
        val v = Vocabulary.parse("Claude Code = cloud code")
        assertEquals("ÖL İst Claude Code, JA", v.apply("ÖL İst CLOUD\u00A0Code, JA"))
    }

    @Test fun `bare terms with casing are still enforced`() {
        val v = Vocabulary.parse("iPhone\nGPT4")
        assertEquals("my iPhone and GPT4", v.apply("my IPHONE and gpt4"))
        assertEquals("iPhones", v.apply("iPhones"))
    }

    // --- Deep review ---

    @Test fun `a short term in capitals only is matched through its heard spellings, not by itself`() {
        assertFalse(Vocabulary.enforcesCase("US"))
        assertFalse(Vocabulary.enforcesCase("IT"))
        assertFalse(Vocabulary.enforcesCase("OR"))
        assertFalse(Vocabulary.enforcesCase("USA"))
        assertTrue(Vocabulary.enforcesCase("NASA"))
        assertTrue(Vocabulary.enforcesCase("A1"))
        assertTrue(Vocabulary.enforcesCase("McDonald"))
        val v = Vocabulary.parse("US = u s\nIT\nAM\nNASA")
        assertEquals("tell us about it, I am in the US with NASA", v.apply("tell us about it, I am in the u s with nasa"))
    }

    @Test fun `a letter or digit outside the BMP right before or after a spelling keeps the word whole`() {
        val v = Vocabulary.parse("Claude = cloud")
        // Surrogate pairs: an Adlam small letter, a CJK Extension B ideograph, a mathematical digit.
        for (point in listOf(0x1E922, 0x20000, 0x1D7CE)) {
            val other = String(Character.toChars(point))
            assertEquals(other + "cloud", v.apply(other + "cloud"))
            assertEquals("cloud" + other, v.apply("cloud" + other))
            assertEquals("$other Claude", v.apply("$other cloud"))
        }
    }

    @Test fun `a reply too long to align keeps cleanup's words`() {
        val vocabulary = Vocabulary(listOf(VocabularyEntry("Budgie")))
        val words = (0..2000).map { "w$it" }
        val sent = words.joinToString(" ")
        // The same invention is undone in a short reply.
        assertEquals("w0 w1 w2", vocabulary.withoutInventedTerms("w0 w1 w2", "w0 Budgie w2"))
        val cleaned = (listOf("w0", "Budgie") + words.drop(2)).joinToString(" ")
        assertEquals(cleaned, vocabulary.withoutInventedTerms(sent, cleaned))
        // One word fewer on each side still aligns under the production cell cap.
        val atCap = words.dropLast(1)
        assertEquals(
            atCap.joinToString(" "),
            vocabulary.withoutInventedTerms(
                atCap.joinToString(" "), (listOf("w0", "Budgie") + atCap.drop(2)).joinToString(" "),
            ),
        )
    }

}
