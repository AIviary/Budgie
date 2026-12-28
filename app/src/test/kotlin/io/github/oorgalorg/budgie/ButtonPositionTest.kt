package io.github.oorgalorg.budgie

import io.github.oorgalorg.budgie.Prefs.buttonPosition
import io.github.oorgalorg.budgie.Prefs.putButtonPosition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Where the button and its satellites sit: the stored position per orientation (PR 6's prefs)
 * and the pure placement of [OverlayGeometry] (docs/specs/05-button-and-arc.md).
 */
internal class ButtonPositionTest {

    // The button window is 56 dp, the margin 8 dp: at density 1 that is 56 and 8 pixels.
    private val window = 56
    private val margin = 8
    /** A safe area that doesn't start at 0, so a formula that forgets its origin shows. */
    private val safe = Box(left = 20, top = 100, right = 420, bottom = 900)

    private fun right(fraction: Float) = Prefs.ButtonPosition(rightEdge = true, yFraction = fraction)
    private fun left(fraction: Float) = Prefs.ButtonPosition(rightEdge = false, yFraction = fraction)

    // --- The stored position (PR 6) ---

    @Test fun `with nothing stored the button sits halfway down the right edge in both orientations`() {
        val prefs = FakePrefs()
        assertEquals(right(0.5f), prefs.buttonPosition(landscape = false))
        assertEquals(right(0.5f), prefs.buttonPosition(landscape = true))
    }

    @Test fun `each orientation keeps its own edge and height`() {
        val prefs = FakePrefs()
        prefs.edit().putButtonPosition(landscape = false, position = left(0.7f)).apply()
        prefs.edit().putButtonPosition(landscape = true, position = right(0.25f)).apply()
        assertEquals(left(0.7f), prefs.buttonPosition(landscape = false))
        assertEquals(right(0.25f), prefs.buttonPosition(landscape = true))
        // Placing it in landscape again leaves portrait alone.
        prefs.edit().putButtonPosition(landscape = true, position = left(0.9f)).apply()
        assertEquals(left(0.7f), prefs.buttonPosition(landscape = false))
    }

    @Test fun `landscape borrows each field from portrait until it has its own`() {
        val portraitOnly = FakePrefs(Prefs.BUTTON_RIGHT_EDGE_PORTRAIT to false, Prefs.BUTTON_Y_PORTRAIT to 0.125f)
        assertEquals(left(0.125f), portraitOnly.buttonPosition(landscape = true))
        // Only the edge stored for landscape: the height still comes from portrait.
        val edgeOnly = FakePrefs(
            Prefs.BUTTON_RIGHT_EDGE_PORTRAIT to false, Prefs.BUTTON_Y_PORTRAIT to 0.125f,
            Prefs.BUTTON_RIGHT_EDGE_LANDSCAPE to true,
        )
        assertEquals(right(0.125f), edgeOnly.buttonPosition(landscape = true))
        // Only the height stored for landscape: the edge still comes from portrait.
        val heightOnly = FakePrefs(Prefs.BUTTON_RIGHT_EDGE_PORTRAIT to false, Prefs.BUTTON_Y_LANDSCAPE to 0.875f)
        assertEquals(left(0.875f), heightOnly.buttonPosition(landscape = true))
    }

    @Test fun `a stored height outside 0 to 1 is read clamped`() {
        assertEquals(1f, FakePrefs(Prefs.BUTTON_Y_PORTRAIT to 3.5f).buttonPosition(false).yFraction)
        assertEquals(0f, FakePrefs(Prefs.BUTTON_Y_PORTRAIT to -0.4f).buttonPosition(false).yFraction)
        assertEquals(1f, FakePrefs(Prefs.BUTTON_Y_LANDSCAPE to 9f).buttonPosition(true).yFraction)
    }

    // --- Box ---

    @Test fun `a box knows its size and its integer midpoints`() {
        val box = Box(left = 10, top = 20, right = 111, bottom = 221)
        assertEquals(101, box.width)
        assertEquals(201, box.height)
        assertEquals(60, box.centerX)
        assertEquals(120, box.centerY)
    }

    // --- buttonSpot ---

    @Test fun `on the right edge the window ends a margin inside the safe area`() {
        // y: 100 + 0.25 × 800 − 28.
        assertEquals(Spot(420 - 56 - 8, 272), OverlayGeometry.buttonSpot(safe, right(0.25f), window, margin))
        assertEquals(Spot(356, 472), OverlayGeometry.buttonSpot(safe, right(0.5f), window, margin))
    }

    @Test fun `on the left edge the window starts a margin inside the safe area`() {
        assertEquals(Spot(20 + 8, 672), OverlayGeometry.buttonSpot(safe, left(0.75f), window, margin))
    }

    @Test fun `the top and the bottom stop a margin inside the safe area`() {
        assertEquals(Spot(356, 108), OverlayGeometry.buttonSpot(safe, right(0f), window, margin))
        assertEquals(Spot(28, 900 - 56 - 8), OverlayGeometry.buttonSpot(safe, left(1f), window, margin))
    }

    @Test fun `a safe area shorter than the window pins it below the top margin instead of throwing`() {
        val flat = Box(left = 0, top = 100, right = 400, bottom = 140)
        for (fraction in listOf(0f, 0.5f, 1f)) {
            assertEquals(108, OverlayGeometry.buttonSpot(flat, right(fraction), window, margin).y)
        }
    }

    @Test fun `placement scales with the density`() {
        // At 2.75 the window is 154 px and the margin 22 px.
        val big = Box(left = 0, top = 66, right = 1133, bottom = 2266)
        assertEquals(Spot(1133 - 154 - 22, 66 + 1100 - 77), OverlayGeometry.buttonSpot(big, right(0.5f), 154, 22))
        assertEquals(Spot(22, 66 + 22), OverlayGeometry.buttonSpot(big, left(0f), 154, 22))
    }

    // --- dragSpot ---

    @Test fun `a drag moves x freely and clamps y to the safe area`() {
        val start = Spot(356, 472)
        assertEquals(Spot(306, 502), OverlayGeometry.dragSpot(start, -50f, 30f, safe, window))
        // Past the safe area's sides: x follows the finger.
        assertEquals(Spot(-44, 472), OverlayGeometry.dragSpot(start, -400f, 0f, safe, window))
        assertEquals(Spot(556, 472), OverlayGeometry.dragSpot(start, 200f, 0f, safe, window))
        // Past the top and the bottom: y stops at the safe area, with no margin.
        assertEquals(Spot(356, 100), OverlayGeometry.dragSpot(start, 0f, -1000f, safe, window))
        assertEquals(Spot(356, 900 - 56), OverlayGeometry.dragSpot(start, 0f, 1000f, safe, window))
    }

    @Test fun `a drag in a safe area shorter than the window keeps y at its top`() {
        val flat = Box(left = 0, top = 100, right = 400, bottom = 140)
        assertEquals(100, OverlayGeometry.dragSpot(Spot(300, 100), 0f, 500f, flat, window).y)
    }

    // --- droppedPosition ---

    @Test fun `a drop picks the edge by the window's centre`() {
        // The safe area's centre is x 220; the window's centre is x + 28.
        assertTrue(OverlayGeometry.droppedPosition(Spot(193, 472), safe, window).rightEdge)
        assertFalse(OverlayGeometry.droppedPosition(Spot(191, 472), safe, window).rightEdge)
        // Exactly on the centre is not right of it.
        assertFalse(OverlayGeometry.droppedPosition(Spot(192, 472), safe, window).rightEdge)
    }

    @Test fun `a drop stores the centre's height as a fraction of the safe area`() {
        // Centre y 300 is 200 px into the 800 px safe height.
        assertEquals(0.25f, OverlayGeometry.droppedPosition(Spot(30, 272), safe, window).yFraction, 1e-6f)
        assertEquals(0.75f, OverlayGeometry.droppedPosition(Spot(30, 672), safe, window).yFraction, 1e-6f)
    }

    @Test fun `a drop above or below the safe area is clamped`() {
        assertEquals(0f, OverlayGeometry.droppedPosition(Spot(30, -300), safe, window).yFraction)
        assertEquals(1f, OverlayGeometry.droppedPosition(Spot(30, 5000), safe, window).yFraction)
    }

    @Test fun `a drop in a safe area with no height doesn't divide by zero`() {
        val line = Box(left = 0, top = 100, right = 400, bottom = 100)
        val dropped = OverlayGeometry.droppedPosition(Spot(30, 90), line, window)
        assertTrue(dropped.yFraction in 0f..1f)
    }

    @Test fun `dropping and placing again keeps the height of an unclamped drop`() {
        for (density in listOf(1f, 2.75f)) {
            val w = (56 * density).toInt()
            val m = (8 * density).toInt()
            val area = Box(left = 0, top = (24 * density).toInt(), right = (412 * density).toInt(), bottom = (840 * density).toInt())
            var y = area.top + m
            while (y <= area.bottom - w - m) {
                val dropped = OverlayGeometry.droppedPosition(Spot(area.right - w - m, y), area, w)
                assertEquals("density $density y $y", y, OverlayGeometry.buttonSpot(area, dropped, w, m).y)
                y += 7
            }
        }
    }

    // --- The message, the ✕, the ring and the arc ---

    @Test fun `a message sits above the ring, from the button's edge inwards`() {
        // Ring 128 (radius 64), gap 8, message 100 × 40, button centre y 500.
        val onRight = OverlayGeometry.feedbackSpot(500, 128, 8, margin, safe, rightEdge = true, width = 100, height = 40)
        assertEquals(Spot(420 - 8 - 100, 500 - 64 - 8 - 40), onRight)
        val onLeft = OverlayGeometry.feedbackSpot(500, 128, 8, margin, safe, rightEdge = false, width = 100, height = 40)
        assertEquals(Spot(20 + 8, 388), onLeft)
    }

    @Test fun `near the top a message goes below the ring`() {
        // Above would be y 107, inside the top margin (108).
        val onRight = OverlayGeometry.feedbackSpot(219, 128, 8, margin, safe, rightEdge = true, width = 100, height = 40)
        assertEquals(Spot(312, 219 + 64 + 8), onRight)
        val onLeft = OverlayGeometry.feedbackSpot(219, 128, 8, margin, safe, rightEdge = false, width = 100, height = 40)
        assertEquals(Spot(28, 291), onLeft)
    }

    @Test fun `a message that just fits above stays above`() {
        // Above is exactly the top margin: 220 − 64 − 8 − 40 = 108.
        assertEquals(108, OverlayGeometry.feedbackSpot(220, 128, 8, margin, safe, true, 100, 40).y)
    }

    @Test fun `the discard window sits beside the button on the inner side, centred on it`() {
        // Button window 56 at (300, 400), discard window 48: centred means y 400 + 28 − 24.
        assertEquals(Spot(252, 404), OverlayGeometry.besideSpot(Spot(300, 400), 56, 48, 48, rightEdge = true))
        assertEquals(Spot(356, 404), OverlayGeometry.besideSpot(Spot(300, 400), 56, 48, 48, rightEdge = false))
    }

    @Test fun `a window centred on a point`() {
        assertEquals(Spot(36, 136), OverlayGeometry.centredOn(100, 200, 128, 128))
        assertEquals(Spot(98, 190), OverlayGeometry.centredOn(100, 200, 5, 21))
    }

    @Test fun `landscape means wider than tall`() {
        assertTrue(OverlayGeometry.isLandscape(2400, 1080))
        assertFalse(OverlayGeometry.isLandscape(1080, 2400))
        assertFalse(OverlayGeometry.isLandscape(1000, 1000))
    }
}
