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
 * Draws the Perch in its own untouchable window: its lists, the highlight that slides from row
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

    /**
     * One list: its place in this view, its rows, which of them [open] another list, and the
     * moving highlight and scroll position, in rows.
     */
    private class Column(
        val title: String, val box: RectF, val rows: Int, val labels: Array<String>, val colors: IntArray,
        val open: BooleanArray, var index: Int,
    ) {
        var first = Perch.scrolled(0, index, rows, labels.size)
        var shownIndex = index.toFloat()
        var shownFirst = first.toFloat()
        val clip = Path()
    }

    /** Empty while closed. */
    private var columns: Map<PerchList, Column> = emptyMap()
    private var list = PerchList.STYLES
    /** The list last opened beside the styles; still drawn while it slides away. */
    private var beside: PerchList? = null
    private var inwards = -1f
    /** 0: only the styles; 1: [beside] stands next to them. */
    private var reveal = 0f

    /** The hop in progress: from which list and row, and since when. */
    private var hopFrom = PerchList.STYLES
    private var hopFromIndex = 0
    private var hopStarted = 0L
    private var lastFrame = 0L

    init {
        // An untouchable window is not reported to TalkBack; the button reads the rows out.
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** The widths the styles and the list beside them would like, in pixels. */
    fun wantedWidths(menu: PerchMenu): Pair<Float, Float> {
        textPaint.typeface = bold
        fun widest(titles: List<String>) = titles.maxOf { textPaint.measureText(it) } + px(TEXT_START_DP + BIRD_ROOM_DP)
        return widest(menu.styles.map(Perch::title)).coerceIn(px(120f), px(180f)) to
            widest(menu.languages.map(Perch::title) + Tone.entries.map { it.label }).coerceIn(px(96f), px(150f))
    }

    fun open(menu: PerchMenu, layout: PerchLayout, rightEdge: Boolean) {
        columns = mapOf(
            PerchList.STYLES to column(
                layout, PerchList.STYLES, menu.styles.map(Perch::title), menu.styles.map(Perch::color), menu.start,
                menu.styles.map { menu.beside(it) != null },
            ),
            PerchList.TONES to column(
                layout, PerchList.TONES, Tone.entries.map { it.label }, Tone.entries.map { SignalColors.CLEANUP }, menu.tone.ordinal,
            ),
            PerchList.LANGUAGES to column(
                layout, PerchList.LANGUAGES, menu.languages.map(Perch::title), menu.languages.map(Perch::color), 0,
            ),
        )
        inwards = if (rightEdge) -1f else 1f
        list = PerchList.STYLES
        beside = null
        reveal = 0f
        hopStarted = 0L
        lastFrame = 0L
        invalidate()
    }

    private fun column(
        layout: PerchLayout, list: PerchList, titles: List<String>, colors: List<Int>, index: Int,
        open: List<Boolean> = titles.map { false },
    ): Column {
        val box = layout.boxes.getValue(list)
        val place = RectF(
            (box.left - layout.window.left).toFloat(), (box.top - layout.window.top).toFloat(),
            (box.right - layout.window.left).toFloat(), (box.bottom - layout.window.top).toFloat(),
        )
        val labels = Array(titles.size) { fitted(titles[it], place) }
        return Column(list.title, place, layout.rows.getValue(list), labels, colors.toIntArray(), open.toBooleanArray(), index).also {
            it.clip.addRoundRect(place, px(CORNER_DP), px(CORNER_DP), Path.Direction.CW)
        }
    }

    private fun fitted(title: String, place: RectF): String {
        textPaint.typeface = bold
        val room = (place.width() - px(TEXT_START_DP + BIRD_ROOM_DP)).coerceAtLeast(0f)
        return TextUtils.ellipsize(title, textPaint, room, TextUtils.TruncateAt.END).toString()
    }

    /** Follows [navigator] after it moved: the highlight slides and the budgie hops. */
    fun follow(navigator: PerchNavigator, menu: PerchMenu) {
        val styles = columns[PerchList.STYLES] ?: return
        hopFrom = list
        hopFromIndex = columns.getValue(list).index
        hopStarted = SystemClock.uptimeMillis()
        styles.moveTo(navigator.row(PerchList.STYLES))
        // The Language row names the language, which stays picked.
        val row = menu.styles.indexOf(PerchStyle.Language)
        styles.labels[row] = fitted(Perch.title(PerchStyle.Language, navigator.language), styles.box)
        // Leaving keeps the row lit where it was while the list slides away.
        if (navigator.list != PerchList.STYLES) {
            val column = columns.getValue(navigator.list)
            column.moveTo(navigator.row(navigator.list))
            if (list != navigator.list) {
                column.shownIndex = column.index.toFloat()
                column.shownFirst = column.first.toFloat()
                beside = navigator.list
            }
        }
        list = navigator.list
        invalidate()
    }

    private fun Column.moveTo(to: Int) {
        index = to
        first = Perch.scrolled(first, to, rows, labels.size)
    }

    fun clear() {
        columns = emptyMap()
        invalidate()
    }

    // --- Drawing ---

    override fun onDraw(canvas: Canvas) {
        val styles = columns[PerchList.STYLES] ?: return
        val second = beside?.let(columns::get)
        val now = SystemClock.uptimeMillis()
        val moving = advance(now)

        if (reveal > 0.01f && second != null) {
            // From behind the styles, outwards.
            val hidden = (1 - reveal) * px(50f) * -inwards
            val layer = canvas.saveLayerAlpha(null, (255 * (reveal * 1.3f).coerceAtMost(1f)).toInt())
            canvas.withTranslation(hidden, 0f) { drawColumn(this, second, dim = 0f) }
            canvas.restoreToCount(layer)
        }
        drawColumn(canvas, styles, dim = reveal)
        drawChevron(canvas, styles)
        val hopping = drawBird(canvas, now)
        if (moving || hopping) postInvalidateOnAnimation()
    }

    /** Moves everything towards its target; true while something is still on its way. */
    private fun advance(now: Long): Boolean {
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
        for (column in columns.values) {
            column.shownIndex = near(column.shownIndex, column.index.toFloat())
            column.shownFirst = near(column.shownFirst, column.first.toFloat())
        }
        reveal = near(reveal, if (list != PerchList.STYLES) 1f else 0f)
        lastFrame = if (moving) now else 0L
        return moving
    }

    private fun Column.rowsTop() = box.top + px(Perch.PADDING_DP + Perch.TITLE_DP)
    private fun Column.rowTop(row: Float) = rowsTop() + (row - shownFirst) * px(Perch.ROW_DP)

    /** [dim] 0..1: how far the rows that aren't picked step back. */
    private fun drawColumn(canvas: Canvas, column: Column, dim: Float) {
        val box = column.box
        canvas.drawRoundRect(box, px(CORNER_DP), px(CORNER_DP), panelPaint)
        textPaint.typeface = bold
        val size = textPaint.textSize
        textPaint.textSize = px(TITLE_TEXT_DP)
        textPaint.letterSpacing = 0.1f
        textPaint.color = birdColor
        textPaint.alpha = (255 * (1 - 0.4f * dim)).toInt()
        canvas.drawText(column.title, box.left + px(TEXT_START_DP), column.rowsTop() - px(8f), textPaint)
        textPaint.textSize = size
        textPaint.letterSpacing = 0f
        canvas.withClip(column.clip) {
            // Rows scroll away under the title, not over it.
            clipRect(box.left, column.rowsTop(), box.right, box.bottom)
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
                // The lit row has the budgie there, and the larger arrow outside.
                val arrow = if (column.open[i]) (rest - 0.2f) * (1 - lit) else 0f
                if (arrow > 0f) drawArrow(this, box.right - px(16f), rowTop + px(Perch.ROW_DP) / 2, arrow)
            }
        }
        canvas.drawRoundRect(box, px(CORNER_DP), px(CORNER_DP), borderPaint)
    }

    /** The arrow beside the picked row that says there is more on that side. */
    private fun drawChevron(canvas: Canvas, styles: Column) {
        val shown = (1 - reveal * 5).coerceIn(0f, 1f)
        if (shown <= 0f || !styles.open[styles.index]) return
        val x = (if (inwards < 0) styles.box.left else styles.box.right) + inwards * px(12f)
        val y = styles.rowTop(styles.shownIndex) + px(Perch.ROW_DP) / 2
        rowPaint.color = menuColor
        rowPaint.alpha = (255 * shown).toInt()
        canvas.drawCircle(x, y, px(9f), rowPaint)
        drawArrow(canvas, x, y, shown)
    }

    private fun drawArrow(canvas: Canvas, x: Float, y: Float, alpha: Float) {
        chevronPaint.color = textColor
        chevronPaint.alpha = (255 * alpha).toInt()
        val tip = x + inwards * px(2f)
        val back = x - inwards * px(1.6f)
        canvas.drawLine(back, y - px(3.6f), tip, y, chevronPaint)
        canvas.drawLine(back, y + px(3.6f), tip, y, chevronPaint)
    }

    /** The budgie at the end of the picked row; true while it hops. */
    private fun drawBird(canvas: Canvas, now: Long): Boolean {
        val column = columns.getValue(list)
        var x = column.birdX()
        var y = column.birdY(column.index)
        var flap = 0f
        var turn = 0f
        val flies = hopFrom != list
        val progress = (now - hopStarted) / (if (flies) FLY_MS else HOP_MS).toFloat()
        val hopping = progress in 0f..1f && ValueAnimator.areAnimatorsEnabled()
        if (hopping) {
            val from = columns.getValue(hopFrom)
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
        (rowTop(row.toFloat()) + px(Perch.ROW_DP) / 2).coerceIn(rowsTop() + px(Perch.ROW_DP) / 2, box.bottom - px(Perch.ROW_DP) / 2)

    private companion object {
        const val TEXT_DP = 14f
        const val TITLE_TEXT_DP = 11f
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
