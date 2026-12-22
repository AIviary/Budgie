package io.github.oorgalorg.budgie

import android.content.Context
import android.graphics.Canvas
import android.util.AttributeSet
import android.view.View

/**
 * One of the four strips that glow along the screen's edges while recording: solid at the edge,
 * transparent towards the middle, brighter with the voice.
 */
class EdgeGlowView(context: Context, val edge: Edge) : View(context) {
    // The usual view constructors, for Lint and layout tools; the overlay always names the edge.
    constructor(context: Context) : this(context, Edge.TOP)
    constructor(context: Context, attrs: AttributeSet?) : this(context, Edge.TOP)
    constructor(context: Context, attrs: AttributeSet?, defStyleAttr: Int) : this(context, Edge.TOP)

    /** The screen edge this strip sits along. */
    enum class Edge { TOP, BOTTOM, LEFT, RIGHT }

    fun setColor(color: Int): Unit = TODO("PR 5")

    /** The microphone level, 0..1. */
    fun setLevel(level: Float): Unit = TODO("PR 5")

    override fun onDraw(canvas: Canvas): Unit = TODO("PR 5")

    companion object {
        /** How deep each strip reaches into the screen. */
        const val THICKNESS_DP: Int = 14
    }
}
