package io.github.oorgalorg.budgie

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import androidx.core.view.ViewCompat
import kotlin.math.roundToInt

/**
 * A chart of every hue (across) and saturation (full at the top, white at the bottom). A touch, the
 * arrow keys or TalkBack's actions move the mark.
 */
internal class HueChartView(context: Context) : View(context) {
    /** 0..360. */
    var hue = 0f
        private set
    /** 0..1. */
    var saturation = 1f
        private set
    var onPick: () -> Unit = {}

    private val density = resources.displayMetrics.density
    private val hues = Paint(Paint.DITHER_FLAG)
    private val whites = Paint(Paint.DITHER_FLAG)
    private val mark = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    init {
        isFocusable = true
        contentDescription = context.getString(R.string.color_chart)
        for ((label, hueStep, saturationStep) in listOf(
            Triple(context.getString(R.string.next_hue), HUE_STEP, 0f), Triple(context.getString(R.string.previous_hue), -HUE_STEP, 0f),
            Triple(context.getString(R.string.stronger_color), 0f, SATURATION_STEP), Triple(context.getString(R.string.paler_color), 0f, -SATURATION_STEP),
        )) {
            ViewCompat.addAccessibilityAction(this, label) { _, _ -> step(hueStep, saturationStep); true }
        }
    }

    fun show(hue: Float, saturation: Float) {
        this.hue = hue.coerceIn(0f, 360f)
        this.saturation = saturation.coerceIn(0f, 1f)
        stateDescription = context.getString(R.string.hue_degrees_strength_percent, this.hue.roundToInt(), (this.saturation * 100).roundToInt())
        invalidate()
    }

    private fun pick(hue: Float, saturation: Float) {
        show(hue, saturation)
        onPick()
    }

    /** Hues go round; the saturation stops at its ends. */
    private fun step(hueStep: Float, saturationStep: Float) = pick((hue + hueStep).mod(360f), saturation + saturationStep)

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val stops = IntArray(7) { Color.HSVToColor(floatArrayOf(it * 60f, 1f, 1f)) }
        hues.shader = LinearGradient(0f, 0f, w.toFloat(), 0f, stops, null, Shader.TileMode.CLAMP)
        whites.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), 0x00FFFFFF, Color.WHITE, Shader.TileMode.CLAMP)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        canvas.drawRect(0f, 0f, w, h, hues)
        canvas.drawRect(0f, 0f, w, h, whites)
        // Dark around white, so the mark shows on every color.
        val radius = 9 * density
        val edge = radius + 2.5f * density
        // Whole also at the chart's edges, where full colors and red are.
        val x = (hue / 360f * w).coerceIn(edge, maxOf(edge, w - edge))
        val y = ((1 - saturation) * h).coerceIn(edge, maxOf(edge, h - edge))
        for ((color, stroke) in listOf(Color.BLACK to 5f, Color.WHITE to 2.5f)) {
            mark.color = color
            mark.strokeWidth = stroke * density
            canvas.drawCircle(x, y, radius, mark)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            // The dialog scrolls on a small screen; a drag on the chart is the chart's.
            MotionEvent.ACTION_DOWN -> parent.requestDisallowInterceptTouchEvent(true)
            MotionEvent.ACTION_MOVE -> Unit
            MotionEvent.ACTION_UP -> performClick()
            else -> return super.onTouchEvent(event)
        }
        if (width > 0 && height > 0) pick(event.x / width * 360f, 1 - event.y / height)
        return true
    }

    // Lint wants it beside onTouchEvent; the touch itself already picked.
    override fun performClick(): Boolean = super.performClick()

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_RIGHT -> step(HUE_STEP, 0f)
            KeyEvent.KEYCODE_DPAD_LEFT -> step(-HUE_STEP, 0f)
            KeyEvent.KEYCODE_DPAD_UP -> step(0f, SATURATION_STEP)
            KeyEvent.KEYCODE_DPAD_DOWN -> step(0f, -SATURATION_STEP)
            else -> return super.onKeyDown(keyCode, event)
        }
        return true
    }

    private companion object {
        const val HUE_STEP = 15f
        const val SATURATION_STEP = 0.1f
    }
}
