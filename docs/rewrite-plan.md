# Plan: replacing the inherited code

Date: 2026-12-21. Base: `main` at `1f84529`. The findings this plan refers to (§ numbers) are in [legacy-code-review.md](legacy-code-review.md).

## Goal

When this is done, no line in the app code (`app/src/main/kotlin`) or the tests (`app/src/test`) comes from kafkasl/phone-whisper or from evilknivel/phone-whisper 1.3.0. Two other files are in scope: `ic_retry.xml` and the Makefile's Termux install target. Build files, the manifest, the docs and `LICENSE` change only when a rewrite needs them to.

Each replacement is written from a **description of what the code should do**, plus tests, never by translating the old code. The description also says how the new code improves reliability and security, and performance where the code affects it. It starts from what the app does today, so the improvements made since the fork, and the reasons for them, are kept.

The owner's decisions:
- **Clean rewrite.** The new code is written by a fresh agent that gets only the description, the tests and the surrounding Budgie code. It never sees the old function bodies.
- **Redesigns are allowed** where the review found weak spots. Each one is proposed in its area's description, and the owner picks before any code is written.
- **One pull request per area.**
- **Review before GitHub.** Every change is built, tested and reviewed for regressions here first. A pull request is opened only once that review comes back clean.
- **No benchmarking.** Where code obviously affects speed or memory, the description says how the new version does better, and the review checks it. Otherwise good code is enough. No timing logs or measurement runs.

### Exceptions (kept on purpose, each with a comment saying why)

- The settings file name `"phonewhisper"`. Renaming it would wipe every user's settings.
- The string values of the setting names that existing installs store. This covers both:
  - the old names that upgrades still read: `post_processing_prompt`, `custom_post_processing_prompt` and `use_post_processing`;
  - the original names still in use, such as `use_local`, `model_name` and `api_key`.

  The lines that declare them are rewritten. Only the strings stay.
- The service class name `WhisperAccessibilityService`. Renaming it turns the service off for every user on update.
- `app/src/test/resources/legacy_dev_prompt.txt`, the exact old Dev prompt that the migration test checks against.
- sherpa-onnx, ONNX Runtime and the vendored `com.k2fsa.sherpa.onnx` bindings. These are dependencies, not inherited code.

## Where the inherited code is

`git blame -w -M` on `main` at `1f84529`, with blank lines, braces, imports and comments not counted:

| | Phone Whisper | evilknivel fork | Total | Share |
|---|---|---|---|---|
| App code | 345 | 1,606 | 7,078 | 28% |
| Tests | 107 | 360 | 2,934 | 16% |

The lines are attributed by the commit that introduced them:
- Phone Whisper: commits reachable from `8356089` and `e6518cd`.
- evilknivel fork: commits reachable from `b3b2d7e` (1.3.0), not counting the Phone Whisper ones.
- Budgie: every later commit.

Most of the evilknivel-era commits are authored "Claude", so an author name alone doesn't tell where a line came from. Only the commit does.

`scripts/inherited_lines.py` counts more strictly than the table: it also follows lines copied or moved into other files (`git blame -C`), and it counts comment text. At `1fb6116` it reports **2,855** lines (phone-whisper 512, evilknivel 2,343), in a few more files than the table suggests. Those extra files are assigned below: `RadialMenu.kt`, `BudgieView.kt` and `ButtonPositionTest.kt` to PR 5; `Audio.kt`, `MicLevelTest.kt` and `SilenceTrimmerTest.kt` to PR 3; `ErrorMessagesTest.kt` and `SetupStatusTest.kt` to PR 2; `LocalTranscriberTest.kt` to PR 4; `CleanupPromptsActivity.kt`, `VocabularyActivity.kt`, `CleanupPromptsTest.kt`, `PrefsTest.kt` and `TestPrefs.kt` to PR 6; `WavWriterTest.kt` to PR 9. The report is the measure of done: each PR brings its files to zero.

## Setup (once, before PR 1)

CI only runs on `main` and on pull requests, so a pushed branch isn't built. To build and test before anything goes to GitHub, this container gets the toolchain:
- JDK 17;
- the Android SDK with platform 37 and its build tools;
- NDK r27c and CMake 3.22.1, both pinned in `app/build.gradle.kts`.

Then `testDebugUnitTest`, `lint`, `assembleDebug` and `assembleRelease` all run here. The setup steps are saved as the environment's setup script, so later sessions start ready.

`scripts/inherited_lines.py` comes with PR 1. It is Python 3 with the standard library only, and it uses the commit sets above.
- It reports inherited lines per file and per function, with an allowlist for the exceptions.
- It needs the full git history.
- Once the count reaches zero, CI runs it as a check (`fetch-depth: 0`), so inherited lines can't come back.

## How each area is done

1. **Description** (`docs/specs/NN-area.md`), written from what the code does:
   - **Behaviour:** what the user sees, and the contracts with the rest of the app (prefs, threads, session IDs, callbacks, backup).
   - **Lessons kept:** each decision made since the fork, with its reason. CLAUDE.md, the changelog and git history are the sources. For example: Whisper's 7 s pieces, `tailPaddings = 2000`, `stringOrNull`, the insert thread, the reader thread never waiting on the VAD.
   - **Improvements:** the review findings it fixes (by §), and the reliability and security gains.
   - **Performance:** where this code affects speed, memory or battery, what the new version does better. Where it doesn't, the description says so in one line.
   - **Redesign proposals,** if any, each with its trade-offs.
   - **Tests:** the JVM tests to write, and a short checklist of what only a phone can show.
2. **Owner review of the description.** Redesigns are decided here, before any code is written.
3. **Tests,** written from the description. Where behaviour changes, they fail against the old code.
4. **Old bodies removed.** On the working branch, the inherited functions are deleted and stubs with their signatures are left in their place.
5. **Fresh implementation agent.** A new agent writes the code. It is given only:
   - the description;
   - the tests;
   - the branch with the old bodies removed.

   It is told not to read the old code from git history or other branches. If the review later finds problems, the fixes go back to that same agent, so all of the new code stays its work.
6. **Review before GitHub**, which loops until it comes back clean:
   - **a. Checks here:**
     - unit tests, Lint, and the debug and release builds (the release build checks the R8 rules);
     - `inherited_lines.py` shows zero for the area;
     - for PR 4, `make integration-test`.
   - **b. Regression review against the known risks**, by independent reviewer agents running in parallel. Each gets the diff, the description and the checklist below, but not Claude's conclusions. The regression reviewer may compare against the old code: it only reads, it doesn't write. Claude verifies every finding before acting on it, and confirmed findings go back to the implementation agent.
   - **c.** Steps a and b run again after each round of fixes, until nothing confirmed is left.
7. **Pull request.** CI runs. The owner installs the test APK (app ID `.test`, so it installs next to the release app) and goes through the phone checklist, then merges.
8. **Docs:** CLAUDE.md, README, PRIVACY and CHANGELOG are updated where behaviour changes.

The areas are done one after another, not in parallel. Several of them touch `WhisperAccessibilityService.kt`, and parallel work would mean merge conflicts in the busiest file.

### Regression checklist (step 6b)

- **Behaviour:**
  - every behaviour in the description is still present, and none is lost by accident;
  - every caller of a changed function has been updated;
  - every "lesson kept" still holds.
- **Compatibility:**
  - setting names and values, the settings file name and the service class name are unchanged;
  - upgrade paths still work: old prompts, `cleanupMode()`, `migratePrefs`;
  - the backup rules (`NOT_BACKED_UP`, `PHONE_SPECIFIC`) are unchanged, and older backups still restore;
  - saved dialog state and its tags still match.
- **Threads and lifecycle:**
  - no blocking work on the main thread;
  - session IDs are checked in every callback;
  - lock order;
  - every load is released;
  - `onDestroy`, cancel and timeout paths;
  - no exception can escape on a pool or worker thread.
- **Privacy and security:**
  - no text, audio or keys in logs or error messages;
  - the clipboard rules;
  - password fields;
  - keys go only to their provider's address;
  - http is refused.
- **Release build:** anything reached by name has an R8 keep rule, and the build files are unchanged (otherwise, check the byte-identical F-Droid build again).
- **Accessibility:** TalkBack labels and actions, and touch target sizes.
- **Performance:** the description's performance claims hold, and nothing new happens per frame, per audio chunk or per progress update.

## Pull requests

Line counts are inherited lines with real content, sorted by the function that holds them.

### PR 1 — Where the text goes: typing detection and inserting text, plus `inherited_lines.py`

Description: [specs/01-text-insertion.md](specs/01-text-insertion.md).

The PR replaces the whole text-insertion section of the service, `InsertText.kt` and `TypingSignals.kt`, not only the inherited lines in them. `TypingSignals.kt` is included because typing detection and the insert share the focused-field lookup (§8.3) and the password signal (§8.1).


- **Inherited functions:**
  - `pasteInto`, `candidateScore`, `isTextTarget`, `findInjectionCandidates`, `findCustomPasteAction`, `copyToClipboard`, `setTextAtCaret` and `logNode` in the service;
  - `insertAtCaret` in `InsertText.kt`.
- **Fixes:**
  - §8.1: password-field text can reach the clipboard. This is the first priority.
  - §8.3: the main-thread `findFocus` on Android 11–12.
  - §8.4: the walked-candidates path skips the same-app check.
  - §8.8: `ACTION_SET_TEXT` on fields an app transforms.
  - §8.9: custom actions whose label merely contains "paste".
- **New shape:** the whole insert decision becomes one pure function (`InsertDecision`). Its inputs are the target captured at the start (including whether it was a password field), the field focused now, the app, the Android version, and what each method reported. Its output is the steps to try. JVM tests cover the decision order and the clipboard rules completely.
- **Performance:** no accessibility lookups on the main thread, and fewer window walks (the focused node from the first lookup is reused).

### PR 2 — Cloud requests and API keys (about 370 lines)

- **Inherited code:**
  - `PostProcessor` (`Result`, `requestBody`, `parseResponse`, `send`);
  - `TranscriberClient` (`openAiRequest`, `openRouterRequest`, `parseResponse`);
  - `OpenRouter` (model lists);
  - `CloudProvider` (the `CloudTask` tables, `CloudTarget`, `cloudTarget`);
  - `ApiKeysActivity`, `ErrorMessages.cloud`, part of `Http`, and `SetupStatus.missingSetup`;
  - the matching tests.
- **Fixes:** §3.1–3.10, §8.2 (cut-off replies), §8.5 (the Gemini retry client) and §8.10.
- **Security:**
  - refuse `user:pw@` addresses;
  - offer to remove the custom key when the host changes;
  - an unknown provider value counts as not set up, instead of silently becoming OpenAI;
  - never show raw parse errors.
- **Redesign proposal:** one provider table (endpoints, auth header, request shape, presets, which tasks it offers, deadlines) in place of `when` blocks spread over several files. Adding a provider then means one table entry and its tests.
- **Performance:** the shared `Http.client`, with its connection pool, for every request (the Gemini retry builds its own today), and uploads stay streamed, never copied.

### PR 3 — Live transcription and silence trimming (about 170 lines)

- **Inherited code:**
  - `LiveSegmenter` (`finish`, `cancel`, `drain`, `joinParts`, the part queue);
  - `SilenceTrimmer` (`createVad`, `trim`, `speechRanges`, `joinRanges`);
  - in the service: `feedPending`, `createLiveSegmenter`, `transcribeLive`, `trimSilence` and `transcribeLocal`.
- **Fixes:**
  - §5.1: the segmenter thread can crash the process, and the live VAD can stay checked out.
  - §5.2: silence kept forever after a short phrase.
  - §5.3: failed parts aren't logged, and the parts after a failure still decode.
  - §5.4: one documented pause length.
  - §5.5: a failed VAD load is retried every dictation.
  - §5.6: the comments about the final window.
  - §5.8: odd byte counts.
- **New shape:** a small voice-detector interface between `LiveSegmenter` and sherpa-onnx's `Vad`. A scripted fake then lets JVM tests cover feeding, part planning, silence dropping, finish, cancel and failure. Today none of that can run off the phone.
- **Lessons kept:**
  - the reader thread never waits on the VAD;
  - the `LiveFeedPump` wakeups;
  - the `startAfter` rule (no audio used twice);
  - `SILENCE_KEEP_S`;
  - the 3 s minimum part;
  - VAD reuse with `reset`;
  - `PartPlanner`;
  - the join rules for Chinese and Japanese and for capitals.
- **Performance:** this is the area where it matters most.
  - Memory stays flat during long dictations (§5.2), instead of growing by 64 KB per second of kept silence.
  - The VAD stays loaded between dictations, and a failed load is not retried each time.
  - A failed part stops the later decodes, rather than wasting CPU on them.
  - No float buffers are allocated per chunk.

### PR 4 — Local models and downloads (about 470 lines)

- **Inherited code:**
  - `ModelDownloader` (the catalog's `Model`/`ModelFamily`, `download`, `downloadFiles`, `downloadArchive`, `copyWithSha256`, `extractTarBz2`, `installArchive`, `pruneUnusedFiles`, `delete`);
  - `DownloadService`;
  - `LocalTranscriber` (`create`, `usedFiles`, `decode`, `release`);
  - the tests, including about 130 lines of `LocalTranscriberIntegrationTest`.
- **Fixes:** §4.1–4.10.
  - Report a refused start and clear the pending selection.
  - Check free space before reserving.
  - Enforce the file size.
  - Turn download errors into short messages.
  - Delete a model by renaming it first.
  - Sync files to disk before writing the marker.
  - Handle tar link entries, and check for cancel inside large entries.
  - Keep the archive out of `cacheDir`.
- **Reliability proposal:** resume an interrupted download with HTTP `Range`, checked against the pinned SHA-256, instead of starting over on a dropped connection.
- **Redesign proposal:** one model-row component used by both the main screen and the setup assistant (fixes §4.3).
- **Lessons kept:**
  - pinned commits and SHA-256;
  - staging, then a rename;
  - `pruneInstalled`;
  - `detectModelConfig`'s strict layouts and the `model_type` check;
  - Whisper's `language`, `task` and `tailPaddings = 2000`;
  - the 7 s pieces;
  - `failedLoad`;
  - the CPU pinning rules.
- **Performance:**
  - Resuming a download saves the data already fetched.
  - The hash is computed while the file is written, not in a second pass.
  - Deleting files moves out of the main-thread lock (§4.4).
  - Progress updates the one row that changed, not the whole screen (§6.7).
  - Model load and decode are already Budgie's code and stay as they are.

### PR 5 — Button, feedback windows and the translation arc (about 330 lines)

- **Inherited code:**
  - in the service: `showOverlay`, `initSatellites`, `positionSatellites`, `positionFeedback`, `showFeedback`, the hold-ring functions, `showArc`, `trackArc`, `releaseArc`, `pickTranslation`, `vibrate`, `applyAppearance`, `setKeepScreenOn`, `placeOverlay`, `removeOverlay` and `setDiscardVisible`;
  - `RadialMenuView`, `HoldRingView`, `EdgeGlowView`, `Translation.kt` and `TranslationSettingsActivity`;
  - the tests.
- **Fixes:** §2.1–2.11, §8.6 (a button window that failed to add is never retried) and §8.11.
- **Redesign proposals:** the owner picks one in the description.
  - (a) Keep the arc, but fit the chips inside the safe area on both axes, cap each chip's catch angle at about 25°, and leave a dead zone around the button.
  - (b) A fan that always opens toward the screen's centre, with a fixed size, so it can never reach an edge.
  - (c) A short list that opens above or below the button.

  Each is judged by: no chip off screen, no drop of the recording from a small drift, and how it works with TalkBack.
- **Lessons kept:**
  - the windows in screen coordinates inside `safeArea`;
  - the per-orientation position and the 180° display listener;
  - attaching windows only while they show;
  - the haptics' accessibility usage on 13+;
  - the hold colors.
- **Performance:**
  - Drawing doesn't allocate (paints and paths are reused).
  - The views redraw only when something changed.
  - The Whisper translator lookup is off the main thread (§2.11).

### PR 6 — Settings screens and prefs (about 270 lines)

- **Inherited code:**
  - `SettingsScreen` (`settingsRow`, `toggleRow`, `setScreen`, `sectionHeader`, the generic choice helper, `geminiThinkingRow`);
  - `Prefs` (the key declarations and accessors);
  - `AdvancedSettingsActivity`, `ButtonSettingsActivity`, `AccessibilityDisclosure`, `SettingsTileService` and `ic_retry.xml`.
- **Fixes:**
  - §7.1: the cleanup note in every mode.
  - §7.3: loading a model that was unloaded.
  - §7.4: the lazy-load switch.
  - §7.5: wording.
  - §6.7: `AccessibilityDisclosure.open`.
- **Ready for the performance preset:**
  - the service reacts to setting changes itself (threads, cores, model, mode), so a preset that writes several keys reloads once;
  - threads are capped to the core count;
  - a mapping from cluster role to index;
  - the `keepSaved` rule moved out of the dialog.

  CPU and thread settings stay plain prefs.
- **Redesign proposal:** typed pref keys (`Pref<T>`, with key, default and backup class in one place). This replaces separate constants, accessors and the `NOT_BACKED_UP`/`PHONE_SPECIFIC` lists, so each default and backup rule is defined once.
- **Performance:**
  - No model load for a settings change while the model is unloaded (§7.3).
  - One reload for a group of changes.
  - Threads are never above the core count (§7.2).

### PR 7 — Main screen and setup assistant (about 320 lines)

- **Inherited code:** `MainActivity` (`onCreate`, `refreshCard`, `onModelAction`, `confirmDelete`, `startSetupOnFirstRun`) and `SetupWizardActivity` (all its pages).
- **Fixes:** §6.1–6.6 and §6.8–6.9, and §7.6.
  - Viewing the cleanup page no longer switches the provider.
  - The restricted-settings row only on Android 13+.
  - The last page follows the cleanup mode.
  - The tile no longer ends a first-run assistant.
  - "On but not running" is recognised.
  - A dismissed microphone prompt doesn't count as a second denial.
  - The option rows work with TalkBack.
- **Redesign proposals:**
  - a shorter setup assistant, for example microphone → local or cloud → model or key → accessibility, with cleanup and keep-running offered at the end;
  - a main screen that leads with status and next steps.

  The owner decides in the description.
- **Uses:** the model-row component from PR 4 and the typed prefs from PR 6.
- **Performance:** none beyond good code.

### PR 8 — Keeping the service alive: phone-maker list (about 140 lines)

- **Inherited code:** `BackgroundSettings` (`steps`, `open`, `Vendor`, `Step`), `BackgroundSettingsActivity`, `addBackgroundSteps`, and the tests.
- **Fixes:** §1.1–1.9.
- **New shape:**
  - The maker list becomes a data table: maker, matching rule, steps, candidate screens, fallbacks and status source.
  - `candidates(step)` becomes a pure function, so the open order can be tested.
  - Step status is "unknown" where Android's battery allowlist doesn't reflect the maker's own setting.
  - Candidates that predate Android 11 are dropped.
- **On the phone:** each maker entry can only be confirmed on that maker's phone. The description lists which entries are confirmed and which are best effort.
- **Performance:** none beyond good code.

### PR 9 — Remaining service code, last tests, final check

- **Status: done** ([docs/specs/09-service-and-final-check.md](specs/09-service-and-final-check.md)). The service's state, results and model lifecycle moved into `DictationState.kt`, `DictationFlow.kt` and `ModelHolder.kt`; `--check` reports zero, and CI's `inherited-lines` job runs it on every pull request and on pushes to `beta` and `main`.
- **Merging (D2 of that description):** every rewrite PR is merged with a merge commit (or rebased), never squashed, first into the `beta` branch and then `beta` into `main` with a merge commit. Each unit was deleted in one commit and written again in a later one, so `git blame` gives the new lines to Budgie even where they read like the old ones; a squash would compare old and new directly and hand those lines back to the old commits. **Bring the base in first:** a merge commit keeps blame clean only when its tree equals the rewrite side's tree; if the base changed a checked file the rewrite branch lacks, blame gives the base (the first parent) the first claim and rewritten lines that read like old ones go back to the old commits. So run `git merge beta` on the PR branch before merging it into `beta`, and `git merge main` into `beta` before merging `beta` into `main`.
- **Inherited code:**
  - the rest of the service: `onServiceConnected`, `onDestroy`, `isEnabled`, `setPending`, `handleTranscriptionResult`, `transcribe`/`transcribeApi`/`translate`/`translateWithWhisper`/`fail`, `unloadModel`, `queueLoad`, `loadSelectedModel` and `onReceive` (`screenLayout` went to PR 5, which owns the overlay: see docs/specs/05-button-and-arc.md);
  - `WavWriter.putShort`, `Http`, `Vocabulary.kt` (see "Code from other forks"), and any test file not yet rewritten;
  - the Makefile's Termux install target.
- **Fixes:** §8.7 (`onDestroy` writes outside the lock).
- **Final check:**
  - `inherited_lines.py` shows zero apart from the exceptions;
  - CI then runs it as a check;
  - CLAUDE.md's corrections (§9) are made;
  - README's history section says that the original code has been replaced. The credits stay.
- **Performance:** model loading and release keep their current behaviour (lazy load, idle release, memory pressure). Nothing new runs at service start.

## Code from other forks

git blame only sees the two projects Budgie forked from. Two files also followed ideas from later phone-whisper forks, which Budgie reimplemented rather than copied: `TypingSignals.kt` (rewritten in PR 1) and `Vocabulary.kt` (rewritten in PR 9). The owner decided on 2026-12-21 that reimplemented ideas need no credit. Their comments and the README line about them were removed.

## Order and why

1. **PR 1 first.** It fixes the only privacy bug, it's small, and it tries the whole process (description, fresh agent, review before GitHub) on little code.
2. **PRs 2 and 3 next.** They are mostly logic that JVM tests cover, and they fix the crash and the memory growth.
3. **PRs 4 and 6.** They provide the model-row component and the typed prefs that PR 7 builds on.
4. **PRs 5 and 8.** They depend on nothing else, but need the most phone testing.
5. **PR 9 closes up** and turns the check on.

## Risks

- **Regressions only a phone shows.** The overlay, inserting text, the arc and the phone-maker screens can't be tested in CI. The regression review and its checklist catch what reading can; each pull request also brings a phone checklist, and the test APK installs next to the release app.
- **Compatibility.** Setting names, the settings file name and the service class name stay. Upgrade tests from an older set of saved settings to the new code are added in PR 6. A backup made by an older version must still restore.
- **Release build.** No build changes are expected. A new class reached by name needs an R8 keep rule. The byte-identical F-Droid build is checked again only if a pull request touches the build files.
- **Scope growth from redesigns.** Each redesign is decided in its description. Anything bigger goes on a follow-up list, not into the pull request.
- **Lessons lost in the rewrite.** The implementation agent has never seen the old code, so anything not written in the description or covered by a test can be lost. The "lessons kept" list and the regression reviewer, who may compare against the old code, are there for this.
- **A clean rewrite.** The descriptions are written from behaviour. The new code comes from an agent that never saw the old bodies, and that is told not to look them up in git history. This is not legal advice.
