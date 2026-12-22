package io.github.oorgalorg.budgie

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
    fun chipX(i: Int): Float = TODO("PR 5")
    fun chipY(i: Int): Float = TODO("PR 5")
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

    fun choices(languages: List<String>, skipCleanup: Boolean): List<ArcChoice> = TODO("PR 5")

    fun chipLabel(choice: ArcChoice): String = TODO("PR 5")

    fun chipDescription(choice: ArcChoice): String = TODO("PR 5")

    fun skipCleanupOnArc(cleanupMode: String): Boolean = TODO("PR 5")

    fun highlightColor(choice: ArcChoice, cleanupThisDictation: Boolean): Int = TODO("PR 5")

    fun fit(count: Int, centreX: Float, centreY: Float, safe: Box, rightEdge: Boolean, density: Float): ArcLayout =
        TODO("PR 5")

    /** The index of the chip the thumb at ([dx], [dy]) from the button's centre picks, or -1. */
    fun hit(dx: Float, dy: Float, layout: ArcLayout): Int = TODO("PR 5")

    /** The arc window in screen pixels: every chip at its highlighted size plus [EDGE_CLEARANCE_DP]. */
    fun bounds(layout: ArcLayout, centreX: Float, centreY: Float, density: Float): Box = TODO("PR 5")
}
