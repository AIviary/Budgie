# Review of the code inherited from phone-whisper

Date: 2026-12-21. Base: `main` at `1f84529` (after 1.12.1).

This review covers the code still left from kafkasl/phone-whisper and evilknivel/phone-whisper 1.3.0. Each area was read twice: once by Claude, and once by an independent reviewer agent. Claude checked every reported finding against the code before listing it. The vendored sherpa-onnx bindings, `gradlew` and the standard manifest lines were left out of scope. **No code was changed.**

What the confidence labels mean:
- **Confirmed**: the problem is visible in the code as written. Where it was needed, a quick calculation checked it too.
- **Plausible**: the reasoning holds, but it depends on behaviour that can only be checked on a device or against a provider's live API. Claims about phone makers' settings screens and about third-party APIs come from memory.

Line numbers refer to `app/src/main/kotlin/io/github/oorgalorg/budgie/` unless a path says otherwise.

---

## Priority list (across all areas)

1. **Password-field text can reach the clipboard** (§8.1). This is a privacy bug.
2. **The live-transcription thread can crash the app, and a short phrase stops silence from being dropped** (§5.1, §5.2).
3. **A cut-off cleanup reply is inserted as if it were complete** (§8.2).
4. **Translation arc:** chips land off screen near the top or bottom, a small drift opens settings and drops the recording, and the arc stays open when the recording ends by itself (§2.1–2.3).
5. **The setup assistant switches the cleanup provider just by being viewed, and the cleanup instructions are wrong in Always and Never mode** (§6.1, §6.3, §7.1).
6. **Downloads:** a refused start leaves the row stuck and a stale selection. Errors are shown as raw text, and nothing checks free space first (§4.1, §4.2).
7. **Android 11–12:** a main-thread focus lookup can freeze the button (§8.3).
8. **Custom address with `user:pw@`:** the credentials are never sent, but they are backed up (§3.2).
9. **The thread and core settings need work before a performance preset can set them** (§7.2).
10. **CLAUDE.md corrections** (§9).

---

## 1. Keeping the service alive (background settings)

Files: `BackgroundSettings.kt`, `BackgroundSettingsActivity.kt`, `SettingsScreen.addBackgroundSteps`, `BackgroundSettingsTest.kt`.

Checked and fine: package visibility (explicit components need no `<queries>`), `ActivityNotFoundException`/`SecurityException` are caught, the policy-sensitive `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` is not used, rows refresh on resume, rows and notes use the shared helpers and theme colors.

### Confirmed
- **1.1 The battery-list fallback can never run.** `open()` (`BackgroundSettings.kt:219`) puts app info first, and app info always opens, so the battery optimization list after it is never reached (except for the `batteryListFirst` steps). Either drop it or comment why it is there.
- **1.2 A step marked Done hides its instructions.** `SettingsScreen.kt:612` replaces the how-to text with the word "Done". The KDoc above it (`:603`) promises a ✓ instead. Show "Done · <how-to>", or fix the KDoc.
- **1.3 Duplicated "start or toast" logic.** `open()` repeats `AccessibilityDisclosure.start` and `openAppInfo` (`AccessibilityDisclosure.kt:62-75`) and uses a fully qualified `android.widget.Toast`. Share one helper.

### Plausible (phone makers' screens, from memory)
- **1.4 OPPO / realme / OnePlus.** `com.coloros.privacypermissionsentry.PermissionTopActivity` (`:138`) is the general permissions hub. When the two auto-launch screens don't open, users land there and never reach app info, which is where ColorOS 12+ keeps the toggle. Remove that entry and reword the step for App info → Battery usage.
- **1.5 Samsung.**
  - `hasRecentsLock` leaves out Samsung, although One UI has "Keep open" in recent apps. `BackgroundSettingsTest.kt:52` asserts that omission.
  - One UI 6.1+ calls the list "Never auto sleeping apps", and Battery has moved.
  - If both Samsung screens fail, the app-info fallback doesn't have this list. `Intent.ACTION_POWER_USAGE_SUMMARY` would be a better fallback.
- **1.6 Battery step status.** On vivo and ColorOS, the maker's "background activity" toggle is separate from Android's allowlist, so `isIgnoringBatteryOptimizations` can say Done while the maker's toggle is off, or the reverse (`:143, :156, :190-195`). Use `Status.UNKNOWN` there, or split the step in two.
- **1.7 Dead fallbacks.** These target systems older than minSdk 30:
  - `$pkg.optimize.process.ProtectActivity` (`:123`);
  - `com.oppo.safe…` (`:139`);
  - probably `com.iqoo.secure…AddWhiteListActivity` and `com.vivo.abe…` (`:152-153`).
- **1.8 Honor phones made by Huawei** (MANUFACTURER=HUAWEI, BRAND=HONOR) get `com.hihonor.systemmanager`, which doesn't exist on them. This is almost moot under minSdk 30.
- **1.9 Wording.**
  - The OPPO label says only "ColorOS". OnePlus and realme users know OxygenOS and realme UI.
  - On Pixels, the `OTHER` how-to path changed in Android 14 and 15.
  - The note "If a screen doesn't open, app info opens" isn't true when a *wrong* screen opens (§1.4, §1.5).

### Test gaps
- `open()` order is untested. Extract a pure `candidates(step)` to make it testable.
- No test covers HUAWEI/HONOR mixed, ASUS or Meizu detection, or the substring false positives of `"itel"` and `"vivo"`.
- The Xiaomi `package_name` extra is not asserted.
- `hasRecentsLock` is checked for only three makers.

---

## 2. Translation arc (hold, then slide to a language)

Files: `RadialMenu.kt`, `RadialMenuView.kt`, `HoldRingView.kt`, `Translation.kt`, `TranslationSettingsActivity.kt`, and in `WhisperAccessibilityService.kt` the functions `showArc`, `trackArc`, `releaseArc`, `pickTranslation`, `initSatellites` and `positionSatellites`.

Checked and fine:
- A hold can't fire after release, a drag cancels the hold, and CANCEL during a hold keeps recording.
- The arc only opens from Idle once recording has started.
- `translateTo` and `cleanupThisDictation` are reset at every start, abort, discard and destroy.
- Windows go through `attachWindow`/`detachWindow`.
- The Whisper translation path and its model restore work.
- A failed translation keeps `RetryPayload.Text`.
- `toggleRow` keeps a refused 7th language switched off.

### Confirmed
- **2.1 Chips land off screen near the top or bottom edge.** `RadialMenu.tilt` (`RadialMenu.kt:75-79`) turns the whole 162° arc by up to 90°, which swings one end past the side edge. Worked out with the button at the top of the screen, on the left edge, with 8 dp margin:
  - with 3 or 5 chips, the gear's centre sits 45 dp *past* the screen edge;
  - with 9 chips, the last two chips are off screen;
  - at the bottom edge it is mirrored, and the first language chip is lost.

  The tilt test only checks that the arc turned. **Fix:** fit the chips into the angle range the safe area allows on both axes, widening the radius to keep chip spacing, and test that every chip centre stays on screen.
- **2.2 With no languages picked, a small drift drops the recording.** That is the default. In `hit` (`RadialMenu.kt:109`), half a step between "+" and "⚙" is 81°, so together the two chips catch 324° of the circle. Drift about 50 dp during a normal Hold dictation, release, and `openSettings` → `abortRecording` throws the recording away. **Fix:** cap each chip's catch angle (about 25°) and add a two-chip test.
- **2.3 The arc stays up after the recording ends by itself.** The microphone is taken away → `stopAndTranscribe` (service `:1935-1937`) runs without `dismissArc()`. A later release on a language hits `if (!dictation.recording) return` silently, and the text is inserted untranslated. **Fix:** dismiss the arc whenever the state leaves Recording.
- **2.4 The tilt can use the previous arc's radius.** `RadialMenuView.radius` uses `maxOf(labels.size, angles.size)`. `showArc` reads it before setting the new `angles`, and `dismissArc` never clears them.
- **2.5 The settings text lists languages the arc leaves out.** `TranslationSettingsActivity.statusText` and the main-screen Translation subtitle (`MainActivity.kt:153`) list every selected language. That includes the spoken language and, without a provider, everything except English.
- **2.6 Saved language codes aren't checked.** `Translation.parse` doesn't check codes against `Prefs.LANGUAGES`. An unknown code (from a restore, say) takes an arc slot and has no row to switch it off.
- **2.7 Small inconsistencies:**
  - TalkBack reads language chips as letters ("E S"); use `Translation.languageName`.
  - `highlightColor` is always purple, even on the skip-cleanup chip, which makes a red recording.
  - `chipColor`/`onChipColor` have dead hard-coded defaults, and the highlighted glyph uses a literal white.
  - Chip size is defined twice (`CHIP_DIAMETER_DP` and `CHIP_DP`).
  - The `skipCleanupThisDictation` KDoc claims you can skip cleanup and translate in one release.
- **2.8 Rotating while the arc is open leaves it aimed the old way** (rare).

### Plausible
- **2.9** The release uses the last highlighted chip, not the UP event's coordinates (`:1062`).
- **2.10** `removeOverlay` doesn't remove a pending `showHoldRing`.
- **2.11** `pickTranslation` and `statusText` call `whisperTranslators` on the main thread even when a provider is set up.

### Test gaps
No hit test with 2 or 3 chips, no test that chips stay on screen, no `sizeDp` check against the enlarged chip, and no `parse` test with unknown or uppercase codes.

---

## 3. Cloud providers and API keys

Files: `CloudProvider.kt`, `OpenRouter.kt` (with `OpenAiModels`), `ApiKeysActivity.kt`, `TranscriberClient.kt`.

Checked and fine:
- No key in logs, error messages, URLs or backups, and each key goes only to its own provider's base URL.
- `cleanApiKey` and `requestBuildError` are used, and responses are read with `stringOrNull`.
- The key dialog is untagged, `FLAG_SECURE` and excluded from autofill.
- `normalizeBaseUrl` covers its edge cases, http is refused, and local-network detection works.
- The OpenAI multipart fields match the documented API.

### Decision recorded
- Transcription to a **custom server keeps its deadline and watchdog** (`TranscriberClient.kt:242`, service `:2281`). The owner decided this on 2026-12-21. CLAUDE.md says otherwise and needs correcting (§9).

### Confirmed
- **3.1 `Http.client`'s 120 s read timeout** also applies to cleanup on a custom server, so "no deadline" there is not entirely true either.
- **3.2 A `user:pw@` in the custom address is kept but never sent.** OkHttp doesn't turn it into Basic auth, so the server answers "API key rejected". The password also sits in `custom_base_url`, which *is* backed up (`SettingsBackup.kt:34`), and it shows in the address row. **Fix:** refuse userinfo when the address is saved.
- **3.3 An unusable address is saved silently.** "https://" or "my server" normalizes to "", is saved, and the row just says "Not set" (`ApiKeysActivity.kt:141-147`).
- **3.4 The model picker ignores `missingSetup`.** With an http address saved earlier, it sends the request and shows Android's raw "CLEARTEXT … not permitted" (`SettingsScreen.pickModel`).
- **3.5 The custom key follows any new address.** Changing the address keeps `custom_api_key`, so the next server receives it. Offer to remove the key when the host changes.
- **3.6 An unknown provider value silently becomes OpenAI** (`CloudProvider.from`, `cloudTarget`). That is a privacy-relevant default; "not set up" would be safer.
- **3.7 Error-convention lapses.**
  - `OpenAiModels.listModels` hard-codes "Invalid server address" instead of `requestBuildError`.
  - `TranscriberClient.parseResponse` turns a 2xx `{"error":"text"}` into "API error".

### Plausible
- **3.8 Raw parse errors.** Android's `JSONException` message includes the whole input. `TranscriberClient.kt:188` and `OpenRouter.kt:87` pass it on: `ErrorMessages` keyword-matches it before cutting it short, and the model picker shows it uncut. Use a fixed "Unexpected response from the server".
- **3.9 Unusable models offered.** The OpenAI cleanup list keeps Responses-only models (`o1-pro`, `gpt-5-pro`, `*-deep-research`, `*-codex`). Exclude "pro", "deep-research" and "codex".
- **3.10 The callback can run twice.** `transcribe`'s `try` also wraps synchronous callback calls (Gemini and Anthropic branches). An IAE thrown there would run the callback a second time.

### Test gaps
- `openAiRequest`: field names, URL, `language` omitted when empty, and no auth header without a key.
- An unknown provider value.
- The blank-address path.
- The callback being called exactly once.

---

## 4. Model downloads

Files: `ModelDownloader.kt`, `DownloadService.kt`, and the model rows in `MainActivity` and `SetupWizardActivity`.

Checked and fine:
- Pinned SHA-256 for every file and archive, with Hugging Face URLs pinned to a commit.
- Staging plus a rename (same file system), with the marker written before the rename.
- The tar path-traversal guard.
- Bodies closed with `use`, and cancel checked around the call.
- A second download of the same model is refused, and delete is refused during a download.
- Listener exceptions are caught.
- The wake lock is renewed and released.
- `onTimeout`, immutable PendingIntents, and a notification ID that doesn't collide.

### Confirmed
- **4.1 When Android refuses to start a download, the screens aren't told.** This happens on Android 15+ once the day's `dataSync` time is used up. `cancelReservation` (`ModelDownloader.kt:183-187`) removes the entry without telling listeners, and `selectWhenDone` was already called.
  - The main screen row can stay at "Downloading 0%" until the next resume.
  - The setup assistant shows a model as picked that isn't downloading.

  **Fix:** report an error to the listeners and clear the pending selection.
- **4.2 Raw errors, and no space or size checks.**
  - Raw text reaches the row and the toast: "ENOSPC", `Unable to resolve host`, "HTTP 404", "Checksum mismatch for …".
  - No `usableSpace` check before the download (the archive path needs about twice the model size).
  - `copyWithSha256` doesn't stop past `ModelFile.size`.

  **Fix:** check space before reserving, enforce the size, and add `ErrorMessages.download(e)`.
- **4.3 The download UI is duplicated, and the copies differ.** The setup assistant:
  - never shows `lastError`;
  - hard-codes its progress strings;
  - re-selects a model when it is tapped during its download, where the main screen cancels.

  One shared helper would fix all three.
- **4.4 `pruneInstalled` deletes files while holding `stateLock`** (`:336`), which the main thread takes for reserve and cancel. Rename under the lock and delete outside it.
- **4.5 End-of-download bookkeeping happens outside the lock** (`:268-281`). A retry tapped in that window can have its `selectWhenDone` consumed by the old thread.

### Plausible
- **4.6 Deleting a model isn't atomic.** A dictation during the delete can load a half-deleted model, and a kill mid-delete leaves a broken folder that still has `.installed`. Rename to a trash folder first.
- **4.7 Nothing is synced to disk** before the marker and the rename. After a power loss, a model can be marked installed with truncated files.
- **4.8 Tar entries.** Link and special entries are written as empty files. Cancel isn't checked inside one large entry.
- **4.9 Cache folder.** The archive downloads into `cacheDir`, which Android can clear under storage pressure.
- **4.10 Possible crash on a refused start (needs a device test).** `stopSelf()` without a successful `startForeground` historically crashed with "did not then call startForeground". Test on Android 15+ with the `dataSync` quota used up.

### Test gaps
- `pruneInstalled`.
- Cancel before the download thread starts.
- `delete` refused during a download.
- Older installs without the marker.
- A non-2xx response or a body of the wrong size.
- The refused-start path.

---

## 5. Silence trimming and live transcription

Files: `SilenceTrimmer.kt`, `LiveSegmenter.kt`, `LiveFeedPump.kt`, and the service callers.

Checked and fine:
- Sample offsets: `vadFed - base` never goes negative, the held ranges stay in bounds, and the drop is capped at `vadFed`.
- `front`/`pop` use, and VAD resets on checkout, close and `trim`.
- `startAfter` stops audio from being used twice, and the `SILENCE_KEEP_S` reasoning holds.
- No double release or use after release.
- LiveFeedPump wakeups, and the lock order.
- No-speech and short-recording paths.
- `copyAsset` writes atomically.
- Whisper's 7 s pieces are deliberate and were not reviewed.

### Confirmed
- **5.1 The segmenter thread can crash the app.** On `Budgie:segmenter`, only `createLiveSegmenter` is inside the `try` (service `:1942-1951`); `attachSegmenter` and `runLiveFeedLoop` → `feed` are not. An OOM there ends the process, the accessibility service included.
  - The live VAD is only given back in `close()`. An exception before that leaves `liveVadInUse` true for the rest of the process, so every later dictation loads an extra VAD.

  **Fix:**
  - catch `Throwable` on the thread and cancel the segmenter;
  - call `close()` from a `finally` in `finish()`;
  - give the VAD back if the constructor throws.
- **5.2 A short phrase followed by silence keeps all of that silence.** `LiveSegmenter.kt:69` drops silence only while no phrase is pending. After a phrase shorter than 3 s, nothing is dropped again. That is 64 KB/s, about 38 MB in 10 minutes, and unlimited with the recording limit off. **Fix:** once the pause passes about `SILENCE_KEEP_S`, submit the pending phrase as a part, then drop.
- **5.3 Failed parts are not logged.** `finish()` swallows the `ExecutionException` cause, and later parts keep decoding after one failed.
- **5.4 The pause length differs between paths.** Trimming uses `minSilence` 0.5 s, unexplained, while live uses `PAUSE_S` 0.6 s. Only 0.6 is documented.
- **5.5 A failed live VAD load is retried every dictation**, under `liveVadLock` (service `:812-834`). There is no equivalent of `trimmerFailed`.

### Plausible (from the reviewer's reading of the sherpa-onnx source, not rechecked)
- **5.6 The "last incomplete window" feed does nothing.** Native `AcceptWaveform` keeps fewer than 512 samples and never classifies them, even on flush (`SilenceTrimmer.kt:29`, `LiveSegmenter.kt:92`). It is harmless, but the comment and CLAUDE.md are wrong.
- **5.7 Cost grows with long speech.** During speech, native code copies the whole current segment on each call, so long stretches of noise read as speech (TV, music) get quadratically slower. This can't be fixed from Kotlin.
- **5.8 An odd byte count would misalign samples.** `feedPending` sets `fedBytes = size` even for an odd byte count, which would shift every later sample. AudioRecord doesn't do this in practice.

### Test gaps
`LiveSegmenter` takes the native `Vad`, so `feed`, `submit`, `dropSilence`, `finish`, `cancel` and `onClosed` can't run in JVM tests. A small detector interface with a scripted fake would cover them.

---

## 6. Setup assistant

Files: `SetupWizardActivity.kt`, `SetupStatus.kt`, `AccessibilityDisclosure.kt`.

Checked and fine:
- A typed key never reaches saved state, is never pre-filled, and `FLAG_SECURE` covers the key steps.
- `setup_done` is written only by Finish and Skip.
- Step navigation and the restore after rotation.
- Pref writes match the settings screens: reloads, `forgettingStaleThinkingLevel`, `clearPendingSelection`.
- The `onRunningChanged` hand-off.

### Confirmed
- **6.1 Viewing the cleanup step changes the cleanup provider.** `:460-467` runs while the page is built. In online mode, with `post_processing_provider` unset (so the default, OpenAI, was in use), it writes the transcription provider. A rerun of the assistant then quietly moves cleanup and translation to, say, OpenRouter with its default model. **Fix:** only on the first run, or only when Next is pressed.
- **6.2 Restricted settings on Android 11–12.** The "Allow restricted settings" row (`:485-491`) shows there, though restricted settings only exist from Android 13. Gate it on API 33.
- **6.3 The last page always describes Hold mode** (`:511-520`), whatever cleanup mode was picked.
- **6.4 Tapping the Quick Settings tile ends a first-run assistant.** The tile starts `MainActivity` with `NEW_TASK | CLEAR_TOP` (singleTop), so `onNewIntent` runs and `startSetupOnFirstRun` doesn't. The update notification has the same effect. Re-check `SETUP_DONE` in `onNewIntent`.
- **6.5 "On but not running" isn't recognised.** The accessibility step checks only `instance != null`. Use `AccessibilityState`, as the main screen does.
- **6.6 A stale pick after a refused download** (same cause as §4.1).
- **6.7 Smaller issues:**
  - `budgie()` uses a fixed `budgie_navy`. It's icon artwork, so a comment would do.
  - `AccessibilityDisclosure.open` has a default `show` that bypasses `showDialog`. Make the parameter required.
  - Unchecking "I agree" doesn't revoke consent.
  - Every 1% of a download runs a full `refresh()` with `isInstalled` for every model on the main thread.
  - `requestLocalNetworkFor` is called inside the `prefs().edit {}` block.
  - Back from the cloud step drops a typed key.

### Plausible
- **6.8 A dismissed prompt counts as a second denial.** Dismissing the microphone prompt without answering returns "denied" with no rationale on Android 11+, which opens App info after one dismissal. This affects both screens.
- **6.9 Option rows confuse TalkBack.** Their radio buttons are focusable on their own and don't expose the checked state.

### Test gaps
- `saveCloud` outcomes, including the Hold leniency.
- The cleanup-provider copy.
- `missingSetup` for a custom server with a blank or http address.

---

## 7. Main screen and settings

Files: `MainActivity.kt` (outside the model rows), `Prefs.kt`, `SettingsTileService.kt`, `ButtonSettingsActivity.kt`, `AdvancedSettingsActivity.kt`, and the `SettingsScreen` helpers.

Checked and fine:
- Defaults are defined once, with no key typos and no main-thread `commit`.
- Dialogs, `regroup`, refresh order and the backup rules.
- The tile (null `qsTile`, the Android 14 PendingIntent).
- Theme colors.
- No setting is labelled as a testing option.

### Confirmed
- **7.1 The cleanup note is wrong in two of the three modes.** `MainActivity.kt:146-149` always says "tap = plain, hold = cleanup, purple".
  - In Always, every tap is cleaned up.
  - In Never, a hold records without cleanup.

  Make it follow the mode, sharing the wording with §6.3.
- **7.2 Not ready for the performance preset** (see the project note on presets):
  - The service's `prefsListener` doesn't react to `NUM_THREADS`, `CPU_CLUSTER`, `MODEL_NAME` or `USE_LOCAL`. Every screen calls `reloadModel()` itself, so a preset writing two keys would reload twice.
  - `CpuClusters.cappedThreads` (`CpuClusters.kt:91`) caps only to a pinned cluster, never to the core count. A stored 8 on a 6-core phone runs 8 threads while Advanced shows "6 of 6".
  - `cpu_cluster` is a per-phone index, so a preset needs a role-to-index mapping.
  - The `keepSaved` rule lives only in the dialog's click handler (`AdvancedSettingsActivity.kt:193`).
- **7.3 A threads or cores change loads an unloaded model.** `reloadModel` → `queueLoad` loads even when lazy load or idle release left the model unloaded. Reload only if a model is loaded.
- **7.4 Turning lazy load off has no effect until the service restarts.** It is checked only in `onServiceConnected` (`:542`).
- **7.5 Two texts overpromise.**
  - The "Button & insertion" subtitle says "how text is inserted", but that section has no setting.
  - The Insertion note says text is typed "the way a keyboard does", which only happens on Android 13+.

### Plausible
- **7.6 The update notice can open the accessibility step on top of the setup assistant.** This happens when consent is set but `setup_done` is not (`MainActivity.kt:195-201`).
- **7.7 The Battery Saver text doesn't update** when Battery Saver is toggled from the quick settings shade while the screen stays open.
- **7.8 Old pref keys are never removed:** `use_post_processing`, and on old installs possibly `idle_timer_mode`.

### Minor
- Permission request codes 1–4 are plain numbers in three files.

### Test gaps
- The `keepSaved`/`threadOptions` logic.
- `startSetupOnFirstRun`'s "configured" check.
- The `ensureModelSelected` pick rule.
- When `promptContainer` is shown.

---

## 8. Main service internals, cleanup requests, model loading

Files: `WhisperAccessibilityService.kt` (fields, `showOverlay`, `startRecording`, `vibrate`, `positionFeedback`, `deliver`, `insert`, `pasteInto`, `findInjectionCandidates`, `onDestroy`), `PostProcessor.kt` (`requestBody`, the parsers), `LocalTranscriber.create`, `InsertText.kt`.

Checked and fine:
- The `deliver` → `Inserting` transition, and the target capture and insert both running on `Budgie:insert`.
- Node recycling below API 33.
- The keyboard commit gated on package, input type and a found node.
- The clipboard is marked sensitive, and `logNode` logs only the field's shape.
- `startRecording` releases the recorder on every early return.
- Overlay window bookkeeping and `safeArea`.
- The `onDestroy` order, and `onInterrupt` being a no-op.
- `requestBody`, the Claude and Gemini parsers.
- `LocalTranscriber.create` config, with load errors handled by `loadSelectedModel`'s `finally`.

### Confirmed
- **8.1 Password-field text can reach the clipboard.** `insert` (`:2644-2673`) only checks the field focused *now*, never the one captured at the start (`targetField`). If the dictation starts in a password field (possible with "Show the button: Always") and the user switches apps, moves fields or leaves nothing focused, the OTHER_APP, FIELD_CHANGED and NO_FIELD paths copy the text. That breaks "never onto the clipboard for one either". **Fix:** record the password flag at capture (from the node and from `typing`), refuse at the top of `insert`, and test the decision order.
- **8.2 A cut-off cleanup reply is inserted as if it were complete.** `PostProcessor.parseChoice` (`:122-133`) returns any non-empty content before checking `finish_reason` `length` or `content_filter`, whereas the Claude and Gemini parsers treat that case as an error. `requestBody` sends no `max_tokens`, so a server with a low default output limit can truncate.
- **8.3 Android 11–12: the main thread can block on a hung app.** `updateLegacyFocus` (`:1355-1364`) calls `findFocus` on the main thread from `isTyping()` → `updateOverlayVisibility`, in "only while typing" mode. That call can wait seconds for a hung app. Move it to the insert thread, or use the event's source node.
- **8.4 Android 11–12: the same-app check can use stale data.** While busy, `typing.activeInputPackage` stays stale. The walked-candidates path (`now == null`, `:2664-2667`) doesn't compare against `started`, so a failed `findFocus` can let another app's field receive the text.
- **8.5 The Gemini retry builds its own client.** `geminiRetryClient` (`PostProcessor.kt:511-514, 545`) builds from `Http.client` instead of the client passed in, which is why the Gemini retry is the only one without a test.
- **8.6 A failed button window is never retried.** If `wm.addView` fails in `showOverlay` (`:1105-1110`), the service runs with no button, `rebuildOverlay` never retries, and the user isn't told.
- **8.7 `onDestroy` writes `dictation` outside `sessionLock`** (`:649`).

### Plausible
- **8.8 `ACTION_SET_TEXT` can damage a formatted field.** It writes the whole field built from `node.text`, which some apps transform, and the read-back only checks `contains(text)`. Compare exactly, or prefer paste when the field isn't empty.
- **8.9 Any action labelled "paste" is trusted.** A custom action whose label merely contains "paste" makes a node a target and is tried before `ACTION_PASTE`, so "Paste and send" could send a message. Match exactly, and only on text targets.
- **8.10 Chat-reply edge cases.**
  - `"choices": null` throws, and the raw exception text is shown.
  - OpenRouter's `choices[0].error` comes out as "Empty response".
  - `contentText` keeps parts whose `type` isn't "text".
- **8.11 Android 12 vibrations** without `USAGE_ASSISTANCE_ACCESSIBILITY` may be muted by the touch feedback setting.

### Test gaps
The insert decision order and the clipboard rules: extract them as a pure function and test it.

---

## 9. CLAUDE.md corrections

- Custom servers **do** have a transcription deadline and watchdog (owner's decision, §3). Only cleanup on a custom server has no deadline, and even that is limited by the 120 s read timeout.
- "`finish` feeds the last incomplete window": the native VAD ignores a partial window (§5.6).
- "`takeSegmenter` waits at most 2 s": it takes `segmenterLock` before the timed join, so it can wait longer.
