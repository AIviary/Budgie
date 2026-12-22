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
