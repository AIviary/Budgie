package io.github.oorgalorg.budgie

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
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

    private val glowPaint = Paint(Paint.DITHER_FLAG)
    private var glowColor = SignalColors.RECORDING
    private var voice = 0f

    /** The shader is rebuilt only when the size or the color changes. */
    fun setColor(color: Int) {
        if (color == glowColor) return
        glowColor = color
        buildShader()
        if (isShown) invalidate()
    }

    /** The microphone level, 0..1. */
    fun setLevel(level: Float) {
        val clamped = level.coerceIn(0f, 1f)
        if (clamped == voice) return
        voice = clamped
        if (isShown) invalidate()
    }

    override fun onDraw(canvas: Canvas): Unit {
        if (glowPaint.shader == null) return
        // Never below 140, so the glow stays visible through the pauses.
        glowPaint.alpha = (MIN_ALPHA + (255 - MIN_ALPHA) * voice).toInt()
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), glowPaint)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        buildShader()
    }

    private fun buildShader() {
        if (width == 0 || height == 0) return
        val right = width.toFloat()
        val bottom = height.toFloat()
        // From the screen edge (solid) towards the middle of the screen (clear).
        val (x0, y0, x1, y1) = when (edge) {
            Edge.TOP -> listOf(0f, 0f, 0f, bottom)
            Edge.BOTTOM -> listOf(0f, bottom, 0f, 0f)
            Edge.LEFT -> listOf(0f, 0f, right, 0f)
            Edge.RIGHT -> listOf(right, 0f, 0f, 0f)
        }
        val solid = glowColor or OPAQUE
        glowPaint.shader = LinearGradient(x0, y0, x1, y1, solid, solid and CLEAR_MASK, Shader.TileMode.CLAMP)
    }

    companion object {
        /** How deep each strip reaches into the screen. */
        const val THICKNESS_DP: Int = 14
        private const val MIN_ALPHA = 140
        private const val OPAQUE = 0xFF000000.toInt()
        private const val CLEAR_MASK = 0x00FFFFFF
    }
}
