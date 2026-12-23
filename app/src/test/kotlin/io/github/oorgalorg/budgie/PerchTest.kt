package io.github.oorgalorg.budgie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Perch's rows, place and scrolling, and how it follows the thumb (docs/specs/11-perch.md). */
internal class PerchTest {

    private fun options(vararg titles: String, selected: Int = 1) =
        titles.mapIndexed { i, title -> StyleOption(title, "prompt $title", i == selected) }

    private val four = options("Quick fix", "Everyday", "Professional", "Dev")
    private fun menu(
        options: List<StyleOption> = four, offered: List<String> = listOf("es", "fr"), mode: String = Prefs.CLEANUP_HOLD,
    ) = Perch.menu(options, offered, mode)

    private fun navigator(menu: PerchMenu = menu()) = PerchNavigator(menu, stepPx = 24f, enterPx = 30f, exitPx = 24f)
    private fun PerchNavigator.titleAt(menu: PerchMenu) = Perch.title(menu.styles[style])

    // --- Rows ---

    @Test fun `the styles come first, then As spoken and Settings`() {
        assertEquals(
            listOf("Quick fix", "Everyday", "Professional", "Dev", "As spoken", "Settings"),
            menu().styles.map(Perch::title),
        )
        assertEquals(listOf("Original", "Spanish", "French", "Add more"), menu().languages.map(Perch::title))
        assertEquals(listOf("Original", "Add more"), menu(offered = emptyList()).languages.map(Perch::title))
    }

    @Test fun `the budgie starts on the style in use, or on As spoken when cleanup is Never`() {
        assertEquals(1, menu().start)
        assertEquals(1, menu(mode = Prefs.CLEANUP_ALWAYS).start)
        assertEquals(PerchStyle.AsSpoken, menu(mode = Prefs.CLEANUP_NEVER).let { it.styles[it.start] })
        assertEquals(0, menu(options("A", "B", selected = -1)).start)
    }

    @Test fun `a row's color says where it leads`() {
        val style = PerchStyle.Cleanup(four[0])
        assertEquals(SignalColors.CLEANUP, Perch.color(style))
        assertEquals(SignalColors.RECORDING, Perch.color(PerchStyle.AsSpoken))
        assertEquals(SignalColors.RETRY, Perch.color(PerchStyle.Settings))
        assertEquals(SignalColors.CLEANUP, Perch.color(PerchLanguage.Into("es"), style))
        assertEquals(SignalColors.RECORDING, Perch.color(PerchLanguage.Into("es"), PerchStyle.AsSpoken))
        assertEquals(SignalColors.RETRY, Perch.color(PerchLanguage.Add, style))
    }

    @Test fun `the label names only what was picked`() {
        assertNull(Perch.label(null, null))
        assertEquals("Professional", Perch.label("Professional", null))
        assertEquals("Spanish", Perch.label(null, "es"))
        assertEquals("Professional · Spanish", Perch.label("Professional", "es"))
    }

    // --- The styles offered ---

    @Test fun `the presets are offered, then Custom and the saved prompts, one of them in use`() {
        val saved = """[{"id":"a","name":"My emails","text":"Write an email"}]"""
        val plain = CleanupPrompts.options(FakePrefs())
        assertEquals(CleanupStyle.entries.map { it.title }, plain.map { it.title })
        assertEquals("Everyday", plain.single { it.selected }.title)

        val custom = CleanupPrompts.options(FakePrefs(Prefs.SIMPLE_FORMAT_LISTS to false, Prefs.CUSTOM_CLEANUP_PROMPTS to saved))
        assertEquals(listOf("Quick fix", "Everyday", "Professional", "Dev", "Custom", "My emails"), custom.map { it.title })
        assertEquals("Custom", custom.single { it.selected }.title)

        val own = CleanupPrompts.options(FakePrefs(Prefs.SELECTED_CLEANUP_PROMPT to "a", Prefs.CUSTOM_CLEANUP_PROMPTS to saved))
        assertEquals("My emails", own.single { it.selected }.title)
        assertEquals("Write an email", own.last().text)

        val dev = CleanupPrompts.options(FakePrefs(Prefs.SELECTED_CLEANUP_PROMPT to CleanupPrompts.DEV))
        assertEquals("Dev", dev.single { it.selected }.title)
    }

    @Test fun `every option has the prompt that selecting it would send`() {
        for (style in CleanupStyle.entries) {
            val prefs = FakePrefs()
            CleanupPrompts.selectStyle(prefs, style)
            assertEquals(CleanupPrompts.selectedText(prefs), CleanupPrompts.options(prefs).single { it.title == style.title }.text)
        }
    }

    @Test fun `a picked prompt replaces the selected one and keeps the hint and the extra instructions`() {
        val prefs = FakePrefs(Prefs.CLEANUP_EXTRA_INSTRUCTIONS to "Be brief")
        assertEquals("Picked\n\nhint\n\nBe brief", CleanupPrompts.requestPrompt(prefs, "hint", "Picked"))
        assertTrue(CleanupPrompts.requestPrompt(prefs, "hint").startsWith(CleanupPrompts.selectedText(prefs)))
    }

    // --- Following the thumb ---

    @Test fun `letting go without moving picks nothing`() {
        val nav = navigator()
        assertEquals(PerchPick(null), nav.pick())
        // The wobble a hold allows (under 10 dp) changes nothing either.
        assertFalse(nav.move(6f, 6f))
        assertEquals(PerchPick(null), nav.pick())
    }

    @Test fun `each step of the thumb is one row, both ways`() {
        val menu = menu()
        val nav = navigator(menu)
        assertTrue(nav.move(0f, 24f))
        assertEquals("Professional", nav.titleAt(menu))
        assertFalse(nav.move(0f, 30f))
        assertTrue(nav.move(0f, 48f))
        assertEquals("Dev", nav.titleAt(menu))
        assertTrue(nav.move(0f, -24f))
        assertEquals("Quick fix", nav.titleAt(menu))
        nav.move(0f, 0f)
        assertEquals("back on the style in use", PerchPick(null), nav.pick())
    }

    @Test fun `a thumb between two rows doesn't flicker`() {
        val nav = navigator()
        nav.move(0f, 15f)
        val at = nav.style
        for (y in listOf(11f, 14f, 10f, 13f)) assertFalse(nav.move(0f, y))
        assertEquals(at, nav.style)
    }

    @Test fun `past the end of a list the way back starts at once`() {
        val nav = navigator()
        nav.move(0f, 24f * 30)
        assertEquals(5, nav.style)
        nav.move(0f, 24f * 40)
        assertTrue(nav.move(0f, 24f * 39))
        assertEquals(4, nav.style)
    }

    @Test fun `sliding inwards opens the languages, and back closes them`() {
        val menu = menu()
        val nav = navigator(menu)
        nav.move(0f, 24f)
        assertTrue(nav.move(32f, 26f))
        assertTrue(nav.inLanguages)
        assertEquals(PerchPick(menu.styles[2], PerchLanguage.Original), nav.pick())
        assertTrue(nav.move(34f, 50f))
        assertEquals(PerchPick(menu.styles[2], PerchLanguage.Into("es")), nav.pick())
        assertTrue(nav.move(5f, 50f))
        assertFalse(nav.inLanguages)
        assertEquals("the language goes, the style stays", PerchPick(menu.styles[2]), nav.pick())
    }

    @Test fun `a slanting slide along the styles stays in the styles`() {
        val menu = menu(options(*Array(20) { "Style $it" }))
        for (slant in listOf(0.3f, 0.6f, 1f)) {
            val nav = navigator(menu)
            for (y in 1..300) nav.move(y * slant, y.toFloat())
            assertFalse("slant $slant", nav.inLanguages)
            assertTrue(nav.style > 10)
        }
    }

    @Test fun `Settings has no languages`() {
        val nav = navigator()
        nav.move(0f, 24f * 10)
        assertFalse(nav.opensLanguages)
        assertFalse(nav.move(200f, 24f * 10))
        assertFalse(nav.inLanguages)
    }

    @Test fun `a resting thumb scrolls on to the end and can turn back`() {
        val menu = menu(options(*Array(12) { "Style $it" }))
        val nav = navigator(menu)
        nav.move(0f, 16f)
        var steps = 0
        while (nav.nudge(1, 16f)) steps++
        assertEquals(menu.styles.lastIndex, nav.style)
        assertEquals(11, steps)
        assertTrue(nav.move(0f, 0f))
        assertEquals(menu.styles.lastIndex - 1, nav.style)
    }

    // --- Place ---

    @Test fun `scrolling keeps the row and one beyond it in view`() {
        for (count in 1..12) for (rows in 1..minOf(5, count)) {
            var first = 0
            for (index in (0 until count) + (count - 1 downTo 0)) {
                first = Perch.scrolled(first, index, rows, count)
                assertTrue("$count $rows $index: $first", index in first until first + rows && first >= 0 && first + rows <= count)
                if (rows >= 3 && index + 1 < count) assertTrue(index + 1 < first + rows)
                if (rows >= 3 && index > 0) assertTrue(index - 1 >= first)
            }
        }
    }

    @Test fun `both lists fit on the screen beside the button, wherever it is`() {
        val long = menu(options(*Array(9) { "Style $it" }, selected = 7), listOf("es", "fr", "de", "it", "pl", "ja"))
        for ((width, height) in listOf(320 to 640, 360 to 760, 412 to 915, 760 to 320)) {
            val safe = Box(10, 24, 10 + width, 24 + height)
            for (density in listOf(1f, 2.75f)) for (rightEdge in listOf(true, false)) for (menu in listOf(menu(), long)) {
                val screen = Box((safe.left * density).toInt(), (safe.top * density).toInt(), (safe.right * density).toInt(), (safe.bottom * density).toInt())
                val centreX = ((if (rightEdge) safe.right - 36 else safe.left + 36) * density).toInt()
                for (y in listOf(safe.top + 36, safe.top + height / 2, safe.bottom - 36)) {
                    val at = Perch.layout(menu, 180f * density, 150f * density, centreX, (y * density).toInt(), screen, rightEdge, density)
                    for (box in listOf(at.styles, at.languages)) {
                        assertTrue("$width×$height $rightEdge $y $box", box.left >= screen.left && box.right <= screen.right)
                        assertTrue("$width×$height $rightEdge $y $box", box.top >= screen.top && box.bottom <= screen.bottom)
                        assertTrue("wide enough: $box", box.width >= 80 * density)
                    }
                    // Clear of the thumb, and the languages beyond the styles.
                    if (rightEdge) assertTrue(at.styles.right <= centreX - 59 * density && at.languages.right < at.styles.left)
                    else assertTrue(at.styles.left >= centreX + 59 * density && at.languages.left > at.styles.right)
                }
            }
        }
    }

    @Test fun `the languages keep their width while the styles give way`() {
        val at = Perch.layout(menu(), 180f, 100f, 324, 380, Box(0, 0, 360, 760), rightEdge = true, density = 1f)
        assertEquals(100, at.languages.width)
        assertEquals(152, at.styles.width)
    }

    @Test fun `the style in use opens level with the button`() {
        val at = Perch.layout(menu(), 140f, 100f, 324, 380, Box(0, 0, 360, 760), rightEdge = true, density = 1f)
        assertEquals(380f, at.styles.top + Perch.PADDING_DP + 1.5f * Perch.ROW_DP, 1f)
        assertEquals(5, at.styleRows)
        assertEquals(4, at.languageRows)
    }

    // --- TalkBack ---

    @Test fun `TalkBack gets the languages, As spoken in Always, and the other styles`() {
        fun labels(mode: String, offered: List<String> = listOf("de", "pl")) = Perch.actions(four, offered, mode).map(Perch::actionLabel)
        val languages = listOf("Dictate and translate into German", "Dictate and translate into Polish")
        val others = listOf("Dictate as Quick fix", "Dictate as Professional", "Dictate as Dev")
        assertEquals(languages + others, labels(Prefs.CLEANUP_HOLD))
        assertEquals(languages + "Dictate without AI cleanup" + others, labels(Prefs.CLEANUP_ALWAYS))
        assertEquals(listOf("Dictate as Quick fix", "Dictate as Everyday") + others.drop(1), labels(Prefs.CLEANUP_NEVER, emptyList()))
        assertEquals(Perch.MAX_ACTIONS, Perch.actions(options(*Array(30) { "S$it" }), listOf("de"), Prefs.CLEANUP_HOLD).size)
    }

    @Test fun `TalkBack gets no styles without a provider`() {
        assertEquals(emptyList<PerchPick>(), Perch.actions(FakePrefs()))
        assertEquals(listOf(PerchPick(PerchStyle.AsSpoken)), Perch.actions(FakePrefs(Prefs.CLEANUP_MODE to Prefs.CLEANUP_ALWAYS)))
    }
}
