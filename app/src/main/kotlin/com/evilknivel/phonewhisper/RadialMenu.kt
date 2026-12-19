package com.evilknivel.phonewhisper

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Geometry of the arc of choices that appears around the held button. The arc opens towards the
 * middle of the screen, since the button sits at an edge: angles are in radians, 0 pointing
 * right, positive clockwise (screen coordinates, y down).
 */
object RadialMenu {
    /**
     * Half-circle facing away from the edge, from top to bottom. [tilt] turns it towards the
     * bottom (positive) or the top (negative), so it stays on screen near the top or bottom edge.
     */
    fun angles(count: Int, onRightEdge: Boolean, tilt: Double = 0.0): List<Double> {
        if (count <= 0) return emptyList()
        val center = if (onRightEdge) PI - tilt else tilt
        val span = PI * 0.9
        if (count == 1) return listOf(center)
        val step = span / (count - 1)
        // From the top (-90°) down to the bottom (+90°), on the inner side.
        return (0 until count).map { i ->
            if (onRightEdge) center + span / 2 - i * step else center - span / 2 + i * step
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
