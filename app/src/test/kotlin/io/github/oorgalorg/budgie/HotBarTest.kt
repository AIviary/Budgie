package io.github.oorgalorg.budgie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the hot bar remembers, for which app (docs/specs/11-perch.md, "What is remembered"). */
class HotBarTest {
    private val chat = "org.example.chat"
    private val mail = "org.example.mail"
    private val saved = """[{"id":"a","name":"My emails","text":"Write an email"}]"""

    private fun prefs(vararg more: Pair<Any, Any>) = FakePrefs(
        Prefs.TRANSLATION_LANGUAGES to "es,fr", Prefs.CUSTOM_CLEANUP_PROMPTS to saved,
        CloudTask.POST_PROCESSING.providerPref to CloudProvider.CUSTOM.prefValue, CUSTOM_BASE_URL_PREF to "https://example.org",
        *more,
    ).also { CleanupPrompts.migratePrefs(it) }

    /** What the Perch gives for a pick of the style with this id, and a tone. */
    private fun pick(prefs: FakePrefs, app: String?, id: String? = null, tone: Tone? = null): PerchPick {
        val inUse = HotBar.inUse(prefs, app)
        val options = CleanupPrompts.options(prefs, inUse.style, inUse.tone)
        return PerchPick(PerchStyle.Cleanup(options.single { it.id == (id ?: inUse.style) }), tone = tone)
    }
    private fun FakePrefs.remember(app: String?, id: String? = null, tone: Tone? = null) = HotBar.rememberPick(this, app, pick(this, app, id, tone))
    private fun PerchPick.styleId() = (style as? PerchStyle.Cleanup)?.option?.id

    @Test fun `by default a pick is used again in its app only`() {
        val prefs = prefs()
        assertNull(HotBar.startPick(prefs, chat))
        prefs.remember(chat, "compact", Tone.CASUAL)
        HotBar.rememberLanguage(prefs, chat, "es")
        assertEquals(InUse("compact", Tone.CASUAL, "es"), HotBar.inUse(prefs, chat))
        for (other in listOf(mail, null)) {
            assertEquals(InUse("everyday", Tone.MINE, null), HotBar.inUse(prefs, other))
            assertNull(HotBar.startPick(prefs, other))
        }
        assertEquals(CleanupStyle.EVERYDAY.id, CleanupPrompts.selectedId(prefs))
        assertEquals(Tone.MINE, CleanupPrompts.tone(prefs))
    }

    @Test fun `a dictation in the app is sent the remembered style and tone`() {
        val prefs = prefs()
        prefs.remember(chat, "polished", Tone.FORMAL)
        val start = HotBar.startPick(prefs, chat)!!
        val expected = CleanupComposer.compose(CleanupSettings(Wording.POLISH, Tone.FORMAL))
        assertEquals(expected, (start.style as PerchStyle.Cleanup).option.prompt(start.tone))
        assertEquals("polished", start.styleId())
        assertEquals(Tone.FORMAL, start.tone)
        val menu = Perch.menu(prefs, chat)
        assertEquals("polished", menu.styles[menu.style].id)
        assertEquals(Tone.FORMAL, menu.tone)
    }

    @Test fun `each kind is remembered by itself, and a tone alone leaves the style to the settings`() {
        val prefs = prefs()
        prefs.remember(chat, tone = Tone.CASUAL)
        assertEquals(mapOf(chat to AppPicks(tone = Tone.CASUAL)), HotBar.apps(prefs))
        CleanupPrompts.selectStyle(prefs, CleanupStyle.POLISHED)
        assertEquals(InUse("polished", Tone.CASUAL, null), HotBar.inUse(prefs, chat))
        val start = HotBar.startPick(prefs, chat)!!
        assertEquals("polished", start.styleId())
        assertEquals(Tone.CASUAL, start.tone)
        // Going back to the settings' own tone is a pick too: it stays when the settings change.
        prefs.remember(chat, tone = Tone.MINE)
        assertNull(HotBar.startPick(prefs, chat))
        CleanupPrompts.selectTone(prefs, Tone.FORMAL)
        assertEquals(Tone.MINE, HotBar.inUse(prefs, chat).tone)
    }

    @Test fun `in every app, a pick becomes the setting itself`() {
        val prefs = prefs(Prefs.REMEMBER_STYLE to "everywhere", Prefs.REMEMBER_TONE to "everywhere", Prefs.REMEMBER_LANGUAGE to "everywhere")
        for (id in listOf("dev", "compact", "a", "quick_fix")) {
            prefs.remember(chat, id)
            assertEquals(id, CleanupPrompts.selectedId(prefs))
            assertEquals(id, HotBar.inUse(prefs, mail).style)
        }
        prefs.remember(null, "everyday", Tone.CASUAL)
        HotBar.rememberLanguage(prefs, null, "fr")
        assertEquals(InUse("everyday", Tone.CASUAL, "fr"), HotBar.inUse(prefs, mail))
        HotBar.rememberLanguage(prefs, chat, null)
        assertNull(HotBar.inUse(prefs, mail).language)
        assertTrue(HotBar.apps(prefs).isEmpty())
    }

    @Test fun `a recording pick writes nothing, even when remember is by app or everywhere`() {
        for (mode in listOf("app", "everywhere")) {
            val prefs = prefs(Prefs.REMEMBER_STYLE to mode, Prefs.REMEMBER_TONE to mode, Prefs.REMEMBER_LANGUAGE to mode)
            val before = prefs.all.toMap()
            HotBar.rememberPick(prefs, chat, pick(prefs, chat, "compact", Tone.CASUAL), remember = false)
            HotBar.rememberLanguage(prefs, chat, "es", remember = false)
            assertEquals(mode, before, prefs.all.toMap())
            assertEquals(InUse("everyday", Tone.MINE, null), HotBar.inUse(prefs, chat))
        }
    }

    @Test fun `once, nothing is kept, and an unknown app is the same`() {
        val once = prefs(Prefs.REMEMBER_STYLE to "once", Prefs.REMEMBER_TONE to "once", Prefs.REMEMBER_LANGUAGE to "once")
        for ((prefs, app) in listOf(once to chat, prefs() to null)) {
            val before = prefs.all.toMap()
            prefs.remember(app, "dev", Tone.CASUAL)
            HotBar.rememberLanguage(prefs, app, "es")
            assertEquals(before, prefs.all.toMap())
        }
    }

    @Test fun `once still starts from the saved app default, and a pick does not rewrite it`() {
        val prefs = prefs(Prefs.REMEMBER_STYLE to "once", Prefs.REMEMBER_TONE to "once", Prefs.REMEMBER_LANGUAGE to "once")
        HotBar.put(prefs, chat, AppPicks("dev", Tone.CASUAL, "es"))
        assertEquals(InUse("dev", Tone.CASUAL, "es"), HotBar.inUse(prefs, chat))
        assertEquals(InUse("everyday", Tone.MINE, null), HotBar.inUse(prefs, mail))
        val before = prefs.all.toMap()
        prefs.remember(chat, "compact", Tone.FORMAL)
        HotBar.rememberLanguage(prefs, chat, "fr")
        assertEquals(before, prefs.all.toMap())
        assertEquals(InUse("dev", Tone.CASUAL, "es"), HotBar.inUse(prefs, chat))
        assertEquals(
            listOf(UiText(CleanupStyle.DEV.title), UiText(Tone.CASUAL.label), UiText.Language("es")).joined(" · "),
            HotBar.describe(prefs, HotBar.apps(prefs).getValue(chat)),
        )
        assertTrue(HotBar.remembersByApp(prefs))
    }

    @Test fun `once falls back to the global setting when the app has no saved field`() {
        val prefs = prefs(Prefs.REMEMBER_STYLE to "once", Prefs.REMEMBER_TONE to "once", Prefs.REMEMBER_LANGUAGE to "once")
        CleanupPrompts.selectStyle(prefs, CleanupStyle.COMPACT)
        CleanupPrompts.selectTone(prefs, Tone.FORMAL)
        HotBar.put(prefs, chat, AppPicks(language = "es"))
        assertEquals(InUse("compact", Tone.FORMAL, "es"), HotBar.inUse(prefs, chat))
        HotBar.put(prefs, mail, AppPicks("dev"))
        assertEquals(InUse("dev", Tone.FORMAL, null), HotBar.inUse(prefs, mail))
    }

    @Test fun `the kinds can be mixed`() {
        val prefs = prefs(Prefs.REMEMBER_LANGUAGE to "everywhere", Prefs.REMEMBER_TONE to "once")
        prefs.remember(chat, "compact", Tone.CASUAL)
        HotBar.rememberLanguage(prefs, chat, "es")
        assertEquals(InUse("compact", Tone.MINE, "es"), HotBar.inUse(prefs, chat))
        assertEquals(InUse("everyday", Tone.MINE, "es"), HotBar.inUse(prefs, mail))
        HotBar.put(prefs, chat, AppPicks("compact", Tone.CASUAL, "fr"))
        prefs.remember(chat, "dev", Tone.FORMAL)
        HotBar.rememberLanguage(prefs, chat, "es")
        // Style stays by app, tone is once so the saved Casual stays, language is everywhere.
        assertEquals(InUse("dev", Tone.CASUAL, "es"), HotBar.inUse(prefs, chat))
        assertEquals(AppPicks("dev", Tone.CASUAL, "fr"), HotBar.apps(prefs).getValue(chat))
    }

    @Test fun `picks kept by app wait while another way is set`() {
        val prefs = prefs()
        prefs.remember(chat, "dev")
        prefs.edit().put(Prefs.REMEMBER_STYLE, "once").apply()
        assertEquals("dev", HotBar.inUse(prefs, chat).style)
        assertEquals(listOf(UiText(CleanupStyle.DEV.title)).joined(" · "), HotBar.describe(prefs, HotBar.apps(prefs).getValue(chat)))
        prefs.remember(chat, "compact")
        assertEquals("dev", HotBar.inUse(prefs, chat).style)
        prefs.edit().put(Prefs.REMEMBER_STYLE, "app").apply()
        assertEquals("dev", HotBar.inUse(prefs, chat).style)
    }

    @Test fun `a deleted prompt, a Custom that is gone and a language no longer offered count as not remembered`() {
        val prefs = prefs()
        prefs.remember(chat, "a")
        HotBar.rememberLanguage(prefs, chat, "es")
        assertEquals("a", HotBar.startPick(prefs, chat)!!.styleId())
        CleanupPrompts.delete(prefs, "a")
        prefs.edit().put(Prefs.TRANSLATION_LANGUAGES, "fr").apply()
        assertEquals(InUse("everyday", Tone.MINE, null), HotBar.inUse(prefs, chat))
        val picks = Prefs.HOT_BAR_APPS to """{"$chat":{"style":"custom"}}"""
        assertEquals("everyday", HotBar.inUse(prefs(picks), chat).style)
        // Custom of an older version is a saved style now, under the id the app remembers.
        val custom = prefs(picks, Prefs.CLEANUP_CUSTOM_STYLE to CleanupSettings(formatLists = false).encode())
        assertEquals("custom", HotBar.inUse(custom, chat).style)
        assertEquals(CleanupPrompts.CUSTOM_ID, HotBar.startPick(custom, chat)!!.styleId())
    }

    @Test fun `a style without a tone starts without one`() {
        val prefs = prefs()
        prefs.remember(chat, tone = Tone.CASUAL)
        prefs.remember(chat, "quick_fix")
        val start = HotBar.startPick(prefs, chat)!!
        assertEquals("quick_fix", start.styleId())
        assertNull(start.tone)
        // Only the tone differs, and the style in use has none.
        CleanupPrompts.selectStyle(prefs, CleanupStyle.QUICK_FIX)
        assertNull(HotBar.startPick(prefs, chat))
    }

    @Test fun `another style picked in the app names the tone it keeps`() {
        val prefs = prefs()
        prefs.remember(chat, tone = Tone.CASUAL)
        fun withTone(id: String, tone: Tone? = null, app: String = chat) = HotBar.withTone(prefs, app, pick(prefs, app, id, tone))
        assertEquals(Tone.CASUAL, withTone("compact").tone)
        assertEquals("compact", withTone("compact").styleId())
        assertEquals(Tone.FORMAL, withTone("compact", Tone.FORMAL).tone)
        assertNull(withTone("quick_fix").tone)
        assertEquals("quick_fix", withTone("quick_fix").styleId())
        assertNull(withTone("compact", app = mail).tone)
        assertEquals("compact", withTone("compact", app = mail).styleId())
    }

    @Test fun `back to the original language is remembered by app`() {
        val prefs = prefs()
        HotBar.rememberLanguage(prefs, chat, "es")
        HotBar.rememberLanguage(prefs, chat, null)
        assertNull(HotBar.inUse(prefs, chat).language)
        assertEquals("", HotBar.apps(prefs).getValue(chat).language)
        assertEquals(listOf(Perch.title(PerchLanguage.Original)).joined(" · "), HotBar.describe(prefs, HotBar.apps(prefs).getValue(chat)))
    }

    @Test fun `an app with only a tone of its own follows the settings for the rest`() {
        val prefs = prefs()
        HotBar.put(prefs, "  $chat  ", AppPicks(tone = Tone.CASUAL))
        CleanupPrompts.selectStyle(prefs, CleanupStyle.POLISHED)
        assertEquals(InUse("polished", Tone.CASUAL, null), HotBar.inUse(prefs, chat))
        // Everything back to "same as everywhere" forgets the app.
        HotBar.put(prefs, chat, AppPicks())
        assertTrue(HotBar.apps(prefs).isEmpty())
    }

    @Test fun `settings can set one app without changing the others or the settings`() {
        val prefs = prefs()
        HotBar.put(prefs, chat, AppPicks("polished", Tone.FORMAL, "fr"))
        assertEquals(InUse("polished", Tone.FORMAL, "fr"), HotBar.inUse(prefs, chat))
        assertEquals(InUse("everyday", Tone.MINE, null), HotBar.inUse(prefs, mail))
        assertEquals(CleanupStyle.EVERYDAY.id, CleanupPrompts.selectedId(prefs))
        assertEquals(Tone.MINE, CleanupPrompts.tone(prefs))
        HotBar.rememberLanguage(prefs, chat, null)
        assertEquals(
            listOf(UiText(CleanupStyle.POLISHED.title), UiText(Tone.FORMAL.label), Perch.title(PerchLanguage.Original)).joined(" · "),
            HotBar.describe(prefs, HotBar.apps(prefs).getValue(chat)),
        )
        prefs.edit().put(Prefs.REMEMBER_STYLE, "once").put(Prefs.REMEMBER_TONE, "once").put(Prefs.REMEMBER_LANGUAGE, "once").apply()
        assertEquals(InUse("polished", Tone.FORMAL, null), HotBar.inUse(prefs, chat))
        HotBar.put(prefs, chat, AppPicks("compact", Tone.CASUAL, "es"))
        assertEquals(InUse("compact", Tone.CASUAL, "es"), HotBar.inUse(prefs, chat))
        assertEquals(
            listOf(UiText(CleanupStyle.COMPACT.title), UiText(Tone.CASUAL.label), UiText.Language("es")).joined(" · "),
            HotBar.describe(prefs, HotBar.apps(prefs).getValue(chat)),
        )
    }

    @Test fun `a typed package name is trimmed, and a bad one is refused`() {
        assertEquals(chat, HotBar.packageName("  $chat  "))
        for (bad in listOf("", "  ", "Messages", "org example chat", ".chat", "org.", "1org.chat")) {
            assertNull(bad, HotBar.packageName(bad))
        }
        val prefs = prefs()
        HotBar.put(prefs, "Messages", AppPicks("dev"))
        assertTrue(HotBar.apps(prefs).isEmpty())
    }

    @Test fun `apps are forgotten one by one or all at once`() {
        val prefs = prefs()
        for (app in listOf(chat, mail)) prefs.remember(app, "dev")
        HotBar.forget(prefs, chat)
        assertEquals(setOf(mail), HotBar.apps(prefs).keys)
        HotBar.forgetAll(prefs)
        assertNull(prefs[Prefs.HOT_BAR_APPS])
    }

    @Test fun `the store round-trips, and a damaged entry costs only itself`() {
        val apps = mapOf(chat to AppPicks("compact", Tone.CASUAL, "es"), mail to AppPicks(language = ""))
        assertEquals(apps, HotBar.parse(HotBar.format(apps)))
        assertNull(HotBar.format(emptyMap()))
        for (bad in listOf(null, "", "broken", "[]")) assertEquals(bad, emptyMap<String, AppPicks>(), HotBar.parse(bad))
        assertEquals(
            mapOf(chat to AppPicks("dev")),
            HotBar.parse("""{"x":1,"y":{},"$mail":{"tone":"loud"},"$chat":{"style":"dev","tone":null,"language":7}}"""),
        )
    }

    @Test fun `the screen says what is remembered`() {
        val prefs = prefs()
        assertEquals(
            listOf(UiText(CleanupStyle.COMPACT.title), UiText(Tone.CASUAL.label), UiText.Language("es")).joined(" · "),
            HotBar.describe(prefs, AppPicks("compact", Tone.CASUAL, "es")),
        )
        assertEquals(Remember.BY_APP, Remember.of("from the future"))
    }
}
