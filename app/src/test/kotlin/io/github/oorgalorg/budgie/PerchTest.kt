package io.github.oorgalorg.budgie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Perch's rows, place and scrolling, and how it follows the thumb (docs/specs/11-perch.md). */
internal class PerchTest {

    private fun options(vararg titles: String, selected: Int = 1) =
        titles.mapIndexed { i, title -> StyleOption(title.lowercase(), ui(title), "prompt $title", i == selected, CleanupSettings().takeIf { title != "Quick fix" }) }

    private val four = options("Quick fix", "Everyday", "Polished", "Dev")
    private fun menu(
        options: List<StyleOption> = four, offered: List<String> = listOf("es", "fr"), mode: String = Prefs.CLEANUP_HOLD,
        tone: Tone = Tone.MINE,
    ) = Perch.menu(options, offered, mode, tone)

    private fun navigator(menu: PerchMenu = menu()) = PerchNavigator(menu, stepPx = 24f, enterPx = 30f, exitPx = 24f)

    /** A thumb that slides by rows and in and out of lists, wherever it is. */
    private class Thumb(val nav: PerchNavigator) {
        private var x = 0f
        private var y = 0f
        fun rows(by: Int) = apply { y += by * 24f; nav.move(x, y) }
        fun into() = apply { x += 32f; nav.move(x, y) }
        fun back() = apply { x -= 32f; nav.move(x, y) }
    }
    private fun PerchMenu.cleanup(row: Int) = PerchStyle.Cleanup(styles[row])

    // --- Rows ---

    @Test fun `the main list says what is set, and the others what can be`() {
        val nav = navigator()
        assertEquals(PerchRow.STYLE, nav.mainRow)
        assertEquals(four[1].title, nav.value(PerchRow.STYLE))
        assertEquals(UiText(Tone.MINE.label), nav.value(PerchRow.TONE))
        assertEquals(Perch.title(PerchLanguage.Original), nav.value(PerchRow.LANGUAGE))
        assertNull(nav.value(PerchRow.AS_SPOKEN))
        assertNull(nav.value(PerchRow.SETTINGS))
        assertEquals(listOf(UiText(R.string.style), four[1].title).joined(", "), nav.description())
        assertEquals(four, menu().styles)
        assertEquals(
            listOf(PerchLanguage.Original, PerchLanguage.Into("es"), PerchLanguage.Into("fr"), PerchLanguage.Add),
            menu().languages,
        )
        assertEquals(listOf(PerchLanguage.Original, PerchLanguage.Add), menu(offered = emptyList()).languages)
        assertEquals(UiText(R.string.original), Perch.title(PerchLanguage.Original))
        assertEquals(UiText.Language("es"), Perch.title(PerchLanguage.Into("es")))
        assertEquals(UiText(R.string.add_more), Perch.title(PerchLanguage.Add))
    }

    @Test fun `the recording menu omits Settings and Add more, and later rows still come from the same builder`() {
        val idle = menu()
        val recording = Perch.menu(four, listOf("es", "fr"), Prefs.CLEANUP_HOLD, Tone.MINE, recording = true)
        assertEquals(listOf(PerchRow.STYLE, PerchRow.TONE, PerchRow.LANGUAGE, PerchRow.AS_SPOKEN), recording.rows)
        assertEquals(PerchRow.entries, idle.rows)
        assertEquals(
            listOf(PerchLanguage.Original, PerchLanguage.Into("es"), PerchLanguage.Into("fr")),
            recording.languages,
        )
        assertEquals(Perch.RECORDING_HINT, recording.hint)
        assertEquals(R.string.for_this_dictation_only, recording.hint)
        assertNull(idle.hint)
        assertFalse(PerchRow.SETTINGS in recording.rows)
        assertFalse(PerchLanguage.Add in recording.languages)
        // A new idle row would show on both, except the two exits the recording filter drops.
        assertEquals(idle.rows.filter { it != PerchRow.SETTINGS }, recording.rows)
        assertEquals(idle.languages.filter { it != PerchLanguage.Add }, recording.languages)
        val nav = navigator(recording)
        assertEquals(PerchRow.STYLE, nav.mainRow)
        val thumb = Thumb(nav)
        thumb.rows(20)
        assertEquals(PerchRow.AS_SPOKEN, thumb.nav.mainRow)
        assertEquals(PerchPick(PerchStyle.AsSpoken), thumb.nav.pick())
        thumb.rows(-1).into().rows(20)
        assertEquals(PerchLanguage.Into("fr"), thumb.nav.language)
    }

    @Test fun `Compact on the recording menu uses the saved Compact length`() {
        val prefs = FakePrefs(Prefs.COMPACT_LENGTH to "minimal")
        val compact = CleanupPrompts.options(prefs).single { it.id == CleanupStyle.COMPACT.id }
        val recording = Perch.menu(CleanupPrompts.options(prefs), emptyList(), Prefs.CLEANUP_HOLD, Tone.MINE, recording = true)
        val offered = recording.styles.single { it.id == CleanupStyle.COMPACT.id }
        assertEquals(compact.text, offered.text)
        assertEquals(CleanupComposer.compose(CleanupPrompts.preset(prefs, CleanupStyle.COMPACT)), offered.text)
        assertTrue(offered.text != CleanupComposer.compose(CleanupStyle.COMPACT.settings))
    }

    @Test fun `the budgie starts on Style, or on As spoken when cleanup is Never`() {
        assertEquals(PerchRow.STYLE, navigator().mainRow)
        assertEquals(PerchRow.STYLE, navigator(menu(mode = Prefs.CLEANUP_ALWAYS)).mainRow)
        assertEquals(PerchRow.AS_SPOKEN, navigator(menu(mode = Prefs.CLEANUP_NEVER)).mainRow)
        assertEquals(1, menu().style)
        assertEquals(0, menu(options("A", "B", selected = -1)).style)
    }

    @Test fun `a row's color says where it leads`() {
        for (row in listOf(PerchRow.STYLE, PerchRow.TONE, PerchRow.LANGUAGE)) {
            assertEquals(SignalColors.CLEANUP, Perch.color(row, styleOn = true))
            assertEquals(SignalColors.RECORDING, Perch.color(row, styleOn = false))
        }
        assertEquals(SignalColors.RECORDING, Perch.color(PerchRow.AS_SPOKEN, styleOn = true))
        assertEquals(SignalColors.RETRY, Perch.color(PerchRow.SETTINGS, styleOn = true))
        assertEquals(SignalColors.CLEANUP, Perch.color(PerchLanguage.Into("es")))
        assertEquals(SignalColors.RETRY, Perch.color(PerchLanguage.Add))
    }

    @Test fun `the label names only what was picked`() {
        assertNull(Perch.label(null, null))
        val polished = PerchStyle.Cleanup(four[2])
        assertEquals(listOf(four[2].title).joined(" · "), Perch.label(PerchPick(polished), null))
        assertEquals(listOf(UiText.Language("es")).joined(" · "), Perch.label(null, "es"))
        assertEquals(
            listOf(four[2].title, UiText(Tone.FORMAL.label), UiText.Language("es")).joined(" · "),
            Perch.label(PerchPick(polished, tone = Tone.FORMAL), "es"),
        )
        assertEquals(listOf(UiText(R.string.as_spoken)).joined(" · "), Perch.label(PerchPick(PerchStyle.AsSpoken), null))
    }

    // --- The styles offered ---

    @Test fun `the presets are offered, then the own styles and the saved prompts, one of them in use`() {
        val saved = """[{"id":"a","name":"My emails","text":"Write an email"}]"""
        val plain = CleanupPrompts.options(FakePrefs())
        assertEquals(CleanupStyle.entries.map { it.id }, plain.map { it.id })
        assertEquals(CleanupStyle.entries.map { UiText(it.title) }, plain.map { it.title })
        assertEquals(CleanupStyle.EVERYDAY.id, plain.single { it.selected }.id)

        val custom = CleanupPrompts.options(
            FakePrefs(Prefs.SIMPLE_FORMAT_LISTS to false, Prefs.CUSTOM_CLEANUP_PROMPTS to saved).also { CleanupPrompts.migratePrefs(it) },
        )
        assertEquals(
            CleanupStyle.entries.map { it.id } + listOf(CleanupPrompts.CUSTOM_ID, "a"),
            custom.map { it.id },
        )
        assertEquals(CleanupPrompts.CUSTOM_ID, custom.single { it.selected }.id)

        val own = CleanupPrompts.options(FakePrefs(Prefs.SELECTED_CLEANUP_PROMPT to "a", Prefs.CUSTOM_CLEANUP_PROMPTS to saved))
        assertEquals("a", own.single { it.selected }.id)
        assertEquals("Write an email", own.last().text)

        val dev = CleanupPrompts.options(FakePrefs(Prefs.SELECTED_CLEANUP_PROMPT to CleanupPrompts.DEV))
        assertEquals(CleanupStyle.DEV.id, dev.single { it.selected }.id)
    }

    @Test fun `every option has the prompt that selecting it would send`() {
        for (style in CleanupStyle.entries) {
            val prefs = FakePrefs()
            CleanupPrompts.selectStyle(prefs, style)
            assertEquals(CleanupPrompts.selectedText(prefs), CleanupPrompts.options(prefs).single { it.id == style.id }.text)
        }
    }

    @Test fun `an option gives its prompt in any tone, except Quick fix and a saved prompt`() {
        val saved = """[{"id":"a","name":"My emails","text":"Write an email"}]"""
        val prefs = FakePrefs(Prefs.CLEANUP_TONE to "casual", Prefs.CUSTOM_CLEANUP_PROMPTS to saved, Prefs.SIMPLE_FORMAT_LISTS to false)
        CleanupPrompts.migratePrefs(prefs)
        for (option in CleanupPrompts.options(prefs)) {
            val prompts = Tone.entries.map { option.prompt(it) }.toSet()
            assertEquals(option.id, if (option.settings == null) 1 else Tone.entries.size, prompts.size)
            assertEquals(option.text, option.prompt(null))
            assertEquals(option.text, option.prompt(Tone.CASUAL))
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

    @Test fun `a hold starts recording on release unless the pick leaves or the touch cancels`() {
        assertTrue(Perch.startsHoldRecording(PerchPick(null)))
        assertTrue(Perch.startsHoldRecording(PerchPick(PerchStyle.AsSpoken)))
        assertTrue(Perch.startsHoldRecording(PerchPick(null, PerchLanguage.Into("es"))))
        assertFalse(Perch.startsHoldRecording(null))
        assertFalse(Perch.startsHoldRecording(PerchPick(PerchStyle.Settings)))
        assertFalse(Perch.startsHoldRecording(PerchPick(null, PerchLanguage.Add)))
    }

    @Test fun `each step of the thumb is one row, both ways`() {
        val nav = navigator()
        assertTrue(nav.move(0f, 24f))
        assertEquals(PerchRow.TONE, nav.mainRow)
        assertFalse(nav.move(0f, 30f))
        assertTrue(nav.move(0f, 48f))
        assertEquals(PerchRow.LANGUAGE, nav.mainRow)
        assertTrue(nav.move(0f, 0f))
        assertEquals(PerchRow.STYLE, nav.mainRow)
        assertEquals("rows alone pick nothing", PerchPick(null), nav.pick())
    }

    @Test fun `a thumb between two rows doesn't flicker`() {
        val nav = navigator()
        nav.move(0f, 15f)
        val at = nav.mainRow
        for (y in listOf(11f, 14f, 10f, 13f)) assertFalse(nav.move(0f, y))
        assertEquals(at, nav.mainRow)
    }

    @Test fun `past the end of a list the way back starts at once`() {
        val nav = navigator()
        nav.move(0f, 24f * 30)
        assertEquals(PerchRow.SETTINGS, nav.mainRow)
        nav.move(0f, 24f * 40)
        assertTrue(nav.move(0f, 24f * 39))
        assertEquals(PerchRow.AS_SPOKEN, nav.mainRow)
    }

    @Test fun `sliding past the end keeps the last row until the finger lets go`() {
        val nav = navigator()
        nav.move(0f, 24f * 30)
        assertEquals(PerchRow.SETTINGS, nav.mainRow)
        // The menu is still open: a pick is only what letting go would use.
        assertEquals(PerchPick(PerchStyle.Settings), nav.pick())
        assertEquals(PerchList.MAIN, nav.list)
        nav.move(0f, 24f * 29)
        assertEquals(PerchRow.AS_SPOKEN, nav.mainRow)
        assertEquals(PerchPick(PerchStyle.AsSpoken), nav.pick())
    }

    @Test fun `a longer slide step needs more travel for the same row`() {
        val nav = PerchNavigator(menu(), stepPx = 40f, enterPx = 30f, exitPx = 24f)
        assertFalse(nav.move(0f, 20f))
        assertEquals(PerchRow.STYLE, nav.mainRow)
        assertTrue(nav.move(0f, 40f))
        assertEquals(PerchRow.TONE, nav.mainRow)
        assertEquals(Prefs.PERCH_STEP_DP.default, Perch.STEP_DP.toInt())
        for (choice in Perch.STEP_CHOICES) assertEquals(choice, Perch.stepDp(choice))
        for (stored in listOf(24, 0, -1, 99)) assertEquals(Perch.STEP_DP.toInt(), Perch.stepDp(stored))
    }

    @Test fun `a submenu marks the style, tone and language already in use`() {
        val menu = menu(tone = Tone.FORMAL)
        assertEquals(-1, Perch.markedRow(menu, PerchList.MAIN))
        assertEquals(1, Perch.markedRow(menu, PerchList.STYLES))
        assertEquals(Tone.FORMAL.ordinal, Perch.markedRow(menu, PerchList.TONES))
        assertEquals(0, Perch.markedRow(menu, PerchList.LANGUAGES))
        val french = Perch.menu(four, listOf("es", "fr"), Prefs.CLEANUP_HOLD, Tone.MINE, "fr")
        assertEquals(2, Perch.markedRow(french, PerchList.LANGUAGES))
    }

    @Test fun `a style is one slide inwards and one along`() {
        val menu = menu()
        val thumb = Thumb(navigator(menu)).into()
        assertEquals(PerchList.STYLES, thumb.nav.list)
        assertEquals("the style in use", PerchPick(null), thumb.nav.pick())
        thumb.rows(1)
        assertEquals(menu.styles[2].title, thumb.nav.description())
        assertEquals(PerchPick(menu.cleanup(2)), thumb.nav.pick())
        thumb.back()
        assertEquals(listOf(UiText(R.string.style), menu.styles[2].title).joined(", "), thumb.nav.description())
        assertEquals("it stays picked", PerchPick(menu.cleanup(2)), thumb.nav.pick())
        thumb.into().rows(-1)
        assertEquals("and can be taken back", PerchPick(null), thumb.nav.pick())
    }

    @Test fun `a tone alone goes with the style in use`() {
        val menu = menu(tone = Tone.PROFESSIONAL)
        val thumb = Thumb(navigator(menu)).rows(1).into()
        assertEquals(PerchList.TONES, thumb.nav.list)
        assertEquals(UiText(Tone.PROFESSIONAL.label), thumb.nav.description())
        assertEquals(PerchPick(null), thumb.nav.pick())
        thumb.rows(1).back()
        assertEquals(PerchPick(menu.cleanup(1), tone = Tone.FORMAL), thumb.nav.pick())
    }

    @Test fun `style, tone and language add up`() {
        val menu = menu()
        val thumb = Thumb(navigator(menu)).into().rows(1).back().rows(1).into().rows(2).back().rows(1).into().rows(1)
        val all = PerchPick(menu.cleanup(2), PerchLanguage.Into("es"), Tone.PROFESSIONAL)
        assertEquals(all, thumb.nav.pick())
        thumb.back()
        assertEquals(listOf(UiText(R.string.language), UiText.Language("es")).joined(", "), thumb.nav.description())
        assertEquals(all, thumb.nav.pick())
        thumb.rows(1)
        assertEquals("As spoken keeps the language", PerchPick(PerchStyle.AsSpoken, PerchLanguage.Into("es")), thumb.nav.pick())
        thumb.rows(1)
        assertEquals(PerchPick(PerchStyle.Settings), thumb.nav.pick())
    }

    @Test fun `Quick fix and a saved prompt have no tone, and a tone picked before comes back with another style`() {
        val menu = menu(four + StyleOption("a", ui("My emails"), "Write an email", false))
        for (row in listOf(0, 4)) {
            val thumb = Thumb(navigator(menu)).rows(1).into().rows(1).back().rows(-1).into().rows(row - 1).back()
            assertEquals(UiText(R.string.none), thumb.nav.value(PerchRow.TONE))
            assertEquals(PerchPick(menu.cleanup(row)), thumb.nav.pick())
            assertNull(thumb.nav.opens(PerchRow.TONE))
            thumb.rows(1).into()
            assertEquals(PerchList.MAIN, thumb.nav.list)
            thumb.back().rows(-1).into().rows(3 - row)
            assertEquals(PerchPick(menu.cleanup(3), tone = Tone.CASUAL), thumb.nav.pick())
        }
    }

    @Test fun `in Never cleanup stays off until a style is picked, also the one in use`() {
        val menu = menu(mode = Prefs.CLEANUP_NEVER)
        val thumb = Thumb(navigator(menu))
        assertEquals(UiText(R.string.off), thumb.nav.value(PerchRow.STYLE))
        assertNull(thumb.nav.opens(PerchRow.TONE))
        thumb.rows(-1).into().rows(1).back()
        assertEquals(PerchPick(null, PerchLanguage.Into("es")), thumb.nav.pick())
        thumb.into().rows(-1).back().rows(-2)
        assertEquals(PerchPick(null), thumb.nav.pick())
        thumb.into().back()
        assertEquals(listOf(UiText(R.string.style), four[1].title).joined(", "), thumb.nav.description())
        assertEquals(PerchPick(menu.cleanup(1)), thumb.nav.pick())
        thumb.rows(1).into().rows(1).back()
        assertEquals(PerchPick(menu.cleanup(1), tone = Tone.CASUAL), thumb.nav.pick())
        thumb.rows(2)
        assertEquals("As spoken takes it back", PerchPick(null), thumb.nav.pick())
    }

    @Test fun `Add more is not kept when its list closes`() {
        val thumb = Thumb(navigator()).rows(2).into().rows(20)
        assertEquals(PerchLanguage.Add, thumb.nav.pick().language)
        thumb.back()
        assertEquals(PerchPick(null), thumb.nav.pick())
    }

    @Test fun `the language in use is where its list opens, and only a change is a pick`() {
        val menu = Perch.menu(four, listOf("es", "fr"), Prefs.CLEANUP_HOLD, Tone.MINE, "fr")
        val thumb = Thumb(navigator(menu))
        assertEquals(UiText.Language("fr"), thumb.nav.value(PerchRow.LANGUAGE))
        assertEquals(PerchPick(null), thumb.nav.pick())
        thumb.rows(2).into().rows(-1)
        assertEquals(PerchPick(null, PerchLanguage.Into("es")), thumb.nav.pick())
        thumb.rows(-1)
        assertEquals("back to the text as spoken", PerchPick(null, PerchLanguage.Original), thumb.nav.pick())
        thumb.rows(3).back()
        assertEquals("Add more is a way out", PerchPick(null), thumb.nav.pick())
        thumb.rows(1)
        assertEquals("As spoken keeps it", PerchPick(PerchStyle.AsSpoken), thumb.nav.pick())
        assertEquals("one no longer offered", 0, Perch.menu(four, listOf("es"), Prefs.CLEANUP_HOLD, Tone.MINE, "fr").language)
    }

    @Test fun `As spoken and Settings open nothing`() {
        for (row in listOf(3, 4)) assertEquals(PerchList.MAIN, Thumb(navigator()).rows(row).into().nav.list)
    }

    @Test fun `a slanting slide along the main list stays in it`() {
        for (slant in listOf(0.3f, 0.6f, 1f)) {
            val nav = navigator()
            for (y in 1..96) nav.move(y * slant, y.toFloat())
            assertEquals("slant $slant", PerchList.MAIN, nav.list)
            assertEquals(PerchRow.SETTINGS, nav.mainRow)
        }
    }

    @Test fun `a resting thumb scrolls a long list to the end and can turn back`() {
        val menu = menu(options(*Array(12) { "Style $it" }))
        val nav = navigator(menu)
        nav.move(32f, 0f)
        nav.move(32f, 16f)
        var steps = 0
        while (nav.nudge(1, 16f)) steps++
        assertEquals(11, nav.row(PerchList.STYLES))
        assertEquals(9, steps)
        assertTrue(nav.move(32f, 0f))
        assertEquals(10, nav.row(PerchList.STYLES))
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

    @Test fun `the lists fit on the screen beside the button, wherever it is`() {
        val long = menu(options(*Array(9) { "Style $it" }, selected = 7), listOf("es", "fr", "de", "it", "pl", "ja"))
        val recording = Perch.menu(four, listOf("es", "fr"), Prefs.CLEANUP_HOLD, Tone.MINE, recording = true)
        for ((width, height) in listOf(320 to 640, 360 to 760, 412 to 915, 760 to 320)) {
            val safe = Box(10, 24, 10 + width, 24 + height)
            for (density in listOf(1f, 2.75f)) for (rightEdge in listOf(true, false)) for (menu in listOf(menu(), long, recording))
            for (percent in Perch.TEXT_CHOICES) {
                val scale = Perch.textScale(percent)
                val screen = Box((safe.left * density).toInt(), (safe.top * density).toInt(), (safe.right * density).toInt(), (safe.bottom * density).toInt())
                val centreX = ((if (rightEdge) safe.right - 36 else safe.left + 36) * density).toInt()
                val edge = Perch.EDGE_DP * density - 1
                for (y in listOf(safe.top + 36, safe.top + height / 2, safe.bottom - 36)) {
                    val at = Perch.layout(menu, 180f * density * scale, 150f * density * scale, centreX, (y * density).toInt(), screen, rightEdge, density, scale)
                    val where = "$width×$height $density $rightEdge $percent% $y"
                    for (box in at.boxes.values) {
                        assertTrue("$where $box", box.left >= screen.left && box.right <= screen.right)
                        assertTrue("$where $box", box.top >= screen.top + edge && box.bottom <= screen.bottom - edge)
                        assertTrue("wide enough: $box", box.width >= 80 * density)
                    }
                    for ((list, rows) in at.rows) assertTrue("$where $list", rows >= 2)
                    // Clear of the thumb, and the other lists beyond the main one.
                    val main = at.boxes.getValue(PerchList.MAIN)
                    for (list in PerchList.entries - PerchList.MAIN) {
                        val beside = at.boxes.getValue(list)
                        if (rightEdge) assertTrue(main.right <= centreX - 59 * density && beside.right < main.left)
                        else assertTrue(main.left >= centreX + 59 * density && beside.left > main.right)
                    }
                }
            }
        }
    }

    @Test fun `the text size is one of the offered sizes, else the default`() {
        assertEquals(Perch.TEXT_CHOICES.map { it / 100f }, Perch.TEXT_CHOICES.map(Perch::textScale))
        for (stored in listOf(0, 99, 120, 200, -1)) assertEquals(Perch.TEXT_PERCENT / 100f, Perch.textScale(stored))
    }

    @Test fun `at the largest text size the rows are taller, fewer show, and the start row still opens level with the button`() {
        val largest = Perch.textScale(Perch.TEXT_CHOICES.last())
        val at = Perch.layout(menu(), 140f, 100f, 324, 380, Box(0, 0, 360, 760), rightEdge = true, density = 1f, scale = largest)
        assertEquals(380f, at.boxes.getValue(PerchList.MAIN).top + Perch.PADDING_DP + 0.5f * PerchList.MAIN.rowDp * largest, 1f)
        assertEquals(largest, at.scale)
        // In landscape the recording menu's hint takes room; the rows that show still fit under it.
        val recording = Perch.menu(four, listOf("es", "fr"), Prefs.CLEANUP_HOLD, Tone.MINE, recording = true)
        val low = Perch.layout(recording, 140f, 100f, 700, 160, Box(0, 0, 760, 320), rightEdge = true, density = 1f, scale = largest)
        assertEquals(3, low.rows.getValue(PerchList.MAIN))
        assertTrue(low.boxes.getValue(PerchList.MAIN).bottom <= 320 - Perch.EDGE_DP)
    }

    @Test fun `on a narrow screen the main list keeps its smallest width and the other gets the rest`() {
        val at = Perch.layout(menu(), 170f, 170f, 324, 380, Box(0, 0, 360, 760), rightEdge = true, density = 1f)
        val main = at.boxes.getValue(PerchList.MAIN)
        assertEquals(Perch.MAIN_MIN_DP.toInt(), main.width)
        for ((list, box) in at.boxes) if (list != PerchList.MAIN) assertTrue(box.width > main.width)
    }

    @Test fun `the row the budgie starts on opens level with the button`() {
        for ((mode, row) in listOf(Prefs.CLEANUP_HOLD to 0, Prefs.CLEANUP_NEVER to 3)) {
            val at = Perch.layout(menu(mode = mode), 140f, 100f, 324, 380, Box(0, 0, 360, 760), rightEdge = true, density = 1f)
            assertEquals(380f, at.boxes.getValue(PerchList.MAIN).top + Perch.PADDING_DP + (row + 0.5f) * PerchList.MAIN.rowDp, 1f)
            assertEquals(mapOf(PerchList.MAIN to 5, PerchList.STYLES to 4, PerchList.TONES to 4, PerchList.LANGUAGES to 4), at.rows)
        }
    }

    // --- TalkBack ---

    @Test fun `TalkBack gets the languages, As spoken in Always, the other tones and the other styles`() {
        fun picks(mode: String, offered: List<String> = listOf("de", "pl")) = Perch.actions(four, offered, mode, Tone.MINE)
        val languages = listOf(PerchPick(null, PerchLanguage.Into("de")), PerchPick(null, PerchLanguage.Into("pl")))
        val everyday = four.single { it.selected }
        val tones = (Tone.entries - Tone.MINE).map { PerchPick(PerchStyle.Cleanup(everyday), tone = it) }
        val others = four.filter { !it.selected }.map { PerchPick(PerchStyle.Cleanup(it)) }
        assertEquals(languages + tones + others, picks(Prefs.CLEANUP_HOLD))
        assertEquals(languages + PerchPick(PerchStyle.AsSpoken) + tones + others, picks(Prefs.CLEANUP_ALWAYS))
        assertEquals(
            tones + four.map { PerchPick(PerchStyle.Cleanup(it)) },
            picks(Prefs.CLEANUP_NEVER, emptyList()),
        )
        assertEquals(Perch.MAX_ACTIONS, Perch.actions(options(*Array(30) { "S$it" }), listOf("de"), Prefs.CLEANUP_HOLD, Tone.MINE).size)
        val ownTone = Perch.actions(four, emptyList(), Prefs.CLEANUP_HOLD, Tone.CASUAL).first()
        assertEquals(Tone.MINE, ownTone.tone)
        assertEquals(UiText(R.string.dictate_in_my_own_tone), Perch.actionLabel(ownTone))
        assertEquals(
            UiText(R.string.dictate_and_translate_into, UiText.Language("de")),
            Perch.actionLabel(PerchPick(null, PerchLanguage.Into("de"))),
        )
        assertEquals(
            UiText(R.string.dictate_tone, UiText(Tone.CASUAL.label)),
            Perch.actionLabel(PerchPick(PerchStyle.Cleanup(everyday), tone = Tone.CASUAL)),
        )
        assertEquals(UiText(R.string.dictate_without_ai_cleanup), Perch.actionLabel(PerchPick(PerchStyle.AsSpoken)))
        assertEquals(
            UiText(R.string.dictate_style, four[0].title),
            Perch.actionLabel(PerchPick(PerchStyle.Cleanup(four[0]))),
        )
    }

    @Test fun `TalkBack recording actions match the recording menu`() {
        fun picks(cleanup: Boolean) = Perch.recordingActions(four, listOf("de", "pl"), cleanup, Tone.MINE)
        val languages = listOf(PerchPick(null, PerchLanguage.Into("de")), PerchPick(null, PerchLanguage.Into("pl")))
        val everyday = four.single { it.selected }
        val tones = (Tone.entries - Tone.MINE).map { PerchPick(PerchStyle.Cleanup(everyday), tone = it) }
        val others = four.filter { !it.selected }.map { PerchPick(PerchStyle.Cleanup(it)) }
        assertEquals(languages + PerchPick(PerchStyle.AsSpoken) + tones + others, picks(cleanup = true))
        assertEquals(languages + tones + four.map { PerchPick(PerchStyle.Cleanup(it)) }, picks(cleanup = false))
        assertEquals(picks(true), Perch.actions(four, listOf("de", "pl"), Prefs.CLEANUP_ALWAYS, Tone.MINE))
        assertEquals(picks(false), Perch.actions(four, listOf("de", "pl"), Prefs.CLEANUP_NEVER, Tone.MINE))
        assertFalse(picks(true).any { it.style == PerchStyle.Settings || it.language == PerchLanguage.Add })
        assertFalse(picks(false).any { it.style == PerchStyle.Settings || it.language == PerchLanguage.Add })
    }

    @Test fun `TalkBack offers the way out of a remembered language instead of the language`() {
        val picks = Perch.actions(emptyList(), listOf("de", "pl"), Prefs.CLEANUP_HOLD, Tone.MINE, "de")
        assertEquals(
            listOf(PerchPick(null, PerchLanguage.Original), PerchPick(null, PerchLanguage.Into("pl"))),
            picks,
        )
        assertEquals(UiText(R.string.dictate_without_translation), Perch.actionLabel(picks.first()))
    }

    @Test fun `TalkBack gets no styles without a provider`() {
        assertEquals(emptyList<PerchPick>(), Perch.actions(FakePrefs(), null))
        assertEquals(listOf(PerchPick(PerchStyle.AsSpoken)), Perch.actions(FakePrefs(Prefs.CLEANUP_MODE to Prefs.CLEANUP_ALWAYS), null))
    }
}
