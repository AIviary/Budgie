package io.github.oorgalorg.budgie

import android.content.SharedPreferences
import androidx.annotation.StringRes
import kotlin.math.pow

/**
 * The overlay's signal colors: they carry meaning, so they don't follow the wallpaper; the user can
 * change the first two ([PaintedState]). Everything else comes from [OverlayColors].
 */
object SignalColors {
    /** A recording without AI cleanup. */
    const val RECORDING: Int = 0xFFE5484D.toInt()
    /** A recording with AI cleanup. */
    const val CLEANUP: Int = 0xFF8B5CF6.toInt()
    /** Retry, discard and stop. */
    const val RETRY: Int = 0xFFF59E0B.toInt()
    /** White glyphs; [glyphOn] gives black where white has too little contrast (the orange). */
    const val ON_SIGNAL: Int = 0xFFFFFFFF.toInt()
}

/** The sizes and times the user can pick for the button (docs/specs/05-button-and-arc.md). */
internal object OverlaySizes {
    /** The button's diameter; the hold ring, the padding and the badge scale with it. */
    const val BUTTON_DP: Int = 44
    val BUTTON_CHOICES: List<Int> = listOf(44, 56, 72)
    /** How deep the edge glow reaches. */
    const val GLOW_DP: Int = 14
    val GLOW_CHOICES: List<Int> = listOf(14, 32)
    /** Longer than Android's long-press timeout (about 0.4 s), so the ring visibly fills first. */
    const val HOLD_MS: Int = 800
    val HOLD_CHOICES: List<Int> = listOf(600, 800, 1200)

    /** [stored] if it is one of [BUTTON_CHOICES], else the default. */
    fun buttonDp(stored: Int): Int = stored.takeIf { it in BUTTON_CHOICES } ?: BUTTON_DP
    /** The factor for what scales with the button: 1 at the default size. */
    fun scale(stored: Int): Float = buttonDp(stored) / BUTTON_DP.toFloat()
    fun glowDp(stored: Int): Int = stored.takeIf { it in GLOW_CHOICES } ?: GLOW_DP
    fun holdMs(stored: Int): Long = (stored.takeIf { it in HOLD_CHOICES } ?: HOLD_MS).toLong()
}

/** What TalkBack reads for the button, and the labels of its tap and hold actions (null: no such action). */
data class ButtonDescription(val text: UiText, val click: UiText?, val longClick: UiText?)

/** The ring's color for a press in [state], or null when a hold there shows no ring. */
internal fun holdRingColor(state: Dictation, cleanupMode: String): Int? = when (state) {
    // A hold from Idle records with cleanup, except in Never. A mode this version doesn't know isn't Never.
    Dictation.Idle -> if (cleanupMode == Prefs.CLEANUP_NEVER) SignalColors.RECORDING else SignalColors.CLEANUP
    is Dictation.Recording -> null
    // Discard the kept recording or text, or stop waiting.
    is Dictation.Retry, is Dictation.Transcribing, is Dictation.Inserting -> SignalColors.RETRY
}

/**
 * The pick TalkBack named by [action]. The id maps to the pick last put on the node ([advertised]).
 * Null when that id was not advertised, or when the pick is no longer in [current].
 */
internal fun spokenActionPick(
    action: Int,
    ids: IntArray,
    advertised: List<PerchPick>,
    current: List<PerchPick>,
): PerchPick? {
    val pick = advertised.getOrNull(ids.indexOf(action)) ?: return null
    return pick.takeIf { it in current }
}

/**
 * After a recording Hot bar hold: a cancel or a lift with no slide changes nothing.
 * A real pick applies to this dictation only.
 */
internal fun recordingHotBarApplies(pick: PerchPick?): Boolean =
    pick != null && pick != PerchPick(null)

internal fun buttonDescription(state: Dictation, cleanupMode: String): ButtonDescription = when (state) {
    Dictation.Idle -> ButtonDescription(
        text = UiText(R.string.budgie_dictation),
        click = UiText(R.string.start_dictation),
        longClick = UiText(R.string.dictate_with_ai_cleanup).takeUnless { cleanupMode == Prefs.CLEANUP_NEVER },
    )
    is Dictation.Recording -> ButtonDescription(UiText(R.string.budgie_recording), click = UiText(R.string.stop_and_transcribe), longClick = null)
    is Dictation.Transcribing -> ButtonDescription(UiText(R.string.budgie_transcribing), click = null, longClick = UiText(R.string.stop_waiting))
    is Dictation.Inserting -> ButtonDescription(UiText(R.string.budgie_inserting_the_text), click = null, longClick = UiText(R.string.stop_waiting))
    is Dictation.Retry -> when (state.payload) {
        is RetryPayload.Text -> ButtonDescription(UiText(R.string.budgie_cleanup_or_translation_failed), UiText(R.string.action_retry), UiText(R.string.action_discard_the_text))
        is RetryPayload.Audio -> ButtonDescription(UiText(R.string.budgie_transcription_failed), UiText(R.string.action_retry), UiText(R.string.action_discard_the_recording))
    }
}

/** The button's and the glow's color while recording. */
fun recordingColor(cleanupThisDictation: Boolean): Int =
    if (cleanupThisDictation) SignalColors.CLEANUP else SignalColors.RECORDING

/** The button's background, and with it the glyph color: the theme's, or a fixed signal color. */
internal enum class ButtonTone { THEME, RECORDING, CLEANUP, BUSY, RETRY }

/** The states whose color and opacity the user can change. The others stay solid, in their own colors. */
internal enum class PaintedState(val tone: ButtonTone, @StringRes val title: Int, val color: IntPref, private val opacityPref: IntPref) {
    IDLE(ButtonTone.THEME, R.string.while_waiting, Prefs.COLOR_IDLE, Prefs.OPACITY_IDLE),
    RECORDING(ButtonTone.RECORDING, R.string.while_recording, Prefs.COLOR_RECORDING, Prefs.OPACITY_RECORDING),
    CLEANUP(ButtonTone.CLEANUP, R.string.while_recording_with_ai_cleanup, Prefs.COLOR_CLEANUP, Prefs.OPACITY_CLEANUP);

    /** The picked color, or null for the default. */
    fun customColor(prefs: SharedPreferences): Int? = prefs[color].takeIf { it != 0 }

    /** Percent, never so low that the button can't be found. */
    fun opacity(prefs: SharedPreferences): Int = prefs[opacityPref].coerceIn(MIN_OPACITY, 100)

    /** [color] null: the default. */
    fun save(editor: SharedPreferences.Editor, color: Int?, opacity: Int) {
        editor.put(this.color, color ?: 0).put(opacityPref, opacity)
    }

    companion object {
        const val MIN_OPACITY = 20
        fun of(tone: ButtonTone): PaintedState? = entries.firstOrNull { it.tone == tone }
    }
}

/** The color to show for [signal], one of [SignalColors]: the user's own where one is picked. */
internal fun SharedPreferences.signalColor(signal: Int): Int = when (signal) {
    SignalColors.RECORDING -> PaintedState.RECORDING.customColor(this)
    SignalColors.CLEANUP -> PaintedState.CLEANUP.customColor(this)
    else -> null
} ?: signal

/** The button's fill in [tone]; [custom] is the user's color for it. */
internal fun fillOf(tone: ButtonTone, palette: OverlayColors, custom: Int?): Int = custom ?: when (tone) {
    ButtonTone.THEME -> palette.button
    ButtonTone.RECORDING -> SignalColors.RECORDING
    ButtonTone.CLEANUP -> SignalColors.CLEANUP
    ButtonTone.BUSY -> palette.busy
    ButtonTone.RETRY -> SignalColors.RETRY
}

/** The glyph's color on [fillOf]. */
internal fun glyphOf(tone: ButtonTone, palette: OverlayColors, custom: Int?): Int = custom?.let(::glyphOn) ?: when (tone) {
    ButtonTone.THEME -> palette.onButton
    ButtonTone.BUSY -> palette.onBusy
    ButtonTone.RECORDING, ButtonTone.CLEANUP, ButtonTone.RETRY -> glyphOn(fillOf(tone, palette, null))
}

/** White where it has a contrast of at least 3:1 on [fill] (WCAG's minimum for icons), else black. */
internal fun glyphOn(fill: Int): Int {
    fun linear(shift: Int): Double {
        val c = (fill shr shift and 0xFF) / 255.0
        return if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    }
    val luminance = 0.2126 * linear(16) + 0.7152 * linear(8) + 0.0722 * linear(0)
    return if (1.05 / (luminance + 0.05) >= 3) SignalColors.ON_SIGNAL else 0xFF000000.toInt()
}

/** The button's icon. */
internal enum class ButtonIcon { BUDGIE, NONE, RETRY }

/**
 * How the button looks in one state: [budgie] null keeps the animated budgie hidden. [cleanupMark]
 * shows the sparkle, so a cleanup recording differs from a plain one by more than its color.
 */
internal data class ButtonLook(
    val tone: ButtonTone, val icon: ButtonIcon, val budgie: BudgieView.Mode?, val cleanupMark: Boolean = false,
)

/** The appearance table of docs/specs/05-button-and-arc.md, "The button window". */
internal fun buttonLook(state: Dictation, cleanupThisDictation: Boolean): ButtonLook = when (state) {
    Dictation.Idle -> ButtonLook(ButtonTone.THEME, ButtonIcon.BUDGIE, budgie = null)
    is Dictation.Recording -> ButtonLook(
        if (cleanupThisDictation) ButtonTone.CLEANUP else ButtonTone.RECORDING, ButtonIcon.NONE, BudgieView.Mode.SING,
        cleanupMark = cleanupThisDictation,
    )
    // The wing flaps once the text is with the cleanup or translation model.
    is Dictation.Transcribing -> ButtonLook(
        ButtonTone.BUSY, ButtonIcon.NONE, if (state.isPolishing) BudgieView.Mode.FLAP else BudgieView.Mode.BOB,
    )
    is Dictation.Inserting -> ButtonLook(ButtonTone.BUSY, ButtonIcon.NONE, BudgieView.Mode.BOB)
    is Dictation.Retry -> ButtonLook(ButtonTone.RETRY, ButtonIcon.RETRY, budgie = null)
}

/** The state in words for [Prefs.BUTTON_STATE_WORDS]; null in Idle. */
internal fun stateWords(state: Dictation, cleanupThisDictation: Boolean): UiText? = when (state) {
    Dictation.Idle -> null
    is Dictation.Recording -> if (cleanupThisDictation) UiText(R.string.recording_with_cleanup) else UiText(R.string.recording)
    is Dictation.Transcribing, is Dictation.Inserting -> UiText(R.string.working)
    is Dictation.Retry -> UiText(R.string.tap_to_retry)
}

/**
 * The label beside the button: the state in words when [showState], then the picks ([pickLabel])
 * while native work runs. Null: no label.
 */
internal fun buttonLabel(state: Dictation, cleanupThisDictation: Boolean, pickLabel: UiText?, showState: Boolean): UiText? =
    listOfNotNull(
        stateWords(state, cleanupThisDictation)?.takeIf { showState },
        pickLabel?.takeIf { state.holdsNative },
    ).ifEmpty { null }?.joined(" · ")

/**
 * The pref keys that [Perch.actions] depends on: [Translation.offered] (picked languages, spoken
 * language, whether a cleanup provider is set up), the cleanup mode and the styles. A change re-renders the idle button's actions.
 * The cleanup model is left out: it never decides whether a provider is set up.
 */
internal val BUTTON_ACTION_KEYS: Set<String> =
    setOf(
        Prefs.TRANSLATION_LANGUAGES.key, Prefs.LANGUAGE.key, Prefs.CLEANUP_MODE.key, Prefs.USE_POST_PROCESSING.key,
        CloudTask.POST_PROCESSING.providerPref, CUSTOM_BASE_URL_PREF,
    ) + CloudProvider.entries.map { it.keyPref } + listOf(
        Prefs.SELECTED_CLEANUP_PROMPT, Prefs.CUSTOM_CLEANUP_PROMPTS, Prefs.CUSTOM_CLEANUP_PROMPTS_UNREADABLE,
        Prefs.CUSTOM_CLEANUP_PROMPTS_UNREADABLE_NEWEST,
        Prefs.SIMPLE_REWRITE_LEVEL, Prefs.CLEANUP_TONE, Prefs.SIMPLE_FIX_RECOGNITION,
        Prefs.SIMPLE_QUESTION_MARKS, Prefs.SIMPLE_DROP_RESTARTS, Prefs.SIMPLE_KEEP_CORRECTIONS, Prefs.SIMPLE_REMOVE_FILLERS,
        Prefs.SIMPLE_FORMAT_LISTS, Prefs.SIMPLE_SPOKEN_PUNCTUATION, Prefs.CLEANUP_TECHNICAL,
        Prefs.COMPACT_LENGTH, Prefs.REMEMBER_STYLE, Prefs.REMEMBER_TONE, Prefs.REMEMBER_LANGUAGE,
        Prefs.HOT_BAR_APPS, Prefs.HOT_BAR_LANGUAGE,
    ).map { it.key }

/** Keys the button reads in every state: they take effect at once, also mid-dictation. */
internal val BUTTON_LOOK_KEYS: Set<String> = setOf(
    Prefs.KEEP_SCREEN_ON, Prefs.EDGE_GLOW, Prefs.COLOR_IDLE, Prefs.COLOR_RECORDING, Prefs.COLOR_CLEANUP,
    Prefs.OPACITY_IDLE, Prefs.OPACITY_RECORDING, Prefs.OPACITY_CLEANUP, Prefs.PERCH_TEXT_PERCENT,
    Prefs.BUTTON_OUTLINE, Prefs.BUTTON_STATE_WORDS,
).mapTo(mutableSetOf()) { it.key }

/** When a refused button window is tried again (review §8.6). Pure, so the schedule is tested. */
internal object ButtonRetry {
    /** Failures in a row before the user is told, once per run of failures. */
    const val TELL_AFTER: Int = 3

    /** After the [failures]-th scheduled failure in a row: 1, 2, 4, 8 and 16 s, then every 30 s. */
    fun delayMs(failures: Int): Long = when {
        failures <= 1 -> 1_000L
        failures > 5 -> 30_000L
        else -> 1_000L shl (failures - 1)
    }

    /** Whether this failure shows the toast: the [TELL_AFTER]-th in a row, unless already told. */
    fun tellNow(failures: Int, alreadyTold: Boolean): Boolean = failures >= TELL_AFTER && !alreadyTold
}
