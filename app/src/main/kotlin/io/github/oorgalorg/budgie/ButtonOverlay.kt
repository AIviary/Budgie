package io.github.oorgalorg.budgie

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.widget.FrameLayout
import androidx.annotation.AnyThread
import androidx.annotation.MainThread

/**
 * Every overlay window and view: the button, the hold ring, the messages, the ✕, the edge glow
 * and the arc, with the touch listener, the hold timer and the TalkBack description
 * (docs/specs/05-button-and-arc.md). The service owns one; the pure rules are in
 * [OverlayGeometry], [ButtonGesture], [OverlayState] and [RadialMenu]. Main thread, except
 * [showFeedback].
 */
internal class ButtonOverlay(private val service: AccessibilityService, private val host: Host) {

    /** What the overlay reads from the service, and what it reports back. */
    interface Host {
        val state: Dictation
        val cleanupThisDictation: Boolean
        val translateTo: String?
        val cleanupMode: String
        /** The languages the arc and the D2 actions offer now ([Translation.offered]). */
        val offeredLanguages: List<String>
        fun onTap()
        fun onHold()
        /** The thumb left the arc over [choice], or over none (null, also for a cancel). */
        fun onArcRelease(choice: ArcChoice?)
        fun onDiscard()
        fun onAccessibilityLongClick()
        /** D2: one of [translateActions] was used from TalkBack. */
        fun onTranslateAction(choice: ArcChoice)
    }

    /** The button window exists and is shown. */
    val isShown: Boolean get() = TODO("PR 5")

    @MainThread fun attach(): Unit = TODO("PR 5")

    @MainThread fun detach(): Unit = TODO("PR 5")

    /** A display-size change: dismiss the arc, detach, read the colors again, attach. */
    @MainThread fun rebuild(): Unit = TODO("PR 5")

    /** Places every window for the current orientation; [rotated]: a turn, so a press or the arc is dropped. */
    @MainThread fun place(rotated: Boolean): Unit = TODO("PR 5")

    /** Shows the host's state on the button, the badge, the ✕, the glow and the TalkBack actions. */
    @MainThread fun render(): Unit = TODO("PR 5")

    @MainThread fun setShown(show: Boolean): Unit = TODO("PR 5")

    @AnyThread fun showFeedback(text: String, durationMs: Long = 2000L): Unit = TODO("PR 5")

    /** The microphone level for the budgie and the glow. */
    @MainThread fun setLevel(level: Float): Unit = TODO("PR 5")

    /** Opens the arc with [choices]; false when there is no button window. */
    @MainThread fun showArc(choices: List<ArcChoice>): Boolean = TODO("PR 5")

    /** Closes the arc without a choice; true if it was open. */
    @MainThread fun dismissArc(): Boolean = TODO("PR 5")

    @MainThread fun setColors(colors: OverlayColors): Unit = TODO("PR 5")
}

/** The button's window. It overrides [performClick] because a touch listener handles taps. */
private class OverlayButton(context: Context) : FrameLayout(context) {
    override fun performClick(): Boolean = super.performClick()
}
