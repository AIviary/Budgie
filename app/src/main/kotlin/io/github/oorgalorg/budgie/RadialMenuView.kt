package io.github.oorgalorg.budgie

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.view.View
import androidx.core.content.ContextCompat

/**
 * The choices that appear around the held button (target languages, a skip-cleanup chip when
 * cleanup is Always, "+" and the settings gear), drawn as chips on an arc. It only draws; the
 * button's touch handler picks the chip under the thumb with [RadialMenu.hit] and sets [highlighted].
 */
class RadialMenuView(context: Context) : View(context) {
    private val density = resources.displayMetrics.density

    var labels: List<String> = emptyList()
        set(value) { field = value; invalidate() }
    var descriptions: List<String> = emptyList()
        set(value) {
            field = value
            updateAccessibilityText()
        }
    /** Index of the skip-cleanup chip, or -1 when that chip is not on the arc. */
    var skipCleanupIndex = -1
        set(value) { field = value; invalidate() }
    var angles: List<Double> = emptyList()
        set(value) { field = value; invalidate() }
    var highlighted = -1
        set(value) {
            if (field != value) {
                field = value
                invalidate()
                updateAccessibilityText()
            }
        }
    var highlightColor = WhisperAccessibilityService.COLOR_RECORDING_CLEANUP
    /** The other chips: the theme's secondary container (wallpaper colors), set by the service. */
    var chipColor = 0xEE1C1C1E.toInt()
    var onChipColor = 0xFFFFFFFF.toInt()

    /** Distance of the chip centers from the button's center. */
    val radius: Float
        get() = RadialMenu.radiusDp(maxOf(labels.size, angles.size)) * density
    private val chipRadius = CHIP_DP * density
    private val skipIcon: Drawable? =
        ContextCompat.getDrawable(context, R.drawable.ic_arc_skip_cleanup)?.mutate()

    private val chipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        setShadowLayer(3 * density, 0f, density, 0x40000000)
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
        textSize = 14 * density
    }

    init {
        // The window is not touchable. TalkBack still needs a name for the icon chip.
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val baseline = (textPaint.descent() + textPaint.ascent()) / 2
        labels.forEachIndexed { i, label ->
            val angle = angles.getOrNull(i) ?: return@forEachIndexed
            val (dx, dy) = RadialMenu.position(angle, radius)
            val selected = i == highlighted
            chipPaint.color = if (selected) highlightColor else chipColor
            val glyph = if (selected) 0xFFFFFFFF.toInt() else onChipColor
            textPaint.color = glyph
            val r = if (selected) chipRadius * 1.2f else chipRadius
            canvas.drawCircle(cx + dx, cy + dy, r, chipPaint)
            if (i == skipCleanupIndex) {
                drawSkipIcon(canvas, cx + dx, cy + dy, r, glyph)
            } else {
                canvas.drawText(label, cx + dx, cy + dy - baseline, textPaint)
            }
        }
    }

    private fun drawSkipIcon(canvas: Canvas, x: Float, y: Float, chipR: Float, color: Int) {
        val icon = skipIcon ?: return
        val size = (chipR * 1.15f).toInt().coerceAtLeast(1)
        val left = (x - size / 2f).toInt()
        val top = (y - size / 2f).toInt()
        icon.setTint(color)
        icon.setBounds(left, top, left + size, top + size)
        icon.draw(canvas)
    }

    private fun updateAccessibilityText() {
        contentDescription = descriptions.getOrNull(highlighted)
    }

    companion object {
        const val CHIP_DP = 20
        /** Window size: the largest arc plus the enlarged highlighted chip. */
        val SIZE_DP = RadialMenu.sizeDp()
    }
}
