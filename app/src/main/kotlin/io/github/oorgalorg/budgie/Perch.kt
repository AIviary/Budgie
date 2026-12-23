package io.github.oorgalorg.budgie

import android.content.SharedPreferences
import io.github.oorgalorg.budgie.Prefs.cleanupMode
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * A cleanup style the Perch offers: a preset, Custom or a saved prompt. [text] is its whole prompt
 * in the tone in use; [settings] gives it in another, null for a style without tones.
 */
internal data class StyleOption(val title: String, val text: String, val selected: Boolean, val settings: CleanupSettings? = null) {
    /** The prompt in [tone], or in the tone in use for null. */
    fun prompt(tone: Tone?): String =
        if (tone == null || settings == null) text else CleanupComposer.compose(settings.copy(tone = tone))
}

/** One row of the Perch's first list. */
internal sealed interface PerchStyle {
    data class Cleanup(val option: StyleOption) : PerchStyle
    /** This dictation without AI cleanup. */
    data object AsSpoken : PerchStyle
    /** No style: the way to the languages. */
    data object Language : PerchStyle
    /** Drop the recording and open the main screen. */
    data object Settings : PerchStyle
}

/** One row of the languages. */
internal sealed interface PerchLanguage {
    data object Original : PerchLanguage
    data class Into(val code: String) : PerchLanguage
    /** Drop the recording and open the Translation screen. */
    data object Add : PerchLanguage
}

/** What the thumb let go on. Null [style]: the one the dictation started with; null [tone]: the one in use. */
internal data class PerchPick(
    val style: PerchStyle?, val language: PerchLanguage = PerchLanguage.Original, val tone: Tone? = null,
)

/** The Perch's lists: the styles, and one of the others beside them at a time. */
internal enum class PerchList(val title: String) { STYLES("STYLE"), TONES("TONE"), LANGUAGES("LANGUAGE") }

/** The Perch's rows; [start] is the style in use, where the budgie sits when it opens, and [tone] the tone in use. */
internal data class PerchMenu(val styles: List<PerchStyle>, val start: Int, val languages: List<PerchLanguage>, val tone: Tone) {
    /** The list that opens inwards from [style], or null. */
    fun beside(style: PerchStyle): PerchList? = when (style) {
        is PerchStyle.Cleanup -> PerchList.TONES.takeIf { style.option.settings != null }
        PerchStyle.Language -> PerchList.LANGUAGES
        PerchStyle.AsSpoken, PerchStyle.Settings -> null
    }

    fun size(list: PerchList): Int = when (list) {
        PerchList.STYLES -> styles.size
        PerchList.TONES -> Tone.entries.size
        PerchList.LANGUAGES -> languages.size
    }
}

/** Where the Perch goes, in screen pixels. The window holds every list and room for shadows and the hopping budgie. */
internal data class PerchLayout(val window: Box, val boxes: Map<PerchList, Box>, val rows: Map<PerchList, Int>)

/**
 * The menu of a hold: a list of styles beside the thumb and, further inwards, the tones or the languages
 * (docs/specs/11-perch.md). Pure rules; [PerchNavigator] follows the thumb and [PerchView] draws.
 */
internal object Perch {
    const val ROW_DP = 36f
    /** Above the title and below the last row. */
    const val PADDING_DP = 8f
    /** The list's title, above its rows. */
    const val TITLE_DP = 22f
    /** All of the presets, As spoken, Language and Settings. */
    const val MAX_ROWS = 7
    /** From the button's centre to the list: clear of the thumb. */
    const val OFFSET_DP = 60f
    const val GAP_DP = 6f
    const val EDGE_DP = 6f
    /** Around the lists, inside the window: shadows, the open animation and the budgie's hop. */
    const val MARGIN_DP = 20f
    /** The styles keep this much width when a wide second list needs room. */
    const val STYLE_MIN_DP = 108f

    /** How far the thumb slides for one row; less than a row's height, so a list is a short slide. */
    const val STEP_DP = 24f
    /** How far inwards opens the second list, and how far back closes it. */
    const val ENTER_DP = 30f
    const val EXIT_DP = 24f

    /** The thumb this near the top or bottom of the safe area scrolls on by itself. */
    const val AUTO_SCROLL_DP = 20f
    const val AUTO_SCROLL_START_MS = 250L
    const val AUTO_SCROLL_STEP_MS = 180L

    /** TalkBack's actions menu has no scrolling thumb: more styles than this would bury the languages. */
    const val MAX_ACTIONS = 16

    fun menu(options: List<StyleOption>, offered: List<String>, cleanupMode: String, tone: Tone): PerchMenu {
        val styles = options.map { PerchStyle.Cleanup(it) } + PerchStyle.AsSpoken + PerchStyle.Language + PerchStyle.Settings
        // In Never a hold records without cleanup, so that is where the budgie sits.
        val start = if (cleanupMode == Prefs.CLEANUP_NEVER) options.size
            else options.indexOfFirst { it.selected }.coerceAtLeast(0)
        val languages = listOf(PerchLanguage.Original) + offered.map { PerchLanguage.Into(it) } + PerchLanguage.Add
        return PerchMenu(styles, start, languages, tone)
    }

    fun title(style: PerchStyle): String = when (style) {
        is PerchStyle.Cleanup -> style.option.title
        PerchStyle.AsSpoken -> "As spoken"
        PerchStyle.Language -> "Language"
        PerchStyle.Settings -> "Settings"
    }

    fun title(language: PerchLanguage): String = when (language) {
        PerchLanguage.Original -> "Original"
        is PerchLanguage.Into -> Translation.languageName(language.code)
        PerchLanguage.Add -> "Add more"
    }

    /** A row of the styles once [language] was picked: the Language row shows it. */
    fun title(style: PerchStyle, language: PerchLanguage): String =
        if (style == PerchStyle.Language && language is PerchLanguage.Into) title(language) else title(style)

    /** What TalkBack reads for a row under the thumb. */
    fun description(style: PerchStyle, language: PerchLanguage): String =
        if (style == PerchStyle.Language && language is PerchLanguage.Into) "Language, ${title(language)}" else title(style)

    fun description(language: PerchLanguage): String = when (language) {
        PerchLanguage.Original -> "Original language"
        PerchLanguage.Add -> "Add languages"
        is PerchLanguage.Into -> title(language)
    }

    /** The row's color says what letting go there leads to. */
    fun color(style: PerchStyle): Int = when (style) {
        is PerchStyle.Cleanup, PerchStyle.Language -> SignalColors.CLEANUP
        PerchStyle.AsSpoken -> SignalColors.RECORDING
        PerchStyle.Settings -> SignalColors.RETRY
    }

    fun color(language: PerchLanguage): Int = if (language == PerchLanguage.Add) SignalColors.RETRY else SignalColors.CLEANUP

    /** What the label beside the button says about this dictation, or null when nothing was picked. */
    fun label(pick: PerchPick?, languageCode: String?): String? =
        listOfNotNull(pick?.style?.let(::title), pick?.tone?.label, languageCode?.let(Translation::languageName)).joinToString(" · ").ifEmpty { null }

    /** TalkBack's actions with the settings in [prefs]. Styles need a provider: without one they could do nothing. */
    fun actions(prefs: SharedPreferences): List<PerchPick> {
        val styles = if (prefs.postProcessingTarget().isConfigured) CleanupPrompts.options(prefs) else emptyList()
        return actions(styles, Translation.offered(prefs), prefs.cleanupMode(), CleanupPrompts.tone(prefs))
    }

    /** The choices of TalkBack's actions menu, where nothing can be slid over: one thing each. */
    fun actions(options: List<StyleOption>, offered: List<String>, cleanupMode: String, tone: Tone): List<PerchPick> = buildList {
        offered.forEach { add(PerchPick(style = null, PerchLanguage.Into(it))) }
        // In the other modes a tap already records without cleanup.
        if (cleanupMode == Prefs.CLEANUP_ALWAYS) add(PerchPick(PerchStyle.AsSpoken))
        // The style in use, in the other tones.
        options.firstOrNull { it.selected && it.settings != null }?.let { inUse ->
            (Tone.entries - tone).forEach { add(PerchPick(PerchStyle.Cleanup(inUse), tone = it)) }
        }
        // The style in use is what the hold itself does, except in Never.
        options.filter { !it.selected || cleanupMode == Prefs.CLEANUP_NEVER }.forEach { add(PerchPick(PerchStyle.Cleanup(it))) }
    }.take(MAX_ACTIONS)

    fun actionLabel(pick: PerchPick): String = when {
        pick.language is PerchLanguage.Into -> "Dictate and translate into ${title(pick.language)}"
        pick.tone == Tone.MINE -> "Dictate in my own tone"
        pick.tone != null -> "Dictate in a ${pick.tone.label.lowercase()} tone"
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
     * The lists on the inner side of the button, the row at [PerchMenu.start] level with it where
     * the safe area allows. Tones and languages share the place beside the styles. Without room for
     * both, the styles get narrower first; long names are cut.
     */
    fun layout(
        menu: PerchMenu, styleWidth: Float, besideWidth: Float,
        centreX: Int, centreY: Int, safe: Box, rightEdge: Boolean, density: Float,
    ): PerchLayout {
        fun px(dp: Float) = dp * density
        val room = (if (rightEdge) centreX - safe.left else safe.right - centreX) - px(OFFSET_DP + GAP_DP + EDGE_DP)
        val besideW = minOf(besideWidth, maxOf(room / 2, room - px(STYLE_MIN_DP)))
        val styleW = minOf(styleWidth, room - besideW)
        val fitting = ((safe.height - px(2 * (EDGE_DP + PADDING_DP) + TITLE_DP)) / px(ROW_DP)).toInt().coerceIn(1, MAX_ROWS)
        val rows = PerchList.entries.associateWith { minOf(fitting, menu.size(it)) }
        val styleRows = rows.getValue(PerchList.STYLES)

        fun height(rows: Int) = px(rows * ROW_DP + 2 * PADDING_DP + TITLE_DP)
        // By the tallest list, so none of them leaves the screen.
        val height = height(rows.values.max())
        val row = menu.start - scrolled(0, menu.start, styleRows, menu.styles.size)
        val highest = safe.top + px(EDGE_DP)
        val top = (centreY - px((row + 0.5f) * ROW_DP + PADDING_DP + TITLE_DP))
            .coerceIn(highest, maxOf(highest, safe.bottom - px(EDGE_DP) - height))

        fun box(near: Float, width: Float, rows: Int): Box {
            val left = if (rightEdge) centreX - near - width else centreX + near
            return Box(
                left.roundToInt(), top.roundToInt(), (left + width).roundToInt(),
                (top + height(rows)).roundToInt(),
            )
        }
        val boxes = rows.mapValues { (list, count) ->
            if (list == PerchList.STYLES) box(px(OFFSET_DP), styleW, count) else box(px(OFFSET_DP + GAP_DP) + styleW, besideW, count)
        }
        val margin = px(MARGIN_DP).roundToInt()
        val window = Box(
            boxes.values.minOf { it.left } - margin, boxes.values.minOf { it.top } - margin,
            boxes.values.maxOf { it.right } + margin, boxes.values.maxOf { it.bottom } + margin,
        )
        return PerchLayout(window, boxes, rows)
    }
}

/**
 * Follows the thumb through the lists. Only movement counts, never where the thumb is, so it
 * works anywhere on the screen. Offsets are from the press, in pixels: `inward` grows away from
 * the button's screen edge, `y` downwards.
 */
internal class PerchNavigator(
    private val menu: PerchMenu,
    private val stepPx: Float,
    private val enterPx: Float,
    private val exitPx: Float,
) {
    /** The list the thumb is in. */
    var list: PerchList = PerchList.STYLES
        private set
    private val rows = mutableMapOf(
        PerchList.STYLES to menu.start, PerchList.TONES to menu.tone.ordinal, PerchList.LANGUAGES to 0,
    )

    /** The row picked in [list]. */
    fun row(list: PerchList): Int = rows.getValue(list)
    val style: PerchStyle get() = menu.styles[row(PerchList.STYLES)]
    val tone: Tone get() = Tone.entries[row(PerchList.TONES)]
    /** Stays picked when its list closes, so a style and a tone can follow. */
    val language: PerchLanguage get() = menu.languages[row(PerchList.LANGUAGES)]

    /** Where the thumb counts as resting on the current row and list. */
    private var anchorInward = 0f
    private var anchorY = 0f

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
        // Sliding up or down is rarely straight: only a clear move inwards between two rows opens the other list.
        if (moved != 0) anchorInward = inward
        return moved != 0
    }

    /** One row by itself, while the thumb rests at the screen's top or bottom at [y]. */
    fun nudge(direction: Int, y: Float): Boolean {
        anchorY = y
        return step(direction) != 0
    }

    fun pick(): PerchPick {
        val tone = tone.takeIf { list == PerchList.TONES && it != menu.tone }
        // On the Language row the style stays; a tone needs its style named, also the one in use.
        val picked = style.takeIf { it != PerchStyle.Language && (row(PerchList.STYLES) != menu.start || tone != null) }
        return PerchPick(picked, language, tone)
    }

    private fun switchList(inward: Float, y: Float): Boolean {
        val to: PerchList
        if (list == PerchList.STYLES) {
            anchorInward = minOf(anchorInward, inward)
            if (inward - anchorInward < enterPx) return false
            to = menu.beside(style) ?: return false
            // Every style's tones open at the one in use.
            rows[PerchList.TONES] = menu.tone.ordinal
        } else {
            anchorInward = maxOf(anchorInward, inward)
            if (anchorInward - inward < exitPx) return false
            to = PerchList.STYLES
            // "Add more" is a way out, not a language to keep.
            if (language == PerchLanguage.Add) rows[PerchList.LANGUAGES] = 0
        }
        list = to
        anchorInward = inward
        anchorY = y
        return true
    }

    /** The rows actually moved, fewer at the end of the list. */
    private fun step(by: Int): Int {
        val from = row(list)
        val to = (from + by).coerceIn(0, menu.size(list) - 1)
        rows[list] = to
        return to - from
    }

    private companion object {
        const val TURN = 0.6f
    }
}
