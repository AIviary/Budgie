package io.github.oorgalorg.budgie

import android.content.Context
import android.graphics.Canvas
import android.view.View

/**
 * The ring that fills around the held button, in the color of what the hold will do. Drawn from
 * the top, clockwise, over [progress] of a full turn; nothing at 0.
 */
internal class HoldRingView(context: Context) : View(context) {
    /** 0..1. Redraws only when it changes. */
    var progress: Float
        get() = TODO("PR 5")
        set(@Suppress("UNUSED_PARAMETER") value) = TODO("PR 5")

    /** Always drawn opaque. Redraws only when it changes. */
    var color: Int get() = TODO("PR 5")
        set(@Suppress("UNUSED_PARAMETER") value) = TODO("PR 5")

    override fun onDraw(canvas: Canvas): Unit = TODO("PR 5")
}
