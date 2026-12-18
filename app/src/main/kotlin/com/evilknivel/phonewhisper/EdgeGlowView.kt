package com.evilknivel.phonewhisper

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.view.View

/**
 * A glow along all four screen edges while recording, visible wherever the thumb is. Its color
 * says what kind of dictation runs; [level] (0..1) lets it breathe with the voice.
 */
class EdgeGlowView(context: Context) : View(context) {
    private val thickness = 14 * resources.displayMetrics.density
    private val paint = Paint()
    private var color = 0xFFEF4444.toInt()
    private var level = 0f
    private var topShader: LinearGradient? = null
    private var bottomShader: LinearGradient? = null
    private var leftShader: LinearGradient? = null
    private var rightShader: LinearGradient? = null
    private var shaderW = 0f
    private var shaderH = 0f
    private var shaderRgb = -1

    fun setColor(value: Int) {
        if (color == value) return
        color = value
        if (visibility == VISIBLE) invalidate()
    }

    fun setLevel(value: Float) {
        val clamped = value.coerceIn(0f, 1f)
        if (level == clamped) return
        level = clamped
        if (visibility == VISIBLE) invalidate()
    }

    private fun ensureShaders(w: Float, h: Float) {
        val rgb = color and 0x00FFFFFF
        if (topShader != null && w == shaderW && h == shaderH && rgb == shaderRgb) return
        shaderW = w
        shaderH = h
        shaderRgb = rgb
        val solid = rgb or (0xFF shl 24)
        topShader = LinearGradient(0f, 0f, 0f, thickness, solid, rgb, Shader.TileMode.CLAMP)
        bottomShader = LinearGradient(0f, h, 0f, h - thickness, solid, rgb, Shader.TileMode.CLAMP)
        leftShader = LinearGradient(0f, 0f, thickness, 0f, solid, rgb, Shader.TileMode.CLAMP)
        rightShader = LinearGradient(w, 0f, w - thickness, 0f, solid, rgb, Shader.TileMode.CLAMP)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        ensureShaders(w, h)
        // Base glow plus extra alpha with voice level, so pauses stay visible.
        paint.alpha = (140 + 115 * level).toInt().coerceIn(0, 255)
        paint.shader = topShader; canvas.drawRect(0f, 0f, w, thickness, paint)
        paint.shader = bottomShader; canvas.drawRect(0f, h - thickness, w, h, paint)
        paint.shader = leftShader; canvas.drawRect(0f, 0f, thickness, h, paint)
        paint.shader = rightShader; canvas.drawRect(w - thickness, 0f, w, h, paint)
    }
}
