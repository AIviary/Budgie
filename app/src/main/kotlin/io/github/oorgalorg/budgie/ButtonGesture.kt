package io.github.oorgalorg.budgie

import kotlin.math.abs

/**
 * What the button's touch listener should do next (docs/specs/05-button-and-arc.md, "Touch: tap,
 * drag, hold"). Offsets are from the down point, in pixels.
 */
sealed interface GestureStep {
    /** Nothing to do. */
    data object None : GestureStep
    /** Move the window by this offset from where it was at the press; [started] only on the crossing event. */
    data class DragTo(val dx: Float, val dy: Float, val started: Boolean) : GestureStep
    /** After the hold: the thumb's offset, for the Perch. */
    data class Track(val dx: Float, val dy: Float) : GestureStep
    /** The hold fired for the state the press began in. */
    data object Hold : GestureStep
    /** The hold fired after the state changed: stop the ring, nothing else. */
    data object StaleHold : GestureStep
    /** The finger left after a hold: let go on the Perch here, or with no choice (null) for a cancel. */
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

    private enum class Phase {
        /** No press, or it ended or was abandoned. */
        NONE,
        /** Down, not moved past the slop, hold not fired yet. */
        PRESSED,
        DRAGGING,
        HELD,
        /** The hold came in another state: the press is spent, it can't tap or drag. */
        STALE,
    }

    private var phase = Phase.NONE
    private var originX = 0f
    private var originY = 0f
    private var pressState: Any? = null

    /** A press begins in [state]; the overlay schedules the hold and starts the ring. */
    fun down(x: Float, y: Float, state: Any) {
        // A down while a press is open replaces it: a lost up or cancel can't leave a stale one.
        phase = Phase.PRESSED
        originX = x
        originY = y
        pressState = state
    }

    fun move(x: Float, y: Float): GestureStep {
        val dx = x - originX
        val dy = y - originY
        return when (phase) {
            Phase.PRESSED -> {
                if (abs(dx) + abs(dy) < slopPx) return GestureStep.None
                phase = Phase.DRAGGING
                GestureStep.DragTo(dx, dy, started = true)
            }
            Phase.DRAGGING -> GestureStep.DragTo(dx, dy, started = false)
            Phase.HELD -> GestureStep.Track(dx, dy)
            Phase.NONE, Phase.STALE -> GestureStep.None
        }
    }

    fun holdElapsed(state: Any): GestureStep {
        if (phase != Phase.PRESSED) return GestureStep.None
        return if (state == pressState) {
            phase = Phase.HELD
            GestureStep.Hold
        } else {
            phase = Phase.STALE
            GestureStep.StaleHold
        }
    }

    fun up(x: Float, y: Float, state: Any): GestureStep {
        val step = when (phase) {
            Phase.HELD -> GestureStep.Release(x - originX, y - originY)
            Phase.DRAGGING -> GestureStep.Drop(x - originX, y - originY)
            Phase.PRESSED -> if (state == pressState) GestureStep.Tap else GestureStep.None
            Phase.NONE, Phase.STALE -> GestureStep.None
        }
        abandon()
        return step
    }

    fun cancel(): GestureStep {
        val step = when (phase) {
            Phase.HELD -> GestureStep.Release(null, null)
            Phase.DRAGGING -> GestureStep.RestoreDrag
            else -> GestureStep.None
        }
        abandon()
        return step
    }

    /** A press is open: down came, and no up, cancel or [abandon] since. */
    val isActive: Boolean get() = phase != Phase.NONE

    /** The press moved the button: one abandoned now leaves it off its edge, so the overlay puts it back. */
    val isDragging: Boolean get() = phase == Phase.DRAGGING

    /** The press in progress is over: its later events, and its hold, give [GestureStep.None]. */
    fun abandon() {
        phase = Phase.NONE
        pressState = null
    }
}
