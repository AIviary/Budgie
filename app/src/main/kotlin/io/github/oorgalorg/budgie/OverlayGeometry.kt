package io.github.oorgalorg.budgie

/**
 * A rectangle in screen pixels for the pure placement code. Not [android.graphics.Rect]: its
 * stubbed constructor leaves every field 0 in JVM tests.
 */
data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = TODO("PR 5")
    val height: Int get() = TODO("PR 5")
    /** Integer midpoint. */
    val centerX: Int get() = TODO("PR 5")
    /** Integer midpoint. */
    val centerY: Int get() = TODO("PR 5")
}

/** The top-left corner of a window, in screen pixels. */
data class Spot(val x: Int, val y: Int)

/**
 * Where the overlay's windows go, in screen pixels inside the safe area
 * (docs/specs/05-button-and-arc.md, "Placement and the stored position", "Messages", "The ✕").
 */
object OverlayGeometry {
    fun isLandscape(width: Int, height: Int): Boolean = TODO("PR 5")

    fun buttonSpot(safe: Box, position: Prefs.ButtonPosition, windowPx: Int, marginPx: Int): Spot = TODO("PR 5")

    fun dragSpot(start: Spot, dx: Float, dy: Float, safe: Box, windowPx: Int): Spot = TODO("PR 5")

    fun droppedPosition(spot: Spot, safe: Box, windowPx: Int): Prefs.ButtonPosition = TODO("PR 5")

    fun centredOn(centreX: Int, centreY: Int, width: Int, height: Int): Spot = TODO("PR 5")

    fun discardSpot(button: Spot, buttonWindowPx: Int, discardWindowPx: Int, rightEdge: Boolean): Spot = TODO("PR 5")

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
    ): Spot = TODO("PR 5")
}
