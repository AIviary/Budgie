package io.github.oorgalorg.budgie

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sin

class RadialMenuTest {

    @Test fun `the skip chip is on the arc only when cleanup is Always`() {
        assertTrue(RadialMenu.skipCleanupOnArc(Prefs.CLEANUP_ALWAYS))
        assertFalse(RadialMenu.skipCleanupOnArc(Prefs.CLEANUP_HOLD))
        assertFalse(RadialMenu.skipCleanupOnArc(Prefs.CLEANUP_NEVER))
    }

    @Test fun `Always adds the skip chip and keeps languages, plus and settings`() {
        val choices = RadialMenu.choices(listOf("es", "de"), skipCleanup = true)
        assertEquals(
            listOf(
                ArcChoice.Language("es"),
                ArcChoice.Language("de"),
                ArcChoice.SkipCleanup,
                ArcChoice.AddLanguage,
                ArcChoice.Settings,
            ),
            choices,
        )
        assertEquals(listOf("ES", "DE", "", "+", "⚙"), choices.map(RadialMenu::chipLabel))
        assertEquals(
            listOf("ES", "DE", "Skip AI cleanup", "Add language", "Settings"),
            choices.map(RadialMenu::chipDescription),
        )
    }

    @Test fun `Hold and Never keep the old arc without the skip chip`() {
        val hold = RadialMenu.choices(listOf("es"), RadialMenu.skipCleanupOnArc(Prefs.CLEANUP_HOLD))
        val never = RadialMenu.choices(emptyList(), RadialMenu.skipCleanupOnArc(Prefs.CLEANUP_NEVER))
        assertEquals(
            listOf(ArcChoice.Language("es"), ArcChoice.AddLanguage, ArcChoice.Settings),
            hold,
        )
        assertEquals(listOf(ArcChoice.AddLanguage, ArcChoice.Settings), never)
        assertFalse(hold.contains(ArcChoice.SkipCleanup))
        assertFalse(never.contains(ArcChoice.SkipCleanup))
    }

    @Test fun `hit still picks the skip chip among the other chips`() {
        val choices = RadialMenu.choices(listOf("es", "de"), skipCleanup = true)
        val angles = RadialMenu.angles(choices.size, onRightEdge = true)
        val skipIndex = choices.indexOf(ArcChoice.SkipCleanup)
        val (dx, dy) = RadialMenu.position(angles[skipIndex], 100f)
        assertEquals(skipIndex, RadialMenu.hit(dx, dy, angles, deadZone = 50f))
        assertEquals(ArcChoice.SkipCleanup, choices[skipIndex])
        val languageIndex = choices.indexOf(ArcChoice.Language("es"))
        val languagePos = RadialMenu.position(angles[languageIndex], 100f)
        assertEquals(languageIndex, RadialMenu.hit(languagePos.first, languagePos.second, angles, deadZone = 50f))
    }

    @Test fun `neighbour chips do not overlap at the largest arc`() {
        val languages = List(Translation.MAX_LANGUAGES) { i -> "l$i" }
        for (skip in listOf(false, true)) {
            val count = RadialMenu.choices(languages, skipCleanup = skip).size
            val radius = RadialMenu.radiusDp(count)
            val angles = RadialMenu.angles(count, onRightEdge = true)
            val step = abs(angles[0] - angles[1])
            val chord = (2.0 * radius * sin(step / 2)).toFloat()
            assertTrue("count=$count chord=$chord", chord + 1e-3f >= RadialMenu.CHIP_DIAMETER_DP)
        }
        assertEquals(RadialMenu.MIN_RADIUS_DP, RadialMenu.radiusDp(8), 0.05f)
        assertTrue(RadialMenu.radiusDp(9) > RadialMenu.MIN_RADIUS_DP)
    }
}
