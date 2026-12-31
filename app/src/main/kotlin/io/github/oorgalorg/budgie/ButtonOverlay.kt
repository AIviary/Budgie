package io.github.oorgalorg.budgie

import android.accessibilityservice.AccessibilityService
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.util.Log
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.Display
import android.view.WindowManager
import android.view.WindowManager.LayoutParams as WindowParams
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.view.animation.AccelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.AnyThread
import androidx.annotation.MainThread
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.content.edit
import androidx.core.view.isVisible
import io.github.oorgalorg.budgie.Prefs.buttonPosition
import io.github.oorgalorg.budgie.Prefs.putButtonPosition
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Every overlay window and view: the button, the hold ring, the messages, the ✕, the edge glow
 * and the Perch, with the touch listener, the hold timer and the TalkBack description
 * (docs/specs/05-button-and-arc.md). The service owns one and shares its [Haptics]; the pure rules
 * are in [OverlayGeometry], [ButtonGesture], [OverlayState] and [Perch]. Main thread, except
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
        /** False while the other path dictates: a press then starts nothing, so no ring fills. */
        val controlsDictation: Boolean
        val cleanupThisDictation: Boolean
        val translateTo: String?
        val cleanupMode: String
        /** What this dictation's label says ([Perch.label]); null when nothing was picked for it. */
        val pickLabel: String?
        /** The choices of TalkBack's actions menu now ([Perch.actions]). */
        val spokenActions: List<PerchPick>
        fun onTap()
        fun onHold()
        /** The idle hold ended: [pick] from the Perch, [PerchPick] with no change, or null for a cancel. */
        fun onPerchRelease(pick: PerchPick?)
        fun onDiscard()
        fun onAccessibilityLongClick()
        /** One of [spokenActions] was used from TalkBack; false when it did nothing. */
        fun onSpokenAction(pick: PerchPick): Boolean
        /** The button window was just added, hidden: decide whether it shows. */
        fun evaluateVisibility()
    }

    /** The safe area (screen minus system bars and cutouts) and the screen's size, in screen pixels. */
    private class Screen(val safe: Box, val width: Int, val height: Int) {
        val landscape: Boolean get() = OverlayGeometry.isLandscape(width, height)
    }

    // Owned by the overlay, so detach can drop exactly what it scheduled; posted messages stay.
    private val handler: Handler = Handler(Looper.getMainLooper())
    /** Bound to the chosen display at each attach; the service manager is the main screen. */
    private var uiContext: Context = service
    // Do not call getSystemService here: the service constructor runs before attachBaseContext.
    private lateinit var windowManager: WindowManager
    private var onDefaultDisplay = true
    private val accessibility: AccessibilityManager by lazy { service.getSystemService(AccessibilityManager::class.java) }

    private var colors: OverlayColors? = null
    /** Read at each attach: every size is in dp, and a display-size change rebuilds the overlay. */
    private var pxPerDp = 1f
    private fun px(dp: Int): Int = (dp * pxPerDp).roundToInt()
    private fun px(dp: Float): Float = dp * pxPerDp

    /** Read at each attach from [Prefs.BUTTON_SIZE_DP]; a change rebuilds the overlay. */
    private var buttonDp = OverlaySizes.BUTTON_DP
    private var sizeScale = 1f
    /** The button window: the circle plus room for its shadow. */
    private val windowDp: Int get() = buttonDp + SHADOW_ROOM_DP
    /** [dp] grown with the button, in pixels. */
    private fun scaled(dp: Int): Int = (dp * sizeScale * pxPerDp).roundToInt()
    /** How long the press in progress must last to be a hold; read at the press. */
    private var holdMs = OverlaySizes.HOLD_MS.toLong()

    /** [attach] was called and no [detach] since: only then may a rebuild attach. */
    private var attachWanted = false

    /** An overlay view and its window's parameters. */
    private data class Win<V : View>(val view: V, val params: WindowParams)

    /**
     * The button window, added, and the satellites made with it (their windows are added only while
     * they show). One exists exactly while the button's window does; [tearDown] drops it.
     */
    private class Attached(
        val button: Win<OverlayButton>,
        val ring: Win<HoldRingView>,
        val discard: Win<FrameLayout>,
        val cross: TextView,
        val message: Win<TextView>,
        val perch: Win<PerchView>,
        /** What was picked for the dictation in progress, beside the button. */
        val label: Win<TextView>,
        val glows: List<Win<EdgeGlowView>>,
    ) {
        /** Made when a state first needs it. */
        var budgie: BudgieView? = null
    }
    private var ui: Attached? = null

    /** The button's circle, made once and recolored only when its color changes. */
    private val buttonFill = GradientDrawable().also { it.shape = GradientDrawable.OVAL }
    private var fillColor: Int? = null
    /** Null: no outline. */
    private var outlineColor: Int? = null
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
    /** Null: not built since the last render, as nothing has read them ([actions]). */
    private var spokenActions: List<PerchPick>? = emptyList()
    /** An accessibility service read [spokenActions] and nothing has changed them since. */
    private var actionsRead = false
    /** The list last put on the button's node, so a later action is resolved by id, not by a new index. */
    private var advertisedActions = emptyList<PerchPick>()
    /** Announcements made while the button was hidden, with their time: a hidden view drops them. */
    private val waitingAnnouncements = ArrayDeque<Pair<String, Long>>()

    // --- Satellite state ---
    private var ringFill: ValueAnimator? = null
    private var ringFading = false
    /** The message on screen and when it goes, so a rebuild can show it again. */
    private var messageText: String? = null
    private var messageEndsAt = 0L
    /** The screen width the message was last measured for. */
    private var messageMeasuredFor = -1
    private var glowing = false
    /** The satellite windows added now, so none is added twice or removed when it isn't there. */
    private val attached = mutableSetOf<View>()

    /** The open Perch: the thumb's way through its rows. */
    private class OpenPerch(val navigator: PerchNavigator, val safe: Box)
    private var perch: OpenPerch? = null
    /** True while the Perch window is open. */
    val perchOpen: Boolean get() = perch != null
    /** The hold that is open began in Idle: recording waits for the finger to lift. */
    private var idleHold = false
    /** Which way the resting thumb scrolls the Perch: -1 up, 1 down, 0 not. */
    private var autoScroll = 0
    private var perchY = 0f
    private val autoScrollStep = Runnable { scrollPerchOn() }
    private var labelText: String? = null

    // --- The press in progress ---
    private var gesture = ButtonGesture(slopPx = 0f)
    /** The first finger's id: a second finger on the button is ignored. */
    private var pointerId = MotionEvent.INVALID_POINTER_ID
    private var pressScreen: Screen? = null
    private var pressSpot = Spot(0, 0)
    /** Where the finger went down, on the screen. */
    private var pressY = 0f
    /** A placement came during a press; it runs when the press ends. */
    private var placeAfterPress = false

    // --- Retrying a refused button window (review §8.6) ---
    private var failedAdds = 0
    private var toldUser = false
    private val retryAttach = Runnable { attachButton(counted = true) }
    private val reattach = Runnable { rebuild() }

    private val holdFired = Runnable {
        when (gesture.holdElapsed(host.state::class)) {
            GestureStep.Hold -> {
                idleHold = host.state is Dictation.Idle
                host.onHold()
            }
            GestureStep.StaleHold -> stopRing()
            else -> Unit
        }
    }
    private val showRing = Runnable { revealRing() }
    private val hideMessage = Runnable { fadeOutMessage() }
    private val deferredPlace = Runnable { place(rotated = false) }
    private val readWaitingAnnouncements = Runnable { flushAnnouncements() }

    /** The button window exists and is shown. */
    val isShown: Boolean get() = ui != null && shown

    @MainThread fun attach() {
        attachWanted = true
        if (ui != null) return
        attachButton(counted = true)
    }

    @MainThread fun detach() {
        attachWanted = false
        waitingAnnouncements.clear()
        tearDown()
    }

    /** A display-size change: close the Perch, detach, read the colors again, attach. */
    @MainThread fun rebuild() {
        // Before the first attach (or after destroy) there is nothing to build again.
        if (!attachWanted) return
        val text = messageText?.takeIf { ui?.let { it.message.view in attached } == true }
        val remaining = if (messageEndsAt == DictationHost.UNTIL_CLEARED) messageEndsAt else messageEndsAt - SystemClock.uptimeMillis()
        tearDown()
        attachButton(counted = true)
        // The message was on screen: it stays for its remaining time, without being read again.
        if (text != null && remaining > 0) presentMessage(text, remaining, speak = false)
    }

    /** Places every window for the current orientation; [rotated]: a turn, so a press or the Perch is dropped. */
    @MainThread fun place(rotated: Boolean) {
        if (ui == null) {
            // Android refused the button: try again now, outside the backoff.
            if (handler.hasCallbacks(retryAttach)) attachButton(counted = false)
            return
        }
        val screen = readScreen()
        val before = placedScreen
        if (rotated || (before != null && (before.width != screen.width || before.height != screen.height))) {
            // The press and the Perch belong to the old orientation; the recording goes on.
            abandonPress()
            dismissPerch()
        } else if (gesture.isActive) {
            // Moving the window from under the finger would make a drag jump back: later.
            placeAfterPress = true
            return
        }
        placedScreen = screen
        val position = Prefs.of(service).buttonPosition(screen.landscape)
        rightEdge = position.rightEdge
        moveButton(OverlayGeometry.buttonSpot(screen.safe, position, px(windowDp), px(EDGE_MARGIN_DP)))
    }

    /** Shows the host's state on the button, the badge, the ✕, the glow and the TalkBack actions. */
    @MainThread fun render() {
        val ui = ui ?: return
        val palette = colors ?: return
        val view = ui.button.view
        val face = view.face
        val state = host.state
        val look = buttonLook(state, host.cleanupThisDictation)

        val prefs = Prefs.of(service)
        val painted = PaintedState.of(look.tone)
        val custom = painted?.customColor(prefs)
        view.alpha = (painted?.opacity(prefs) ?: 100) / 100f
        val fill = fillOf(look.tone, palette, custom)
        if (fill != fillColor) {
            fillColor = fill
            buttonFill.setColor(fill)
        }
        val outline = glyphOn(fill).takeIf { prefs[Prefs.BUTTON_OUTLINE] }
        if (outline != outlineColor) {
            outlineColor = outline
            buttonFill.setStroke(if (outline == null) 0 else scaled(OUTLINE_DP), outline ?: 0)
        }
        view.mark.isVisible = look.cleanupMark
        val icon = when (look.icon) {
            ButtonIcon.BUDGIE -> R.drawable.ic_budgie
            ButtonIcon.NONE -> 0
            ButtonIcon.RETRY -> R.drawable.ic_retry
        }
        if (icon != faceIcon) {
            faceIcon = icon
            // The budgie fills BudgieView's inset, so it keeps its size when an animation ends.
            val pad = scaled(if (icon == R.drawable.ic_budgie) BUTTON_PADDING_DP else GLYPH_PADDING_DP)
            face.setPadding(pad, pad, pad, pad)
            if (icon == 0) face.setImageDrawable(null) else face.setImageResource(icon)
        }
        val glyph = glyphOf(look.tone, palette, custom)
        if (glyph != faceTint) {
            faceTint = glyph
            face.imageTintList = ColorStateList.valueOf(glyph)
        }
        renderBudgie(ui, look.budgie, glyph)

        // The label says it while there is room beside the button; the ✕ takes that place in Retry.
        val code = host.translateTo?.takeIf { state is Dictation.Retry }
        view.badge.text = code?.uppercase(Locale.ROOT)
        view.badge.isVisible = code != null

        // Only while native work runs; the button always shows then, so the flag takes effect.
        setKeepScreenOn(ui, (state.holdsNative || perch != null) && prefs[Prefs.KEEP_SCREEN_ON])
        updateDiscard(ui)
        updateLabel(ui)
        updateGlow(ui)
        describe(view, state, host.cleanupMode)
    }

    @MainThread fun setShown(show: Boolean) {
        val ui = ui ?: return
        val (view, params) = ui.button
        if (show == shown) return
        shown = show
        view.isVisible = show
        // Hidden but touchable, it would swallow taps meant for the app below.
        params.flags = if (show) params.flags and WindowParams.FLAG_NOT_TOUCHABLE.inv()
            else params.flags or WindowParams.FLAG_NOT_TOUCHABLE
        updateButtonLayout(ui)
        // A drag cut short by hiding would leave the window where the finger was, off its edge.
        if (!show && abandonPress()) moveButton(pressSpot)
        updateDiscard(ui)
        updateLabel(ui)
        // After the layout update, so the window is reported to TalkBack again.
        if (show && waitingAnnouncements.isNotEmpty()) handler.post(readWaitingAnnouncements)
    }

    @AnyThread fun showFeedback(text: String, durationMs: Long = 2000L) {
        handler.post {
            // Android's "Time to take action" setting may ask for longer; without it the time stays.
            val readingMs = DictationHost.readingMs(durationMs) {
                accessibility.getRecommendedTimeoutMillis(it, AccessibilityManager.FLAG_CONTENT_TEXT)
            }
            presentMessage(text, readingMs, speak = true)
        }
    }

    @AnyThread fun clearFeedback(text: String) {
        handler.post {
            if (messageText != text) return@post
            handler.removeCallbacks(hideMessage)
            fadeOutMessage()
        }
    }

    /** The microphone level for the budgie and the glow. */
    @MainThread fun setLevel(level: Float) {
        val ui = ui ?: return
        ui.budgie?.takeIf { it.isVisible }?.setLevel(level)
        if (glowing) for (glow in ui.glows) glow.view.setLevel(level)
    }

    /** Opens the Perch beside the button; false when there is no button window or the Perch's was refused. */
    @MainThread fun showPerch(menu: PerchMenu): Boolean {
        val ui = ui ?: return false
        val (view, params) = ui.perch
        // Once per opening: the safe area may have changed since the last placement.
        val safe = readScreen().safe
        val centre = buttonCentre(buttonSpot(ui))
        val prefs = Prefs.of(service)
        val scale = Perch.textScale(prefs[Prefs.PERCH_TEXT_PERCENT])
        val (mainWidth, besideWidth) = view.wantedWidths(menu, scale)
        val layout = Perch.layout(menu, mainWidth, besideWidth, centre.x, centre.y, safe, rightEdge, pxPerDp, scale)
        params.x = layout.window.left
        params.y = layout.window.top
        params.width = layout.window.width
        params.height = layout.window.height
        view.animate().cancel()
        val stepDp = Perch.stepDp(prefs[Prefs.PERCH_STEP_DP])
        val navigator = PerchNavigator(menu, px(stepDp.toFloat()), px(Perch.ENTER_DP), px(Perch.EXIT_DP))
        view.open(menu, layout, navigator, rightEdge)
        // It unfolds from the button.
        view.pivotX = if (rightEdge) layout.window.width.toFloat() else 0f
        view.pivotY = (centre.y - layout.window.top).toFloat()
        view.alpha = 0f
        view.scaleX = PERCH_SMALL
        view.scaleY = PERCH_SMALL
        if (!attachWindow(ui.perch)) {
            // Nothing invisible may be picked.
            view.clear()
            return false
        }
        perch = OpenPerch(navigator, safe)
        autoScroll = 0
        updateLabel(ui)
        view.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(perchMs(PERCH_OPEN_MS)).setInterpolator(OvershootInterpolator(1.2f)).start()
        return true
    }

    /** Closes the Perch without a choice; true if it was open. */
    @MainThread fun dismissPerch(): Boolean {
        if (perch == null) return false
        perch = null
        autoScroll = 0
        handler.removeCallbacks(autoScrollStep)
        ui?.perch?.view?.let {
            // Opening it again meanwhile cancels this, and with it the end action.
            it.animate().cancel()
            it.animate().alpha(0f).scaleX(PERCH_SMALL).scaleY(PERCH_SMALL).setDuration(perchMs(PERCH_CLOSE_MS))
                .setInterpolator(AccelerateInterpolator())
                .withEndAction {
                    it.clear()
                    detachWindow(it)
                }
                .start()
        }
        ui?.let(::updateLabel)
        return true
    }

    private fun perchMs(ms: Long): Long = if (BudgieView.animationsOn(service)) ms else 0L

    @MainThread fun setColors(colors: OverlayColors) {
        this.colors = colors
        val ui = ui ?: return
        for ((view, background) in listOf(
            ui.button.view.badge to rounded(colors.bubble, BADGE_CORNER_DP),
            ui.message.view to rounded(colors.bubble, MESSAGE_CORNER_DP),
            ui.cross to circle(colors.bubble),
        )) {
            view.background = background
            view.setTextColor(colors.onBubble)
        }
        ui.button.view.mark.background = circle(colors.bubble)
        ui.button.view.mark.imageTintList = ColorStateList.valueOf(colors.onBubble)
        render()
    }

    // --- Adding and removing the button ---

    /**
     * Adds the button window, or tries again later if Android refuses it (review §8.6). Only
     * [counted] tries (the first and the scheduled ones) move the backoff and the toast; a try
     * from a placement that fails leaves the scheduled one as it was.
     */
    private fun attachButton(counted: Boolean) {
        bindOverlayDisplay()
        pxPerDp = uiContext.resources.displayMetrics.density
        val stored = Prefs.of(service)[Prefs.BUTTON_SIZE_DP]
        buttonDp = OverlaySizes.buttonDp(stored)
        sizeScale = OverlaySizes.scale(stored)
        gesture = ButtonGesture(px(SLOP_DP.toFloat()))
        val view = buildButton(uiContext)
        val size = px(windowDp)
        // Hidden until the service decides, so "only while typing" doesn't flash it. Split touch:
        // a second finger elsewhere on the screen isn't held back by this window.
        val params = windowParams(
            size, size,
            WindowParams.FLAG_NOT_FOCUSABLE or WindowParams.FLAG_NOT_TOUCHABLE or WindowParams.FLAG_SPLIT_TOUCH,
        )
        view.visibility = View.GONE
        if (!windowCall("Adding the button") { windowManager.addView(view, params) }) {
            if (counted) {
                failedAdds++
                if (ButtonRetry.tellNow(failedAdds, toldUser)) {
                    toldUser = true
                    Toast.makeText(service, R.string.button_refused, Toast.LENGTH_LONG).show()
                }
                handler.postDelayed(retryAttach, ButtonRetry.delayMs(failedAdds))
            }
            return
        }
        handler.removeCallbacks(retryAttach)
        failedAdds = 0
        toldUser = false
        shown = false
        ui = buildSatellites(uiContext, Win(view, params))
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
        handler.removeCallbacks(reattach)
        handler.removeCallbacks(deferredPlace)
        handler.removeCallbacks(readWaitingAnnouncements)
        ringFill?.cancel()
        ringFill = null
        ringFading = false
        messageText = null
        perch = null
        handler.removeCallbacks(autoScrollStep)
        labelText = null
        ui?.let {
            it.ring.view.animate().cancel()
            it.message.view.animate().cancel()
            it.perch.view.animate().cancel()
            it.perch.view.clear()
            // Already gone (the service is being torn down) must not skip the rest.
            windowCall("Removing the button") { windowManager.removeView(it.button.view) }
        }
        for (view in attached.toList()) detachWindow(view)
        attached.clear()
        ui = null
        glowing = false
        shown = false
        keepScreenOn = false
        tapLabel = null
        holdLabel = null
        spokenActions = emptyList()
        actionsRead = false
        advertisedActions = emptyList()
        placedScreen = null
        failedAdds = 0
        toldUser = false
    }

    private fun buildButton(context: Context): OverlayButton {
        val face = ImageView(context).also {
            it.scaleType = ImageView.ScaleType.FIT_CENTER
            // Its shadow follows the circle it is drawn on.
            it.background = buttonFill
            it.elevation = px(3f)
            it.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val code = TextView(context).also {
            it.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f * sizeScale)
            it.setTypeface(it.typeface, Typeface.BOLD)
            it.setPadding(scaled(4), 0, scaled(4), 0)
            it.elevation = px(4f)
            it.visibility = View.GONE
            it.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val mark = ImageView(context).also {
            // The symbol's theme tint needs the app theme, which the service's context lacks.
            it.setImageDrawable(AppCompatResources.getDrawable(ContextThemeWrapper(context, R.style.Theme_PhoneWhisper), R.drawable.ic_sym_auto_awesome))
            val pad = scaled(MARK_PADDING_DP)
            it.setPadding(pad, pad, pad, pad)
            it.elevation = px(4f)
            it.visibility = View.GONE
            it.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val frame = OverlayButton(context)
        frame.face = face
        frame.badge = code
        frame.mark = mark
        frame.isClickable = true
        frame.setOnClickListener { host.onTap() }
        // At the screen edge the button lies in the back-gesture zone: a press on it is the button's.
        frame.addOnLayoutChangeListener { v, left, top, right, bottom, _, _, _, _ ->
            v.systemGestureExclusionRects = listOf(Rect(0, 0, right - left, bottom - top))
        }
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
        frame.addView(face, FrameLayout.LayoutParams(px(buttonDp), px(buttonDp), Gravity.CENTER))
        val wrap = FrameLayout.LayoutParams.WRAP_CONTENT
        frame.addView(code, FrameLayout.LayoutParams(wrap, wrap, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        frame.addView(mark, FrameLayout.LayoutParams(scaled(MARK_DP), scaled(MARK_DP), Gravity.TOP or Gravity.END))
        fillColor = null
        outlineColor = null
        buttonFill.setStroke(0, 0)
        faceIcon = 0
        faceTint = null
        return frame
    }

    // The glow's gravity names screen edges, which don't swap in a right-to-left language.
    @SuppressLint("RtlHardcoded")
    private fun buildSatellites(context: Context, button: Win<OverlayButton>): Attached {
        val ringSize = scaled(RING_DP)
        val ring = HoldRingView(context).also {
            it.visibility = View.INVISIBLE
            it.strokeScale = sizeScale
        }
        // No limits: the ring reaches past the screen edge and must stay centred on the button.
        val ringParams = windowParams(ringSize, ringSize, UNTOUCHABLE or unbounded())

        val cross = TextView(context).also {
            it.text = "✕"
            it.gravity = Gravity.CENTER
            it.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            it.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val discard = FrameLayout(context).also {
            // The circle is inset in its 48 dp window, so the ✕ and the button windows can touch.
            it.addView(cross, FrameLayout.LayoutParams(px(DISCARD_CIRCLE_DP), px(DISCARD_CIRCLE_DP), Gravity.CENTER))
            it.setOnClickListener { host.onDiscard() }
            it.accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = Button::class.java.name
                }
            }
            it.visibility = View.GONE
        }
        val discardParams = windowParams(px(DISCARD_TOUCH_DP), px(DISCARD_TOUCH_DP), WindowParams.FLAG_NOT_FOCUSABLE)

        val message = TextView(context).also {
            it.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            it.setPadding(px(16), px(10), px(16), px(10))
            it.visibility = View.GONE
            // TalkBack can't reach an untouchable window; the button announces the text instead.
            it.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val messageParams = windowParams(WindowParams.WRAP_CONTENT, WindowParams.WRAP_CONTENT, UNTOUCHABLE)

        // No limits: the margin around the lists may reach past the display.
        val perchParams = windowParams(0, 0, UNTOUCHABLE or unbounded())

        val label = TextView(context).also {
            it.setTextSize(TypedValue.COMPLEX_UNIT_SP, LABEL_TEXT_SP)
            it.setTypeface(it.typeface, Typeface.BOLD)
            it.setTextColor(context.getColor(R.color.budgie_cream))
            it.background = rounded(context.getColor(R.color.perch_menu), LABEL_CORNER_DP)
            it.setPadding(px(12), px(6), px(12), px(6))
            it.isSingleLine = true
            it.ellipsize = TextUtils.TruncateAt.END
            it.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val labelParams = windowParams(WindowParams.WRAP_CONTENT, WindowParams.WRAP_CONTENT, UNTOUCHABLE)

        val glows = EdgeGlowView.Edge.entries.map { edge ->
            // The depth is set each time the glow shows (updateGlow).
            val params = windowParams(
                width = WindowParams.MATCH_PARENT,
                height = WindowParams.MATCH_PARENT,
                // No limits, as the glow always had: the strips reach the very edge of the display.
                flags = UNTOUCHABLE or unbounded(),
            )
            params.gravity = when (edge) {
                EdgeGlowView.Edge.TOP -> Gravity.TOP
                EdgeGlowView.Edge.BOTTOM -> Gravity.BOTTOM
                EdgeGlowView.Edge.LEFT -> Gravity.LEFT
                EdgeGlowView.Edge.RIGHT -> Gravity.RIGHT
            }
            // The only windows that reach over the system bars and the cutout.
            params.layoutInDisplayCutoutMode = WindowParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            Win(EdgeGlowView(context, edge), params)
        }
        return Attached(
            button, Win(ring, ringParams), Win(discard, discardParams), cross, Win(message, messageParams),
            Win(PerchView(context), perchParams), Win(label, labelParams), glows,
        )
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

    /** FLAG_LAYOUT_NO_LIMITS on a secondary display can size the window to the main screen. */
    private fun unbounded(): Int = if (onDefaultDisplay) WindowParams.FLAG_LAYOUT_NO_LIMITS else 0

    private fun bindOverlayDisplay() {
        val display = OverlayDisplays.chosen(service, Prefs.of(service)[Prefs.BUTTON_DISPLAY])
        onDefaultDisplay = display.displayId == Display.DEFAULT_DISPLAY
        if (onDefaultDisplay) {
            uiContext = service
            windowManager = service.getSystemService(WindowManager::class.java)
        } else {
            uiContext = OverlayDisplays.windowContext(service, display)
            windowManager = uiContext.getSystemService(WindowManager::class.java)
        }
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

    /**
     * One window manager call, logged if it throws (the class only: the message may name window
     * tokens); false then. Android may refuse a window, or one may be gone already.
     */
    private inline fun windowCall(what: String, call: () -> Unit): Boolean = try {
        call()
        true
    } catch (e: RuntimeException) {
        Log.w(TAG, "$what failed: ${e.javaClass.simpleName}")
        false
    }

    /** True when [win]'s window is there now (added, or already there and updated). */
    private fun attachWindow(win: Win<*>): Boolean {
        if (win.view in attached) {
            updateAttached(win)
            return true
        }
        // A refused one is forgotten: the next time it shows, it is tried again.
        if (!windowCall("Adding an overlay window") { windowManager.addView(win.view, win.params) }) return false
        attached += win.view
        return true
    }

    private fun detachWindow(view: View) {
        if (attached.remove(view)) windowCall("Removing an overlay window") { windowManager.removeView(view) }
    }

    private fun updateAttached(win: Win<*>) {
        if (win.view in attached) windowCall("Updating an overlay window") { windowManager.updateViewLayout(win.view, win.params) }
    }

    private fun updateButtonLayout(ui: Attached) {
        try {
            windowManager.updateViewLayout(ui.button.view, ui.button.params)
        } catch (e: IllegalArgumentException) {
            // The window is gone: add it again, once, after the caller is done with this one.
            Log.w(TAG, "Updating the button failed: the window is gone")
            if (!handler.hasCallbacks(reattach)) handler.post(reattach)
        } catch (e: RuntimeException) {
            Log.w(TAG, "Updating the button failed: ${e.javaClass.simpleName}")
        }
    }

    // --- Placement ---

    private fun buttonSpot(ui: Attached): Spot = Spot(ui.button.params.x, ui.button.params.y)

    /** The centre of the button window at [spot]. */
    private fun buttonCentre(spot: Spot): Spot {
        val half = px(windowDp) / 2
        return Spot(spot.x + half, spot.y + half)
    }

    /** The ring's window, centred on the button at [button]. */
    private fun ringSpot(button: Spot, params: WindowParams): Spot {
        val centre = buttonCentre(button)
        return OverlayGeometry.centredOn(centre.x, centre.y, params.width, params.height)
    }

    /** The ✕ beside the button at [button], on the inner side. */
    private fun crossSpot(button: Spot, params: WindowParams): Spot =
        OverlayGeometry.besideSpot(button, px(windowDp), params.width, params.width, rightEdge)

    private fun WindowParams.moveTo(spot: Spot) {
        x = spot.x
        y = spot.y
    }

    /** Moves the button to [spot] (one IPC, only if it moved) and the shown satellites with it. */
    private fun moveButton(spot: Spot) {
        val ui = ui ?: return
        val params = ui.button.params
        if (params.x != spot.x || params.y != spot.y) {
            params.moveTo(spot)
            updateButtonLayout(ui)
        }
        if (ui.ring.view in attached) {
            ui.ring.params.moveTo(ringSpot(spot, ui.ring.params))
            updateAttached(ui.ring)
        }
        if (ui.discard.view in attached) {
            ui.discard.params.moveTo(crossSpot(spot, ui.discard.params))
            updateAttached(ui.discard)
        }
        if (ui.label.view in attached) {
            placeLabel(ui)
            updateAttached(ui.label)
        }
        if (ui.message.view in attached) positionMessage(ui, newText = false)
    }

    // --- Rendering ---

    private fun renderBudgie(ui: Attached, mode: BudgieView.Mode?, glyph: Int) {
        if (mode == null) {
            ui.budgie?.visibility = View.GONE
            return
        }
        val bird = ui.budgie ?: createBudgie(ui)
        val appearing = !bird.isVisible
        val changed = bird.mode != mode
        bird.mode = mode
        bird.glyphColor = glyph
        if (appearing) bird.visibility = View.VISIBLE
        if (appearing || changed) bird.reset()
    }

    /** Made when a state first needs it, between the button and the badge. */
    private fun createBudgie(ui: Attached): BudgieView {
        val bird = BudgieView(uiContext).also {
            it.inset = scaled(BUTTON_PADDING_DP).toFloat()
            it.elevation = px(4f)
            it.visibility = View.GONE
            it.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        ui.button.view.addView(bird, 1, FrameLayout.LayoutParams(px(buttonDp), px(buttonDp), Gravity.CENTER))
        ui.budgie = bird
        return bird
    }

    private fun setKeepScreenOn(ui: Attached, on: Boolean) {
        val params = ui.button.params
        if (on == keepScreenOn) return
        keepScreenOn = on
        params.flags = if (on) params.flags or WindowParams.FLAG_KEEP_SCREEN_ON
            else params.flags and WindowParams.FLAG_KEEP_SCREEN_ON.inv()
        updateButtonLayout(ui)
    }

    /** The ✕: attached, visible and touchable only in Retry while the button shows. */
    private fun updateDiscard(ui: Attached) {
        val (view, params) = ui.discard
        val state = host.state
        if (state is Dictation.Retry && shown) {
            view.contentDescription = if (state.payload is RetryPayload.Text) service.getString(R.string.discard_the_text) else service.getString(R.string.discard_the_recording)
            view.visibility = View.VISIBLE
            params.moveTo(crossSpot(buttonSpot(ui), params))
            attachWindow(ui.discard)
        } else {
            view.visibility = View.GONE
            detachWindow(view)
        }
    }

    /**
     * The style and language picked for this dictation, from the pick until the text is in, and with
     * [Prefs.BUTTON_STATE_WORDS] the state in words ([buttonLabel]).
     */
    private fun updateLabel(ui: Attached) {
        val state = host.state
        // The open Perch, in the same place, says it itself.
        val pick = host.pickLabel?.takeIf { state.holdsNative && perch == null }
        // The label's window is untouchable, so TalkBack can't reach it: the button reads the picks out.
        // The state needs no announcement: the button's description says it.
        if (pick != null && pick != labelText) announce(pick)
        labelText = pick
        val words = Prefs.of(service)[Prefs.BUTTON_STATE_WORDS]
        val text = if (perch == null) buttonLabel(state, host.cleanupThisDictation, host.pickLabel?.let(UiText::Raw), words)?.let(service::text) else null
        val view = ui.label.view
        if (text == null || !shown) {
            view.animate().cancel()
            detachWindow(view)
            return
        }
        if (view.text.toString() != text) view.text = text
        // The state and the picks together may need a second line.
        if (view.maxLines != (if (words) 2 else 1)) {
            view.isSingleLine = !words
            view.maxLines = if (words) 2 else 1
        }
        // It repeats the hot bar's picks, so it has the hot bar's text size.
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, LABEL_TEXT_SP * Perch.textScale(Prefs.of(service)[Prefs.PERCH_TEXT_PERCENT]))
        placeLabel(ui)
        val appearing = view !in attached
        if (appearing) view.alpha = 0f
        if (attachWindow(ui.label) && appearing) {
            // Once the Perch has mostly gone from the same place.
            view.animate().alpha(1f).setStartDelay(PERCH_CLOSE_MS / 2).setDuration(MESSAGE_FADE_IN_MS).start()
        }
    }

    private fun placeLabel(ui: Attached) {
        val (view, params) = ui.label
        view.maxWidth = ((placedScreen ?: return).safe.width * LABEL_MAX_WIDTH).toInt()
        val any = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        view.measure(any, any)
        val beside = OverlayGeometry.besideSpot(buttonSpot(ui), px(windowDp), view.measuredWidth, view.measuredHeight, rightEdge)
        // In Retry the ✕ takes the place beside the button: the label goes past it.
        val skip = if (ui.discard.view in attached) ui.discard.params.width else 0
        params.moveTo(Spot(if (rightEdge) beside.x - skip else beside.x + skip, beside.y))
    }

    /** The four edge strips, attached only while recording with the glow on. */
    private fun updateGlow(ui: Attached) {
        val prefs = Prefs.of(service)
        val want = host.state is Dictation.Recording && prefs[Prefs.EDGE_GLOW]
        val color = prefs.signalColor(recordingColor(host.cleanupThisDictation))
        for (glow in ui.glows) glow.view.setColor(color)
        if (want == glowing) return
        glowing = want
        val depth = px(OverlaySizes.glowDp(prefs[Prefs.EDGE_GLOW_WIDTH_DP]))
        for (glow in ui.glows) {
            glow.view.setLevel(0f)
            val along = glow.view.edge == EdgeGlowView.Edge.TOP || glow.view.edge == EdgeGlowView.Edge.BOTTOM
            glow.params.width = if (along) WindowParams.MATCH_PARENT else depth
            glow.params.height = if (along) depth else WindowParams.MATCH_PARENT
            if (want) attachWindow(glow) else detachWindow(glow.view)
        }
    }

    private fun describe(view: View, state: Dictation, mode: String) {
        val description = buttonDescription(state, mode)
        val tap = description.click?.let(service::text)
        val hold = description.longClick?.let(service::text)
        // Building them composes every style's prompt: only after a read, to compare; null is "not built".
        val actions = when {
            state !is Dictation.Idle && state !is Dictation.Recording -> emptyList()
            actionsRead -> host.spokenActions
            else -> null
        }
        val actionsChanged = tap != tapLabel || hold != holdLabel || actions != spokenActions
        if (actions != spokenActions) actionsRead = false
        tapLabel = tap
        holdLabel = hold
        spokenActions = actions
        view.contentDescription = service.text(description.text)
        // A new description is reported by the view itself; new actions alone are not.
        if (actionsChanged) view.sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
    }

    /** The actions of the last render, built now if nothing had read them. */
    private fun actions(): List<PerchPick> = spokenActions ?: host.spokenActions.also { spokenActions = it }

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
            actionsRead = true
            advertisedActions = actions()
            advertisedActions.forEachIndexed { i, pick ->
                if (i < ACTION_IDS.size) info.addAction(AccessibilityAction(ACTION_IDS[i], service.text(Perch.actionLabel(pick))))
            }
        }

        override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean {
            if (ACTION_IDS.indexOf(action) < 0) return super.performAccessibilityAction(host, action, args)
            val pick = spokenActionPick(action, ACTION_IDS, advertisedActions, actions()) ?: return false
            return this@ButtonOverlay.host.onSpokenAction(pick)
        }
    }

    /** Reads [text] out through the button window, or once it shows again: a hidden view drops it. */
    private fun announce(text: String) {
        val ui = ui
        if (ui != null && shown) {
            @Suppress("DEPRECATION")
            ui.button.view.announceForAccessibility(text)
            return
        }
        if (waitingAnnouncements.size >= MAX_WAITING_ANNOUNCEMENTS) waitingAnnouncements.removeFirst()
        waitingAnnouncements.addLast(text to SystemClock.uptimeMillis())
    }

    private fun flushAnnouncements() {
        val ui = ui ?: return
        if (!shown) return
        val now = SystemClock.uptimeMillis()
        // Old news is left out; the rest goes as one announcement, so none cuts off another.
        val fresh = waitingAnnouncements.filter { now - it.second <= ANNOUNCEMENT_KEEP_MS }.joinToString(" ") { sentence(it.first) }
        waitingAnnouncements.clear()
        if (fresh.isEmpty()) return
        @Suppress("DEPRECATION")
        ui.button.view.announceForAccessibility(fresh)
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
                    if (gesture.isActive && i >= 0) pressMove(event.getRawX(i), event.getRawY(i))
                }
                MotionEvent.ACTION_UP -> if (gesture.isActive) {
                    // The last finger up: ours, unless it lifted before (then the press is over).
                    val i = event.findPointerIndex(pointerId).coerceAtLeast(0)
                    // A tap goes through performClick, as TalkBack's double tap does.
                    if (pressUp(event.getRawX(i), event.getRawY(i))) view.performClick()
                }
                // The first finger lifting ends the press, wherever the others are.
                MotionEvent.ACTION_POINTER_UP -> {
                    val i = event.actionIndex
                    if (!gesture.isActive || event.getPointerId(i) != pointerId) return false
                    if (pressUp(event.getRawX(i), event.getRawY(i))) view.performClick()
                }
                MotionEvent.ACTION_CANCEL -> if (gesture.isActive) {
                    // Android sends no later up after a cancel. Close the Perch with no pick.
                    pressCancel()
                }
                // Only the first finger counts.
                else -> return false
            }
            return true
        }
    }

    private fun pressDown(x: Float, y: Float) {
        val ui = ui ?: return
        handler.removeCallbacks(holdFired)
        // The safe area once per press, never per move: it is an IPC.
        pressScreen = readScreen()
        pressSpot = buttonSpot(ui)
        pressY = y
        val state = host.state
        gesture.down(x, y, state::class)
        idleHold = false
        holdMs = OverlaySizes.holdMs(Prefs.of(service)[Prefs.HOLD_MS])
        handler.postDelayed(holdFired, holdMs)
        startRing(holdRingColor(state, host.cleanupMode)?.takeIf { host.controlsDictation }?.let(Prefs.of(service)::signalColor))
    }

    private fun pressMove(x: Float, y: Float) {
        when (val step = gesture.move(x, y)) {
            is GestureStep.DragTo -> {
                if (step.started) {
                    handler.removeCallbacks(holdFired)
                    stopRing()
                }
                val safe = pressScreen?.safe ?: return
                moveButton(OverlayGeometry.dragSpot(pressSpot, step.dx, step.dy, safe, px(windowDp)))
            }
            is GestureStep.Track -> trackPerch(step.dx, step.dy)
            else -> Unit
        }
    }

    /** Ends the press at ([x], [y]); true when it was a tap, which the caller clicks. */
    private fun pressUp(x: Float, y: Float): Boolean {
        val step = gesture.up(x, y, host.state::class)
        endPress()
        when (step) {
            is GestureStep.Release -> releasePerch(step.dx, step.dy)
            is GestureStep.Drop -> drop(step.dx, step.dy)
            else -> Unit
        }
        return step == GestureStep.Tap
    }

    private fun pressCancel() {
        val step = gesture.cancel()
        endPress()
        when (step) {
            is GestureStep.Release -> releasePerch(null, null)
            GestureStep.RestoreDrag -> moveButton(pressSpot)
            else -> Unit
        }
    }

    /** Up and cancel: the scheduled hold goes, the ring stops, a placement held back runs. */
    private fun endPress() {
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
        val dragged = gesture.isDragging
        if (gesture.isActive) stopRing()
        pointerId = MotionEvent.INVALID_POINTER_ID
        gesture.abandon()
        handler.removeCallbacks(holdFired)
        idleHold = false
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
        val window = px(windowDp)
        val dropped = OverlayGeometry.dragSpot(pressSpot, dx, dy, screen.safe, window)
        val position = OverlayGeometry.droppedPosition(dropped, screen.safe, window)
        // Saved for the orientation of the press, then snapped to its edge.
        Prefs.of(service).edit { putButtonPosition(screen.landscape, position) }
        rightEdge = position.rightEdge
        moveButton(OverlayGeometry.buttonSpot(screen.safe, position, window, px(EDGE_MARGIN_DP)))
    }

    // --- The Perch ---

    /** The thumb is ([dx], [dy]) from where it went down. */
    private fun trackPerch(dx: Float, dy: Float) {
        val open = perch ?: return
        perchY = dy
        if (open.navigator.move(if (rightEdge) -dx else dx, dy)) perchMoved(open)
        // A button near a corner leaves the thumb no room: at the screen's end the list goes on by itself.
        val near = px(Perch.AUTO_SCROLL_DP)
        val y = pressY + dy
        val direction = if (y < open.safe.top + near) -1 else if (y > open.safe.bottom - near) 1 else 0
        if (direction == autoScroll) return
        autoScroll = direction
        handler.removeCallbacks(autoScrollStep)
        if (direction != 0) handler.postDelayed(autoScrollStep, Perch.AUTO_SCROLL_START_MS)
    }

    private fun scrollPerchOn() {
        val open = perch ?: return
        if (autoScroll == 0) return
        if (open.navigator.nudge(autoScroll, perchY)) perchMoved(open)
        // Also at the end of a list: the thumb may go on to the other one from here.
        handler.postDelayed(autoScrollStep, Perch.AUTO_SCROLL_STEP_MS)
    }

    private fun perchMoved(open: OpenPerch) {
        val navigator = open.navigator
        ui?.perch?.view?.follow(navigator)
        haptics.play(Haptic.TICK)
        // The Perch's window is untouchable, so Android doesn't report it to TalkBack: the button speaks.
        if (accessibility.isTouchExplorationEnabled) {
            announce(
                service.text(navigator.description()),
            )
        }
    }

    /** At the up event's offset from the down point, or without a choice (null) for a cancel. */
    private fun releasePerch(dx: Float?, dy: Float?) {
        val idle = idleHold
        idleHold = false
        val open = perch
        if (open != null) {
            if (dx != null && dy != null && open.navigator.move(if (rightEdge) -dx else dx, dy)) perchMoved(open)
            val pick = if (dx != null) open.navigator.pick() else null
            dismissPerch()
            host.onPerchRelease(pick)
            return
        }
        // The hold opened no Perch: a real up still starts the idle hold recording; a cancel starts nothing.
        // During a recording a failed open changes nothing, and the recording goes on.
        if (!idle) return
        host.onPerchRelease(if (dx != null) PerchPick(null) else null)
    }

    // --- The hold ring ---

    private fun startRing(color: Int?) {
        val view = ui?.ring?.view ?: return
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
        val ui = ui ?: return
        val (view, params) = ui.ring
        params.moveTo(ringSpot(buttonSpot(ui), params))
        view.alpha = 1f
        view.progress = 0f
        view.visibility = View.VISIBLE
        attachWindow(ui.ring)
        // The animator's own easing, which the ring always had: slow at both ends.
        ringFill = ValueAnimator.ofFloat(0f, 1f).also {
            it.duration = holdMs - HOLD_RING_DELAY_MS
            it.addUpdateListener { animation -> view.progress = animation.animatedValue as Float }
            it.start()
        }
    }

    private fun stopRing() {
        handler.removeCallbacks(showRing)
        val view = ui?.ring?.view ?: return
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
        val view = ui?.ring?.view ?: return
        view.visibility = View.INVISIBLE
        view.alpha = 1f
        view.progress = 0f
        detachWindow(view)
    }

    // --- Messages ---

    /** [speak]: read it out too; a message shown again after a rebuild was read already. */
    private fun presentMessage(text: String, durationMs: Long, speak: Boolean) {
        val ui = ui ?: return
        val view = ui.message.view
        view.text = text
        view.animate().cancel()
        handler.removeCallbacks(hideMessage)
        if (view !in attached) view.alpha = 0f
        view.visibility = View.VISIBLE
        positionMessage(ui, newText = true)
        attachWindow(ui.message)
        view.animate().alpha(1f).setDuration(MESSAGE_FADE_IN_MS).start()
        messageText = text
        if (durationMs == DictationHost.UNTIL_CLEARED) {
            messageEndsAt = durationMs
        } else {
            messageEndsAt = SystemClock.uptimeMillis() + durationMs
            handler.postDelayed(hideMessage, durationMs)
        }
        // The message window is untouchable, so TalkBack can't reach it: the button reads it out.
        if (speak) announce(text)
    }

    /**
     * Puts the message above the ring, or below it near the top, in the safe area of the press
     * while one is in progress. It is measured again for new text, or when the screen's width
     * changed (a turn); otherwise a move only places it.
     */
    private fun positionMessage(ui: Attached, newText: Boolean) {
        val (view, params) = ui.message
        val safe = (pressScreen?.takeIf { gesture.isActive } ?: placedScreen ?: readScreen().also { placedScreen = it }).safe
        val margin = px(EDGE_MARGIN_DP)
        if (newText || safe.width != messageMeasuredFor) {
            messageMeasuredFor = safe.width
            view.maxWidth = (safe.width * MESSAGE_MAX_WIDTH).toInt()
            view.measure(
                View.MeasureSpec.makeMeasureSpec((safe.width - 2 * margin).coerceAtLeast(0), View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            )
        }
        val at = OverlayGeometry.feedbackSpot(
            buttonCentreY = buttonCentre(buttonSpot(ui)).y,
            ringPx = scaled(RING_DP),
            gapPx = px(MESSAGE_GAP_DP),
            marginPx = margin,
            safe = safe,
            rightEdge = rightEdge,
            width = view.measuredWidth,
            height = view.measuredHeight,
        )
        params.moveTo(at)
        updateAttached(ui.message)
    }

    private fun fadeOutMessage() {
        val view = ui?.message?.view ?: return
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

        /** Room for the button's shadow, added to its size to give its window. */
        const val SHADOW_ROOM_DP = 12
        /** Around the budgie, still or animated, at the default size; a larger button scales it. */
        const val BUTTON_PADDING_DP = 8
        /** Around the other glyphs (retry): they stay 24 dp at the default size. */
        const val GLYPH_PADDING_DP = 10
        /** The sparkle of a cleanup recording, in the window's top end corner. */
        const val MARK_DP = 16
        const val MARK_PADDING_DP = 2
        const val OUTLINE_DP = 2
        /** Between the button window (and the messages) and the safe area's edges. */
        const val EDGE_MARGIN_DP = 8
        /** A wobble below this, as |dx| + |dy|, doesn't move the button. */
        const val SLOP_DP = 10
        /** The hold ring's window at the default button size: the ring's diameter. */
        const val RING_DP = 128
        /** Between the ring and a message. */
        const val MESSAGE_GAP_DP = 8
        const val MESSAGE_CORNER_DP = 16
        const val BADGE_CORNER_DP = 8
        const val MESSAGE_MAX_WIDTH = 0.8f
        /** The minimum touch target; the visible circle inside it is smaller. */
        const val DISCARD_TOUCH_DP = 48
        const val DISCARD_CIRCLE_DP = 36

        const val HOLD_RING_DELAY_MS: Long = 150
        const val RING_CONFIRM_MS: Long = 400
        const val RING_FADE_MS: Long = 150
        const val MESSAGE_FADE_IN_MS: Long = 120
        const val MESSAGE_FADE_OUT_MS: Long = 180
        const val PERCH_OPEN_MS: Long = 220
        const val PERCH_CLOSE_MS: Long = 140
        /** The Perch grows from, and shrinks to, this share of its size. */
        const val PERCH_SMALL = 0.5f
        const val LABEL_CORNER_DP = 15
        const val LABEL_TEXT_SP = 12f
        const val LABEL_MAX_WIDTH = 0.6f

        /** Announcements kept while the button is hidden, and how long they stay worth reading. */
        const val MAX_WAITING_ANNOUNCEMENTS = 3
        const val ANNOUNCEMENT_KEEP_MS: Long = 30_000
        val SENTENCE_ENDS = setOf('.', '!', '?', '…', ':')

        const val UNTOUCHABLE = WindowParams.FLAG_NOT_FOCUSABLE or WindowParams.FLAG_NOT_TOUCHABLE

        /** One per possible action, [Perch.MAX_ACTIONS]. */
        val ACTION_IDS = intArrayOf(
            R.id.overlay_action_0, R.id.overlay_action_1, R.id.overlay_action_2, R.id.overlay_action_3,
            R.id.overlay_action_4, R.id.overlay_action_5, R.id.overlay_action_6, R.id.overlay_action_7,
            R.id.overlay_action_8, R.id.overlay_action_9, R.id.overlay_action_10, R.id.overlay_action_11,
            R.id.overlay_action_12, R.id.overlay_action_13, R.id.overlay_action_14, R.id.overlay_action_15,
        )
    }
}

/**
 * The button's window, holding its [face] and language [badge]. Lint wants a view with a touch
 * listener to override [performClick].
 */
private class OverlayButton(context: Context) : FrameLayout(context) {
    // Set by buildButton: a constructor taking them would trip Lint's ViewConstructor check.
    lateinit var face: ImageView
    lateinit var badge: TextView
    lateinit var mark: ImageView

    // The touch listener calls it for a tap; TalkBack's double tap arrives here too.
    override fun performClick(): Boolean {
        return super.performClick()
    }
}
