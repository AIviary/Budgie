package io.github.oorgalorg.budgie

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import androidx.core.view.isVisible

/**
 * The glow along one screen edge while recording; the service shows four, one window per edge,
 * so only thin strips are composited instead of a full-screen window. Its color says what kind of
 * dictation runs; [level] (0..1) lets it breathe with the voice.
 */
class EdgeGlowView(context: Context, val edge: Edge) : View(context) {
    // Layout tools need one of these signatures. The service always passes the edge.
    constructor(context: Context) : this(context, Edge.TOP)
    constructor(context: Context, attrs: AttributeSet?) : this(context, Edge.TOP)
    constructor(context: Context, attrs: AttributeSet?, defStyleAttr: Int) : this(context, Edge.TOP)

    enum class Edge { TOP, BOTTOM, LEFT, RIGHT }

    private val paint = Paint()
    private var color = WhisperAccessibilityService.COLOR_RECORDING
    private var level = 0f
    private var shader: LinearGradient? = null
    private var shaderW = 0f
    private var shaderH = 0f
    private var shaderRgb = -1

    fun setColor(value: Int) {
        if (color == value) return
        color = value
        if (isVisible) invalidate()
    }

    fun setLevel(value: Float) {
        val clamped = value.coerceIn(0f, 1f)
        if (level == clamped) return
        level = clamped
        if (isVisible) invalidate()
    }

    /** Solid at the screen edge, fading out towards the middle of the screen. */
    private fun ensureShader(w: Float, h: Float) {
        val rgb = color and 0x00FFFFFF
        if (shader != null && w == shaderW && h == shaderH && rgb == shaderRgb) return
        shaderW = w
        shaderH = h
        shaderRgb = rgb
        val solid = rgb or (0xFF shl 24)
        shader = when (edge) {
            Edge.TOP -> LinearGradient(0f, 0f, 0f, h, solid, rgb, Shader.TileMode.CLAMP)
            Edge.BOTTOM -> LinearGradient(0f, h, 0f, 0f, solid, rgb, Shader.TileMode.CLAMP)
            Edge.LEFT -> LinearGradient(0f, 0f, w, 0f, solid, rgb, Shader.TileMode.CLAMP)
            Edge.RIGHT -> LinearGradient(w, 0f, 0f, 0f, solid, rgb, Shader.TileMode.CLAMP)
        }
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        ensureShader(w, h)
        // Base glow plus extra alpha with voice level, so pauses stay visible.
        paint.alpha = (140 + 115 * level).toInt().coerceIn(0, 255)
        paint.shader = shader
        canvas.drawRect(0f, 0f, w, h, paint)
    }

    companion object {
        /** Width of each edge's strip (its window's short side). */
        const val THICKNESS_DP = 14
    }
}
