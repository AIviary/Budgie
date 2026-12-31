package io.github.oorgalorg.budgie

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import android.view.View
import androidx.core.graphics.withClip
import androidx.core.graphics.withTranslation
import java.util.Locale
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
    private val markPaint = Paint(Paint.ANTI_ALIAS_FLAG).also {
        it.style = Paint.Style.STROKE
        it.strokeWidth = px(1.5f)
        it.color = textColor
    }
    private val rowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val chevronPaint = Paint(Paint.ANTI_ALIAS_FLAG).also {
        it.style = Paint.Style.STROKE
        it.strokeWidth = px(1.8f)
        it.strokeCap = Paint.Cap.ROUND
        it.strokeJoin = Paint.Join.ROUND
    }
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    /** [PerchLayout.scale] of this opening: the rows' text and height. */
    private var scale = 1f
    private fun rowPx(list: PerchList) = px(list.rowDp * scale)
    // The system font size, read again at each opening ([readSystemText]).
    private var systemText = px(TEXT_DP)
    private var normal: Typeface = Typeface.DEFAULT
    private var bold: Typeface = Typeface.DEFAULT_BOLD

    /** Android's font size, as far as a row has room for it, and its Bold text setting. */
    private fun readSystemText() {
        val config = resources.configuration
        systemText = px(TEXT_DP) * config.fontScale.coerceIn(1f, 1.25f)
        val heavier = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            config.fontWeightAdjustment != Configuration.FONT_WEIGHT_ADJUSTMENT_UNDEFINED
        ) config.fontWeightAdjustment else 0
        fun weight(base: Int) = Typeface.create(Typeface.DEFAULT, (base + heavier).coerceIn(1, 1000), false)
        normal = weight(MEDIUM)
        bold = weight(BOLD)
    }

    private val bird = BudgieView.glyph(context)
    private val birdPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clearPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) }

    /**
     * One list: its place in this view and its rows, with the moving highlight and scroll position,
     * in rows. [captions] stand over the labels of the main list, [open] marks the rows that open
     * another list, and [muted] those that can't be used now.
     */
    private class Column(
        val list: PerchList, val box: RectF, val rows: Int, count: Int, var index: Int, val headDp: Float,
    ) {
        val captions = arrayOfNulls<String>(count)
        val labels = Array(count) { "" }
        /** Of the text size, for a label that needs it to fit. */
        val scales = FloatArray(count) { 1f }
        val colors = IntArray(count) { SignalColors.CLEANUP }
        val open = BooleanArray(count)
        val muted = BooleanArray(count)
        /** The choice already in use, marked with a faint outline. −1: none. */
        var marked = -1
        var first = Perch.scrolled(0, index, rows, count)
        var shownIndex = index.toFloat()
        var shownFirst = first.toFloat()
        val clip = Path()
    }

    /** Empty while closed. */
    private var columns: Map<PerchList, Column> = emptyMap()
    private var list = PerchList.MAIN
    /** The main list's rows for this opening. */
    private var mainRows: List<PerchRow> = PerchRow.entries
    /** The recording hint, or null. */
    private var hint: String? = null
    /** The list last opened beside the main one; still drawn while it slides away. */
    private var beside: PerchList? = null
    private var inwards = -1f
    /** 0: only the main list; 1: [beside] stands next to it. */
    private var reveal = 0f

    /** The hop in progress: from which list and row, and since when. */
    private var hopFrom = PerchList.MAIN
    private var hopFromIndex = 0
    private var hopStarted = 0L
    private var lastFrame = 0L

    init {
        // An untouchable window is not reported to TalkBack; the button reads the rows out.
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** The widths the main list and the one beside it would like at [scale], in pixels. */
    fun wantedWidths(menu: PerchMenu, scale: Float): Pair<Float, Float> {
        readSystemText()
        textPaint.typeface = bold
        textPaint.textSize = systemText * scale
        fun widest(titles: List<String>) = titles.maxOf { textPaint.measureText(it) } + px(TEXT_START_DP + BIRD_ROOM_DP)
        // The main list shows the picks of all the others.
        val choices = widest(menu.styles.map { context.text(it.title) } + Tone.entries.map { context.getString(it.label) } + menu.languages.map { context.text(Perch.title(it)) })
        val hintWidth = menu.hint?.let { textPaint.measureText(context.getString(it)) + px(TEXT_START_DP) } ?: 0f
        val widest = px(MAX_WIDTH_DP * scale)
        return maxOf(choices, hintWidth).coerceIn(px(Perch.MAIN_MIN_DP), widest) to choices.coerceIn(px(96f), widest)
    }

    fun open(menu: PerchMenu, layout: PerchLayout, navigator: PerchNavigator, rightEdge: Boolean) {
        scale = layout.scale
        textPaint.textSize = systemText * scale
        mainRows = menu.rows
        hint = menu.hint?.let(context::getString)
        columns = PerchList.entries.associateWith { column(menu, layout, it, navigator.row(it)) }
        for (list in PerchList.entries) columns.getValue(list).marked = Perch.markedRow(menu, list)
        for ((i, option) in menu.styles.withIndex()) columns.getValue(PerchList.STYLES).label(i, context.text(option.title))
        for ((i, tone) in Tone.entries.withIndex()) columns.getValue(PerchList.TONES).label(i, context.getString(tone.label))
        for ((i, language) in menu.languages.withIndex()) {
            val column = columns.getValue(PerchList.LANGUAGES)
            column.label(i, context.text(Perch.title(language)))
            column.colors[i] = Perch.color(language)
        }
        showPicks(navigator)
        inwards = if (rightEdge) -1f else 1f
        list = PerchList.MAIN
        beside = null
        reveal = 0f
        hopStarted = 0L
        lastFrame = 0L
        invalidate()
    }

    private fun column(menu: PerchMenu, layout: PerchLayout, list: PerchList, index: Int): Column {
        val box = layout.boxes.getValue(list)
        val place = RectF(
            (box.left - layout.window.left).toFloat(), (box.top - layout.window.top).toFloat(),
            (box.right - layout.window.left).toFloat(), (box.bottom - layout.window.top).toFloat(),
        )
        return Column(list, place, layout.rows.getValue(list), menu.size(list), index, menu.headDp(list)).also {
            it.clip.addRoundRect(place, px(CORNER_DP), px(CORNER_DP), Path.Direction.CW)
        }
    }

    /** A label a little too long is written smaller; one longer than that is cut. */
    private fun Column.label(row: Int, title: String) {
        textPaint.typeface = bold
        val room = (box.width() - px(TEXT_START_DP + BIRD_ROOM_DP)).coerceAtLeast(0f)
        val scale = (room / textPaint.measureText(title).coerceAtLeast(1f)).coerceIn(SMALLEST, 1f)
        labels[row] = TextUtils.ellipsize(title, textPaint, room / scale + 0.5f, TextUtils.TruncateAt.END).toString()
        scales[row] = scale
    }

    /** The main list says what is picked in the others. */
    private fun showPicks(navigator: PerchNavigator) {
        val main = columns.getValue(PerchList.MAIN)
        for ((i, row) in mainRows.withIndex()) {
            val value = navigator.value(row)
            main.captions[i] = context.getString(row.title).uppercase(resources.configuration.locales[0]).takeIf { value != null }
            main.label(i, value?.let(context::text) ?: context.getString(row.title))
            main.colors[i] = Perch.color(row, navigator.styleOn)
            main.open[i] = navigator.opens(row) != null
            main.muted[i] = row.opens != null && !main.open[i]
        }
    }

    /** Follows [navigator] after it moved: the highlight slides and the budgie hops. */
    fun follow(navigator: PerchNavigator) {
        val main = columns[PerchList.MAIN] ?: return
        hopFrom = list
        hopFromIndex = columns.getValue(list).index
        hopStarted = SystemClock.uptimeMillis()
        main.moveTo(navigator.row(PerchList.MAIN))
        showPicks(navigator)
        // Leaving keeps the row lit where it was while the list slides away.
        if (navigator.list != PerchList.MAIN) {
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
        hint = null
        invalidate()
    }

    // --- Drawing ---

    override fun onDraw(canvas: Canvas) {
        val main = columns[PerchList.MAIN] ?: return
        val second = beside?.let(columns::get)
        val now = SystemClock.uptimeMillis()
        val moving = advance(now)

        if (reveal > 0.01f && second != null) {
            // From behind the main list, outwards.
            val hidden = (1 - reveal) * px(50f) * -inwards
            val layer = canvas.saveLayerAlpha(null, (255 * (reveal * 1.3f).coerceAtMost(1f)).toInt())
            canvas.withTranslation(hidden, 0f) { drawColumn(this, second, dim = 0f) }
            canvas.restoreToCount(layer)
        }
        drawColumn(canvas, main, dim = reveal)
        drawChevron(canvas, main)
        val hopping = drawBird(canvas, now)
        if (moving || hopping) postInvalidateOnAnimation()
    }

    /** Moves everything towards its target; true while something is still on its way. */
    private fun advance(now: Long): Boolean {
        val animated = BudgieView.animationsOn(context)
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
        reveal = near(reveal, if (list != PerchList.MAIN) 1f else 0f)
        lastFrame = if (moving) now else 0L
        return moving
    }

    private fun Column.rowsTop() = box.top + px(headDp)
    private fun Column.rowTop(row: Float) = rowsTop() + (row - shownFirst) * rowPx(list)

    /** [dim] 0..1: how far the rows that aren't picked step back. */
    private fun drawColumn(canvas: Canvas, column: Column, dim: Float) {
        val box = column.box
        canvas.drawRoundRect(box, px(CORNER_DP), px(CORNER_DP), panelPaint)
        val title = if (column.list == PerchList.MAIN) hint else column.list.title?.let(context::getString)
        title?.let { drawSmall(canvas, it, TITLE_TEXT_DP, box, column.rowsTop() - px(8f), birdColor, 1 - 0.4f * dim) }
        canvas.withClip(column.clip) {
            // Rows scroll away under the title, not over it.
            clipRect(box.left, column.rowsTop(), box.right, box.bottom)
            val height = rowPx(column.list)
            val top = column.rowTop(column.shownIndex)
            rowPaint.color = column.colors[column.index]
            rowPaint.alpha = (255 * (1 - 0.45f * dim)).toInt()
            drawRoundRect(box.left + px(6f), top + px(2f), box.right - px(6f), top + height - px(2f), px(14f), px(14f), rowPaint)
            for (i in column.labels.indices) {
                val rowTop = column.rowTop(i.toFloat())
                if (rowTop > box.bottom || rowTop + height < box.top) continue
                if (i == column.marked) {
                    markPaint.alpha = (90 * (1 - 0.35f * dim)).toInt()
                    drawRoundRect(
                        box.left + px(6f), rowTop + px(2f), box.right - px(6f), rowTop + height - px(2f),
                        px(14f), px(14f), markPaint,
                    )
                }
                val lit = (1 - abs(i - column.shownIndex)).coerceIn(0f, 1f)
                val rest = 0.78f - 0.42f * dim
                val alpha = (rest + (1 - rest) * lit) * if (column.muted[i]) 0.5f else 1f
                val caption = column.captions[i]
                if (caption != null) {
                    drawSmall(this, caption, CAPTION_TEXT_DP * scale, box, rowTop + px(17f * scale), if (lit > 0.5f) textColor else birdColor, alpha)
                }
                textPaint.typeface = if (lit > 0.5f) bold else normal
                textPaint.color = textColor
                textPaint.alpha = (255 * alpha).toInt()
                val size = textPaint.textSize
                textPaint.textSize = size * column.scales[i]
                val middle = rowTop + height / 2 + if (caption != null) px(7.5f * scale) else 0f
                drawText(column.labels[i], box.left + px(TEXT_START_DP), middle - (textPaint.ascent() + textPaint.descent()) / 2, textPaint)
                textPaint.textSize = size
                // The lit row has the budgie there, and the larger arrow outside.
                val arrow = if (column.open[i]) (rest - 0.2f) * (1 - lit) else 0f
                if (arrow > 0f) drawArrow(this, box.right - px(16f), rowTop + height / 2, arrow)
            }
        }
        canvas.drawRoundRect(box, px(CORNER_DP), px(CORNER_DP), borderPaint)
    }

    /** A title or a caption: small spaced capitals that don't follow the system font size. */
    private fun drawSmall(canvas: Canvas, text: String, sizeDp: Float, box: RectF, baseline: Float, color: Int, alpha: Float) {
        val size = textPaint.textSize
        textPaint.typeface = bold
        textPaint.textSize = px(sizeDp)
        textPaint.letterSpacing = 0.1f
        textPaint.color = color
        textPaint.alpha = (255 * alpha).toInt()
        canvas.drawText(text, box.left + px(TEXT_START_DP), baseline, textPaint)
        textPaint.textSize = size
        textPaint.letterSpacing = 0f
    }

    /** The arrow beside the picked row that says there is more on that side. */
    private fun drawChevron(canvas: Canvas, main: Column) {
        val shown = (1 - reveal * 5).coerceIn(0f, 1f)
        if (shown <= 0f || !main.open[main.index]) return
        val x = (if (inwards < 0) main.box.left else main.box.right) + inwards * px(12f)
        val y = main.rowTop(main.shownIndex) + rowPx(PerchList.MAIN) / 2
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
        val hopping = progress in 0f..1f && BudgieView.animationsOn(context)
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
        (rowTop(row.toFloat()) + rowPx(list) / 2).coerceIn(rowsTop() + rowPx(list) / 2, box.bottom - rowPx(list) / 2)

    private companion object {
        const val TEXT_DP = 14f
        /** Widest a list asks to be at the default size; the layout may give it less. */
        const val MAX_WIDTH_DP = 170f
        /** Font weights of a row and of the lit row, before Android's Bold text adds to them. */
        const val MEDIUM = 500
        const val BOLD = 700
        const val TITLE_TEXT_DP = 11f
        const val CAPTION_TEXT_DP = 9.5f
        const val SMALLEST = 0.85f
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
