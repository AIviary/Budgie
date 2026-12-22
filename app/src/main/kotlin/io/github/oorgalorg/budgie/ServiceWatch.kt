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

    /** The accessibility settings were opened from this screen since it last resumed. */
    private var settingsOpened = false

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
        if (graceOnResume(lastShown, state(), settingsOpened)) resumedAt = SystemClock.elapsedRealtime()
        settingsOpened = false
        attached = true
        WhisperAccessibilityService.onRunningChanged = hook
    }

    /** Before the screen opens the accessibility settings (or the disclosure that leads there). */
    fun openingSettings() {
        settingsOpened = true
    }

    /** From the screen's onPause. Another screen's hand-off, set since, is left alone. */
    fun detach() {
        attached = false
        main.removeCallbacks(graceOver)
        if (WhisperAccessibilityService.onRunningChanged === hook) WhisperAccessibilityService.onRunningChanged = null
    }
}
