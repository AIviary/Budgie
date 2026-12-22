package io.github.oorgalorg.budgie

import android.util.Log
import java.util.Locale
import kotlin.math.IEEErem
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

/** One chip of the arc that opens on a hold, and what releasing on it does. */
internal sealed class ArcChoice {
    /** Translate this dictation into [code]. */
    data class Language(val code: String) : ArcChoice()
    /** Clean up this dictation's text no more (only offered when the saved mode is Always). */
    data object SkipCleanup : ArcChoice()
    /** Drop the recording and open the Translation screen. */
    data object AddLanguage : ArcChoice()
    /** Drop the recording and open the main screen. */
    data object Settings : ArcChoice()
}

/**
 * The arc's chips around the button: offsets from the button's centre, in pixels. [angles] are in
 * radians, 0 pointing right, positive clockwise (y down); chip 0 is the topmost. [step] is the angle
 * between neighbours, [catchAngle] how far from its angle a chip still catches the thumb, [deadZone]
 * the distance from the centre within which nothing is picked. [fits]: neighbours are at least
 * [RadialMenu.MIN_CENTRE_DISTANCE_DP] apart.
 */
internal data class ArcLayout(
    val radius: Float,
    val angles: List<Double>,
    val step: Double,
    val catchAngle: Double,
    val deadZone: Float,
    val fits: Boolean,
) {
    fun chipX(i: Int): Float = (radius * cos(angles[i])).toFloat()
    fun chipY(i: Int): Float = (radius * sin(angles[i])).toFloat()
}

/** The arc's choices, its fitted layout and its hit test (docs/specs/05-button-and-arc.md, "The arc"). */
internal object RadialMenu {
    const val CHIP_DP = 40f
    const val HIGHLIGHT_SCALE = 1.2f
    const val MIN_CENTRE_DISTANCE_DP = 44f
    /** Room for the shadow around a highlighted chip. */
    const val EDGE_CLEARANCE_DP = 4f
    const val MIN_RADIUS_DP = 100f
    const val MAX_RADIUS_DP = 240f
    const val RADIUS_STEP_DP = 2f
    const val PREFERRED_STEP_DEG = 40.0
    const val MAX_CATCH_DEG = 25.0
    /** The languages, the skip chip, "+" and "⚙". */
    const val MAX_CHIPS = Translation.MAX_LANGUAGES + 3

    fun choices(languages: List<String>, skipCleanup: Boolean): List<ArcChoice> = buildList {
        languages.forEach { add(ArcChoice.Language(it)) }
        if (skipCleanup) add(ArcChoice.SkipCleanup)
        add(ArcChoice.AddLanguage)
        add(ArcChoice.Settings)
    }

    /** What the chip shows; the skip chip draws an icon instead. */
    fun chipLabel(choice: ArcChoice): String = when (choice) {
        is ArcChoice.Language -> choice.code.uppercase(Locale.ROOT)
        ArcChoice.SkipCleanup -> ""
        ArcChoice.AddLanguage -> "+"
        ArcChoice.Settings -> "⚙"
    }

    /** What TalkBack reads for the chip. */
    fun chipDescription(choice: ArcChoice): String = when (choice) {
        is ArcChoice.Language -> Translation.languageName(choice.code)
        ArcChoice.SkipCleanup -> "Skip AI cleanup"
        ArcChoice.AddLanguage -> "Add language"
        ArcChoice.Settings -> "Settings"
    }

    /** Hold and Never already record without cleanup unless held: only Always needs a way out. */
    fun skipCleanupOnArc(cleanupMode: String): Boolean = cleanupMode == Prefs.CLEANUP_ALWAYS

    /** The highlight takes the color of what a release there leads to. */
    fun highlightColor(choice: ArcChoice, cleanupThisDictation: Boolean): Int = when (choice) {
        is ArcChoice.Language -> recordingColor(cleanupThisDictation)
        ArcChoice.SkipCleanup -> SignalColors.RECORDING
        // Both drop the recording.
        ArcChoice.AddLanguage, ArcChoice.Settings -> SignalColors.RETRY
    }

    /** Logged once per process: a safe area too small for any chip. */
    @Volatile private var reportedNoRoom = false

    /**
     * Fits [count] chips around the button's centre ([centreX], [centreY]) inside [safe], on the
     * side away from the button's edge. The search works with φ, the angle from the inward
     * direction (positive downwards), so both edges share it; [toScreenAngle] turns it back.
     */
    fun fit(count: Int, centreX: Float, centreY: Float, safe: Box, rightEdge: Boolean, density: Float): ArcLayout {
        val room = Room(centreX, centreY, safe, rightEdge, (CHIP_DP / 2 * HIGHLIGHT_SCALE + EDGE_CLEARANCE_DP) * density)
        val radii = (0..((MAX_RADIUS_DP - MIN_RADIUS_DP) / RADIUS_STEP_DP).toInt()).map { (MIN_RADIUS_DP + it * RADIUS_STEP_DP) * density }

        if (count <= 0) return layout(emptyList(), radii.first(), 0.0, fits = true, rightEdge, density)
        if (count == 1) {
            val range = room.range(radii.first()) ?: return unconstrained(count, radii.first(), rightEdge, density)
            return layout(listOf(0.0.coerceIn(range.lo, range.hi)), radii.first(), 0.0, fits = true, rightEdge, density)
        }

        val gaps = count - 1
        var widest: Arc? = null
        var widestRadius = radii.first()
        for (r in radii) {
            val range = room.range(r) ?: continue
            if (range.width >= gaps * minStep(r, density)) {
                val step = minOf(Math.toRadians(PREFERRED_STEP_DEG), range.width / gaps)
                val half = step * gaps / 2
                // Centred on the inward direction unless that would push an end out of the range;
                // a span that fills the range exactly sits in its middle (no rounding past its ends).
                val middle = if (2 * half >= range.width) (range.lo + range.hi) / 2
                    else 0.0.coerceIn(range.lo + half, range.hi - half)
                return layout(spread(middle, step, count), r, step, fits = true, rightEdge, density)
            }
            if (widest == null || range.width > widest.width) {
                widest = range
                widestRadius = r
            }
        }
        // No radius keeps the chips apart: they may overlap, but stay on screen.
        val best = widest ?: return unconstrained(count, radii.first(), rightEdge, density)
        val step = best.width / gaps
        return layout(spread((best.lo + best.hi) / 2, step, count), widestRadius, step, fits = false, rightEdge, density)
    }

    /** The index of the chip the thumb at ([dx], [dy]) from the button's centre picks, or -1. */
    fun hit(dx: Float, dy: Float, layout: ArcLayout): Int {
        val distance = sqrt(dx * dx + dy * dy)
        // Exactly at the dead zone's edge still counts as a drift: it picks nothing.
        if (layout.angles.isEmpty() || distance <= layout.deadZone) return -1
        // In double precision: a thumb exactly between two chips must tie.
        val thumb = atan2(y = dy.toDouble(), x = dx.toDouble())
        var nearest = -1
        var nearestOff = Double.MAX_VALUE
        layout.angles.forEachIndexed { i, chip ->
            // The angle between thumb and chip, folded into 0..π; a strict < lets the lower index win a tie.
            val off = abs((thumb - chip).IEEErem(2 * PI))
            if (off < nearestOff) {
                nearestOff = off
                nearest = i
            }
        }
        return if (nearestOff <= layout.catchAngle) nearest else -1
    }

    /** The arc window in screen pixels: every chip at its highlighted size plus [EDGE_CLEARANCE_DP]. */
    fun bounds(layout: ArcLayout, centreX: Float, centreY: Float, density: Float): Box {
        val reach = (CHIP_DP / 2 * HIGHLIGHT_SCALE + EDGE_CLEARANCE_DP) * density
        if (layout.angles.isEmpty()) return Box(centreX.toInt(), centreY.toInt(), centreX.toInt(), centreY.toInt())
        var minX = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        for (i in layout.angles.indices) {
            val x = centreX + layout.chipX(i)
            val y = centreY + layout.chipY(i)
            minX = minOf(minX, x)
            maxX = maxOf(maxX, x)
            minY = minOf(minY, y)
            maxY = maxOf(maxY, y)
        }
        return Box(
            floor(minX - reach).toInt(), floor(minY - reach).toInt(),
            ceil(maxX + reach).toInt(), ceil(maxY + reach).toInt(),
        )
    }

    /** The angle at radius [r] at which two highlighted chips just keep [MIN_CENTRE_DISTANCE_DP] apart. */
    private fun minStep(r: Float, density: Float): Double =
        2 * asin((MIN_CENTRE_DISTANCE_DP / 2 * density / r).toDouble().coerceAtMost(1.0))

    /** [count] angles [step] apart, centred on [middle], from the top down. */
    private fun spread(middle: Double, step: Double, count: Int): List<Double> =
        List(count) { i -> middle + (i - (count - 1) / 2.0) * step }

    /** Inward is π on the right edge and 0 on the left; a growing φ moves a chip down on both. */
    private fun toScreenAngle(phi: Double, rightEdge: Boolean): Double = if (rightEdge) PI - phi else phi

    private fun layout(phis: List<Double>, r: Float, step: Double, fits: Boolean, rightEdge: Boolean, density: Float): ArcLayout {
        val catch = if (phis.size <= 1) Math.toRadians(MAX_CATCH_DEG) else minOf(step / 2, Math.toRadians(MAX_CATCH_DEG))
        return ArcLayout(
            radius = r,
            angles = phis.map { toScreenAngle(it, rightEdge) },
            step = step,
            catchAngle = catch,
            deadZone = r - CHIP_DP * density,
            fits = fits,
        )
    }

    /** Not even one chip fits anywhere: lay them out as if the screen had no edges. Never throws. */
    private fun unconstrained(count: Int, r: Float, rightEdge: Boolean, density: Float): ArcLayout {
        if (!reportedNoRoom) {
            reportedNoRoom = true
            Log.w("Budgie", "No room for the arc's chips in the safe area; placing them unconstrained")
        }
        val step = if (count <= 1) 0.0 else minOf(Math.toRadians(PREFERRED_STEP_DEG), PI / (count - 1))
        return layout(spread(0.0, step, count), r, step, fits = false, rightEdge, density)
    }

    /** An interval of φ. */
    private class Arc(val lo: Double, val hi: Double) {
        val width: Double get() = hi - lo
        /** 0 when it holds the inward direction. */
        val offInward: Double get() = if (lo > 0) lo else if (hi < 0) -hi else 0.0
    }

    /**
     * Where a chip centre may go around the button: [reach] (a highlighted chip and its shadow) inside
     * the safe area, and never past the button's centre line towards its edge (|φ| ≤ 90°).
     */
    private class Room(cx: Float, cy: Float, safe: Box, rightEdge: Boolean, reach: Float) {
        // Distances from the centre to the farthest allowed chip centre on each side.
        private val inward: Double = (if (rightEdge) cx - (safe.left + reach) else (safe.right - reach) - cx).toDouble()
        private val outward: Double = (if (rightEdge) (safe.right - reach) - cx else cx - (safe.left + reach)).toDouble()
        private val up: Double = (cy - (safe.top + reach)).toDouble()
        private val down: Double = ((safe.bottom - reach) - cy).toDouble()

        /** The allowed range of φ at radius [r] that holds the inward direction or lies nearest to it; null if none. */
        fun range(r: Float): Arc? {
            // Vertical room: r·sin φ between -up and down.
            val sinLo = -up / r
            val sinHi = down / r
            if (sinLo > 1 || sinHi < -1 || sinLo > sinHi) return null
            val top = asin(sinLo.coerceAtLeast(-1.0))
            val bottom = asin(sinHi.coerceAtMost(1.0))
            // Horizontal room, for |φ| = t: r·cos t at most [inward], and at least -[outward].
            val cosHi = inward / r
            val cosLo = -outward / r
            if (cosHi < 0 || cosLo > 1) return null
            val tMin = if (cosHi >= 1) 0.0 else acos(cosHi)
            val tMax = if (cosLo <= 0) PI / 2 else acos(cosLo)
            if (tMin > tMax) return null
            val candidates = if (tMin == 0.0) {
                listOf(Arc(maxOf(top, -tMax), minOf(bottom, tMax)))
            } else {
                // Straight inwards reaches past the far side: one range above that direction and one below.
                listOf(Arc(maxOf(top, -tMax), minOf(bottom, -tMin)), Arc(maxOf(top, tMin), minOf(bottom, tMax)))
            }
            return candidates.filter { it.lo <= it.hi }
                .minWithOrNull(compareBy<Arc> { it.offInward }.thenByDescending { it.width })
        }
    }
}
