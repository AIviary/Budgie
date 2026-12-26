package io.github.oorgalorg.budgie

import io.github.oorgalorg.budgie.GestureStep.DragTo
import io.github.oorgalorg.budgie.GestureStep.Drop
import io.github.oorgalorg.budgie.GestureStep.Hold
import io.github.oorgalorg.budgie.GestureStep.None
import io.github.oorgalorg.budgie.GestureStep.Release
import io.github.oorgalorg.budgie.GestureStep.RestoreDrag
import io.github.oorgalorg.budgie.GestureStep.StaleHold
import io.github.oorgalorg.budgie.GestureStep.Tap
import io.github.oorgalorg.budgie.GestureStep.Track
import org.junit.Assert.assertEquals
import org.junit.Test

/** The button's touch rules: tap, wobble, drag, hold, release, cancel and abandoned presses. */
internal class ButtonGestureTest {

    // Raw screen coordinates; the press starts at (500, 1000). States are compared with ==.
    private val x0 = 500f
    private val y0 = 1000f
    private val idle = "Idle"
    private val recording = "Recording"

    private fun pressed(state: Any = idle): ButtonGesture =
        ButtonGesture(slopPx = 10f).also { it.down(x0, y0, state) }

    private fun dragged(): ButtonGesture = pressed().also {
        assertEquals(DragTo(30f, 0f, started = true), it.move(x0 + 30f, y0))
    }

    private fun held(): ButtonGesture = pressed().also { assertEquals(Hold, it.holdElapsed(idle)) }

    /** Every later event of the press gives nothing. */
    private fun assertOver(gesture: ButtonGesture) {
        assertEquals(None, gesture.move(x0 + 80f, y0 + 80f))
        assertEquals(None, gesture.holdElapsed(idle))
        assertEquals(None, gesture.up(x0, y0, idle))
        assertEquals(None, gesture.cancel())
    }

    @Test fun `a press and release in the same state is a tap`() {
        assertEquals(Tap, pressed().up(x0, y0, idle))
    }

    @Test fun `a wobble below the slop stays a tap and never moves the button`() {
        val gesture = pressed()
        assertEquals(None, gesture.move(x0 + 4f, y0 - 3f))
        assertEquals(None, gesture.move(x0 - 9f, y0))
        assertEquals(None, gesture.move(x0 + 5f, y0 + 4f))
        assertEquals(Tap, gesture.up(x0 + 5f, y0 + 4f, idle))
    }

    @Test fun `the slop is measured as dx plus dy`() {
        // 6 + 5 = 11 crosses 10, though the straight distance is under 8.
        assertEquals(DragTo(6f, -5f, started = true), pressed().move(x0 + 6f, y0 - 5f))
        // Exactly the slop counts.
        assertEquals(DragTo(-4f, 6f, started = true), pressed().move(x0 - 4f, y0 + 6f))
    }

    @Test fun `crossing the slop starts the drag on that event and the window follows from then on`() {
        val gesture = pressed()
        assertEquals(None, gesture.move(x0 + 3f, y0))
        assertEquals(DragTo(12f, 0f, started = true), gesture.move(x0 + 12f, y0))
        assertEquals(DragTo(40f, -25f, started = false), gesture.move(x0 + 40f, y0 - 25f))
        // Back within the slop it is still a drag.
        assertEquals(DragTo(1f, 0f, started = false), gesture.move(x0 + 1f, y0))
    }

    @Test fun `a drag back to the start is a drop, not a tap`() {
        val gesture = dragged()
        assertEquals(DragTo(0f, 0f, started = false), gesture.move(x0, y0))
        assertEquals(Drop(0f, 0f), gesture.up(x0, y0, idle))
    }

    @Test fun `a drop reports the up event's offset`() {
        val gesture = dragged()
        gesture.move(x0 - 100f, y0 + 50f)
        assertEquals(Drop(-120f, 60f), gesture.up(x0 - 120f, y0 + 60f, idle))
    }

    @Test fun `the hold fires only if the press was not dragged`() {
        assertEquals(Hold, pressed().holdElapsed(idle))
        val gesture = dragged()
        assertEquals(None, gesture.holdElapsed(idle))
        assertEquals(Drop(30f, 0f), gesture.up(x0 + 30f, y0, idle))
    }

    @Test fun `the hold fires once`() {
        val gesture = held()
        assertEquals(None, gesture.holdElapsed(idle))
    }

    @Test fun `after the hold every move is tracked for the arc, never dragged`() {
        val gesture = held()
        assertEquals(Track(1f, 1f), gesture.move(x0 + 1f, y0 + 1f))
        assertEquals(Track(-150f, -40f), gesture.move(x0 - 150f, y0 - 40f))
        assertEquals(Track(0f, 0f), gesture.move(x0, y0))
    }

    @Test fun `the state at the hold counts, not the state at the press's moves`() {
        // The press began in Idle and the hold comes in Idle: a hold, whatever was moved.
        val gesture = pressed()
        assertEquals(None, gesture.move(x0 + 2f, y0 + 2f))
        assertEquals(Hold, gesture.holdElapsed(idle))
    }

    @Test fun `up after a hold releases the arc at the up coordinates`() {
        val gesture = held()
        assertEquals(Track(-90f, -20f), gesture.move(x0 - 90f, y0 - 20f))
        // The last move was elsewhere: the up event decides.
        assertEquals(Release(-110f, 35f), gesture.up(x0 - 110f, y0 + 35f, idle))
    }

    @Test fun `up after a hold releases even when the state changed meanwhile`() {
        // The hold opened the hot bar; the state at the up does not cancel the release.
        assertEquals(Release(0f, 0f), held().up(x0, y0, recording))
    }

    @Test fun `cancel after a hold releases with no choice`() {
        val gesture = held()
        gesture.move(x0 - 100f, y0)
        assertEquals(Release(null, null), gesture.cancel())
    }

    @Test fun `cancel during a drag puts the button back`() {
        val gesture = dragged()
        gesture.move(x0 + 70f, y0 + 70f)
        assertEquals(RestoreDrag, gesture.cancel())
    }

    @Test fun `cancel of a plain press does nothing`() {
        assertEquals(None, pressed().cancel())
        val wobbled = pressed()
        wobbled.move(x0 + 3f, y0)
        assertEquals(None, wobbled.cancel())
    }

    @Test fun `a state change before the hold makes it stale, and the press can't tap either`() {
        val gesture = pressed(idle)
        assertEquals(StaleHold, gesture.holdElapsed(recording))
        assertEquals(None, gesture.up(x0, y0, recording))
        // Not even if the state is back to the press's at the up.
        val back = pressed(idle)
        assertEquals(StaleHold, back.holdElapsed(recording))
        assertEquals(None, back.up(x0, y0, idle))
    }

    @Test fun `a state change before the up without a hold is not a tap`() {
        assertEquals(None, pressed(recording).up(x0, y0, "Transcribing"))
    }

    @Test fun `states are compared with equals`() {
        assertEquals(Tap, pressed(Dictation.Idle::class).up(x0, y0, Dictation.Idle::class))
        assertEquals(None, pressed(Dictation.Idle::class).up(x0, y0, Dictation.Recording::class))
        assertEquals(Tap, pressed(String(charArrayOf('I', 'd', 'l', 'e'))).up(x0, y0, idle))
    }

    @Test fun `up and cancel end the press`() {
        val tapped = pressed()
        tapped.up(x0, y0, idle)
        assertOver(tapped)
        val released = held()
        released.up(x0, y0, idle)
        assertOver(released)
        val dropped = dragged()
        dropped.up(x0 + 30f, y0, idle)
        assertOver(dropped)
        val cancelled = dragged()
        cancelled.cancel()
        assertOver(cancelled)
    }

    @Test fun `an abandoned plain press does nothing more, not even its hold`() {
        val gesture = pressed()
        gesture.abandon()
        assertOver(gesture)
    }

    @Test fun `an abandoned press can't start a drag`() {
        val gesture = pressed()
        gesture.abandon()
        assertEquals(None, gesture.move(x0 + 300f, y0))
        assertEquals(None, gesture.up(x0 + 300f, y0, idle))
    }

    @Test fun `an abandoned drag saves nothing`() {
        val gesture = dragged()
        gesture.abandon()
        assertEquals(None, gesture.move(x0 + 60f, y0))
        assertEquals(None, gesture.up(x0 + 60f, y0, idle))
        assertEquals(None, gesture.cancel())
    }

    @Test fun `an abandoned hold neither tracks nor releases`() {
        val gesture = held()
        gesture.abandon()
        assertEquals(None, gesture.move(x0 - 100f, y0))
        assertEquals(None, gesture.up(x0 - 100f, y0, idle))
        assertEquals(None, gesture.cancel())
    }

    @Test fun `events without a press do nothing`() {
        val gesture = ButtonGesture(slopPx = 10f)
        assertOver(gesture)
        gesture.abandon()
        assertOver(gesture)
    }

    @Test fun `a tap during recording is a tap, and a hold during recording tracks the Hot bar`() {
        assertEquals(Tap, pressed(recording).up(x0, y0, recording))
        val held = pressed(recording).also { assertEquals(Hold, it.holdElapsed(recording)) }
        assertEquals(Track(0f, 0f), held.move(x0, y0))
        // Lift with no slide: a release at the down point, not a tap that would stop the recording.
        assertEquals(Release(0f, 0f), held.up(x0, y0, recording))
        val slid = pressed(recording).also { it.holdElapsed(recording) }
        assertEquals(Track(-40f, 24f), slid.move(x0 - 40f, y0 + 24f))
        assertEquals(Release(-40f, 24f), slid.up(x0 - 40f, y0 + 24f, recording))
    }

    @Test fun `a new down starts fresh after a tap, a hold, a drag, a cancel or an abandon`() {
        val endings: List<(ButtonGesture) -> Unit> = listOf(
            { it.up(x0, y0, idle) },
            { it.holdElapsed(idle); it.up(x0, y0, idle) },
            { it.holdElapsed(idle); it.cancel() },
            { it.move(x0 + 50f, y0); it.up(x0 + 50f, y0, idle) },
            { it.move(x0 + 50f, y0); it.cancel() },
            { it.holdElapsed(recording) },
            { it.abandon() },
            { it.holdElapsed(idle); it.abandon() },
            { it.move(x0 + 50f, y0); it.abandon() },
        )
        for ((i, end) in endings.withIndex()) {
            val gesture = pressed()
            end(gesture)
            // The new press starts elsewhere and in another state.
            gesture.down(100f, 200f, recording)
            assertEquals("ending $i", None, gesture.move(105f, 203f))
            assertEquals("ending $i", DragTo(-20f, 0f, started = true), gesture.move(80f, 200f))
            assertEquals("ending $i", Drop(-20f, 0f), gesture.up(80f, 200f, recording))
            gesture.down(100f, 200f, recording)
            assertEquals("ending $i", Hold, gesture.holdElapsed(recording))
            assertEquals("ending $i", Release(5f, 5f), gesture.up(105f, 205f, recording))
            gesture.down(100f, 200f, idle)
            assertEquals("ending $i", Tap, gesture.up(100f, 200f, idle))
        }
    }

    @Test fun `a down during a press replaces it`() {
        val gesture = held()
        gesture.down(x0, y0, idle)
        assertEquals(None, gesture.move(x0 + 2f, y0))
        assertEquals(Tap, gesture.up(x0, y0, idle))
    }
}
