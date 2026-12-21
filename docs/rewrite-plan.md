# Plan: replacing the inherited code

Date: 2026-12-21. Base: `main` at `1f84529`. The findings this plan refers to (§ numbers) are in [legacy-code-review.md](legacy-code-review.md).

## Goal

When this is done, no line in the app code (`app/src/main/kotlin`) or the tests (`app/src/test`) comes from kafkasl/phone-whisper or from evilknivel/phone-whisper 1.3.0. Two other files are in scope: `ic_retry.xml` and the Makefile's Termux install target. Build files, the manifest, the docs and `LICENSE` change only when a rewrite needs them to.

Each replacement is written from a **description of what the code should do**, plus tests. The old code is never translated line by line. The description also states how the new code improves performance, reliability and security. It starts from what the app does today, so the improvements made since the fork, and the reasons for them, are kept.

The owner's decisions:
- Redesigns are allowed where the review found weak spots. Each one is proposed in its area's description, and the owner picks before any code is written.
- One pull request per area.
- Measure first: a pull request that adds timing and memory logs comes before any rewrite.

### Exceptions (kept on purpose, each with a comment saying why)

- The settings file name `"phonewhisper"`. Renaming it would wipe every user's settings.
- The string values of the old setting names that upgrades still read: `post_processing_prompt`, `custom_post_processing_prompt`, `use_post_processing`, and the original keys such as `use_local`, `model_name` and `api_key`. The lines that declare them get rewritten. Only the strings stay.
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

## How each area is done

Every area follows the same steps. An area is done when all of them have happened.

1. **Description** (`docs/specs/NN-area.md`), written from what the code does, not from the code itself:
   - **Behaviour:** what the user sees, and the contracts with the rest of the app (prefs, threads, session IDs, callbacks).
   - **Lessons kept:** each decision made since the fork, with its reason. CLAUDE.md, the changelog and git history are the sources. For example: Whisper's 7 s pieces, `tailPaddings = 2000`, `stringOrNull`, the insert thread, the reader thread never waiting on the VAD.
   - **Improvements:** the review findings it fixes (by §), plus any further performance, reliability or security gains, each with how it will be checked.
   - **Redesign proposals,** if any, each with its trade-offs.
   - **Tests:** the JVM tests to write, and a short checklist of what can only be checked on a phone.
   - **Measurements:** what the measurement logs should show before and after.
2. **Owner review of the description.** Redesigns are decided here, before any code.
3. **Tests first,** written from the description. Where behaviour changes, the tests fail on the old code.
4. **New code.** The inherited functions are deleted first. The new code is then written from the description and the tests, without going back to the old bodies. For a stronger separation, the implementation can go to a fresh agent that gets only the description, the tests and the surrounding Budgie code, not the old function bodies.
5. **Check:** `scripts/inherited_lines.py` shows zero for the area, apart from the listed exceptions.
6. **CI green:** unit tests, Lint, and the release build, which checks the R8 rules. Any new class reached by name needs a keep rule.
7. **Independent review** of the diff by a separate reviewer agent. Each finding is checked before it is passed on, as in the review rounds.
8. **On the phone:** the owner installs the pull request's test APK (app ID `.test`, so it installs next to the release app). They run the checklist and the measurement script, and the before/after numbers go into the pull request.
9. **Docs:** CLAUDE.md, README, PRIVACY and CHANGELOG are updated where behaviour changes.

The pull requests go one after another, not in parallel. Several areas touch `WhisperAccessibilityService.kt`, and working in parallel would mean merge conflicts in the busiest file.

## Pull requests

Line counts are inherited lines with real content, sorted by the function that holds them.

### PR 0 — Tools: measurement and the inherited-lines report

No behaviour changes.

- **`scripts/inherited_lines.py`** (Python 3, standard library only). It runs `git blame` over app code and tests, sorts lines by the commit sets above, and reports per file and per function. It has an allowlist for the exceptions, and needs the full history (`git fetch --unshallow`).
  - At first it only reports.
  - Once the count reaches zero, CI runs it as a check (`fetch-depth: 0`), so inherited lines can't come back.
- **Measurement logs** under logcat tag `BudgiePerf`: one line per event, numbers only, never text or audio.
  - Per dictation:
    - recording length;
    - stop → transcript, local or cloud;
    - for local: model load time when a load happened, and time spent waiting on it;
    - for live transcription: the number of parts and the wait after stop;
    - cleanup or translation request time;
    - transcript → text inserted, and which insert method worked;
    - the largest PCM buffer;
    - Java and native heap at the end (`Runtime`, `Debug.getNativeHeapAllocatedSize`);
    - whether the live VAD was reused or loaded.
  - Per download: bytes, time, and the result.
- **StrictMode in debug builds** (disk and network on the main thread, leaked closeables), logged and not fatal. This finds main-thread stalls like §8.3 and §2.11.
- **`scripts/perf_summary.py`** reads one or two saved logcat files and prints medians and the 90th percentile per measure, and the change between two runs.
- **`docs/measuring.md`** has a fixed dictation script so runs can be compared:
  - three local runs: 10 s, 60 s, and 5 min with pauses;
  - two cloud runs;
  - one cleanup run.

  It also has the `adb logcat -s BudgiePerf` steps.
- **First baseline:** the owner runs the script on the current release build plus PR 0. Its numbers are what every later PR is compared with.

### PR 1 — Inserting the text (about 50 lines)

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
- **Measured:** time from transcript to text inserted, and which method worked.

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
- **Measured:** request times, and the retry count per provider.

### PR 3 — Live transcription and silence trimming (about 170 lines)

- **Inherited code:**
  - `LiveSegmenter` (`finish`, `cancel`, `drain`, `joinParts`, the part queue);
  - `SilenceTrimmer` (`createVad`, `trim`, `speechRanges`, `joinRanges`);
  - in the service: `feedPending`, `createLiveSegmenter`, `transcribeLive`, `trimSilence` and `transcribeLocal`.
- **Fixes:**
  - §5.1: the segmenter thread can crash the process, and the live VAD can stay checked out.
  - §5.2: silence kept forever after a short phrase. Memory grows without limit during long dictations.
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
- **Measured:** largest PCM buffer and heap in the 5-minute run (should drop sharply), wait after stop, and VAD loads per dictation.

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
- **Reliability proposal:** resume an interrupted download with HTTP `Range`, checked against the pinned SHA-256. It would replace starting over from zero on a dropped connection.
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
- **Measured:** model load time, download time, and recovery from a dropped connection.
- **Check:** run `make integration-test` after this pull request.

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
- **Measured:** frame drops while holding and during the arc (StrictMode and a frame counter in debug builds).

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

### PR 8 — Keeping the service alive: phone-maker list (about 140 lines)

- **Inherited code:** `BackgroundSettings` (`steps`, `open`, `Vendor`, `Step`), `BackgroundSettingsActivity`, `addBackgroundSteps`, and the tests.
- **Fixes:** §1.1–1.9.
- **New shape:**
  - The maker list becomes a data table: maker, matching rule, steps, candidate screens, fallbacks and status source.
  - `candidates(step)` becomes a pure function, so the open order can be tested.
  - Step status is "unknown" where Android's battery allowlist doesn't reflect the maker's own setting.
  - Candidates that predate Android 11 are dropped.
- **On the phone:** each maker entry can only be confirmed on that maker's phone. The description lists which ones are confirmed and which are best effort.

### PR 9 — Remaining service code, last tests, final check

- **Inherited code:**
  - the rest of the service: `onServiceConnected`, `onDestroy`, `isEnabled`, `setPending`, `handleTranscriptionResult`, `transcribe`/`transcribeApi`/`translate`/`translateWithWhisper`/`fail`, `unloadModel`, `queueLoad`, `loadSelectedModel`, `screenLayout` and `onReceive`;
  - `WavWriter.putShort`, `Http`, and any test file not yet rewritten;
  - the Makefile's Termux install target.
- **Fixes:** §8.7 (`onDestroy` writes outside the lock).
- **Final check:**
  - `inherited_lines.py` shows zero apart from the exceptions;
  - CI then runs it as a check;
  - CLAUDE.md's corrections (§9) are made;
  - README's history section says that the original code has been replaced. The credits stay.

## Order and why

PR 0 comes first, because without a baseline no gain can be shown. PR 1 is next because it fixes the only privacy bug, and it's small.

PRs 2 and 3 are mostly logic that runs off the phone, so the process gets tested on the safest code. They also fix the crash and the memory growth.

PR 4 provides the model-row component, and PR 6 the typed prefs, that PR 7 builds on. PRs 5 and 8 depend on nothing else, but need the most phone testing. PR 9 closes up and turns the check on.

## Risks

- **Regressions only a phone shows.** The overlay, inserting text, the arc and the phone-maker screens can't be tested in CI. Each pull request comes with a phone checklist, and the test APK installs next to the release app.
- **Compatibility.** Setting names, the settings file name and the service class name stay. Upgrade tests from an older set of saved settings to the new code are added in PR 6. A backup made by an older version must still restore.
- **Release build.** No build changes are expected. A new class reached by name needs an R8 keep rule. The byte-identical F-Droid build is checked again only if a pull request touches the build files.
- **Scope growth from redesigns.** Each redesign is decided in its description. Anything bigger goes on a follow-up list, not into the pull request.
- **A clean rewrite.** The descriptions are written from behaviour, and the old bodies are deleted before the new code is written. Claude read the old code during the review, so a fresh implementation agent that is given only the description is the stronger option where it matters most: PRs 1, 2, 3 and 5. This is not legal advice.
