package io.github.oorgalorg.budgie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/** The arc's choices, its fitted layout (D1 (a)) and its hit test. */
internal class RadialMenuTest {

    // --- Choices ---

    @Test fun `languages come first, then the skip chip, then add and settings`() {
        assertEquals(
            listOf(
                ArcChoice.Language("fr"), ArcChoice.Language("es"), ArcChoice.SkipCleanup,
                ArcChoice.AddLanguage, ArcChoice.Settings,
            ),
            RadialMenu.choices(listOf("fr", "es"), skipCleanup = true),
        )
        assertEquals(
            listOf(ArcChoice.Language("en"), ArcChoice.AddLanguage, ArcChoice.Settings),
            RadialMenu.choices(listOf("en"), skipCleanup = false),
        )
        assertEquals(listOf(ArcChoice.AddLanguage, ArcChoice.Settings), RadialMenu.choices(emptyList(), skipCleanup = false))
        assertEquals(
            listOf(ArcChoice.SkipCleanup, ArcChoice.AddLanguage, ArcChoice.Settings),
            RadialMenu.choices(emptyList(), skipCleanup = true),
        )
    }

    @Test fun `six languages and the skip chip make the most chips`() {
        val six = listOf("en", "de", "fr", "es", "it", "nl")
        assertEquals(9, RadialMenu.MAX_CHIPS)
        assertEquals(RadialMenu.MAX_CHIPS, RadialMenu.choices(six, skipCleanup = true).size)
    }

    @Test fun `the skip chip is offered only when the saved mode is Always`() {
        assertTrue(RadialMenu.skipCleanupOnArc(Prefs.CLEANUP_ALWAYS))
        assertFalse(RadialMenu.skipCleanupOnArc(Prefs.CLEANUP_HOLD))
        assertFalse(RadialMenu.skipCleanupOnArc(Prefs.CLEANUP_NEVER))
    }

    @Test fun `chips show the code in capitals, an icon for skip, plus and a gear`() {
        val choices = RadialMenu.choices(listOf("es", "xx"), skipCleanup = true)
        assertEquals(listOf("ES", "XX", "", "+", "⚙"), choices.map(RadialMenu::chipLabel))
    }

    @Test fun `TalkBack reads a language's name and the other chips' names`() {
        val choices = RadialMenu.choices(listOf("es", "de", "xx"), skipCleanup = true)
        assertEquals(
            listOf("Spanish", "German", "xx", "Skip AI cleanup", "Add language", "Settings"),
            choices.map(RadialMenu::chipDescription),
        )
    }

    @Test fun `the highlight shows what the release does`() {
        val spanish = ArcChoice.Language("es")
        assertEquals(SignalColors.CLEANUP, RadialMenu.highlightColor(spanish, cleanupThisDictation = true))
        assertEquals(SignalColors.RECORDING, RadialMenu.highlightColor(spanish, cleanupThisDictation = false))
        for (cleanup in listOf(true, false)) {
            assertEquals(SignalColors.RECORDING, RadialMenu.highlightColor(ArcChoice.SkipCleanup, cleanup))
            assertEquals(SignalColors.RETRY, RadialMenu.highlightColor(ArcChoice.AddLanguage, cleanup))
            assertEquals(SignalColors.RETRY, RadialMenu.highlightColor(ArcChoice.Settings, cleanup))
        }
    }

    // --- The fitted layout ---

    /** One button on one screen: the safe area and the button's centre, in pixels. */
    private data class Place(
        val name: String, val safe: Box, val cx: Float, val cy: Float, val right: Boolean, val density: Float,
    )

    private val screensDp = listOf(412 to 840, 840 to 364, 700 to 320)
    private val densities = listOf(1f, 2.75f)
    private val fractions = listOf(0f, 0.25f, 0.5f, 0.75f, 1f)

    /** A safe area of [w] × [h] dp that doesn't start at 0, as one below a status bar and beside a cutout. */
    private fun safeArea(w: Int, h: Int, d: Float): Box {
        val left = (10 * d).roundToInt()
        val top = (24 * d).roundToInt()
        return Box(left, top, left + (w * d).roundToInt(), top + (h * d).roundToInt())
    }

    /** The button's centre as the overlay places it: 36 dp (margin plus half the window) from its edge. */
    private fun place(w: Int, h: Int, d: Float, right: Boolean, fraction: Float): Place {
        val safe = safeArea(w, h, d)
        val inset = 36 * d
        val cx = if (right) safe.right - inset else safe.left + inset
        val cy = (safe.top + fraction * (safe.bottom - safe.top)).coerceIn(safe.top + inset, safe.bottom - inset)
        return Place("${w}x$h dp, density $d, ${if (right) "right" else "left"} edge at $fraction", safe, cx, cy, right, d)
    }

    private val everyPlace: List<Place> = screensDp.flatMap { (w, h) ->
        densities.flatMap { d -> listOf(true, false).flatMap { right -> fractions.map { f -> place(w, h, d, right, f) } } }
    }

    private fun fit(p: Place, count: Int) = RadialMenu.fit(count, p.cx, p.cy, p.safe, p.right, p.density)

    /** The direction of chip [i] from the button's centre. */
    private fun ArcLayout.direction(i: Int): Double = atan2(chipY(i).toDouble(), chipX(i).toDouble())

    private fun wrap(a: Double): Double = atan2(sin(a), cos(a))

    /** The angle between neighbours, from the first two chips (two or more). */
    private val ArcLayout.step: Double get() = abs(wrap(angles[1] - angles[0]))

    private fun deg(d: Double): Double = d * PI / 180

    private fun hitAt(layout: ArcLayout, angle: Double, distance: Float): Int =
        RadialMenu.hit((distance * cos(angle)).toFloat(), (distance * sin(angle)).toFloat(), layout)

    /** Pixel slack for float rounding. */
    private val eps = 0.05f

    @Test fun `every chip stays inside the safe area at every position, size and count`() {
        for (p in everyPlace) {
            val reach = (RadialMenu.CHIP_DP / 2 * RadialMenu.HIGHLIGHT_SCALE + RadialMenu.EDGE_CLEARANCE_DP) * p.density
            for (n in 1..RadialMenu.MAX_CHIPS) {
                val layout = fit(p, n)
                assertEquals("${p.name}, $n chips", n, layout.angles.size)
                for (i in 0 until n) {
                    val x = p.cx + layout.chipX(i)
                    val y = p.cy + layout.chipY(i)
                    val where = "${p.name}, $n chips, chip $i at ($x, $y)"
                    assertTrue(where, x - reach >= p.safe.left - eps && x + reach <= p.safe.right + eps)
                    assertTrue(where, y - reach >= p.safe.top - eps && y + reach <= p.safe.bottom + eps)
                }
            }
        }
    }

    @Test fun `no chip sits behind the button's centre line`() {
        for (p in everyPlace) {
            for (n in 1..RadialMenu.MAX_CHIPS) {
                val layout = fit(p, n)
                for (i in 0 until n) {
                    val x = layout.chipX(i)
                    assertTrue("${p.name}, $n chips, chip $i x $x", if (p.right) x <= eps else x >= -eps)
                }
            }
        }
    }

    @Test fun `chips that fit keep their neighbours 44 dp away`() {
        var fitted = 0
        for (p in everyPlace) {
            for (n in 2..RadialMenu.MAX_CHIPS) {
                val layout = fit(p, n)
                if (!layout.fits) continue
                fitted++
                for (i in 1 until n) {
                    val gap = hypot(layout.chipX(i) - layout.chipX(i - 1), layout.chipY(i) - layout.chipY(i - 1))
                    assertTrue("${p.name}, $n chips, gap $gap", gap >= RadialMenu.MIN_CENTRE_DISTANCE_DP * p.density - eps)
                }
            }
        }
        // On these screens every count fits everywhere.
        assertEquals(everyPlace.size * (RadialMenu.MAX_CHIPS - 1), fitted)
    }

    @Test fun `chips run from the top down`() {
        for (p in everyPlace) {
            for (n in 2..RadialMenu.MAX_CHIPS) {
                val layout = fit(p, n)
                for (i in 1 until n) {
                    assertTrue("${p.name}, $n chips, chip $i", layout.chipY(i) > layout.chipY(i - 1))
                }
            }
        }
    }

    @Test fun `the layout's numbers agree with each other`() {
        for (p in everyPlace) {
            for (n in 1..RadialMenu.MAX_CHIPS) {
                val layout = fit(p, n)
                val where = "${p.name}, $n chips"
                val radiusDp = layout.radius / p.density
                assertTrue(where, radiusDp >= RadialMenu.MIN_RADIUS_DP - 1e-3f && radiusDp <= RadialMenu.MAX_RADIUS_DP + 1e-3f)
                // The radius is tried in 2 dp steps from 100 dp.
                val steps = (radiusDp - RadialMenu.MIN_RADIUS_DP) / RadialMenu.RADIUS_STEP_DP
                assertEquals(where, steps.roundToInt().toFloat(), steps, 1e-3f)
                assertEquals(where, layout.radius - RadialMenu.CHIP_DP * p.density, layout.deadZone, 1e-3f)
                for (i in 0 until n) {
                    assertEquals(where, (layout.radius * cos(layout.angles[i])).toFloat(), layout.chipX(i), 1e-3f)
                    assertEquals(where, (layout.radius * sin(layout.angles[i])).toFloat(), layout.chipY(i), 1e-3f)
                }
                if (n == 1) {
                    assertEquals(where, deg(25.0), layout.catchAngle, 1e-9)
                    continue
                }
                assertTrue(where, layout.step <= deg(RadialMenu.PREFERRED_STEP_DEG) + 1e-9)
                assertEquals(where, minOf(layout.step / 2, deg(RadialMenu.MAX_CATCH_DEG)), layout.catchAngle, 1e-9)
                for (i in 1 until n) {
                    val between = abs(wrap(layout.direction(i) - layout.direction(i - 1)))
                    assertEquals(where, layout.step, between, 1e-4)
                }
                if (layout.fits) {
                    val minStep = 2 * asin(RadialMenu.MIN_CENTRE_DISTANCE_DP / 2 * p.density / layout.radius)
                    assertTrue(where, layout.step >= minStep - 1e-6)
                }
            }
        }
    }

    @Test fun `the old off-screen cases stay on screen`() {
        // Top of the left edge, and the mirror at the bottom of the right edge (review §2.1).
        for ((w, h) in screensDp) {
            for (p in listOf(place(w, h, 2.75f, right = false, fraction = 0f), place(w, h, 2.75f, right = true, fraction = 1f))) {
                for (n in listOf(3, 5, 9)) {
                    val layout = fit(p, n)
                    val reach = 28 * p.density
                    val xs = (0 until n).map { p.cx + layout.chipX(it) }
                    val ys = (0 until n).map { p.cy + layout.chipY(it) }
                    assertTrue(p.name, xs.min() - reach >= p.safe.left - eps && xs.max() + reach <= p.safe.right + eps)
                    assertTrue(p.name, ys.min() - reach >= p.safe.top - eps && ys.max() + reach <= p.safe.bottom + eps)
                }
            }
        }
    }

    @Test fun `at mid-height a few chips cluster 40 degrees apart around the inward direction at 100 dp`() {
        for ((w, h) in screensDp) {
            for (d in densities) {
                for (right in listOf(true, false)) {
                    val p = place(w, h, d, right, 0.5f)
                    for (n in 2..5) {
                        val layout = fit(p, n)
                        val where = "${p.name}, $n chips"
                        assertTrue(where, layout.fits)
                        assertEquals(where, 100 * d, layout.radius, 1e-3f)
                        assertEquals(where, deg(40.0), layout.step, 1e-6)
                        // Symmetric about the horizontal line through the button, on the inner side.
                        for (i in 0 until n) {
                            assertEquals(where, layout.chipX(i), layout.chipX(n - 1 - i), 1e-2f)
                            assertEquals(where, -layout.chipY(i), layout.chipY(n - 1 - i), 1e-2f)
                        }
                    }
                    val three = fit(p, 3)
                    assertEquals(p.name, if (right) -100 * d else 100 * d, three.chipX(1), 1e-2f)
                    assertEquals(p.name, 0f, three.chipY(1), 1e-2f)
                }
            }
        }
    }

    @Test fun `at mid-height seven chips still sit at 100 dp and nine within 120 dp`() {
        for ((w, h) in screensDp) {
            for (d in densities) {
                for (right in listOf(true, false)) {
                    val p = place(w, h, d, right, 0.5f)
                    assertEquals(p.name, 100 * d, fit(p, 7).radius, 1e-3f)
                    val nine = fit(p, 9)
                    assertTrue(p.name, nine.fits)
                    assertTrue("${p.name}: ${nine.radius / d} dp", nine.radius <= 120 * d + 1e-3f)
                }
            }
        }
    }

    @Test fun `the radii of the description's table`() {
        // Mid-height: exact. In a corner the table's figures come from the exact range; a range
        // sampled every 0.5° or finer may need up to 4 dp more.
        for ((w, h) in screensDp) {
            for (d in densities) {
                for (right in listOf(true, false)) {
                    val mid = place(w, h, d, right, 0.5f)
                    for ((n, r) in listOf(2 to 100, 3 to 100, 5 to 100, 7 to 100, 9 to 114)) {
                        assertEquals("${mid.name}, $n chips", r * d, fit(mid, n).radius, 1e-3f)
                    }
                    for (corner in listOf(place(w, h, d, right, 0f), place(w, h, d, right, 1f))) {
                        for ((n, r) in listOf(2 to 100, 3 to 100, 5 to 108, 7 to 164, 9 to 220)) {
                            val radiusDp = fit(corner, n).radius / d
                            assertTrue("${corner.name}, $n chips: $radiusDp dp", radiusDp >= r - 1e-3f && radiusDp <= r + 4 + 1e-3f)
                        }
                    }
                }
            }
        }
    }

    @Test fun `the default two chips sit at 200 and 160 degrees on the right edge`() {
        val p = place(412, 840, 1f, right = true, fraction = 0.5f)
        val layout = fit(p, 2)
        assertEquals(100 * cos(deg(200.0)).toFloat(), layout.chipX(0), 1e-2f)
        assertEquals(100 * sin(deg(200.0)).toFloat(), layout.chipY(0), 1e-2f)
        assertEquals(100 * cos(deg(160.0)).toFloat(), layout.chipX(1), 1e-2f)
        assertEquals(100 * sin(deg(160.0)).toFloat(), layout.chipY(1), 1e-2f)
    }

    @Test fun `when nine chips can't be kept apart they overlap but stay inside`() {
        for (d in densities) {
            for (right in listOf(true, false)) {
                val p = place(200, 200, d, right, 0.5f)
                val layout = fit(p, 9)
                assertFalse(p.name, layout.fits)
                val reach = 28 * d
                for (i in 0 until 9) {
                    val x = p.cx + layout.chipX(i)
                    val y = p.cy + layout.chipY(i)
                    assertTrue(p.name, x - reach >= p.safe.left - eps && x + reach <= p.safe.right + eps)
                    assertTrue(p.name, y - reach >= p.safe.top - eps && y + reach <= p.safe.bottom + eps)
                    assertTrue(p.name, if (right) layout.chipX(i) <= eps else layout.chipX(i) >= -eps)
                    if (i > 0) assertTrue(p.name, layout.chipY(i) > layout.chipY(i - 1))
                }
                // Spread evenly over the range.
                for (i in 1 until 9) {
                    assertEquals(p.name, layout.step, abs(wrap(layout.direction(i) - layout.direction(i - 1))), 1e-4)
                }
            }
        }
    }

    @Test fun `a safe area smaller than the arc still gives a layout`() {
        for (d in densities) {
            val tiny = Box(0, 0, (40 * d).roundToInt(), (40 * d).roundToInt())
            for (right in listOf(true, false)) {
                for (n in 1..RadialMenu.MAX_CHIPS) {
                    val layout = RadialMenu.fit(n, 20 * d, 20 * d, tiny, right, d)
                    assertEquals(n, layout.angles.size)
                    assertFalse(layout.fits)
                    assertEquals(100 * d, layout.radius, 1e-3f)
                    for (i in 0 until n) RadialMenu.hit(layout.chipX(i), layout.chipY(i), layout)
                    RadialMenu.bounds(layout, 20 * d, 20 * d, d)
                }
            }
        }
    }

    @Test fun `the arc window holds every highlighted chip and stays inside the safe area`() {
        for (p in everyPlace) {
            for (n in 1..RadialMenu.MAX_CHIPS) {
                val layout = fit(p, n)
                val box = RadialMenu.bounds(layout, p.cx, p.cy, p.density)
                val reach = 28 * p.density
                val where = "${p.name}, $n chips, $box"
                for (i in 0 until n) {
                    val x = p.cx + layout.chipX(i)
                    val y = p.cy + layout.chipY(i)
                    assertTrue(where, box.left <= x - reach + 1e-3f && box.right >= x + reach - 1e-3f)
                    assertTrue(where, box.top <= y - reach + 1e-3f && box.bottom >= y + reach - 1e-3f)
                }
                // Rounded outwards to whole pixels at most.
                assertTrue(where, box.left >= p.safe.left - 1 && box.right <= p.safe.right + 1)
                assertTrue(where, box.top >= p.safe.top - 1 && box.bottom <= p.safe.bottom + 1)
            }
        }
    }

    // --- Picking a chip ---

    @Test fun `each chip's centre picks that chip`() {
        for (p in everyPlace) {
            for (n in 1..RadialMenu.MAX_CHIPS) {
                val layout = fit(p, n)
                for (i in 0 until n) {
                    assertEquals("${p.name}, $n chips", i, RadialMenu.hit(layout.chipX(i), layout.chipY(i), layout))
                }
            }
        }
    }

    /** Five chips at 100 dp, 40° apart, at mid-height. */
    private fun five(right: Boolean, d: Float) = fit(place(412, 840, d, right, 0.5f), 5)

    @Test fun `near the button nothing is picked`() {
        for (d in densities) {
            for (right in listOf(true, false)) {
                val layout = five(right, d)
                assertEquals(60 * d, layout.deadZone, 1e-3f)
                assertEquals(-1, RadialMenu.hit(0f, 0f, layout))
                for (i in 0 until 5) {
                    assertEquals(-1, hitAt(layout, layout.direction(i), layout.deadZone - 1))
                    assertEquals(i, hitAt(layout, layout.direction(i), layout.deadZone + 1))
                }
            }
        }
    }

    @Test fun `a chip catches the thumb up to its catch angle`() {
        for (d in densities) {
            for (right in listOf(true, false)) {
                val layout = five(right, d)
                assertEquals(deg(20.0), layout.catchAngle, 1e-6)
                val r = layout.radius
                for (i in 0 until 5) {
                    for (side in listOf(-1, 1)) {
                        assertEquals(i, hitAt(layout, layout.direction(i) + side * (layout.catchAngle - deg(0.3)), r))
                    }
                }
                // Outward from both ends, just outside the catch angle: nothing.
                val firstOut = Math.signum(wrap(layout.direction(0) - layout.direction(1)))
                val lastOut = Math.signum(wrap(layout.direction(4) - layout.direction(3)))
                assertEquals(-1, hitAt(layout, layout.direction(0) + firstOut * (layout.catchAngle + deg(0.3)), r))
                assertEquals(-1, hitAt(layout, layout.direction(4) + lastOut * (layout.catchAngle + deg(0.3)), r))
            }
        }
    }

    @Test fun `a single chip catches 25 degrees either side`() {
        for (right in listOf(true, false)) {
            val layout = fit(place(412, 840, 1f, right, 0.5f), 1)
            val inward = if (right) PI else 0.0
            // Straight inwards, at 100 dp.
            assertEquals(if (right) -100f else 100f, layout.chipX(0), 1e-2f)
            assertEquals(0f, layout.chipY(0), 1e-2f)
            for (side in listOf(-1, 1)) {
                assertEquals(0, hitAt(layout, inward + side * deg(24.7), 100f))
                assertEquals(-1, hitAt(layout, inward + side * deg(25.3), 100f))
            }
        }
    }

    @Test fun `past either end of the arc nothing is picked`() {
        for (d in densities) {
            for (right in listOf(true, false)) {
                val layout = five(right, d)
                val firstOut = Math.signum(wrap(layout.direction(0) - layout.direction(1)))
                val lastOut = Math.signum(wrap(layout.direction(4) - layout.direction(3)))
                for (past in listOf(25.0, 40.0, 60.0)) {
                    assertEquals(-1, hitAt(layout, layout.direction(0) + firstOut * deg(past), layout.radius))
                    assertEquals(-1, hitAt(layout, layout.direction(4) + lastOut * deg(past), layout.radius))
                }
            }
        }
    }

    @Test fun `towards the edge the button sits at nothing is picked`() {
        for (d in densities) {
            for (right in listOf(true, false)) {
                for (n in 1..RadialMenu.MAX_CHIPS) {
                    val layout = fit(place(412, 840, d, right, 0.5f), n)
                    val outward = if (right) 0.0 else PI
                    for (tilt in listOf(-30.0, 0.0, 30.0)) {
                        assertEquals(-1, hitAt(layout, outward + deg(tilt), 150 * d))
                    }
                }
            }
        }
    }

    @Test fun `a thumb past the ring still picks the chip in its direction`() {
        for (p in everyPlace.filter { it.density == 1f }) {
            val layout = fit(p, 5)
            for (i in 0 until 5) assertEquals(p.name, i, hitAt(layout, layout.direction(i), 3 * layout.radius))
        }
    }

    @Test fun `exactly between two chips the lower index wins`() {
        // Chips straight right and straight down; the thumb at 45°.
        val layout = ArcLayout(
            radius = 100f, angles = listOf(0.0, PI / 2), catchAngle = PI / 4, deadZone = 10f, fits = true,
        )
        assertEquals(0, RadialMenu.hit(100f, 100f, layout))
    }

    @Test fun `between two chips' catch ranges nothing is picked`() {
        // A layout whose catch angle is narrower than half its step: the hit test uses the layout's own.
        val layout = ArcLayout(
            radius = 100f, angles = listOf(-deg(20.0), deg(20.0)), catchAngle = deg(10.0),
            deadZone = 60f, fits = true,
        )
        assertEquals(-1, hitAt(layout, 0.0, 100f))
        assertEquals(0, hitAt(layout, -deg(11.0), 100f))
        assertEquals(1, hitAt(layout, deg(11.0), 100f))
        assertEquals(-1, hitAt(layout, deg(9.0), 100f))
        // And its own dead zone.
        assertEquals(-1, hitAt(layout, deg(20.0), 59f))
    }

    @Test fun `an empty layout picks nothing`() {
        val empty = ArcLayout(radius = 100f, angles = emptyList(), catchAngle = 0.0, deadZone = 60f, fits = true)
        assertEquals(-1, RadialMenu.hit(-100f, 0f, empty))
        assertEquals(-1, RadialMenu.hit(0f, 0f, empty))
    }

    @Test fun `with the default two chips a drift picks nothing (review 2_2)`() {
        for ((w, h) in screensDp) {
            for (d in densities) {
                for (right in listOf(true, false)) {
                    val layout = fit(place(w, h, d, right, 0.5f), 2)
                    for (k in 0 until 72) {
                        assertEquals("$w x $h, $d, $right, ${k * 5}°", -1, hitAt(layout, deg(k * 5.0), 50 * d))
                    }
                    // Straight up and straight down, however far.
                    assertEquals(-1, RadialMenu.hit(0f, -200 * d, layout))
                    assertEquals(-1, RadialMenu.hit(0f, 200 * d, layout))
                }
            }
        }
    }
}
