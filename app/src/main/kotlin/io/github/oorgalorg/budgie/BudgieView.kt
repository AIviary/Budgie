package io.github.oorgalorg.budgie

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.os.SystemClock
import android.view.View
import androidx.core.graphics.PathParser
import androidx.core.graphics.withRotation
import androidx.core.graphics.withSave
import androidx.core.graphics.withScale
import androidx.core.graphics.withTranslation
import androidx.core.view.isVisible
import org.xmlpull.v1.XmlPullParser

/**
 * The budgie on the floating button, animated: it sings while recording (head lifted and song
 * lines from its beak, both following the loudness of the voice), bobs (leaning forward and nodding)
 * while transcribing and flaps its wing during AI cleanup or translation.
 *
 * Coordinates are those of `ic_budgie` (24 × 24), inside [inset] on each side. The moving parts
 * are cut from the glyph once with [Path.op], so their edges stay smooth. With animations turned
 * off in the system settings the bird holds still; singing still follows the level, since that
 * shows the microphone is live.
 */
class BudgieView(context: Context) : View(context) {

    enum class Mode { SING, BOB, FLAP }

    var mode = Mode.SING
        set(value) {
            if (field == value) return
            field = value
            started = SystemClock.uptimeMillis()
            cancelFrame() // the old mode's rest may be long; the new one starts now
            if (isVisible) invalidate()
        }

    /** Padding around the 24-unit glyph, in pixels. */
    var inset = 0f

    var glyphColor = 0xFFFFFFFF.toInt()
        set(value) {
            if (field == value) return
            field = value
            glyphPaint.color = value
            arcPaint.color = value
            if (isVisible) invalidate()
        }

    // Drawn as paths, not the drawable: a vector drawable turns blurry while rotated.
    private val glyph: Path = glyphPath(context)
    private val shapes = Shapes(glyph)
    private val glyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = glyphColor }
    private val clearPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) }
    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; color = glyphColor
    }
    private val arc = Path().apply { moveTo(2.1f, 1.6f); quadTo(1.1f, 3.2f, 2.1f, 4.8f) }
    private var level = 0f
    private var started = SystemClock.uptimeMillis()

    /**
     * True while [frame] is posted. Only one delayed frame waits at a time: a draw for another
     * reason (a new level, a color) must not start a second chain of frames next to the first.
     */
    private var framePending = false
    private val frame = Runnable { framePending = false; invalidate() }

    /**
     * [value] is [MicLevel.of]'s 0..1, which follows the signal linearly; the bird follows its
     * [MicLevel.loudness] instead, so a normal speaking voice moves it clearly. Rises immediately,
     * falls smoothly.
     */
    fun setLevel(value: Float) {
        val v = MicLevel.loudness(value)
        level = if (v > level) v else level * 0.7f + v * 0.3f
        // While a frame is waiting it draws the new level soon enough; drawing here as well would
        // push the rate past SING_FRAME_MS. Without one (animations off) each level is drawn.
        if (isVisible && !framePending) invalidate()
    }

    fun reset() { level = 0f; started = SystemClock.uptimeMillis(); cancelFrame(); if (isVisible) invalidate() }

    private fun cancelFrame() {
        if (!framePending) return
        framePending = false
        removeCallbacks(frame)
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility != VISIBLE) cancelFrame() // the next draw, once shown again, restarts the loop
    }

    override fun onDetachedFromWindow() {
        cancelFrame()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val unit = (width - 2 * inset) / 24f
        if (unit <= 0f) return
        val moving = ValueAnimator.areAnimatorsEnabled()
        val t = if (moving) SystemClock.uptimeMillis() - started else 0L

        canvas.withTranslation(inset, inset) {
            scale(unit, unit)
            when (mode) {
                Mode.SING -> drawSinging(this, t, moving)
                Mode.BOB -> drawBobbing(this, keyframes(t, BOB_MS, BOB))
                Mode.FLAP -> drawFlapping(this, keyframes(t, FLAP_MS, FLAP))
            }
        }

        if (moving && isVisible) {
            val delay = when (mode) {
                // The voice moves the bird every frame; 30 fps is plenty and spares a 120 Hz screen.
                Mode.SING -> SING_FRAME_MS
                Mode.BOB -> nextFrameDelayMs(t, BOB_MS, BOB)
                Mode.FLAP -> nextFrameDelayMs(t, FLAP_MS, FLAP)
            }
            if (delay <= 0L) {
                postInvalidateOnAnimation()
            } else if (!framePending) {
                framePending = true
                postDelayed(frame, delay)
            }
        }
    }

    /** The bird turns about its feet, lifting its head with the voice; the perch stays put. */
    private fun drawSinging(canvas: Canvas, t: Long, moving: Boolean) {
        val angle = SING_ANGLE * level
        canvas.withSave {
            if (angle < 0.05f) {
                drawPath(glyph, glyphPaint) // in one piece: no seam along the perch
            } else {
                drawPath(shapes.perch, glyphPaint)
                rotate(angle, FEET_X, FEET_Y)
                drawPath(shapes.bird, glyphPaint)
            }
            drawSong(this, t, moving)
        }
    }

    /**
     * The bird leans forward and nods its head about the neck at the same time. It leans about the
     * back corner of the perch, so its feet press into the perch rather than lifting off it; the
     * body under the head reaches a little higher than the cut.
     */
    private fun drawBobbing(canvas: Canvas, angle: Float) {
        if (angle == 0f) {
            canvas.drawPath(glyph, glyphPaint)
            return
        }
        val nod = angle / BOB_ANGLE
        canvas.drawPath(shapes.perch, glyphPaint)
        canvas.withRotation(BOB_LEAN * nod, PERCH_END_X, PERCH_END_Y) {
            drawPath(shapes.headlessBird, glyphPaint)
            rotate(angle, NECK_X, NECK_Y)
            translate(0.2f * nod, 0.5f * nod)
            drawPath(shapes.head, glyphPaint)
        }
    }

    /**
     * The wing lifts about the shoulder from a solid back: the static layer is the whole bird with
     * the gap under the wing filled in, and the gap moves with the wing, cleared out of that layer.
     */
    private fun drawFlapping(canvas: Canvas, angle: Float) {
        if (angle == 0f) {
            canvas.drawPath(glyph, glyphPaint)
            return
        }
        val layer = canvas.saveLayer(-12f, -12f, 36f, 36f, null)
        canvas.drawPath(shapes.backing, glyphPaint)
        canvas.withRotation(angle, SHOULDER_X, SHOULDER_Y) {
            drawPath(shapes.gap, clearPaint)
            drawPath(shapes.wing, glyphPaint)
        }
        canvas.restoreToCount(layer)
    }

    /** Three song lines leaving the beak in turn, as strong as the voice; clear at any speaking voice. */
    private fun drawSong(canvas: Canvas, t: Long, moving: Boolean) {
        val strength = 0.1f + 0.9f * (1.5f * level).coerceAtMost(1f)
        arcPaint.strokeWidth = 1.1f
        for (i in 0 until 3) {
            val phase = if (moving) ((t + i * 367L) % 1100L) / 1100f else 0.3f + i * 0.3f
            val scale = 0.6f + 0.9f * phase
            val alpha = if (phase < 0.3f) phase / 0.3f else (1f - phase) / 0.7f
            arcPaint.alpha = (255 * strength * alpha).toInt().coerceIn(0, 255)
            canvas.withScale(scale, scale, BEAK_X, BEAK_Y) { drawPath(arc, arcPaint) }
        }
    }

    /** The glyph cut into the parts that move, in glyph coordinates. */
    private class Shapes(glyph: Path) {
        private val perchRect = Path().apply { addRect(5.8f, 15.85f, 14.3f, 17.35f, Path.Direction.CW) }
        val perch = op(glyph, perchRect, Path.Op.INTERSECT)
        val bird = op(glyph, perchRect, Path.Op.DIFFERENCE)

        val head = op(glyph, polygon(-3f, -3f, 15f, -3f, 10.6f, 4.5f, 4.2f, 6.1f, -3f, 6.1f), Path.Op.INTERSECT)
        private val headless = op(glyph, polygon(-3f, -3f, 15f, -3f, 10.3f, 3.2f, 4.2f, 4.6f, -3f, 4.6f), Path.Op.DIFFERENCE)
        val headlessBird = op(headless, perchRect, Path.Op.DIFFERENCE)

        /** The light gap between the wing and the chest, part of the glyph's outline. */
        val gap: Path = PathParser.createPathFromPathData(
            "M18.0 15.1C18.0 15.7 14.6 14.4 12.4 12.9C12.2 12.8 11.8 12.6 11.6 12.4C11.3 12.1 11.2 12.1 " +
                "11.0 12.0C10.2 11.9 9.1 10.9 8.4 9.8L8.2 9.5L8.1 9.5L7.9 9.5L7.9 9.7C7.9 9.9 8.5 10.8 9.1 " +
                "11.4C9.7 12.0 10.2 12.4 10.8 12.5C11.0 12.6 11.1 12.6 11.3 12.8C12.4 13.6 13.9 14.4 15.5 15.0Z",
        )
        val wing = op(
            glyph,
            polygon(
                7.95f, 9.3f, 9.0f, 11.15f, 10.9f, 12.3f, 11.4f, 12.6f, 15.4f, 14.75f, 16.3f, 15.2f,
                19.5f, 15.7f, 19.5f, 2f, 10.8f, 2f, 10.6f, 4.5f, 8.9f, 6.3f, 7.8f, 8.2f,
            ),
            Path.Op.INTERSECT,
        )

        /** The bird with the gap filled, less the wingtip that overhangs the tail. */
        val backing = op(
            op(glyph, gap, Path.Op.UNION),
            polygon(15.45f, 14.95f, 14.9f, 13.2f, 15.6f, 12.2f, 20f, 12f, 20f, 15.6f, 16.5f, 15.6f, 16.1f, 15.35f),
            Path.Op.DIFFERENCE,
        )

        private fun op(a: Path, b: Path, op: Path.Op) = Path().apply { op(a, b, op) }

        private fun polygon(vararg xy: Float) = Path().apply {
            moveTo(xy[0], xy[1])
            for (i in 2 until xy.size step 2) lineTo(xy[i], xy[i + 1])
            close()
        }
    }

    companion object {
        private const val SING_FRAME_MS = 33L
        private const val FEET_X = 8.4f
        private const val FEET_Y = 15.6f
        private const val NECK_X = 7.4f
        private const val NECK_Y = 5.3f
        private const val SHOULDER_X = 9.3f
        private const val SHOULDER_Y = 7.0f
        private const val PERCH_END_X = 14.3f
        private const val PERCH_END_Y = 17.35f
        private const val BEAK_X = 3.3f
        private const val BEAK_Y = 3.2f

        /** How far the bird lifts its head at full voice, in degrees. */
        private const val SING_ANGLE = 12f

        private const val BOB_MS = 1300L
        private const val BOB_ANGLE = -10f

        /** How far the whole bird leans forward at the bottom of a nod, in degrees. */
        private const val BOB_LEAN = -5f

        /** Two nods, then a pause: (fraction of the loop, degrees). */
        private val BOB = floatArrayOf(0f, 0f, .18f, BOB_ANGLE, .36f, 0f, .54f, BOB_ANGLE, .72f, 0f, 1f, 0f)

        private const val FLAP_MS = 1500L

        /** Three small flutters, then a rest. */
        private val FLAP = floatArrayOf(0f, 0f, .09f, -11f, .18f, -1.5f, .27f, -11f, .36f, -1.5f, .45f, -11f, .54f, 0f, 1f, 0f)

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
            val f0 = frames[i]
            val a0 = frames[i + 1]
            val f1 = frames[i + 2]
            val a1 = frames[i + 3]
            val x = if (f1 > f0) ((f - f0) / (f1 - f0)).coerceIn(0f, 1f) else 0f
            val eased = x * x * (3 - 2 * x)
            return a0 + (a1 - a0) * eased
        }

        /** Return milliseconds until the next angle change, or 0 during motion. */
        internal fun nextFrameDelayMs(t: Long, period: Long, frames: FloatArray): Long {
            val pos = t % period
            val f = pos / period.toFloat()
            var i = 0
            while (i + 2 < frames.size && frames[i + 2] <= f) i += 2
            if (i + 3 >= frames.size || frames[i + 1] != frames[i + 3]) return 0L
            return ((frames[i + 2] * period).toLong() - pos).coerceAtLeast(1L)
        }
    }
}

/** The microphone level of a buffer, for the singing budgie and the edge glow. */
object MicLevel {
    /** RMS of 16-bit PCM bytes mapped linearly to 0..1 (a normal speaking voice stays low; see [loudness]). */
    fun of(pcm: ByteArray, count: Int): Float {
        val samples = count / 2
        if (samples == 0) return 0f
        var sum = 0.0
        for (i in 0 until samples) {
            val s = ((pcm[i * 2 + 1].toInt() shl 8) or (pcm[i * 2].toInt() and 0xFF)).toShort().toDouble()
            sum += s * s
        }
        val rms = kotlin.math.sqrt(sum / samples) / 32768.0
        return (rms * GAIN).coerceIn(0.0, 1.0).toFloat()
    }

    /**
     * A level from [of] on a loudness scale: decibels from [QUIET_DB] (0) to [LOUD_DB] (1). The
     * linear level leaves a normal speaking voice in the bottom quarter, so the bird barely moved
     * unless you spoke up; this puts it at about two thirds to four fifths.
     */
    fun loudness(level: Float): Float {
        if (level <= 0f) return 0f
        val db = 20.0 * kotlin.math.log10(level / GAIN)
        return ((db - QUIET_DB) / (LOUD_DB - QUIET_DB)).coerceIn(0.0, 1.0).toFloat()
    }

    private const val GAIN = 8.5
    private const val QUIET_DB = -50.0
    private const val LOUD_DB = -25.0
}
