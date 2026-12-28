# 09 — The rest of the service, the last tests, and the final check

Status: **approved.** D1: the proposed wording (a), with both README paragraphs. D2: merge commits, never squash. The owner also wants the rewrite PRs merged into a beta branch first, not straight into `main`; the check must then pass on that branch after each merge, and on `main` after the beta branch is merged with a merge commit.
Plan: [rewrite-plan.md](../rewrite-plan.md), PR 9. Review findings: [legacy-code-review.md](../legacy-code-review.md) §8.7 and §9.

Points marked **(tests prep)** were added when the tests were written: they pin what the description left open, or rename an interface the tests call. "Implementation notes (tests prep)" near the end lists what the stubs leave.

This description is the only source for the new code. It says what the code must do, not how the old code did it. The implementation agent never sees the old bodies and must not look them up in git history.

## Scope

Counted with `scripts/inherited_lines.py` at `56e1d38` (PRs 1 and 2 merged on the rewrite branch, PRs 3–8 described but not built): the service has 514 inherited lines, of which 108 are this PR's units and 2 sit in the prefs listener (see "Who owns what"). `WavWriter.kt` has 18, `WavWriterTest.kt` 16, and the Makefile 39, of which 6 belong to the Termux install target and the variables only it uses.

**Recount at `a9a6b39` (PRs 1–8 built, 2026-12-22):** the script reports 128 lines in its default paths, all in this PR's scope: the service 94 (the units listed below, plus `LEVEL_UPDATE_MS`, `handler`, the screen receiver's `onReceive` and the prefs listener's `when (key) {`, which this PR rewrites as the table below says), `WavWriter.kt` 18 and `WavWriterTest.kt` 16. Every other file reports 0. The catch-all below found no line outside the units this description takes.

### Rewritten from this description

1. **In `WhisperAccessibilityService`** (the class name stays: renaming it turns the service off for every user):
   - the class declaration, the companion object (`instance`, `isEnabled`, `onRunningChanged`, the constants listed under "Interface"), and `handler`;
   - `onServiceConnected`, `onDestroy`, `onInterrupt`, `onAccessibilityEvent`, `queryImeVisible`, the screen receiver (`onTrimMemory` and `onLowMemory` are in `BudgieApp`);
   - the dictation state and sessions: `dictation`, `advanceSession`, `isSessionActive`, `setPending`, `enter` (its state part; its overlay call, PR 5's `showStateOnButton()`, stays), `activeCall`, `watchdog`, `startNetworkStep`, `stopWaiting`, `stopInserting`, `retry`, `worker`;
   - transcription: `transcribe` (except the trimming step, which PR 3 moved into `prepareSamples`), `transcribeLocal`, `transcribeApi`, `whisperTranslates`, `translateWithWhisper`, `pinnedDecode`;
   - results: `handleTranscriptionResult`, `translate`, `startPolishing`, `cleanupDeadline`, `currentCleanupPrompt`, `vocabulary`, `fail`, `failPostProcessing`, `finish`;
   - the local model: `transcriberLock`, `localTranscriber`, `pendingLoads`, `modelLoading`, `failedLoad`, `submitModelTask`, `ensureModelLoaded`, `queueLoad`, `loadIfMissing`, `keepLoaded`, `unloadModel`, `loadModel`, `wantedLoadKey`, `transcriptionThreads`, `threadsForLoad`, and the bodies of PR 6's `syncModel`, `submitCountedLoad` (now `ModelHolder.queue` (review round 1)) and `loadSelectedModelNow`, rebuilt on `ModelHolder` with PR 6's contract unchanged (see "PR 6's model sync" below). PR 6 removed `reloadModel` and `reloadWhisperForLanguage`; nothing brings them back;
   - release and the idle timer: `releaseIdleResources`, `releaseForMemory`, `releaseAfterDictation`, `idleRelease`, `idleAlarmListener`, `idleAlarmSet`, `cancelIdleRelease`, `scheduleIdleRelease`, `scheduleIdleAlarm`;
   - `prefs()`, and the section comments that the script counts ("// --- Local model ---", "// --- State machine ---").

(deep review) Pure passthroughs were inlined after the rewrite: `isSessionActive` and `setPending` (the service calls `state.isActive` and `state.setPending`), `syncModel` (`models.sync`), `cleanupDeadline` (`PostProcessor.cleanupCallTimeoutMs`), `transcriptionThreads` (`threadsForLoad(num_threads, cpu_cluster)`), `DictationFlow.failed` (`stoppedWaiting` with the recording as an `Audio` payload) and `transitionEffects` (the three checks are written in `enter`). The descriptions below name the calls as they are now.
2. **New files** (pure Kotlin, JVM-tested): `DictationState.kt` (the state, the sessions and the transition rules around them), `DictationFlow.kt` (what happens to a transcript and to a reply, and the messages), `ModelHolder.kt` (the local model's load, failed-load memory and release, plus the release rules).
3. **`WavWriter.kt`**, whole file. **`WavWriterTest.kt`**, whole file.
4. **`Vocabulary.kt`**, whole file. Blame shows no inherited line: the file is Budgie's, but it follows an idea from a later phone-whisper fork (rewrite-plan, "Code from other forks"), so it is written again from this description. No credit (owner, 2026-12-21). `VocabularyTest` is Budgie's and stays as it is; this PR adds cases.
5. **The Makefile's `install` target** and the variables only it uses (`-include .env`, `PHONE_HOST`, `SSH_PORT`). `APK` is shared with `build` and `adb-install` and is out of scope.
6. **The final check:** `scripts/inherited_lines.py` gains `ic_retry.xml` in its default paths; `scripts/inherited_allowlist.txt` gains the service's class declaration; `.github/workflows/ci.yml` gains a job that runs the check.
7. **Docs:** README (history and credits, D1), CLAUDE.md (§9 and this PR), CONTRIBUTING.md, CHANGELOG.md.

**Done when:**
- `python3 scripts/inherited_lines.py --check` (with the new default paths) exits 0 on the PR branch, and again on `main` after the merge (D2);
- `python3 scripts/inherited_lines.py -v Makefile` lists none of the install target's lines or its variables (the rest of the Makefile is out of scope);
- the CI job runs it on every pull request and push to `main`.

### Kept as they are (Budgie's or other PRs'; only calls change)

- `Dictation.kt` (`Dictation`, `RetryPayload`, `canEnter`, `holdsNative`, `overlayBusy`), `keepPayload`, `recordingLimitMs`, `recordingWarningMs`, `RECORDING_WARNING_MS`, `shouldTrimModels`, `runOnMain`, and `DictationTest`. They are Budgie's and have no inherited lines. `keepPayload` and `shouldTrimModels` may move into `DictationState.kt` unchanged.
- PR 1: `TextInserter`, `captureTarget`, `deliver`, `reportInsert`, `insertMessage`, `TypingSignals`, `configureEvents`, `requestEvaluate`, `updateOverlayVisibility`'s typing part, `onCreateInputMethod`.
- PR 2: `PostProcessor.process`, `PostProcessor.cleanupCallTimeoutMs`, `TranscriberClient.transcribe`, `TranscriberClient.callTimeoutForPcm`, `ErrorMessages.cloud`/`local`, `Http.CallHandle`, `CloudTarget.missingSetup`/`isConfigured`, `Translation.method`/`prompt`.
- PR 3: `LiveCapture`, `VadPool`, `prepareSamples`, `cancelLive`, `abortRecording`, `cancelRecording`, `startRecording`, `stopAndTranscribe`, `transcribeLive`, `LEVEL_UPDATE_MS`.
- PR 4: `LocalTranscriber` (`create`, `transcribe`, `release`, `availableModels`, `whisperTranslators`, `canTranslateToEnglish`, `isWhisper`, `modelsDir`), `CpuPin`.
- PR 5: `ButtonOverlay` and its `Host` object, `Haptics` (one instance, the service's, passed to the overlay), the arc, `onTap`, `onHold`, `onAccessibilityLongClick`, `onArcRelease`, `onTranslateAction`, `startHeldRecording`, `offeredLanguages`, `WhisperCheck`/`checkWhisper`/`whisperChecked`/`pickTranslation`, `skipCleanupThisDictation`, `openSettings`, `discardFailed`, `showStateOnButton`, `showFeedback`, `cleanupThisDictation`, `translateTo`, `overlayAttached`, `densityDpi`, the display listener, `onConfigurationChanged`, the prefs listener's `BUTTON_ACTION_KEYS`/`BUTTON_LOOK_KEYS` branches, the `COLOR_*` constants.
- PR 6: `ModelSettings.kt` (`modelSyncRequest`, `ModelLoadKey`, `needsReload`, `modelSyncAction`), the prefs listener's branches, `CpuClusters.cappedThreads`, typed prefs.

### Who owns what: every inherited line left at `56e1d38`

Each file the script reports, with its owner. Every count must be zero once PRs 1–9 are merged.

| File | Lines | Owner |
|---|---|---|
| `WhisperAccessibilityService.kt` | 514 | PR 5: 354 (overlay, arc, taps, feedback, vibration, placement, its fields and constants). PR 3: 50 (recording, live path, trimming, `trimmerLock`, `LEVEL_UPDATE_MS`). PR 9: 110 (the units above, and the 2 prefs listener lines PR 6 leaves, see below) |
| `ModelDownloader.kt` 197, `LocalTranscriber.kt` 74, `DownloadService.kt` 50, `ModelDownloaderTest.kt` 90, `LocalTranscriberIntegrationTest.kt` 138, `LocalTranscriberTest.kt` 17 | | PR 4 |
| `MainActivity.kt` 180, `SetupWizardActivity.kt` 168 | | PR 7 |
| `BackgroundSettings.kt` 139, `BackgroundSettingsActivity.kt` 11, `BackgroundSettingsTest.kt` 27 | | PR 8 |
| `SettingsScreen.kt` 133, `Prefs.kt` 65, `AdvancedSettingsActivity.kt` 27, `ButtonSettingsActivity.kt` 23, `AccessibilityDisclosure.kt` 20, `SettingsTileService.kt` 15, `CleanupPromptsActivity.kt` 6, `VocabularyActivity.kt` 4, `CleanupPromptsTest.kt` 10, `PrefsTest.kt` 9, `TestPrefs.kt` 1, `res/drawable/ic_retry.xml` 10 | | PR 6 |
| `LiveSegmenter.kt` 63, `SilenceTrimmer.kt` 55, `Audio.kt` 8, `LiveSegmenterTest.kt` 19, `SilenceTrimmerTest.kt` 9, `MicLevelTest.kt` 2 | | PR 3 |
| `TranslationSettingsActivity.kt` 33, `RadialMenu.kt` 26, `RadialMenuView.kt` 26, `HoldRingView.kt` 19, `Translation.kt` 19, `BudgieView.kt` 7, `EdgeGlowView.kt` 6, `TranslationTest.kt` 50, `ButtonPositionTest.kt` 15 | | PR 5 |
| `WavWriter.kt` 18, `WavWriterTest.kt` 16 | | PR 9 |
| Makefile `install` target and its variables (6 of 39) | | PR 9 |

Inside the service, units that more than one description touches:

| Unit | Owner | How it is resolved |
|---|---|---|
| `enter` | PR 9 (state), PR 5 (`showStateOnButton()`) | PR 9 writes the state part on `DictationState`; the `showStateOnButton()` call stays where PR 5 put it. |
| `handler` / `hideFeedback` | PR 9 / PR 5 | The script files both under one label; `hideFeedback` went to `ButtonOverlay`. |
| `screenLayout`, `safeArea` | PR 5 | The plan listed `screenLayout` under PR 9; PR 5's description took it. |
| `transcribe` | PR 3 (trimming → `prepareSamples`), PR 9 (the rest) | PR 9 calls `prepareSamples` unchanged. |
| `transcribeLocal` | PR 9 | PR 3 counts 3 of its lines but describes none of its behaviour; this description does. |
| prefs listener (`private val prefsListener …`, `when (key) {`) | PR 6 rewrites its branches, but PR 6's done-criterion leaves the service out | If these two lines are still inherited when PR 9 starts, PR 9 rewrites the listener's frame with the branches exactly as PR 6 describes them ("The service follows the model settings"), plus PR 3's `trim_silence` → `VadPool.retryLoad()`. |
| `LEVEL_UPDATE_MS` | PR 3 (PR 5's table says so; PR 3's table omits it) | PR 3 describes it (50 ms). If still inherited, PR 9 rewrites the declaration with the same value. |
| `onAccessibilityEvent`, `queryImeVisible` | PR 9 | PR 1 rewrote the typing logic around them but neither description took these two. Described below. |
| `onDestroy` | PR 9 | It calls PR 1's `inserter.close()`, PR 3's capture shutdown and `VadPool.close()`, and PR 5's `dismissArc`/`overlay.detach()`. |
| `syncModel`, `submitCountedLoad`, `loadSelectedModelNow`, `queueLoad`, `loadIfMissing`, `keepLoaded`, `loadModel`, `wantedLoadKey`, `threadsForLoad`, `unloadModel`, `transcriptionThreads` | PR 9 | PR 6 wrote the sync (`syncModel`, `submitCountedLoad`, `failedLoad` as `ModelLoadKey?`); this PR moves the load, failed-load memory and release into `ModelHolder` and keeps PR 6's contract and names. |
| `Vocabulary.kt` | PR 9 | `VocabularyActivity` (PR 6) and `MainActivity` (PR 7) call it unchanged. |

**Catch-all.** Before the tests for this PR are written, run the script again on the branch with PRs 1–8 merged. Any line still reported in the default paths that no description took belongs to PR 9: describe its behaviour in an addendum to this file (reviewed like the rest) before the implementation starts. Generic lines inside units another PR rewrote (a lone `return`, `} else {`, `try {`) disappear once that unit is deleted and written again in a later commit; if one remains, it is in kept code and is rewritten in place.

## Behaviour

### Service lifecycle

**The companion object** (public API; callers in `MainActivity`, `SetupWizardActivity`, `DownloadService`, `PackageReplacedReceiver` and PR 6's screens use it unchanged):
- `instance: WhisperAccessibilityService?`, `@Volatile`, set only by the service: to itself in `onServiceConnected`, to null in `onDestroy`.
- `isEnabled(context): Boolean`: whether the user turned the service on in the accessibility settings, running or not. It reads `Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES` and passes it to the pure `isListed(setting, packageName, className)` (see "Interface"). Any thread. (tests prep) `isListed` is a top-level `internal` function in `WhisperAccessibilityService.kt`, not a companion member, so the JVM test never loads the service class.
- `onRunningChanged: (() -> Unit)?`: called on the main thread when the service starts and when it stops. `MainActivity` and `SetupWizardActivity` set and clear it.
- `loadSelectedModelNow()` (PR 6's public method) stays public with that name.

**`onServiceConnected`** (main thread), in this order:
1. `instance = this`.
2. Cancel the update notice (`UpdateNotice.NOTIFICATION_ID`): the service is on again.
3. `onRunningChanged?.invoke()`.
4. `configureEvents()` (PR 1).
5. Attach the overlay (PR 5's `overlay.attach()`, with its colors). There is no `overlayAttached` flag: the overlay keeps its own fields only once its window was added (review round 1).
6. Register the screen receiver for `ACTION_SCREEN_OFF`, `ACTION_SCREEN_ON` and `ACTION_USER_PRESENT`, not exported (`ContextCompat.registerReceiver` with `RECEIVER_NOT_EXPORTED`).
7. Register the prefs listener.
8. PR 5's display state (density, rotation, display listener on `handler`).
9. In local mode with `lazy_model_load` off: `loadSelectedModelNow()`. It only queues work on the model thread.

Nothing else runs at start: no model scan, no VAD load, no alarm, no file work on the main thread.

**`onDestroy`** (main thread), in this order:
1. `state.destroy()` (see "The dictation state"): under the state lock it marks the service destroyed, advances the session and writes `Idle`. It returns the active call, which is then cancelled. **This is the §8.7 fix:** the old code wrote `dictation = Idle` outside the lock, where a worker's `setPending` could interleave.
2. `instance = null`, then `onRunningChanged?.invoke()`.
3. Reset `translateTo` and `cleanupThisDictation` (PR 5's fields).
4. Cancel the idle timer (`cancelIdleRelease`), then `handler.removeCallbacksAndMessages(null)` (this also drops the watchdog and the recording timers).
5. Unregister the prefs listener; unregister the screen receiver (an `IllegalArgumentException` for one never registered is ignored); unregister PR 5's display listener.
6. PR 5: dismiss the arc, `overlay.detach()`.
7. PR 3: end the capture as its description says (`cancelLive` on the main thread; the recorder is released by its reader thread; nothing is joined on the main thread).
8. PR 1: `inserter.close()` (after any queued insert, frees the captured field and ends the insert thread).
9. Queue one last task on the model executor **directly** (`submitModelTask` refuses work once destroyed): unload the model (`ModelHolder.unload`, which also unpins) and `VadPool.close()`. The task catches and logs any `Throwable` ("Cleanup after destroy failed"): an exception on a pool thread ends the process. If the executor rejects it (already shut down), log it and close `VadPool` on the main thread, as PR 3's description and CLAUDE.md say: that is quick (a detector still in use is freed when it comes back), while the model is left alone, since only the model thread may free it. Practically unreachable: only `onDestroy` shuts the executor down, after this step (review round 1).
10. `modelExecutor.shutdown()`, then `super.onDestroy()`.

Work still queued on the model thread finds the service destroyed and does nothing (every task checks); a load that finishes after this releases what it loaded.

**`onInterrupt`**: does nothing (the service gives no spoken or haptic feedback that could be interrupted).

### Events the service listens to

**`onAccessibilityEvent(event)`** (main thread; PR 1's `configureEvents` decides which events arrive):
- a null event, or any event while none was asked for (`wantedEvents` 0: "always" without an app list): ignored;
- `TYPE_WINDOWS_CHANGED` whose `windowChanges` is non-zero and has neither `WINDOWS_CHANGE_ADDED` nor `WINDOWS_CHANGE_REMOVED`: ignored (a window moved or changed focus; the keyboard can't have come or gone), unless the app list follows the app in front and the change has `WINDOWS_CHANGE_FOCUSED` (1.13.1);
- any other `TYPE_WINDOWS_CHANGED`: the keyboard state is stale (`imeDirty = true`);
- then, for every event not ignored, `requestEvaluate()` (coalesced, PR 1).

**`queryImeVisible()`** (main thread; PR 1's visibility code calls it only when `TypingSignals.needsImeVisibility`): true when `windows` holds a window of type `AccessibilityWindowInfo.TYPE_INPUT_METHOD`. It needs `flagRetrieveInteractiveWindows` (without it `windows` is empty). Any exception from `getWindows` counts as false.

**The screen receiver** (`onReceive`, main thread):
- `ACTION_SCREEN_OFF`:
  - while recording, with `cancel_on_screen_off` on: PR 3's `cancelRecording` (the pocket recording is dropped, "Screen off: recording cancelled", PR 3's text (review round 1));
  - with `release_on_screen_off` on: post `releaseIdleResources(REASON_SCREEN_OFF)`;
  - `requestEvaluate()` (the keyguard hides the button).
- `ACTION_SCREEN_ON`: `requestEvaluate()`. With a lock delay the keyguard engages after the screen went off; "always" mode follows no events, so this is its only chance to hide the button on the lock screen.
- `ACTION_USER_PRESENT`: post `{ imeDirty = true; requestEvaluate() }` (keyboard and focus events around unlocking can arrive while still locked).

**The prefs listener** (main thread): PR 6's branches (model settings → merged sync request; `overlay_mode` → `configureEvents` and `requestEvaluate`; `idle_release_minutes` → `scheduleIdleRelease`), plus PR 3's `trim_silence` → `VadPool.retryLoad()`. Nothing else.

**Memory pressure:**
- `BudgieApp.onTrimMemory(level)`: `super`, then, when `shouldTrimModels(level)`, the owner's `onMemoryPressure("memory trim $level", isSevereTrim(level))`.
- `BudgieApp.onLowMemory()`: `super`, then the owner's `onMemoryPressure("low memory", severe = true)`. The service doesn't override either: both would report the same pressure twice.
- `onMemoryPressure(reason, severe)` posts the discard below, then `releaseIdleResources(reason)`, to the main thread.
- At `TRIM_MEMORY_RUNNING_CRITICAL`, `TRIM_MEMORY_COMPLETE` or `onLowMemory` (`isSevereTrim`), a recording kept for a retry is discarded first, but only when it is larger than 5 MB (`Dictation.OUT_OF_MEMORY_FLOOR_BYTES`, about 2.5 minutes; `dropsWhenOutOfMemory`). A smaller recording and a kept text stay. The discard shows "Recording discarded: the phone is out of memory" and doesn't vibrate.
- Since Android 14 the system may send neither to a bound accessibility service; the idle timer and the screen-off release are what free the models there. Keep the comment that says so.

### The dictation state and sessions (`DictationState`)

One object holds what the old fields `dictation`, `destroyed`, `activeSessionId`, `nextSessionId`, `activeCall` and `sessionLock` held. All writes happen under its own lock; reads of `current`, `destroyed` and the active session are volatile and lock-free.

- **`current: Dictation`**, starts `Idle`.
- **`destroyed: Boolean`**, starts false; set once by `destroy()`.
- **`activeSession: Long`**: the active session ID; 0 (no session) until the first `advance`.
- **`advance(): Long`**: under the lock, the next session ID (1, 2, 3, …), which becomes the active one. Every older ID is now stale. The service's `advanceSession()` calls it and then `models.forgetFailure()`, so each dictation and each retry may try a model that failed to load once more.
- **`isActive(id)`**: `!destroyed && id == active`. No special case for 0: before the first `advance`, 0 is the active ID, as `enter` also treats it (review round 1). (deep review) A session whose dictation ended (`Idle` or `Retry` written) is no longer active, see `enter` step 5.
- **`setPending(id, payload): Boolean`**: under the lock, only if `isActive(id)` and `current` is `Transcribing` of that same session: `current = current.copy(payload = payload)` ((tests prep) the copy keeps `isPolishing`), and true. Otherwise nothing and false (a callback that lost the race against a newer dictation can't overwrite its retry payload). Any thread.
- **`enter(next, sessionId): Dictation?`** (called from the service's `enter`, on the main thread): under the lock,
  1. destroyed → null;
  2. `sessionId` given and not the active one → null (silently: a late callback);
  3. `!current.canEnter(next)` → log "Ignored dictation $current -> $next" (warning) and null;
  4. `written = keepPayload(current, next)` (a worker may have stored the retry payload after `next` was built); `!current.canEnter(written)` → log and null;
  5. `current = written`; when `written` is not `Transcribing`, the active call is forgotten (not cancelled: the step ended). (tests prep) A polishing copy (`Transcribing` again) keeps the call. (deep review) When `written` is `Idle` or `Retry`, the dictation ended: the session advances in the same hold, so every later `enter`, `setPending` and `attachCall` of the ended session is refused and its callbacks are dropped. The retry payload lives in the `Retry` value, not in the session, so `retry` and the discard still read it (they advance before they write);
  6. return `written` (which can differ from `next`: the kept payload).
  `sessionId` null skips only step 2.
  (review round 1) Two more refusals, beyond `canEnter`: a session whose dictation ended can't write again, so a late second `finish`/`fail` can't turn its `Retry` into `Idle` and drop the payload ((deep review) this is now step 5's advance, refused by step 2; the recorded "ended session" is gone); and `Inserting` → `Inserting` is refused (logged as in step 3), since `canEnter` accepts an equal state and a second deliver would insert the text twice.
- **`attachCall(id, call): Boolean`**: under the lock, if `isActive(id)` the call becomes the active call (replacing an earlier step's) and true is returned; otherwise false, the state does not keep the call, and the caller cancels it after the lock is released (a step of a dictation that is no longer active sends nothing).
- **`abandonTranscribing(): Abandoned?`** (for "stop waiting"): under the lock, null when destroyed or `current` is not `Transcribing`. Otherwise it advances the session, reads the payload of `current`, takes the active call (clears it), and returns `Abandoned(payload, call)`. (tests prep) It neither cancels the call nor changes `current`: the service cancels after the lock and then enters `Retry` or `Idle` without a session ID. Reading the payload and advancing in one lock hold closes a race the old code had: a `setPending` landing between the read and the advance was lost, so a stop during the start of a cleanup could discard the transcript instead of keeping it.
- **`destroy(): Http.CallHandle?`**: under the lock, `destroyed = true`, advance, `current = Idle` (from any state), take the active call and return it (not cancelled: the service cancels it). Every later `enter`, `setPending`, `attachCall` and `abandonTranscribing` is refused, and `isActive` is false for every ID, also for IDs a later `advance` hands out.

Rule: nothing is called out of the lock while it is held (no cancel, no log of a long string, no callback). The lock is a leaf: no other lock is taken while holding it. (The log of a refused transition is written after the lock is released, with the states' kinds only.)

### Moving between states (`enter`)

`enter(next, sessionId = null, onEnter = {})` may be called from any thread. It hops to the main thread with `runOnMain` (which runs at once when already there; keep the `@SuppressLint("ThreadConstraint")` direct call and its comment: Lint does not treat `Handler.post` as a hop) and there:
1. `val written = state.enter(next, sessionId) ?: return`.
2. `onEnter()` (it shows the message that goes with the transition; it runs only when the transition happened).
3. The effects of the state written ((deep review) checked in `enter` itself; `transitionEffects` and its test are gone):
   - not `Recording`: remove the recording warning and the recording limit timers (PR 3's);
   - not `Transcribing` (a polishing copy is `Transcribing`): remove the watchdog;
   - PR 5's two overlay calls (appearance and visibility), unchanged;
   - `Idle` or `Retry` (the dictation ended): take `releaseAfterDictation` (and clear it); with a deferred reason ((deep review) only then is `isInteractive` asked), `releaseAtEnd(deferred, screenOn = powerManager.isInteractive)` gives a reason to release now (`releaseIdleResources(reason)`) or null, in which case `scheduleIdleRelease()`;
   - `Recording`, `Transcribing`, `Inserting`: `cancelIdleRelease()`.

Only real transitions happen (`canEnter`, plus `DictationState.enter`'s two refusals above (review round 1)); `deliver` also enters `Inserting` only from that session's `Transcribing` (review round 1). `Inserting` has no retry payload, so a hold during the insert cannot offer the text for a retry and insert it twice.

### Transcribing

`transcribe(pcm, trim, sessionId)` runs on a `Budgie:transcribe` worker (PR 3's `stopAndTranscribe` starts it for the normal path; `retry` starts it with `trim = false`). It returns at once if the session is not active. Then `route(trim, whisperTranslates(), useLocal, cleanAudio)`:

| Route | When | What is sent |
|---|---|---|
| `CLOUD_AS_RECORDED` | cloud, no trim, no Whisper translation, `clean_audio` off | `transcribeApi(pcm, upload = pcm)` |
| `CLOUD_NORMALIZED` | cloud, no trim, no Whisper translation, `clean_audio` on | a copy of `pcm` through `Audio.normalizePcm` (log "Normalized level: gain X dB"), then, if the session is still active (review round 1), `transcribeApi(pcm, upload = copy)`; no float round trip |
| `CLOUD_PREPARED` | cloud with trim | `prepareSamples(pcm, trim, normalize)`; null → `fail(pcm, "No speech detected")`; else `transcribeApi(pcm, upload = Audio.floatsToPcm(samples))` |
| `WHISPER_TRANSLATION` | `whisperTranslates()` | `prepareSamples`, then "Translating with Whisper…" (1500 ms) and `submitModelTask { translateWithWhisper(pcm, samples, id) }` |
| `LOCAL` | local mode | `prepareSamples`, then the local path below |

(tests prep) `route` checks in this order: `whisperTranslates` → `WHISPER_TRANSLATION` (whatever the mode and the other flags), local → `LOCAL`, trim → `CLOUD_PREPARED`, `normalize` → `CLOUD_NORMALIZED`, else `CLOUD_AS_RECORDED`.

The session is checked again after `prepareSamples` (it can take a moment). The raw `pcm` is what a failure keeps for a retry, never the trimmed or normalized copy.

**`whisperTranslates()`**: `translateTo` is set and `Translation.method(translateTo, cleanup target configured, LocalTranscriber.whisperTranslators(this).isNotEmpty()) == WHISPER` (English only, and only without a configured cleanup provider).

**Local path** (still on the worker):
- No model loaded, no load pending, and no model installed (`LocalTranscriber.availableModels` empty): `fail(null, "No local model. Download one in the Budgie app.")`. **Local mode never falls back to the cloud.**
- Otherwise `ensureModelLoaded()` (cancels the idle timer; queues a load-if-missing on the model thread; never checks from the calling thread whether a model is loaded, so an unload already running is followed by a load).
- If no model is loaded yet and the session is active: "Loading model…" (1500 ms).
- `submitModelTask { transcribeLocal(pcm, samples, id) }`, queued behind the load, so it runs as soon as the model is ready.

**`transcribeLocal`** (model thread):
- Session not active: return.
- `models.use { model -> … }` (it runs on the model thread, so no unload can come during the decode; (deep review) there is no holder lock):
  - no model (the load failed or found nothing): the result is a failure "Couldn't load the local model", with the recording;
  - otherwise `pinnedDecode { model.transcribe(samples, SAMPLE_RATE) }` and log "Local transcription: Xms, Ys audio".
- **After `use` returns**, report: `handleTranscriptionResult(text, RECOGNIZED, id)` or `fail(pcm, message)`.
- (review round 1) A `Throwable` from that report (reading the vocabulary or the prompt, setting up the cleanup request) is logged ("Handling the local transcript failed") and becomes `fail(pcm, "Something went wrong (<class>)")`; otherwise the button would stay in `Transcribing` with no watchdog. `fail` does nothing once the state has moved on.
- Any `Throwable` (an `OutOfMemoryError` from a long recording with a large model included) is logged ("Local transcription failed") and becomes `fail(pcm, ErrorMessages.local(e))`, which has its own message for out of memory.

**`pinnedDecode(block)`**: `CpuPin.beforeDecode(cluster)`, the block, and `CpuPin.afterDecode()` in a `finally`.

**`translateWithWhisper(pcm, samples, id)`** (model thread). Never two models in memory:
- Session not active: return.
- If the loaded model can translate to English (`canTranslateToEnglish`): decode with `translateToEnglish = true` under `models.use`, pinned.
- (review round 1) If nothing is loaded and the wanted model (`wantedLoadKey().model`) is one of the translators (the selected multilingual Whisper, freed meanwhile, say by an idle release while in `Retry`): load it as the model, at once on this thread (`ModelHolder.loadWantedHere`, local mode only, honouring a failed key; counted as a pending load while it runs, and a model it brings calls `onLoadSettled`, so a release or a hold meanwhile sees it and the idle countdown starts (review round 2)), check the session, and decode with it as above. It stays loaded, so it isn't loaded once for this and again after. If that load failed, the folder is not loaded again as a temporary Whisper below: another translator is used if there is one, else `fail(pcm, "Couldn't load the Whisper model for translation")` (review round 2). (deep review) Only a load that really ran counts: `loadWantedHere` returns true when it tried the wanted key (or skipped it as the failed key), and false when it tried nothing (cloud mode, destroyed, a model loaded, none installed). In cloud mode it tries nothing, so the selected Whisper stays available to the temporary path below; before, it was excluded there and every try failed.
- Otherwise:
  - the first of `LocalTranscriber.whisperTranslators(this)`; none → `fail(pcm, "No Whisper model for offline translation")`;
  - remember that the selected model must come back (`swapped = true`), `models.unload()`;
  - session not active: return (the `finally` below still queues the selected model);
  - `CpuPin.prepareLoad(cluster)`; `LocalTranscriber.create(dir, threadsForLoad(num_threads, cpu_cluster), language)` ((deep review) the threads are worked out after `prepareLoad`, as before); an `Error` from `create` (it catches only exceptions) clears the pin and is rethrown; null → clear the pin and `fail(pcm, "Couldn't load Whisper for translation")`;
  - `CpuPin.afterLoad(cluster)`; session not active → nothing is decoded, and nothing is reported (review round 1); then `beforeDecode`, decode with `translateToEnglish = true`, and in a `finally` release this Whisper and, in a nested `finally` (so a release that throws still unpins (review round 1)), `CpuPin.clear()`.
  - This temporary Whisper is a local of the task: no other thread can reach it, so it needs no lock. Model-thread tasks are serialized, so no load or sync runs in between.
- Report after any lock: `handleTranscriptionResult(text, WHISPER_TRANSLATION, id)`.
- Any `Throwable`: log "Whisper translation failed" and `fail(pcm, ErrorMessages.local(e))`.
- `finally`: if `swapped`, `ensureModelLoaded()`. It is queued after this task, so the text is inserted before the selected model loads again.

**`transcribeApi(pcm, upload, id)`** (worker):
- `transcriptionTarget().missingSetup` → `fail(pcm, "Set the $missing in Budgie")`.
- `startNetworkStep(id, TranscriberClient.callTimeoutForPcm(upload.size))`. Custom servers included: their transcription keeps its deadline and the watchdog (owner's decision, §3 of the review).
- `TranscriberClient.transcribe(upload, target, language, handle)`. In the callback: session not active → drop; otherwise `afterCloudTranscription(result)`: a transcript (possibly null: nothing recognized) goes to `handleTranscriptionResult(text, RECOGNIZED, id)`; a failure to `fail(pcm, message)`.

**`worker(pcm, id, block)`**: a new thread named `Budgie:transcribe` running `block`; any `Throwable` that escapes is logged and becomes `fail(pcm, "Something went wrong (${e.javaClass.simpleName})")`, so the button offers a retry instead of hanging in `Transcribing`.

### After the transcript

`handleTranscriptionResult(raw, source, id)` may be called on any thread (worker, model thread, OkHttp, or main for a retried text). Session not active: return. Then `afterTranscript(raw, source, translateTo, cleanupThisDictation, cleanupTarget.isConfigured, vocabulary())` decides ((tests prep) it returns a `TextStep`), and the service acts:

| Step | Service action |
|---|---|
| `Finish(message)` | `finish(message)` |
| `Insert(text, feedback)` | `deliver(text, id, feedback)` (PR 1) |
| `KeepText(text, message)` | `failPostProcessing(text, message)` |
| `Translate(text, language)` | the model step below with `Translation.prompt(currentCleanupPrompt(), language pref, language)`; the reply goes through `afterTranslation` |
| `CleanUp(text)` | the model step below with `currentCleanupPrompt()`; the reply goes through `afterCleanup` |

The rules of `afterTranscript`, in order:
1. `raw` null or blank → `Finish("No speech detected")`, whatever the source and the other inputs.
2. `text` = `vocabulary.apply(raw)` for a `RECOGNIZED` transcript; `raw` unchanged for `WHISPER_TRANSLATION` (the vocabulary fixes the transcript in its own language, not a translation) and for `KEPT_TEXT` (a retried text already went through it).
3. `language` = `translateTo`, except for `WHISPER_TRANSLATION` (already translated).
4. `language` set: `Translate(text, language)` if the cleanup provider is configured, else `KeepText(text, "Translation needs an AI cleanup provider (API key)")`. A translation never inserts untranslated text.
5. This dictation is not cleaned up (`cleanupThisDictation` false), or it is a `WHISPER_TRANSLATION`: `Insert(text)`.
6. Cleanup provider not configured: `Insert(text, "AI cleanup is not set up (provider or API key). Raw text inserted.")`.
7. Otherwise `CleanUp(text)`.

(tests prep) The text is never trimmed here: `Insert`, `Translate`, `KeepText` and `CleanUp` carry it as the vocabulary left it. `Insert(text)` has `feedback = null`.

**The model step** (cleanup or translation), any thread:
1. `startPolishing(id)`: posts to the main thread; if `current` is still `Transcribing` of this session, `enter(current.copy(isPolishing = true), id)` (the budgie stops pecking and preens).
2. `state.setPending(id, RetryPayload.Text(text))`: from now on a stop or a watchdog keeps the transcript, not the recording.
3. `handle = startNetworkStep(id, PostProcessor.cleanupCallTimeoutMs(target, text, geminiThinkingLevel))` ((deep review) called directly; the `cleanupDeadline` wrapper is gone) (the sum of every request the step may send; null for a custom server).
4. `PostProcessor.process(text, prompt, target, handle, geminiThinkingLevel)`. Its callback (OkHttp's thread, or at once on this thread): session not active → drop; otherwise act on `afterCleanup(text, reply, vocabulary)` or `afterTranslation(text, reply)`.

The replies:
- **`afterCleanup`**: a non-blank reply → `Insert(vocabulary.withoutInventedTerms(text, reply))` (the model may still respell a term; the list wins. A term that the sent text did not hold goes back to the sent words; other cleanup edits stay). A blank or failed reply → `Insert(text, "AI cleanup failed ($reason). Raw text inserted.")`, `$reason` = `ErrorMessages.cloud(error, statusCode)`. A failed cleanup never costs the text.
- **`afterTranslation`**: a non-blank reply → `Insert(reply)`, unchanged (no vocabulary on a translation). A blank or failed reply (a blank reply without an error included: `$reason` is then `ErrorMessages.cloud(null, null)`) → `KeepText(text, "Translation failed: $reason")`: nothing is inserted, the transcript is kept, and a tap repeats only the translation.
- **`afterCloudTranscription`**: non-blank `text` → `Transcript(text)`, unchanged, even with an error; no text (null or blank) and no error → `Transcript(null)` (nothing recognized → "No speech detected"); otherwise (an error) → `Failed(ErrorMessages.cloud(error, statusCode))`. (tests prep) A blank text with an error is a failure.

**`currentCleanupPrompt(transcript)`**: `CleanupPrompts.selectedText(prefs)`, plus, if any vocabulary entry appears in this transcript, a blank line and `vocabulary.promptHint(transcript)`. Used for cleanup and, inside `Translation.prompt`, for translation.

**`vocabulary()`**: `Vocabulary.parse(vocabulary pref)` (cached by the raw text, so this is cheap on every dictation).

### Failures, endings and their messages

Each is a pure outcome (`DictationFlow`) that the service applies with `enter(next, id) { showFeedback(message, durationMs) }`. All may be called from any thread. (deep review) `fail(pcm, message)` uses `stoppedWaiting(pcm?.let(RetryPayload::Audio), message)`: its rows are the same as stop waiting's.

| Function | Next state | Message | ms |
|---|---|---|---|
| `fail(pcm, message)`, with a recording | `Retry(Audio(pcm))` | message + `RETRY_HINT` | 5000 |
| `fail(null, message)` | `Idle` | message | 4000 |
| `failPostProcessing(text, message)` | `Retry(Text(text))` | message + `RETRY_HINT` | 6000 |
| `finish(message?)` | `Idle` | message, if any | 2000 |
| stop waiting, with a payload | `Retry(payload)` | message + `RETRY_HINT` | 5000 |
| stop waiting, without | `Idle` | message | 4000 |
| `stopInserting` | `Idle` | "Stopped waiting for the app" | 3000 |

`RETRY_HINT` is `"\nTap to retry, ✕ to discard"`. Other fixed texts, unchanged: "Retrying…" (1200 ms), "Loading model…" (1500), "Translating with Whisper…" (1500), "No reply from the server" (the watchdog), and every message quoted in the sections above. PR 5 passes "Stopped waiting" for a hold.

### Retry, stop waiting, stop inserting

**`retry()`** (main thread; PR 5's tap in `Retry` calls it):
- `current` is not `Retry`: `enter(Idle)` and return.
- `id = advanceSession()`; `captureTarget()` (a retry is tapped where the text should go now).
- `enter(Transcribing(id, payload), id)` (the payload stays on the state, so a hold or a watchdog during the retry keeps it), then "Retrying…" (1200 ms).
- `Text`: `handleTranscriptionResult(text, KEPT_TEXT, id)`. With `translateTo` still set it translates again; otherwise it cleans up again.
- `Audio`: `worker(pcm, id) { transcribe(pcm, trim = false, id) }`. No trimming on retry: if the VAD found no speech, the user wants the raw audio tried.

**`stopWaiting(message)`** (main thread; PR 5's hold in `Transcribing`, and the watchdog):
- `state.abandonTranscribing()` → null: return (not transcribing, or destroyed).
- `models.forgetFailure()`: it advanced the session, and every advance lets the next try load a failed model again (review round 2).
- Cancel the returned call (after the lock).
- `enter(Retry(payload))` with "+ hint", 5000 ms, or `enter(Idle)` with the message, 4000 ms (no session ID: the session has already advanced; the transition is legal from `Transcribing`).
- Results of the abandoned session arrive later and are dropped by their session checks.

**`stopInserting()`** (main thread; PR 5's hold in `Inserting`): when `current` is `Inserting` and not destroyed: `advanceSession()`, then `enter(Idle)` with "Stopped waiting for the app" (3000 ms). The insert may still land in the app; PR 1 reports its result.

### Network steps and the watchdog

`startNetworkStep(id, deadlineMs): Http.CallHandle` (any thread):
1. A new `Http.CallHandle`. `state.attachCall(id, handle)`; false → `handle.cancel()` (the step sends nothing).
2. On the main thread (`runOnMain`): if the session is no longer active, do nothing (a stale step must not replace the watchdog of the dictation that followed it). Otherwise remove the current watchdog; with a deadline, post a new one after `watchdogDelayMs(deadlineMs)` = `deadlineMs + WATCHDOG_MARGIN_MS` (15 000 ms; (tests prep) null for null, 15 000 for 0). When it runs: if the session is still active and `current` is `Transcribing`, `stopWaiting("No reply from the server")`.
3. Return the handle; the requests go through it, so `stopWaiting` can cancel them.

The deadlines are the requests' own (PR 2): the watchdog is the backstop if a reply is lost. A cleanup or translation on a custom server has no deadline and no watchdog (it may be a slow model on the user's computer); OkHttp's 120 s read timeout still applies, and a hold still stops it.

### The local model (`ModelHolder`)

`ModelHolder<M>` keeps the one loaded model and every rule about loading it. It is generic over the model type so that JVM tests use a fake; the service uses `ModelHolder<LocalTranscriber>` with a `LocalModelSource` that it implements (Android side). All loads, unloads and decodes run on the model thread (`modelExecutor`, one thread named `CpuPin.MODEL_THREAD`, 60 s keep-alive, `allowCoreThreadTimeOut`).

**State** (readable from any thread, volatile):
- `loaded: Boolean`, `loadedKey: ModelLoadKey?` (PR 6's key of what was loaded; cleared on unload).
- `loading: Boolean`: true from the moment a load or sync is queued until its task ends (a counter, `pendingLoads`). A release asked for meanwhile counts it as something to free.

**Queued operations** (any thread; each submits one task through `submit`, the service's `submitModelTask`; if submission is refused, the pending count is put back):
- **`ensureLoaded()`**: when the task runs, if not destroyed, in local mode, and nothing is loaded: load the wanted model. The check happens on the model thread, never in the caller.
- **`sync(allowLoad, retryFailed = false)`** (PR 6's `syncModel`, its contract kept): on the model thread, if not destroyed: `wanted = source.wantedKey()` in local mode, else null ((tests prep) so in cloud mode a remembered failure is forgotten). If `retryFailed`, or `wanted` differs from `failedKey`, forget the failure first (here, on the model thread, since loads write `failedKey` on it too): going back to a model that failed tries it again. Then do what `modelSyncAction(useLocal, loadedKey, loadedIsWhisper, wanted, allowLoad)` says: `NONE`; `LOAD` (load if missing); `UNLOAD`; `RELOAD` = unload **first** (`release`, then `afterUnload`), then load, so two large models are never in memory at once. (tests prep) A reload whose new load fails leaves nothing loaded, with `failedKey` = the new key. The task reports whether it loaded a model. A sync counts as a pending load.
- **`loadNow()`**: `sync(allowLoad = true, retryFailed = true)`. The service's public `loadSelectedModelNow()` calls it (PR 6: `DownloadService` on `Done`, and `onServiceConnected`).
- **Counting and the idle countdown** (PR 6's `submitCountedLoad(restartIdle, load)`, now `ModelHolder.queue` (review round 1)): every queued load or sync increments the pending count before it is submitted and decrements it in a `finally` (or at once if submission is refused). Afterwards, unless destroyed, `scheduleIdleRelease()` is posted to the main thread when `restartIdle` is set (`ensureLoaded`, whose caller cancelled the countdown; even if the load threw) or when the task loaded a model. A sync that changed nothing leaves a running countdown alone.

**Model-thread operations** (called only from model-thread tasks):
- **`unload()`**: clear the model and `loadedKey`, release the model, then `source.afterUnload()` (the service's implementation calls `CpuPin.clear()`), whether or not a model was loaded.
- **`use(block: (M?) -> T): T`**: runs `block` with the current model (or null). Decodes run inside; results are reported after it returns.

(deep review) The holder has no lock. Every load, unload, `use` and the destroy task run on the model thread, whose tasks run one at a time, so no unload can free the model during a decode. The model reference is volatile, so `loaded` and `loadedKey` read from other threads see the latest write.

**A load** (inside `ensureLoaded`/`sync`):
1. `key = source.wantedKey()`: the model folder the load would use (the selected `model_name` if installed, else the first installed, else none), PR 6's `modelLoadKey` (the stored thread count capped to the cores only; the cap to a pinned cluster's usable cores is applied by the load (review round 1)), the `cpu_cluster` value and the language. None → log "No usable local model" and stop.
2. `key == failedKey` → stop. A load that failed isn't tried again with the same key until `forgetFailure()` (each new dictation or retry, and `loadNow`): a failing load can take seconds, and the start and the end of a recording would both try it.
3. `source.load(key)`. The service's implementation pins for the load and unpins after it (`CpuPin.prepareLoad(cluster)`; then `afterLoad(cluster)` on success, `clear()` on null **or on any `Throwable`**, in a `finally`), then `LocalTranscriber.create(dir, threads, language)`. An `Error` must not leave the model thread pinned.
4. Null or a `Throwable` (logged: "Model load failed"): `failedKey = key`, nothing loaded. Success: `failedKey = null`. (tests prep) The holder catches any `Throwable` from `source.load`, an `Error` included, and never rethrows it: the task ends normally, and `ensureLoaded`'s `onLoadSettled` still runs.
5. If the service was destroyed meanwhile, release what was loaded and keep nothing.
6. Otherwise store it, with `loadedKey = key`, and log "Local model loaded".
7. The pending count and the idle countdown follow "Counting and the idle countdown" above.

(tests prep) `onLoadSettled` is the service's "post `scheduleIdleRelease()`". It is called at the end of each queued task when not destroyed and either the task came from `ensureLoaded` (also in cloud mode, without an installed model, or after a failed load) or the task loaded a model (`sync`, `loadNow`). A task that finds the service destroyed does nothing, calls nothing, and still puts the pending count back. `unload()` calls `afterUnload` also when nothing was loaded, and `release` only for a loaded model.

The model and its key are stored together in one place (PR 6's `keepLoaded`; one volatile write since the deep review), so a loaded model always has its key and `loadedKey` is null exactly when nothing is loaded. The thread count used by a load is the key's stored count, capped at load time (`threadsForLoad(key.threads, key.cluster)`), not a fresh read of the pref.

**`transcriptionThreads()`**: (deep review) gone; the temporary Whisper calls `threadsForLoad(num_threads, cpu_cluster)`, which is the same `CpuClusters.cappedThreads(threads, available processors, CpuPin.maskFor(cluster)?.size)` (PR 6).

**`hasLoadedNative()`** (main thread): `models.loaded || vadPool.loaded` (PR 3's).

**Release** (`releaseIdleResources(reason)`, main thread). `releaseDecision(reason, destroyed, hasLoadedNative(), models.loading, current.holdsNative)`:
- `NOTHING`: destroyed, or nothing loaded and no load pending; or a dictation holds the models and the reason is `REASON_INACTIVITY` (an idle timer that fires just as a dictation starts has nothing to catch up on).
- `LATER`: a dictation holds the models (`Recording`, `Transcribing`, `Inserting`) and the reason is anything else: `releaseAfterDictation = mergeDeferred(releaseAfterDictation, reason)`: a later reason replaces an earlier one, except that `REASON_SCREEN_OFF` never replaces another reason, which `releaseAtEnd` would otherwise drop once the screen is on again (review round 1: "low memory" then "screen off" stays "low memory"). `enter` handles it when the dictation ends: it releases then, except a screen-off release while the screen is on again (`releaseAtEnd`).
- (tests prep) Any reason other than `REASON_INACTIVITY` ("low memory", "memory trim $level", `REASON_SCREEN_OFF`) waits (`LATER`) during a dictation.
- `NOW`: `cancelIdleRelease()`, then `submitModelTask`: if still not destroyed and `current` still doesn't hold the models (a recording that started after this was queued keeps them; then, for any reason but `REASON_INACTIVITY`, `releaseIdleResources(reason)` is posted back to the main thread, which defers it as `LATER` (review round 1); a screen-off reason is dropped there if the screen is on again, as `releaseAtEnd` does (review round 2)), log "Releasing native models ($reason)", `models.unload()` and `vadPool.release()`. A load queued before this task runs first, so a release asked for during a load frees what that load brought.

**Reasons** (log text): `REASON_INACTIVITY` = "inactivity", `REASON_SCREEN_OFF` = "screen off", "memory trim $level", "low memory".

**The idle timer** (`idle_release_minutes`, default 5; 0 = off):
- `scheduleIdleRelease()` (main thread): `cancelIdleRelease()`; then `idleReleaseDelayMs(minutes, hasLoadedNative(), current.holdsNative)` (null for `minutes <= 0` ((tests prep) negative included), nothing loaded, or a dictation holding the models; else `minutes × 60 000`); null → nothing; otherwise `scheduleIdleAlarm(delay)`.
- `scheduleIdleAlarm(delay)`: an **inexact** `AlarmManager.set(ELAPSED_REALTIME, now + delay, "Budgie:idleRelease", idleAlarmListener, handler)`: sleep time counts, and the phone does not wake from Doze for this work; the release runs when the phone next wakes. Under `idleAlarmLock`, `idleAlarmSet = true`. Without an `AlarmManager`, `handler.postDelayed(idleRelease, delay)` stands in.
- `idleAlarmListener` (main thread): under the lock `idleAlarmSet = false`, then `releaseIdleResources(REASON_INACTIVITY)`.
- `cancelIdleRelease()` (any thread: `ensureModelLoaded` calls it from the worker): remove the handler fallback; under `idleAlarmLock`, only if `idleAlarmSet`, clear it and `AlarmManager.cancel(idleAlarmListener)`. It runs on every state change and every load, so it makes its binder call only when an alarm is set. The lock also keeps a set and a cancel from crossing.
- A stored `idle_timer_mode` value is ignored.

**`lazy_model_load`** (default on): the service doesn't load at start; the first dictation's `ensureModelLoaded` does. Off: `onServiceConnected` loads at once (PR 6 also applies a change at once).

**`submitModelTask(task): Boolean`** (any thread): false once destroyed or when `execute` throws (a rejection after shutdown, or any other `Throwable`, so a counted load always gets its count back; review round 1); otherwise the task runs wrapped in a `try` that logs any `Throwable` ("Model task failed"): an exception escaping a pool thread ends the process. Tasks that answer a dictation catch their own failures and report them.

### Vocabulary (`Vocabulary.kt`)

Your own words and names. Stored in the `vocabulary` pref, one entry per line: `Term = heard1, heard2`, or just `Term`. The public API stays exactly as `VocabularyActivity`, `MainActivity` and the service call it (see "Interface").

**Parsing a line** (`parseLine`, private):
- Trim the line. Empty, or starting with `#` (a comment): no entry.
- The term is the text before the first `=`, trimmed. An empty term: no entry (so `= x` is skipped).
- Without `=`, no heard spellings. With it, the text after the first `=` split on `,`, each trimmed; empty ones and ones equal to the term (exactly) are dropped. Order and repeats otherwise kept. (tests prep) "Term = a = b" gives the heard spelling "a = b"; "Term = term" keeps "term" (only exact equality drops one); a `#` inside a term ("A#b") is an ordinary character.

**`acceptedEntries(text)`**: every entry of every line, in order, past `MAX_ENTRIES` too; null or blank text → empty. Lines are split on `\n`, `\r\n` or a lone `\r`.

**`parse(text)`**: null or blank → `EMPTY`. Otherwise the first `MAX_ENTRIES` (500) accepted entries. The result for the last raw text is cached (`@Volatile`, one entry): parsing the same string again returns the same object.

**Matching** (built once per `Vocabulary`):
- Each heard spelling maps to its entry's term; the first entry that claims a spelling wins.
- The bare term is matched too when its casing carries meaning (`enforcesCase`: a capital letter after the first character, or any digit), so "iphone" becomes "iPhone" and "gpt4" becomes "GPT4". A term like "Will" is not, since "will" is a word. (deep review, owner's decision) Nor is a term of at most 3 characters that are all capitals ("US", "IT", "OR", "AM", "USA"): "us" and "it" are words, so such a term is matched only through its heard spellings. "NASA", "iPhone", "GPT4", "A1" and "McDonald" keep the bare match.
- Spellings are compared by key: trimmed, inner whitespace runs collapsed to one space, then `fold`ed: each code point becomes `Character.toLowerCase(Character.toUpperCase(c))` (simple one-to-one mappings: "İ" → "i", "ẞ" → "ß", but "ß" never → "ss"), except where that would change the UTF-16 length or move the code point into or out of the word classes (L, M, N); then it stays. Empty keys are dropped. (review round 1: `lowercase(Locale.ROOT)` turned "İzmir" into "i̇zmir", one character longer, so a heard spelling with "İ" never matched.)
- (review round 2) **Case is folded by Budgie, not by the regex engine.** Android's `java.util.regex` is ICU's, which folds case-insensitive literals in full ("İ" → "i̇", "ß" → "ss"); OpenJDK folds per character. So the pattern has no case flags: it is built from the folded keys and runs over `fold(text)`, which has the same length as the text, index for index. A match's bounds are those of the original text, the term is copied in there, and the rest of the text keeps its own case. Whitespace is Unicode's White_Space spelt out as a class (`\s` is ASCII-only on the JVM and Unicode-wide on Android), in the pattern and in the key alike.
- One pattern over all keys (round 1 built it from the spellings as typed; round 2 from the folded keys again, matched over the folded text), **longest first** (so "Claude Code" wins over "Claude"). Each key's words are literal (regex characters mean themselves); the gaps between words match any run of whitespace, line breaks included.
- **Whole words only**: no letter, combining mark or digit (any script, `\p{L}`, `\p{M}`, `\p{N}`) directly before or after a match, checked on the folded text, whose word classes are the original's at every index (`fold` keeps them). (deep review) The JVM's lookbehind looks at one UTF-16 unit, so a letter or digit outside the BMP (a surrogate pair: Adlam, CJK Extension B, mathematical digits) right before a match got through. `apply` therefore also checks the code point before each match itself (`Character.codePointBefore`) and, if it is a word character, searches again from one unit after the match's start. The lookahead after a match reads whole code points on both engines. (review round 1) The mark counts: a Devanagari, Bengali, Tamil or Thai vowel sign, an Arabic haraka and a decomposed (NFD) accent are part of their word, so `Raam = राम` leaves "रामायण" alone.

**`apply(text)`**: one pass, left to right; each match is replaced by the term its key maps to. The matched folded text, with its whitespace runs collapsed, is exactly one of the keys (the pattern's literals are the keys' words), so the lookup always finds it; were it ever missing, the original text of the match stays. A replacement is never matched again (no chains). No entries → `text` unchanged.

**`promptHint(transcript)`**: null when no parsed entry has its term or a heard spelling in [transcript]; otherwise the spelling sentence plus those entries in order, each with its heard spellings, joined by "; ", + ". Never add one that was not said.". The exact replacer still uses the full list.

**`format(entries)`**: one line per entry, `Term` or `Term = a, b`, joined with `\n`. `parse(format(x))` gives `x` back for entries the editor accepts.

**`editorError(existing, editingIndex, term, heard): String?`**, the first that applies:
1. trimmed term empty → "Enter the correct spelling";
2. contains `=` → "The correct spelling can't contain =";
3. contains `,` → "The correct spelling can't contain a comma";
4. starts with `#` → "The correct spelling can't start with #" (the line would become a comment);
5. adding (`editingIndex` null) with `existing.size >= MAX_ENTRIES` → "At most 500 words fit in the vocabulary";
6. another entry (not `editingIndex`) has the same term ignoring case → "That spelling is already in the list";
7. for each heard spelling, trimmed, skipping empty ones: contains `,` → "A heard spelling can't contain a comma"; the same key as an earlier one → "Each heard spelling can appear only once";
8. otherwise null.

**`normalizeEntry(term, heard)`**: the trimmed term; heard spellings trimmed, without empty ones, without ones equal to the term, without repeated keys (the first kept).

**List edits** keep every other stored line as typed (comments, blank lines, entries past `MAX_ENTRIES`):
- `replaceEntry(text, entryIndex, entry)`: the line of the `entryIndex`-th entry (counting only lines that parse to an entry) becomes `format(entry)`; lines joined with `\n`. No such entry → `appendEntry`.
- `removeEntry(text, entryIndex)`: that line is removed; no such entry → `text` unchanged (null → "").
- `appendEntry(text, entry)`: the text with trailing whitespace removed, a `\n`, and the new line; empty text → just the line.

**`enforcesCase(term)`** is public (tests use it). `MAX_ENTRIES` = 500, `EMPTY`, `VocabularyEntry(term, heard = emptyList())` (a data class) stay.

### WAV container (`WavWriter.kt`)

`WavWriter` wraps the recording's PCM (16 kHz, mono, 16-bit little-endian, `Audio.SAMPLE_RATE`) in a WAV file for uploads. Callers: `TranscriberClient` (multipart, OpenRouter's base64 JSON, `callTimeoutForPcm`) and `GeminiTranscribe`.

- **`HEADER_SIZE`** = 44 (a `const val`).
- **`header(pcmSize): ByteArray`**: the 44-byte header for `pcmSize` bytes of PCM. `require(pcmSize >= 0 && pcmSize <= Int.MAX_VALUE - 36)`. Layout, all numbers little-endian:

| Offset | Size | Value |
|---|---|---|
| 0 | 4 | ASCII `RIFF` |
| 4 | 4 | 36 + `pcmSize` |
| 8 | 4 | ASCII `WAVE` |
| 12 | 4 | ASCII `fmt ` (with the space) |
| 16 | 4 | 16 (fmt chunk size) |
| 20 | 2 | 1 (PCM) |
| 22 | 2 | 1 (channels) |
| 24 | 4 | 16000 (`Audio.SAMPLE_RATE`) |
| 28 | 4 | 32000 (byte rate = rate × channels × 2) |
| 32 | 2 | 2 (block align) |
| 34 | 2 | 16 (bits per sample) |
| 36 | 4 | ASCII `data` |
| 40 | 4 | `pcmSize` |

  The numbers are derived from `Audio.SAMPLE_RATE`, one channel and 16 bits, not written as literals. A `ByteBuffer` in little-endian order is the obvious tool.
- **`requestBody(pcm): RequestBody`**: the header is built, and its size checked, once in `requestBody`, on the caller's thread, not in `writeTo` on OkHttp's (review round 1). Content type `audio/wav`, content length `44 + pcm.size`, (tests prep) `isOneShot()` false, and `writeTo` writes the header and then `pcm` straight to the sink: no combined array is built, and `pcm` is neither copied nor changed. It is repeatable: each `writeTo` writes the same bytes (OkHttp may write a body again after a redirect or a retried connection).
- The object is `internal` (every caller is in the module).

### Makefile: the Termux install target

`make install` builds the debug APK, copies it to a phone running Termux over SSH and opens it there, so Android asks to install it.
- `.env` is read if present (optional include); it sets `PHONE_HOST` and `SSH_PORT` (`.env.example` shows both).
- `SSH_PORT` defaults to 8022 (Termux's `sshd`).
- `PHONE_HOST` has **no default** (the old default was the original author's own host name). Without it, the target stops before building, with: "Set PHONE_HOST in .env (see .env.example), or run make install PHONE_HOST=<host>".
- Steps: depend on `build`; `scp -P $(SSH_PORT)` the APK to `~/storage/downloads/budgie.apk` on the phone (needs `termux-setup-storage` once); `ssh -p $(SSH_PORT) $(PHONE_HOST) "termux-open ~/storage/downloads/budgie.apk"`; then print "Sent to $(PHONE_HOST): confirm the install on the phone."
- `.PHONY` lists `install`.
- A rewritten line whose text matches the old one (whitespace ignored) keeps the old attribution unless it is deleted in one commit and written in a later one (see "Implementation notes"); check with `-v Makefile`.

### The final check

- **`scripts/inherited_lines.py`**: `DEFAULT_PATHS` gains `app/src/main/res/drawable/ic_retry.xml` (the plan's goal names it), with a comment. Then a plain `--check` covers the whole goal except the Makefile target. Nothing else in the script changes, except (review round 1) that the forked projects' tips are written as full commit hashes, which can't become ambiguous as the history grows, and (deep review) that a file `git blame` can't read is no longer counted as 0 lines: it is named on stderr, and with `--check` it fails the check. (round-2 review) The files come from HEAD (`git ls-tree`), which is what blame reads, so a file that is only staged is not counted yet rather than failing a local run.
- (deep review, owner's decision) **`.github/CODEOWNERS`** names `@Oorgalorg` as owner of `/scripts/inherited_lines.py` and `/scripts/inherited_allowlist.txt`, with a comment that it applies only when the branch rule requires code-owner review. CONTRIBUTING's inherited-lines paragraph mentions it.
- **`scripts/inherited_allowlist.txt`**: one line for the service's class declaration, path `app/src/main/kotlin/io/github/oorgalorg/budgie/WhisperAccessibilityService.kt`, regex `^class WhisperAccessibilityService\b`, under a comment: "The service class name: renaming it turns the service off for every user on update (rewrite-plan, Exceptions)." Add no other line unless the check, run after the implementation, still reports a line whose text is dictated by compatibility (a stored pref key or the prefs file name); each such line gets its own comment. Never allowlist code to make the count reach zero.
- **CI** (`.github/workflows/ci.yml`): a second job, `inherited-lines`, beside `build`:
  - same triggers, `paths-ignore`, permissions (`contents: read`) and concurrency as the workflow already has; (implementation) pushes to `beta` are added to the triggers, since the check must pass there after each merge (Status), and the `build` job skips them (`if:`), so a `beta` push is neither signed with the release key nor saved to the Gradle cache;
  - `runs-on: ubuntu-latest`, `timeout-minutes: 5`, with a comment;
  - `actions/checkout` pinned to the same commit as the build job, with `fetch-depth: 0` (blame needs the full history; the script exits with a message on a shallow clone) and **without** submodules (full history of sherpa-onnx and the other eight would be large, and the check reads only `app/`), and `persist-credentials: false` (the check only reads, so no token stays in the checkout's git config; review round 1);
  - one step, `python3 scripts/inherited_lines.py --check`, with a comment saying what it guards and where the allowlist is. The runner's Python 3 is enough (standard library only; no setup action);
  - independent of `build`, so it reports within a minute.
  - On a pull request the checkout is GitHub's merge commit of the PR into its base branch (`beta` for the rewrite PRs, else `main` (review round 1)), whose history includes the PR's own commits.

## Threads and locks

| Function | Thread | Locks |
|---|---|---|
| `onServiceConnected`, `onDestroy`, `onInterrupt`, `onAccessibilityEvent`, `queryImeVisible`, screen receiver, prefs listener | main | `onDestroy`: the state lock briefly (`destroy`) |
| `BudgieApp.onTrimMemory`, `BudgieApp.onLowMemory` | main (system callback) | none; post the release |
| `isEnabled`, `isListed` | any | none |
| `enter` (`runOnMain`), `fail`, `failPostProcessing`, `finish` | any → main | state lock briefly |
| `retry`, `stopWaiting`, `stopInserting`, `startPolishing`'s body, the watchdog | main | state lock briefly |
| `advanceSession`, `state.isActive`, `state.setPending` ((deep review) called directly) | any | state lock briefly (`isActive`: none) |
| `startNetworkStep` | any; the watchdog part on main | state lock briefly; the call is cancelled after the lock |
| `transcribe`, `transcribeApi`, `worker` | `Budgie:transcribe` | none of this area's (PR 3's pool and buffer locks inside `prepareSamples`) |
| `handleTranscriptionResult`, model-step callbacks | any (worker, model thread, OkHttp, main for a retried text) | none |
| `transcribeLocal`, `translateWithWhisper`, every `ModelHolder` task, `unload`, `use`, the destroy task, `VadPool.release`/`close` | `Budgie:model` | none of the holder's ((deep review) its lock is gone: this thread runs its tasks one at a time); PR 3's pool lock |
| `ensureModelLoaded`, `ModelHolder.ensureLoaded`/`sync`/`loadNow`, `submitModelTask` | any | none (they queue) |
| `releaseIdleResources`, `scheduleIdleRelease`, `scheduleIdleAlarm`, `idleAlarmListener` | main | `idleAlarmLock` |
| `cancelIdleRelease` | any | `idleAlarmLock` |

Rules:
- `enter` writes the state only on the main thread; `setPending` and `attachCall` only for the active session. Every worker-thread and network callback carries its session ID and is dropped once that session is no longer active.
- **Lock order:** the state lock and `idleAlarmLock` are leaves: nothing else is locked while holding them, and nothing is called out of the state lock. The one deliberate exception: `idleAlarmLock` is held around the `AlarmManager.set`/`cancel` binder calls, so `idleAlarmSet` always matches whether an alarm is set; the binder call takes no app lock (review round 1). Results are reported (`fail`, `handleTranscriptionResult`) after `models.use` returns ((deep review) the holder has no lock any more).
- No lock is held while waiting for a thread, a load or a network reply.
- Annotate with `@MainThread`, `@WorkerThread`, `@AnyThread` as today; Lint's `ThreadConstraint` check (AGP 9.5) must stay clean. Keep `runOnMain` as it is.

## What changes (by review §)

- **§8.7** `onDestroy` wrote `dictation` outside `sessionLock`: now `DictationState.destroy()` writes `Idle` under the lock, together with `destroyed` and the session advance.
- **New, found while describing:** `stopWaiting` read the payload and advanced the session in two steps; a `setPending` in between was lost (a stop at the start of a cleanup could drop the transcript). `abandonTranscribing` does both in one lock hold.
- **New:** `transcribeLocal` reported its failure (`fail`) while holding `transcriberLock`; it is harmless today (`fail` only posts), but results are now always reported after the lock.
- **New:** `enter` checked the session outside the lock; `DictationState.enter` checks it under the lock with the write.
- **Makefile:** no default `PHONE_HOST`.
- **§9, CLAUDE.md corrections** (each checked against the code as it is after PRs 2–9, and fixed if the text is still wrong):
  1. Custom servers: their **transcription** has a deadline and the watchdog; only their cleanup and translation have none (120 s read timeout). PR 2 already wrote this; check that it still reads so.
  2. "`finish` feeds the last incomplete window": wrong. The native VAD ignores a partial window, and PR 3 no longer feeds it. Say that the last incomplete window is not fed.
  3. "`takeSegmenter` waits at most 2 s": wrong before PR 3 (it took `segmenterLock` before the timed join). PR 3 makes it true (it waits without holding a lock the thread may hold). Make the sentence match PR 3's behaviour.
  4. The watchdog sentence names `TranscriberClient.callTimeoutMs` for transcription; the service uses `callTimeoutForPcm` (the base64 figure). Correct the name.

## Decisions for the owner

### D1. The credit wording (About row and README)

After this PR no line of the app comes from Phone Whisper or its fork. The About row says "Budgie `<versionName>` · based on evilknivel/phone-whisper", and the README's Credits and License say Budgie "grew from" those projects and "Copyright of the original code: Pol Alvarez". The credits stay (plan); the wording should become accurate.

**About row subtitle** (PR 7's row; tap still opens https://github.com/Oorgalorg/Budgie):
- (a) **Recommended:** "Budgie `<versionName>` · started from Phone Whisper and evilknivel's fork". Accurate after the rewrite and names both. It may wrap to two lines.
- (b) "Budgie `<versionName>` · grew from Phone Whisper by Pol Alvarez". Shorter; leaves evilknivel to the README.
- (c) "Budgie `<versionName>` · credits on GitHub". Shortest; no names in the app.
- (d) Keep "based on evilknivel/phone-whisper". No longer true of the code.

**README, Credits, first paragraph** (proposed; the three credit bullets stay as they are):
> Budgie started as a fork of [Phone Whisper](https://github.com/kafkasl/phone-whisper) by Pol Alvarez, through [evilknivel/phone-whisper](https://github.com/evilknivel/phone-whisper) 1.3.0. The code that came from those projects has since been rewritten from descriptions of what the app does ([docs/rewrite-plan.md](docs/rewrite-plan.md)). The ideas and the design they started are theirs, and are credited here.

**README, License** (proposed; replaces "Copyright of the original code: Pol Alvarez."):
> Apache License 2.0, see [LICENSE](LICENSE). Versions up to `<last version before this PR's release>` contain code from Phone Whisper (copyright Pol Alvarez) and from evilknivel/phone-whisper, under the same license. The Phone Whisper name and logo belong to the original author. The Apache license does not grant trademark rights, so Budgie does not use them.

**Decided: (a)**, with both README paragraphs as proposed. Keeping a line about the earlier versions' copyright is accurate history and costs nothing. This is not legal advice.

### D2. How the rewrite pull requests are merged

`git blame` attributes a line to the commit that last wrote its text. The rewrite deletes each unit in one commit and writes it again in a later one, so new lines belong to Budgie even where they read like the old ones (a lone `return`, `} else {`, an overridden method's signature). **A squash merge undoes this:** on `main` the squashed diff compares old and new directly, and every new line that matches an old line again counts as inherited. Tried on a scratch repository: after a squash, an identical `return` line went back to the old commit; with the commits kept, it belonged to the new one. The CI check would then pass on the pull request and fail on `main`.

- (a) **Decided (merge commits):** merge PRs 1–9 with a merge commit (as the repo does today); never squash, and (review round 2: the owner decided on merge commits only) never rebase-merge. Optionally turn off squash merging in the repository settings until PR 9 is in. This applies from PR 1 on: a PR already squash-merged brings its lines back as inherited, and they would have to be rewritten again.
- (review round 1) **Bring the base in first.** A merge commit keeps blame clean only when its tree equals the rewrite side's tree. If the base branch changed a checked file that the rewrite branch lacks, the merge has to combine the two, blame gives the first parent (the base) the first claim, and rewritten lines that read like old ones go back to the old commits (a reviewer reproduced 47 such lines in a scratch clone). So before each merge, merge the base into the rewrite branch: `git merge beta` on the PR branch before the PR goes into `beta`, and `git merge main` into `beta` before `beta` goes into `main`. Then the final merge's tree equals the rewrite side's, and the check passes on the target as it did on the branch.
- (b) Squash: every PR would have to give every surviving line new text, including signatures that Android fixes (`override fun onDestroy() {`). Not practical.

## Decisions made here (routine; the owner may overrule)

- **Pure parts in three new files** (`DictationState.kt`, `DictationFlow.kt`, `ModelHolder.kt`) so the state rules, the result handling and the model lifecycle get JVM tests; the service keeps the Android calls.
- **`isEnabled` parses the setting itself** (`isListed`), so it is testable without Android's `ComponentName` (which the unit tests stub to null).
- **The allowlist gets the class declaration**, though the delete-and-write commits would already give it new attribution: it protects `main` if a later change is ever squashed, and the plan names the class as an exception.
- **`ic_retry.xml` joins the script's default paths**, so a local `--check` and CI check the same set.
- **The Termux target stays**, rewritten, without a default host.
- **`fail(null, "No local model…")` keeps dropping the recording**, as today: without an installed model a retry can't succeed.
- **The CI check is its own job** without submodules, instead of a step in `build` (whose checkout fetches every submodule; with full history that would be slow).

## Lessons kept (decisions made since the fork, with their reasons)

- **Session IDs on every callback** (worker, model thread, OkHttp, insert): a cancelled, discarded or destroyed dictation's late results are dropped, never applied to the next one.
- **`enter` only on the main thread, only real transitions** (`canEnter`), and `keepPayload` so a payload stored by a worker after the next state was built is kept.
- **`Inserting` has no retry payload**: a hold during the insert can't insert the text twice.
- **A hold stops waiting** (1.4.8): in `Transcribing` the requests are cancelled and the recording, or the transcript once a cleanup or translation started, is kept for a retry. In `Inserting` a hold frees the button from an app that doesn't answer.
- **The watchdog** (1.4.8): deadline + 15 s margin; a stale step leaves the newer dictation's watchdog alone (5f81d65); the cleanup deadline counts every request a cleanup may send (PR 2).
- **Custom servers keep the transcription deadline and watchdog**; only their cleanup and translation have none.
- **`submitModelTask` refuses work after destroy or shutdown and logs a task's exception**: an uncaught exception on a pool thread ends the process (0a55e8f). The destroy task, which bypasses it, guards itself.
- **`worker` turns an unexpected exception into a retry** (1.6.0), instead of leaving the button in `Transcribing`.
- **Local transcription catches `Throwable`, with a message of its own for out of memory** (1.6.0).
- **Local mode never falls back to the cloud**: a missing model is reported; a loading model is waited for.
- **A failed load is not tried again with the same model, threads, cluster and language until the next dictation or retry** (1.5.0), and an `Error` during a load unpins the model thread (260d377).
- **Release re-checks on the model thread; a recording queues its load there** (48beb4f): a release and a recording that cross never leave the recording without a model, and a release never frees a model in use.
- **A pending load counts for a release** (0860407): screen off or a memory trim during a load frees what it loaded.
- **Idle release uses an inexact elapsed-time alarm** (1.10): sleep counts, the phone isn't woken for it; the binder call is made only when an alarm is set.
- **Releases asked for during a dictation wait for its end** (`releaseAfterDictation`); a screen-off release is dropped if the screen is back on.
- **Lazy load on by default; nothing new at service start.**
- **Whisper translation swaps models, never holding two**, and the selected model is queued to load after the text is inserted.
- **A failed translation inserts nothing and keeps the transcript; a failed cleanup inserts the raw text with a note.**
- **The vocabulary**: applied to the raw transcript and to the cleanup reply, not to a translation or a Whisper translation, and not twice to a retried text; one pass, longest first, whole words (any script), case-insensitive, no chains; `MAX_ENTRIES` applies at parse time, while edits keep comments and the entries past it; the bare term is enforced only where its casing carries meaning.
- **The retry captures the target field at the tap**, where the user wants the text now.
- **`isEnabled` compares component names, not strings**: the setting may hold the short form `pkg/.Class`.
- **`onServiceConnected` cancels the update notice** (the service is on again).

## Performance

- **Nothing new at service start.** The start registers what it registered before and, only with lazy load off, queues one load on the model thread. No scan, VAD load, alarm or file access on the main thread.
- **Model loading and release behave as today**: lazy load, one load per need (PR 6's sync merges setting changes), the idle timer, the screen-off and memory-pressure releases, release after a dictation. The holder adds no thread and no polling.
- **No extra copies of audio:** the cloud upload without trimming stays PCM (one normalized copy when `clean_audio` is on, none otherwise); `WavWriter.requestBody` streams the header and the PCM.
- **The vocabulary** is parsed once per change of the pref (cached by the raw text), and its pattern is compiled once per parse.
- **Fewer binder calls:** `cancelIdleRelease` calls `AlarmManager` only when an alarm is set (as today).

## Interface for the tests

All in `io.github.oorgalorg.budgie`, `internal` unless noted. No Android types except where noted; `android.util.Log` is a no-op in tests. Names are a proposal; the implementation may refine them, but the tests must keep passing.

**`DictationState.kt`**
```kotlin
internal class DictationState {
    val current: Dictation
    val destroyed: Boolean
    val activeSession: Long
    fun advance(): Long
    fun isActive(sessionId: Long): Boolean
    fun setPending(sessionId: Long, payload: RetryPayload): Boolean
    fun enter(next: Dictation, sessionId: Long?): Dictation?          // the value written, or null
    fun attachCall(sessionId: Long, call: Http.CallHandle): Boolean
    fun abandonTranscribing(): Abandoned?
    fun destroy(): Http.CallHandle?
}
internal data class Abandoned(val payload: RetryPayload?, val call: Http.CallHandle?)
// (deep review) TransitionEffects and transitionEffects are gone: enter checks the state itself.
```

**`DictationFlow.kt`**
```kotlin
internal enum class TranscriptSource { RECOGNIZED, WHISPER_TRANSLATION, KEPT_TEXT }
internal sealed interface TextStep {          // (tests prep) was NextStep: PR 7's MainStatus.kt has a NextStep
    data class Finish(val message: String) : TextStep
    data class Insert(val text: String, val feedback: String? = null) : TextStep
    data class KeepText(val text: String, val message: String) : TextStep
    data class Translate(val text: String, val language: String) : TextStep
    data class CleanUp(val text: String) : TextStep
}
internal sealed interface CloudOutcome {
    data class Transcript(val text: String?) : CloudOutcome
    data class Failed(val message: String) : CloudOutcome
}
internal enum class Route { CLOUD_AS_RECORDED, CLOUD_NORMALIZED, CLOUD_PREPARED, WHISPER_TRANSLATION, LOCAL }
internal data class Outcome(val next: Dictation, val message: String?, val durationMs: Long)

internal object DictationFlow {
    const val RETRY_HINT = "\nTap to retry, ✕ to discard"
    const val WATCHDOG_MARGIN_MS = 15_000L
    fun afterTranscript(
        raw: String?, source: TranscriptSource, translateTo: String?, cleanUp: Boolean,
        aiConfigured: Boolean, vocabulary: Vocabulary,
    ): TextStep
    fun afterCleanup(sent: String, reply: PostProcessor.Result, vocabulary: Vocabulary): TextStep.Insert
    fun afterTranslation(sent: String, reply: PostProcessor.Result): TextStep      // Insert or KeepText
    fun afterCloudTranscription(result: TranscriberClient.Result): CloudOutcome
    fun route(trim: Boolean, whisperTranslates: Boolean, useLocal: Boolean, normalize: Boolean): Route
    fun keptText(text: String, message: String): Outcome
    fun finished(message: String?): Outcome
    fun stoppedWaiting(payload: RetryPayload?, message: String): Outcome   // also a failure's (deep review: failed is gone)
    fun watchdogDelayMs(deadlineMs: Long?): Long?
}
```

**`ModelHolder.kt`**
```kotlin
internal interface LocalModelSource<M : Any> {  // (tests prep) was ModelSource: PR 4's ModelCatalog.kt has a ModelSource
    fun useLocal(): Boolean
    fun wantedKey(): ModelLoadKey?                 // PR 6's key, null when no model is installed
    fun load(key: ModelLoadKey): M?                // may throw; pins and unpins itself
    fun release(model: M)
    fun isWhisper(model: M): Boolean
    fun afterUnload()                              // the service: CpuPin.clear()
}

internal class ModelHolder<M : Any>(
    submit: (task: () -> Unit) -> Boolean,         // the service's submitModelTask
    source: LocalModelSource<M>,
    isDestroyed: () -> Boolean,
    onLoadSettled: () -> Unit,
) {
    val loaded: Boolean
    val loading: Boolean
    val loadedKey: ModelLoadKey?
    val failedKey: ModelLoadKey?
    fun ensureLoaded()
    fun sync(allowLoad: Boolean, retryFailed: Boolean = false)   // (tests prep) retryFailed, as the text says
    fun loadNow()
    fun forgetFailure()
    fun unload()                                   // model thread
    fun <T> use(block: (M?) -> T): T               // model thread
}

internal const val REASON_INACTIVITY = "inactivity"
internal const val REASON_SCREEN_OFF = "screen off"
internal enum class ReleaseDecision { NOTHING, LATER, NOW }
internal fun releaseDecision(reason: String, destroyed: Boolean, hasNative: Boolean, loading: Boolean, holdsNative: Boolean): ReleaseDecision
internal fun releaseAtEnd(deferred: String?, screenOn: Boolean): String?    // a reason to release now, or null
internal fun idleReleaseDelayMs(minutes: Int, hasNative: Boolean, holdsNative: Boolean): Long?
```

**Service companion** (public): `instance`, `isEnabled(context)`, `onRunningChanged`, and the pure helper ((tests prep) top-level in `WhisperAccessibilityService.kt`)
```kotlin
/** Whether [setting] (ENABLED_ACCESSIBILITY_SERVICES: "pkg/cls:pkg/.Cls:…") lists this component. */
internal fun isListed(setting: String?, packageName: String, className: String): Boolean
```
Each `:`-separated entry is split at its first `/`; a class starting with `.` is prefixed with the entry's package; the package and the full class must both equal the given ones (case-sensitive). Entries without `/` or with an empty part don't match. Null or empty → false. (tests prep) Nothing is trimmed; a second `/` stays in the class (so it doesn't match). On the test build (package `io.github.oorgalorg.budgie.test`, class `io.github.oorgalorg.budgie.WhisperAccessibilityService`) only the full form matches: the short form would name a class in the test package.

**`Vocabulary.kt`** (public, unchanged signatures):
```kotlin
data class VocabularyEntry(val term: String, val heard: List<String> = emptyList())
class Vocabulary(val entries: List<VocabularyEntry>) {
    fun apply(text: String): String
    fun promptHint(transcript: String): String?
    companion object {
        const val MAX_ENTRIES = 500
        val EMPTY: Vocabulary
        fun format(entries: List<VocabularyEntry>): String
        fun editorError(existing: List<VocabularyEntry>, editingIndex: Int?, term: String, heard: List<String>): String?
        fun normalizeEntry(term: String, heard: List<String>): VocabularyEntry
        fun parse(text: String?): Vocabulary
        fun acceptedEntries(text: String?): List<VocabularyEntry>
        fun replaceEntry(text: String?, entryIndex: Int, entry: VocabularyEntry): String
        fun removeEntry(text: String?, entryIndex: Int): String
        fun appendEntry(text: String?, entry: VocabularyEntry): String
        fun enforcesCase(term: String): Boolean
    }
}
```

**`WavWriter.kt`**: `internal object WavWriter { const val HEADER_SIZE = 44; fun header(pcmSize: Int): ByteArray; fun requestBody(pcm: ByteArray): okhttp3.RequestBody }`.

## Tests (JVM)

**`DictationStateTest`** (new):
- starts `Idle`, not destroyed; `advance` gives 1, 2, 3 and only the newest is active;
- `setPending` stores the payload only for the active session's `Transcribing`; refused for a stale session, for another state, after `destroy`;
- `enter` refuses a stale session (state unchanged, no log needed), refuses an illegal transition (state unchanged), accepts `null` session for a legal transition, and keeps a payload stored after `next` was built (`Transcribing(id)` → polishing copy keeps `Text`);
- leaving `Transcribing` forgets the call (a following `abandonTranscribing` returns no call);
- `attachCall` true for the active session, false for a stale one;
- `abandonTranscribing`: null when `Idle`, `Recording`, `Inserting`, `Retry` or destroyed; otherwise returns the payload and the call, advances the session (the old ID is stale, `setPending` with it is refused);
- `destroy`: `Idle`, destroyed, returns the call; afterwards `enter`, `setPending`, `attachCall` are refused and `isActive` is false for every ID (§8.7);
- concurrency: one thread calls `setPending` in a loop while another calls `abandonTranscribing` once; afterwards, if the payload was stored before the abandon, it is in `Abandoned.payload`, and no payload is ever written after it (state is no longer `Transcribing` of that session). Run a few hundred iterations.
- ~~`transitionEffects` for each of the five states~~ (deep review: removed with the function);
- (deep review) ending in `Idle` or `Retry` ends the session: `isActive`, `setPending` and `attachCall` of it are refused afterwards, and a retry still reads the kept payload.

**`DictationFlowTest`** (new):
- `afterTranscript`: null, "" and "  " → `Finish("No speech detected")`; vocabulary applied for `RECOGNIZED`, not for `WHISPER_TRANSLATION` or `KEPT_TEXT`; `translateTo` with AI → `Translate`; without AI → `KeepText` with "Translation needs an AI cleanup provider (API key)"; `WHISPER_TRANSLATION` with `translateTo` set → `Insert`, not `Translate`; cleanup off → `Insert` without feedback; cleanup on, not configured → `Insert` with the not-set-up note; cleanup on and configured → `CleanUp`; translation wins over cleanup;
- `afterCleanup`: reply text → `Insert(vocabulary applied, invented term undone)`; blank reply and error reply → `Insert(sent, "AI cleanup failed (<ErrorMessages.cloud>). Raw text inserted.")`;
- `afterTranslation`: reply → `Insert(reply)` with the vocabulary **not** applied; blank or error → `KeepText(sent, "Translation failed: …")`;
- `afterCloudTranscription`: text, blank text without error (→ `Transcript(null)`), error with status (message from `ErrorMessages.cloud`);
- `route`: the five rows of the table, and every combination of the four flags (16 cases);
- `keptText`, `finished`, `stoppedWaiting`: next state, message (with and without `RETRY_HINT`) and duration per the table ((deep review) the two `failed` cases went with the function; `stoppedWaiting`'s cases cover both payloads and none);
- `watchdogDelayMs`: null → null; 30 000 → 45 000.

**`ModelHolderTest`** (new), with a queue executor (tasks run when the test says) and a fake source:
- `ensureLoaded` twice before running: one load; `loaded` and `loadedKey` set; `loading` true until the task ends; `onLoadSettled` called once per task;
- `ensureLoaded` in cloud mode or with no wanted key: no load;
- a failing load (null, and a thrown `Error`): `failedKey` set, nothing loaded, a second `ensureLoaded` doesn't call `load` again; after `forgetFailure` it does; a different key is tried at once;
- `loadNow` retries a failed key;
- `sync`: each `modelSyncAction` result (unload in cloud mode; load only with `allowLoad`; reload on a changed key releases the old model before loading the new one, never two loaded at once; none on the same key);
- destroyed during a load: the loaded model is released and not kept; `onLoadSettled` not called;
- `submit` refusing: the pending count goes back to zero;
- `unload` clears `loadedKey`, calls `release` once and `afterUnload` always;
- `use` passes the model or null;
- `releaseDecision`: every row (destroyed; nothing loaded, nothing loading; loading only → `NOW`; holds native with inactivity → `NOTHING`, with screen off or memory → `LATER`; idle and loaded → `NOW`);
- `releaseAtEnd`: null → null; screen off with screen on → null; screen off with screen off → release; memory reason → release regardless;
- `idleReleaseDelayMs`: 0 minutes, nothing loaded, holds native → null; 5 → 300 000.
- (deep review) `loadWantedHere` returns whether it tried the wanted key: false in cloud mode, after destroy and with a model loaded; true for a load that ran and for a failed key it skipped.

**`ServiceCompanionTest`** (new): `isListed` with the full form, the short form, another package, another class, a similar class name (`…ServiceX`), several entries, empty entries, null and "".

**`WavWriterTest`** (rewritten whole):
- `header(100)` equals the golden bytes `52 49 46 46 88 00 00 00 57 41 56 45 66 6d 74 20 10 00 00 00 01 00 01 00 80 3e 00 00 00 7d 00 00 02 00 10 00 64 61 74 61 64 00 00 00`;
- `header(19_200_000)` (10 minutes) has `24 f8 24 01` at 4 and `00 f8 24 01` at 40;
- `header(0)` is 44 bytes with sizes 36 and 0; a negative size throws;
- `requestBody(pcm)`: content type `audio/wav`, content length 44 + size, written bytes = `header(size) + pcm`; writing twice gives the same bytes; `pcm` is unchanged afterwards; an empty `pcm` writes just the header.
- The test-only helper that wrote a body to bytes (`wavFile`) is used only in this file; keep a private helper of its own.

**`VocabularyTest`** (kept; add):
- 501 entries: `parse` keeps 500, `acceptedEntries` 501, `promptHint` lists a kept entry only when it appears in the transcript;
- `editorError` at 500 entries: adding refused, editing allowed; each message in its order (a term with `=` and `,` reports `=`);
- the first entry wins for a heard spelling claimed twice;
- a heard spelling split by a line break or several spaces in the text still matches; the replacement is the term;
- whole words with digits and accented letters (heard "v2" does not match inside "v23"; heard "caf" does not match inside "café");
- a match whose lower-casing changes its length (entry `Istanbul = istanbul`, text "İSTANBUL"): the result is either the text unchanged or "Istanbul", and nothing throws;
- (review round 1) a Devanagari vowel sign after the match (`Raam = राम`: "रामायण" unchanged) and a combining mark before it ("e\u0301rat" unchanged for `Rate = rat`); a heard spelling with "İ" matches "İzmir", "izmir" and "İZMİR";
- (review round 2) `fold` itself ("İzmir" and "IZMIR" → "izmir", "Σς" → "σσ", "STRAßE" and "STRAẞE" → "straße"); over every code point, `fold` keeps the UTF-16 length and the membership in `[\p{L}\p{M}\p{N}]`; "ß" spellings never match "ss" text, nor the other way round; the text around a match keeps its case; a bare term with casing (`iPhone`, `GPT4`) is still enforced;
- `parseLine` cases through `acceptedEntries`: "= x" skipped, "Term =" gives no heard, a heard equal to the term dropped, "#x" skipped, leading spaces before "#" still a comment;
- `replaceEntry` past the last entry appends; `removeEntry` past the last entry returns the text unchanged, null → "";
- `appendEntry` removes trailing blank lines before appending.
- (deep review) an all-capitals term of up to 3 letters is not matched by itself ("US = u s", "IT", "AM": "us", "it" and "am" stay; "u s" becomes "US"), "NASA" still is; a letter or digit outside the BMP (U+1E922, U+20000, U+1D7CE) right before or after a heard spelling keeps the word whole.

**Other tests to keep green:** `DictationTest`, `TranscriberClientTest` and `GeminiTranscribeTest` (they call `WavWriter.header` and `requestBody`), `PostProcessorTest`, `ModelSettingsTest` (PR 6), `ErrorMessagesTest`.

## Phone checklist

On the test APK (and a local debug build for `am send-trim-memory`):
1. Turn the service off and on in the accessibility settings: the button appears; `MainActivity`'s status changes both times without reopening; no model loads at start with lazy load on (logcat: no "Local model loaded").
2. Lazy load off, local mode: turn the service on → "Local model loaded" once.
3. Local dictation, cloud dictation, cleanup by hold, cleanup always, translation on the arc (AI), Whisper translation to English without a cleanup provider (the selected model loads again after the insert).
4. Hold while transcribing a long cloud recording: "Stopped waiting", orange; tap retries; ✕ discards.
5. Hold during a cleanup: the retry repeats only the cleanup (the transcript was kept).
6. Translation with the provider's key removed: "Translation needs an AI cleanup provider (API key)", orange; nothing inserted.
7. Cleanup failure (wrong key): the raw text is inserted with the note.
8. Idle release at 1 minute: logcat "Releasing native models (inactivity)" about a minute after a dictation (also with the screen off: it happens when the phone wakes); the next dictation loads again.
9. "Release on screen off": screen off after a dictation → released; screen off during a recording with "cancel on screen off" off → released when the dictation ends, unless the screen is on again.
10. `adb shell am send-trim-memory io.github.oorgalorg.budgie.test RUNNING_CRITICAL` (debug build: the debug app ID): released.
11. No local model installed, local mode: "No local model. Download one in the Budgie app."
12. Turn the service off during a transcription: no crash; turning it on again works.
13. Vocabulary: "Claude Code = cloud code" and "Claude" in the list; dictate "cloud code" → "Claude Code".
14. `make install` with `PHONE_HOST` in `.env` on a phone with Termux: the install prompt appears. Without `PHONE_HOST`: the message, nothing built.
15. CI: the `inherited-lines` job runs on the pull request and passes. Locally, the same command on a checkout of `1f84529` (before the rewrite) exits 1, and on a shallow clone it stops with its message.

## Implementation notes

- **Delete whole units first.** The commit that removes the old code deletes each unit of this PR whole (declaration, body and its comments), as earlier PRs did; the file need not compile in that commit. The new code comes in later commits. A line kept across the removal keeps its old attribution.
- **Identical text:** a line written later that reads like an old one is fine (it belongs to the new commit) as long as the history keeps the removal commit (D2).
- The service's file keeps PRs 1, 3, 5 and 6's code untouched; only the calls listed change.
- No reflection or JNI is added: no R8 rule. `ModelHolder` is generic; that needs nothing from R8.
- The model executor stays one thread named `CpuPin.MODEL_THREAD` (CpuPin recognizes it by name).

## Implementation notes (tests prep)

Written while preparing the tests and stubs (2026-12-22); for the implementation agent.

**What the stubs leave.**
- `DictationState.kt`, `DictationFlow.kt`, `ModelHolder.kt`: the declarations of "Interface for the tests" with the (tests prep) renames (`TextStep`, `LocalModelSource`) and `sync(allowLoad, retryFailed = false)`. Every body and property getter is `TODO("PR 9")`; the data classes, enums, `RETRY_HINT`, `WATCHDOG_MARGIN_MS`, `REASON_INACTIVITY` and `REASON_SCREEN_OFF` are written. The holder's constructor parameters are plain parameters: make them `private val` (or use them) as needed.
- `Vocabulary.kt`: `VocabularyEntry`, the class with `entries`, and every public function as `TODO("PR 9")`. The companion is named `Words` and `EMPTY` is a getter stub: both only avoid lines identical to old ones; callers use `Vocabulary.EMPTY` and `Vocabulary.parse(…)`, so a plain `val EMPTY` is fine.
- `WavWriter.kt`: `internal object WavWriter` with `HEADER_SIZE = 44`, and `header`/`requestBody` as `TODO("PR 9")`.
- `WhisperAccessibilityService.kt`:
  - the class declaration is split over two lines (`class WhisperAccessibilityService :` / `AccessibilityService() {`) with a `// PR 9` note, and the companion is `companion object Shared`. Write them in the final form the description gives; the allowlist line matches `^class WhisperAccessibilityService\b`.
  - in the companion: `instance` (`@Volatile var … = null; private set`), `onRunningChanged` (now `@Volatile`) and `isEnabled` (`TODO("PR 9")`); the kept constants `TAG`, `HIDE_GRACE_MS`, `LEVEL_UPDATE_MS` (written as `private const val LEVEL_UPDATE_MS: Long = 50 // PR 9 …`, the value PR 3 describes; it can stay), `RECORDER_BUFFER_BYTES`, `SEGMENTER_JOIN_MS`, `MAX_EMPTY_READS`, `EMPTY_READ_WAIT_MS`, `WHISPER_CHECK_TOO_LATE` (`LIMIT_SLACK_MS` went with PR 3's buffer cap in the deep review). `RETRY_HINT`, `WATCHDOG_MARGIN_MS` and the two `REASON_*` left the companion (they are top-level or in `DictationFlow` now; don't declare private copies, which would shadow them).
  - `private val state = DictationState()`, plus two `// PR 9` read-only views that the kept code reads: `dictation` (`state.current`) and `destroyed` (`state.destroyed`). Keep them or change the kept call sites to `state.…`.
  - `handler` is written as `private val handler: Handler = Handler(Looper.getMainLooper()) // PR 9` (the old line was inherited); `prefs()` as `private fun prefs(): SharedPreferences = Prefs.of(this) // PR 9`. Both can stay.
  - `private lateinit var models: ModelHolder<LocalTranscriber>`: build it in the field declaration or in `onServiceConnected`, on a `LocalModelSource` the service implements (`useLocal`, `wantedKey` with PR 6's `modelLoadKey`, `load` with the pin rules of "A load", `release`, `isWhisper`, `afterUnload` = `CpuPin.clear()`), `submit = ::submitModelTask`, `isDestroyed = { state.destroyed }` and `onLoadSettled` posting `scheduleIdleRelease()` with `runOnMain` (guarded by `destroyed`).
  - stubs with their signatures (`TODO("PR 9")`): `advanceSession`, `isSessionActive`, `setPending` (returns the `Boolean`), the screen receiver's `onReceive`, `onServiceConnected`, `onAccessibilityEvent`, `onInterrupt`, `onTrimMemory`, `onLowMemory` (keeps its `@Suppress`), `onDestroy`, `submitModelTask`, `loadSelectedModelNow` (public), `syncModel(allowLoad)`, `ensureModelLoaded`, `queryImeVisible`, `enter(next, sessionId = null, onEnter = {})`, `retry`, `transcribe(pcm, trim, sessionId)`, `pinnedDecode`, `whisperTranslates`, `fail(pcm, message, sessionId)`, `finish(message = null, sessionId)`, `handleTranscriptionResult(raw, source, sessionId)`, `stopWaiting(message)`, `stopInserting()`, and the top-level `isListed`.
  - gone (write them from the description): the idle timer (`idleRelease`, `idleAlarmSet`, `idleAlarmLock`, `idleAlarmListener`, `cancelIdleRelease`, `scheduleIdleRelease`, `scheduleIdleAlarm`), `releaseAfterDictation`, `releaseIdleResources`, `releaseForMemory`, `activeCall`, `watchdog`, `startNetworkStep`, `worker`, `transcribeLocal`, `translateWithWhisper`, `transcribeApi`, `failPostProcessing`, `translate`, `startPolishing`, `cleanupDeadline`, `currentCleanupPrompt`, `vocabulary()`, `submitCountedLoad`, `queueLoad`, `loadIfMissing`, `keepLoaded`, `unloadModel`, `loadModel`, `wantedLoadKey`, `transcriptionThreads`, `threadsForLoad`, `loadedKey`, `failedLoad`, the prefs listener's three branches (`overlay_mode`, `idle_release_minutes`, `trim_silence`; a `// PR 9` line marks the place), and the two section comments. The old comment about Android 14's memory signals went with `onTrimMemory`; write one again ("Memory pressure").
  - **`enter`'s overlay part is gone with the stub too.** Write it as PR 5's notes say: when the written state isn't `Recording`, `overlay.dismissArc()` (the arc belongs to a recording; one that ended by itself takes its arc along), then `showStateOnButton()`.
  - imports the stubs no longer needed were removed (`AlarmManager`, `NotificationManager`, `ComponentName`, `IntentFilter`, `AccessibilityWindowInfo`, `Prefs.geminiThinkingLevel`, `File`, `RejectedExecutionException`, `AtomicInteger`, `AtomicLong`, `android.provider.Settings`); add back what the new code uses.
  - kept and untouched: `isInteractive()` (for `releaseAtEnd(screenOn = …)`), `runOnMain`, `keepPayload`, `recordingLimitMs`, `recordingWarningMs`, `RECORDING_WARNING_MS`, `shouldTrimModels`, and all of PRs 1, 3, 5 and 6's code.
- `Makefile`: the `install` target, `-include .env`, `PHONE_HOST` and `SSH_PORT` are gone; a `# PR 9: Termux install target` line marks the place. `.PHONY` still lists `install`.

**Kept callers that already call the new APIs.**
- `transcribeLive` (PR 3) calls `handleTranscriptionResult(result.text, TranscriptSource.RECOGNIZED, sessionId)`.
- `stopAndTranscribe` (PR 3) reads `state.activeSession`.
- `hasLoadedNative()` reads `models.loaded || vadPool.loaded`.
- `decodeWithLoadedModel` (the helper behind PR 3's `decodeLivePart`; no description names it, and it read PR 9's `transcriberLock` and `localTranscriber`) is rewritten on `models.use { model -> … }` with `pinnedDecode`, keeping its log line. `transcribeLocal` may use it too, as long as failures are reported after `use` returns.
- Every other kept caller (`transcribeCapture`, `abortRecording`, `discardFailed`, `startRecording`, `whisperChecked`, `createLiveSegmenter`, `decodeLivePart`, `deliver`, `onTap`, `onHold`, `postedSync`, `DownloadService`, `ServiceWatch`, `PackageReplacedReceiver`, `VocabularyActivity`, `MainActivity`, `TranscriberClient`, `GeminiTranscribe`) calls the stubs' signatures unchanged.

**Kept tests that fail until PR 9 is written** (all with `NotImplementedError: … PR 9`, or an assertion caused by it): the 15 earlier `VocabularyTest` cases; `TranscriberClientTest` (11; "OpenRouter gets JSON with the base64 WAV" shows it as a null transcript, since the WAV stub throws on OkHttp's thread), `GeminiTranscribeTest` (2) and `RedirectTest` (1), which write WAV bodies.

**What the tests pin beyond the text** is marked (tests prep) above. In short: `activeSession` is 0 before the first session; `setPending` keeps `isPolishing`; a polishing copy keeps the call; `attachCall` replaces an earlier call and never keeps a refused one; `abandonTranscribing` and `destroy` don't cancel the call, and `abandonTranscribing` leaves `current` alone; `destroy` writes `Idle` from any state and refuses everything after; `afterTranscript` never trims; `afterCloudTranscription` keeps the text as it came and treats a blank text with an error as a failure; the route order; `onLoadSettled`'s rule; the holder catches a load's `Throwable`; cloud-mode sync forgets a failure; the reload's event order; `isListed`'s placement and rules; `WavWriter.header` accepts up to `Int.MAX_VALUE - 36` and `isOneShot()` is false. Not pinned: the log texts, and whether `advance` clears the active call.

**Proof.** A throwaway reference implementation, written from this description, passed all 124 new tests and the 15 earlier `VocabularyTest` cases, and the whole suite (1147 tests, 10 skipped) passed with it. Deliberate single-rule breaks, each caught: `destroy` not writing `Idle` (§8.7; 4 `DictationStateTest` cases); `abandonTranscribing` reading the payload and advancing in two lock holds (the concurrency case); `enter` keeping the call after `Transcribing` (2); `releaseDecision` letting an inactivity release wait during a dictation (the row test); a thrown load not remembered as failed (2); a reload loading before it frees the old model (2); `sync` never forgetting a failure (2); the "Translation failed: " message (1); the vocabulary applied to a Whisper translation (2); shortest-first matching (3); the last entry winning a heard spelling (1); the WAV byte rate for two channels (2); `header` without its size check (1); `isListed` not expanding the short form (3). The reference was then deleted.

**The identical-line pitfall.** `scripts/inherited_lines.py` on the commit with these stubs reports 0 inherited lines in its default paths (the Makefile's 33 left, all outside the install target, are outside the goal). The script counts a line as inherited when its text, ignoring whitespace, equals a line the old code had, even in a new file. Lines a rewrite tends to write again exactly are the risk: the class and companion headers, `instance`'s declaration and its `private set`, `onRunningChanged`'s declaration, the `handler` and `prefs()` one-liners, the lifecycle overrides' first lines and their `instance` assignments, the receiver and prefs-listener registration calls, `when (key) {`, executor calls, the old idle-timer and unload lines, the old result checks in the transcription callbacks, and a lone `return`, `} else {`, `try {` or `} finally {` line. Run the script on a throwaway commit before review and reshape what it reports.

## Docs

- **README:** Credits and License per D1. The rest of the README needs no change for this PR.
- **CLAUDE.md:** the §9 items above; the first paragraph ("This repo … is a fork of …") says it started as a fork and that the inherited code was rewritten (rewrite-plan); the service paragraph names `DictationState`, `DictationFlow` and `ModelHolder` where it describes the state, the results and the model lifecycle, and describes `onDestroy` writing the state under the lock; the Commands section gets `python3 scripts/inherited_lines.py` (and `--check`); the CI paragraph gets the `inherited-lines` job (full history, no submodules, fails on a line that isn't allowlisted); `make install` mentions that `PHONE_HOST` is required.
- **CONTRIBUTING.md:** one paragraph: CI checks that no code from the projects Budgie forked from comes back (`scripts/inherited_lines.py`); contributions are written fresh, not copied from those projects; the allowlist holds only compatibility strings.
- **CHANGELOG.md**, Unreleased: "The code inherited from Phone Whisper and its fork has been rewritten; Budgie's credits to both stay." and "Stopping a dictation while its cleanup starts now always keeps the transcript for a retry."
- **docs/rewrite-plan.md:** mark PR 9 done; note D2.

## Out of scope / follow-ups

- **Inherited lines outside the plan's goal** stay: the rest of the Makefile (33 lines: build, test, integration-test, adb-install, push-model, clean, the JDK and SDK defaults), and 154 lines in resources, the manifest and the build files (`AndroidManifest.xml` 52, `app/build.gradle.kts` 38, `settings.gradle.kts` 11, `ic_launcher_foreground.xml` 10, `ic_budgie.xml` 6, `ic_launcher_monochrome.xml` 6, `strings.xml` 4, `accessibility_service_config.xml` 4, `build.gradle.kts` 4, the `mipmap` launcher 3, `colors.xml` 3, `themes.xml` 3). Many are dictated by Android or Gradle syntax. A later decision, if the owner wants the check to cover them.
- Moving the service's hard-coded messages to `strings.xml` (CONTRIBUTING asks for help with that).
- Keeping the recording when no local model is installed, so a retry works after a download.
