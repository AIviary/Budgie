package io.github.oorgalorg.budgie

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** What a chip on the arc does. */
internal sealed class ArcChoice {
    data class Language(val code: String) : ArcChoice()
    object SkipCleanup : ArcChoice()
    object AddLanguage : ArcChoice()
    object Settings : ArcChoice()
}

/**
 * Geometry of the arc of choices that appears around the held button. The arc opens towards the
 * middle of the screen, since the button sits at an edge: angles are in radians, 0 pointing
 * right, positive clockwise (screen coordinates, y down).
 */
internal object RadialMenu {
    /** Default distance of chip centers from the button, in dp. */
    const val MIN_RADIUS_DP = 100f
    /** Chip diameter in dp. Neighbour centers must be at least this far apart. */
    const val CHIP_DIAMETER_DP = 40f
    /** Languages, the skip chip, "+", and the gear. */
    val MAX_CHIPS = Translation.MAX_LANGUAGES + 3
    private const val SPAN = PI * 0.9

    /**
     * Languages, then the skip-cleanup chip when [skipCleanup] is true, then "+" and the gear.
     * The skip chip is only for Always: Hold and Never already skip cleanup unless you hold.
     */
    fun choices(languageCodes: List<String>, skipCleanup: Boolean): List<ArcChoice> =
        languageCodes.map { ArcChoice.Language(it) } +
            (if (skipCleanup) listOf(ArcChoice.SkipCleanup) else emptyList()) +
            listOf(ArcChoice.AddLanguage, ArcChoice.Settings)

    fun chipLabel(choice: ArcChoice): String = when (choice) {
        is ArcChoice.Language -> choice.code.uppercase()
        ArcChoice.SkipCleanup -> ""
        ArcChoice.AddLanguage -> "+"
        ArcChoice.Settings -> "⚙"
    }

    /** TalkBack name of a chip. The skip chip is an icon, so this text is what it says. */
    fun chipDescription(choice: ArcChoice): String = when (choice) {
        is ArcChoice.Language -> choice.code.uppercase()
        ArcChoice.SkipCleanup -> "Skip AI cleanup"
        ArcChoice.AddLanguage -> "Add language"
        ArcChoice.Settings -> "Settings"
    }

    /** The skip chip shows only when the saved cleanup mode is Always. */
    fun skipCleanupOnArc(cleanupMode: String): Boolean = cleanupMode == Prefs.CLEANUP_ALWAYS

    /**
     * Half-circle facing away from the edge, from top to bottom. [tilt] turns it towards the
     * bottom (positive) or the top (negative), so it stays on screen near the top or bottom edge.
     */
    fun angles(count: Int, onRightEdge: Boolean, tilt: Double = 0.0): List<Double> {
        if (count <= 0) return emptyList()
        val center = if (onRightEdge) PI - tilt else tilt
        if (count == 1) return listOf(center)
        val step = SPAN / (count - 1)
        // From the top (-90°) down to the bottom (+90°), on the inner side.
        return (0 until count).map { i ->
            if (onRightEdge) center + SPAN / 2 - i * step else center - SPAN / 2 + i * step
        }
    }

    /** How far to tilt the arc when there is less than [reach] room above ([roomAbove]) or below the button. */
    fun tilt(roomAbove: Float, roomBelow: Float, reach: Float): Double = when {
        roomAbove < reach -> (reach - roomAbove) / reach * PI / 2
        roomBelow < reach -> -(reach - roomBelow) / reach * PI / 2
        else -> 0.0
    }.coerceIn(-PI / 2, PI / 2)

    fun position(angle: Double, radius: Float): Pair<Float, Float> =
        (cos(angle) * radius).toFloat() to (sin(angle) * radius).toFloat()

    /**
     * Radius in dp so neighbour chips do not overlap. Six languages plus the skip chip need a
     * larger arc than [MIN_RADIUS_DP].
     */
    fun radiusDp(count: Int): Float {
        if (count <= 1) return MIN_RADIUS_DP
        val step = SPAN / (count - 1)
        val needed = (CHIP_DIAMETER_DP / (2.0 * sin(step / 2))).toFloat()
        return maxOf(MIN_RADIUS_DP, needed)
    }

    /** Window size in dp: the arc plus the enlarged highlighted chip. */
    fun sizeDp(count: Int = MAX_CHIPS): Int =
        kotlin.math.ceil(2.0 * (radiusDp(count) + CHIP_DIAMETER_DP / 2 + 8)).toInt()

    /**
     * The choice under the finger at offset ([dx], [dy]) from the button's center, or -1 while it
     * is still near the button (that releases into a normal dictation) or points between or past
     * the chips: a chip counts only within half a step of its angle, so a thumb that drifts off
     * the arc picks nothing rather than the nearest chip (often the settings gear at the end).
     */
    fun hit(dx: Float, dy: Float, angles: List<Double>, deadZone: Float): Int {
        if (angles.isEmpty() || hypot(dx, dy) < deadZone) return -1
        val a = atan2(dy.toDouble(), dx.toDouble())
        val nearest = angles.indices.minBy { angleDistance(angles[it], a) }
        val halfStep = if (angles.size > 1) angleDistance(angles[0], angles[1]) / 2 else PI / 4
        return if (angleDistance(angles[nearest], a) <= halfStep) nearest else -1
    }

    private fun angleDistance(a: Double, b: Double): Double {
        val d = ((a - b) % (2 * PI) + 3 * PI) % (2 * PI) - PI
        return abs(d)
    }
}
