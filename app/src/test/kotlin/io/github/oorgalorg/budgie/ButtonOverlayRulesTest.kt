package io.github.oorgalorg.budgie

import android.content.SharedPreferences
import io.github.oorgalorg.budgie.Prefs.cleanupMode
import io.github.oorgalorg.budgie.Prefs.translationLanguages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

/** The overlay's rules added in review round 1 of docs/specs/05-button-and-arc.md. */
class ButtonOverlayRulesTest {

    // --- The appearance table ---

    @Test
    fun `idle shows the budgie icon in the theme colors`() {
        assertEquals(ButtonLook(ButtonTone.THEME, ButtonIcon.BUDGIE, null), buttonLook(Dictation.Idle, cleanupThisDictation = true))
        assertEquals(ButtonLook(ButtonTone.THEME, ButtonIcon.BUDGIE, null), buttonLook(Dictation.Idle, cleanupThisDictation = false))
    }

    @Test
    fun `recording sings in purple with cleanup and in red without`() {
        assertEquals(ButtonLook(ButtonTone.CLEANUP, ButtonIcon.NONE, BudgieView.Mode.SING), buttonLook(Dictation.Recording(1), true))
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

    /** What the service computes for the idle button's D2 actions. */
    private fun actionsInput(prefs: SharedPreferences): Pair<List<String>, String> {
        val offered = Translation.offered(prefs.translationLanguages(), prefs[Prefs.LANGUAGE], prefs.postProcessingTarget().isConfigured)
        return offered to prefs.cleanupMode()
    }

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
        // A provider whose key is required: without the key only English is offered.
        val openAi = mapOf<Any, Any>(CloudTask.POST_PROCESSING.providerPref to CloudProvider.OPENAI.prefValue)
        assertTrue(input(openAi + (CloudProvider.OPENAI.keyPref to "key")) != input(openAi))
    }

    @Test
    fun `keep screen on and the glow re-render the button in any state`() {
        assertEquals(setOf("keep_screen_on", "edge_glow"), BUTTON_LOOK_KEYS)
        assertTrue((BUTTON_LOOK_KEYS intersect BUTTON_ACTION_KEYS).isEmpty())
    }

    // --- The arc ---

    @Test
    fun `chips fit beside a blocked inward direction, all on one side`() {
        // A narrow safe area: at 100 dp straight inwards would cross the left edge, so the arc
        // takes the range above or below it.
        val safe = Box(0, 0, 150, 840)
        val centreX = 150f - 8 - 28
        val centreY = 420f
        val layout = RadialMenu.fit(2, centreX, centreY, safe, rightEdge = true, density = 1f)
        assertTrue(layout.fits)
        assertEquals(100f, layout.radius, 1e-3f)
        val clearance = RadialMenu.CHIP_DP * RadialMenu.HIGHLIGHT_SCALE / 2 + RadialMenu.EDGE_CLEARANCE_DP
        for (i in layout.angles.indices) {
            val x = centreX + layout.chipX(i)
            val y = centreY + layout.chipY(i)
            assertTrue("chip $i at x $x", x - clearance >= safe.left && x + clearance <= safe.right)
            assertTrue("chip $i at y $y", y - clearance >= safe.top && y + clearance <= safe.bottom)
            assertTrue("chip $i behind the button", x <= centreX)
            // Away from straight inwards (π on the right edge), where it couldn't fit.
            val offInward = atan2(abs(layout.chipY(i)), -layout.chipX(i))
            assertTrue("chip $i straight inwards", offInward > 0.5f)
        }
        val above = layout.angles.indices.map { layout.chipY(it) < 0 }
        assertTrue("on one side: $above", above.all { it } || above.none { it })
        assertTrue(hypot(layout.chipX(1) - layout.chipX(0), layout.chipY(1) - layout.chipY(0)) >= RadialMenu.MIN_CENTRE_DISTANCE_DP - 1e-3f)
    }

    @Test
    fun `exactly the dead zone's distance picks nothing`() {
        val layout = RadialMenu.fit(2, 300f, 420f, Box(0, 0, 412, 840), rightEdge = true, density = 1f)
        assertEquals(60f, layout.deadZone, 1e-3f)
        for (i in layout.angles.indices) {
            val dx = (layout.deadZone * kotlin.math.cos(layout.angles[i])).toFloat()
            val dy = (layout.deadZone * kotlin.math.sin(layout.angles[i])).toFloat()
            // Scaled onto the circle so float rounding can't put it just outside.
            val scale = layout.deadZone / hypot(dx, dy)
            assertEquals(-1, RadialMenu.hit(dx * scale, dy * scale, layout))
        }
        assertEquals(-1, RadialMenu.hit(-60f, 0f, ArcLayout(100f, listOf(PI), PI / 8, 60f, true)))
        assertEquals(0, RadialMenu.hit(-61f, 0f, ArcLayout(100f, listOf(PI), PI / 8, 60f, true)))
    }

    // --- The gesture ---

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
