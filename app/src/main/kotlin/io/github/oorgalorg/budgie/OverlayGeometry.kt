package io.github.oorgalorg.budgie

import kotlin.math.max
import kotlin.math.roundToInt

/**
 * A rectangle in screen pixels for the pure placement code. Not [android.graphics.Rect]: its
 * stubbed constructor leaves every field 0 in JVM tests.
 */
data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
    /** Integer midpoint. */
    val centerX: Int get() = (left + right) / 2
    /** Integer midpoint. */
    val centerY: Int get() = (top + bottom) / 2
}

/** The top-left corner of a window, in screen pixels. */
data class Spot(val x: Int, val y: Int)

/**
 * Where the overlay's windows go, in screen pixels inside the safe area
 * (docs/specs/05-button-and-arc.md, "Placement and the stored position", "Messages", "The ✕").
 */
object OverlayGeometry {
    fun isLandscape(width: Int, height: Int): Boolean = width > height

    /**
     * The button window for a stored [position]: [marginPx] inside its edge, its centre at the stored
     * fraction of the safe height. Rounded, not truncated, so a drop placed again lands where it was.
     */
    fun buttonSpot(safe: Box, position: Prefs.ButtonPosition, windowPx: Int, marginPx: Int): Spot {
        val x = if (position.rightEdge) safe.right - windowPx - marginPx else safe.left + marginPx
        val highest = safe.top + marginPx
        val lowest = max(highest, safe.bottom - windowPx - marginPx)
        val centre = (safe.top + position.yFraction * safe.height).roundToInt()
        return Spot(x, (centre - windowPx / 2).coerceIn(highest, lowest))
    }

    /** The window under a dragging finger: free sideways, kept within the safe height. */
    fun dragSpot(start: Spot, dx: Float, dy: Float, safe: Box, windowPx: Int): Spot {
        val lowest = max(safe.top, safe.bottom - windowPx)
        return Spot((start.x + dx).roundToInt(), (start.y + dy).roundToInt().coerceIn(safe.top, lowest))
    }

    /** The edge nearer to the dropped window's centre, and that centre's height as a fraction. */
    fun droppedPosition(spot: Spot, safe: Box, windowPx: Int): Prefs.ButtonPosition {
        val half = windowPx / 2
        val fraction = (spot.y + half - safe.top).toFloat() / max(1, safe.height)
        return Prefs.ButtonPosition(rightEdge = spot.x + half > safe.centerX, yFraction = fraction.coerceIn(0f, 1f))
    }

    fun centredOn(centreX: Int, centreY: Int, width: Int, height: Int): Spot =
        Spot(centreX - width / 2, centreY - height / 2)

    /** The ✕ beside the button, towards the middle of the screen, centred on the button's height. */
    fun discardSpot(button: Spot, buttonWindowPx: Int, discardWindowPx: Int, rightEdge: Boolean): Spot {
        return besideSpot(button, buttonWindowPx, discardWindowPx, discardWindowPx, rightEdge)
    }

    /** A window touching the button's on the inner side, centred on its height. */
    fun besideSpot(button: Spot, buttonWindowPx: Int, width: Int, height: Int, rightEdge: Boolean): Spot {
        val x = if (rightEdge) button.x - width else button.x + buttonWindowPx
        return Spot(x, button.y + buttonWindowPx / 2 - height / 2)
    }

    /** [ringPx] is the hold ring's diameter (its window), so the message clears it by [ringPx] / 2 + [gapPx]. */
    fun feedbackSpot(
        buttonCentreY: Int,
        ringPx: Int,
        gapPx: Int,
        marginPx: Int,
        safe: Box,
        rightEdge: Boolean,
        width: Int,
        height: Int,
    ): Spot {
        val x = if (rightEdge) safe.right - marginPx - width else safe.left + marginPx
        val clearance = ringPx / 2 + gapPx
        // The thumb on the button hides what is below it; only near the top, where there is no room, under the ring.
        val above = buttonCentreY - clearance - height
        val y = if (above < safe.top + marginPx) buttonCentreY + clearance else above
        return Spot(x, y)
    }
}
