package io.github.oorgalorg.budgie

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import android.view.animation.AnimationUtils
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/**
 * The ring of feathers that fills around the held button, in the color of what the hold will do.
 * It fills from the bottom up both sides at once, so a button at a screen edge always shows half
 * of it, and flicks outward when it is full. Nothing is drawn at 0.
 */
internal class HoldRingView(context: Context) : View(context) {
    private var unit = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).also {
        it.style = Paint.Style.STROKE
        it.strokeCap = Paint.Cap.ROUND
    }

    /** The feathers grow with the button by this factor; set before the window is added. */
    var strokeScale: Float = 1f
        set(value) {
            field = value
            unit = resources.displayMetrics.density * value
        }

    private var fullAt = 0L

    /** 0..1. Redraws only when it changes. */
    var progress: Float = 0f
        set(value) {
            val clamped = value.coerceIn(0f, 1f)
            if (clamped == field) return
            field = clamped
            if (clamped == 1f) fullAt = AnimationUtils.currentAnimationTimeMillis()
            invalidate()
        }

    /** Always drawn opaque, but for the feathers still to fill. Redraws only when it changes. */
    var color: Int = SignalColors.CLEANUP
        set(value) {
            val opaque = value or OPAQUE
            if (opaque == field) return
            field = opaque
            paint.color = opaque
            invalidate()
        }

    init {
        paint.color = color
    }

    override fun onDraw(canvas: Canvas): Unit {
        if (progress == 0f) return
        paint.strokeWidth = STROKE_DP * unit
        canvas.translate(width / 2f, height / 2f)
        val start = (INNER_DP + FLICK_DP * flick()) * unit
        for (step in 0..HoldFeathers.LAST) {
            val fill = HoldFeathers.fill(step, progress)
            paint.alpha = (255 * (EMPTY_ALPHA + (1 - EMPTY_ALPHA) * fill.coerceIn(0f, 1f))).toInt()
            val end = start + (EMPTY_DP + GROW_DP * fill) * unit
            val angle = HALF_TURN * step / HoldFeathers.LAST
            drawFeather(canvas, angle, start, end)
            // The bottom and the top feather have no twin on the other side.
            if (step != 0 && step != HoldFeathers.LAST) drawFeather(canvas, -angle, start, end)
        }
    }

    /** [angle] from the bottom, in degrees. */
    private fun drawFeather(canvas: Canvas, angle: Float, start: Float, end: Float) {
        canvas.save()
        canvas.rotate(angle)
        canvas.drawLine(0f, start, 0f, end, paint)
        canvas.restore()
    }

    /**
     * 0..1..0 over [FLICK_MS] from when the ring became full, and asks for the next frame meanwhile.
     * Always 0 with [Prefs.ANIMATIONS] off: the ring still fills, since that shows the hold's time.
     */
    private fun flick(): Float {
        if (progress < 1f) return 0f
        val time = (AnimationUtils.currentAnimationTimeMillis() - fullAt) / FLICK_MS
        if (time >= 1f || !ValueAnimator.areAnimatorsEnabled() || !Prefs.of(context)[Prefs.ANIMATIONS]) return 0f
        postInvalidateOnAnimation()
        return sin(PI.toFloat() * time)
    }

    // INNER + FLICK + EMPTY + GROW with its overshoot + half a stroke stays inside the 64 dp half window.
    private companion object {
        const val STROKE_DP = 5f
        const val INNER_DP = 40f
        const val EMPTY_DP = 2f
        const val GROW_DP = 13f
        const val FLICK_DP = 4f
        const val FLICK_MS = 270f
        const val EMPTY_ALPHA = 0.22f
        const val HALF_TURN = 180f
        const val OPAQUE = 0xFF000000.toInt()
    }
}

/** How far each feather of the hold ring is out. Step 0 is at the bottom, [LAST] at the top. */
internal object HoldFeathers {
    const val LAST = 14
    /** The share of the hold one feather takes, so neighbours overlap. */
    private const val SPAN = 0.2f

    /** 0 before its turn, 1 when out; in between it springs a little past 1. */
    fun fill(step: Int, progress: Float): Float {
        val time = (progress - step * (1 - SPAN) / LAST) / SPAN
        // The tolerance is for the top feather, whose turn ends exactly at 1.
        return when {
            time <= 0f -> 0f
            time >= 0.999f -> 1f
            else -> 1 - exp(-6 * time) * cos(9 * time)
        }
    }
}
