package io.github.oorgalorg.budgie

import android.accessibilityservice.AccessibilityService
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.WindowManager.LayoutParams as WindowParams
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.AnyThread
import androidx.annotation.MainThread
import androidx.core.content.edit
import androidx.core.view.isVisible
import io.github.oorgalorg.budgie.Prefs.buttonPosition
import io.github.oorgalorg.budgie.Prefs.putButtonPosition
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Every overlay window and view: the button, the hold ring, the messages, the ✕, the edge glow
 * and the arc, with the touch listener, the hold timer and the TalkBack description
 * (docs/specs/05-button-and-arc.md). The service owns one and shares its [Haptics]; the pure rules
 * are in [OverlayGeometry], [ButtonGesture], [OverlayState] and [RadialMenu]. Main thread, except
 * [showFeedback].
 */
internal class ButtonOverlay(
    private val service: AccessibilityService,
    private val haptics: Haptics,
    private val host: Host,
) {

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
        /** D2: one of [translateActions] was used from TalkBack; false when it did nothing. */
        fun onTranslateAction(choice: ArcChoice): Boolean
        /** The button window was just added, hidden: decide whether it shows. */
        fun evaluateVisibility()
    }

    /** The safe area (screen minus system bars and cutouts) and the screen's size, in screen pixels. */
    private class Screen(val safe: Box, val width: Int, val height: Int) {
        val landscape: Boolean get() = OverlayGeometry.isLandscape(width, height)
    }

    // Owned by the overlay, so detach can drop exactly what it scheduled; posted messages stay.
    private val handler: Handler = Handler(Looper.getMainLooper())
    private val windowManager: WindowManager by lazy { service.getSystemService(WindowManager::class.java) }
    private val accessibility: AccessibilityManager by lazy { service.getSystemService(AccessibilityManager::class.java) }

    private var colors: OverlayColors? = null
    /** Read at each attach: every size is in dp, and a display-size change rebuilds the overlay. */
    private var pxPerDp = 1f
    private fun px(dp: Int): Int = (dp * pxPerDp).roundToInt()
    private fun px(dp: Float): Float = dp * pxPerDp

    /** [attach] was called and no [detach] since: only then may a rebuild attach. */
    private var attachWanted = false

    // --- The button window; these are set only once its window was added. ---
    private var buttonWindow: OverlayButton? = null
    private var buttonParams: WindowParams? = null
    private var buttonFace: ImageView? = null
    private var badge: TextView? = null
    private var budgie: BudgieView? = null
    /** The button's circle, made once and recolored only when its color changes. */
    private val buttonFill = GradientDrawable().also { it.shape = GradientDrawable.OVAL }
    private var fillColor: Int? = null
    private var faceIcon = 0
    private var faceTint: Int? = null
    private var shown = false
    private var keepScreenOn = false
    private var rightEdge = true
    /** The screen of the last placement; messages use its safe area, so they cost no IPC. */
    private var placedScreen: Screen? = null

    // TalkBack: the tap and hold labels (null: no such action) and D2's actions.
    private var tapLabel: String? = null
    private var holdLabel: String? = null
    private var spokenActions: List<ArcChoice> = emptyList()
    /** Announcements made while the button was hidden, with their time: a hidden view drops them. */
    private val waitingAnnouncements = ArrayDeque<Pair<String, Long>>()

    // --- Satellites: made at attach, their windows added only while they show. ---
    private var ring: HoldRingView? = null
    private var ringParams: WindowParams? = null
    private var ringFill: ValueAnimator? = null
    private var ringFading = false
    private var discard: FrameLayout? = null
    private var discardParams: WindowParams? = null
    private var message: TextView? = null
    private var messageParams: WindowParams? = null
    /** The message on screen and when it goes, so a rebuild can show it again. */
    private var messageText: String? = null
    private var messageEndsAt = 0L
    private var arc: RadialMenuView? = null
    private var arcParams: WindowParams? = null
    private val glows = mutableListOf<Pair<EdgeGlowView, WindowParams>>()
    private var glowing = false
    /** The satellite windows added now, so none is added twice or removed when it isn't there. */
    private val attached = mutableSetOf<View>()

    // --- The open arc ---
    private var arcLayout: ArcLayout? = null
    private var arcChoices: List<ArcChoice> = emptyList()

    // --- The press in progress ---
    private var gesture = ButtonGesture(slopPx = 0f)
    private var pressing = false
    /** The first finger's id: a second finger on the button is ignored. */
    private var pointerId = MotionEvent.INVALID_POINTER_ID
    private var pressScreen: Screen? = null
    private var pressSpot = Spot(0, 0)
    /** The down point less the button's centre: turns the gesture's offsets into the arc's. */
    private var pressFromCentreX = 0f
    private var pressFromCentreY = 0f
    /** A placement came during a press; it runs when the press ends. */
    private var placeAfterPress = false

    // --- Retrying a refused button window (review §8.6) ---
    private var failedAdds = 0
    private var toldUser = false
    private val retryAttach = Runnable { attachButton(counted = true) }

    private val holdFired = Runnable {
        when (gesture.holdElapsed(host.state::class)) {
            GestureStep.Hold -> host.onHold()
            GestureStep.StaleHold -> stopRing()
            else -> Unit
        }
    }
    private val showRing = Runnable { revealRing() }
    private val hideMessage = Runnable { fadeOutMessage() }
    private val deferredPlace = Runnable { place(rotated = false) }
    private val readWaitingAnnouncements = Runnable { flushAnnouncements() }

    /** The button window exists and is shown. */
    val isShown: Boolean get() = buttonWindow != null && shown

    @MainThread fun attach() {
        attachWanted = true
        if (buttonWindow != null) return
        attachButton(counted = true)
    }

    @MainThread fun detach() {
        attachWanted = false
        waitingAnnouncements.clear()
        tearDown()
    }

    /** A display-size change: dismiss the arc, detach, read the colors again, attach. */
    @MainThread fun rebuild() {
        // Before the first attach (or after destroy) there is nothing to build again.
        if (!attachWanted) return
        val text = messageText?.takeIf { message?.let { it in attached } == true }
        val remaining = messageEndsAt - SystemClock.uptimeMillis()
        dismissArc()
        tearDown()
        attachButton(counted = true)
        // The message was on screen: it stays for its remaining time, without being read again.
        if (text != null && remaining > 0) presentMessage(text, remaining, speak = false)
    }

    /** Places every window for the current orientation; [rotated]: a turn, so a press or the arc is dropped. */
    @MainThread fun place(rotated: Boolean) {
        if (buttonWindow == null) {
            // Android refused the button: try again now, outside the backoff.
            if (handler.hasCallbacks(retryAttach)) attachButton(counted = false)
            return
        }
        val screen = readScreen()
        val before = placedScreen
        if (rotated || (before != null && (before.width != screen.width || before.height != screen.height))) {
            // The press and the arc belong to the old orientation; the recording goes on.
            abandonPress()
            dismissArc()
        } else if (pressing) {
            // Moving the window from under the finger would make a drag jump back: later.
            placeAfterPress = true
            return
        }
        placedScreen = screen
        val position = Prefs.of(service).buttonPosition(screen.landscape)
        rightEdge = position.rightEdge
        moveButton(OverlayGeometry.buttonSpot(screen.safe, position, px(BUTTON_WINDOW_DP), px(EDGE_MARGIN_DP)))
    }

    /** Shows the host's state on the button, the badge, the ✕, the glow and the TalkBack actions. */
    @MainThread fun render() {
        val view = buttonWindow ?: return
        val face = buttonFace ?: return
        val palette = colors ?: return
        val state = host.state
        val look = buttonLook(state, host.cleanupThisDictation)

        val fill = fillOf(look.tone, palette)
        if (fill != fillColor) {
            fillColor = fill
            buttonFill.setColor(fill)
        }
        val icon = when (look.icon) {
            ButtonIcon.BUDGIE -> R.drawable.ic_budgie
            ButtonIcon.NONE -> 0
            ButtonIcon.RETRY -> R.drawable.ic_retry
        }
        if (icon != faceIcon) {
            faceIcon = icon
            if (icon == 0) face.setImageDrawable(null) else face.setImageResource(icon)
        }
        val glyph = glyphOf(look.tone, palette)
        if (glyph != faceTint) {
            faceTint = glyph
            face.imageTintList = ColorStateList.valueOf(glyph)
        }
        renderBudgie(look.budgie, glyph)

        badge?.let { label ->
            val code = host.translateTo?.takeIf { state !is Dictation.Idle }
            label.text = code?.uppercase(Locale.ROOT)
            label.isVisible = code != null
        }

        // Only while native work runs; the button always shows then, so the flag takes effect.
        setKeepScreenOn(state.holdsNative && Prefs.of(service)[Prefs.KEEP_SCREEN_ON])
        updateDiscard()
        updateGlow()
        describe(view, state, host.cleanupMode)
    }

    @MainThread fun setShown(show: Boolean) {
        val view = buttonWindow ?: return
        val params = buttonParams ?: return
        if (show == shown) return
        shown = show
        view.isVisible = show
        // Hidden but touchable, it would swallow taps meant for the app below.
        params.flags = if (show) params.flags and WindowParams.FLAG_NOT_TOUCHABLE.inv()
            else params.flags or WindowParams.FLAG_NOT_TOUCHABLE
        updateButtonLayout()
        // A drag cut short by hiding would leave the window where the finger was, off its edge.
        if (!show && abandonPress()) moveButton(pressSpot)
        updateDiscard()
        // After the layout update, so the window is reported to TalkBack again.
        if (show && waitingAnnouncements.isNotEmpty()) handler.post(readWaitingAnnouncements)
    }

    @AnyThread fun showFeedback(text: String, durationMs: Long = 2000L) {
        handler.post { presentMessage(text, durationMs, speak = true) }
    }

    /** The microphone level for the budgie and the glow. */
    @MainThread fun setLevel(level: Float) {
        budgie?.takeIf { it.isVisible }?.setLevel(level)
        if (glowing) for ((glow, _) in glows) glow.setLevel(level)
    }

    /** Opens the arc with [choices]; false when there is no button window or the arc's window was refused. */
    @MainThread fun showArc(choices: List<ArcChoice>): Boolean {
        val view = arc ?: return false
        val params = arcParams ?: return false
        val button = buttonSpot() ?: return false
        val palette = colors ?: return false
        if (choices.isEmpty()) return false
        // Once per opening: the safe area may have changed since the last placement.
        val screen = readScreen()
        val centre = buttonCentre(button)
        val centreX = centre.x.toFloat()
        val centreY = centre.y.toFloat()
        val layout = RadialMenu.fit(choices.size, centreX, centreY, screen.safe, rightEdge, pxPerDp)
        val box = RadialMenu.bounds(layout, centreX, centreY, pxPerDp)
        params.x = box.left
        params.y = box.top
        params.width = box.width
        params.height = box.height
        view.animate().cancel()
        view.setArc(layout, choices, centreX - box.left, centreY - box.top, host.cleanupThisDictation, palette.chip, palette.onChip)
        view.alpha = 0f
        if (!attachWindow(view, params)) {
            // Nothing invisible may be picked.
            view.dismiss()
            return false
        }
        arcLayout = layout
        arcChoices = choices
        view.animate().alpha(1f).setDuration(ARC_FADE_IN_MS).start()
        return true
    }

    /** Closes the arc without a choice; true if it was open. */
    @MainThread fun dismissArc(): Boolean {
        if (arcLayout == null) return false
        arcLayout = null
        arcChoices = emptyList()
        arc?.let {
            it.animate().cancel()
            it.dismiss()
            detachWindow(it)
        }
        return true
    }

    @MainThread fun setColors(colors: OverlayColors) {
        this.colors = colors
        badge?.let {
            it.background = rounded(colors.bubble, BADGE_CORNER_DP)
            it.setTextColor(colors.onBubble)
        }
        message?.let {
            it.background = rounded(colors.bubble, MESSAGE_CORNER_DP)
            it.setTextColor(colors.onBubble)
        }
        (discard?.getChildAt(0) as? TextView)?.let {
            it.background = circle(colors.bubble)
            it.setTextColor(colors.onBubble)
        }
        if (arcLayout != null) arc?.setChipColors(colors.chip, colors.onChip)
        render()
    }

    // --- Adding and removing the button ---

    /**
     * Adds the button window, or tries again later if Android refuses it (review §8.6). Only
     * [counted] tries (the first and the scheduled ones) move the backoff and the toast; a try
     * from a placement that fails leaves the scheduled one as it was.
     */
    private fun attachButton(counted: Boolean) {
        pxPerDp = service.resources.displayMetrics.density
        gesture = ButtonGesture(px(SLOP_DP.toFloat()))
        val view = buildButton(service)
        val size = px(BUTTON_WINDOW_DP)
        // Hidden until the service decides, so "only while typing" doesn't flash it. Split touch:
        // a second finger elsewhere on the screen isn't held back by this window.
        val params = windowParams(
            size, size,
            WindowParams.FLAG_NOT_FOCUSABLE or WindowParams.FLAG_NOT_TOUCHABLE or WindowParams.FLAG_SPLIT_TOUCH,
        )
        view.visibility = View.GONE
        try {
            windowManager.addView(view, params)
        } catch (e: RuntimeException) {
            // The class only: the message may name window tokens.
            Log.w(TAG, "The button window was refused: ${e.javaClass.simpleName}")
            buttonFace = null
            badge = null
            if (counted) {
                failedAdds++
                if (ButtonRetry.tellNow(failedAdds, toldUser)) {
                    toldUser = true
                    Toast.makeText(service, BUTTON_REFUSED, Toast.LENGTH_LONG).show()
                }
                handler.postDelayed(retryAttach, ButtonRetry.delayMs(failedAdds))
            }
            return
        }
        handler.removeCallbacks(retryAttach)
        failedAdds = 0
        toldUser = false
        buttonWindow = view
        buttonParams = params
        shown = false
        buildSatellites(service)
        setColors(OverlayColors.from(service))
        place(rotated = false)
        host.evaluateVisibility()
    }

    /** Removes every window and drops every reference; queued announcements and posted messages stay. */
    private fun tearDown() {
        abandonPress()
        placeAfterPress = false
        handler.removeCallbacks(holdFired)
        handler.removeCallbacks(showRing)
        handler.removeCallbacks(hideMessage)
        handler.removeCallbacks(retryAttach)
        handler.removeCallbacks(deferredPlace)
        handler.removeCallbacks(readWaitingAnnouncements)
        ringFill?.cancel()
        ringFill = null
        ringFading = false
        ring?.animate()?.cancel()
        message?.animate()?.cancel()
        messageText = null
        arc?.animate()?.cancel()
        arc?.dismiss()
        arcLayout = null
        arcChoices = emptyList()
        buttonWindow?.let { view ->
            // Already gone (the service is being torn down) must not skip the rest.
            try {
                windowManager.removeView(view)
            } catch (e: RuntimeException) {
                Log.w(TAG, "Removing the button failed: ${e.javaClass.simpleName}")
            }
        }
        for (view in attached.toList()) detachWindow(view)
        attached.clear()
        buttonWindow = null
        buttonParams = null
        buttonFace = null
        badge = null
        budgie = null
        ring = null
        ringParams = null
        discard = null
        discardParams = null
        message = null
        messageParams = null
        arc = null
        arcParams = null
        glows.clear()
        glowing = false
        shown = false
        keepScreenOn = false
        tapLabel = null
        holdLabel = null
        spokenActions = emptyList()
        placedScreen = null
        failedAdds = 0
        toldUser = false
    }

    private fun buildButton(context: Context): OverlayButton {
        val frame = OverlayButton(context)
        frame.isClickable = true
        frame.setOnClickListener { host.onTap() }
        frame.setOnLongClickListener {
            host.onAccessibilityLongClick()
            true
        }
        // The button's own patterns are its feedback: no second buzz on TalkBack's long click, and
        // no click sound, which a recording that starts with the tap would pick up.
        frame.isHapticFeedbackEnabled = false
        frame.isSoundEffectsEnabled = false
        frame.setOnTouchListener(touchListener)
        frame.accessibilityDelegate = buttonAccessibility
        val face = ImageView(context).also {
            val pad = px(BUTTON_PADDING_DP)
            it.setPadding(pad, pad, pad, pad)
            // The 24 dp glyphs keep their size instead of filling the padded 28 dp.
            it.scaleType = ImageView.ScaleType.CENTER_INSIDE
            // Its shadow follows the circle it is drawn on.
            it.background = buttonFill
            it.elevation = px(3f)
            it.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        frame.addView(face, FrameLayout.LayoutParams(px(BUTTON_DP), px(BUTTON_DP), Gravity.CENTER))
        val code = TextView(context).also {
            it.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
            it.setTypeface(it.typeface, Typeface.BOLD)
            it.setPadding(px(4), 0, px(4), 0)
            it.elevation = px(4f)
            it.visibility = View.GONE
            it.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val wrap = FrameLayout.LayoutParams.WRAP_CONTENT
        frame.addView(code, FrameLayout.LayoutParams(wrap, wrap, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        buttonFace = face
        badge = code
        budgie = null
        fillColor = null
        faceIcon = 0
        faceTint = null
        return frame
    }

    // The glow's gravity names screen edges, which don't swap in a right-to-left language.
    @SuppressLint("RtlHardcoded")
    private fun buildSatellites(context: Context) {
        val ringSize = px(RING_DP)
        ring = HoldRingView(context).also { it.visibility = View.INVISIBLE }
        // No limits: the ring reaches past the screen edge and must stay centred on the button.
        ringParams = windowParams(ringSize, ringSize, UNTOUCHABLE or WindowParams.FLAG_LAYOUT_NO_LIMITS)

        val cross = TextView(context).also {
            it.text = "✕"
            it.gravity = Gravity.CENTER
            it.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            it.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        discard = FrameLayout(context).also {
            // The circle is inset in its 48 dp window, so the ✕ and the button windows can touch.
            it.addView(cross, FrameLayout.LayoutParams(px(DISCARD_CIRCLE_DP), px(DISCARD_CIRCLE_DP), Gravity.CENTER))
            it.setOnClickListener { host.onDiscard() }
            it.visibility = View.GONE
        }
        discardParams = windowParams(px(DISCARD_TOUCH_DP), px(DISCARD_TOUCH_DP), WindowParams.FLAG_NOT_FOCUSABLE)

        message = TextView(context).also {
            it.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            it.setPadding(px(16), px(10), px(16), px(10))
            it.visibility = View.GONE
            // TalkBack can't reach an untouchable window; the button announces the text instead.
            it.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        messageParams = windowParams(WindowParams.WRAP_CONTENT, WindowParams.WRAP_CONTENT, UNTOUCHABLE)

        arc = RadialMenuView(context)
        // No limits: a fallback layout may reach past the display, and a shifted window would no
        // longer line up with the hit test.
        arcParams = windowParams(0, 0, UNTOUCHABLE or WindowParams.FLAG_LAYOUT_NO_LIMITS)

        glows.clear()
        val depth = px(EdgeGlowView.THICKNESS_DP)
        for (edge in EdgeGlowView.Edge.entries) {
            val along = edge == EdgeGlowView.Edge.TOP || edge == EdgeGlowView.Edge.BOTTOM
            val params = windowParams(
                width = if (along) WindowParams.MATCH_PARENT else depth,
                height = if (along) depth else WindowParams.MATCH_PARENT,
                // No limits, as the glow always had: the strips reach the very edge of the display.
                flags = UNTOUCHABLE or WindowParams.FLAG_LAYOUT_NO_LIMITS,
            )
            params.gravity = when (edge) {
                EdgeGlowView.Edge.TOP -> Gravity.TOP
                EdgeGlowView.Edge.BOTTOM -> Gravity.BOTTOM
                EdgeGlowView.Edge.LEFT -> Gravity.LEFT
                EdgeGlowView.Edge.RIGHT -> Gravity.RIGHT
            }
            // The only windows that reach over the system bars and the cutout.
            params.layoutInDisplayCutoutMode = WindowParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            glows += EdgeGlowView(context, edge) to params
        }
    }

    /**
     * An overlay window's parameters with top-left gravity, in screen coordinates (those of the
     * safe area): laid out in the whole screen, fitting no insets. LEFT, not START: in a
     * right-to-left language START would measure x from the right edge.
     */
    @SuppressLint("RtlHardcoded")
    private fun windowParams(width: Int, height: Int, flags: Int): WindowParams = WindowParams().also {
        it.type = WindowParams.TYPE_ACCESSIBILITY_OVERLAY
        it.format = PixelFormat.TRANSLUCENT
        it.width = width
        it.height = height
        it.flags = flags or WindowParams.FLAG_LAYOUT_IN_SCREEN
        it.gravity = Gravity.TOP or Gravity.LEFT
        it.fitInsetsTypes = 0
    }

    /** One IPC: the window metrics' bounds less the system bars and cutouts, shown or not. */
    private fun readScreen(): Screen {
        val metrics = windowManager.currentWindowMetrics
        val bounds = metrics.bounds
        val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
            WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
        )
        val safe = Box(bounds.left + insets.left, bounds.top + insets.top, bounds.right - insets.right, bounds.bottom - insets.bottom)
        return Screen(safe, bounds.width(), bounds.height())
    }

    // --- Satellite windows ---

    /** True when [view]'s window is there now (added, or already there and updated). */
    private fun attachWindow(view: View, params: WindowParams): Boolean {
        if (view in attached) {
            updateAttached(view, params)
            return true
        }
        return try {
            windowManager.addView(view, params)
            attached += view
            true
        } catch (e: RuntimeException) {
            // Forgotten: the next time it shows, it is tried again.
            Log.w(TAG, "An overlay window was refused: ${e.javaClass.simpleName}")
            false
        }
    }

    private fun detachWindow(view: View) {
        if (!attached.remove(view)) return
        try {
            windowManager.removeView(view)
        } catch (e: RuntimeException) {
            Log.w(TAG, "Removing an overlay window failed: ${e.javaClass.simpleName}")
        }
    }

    private fun updateAttached(view: View, params: WindowParams) {
        if (view !in attached) return
        try {
            windowManager.updateViewLayout(view, params)
        } catch (e: RuntimeException) {
            Log.w(TAG, "Updating an overlay window failed: ${e.javaClass.simpleName}")
        }
    }

    private fun updateButtonLayout() {
        val view = buttonWindow ?: return
        val params = buttonParams ?: return
        try {
            windowManager.updateViewLayout(view, params)
        } catch (e: RuntimeException) {
            Log.w(TAG, "Updating the button failed: ${e.javaClass.simpleName}")
        }
    }

    // --- Placement ---

    private fun buttonSpot(): Spot? = buttonParams?.let { Spot(it.x, it.y) }

    /** The centre of the button window at [spot]. */
    private fun buttonCentre(spot: Spot): Spot {
        val half = px(BUTTON_WINDOW_DP) / 2
        return Spot(spot.x + half, spot.y + half)
    }

    /** The ring's window, centred on the button at [button]. */
    private fun ringSpot(button: Spot, params: WindowParams): Spot {
        val centre = buttonCentre(button)
        return OverlayGeometry.centredOn(centre.x, centre.y, params.width, params.height)
    }

    /** The ✕ beside the button at [button], on the inner side. */
    private fun crossSpot(button: Spot, params: WindowParams): Spot =
        OverlayGeometry.discardSpot(button, px(BUTTON_WINDOW_DP), params.width, rightEdge)

    private fun WindowParams.moveTo(spot: Spot) {
        x = spot.x
        y = spot.y
    }

    /** Moves the button to [spot] (one IPC, only if it moved) and the shown satellites with it. */
    private fun moveButton(spot: Spot) {
        val params = buttonParams ?: return
        if (params.x != spot.x || params.y != spot.y) {
            params.moveTo(spot)
            updateButtonLayout()
        }
        val ringView = ring
        val ringAt = ringParams
        if (ringView != null && ringAt != null && ringView in attached) {
            ringAt.moveTo(ringSpot(spot, ringAt))
            updateAttached(ringView, ringAt)
        }
        val cross = discard
        val crossAt = discardParams
        if (cross != null && crossAt != null && cross in attached) {
            crossAt.moveTo(crossSpot(spot, crossAt))
            updateAttached(cross, crossAt)
        }
        message?.let { if (it in attached) positionMessage(it, measure = false) }
    }

    // --- Rendering ---

    private fun fillOf(tone: ButtonTone, palette: OverlayColors): Int = when (tone) {
        ButtonTone.THEME -> palette.button
        ButtonTone.RECORDING -> SignalColors.RECORDING
        ButtonTone.CLEANUP -> SignalColors.CLEANUP
        ButtonTone.BUSY -> palette.busy
        ButtonTone.RETRY -> SignalColors.RETRY
    }

    private fun glyphOf(tone: ButtonTone, palette: OverlayColors): Int = when (tone) {
        ButtonTone.THEME -> palette.onButton
        ButtonTone.BUSY -> palette.onBusy
        ButtonTone.RECORDING, ButtonTone.CLEANUP, ButtonTone.RETRY -> SignalColors.ON_SIGNAL
    }

    private fun renderBudgie(mode: BudgieView.Mode?, glyph: Int) {
        if (mode == null) {
            budgie?.visibility = View.GONE
            return
        }
        val bird = budgie ?: createBudgie() ?: return
        val appearing = !bird.isVisible
        val changed = bird.mode != mode
        bird.mode = mode
        bird.glyphColor = glyph
        if (appearing) bird.visibility = View.VISIBLE
        if (appearing || changed) bird.reset()
    }

    /** Made when a state first needs it, between the button and the badge. */
    private fun createBudgie(): BudgieView? {
        val frame = buttonWindow ?: return null
        val bird = BudgieView(service).also {
            it.inset = px(BUTTON_PADDING_DP).toFloat()
            it.elevation = px(4f)
            it.visibility = View.GONE
            it.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        frame.addView(bird, 1, FrameLayout.LayoutParams(px(BUTTON_DP), px(BUTTON_DP), Gravity.CENTER))
        budgie = bird
        return bird
    }

    private fun setKeepScreenOn(on: Boolean) {
        val params = buttonParams ?: return
        if (on == keepScreenOn) return
        keepScreenOn = on
        params.flags = if (on) params.flags or WindowParams.FLAG_KEEP_SCREEN_ON
            else params.flags and WindowParams.FLAG_KEEP_SCREEN_ON.inv()
        updateButtonLayout()
    }

    /** The ✕: attached, visible and touchable only in Retry while the button shows. */
    private fun updateDiscard() {
        val view = discard ?: return
        val params = discardParams ?: return
        val state = host.state
        val spot = buttonSpot()
        if (state is Dictation.Retry && isShown && spot != null) {
            view.contentDescription = if (state.payload is RetryPayload.Text) "Discard the text" else "Discard the recording"
            view.visibility = View.VISIBLE
            params.moveTo(crossSpot(spot, params))
            attachWindow(view, params)
        } else {
            view.visibility = View.GONE
            detachWindow(view)
        }
    }

    /** The four edge strips, attached only while recording with the glow on. */
    private fun updateGlow() {
        val want = host.state is Dictation.Recording && Prefs.of(service)[Prefs.EDGE_GLOW]
        val color = recordingColor(host.cleanupThisDictation)
        for ((glow, _) in glows) glow.setColor(color)
        if (want == glowing) return
        glowing = want
        for ((glow, params) in glows) {
            glow.setLevel(0f)
            if (want) attachWindow(glow, params) else detachWindow(glow)
        }
    }

    private fun describe(view: View, state: Dictation, mode: String) {
        val description = buttonDescription(state, mode)
        // D2: rebuilt on every render; building them reads only prefs, never model folders.
        val actions = if (state is Dictation.Idle) translateActions(host.offeredLanguages, mode) else emptyList()
        val actionsChanged = description.click != tapLabel || description.longClick != holdLabel || actions != spokenActions
        tapLabel = description.click
        holdLabel = description.longClick
        spokenActions = actions
        view.contentDescription = description.text
        // A new description is reported by the view itself; new actions alone are not.
        if (actionsChanged) view.sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
    }

    private val buttonAccessibility = object : View.AccessibilityDelegate() {
        override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(host, info)
            // Read as a button, and offer only the actions this state has.
            info.className = Button::class.java.name
            info.removeAction(AccessibilityAction.ACTION_CLICK)
            info.removeAction(AccessibilityAction.ACTION_LONG_CLICK)
            info.isClickable = tapLabel != null
            info.isLongClickable = holdLabel != null
            tapLabel?.let { info.addAction(AccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, it)) }
            holdLabel?.let { info.addAction(AccessibilityAction(AccessibilityNodeInfo.ACTION_LONG_CLICK, it)) }
            spokenActions.forEachIndexed { i, choice ->
                if (i < ACTION_IDS.size) info.addAction(AccessibilityAction(ACTION_IDS[i], actionLabel(choice)))
            }
        }

        override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean {
            val choice = spokenActions.getOrNull(ACTION_IDS.indexOf(action))
                ?: return super.performAccessibilityAction(host, action, args)
            return this@ButtonOverlay.host.onTranslateAction(choice)
        }
    }

    /** Reads [text] out through the button window, or once it shows again: a hidden view drops it. */
    private fun announce(text: String) {
        val button = buttonWindow
        if (button != null && shown) {
            @Suppress("DEPRECATION")
            button.announceForAccessibility(text)
            return
        }
        if (waitingAnnouncements.size >= MAX_WAITING_ANNOUNCEMENTS) waitingAnnouncements.removeFirst()
        waitingAnnouncements.addLast(text to SystemClock.uptimeMillis())
    }

    private fun flushAnnouncements() {
        val button = buttonWindow ?: return
        if (!shown) return
        val now = SystemClock.uptimeMillis()
        // Old news is left out; the rest goes as one announcement, so none cuts off another.
        val fresh = waitingAnnouncements.filter { now - it.second <= ANNOUNCEMENT_KEEP_MS }.joinToString(" ") { sentence(it.first) }
        waitingAnnouncements.clear()
        if (fresh.isEmpty()) return
        @Suppress("DEPRECATION")
        button.announceForAccessibility(fresh)
    }

    // --- Touch ---

    private val touchListener = object : View.OnTouchListener {
        override fun onTouch(view: View, event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    pointerId = event.getPointerId(0)
                    pressDown(event.rawX, event.rawY)
                }
                MotionEvent.ACTION_MOVE -> {
                    val i = event.findPointerIndex(pointerId)
                    if (pressing && i >= 0) pressMove(event.getRawX(i), event.getRawY(i))
                }
                MotionEvent.ACTION_UP -> if (pressing) {
                    // The last finger up: ours, unless it lifted before (then the press is over).
                    val i = event.findPointerIndex(pointerId).coerceAtLeast(0)
                    // A tap goes through performClick, as TalkBack's double tap does.
                    if (pressUp(event.getRawX(i), event.getRawY(i))) view.performClick()
                }
                // The first finger lifting ends the press, wherever the others are.
                MotionEvent.ACTION_POINTER_UP -> {
                    val i = event.actionIndex
                    if (!pressing || event.getPointerId(i) != pointerId) return false
                    if (pressUp(event.getRawX(i), event.getRawY(i))) view.performClick()
                }
                MotionEvent.ACTION_CANCEL -> if (pressing) pressCancel()
                // Only the first finger counts.
                else -> return false
            }
            return true
        }
    }

    private fun pressDown(x: Float, y: Float) {
        val params = buttonParams ?: return
        handler.removeCallbacks(holdFired)
        // The safe area once per press, never per move: it is an IPC.
        pressScreen = readScreen()
        pressSpot = Spot(params.x, params.y)
        val centre = buttonCentre(pressSpot)
        pressFromCentreX = x - centre.x
        pressFromCentreY = y - centre.y
        val state = host.state
        gesture.down(x, y, state::class)
        pressing = true
        handler.postDelayed(holdFired, HOLD_MS)
        startRing(holdRingColor(state, host.cleanupMode))
    }

    private fun pressMove(x: Float, y: Float) {
        when (val step = gesture.move(x, y)) {
            is GestureStep.DragTo -> {
                if (step.started) {
                    handler.removeCallbacks(holdFired)
                    stopRing()
                }
                val safe = pressScreen?.safe ?: return
                moveButton(OverlayGeometry.dragSpot(pressSpot, step.dx, step.dy, safe, px(BUTTON_WINDOW_DP)))
            }
            // The window doesn't move during a hold, so the button's centre is where it was.
            is GestureStep.Track -> trackArc(pressFromCentreX + step.dx, pressFromCentreY + step.dy)
            else -> Unit
        }
    }

    /** Ends the press at ([x], [y]); true when it was a tap, which the caller clicks. */
    private fun pressUp(x: Float, y: Float): Boolean {
        val step = gesture.up(x, y, host.state::class)
        endPress()
        when (step) {
            is GestureStep.Release -> releaseArc(step.dx, step.dy)
            is GestureStep.Drop -> drop(step.dx, step.dy)
            else -> Unit
        }
        return step == GestureStep.Tap
    }

    private fun pressCancel() {
        val step = gesture.cancel()
        endPress()
        when (step) {
            is GestureStep.Release -> releaseArc(null, null)
            GestureStep.RestoreDrag -> moveButton(pressSpot)
            else -> Unit
        }
    }

    /** Up and cancel: the scheduled hold goes, the ring stops, a placement held back runs. */
    private fun endPress() {
        pressing = false
        pointerId = MotionEvent.INVALID_POINTER_ID
        handler.removeCallbacks(holdFired)
        stopRing()
        runHeldBackPlacement()
    }

    /**
     * Rebuild, turn, hiding or detach: the press's later events and its hold do nothing. True
     * when the press was a drag, which left the window off its edge.
     */
    private fun abandonPress(): Boolean {
        val dragged = pressing && gesture.isDragging
        if (pressing) stopRing()
        pressing = false
        pointerId = MotionEvent.INVALID_POINTER_ID
        gesture.abandon()
        handler.removeCallbacks(holdFired)
        runHeldBackPlacement()
        return dragged
    }

    /** Posted, so a drop's snap comes first. */
    private fun runHeldBackPlacement() {
        if (!placeAfterPress) return
        placeAfterPress = false
        handler.post(deferredPlace)
    }

    private fun drop(dx: Float, dy: Float) {
        val screen = pressScreen ?: return
        val window = px(BUTTON_WINDOW_DP)
        val dropped = OverlayGeometry.dragSpot(pressSpot, dx, dy, screen.safe, window)
        val position = OverlayGeometry.droppedPosition(dropped, screen.safe, window)
        // Saved for the orientation of the press, then snapped to its edge.
        Prefs.of(service).edit { putButtonPosition(screen.landscape, position) }
        rightEdge = position.rightEdge
        moveButton(OverlayGeometry.buttonSpot(screen.safe, position, window, px(EDGE_MARGIN_DP)))
    }

    // --- The arc ---

    private fun trackArc(dx: Float, dy: Float) {
        val layout = arcLayout ?: return
        val view = arc ?: return
        val index = RadialMenu.hit(dx, dy, layout)
        if (index == view.highlighted) return
        view.highlighted = index
        if (index < 0) return
        haptics.play(Haptic.TICK)
        // The arc's window is untouchable, so Android doesn't report it to TalkBack: the button speaks.
        if (accessibility.isTouchExplorationEnabled) arcChoices.getOrNull(index)?.let { announce(RadialMenu.chipDescription(it)) }
    }

    /** At the up event's offset from the down point, or with no choice (null) for a cancel. */
    private fun releaseArc(dx: Float?, dy: Float?) {
        // Closed already (the recording ended by itself): a late release does nothing.
        val layout = arcLayout ?: return
        val index = if (dx != null && dy != null) RadialMenu.hit(pressFromCentreX + dx, pressFromCentreY + dy, layout) else -1
        val choice = arcChoices.getOrNull(index)
        dismissArc()
        host.onArcRelease(choice)
    }

    // --- The hold ring ---

    private fun startRing(color: Int?) {
        val view = ring ?: return
        // A quick second press ends the first one's fade, which would otherwise hide this ring.
        if (ringFading) {
            view.animate().cancel()
            finishRing()
        }
        handler.removeCallbacks(showRing)
        ringFill?.cancel()
        ringFill = null
        if (color == null) return
        view.color = color
        view.progress = 0f
        // A handler delay, not an animator's start delay: cancelling that still ran its start,
        // which added the ring's window for every tap.
        handler.postDelayed(showRing, HOLD_RING_DELAY_MS)
    }

    private fun revealRing() {
        val view = ring ?: return
        val params = ringParams ?: return
        val spot = buttonSpot() ?: return
        params.moveTo(ringSpot(spot, params))
        view.alpha = 1f
        view.progress = 0f
        view.visibility = View.VISIBLE
        attachWindow(view, params)
        // The animator's own easing, which the ring always had: slow at both ends.
        ringFill = ValueAnimator.ofFloat(0f, 1f).also {
            it.duration = HOLD_MS - HOLD_RING_DELAY_MS
            it.addUpdateListener { animation -> view.progress = animation.animatedValue as Float }
            it.start()
        }
    }

    private fun stopRing() {
        handler.removeCallbacks(showRing)
        val view = ring ?: return
        if (ringFading) return
        ringFill?.cancel()
        ringFill = null
        if (!view.isVisible || view !in attached) {
            finishRing()
            return
        }
        // A full ring stays a moment as confirmation; a partial one fades at once.
        ringFading = true
        view.animate().alpha(0f)
            .setStartDelay(if (view.progress >= 1f) RING_CONFIRM_MS else 0L)
            .setDuration(RING_FADE_MS)
            .withEndAction { finishRing() }
            .start()
    }

    private fun finishRing() {
        ringFading = false
        val view = ring ?: return
        view.visibility = View.INVISIBLE
        view.alpha = 1f
        view.progress = 0f
        detachWindow(view)
    }

    // --- Messages ---

    /** [speak]: read it out too; a message shown again after a rebuild was read already. */
    private fun presentMessage(text: String, durationMs: Long, speak: Boolean) {
        val view = message ?: return
        val params = messageParams ?: return
        view.text = text
        view.animate().cancel()
        handler.removeCallbacks(hideMessage)
        if (view !in attached) view.alpha = 0f
        view.visibility = View.VISIBLE
        positionMessage(view, measure = true)
        attachWindow(view, params)
        view.animate().alpha(1f).setDuration(MESSAGE_FADE_IN_MS).start()
        messageText = text
        messageEndsAt = SystemClock.uptimeMillis() + durationMs
        handler.postDelayed(hideMessage, durationMs)
        // The message window is untouchable, so TalkBack can't reach it: the button reads it out.
        if (speak) announce(text)
    }

    /**
     * Puts the message above the ring, or below it near the top, in the safe area of the press
     * while one is in progress. [measure]: the text is new; a move only places it.
     */
    private fun positionMessage(view: TextView, measure: Boolean) {
        val params = messageParams ?: return
        val spot = buttonSpot() ?: return
        val safe = (pressScreen?.takeIf { pressing } ?: placedScreen ?: readScreen().also { placedScreen = it }).safe
        val margin = px(EDGE_MARGIN_DP)
        if (measure) {
            view.maxWidth = (safe.width * MESSAGE_MAX_WIDTH).toInt()
            view.measure(
                View.MeasureSpec.makeMeasureSpec((safe.width - 2 * margin).coerceAtLeast(0), View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            )
        }
        val at = OverlayGeometry.feedbackSpot(
            buttonCentreY = buttonCentre(spot).y,
            ringPx = px(RING_DP),
            gapPx = px(MESSAGE_GAP_DP),
            marginPx = margin,
            safe = safe,
            rightEdge = rightEdge,
            width = view.measuredWidth,
            height = view.measuredHeight,
        )
        params.moveTo(at)
        updateAttached(view, params)
    }

    private fun fadeOutMessage() {
        val view = message ?: return
        messageText = null
        view.animate().alpha(0f).setDuration(MESSAGE_FADE_OUT_MS).withEndAction {
            view.visibility = View.GONE
            detachWindow(view)
        }.start()
    }

    private fun rounded(color: Int, cornerDp: Int) = GradientDrawable().also {
        it.cornerRadius = px(cornerDp).toFloat()
        it.setColor(color)
    }

    /** [text] ending in a full stop unless it ends in punctuation already, so joined texts read as sentences. */
    private fun sentence(text: String): String = if (text.trimEnd().lastOrNull() in SENTENCE_ENDS) text.trimEnd() else "${text.trimEnd()}."

    private fun circle(color: Int) = GradientDrawable().also {
        it.shape = GradientDrawable.OVAL
        it.setColor(color)
    }

    private companion object {
        const val TAG = "Budgie"

        /** The 44 dp button plus room for its shadow. */
        const val BUTTON_WINDOW_DP = 56
        const val BUTTON_DP = 44
        const val BUTTON_PADDING_DP = 8
        /** Between the button window (and the messages) and the safe area's edges. */
        const val EDGE_MARGIN_DP = 8
        /** A wobble below this, as |dx| + |dy|, doesn't move the button. */
        const val SLOP_DP = 10
        /** The hold ring's window: the ring's diameter. */
        const val RING_DP = 128
        /** Between the ring and a message. */
        const val MESSAGE_GAP_DP = 8
        const val MESSAGE_CORNER_DP = 16
        const val BADGE_CORNER_DP = 8
        const val MESSAGE_MAX_WIDTH = 0.8f
        /** The minimum touch target; the visible circle inside it is smaller. */
        const val DISCARD_TOUCH_DP = 48
        const val DISCARD_CIRCLE_DP = 36

        /** Longer than Android's long-press timeout (about 0.4 s), so the ring visibly fills first. */
        const val HOLD_MS: Long = 800
        const val HOLD_RING_DELAY_MS: Long = 150
        const val RING_CONFIRM_MS: Long = 400
        const val RING_FADE_MS: Long = 150
        const val MESSAGE_FADE_IN_MS: Long = 120
        const val MESSAGE_FADE_OUT_MS: Long = 180
        const val ARC_FADE_IN_MS: Long = 120

        /** Announcements kept while the button is hidden, and how long they stay worth reading. */
        const val MAX_WAITING_ANNOUNCEMENTS = 3
        const val ANNOUNCEMENT_KEEP_MS: Long = 30_000
        val SENTENCE_ENDS = setOf('.', '!', '?', '…', ':')

        const val UNTOUCHABLE = WindowParams.FLAG_NOT_FOCUSABLE or WindowParams.FLAG_NOT_TOUCHABLE

        const val BUTTON_REFUSED = "Budgie can't show its button right now. If it doesn't come back, turn Budgie off and on in the accessibility settings."

        /** D2's custom actions: up to six offered languages plus skipping cleanup. */
        val ACTION_IDS = intArrayOf(
            R.id.overlay_action_0, R.id.overlay_action_1, R.id.overlay_action_2, R.id.overlay_action_3,
            R.id.overlay_action_4, R.id.overlay_action_5, R.id.overlay_action_6,
        )
    }
}

/** The button's window. Lint wants a view with a touch listener to override [performClick]. */
private class OverlayButton(context: Context) : FrameLayout(context) {
    // The touch listener calls it for a tap; TalkBack's double tap arrives here too.
    override fun performClick(): Boolean {
        return super.performClick()
    }
}
