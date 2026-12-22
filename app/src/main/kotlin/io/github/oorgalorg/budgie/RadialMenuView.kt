package io.github.oorgalorg.budgie

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.view.View
import androidx.appcompat.content.res.AppCompatResources

/**
 * Draws the arc's chips in its own untouchable window, sized to the chips ([RadialMenu.bounds]).
 * The layout and the chips are always given together ([setArc]); [dismiss] clears both. The
 * description is the highlighted chip's name, read through a polite live region.
 */
internal class RadialMenuView(context: Context) : View(context) {
    private val pxPerDp = resources.displayMetrics.density
    private val chipRadius = RadialMenu.CHIP_DP / 2 * pxPerDp

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).also {
        it.setShadowLayer(SHADOW_BLUR_DP * pxPerDp, 0f, SHADOW_DY_DP * pxPerDp, SHADOW_COLOR)
    }
    // A fixed size, in dp rather than sp: the chip doesn't grow with the font size either.
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).also {
        it.textAlign = Paint.Align.CENTER
        it.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        it.textSize = LABEL_DP * pxPerDp
    }
    /** From a label's centre down to its baseline. */
    private val labelDrop = -(labelPaint.ascent() + labelPaint.descent()) / 2
    private val skipIcon: Drawable? = AppCompatResources.getDrawable(context, R.drawable.ic_arc_skip_cleanup)?.mutate()
    /** The tint last given to [skipIcon] (null: none yet): setTint allocates, so it is set only when this changes. */
    private var skipTint: Int? = null

    // Set together by setArc, cleared together by dismiss.
    /** The chips shown now, in layout order; empty once dismissed. */
    var choices: List<ArcChoice> = emptyList()
        private set
    private var labels: Array<String> = emptyArray()
    private val chipX = FloatArray(RadialMenu.MAX_CHIPS)
    private val chipY = FloatArray(RadialMenu.MAX_CHIPS)
    private val litColors = IntArray(RadialMenu.MAX_CHIPS)
    private var chipColor = 0
    private var onChipColor = 0
    private var lit = -1

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
    }

    /** The highlighted chip, -1 for none. Redraws only when it changes. */
    var highlighted: Int
        get() = lit
        set(value) {
            val index = if (value in choices.indices) value else -1
            if (index == lit) return
            lit = index
            // The live region reads the chip under the thumb, for TalkBack's pass-through drag.
            contentDescription = choices.getOrNull(index)?.let(RadialMenu::chipDescription)
            invalidate()
        }

    /**
     * Shows [choices] at [layout]'s places around the button's centre at ([centreX], [centreY])
     * in this view's coordinates, the language chips highlighted per [cleanupThisDictation].
     */
    fun setArc(
        layout: ArcLayout,
        choices: List<ArcChoice>,
        centreX: Float,
        centreY: Float,
        cleanupThisDictation: Boolean,
        chipColor: Int,
        onChipColor: Int,
    ) {
        val count = minOf(choices.size, layout.angles.size, RadialMenu.MAX_CHIPS)
        this.choices = choices.take(count)
        labels = Array(count) { RadialMenu.chipLabel(choices[it]) }
        for (i in 0 until count) {
            chipX[i] = centreX + layout.chipX(i)
            chipY[i] = centreY + layout.chipY(i)
            litColors[i] = RadialMenu.highlightColor(choices[i], cleanupThisDictation)
        }
        this.chipColor = chipColor
        this.onChipColor = onChipColor
        lit = -1
        contentDescription = null
        invalidate()
    }

    /** A configuration change while the arc is open: new theme colors, same chips. */
    fun setChipColors(chipColor: Int, onChipColor: Int) {
        if (chipColor == this.chipColor && onChipColor == this.onChipColor) return
        this.chipColor = chipColor
        this.onChipColor = onChipColor
        invalidate()
    }

    fun dismiss() {
        choices = emptyList()
        labels = emptyArray()
        lit = -1
        contentDescription = null
        invalidate()
    }

    override fun onDraw(canvas: Canvas): Unit {
        for (i in labels.indices) {
            val big = i == lit
            val radius = if (big) chipRadius * RadialMenu.HIGHLIGHT_SCALE else chipRadius
            fillPaint.color = if (big) litColors[i] else chipColor
            canvas.drawCircle(chipX[i], chipY[i], radius, fillPaint)
            val glyph = if (big) SignalColors.ON_SIGNAL else onChipColor
            if (choices[i] == ArcChoice.SkipCleanup) {
                drawSkipIcon(canvas, chipX[i], chipY[i], radius, glyph)
            } else {
                labelPaint.color = glyph
                canvas.drawText(labels[i], chipX[i], chipY[i] + labelDrop, labelPaint)
            }
        }
    }

    private fun drawSkipIcon(canvas: Canvas, x: Float, y: Float, chip: Float, tint: Int) {
        val icon = skipIcon ?: return
        if (tint != skipTint) {
            icon.setTint(tint)
            skipTint = tint
        }
        val half = (chip * SKIP_ICON_SCALE / 2).toInt()
        icon.setBounds(x.toInt() - half, y.toInt() - half, x.toInt() + half, y.toInt() + half)
        icon.draw(canvas)
    }

    private companion object {
        const val LABEL_DP = 14f
        const val SHADOW_BLUR_DP = 3f
        const val SHADOW_DY_DP = 1f
        const val SHADOW_COLOR = 0x40000000
        /** The skip icon's side, against the chip's radius. */
        const val SKIP_ICON_SCALE = 1.15f
    }
}
