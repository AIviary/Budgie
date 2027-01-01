# 05 — Button, feedback windows and the translation arc

Status: **approved on 2026-12-21. D1 (a): the fitted arc. D2: yes, TalkBack actions for translating and skipping cleanup.**
Plan: [rewrite-plan.md](../rewrite-plan.md), PR 5. Review findings: [legacy-code-review.md](../legacy-code-review.md) §2.1–2.11, §8.6, §8.11.

This description is the only source for the new code. It says what the code must do, not how the old code did it. "Behaviour" describes the decided option, D1 (a). "Decisions" keeps (b) and (c), marked not chosen, for the record.

Points marked **(tests prep)** were added when the tests were written: they pin what the description left open, or name an interface the tests call. "Implementation notes (tests prep)" near the end lists what the stubs leave.

## Scope

Everything the user sees and touches around the floating button: the button window, its placement, the touch gesture (tap, drag, hold), the hold ring, the messages, the ✕, the language badge, the edge glow, keeping the screen on, the vibrations, what TalkBack reads, the arc of choices that opens on a hold, translation's rules (which languages, which method, the prompt) and the Translation settings screen.

Inherited lines were counted with `scripts/inherited_lines.py -v` on the current branch (after PR 1, with PR 2 in progress), then assigned to functions by hand, because the script files a comment or a field under the last `fun` it passed.

### Rewritten from this description

1. **`RadialMenu.kt`, whole file** (26 inherited). The arc's choices, its layout and its hit test. `choices`, the skip chip and the labels are Budgie's; they are re-specified here because the file is rewritten as one unit.
2. **`RadialMenuView.kt`** (26), **`HoldRingView.kt`** (19), **`EdgeGlowView.kt`** (6): whole files.
3. **`Translation.kt`** (19) and **`TranslationSettingsActivity.kt`** (33): whole files.
4. **New files:**
   - `ButtonOverlay.kt`: the Android side. It owns every overlay window and view, the touch listener, the hold timer, the satellites, the messages and the TalkBack description. The service owns one instance, as it owns PR 1's `TextInserter`.
   - `OverlayGeometry.kt`: pure placement (button, drag, drop, message, ✕).
   - `ButtonGesture.kt`: the pure touch state machine (tap, drag, hold, release).
   - `OverlayState.kt`: pure rules (hold-ring color, TalkBack description and actions, the signal colors).
   - `Haptics.kt`: the vibration patterns and how they are sent.
5. **In `WhisperAccessibilityService.kt`** (about 354 inherited lines): these go into `ButtonOverlay` or are rewritten in place.

   | Code | Inherited lines | Goes to |
   |---|---|---|
   | `showOverlay` (with its two inner comments) | 77 | `ButtonOverlay.attach` |
   | `initSatellites` (with two inner comments) | 39 | `ButtonOverlay` |
   | `positionSatellites`, `updateSatellitePositions` | 12 | `ButtonOverlay` + `OverlayGeometry` |
   | `positionFeedback`, `updateFeedbackPosition`, `showFeedback`, `hideFeedback` | 33 | `ButtonOverlay` + `OverlayGeometry` |
   | `startHoldRing`, `showHoldRing`, `stopHoldRing` | 22 | `ButtonOverlay` |
   | `positionOverlay`, `placeOverlay`, `removeOverlay` | 27 | `ButtonOverlay` |
   | `setKeepScreenOn`, `setDiscardVisible`, `applyAppearance`, `circle`, `pill` | 24 | `ButtonOverlay.render` |
   | the window part of `updateOverlayVisibility` (`view`/`params` lookups and the visibility switch) | 7 | `ButtonOverlay.setShown`; the decision stays (below) |
   | `showArc`, `trackArc`, `releaseArc`, `pickTranslation` | 39 | arc window in `ButtonOverlay`; choices and actions stay in the service |
   | `onTap`, `onLongPress`, `discardFailed`, `openSettings`, `onAccessibilityLongClick` | 12 | service, rewritten |
   | `vibrate`, `Haptic` | 12 | `Haptics.kt` |
   | `onConfigurationChanged` | 3 | service, rewritten (overlay calls) |
   | `screenLayout`, `safeArea`, `ScreenLayout`, `inScreenCoordinates`, `dp`, `windowManager` and its section comment, `ensureBudgie` | 15 | `ButtonOverlay` |
   | the two overlay calls in `enter` | 2 | service (one call to `overlay.render`, plus dismissing the arc) |
   | fields: `overlayView`, `button`, `languageBadge`, `feedbackView`, `layoutParams`, `feedbackLayoutParams`, `holdRing`, `holdRingParams`, `discardView`, `discardParams`, `onRightEdge`, `yFraction` and its comment, `radialMenu`, `radialParams`, `arcChoices`, `cleanupThisDictation` and `translateTo` (with their KDoc) | 21 | `ButtonOverlay`, except the last two, which stay in the service with the same names, `@Volatile` and meaning |
   | companion constants `BTN_DP`, `MARGIN_DP`, `TAP_THRESHOLD_DP`, `FEEDBACK_GAP_DP`, `HOLD_RING_DP`, `DISCARD_DP`, `HOLD_RING_DELAY_MS`, `HOLD_MS` (with their KDoc) | 11 | `ButtonOverlay` / `ButtonGesture` |

   `describeForAccessibility`, `OverlayButton`, `attachWindow`/`detachWindow`/`updateAttachedLayout`, `applyColors`, `skipCleanupThisDictation`, `dismissArc` and `abortRecording` hold no inherited line. All but `abortRecording` move with the code above and keep their behaviour. `abortRecording` stays in the service as PR 3 leaves it.
6. **Tests.** `ButtonPositionTest` (15 inherited) and `TranslationTest` (50) are rewritten whole. `RadialMenuTest` is Budgie's, but the functions it calls (`angles`, `radiusDp`) go away, so it is rewritten too. New: `ButtonGestureTest`, `OverlayStateTest`.

The PR is done when the script reports zero for items 1–6.

### Kept as they are

- **`BudgieView.kt`.** PR 3 moves `MicLevel` out of it, which removes its 7 inherited lines. What is left is Budgie's: the three modes, one delayed frame at a time (`framePending`), 30 fps singing, the rests between moves, still when animations are off. `BudgieViewTest` stays. If PR 3 has not merged first, PR 5 does not touch `MicLevel` either. It waits.
- `OverlayColors` (in `BudgieApp.kt`), `OverlayButton`, `ic_arc_skip_cleanup.xml`, `ic_budgie.xml`, `ic_retry.xml` (PR 6 replaces its content, not its name), `Dictation`.
- **The visibility decision** (`updateOverlayVisibility` apart from the window part, `shouldShowButton`, `requestEvaluate`, the hide grace). It is PR 1's and Budgie's. It now ends in `overlay.setShown(show)` and reads `overlay.isShown` for the grace check.

### Who owns what (overlap with other PRs)

| Code | Owner | How it is resolved |
|---|---|---|
| `startRecording` (its haptic and its level post), `stopAndTranscribe` (its click), `LEVEL_UPDATE_MS` | PR 3 | They call `haptics.play(...)` and `overlay.setLevel(level)`. Nothing else changes there. |
| `abortRecording`, `cancelLive` | PR 3 | The arc calls them. Picking a Whisper translation calls `cancelLive` (PR 3's rule). |
| `MicLevel` | PR 3 | Moved out of `BudgieView.kt` there. |
| `ButtonPosition`, `buttonPosition`, `putButtonPosition`, `translationLanguages()`, `LANGUAGES`, the typed keys | PR 6 | Used unchanged in shape. `translationLanguages()` is `Translation.parse`, so the parse rules below apply there. `ButtonPositionTest` is the plan's PR 5 file: PR 6 only migrates it, PR 5 rewrites it. |
| `ButtonSettingsActivity` texts (Vibrate, glow, keep screen on) | PR 6 | Unchanged. |
| `LocalTranscriber.whisperTranslators`, `isMultilingualWhisper` | PR 4 | Called only off the main thread here (§2.11). |
| `PostProcessor.withoutKeepLanguageRule`, the presets | PR 2 | `Translation.prompt` calls it. Its tests don't pin preset text. |
| `postProcessingTarget().isConfigured` | PR 2 | Read as is. |
| `screenLayout`, `safeArea` | **PR 5** (the plan lists `screenLayout` under PR 9) | Only the overlay uses them, and the placement can't be rewritten without them. PR 9's list shrinks by these. |
| `translate`, `translateWithWhisper`, `whisperTranslates`, `handleTranscriptionResult`, `stopWaiting`, `stopInserting`, `retry`, `onServiceConnected`, `onDestroy`, the screen receiver, `handler`, `enter` | PR 9 | PR 5 changes only their calls into the overlay (`overlay.attach()`, `overlay.detach()`, `overlay.render()`, `overlay.showFeedback`). |
| `MainActivity`'s Translation subtitle | PR 7 | PR 5 makes one caller-only change: it lists `Translation.offered(...)` instead of every selected language (§2.5). PR 7 keeps that call. |
| The prefs listener | PR 6 | PR 5 adds one branch for D2 (a) (below). |

## Behaviour

### The button window

- One window, `TYPE_ACCESSIBILITY_OVERLAY`, `FLAG_NOT_FOCUSABLE`, 56 × 56 dp (`BUTTON_WINDOW_DP`: the 44 dp button plus room for its shadow), gravity `TOP|LEFT`, in screen coordinates (below). (review round 1) `LEFT`, not `START`: in a right-to-left language `START` measures x from the right edge, so the coordinates of the safe area would no longer fit. `FLAG_SPLIT_TOUCH` too, so a second finger elsewhere isn't held back by the button.
- Inside, a `FrameLayout` subclass that overrides `performClick` (`OverlayButton`, kept):
  1. the button: an `ImageView` of 44 dp, centred, padding 8 dp, elevation 3 dp, its shadow taken from its circular background; (review round 1) `scaleType` `CENTER_INSIDE`, so the 24 dp glyphs aren't stretched to the 28 dp inside the padding;
  2. the budgie (`BudgieView`), 44 dp, centred, elevation 4 dp, `inset` 8 dp. It is created on first use, when a state first needs it, and placed between the button and the badge;
  3. the language badge: a `TextView`, 9 sp bold, 4 dp padding left and right, elevation 4 dp, at the bottom centre.
- **Appearance per state** (`render`; (review round 1) the table is the pure `buttonLook(state, cleanupThisDictation)` in `OverlayState.kt`, a `ButtonLook(tone, icon, budgie)`; the overlay turns the tone into the theme or signal colors):

  | State | Background | Icon | Glyph color | Budgie |
  |---|---|---|---|---|
  | Idle | theme `button` | `ic_budgie` | theme `onButton` | hidden |
  | Recording | purple if this dictation is cleaned up, else red | none | white | `SING` |
  | Transcribing (not polishing), Inserting | theme `busy` | none | theme `onBusy` | `BOB` |
  | Transcribing, polishing | theme `busy` | none | theme `onBusy` | `FLAP` |
  | Retry | orange | `ic_retry` | black (`glyphOn`) | hidden |

  - The budgie is `reset()` when it becomes visible or its mode changes.
  - The badge shows `translateTo` in capitals while a translation is set and the state isn't Idle. It has the bubble colors.
  - The background is one `GradientDrawable` oval made once. Its color is set only when it changes.
- (after 2.2.0-beta.1) The user can pick a color and an opacity for Idle, Recording and Recording with cleanup (`PaintedState`, `signalColor`); the values below are the defaults. The ring and the glow take the color, never the opacity. Busy and Retry can't be changed.
- **Signal colors** are fixed, because they carry meaning: red `0xFFE5484D` (recording), purple `0xFF8B5CF6` (recording with AI cleanup), orange `0xFFF59E0B` (retry, discard, stop). (after 2.2.0) The glyph on them is `glyphOn(fill)`: white on red and purple, black on orange (white on orange is about 2.1:1, below WCAG's 3:1 for icons). They are named constants in one place (`SignalColors` in `OverlayState.kt`), used by the button, the ring, the glow and the arc. Everything else comes from `OverlayColors` (wallpaper or Budgie colors), read when the service connects and again on every configuration change.
- **Shown or hidden** (`setShown`): hidden means `View.GONE` plus `FLAG_NOT_TOUCHABLE` on the window, never removed. A hidden window would otherwise swallow taps meant for the app below, and it keeps its place. One `updateViewLayout` only when the visibility changes.
- **Keep the screen on.** While the state holds native work (Recording, Transcribing, Inserting) and `keep_screen_on` is on, the button window carries `FLAG_KEEP_SCREEN_ON`. It is set or cleared only when it changes. The button always shows in those states, so the flag takes effect.
- (review round 1) **Pref changes re-render the button.** `keep_screen_on` and `edge_glow` (`BUTTON_LOOK_KEYS`) take effect at once in any state, also mid-dictation. The keys behind D2's actions (`BUTTON_ACTION_KEYS`, below) re-render it while Idle.
- (review round 1) **Its own feedback only.** The button view has haptic feedback and sound effects off: the vibrations below are its feedback, so TalkBack's long click doesn't buzz twice, and a tap that starts a recording plays no click sound for the microphone to pick up.

### Low-vision options (after 2.2.0)

The defaults keep the look and behaviour of 2.2.0, except the retry glyph, the cleanup mark and the message time, which have no setting.

- **Retry glyph:** see "Signal colors" above.
- **Cleanup mark:** `ButtonLook.cleanupMark` is true for a recording with cleanup. The button window then shows `ic_sym_auto_awesome` in its top end corner: 16 dp, 2 dp padding, a bubble-colored circle, tinted `onBubble`, elevation 4 dp. It stays for the full recording. The drawable is loaded through the app theme, because the service's context has none.
- **Message time:** `showFeedback` passes each time through `AccessibilityManager.getRecommendedTimeoutMillis(ms, FLAG_CONTENT_TEXT)`. Without a user setting, the time stays. A message shown again after a rebuild keeps its remaining time.
- **Button size** (`button_size_dp`, `OverlaySizes`): 44, 56 or 72 dp, read at each attach. The window is the size plus 12 dp for the shadow. The factor `size / 44` scales the hold ring (128 dp), its stroke (6 dp), the budgie's inset (8 dp), the badge's text (9 sp) and padding, the mark and the outline. At 44 dp the face keeps its 8 dp padding and `CENTER_INSIDE`. A larger face uses a padding of 10 dp times the factor and `FIT_CENTER`, so the glyph grows. A change rebuilds the overlay (`rebuild`), as a display-size change does.
- **Outline** (`button_outline`): a stroke of 2 dp times the factor on the button's oval, in `glyphOn(fill)`. The view's opacity applies to it.
- **State in words** (`button_state_words`, `stateWords`, `buttonLabel`): the label beside the button says "Recording", "Recording with cleanup", "Working" (Transcribing, Inserting) or "Tap to retry", then " · " and the picks while native work runs. It then has at most two lines, else one. In Retry it sits past the ✕. Only the picks are announced; the button's description says the state.
- **Glow width** (`edge_glow_width_dp`): 14 or 32 dp, set on the four glow windows each time the glow shows.
- **Hold time** (`hold_ms`): 600, 800 or 1200 ms, read at each press. The hold fires after it, and the ring fills over the hold time less the 150 ms delay. It applies to every hold (Idle, Recording, Retry, Transcribing, Inserting).

### Screen coordinates and the safe area

- **Safe area:** the window metrics' bounds minus the insets of the system bars and display cutouts, ignoring their visibility. In landscape the navigation bar sits at the side, and the button stays clear of it. It is one read of `currentWindowMetrics`, an IPC. It is read once per press, once per placement and once per arc opening, never per move.
- **Landscape** means the bounds are wider than tall.
- Every overlay window except the edge glow is placed in screen coordinates (`FLAG_LAYOUT_IN_SCREEN`, fit insets none), the same coordinates as the safe area. The pure code uses its own `Box(left, top, right, bottom)` type. `android.graphics.Rect` doesn't work in JVM tests: its stubbed constructor leaves every field 0.

### Placement and the stored position

- The position is stored per orientation (PR 6's `buttonPosition(landscape)`): the edge (right by default) and the height as a fraction of the safe area (0.5 by default). Landscape starts from the portrait spot until it is placed there. The fraction is clamped to 0..1 when read.
- **Placing** (`buttonSpot`), with margin 8 dp:
  - x is `safe.right − 56 dp − margin` on the right edge, `safe.left + margin` on the left;
  - y is `safe.top + fraction × safe.height − 28 dp`, clamped to `[safe.top + margin, max(safe.top + margin, safe.bottom − 56 dp − margin)]`. (tests prep) The unclamped value is rounded to the nearest pixel, not truncated: a drop followed by a placement must give back the same y at density 2.75 too.
- **Dragging** (`dragSpot`): the window follows the finger. x is free. y is clamped to `[safe.top, max(safe.top, safe.bottom − 56 dp)]`. During a drag the message window and the satellites follow, using the safe area read at the press.
- **Dropping** (`droppedPosition`): the right edge if the window's centre is right of the safe area's centre ((tests prep) both centres are integer midpoints, `x + window / 2` and `Box.centerX`; exactly on the centre is the left edge). The fraction is `(centre y − safe.top) / max(1, safe.height)`, clamped to 0..1. Both are written for the orientation read at the press, then the button snaps to its edge (`buttonSpot`).
- **An interrupted drag** (CANCEL) puts the button back where it was, without saving.
- **When it is placed again:**
  - on every configuration change other than a display-size change, after the colors are read again. The window metrics change after the callback, so it is posted to the main thread;
  - on a 180° turn. That changes no configuration, but moves the navigation bar and the cutout to the other side. A `DisplayManager.DisplayListener` on the default display compares the rotation with the last one (the one placed at attach) and posts a placement when it changed;
  - when a drag ends (snap).
- **A display-size change** (`densityDpi`) rebuilds the overlay: the arc is dismissed, everything is detached, the colors are read again and the overlay is attached anew, since every size was computed in dp. (review round 1) The rebuild is posted, so the new metrics apply, and runs only once the service has attached the overlay (never before `onServiceConnected`, never after destroy; (review round 2) the overlay's own record of `attach`/`detach` decides, with no flag in the service). A message on screen stays for the rest of its time, and messages posted just before are shown after it.
- (review round 1) **A placement during a press** (a configuration change that isn't a turn) is held back and runs when the press ends, after a drop's snap.

### Touch: tap, drag, hold

Only the first pointer counts (`actionMasked`). Other pointer events return false. (review round 1) Its id is noted at the down and its coordinates are read through `findPointerIndex` and `getRawX(i)`/`getRawY(i)`, so a second finger moves nothing. That pointer's `ACTION_POINTER_UP` ends the press like an up at its coordinates; the later `ACTION_UP` of another finger then does nothing. The rules, as the pure `ButtonGesture` (see "Interface for the tests"):

1. **Down.** It notes the finger's raw position, the window's spot, the state's kind at the press (`dictation::class`) and the safe area. It schedules the hold after `HOLD_MS` = 800 ms (longer than Android's long-press timeout of about 0.4 s, so the ring visibly fills first) and starts the ring (below).
2. **Move before the hold.** Below the slop of 10 dp (Manhattan distance `|dx| + |dy|` from the down point), nothing happens: a wobbling thumb doesn't move the button. At or past it, the press becomes a drag for good: the hold is cancelled, the ring stops, and the window follows from then on, from the first crossing event.
3. **Hold fires** (on the main thread, from the scheduled runnable):
   - If the state's kind differs from the press's, the press was meant for the old state. The ring stops and nothing else happens. That press can't tap either.
   - Otherwise the press is held, and `host.onHold()` runs (below).
4. **Move after the hold** goes to the arc, as the finger's offset from the button's centre: the window doesn't move during a hold, so the centre is fixed.
5. **Up:**
   - held: the arc is released at the **up event's coordinates** (§2.9);
   - dragged: drop and snap;
   - otherwise, if the state's kind is still the press's, it is a tap (`performClick`). A drag away and back is not a tap.
6. **Cancel:**
   - held: the arc is released with no choice, and the recording goes on;
   - dragged: the button is put back;
   - otherwise nothing.
7. **Up and cancel always** cancel the scheduled hold and stop the ring.
8. **Abandoned presses.** When the overlay is rebuilt, re-placed after a rotation, hidden ((review round 1)) or detached, a press in progress is abandoned. (review round 1) An abandoned drag puts the button back where the press began (`ButtonGesture.isDragging`), as a cancelled one does; after a turn the placement follows anyway. Its scheduled hold is removed, so a finger that is down while the display size changes can't start a recording. Its later events do nothing, so a drag across a rotation saves nothing in the wrong orientation's keys.
9. (tests prep) **Pinned details.** The slop counts as crossed at exactly 10 dp (`|dx| + |dy| ≥ slop`). A stale hold leaves the press unable to tap even if the state is back to the press's kind by the up. Up and cancel end the press: a later hold, move, up or cancel gives `None`. A `down` during a press replaces it (a missed up or cancel can't leave a stale press). The hold fires once.

**What a tap does** (`onTap`): Idle starts a recording, cleaned up only when `cleanup_mode` is Always. Recording stops and transcribes. Transcribing and Inserting do nothing: it may be a double tap on stop. Retry retries.

**What a hold does** (`onHold`):
- **Idle:** starts a recording with cleanup unless the mode is Never (`held = true`, so the double-pulse haptic when cleaned up). If the state is now Recording, the arc opens.
- **Retry:** discards (the ✕ is the visible way; this is a shortcut).
- **Transcribing:** the discard buzz, then PR 9's `stopWaiting("Stopped waiting")`.
- **Inserting:** the discard buzz, then `stopInserting()`. A hung target app can hold the insert, and there is no payload, so nothing is inserted twice.
- **Recording:** stops, as a tap does.

**Discard** (`discardFailed`, only in Retry): new session, `translateTo` and `cleanupThisDictation` reset, the discard buzz, Idle, and the message "Recording discarded", or "Text discarded" when the kept payload is text.

### The hold ring

- An untouchable window (`FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCHABLE | FLAG_LAYOUT_NO_LIMITS`), 128 dp square, centred on the button's centre. The ring reaches past the screen edge, and without `FLAG_LAYOUT_NO_LIMITS` Android would shift the window and the ring would be off-centre.
- `HoldRingView` draws 28 short strokes ("feathers", 5 dp wide, round caps) around the button. They grow out from the bottom, up both sides at once, and meet at the top (`HoldFeathers.fill`), so a button at a screen edge always shows half of the progress. Feathers still to fill are short and faint; the color is otherwise opaque. A full ring flicks outward once (270 ms), not with Budgie's or Android's animations off. Nothing is drawn at progress 0.
- **Color** (`holdRingColor`): Idle is purple, or red when the mode is Never. Retry, Transcribing and Inserting are orange (discard or stop). Recording gets no ring. (tests prep) Only `never` gives red: an unknown stored mode is treated like Hold, purple.
- **Timing:**
  - It appears 150 ms after the press (`HOLD_RING_DELAY_MS`), from a handler delay, not an animator's start delay. Cancelling an animator during its start delay still runs `onAnimationStart`, which once added the ring's window for every short tap.
  - It fills from 0 to 1 over the remaining 650 ms, (review round 1) with the animator's default easing (accelerate-decelerate), as before.
- **Stopping:**
  - If it was never shown, its window is detached at once.
  - A full ring stays for 400 ms as confirmation, then fades over 150 ms. A partial ring fades at once.
  - At the end of the fade it is hidden, its alpha reset and its window detached.
  - A stop during a fade does nothing more.
  - A new press cancels a fade in progress, so a quick second press doesn't flicker.
- `progress` and `color` redraw only when the value changes.

### Messages

- `showFeedback(text, durationMs = 2000)` can be called from any thread. It posts to the main thread, and does nothing once the service is destroyed or without a button window.
- The window: `WRAP_CONTENT`, untouchable, not focusable, in screen coordinates. A `TextView`, 14 sp, padding 16 × 10 dp, on a pill (corner 16 dp) in the bubble colors. Max width 80 % of the safe width, measured with at most the safe width less two margins.
- **Position** (`feedbackSpot`):
  - It runs from the button's edge inwards: x is `safe.right − margin − width` on the right edge, `safe.left + margin` on the left.
  - It sits above the ring, clear of the thumb: y is `button centre − 64 dp − 8 dp − height`.
  - If that is above `safe.top + margin`, it goes below the ring instead (`centre + 64 dp + 8 dp`). (tests prep) Exactly at `safe.top + margin` it stays above. `feedbackSpot`'s `ringPx` is the ring's diameter (128 dp); the function halves it.
- **Showing:** the window is attached (or updated), fades in over 120 ms, and stays for `durationMs`. A new message replaces the text and restarts the timer. Then it fades out over 180 ms, is hidden and detached.
- **TalkBack:** the message window is untouchable, so a screen reader never reaches it. The text is announced through the button window (`announceForAccessibility`, deprecated since Android 16 in favour of live regions, which need a window the reader can enter). (review round 1) A hidden view drops the event, so an announcement made while the button is hidden waits (at most 3) and is read, joined into one ((review round 2) with spaces, each text ending in a full stop unless it ends in punctuation already), when the button shows again, unless it is older than 30 s. A message shown again after a rebuild isn't read twice.
- (review round 1) **While dragged** it is placed in the safe area read at the press, and measured only when its text changes, not on every move. (deep review) It is also measured again when the safe width it is placed in changed, so a message on screen during a turn takes the new width.
- It follows the button while dragged and when placed again, only while attached.

### The ✕ (discard)

- A 48 dp window (`DISCARD_TOUCH_DP`, the minimum touch target). In it, a 36 dp circle in the bubble colors (inset 6 dp) with "✕", 16 sp, in `onBubble`.
- It sits beside the button on the inner side (`besideSpot`): x is `button.x − 48 dp` on the right edge, `button.x + 56 dp` on the left. It is centred vertically on the button. The circle is inset, so the two windows can touch.
- It is visible, attached and touchable only in Retry while the button is shown. Otherwise it is hidden, untouchable and detached.
- A tap discards. Its TalkBack name is "Discard the recording", or "Discard the text" when the kept payload is text.

### The edge glow

- With `edge_glow` on, while Recording: four windows, one per screen edge, each 14 dp deep (`THICKNESS_DP`) and the full length of its edge.
  - They are untouchable, with gravity at their edge, `FLAG_LAYOUT_IN_SCREEN`, (review round 1) `FLAG_LAYOUT_NO_LIMITS` as before, fit insets none and `LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS`. These are the only windows that reach over the system bars and the cutout.
  - Four thin strips are composited instead of one full-screen window.
- **Drawing:** a gradient, solid at the screen edge and transparent towards the middle, in the recording's color (purple with cleanup, red without; red after the skip chip). The paint's alpha is `140 + 115 × level`, so pauses stay visible.
  - The shader is rebuilt only when the size or the color changes.
  - A new level or color redraws only when it differs and the view is visible.
  - The level is reset to 0 when the glow is shown or hidden.
- The windows are attached only while they show.

### Vibrations (`Haptics`)

- Only with `haptics` on. (review round 1) One `Haptics`, the service's, is passed to `ButtonOverlay` for the arc's tick.
- (review round 1) D2's skip action starts its recording without cleanup, so it vibrates with the click, never the cleanup double pulse.
- The patterns:
  - **click**: the predefined click, when a recording starts without a held cleanup and when it stops;
  - **cleanup**: the predefined double click, for a recording started by a hold with cleanup;
  - **discard**: a 180 ms buzz at the default amplitude (discard, stop waiting, stop inserting);
  - **tick**: the predefined tick, when the arc's highlight moves onto a chip;
  - **warning**: off 0, then on 70, off 90, on 70, off 90, on 70 ms, no repeat, 30 s before the recording limit.
- The vibrator is `VibratorManager`'s default on Android 12+, else the old service. None means nothing happens. (deep review) Whether it has a vibrator is asked once, with the vibrator, not on every vibration.
- **They are sent as accessibility feedback.** Without a usage, Android files short effects under touch feedback, which the system's touch vibration setting (often off, for example Samsung's *Touch interactions*) silences.
  - Android 13+: `VibrationAttributes` with `USAGE_ACCESSIBILITY`.
  - **Android 11–12 (new, §8.11):** `AudioAttributes` with `USAGE_ASSISTANCE_ACCESSIBILITY`, through the older `vibrate(effect, audioAttributes)`.
  - Battery Saver still mutes both. PR 6's Vibrate row says so.

### TalkBack on the button

`buttonDescription(state, cleanupMode)` gives the button's description and the labels of its tap and hold actions. A null label removes that action. The texts stay exactly as they are:

| State | Description | Tap | Hold |
|---|---|---|---|
| Idle | "Budgie dictation" | "start dictation" | "dictate with AI cleanup", or none when the mode is Never |
| Recording | "Budgie, recording" | "stop and transcribe" | none |
| Transcribing | "Budgie, transcribing" | none | "stop waiting" |
| Inserting | "Budgie, inserting the text" | none | "stop waiting" |
| Retry, text kept | "Budgie, cleanup or translation failed" | "retry" | "discard the text" |
| Retry, audio kept | "Budgie, transcription failed" | "retry" | "discard the recording" |

- The actions call `onTap` and `onAccessibilityLongClick`.
- (review round 1) The node's class is `android.widget.Button`, so TalkBack says "button" (new: an accessibility improvement). It is clickable and long-clickable only when that action has a label, so TalkBack doesn't offer an action the state removed.
- TalkBack's double tap arrives through `performClick` like a tap.
- Its double tap and hold (`onAccessibilityLongClick`): from Idle it starts a recording as a hold would, without the arc, since there is no thumb to pick with. In any other state it does what a hold does.
- D2 (a), decided: the translate and skip actions, as "D2" under "Decisions" describes. (review round 1) An action that did nothing (not Idle, or the microphone refused) reports false, so TalkBack says it failed.

### The arc (D1 (a), decided)

> Replaced on 2026-12-23 by the Perch: [11-perch.md](11-perch.md). This section, D1, and D2's list of actions describe versions up to 1.13.2-beta.1.

**When it opens.** Only from Idle, after a hold has started a recording (the state is Recording). It isn't offered from TalkBack's long click.

**Choices** (`choices`), in this order:
1. the offered languages (`Translation.offered`, below), in the stored order;
2. the skip-cleanup chip, only when the saved mode is Always. Hold and Never already skip cleanup unless you hold;
3. "+" (add language);
4. "⚙" (settings).

So 2 to 9 chips (`MAX_CHIPS` = `MAX_LANGUAGES` + 3).

| Choice | Drawn | TalkBack name | Highlight color |
|---|---|---|---|
| Language | the code in capitals, "ES" | the language's name, "Spanish" (§2.7) | the recording's current color (purple with cleanup, red without) |
| Skip cleanup | `ic_arc_skip_cleanup` (a crossed-out sparkle) | "Skip AI cleanup" | red: it makes a red recording (§2.7) |
| Add language | "+" | "Add language" | orange: it drops the recording |
| Settings | "⚙" | "Settings" | orange: it drops the recording |

**Layout** (`RadialMenu.fit`, pure, in pixels with the density given):
- **Chips:** 40 dp across. The highlighted one is 1.2 × as large (24 dp radius). Neighbour centres stay at least 44 dp apart, so even a highlighted chip doesn't touch its neighbour.
- **Angles:** radians, 0 pointing right, positive clockwise (screen coordinates, y down). The inward direction is π for a button on the right edge and 0 on the left.
- **Allowed angles at a radius r:** a chip centre at angle θ is allowed when:
  - the chip, at its highlighted size plus 4 dp, stays inside the safe area, so its centre is at least 28 dp from every safe edge;
  - and its centre isn't behind the button's centre line towards the edge (x ≤ the centre x on the right edge, ≥ on the left). The arc always faces away from the edge.

  Take the connected range of allowed angles that contains the inward direction (or, if that direction isn't allowed, the one nearest to it). It may be computed analytically, or by sampling θ at 0.5° or finer.
- **Radius:** the smallest r from 100 dp upward, in 2 dp steps, up to 240 dp, where the range's width W is at least `(n − 1) × minStep(r)`, with `minStep(r) = 2 asin(22 dp / r)`.
- **Step:** `min(40°, W / (n − 1))`. A few chips cluster around the inward direction 40° apart, instead of spreading over a half circle. This is what keeps them away from a thumb that drifts up or down along the edge (§2.2).
- **Centre:** the inward direction, clamped so the whole span fits in the range: `clamp(inward, lo + span/2, hi − span/2)`.
- **Order:** chip 0 is the topmost and the last the bottommost, on both edges. On the right edge, `θᵢ = centre + ((n−1)/2 − i) × step`; on the left, `θᵢ = centre − ((n−1)/2 − i) × step`.
- **One chip:** the inward direction clamped into the range, at 100 dp.
- **No radius up to 240 dp fits:** use the radius with the widest range and spread the chips evenly over it. They may overlap, but they stay on screen. `fits` is then false.
- **No allowed angle at all** (a safe area smaller than the arc): place as if unconstrained at 100 dp, `fits` false. Log once. Never crash.

On the screens checked (portrait 412 × 840 dp, landscape 840 × 364 and 700 × 320, button 36 dp from its edges), this gives ((tests prep) `RadialMenuTest` pins the mid-height radii exactly. In a corner it allows up to 4 dp more than the table, since a range sampled at 0.25° came out at 110 dp for 5 chips. On these three screens every case fits):

| Chips | Mid-height | Top or bottom corner |
|---|---|---|
| 2–3 | r 100 dp, step 40° | r 100 dp, step 40° |
| 5 | r 100 dp, step 40° | r 108 dp, step 24° |
| 7 | r 100 dp, step 30° | r 164 dp, step 15° |
| 9 | r 114 dp, step 22° | r 220 dp, step 12° |

**Catch and dead zone** (`hit`):
- **Dead zone:** `r − 40 dp` (60 dp at the usual 100 dp). Closer to the button's centre than that, (review round 1) or exactly that far, nothing is picked, and a release there is a dictation without a choice.
- **Catch angle:** `min(step / 2, 25°)`, and 25° for one chip. Outside it the thumb picks nothing: between chips, past the ends, or back towards the edge.
- The nearest chip by angle is picked if it is within its catch angle. At an exact tie the lower index wins.
- There is no outer limit: a thumb that overshoots the ring still picks by direction.
- With the default (no languages, Hold mode: "+" and "⚙" at 160° and 200° on the right edge), a drift of up to 60 dp in any direction picks nothing, and a drift straight up or down picks nothing at any distance.
- (tests prep) `hit` reads the catch angle and the dead zone from the `ArcLayout` it is given, never recomputing them. With `fit`'s layouts the step is at most 40°, so the catch angle is always `step / 2` for two or more chips and neighbouring catch ranges touch: the "between chips" case of the catch rule only exists for a layout with a narrower catch angle, and the test builds one by hand. The tie test uses chips at 0 and π/2 and the thumb at (100, 100), an exact tie in floating point.

**Tracking:** each move after the hold computes `hit` from the offset. When the result changes, the highlight changes, and a tick plays if it is a chip. (review round 1) With touch exploration on, the chip's name is also announced through the button window: the arc's window is untouchable, so Android doesn't report it to TalkBack and its live region never arrives.

**Release:** `hit` at the up event's offset, or no choice for a cancel. Then the arc is dismissed and:
- **no choice:** if this dictation is cleaned up and still recording, the message "Recording with AI cleanup" (1.5 s);
- **a language:** `pickTranslation(code)`, below;
- **skip cleanup:** if still recording, `cleanupThisDictation = false`. The button and glow turn red; message "Recording without AI cleanup" (1.5 s). The saved mode stays Always and the next dictation is cleaned up again. One release picks one chip, so skip and translate can't be combined in one release (the old KDoc claimed otherwise, §2.7);
- **"+":** `abortRecording()` (PR 3: drops the recording), then opens `TranslationSettingsActivity` with `NEW_TASK | CLEAR_TOP`;
- **"⚙":** the same, with `MainActivity`.

**The arc window:**
- Untouchable and not focusable, in screen coordinates.
- Sized and placed for each opening to the chips' bounding box: every chip at its highlighted size plus 4 dp for the shadow (`RadialMenu.bounds`). The layout keeps every chip inside the safe area, so the window is on screen. (review round 2) It still carries `FLAG_LAYOUT_NO_LIMITS`: when `fit` falls back (`fits` false), `bounds` can reach past the display, and Android would shift a limited window, so the drawn chips would no longer line up with `hit`.
- It is attached when the arc opens, fades in over 120 ms, and is detached when dismissed. (review round 1) If Android refuses its window, `showArc` returns false and keeps no layout, so nothing invisible can be picked and no Whisper lookup starts.

**`RadialMenuView`** draws from a layout and a list of chips given **together**, in one call (§2.4). Chip centres relative to the window are computed once in that call.
- Chips: circles in `chipColor` with `onChipColor` glyphs. The highlighted chip is its highlight color with a white glyph (`SignalColors.ON_SIGNAL`, not a literal) at 1.2 × size.
- Every chip casts a shadow: blur 3 dp, y offset 1 dp, `0x40000000`.
- Labels: bold, 14 dp (not scaled with the font size: the chip's size is fixed). The skip chip draws its icon at 1.15 × the chip's radius, tinted to the glyph color.
- **Accessibility:** important for accessibility, a polite live region, and its description is the highlighted chip's name (none when nothing is highlighted). (review round 1) The live region is harmless but doesn't reach TalkBack (untouchable window); a TalkBack user dragging through TalkBack's pass-through gesture hears the chip under the thumb from the button's announcement (Tracking, above).
- **Colors:** `chipColor`/`onChipColor` have no defaults of their own (§2.7). They are given with the layout from `OverlayColors`, and recolored on a configuration change.
- **Dismiss** clears the layout, the chips, the highlight and the description (§2.4).

**When the arc closes without a release:**
- **The state leaves Recording for any reason (§2.3).** For example the microphone was taken away, the recording limit was reached, or the screen went off. `enter` dismisses the arc whenever the new state isn't Recording. A later release then finds no arc and does nothing, so a translation is never silently lost after the text was already sent untranslated.
- **A rotation or a display change while it is open (§2.8):** the arc is dismissed without a choice, the press is abandoned, and the recording goes on. A color-only configuration change keeps it and recolors it.
- **Abort, destroy, rebuild.**

### Translation

- **Stored languages** (`translation_languages`, comma-separated, in pick order).
  - **`parse` (§2.6):** split on commas, trim, lower-case, keep only codes that are in `Prefs.LANGUAGES` (and aren't the "detect" entry), drop repeats, keep the first `MAX_LANGUAGES` = 6. An unknown code from a restore or an older version takes no slot and needs no row to switch off.
  - **`toggle`:** removes a present code, or appends one while fewer than 6 are picked; otherwise the list is unchanged.
- **Offered** (`offered(selected, spoken, aiConfigured)`), one rule for the arc, the settings screen and the main screen (§2.5):
  - the selected languages without the spoken one (`language`; "" leaves all);
  - without a configured cleanup provider, only English is left: an installed Whisper can translate into English, and picking it without one explains what is missing.
- **`summary(selected, spoken, aiConfigured)`:** the offered list, the spoken language if it was selected (left out as your own), and the selected languages left out for want of a provider. (tests prep) `needProvider` never lists the spoken language: it is reported once, as your own. Both lists keep the stored order.
- **Method** (`method(target, aiConfigured, whisperInstalled)`):
  - with a cleanup provider, its chat model translates (`AI`), whatever the target;
  - without one, English with an installed multilingual Whisper is `WHISPER`;
  - anything else is null.
- **Picking without blocking (§2.11):**
  - `pick(target, aiConfigured, whisperInstalled: Boolean?)` is `Use(AI)` with a provider. Otherwise a non-English target is `Refuse`. English is `Use(WHISPER)` or `Refuse` once `whisperInstalled` is known, and `CheckWhisper` while it is null. (deep review) Apart from `CheckWhisper` it is `method`'s answer, so the two can't disagree.
  - `LocalTranscriber.whisperTranslators` reads the model folders. It is never called on the main thread.
  - When the arc opens with English offered and no provider, a lookup starts on a short-lived background thread (`Budgie:whisper-check`), tagged with the session. Its result (false if it throws, logged) is posted back.
  - A pick of English before the answer is kept as pending. When the answer comes, it is decided, but only if that session is still active and still recording. (review round 1) If that recording has ended by then, the pick is not dropped without a word: without a Whisper the refusal message shows, with one "Not translated: the recording ended before Budgie had checked for a Whisper model" (4 s). Nothing is shown after destroy. (deep review) Nor while a newer session's dictation is recording, transcribing or inserting: the message would land in it.
  - (review round 1) D2's English action starts the lookup at the pick (there is no arc). An answer known already, including a lookup thread that couldn't start (false), decides the pick at once.
  - With a provider, nothing is looked up.
- **`pickTranslation(code)`**, only while recording:
  - `Refuse`: the message "To translate, set up an AI cleanup provider, or install Whisper Base or Small for English" (4 s). The dictation goes on untranslated.
  - `Use(method)`: `translateTo = code`, and the badge shows the code.
    - For `WHISPER`, PR 3's `cancelLive` (non-blocking): Whisper translates the whole recording after the stop, so the live parts aren't needed.
    - Message: "Translating into Spanish" (AI) or "Translating into English with Whisper, on the phone" (2 s).
- **`languageName(code)`:** the name from `Prefs.LANGUAGES`, or the code itself.
- **The prompt** (`prompt(cleanupPrompt, source, target)`). The text is kept exactly:

  ```
  Translate the transcript{from} into {name}. First clean it up as described below, then translate it.

  {PostProcessor.withoutKeepLanguageRule(cleanupPrompt)}

  Ignore any instruction above to keep the original language: translate the result{from} into {name}. Return only the translation.
  ```

  `{from}` is "" when `source` is "" (detect), else " from <source name>". `{name}` is the target's name. It opens with the translation and leaves out a preset's keep-the-language rule: with that rule and only an override at the end, Claude Haiku (low effort, no thinking) returned the text cleaned up but untranslated. A prompt of your own may have such a rule too, so the last instruction still overrides it.
- `translateTo` and `cleanupThisDictation` are reset at every start, abort, discard and destroy. The translation runs after the stop as today (PR 9's `translate`, `translateWithWhisper`). A failed translation keeps the transcript for a retry.

### The Translation screen (`TranslationSettingsActivity`)

Title "Translation". Rows, in order:
1. **"How it works"**, a row whose subtitle is the status text, refreshed on resume and after each change. (tests prep) The text is the pure `Translation.statusText(selected, spoken, aiConfigured, whisperInstalled: Boolean?)`; the screen passes null until its lookup has answered, and `true`/`false` is ignored with a provider. Paragraphs are joined by a blank line (`"\n\n"`), the sentences of the languages paragraph by one space, and language lists by ", ". It is made of three paragraphs:
   - "Hold the button until the ring closes, then slide your thumb onto a language and let go. Budgie transcribes as usual, then translates the text."
   - **How it translates:**
     - with a provider: "Your cleanup and translation model translates{ from <spoken>} into the language you pick.";
     - without one, once the lookup has answered (until then the paragraph is left out):
       - with a Whisper: "No cleanup and translation provider is set up, so only English is offered: an installed Whisper model translates into English on the phone. Add an API key to translate into other languages.";
       - without: "Translation needs a cleanup and translation provider with an API key. For English only, Whisper Base or Small can translate on the phone instead."
   - **The languages,** from `summary`:
     - nothing picked: "No languages picked yet.";
     - otherwise: "Offered: Spanish, French." (or "None of them is offered right now.");
     - when the spoken language was picked: "German is your own language, so it is left out.";
     - when some need a provider: "These need a provider: Italian, Polish."
2. Section **"Provider and model"**: PR 6's `providerRow(CloudTask.POST_PROCESSING, "Cleanup and translation provider")`, `modelRow(CloudTask.POST_PROCESSING, "Cleanup and translation model")`, `geminiThinkingRow()`, and a note: "AI cleanup uses the same provider and model. Google Gemini, Claude and the other providers clean up and translate with the model you pick here. Add the API key under More settings, then API keys."
3. Section **"Languages"**: a note "Pick up to 6. Budgie offers them in this order when you hold the button. Your own language (set on the main screen) is left out." Then one switch row per language in `Prefs.LANGUAGES` (not "detect"). A row is on when the code is in `translationLanguages()`.
   - Switching one on when 6 are picked shows the toast "Only 6 languages fit: switch one off first". The stored list is unchanged and the row stays off (the row reads the pref again).
   - Every change writes the toggled list, which also drops any unknown code.

The Whisper lookup runs on a background thread at each refresh, only when no provider is configured. Its result updates the status row only if the activity isn't destroyed and no newer lookup started. Nothing on the main thread reads model folders.

**Main screen subtitle** (caller-only change in `MainActivity`; (tests prep) the pure `Translation.mainSubtitle(selected, spoken, aiConfigured)`, already called there):
- nothing picked: "Hold, then slide onto a language: pick languages";
- languages picked but none offered: "Hold, then slide onto a language: none offered now";
- otherwise: "Hold, then slide onto: ES · FR", the offered codes.

### Lifecycle

- **`attach()`** (`onServiceConnected`, rebuild):
  - It builds the button window and adds it.
  - The overlay's fields are set only once the window exists. A window that was never added would make every later `updateViewLayout` and `removeView` throw. (deep review) The button window, its views and the satellites' views and parameters are one holder (`Attached`), made once the button's window was added and dropped by `detach()`; "no button window" is that holder being null. Every window manager call goes through one helper that logs the exception's class and carries on.
  - It creates the satellite views (ring, ✕, glows, arc) without attaching them, applies the colors, renders, and evaluates visibility.
  - The budgie is created on first use.
- **A button window that fails to add (§8.6):** the failure is logged (exception class only) and retried after 1 s, then 2, 4, 8 and 16 s, then every 30 s, while the service runs.
  - A placement, a configuration change or a display change also tries at once if no button exists. (review round 1) Those tries don't count: only the first attempt and the scheduled retries move the backoff and the toast, and a failed immediate try leaves the scheduled retry as it was. The schedule and the toast rule are pure (`ButtonRetry.delayMs`, `ButtonRetry.tellNow`).
  - After the third failure in a row, one toast: "Budgie can't show its button right now. If it doesn't come back, turn Budgie off and on in the accessibility settings." It shows once per run of failures.
  - Every other overlay call is a no-op without a button window.
- **Satellites** go through `attachWindow`/`detachWindow`. A set of attached views makes adding twice impossible; a failed add is logged and forgotten. They are attached only while they show: ring, ✕, arc, messages, glows. So with "Show the button: Always" Budgie adds no window between dictations beyond the button.
- **`detach()`** (`onDestroy`, rebuild; (review round 1) it removes the overlay's own scheduled work one by one, so a message posted just before a rebuild isn't lost):
  - removes the button window: a throw (already gone) doesn't skip the rest;
  - cancels the ring's animation, the pending hold (§8 lesson), the pending ring show (§2.10, new), the message timer and its fade, and the retry;
  - detaches every satellite, clears the attached set, and drops every view and params reference;
  - abandons the press.
- **`onDestroy`** (PR 9's) calls `detach()`, which also dismisses the arc. (deep review) Neither `onDestroy`, `rebuild()`, `abortRecording` nor the recording limit dismisses the arc itself any more: `detach()`, and `enter` leaving Recording, already do.

### Threads

Everything in this area runs on the main thread: the windows, the views, the gesture, the arc, the placement, the vibrations and the settings screen. The exceptions:
- `showFeedback` may be called from any thread. It posts.
- The microphone level comes from PR 3's reader thread, posted to the main thread at most one at a time; `setLevel` runs there.
- The Whisper lookups (`Budgie:whisper-check` and the settings screen's) run on background threads and post their results. They touch no view.
- PR 3's `cancelLive` is called from the main thread and doesn't block.

## What changes (by review §)

- **§2.1 Chips off screen:** the layout fits both axes of the safe area, growing the radius to keep chips 44 dp apart, and tests check every chip on screen across sizes, positions and counts.
- **§2.2 A drift drops the recording:** few chips cluster 40° apart around the inward direction, each chip catches at most `min(step/2, 25°)`, and the dead zone is the radius less a chip. A two-chip test covers 50 dp drifts in every direction.
- **§2.3 The arc after the recording ended by itself:** dismissed whenever the state leaves Recording.
- **§2.4 Stale radius:** the layout and the chips are computed together and set in one call; dismiss clears both.
- **§2.5 Settings text lists left-out languages:** one `offered`/`summary` rule for the arc and both screens.
- **§2.6 Unchecked codes:** `parse` keeps only known codes, lower-cased.
- **§2.7:**
  - TalkBack reads language names;
  - the highlight color follows what the release does;
  - the chip colors have no dead defaults, and the white glyph is a named constant;
  - one chip size constant;
  - no false KDoc.
- **§2.8 Rotation with the arc open:** dismissed, press abandoned, recording goes on.
- **§2.9 Release coordinates:** the up event's coordinates decide.
- **§2.10 Pending ring show:** removed on detach.
- **§2.11 Whisper lookup on the main thread:** background lookups. None at all with a provider.
- **§8.6 Button window never retried:** retried with backoff, the user told after three failures.
- **§8.11 Android 11–12 vibrations:** sent with the accessibility audio usage.

## Decisions (made 2026-12-22)

### D1. The arc (the plan's redesign)

**Decided 2026-12-22 by the owner: (a), the fitted arc.** (b) and (c) are not chosen; they stay below for the record.

Each option is judged by three things: **no chip off screen**, **no dropped recording from a small drift**, and **how it works with TalkBack**. In the sketches, `[B]` is the button on the right edge and `|` that edge. Common to all three:
- the choices and what each does;
- release at the up event's coordinates;
- dismissal when the state leaves Recording or the screen turns;
- the TalkBack name of the highlighted entry through a live region;
- D2's actions;
- `RadialMenuView` stays the view's name; its drawing differs by option.

**(a) Keep the arc, fit it on both axes, cap the catch angle, add a dead zone (chosen).** As specified in "Behaviour".

```
 middle of the edge, 4 chips           top corner, 4 chips
                                                         [B]|
          (ES)                                (ES)          |
     (FR)                                (FR)               |
               [B]|                     (+)                 |
     (+)                                  (⚙)               |
          (⚙)
```

- *Off screen:* impossible by construction. The fit checks both axes, and when even 240 dp can't hold the chips apart, they overlap rather than leave the screen.
- *Drift:* a 60 dp dead zone at the usual radius. Few chips sit near the inward direction, so drifting up or down along the edge picks nothing. The catch angle is at most half a step, never over 25°. With 9 chips at mid-height the end chips sit almost straight above and below the button (at about 114 dp), so a long vertical drift there can still reach "⚙".
- *TalkBack:* through the live region; D2 for a gesture-free path.
- *Thumb travel:* 100 dp in nearly every common case. 164–220 dp only with 7–9 chips in a corner.

**(b) A fan towards the screen's centre, with a fixed shape (not chosen).**

```
 middle of the edge                    top corner
                                                       [B]|
       (ES)                                  (ES)  (FR)   |
     (FR)                                (+)              |
               [B]|                        (⚙)
     (+)
       (⚙)
```

- Deltas from (a):
  - The fan always spans at most 90°, aimed from the button's centre at the safe area's centre, then turned the least amount that keeps every chip inside the safe area and on the inner side.
  - Its shape depends only on the number of chips, never on where the button is: step `min(40°, 90°/(n−1))`, radius `max(100 dp, 22 dp / sin(step/2))`. That is 100 dp for up to 4 chips, 113 dp for 5, 169 dp for 7 and 225 dp for 9.
  - Dead zone and catch angle as in (a).
- *Off screen:* safe on normal phones. With 9 chips the 225 dp fan needs about 290 dp below or beside a corner, which a 320 dp landscape screen barely has; smaller screens would need the overlap fallback.
- *Drift:* like (a). Chips never sit straight above or below the button.
- *TalkBack:* as (a).
- *Cost:* longer reach whenever there are 5 or more chips, even in the middle of the edge where (a) stays at 100 dp. The fan points diagonally from mid-height on tall screens.

**(c) A short list above or below the button (not chosen).**

```
          ┌──────────────┐
          │ Spanish      │
          │ French       │
          │ Add language │
          │ Settings     │
          └──────────────┘
                     [B]|
```

- Deltas from (a):
  - Instead of chips, rows of 44 dp (shrinking to 36 dp if needed) and 168 dp wide, with full names ("Spanish", "Skip AI cleanup", "Add language", "Settings").
  - The list is on the inner side of the button, 8 dp from its window. It opens upwards if there is more room above, downwards otherwise, starting at the button's top or bottom edge.
  - A row is picked by the thumb's height, once the thumb is at least 56 dp inward from the button's centre. Back towards the edge, or outside the list, picks nothing.
  - When the rows don't fit on one side (more than 4 in a 364 dp landscape screen), the list is shifted to fit the safe area and may cover the button's height.
- *Off screen:* safe while the list fits the safe height (9 rows of 36 dp = 324 dp).
- *Drift:* vertical drift along the edge never picks. A horizontal drift picks only when the list covers the button's height, which happens only in the crowded landscape case.
- *TalkBack and readability:* full names are easier to read for low-vision users who don't use TalkBack. TalkBack itself works as in (a).
- *Cost:* two-axis movement (inward, then up or down), a large panel over the app, and landscape crowding.

**Why (a).** It keeps the gesture users know, and the thumb travels the least in common cases. It is the only option that guarantees every chip on screen at every position and count without a two-axis movement. The drift protection comes from the clustering and the dead zone, which (b) and (c) need too. TalkBack is equal across the three, and D2 serves it better than any arc shape.

### D2. TalkBack: translate without the gesture

**Decided 2026-12-22 by Claude for the owner (the owner can overrule it): (a), TalkBack actions.** (b) is not chosen.

Today a TalkBack user can't translate or skip cleanup: double tap and hold starts a dictation without the arc.

- **(a) Add actions (chosen).** In Idle, the button also offers one custom accessibility action per offered language, "Dictate and translate into Spanish", and, when the mode is Always, "Dictate without AI cleanup".
  - Each one starts a recording as a hold does (cleanup unless Never), then applies the choice exactly as an arc release would. English without a provider goes through the same background lookup.
  - The actions are built when an accessibility service reads the button's node. A render, and any pref change while Idle (the offered list depends on several prefs), builds them again only after such a read, compares them with what was read and reports a change. Building them reads no model folders: English is offered without a provider, and the lookup runs only when the action is used.
  - Cost: one more branch in PR 6's prefs listener, and `OverlayStateTest` cases.
  - (tests prep) Labels: "Dictate and translate into <language name>" and "Dictate without AI cleanup". `actionLabel` is defined only for these two kinds; "+" and "⚙" are never actions. The offered list reaches `ButtonOverlay` through `Host.offeredLanguages` (`Translation.offered` with the current prefs).
- **(b) Keep today's behaviour (not chosen).** TalkBack users can dictate and stop, but not translate.

## Lessons kept (decisions made since the fork, with their reasons)

- **Screen coordinates inside the safe area.** In landscape the button once sat on the navigation buttons. All windows but the glow are placed in screen coordinates inside the safe area (1.2).
- **Position per orientation**, and the 180° listener: a 180° turn changes no configuration but moves the bars (1.10). A display-size change rebuilds the overlay.
- **Window metrics once per press**, not per move: they are an IPC (1.10).
- **Windows only while they show.** Ring, ✕, arc, messages and glow are attached only while visible, so Budgie adds no windows between dictations (1.7).
- **The hold ring from a handler delay,** not an animator start delay, which once added the ring's window on every tap (1.10).
- **A press belongs to its state.** A tap or hold whose press started in another state does nothing, so a recording that ended by itself isn't restarted by the finger still down (1.10).
- **Wobble isn't a drag, drag-and-back isn't a tap, a cancelled drag goes back** (1.7). The slop is Manhattan distance, 10 dp.
- **The pending hold is removed when the overlay goes away**, so a display-size change during a hold doesn't start a recording (1.11).
- **`HOLD_MS` = 800 ms,** longer than Android's long-press timeout, so the ring fills before the hold fires.
- **Hold colors:** purple for a cleanup hold (red in Never), orange for discard and stop, none while recording (1.1, 1.2).
- **Vibrations as accessibility feedback** on 13+, so the system's touch-vibration switch doesn't mute them (1.8). Distinct patterns, because the thumb covers the button.
- **TalkBack:** a description and labelled tap and hold actions per state; messages announced through the button window; a 48 dp ✕ (1.10).
- **`FLAG_KEEP_SCREEN_ON` while busy** (1.2), only while native work runs.
- **A failed button add leaves the fields unset**, so later calls don't throw on a window that never existed.
- **The singing budgie** at 30 fps with one delayed frame at a time, resting between moves (1.7, 1.9): `BudgieView` is kept.
- **The edge glow as four thin windows** instead of one over the whole screen (1.10).
- **The skip chip** only in Always; it changes this dictation only, and the button and glow turn red (1.12).
- **The translation prompt** opens with the translation and drops the keep-language rule (1.10, Claude Haiku).
- **English via Whisper without a provider**, for that dictation only, with the selected model loaded again after the text is inserted (PR 9 keeps that).
- **Picking a Whisper translation never blocks the button** (1.12; PR 3's `cancelLive`).

## Performance

- **No allocation while drawing.** Paints, paths, rectangles, the shader and the chip centres are made once or when their input changes. `RadialMenuView` doesn't build `Pair`s or lambdas per chip per frame. It tints the skip icon only when the tint color changes: `Drawable.setTint` allocates a `ColorStateList`.
- **Redraw only on change.** `HoldRingView.progress`/`color`, `EdgeGlowView.setLevel`/`setColor` and the arc's highlight invalidate only when the value changes (and, for the glow, while visible). The button's background drawable is reused and recolored only when its color changes.
- **One delayed frame at a time** for the budgie (kept).
- **Fewer IPCs:** window metrics once per press, placement and arc opening. `updateViewLayout` only when a window's params changed (visibility, keep-screen-on, position).
- **No windows between dictations** beyond the button.
- **No model-folder reads on the main thread** (§2.11), and none at all when a provider is configured.
- **The arc fit** runs once per opening: at most 71 radii, each a handful of trigonometric checks (or 720 samples). Nothing per move beyond one `atan2` and a scan of at most 9 angles.

## Interface for the tests

Pure code, no Android types. Names are a proposal; the implementation agent may refine them, but the tests must keep passing. All geometry is in pixels, with `density` (pixels per dp) passed in. Tests use density 1 (dp = px) and one other value.

**`OverlayGeometry.kt`**
- `data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int)` with `width`, `height`, `centerX`, `centerY` (integer midpoints).
- `data class Spot(val x: Int, val y: Int)`.
- `object OverlayGeometry`:
  - `isLandscape(width: Int, height: Int): Boolean`: true when width > height;
  - `buttonSpot(safe: Box, position: Prefs.ButtonPosition, windowPx: Int, marginPx: Int): Spot`;
  - `dragSpot(start: Spot, dx: Float, dy: Float, safe: Box, windowPx: Int): Spot`;
  - `droppedPosition(spot: Spot, safe: Box, windowPx: Int): Prefs.ButtonPosition`;
  - `centredOn(centreX: Int, centreY: Int, width: Int, height: Int): Spot`;
  - `besideSpot(button: Spot, buttonWindowPx: Int, width: Int, height: Int, rightEdge: Boolean): Spot`;
  - `feedbackSpot(buttonCentreY: Int, ringPx: Int, gapPx: Int, marginPx: Int, safe: Box, rightEdge: Boolean, width: Int, height: Int): Spot`.

  Each follows the formulas in "Behaviour".

**`ButtonGesture.kt`**
- `class ButtonGesture(slopPx: Float)`. States are compared with `==`, so tests may pass strings; the service passes `dictation::class`. (tests prep) The tests also pass `KClass` values and equal `String`s that are different instances.
  - `down(x: Float, y: Float, state: Any)`: starts a press ((deep review) it returns nothing; it returned `StartPress`, which only the tests read);
  - (deep review) `isActive`: a press is open, from `down` until `up`, `cancel` or `abandon`, a stale hold included. The overlay reads it instead of a `pressing` flag of its own;
  - `move(x: Float, y: Float): GestureStep`: `None`, `DragTo(dx, dy, started: Boolean)` (`started` true only on the crossing event), or `Track(dx, dy)` after a hold (offset from the down point; the overlay converts to the button's centre);
  - `holdElapsed(state: Any): GestureStep`: `Hold`, `StaleHold` (state changed: stop the ring), or `None` (no press, dragged, already held or abandoned);
  - `up(x: Float, y: Float, state: Any): GestureStep`: `Release(dx, dy)` after a hold, `Drop(dx, dy)` after a drag, `Tap` if the state is the press's, else `None`. It ends the press;
  - `cancel(): GestureStep`: `Release(null, null)` after a hold, `RestoreDrag` after a drag, else `None`. It ends the press;
  - `abandon()`: the current press's later events give `None`, and `holdElapsed` gives `None`.
- `sealed interface GestureStep` with the cases above. (tests prep) They are nested and spelled `GestureStep.None`, `Hold`, `StaleHold`, `Tap`, `RestoreDrag` (data objects; (deep review) `StartPress` is gone) and `GestureStep.DragTo(dx, dy, started)`, `Track(dx, dy)`, `Release(dx: Float?, dy: Float?)`, `Drop(dx, dy)` (data classes). All offsets are from the down point.

**`OverlayState.kt`**
- `object SignalColors { RECORDING, CLEANUP, RETRY, ON_SIGNAL }` (the four ints above).
- `holdRingColor(state: Dictation, cleanupMode: String): Int?`.
- `data class ButtonDescription(val text: String, val click: String?, val longClick: String?)` and `buttonDescription(state: Dictation, cleanupMode: String): ButtonDescription` (the table above).
- `recordingColor(cleanupThisDictation: Boolean): Int`.
- D2 (a): `translateActions(offered: List<String>, cleanupMode: String): List<ArcChoice>` (languages, then the skip choice in Always) and `actionLabel(choice: ArcChoice): String`.

**`RadialMenu.kt`**
- `sealed class ArcChoice { data class Language(val code: String); object SkipCleanup; object AddLanguage; object Settings }`. (tests prep) `internal`, with `data object` for the three objects (so the declaration lines aren't the old ones). `ArcLayout` and `RadialMenu` are `internal` too.
- `object RadialMenu`:
  - constants `CHIP_DP = 40f`, `HIGHLIGHT_SCALE = 1.2f`, `MIN_CENTRE_DISTANCE_DP = 44f`, `EDGE_CLEARANCE_DP = 4f`, `MIN_RADIUS_DP = 100f`, `MAX_RADIUS_DP = 240f`, `RADIUS_STEP_DP = 2f`, `PREFERRED_STEP_DEG = 40.0`, `MAX_CATCH_DEG = 25.0`, `MAX_CHIPS`;
  - `choices(languages: List<String>, skipCleanup: Boolean): List<ArcChoice>`;
  - `chipLabel(choice): String` ("ES", "", "+", "⚙");
  - `chipDescription(choice): String` (language name, "Skip AI cleanup", "Add language", "Settings");
  - `skipCleanupOnArc(cleanupMode: String): Boolean`;
  - `highlightColor(choice: ArcChoice, cleanupThisDictation: Boolean): Int`;
  - `fit(count: Int, centreX: Float, centreY: Float, safe: Box, rightEdge: Boolean, density: Float): ArcLayout`;
  - `hit(dx: Float, dy: Float, layout: ArcLayout): Int` (-1 for none);
  - `bounds(layout: ArcLayout, centreX: Float, centreY: Float, density: Float): Box` (the arc window).
- `data class ArcLayout(val radius: Float, val angles: List<Double>, val catchAngle: Double, val deadZone: Float, val fits: Boolean)` with `chipX(i)`/`chipY(i)`, the offsets from the button's centre. (deep review) The `step` field is gone: only the tests read it, and they take the step from the first two angles.

**`Translation.kt`**
- `object Translation`:
  - `MAX_LANGUAGES = 6`; `enum class Method { AI, WHISPER }`;
  - `sealed class Pick { data class Use(val method: Method); object Refuse; object CheckWhisper }` ((tests prep) `data object`s);
  - `method(target: String, aiConfigured: Boolean, whisperInstalled: Boolean): Method?`;
  - `pick(target: String, aiConfigured: Boolean, whisperInstalled: Boolean?): Pick`;
  - `languageName(code: String): String`;
  - `parse(stored: String?): List<String>`; `toggle(selected: List<String>, code: String): List<String>`;
  - `offered(selected: List<String>, spoken: String, aiConfigured: Boolean): List<String>`;
  - `data class Summary(val offered: List<String>, val ownLanguage: String?, val needProvider: List<String>)` and `summary(selected, spoken, aiConfigured): Summary`;
  - `prompt(cleanupPrompt: String, source: String, target: String): String`;
  - `pickMessage(code: String, method: Method?): Pair<String, Long>`: the three messages above, with their durations (4000 ms for the refusal, 2000 ms otherwise);
  - (tests prep) `statusText(selected: List<String>, spoken: String, aiConfigured: Boolean, whisperInstalled: Boolean?): String`: the Translation screen's status row;
  - (tests prep) `mainSubtitle(selected: List<String>, spoken: String, aiConfigured: Boolean): String`: the main screen's Translation subtitle.

**(review round 1) Also pure:** `ButtonGesture.isDragging`; `buttonLook(state, cleanupThisDictation): ButtonLook` with `ButtonTone` and `ButtonIcon`; `BUTTON_ACTION_KEYS` and `BUTTON_LOOK_KEYS` (the pref keys that re-render the button); `object ButtonRetry { TELL_AFTER; delayMs(failures); tellNow(failures, alreadyTold) }`.

**Android side** (not JVM-tested; for structure): `ButtonOverlay(service, haptics, host)` ((review round 1) the service's `Haptics` is shared) with `attach()`, `detach()`, `rebuild()`, `place(rotated: Boolean)`, `render()`, `setShown(show)`, `isShown`, `showFeedback(text, durationMs)` (any thread), `setLevel(level)`, `showArc(choices): Boolean`, `dismissArc(): Boolean`, `setColors(colors)`. Its `Host` gives the state, `cleanupThisDictation`, `translateTo`, the cleanup mode, (tests prep) `offeredLanguages` (for D2's actions), and receives `onTap`, `onHold`, `onArcRelease(choice: ArcChoice?)`, `onDiscard`, `onAccessibilityLongClick`, and (D2) `onTranslateAction(choice)` ((review round 1) returning false when it did nothing). (review round 1) `Host.evaluateVisibility()`: the button window was just added, hidden, and the service decides whether it shows. D2's action ids are `R.id.overlay_action_0` to `_6` in `res/values/ids.xml`. `Haptics(context, enabled: () -> Boolean).play(Haptic)` with `enum class Haptic { CLICK, CLEANUP, DISCARD, TICK, WARNING }`.

## Tests (JVM)

- **`RadialMenuTest`** (rewritten):
  - **Choices:** the order; the skip chip only in Always; labels; descriptions are language names ("Spanish" for "es", the code for an unknown one); `highlightColor` for each choice, with and without cleanup.
  - **`fit` on screen (§2.1).** For safe areas 412 × 840, 840 × 364 and 700 × 320 dp, at densities 1 and 2.75, on both edges, with the button placed by `buttonSpot` at fractions 0, 0.25, 0.5, 0.75 and 1, and 1 to 9 chips:
    - every chip, at its highlighted size plus 4 dp, lies inside the safe area;
    - no chip is behind the button's centre line;
    - with `fits`, neighbour centres are at least 44 dp apart;
    - chips run from top to bottom (y increasing with the index).
  - **The old §2.1 cases:** button at the top of the left edge with 3, 5 and 9 chips, and the mirror at the bottom: all on screen.
  - **Clustering:** at mid-height with 2 to 5 chips, radius 100 dp, step 40°, symmetric about the inward direction. With 7, radius 100 dp. With 9, at most 120 dp.
  - **Fallback:** a safe area too small for 9 chips gives `fits` false and all chips still inside. A safe area smaller than the arc doesn't throw. (tests prep) The 9 chips use a 200 × 200 dp safe area and must be spread evenly; a 40 × 40 dp one gives `fits` false at 100 dp.
  - (tests prep) **The table above:** mid-height radii exactly, corner radii within 4 dp above the table's.
  - **`deadZone`** is `radius − 40 dp`. **`catchAngle`** is `min(step/2, 25°)`, and 25° for one chip.
  - **`hit`:**
    - inside the dead zone, -1;
    - at each chip's centre, that chip;
    - just inside and just outside the catch angle;
    - between two chips' catch ranges, -1 ((tests prep) on a hand-built layout whose catch angle is narrower than half its step; see "Catch and dead zone");
    - past either end, -1;
    - back towards the edge, -1;
    - beyond the ring, still the chip in that direction;
    - an exact tie, the lower index;
    - empty layout, -1.
  - **Two chips (§2.2):** a 50 dp offset in 72 directions picks nothing; straight up and straight down at 200 dp pick nothing.
  - **`bounds`** contains every chip at its highlighted size and lies inside the safe area.
- **`ButtonGestureTest`:**
  - a tap; a wobble below the slop is still a tap and never moves;
  - crossing the slop starts a drag on that event, and a drag back to the start is a drop, not a tap;
  - the hold fires only if not dragged; a drag after the hold is tracked, not dragged;
  - up after a hold releases at the up coordinates; cancel after a hold releases with none; cancel during a drag restores;
  - a state change before the hold gives `StaleHold`, and the following up is not a tap; a state change before up (no hold) is not a tap;
  - `abandon` during a hold, a drag or a plain press makes the rest `None`;
  - a new `down` starts fresh after any of these.
- **`ButtonPositionTest`** (rewritten):
  - PR 6's stored position (defaults to the middle of the right edge; portrait and landscape kept apart; landscape falls back to portrait field by field; the height clamped to 0..1);
  - `buttonSpot` on both edges and at the extremes (fraction 0 and 1 hit the margin clamps; a safe area shorter than the window doesn't throw);
  - `dragSpot` clamps y only;
  - `droppedPosition` on each side of the centre, and its fraction clamped;
  - a drop followed by `buttonSpot` gives the same y for an unclamped spot;
  - `feedbackSpot` above the ring, and below it near the top, on both edges;
  - `besideSpot` on both edges;
  - `centredOn`;
  - `isLandscape`.
- **`TranslationTest`** (rewritten):
  - `method` and `pick` for every combination (with and without a provider, English or not, Whisper true, false or unknown);
  - `parse`: order kept; trimming and empty pieces; repeats; upper case lowered; unknown codes and "" dropped; at most 6; null;
  - `toggle`: add, remove, a full list unchanged;
  - `offered`: spoken removed; "" keeps all; without a provider English only, or nothing if English isn't picked or is the spoken language;
  - `summary` for each paragraph case;
  - (tests prep) `statusText` (each paragraph case, exact text) and `mainSubtitle` (the three cases);
  - `languageName` with an unknown code;
  - `pickMessage`;
  - **`prompt`:**
    - exact text for a prompt of your own with and without a source;
    - for both built-in presets, the result contains `PostProcessor.withoutKeepLanguageRule(preset)` and not the preset's keep-language sentence;
    - it starts with "Translate the transcript from German into Spanish." and ends with "translate the result from German into Spanish. Return only the translation.";
    - no "from" when the source is "".

    These pin no preset text, so PR 2's Dev prompt can change.
  - **The Whisper name rule** (moved here from the old file, rewritten): a Whisper encoder whose file has `.en-` or whose folder ends with `.en` is not multilingual without metadata; `small-encoder` in a non-`.en` folder is; a config without a Whisper encoder is not. If PR 4's `LocalTranscriberTest` already covers exactly this, drop it here instead.
- **`OverlayStateTest`:**
  - `holdRingColor` for every state and mode;
  - `buttonDescription`, every row of the table;
  - `recordingColor`;
  - D2 (a): `translateActions` and `actionLabel` in Hold, Always and Never, with zero and several languages.
- **`BudgieViewTest`:** unchanged.
- (review round 1) **`ButtonOverlayRulesTest`:** every row of `buttonLook`; `ButtonRetry` (1, 2, 4, 8, 16, 30, 30 s and the toast once, at the third failure); every key the D2 actions read is in `BUTTON_ACTION_KEYS` apart from the cleanup model, which never changes them, and each action key can change them; `BUTTON_LOOK_KEYS`; `fit` beside a blocked inward direction (a narrow safe area: both chips on one side, on screen, 44 dp apart); exactly the dead zone's distance picks nothing; `isDragging`.

## Phone checklist

For the pull request's test APK. On the owner's phone (Android 13+), and items 7 and 9 on an Android 11–12 device if one is available.

1. **Arc on screen.** With 0, 3 and 6 languages, in Hold and Always mode: put the button at the top, middle and bottom of each edge, in portrait and landscape, and hold. Every chip is fully visible and none sits behind the button.
2. **Drift.** Default settings (no languages, Hold): hold, let the thumb drift about 1 cm in any direction, release. The dictation continues ("Recording with AI cleanup"); settings don't open.
3. **Picks.** Slide onto a language: the badge shows its code and the text comes back translated. Slide onto the skip chip in Always: the button and the glow turn red. Release on "+" and "⚙": the screens open and the recording is dropped.
4. **The recording ends by itself while the arc is open** (start a voice recording in another app, or set the limit to 1 minute): the arc closes.
5. **Rotation.**
   - Rotate while holding: the arc closes, the recording goes on.
   - Drag the button, rotate mid-drag, release: neither orientation's position changes.
   - Turn the phone 180° in landscape: the button stays clear of the navigation bar.
   - Change the display size while holding: no recording starts.
6. **Translation without a provider.** With a multilingual Whisper installed, English translates on the phone. Without one, the message says what's missing, and the dictation continues untranslated. The Translation screen's status matches in both cases, and lists your own language as left out.
7. **Vibrations** with the system's touch vibration off: start, cleanup double pulse, discard buzz, arc tick, the 30 s warning (§8.11 on Android 12). (review round 1) On Android 11–12 also with the ringer on silent, since they are sent with an audio usage there.
8. **TalkBack.**
   - The button's description and actions in each state.
   - The ✕ is reachable and named after what it discards.
   - Messages are read.
   - With D2 (a), the translate and skip actions work from Idle.
9. **Keep the screen on** with a short screen timeout and a long cloud transcription: the screen stays on until the text is in.
10. **Edge glow** red and purple, recoloured by the skip chip; gone after the stop.
11. **Ring timing.** Quick taps never flash the ring. A full hold shows the full ring for a moment. Rapid presses don't flicker.
12. (review round 1) **Landscape with a punch-hole camera.** Turn the phone so the cutout is on the button's side: the button, the ring and the arc line up with each other, and the chip that lights up is the one under the thumb. If they are off by the cutout's size, `layoutInDisplayCutoutMode = ALWAYS` in `windowParams` is the likely fix.
13. (review round 1) **TalkBack on the arc.** With TalkBack on, hold through the pass-through gesture and slide over the chips: each name is read.

§8.6 (a refused button window) can't be forced on a normal phone; the review covers it.

## Implementation notes (tests prep)

(review round 1) **State.** PR 5 is implemented: every `TODO("PR 5")` stub, the service's PR 5 functions, D2's prefs-listener branch (`BUTTON_ACTION_KEYS`, plus `BUTTON_LOOK_KEYS` for any state), the overlay's sizes and timings (private constants of `ButtonOverlay`), the `Budgie:whisper-check` lookup with the pending English pick, and the button window's retry (§8.6). The service owns `ButtonOverlay(this, haptics, host)`; `enter` dismisses the arc when the state isn't Recording and then calls `showStateOnButton()` (render, then the visibility rule). The stubs' notes that stood here are history.

**What the tests pin beyond the description** is marked (tests prep) above. In short: round-to-nearest in `buttonSpot`; a drop exactly on the centre goes left; a message exactly at the top margin stays above; `ringPx` is a diameter; the gesture details in "Touch" item 9; an unknown cleanup mode gives a purple ring; `hit` uses the layout's own catch angle and dead zone; every case fits on the three screens; the table's radii (corner within +4 dp); a 40 × 40 dp safe area gives 100 dp and `fits` false; `summary.needProvider` leaves out the spoken language; `statusText`'s joins; the D2 labels; `pickMessage`'s durations. `RadialMenuTest` also checks, for every fitted layout, that the radius is on the 2 dp grid between 100 and 240 dp, `deadZone = radius − 40 dp`, neighbours are exactly `step` apart ((deep review) the angle between the first two chips), the step is at most 40° and, when `fits`, at least `minStep(radius)`. `chipX(i)`/`chipY(i)` are `radius × cos/sin(angles[i])`. The Whisper name rule stays in `TranslationTest`: PR 4's `LocalTranscriberTest` covers model folders on disk, with and without metadata, but not a config whose files don't exist, nor `small-encoder` in a non-`.en` folder.

**Proof.** A throwaway reference implementation (sampling the allowed range every 0.25°) passed all 120 new tests. Deliberate breaks were caught by the matching tests: `hit` without the catch limit (6 `RadialMenuTest` cases), a Euclidean slop (`ButtonGestureTest`), the arc centre left unclamped (3 on-screen cases), `parse` keeping unknown codes (2 `TranslationTest` cases), `buttonSpot` truncating (the drop-then-place case), a stale hold still tapping, and the retry payload read backwards (`OverlayStateTest`). With the stubs, every PR 5 test fails only with `NotImplementedError: … PR 5`, and so does `PrefsTest`'s "translation languages are parsed by Translation" (it calls `Translation.parse`). All other tests pass.

**The identical-line pitfall.** `git blame -w -M -C` credits any line whose text, ignoring whitespace, equals a line of the old code to the old commit, even in a new file. `scripts/inherited_lines.py` on a throwaway commit counts 0 inherited lines in every new or rewritten file of Scope and in the five tests. Lines to avoid writing as the old code had them:
- `Translation`: `object Translation {`, `const val MAX_LANGUAGES = 6`, `enum class Method { AI, WHISPER }`, the `method` body lines (`aiConfigured -> Method.AI`, `target == "en" && whisperInstalled -> Method.WHISPER`, `else -> null`), `languageName` as a one-line `Prefs.LANGUAGES.firstOrNull { … }?.second ?: code`, `val from = if (source.isEmpty()) "" else " from ${languageName(source)}"`, `val name = languageName(target)`, the old `" +`-split pieces of the prompt, `fun parse(stored: String?): List<String> =`, and `toggle`'s three lines (`if (code in selected) selected - code`, …);
- the views: `var highlighted = -1`, `private val density = resources.displayMetrics.density`, `textAlign = Paint.Align.CENTER`, `typeface = Typeface.DEFAULT_BOLD`, `val cx = width / 2f`, `val cy = height / 2f`; `HoldRingView`'s `var progress = 0f`, `set(value) { field = value.coerceIn(0f, 1f); invalidate() }`, `if (progress <= 0f) return`, `private val bounds = RectF()` and its `drawArc(bounds, -90f, 360f * progress, false, arc)` line; `EdgeGlowView`'s `private val paint = Paint()`, `private var level = 0f`, `val w = width.toFloat()`, `val h = height.toFloat()`, `enum class Edge { TOP, BOTTOM, LEFT, RIGHT }`, `const val THICKNESS_DP = 14` and its three one-line secondary constructors. `override fun onDraw(canvas: Canvas) {` on its own line is credited too: write the signature differently (for example with `: Unit` or the body's first statement on the same line);
- the old `hit`: `if (angles.isEmpty() || hypot(dx, dy) < deadZone) return -1`, `val a = atan2(dy.toDouble(), dx.toDouble())` and the modulo line of `angleDistance`;
- `TranslationSettingsActivity`: `setScreen("Translation") {`, `addView(status)`, `for ((code, name) in Prefs.LANGUAGES.filter { it.first.isNotEmpty() }) {`, `get = { code in prefs().translationLanguages() },`, `val current = prefs().translationLanguages()`, `val updated = Translation.toggle(current, code)`, `if (on && updated == current) {`, the old `" +` pieces of the status text, and the `onCreate` pair (use `buildScreen`);
- the service and `ButtonOverlay`: `private const val HOLD_MS = 800L`, `private const val BTN_DP = 44`, `private const val MARGIN_DP = 8`, `@Volatile private var translateTo: String? = null` and `@Volatile private var cleanupThisDictation = false` (the stubs put `@Volatile` on its own line), `cleanupThisDictation = false` as a bare reset line (the old code has four), `override fun performClick(): Boolean = super.performClick()`, and the window-parameter lines (`WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,`, `PixelFormat.TRANSLUCENT`, `WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS`, `val margin = (MARGIN_DP * dp).toInt()`). Build the parameters through one helper with named arguments, so these words never stand alone on a line.

Messages and texts go on one line each, so no `" +` piece can match an old one.

## Out of scope / follow-ups

- Live regions instead of `announceForAccessibility` for the messages (Android 16 deprecation), which needs a window the reader can enter.
- Moving the overlay's strings to `strings.xml` (CONTRIBUTING's translation call).
- Showing the full language name on the arc chips (option (c), not chosen, did; the arc keeps codes).

## Docs

- **CLAUDE.md:**
  - the overlay now lives in `ButtonOverlay` with pure `OverlayGeometry`, `ButtonGesture` and `OverlayState`;
  - the arc (D1's option, the fit, the dead zone and catch angle, the window sized to the chips);
  - the arc closes when the state leaves Recording or the screen turns;
  - release at the up coordinates;
  - the Whisper lookups off the main thread;
  - the button window's retry;
  - vibrations on 11–12 with the accessibility audio usage;
  - `Translation.offered` and `parse`'s known-code rule;
  - `screenLayout` belongs to the overlay;
  - D2's TalkBack actions.
- **CHANGELOG:**
  - arc chips always on screen;
  - a small drift no longer opens the settings and drops the recording;
  - the arc closes when the recording stops by itself or the phone turns;
  - TalkBack reads language names;
  - the settings and main screens list only the languages the arc offers;
  - vibrations on Android 11–12 with touch vibration off;
  - the button comes back if Android refused to show it;
  - TalkBack users can translate and skip cleanup through the button's actions (D2).
- **README:** the arc paragraph (line 162) and the table rows, for D2's TalkBack actions.

## Checks before review

- Unit tests, Lint, and the debug and release builds. No new class is reached by name, so no R8 keep rule. The views are created in code, not inflated.
- `inherited_lines.py` shows zero for the files and functions in Scope, and for `BudgieView.kt` once PR 3 has merged. It follows lines copied between files (`git blame -C`), so a short line written identically to an old one can still be attributed. Reword any line it flags: `fun prompt(...)`'s signature, the message strings and the window-flag lines are the likely ones.
- The service's `onServiceConnected`, `onDestroy`, `onConfigurationChanged`, `enter` and the visibility decision call the overlay as described, and no overlay field is left in the service apart from `cleanupThisDictation` and `translateTo`.
