package io.github.oorgalorg.budgie

/**
 * What the button's touch listener should do next (docs/specs/05-button-and-arc.md, "Touch: tap,
 * drag, hold"). Offsets are from the down point, in pixels.
 */
sealed interface GestureStep {
    /** Nothing to do. */
    data object None : GestureStep
    /** A press began: schedule the hold and start the ring. */
    data object StartPress : GestureStep
    /** Move the window by this offset from where it was at the press; [started] only on the crossing event. */
    data class DragTo(val dx: Float, val dy: Float, val started: Boolean) : GestureStep
    /** After the hold: the thumb's offset, for the arc. */
    data class Track(val dx: Float, val dy: Float) : GestureStep
    /** The hold fired for the state the press began in. */
    data object Hold : GestureStep
    /** The hold fired after the state changed: stop the ring, nothing else. */
    data object StaleHold : GestureStep
    /** The finger left after a hold: release the arc here, or with no choice (null) for a cancel. */
    data class Release(val dx: Float?, val dy: Float?) : GestureStep
    /** A drag ended: save the drop and snap to the edge. */
    data class Drop(val dx: Float, val dy: Float) : GestureStep
    /** A tap on the state the press began in. */
    data object Tap : GestureStep
    /** A drag was interrupted: put the button back, save nothing. */
    data object RestoreDrag : GestureStep
}

/**
 * The button's touch rules without Android: tap, drag past a Manhattan slop of [slopPx], and the
 * hold. States are only compared with `==` (the service passes `dictation::class`).
 */
class ButtonGesture(private val slopPx: Float) {
    fun down(x: Float, y: Float, state: Any): GestureStep = TODO("PR 5")

    fun move(x: Float, y: Float): GestureStep = TODO("PR 5")

    fun holdElapsed(state: Any): GestureStep = TODO("PR 5")

    fun up(x: Float, y: Float, state: Any): GestureStep = TODO("PR 5")

    fun cancel(): GestureStep = TODO("PR 5")

    /** The press in progress is over: its later events, and its hold, give [GestureStep.None]. */
    fun abandon(): Unit = TODO("PR 5")
}
