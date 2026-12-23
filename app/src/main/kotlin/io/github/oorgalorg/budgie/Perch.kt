package io.github.oorgalorg.budgie

import android.content.SharedPreferences
import io.github.oorgalorg.budgie.Prefs.cleanupMode
import kotlin.math.abs
import kotlin.math.roundToInt

/** A cleanup style the Perch offers: a preset, Custom or a saved prompt. [text] is its whole prompt. */
internal data class StyleOption(val title: String, val text: String, val selected: Boolean)

/** One row of the Perch's first list. */
internal sealed interface PerchStyle {
    data class Cleanup(val option: StyleOption) : PerchStyle
    /** This dictation without AI cleanup. */
    data object AsSpoken : PerchStyle
    /** Drop the recording and open the main screen. */
    data object Settings : PerchStyle
}

/** One row of the Perch's second list. */
internal sealed interface PerchLanguage {
    data object Original : PerchLanguage
    data class Into(val code: String) : PerchLanguage
    /** Drop the recording and open the Translation screen. */
    data object Add : PerchLanguage
}

/** What the thumb let go on. [style] null: the style the dictation started with. */
internal data class PerchPick(val style: PerchStyle?, val language: PerchLanguage = PerchLanguage.Original)

/** The Perch's rows; [start] is the style in use, where the budgie sits when it opens. */
internal data class PerchMenu(val styles: List<PerchStyle>, val start: Int, val languages: List<PerchLanguage>)

/** Where the Perch goes, in screen pixels. The window holds both lists and room for shadows and the hopping budgie. */
internal data class PerchLayout(val window: Box, val styles: Box, val languages: Box, val styleRows: Int, val languageRows: Int)

/**
 * The menu of a hold: a list of styles beside the thumb and, further inwards, one of languages
 * (docs/specs/11-perch.md). Pure rules; [PerchNavigator] follows the thumb and [PerchView] draws.
 */
internal object Perch {
    const val ROW_DP = 36f
    /** Above the first row and below the last. */
    const val PADDING_DP = 8f
    const val MAX_ROWS = 5
    /** From the button's centre to the list: clear of the thumb. */
    const val OFFSET_DP = 60f
    const val GAP_DP = 6f
    const val EDGE_DP = 6f
    /** Around the lists, inside the window: shadows, the open animation and the budgie's hop. */
    const val MARGIN_DP = 20f

    /** How far the thumb slides for one row; less than a row's height, so a list is a short slide. */
    const val STEP_DP = 24f
    /** How far inwards opens the languages, and how far back closes them. */
    const val ENTER_DP = 30f
    const val EXIT_DP = 24f

    /** The thumb this near the top or bottom of the safe area scrolls on by itself. */
    const val AUTO_SCROLL_DP = 20f
    const val AUTO_SCROLL_START_MS = 250L
    const val AUTO_SCROLL_STEP_MS = 180L

    /** TalkBack's actions menu has no scrolling thumb: more styles than this would bury the languages. */
    const val MAX_ACTIONS = 16

    fun menu(options: List<StyleOption>, offered: List<String>, cleanupMode: String): PerchMenu {
        val styles = options.map { PerchStyle.Cleanup(it) } + PerchStyle.AsSpoken + PerchStyle.Settings
        // In Never a hold records without cleanup, so that is where the budgie sits.
        val start = if (cleanupMode == Prefs.CLEANUP_NEVER) options.size
            else options.indexOfFirst { it.selected }.coerceAtLeast(0)
        val languages = listOf(PerchLanguage.Original) + offered.map { PerchLanguage.Into(it) } + PerchLanguage.Add
        return PerchMenu(styles, start, languages)
    }

    fun title(style: PerchStyle): String = when (style) {
        is PerchStyle.Cleanup -> style.option.title
        PerchStyle.AsSpoken -> "As spoken"
        PerchStyle.Settings -> "Settings"
    }

    fun title(language: PerchLanguage): String = when (language) {
        PerchLanguage.Original -> "Original"
        is PerchLanguage.Into -> Translation.languageName(language.code)
        PerchLanguage.Add -> "Add more"
    }

    /** What TalkBack reads for a row under the thumb. */
    fun description(language: PerchLanguage): String = when (language) {
        PerchLanguage.Original -> "Original language"
        PerchLanguage.Add -> "Add languages"
        is PerchLanguage.Into -> title(language)
    }

    /** The row's color says what letting go there leads to. */
    fun color(style: PerchStyle): Int = when (style) {
        is PerchStyle.Cleanup -> SignalColors.CLEANUP
        PerchStyle.AsSpoken -> SignalColors.RECORDING
        PerchStyle.Settings -> SignalColors.RETRY
    }

    fun color(language: PerchLanguage, style: PerchStyle): Int =
        if (language == PerchLanguage.Add) SignalColors.RETRY else color(style)

    /** What the label beside the button says about this dictation, or null when nothing was picked. */
    fun label(styleTitle: String?, languageCode: String?): String? =
        listOfNotNull(styleTitle, languageCode?.let(Translation::languageName)).joinToString(" · ").ifEmpty { null }

    /** TalkBack's actions with the settings in [prefs]. Styles need a provider: without one they could do nothing. */
    fun actions(prefs: SharedPreferences): List<PerchPick> {
        val styles = if (prefs.postProcessingTarget().isConfigured) CleanupPrompts.options(prefs) else emptyList()
        return actions(styles, Translation.offered(prefs), prefs.cleanupMode())
    }

    /** The choices of TalkBack's actions menu, where nothing can be slid over: one thing each. */
    fun actions(options: List<StyleOption>, offered: List<String>, cleanupMode: String): List<PerchPick> = buildList {
        offered.forEach { add(PerchPick(style = null, PerchLanguage.Into(it))) }
        // In the other modes a tap already records without cleanup.
        if (cleanupMode == Prefs.CLEANUP_ALWAYS) add(PerchPick(PerchStyle.AsSpoken))
        // The style in use is what the hold itself does, except in Never.
        options.filter { !it.selected || cleanupMode == Prefs.CLEANUP_NEVER }.forEach { add(PerchPick(PerchStyle.Cleanup(it))) }
    }.take(MAX_ACTIONS)

    fun actionLabel(pick: PerchPick): String = when {
        pick.language is PerchLanguage.Into -> "Dictate and translate into ${title(pick.language)}"
        pick.style == PerchStyle.AsSpoken -> "Dictate without AI cleanup"
        pick.style is PerchStyle.Cleanup -> "Dictate as ${title(pick.style)}"
        else -> throw IllegalArgumentException("$pick is not a TalkBack action")
    }

    /** The first row shown, moved from [first] only as far as [index] needs, with one row beyond it in view. */
    fun scrolled(first: Int, index: Int, rows: Int, count: Int): Int {
        val margin = if (rows >= 3) 1 else 0
        return first.coerceIn(index - rows + 1 + margin, index - margin).coerceIn(0, (count - rows).coerceAtLeast(0))
    }

    /**
     * Both lists on the inner side of the button, the row at [PerchMenu.start] level with it where
     * the safe area allows. Without room for both, the styles get narrower first; long names are cut.
     */
    fun layout(
        menu: PerchMenu, styleWidth: Float, languageWidth: Float,
        centreX: Int, centreY: Int, safe: Box, rightEdge: Boolean, density: Float,
    ): PerchLayout {
        fun px(dp: Float) = dp * density
        val room = (if (rightEdge) centreX - safe.left else safe.right - centreX) - px(OFFSET_DP + GAP_DP + EDGE_DP)
        // Up to half goes to the languages first: they are short, and cut they can't be told apart.
        val languageW = minOf(languageWidth, room / 2)
        val styleW = minOf(styleWidth, room - languageW)
        val fitting = ((safe.height - px(2 * (EDGE_DP + PADDING_DP))) / px(ROW_DP)).toInt().coerceIn(1, MAX_ROWS)
        val styleRows = minOf(fitting, menu.styles.size)
        val languageRows = minOf(fitting, menu.languages.size)

        val height = px(styleRows * ROW_DP + 2 * PADDING_DP)
        val row = menu.start - scrolled(0, menu.start, styleRows, menu.styles.size)
        val highest = safe.top + px(EDGE_DP)
        val top = (centreY - px((row + 0.5f) * ROW_DP + PADDING_DP))
            .coerceIn(highest, maxOf(highest, safe.bottom - px(EDGE_DP) - height))

        fun box(near: Float, width: Float, rows: Int): Box {
            val left = if (rightEdge) centreX - near - width else centreX + near
            return Box(
                left.roundToInt(), top.roundToInt(), (left + width).roundToInt(),
                (top + px(rows * ROW_DP + 2 * PADDING_DP)).roundToInt(),
            )
        }
        val styles = box(px(OFFSET_DP), styleW, styleRows)
        val languages = box(px(OFFSET_DP + GAP_DP) + styleW, languageW, languageRows)
        val margin = px(MARGIN_DP).roundToInt()
        val window = Box(
            minOf(styles.left, languages.left) - margin, styles.top - margin,
            maxOf(styles.right, languages.right) + margin, maxOf(styles.bottom, languages.bottom) + margin,
        )
        return PerchLayout(window, styles, languages, styleRows, languageRows)
    }
}

/**
 * Follows the thumb through the two lists. Only movement counts, never where the thumb is, so it
 * works anywhere on the screen. Offsets are from the press, in pixels: `inward` grows away from
 * the button's screen edge, `y` downwards.
 */
internal class PerchNavigator(
    private val menu: PerchMenu,
    private val stepPx: Float,
    private val enterPx: Float,
    private val exitPx: Float,
) {
    var style: Int = menu.start
        private set
    /** 0, the original language, unless [inLanguages]. */
    var language: Int = 0
        private set
    var inLanguages: Boolean = false
        private set

    /** Where the thumb counts as resting on the current row and list. */
    private var anchorInward = 0f
    private var anchorY = 0f

    /** Settings leaves the dictation, so it has no languages. */
    val opensLanguages: Boolean get() = menu.styles[style] != PerchStyle.Settings

    /** True when the row or the list changed. */
    fun move(inward: Float, y: Float): Boolean {
        if (switchList(inward, y)) return true
        // A little past half a step, so a thumb between two rows doesn't flicker.
        val steps = (y - anchorY) / stepPx
        if (abs(steps) < TURN) return false
        val by = steps.roundToInt()
        val moved = step(by)
        // At the end of a list the thumb may slide on; coming back counts from where it turned.
        anchorY = if (moved == by) anchorY + by * stepPx else y
        // Sliding up or down is rarely straight: only a clear move inwards between two rows opens the languages.
        if (moved != 0) anchorInward = inward
        return moved != 0
    }

    /** One row by itself, while the thumb rests at the screen's top or bottom at [y]. */
    fun nudge(direction: Int, y: Float): Boolean {
        anchorY = y
        return step(direction) != 0
    }

    fun pick(): PerchPick = PerchPick(
        style = menu.styles[style].takeIf { style != menu.start },
        language = menu.languages[language],
    )

    private fun switchList(inward: Float, y: Float): Boolean {
        val switch = if (inLanguages) {
            anchorInward = maxOf(anchorInward, inward)
            anchorInward - inward >= exitPx
        } else {
            anchorInward = minOf(anchorInward, inward)
            inward - anchorInward >= enterPx && opensLanguages
        }
        if (!switch) return false
        inLanguages = !inLanguages
        language = 0
        anchorInward = inward
        anchorY = y
        return true
    }

    /** The rows actually moved, fewer at the end of the list. */
    private fun step(by: Int): Int {
        val from = if (inLanguages) language else style
        val to = (from + by).coerceIn(0, (if (inLanguages) menu.languages else menu.styles).lastIndex)
        if (inLanguages) language = to else style = to
        return to - from
    }

    private companion object {
        const val TURN = 0.6f
    }
}
