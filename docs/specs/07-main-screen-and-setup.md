# 07 — Main screen and setup assistant

Status: **approved on 2026-12-21. D1 (b): essentials first. D2 (b): status first.**

**The settings were regrouped after 2.1.1-beta.1.** Which screen holds which setting, and the parts of the main screen below the next steps, are now as in the settings table of [README.md](../../README.md). The rules here (entry, status, prefs, model rows, setup assistant) still hold; the screen names and the main screen layout are kept for the record.

Plan: [rewrite-plan.md](../rewrite-plan.md), PR 7. Review findings: [legacy-code-review.md](../legacy-code-review.md) §6.1–§6.6, §6.8, §6.9, the rest of §6.7, and §7.6. It also closes the test gaps of §6 and §7 that sit in these files (`startSetupOnFirstRun`'s "configured" check, the `ensureModelSelected` pick rule, the cleanup-provider copy).

This description is the only source for the new code. It says what the code must do, not how the old code did it. "Behaviour" describes the decided options, D1 (b) and D2 (b). "Decisions" keeps the options not chosen, for the record.

Points marked **(tests prep)** were added when the tests were written: they pin what the description left open, or name an interface the tests call. "Implementation notes (tests prep)" near the end lists what the stubs leave.

## Scope

The two screens a user meets first: the main settings screen (`MainActivity`) and the first-run setup assistant (`SetupWizardActivity`), plus the rules that decide when the assistant starts. Inherited lines were counted with `scripts/inherited_lines.py` at `7fc6842`: `MainActivity.kt` 180, `SetupWizardActivity.kt` 171. PRs 2, 4 and 6 change parts of both files before this PR; the counts after them will be lower, but entangled.

### Rewritten from this description

1. **`MainActivity.kt`, whole file.** Every unit has inherited lines, including the parts PRs 4 and 6 edited as callers (`buildModelRow`, the cleanup note, the "Button & insertion" subtitle, typed pref reads). Their behaviour is kept as those PRs left it; only the lines are new.
2. **`SetupWizardActivity.kt`, whole file.** This includes PR 2's `saveCloud`, `CloudSave` and key fields (their rules are kept exactly; three tail lines of `saveCloud` and nine of `keyFields` are still inherited) and PR 4's `modelOption` (replaced by the shared row view below). `SetupWizardKeyDraft` (Budgie's, from #42) is replaced by `KeyDrafts`, which keeps its rules and fixes "Back drops a typed key" (§6.7).
3. **New pure files**, JVM-tested:
   - **`SetupFlow.kt`**: the assistant's steps and navigation, the entry rules (when the assistant starts, at which step), the key drafts, the cleanup-provider proposal, the texts of the last page.
   - **`MainStatus.kt`**: the status card, the next steps, the row subtitles, the model pick rule.
   - **`MicPermission.kt`**: the microphone denial logic (§6.8), plus a small Android-facing helper both screens use.
4. **One model row view** for both screens, on top of PR 4's `modelRowState` and `ModelRowBinder`: `modelRowView(model, style, recommended)`, added to `SettingsScreen` as one protected method (PR 6's file; this is the only addition there).
   (review round 1) As built: `internal fun modelRowView(rows: ModelRowBinder, model, recommended = false)`. It is `internal` because `ModelRowBinder` is internal, and it reads the style from the binder (`ModelRowBinder.style`, now readable: PR 4's one-line change). `SettingsScreen` also gains `reportAsButton(row)`, which gives a row the button role for TalkBack (`modelRowView` uses it while the radio is hidden).
   (review round 1) Shared by both screens: `StatusScreen` (`StatusScreen.kt`, between `SettingsScreen` and the two activities) holds the `ServiceWatch`, the `MicPermissionAsker`, the model rows' resume and pause, the permission results, the microphone's saved state, and `readSetup`/`nextStepsFor`, the one reading of the setup state both screens turn into next steps. `ServiceWatch` (`ServiceWatch.kt`) reads the service state, posts the grace refresh (only while the screen is resumed) and sets and clears `onRunningChanged`.
   (review round 1) Outside PR 7's files: `DownloadService`'s notification intent (see "The entry rules").
   (deep review) `readSetup()` returns one `SetupReading` (pure, in `SetupFlow.kt`), which replaces `SetupFacts` and `nextStepsFor`: `entryActions`, `isConfigured`, `resumeSetupStep`, `statusCard(reading)` and `nextSteps(reading)` all take it. It holds the service as shown (`ServiceShown`), not the raw state: switched on means not `OFF`, running means `ON`. `StatusScreen.pressable` is gone: `reportAsButton` returns its row. `SettingsScreen` also gains `retitle(title)`, which changes the page's title in place (see `DONE`). The manifest gives `SetupWizardActivity` `launchMode="singleTop"` (see "The entry rules").
5. **Tests.** `SetupWizardStepTest` (Budgie's) is replaced by `SetupFlowTest`, since the steps change. New: `MainStatusTest`, `MicPermissionTest`. `SetupStatusTest` (PR 2's) and `UpdateNoticeTest` stay as they are.

The PR is done when the script reports zero for `MainActivity.kt`, `SetupWizardActivity.kt` and the new files.

### Kept as they are (other PRs' code this PR uses)

- **PR 2:** `missingSetup`, `setupStatusLine`, `AccessibilityState` (`SetupStatus.kt`); `CloudTarget` and its `missingSetup`/`isConfigured`; `customAddressError`, `customKeyNeedsConfirmation`, `askAboutCustomKey`, `cleanApiKey`, `CUSTOM_BASE_URL_PREF`; `requestLocalNetworkFor` (Budgie's).
- **PR 4:** `modelRowState`, `ModelRowInput`, `RowStyle`, `ModelRowBinder`, `ModelDownloader` (`pruneInstalled`, `delete`, `activeDownloads`, `pendingSelection`), `LocalTranscriber.availableModels`, `MODEL_CATALOG`.
- **PR 6:** typed prefs (`prefs[Prefs.X]`, `edit { put(Prefs.X, v) }`), `Prefs.cleanupHint`, `Prefs.CLEANUP_CHOICES`, `Prefs.LANGUAGES`, `SettingsScreen` and its rows (`settingsRow`, `toggleRow`, `choiceRow`, `navRow`, `markCheckable`, `note`, `sectionHeader`, `textField`, `setScreen`, `showDialog`, `buildScreen`), `providerRow`, `modelRow`, `geminiThinkingRow`, `forgettingStaleThinkingLevel`, `DialogTags`, the request-code constants, `AccessibilityDisclosure` (with `revokeConsent` and the required `show`), `SettingsTileService`.
- **PR 8:** `KeepRunning` (`INTRO`, `Maker`), `KeepRunningScreens.current()` (the maker's `MakerEntry`, whose `label` is the vendor label), `SettingsScreen.addKeepRunningSteps`, `KeepRunningActivity`. (tests prep: PR 8 renamed `BackgroundSettings`, `addBackgroundSteps`, `BackgroundSettingsActivity` and `BACKGROUND_INTRO` to these; this description uses the new names.)
- **PR 5:** `Translation.mainSubtitle(selected, spoken, aiConfigured)` for the main screen's Translation row (tests prep: PR 5 made it pure and took over the row's text).
- **Budgie's:** `UpdateNotice`, `PackageReplacedReceiver`, `recommendedModelName`, `downloadSizeRangeMb`, `WhisperAccessibilityService.instance`, `isEnabled` and `onRunningChanged` (PR 9's file; unchanged).

### Who owns what (overlap with other PRs)

| Code | Owner | How it is resolved |
|---|---|---|
| The cleanup note on the main screen | PR 6 (`cleanupHint`) | Kept. PR 7 uses `cleanupHint` for the assistant's mode choices and its last page too (§6.3), so the wording is shared. |
| `reloadModel()` calls in these files | PR 6 removed them | PR 7's code makes none. Model choices, the mode, a delete and `ensureModelSelected` only write prefs; the service follows (PR 6). |
| Model row logic, tap, download start | PR 4 | Used as is. PR 7 builds the one view both screens use. |
| `saveCloud`, the key question, address rules | PR 2 | Rules kept exactly. The §6.1 proposal is written before `saveCloud` runs (see "The cleanup page"; (deep review) now after it, only when Done goes on). `CloudSave` moves to `SetupFlow.kt` (internal, same three values) so `cleanupNext` can be tested. |
| The tile | PR 6 | Unchanged (`NEW_TASK | CLEAR_TOP`, request code 0). §6.4 is fixed in `MainActivity`'s entry rules. |
| The update notice | Budgie's | Unchanged. §7.6 is fixed in the entry rules. |
| `AccessibilityState` | PR 2 | Unchanged. The short "starting" grace is a display mapping here (`ServiceShown`). |
| `missingSetup` / `setupStatusLine` | PR 2 | Kept for the status line. `nextSteps` is new, and lists its items in the same order. |
| Keep-running steps | PR 8 | Shown through `addKeepRunningSteps`, unchanged. |
| The Translation row's subtitle | PR 5 (`Translation.mainSubtitle`) | (tests prep) PR 7's `MainActivity` calls it; the stub branch dropped the old call with the rest of the file. |

## Behaviour

What the user sees stays as today, except where the fixes and the chosen redesigns (D1, D2) say otherwise. The behaviour below is written for the options the owner chose, D1 (b) and D2 (b). The options not chosen are kept under "Decisions" for the record.

### When the assistant starts (entry rules)

`MainActivity` decides on each entry what to do, with `entryActions` (pure). The kinds of entry:
- **`FRESH`**: `onCreate` without saved state, not launched from recents.
- **`FROM_HISTORY`**: `onCreate` without saved state, with `FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY`. A relaunch from recents still carries the old intent's extras (`removeExtra` changes only one process's copy), so the update notice's extra is ignored here.
- **`RECREATED`**: `onCreate` with saved state (rotation, dark mode, process restore).
- **`NEW_INTENT`**: `onNewIntent`. `MainActivity` is `singleTop`, and the tile and the update notice start it with `NEW_TASK | CLEAR_TOP`. `CLEAR_TOP` finishes any screen above it, the assistant included.
- (review round 1) **The download notification** starts `MainActivity` with `NEW_TASK | CLEAR_TOP | SINGLE_TOP` and its own action, `DownloadService.ACTION_OPEN_FROM_DOWNLOAD` (before, it had neither, so a tap during the first run stacked a new main screen that opened a second assistant). A tap that creates the screen counts as `NEW_INTENT` too: it returns to an app in use, so a first run resumes at `resumeSetupStep` instead of the welcome page, and no microphone prompt comes with it. `entryKind(hasSavedState, flags, action)` (pure) decides: saved state → `RECREATED`; `FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY` → `FROM_HISTORY` (checked before the action, which a relaunch from recents repeats); the notification's action → `NEW_INTENT`; else `FRESH`. A `RECREATED` entry reads nothing at all.
  (deep review) `SetupWizardActivity` is `singleTop`: a double tap on the tile or a notification can deliver two new intents to the main screen before the first assistant is on screen, and each starts the assistant; the second start now reaches the assistant already on top (which keeps its page) instead of stacking another.
  (review round 2) Like the tile's, the notification's `CLEAR_TOP` closes every screen above the main screen, not only a first-run assistant: a tap opens the main screen; with setup done, open settings screens (API keys, Advanced, …) close, and a rerun of the assistant ends and loses its typed key drafts; during the first run the assistant reopens at the first step not done yet (`resumeSetupStep`). Accepted as for the tile: bringing an open assistant forward unchanged would need the activity stack, which `CLEAR_TOP` doesn't offer.

"Configured" (`isConfigured(facts)`) means: the accessibility service is not `OFF` (switched on is enough: the service may connect a moment after the screen starts), and in local mode an installed model exists, in cloud mode the transcription target is configured. This is today's rule. (tests prep) The microphone is not part of it, and a model that is still downloading doesn't count as installed.

The rules, in order:
1. `RECREATED`: nothing. No second assistant, no second microphone prompt, no second disclosure.
2. Setup not done (`setup_done` false) and configured: mark it done (`put(Prefs.SETUP_DONE, true)`) and go on as below with setup done. This covers installs from before the assistant existed. (tests prep) `entryActions` returns `MarkSetupDone` first, then the setup-done actions in the same list (for example `[MarkSetupDone, AskMicrophone]` on a fresh launch without the permission).
3. Setup not done and not configured: start the assistant, and nothing else (the assistant asks for the microphone in its own step):
   - the update notice's extra (`UpdateNotice.EXTRA_OPEN_DISCLOSURE`), not `FROM_HISTORY`: at the accessibility step (**new, §7.6**). Today the disclosure, or with consent the accessibility settings, opened on the main screen while the assistant started at its welcome page behind or in front of it;
   - `NEW_INTENT`: at `resumeSetupStep(facts)` (**new, §6.4**). Today a tap on the tile during the first run finished the assistant through `CLEAR_TOP`, and `onNewIntent` didn't start it again, so the first run ended without `setup_done`;
   - `FRESH` and `FROM_HISTORY`: at the welcome page.

   (tests prep) The extra comes first: with it, a `NEW_INTENT` starts the assistant at the accessibility step, not at `resumeSetupStep` (the notice starts the screen with `NEW_TASK | CLEAR_TOP`, so its tap can arrive as a new intent). The list then holds only `StartAssistant`.
4. Setup done:
   - the update notice's extra, not `FROM_HISTORY`: open the disclosure (`AccessibilityDisclosure.open`, which goes straight to the accessibility settings with consent). No microphone request with it;
   - otherwise `FRESH` and `FROM_HISTORY` without the microphone permission: ask for it (`REQUEST_MIC_ON_LAUNCH`, request code 1). This request never opens app info (see "The microphone");
   - `NEW_INTENT`: nothing else.

The extra is removed from the intent once handled. Both screens call PR 4's `ModelRowBinder.pruneThenRefresh()` (a background prune, then a row refresh) every time they are created, `RECREATED` included, but not on `NEW_INTENT` (decided 2026-12-22, replacing "once per opening": a prune that a rotation cut short, or a restarted process, would otherwise leave paused rows unshown; the prune is cheap and takes the registry lock, so running it again is safe).

**`resumeSetupStep(facts)`**, for a restart of an unfinished first run: the first step whose work isn't done.
1. No microphone permission: `MICROPHONE`.
2. Local mode with no installed model and none downloading: `LOCAL_MODEL`.
3. Cloud mode with the transcription target not configured: `CLOUD`.
4. The service not `RUNNING`: `ACCESSIBILITY`.
5. Otherwise: `DONE`.

The assistant reads its start step from the intent extra `SetupWizardActivity.EXTRA_STEP` (a step name), only when it has no saved state. Unknown or absent: the welcome page. (tests prep) `parseSetupStep` matches a step's exact name: "welcome" or " DONE" give the welcome page too. The "Setup assistant" row on the main screen starts it with no extra.

**Restored installs.** `setup_done` and `accessibility_consent` are never backed up, so a restored install isn't configured on its new phone (the service is off there) and runs the assistant from the welcome page, with the restored choices already selected (mode, providers, models' names, cleanup mode). Keys and models aren't restored, so the key and model steps ask again, and the accessibility step shows the disclosure again with "I agree" unchecked.

### The main screen (D2 (b))

Title "Budgie", no back arrow. From the top:

```
┌──────────────────────────────────────────────┐
│ (budgie)  Setup needed                       │   status card
│           Missing: microphone permission,    │
│           accessibility service              │
└──────────────────────────────────────────────┘
Next steps                                         only while something is missing
  🎤 Allow the microphone          Tap to allow
  ♿ Turn on Budgie                 In the accessibility settings. …
Transcription
  ☁ Use cloud transcription                 [switch]
  🌐 Your language                  Detect automatically
     note
  [cloud]  Transcription provider · Transcription model
  📖 Vocabulary                     3 words
  [local]  Local models (header) · one row per model · note
AI cleanup
  ✨ Clean up with AI               Only when I hold the button
     note (cleanupHint)
  文 Translation                    Hold, then slide onto: DE · FR
  [uses the cleanup model]  provider · model · Gemini thinking · Cleanup prompt
Phone settings
  🎤 Microphone                     Allowed
  ♿ Accessibility service          On
  🔋 Keep running                   Background and battery settings for …
More settings
  Setup assistant · API keys · Button & insertion · Advanced · About
```

When everything is in place the card says "Ready", "Next steps" is hidden, and Transcription is the first section.

**Status card** (`statusCard(missing, shown)`, pure). `missing` is PR 2's `missingSetup(...)`, with `usePostProcessing` true only for cleanup mode Always (in Hold, a missing cleanup key just leaves held dictations raw). `shown` is the service as displayed (`ServiceShown`, below).

| Situation | Title | Line | Tone |
|---|---|---|---|
| nothing missing, service `ON` | Ready | Tap the Budgie button in any text field to dictate | `READY` |
| nothing missing, `STARTING` | Starting | Budgie is starting. This takes a moment. | `NEUTRAL` |
| nothing missing, `NOT_RUNNING` | Not running | PR 2's `setupStatusLine` ("The accessibility service is on but not running") | `ATTENTION` |
| something missing | Setup needed | PR 2's `setupStatusLine(missing, state)`; `STARTING` counts as running there | `ATTENTION` |

Colors come from the theme only: `READY` the primary container and primary badge, `ATTENTION` the error container and error badge, `NEUTRAL` the secondary container and secondary badge. The badge is the budgie glyph (`ic_budgie`) in a 48 dp circle, hidden from accessibility. The card is one accessibility node that reads "title. line", and is a polite live region, so TalkBack announces a change (for example after coming back from the accessibility settings). It is filled when the screen is built, not with a "Checking…" placeholder, so opening the screen announces nothing extra.

**`ServiceShown`** (`shownService(state, msSinceResume)`, pure): `RUNNING` → `ON`; `OFF` → `OFF`; `ENABLED_NOT_RUNNING` → `STARTING` during the first `SERVICE_START_GRACE_MS` (2 000 ms) after the screen resumed, `NOT_RUNNING` after it. The service often connects a moment after the user comes back from the accessibility settings; today the card flashed "on but not running" then. While `STARTING` is shown, the screen posts one refresh at the end of the grace period (removed in `onPause`); `onRunningChanged` refreshes as soon as the service connects.
(deep review) A resume doesn't start the grace again when the screen already showed `NOT_RUNNING` before it paused and the service is still switched on but not running, unless the accessibility settings were opened since, from any screen (round-2 review: a process-wide count that `AccessibilityDisclosure.openSettings` raises; each `ServiceWatch` compares it with what it saw at its last resume, so a disclosure still open at that resume, or the assistant opening the settings, still gives the main screen the grace): `graceOnResume(shownBeforePause, stateNow, settingsOpened)`, pure. Before, with the service crashed, every return showed "Starting", then the `RESTART` and `KEEP_RUNNING` rows appeared near the top and pushed the rows down under the finger. A changed state (for example `ON` before the pause) starts the grace as before, and so does a screen that hasn't shown anything yet (a new or recreated screen). A disclosure that is cancelled opens nothing, so it gives no grace. The service state is read as today: `instance != null` → `RUNNING`; `isEnabled(context)` → `ENABLED_NOT_RUNNING`; else `OFF`.

**Next steps** (`nextSteps(...)`, pure): one row per thing to do, in the order of `missingSetup`. The section header "Next steps" and its rows show only while the list isn't empty.

| Kind | When | Title | Subtitle | Tap |
|---|---|---|---|---|
| `MICROPHONE` | no microphone permission | Allow the microphone | `micRowSubtitle(false, blocked)` | the microphone row's tap |
| `TURN_ON` | service `OFF` | Turn on Budgie | In the accessibility settings. Budgie needs it to insert your text. | `AccessibilityDisclosure.open` |
| `RESTART` | service `NOT_RUNNING` | Turn Budgie off and on again | Android stopped the service. Opens the accessibility settings. | `AccessibilityDisclosure.open` |
| `KEEP_RUNNING` | service `NOT_RUNNING` | Keep Budgie running | So Android doesn't stop it again: settings for `<vendor label>` | opens `KeepRunningActivity` |
| `MODEL` | local mode, no installed model | Download a model, or while one downloads: Wait for the model download | Pick one under Local models below / A download is running: see Local models below | scrolls to the "Local models" header |
| `TRANSCRIPTION` | cloud mode, transcription target not configured | Finish cloud transcription | Missing: `<target.missingSetup>` | no provider: scrolls to "Transcription provider"; else opens API keys |
| `CLEANUP` | cleanup mode Always, cleanup target not configured | Finish AI cleanup | Missing: `<target.missingSetup>`. Cleanup is set to Always. | no provider: scrolls to "Cleanup and translation provider"; else opens API keys |

`STARTING` adds no row. (tests prep) `RESTART` and `KEEP_RUNNING` take the place the accessibility item has in `missingSetup`'s order (after the microphone, before the model or transcription). Leaving those two aside, there is one row per item `missingSetup` names, in its order; a test checks this over every combination. A custom server without an address has a provider, so it targets API keys. A model that is installed hides `MODEL` even while another downloads. Each row is a plain clickable row (button semantics), with the icon of the row it stands for. "Scrolls to" brings the target to the top of the visible page (collapsing the title first, as `setScreen` does for a focused field) and moves accessibility focus to it.

**Transcription and AI cleanup sections.** As today (and as PRs 2, 4 and 6 left them):
- "Use cloud transcription" (`toggleRow`, "OpenAI, OpenRouter, Gemini or your own server", cloud icon): writes `use_local` to the opposite. Nothing else: the service loads or frees the model (PR 6).
- "Your language" (`choiceRow` over `Prefs.LANGUAGES`, language icon) and its note: "The language you speak. Used by Whisper, SenseVoice, Canary, Qwen3-ASR and cloud transcription, and as the source when translating. Set it if short dictations come out in the wrong language. Parakeet Ultra always detects the language itself, and Parakeet 110M understands English only."
- Cloud mode only: `providerRow(TRANSCRIPTION, "Transcription provider")`, `modelRow(TRANSCRIPTION, "Transcription model")`.
- "Vocabulary" (`navRow` to `VocabularyActivity`, spellcheck icon). Subtitle: "Names and words to always spell your way" with none, "1 word" or "N words" (`Vocabulary.parse(...).entries.size`).
- Local mode only: header "Local models", one model row per catalog model (`RowStyle.LIST`, see "The model row"), and the note "Parakeet 110M understands English only."
- "Clean up with AI" (`choiceRow` over `Prefs.CLEANUP_CHOICES`, sparkle icon) and the note that follows the mode (PR 6: "A language model fixes punctuation, grammar and recognition errors. " + `cleanupHint(mode)`).
- "Translation" (`navRow` to `TranslationSettingsActivity`, translate icon). Subtitle: (tests prep) PR 5's `Translation.mainSubtitle(prefs.translationLanguages(), prefs[Prefs.LANGUAGE], postProcessingTarget().isConfigured)`, read on every refresh. PR 5 owns the wording (it shows only what the arc offers now); the text that stood here before was today's.
- While the cleanup model is used (mode not Never, or translation languages picked: translation uses the cleanup provider, model and prompt too): `providerRow(POST_PROCESSING, "Cleanup and translation provider")`, `modelRow(POST_PROCESSING, "Cleanup and translation model")`, `geminiThinkingRow()`, and "Cleanup prompt" (`navRow` to `CleanupPromptsActivity`, edit-note icon; subtitle the selected prompt's name, `CleanupPrompts.load(prefs).selectedName()`, read once per refresh).

**Phone settings section** (new place; today "Setup" at the top):
- "Microphone" (mic icon). Subtitle `micRowSubtitle(granted, blocked)`. Tap: see "The microphone".
- "Accessibility service" (accessibility icon). Subtitle `serviceRowSubtitle(shown)`. Tap: `AccessibilityDisclosure.open(this) { showDialog(it, DialogTags.DISCLOSURE) }`; `reopenDialog` reopens it after a rotation.
- "Keep running" (`navRow` to `KeepRunningActivity`, battery icon, "Background and battery settings for `<vendor label>`"). The vendor label is `KeepRunningScreens.current().label` (tests prep).

**More settings section**, as today: "Setup assistant" ("Walk through the setup again", rocket icon), "API keys" ("OpenAI, OpenRouter, Anthropic, Gemini and custom server", key icon), "Button & insertion" (PR 6's subtitle), "Advanced" ("CPU threads, memory, silence trimming, microphone", tune icon), and "About" (info icon): "Budgie `<versionName>` · based on evilknivel/phone-whisper"; a tap opens `https://github.com/AIviary/Budgie`, or toasts "No browser installed". The version is read once per screen (`PackageManager.getPackageInfo`, with `PackageInfoFlags` on 33+).

**Row subtitles** (pure):
- `micRowSubtitle(granted, blocked)`: "Allowed"; "Tap to allow"; blocked: "Blocked: tap to allow it in app info".
- `serviceRowSubtitle(shown)`: `ON` "On"; `STARTING` "Starting…"; `NOT_RUNNING` "On, but not running. Turn it off and on again, then check \"Keep running\" so it doesn't happen again."; `OFF` "Tap to turn on in settings".

**Refresh.** `refresh()` (on resume, after every change, and from `onRunningChanged`) reads the microphone permission, the service state, the mode, the cleanup mode, both cloud targets and the installed models once, then sets the card, the next steps, the subtitles and which containers show, then runs the row refreshers. (deep review) Each reading lists the installed models through `LocalTranscriber.availableModels` (PR 4's scan is cached: a call lists the models folder and scans again only when it changed), and `onResume` lists them for `ensureModelSelected`. Before, the build and `onResume` handed their list to the next refresh (`installedNow`), which saved one folder listing per resume.

**Resume and pause.** `onResume`: list the installed models, run `ensureModelSelected`, attach the model rows' binder, set `WhisperAccessibilityService.onRunningChanged` to `refresh`, then the base refresh. `onPause`: detach the binder, clear `onRunningChanged`, remove the grace refresh.

### The model row (both screens)

`modelRowView(model, style, recommended = false)` builds one row and hands its parts to PR 4's `ModelRowBinder`, which keeps it up to date and handles taps ((review round 1) as built: `modelRowView(rows, model, recommended = false)`, the style read from the binder):
- A `settingsRow` titled with the model's name, and nothing else: the assistant's headings say which model it suggests (`suggestModels`).
- The subtitle (the binder sets it; a failure in the theme's error color).
- A progress bar under the text column: 4 dp tall, 8 dp above, hidden until a download runs.
- At the end, in a horizontal container centred vertically: the action icon button (download or cancel; filled tonal icon button style), in `LIST` style the delete icon button (plain icon button, tinted `colorOnSurfaceVariant`), and the radio. Icon buttons are at least 48 dp and keep the binder's content descriptions ("Download `<name>`", "Cancel download of `<name>`", "Delete `<name>`", "Delete the paused download of `<name>`").
- The radio takes no touches and is hidden from accessibility. While the binder shows it, the row reports itself as a radio button with its checked state (`markCheckable(row, RADIO, checked)`), so TalkBack reads "Parakeet 0.6B, radio button, checked, Installed · …" on one stop. While it is hidden, the row is a plain button.
- A delete of an installed model goes to `confirmDelete`; PR 4's binder discards a paused partial itself.

`confirmDelete(model)` (untagged dialog): "Delete `<name>`?", "Frees about `<sizeMb>` MB. You can download it again later.", "Delete" and "Cancel". **Delete** (`deleteModel`):
- The archive joins `deleting` (the binder's `deleting` input: the row ignores taps meanwhile); a second delete of the same model does nothing. (review round 1) `deleting` is process-wide (`MainActivity.Deletes`), so a screen recreated during a delete keeps the row's taps off too, and whichever main screen is resumed when the delete ends refreshes.
- `ModelDownloader.delete` runs on a worker thread (PR 4 makes it a rename, then a delete outside the lock). (review round 1) The same thread then checks whether the model is still installed and lists the installed models, so the main thread reads no disk.
- Back on the main thread: the archive leaves `deleting`. If the deleted model was the selected one (and, (review round 1), the delete thread found it no longer installed: a failed delete keeps the selection), `model_name` is set to `modelToSelect("", installed now, …)` or removed when there is none, **in one edit** (the service reacts once). This happens even if the screen was closed meanwhile: the service must not keep a deleted model selected. Then, only if the screen still exists: "Couldn't delete `<name>`" when it failed, and a refresh. (review round 2) As built, the toast and the refresh go to the main screen that is resumed when the delete ends (the one that started it, or the one a rotation made); with none resumed, neither happens, and the next resume refreshes.

**`ensureModelSelected`** (on resume, and through `modelToSelect` after a delete). `modelToSelect(selected, installed, downloading, catalogOrder)` (pure) returns the archive to select, or null to leave the selection as it is:
- the selected model is installed: null;
- the selected model is a catalog model that is downloading: null (it is installed soon, and PR 4 selects and loads it then);
- otherwise the first catalog model (in catalog order) that is installed, else the first installed folder (a pushed model), else null (nothing installed: nothing to pick). (tests prep) Only a catalog model in `downloading` keeps the selection: a pushed folder's name there doesn't, and another model's download doesn't keep a missing selection.

It only writes `model_name`; the service loads, reloads or frees as PR 6 describes (cloud mode keeps no model in memory).

### The microphone (both screens, §6.8)

Android 11+ answers a permission request with "denied" and no rationale in two cases it doesn't tell apart: the user dismissed the prompt (tapped outside or Back), or Android didn't show a prompt at all because the permission was denied twice before. Today the first case opened app info after a single dismissal.

The rule (`MicPermission.kt`, pure):
- **Before a request** the screen notes `shouldShowRequestPermissionRationale` (`rationaleBefore`). It is kept in saved state while the request is open (`mic_rationale_before`), since the screen can be recreated under the permission dialog.
- **The answer** (`micAnswer(granted, rationaleBefore, rationaleAfter)`):
  - granted: `GRANTED`;
  - not granted, rationale now true: `DENIED` (denied once; Android will ask again);
  - not granted, rationale true before and false now: `BLOCKED` (denied a second time; Android won't ask again);
  - not granted, rationale false before and after: `UNCLEAR` (dismissed, or blocked earlier).
- **What the screen remembers** (`MicMemory`, in its fields and its saved state; never in prefs). Granted resets it. (deep review) One of three values, `NONE`, `UNCLEAR` or `BLOCKED` (before: two booleans, `MicMemory(blocked, unclear)`, saved as `mic_blocked` and `mic_unclear`; blocked and unclear together meant blocked), saved as its name under `mic_memory`.
- **A tap on the row** (`micTap(granted, memory)`): granted: nothing (as today). Blocked: open app info at once, with the toast "Allow the microphone under Permissions". Otherwise: request, with `REQUEST_MIC_ROW` (4).
- **A result** (`micResult(answer, memory, fromTap)`):

| Answer | From a tap | From the launch request |
|---|---|---|
| `GRANTED` | memory reset | memory reset |
| `DENIED` | memory reset; no message (the user chose) | same |
| `BLOCKED` | `blocked`; toast "Microphone blocked. Tap again to allow it in app info." App info doesn't open now: the user just said no. | `blocked`; no message |
| `UNCLEAR`, first time | `unclear`; toast "Microphone not allowed. Tap again if no prompt appeared." | memory unchanged; no message |
| `UNCLEAR`, `unclear` already set | `blocked`; open app info with "Allow the microphone under Permissions" | memory unchanged; no message |

So one dismissal never opens app info, a permission blocked from before opens it on the second tap, and the request this screen makes on launch never opens it (lesson from 1.11: it would open app info on every start). On resume the row reads the permission again, so a permission given in app info shows "Allowed" at once.

(tests prep, deep review: the enum values) The memory values: `BLOCKED`, from a tap or the launch request, gives exactly `MicMemory.BLOCKED`; a second `UNCLEAR` from a tap gives `MicMemory.BLOCKED` too, with `openAppInfo` true and the message "Allow the microphone under Permissions"; `GRANTED` and `DENIED` give `MicMemory.NONE` whatever was remembered. A tap with `BLOCKED` remembered opens app info. An `UNCLEAR` answer from a tap never lowers a `BLOCKED` memory (not reached: that tap opens app info without asking). `micRowSubtitle` says "Allowed" when granted, even if `BLOCKED` is still remembered.

`MicPermissionAsker` (Android-facing, not unit-tested) holds the memory and `rationaleBefore`, saves and restores them, makes the request, and runs `micResult`; both screens own one and forward `onRequestPermissionsResult` to it, then refresh.

### The setup assistant, now: D1 (c)

**This section replaces the steps, the cleanup page and the last page of D1 (b) below** (after 2.3.0). The entry rules, key drafts, `saveCloud`, window security and TalkBack rules below still hold.

```
Welcome → Microphone → Speech to text → Pick a speech model | Speech service → How will you dictate?
  → Floating button and/or Keyboard voice typing → AI cleanup? ─ not now ──────────────────────→ All set
                                                              └ yes → Cleanup service → When → Style → Tone ┘
```

- **Every page is numbered**; there are no optional pages any more. `setupSteps(useLocal, paths, cleanup)` takes the cleanup pages from `cleanupSteps(wanted, paths, takesTone)`. An answer on a page can change the "of m" in place.
- **`CLEANUP`** asks yes or no. The page shows `CleanupPrompts.DISCLAIMER`: a third-party model can return incomplete, incorrect, or unexpected text. Before an answer it shows Yes only where cleanup is on already (`cleanupWanted`: a stored mode other than Never, or the default Hold with a service in place), so a restored install or a rerun doesn't lose its cleanup to a tap on Next. Not now stores Never. Yes stores nothing itself; the answer is saved state until a page behind it stores the mode.
- **`CLEANUP_SERVICE`** needs a ready service to go on; Next then stores the picked provider (`cleanupProviderOnNext`). While none is ready, "Set up later" stores Never and goes to the last page. Viewing the page writes nothing.
- **`CLEANUP_WHEN`** offers Always (recommended) and Hold. Always is checked unless Hold is in use (`proposedCleanupMode`). A tap only checks an option (held in saved state); Next stores what is checked, and Back writes nothing. It is left out with keyboard voice typing only, where both do the same; the service page then stores the mode.
- **`CLEANUP_STYLE`** lists the presets, then the user's own styles and saved prompts, with the example bar of the style screen above the buttons. **`CLEANUP_TONE`** is left out for a style that takes no tone. Both write at once, as in the settings.
- **`DONE`** is laid out like the main screen, from the same code in `StatusScreen`: the status card, the next steps, then rows that open the real settings screens. "Try it", a text field that nothing reads, shows only while the card says Ready.
- `resumeSetupStep` ends at `CLEANUP` while no cleanup mode is stored (`SetupReading.cleanupAnswered`, from `cleanupModeStored`, the rule the cleanup page uses too). A tile tap (`NEW_INTENT`) on a configured first run without that answer starts the assistant there; it doesn't mark setup done.
- "Set up later" shows while the provider the service page shows has no key or address in place.

### The setup assistant (D1 (b))

Each step is one page built with `setScreen` (title, the page, and a bottom bar with Back and Next). A page shows "Step n of m" under a progress bar that moves from the previous step's position (animated). The bar is hidden from accessibility, since the note says the same in words (TalkBack read it twice, 1.11). The optional pages show the note "Optional" and no bar.

```
1 Welcome → 2 Microphone → 3 Offline or online? → 4 Choose a model | Cloud provider
  → 5 Insert text into apps → 6 All set ─┬─ AI cleanup (optional) ─┐
                                         └─ Keep running (optional) ┴→ back to All set → Finish
```

**Navigation** (pure, `SetupFlow.kt`):
- (language step) `LANGUAGE` comes after `MICROPHONE` in every sequence: a `choiceRow` over `Prefs.LANGUAGES`. It shows the stored language, else on a first run the phone's (`proposedLanguage`); Next stores it, unless setup was done before.
- `setupSteps(useLocal)`: `WELCOME, MICROPHONE, LANGUAGE, MODE, LOCAL_MODEL, ACCESSIBILITY, DONE` in local mode, `CLOUD` in place of `LOCAL_MODEL` in cloud mode. So m is 6.
- The optional pages `CLEANUP` and `BACKGROUND` are reached only from rows on `DONE`. Their Next ("Done") and Back both lead to `DONE`.
- `resolveSetupStep(step, useLocal)`: `LOCAL_MODEL` ↔ `CLOUD` follow the mode; any other step is itself. Used when a step is shown, restored, or resumed (the mode may have changed on the main screen meanwhile; 1.4.5: the assistant showed "step 0" and Back closed it).
- `nextSetupStep`, `previousSetupStep`: within the sequence; null past either end; from an optional page both give `DONE`. `setupStepNumber` is 1-based, null for an optional page.
- **Back** (system Back and the bar's Back button): the previous step; on `WELCOME` the assistant closes without `setup_done`, so the next fresh launch starts it again. The bar has no Back button on `WELCOME`.
- **Next** runs the page's check (below); if it passes, the next step, or on `DONE` ("Finish") `setup_done` is set and the assistant closes.
- **Rebuilds.** A choice on a page that changes which fields it shows (a provider, a cleanup mode) rebuilds the same step at the same scroll position (`keepPosition`, 1.4.4: picking an option scrolled to the top). A new page shows its checked options without the check animation (`jumpDrawablesToCurrentState`, 1.4.3: the choice looked unchecked for a moment).
- **TalkBack** announces each new page by its title (the page's accessibility pane title), and starts at the top.

**Window security.** `FLAG_SECURE` is set while `CLOUD` or `CLEANUP` is shown (key fields; `securesWindow(step)`) and cleared on every other page.

**Saved state.** `step` (the step's name; an unknown name gives `WELCOME`, then `resolveSetupStep`), `address` (the custom server address field's text, only while that field is on screen; it comes back only on the step that was on screen), and the microphone memory. (deep review) Also the cleanup page's choices that Done hasn't accepted yet (`picked_cleanup_mode`, `picked_cleanup_provider` as the provider's pref value; only while set), so a recreated cleanup page shows them again. **Never a typed key.** The "I agree" box needs no saved state any more: it writes the consent at once (below).

**Lifecycle.** `onResume`: attach the model rows' binder, set `onRunningChanged` to `refresh`, show `resolveSetupStep(step)` if the mode changed it, then refresh. `onPause`: detach, clear. Download progress updates the one row that changed (PR 4's binder); today the whole page refreshed for every percent (§6.7).

#### The pages

Body text is `BodyLarge` in `colorOnSurface`, padding 32/8 dp, line spacing 1.15; option rows are `settingsRow`s with a radio that takes no touches and is hidden from accessibility, reported on the row with `markCheckable(row, RADIO, checked)` on every refresh (**§6.9**). A tap on an option runs its action and refreshes. (deep review) The action refreshes: a provider or cleanup mode pick rebuilds the page, which refreshes, so the option no longer refreshes a second time; the mode pick on `MODE` refreshes itself.

1. **`WELCOME`** "Welcome", Next "Start setup". The app icon (`ic_launcher_foreground`) large in a 120 dp navy circle, hidden from accessibility; the fixed navy is the icon's artwork, which a comment says (§6.7). Text:
   > Budgie lets you dictate into almost any app, without changing your keyboard.
   >
   > • A small button appears while you type in a text field.
   > • Tap it, speak, and tap again: your words appear in the field.
   >
   > This assistant sets up the microphone, where your speech is turned into text, and the permission to insert text. AI cleanup and the settings that keep Budgie running come at the end, if you want them. It takes about two minutes.

   Row "Skip setup", "Set everything up yourself in the settings" (tune icon): sets `setup_done` and closes.
2. **`MICROPHONE`** "Microphone". "Budgie records only while you dictate: from your tap until your second tap." Row "Allow microphone" (mic icon), subtitle `micRowSubtitle`, tap through the asker. Next always passes.
3. **`MODE`** "Offline or online?". "Where should your speech be turned into text?" Options:
   - "Offline, on this phone": "Private and free. Needs a one-time download of `<downloadSizeRangeMb()>` MB. " and the suggested model's accuracy (`Accuracy.offline`).
   - "Online, with a cloud provider": "Highest accuracy for many languages and no download. Needs an API key (OpenAI, OpenRouter, Gemini or your own server) and costs a little per minute."

   A pick writes `use_local` only if it changes. Note: "You can change this any time in the settings."
4. **`LOCAL_MODEL`** "Choose a model". "Tap a model to download and use it. The download continues if you go on." (language step) "Suggested model" and "Another option" come from `suggestModels` (dictation language, phone language, memory); the other models are under "See all models". One `modelRowView` per catalog model (PR 4's state hides legacy models in this style; a picked model that is still downloading shows as checked, and the current model stays in use until it is installed). Each row says the accuracy, the languages, the fit and the size. **Next** passes when any catalog model is installed or running; otherwise the toast "Download a model first, or go back and choose online". A restored install shows its old model as checked; a tap downloads it.
5. **`CLOUD`** "Cloud provider" (secure). "Pick the provider that turns your speech into text and paste its API key. Your key stays on this phone." Provider options and key fields for `TRANSCRIPTION` (see "Provider options and key fields"). Note:
   > OpenAI: platform.openai.com → API keys. OpenRouter: openrouter.ai → Keys (many models, one key). Gemini: aistudio.google.com (the same key as for cleanup). Custom: any OpenAI-compatible server, e.g. Groq or a Whisper server on your computer.
   >
   > Claude (Anthropic) is for AI cleanup and translation only. Pick it for AI cleanup on the last page of this assistant, or later under AI cleanup.

   **Next** passes only when `saveCloud(TRANSCRIPTION)` returns `SAVED` (PR 2's messages explain the rest).
6. **`ACCESSIBILITY`** "Insert text into apps". The disclosure text (`AccessibilityDisclosure.TEXT`, PR 6's), then:
   - **"I agree"** checkbox (24 dp start margin, 8 dp below), checked when consent is stored. Checking gives consent (`giveConsent`), unchecking revokes it (`revokeConsent`, **§6.7**). Both are affirmative actions on the page that shows the disclosure, which is what Google Play requires before the settings open.
   - **"Turn on Budgie"**, first (issue 75: App info offers "Allow restricted settings" only after Android has refused once, so it can't be step 1). Subtitle `assistantServiceSubtitle(shown)` (**§6.5**: today only `instance != null` was checked): `ON` "On"; `STARTING` "Starting…"; `NOT_RUNNING` "On, but not running. Turn it off and on again in the accessibility settings."; `OFF` "Opens the accessibility settings: find \"Budgie\" under installed apps and turn it on". Tap: without consent, the toast "Please read and agree first"; with it, open the accessibility settings.
   - **Restricted settings** (**§6.2**), below it: only on Android 13+, in a `foss` build and while the service isn't running (`showsRestrictedSettings(sdk, shown, play)`: `OFF` or `NOT_RUNNING`): row "Did Android refuse?", "Open App info, tap ⋮ in the top right, choose \"Allow restricted settings\", then turn on Budgie again" (opens app info), and the note "Android may refuse the first time (\"Restricted setting\" or \"App was denied access\") if you installed the APK yourself. Only after that does the ⋮ menu offer \"Allow restricted settings\"." Restricted settings don't exist before Android 13.

   Next always passes (the main screen's status says what is left).
7. **`DONE`** "All set", or "Almost done" when something is still to do (`doneTitle(toDo)`); Next "Finish". (deep review) Every refresh sets the title in place (`retitle`, on the collapsing title bar `setScreen` built), so a change of the to-do list no longer rebuilds the whole page, which lost TalkBack's focus. The app icon as on `WELCOME`. Text (`donePageText(mode, cleanupReady, toDo)`, **§6.3**), paragraphs separated by a blank line:
   1. "Open any app and tap into a text field. The Budgie button appears next to the keyboard. Tap it, speak, and tap again to stop."
   2. `Prefs.cleanupHint(mode)`; for Hold or Always with the cleanup target not configured, followed by " AI cleanup isn't set up yet, so dictations are inserted as recognized until you set it up below."
   3. "Orange button: something went wrong. Tap it to retry, or tap the ✕ next to it to discard."
   4. Nothing to do: "You can run this assistant again from the settings." Otherwise "Still to do:" and one line per item, "• " + the title of each of `nextSteps(...)` (the main screen's list, so both say the same). (tests prep) The paragraphs are joined with "\n\n"; the to-do paragraph is "Still to do:" followed by "\n• " and each title. Never gets the "isn't set up yet" sentence in no case.

   Then a header "Optional" and two rows:
   - "AI cleanup" (sparkle icon), subtitle `cleanupSummary(mode, providerLabel, configured)`: Never: "Never"; otherwise the mode's label from `CLEANUP_CHOICES` (an unknown stored mode reads as Hold's) followed by " · `<provider label>`" when the cleanup target is configured, or " · not set up yet". Opens `CLEANUP`. (tests prep) The separator is " · " (U+00B7 between spaces), as in the main screen's rows; with Never the provider is ignored.
   - "Keep running" (battery icon), subtitle `keepRunningSummary(vendorLabel, makerHasOwnSettings)`: "Recommended for `<vendor label>`" when the maker has settings of its own (PR 8's maker isn't `Maker.OTHER`; tests prep), else "Battery settings for this phone". Opens `BACKGROUND`.
8. **`CLEANUP`** (optional) "AI cleanup" (secure), Next "Done". Text: "A language model can clean up your dictation: punctuation, capitalization, grammar and misheard words. It keeps your language. This sends the text (not the audio) to a cloud provider." Mode options from `CLEANUP_CHOICES`, each with `cleanupHint(mode)` as subtitle, Hold's title followed by " (recommended)". A mode pick captures the fields into the drafts, writes `cleanup_mode`, and rebuilds the page. (deep review) The pick is held on the page and written only by Done (see "The cleanup page"). Unless the mode shown is Never: header "Cleanup provider", provider options and key fields for `POST_PROCESSING`. See "The cleanup page".
9. **`BACKGROUND`** (optional) "Keep running", Next "Done". `KeepRunning.INTRO` as body text, then `addKeepRunningSteps()` (PR 8's; tests prep: the names PR 8 gave them).

#### Provider options and key fields

- **Provider options:** one option per `task.providers`, by label, checked for the provider the page shows (`CLOUD`: the stored transcription provider; `CLEANUP`: the proposal, below). A pick captures the fields into the drafts, writes `task.providerPref` inside `forgettingStaleThinkingLevel(task)`, and rebuilds the page. (deep review) On `CLEANUP` the pick is held on the page instead, shown checked, and written only by Done. No provider (an unknown stored value): none checked.
- **Address field** (custom provider only): `textField("Server address", placeholder = "https://api.groq.com/openai/v1")`, URI keyboard, one line. Its text: the saved-state address after a recreate, else the custom draft, else the stored `custom_base_url`.
- **Key field:** a password field (masked, default typeface instead of monospace), no personalized learning, not offered to autofill, one line, **never prefilled from prefs**. Its label (PR 2's): "Key saved: paste a new one to replace it" when a key is stored; "Pick a provider" with no provider; "API key (optional)" for Custom; else "`<label>` API key". Its text: the draft for this provider, caret at the end.
- Both fields: full width with 16 dp side margins and 12 dp above.
- **`KeyDrafts`** keeps typed keys and the typed address **in memory only, per provider**, for as long as the assistant lives ((review round 1) when a page is left or rebuilt, `KeyDrafts.leavePage(provider, key, address, stored)` decides: if a save stored the fields since the page was built, their drafts are cleared, else captured. Before, the stored key was captured again on Next, so after Back it was joined to the next paste, and as a "typed" key it skipped the custom key question for a new address. When the page stays after a save that stored something (`INCOMPLETE`), it is rebuilt in place, so the key field is empty under "Key saved…"):
  - captured when the page is left or rebuilt (a step change, Back, a provider or mode pick): the key field's text for the provider the page showed, and the address field's text for Custom; a field that isn't on the page leaves its draft as it is (so switching cleanup to Never and back keeps a typed key);
  - a provider pick doesn't move a typed key to the new provider: each provider shows its own draft, and switching back shows the earlier one;
  - **new (§6.7):** Back from a key step keeps the draft, so going forward again shows it;
  - cleared for a provider once `saveCloud` stored what was typed (`SAVED` or `INCOMPLETE`); kept on `REFUSED`, so it can be corrected;
  - never written to saved state or prefs; a recreated assistant starts with none (the key field is empty again, as today).
  - (tests prep) capturing an empty field replaces the draft (the user erased the text); with no provider (an unknown stored value) no key is kept and `key(null)` is ""; `clear(CUSTOM)` also clears the address draft, clearing another provider leaves it; `address()` is null while there is no address draft, and `clear(null)` does nothing.

  Keys are per provider in prefs (`custom_api_key` serves both tasks), so the drafts are per provider, not per task.
- **`saveCloud(task, quiet)`** ((deep review) as built: `saveCloud(provider, quiet)`, the provider the page shows; it writes no provider pref, and checks "configured" for that provider whatever the pref says, so the cleanup page can save a key before its provider pick is written): PR 2's, unchanged in behaviour: no provider → `INCOMPLETE` ("Pick a provider" unless quiet); an address refused by `customAddressError` → `REFUSED` with its message even when quiet; the custom key question when no new key was typed and `customKeyNeedsConfirmation` holds → `REFUSED` until answered, then Next runs again; otherwise store the typed key and the address in one edit, then `requestLocalNetworkFor(address)` outside it; `SAVED` when the target is configured, else `INCOMPLETE` with "Enter the server address" or "Paste your `<label>` API key" unless quiet.
  (review round 2) The question is asked once at a time (a second Next while it is open asks nothing more), and its answer runs Next again only if the assistant is still on the page that asked.

#### The cleanup page (§6.1)

**Viewing the page writes nothing.** Today, in cloud mode with `post_processing_provider` unset, building the page copied the transcription provider into it, so a rerun of the assistant that merely showed the page moved cleanup and translation to that provider.

- **The proposal** (`proposedCleanupProvider(stored, prefSet, useLocal, transcription)`): with the cleanup provider pref set, the stored provider (null for an unknown value). Unset, in cloud mode, with a transcription provider that offers cleanup: that provider (online users most likely want one key for both). Otherwise OpenAI, the default. (tests prep) Every transcription provider offers cleanup today, Custom included, so each is proposed as itself; "the default" is `CloudTask.POST_PROCESSING.defaultProvider`. `writesProposal` is false whenever the pref is set, whatever the stored provider, and for a null proposal.
- The page shows the proposal as checked, and labels the key field and the address field for it as if it were stored (its saved key, its address).
- **Done** with a mode other than Never, while the pref is still unset and the proposal isn't the default: write the proposal inside `forgettingStaleThinkingLevel(POST_PROCESSING)`, then `saveCloud`. An explicit provider pick on the page is written at once, as on every page.
- (deep review, owner's decision: save only on Done; replaces the bullet above) The page's choices, the mode and an explicit provider pick, are held on the page (and in saved state) and written by Done only. Done runs `saveCloud` first, for the provider shown (the pick, else the proposal), unless the mode shown is Never. Only when `cleanupNext` then goes on (`PROCEED` or `PROCEED_WITH_NOTE`) does it write, in one edit inside `forgettingStaleThinkingLevel(POST_PROCESSING)`, the picked mode (if one was picked) and the provider `cleanupProviderOnDone(mode, picked, prefSet, proposal)` names: the pick; else the proposal when `writesProposal` holds; never with Never. On `STAY` nothing about the mode or the provider is written (`saveCloud` may have stored a typed key, which is per provider). Back, or leaving the page any other way, drops the choices: the stored mode and provider stay as they were. Before, a mode pick was written at once, so Always without a key slipped through on Back (Back always leads to `DONE`), and a refused save followed by Back left a changed provider. The key drafts' rules are unchanged.
- **`cleanupNext(mode, saved)`** (pure):
  - Never: proceed (nothing saved; the provider and key fields aren't shown).
  - Always: proceed only on `SAVED`; otherwise stay (`saveCloud` said why).
  - Hold (and an unknown mode): `SAVED` proceed; `REFUSED` stay (what was typed wasn't saved); `INCOMPLETE` proceed with the toast "No `<missing>` yet: held dictations are not cleaned up until you add it under API keys" (`saveCloud` runs quiet here: a hold without a key just inserts the raw text).
  - (tests prep) "Unknown" covers any other string, "" included. With Never, `cleanupNext` proceeds whatever `saved` holds.

### Downloads that end (review round 1)

PR 4's binder refreshes the whole screen only when a download is done. Both screens also refresh when one fails or is cancelled (the row's cancel button ends with `Cancelled`), so "Wait for the model download" under Next steps and in the last page's to-do list goes away then too. `StatusScreen` listens to `ModelDownloader` for this while resumed.

### Visual details as built (review round 1)

- The status card: 16 dp padding and side margins, 8 dp above and below, corner radius 24 dp; a 48 dp badge (`ic_budgie` in a rounded square of the tone's strong color, the glyph in its "on" color); title in TitleMedium, line in BodyMedium, both in the container's "on" color. Container colors by tone: primary container (Ready), error container (Setup needed, Not running), secondary container (Starting).
- Icons: next steps use mic, accessibility, battery, download, cloud and sparkle; Vocabulary spellcheck, Translation translate, Cleanup prompt edit note, About info, Setup assistant rocket, API keys key, Button & insertion touch, Advanced tune; the assistant's Skip setup tune, restricted settings lock. Model rows: download/cancel (filled tonal icon button) and delete (plain icon button).
- The Translation row's subtitle is hidden while `Translation.mainSubtitle` returns "".
- The assistant's bottom bar: `colorSurfaceContainer` background, 16 dp sides, 8 dp above, 12 dp below; Back is a borderless text button, Next a filled button at the end.
- Rows that open or do something (next steps, Microphone, Accessibility service, the `navRow`s and About on the main screen; Skip setup, Allow microphone, the restricted-settings and Turn on rows, and the last page's two rows in the assistant) read to TalkBack as buttons (`reportAsButton`).

### Threads

Everything here runs on the main thread and is cheap (prefs, one `Settings.Secure` read, the cached model scan), except `pruneThenRefresh` (a background thread, on each creation) and `deleteModel` (a worker thread). No accessibility or network call is made from these screens.

## Decisions (made by the owner on 2026-12-21)

D1 (b) and D2 (b) were chosen. The options not chosen stay below for the record.

### D1. The setup assistant's order

**(a) Today's order, with the fixes (not chosen).** Eight steps:

```
1 Welcome → 2 Microphone → 3 Offline or online? → 4 Choose a model | Cloud provider
  → 5 AI cleanup → 6 Insert text into apps → 7 Keep running → 8 All set
```

**(b) Essentials first, extras at the end (chosen).** Six steps, the two extras offered as optional pages from the last one (the sketch in "The setup assistant").

**(c) Like (b), but "Keep running" stays a step (not chosen)** (after "Insert text into apps") on phones whose maker has settings of its own (Xiaomi, Samsung, Huawei, Honor, OPPO, vivo, ASUS, Meizu, Transsion); elsewhere it is offered at the end. Seven steps there, six elsewhere.

| | (a) today | (b) short | (c) short, keep-running kept on some phones |
|---|---|---|---|
| **First-run success** | A working setup needs all 8 pages. Hold is the default mode, so an offline user meets provider and key fields for a cleanup they may not want, before the permission that matters most. | Working after 5 pages. Offline users never see a key field unless they open AI cleanup. | As (b), plus one page on the phones that need it most. |
| **Keep running** | Shown to everyone in the sequence (often skipped anyway). | Optional. Mitigated: the last page marks it "Recommended for `<maker>`", and when Android stops the service the main screen shows "Turn Budgie off and on again" and "Keep Budgie running" as next steps. | In the sequence where it matters. |
| **AI cleanup** | In the sequence. In Always mode, Next is refused until a key is pasted. | Optional. The last page says whether it is set up; in Always mode without a key, the main screen's next steps say so. | As (b). |
| **TalkBack** | 8 pages to swipe through. | 6 pages; optional pages say "Optional" and are announced by title. | As (b). |
| **Restored installs** | Choices restored; every key asked again in sequence; Always mode blocks on the cleanup key. | Choices restored; the cleanup key is asked only if the user opens AI cleanup, else the main screen lists it. | As (b). |
| **Returning user (rerun)** | 8 pages. | 6 pages; the extras are one tap each. | As (b). |
| **Code and tests** | Simplest navigation. | Two optional pages with a fixed return to `DONE`. | (b) plus one input (`makerHasOwnSettings`) in the step function. |

Chosen: **(b)**. The deltas the options not chosen would have had, for the record:
- **(a):** `setupSteps(useLocal)` is `WELCOME, MICROPHONE, MODE, LOCAL_MODEL|CLOUD, CLEANUP, ACCESSIBILITY, BACKGROUND, DONE` (8). `CLEANUP` and `BACKGROUND` are ordinary steps with "Step n of 8", Next "Next", and Back to the previous step. `DONE` has no "Optional" rows. The welcome text names cleanup and keep-running as steps. `resumeSetupStep` still skips them (they have no "done" state). Every fix applies unchanged.
- **(c):** `setupSteps(useLocal, makerHasOwnSettings)`: with the flag, `BACKGROUND` sits between `ACCESSIBILITY` and `DONE` as an ordinary step; `DONE` then shows only the "AI cleanup" row. Without it, as (b).

### D2. The main screen's layout

**(a) Today's layout, with the fixes (not chosen).**

```
[status card]
Setup:          Microphone · Accessibility service · Keep running
Transcription:  …
AI cleanup:     …
More settings:  …
```

**(b) Status and next steps first (chosen).** The layout in "The main screen": the card, then "Next steps" only while something is missing, then Transcription and AI cleanup; Microphone, Accessibility service and Keep running move to "Phone settings" before "More settings".

**(c) A dashboard (not chosen).** The card and next steps, then four rows that open their own screens (Transcription, AI cleanup and translation, Button & insertion, Advanced). The main screen is short, but every common change is one tap deeper, and two new screens move code that is fine where it is.

| | (a) | (b) | (c) |
|---|---|---|---|
| **First run** | The card names what's missing; the user finds the matching row. | Each missing thing is a row that fixes it, in order. | As (b). |
| **Returning user** | Three status rows ("Allowed", "On", …) before the settings they came for. | "Ready", then their settings. | "Ready", then one more tap to any setting. |
| **On but not running** | A long subtitle on the accessibility row. | Two next steps: turn it off and on, and keep it running. | As (b). |
| **TalkBack** | Status, then section by section. | The card (a live region), a "Next steps" heading with one button per item, then the sections. | Shortest page; deeper navigation. |
| **Restored installs** | After the assistant: as a first run. | After the assistant: what is left (a key, a download still running) is listed. | As (b). |
| **Code** | Least change. | One pure function (`nextSteps`), one hidden section, rows moved. | Two new screens. |

Chosen: **(b)**. For the record, the delta of **(a)**, not chosen: no "Next steps" section (`nextSteps` is still used for the assistant's last page); the "Setup" section with Microphone, Accessibility service and Keep running stays at the top, under the card; "Phone settings" doesn't exist. Everything else (card, subtitles, `ServiceShown`, the microphone rule) is the same.

## What changes (by review §)

- **§6.1** Viewing the cleanup page writes nothing; the proposed provider is written on Done, only while the pref is unset. (deep review) The page's mode and provider picks are written only by a Done that goes on; Back keeps the stored ones.
- **§6.2** The restricted-settings row only on Android 13+, and only while the service isn't running.
- **§6.3** The last page follows the cleanup mode (`cleanupHint`), and says when cleanup isn't set up.
- **§6.4** A tile tap during the first run restarts the assistant where the work stopped (`NEW_INTENT` → `resumeSetupStep`).
- **§6.5** The assistant's accessibility step uses the service state (on, starting, on but not running, off).
- **§6.6** A refused download no longer leaves a model picked: PR 4's fix, shown through the shared row.
- **§6.7** "I agree" revokes consent when unchecked; Back keeps a typed key (in memory); download progress updates one row; the fixed navy circle is commented as icon artwork. (`AccessibilityDisclosure.open`'s default and `requestLocalNetworkFor` in the edit block were fixed by PRs 6 and 2.)
- **§6.8** One dismissed microphone prompt no longer opens app info; a blocked permission opens it on the second tap.
- **§6.9** Option rows and model rows read as radio buttons with their state, on one stop.
- **§7.6** The update notice during an unfinished first run opens the assistant's accessibility step, not the disclosure on top of the assistant.
- **New:** the main screen leads with next steps (D2 (b)); the assistant is shorter (D1 (b)); "Starting" instead of a flash of "on but not running" after the accessibility settings.
- **Test gaps closed:** the first-run "configured" check and the entry rules, the `ensureModelSelected` pick rule, the cleanup-provider proposal, the cleanup page's Next rule, the step sequence.

## Lessons kept (decisions made since the fork, with their reasons)

- **The assistant starts only on a fresh launch** (and, new, on a new intent while the first run is unfinished), never on a recreate: a rotation during the first start opened a second assistant and asked for the microphone twice (1.7.0).
- **The first run asks for the microphone in the assistant**, not on the main screen as well (1.7.0).
- **Installs that are already configured are marked done** instead of being walked through the assistant (installs from before it existed). Switched on counts as on, since the service may connect a moment later.
- **`setup_done` is written only by Finish, Skip and that check.** Back on the welcome page closes the assistant without it.
- **A restored install runs the assistant and the disclosure again:** `setup_done` and the consent are never backed up, and the restored choices are preselected (1.12.1).
- **The disclosure comes before the accessibility settings**, on every path: the assistant's "I agree", and `AccessibilityDisclosure.open` everywhere else (Google Play's prominent-disclosure rule).
- **A typed key is never saved in state**, and the key field is never prefilled from prefs. The custom key question has no dialog tag (PR 2).
- **`FLAG_SECURE`** on the pages with key fields.
- **`MIC_ROW_REQUEST`:** only a tap's denial leads to app info, never the request on launch (1.11).
- **`ensureModelSelected`** runs on resume and after a delete, not on every refresh; a model still downloading keeps the selection.
- **The selection is put right after a delete even if the screen closed meanwhile:** the service must not keep a deleted model selected.
- **Deleting runs off the main thread**, and the row ignores taps meanwhile (1.11).
- **`pruneInstalled` off the main thread** (1.11). It now runs on each creation, a rotation included, through `pruneThenRefresh` (decided 2026-12-22; see "The entry").
- **The installed models are listed once per resume** (1.11).
- **The update notice and the tile**: the notice's extra is handled only on a fresh launch or a new intent, never from recents or after a recreate (1.11).
- **Translation uses the cleanup provider, model and prompt**, so those rows stay with cleanup on Never while languages are picked (1.11).
- **In Hold mode a missing cleanup key isn't missing setup**, and the cleanup page lets the user go on with a note (PR 2, 1.11).
- **A cleanup mode change keeps a typed key; a provider change doesn't move it** (#42).
- **A step that doesn't fit the mode resolves to the matching one** (1.4.5).
- **Picking an option keeps the scroll position; a new page shows its choices without the check animation** (1.4.3, 1.4.4).
- **The progress bar is hidden from TalkBack**, since "Step n of m" says the same (1.11).
- **`forgettingStaleThinkingLevel`** wraps every write of the cleanup provider, in the assistant too (1.11).
- **The service hand-off** (`onRunningChanged`, set on resume and cleared on pause), so the screens update when the service connects.
- **Theme colors only**, except the icon artwork's navy.

## Performance

None beyond good code: progress updates one row (PR 4's binder), the models are listed once per resume, and nothing runs per frame.

## Interface for the tests

These have no Android types, so JVM tests cover them. Names are a proposal; the implementation agent may refine them, but the tests must keep passing. All are in `io.github.oorgalorg.budgie`, `internal` unless a screen in another file needs more.

**`SetupFlow.kt`** (D1 (b), as chosen)
```kotlin
enum class SetupStep { WELCOME, MICROPHONE, MODE, LOCAL_MODEL, CLOUD, ACCESSIBILITY, DONE, CLEANUP, BACKGROUND }
fun parseSetupStep(name: String?): SetupStep                 // unknown, empty or null → WELCOME
fun setupSteps(useLocal: Boolean): List<SetupStep>           // the numbered sequence
fun isOptionalStep(step: SetupStep): Boolean                 // CLEANUP, BACKGROUND
fun resolveSetupStep(step: SetupStep, useLocal: Boolean): SetupStep
fun nextSetupStep(step: SetupStep, useLocal: Boolean): SetupStep?
fun previousSetupStep(step: SetupStep, useLocal: Boolean): SetupStep?
fun setupStepNumber(step: SetupStep, useLocal: Boolean): Int?   // 1-based; null for optional pages
fun securesWindow(step: SetupStep): Boolean                  // CLOUD, CLEANUP

data class SetupFacts(
    val micGranted: Boolean, val service: AccessibilityState, val useLocal: Boolean,
    val hasLocalModel: Boolean, val modelDownloading: Boolean, val transcriptionConfigured: Boolean,
)
fun isConfigured(facts: SetupFacts): Boolean
fun resumeSetupStep(facts: SetupFacts): SetupStep
// (deep review) As built, one reading replaces SetupFacts and nextSteps' ten parameters:
data class SetupReading(
    val micGranted: Boolean, val micBlocked: Boolean, val shown: ServiceShown, val useLocal: Boolean,
    val hasLocalModel: Boolean, val modelDownloading: Boolean, val transcription: CloudTarget,
    val cleanupMode: String, val cleanup: CloudTarget, val vendorLabel: String,
) { val cleanupAlways: Boolean }
fun isConfigured(now: SetupReading): Boolean                 // shown not OFF, and the mode's transcription
fun resumeSetupStep(now: SetupReading): SetupStep            // the accessibility step while shown isn't ON

enum class EntryKind { FRESH, FROM_HISTORY, RECREATED, NEW_INTENT }
sealed interface EntryAction {
    data object MarkSetupDone : EntryAction        // (tests prep) data objects, so a failed assertion prints the name
    data class StartAssistant(val step: SetupStep) : EntryAction
    data object OpenDisclosure : EntryAction
    data object AskMicrophone : EntryAction
}
fun entryActions(kind: EntryKind, setupDone: Boolean, facts: SetupFacts, disclosureAsked: Boolean): List<EntryAction>
// (deep review) as built: entryActions(kind, setupDone, now: SetupReading, disclosureAsked)

class KeyDrafts {
    fun capture(provider: CloudProvider?, key: String?, address: String?)   // null field: leave that draft
    fun key(provider: CloudProvider?): String                               // "" when none
    fun address(): String?                                                  // the custom address draft
    fun clear(provider: CloudProvider?)                                     // after a save stored it
}

fun proposedCleanupProvider(stored: CloudProvider?, prefSet: Boolean, useLocal: Boolean, transcription: CloudProvider?): CloudProvider?
fun writesProposal(prefSet: Boolean, mode: String, proposal: CloudProvider?): Boolean   // unset, not Never, not the default
// (deep review) what Done writes: the pick, else the proposal when writesProposal holds; null with Never
fun cleanupProviderOnDone(mode: String, picked: CloudProvider?, prefSet: Boolean, proposal: CloudProvider?): CloudProvider?
enum class CloudSave { SAVED, INCOMPLETE, REFUSED }                         // moved from the activity, same meaning
enum class CleanupNext { PROCEED, STAY, PROCEED_WITH_NOTE }
fun cleanupNext(mode: String, saved: CloudSave?): CleanupNext

fun doneTitle(toDo: List<String>): String
fun donePageText(mode: String, cleanupReady: Boolean, toDo: List<String>): String
fun cleanupSummary(mode: String, providerLabel: String?, configured: Boolean): String
fun keepRunningSummary(vendorLabel: String, makerHasOwnSettings: Boolean): String
fun showsRestrictedSettings(sdkInt: Int, shown: ServiceShown): Boolean
fun assistantServiceSubtitle(shown: ServiceShown): String

// kept from today, verbatim
fun suggestModels(spoken: String, phone: String, memory: PhoneMemory): ModelSuggestion
fun downloadSizeRangeMb(): String
```
`SetupWizardActivity.EXTRA_STEP = "setup_step"` (the intent extra with a step's name). (tests prep) The stub declares it in `companion object Extras`. Every type and function above, and those of the two files below, is `internal` in the stubs, `SetupStep` and `ServiceShown` included: only `internal` code uses them.

**`MainStatus.kt`**
```kotlin
enum class ServiceShown { OFF, STARTING, NOT_RUNNING, ON }
const val SERVICE_START_GRACE_MS = 2_000L
fun shownService(state: AccessibilityState, msSinceResume: Long): ServiceShown
// (deep review) false only for NOT_RUNNING before the pause, ENABLED_NOT_RUNNING now and the settings not opened
fun graceOnResume(shownBeforePause: ServiceShown?, stateNow: AccessibilityState, settingsOpened: Boolean): Boolean

enum class StatusTone { READY, NEUTRAL, ATTENTION }
data class StatusCard(val title: String, val line: String, val tone: StatusTone)
fun statusCard(missing: List<String>, shown: ServiceShown): StatusCard
fun statusCard(now: SetupReading): StatusCard                // (deep review) missingSetup of the reading, then the above

enum class NextStepKind { MICROPHONE, TURN_ON, RESTART, KEEP_RUNNING, MODEL, TRANSCRIPTION, CLEANUP }
enum class NextStepTarget { MIC_ROW, DISCLOSURE, BACKGROUND_SCREEN, MODEL_LIST, TRANSCRIPTION_PROVIDER, CLEANUP_PROVIDER, API_KEYS }
data class NextStep(val kind: NextStepKind, val title: String, val subtitle: String, val target: NextStepTarget)
fun nextSteps(
    micGranted: Boolean, micBlocked: Boolean, shown: ServiceShown, useLocal: Boolean,
    hasLocalModel: Boolean, modelDownloading: Boolean, transcription: CloudTarget,
    cleanupAlways: Boolean, cleanup: CloudTarget, vendorLabel: String,
): List<NextStep>
// (deep review) as built: nextSteps(now: SetupReading)

fun micRowSubtitle(granted: Boolean, blocked: Boolean): String
fun serviceRowSubtitle(shown: ServiceShown): String
fun modelToSelect(selected: String, installed: List<String>, downloading: Set<String>, catalogOrder: List<String>): String?
```

**`MicPermission.kt`**
```kotlin
enum class MicAnswer { GRANTED, DENIED, BLOCKED, UNCLEAR }
fun micAnswer(granted: Boolean, rationaleBefore: Boolean, rationaleAfter: Boolean): MicAnswer
data class MicMemory(val blocked: Boolean = false, val unclear: Boolean = false)
// (deep review) as built: enum class MicMemory { NONE, UNCLEAR, BLOCKED }
enum class MicTap { NOTHING, REQUEST, OPEN_APP_INFO }
fun micTap(granted: Boolean, memory: MicMemory): MicTap
data class MicOutcome(val memory: MicMemory, val openAppInfo: Boolean, val message: String?)
fun micResult(answer: MicAnswer, memory: MicMemory, fromTap: Boolean): MicOutcome
```
`MicPermissionAsker` (Android-facing) is not unit-tested.

## Tests (JVM)

- **`SetupFlowTest`** (replaces `SetupWizardStepTest`):
  - `parseSetupStep`: null, empty, an unknown name ("REMOVED_STEP") give `WELCOME`; every step's name gives the step.
  - `setupSteps`: the exact sequence in local and in cloud mode; optional pages are in neither.
  - `resolveSetupStep`: `LOCAL_MODEL` ↔ `CLOUD` by mode; every other step unchanged.
  - Navigation: next and previous across the whole sequence in both modes, including from a step of the other mode (`LOCAL_MODEL` in cloud mode goes to `ACCESSIBILITY` and back to `MODE`); null before `WELCOME` and after `DONE`; both directions from `CLEANUP` and `BACKGROUND` give `DONE`; step numbers 1..6, null for optional pages.
  - `securesWindow`: true exactly for `CLOUD` and `CLEANUP`.
  - `isConfigured`: each condition false by itself; `ENABLED_NOT_RUNNING` counts as switched on; local mode ignores the cloud target and cloud mode ignores the models.
  - `resumeSetupStep`: each rule by itself, and the order (no microphone wins over everything; a downloading model doesn't stop at `LOCAL_MODEL`; `ENABLED_NOT_RUNNING` stops at `ACCESSIBILITY`; all done gives `DONE`).
  - `entryActions`, one case per rule: `RECREATED` gives nothing in every state; not done and configured gives `MarkSetupDone` and then the setup-done actions (microphone on `FRESH`); not done, not configured: `FRESH` and `FROM_HISTORY` start at `WELCOME`, `NEW_INTENT` at the resume step (§6.4), the notice's extra at `ACCESSIBILITY` (§7.6) but not `FROM_HISTORY`; no `AskMicrophone` while the assistant starts; setup done: the extra gives `OpenDisclosure` without `AskMicrophone`, `FRESH` without the permission gives `AskMicrophone`, `NEW_INTENT` gives nothing, the extra on `FROM_HISTORY` is ignored.
  - `KeyDrafts`: a key captured for OpenAI is not shown for OpenRouter, and is shown again for OpenAI; a null field leaves the draft (the Never case); a captured address comes back; `clear` empties only that provider; a mode change (capture, then the same provider) keeps the key; Back (capture, then show the same provider again) keeps it.
  - `proposedCleanupProvider` and `writesProposal`: pref set (the stored provider, also when cloud and different; an unknown stored value gives null and no write); unset in cloud mode (the transcription provider, written on Done unless it is the default); unset in local mode (OpenAI, no write); unset in cloud mode with no transcription provider (OpenAI); mode Never (no write).
  - `cleanupNext`: every mode × `SAVED`, `INCOMPLETE`, `REFUSED`, and Never with null; an unknown mode acts as Hold.
  - `donePageText` and `doneTitle`: each mode's paragraph is `Prefs.cleanupHint(mode)`; the "isn't set up yet" sentence only for Hold and Always without a configured target; the to-do list with one and two items, and the closing sentence with none; "All set" vs "Almost done".
  - `cleanupSummary`, `keepRunningSummary`, `assistantServiceSubtitle`: every case against literal text.
  - `showsRestrictedSettings`: false on 30–32 in every state (§6.2); on 33+ true for `OFF` and `NOT_RUNNING`, false for `ON` and `STARTING`.
  - `downloadSizeRangeMb`: today's case. `ModelSuggestionTest` covers the suggested models.
- **`MainStatusTest`:**
  - `shownService`: each state; `ENABLED_NOT_RUNNING` at 0, 1 999 and 2 000 ms.
  - `statusCard`: every row of the table, the lines equal to `setupStatusLine`'s, and `STARTING` with something missing omits the not-running sentence.
  - `nextSteps`: each kind by itself with its title, subtitle and target; the order with everything missing (microphone, accessibility, model or transcription, cleanup) matches `missingSetup`'s order; `STARTING` adds nothing; `NOT_RUNNING` adds `RESTART` then `KEEP_RUNNING` with the vendor label; a downloading model changes the `MODEL` texts; cleanup only in Always; no provider targets the provider row, a missing key or address targets the API keys screen; everything in place gives an empty list.
  - `micRowSubtitle` and `serviceRowSubtitle`: every case.
  - `modelToSelect`: selected and installed (null); selected and downloading (null); selected missing, catalog order wins over the installed list's order; only a pushed folder installed (it is picked); nothing installed (null); an empty selection.
- **`MicPermissionTest`:**
  - `micAnswer`: the four answers, and granted wins whatever the rationale says.
  - `micTap`: granted (nothing), blocked (app info), otherwise request.
  - `micResult`: every row of the table, from a tap and from the launch request; a dismissal followed by a grant resets; one dismissal never opens app info; a blocked answer from a tap doesn't open app info at once, the next tap does.
- **`SetupStatusTest`, `UpdateNoticeTest`:** unchanged; they must still pass.
- (deep review) The tests build a `SetupReading` where they built `SetupFacts` or passed `nextSteps`' parameters (the service as `ServiceShown`: `isConfigured` and `resumeSetupStep` are checked with `STARTING` and `NOT_RUNNING`), and use the `MicMemory` values. Added: `graceOnResume` (skipped only after `NOT_RUNNING` with nothing changed; back from the settings, a changed state, a screen that showed nothing yet), `statusCard(reading)`, and `cleanupProviderOnDone` (a pick, the proposal when due, nothing with Never). Removed: `SetupScreensTest`'s card with nothing missing but the service off (it tested the fallback `statusCard` no longer has; the case can't happen), and the tap with both `blocked` and `unclear` set (the enum can't hold both).
- (tests prep) Written: `SetupFlowTest` (55 tests), `MainStatusTest` (29), `MicPermissionTest` (18). Beyond the list above they also check: the entry rules with the extra on a `NEW_INTENT` and with setup done but nothing configured; `KeyDrafts` with an erased field, with no provider, and `clear(CUSTOM)`; `nextSteps` against `missingSetup` over every combination of its inputs; the two `modelToSelect` download cases in "`ensureModelSelected`"; and, in `MicPermissionTest`, the tap-then-answer sequences as a screen runs them (denied twice, then app info on the third tap).

## Phone checklist

For the pull request's test APK (app ID `.test`, installs next to the release app). Clear the test app's data before the first-run items.

1. **First run, offline:** six pages; no key field appears; download the recommended model and go on while it downloads; "I agree", turn on Budgie, come back: the subtitle says "On" (or "Starting…" for a moment, never "on but not running"). The last page says "All set" and follows the cleanup mode. Finish: the main screen says "Ready" (or "Wait for the model download" under Next steps).
2. **First run, online:** the cloud page refuses Next without a key; paste one; open "AI cleanup" from the last page: the transcription provider is shown checked. Back without Done, then rerun the assistant later and view the cleanup page again: Settings → AI cleanup still shows the old provider (§6.1). Done instead: it changes.
3. **Back keeps a typed key:** type a key on the cloud page, Back, Next: the key is still there (masked). Rotate the phone: the key field is empty, the address (Custom) is kept.
4. **Screenshots** are blocked on the cloud and cleanup pages, allowed on the others.
5. **Tile during the first run** (§6.4): on the model page, pull down the shade, tap the Budgie tile: the assistant comes back at the first unfinished step, not the main screen alone.
6. **Update notice during the first run** (§7.6): agree on the accessibility page, then leave the assistant with Home. Simulate the notice's tap: `adb shell am start -n io.github.oorgalorg.budgie.test/io.github.oorgalorg.budgie.MainActivity -f 0x14000000 --ez open_accessibility_disclosure true`: the assistant opens at "Insert text into apps", with no disclosure dialog or settings screen on top. After Finish, the same command opens the accessibility settings directly (consent given).
7. **Microphone** (§6.8), on a fresh install: tap the row and dismiss the prompt by tapping outside: a toast, no app info. Tap again and deny, tap again and deny: "Microphone blocked…", still no app info; tap again: app info opens. Allow there, come back: "Allowed".
8. **Restricted settings** (§6.2): on Android 13+ with a sideloaded APK, the row shows until the service is on; on Android 11–12 (if a device is available) it never shows.
9. **On but not running** (§6.5): force-stop the test app from App info while its service is on (if this phone leaves the service in that state): the card says "Not running", Next steps offer "Turn Budgie off and on again" and "Keep Budgie running"; the assistant's accessibility page says "On, but not running…".
10. **"I agree"** (§6.7): uncheck it, then tap the accessibility row on the main screen: the disclosure shows again.
11. **Restore:** `adb shell bmgr backupnow <package>`, uninstall, reinstall, restore: the assistant runs from the welcome page with the old mode, providers and cleanup mode selected, and the disclosure's box unchecked.
12. **TalkBack:** each option and model row is one stop and says "radio button, checked/not checked"; icon buttons read their names; each new assistant page is announced by its title; the card is read as one item and announced when it changes after returning from the accessibility settings; "Next steps" is a heading.
13. **Rerun from the main screen** with everything set up: six pages, nothing changes unless picked; Finish returns to "Ready".
14. **Delete the selected model** with another installed: the other is selected, one reload in the log; delete the last one: no model selected, the model is freed.
15. (review round 1) **Saved keys aren't drafts:** Next on the cloud page, then Back: the key field is empty under "Key saved…". With Custom, change the address to another host and press Next: the key question appears.
16. (review round 1) **Download notification during the first run:** start a download on the model page, go on, tap the download notification: one assistant, at the first unfinished step (not a second one on top, not the welcome page).
17. (review round 1) **A download that ends badly:** cancel a running download from its row (or turn off the network until it fails): "Wait for the model download" leaves Next steps and the last page's to-do list.
18. (review round 1) **Rotate during a delete:** the row ignores taps until the delete ends, then the screen refreshes by itself.
19. (deep review) **Cleanup page, save only on Done:** on the assistant's AI cleanup page pick Always and another provider without a key, press Back: the last page and Settings → AI cleanup show the old mode and provider. Pick them again and press Done: it refuses without a key; paste one and press Done: both change. Rotate with a pick made: the pick is still shown.
20. (deep review) **No second "Starting":** with the service on but not running (item 9), leave the main screen with Home and come back: it shows "Not running" at once, the rows don't move. Open the accessibility settings from it and come back: "Starting" for a moment, as before.
21. (deep review) **Title in place:** with TalkBack on, finish a download while the last page is open ("Almost done" becomes "All set"): the focus stays where it was.

## Implementation notes

- `scripts/inherited_lines.py` uses `git blame -w -M -C`: a line left with exactly the old text keeps its old attribution, however it got there. In these files the traps are:
  - the class lines (`class MainActivity : SettingsScreen() {`, `class SetupWizardActivity : SettingsScreen() {`) and `companion object {`: give them another form;
  - lifecycle overrides with their `super` calls (`override fun onCreate(savedInstanceState: Bundle?) {` / `super.onCreate(savedInstanceState)`: use PR 6's `buildScreen`; `override fun onResume() {` / `super.onResume()`, `override fun onPause() {` / `super.onPause()`, `override fun onRequestPermissionsResult(c: Int, p: Array<String>, r: IntArray) {` with `super.onRequestPermissionsResult(c, p, r); refresh()`, `override fun onSaveInstanceState(outState: Bundle) {`);
  - `ModelDownloader.addListener(downloadListener)` and `WhisperAccessibilityService.onRunningChanged = { refresh() }` (the binder attaches itself; set the hand-off through one shared helper);
  - `ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), 1)` (the asker makes every request);
  - layout lines such as `orientation = LinearLayout.HORIZONTAL`, `gravity = Gravity.CENTER_VERTICAL`, `isClickable = false`, `visibility = View.GONE`, `isSingleLine = true`, `inputType = …`, `imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING`, `importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO` (build the field and the action container with one helper each);
  - a row title or a text alone on its line (`"Your language",`, `"Offline, on this phone",`): write each row's call on lines of a new shape; the visible texts stay as listed here.
- Check `MainActivity.kt`, `SetupWizardActivity.kt` and the new files with the script before review.
- No prefs keys are added. `selected_cleanup_prompt`, `setup_done`, `accessibility_consent` and the rest are read and written through PR 6's declarations.
- Nothing new is reached by name, so no R8 rule is needed. The intent extra `setup_step` is a plain string.

## Implementation notes (tests prep)

**What the stubs leave (`TODO("PR 7")`).**
- `SetupFlow.kt`: every function of "Interface for the tests" and the four `KeyDrafts` methods. Written already: `SetupStep`, `SetupFacts`, `EntryKind`, `EntryAction`, `CloudSave` (with its KDoc), `CleanupNext`, and `recommendedModelName` and `downloadSizeRangeMb`, moved here verbatim from the old activity (Budgie's lines, not inherited).
- `MainStatus.kt`: `shownService`, `statusCard`, `nextSteps`, `micRowSubtitle`, `serviceRowSubtitle`, `modelToSelect`. Written: the enums, `SERVICE_START_GRACE_MS`, `StatusCard`, `NextStep`.
- `MicPermission.kt`: `micAnswer`, `micTap`, `micResult`. Written: `MicAnswer`, `MicMemory`, `MicTap`, `MicOutcome`. `MicPermissionAsker` is not declared at all: it has no signature here, so its shape is the implementer's.
- `MainActivity.kt` and `SetupWizardActivity.kt`: a class with `buildScreen` as `TODO("PR 7")` (and, in the assistant, `EXTRA_STEP` in `companion object Extras`). Everything else in them is gone, including `showsBackArrow = false`, the lifecycle overrides, `onNewIntent`, `reopenDialog`, the model rows, `deleteModel`, `saveCloud`, the status card and the old pure step functions.
- `SettingsScreen.modelRowView` is not declared: its parameters depend on how the implementer hands it the screen's `ModelRowBinder` (the binder takes the style when it is built). Add it as the one protected method in PR 6's file, as "Scope" says. (review round 1) As built it is `internal fun modelRowView(rows, model, recommended)`, next to `reportAsButton`; see "Scope".
- `SetupWizardStepTest` is deleted; `SetupFlowTest` replaces it.

**Callers.** ((review round 1): `DownloadService`'s notification intent changed after all, see "The entry rules"; (review round 2) and `ModelRows.kt`, whose `ModelRowBinder.style` is now readable for `modelRowView`.) None outside PR 7's files needed a change: `SettingsTileService`, `PackageReplacedReceiver` and `DownloadService` only name `MainActivity` (the service's settings chip is PR 5's stub), and the manifest is unchanged (`MainActivity` is already `singleTop`). ((deep review) The manifest now makes `SetupWizardActivity` `singleTop` too.) Left for PR 7 to write fresh: the call to PR 5's `Translation.mainSubtitle(…)` (it lived in the old `MainActivity`, so the stub dropped it; PR 5's notes list it as done), `modelRows.pruneThenRefresh()` (see below), and the strings `R.string.back`, `R.string.i_agree` and `R.string.checking`, which only the old activities used and which are unused now. The card is filled when the screen is built, so `checking` may stay unused: delete it then, or Lint reports `UnusedResources`.

**Decided (2026-12-22): prune on every creation.** Both screens call `modelRows.pruneThenRefresh()` each time they are created (`FRESH`, `FROM_HISTORY` and `RECREATED`), as PR 4's review round 2 made them; not on `NEW_INTENT`. "The entry" says so above.

**What the tests pin beyond the description** is marked (tests prep) above. In short: exact step names; `isConfigured` ignores the microphone and a running download; the notice's extra wins over `NEW_INTENT`; `MarkSetupDone` leads the list; the `KeyDrafts` edge cases; every transcription provider is its own proposal, and `writesProposal` is false whenever the pref is set; any unknown mode, "" included, acts as Hold in `cleanupNext`; the last page's separators; `cleanupSummary`'s middle dot; where `RESTART` and `KEEP_RUNNING` sit, one next step per `missingSetup` item; the `modelToSelect` download cases; the `MicMemory` values after each answer. Not pinned: `statusCard` with nothing missing and the service `OFF` (it can't happen: `missingSetup` then names the service), `shownService` with a negative time, `cleanupNext` with a null `saved` outside Never, and where `KeyDrafts` keeps an address captured with a provider other than Custom.

**Proof.** A throwaway reference implementation passed all 102 new tests. Deliberate breaks, each caught by the matching tests: a `NEW_INTENT` during the first run starting at the welcome page (the old §6.4 path: "a new intent … resumes"); one unclear answer from a tap opening app info (the old §6.8 bug: 4 `MicPermissionTest` cases); `modelToSelect` taking the installed list's order (2 cases); one draft shared by every provider (2 `KeyDrafts` cases); cleanup's next step before transcription's (the order test and the `missingSetup` cross-check); the restricted-settings row on Android 11 and 12 (§6.2). The reference was then deleted. With the stubs, every new test fails only with `NotImplementedError: … PR 7`, except the two that call the kept `recommendedModelName` and `downloadSizeRangeMb`, which pass.

**Which tests the old code would fail.** The step tests (eight numbered steps, `CLEANUP` numbered and reached from the model step, `BACKGROUND` in the sequence); the entry rules for a new intent (§6.4) and the notice during the first run (§7.6); every `KeyDrafts` test that switches providers or goes back (the old draft dropped the key on a provider change and on leaving the step, §6.7); the restricted-settings row before Android 13 (§6.2); the assistant's service subtitle for `STARTING` and `NOT_RUNNING` (§6.5: the old one knew only "On"); the last page's text, which didn't follow the mode (§6.3); `STARTING` on the card and the rows (the old card flashed "on but not running"); one dismissal opening app info (§6.8); and the proposal, which the old page wrote when it was shown (§6.1). The old `ensureModelSelected` already followed the `modelToSelect` rule.

**The identical-line pitfall.** `git blame -w -M -C` credits any line whose text, ignoring whitespace, equals a line of the old code to the old commit, even in a new file. `scripts/inherited_lines.py` on a throwaway commit counts 0 inherited lines in the three new files, the two stubbed activities and the three new tests. Besides the traps listed in "Implementation notes" above, lines of the old activities to avoid writing as they were:
- the old pure helpers' bodies are Budgie's and safe, but the old KDoc of both activities (and `startSetupOnFirstRun`'s) and their section comments (`// --- Navigation ---`, `// --- Steps ---`, `// --- Model rows ---`, `// --- State updates ---`, `// --- More ---`, `// --- Cleanup ---`) are inherited;
- `onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {`, `override fun handleOnBackPressed() {`, `show(step)`, `outState.putString("step", step.name)`, `private fun finishSetup() {` followed by `finish()`;
- the page helpers: `private fun text(body: String) = TextView(this).apply {` with `text = body`; `val radio = MaterialRadioButton(this).apply {` with `isClickable = false`; `onRefresh { radio.isChecked = selected() }`; `return settingsRow(title, subtitle, radio) { onSelect(); refresh() }`; `addView(MaterialButton(this@SetupWizardActivity).apply {` with `text = nextLabel`; `if (previousStep() != null) {`;
- the steps: `private fun welcome() = page("Welcome", nextLabel = "Start setup") {` and the other `page(…)` openers, `addView(text(` on its own line, `addView(text("Where should your speech be turned into text?"))`, `addView(note("You can change this any time in the settings."))`, `"Offline, on this phone",` alone on a line, `selected = { useLocal },`, `) { setLocal(true) })`, `private fun setLocal(local: Boolean) {`, `providerOptions(CloudTask.TRANSCRIPTION)` / `keyFields(CloudTask.TRANSCRIPTION)` (and the `POST_PROCESSING` pair), `for ((mode, label) in Prefs.CLEANUP_CHOICES) {`, `when (prefs().cleanupMode()) {`, `Prefs.CLEANUP_NEVER -> true`, `if (prefs().cleanupMode() != Prefs.CLEANUP_NEVER) {`, `addView(text(AccessibilityDisclosure.TEXT))`, `addView(agree)`, `AccessibilityDisclosure.giveConsent(this@SetupWizardActivity)`, `AccessibilityDisclosure.openSettings(this@SetupWizardActivity)`, `AccessibilityDisclosure.openAppInfo(this@SetupWizardActivity)`, `if (!agree.isChecked) { toast("Please read and agree first"); return@settingsRow }`, the old `" +` pieces of the welcome, cloud, restricted-settings and done texts, and the toast line `if (!installed) toast("Download a model first, or go back and choose online")`;
- short lines the old files hold alone, which any rewrite tends to write again: `onRefresh {`, `refresh()`, `addView(note(`, `addView(text(`, `addView(navRow(`, `addView(toggleRow(`, `addView(choiceRow(`, `when (step) {`, `) { cloud ->`. Keep each with content on the same line (`onRefresh { … }`), or shape the call differently;
- in `SetupWizardActivity` also: `val sub = status.subtitle()` / `val sub = open.subtitle()`, `sub.visibility = View.VISIBLE`, `addView(status)`, `addView(open)`, `val steps = visibleSteps()`, `val next = nextStep()`, `if (next == null) finishSetup() else show(next)`, `setOnClickListener { previousStep()?.let { show(it) } }`, `val previous = previousStep()`, `if (previous == null) finish() else show(previous)`, `else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)`;
- `MainActivity`: the `lateinit` fields (`private lateinit var audioRowSub: TextView`, `accRowSub`, `statusSubtitle`, `cloudContainer`, `modelContainer`, `promptContainer`: name and type the new fields differently), every `addView(sectionHeader("…"))` of the old sections ("Setup", "Transcription", "AI cleanup", "More settings"), `audioRowSub = audioRow.subtitle()`, `addView(audioRow)`, `accRowSub = accRow.subtitle()`, `addView(accRow)`, `if (!hasPerm(Manifest.permission.RECORD_AUDIO)) {`, `cloudContainer = vertical(0).apply {`, `addView(providerRow(CloudTask.TRANSCRIPTION, "Transcription provider"))`, `addView(modelRow(CloudTask.TRANSCRIPTION, "Transcription model"))`, `addView(cloudContainer)`, `modelContainer = vertical(0).apply {`, `for (m in MODEL_CATALOG) addView(buildModelRow(m))`, `addView(note("Parakeet 110M understands English only."))`, `addView(modelContainer)`, the three `" +` pieces of the language note, `"Clean up with AI",` and `Prefs.CLEANUP_CHOICES,` alone on lines, `current = { prefs().cleanupMode() },`, `val translationSub = translationRow.subtitle()`, `translationSub.visibility = View.VISIBLE`, `addView(translationRow)`, `promptContainer = vertical(0).apply {`, `addView(promptContainer)`, `private fun confirmDelete(model: Model) {`, `.setTitle("Delete ${model.name}?")`, `.setMessage("Frees about ${model.sizeMb} MB. You can download it again later.")`, `.setNegativeButton("Cancel", null)`, `private fun selectModel(archive: String) {`, `override fun refresh() {`, `val audio = hasPerm(Manifest.permission.RECORD_AUDIO)`, `val acc = accessibilityState()`, `val cleanupMode = prefs().cleanupMode()`, `val transTarget = prefs().transcriptionTarget()`, `val ppTarget = prefs().postProcessingTarget()`, `accRowSub.text = when (acc) {`, the two container `visibility` lines, the `missingSetup(audio, acc, …)` call, `private fun accessibilityState(): AccessibilityState {`, `if (WhisperAccessibilityService.instance != null) return AccessibilityState.RUNNING`, `val configured = accessibilityState() != AccessibilityState.OFF && (`, `else startActivity(Intent(this, SetupWizardActivity::class.java))`, `private fun appVersion(): String =` and `packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()`.

Write the texts on one line each (no `" +` pieces), name locals differently from the old ones (`audio`, `acc`, `transTarget`, `ppTarget`), and run the script on a throwaway commit before review.

## Docs

- **CLAUDE.md:** the `MainActivity` paragraph (next steps, the "Phone settings" section, `entryActions` replacing `startSetupOnFirstRun`, the tile and notice rules, `ServiceShown`, the microphone rule replacing "denied without a rationale, i.e. denied twice"); the assistant's step order (D1), the optional pages, `KeyDrafts`, and the "I agree" box writing consent at once (no saved-state key); `modelRowView`.
- **README:** "The setup assistant walks through" (the new order) and the status-card sentence (next steps).
- **CHANGELOG:** a shorter assistant with cleanup and keep-running at the end; the main screen's next steps; viewing the cleanup page no longer changes the provider; the restricted-settings row only on Android 13+; the last page follows the cleanup mode; the tile and the update notice no longer end or cover a first-run assistant; "on but not running" in the assistant, and "Starting" after the accessibility settings; a dismissed microphone prompt no longer opens app info; Back keeps a typed key; unchecking "I agree" withdraws it; TalkBack reads option and model rows with their state.

## Out of scope / follow-ups

- Hiding the restricted-settings row for store installs (`InstallSourceInfo.packageSource` on Android 13+): plausible, but which sources Android restricts should be checked on phones first.
- The About row's "based on evilknivel/phone-whisper": kept as a credit; PR 9 revisits the README's history section and may reword it with it.
- Moving the screens' strings to `strings.xml` (CONTRIBUTING asks for help with it).
