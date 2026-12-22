package io.github.oorgalorg.budgie

/**
 * The overlay's fixed colors: they carry meaning, so they don't follow the wallpaper. Everything
 * else comes from [OverlayColors].
 */
object SignalColors {
    /** A recording without AI cleanup. */
    const val RECORDING: Int = 0xFFE5484D.toInt()
    /** A recording with AI cleanup. */
    const val CLEANUP: Int = 0xFF8B5CF6.toInt()
    /** Retry, discard and stop. */
    const val RETRY: Int = 0xFFF59E0B.toInt()
    /** Glyphs on the three colors above. */
    const val ON_SIGNAL: Int = 0xFFFFFFFF.toInt()
}

/** What TalkBack reads for the button, and the labels of its tap and hold actions (null: no such action). */
data class ButtonDescription(val text: String, val click: String?, val longClick: String?)

/** The ring's color for a press in [state], or null when a hold there shows no ring. */
internal fun holdRingColor(state: Dictation, cleanupMode: String): Int? = when (state) {
    // A hold from Idle records with cleanup, except in Never. A mode this version doesn't know isn't Never.
    Dictation.Idle -> if (cleanupMode == Prefs.CLEANUP_NEVER) SignalColors.RECORDING else SignalColors.CLEANUP
    is Dictation.Recording -> null
    // Discard the kept recording or text, or stop waiting.
    is Dictation.Retry, is Dictation.Transcribing, is Dictation.Inserting -> SignalColors.RETRY
}

internal fun buttonDescription(state: Dictation, cleanupMode: String): ButtonDescription = when (state) {
    Dictation.Idle -> ButtonDescription(
        text = "Budgie dictation",
        click = "start dictation",
        longClick = "dictate with AI cleanup".takeUnless { cleanupMode == Prefs.CLEANUP_NEVER },
    )
    is Dictation.Recording -> ButtonDescription("Budgie, recording", click = "stop and transcribe", longClick = null)
    is Dictation.Transcribing -> ButtonDescription("Budgie, transcribing", click = null, longClick = "stop waiting")
    is Dictation.Inserting -> ButtonDescription("Budgie, inserting the text", click = null, longClick = "stop waiting")
    is Dictation.Retry -> when (state.payload) {
        is RetryPayload.Text -> ButtonDescription("Budgie, cleanup or translation failed", "retry", "discard the text")
        is RetryPayload.Audio -> ButtonDescription("Budgie, transcription failed", "retry", "discard the recording")
    }
}

/** The button's and the glow's color while recording. */
fun recordingColor(cleanupThisDictation: Boolean): Int =
    if (cleanupThisDictation) SignalColors.CLEANUP else SignalColors.RECORDING

/** D2: the button's extra TalkBack actions in Idle, one per offered language, then the skip choice in Always. */
internal fun translateActions(offered: List<String>, cleanupMode: String): List<ArcChoice> {
    val languages: List<ArcChoice> = offered.map { ArcChoice.Language(it) }
    return if (RadialMenu.skipCleanupOnArc(cleanupMode)) languages + ArcChoice.SkipCleanup else languages
}

/** The label of one of [translateActions]. "+" and "⚙" are never actions. */
internal fun actionLabel(choice: ArcChoice): String = when (choice) {
    is ArcChoice.Language -> "Dictate and translate into ${Translation.languageName(choice.code)}"
    ArcChoice.SkipCleanup -> "Dictate without AI cleanup"
    ArcChoice.AddLanguage, ArcChoice.Settings -> throw IllegalArgumentException("$choice is not a TalkBack action")
}

/** The button's background, and with it the glyph color: the theme's, or a fixed signal color. */
internal enum class ButtonTone { THEME, RECORDING, CLEANUP, BUSY, RETRY }

/** The button's icon. */
internal enum class ButtonIcon { BUDGIE, NONE, RETRY }

/** How the button looks in one state: [budgie] null keeps the animated budgie hidden. */
internal data class ButtonLook(val tone: ButtonTone, val icon: ButtonIcon, val budgie: BudgieView.Mode?)

/** The appearance table of docs/specs/05-button-and-arc.md, "The button window". */
internal fun buttonLook(state: Dictation, cleanupThisDictation: Boolean): ButtonLook = when (state) {
    Dictation.Idle -> ButtonLook(ButtonTone.THEME, ButtonIcon.BUDGIE, budgie = null)
    is Dictation.Recording -> ButtonLook(
        if (cleanupThisDictation) ButtonTone.CLEANUP else ButtonTone.RECORDING, ButtonIcon.NONE, BudgieView.Mode.SING,
    )
    // The wing flaps once the text is with the cleanup or translation model.
    is Dictation.Transcribing -> ButtonLook(
        ButtonTone.BUSY, ButtonIcon.NONE, if (state.isPolishing) BudgieView.Mode.FLAP else BudgieView.Mode.BOB,
    )
    is Dictation.Inserting -> ButtonLook(ButtonTone.BUSY, ButtonIcon.NONE, BudgieView.Mode.BOB)
    is Dictation.Retry -> ButtonLook(ButtonTone.RETRY, ButtonIcon.RETRY, budgie = null)
}

/**
 * D2: the pref keys that [Translation.offered] (picked languages, spoken language, whether a cleanup
 * provider is set up) and the cleanup mode read. A change re-renders the idle button's actions.
 * The cleanup model is left out: it never decides whether a provider is set up.
 */
internal val BUTTON_ACTION_KEYS: Set<String> =
    setOf(
        Prefs.TRANSLATION_LANGUAGES.key, Prefs.LANGUAGE.key, Prefs.CLEANUP_MODE.key, Prefs.USE_POST_PROCESSING.key,
        CloudTask.POST_PROCESSING.providerPref, CUSTOM_BASE_URL_PREF,
    ) + CloudProvider.entries.map { it.keyPref }

/** Keys the button reads in every state: they take effect at once, also mid-dictation. */
internal val BUTTON_LOOK_KEYS: Set<String> = setOf(Prefs.KEEP_SCREEN_ON.key, Prefs.EDGE_GLOW.key)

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
