package io.github.oorgalorg.budgie

import android.content.Context
import android.graphics.Canvas
import android.view.View

/**
 * Draws the arc's chips in its own untouchable window, sized to the chips ([RadialMenu.bounds]).
 * The layout and the chips are always given together ([setArc]); [dismiss] clears both. The
 * description is the highlighted chip's name, read through a polite live region.
 */
internal class RadialMenuView(context: Context) : View(context) {
    /** The highlighted chip, -1 for none. Redraws only when it changes. */
    var highlighted: Int
        get() = TODO("PR 5")
        set(@Suppress("UNUSED_PARAMETER") value) = TODO("PR 5")

    /**
     * Shows [choices] at [layout]'s places around the button's centre at ([centreX], [centreY])
     * in this view's coordinates, the language chips highlighted per [cleanupThisDictation].
     */
    fun setArc(
        layout: ArcLayout,
        choices: List<ArcChoice>,
        centreX: Float,
        centreY: Float,
        cleanupThisDictation: Boolean,
        chipColor: Int,
        onChipColor: Int,
    ): Unit = TODO("PR 5")

    /** A configuration change while the arc is open: new theme colors, same chips. */
    fun setChipColors(chipColor: Int, onChipColor: Int): Unit = TODO("PR 5")

    fun dismiss(): Unit = TODO("PR 5")

    override fun onDraw(canvas: Canvas): Unit = TODO("PR 5")
}
