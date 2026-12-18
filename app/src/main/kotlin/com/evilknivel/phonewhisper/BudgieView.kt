package com.evilknivel.phonewhisper

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.os.SystemClock
import android.view.View
import androidx.core.graphics.PathParser
import org.xmlpull.v1.XmlPullParser
import kotlin.math.PI
import kotlin.math.sin

/**
 * The budgie on the floating button, animated: it sings while recording (head lifted and song
 * lines from its beak, both following the microphone level), pecks while transcribing and preens
 * (with a sparkle) during AI cleanup or translation. The perch stays put; only the bird moves.
 *
 * Coordinates are those of `ic_budgie` (24 × 24), inside [inset] on each side. With animations
 * turned off in the system settings the bird holds still; singing still follows the level, since
 * that shows the microphone is live.
 */
class BudgieView(context: Context) : View(context) {

    enum class Mode { SING, PECK, PREEN }

    var mode = Mode.SING
        set(value) { if (field != value) { field = value; started = SystemClock.uptimeMillis(); invalidate() } }

    /** Padding around the 24-unit glyph, in pixels. */
    var inset = 0f

    var glyphColor = 0xFFFFFFFF.toInt()
        set(value) { field = value; glyphPaint.color = value; arcPaint.color = value; invalidate() }

    /** The sparkles while preening. */
    var accentColor = 0xFFFFFFFF.toInt()
        set(value) { field = value; sparkPaint.color = value; invalidate() }

    // Drawn as a path, not the drawable: a vector drawable turns blurry while rotated.
    private val glyph: Path = glyphPath(context)
    private val glyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = glyphColor }
    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; color = glyphColor
    }
    private val sparkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accentColor }
    private val arc = Path().apply { moveTo(2.1f, 1.6f); quadTo(1.1f, 3.2f, 2.1f, 4.8f) }
    private val star = Path().apply {
        moveTo(0f, -1.5f); lineTo(.4f, -.4f); lineTo(1.5f, 0f); lineTo(.4f, .4f)
        lineTo(0f, 1.5f); lineTo(-.4f, .4f); lineTo(-1.5f, 0f); lineTo(-.4f, -.4f); close()
    }
    private var level = 0f
    private var started = SystemClock.uptimeMillis()

    /** [value] in 0..1. Rises immediately, falls smoothly. */
    fun setLevel(value: Float) {
        val v = value.coerceIn(0f, 1f)
        level = if (v > level) v else level * 0.7f + v * 0.3f
        invalidate()
    }

    fun reset() { level = 0f; started = SystemClock.uptimeMillis(); invalidate() }

    override fun onDraw(canvas: Canvas) {
        val unit = (width - 2 * inset) / 24f
        if (unit <= 0f) return
        val moving = ValueAnimator.areAnimatorsEnabled()
        val t = if (moving) SystemClock.uptimeMillis() - started else 0L

        canvas.save()
        canvas.translate(inset, inset)
        canvas.scale(unit, unit)
        // The perch, still.
        canvas.save()
        canvas.clipRect(PERCH_L, PERCH_T, PERCH_R, PERCH_B)
        canvas.drawPath(glyph, glyphPaint)
        canvas.restore()

        // The bird, turning about its feet.
        val angle = when (mode) {
            Mode.SING -> 10f * level
            Mode.PECK -> keyframes(t, 1500, PECK)
            Mode.PREEN -> keyframes(t, 2000, PREEN)
        }
        canvas.save()
        canvas.rotate(angle, PIVOT_X, PIVOT_Y)
        canvas.save()
        canvas.clipOutRect(PERCH_L, PERCH_T, PERCH_R, PERCH_B)
        canvas.drawPath(glyph, glyphPaint)
        canvas.restore()
        if (mode == Mode.SING) drawSong(canvas, t, moving)
        canvas.restore()

        if (mode == Mode.PREEN) {
            drawSpark(canvas, 19f, 6f, if (moving) twinkle(t) else 1f)
            drawSpark(canvas, 21f, 10.5f, if (moving) twinkle(t + 500) else 1f)
        }
        canvas.restore()

        if (moving) postInvalidateOnAnimation()
    }

    /** Three song lines leaving the beak in turn, as strong as the voice. */
    private fun drawSong(canvas: Canvas, t: Long, moving: Boolean) {
        val strength = 0.1f + 0.9f * level
        arcPaint.strokeWidth = 1.1f
        for (i in 0 until 3) {
            val phase = if (moving) ((t + i * 367L) % 1100L) / 1100f else 0.3f + i * 0.3f
            val scale = 0.6f + 0.9f * phase
            val alpha = if (phase < 0.3f) phase / 0.3f else (1f - phase) / 0.7f
            arcPaint.alpha = (255 * strength * alpha).toInt().coerceIn(0, 255)
            canvas.save()
            canvas.scale(scale, scale, BEAK_X, BEAK_Y)
            canvas.drawPath(arc, arcPaint)
            canvas.restore()
        }
    }

    private fun drawSpark(canvas: Canvas, x: Float, y: Float, amount: Float) {
        if (amount <= 0f) return
        sparkPaint.alpha = (255 * amount).toInt()
        canvas.save()
        canvas.translate(x, y)
        canvas.scale(0.3f + 0.7f * amount, 0.3f + 0.7f * amount)
        canvas.drawPath(star, sparkPaint)
        canvas.restore()
    }

    private fun twinkle(t: Long): Float = sin(PI * ((t % 1000L) / 1000.0)).toFloat()

    companion object {
        private const val PERCH_L = 5.8f
        private const val PERCH_T = 15.85f
        private const val PERCH_R = 14.3f
        private const val PERCH_B = 17.35f
        private const val PIVOT_X = 8.4f
        private const val PIVOT_Y = 15.6f
        private const val BEAK_X = 3.3f
        private const val BEAK_Y = 3.2f

        /** Two quick pecks, then a pause: (fraction of the loop, degrees). */
        private val PECK = floatArrayOf(0f, 0f, .10f, -27f, .18f, -4f, .26f, -27f, .40f, 0f, 1f, 0f)

        /** Three strokes along the wing, then a pause. */
        private val PREEN = floatArrayOf(0f, 0f, .15f, 11f, .25f, 5f, .35f, 11f, .45f, 5f, .55f, 11f, .65f, 5f, .85f, 0f, 1f, 0f)

        /** The outline of `ic_budgie`, read from the drawable so the two never differ. */
        @SuppressLint("ResourceType") // a vector drawable is an XML resource; getXml reads any of them
        private fun glyphPath(context: Context): Path {
            val xml = context.resources.getXml(R.drawable.ic_budgie)
            try {
                while (xml.next() != XmlPullParser.END_DOCUMENT) {
                    if (xml.eventType != XmlPullParser.START_TAG || xml.name != "path") continue
                    val data = xml.getAttributeValue(ANDROID_NS, "pathData") ?: continue
                    return PathParser.createPathFromPathData(data).apply { fillType = Path.FillType.EVEN_ODD }
                }
            } finally {
                xml.close()
            }
            error("ic_budgie has no path")
        }

        private const val ANDROID_NS = "http://schemas.android.com/apk/res/android"

        /** The angle at [t] in a loop of [period] ms through [frames], eased between frames. */
        internal fun keyframes(t: Long, period: Long, frames: FloatArray): Float {
            val f = (t % period) / period.toFloat()
            var i = 0
            while (i + 2 < frames.size && frames[i + 2] < f) i += 2
            val (f0, a0, f1, a1) = listOf(frames[i], frames[i + 1], frames[i + 2], frames[i + 3])
            val x = if (f1 > f0) ((f - f0) / (f1 - f0)).coerceIn(0f, 1f) else 0f
            val eased = x * x * (3 - 2 * x)
            return a0 + (a1 - a0) * eased
        }
    }
}

/** The microphone level of a buffer, for the singing budgie and the edge glow. */
object MicLevel {
    /** RMS of 16-bit PCM bytes mapped to 0..1 (speech at normal distance ends up around 0.3–0.8). */
    fun of(pcm: ByteArray, count: Int): Float {
        val samples = count / 2
        if (samples == 0) return 0f
        var sum = 0.0
        for (i in 0 until samples) {
            val s = ((pcm[i * 2 + 1].toInt() shl 8) or (pcm[i * 2].toInt() and 0xFF)).toShort().toDouble()
            sum += s * s
        }
        val rms = kotlin.math.sqrt(sum / samples) / 32768.0
        return (rms * 8.5).coerceIn(0.0, 1.0).toFloat()
    }
}
