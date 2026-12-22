package io.github.oorgalorg.budgie

import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/**
 * The accessibility service as the main screen and the setup assistant see it
 * (docs/specs/07-main-screen-and-setup.md, "ServiceShown"): its state, the short "starting" grace
 * after the screen resumed, and the hand-off through which the service refreshes the screen when
 * it connects or stops. Main thread only.
 */
internal class ServiceWatch(private val screen: SettingsScreen) {
    private val main = Handler(Looper.getMainLooper())

    /** When the screen last resumed; a screen being built counts as resumed now. */
    private var resumedAt = SystemClock.elapsedRealtime()

    private val hook: () -> Unit = { screen.refresh() }

    /** Between [attach] and [detach]: only then is the grace refresh posted. */
    private var attached = false

    /** The one refresh at the end of the grace, so "Starting…" turns into what is true then. */
    private val graceOver = Runnable { screen.refresh() }

    /** What [shown] last returned; null before the first time. */
    private var lastShown: ServiceShown? = null

    /** [settingsOpens] as this screen last saw it. */
    private var opensSeen = settingsOpens

    /** One `Settings.Secure` read at most. */
    fun state(): AccessibilityState = when {
        WhisperAccessibilityService.instance != null -> AccessibilityState.RUNNING
        WhisperAccessibilityService.isEnabled(screen) -> AccessibilityState.ENABLED_NOT_RUNNING
        else -> AccessibilityState.OFF
    }

    /**
     * [state] as shown; while it reads as starting, a refresh is due when the grace ends. Not
     * posted for a paused screen: it would refresh a screen nobody sees and hold it until then.
     */
    fun shown(state: AccessibilityState): ServiceShown {
        val elapsed = SystemClock.elapsedRealtime() - resumedAt
        val shown = shownService(state, elapsed)
        lastShown = shown
        main.removeCallbacks(graceOver)
        if (attached && shown == ServiceShown.STARTING) main.postDelayed(graceOver, SERVICE_START_GRACE_MS - elapsed)
        return shown
    }

    /** From the screen's onResume, before its refresh. */
    fun attach() {
        // Skipped, the grace stays over: "not running" was shown, so it had ended before the pause.
        val opened = settingsOpens != opensSeen
        opensSeen = settingsOpens
        if (graceOnResume(lastShown, state(), opened)) resumedAt = SystemClock.elapsedRealtime()
        attached = true
        WhisperAccessibilityService.onRunningChanged = hook
    }


    /** From the screen's onPause. Another screen's hand-off, set since, is left alone. */
    fun detach() {
        attached = false
        main.removeCallbacks(graceOver)
        if (WhisperAccessibilityService.onRunningChanged === hook) WhisperAccessibilityService.onRunningChanged = null
    }

    companion object {
        /**
         * How often the accessibility settings were opened, by any screen (round-2 review): a
         * screen that resumes after a change gets the grace again, also when another screen (the
         * assistant) opened them, or the disclosure was still showing when it last resumed.
         */
        private var settingsOpens = 0

        /** Right before the accessibility settings open. Main thread. */
        fun noteSettingsOpened() {
            settingsOpens++
        }
    }
}
