package io.github.oorgalorg.budgie

import android.content.SharedPreferences
import androidx.annotation.StringRes
import io.github.oorgalorg.budgie.Prefs.cleanupMode
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * A cleanup style the Perch offers: a preset, a style of the user's own or a saved prompt. [text] is its whole prompt
 * in the tone in use; [settings] gives it in another, null for a style without tones. [id] is a
 * [CleanupStyle.id] or that of the [SavedCleanupPrompt]: what the hot bar remembers.
 */
internal data class StyleOption(
    val id: String, val title: UiText, val text: String, val selected: Boolean, val settings: CleanupSettings? = null,
) {
    /** The prompt in [tone], or in the tone in use for null. */
    fun prompt(tone: Tone?): String =
        if (tone == null || settings == null) text else CleanupComposer.compose(settings.copy(tone = tone))
}

/** What a pick does about cleanup. */
internal sealed interface PerchStyle {
    data class Cleanup(val option: StyleOption) : PerchStyle
    /** This dictation without AI cleanup. */
    data object AsSpoken : PerchStyle
    /** Open the main screen. Recording does not start. */
    data object Settings : PerchStyle
}

/** One row of the languages. */
internal sealed interface PerchLanguage {
    data object Original : PerchLanguage
    data class Into(val code: String) : PerchLanguage
    /** Open the Translation screen. Recording does not start. */
    data object Add : PerchLanguage
}

/** What the thumb let go on. Null: what the dictation started with, for a [tone] also the one in use. */
internal data class PerchPick(val style: PerchStyle?, val language: PerchLanguage? = null, val tone: Tone? = null)

/** The Perch's lists: the main one beside the thumb, and one of the others beside it at a time. */
internal enum class PerchList(@StringRes val title: Int?, val rowDp: Float) {
    /** Its rows have two lines: what they set, and to what. */
    MAIN(null, 46f), STYLES(R.string.style_heading, 36f), TONES(R.string.tone_heading, 36f), LANGUAGES(R.string.language_heading, 36f);

    /** Above the first row: padding and the title. */
    val headDp: Float get() = Perch.PADDING_DP + if (title != null) Perch.TITLE_DP else 0f
}

/** The rows of the main list, and the list that opens inwards from each. */
internal enum class PerchRow(@StringRes val title: Int, val opens: PerchList?) {
    STYLE(R.string.style, PerchList.STYLES),
    TONE(R.string.tone, PerchList.TONES),
    LANGUAGE(R.string.language, PerchList.LANGUAGES),
    /** This dictation without AI cleanup. */
    AS_SPOKEN(R.string.as_spoken, null),
    /** Open the main screen. Recording does not start. */
    SETTINGS(R.string.settings, null),
}

/**
 * What the Perch offers; [style], [tone] and [language] (a row) are the ones in use. With [never] a hold records
 * without cleanup, so no style is on until one is picked.
 */
internal data class PerchMenu(
    val styles: List<StyleOption>, val style: Int, val languages: List<PerchLanguage>, val tone: Tone, val never: Boolean,
    val language: Int = 0,
    /** The main list's rows. The recording menu leaves Settings out. */
    val rows: List<PerchRow> = PerchRow.entries,
    /** A short line over the main list, or null. The recording menu uses it. */
    @StringRes val hint: Int? = null,
) {
    /** Where the budgie sits when the Perch opens: letting go there changes nothing. */
    val start: PerchRow get() = if (never) PerchRow.AS_SPOKEN else PerchRow.STYLE

    fun size(list: PerchList): Int = when (list) {
        PerchList.MAIN -> rows.size
        PerchList.STYLES -> styles.size
        PerchList.TONES -> Tone.entries.size
        PerchList.LANGUAGES -> languages.size
    }

    /** Above the first row of [list]: padding, a title, and the recording hint on the main list. */
    fun headDp(list: PerchList): Float =
        list.headDp + if (list == PerchList.MAIN && hint != null) Perch.TITLE_DP else 0f
}

/**
 * Where the Perch goes, in screen pixels. The window holds every list and room for shadows and the hopping budgie.
 * [scale] is the rows' text size ([Perch.textScale]).
 */
internal data class PerchLayout(val window: Box, val boxes: Map<PerchList, Box>, val rows: Map<PerchList, Int>, val scale: Float = 1f)

/**
 * The menu of a hold: Style, Tone and Language beside the thumb and, further inwards, the choices of one of them
 * (docs/specs/11-perch.md). Pure rules; [PerchNavigator] follows the thumb and [PerchView] draws.
 */
internal object Perch {
    /** Above the title and below the last row. */
    const val PADDING_DP = 8f
    /** The list's title, above its rows. */
    const val TITLE_DP = 22f
    const val MAX_ROWS = 7
    /** From the button's centre to the list: clear of the thumb. */
    const val OFFSET_DP = 60f
    const val GAP_DP = 6f
    const val EDGE_DP = 6f
    /** Around the lists, inside the window: shadows, the open animation and the budgie's hop. */
    const val MARGIN_DP = 20f
    /** The main list keeps this much width when a wide second list needs room. */
    const val MAIN_MIN_DP = 120f

    /** Default slide for one row: longer than a 24 dp hop, so a list is not a flick. */
    const val STEP_DP = 40f
    /** Offered slide distances. An unknown stored value reads as [STEP_DP]. */
    val STEP_CHOICES: List<Int> = listOf(32, 40, 56)

    /** [stored] if it is one of [STEP_CHOICES], else the default. */
    fun stepDp(stored: Int): Int = stored.takeIf { it in STEP_CHOICES } ?: STEP_DP.toInt()

    /** Default text size of the rows, in percent. */
    const val TEXT_PERCENT = 100
    /** Offered text sizes: Android's own font size steps up to 150%. An unknown stored value reads as [TEXT_PERCENT]. */
    val TEXT_CHOICES: List<Int> = listOf(100, 115, 130, 150)

    /** The factor for the rows' text and height: [stored] percent if it is one of [TEXT_CHOICES], else 1. */
    fun textScale(stored: Int): Float = (stored.takeIf { it in TEXT_CHOICES } ?: TEXT_PERCENT) / 100f

    /**
     * The row a submenu marks as the choice already in use. The main list shows that as a subline.
     * −1: nothing to mark.
     */
    fun markedRow(menu: PerchMenu, list: PerchList): Int = when (list) {
        PerchList.MAIN -> -1
        PerchList.STYLES -> menu.style
        PerchList.TONES -> menu.tone.ordinal
        PerchList.LANGUAGES -> menu.language
    }
    /** How far inwards opens the second list, and how far back closes it. */
    const val ENTER_DP = 30f
    const val EXIT_DP = 24f

    /** The thumb this near the top or bottom of the safe area scrolls on by itself. */
    const val AUTO_SCROLL_DP = 20f
    const val AUTO_SCROLL_START_MS = 250L
    const val AUTO_SCROLL_STEP_MS = 180L

    /** TalkBack's actions menu has no scrolling thumb: more styles than this would bury the languages. */
    const val MAX_ACTIONS = 16

    /**
     * After a hold, recording starts on a real release unless the pick opens Settings or Add more.
     * A cancel ([pick] null) starts nothing.
     */
    fun startsHoldRecording(pick: PerchPick?): Boolean =
        pick != null && pick.style != PerchStyle.Settings && pick.language != PerchLanguage.Add

    /** The recording menu's line: a pick there lasts for this dictation only. */
    val RECORDING_HINT: Int = R.string.for_this_dictation_only

    /** The menu for [app] with the settings in [prefs]. */
    fun menu(prefs: SharedPreferences, app: String?): PerchMenu {
        val inUse = HotBar.inUse(prefs, app)
        val options = CleanupPrompts.options(prefs, inUse.style, inUse.tone)
        return menu(options, Translation.offered(prefs), prefs.cleanupMode(), inUse.tone, inUse.language)
    }

    /**
     * The recording menu for this dictation. It uses the same builder as the idle menu, then
     * leaves out Settings and Add more. [cleanup] false: Style says Off, as in Never.
     */
    fun recordingMenu(
        prefs: SharedPreferences, app: String?, pick: PerchPick?, cleanup: Boolean, language: String?,
    ): PerchMenu {
        val inUse = HotBar.inUse(prefs, app)
        val style = (pick?.style as? PerchStyle.Cleanup)?.option?.id ?: inUse.style
        val tone = pick?.tone ?: inUse.tone
        val options = CleanupPrompts.options(prefs, style, tone)
        val mode = if (cleanup) Prefs.CLEANUP_HOLD else Prefs.CLEANUP_NEVER
        return menu(options, Translation.offered(prefs), mode, tone, language, recording = true)
    }

    /** [language]: the code in use, or null for the text as spoken. [recording]: omit Settings and Add more. */
    fun menu(
        options: List<StyleOption>, offered: List<String>, cleanupMode: String, tone: Tone, language: String? = null,
        recording: Boolean = false,
    ): PerchMenu {
        val style = options.indexOfFirst { it.selected }.coerceAtLeast(0)
        val languages = buildList {
            add(PerchLanguage.Original)
            offered.forEach { add(PerchLanguage.Into(it)) }
            if (!recording) add(PerchLanguage.Add)
        }
        val inUse = languages.indexOfFirst { it is PerchLanguage.Into && it.code == language }.coerceAtLeast(0)
        val rows = if (recording) PerchRow.entries.filter { it != PerchRow.SETTINGS } else PerchRow.entries
        return PerchMenu(
            options, style, languages, tone, never = cleanupMode == Prefs.CLEANUP_NEVER, language = inUse,
            rows = rows, hint = RECORDING_HINT.takeIf { recording },
        )
    }

    fun title(style: PerchStyle): UiText = when (style) {
        is PerchStyle.Cleanup -> style.option.title
        PerchStyle.AsSpoken -> UiText(R.string.as_spoken)
        PerchStyle.Settings -> UiText(R.string.settings)
    }

    fun title(language: PerchLanguage): UiText = when (language) {
        PerchLanguage.Original -> UiText(R.string.original)
        is PerchLanguage.Into -> UiText.Language(language.code)
        PerchLanguage.Add -> UiText(R.string.add_more)
    }

    /** What TalkBack reads for a row under the thumb. */
    fun description(language: PerchLanguage): UiText = when (language) {
        PerchLanguage.Original -> UiText(R.string.original_language)
        PerchLanguage.Add -> UiText(R.string.add_languages)
        is PerchLanguage.Into -> title(language)
    }

    /** The row's color says what letting go there leads to; [styleOn] false: a dictation without cleanup. */
    fun color(row: PerchRow, styleOn: Boolean): Int = when (row) {
        PerchRow.STYLE, PerchRow.TONE, PerchRow.LANGUAGE -> if (styleOn) SignalColors.CLEANUP else SignalColors.RECORDING
        PerchRow.AS_SPOKEN -> SignalColors.RECORDING
        PerchRow.SETTINGS -> SignalColors.RETRY
    }

    fun color(language: PerchLanguage): Int = if (language == PerchLanguage.Add) SignalColors.RETRY else SignalColors.CLEANUP

    /** What the label beside the button says about this dictation, or null when it follows the settings. */
    fun label(pick: PerchPick?, languageCode: String?): UiText? =
        listOfNotNull(pick?.style?.let(::title), pick?.tone?.let { UiText(it.label) }, languageCode?.let(UiText::Language)).ifEmpty { null }?.joined(" · ")

    /** TalkBack's actions in [app] with the settings in [prefs]. Styles need a provider: without one they could do nothing. */
    fun actions(prefs: SharedPreferences, app: String?): List<PerchPick> {
        val inUse = HotBar.inUse(prefs, app)
        val styles = if (prefs.postProcessingTarget().isConfigured) CleanupPrompts.options(prefs, inUse.style, inUse.tone) else emptyList()
        return actions(styles, Translation.offered(prefs), prefs.cleanupMode(), inUse.tone, inUse.language)
    }

    /** The choices of TalkBack's actions menu, where nothing can be slid over: one thing each. */
    fun actions(
        options: List<StyleOption>, offered: List<String>, cleanupMode: String, tone: Tone, language: String? = null,
    ): List<PerchPick> = buildList {
        // The language in use is what the hold itself does; then the way out of it is a choice.
        if (language != null) add(PerchPick(style = null, PerchLanguage.Original))
        offered.filter { it != language }.forEach { add(PerchPick(style = null, PerchLanguage.Into(it))) }
        // In the other modes a tap already records without cleanup.
        if (cleanupMode == Prefs.CLEANUP_ALWAYS) add(PerchPick(PerchStyle.AsSpoken))
        // The style in use, in the other tones.
        options.firstOrNull { it.selected && it.settings != null }?.let { inUse ->
            (Tone.entries - tone).forEach { add(PerchPick(PerchStyle.Cleanup(inUse), tone = it)) }
        }
        // The style in use is what the hold itself does, except in Never.
        options.filter { !it.selected || cleanupMode == Prefs.CLEANUP_NEVER }.forEach { add(PerchPick(PerchStyle.Cleanup(it))) }
    }.take(MAX_ACTIONS)

    /**
     * TalkBack's actions for the recording menu. Same choices as the idle actions, built from
     * this dictation: As spoken if cleanup is on, every style if it is off.
     */
    fun recordingActions(
        options: List<StyleOption>, offered: List<String>, cleanup: Boolean, tone: Tone, language: String? = null,
    ): List<PerchPick> = actions(
        options, offered, if (cleanup) Prefs.CLEANUP_ALWAYS else Prefs.CLEANUP_NEVER, tone, language,
    )

    /** TalkBack's recording actions for [app] and this dictation. */
    fun recordingActions(
        prefs: SharedPreferences, app: String?, pick: PerchPick?, cleanup: Boolean, language: String?,
    ): List<PerchPick> {
        val inUse = HotBar.inUse(prefs, app)
        val style = (pick?.style as? PerchStyle.Cleanup)?.option?.id ?: inUse.style
        val toneNow = pick?.tone ?: inUse.tone
        val styles = if (prefs.postProcessingTarget().isConfigured) CleanupPrompts.options(prefs, style, toneNow) else emptyList()
        return recordingActions(styles, Translation.offered(prefs), cleanup, toneNow, language)
    }

    fun actionLabel(pick: PerchPick): UiText = when {
        pick.language is PerchLanguage.Into -> UiText(R.string.dictate_and_translate_into, title(pick.language))
        pick.language == PerchLanguage.Original -> UiText(R.string.dictate_without_translation)
        pick.tone == Tone.MINE -> UiText(R.string.dictate_in_my_own_tone)
        pick.tone != null -> UiText(R.string.dictate_tone, UiText(pick.tone.label))
        pick.style == PerchStyle.AsSpoken -> UiText(R.string.dictate_without_ai_cleanup)
        pick.style is PerchStyle.Cleanup -> UiText(R.string.dictate_style, title(pick.style))
        else -> throw IllegalArgumentException("$pick is not a TalkBack action")
    }

    /** The first row shown, moved from [first] only as far as [index] needs, with one row beyond it in view. */
    fun scrolled(first: Int, index: Int, rows: Int, count: Int): Int {
        val margin = if (rows >= 3) 1 else 0
        return first.coerceIn(index - rows + 1 + margin, index - margin).coerceIn(0, (count - rows).coerceAtLeast(0))
    }

    /**
     * The lists on the inner side of the button, the row at [PerchMenu.start] level with it where
     * the safe area allows. The other lists share the place beside the main one. Without room for
     * both, the main one gets narrower first; long names are cut. [scale] ([textScale]) makes
     * the rows taller; fewer of them then show, and the rest scroll.
     */
    fun layout(
        menu: PerchMenu, mainWidth: Float, besideWidth: Float,
        centreX: Int, centreY: Int, safe: Box, rightEdge: Boolean, density: Float, scale: Float = 1f,
    ): PerchLayout {
        fun px(dp: Float) = dp * density
        fun rowDp(list: PerchList) = list.rowDp * scale
        val room = (if (rightEdge) centreX - safe.left else safe.right - centreX) - px(OFFSET_DP + GAP_DP + EDGE_DP)
        val besideW = minOf(besideWidth, maxOf(room / 2, room - px(MAIN_MIN_DP)))
        val mainW = minOf(mainWidth, room - besideW)
        val rows = PerchList.entries.associateWith {
            val fitting = ((safe.height - px(2 * EDGE_DP + menu.headDp(it) + PADDING_DP)) / px(rowDp(it))).toInt().coerceIn(1, MAX_ROWS)
            minOf(fitting, menu.size(it))
        }

        fun height(list: PerchList) = px(rows.getValue(list) * rowDp(list) + menu.headDp(list) + PADDING_DP)
        // By the tallest list, so none of them leaves the screen.
        val height = PerchList.entries.maxOf(::height)
        val start = menu.rows.indexOf(menu.start).coerceAtLeast(0)
        val row = start - scrolled(0, start, rows.getValue(PerchList.MAIN), menu.size(PerchList.MAIN))
        val highest = safe.top + px(EDGE_DP)
        val top = (centreY - px((row + 0.5f) * rowDp(PerchList.MAIN) + menu.headDp(PerchList.MAIN)))
            .coerceIn(highest, maxOf(highest, safe.bottom - px(EDGE_DP) - height))

        fun box(list: PerchList, near: Float, width: Float): Box {
            val left = if (rightEdge) centreX - near - width else centreX + near
            return Box(
                left.roundToInt(), top.roundToInt(), (left + width).roundToInt(),
                (top + height(list)).roundToInt(),
            )
        }
        val boxes = PerchList.entries.associateWith {
            if (it == PerchList.MAIN) box(it, px(OFFSET_DP), mainW) else box(it, px(OFFSET_DP + GAP_DP) + mainW, besideW)
        }
        val margin = px(MARGIN_DP).roundToInt()
        val window = Box(
            boxes.values.minOf { it.left } - margin, boxes.values.minOf { it.top } - margin,
            boxes.values.maxOf { it.right } + margin, boxes.values.maxOf { it.bottom } + margin,
        )
        return PerchLayout(window, boxes, rows, scale)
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
    var list: PerchList = PerchList.MAIN
        private set
    private val rows = mutableMapOf(
        PerchList.MAIN to menu.rows.indexOf(menu.start).coerceAtLeast(0), PerchList.STYLES to menu.style,
        PerchList.TONES to menu.tone.ordinal, PerchList.LANGUAGES to menu.language,
    )

    /** The row picked in [list]. It stays picked when the list closes, so the others can follow. */
    fun row(list: PerchList): Int = rows.getValue(list)
    val mainRow: PerchRow get() = menu.rows[row(PerchList.MAIN)]
    val style: StyleOption get() = menu.styles[row(PerchList.STYLES)]
    val tone: Tone get() = Tone.entries[row(PerchList.TONES)]
    val language: PerchLanguage get() = menu.languages[row(PerchList.LANGUAGES)]

    /** False in Never until the thumb was in the styles. */
    var styleOn: Boolean = !menu.never
        private set
    private val takesTone get() = styleOn && style.settings != null

    /** The list that opens inwards from [row] now, or null: Quick fix and saved prompts have no tone. */
    fun opens(row: PerchRow): PerchList? = row.opens.takeIf { row != PerchRow.TONE || takesTone }

    /** What [row] of the main list is set to, or null for a row that sets nothing. */
    fun value(row: PerchRow): UiText? = when (row) {
        PerchRow.STYLE -> if (styleOn) style.title else UiText(R.string.off)
        PerchRow.TONE -> if (takesTone) UiText(tone.label) else UiText(R.string.none)
        PerchRow.LANGUAGE -> Perch.title(language)
        PerchRow.AS_SPOKEN, PerchRow.SETTINGS -> null
    }

    /** What TalkBack reads for the row under the thumb. */
    fun description(): UiText = when (list) {
        PerchList.MAIN -> listOfNotNull(UiText(mainRow.title), value(mainRow)).joined(", ")
        PerchList.STYLES -> style.title
        PerchList.TONES -> UiText(tone.label)
        PerchList.LANGUAGES -> Perch.description(language)
    }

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
        if (list == PerchList.MAIN && mainRow == PerchRow.SETTINGS) return PerchPick(PerchStyle.Settings)
        val language = language.takeIf { row(PerchList.LANGUAGES) != menu.language }
        // In Never the dictation is as spoken already.
        if (list == PerchList.MAIN && mainRow == PerchRow.AS_SPOKEN) return PerchPick(PerchStyle.AsSpoken.takeIf { !menu.never }, language)
        val tone = tone.takeIf { takesTone && it != menu.tone }
        // A tone needs its style named, also the one in use.
        val changed = menu.never || tone != null || row(PerchList.STYLES) != menu.style
        return PerchPick(if (styleOn && changed) PerchStyle.Cleanup(style) else null, language, tone)
    }

    private fun switchList(inward: Float, y: Float): Boolean {
        val to: PerchList
        if (list == PerchList.MAIN) {
            anchorInward = minOf(anchorInward, inward)
            if (inward - anchorInward < enterPx) return false
            to = opens(mainRow) ?: return false
            if (to == PerchList.STYLES) styleOn = true
        } else {
            anchorInward = maxOf(anchorInward, inward)
            if (anchorInward - inward < exitPx) return false
            to = PerchList.MAIN
            // "Add more" is a way out, not a language to keep.
            if (language == PerchLanguage.Add) rows[PerchList.LANGUAGES] = menu.language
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
