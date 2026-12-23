package io.github.oorgalorg.budgie

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import android.view.View
import androidx.core.graphics.withClip
import androidx.core.graphics.withTranslation
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin

/**
 * Draws the Perch in its own untouchable window: the two lists, the highlight that slides from row
 * to row, and the budgie that hops along with it. With animations turned off in the system
 * settings everything jumps. In Budgie's own colors, like the launcher icon, not the wallpaper's.
 */
internal class PerchView(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private fun px(dp: Float) = dp * density

    private val menuColor = context.getColor(R.color.perch_menu)
    private val textColor = context.getColor(R.color.budgie_cream)
    private val birdColor = context.getColor(R.color.budgie_yellow)

    private val panelPaint = Paint(Paint.ANTI_ALIAS_FLAG).also {
        it.color = menuColor
        it.setShadowLayer(px(8f), 0f, px(3f), 0x59000000)
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).also {
        it.style = Paint.Style.STROKE
        it.strokeWidth = px(1f)
        it.color = 0x24FFFFFF
    }
    private val rowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val chevronPaint = Paint(Paint.ANTI_ALIAS_FLAG).also {
        it.style = Paint.Style.STROKE
        it.strokeWidth = px(1.8f)
        it.strokeCap = Paint.Cap.ROUND
        it.strokeJoin = Paint.Join.ROUND
    }
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).also {
        // Follows the font size as far as a row has room for it.
        it.textSize = px(TEXT_DP) * resources.configuration.fontScale.coerceIn(1f, 1.25f)
    }
    private val normal: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val bold: Typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)

    private val bird = BudgieView.glyph(context)
    private val birdPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clearPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) }

    /** One list: its place in this view, its rows, and the moving highlight and scroll position, in rows. */
    private class Column(val box: RectF, val rows: Int, val labels: List<String>, val colors: IntArray, var index: Int) {
        var first = Perch.scrolled(0, index, rows, labels.size)
        var shownIndex = index.toFloat()
        var shownFirst = first.toFloat()
        val clip = Path()
    }

    private var styles: Column? = null
    private var languages: Column? = null
    private var towardsLanguages = -1f
    private var inLanguages = false
    private var opensLanguages = true
    /** 0: only the styles; 1: the languages stand beside them. */
    private var reveal = 0f

    /** The hop in progress: from which list and row, and since when. */
    private var hopFromLanguages = false
    private var hopFromIndex = 0
    private var hopStarted = 0L
    private var lastFrame = 0L

    init {
        // An untouchable window is not reported to TalkBack; the button reads the rows out.
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** The widths the two lists would like, in pixels. */
    fun wantedWidths(menu: PerchMenu): Pair<Float, Float> {
        textPaint.typeface = bold
        fun widest(titles: List<String>) = titles.maxOf { textPaint.measureText(it) } + px(TEXT_START_DP + BIRD_ROOM_DP)
        return widest(menu.styles.map(Perch::title)).coerceIn(px(120f), px(180f)) to
            widest(menu.languages.map(Perch::title)).coerceIn(px(96f), px(150f))
    }

    fun open(menu: PerchMenu, layout: PerchLayout, rightEdge: Boolean) {
        styles = column(layout, layout.styles, layout.styleRows, menu.styles.map(Perch::title), menu.styles.map(Perch::color), menu.start)
        languages = column(
            layout, layout.languages, layout.languageRows, menu.languages.map(Perch::title),
            menu.languages.map { Perch.color(it, menu.styles[menu.start]) }, 0,
        )
        towardsLanguages = if (rightEdge) -1f else 1f
        inLanguages = false
        opensLanguages = true
        reveal = 0f
        hopStarted = 0L
        lastFrame = 0L
        invalidate()
    }

    private fun column(layout: PerchLayout, box: Box, rows: Int, titles: List<String>, colors: List<Int>, index: Int): Column {
        val place = RectF(
            (box.left - layout.window.left).toFloat(), (box.top - layout.window.top).toFloat(),
            (box.right - layout.window.left).toFloat(), (box.bottom - layout.window.top).toFloat(),
        )
        textPaint.typeface = bold
        val room = (place.width() - px(TEXT_START_DP + BIRD_ROOM_DP)).coerceAtLeast(0f)
        val labels = titles.map { TextUtils.ellipsize(it, textPaint, room, TextUtils.TruncateAt.END).toString() }
        return Column(place, rows, labels, colors.toIntArray(), index).also {
            it.clip.addRoundRect(place, px(CORNER_DP), px(CORNER_DP), Path.Direction.CW)
        }
    }

    /** Follows [navigator] after it moved: the highlight slides and the budgie hops. */
    fun follow(navigator: PerchNavigator, menu: PerchMenu) {
        val styles = styles ?: return
        val languages = languages ?: return
        hopFromLanguages = inLanguages
        hopFromIndex = if (inLanguages) languages.index else styles.index
        hopStarted = SystemClock.uptimeMillis()
        styles.moveTo(navigator.style)
        if (navigator.inLanguages && !inLanguages) {
            languages.index = 0
            languages.first = 0
            languages.shownIndex = 0f
            languages.shownFirst = 0f
            menu.languages.forEachIndexed { i, language -> languages.colors[i] = Perch.color(language, menu.styles[navigator.style]) }
        }
        // Leaving keeps the row lit where it was while the list slides away.
        if (navigator.inLanguages) languages.moveTo(navigator.language)
        inLanguages = navigator.inLanguages
        opensLanguages = navigator.opensLanguages
        invalidate()
    }

    private fun Column.moveTo(to: Int) {
        index = to
        first = Perch.scrolled(first, to, rows, labels.size)
    }

    fun clear() {
        styles = null
        languages = null
        invalidate()
    }

    // --- Drawing ---

    override fun onDraw(canvas: Canvas) {
        val styles = styles ?: return
        val languages = languages ?: return
        val now = SystemClock.uptimeMillis()
        val moving = advance(now, styles, languages)

        if (reveal > 0.01f) {
            // From behind the styles, outwards.
            val hidden = (1 - reveal) * px(50f) * -towardsLanguages
            val layer = canvas.saveLayerAlpha(null, (255 * (reveal * 1.3f).coerceAtMost(1f)).toInt())
            canvas.withTranslation(hidden, 0f) { drawColumn(this, languages, dim = 0f) }
            canvas.restoreToCount(layer)
        }
        drawColumn(canvas, styles, dim = reveal)
        drawChevron(canvas, styles)
        val hopping = drawBird(canvas, now, styles, languages)
        if (moving || hopping) postInvalidateOnAnimation()
    }

    /** Moves everything towards its target; true while something is still on its way. */
    private fun advance(now: Long, styles: Column, languages: Column): Boolean {
        val animated = ValueAnimator.areAnimatorsEnabled()
        // After a rest the clock starts again, with one frame's worth.
        val elapsed = if (lastFrame == 0L) 16L else (now - lastFrame).coerceIn(1L, 40L)
        val part = if (animated) 1 - exp(-elapsed / 1000f * SPEED) else 1f
        var moving = false
        fun near(value: Float, target: Float): Float {
            if (abs(target - value) < 0.004f) return target
            moving = true
            return value + (target - value) * part
        }
        for (column in arrayOf(styles, languages)) {
            column.shownIndex = near(column.shownIndex, column.index.toFloat())
            column.shownFirst = near(column.shownFirst, column.first.toFloat())
        }
        reveal = near(reveal, if (inLanguages) 1f else 0f)
        lastFrame = if (moving) now else 0L
        return moving
    }

    private fun Column.rowTop(row: Float) = box.top + px(Perch.PADDING_DP) + (row - shownFirst) * px(Perch.ROW_DP)

    /** [dim] 0..1: how far the rows that aren't picked step back. */
    private fun drawColumn(canvas: Canvas, column: Column, dim: Float) {
        val box = column.box
        canvas.drawRoundRect(box, px(CORNER_DP), px(CORNER_DP), panelPaint)
        canvas.withClip(column.clip) {
            val top = column.rowTop(column.shownIndex)
            rowPaint.color = column.colors[column.index]
            rowPaint.alpha = (255 * (1 - 0.45f * dim)).toInt()
            drawRoundRect(
                box.left + px(6f), top + px(2f), box.right - px(6f), top + px(Perch.ROW_DP - 2f), px(14f), px(14f), rowPaint,
            )
            for (i in column.labels.indices) {
                val rowTop = column.rowTop(i.toFloat())
                if (rowTop > box.bottom || rowTop + px(Perch.ROW_DP) < box.top) continue
                val lit = (1 - abs(i - column.shownIndex)).coerceIn(0f, 1f)
                val rest = 0.78f - 0.42f * dim
                textPaint.typeface = if (lit > 0.5f) bold else normal
                textPaint.color = textColor
                textPaint.alpha = (255 * (rest + (1 - rest) * lit)).toInt()
                val baseline = rowTop + px(Perch.ROW_DP) / 2 - (textPaint.ascent() + textPaint.descent()) / 2
                drawText(column.labels[i], box.left + px(TEXT_START_DP), baseline, textPaint)
            }
        }
        canvas.drawRoundRect(box, px(CORNER_DP), px(CORNER_DP), borderPaint)
    }

    /** The small arrow that says there is more on that side. */
    private fun drawChevron(canvas: Canvas, styles: Column) {
        val shown = (1 - reveal * 5).coerceIn(0f, 1f)
        if (shown <= 0f || !opensLanguages) return
        val x = (if (towardsLanguages < 0) styles.box.left else styles.box.right) + towardsLanguages * px(12f)
        val y = styles.rowTop(styles.shownIndex) + px(Perch.ROW_DP) / 2
        rowPaint.color = menuColor
        rowPaint.alpha = (255 * shown).toInt()
        canvas.drawCircle(x, y, px(9f), rowPaint)
        chevronPaint.color = textColor
        chevronPaint.alpha = (255 * shown).toInt()
        val tip = x + towardsLanguages * px(2f)
        val back = x - towardsLanguages * px(1.6f)
        canvas.drawLine(back, y - px(3.6f), tip, y, chevronPaint)
        canvas.drawLine(back, y + px(3.6f), tip, y, chevronPaint)
    }

    /** The budgie at the end of the picked row; true while it hops. */
    private fun drawBird(canvas: Canvas, now: Long, styles: Column, languages: Column): Boolean {
        val column = if (inLanguages) languages else styles
        var x = column.birdX()
        var y = column.birdY(column.index)
        var flap = 0f
        var turn = 0f
        val flies = hopFromLanguages != inLanguages
        val progress = (now - hopStarted) / (if (flies) FLY_MS else HOP_MS).toFloat()
        val hopping = progress in 0f..1f && ValueAnimator.areAnimatorsEnabled()
        if (hopping) {
            val from = if (hopFromLanguages) languages else styles
            val eased = progress * progress * (3 - 2 * progress)
            val arch = sin(PI * progress).toFloat()
            x = from.birdX() + (x - from.birdX()) * eased
            y = from.birdY(hopFromIndex) + (y - from.birdY(hopFromIndex)) * eased - px(if (flies) 24f else 9f) * arch
            flap = if (flies) -28f * abs(sin(progress * PI * 4)).toFloat() else -20f * arch
            turn = 8f * arch
        }
        // Yellow would drown in the orange of a row that leaves the dictation.
        birdPaint.color = if (column.colors[column.index] == SignalColors.RETRY) textColor else birdColor
        val unit = px(BIRD_DP) / 24f
        val saved = canvas.save()
        canvas.translate(x, y)
        canvas.scale(unit, unit)
        canvas.rotate(turn)
        canvas.translate(-12f, -12f)
        bird.drawFlapping(canvas, flap, birdPaint, clearPaint)
        canvas.restoreToCount(saved)
        return hopping
    }

    private fun Column.birdX() = box.right - px(BIRD_ROOM_DP) / 2 - px(3f)
    /** Kept inside the list: a row the scroll hasn't brought in yet is still beyond its end. */
    private fun Column.birdY(row: Int): Float =
        (rowTop(row.toFloat()) + px(Perch.ROW_DP) / 2).coerceIn(box.top + px(Perch.ROW_DP) / 2, box.bottom - px(Perch.ROW_DP) / 2)

    private companion object {
        const val TEXT_DP = 14f
        const val TEXT_START_DP = 14f
        const val BIRD_DP = 21f
        const val BIRD_ROOM_DP = 28f
        const val CORNER_DP = 20f
        /** How fast the highlight and the scroll catch up, per second. */
        const val SPEED = 20f
        const val HOP_MS = 200L
        const val FLY_MS = 420L
    }
}
