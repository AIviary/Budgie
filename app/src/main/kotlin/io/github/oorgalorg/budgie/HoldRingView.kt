package io.github.oorgalorg.budgie

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View

/**
 * The ring that fills around the held button, in the color of what the hold will do. Drawn from
 * the top, clockwise, over [progress] of a full turn; nothing at 0.
 */
internal class HoldRingView(context: Context) : View(context) {
    private var strokePx = STROKE_DP * resources.displayMetrics.density
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).also {
        it.style = Paint.Style.STROKE
        it.strokeCap = Paint.Cap.ROUND
        it.strokeWidth = strokePx
    }

    /** The stroke grows with the button by this factor; set before the window is added. */
    var strokeScale: Float = 1f
        set(value) {
            field = value
            strokePx = STROKE_DP * resources.displayMetrics.density * value
            ringPaint.strokeWidth = strokePx
        }
    /** The stroke's middle line, inset so the round caps stay inside the window. */
    private val track = RectF()

    /** 0..1. Redraws only when it changes. */
    var progress: Float = 0f
        set(value) {
            val clamped = value.coerceIn(0f, 1f)
            if (clamped == field) return
            field = clamped
            invalidate()
        }

    /** Always drawn opaque. Redraws only when it changes. */
    var color: Int = SignalColors.CLEANUP
        set(value) {
            val opaque = value or OPAQUE
            if (opaque == field) return
            field = opaque
            ringPaint.color = opaque
            invalidate()
        }

    init {
        ringPaint.color = color
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val half = strokePx / 2
        track.set(half, half, w - half, h - half)
    }

    override fun onDraw(canvas: Canvas): Unit {
        if (progress == 0f) return
        canvas.drawArc(track, FROM_TOP, FULL_TURN * progress, false, ringPaint)
    }

    private companion object {
        const val STROKE_DP = 6f
        const val FROM_TOP = -90f
        const val FULL_TURN = 360f
        const val OPAQUE = 0xFF000000.toInt()
    }
}
