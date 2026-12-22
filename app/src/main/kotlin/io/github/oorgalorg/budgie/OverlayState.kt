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
internal fun holdRingColor(state: Dictation, cleanupMode: String): Int? = TODO("PR 5")

internal fun buttonDescription(state: Dictation, cleanupMode: String): ButtonDescription = TODO("PR 5")

/** The button's and the glow's color while recording. */
fun recordingColor(cleanupThisDictation: Boolean): Int = TODO("PR 5")

/** D2: the button's extra TalkBack actions in Idle, one per offered language, then the skip choice in Always. */
internal fun translateActions(offered: List<String>, cleanupMode: String): List<ArcChoice> = TODO("PR 5")

/** The label of one of [translateActions]. */
internal fun actionLabel(choice: ArcChoice): String = TODO("PR 5")
