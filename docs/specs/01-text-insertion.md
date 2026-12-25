# 01 — Where the text goes: typing detection and inserting text

Status: **approved by the owner on 2026-12-21**, with D1 (a): set-text first, paste as the fallback.
Plan: [rewrite-plan.md](../rewrite-plan.md), PR 1. Review findings: [legacy-code-review.md](../legacy-code-review.md) §8.1, §8.3, §8.4, §8.8, §8.9.

This description is the only source for the new code. It says what the code must do, not how the old code did it.

## Scope

Everything that decides where a dictation's text goes, and puts it there:

1. **Typing detection.** Whether a text field has input right now, which drives "Show the button: only while typing in a text field". That covers:
   - `TypingSignals` and `InputTypes` (`TypingSignals.kt`);
   - the Android 13+ input-method hooks (`onCreateInputMethod`);
   - the Android 11–12 stand-in that asks for the focused field (`updateLegacyFocus`, and the part of `isTyping` that calls it).
2. **Target capture.** Noting the app, the field and whether that field is a password field when a dictation starts or a retry is tapped (`captureTargetField` and its state).
3. **Inserting.** Everything from `deliver` to the clipboard:
   - in the service: `deliver`, `reportInsert`, `InsertResult`, `insert`, `commitViaInputMethod`, `copyToClipboard`, `findInjectionCandidates`, `isPasswordNode`, `isTextTarget`, `candidateScore`, `pasteInto`, `setTextAtCaret`, `findCustomPasteAction`, `logNode`, `focusedField`, `currentInputPackage`, `activeWindowPackage`, the insert thread, `recycleNode`, `reuseFocusedField` and `mayCommitViaInputMethod`;
   - `InsertText.kt` (`insertAtCaret`, `sameTargetApp`);
   - the target cleanup in `onDestroy`.
4. **Tests.** `InsertTextTest`, `InsertCandidatesTest` and `TypingSignalsTest` are replaced by new tests written from this description.

`TypingSignals` is in scope because typing detection and the insert share the focused-field lookup (§8.3) and the password signal (§8.1). Its ideas came from a later phone-whisper fork. They were reimplemented, and the new code carries no credit for them (the owner's decision).

Not in scope:
- The dictation state machine (`enter`, `finish`, `stopInserting`, sessions) is Budgie's, and PR 9 covers what's left of it.
- `updateOverlayVisibility` and `requestEvaluate` are Budgie's. They change only where typing detection needs them to.
- Keyboard voice typing recording and `DictationOwner` wiring (issue 104). Issue 105 adds only the insert.

## Behaviour

### Typing detection ("only while typing" mode)

The button shows when a text field is taking input, and hides otherwise. It always shows while a dictation is busy, and never on the lock screen. That rule (`shouldShowButton`) is Budgie's; since 1.13.1 it also takes the app list's answer (`AppFilter`).

The rules for "a text field is taking input":
1. **Android 13+.** The system tells the service through input-method callbacks when an editor starts and stops taking input, with its app and input type. These callbacks arrive before the keyboard animates in.
   - A field that accepts text counts as typing, with the keyboard open or closed. A field that keeps input focus after the keyboard is dismissed keeps the button.
   - A password field never counts, keyboard or not. A password is a text or number input type with a password variation (text password, visible password, web password, number password), or a field the caller knows to be a password.
   - Budgie's own fields count like any other app's (since 1.13.1; before, they never did), so a cleanup prompt can be dictated. Its API key fields are password fields.
   - An editor that takes no text (input type exactly `TYPE_NULL`, which Android also reports for windows without a field) counts only while a keyboard window is on screen. A terminal app is an example. Any other value takes text, even with no input class: Termux with "enforce char-based input" reports a visible-password variation and a flag but no class, and that is neither "no text" nor a password.
   - Once input ends, the button hides at once, even while the keyboard window is still listed during its slide-out animation.
   - (1.13.2, issue #78) **A field that disappears.** Android reports the end of input when the window goes inactive, not when the field only leaves its window (`InputMethodManager.finishInputLocked` tells no accessibility service). Telegram and Discord go from a chat to the chat list that way. So while the button shows for a text field with the keyboard closed, the service also asks for content changes, and at most every 300 ms looks on the insert thread for the visible input-focused field of that app. A field seen before and then missed twice in a row is gone, and the button hides. A field no lookup ever found is never missed. A lookup that can't tell (no app window or another app in front, or an error) is tried again at most 3 times in a row. The log gets each changed result, never the field's text. An open keyboard, or finding the field again, brings the button back.
2. **Android 11–12.** There are no callbacks. The input-focused field stands in for them.
   - An editable field counts as taking input, with its input type. `TYPE_NULL` is read as plain text here.
   - Without such a field, the open keyboard window decides.
3. **Keyboard visibility** (`getWindows`, which needs `flagRetrieveInteractiveWindows`) is only asked when it could change the answer (`needsImeVisibility`) or decides whether a text field is watched, and only after a window was added or removed. This is Budgie's current rule, and it stays.

**What changes (§8.3).** On Android 11–12, the focused-field lookup must never run on the main thread. That call waits for the foreground app's UI thread, so a hung app freezes Budgie's button.
- The lookup runs on a background thread.
- At most one lookup is queued at a time. New requests while one is queued are merged into it.
- The result is posted back to the main thread, which updates the typing state and evaluates the button again only if the state changed.
- That evaluation uses the result just applied and doesn't start another lookup. Lookups are started by events and by the button's own checks, never by a result.
- Until the first result arrives, the last known state is used.
- The existing hide grace period (`HIDE_GRACE_MS`) already covers the short delay.

### Target capture

When a recording starts, and again when a retry is tapped (the user taps where the text should go now), the service notes:
- **The app.** On Android 13+, the app whose field has input, from the typing state. Otherwise, or if that's unknown, the captured field's package, then the active window's, asked on the insert thread. Before 13 the typing state isn't used here: the focus lookup that feeds it doesn't run while the button is busy, so it may be stale.
- **The field.** The input-focused field, asked on the insert thread.
- **Whether it is a password field (new, §8.1).** Yes if any of these says so:
  - the typing state's input when the dictation started (Android 13+);
  - the captured field's password flag;
  - the captured field's input type.

  The field's password status is worked out as soon as the field is found, before any other lookup, so a lookup that fails afterwards can't lose it.

**When the typing state is read (deep review).** The typing state's app and password flag are taken together on the main thread when the dictation starts or the retry is tapped, and passed to the capture. They are not read when the capture runs on the insert thread: behind an insert to an app that hangs, input may have moved to another field by then, and text dictated in a password field could be committed into a plain one.

Capture and insert both run on the insert thread, in order, so an insert always sees the capture made for its dictation. A new capture replaces the old one and frees its field.

### Inserting

The insert runs on a dedicated background thread (`Budgie:insert`):
- It is created on first use and quit in `onDestroy`.
- Every accessibility call there waits for the target app, so an app that hangs can't freeze the button. A hold during the insert frees the button (`stopInserting`); the insert may still finish, and its result is still reported.
- `deliver(text, sessionId, feedback)` can be called from any thread. On the main thread, and only while the session is active, it:
  1. enters `Inserting`, which also drops the watchdog;
  2. posts the insert;
  3. when the insert finishes, reports the result on the main thread (unless the service is destroyed) and calls `finish(sessionId)`.

  If `enter` didn't reach `Inserting` for this session (a failure was already posted and the dictation is in `Retry`, or it already finished), nothing is inserted: the retry still holds the recording or transcript, and a second insert could double the text. Only the state's kind is logged, as a fixed name that survives R8 (`Retry`, `Idle`, …), never its payload.
- The insert reads the typing state (Android 13+: app and password) when it runs on the insert thread, not when it is posted, since it may wait behind an earlier insert.
- Whatever goes wrong on the insert thread, including an `Error`, the result is reported and `finish` runs. Only a refused post after destroy skips the report.

The result is reported even if a hold ended the dictation in the meantime, since the text did go somewhere.

The decision, in this order. "Copy" means put the text on the clipboard, marked sensitive. Each case ends the insert with the result named.

1. **The dictation started in a password field: `PASSWORD`, not typed and not copied (new, §8.1).** This holds whatever happened since: another app, another field, or no field. Text dictated into a password field never reaches another field or the clipboard.
2. **The field focused now is a password field** (its flag or its input type): `PASSWORD`, not typed and not copied.
3. **The app with input now differs from the app at capture: `OTHER_APP`, copy.** An unknown app on either side counts as the same app, and the field checks below decide.
4. **The field focused now is a different field from the captured one: `FIELD_CHANGED`, copy.**
   - Two fields are the same only when they are the same view in the same window (`AccessibilityNodeInfo` equality), so moving to another chat in the same app counts as a change.
   - No focused field now, or none captured, is not proof of a change: the steps below check.
5. **Keyboard commit, Android 13+: `COMMITTED`.** The text is typed through the service's input connection, like a keyboard does, which keeps formatting, the caret and undo. It is used only when all of these hold:
   - the service has an input method, and input has started;
   - the editor belongs to the app at capture;
   - the editor accepts text and isn't a password type;
   - **a focused field was found in this insert**, so its password flag was checked. An app can flag a field as a password for accessibility while reporting a plain text type to the editor.

   The commit is one-way and reports nothing back, so it counts as done once these checks pass. If it throws, the steps below run.
6. **Fields to try** for the remaining steps:
   - If a focused field was found in this insert, it is the only one, and only if it takes text. That is reused, not looked up again.
   - Otherwise, the active window and the focused windows are each asked for their input-focused field. Only these are candidates: trying other fields could put the text into an unrelated one, such as a search bar.
   - A field takes text if it is editable, or its class is an `EditText` or a terminal view, or it offers a paste action (see step 8).
   - Duplicates are removed.
   - If any of these fields is a password field, of any app and whether or not it takes text: `PASSWORD`, not copied. As in step 2, a focused password field anywhere means no copy.
   - The same holds for a field whose password flag was read but which then couldn't be read in full: it still counts as a password field.
   - **New (§8.4):** a field from another app than the one at capture is dropped. If a field was captured, a different field is dropped too, and the result is `FIELD_CHANGED` with a copy if nothing else is left.
   - If none is left: `NO_FIELD`, copy.
   - Order: editable fields first.
7. **Writing into a field** (Android 11–12, or 13+ when the commit didn't apply). Set-text is only for fields that are editable or whose class is an `EditText`; any other field goes straight to paste.
   - **Empty field** (no text, or it is showing its placeholder): write the text with `ACTION_SET_TEXT`, put the caret after it (`ACTION_SET_SELECTION`), refresh the field and read it back.
     - The field contains the text, and (for a field that had text of its own) its text changed: `SET_TEXT`.
     - Otherwise, or if the refresh or read-back fails or throws: `UNCONFIRMED`, copy, and stop. Pasting now could insert the text twice.
   - **Field with text:** the same set-text write at the caret when the caret is known, else paste (decision D1 below).
8. **Paste.** Copy, then try each field in order:
   - first the standard `ACTION_PASTE`;
   - then, only if that failed, a custom action whose label is exactly "Paste" (case and surrounding spaces ignored). **New (§8.9):** today any label that merely contains "paste" counts, which could be "Paste and send".

   The first field that accepts gives `PASTED`. If none accepts: `FAILED`, and the text stays on the clipboard.

   With several fields, set-text is tried on each in order before any is pasted into, so the clipboard stays the last resort.
9. **Any exception** during the insert: `FAILED`, copy. A lookup that throws (the focused field, the active window's root) counts as "nothing found" and the steps go on, as before the rewrite; this rule is for everything else. If a password field was seen at capture or during this insert, the result is `PASSWORD` instead, and nothing is copied.

### Where the text goes in a field

The text replaces the selection, or goes in at the caret, and the caret ends up right after it.
- A field showing its placeholder counts as empty, so "Message" isn't kept in front of the text. That's either the field saying it shows its hint, or its text being equal to its hint.
- A field with text but no valid caret (negative, or past the end) gets no write at all, and paste is used instead. Telegram reports its placeholder as text without saying it's a hint, and guessing would keep it.
- A selection given end-before-start is handled like start-before-end.

### Clipboard

- **Sensitive marking.** Text is put on the clipboard with the label "budgie" and marked sensitive (`android.content.extra.IS_SENSITIVE` = true), so Android hides it in the clipboard preview. That key is a constant since Android 13, and older versions read the same key.
- **Password fields** never get the text copied (steps 1, 2, 6 and 9).

### Messages

These are unchanged. A message passed in by the caller (`feedback`) replaces the default after a successful insert.

| Result | Shown | Duration |
|---|---|---|
| COMMITTED, SET_TEXT | `feedback` (3.5 s), or nothing | — |
| PASTED | `feedback` (3.5 s), or "Pasted (also on the clipboard)" (2 s) | |
| OTHER_APP | "You switched apps: copied to the clipboard" | 3.5 s |
| FIELD_CHANGED | "You switched to another field: copied to the clipboard" | 3.5 s |
| NO_FIELD | "No text field focused: copied to the clipboard" | 3.5 s |
| PASSWORD | "Not typed into a password field" | 3.5 s |
| UNCONFIRMED | "Couldn't confirm the text went in: also copied to the clipboard" | 3.5 s |
| FAILED | "Couldn't insert: copied to the clipboard" | 3.5 s |

The results that didn't insert show their own message even when the caller passed `feedback`.

The result is logged as `Insert: <RESULT>`.

### Keyboard voice typing insert (issue 105)

The auxiliary voice input method types into the editor it already has. It uses `InputConnection.commitText`. It does not walk accessibility fields. That walk stays on the floating button path. The accessibility field walk is allowed for this path only when the accessibility service is also on. This part does not use that walk.

The decision, in this order:

1. **The input session started in a password field: `PASSWORD`, not typed and not copied.** A password is a text or number input type with a password variation: password, visible password, web password, or number password. The check uses the input type only. The accessibility service is not required.
2. **The editor input type now is a password type: `PASSWORD`, not typed and not copied.**
3. **`commitText` on the live input connection: `COMMITTED`.** The commit is for the field this input method edits.
4. **No live connection, or `commitText` fails or throws: `FAILED`, copy.** The text goes on the clipboard, marked sensitive, same as a failed floating-button insert. A password case never copies.

Issue 104 calls this insert after a dictation. This part does not record audio.

- **`imeInsert(startedInPassword, currentInputType, hasConnection): FirstStep`** returns `Stop(PASSWORD, copy = false)`, `Stop(FAILED, copy = true)`, or `TryCommit`.

## Decision for the owner

**D1. A field that already has text, when the keyboard commit isn't available** (Android 11–12, or apps where the commit doesn't apply).

- **(a) Keep today's order (recommended).** Write the field's text with `ACTION_SET_TEXT`, with the dictation inserted at a known caret, then read the field back. Paste is used only when set-text can't run (caret unknown, action refused).
  - This keeps the clipboard as the last resort, a decision made in 1.4.0 (commit `7076381`, which also removed the "Keep my clipboard" switch). Keyboards may keep the clipboard in their history or sync it to other devices, so touching it less is the privacy-friendly choice.
  - Remaining risk (§8.8, plausible, never seen): a rich-text field whose accessibility text differs from what it holds (mentions, bold, a long text cut short) can lose that formatting, because the rewrite replaces the whole text. This only happens when Android 13+'s keyboard commit doesn't apply, so mostly on Android 11–12.
- **(b) Paste first.** The app inserts the text itself, which keeps formatting in such fields, but the clipboard is overwritten on every such insert. That undoes the 1.4.0 decision.

Empty fields use set-text either way.

## Lessons kept (decisions made since the fork, with their reasons)

- **Insert thread.** Inserting runs on its own thread because accessibility calls wait for the target app. A hung app once froze the button.
- **No double insert.** `Inserting` is entered before the insert is posted, and has no retry payload, so a hold during the insert can't offer the text for a retry and insert it twice.
- **Same field only.** The text goes only to the app and field where the dictation started. Moving to another chat in the same app copies instead of typing into the wrong conversation.
- **Keyboard commit on 13+.** It is the first method, because it is the only one that keeps formatting, the caret and undo, and that finishes a half-typed word first.
- **Commit only with a found field.** The keyboard commit only knows the editor's input type, and some apps mark password fields only for accessibility.
- **Clipboard is the last resort.** Set-text comes before paste so the clipboard is touched only when nothing else works (1.4.0, commit `7076381`, which also removed the "Keep my clipboard" switch). Keyboards may keep the clipboard in their history or sync it to other devices.
- **No paste after an unconfirmed write.** If set-text was accepted but the field doesn't show the text, a paste could insert it twice.
- **Placeholders count as empty.** Telegram's unmarked placeholder needs this.
- **Logging.** Only a field's shape is logged: package, class, focused, editable, text length and action labels. Never its text: that belongs to other apps. At info level, as before the rewrite: how many fields were found, each method tried with its field's shape and whether it was accepted (commit, set-text and its read-back as matched or not, the standard paste, the custom paste action by label or id), and the result.
- **Freeing nodes.** Before Android 13, nodes come from a pool and must be freed (`recycleNode`) once no longer used. A node kept as the captured field is freed when replaced, and on destroy (on the insert thread, after a queued insert).
- **Keyboard visibility** is asked only when it can change the answer.
- **Events.** None in "always" mode, and only window changes on 13+.

## Performance

This code does affect speed: every accessibility call waits for another app.

- **No call into another app's UI from the main thread.** This is the §8.3 fix.
- **One focused-field lookup per insert.** The field found in step 4 is reused in steps 5–8. Windows are walked only when that lookup found nothing.
- **No repeated work per field.** Each field's password flag, text-target status and paste actions are read once.
- **Android 11–12 lookups are merged.** A burst of focus events causes one lookup, not one per event.
- **A short insert path.** The insert thread starts on first use and stays until destroy, so no thread is created per dictation.

## Interface for the tests

The decisions are written as pure functions with no Android types, so JVM tests cover them. Fields are a type parameter `F`, compared with `==`, so tests can use strings. Names are a proposal; the implementation agent may refine them, but the tests must keep passing.

- **`insertAtCaret(current, hint, showingHint, selectionStart, selectionEnd, insert): Insertion?`**
  - Returns the field's new text and caret, or null when the field has text and the caret is unknown.
  - This keeps the existing name and contract.
- **`StartTarget<F>(app: String?, field: F?, password: Boolean)`**
- **`InsertContext<F>(app: String?, focused: F?, focusedPassword: Boolean)`**
- **`firstStep(start, now): FirstStep`** covers steps 1–4 and returns one of:
  - `Stop(result, copy)`: PASSWORD without a copy, OTHER_APP or FIELD_CHANGED with a copy;
  - `TryCommit`: the keyboard commit may be tried, if a focused field was found and the editor allows it;
  - `Fallback`: go to step 6.
- **`mayCommit(sdkInt, editorApp, startApp, acceptsText, editorPassword, focusedFound): Boolean`** covers step 5's conditions.
- **`Candidate<F>(field: F, app: String?, password: Boolean, takesText: Boolean, editable: Boolean)`**
- **`chooseFields(start, candidates): FieldChoice<F>`** covers step 6 and returns one of:
  - `Fields(list)`, in order;
  - `Stop(result, copy)`: PASSWORD without a copy, FIELD_CHANGED or NO_FIELD with a copy.
- **`maySetText(editable: Boolean, fieldEmpty: Boolean, caretKnown: Boolean): Boolean`** covers step 7 with D1 (a): whether set-text is tried before paste. Set-text is offered only to editable fields, and to a field with text only when its caret is known; paste always comes last. (Deep review: this replaces `writeOrder(...): List<WriteStep>`, whose list was only ever read for its first step.)
- **`isPasteLabel(label: String?): Boolean`** covers step 8's exact-label rule.
- **`isEditTextClass(className: String?)`** and **`isTerminalClass(className: String?)`**: the class name ends with `EditText` or `TerminalView`.
- **`setTextConfirmed(before: String?, after: String?, text: String, fieldEmpty: Boolean): Boolean`**: step 7's read-back rule.
- **`InputTypes.isPassword(inputType: Int): Boolean`** and **`InputTypes.acceptsText(inputType: Int): Boolean`**.
- **`CoalescedRequest`**: `request(): Boolean` is true when the caller must schedule a run (none pending), `begin()` is called when that run starts; thread-safe.
- **`TypingSignals`** keeps its role and API:
  - `imeVisible`, `hooksActive`, `onStartInput(app, inputType, password)`, `onFinishInput()`, `needsImeVisibility()`, `isTyping()`;
  - plus **`inputSnapshot(): Pair<String?, Boolean>`**: the app and password flag of the field taking input, read together, for capture and insert. (Deep review: it replaces `activeInputPackage` and `activeInputPassword`, which only the tests used.)
- **`insertMessage(result, feedback): Pair<String?, Long>`**: the message table above, as (text, milliseconds).
- **`InsertResult`** (enum with `inserted`), **`FirstStep`** (`Stop(result, copy)`, `TryCommit`, `Fallback`) and **`FieldChoice<F>`** (`Fields(list)`, `Stop(result, copy)`) are top-level types in the same package. (Deep review: `WriteStep` was removed with `writeOrder`.)

The tests that pin these names are `InsertDecisionTest`, `InsertAtCaretTest`, `TypingSignalsTest` and `CoalescedRequestTest`.

Android-facing code (the insert thread, node lookups, the clipboard, performing actions) sits in its own class (proposed: `TextInserter`), which the service owns. The service keeps one call at capture (`captureTarget()`), one at delivery (`deliver(...)`) and one in `onDestroy`.

## Tests (JVM)

- **`insertAtCaret`:**
  - caret insert and selection replace, with the selection in either order;
  - placeholders (the hint flag, text equal to the hint, and empty);
  - an unknown or out-of-range caret in a non-empty field gives null;
  - the caret ends up after the text.
- **`firstStep`:**
  - each of rules 1–4 by itself, and in combination where order matters:
    - started in a password field and then switched apps gives PASSWORD with no copy;
    - switched to a password field gives PASSWORD with no copy;
    - switched to a plain field gives FIELD_CHANGED with a copy;
  - an unknown app or field on either side doesn't stop the insert.
- **`mayCommit`:** each condition false by itself, including below 33, no editor, another app, `TYPE_NULL`, a password type, and no focused field.
- **`chooseFields`:**
  - another app's field is dropped;
  - a different field than the one captured is dropped, and gives FIELD_CHANGED if nothing is left;
  - any password field gives PASSWORD with no copy, including another app's, one that isn't the captured field, and one that takes no text;
  - none left gives NO_FIELD;
  - duplicates are removed;
  - editable fields come first.
- **`maySetText`:** empty and non-empty fields under the chosen D1 option (deep review: was `writeOrder`).
- **`setTextConfirmed`:** text present in an empty field; text added to a field with text; text missing; a null read-back; a field that already held the same text and didn't change.
- **Field classes:** `EditText` subclasses and a terminal view match; `TextView`, a plain `View` and null don't.
- **`isPasteLabel`:** "Paste", " paste ", "PASTE" yes; "Paste and send", "Copy", null no.
- **Input types:** every password variation for text and number; visible text, email and `TYPE_NULL` are not passwords. `acceptsText` is false only for `TYPE_NULL`, and true for a type with flags and a variation but no class (Termux), which is not a password either.
- **`TypingSignals`:**
  - the cases in "Typing detection" above, each as one test;
  - `needsImeVisibility` is true exactly when `imeVisible` can change `isTyping`;
  - `inputSnapshot` follows `onStartInput` and `onFinishInput`, and a snapshot taken in a password field keeps saying so after input moves to another field (deep review).
- **Merged lookups:** a small pure helper (`CoalescedRequest` or similar) runs N requests made while one is pending as one.
- **`insertMessage`:** every row of the table, with and without `feedback`.
- **`imeInsert`:** a plain field with a live connection may commit; every password variation (password, visible password, web password, number password) is `PASSWORD` with no copy; a start in a password field stays `PASSWORD` even if the editor is plain now; no connection copies unless the start was a password; Termux char-based input is not a password.

## Phone checklist

These are for the pull request's test APK.

- **Android 13+ (the owner's phone):**
  1. Dictate into a chat field (keyboard commit): the text is in place, the caret is after it, and undo works.
  2. Start a dictation, switch to another app before it ends: "You switched apps", and the text is on the clipboard.
  3. Start in a chat, switch to another chat in the same app: "another field", copied.
  4. "Show the button: Always". Start dictating in a password field, then move to a plain field before it ends: "Not typed into a password field", and the clipboard is unchanged.
  5. Dictate in a password field and stay there: same as 4.
  6. "Only while typing": the button appears when a field gets focus, stays with the keyboard closed, and hides when you leave the field. It never shows in a password field or in Budgie's settings.
  7. A terminal app (Termux), if installed: the button shows with the keyboard open, and the text goes in.
- **Android 11–12, if a device is available:** items 1–6, plus: a field with text gets the dictation at the caret, and the button never freezes while an app is busy.

## Out of scope / follow-ups

- Restoring the previous clipboard after a paste. Android doesn't let an accessibility service read the clipboard in the background.
- Offering a retry after `PASSWORD` instead of dropping the text.
