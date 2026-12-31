package io.github.oorgalorg.budgie

import android.content.SharedPreferences
import io.github.oorgalorg.budgie.Prefs.cleanupMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The overlay's rules added in review round 1 of docs/specs/05-button-and-arc.md. */
class ButtonOverlayRulesTest {

    // --- The appearance table ---

    @Test
    fun `idle shows the budgie icon in the theme colors`() {
        assertEquals(ButtonLook(ButtonTone.THEME, ButtonIcon.BUDGIE, null), buttonLook(Dictation.Idle, cleanupThisDictation = true))
        assertEquals(ButtonLook(ButtonTone.THEME, ButtonIcon.BUDGIE, null), buttonLook(Dictation.Idle, cleanupThisDictation = false))
    }

    @Test
    fun `recording sings in purple with the cleanup mark with cleanup, and in red without`() {
        assertEquals(
            ButtonLook(ButtonTone.CLEANUP, ButtonIcon.NONE, BudgieView.Mode.SING, cleanupMark = true),
            buttonLook(Dictation.Recording(1), true),
        )
        assertEquals(ButtonLook(ButtonTone.RECORDING, ButtonIcon.NONE, BudgieView.Mode.SING), buttonLook(Dictation.Recording(1), false))
    }

    @Test
    fun `transcribing bobs, and flaps once the text is being polished`() {
        assertEquals(ButtonLook(ButtonTone.BUSY, ButtonIcon.NONE, BudgieView.Mode.BOB), buttonLook(Dictation.Transcribing(1), true))
        assertEquals(
            ButtonLook(ButtonTone.BUSY, ButtonIcon.NONE, BudgieView.Mode.FLAP),
            buttonLook(Dictation.Transcribing(1, RetryPayload.Text("t"), isPolishing = true), false),
        )
    }

    @Test
    fun `inserting bobs on the busy color`() {
        assertEquals(ButtonLook(ButtonTone.BUSY, ButtonIcon.NONE, BudgieView.Mode.BOB), buttonLook(Dictation.Inserting(1), true))
    }

    @Test
    fun `retry shows the retry icon on orange whatever was kept`() {
        val look = ButtonLook(ButtonTone.RETRY, ButtonIcon.RETRY, null)
        assertEquals(look, buttonLook(Dictation.Retry(RetryPayload.Audio(ByteArray(2))), true))
        assertEquals(look, buttonLook(Dictation.Retry(RetryPayload.Text("t")), false))
    }

    // --- Retrying a refused button window ---

    @Test
    fun `scheduled retries back off to 30 s`() {
        val delays = (1..8).map { ButtonRetry.delayMs(it) }
        assertEquals(listOf(1_000L, 2_000L, 4_000L, 8_000L, 16_000L, 30_000L, 30_000L, 30_000L), delays)
    }

    @Test
    fun `the user is told once, at the third failure in a row`() {
        var told = false
        val toasts = mutableListOf<Int>()
        for (failures in 1..10) {
            if (ButtonRetry.tellNow(failures, told)) {
                told = true
                toasts += failures
            }
        }
        assertEquals(listOf(ButtonRetry.TELL_AFTER), toasts)
        assertEquals(3, ButtonRetry.TELL_AFTER)
    }

    // --- Which pref changes re-render the button ---

    /** Records every key read through it. */
    private class ReadLog(private val inner: SharedPreferences) : SharedPreferences by inner {
        val keys = mutableSetOf<String>()
        override fun getString(key: String, defValue: String?): String? = inner.getString(key, defValue).also { keys += key }
        override fun getBoolean(key: String, defValue: Boolean): Boolean = inner.getBoolean(key, defValue).also { keys += key }
        override fun getInt(key: String, defValue: Int): Int = inner.getInt(key, defValue).also { keys += key }
        override fun getLong(key: String, defValue: Long): Long = inner.getLong(key, defValue).also { keys += key }
        override fun getFloat(key: String, defValue: Float): Float = inner.getFloat(key, defValue).also { keys += key }
        override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? =
            inner.getStringSet(key, defValues).also { keys += key }
        override fun contains(key: String): Boolean = inner.contains(key).also { keys += key }
    }

    /** The idle button's actions, and the mode, which also decides its hold action. */
    private fun actionsInput(prefs: SharedPreferences): Pair<List<PerchPick>, String> = Perch.actions(prefs, "chat") to prefs.cleanupMode()

    private val providerValues: List<String?> = listOf(null, "", "unknown") + CloudProvider.entries.map { it.prefValue }

    @Test
    fun `every key the actions read is one that re-renders them, apart from the model`() {
        val models = CloudTask.POST_PROCESSING.providers.map { CloudTask.POST_PROCESSING.modelPref(it) }.toSet()
        for (provider in providerValues) {
            for (mode in listOf(null, Prefs.CLEANUP_ALWAYS, Prefs.CLEANUP_NEVER)) {
                val values = mutableListOf<Pair<Any, Any>>(
                    Prefs.TRANSLATION_LANGUAGES to "es,en,de",
                    Prefs.LANGUAGE to "de",
                    CUSTOM_BASE_URL_PREF to "https://example.org",
                )
                if (provider != null) values += CloudTask.POST_PROCESSING.providerPref to provider
                if (mode != null) values += Prefs.CLEANUP_MODE to mode
                CloudProvider.entries.forEach { values += it.keyPref to "key" }
                val log = ReadLog(FakePrefs(*values.toTypedArray()))
                actionsInput(log)
                val unexpected = log.keys - BUTTON_ACTION_KEYS - models
                assertTrue("provider $provider, mode $mode: $unexpected", unexpected.isEmpty())
            }
        }
    }

    @Test
    fun `the cleanup model never changes the actions`() {
        for (provider in CloudTask.POST_PROCESSING.providers) {
            val model = CloudTask.POST_PROCESSING.modelPref(provider)
            fun withModel(value: String) = FakePrefs(
                Prefs.TRANSLATION_LANGUAGES to "es,en",
                CloudTask.POST_PROCESSING.providerPref to provider.prefValue,
                provider.keyPref to "key",
                CUSTOM_BASE_URL_PREF to "https://example.org",
                model to value,
            )
            assertEquals(provider.prefValue, actionsInput(withModel("")), actionsInput(withModel("some-model")))
        }
    }

    @Test
    fun `each action key can change the actions`() {
        val base = mutableMapOf<Any, Any>(
            Prefs.TRANSLATION_LANGUAGES to "es,en",
            CloudTask.POST_PROCESSING.providerPref to CloudProvider.CUSTOM.prefValue,
            CUSTOM_BASE_URL_PREF to "https://example.org",
        )
        fun input(extra: Map<Any, Any>) = actionsInput(FakePrefs(*(base + extra).toList().toTypedArray()))
        val plain = input(emptyMap())
        assertTrue(input(mapOf(Prefs.TRANSLATION_LANGUAGES to "fr")) != plain)
        assertTrue(input(mapOf(Prefs.LANGUAGE to "es")) != plain)
        assertTrue(input(mapOf(Prefs.CLEANUP_MODE to Prefs.CLEANUP_ALWAYS)) != plain)
        assertTrue(input(mapOf(Prefs.USE_POST_PROCESSING to true)) != plain)
        assertTrue(input(mapOf(CloudTask.POST_PROCESSING.providerPref to "unknown")) != plain)
        assertTrue(input(mapOf(CUSTOM_BASE_URL_PREF to "")) != plain)
        assertTrue(input(mapOf(Prefs.SELECTED_CLEANUP_PROMPT to "dev")) != plain)
        assertTrue(input(mapOf(Prefs.CUSTOM_CLEANUP_PROMPTS to """[{"id":"a","name":"Mine","text":"Fix it"}]""")) != plain)
        assertTrue(input(mapOf(Prefs.CUSTOM_CLEANUP_PROMPTS to "broken", Prefs.CUSTOM_CLEANUP_PROMPTS_UNREADABLE to
            """[{"id":"a","name":"Mine","text":"Fix it"}]""")) != plain)
        assertTrue(input(mapOf(Prefs.SIMPLE_REWRITE_LEVEL to "rewrite")) != plain)
        for (switch in listOf(
            Prefs.SIMPLE_FIX_RECOGNITION, Prefs.SIMPLE_QUESTION_MARKS, Prefs.SIMPLE_DROP_RESTARTS, Prefs.SIMPLE_KEEP_CORRECTIONS,
            Prefs.SIMPLE_REMOVE_FILLERS, Prefs.SIMPLE_FORMAT_LISTS,
        )) assertTrue(switch.key, input(mapOf(switch to false)) != plain)
        for (switch in listOf(Prefs.SIMPLE_SPOKEN_PUNCTUATION)) assertTrue(switch.key, input(mapOf(switch to true)) != plain)
        assertTrue(input(mapOf(Prefs.COMPACT_LENGTH to "minimal")) != plain)
        val picks = Prefs.HOT_BAR_APPS to """{"chat":{"style":"dev","tone":"casual","language":"es"}}"""
        val remembered = input(mapOf(picks))
        assertTrue(remembered != plain)
        // Once still starts from the saved app default, so the actions stay the same.
        for (mode in listOf(Prefs.REMEMBER_STYLE, Prefs.REMEMBER_TONE, Prefs.REMEMBER_LANGUAGE)) {
            assertEquals(mode.key, remembered, input(mapOf(picks, mode to "once")))
            assertTrue(mode.key, input(mapOf(picks, mode to "everywhere")) != remembered)
        }
        val everywhere = Prefs.REMEMBER_LANGUAGE to "everywhere"
        assertTrue(input(mapOf(everywhere, Prefs.HOT_BAR_LANGUAGE to "es")) != input(mapOf(everywhere)))
        // A provider whose key is required: without the key only English is offered.
        val openAi = mapOf<Any, Any>(CloudTask.POST_PROCESSING.providerPref to CloudProvider.OPENAI.prefValue)
        assertTrue(input(openAi + (CloudProvider.OPENAI.keyPref to "key")) != input(openAi))
    }

    @Test
    fun `keep screen on, the glow, the colors, the opacity, the text size, the outline and the state words re-render the button in any state`() {
        assertEquals(
            setOf(
                "keep_screen_on", "edge_glow", "button_color_idle", "button_color_recording", "button_color_cleanup",
                "button_opacity_idle", "button_opacity_recording", "button_opacity_cleanup", "perch_text_percent",
                "button_outline", "button_state_words",
            ),
            BUTTON_LOOK_KEYS,
        )
        assertTrue((BUTTON_LOOK_KEYS intersect BUTTON_ACTION_KEYS).isEmpty())
    }

    // --- The gesture ---

    // --- TalkBack custom actions ---

    @Test
    fun `a custom action is the pick advertised for that id, if it is still offered`() {
        val ids = intArrayOf(10, 11, 12)
        val spanish = PerchPick(null, PerchLanguage.Into("es"))
        val german = PerchPick(PerchStyle.AsSpoken)
        val polish = PerchPick(null, tone = Tone.CASUAL)
        val advertised = listOf(spanish, german, polish)
        assertEquals(spanish, spokenActionPick(10, ids, advertised, advertised))
        assertEquals(german, spokenActionPick(11, ids, advertised, listOf(german, polish, spanish)))
        assertEquals(null, spokenActionPick(10, ids, advertised, listOf(german, polish)))
        assertEquals(null, spokenActionPick(99, ids, advertised, advertised))
        assertEquals(null, spokenActionPick(10, ids, emptyList(), advertised))
    }

    @Test
    fun `a press reports whether it is a drag`() {
        val gesture = ButtonGesture(10f)
        assertFalse(gesture.isDragging)
        gesture.down(0f, 0f, "idle")
        assertFalse(gesture.isDragging)
        gesture.move(4f, 0f)
        assertFalse(gesture.isDragging)
        gesture.move(20f, 0f)
        assertTrue(gesture.isDragging)
        gesture.abandon()
        assertFalse(gesture.isDragging)
    }

    @Test
    fun `a press is open from down until up, cancel or abandon, even after a stale hold`() {
        val gesture = ButtonGesture(10f)
        assertFalse(gesture.isActive)
        gesture.down(0f, 0f, "idle")
        assertTrue(gesture.isActive)
        gesture.holdElapsed("recording")
        assertTrue(gesture.isActive)
        gesture.up(0f, 0f, "recording")
        assertFalse(gesture.isActive)
        gesture.down(0f, 0f, "idle")
        gesture.cancel()
        assertFalse(gesture.isActive)
        gesture.down(0f, 0f, "idle")
        gesture.abandon()
        assertFalse(gesture.isActive)
    }
}
