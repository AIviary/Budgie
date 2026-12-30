# 06 — Settings screens and prefs

Status: **approved on 2026-12-21. D1 (a): typed keys only. D2 (a): the proposed disclosure text.**

**The settings were regrouped after 2.1.1-beta.1.** Which screen holds which setting, and the parts of the main screen below the next steps, are now as in the settings table of [README.md](../../README.md). The rules here (entry, status, prefs, model rows, setup assistant) still hold; the screen names and the main screen layout are kept for the record.

Plan: [rewrite-plan.md](../rewrite-plan.md), PR 6. Review findings: [legacy-code-review.md](../legacy-code-review.md) §7.1, §7.2 (the preset items), §7.3, §7.4, §7.5, the `AccessibilityDisclosure.open` item of §6.7, and, because they sit in these files, §7.7 and the "request codes" item of §7's Minor.

This description is the only source for the new code. It says what the code must do, not how the old code did it.

## Scope

Inherited lines were counted with `scripts/inherited_lines.py` at `36fda0b`: `SettingsScreen.kt` 141, `Prefs.kt` 65, `AdvancedSettingsActivity.kt` 27, `ButtonSettingsActivity.kt` 23, `AccessibilityDisclosure.kt` 20, `SettingsTileService.kt` 15, `CleanupPromptsTest.kt` 10, `PrefsTest.kt` 9, `CleanupPromptsActivity.kt` 6, `VocabularyActivity.kt` 4, `TestPrefs.kt` 1, and `res/drawable/ic_retry.xml` (outside the script's default paths; check it by passing the path).

### Rewritten from this description

1. **`Prefs.kt`, whole file.** Every pref the app stores: key, type, default and backup rule in one place (D1), the derived reads (`cleanupMode`, the Gemini level, the button position, the translation languages), the first-start steps, the choice lists and the language list.
2. **`SettingsScreen.kt`, whole file, except** `addBackgroundSteps` (PR 8 rewrites it; untouched here) and `requestLocalNetworkFor` (Budgie's, kept verbatim apart from its request code becoming a named constant). `providerRow`, `modelRow` and `pickModel` are rewritten here, because their bodies hold inherited lines; what they do with a missing provider and where the picker's list comes from are PR 2's rules (`modelListSource`, "Not set", "Pick a provider first.") and stay exactly as PR 2 merged them.
3. **`AdvancedSettingsActivity.kt`, `ButtonSettingsActivity.kt`, `AccessibilityDisclosure.kt`, `SettingsTileService.kt`**, whole files.
4. **`CleanupPromptsActivity.kt`**: `onCreate` and the two row builders (`builtinRow`, `customRow`). **`VocabularyActivity.kt`**: `onCreate` and `editEntry`. Both files are otherwise Budgie's; the whole screens are described below so that the rewritten parts fit, and the kept functions change only where a call into this area changed.
5. **`res/drawable/ic_retry.xml`**: replaced by Material Symbols Rounded "refresh" (24 px, weight 400, unfilled) from google/material-design-icons (Apache 2.0), like the `ic_sym_*` icons. Same resource name, so the service doesn't change. White fill and **no** `android:tint` theme attribute: the service's context has no app theme, and the service sets the color with `imageTintList`. A comment in the file names the source.
6. **New files:** `ModelSettings.kt` (what a settings change means for the loaded model), `SettingsLayout.kt` (the pure parts of the screens: row shapes, dialog tags and saved-state keys).
7. **Tests.** `PrefsTest` and `TestPrefs.kt` (`FakePrefs`) are rewritten whole. In `CleanupPromptsTest` the test of old preset versions is rewritten; the other tests in it are Budgie's and stay. New: `PrefsUpgradeTest`, `FakePrefsTest`, `ModelSettingsTest`, `SettingsLayoutTest`; additions to `CpuClustersTest` and `SettingsBackupTest`.

The PR is done when the script reports zero for items 1–5 and 7, and `python3 scripts/inherited_lines.py app/src/main/res/drawable/ic_retry.xml` reports zero.

### Changed as callers (only as far as the new interface needs)

- **`WhisperAccessibilityService`**: the prefs listener and model settings (see "The service follows the model settings"), `onServiceConnected`'s start rule, pref reads through the typed keys (D1). `reloadModel`, `queueLoad`, `loadSelectedModel`, `unloadModel` and `transcriptionThreads` stay PR 9's: PR 6 adds what it needs beside them and changes them only as described below. (review round 1) As built: `reloadModel` and `reloadWhisperForLanguage` are gone; `queueLoad` lost its `replace` parameter; new are `syncModel`, `submitCountedLoad` (the shared "run a load on the model thread and count it as pending" step of `queueLoad` and `syncModel`), `loadIfMissing` (stores the model and its `loadedKey` together), `loadModel(key)` (was `loadSelectedModel`), `wantedLoadKey`, `threadsForLoad` and the public `loadSelectedModelNow`.
- **`CpuClusters.kt`** (Budgie's, kept by PR 4): the thread cap gains the core count, plus three small pure functions for the preset (see "Ready for the performance preset"). `CpuClustersTest` gains their tests.
- **`SettingsBackup.kt`** (Budgie's): `NOT_BACKED_UP` and `PHONE_SPECIFIC` are derived from the declarations (D1). Everything else, `onRestore` included, is unchanged. (review round 1) One addition: `restore` skips a value whose type differs from its pref's declaration (`Prefs.fitsDeclaredType`; a damaged or foreign payload), so a typed read can't throw at every start. This install keeps its own value then, also for a same-phone key; undeclared keys keep today's rule (any type).
- **`BudgieApp.onCreate`**: calls `Prefs.startUp` instead of the steps one by one (same order).
- **`MainActivity`, `SetupWizardActivity`** (PR 7's files): no `reloadModel()` calls; the cleanup note follows the mode (§7.1); the "Button & insertion" subtitle (§7.5); `AccessibilityDisclosure.open` with its now required `show`; typed pref reads and writes. Nothing else.
- **`ModelRows.kt`** (PR 4's binder): `SELECT` writes `model_name` and no longer calls `reloadModel()`.
- **`DownloadService`** (PR 4's): its `reloadModel()` call on `Done` becomes `loadSelectedModelNow()`.
- **`CleanupPrompts.kt`** (Budgie's): the unreadable-copy key moves to `Prefs`; `DEV_SUBTITLE` is reworded (see "Cleanup prompts screen").
- Every other file that reads or writes a pref: typed reads and writes (D1). Listed under D1.

### Who owns what (overlap with other PRs)

| Code | Owner | How it is resolved |
|---|---|---|
| `providerRow`, `modelRow`, `pickModel` | PR 6 rewrites the bodies | PR 2's behaviour for a missing provider and `modelListSource` are kept exactly. The picker's layout is PR 6's (PR 2's "Out of scope" says so). |
| `forgettingStaleThinkingLevel`, `geminiThinkingRow` | PR 6 | Same rules as today. (review round 1) The rule itself is the pure `thinkingLevelGoesStale(task, before, after)` in `SettingsLayout.kt`, tested in `SettingsLayoutTest`. |
| `addBackgroundSteps` | PR 8 | Untouched; the row helpers it calls keep their signatures. |
| `requestLocalNetworkFor` | Budgie's, kept | PR 2 already moved its caller out of the `edit {}` block (§6.7). |
| Model row tap (`ModelRows.kt`), `DownloadService` reload | PR 4 | PR 6 removes/renames one call each (above). |
| `TRIM_SILENCE` branch of the service's prefs listener | PR 3 (`retryLoad`) | Kept as PR 3 left it. |
| `queueLoad`, `unloadModel`, `transcriptionThreads` (and, as of review round 1, `loadModel`, formerly `loadSelectedModel`) | PR 9 (PR 4 kept them) | PR 6 adds the settings sync beside them; PR 9 rewrites them keeping the contract in "The service follows the model settings". (review round 1) `reloadModel` is gone; `syncModel`, `submitCountedLoad`, `loadIfMissing` and `loadSelectedModelNow` are PR 6's. |
| `MainActivity`, `SetupWizardActivity` | PR 7 | PR 6's edits are caller-only (list above). PR 7 uses `Prefs.cleanupHint` for the assistant's mode texts and last page (§6.3), `markCheckable` for the option rows (§6.9), and `AccessibilityDisclosure.revokeConsent` for "I agree" (§6.7). |
| `Prefs.LANGUAGES`, `translationLanguages`, `ButtonPosition` | Declared by PR 6 | PR 5 uses them unchanged in shape. |
| `Vocabulary.kt` | PR 9 | `VocabularyActivity` calls it unchanged. |
| `CleanupPromptsTest`'s old-preset test | PR 6 (the plan assigns the file) | It tests PR 2's `migratePrompt`; PR 6 rewrites only the test, not the function. |

## Behaviour

### The prefs (D1 decides the shape)

All prefs live in `SharedPreferences("phonewhisper")` (`Prefs.of(ctx)`). Every key, type, default and value encoding below is stored by existing installs and backups and must stay **byte-identical**. A pref is read with the getter of its type (`getBoolean`, `getInt`, `getFloat`, `getString`): Android throws `ClassCastException` when a stored value has another type, so a type change would crash existing installs.

Backup rules: **Yes** (backed up and restored), **Never** (never leaves the phone, never written by a restore), **Same phone** (backed up, restored only when the device model and the core count match, `num_threads` capped to the cores; a key the backup lacked is removed there). A key not declared here (an old `idle_timer_mode`, a key from a newer version) is backed up, as today.

| Key | Type | Default | Backup | Notes |
|---|---|---|---|---|
| `use_local` | Boolean | `true` | Yes | |
| `model_name` | String | `""` | Yes | catalog `archive` or a pushed folder |
| `language` | String | `""` | Yes | ISO 639-1; `""` = detect |
| `vocabulary` | String | absent | Yes | `Term = heard1, heard2` per line |
| `post_processing_prompt` | String | absent | Yes | **old key**, read only by `CleanupPrompts.migratePrefs` |
| `custom_post_processing_prompt` | String | absent | Yes | **old key**, read only by the migration |
| `custom_cleanup_prompts` | String | absent | Yes | JSON array `{id, name, text}` |
| `custom_cleanup_prompts_unreadable` | String | absent | Yes | copy of a list that couldn't be read in full |
| `custom_cleanup_prompts_unreadable_newest` | String | absent | Yes | the newest such list, once the first copy exists |
| `selected_cleanup_prompt` | String | absent | Yes | `simple`, `dev` or a saved id |
| `overlay_mode` | String | `"keyboard"` | Yes | `keyboard` = only while typing; any other value = always |
| `app_list` | String | `""` | Yes | (1.13.1) package names, one per line; empty = no filter |
| `app_list_mode` | String | `"hide"` | Yes | (1.13.1) `hide` = hidden in the listed apps; `show` = shown only in them; anything else = `hide` |
| `prompt_vocab_folder_uri` | String | absent | Never | (1.13.1) picked folder of the prompts and vocabulary file |
| `prompt_vocab_folder_sync` | Boolean | `false` | Never | (1.13.1) "Keep in sync" |
| `prompt_vocab_file_sha256` | String | absent | Never | (1.13.1) hash of the lists this phone and that file last had in common |
| `cancel_on_screen_off` | Boolean | `true` | Yes | |
| `haptics` | Boolean | `true` | Yes | |
| `edge_glow` | Boolean | `false` | Yes | |
| `edge_glow_width_dp` | Int | `14` | Yes | glow depth while `edge_glow` is on: 14 or 32; any other value reads as 14 |
| `button_size_dp` | Int | `44` | Yes | button diameter: 44, 56 or 72; any other value reads as 44; a change rebuilds the overlay |
| `button_outline` | Boolean | `false` | Yes | black or white outline (`glyphOn` of the fill) |
| `button_state_words` | Boolean | `false` | Yes | the label beside the button says the state (`buttonLabel`) |
| `hold_ms` | Int | `800` | Yes | hold time: 600, 800 or 1200; any other value reads as 800 |
| `button_color_idle`, `button_color_recording`, `button_color_cleanup` | Int | `0` | Yes | opaque ARGB; `0` = the default color |
| `button_opacity_idle`, `button_opacity_recording`, `button_opacity_cleanup` | Int | `100` | Yes | percent; read as 20 to 100 |
| `budgie_animations` | Boolean | `true` | Yes | |
| `perch_text_percent` | Int | `100` | Yes | hot bar text size: 100, 115, 130 or 150; any other value reads as 100 |
| `keep_screen_on` | Boolean | `true` | Yes | |
| `trim_silence` | Boolean | `true` | Yes | |
| `clean_audio` | Boolean | `true` | Yes | |
| `live_transcription` | Boolean | `true` | Yes | |
| `num_threads` | Int | `LocalTranscriber.DEFAULT_THREADS` | Same phone | default depends on the phone |
| `install_thread_default` | Boolean | `false` | Same phone | |
| `cpu_cluster` | String | `"auto"` (`CpuClusters.AUTO`) | Same phone | unknown value = Automatic |
| `max_recording_minutes` | Int | `10` | Yes | `0` = off |
| `idle_release_minutes` | Int | `5` | Yes | `0` = never |
| `release_on_screen_off` | Boolean | `false` | Yes | |
| `lazy_model_load` | Boolean | `true` | Yes | |
| `mic_source` | String | `"voice_recognition"` | Yes | `mic` = raw microphone; anything else = speech recognition |
| `gemini_thinking_level` | String | absent | Yes | see "Derived reads" |
| `cleanup_mode` | String | absent | Yes | `hold`, `always`, `never` |
| `use_post_processing` | Boolean | `false` | Yes | **old key**, read only by `cleanupMode()` while `cleanup_mode` is absent |
| `translation_languages` | String | absent | Yes | comma-separated codes in arc order |
| `setup_done` | Boolean | `false` | Never | |
| `accessibility_consent` | Boolean | `false` | Never | moves here from `AccessibilityDisclosure.CONSENT_PREF` |
| `rename_notice_done` | Boolean | `false` | Yes | |
| `button_right_edge_portrait` | Boolean | `true` | Yes | |
| `button_right_edge_landscape` | Boolean | portrait's value | Yes | |
| `button_y_portrait` | Float | `0.5` | Yes | |
| `button_y_landscape` | Float | portrait's value | Yes | |
| `button_display` | String | `""` | Yes | empty = main screen; else the display name |

The cloud prefs keep their keys, defaults and reads in PR 2's provider table; they are declared here too, so the backup rules and the golden test cover them: `transcription_provider` and `post_processing_provider` (String, Yes), the nine `<provider>_transcription_model` / `<provider>_post_processing_model` prefs of PR 2's table (String, Yes), `custom_base_url` (String, Yes), and the five key prefs `api_key`, `openrouter_api_key`, `anthropic_api_key`, `gemini_api_key`, `custom_api_key` (String, **Never**). They are built from PR 2's table (`CloudProvider.entries`, `CloudTask`), so a provider added there is covered without an edit here. (tests prep) Each is an `OptionalStringPref` (default null): PR 2's table keeps the real defaults, so the declaration only names the key, type and rule. In the golden table, a landscape button pref's declared `default` is the portrait default (`true`, `0.5`); the fallback itself is `buttonPosition`'s.

So `NOT_BACKED_UP` stays exactly {the five key prefs, `setup_done`, `accessibility_consent`} (since 1.13.1 also the three `prompt_vocab_*` prefs) and `PHONE_SPECIFIC` exactly {`num_threads`, `install_thread_default`, `cpu_cluster`}.

**Comments on the compatibility strings.** The file name line says that renaming it would wipe every user's settings. Each old key (`post_processing_prompt`, `custom_post_processing_prompt`, `use_post_processing`) says which upgrade reads it. These are the only allowed exceptions; the lines that hold them are new, so none should need the allowlist except, if it is kept as an identical line, the file name (already allowlisted).

### Derived reads (kept exactly)

- **`cleanupMode()`**: the stored `cleanup_mode` string as it is (an unknown value is returned unchanged and acts like `hold` everywhere it is compared); absent → `always` if `use_post_processing` is true, else `hold`.
- **`geminiThinkingLevel()`**: the stored value trimmed; empty or absent → null; otherwise upper-cased.
- **`overlayKeyboardOnly()`**: true when `overlay_mode` is absent or exactly `keyboard`.
- **`translationLanguages()`**: `Translation.parse` of the stored string (PR 5's rules).
- **`buttonPosition(landscape)`**: portrait: right edge (default true) and height fraction (default 0.5). Landscape: each field falls back to the portrait value until landscape has its own. The height is clamped to 0–1 on read. `Editor.putButtonPosition(landscape, position)` writes both fields of that orientation.
- **`threadChoiceDefault(cores)`**: with `install_thread_default` set, `LocalTranscriber.defaultThreadsForInstall(cores)`; otherwise `DEFAULT_THREADS` clamped to 1..cores.

### First start of the process (`Prefs.startUp`)

`BudgieApp.onCreate` calls `Prefs.startUp(prefs, cores)`, which runs, in this order:
1. **`seedInstallThreads(cores)`**, only when the prefs are completely empty (a fresh install): writes `num_threads = defaultThreadsForInstall(cores)`, `install_thread_default = true` and `rename_notice_done = true`, in one edit. It must run first: the steps after it write prefs, and an empty file is how a fresh install is recognised. A second start finds the prefs non-empty and seeds nothing.
2. **`CleanupPrompts.migratePrefs(prefs)`** (Budgie's, unchanged).
3. **PR 2's `migrateCustomAddress`** (after the existing migrations, as PR 2 specifies).

Then `BudgieApp` registers the backup listener and asks for a backup once, as today. A restore (`SettingsBackupAgent.onRestore`) still comes after all of this and overlays what applies; its behaviour doesn't change.

### The service follows the model settings (preset readiness, §7.3, §7.4)

Today every screen calls `WhisperAccessibilityService.instance?.reloadModel()` itself after writing a model setting, and `reloadModel` frees the model and loads it again, even when none was loaded. A preset writing two keys would reload twice, and a thread change loads a model that lazy load or idle release had freed (§7.3). Turning "Load the model at the first dictation" off only takes effect at the next service start (§7.4).

**New rule: screens only write prefs. The service reacts.**

- **Model settings**: `use_local`, `model_name`, `num_threads`, `cpu_cluster`, `language`, `lazy_model_load`. The service's prefs listener (main thread) turns each change of one of these into a sync request with `modelSyncRequest(key, useLocal, lazyLoad)`:
  - `use_local` changed and is now true, with lazy load off → `allowLoad = true`;
  - `lazy_model_load` changed and is now false, in local mode → `allowLoad = true` (§7.4: the setting now applies at once);
  - any other model setting → `allowLoad = false`;
  - a null key (the prefs were cleared) counts as every key changing;
  - any other key → no request.
- Requests in one turn of the main loop are merged into one (`allowLoad` is true if any was), posted once, like the button's `requestEvaluate`. A preset that writes all its keys in one edit therefore causes one sync. (Android calls the listener only for keys whose value changed, so writing the value already stored does nothing.)
- The sync runs **on the model thread** (`submitModelTask`), after any load already queued, and reads the prefs as they are then. It compares the loaded model's load key with the wanted one and does what `modelSyncAction` says:

| Situation | Action |
|---|---|
| Cloud mode, a model loaded | `UNLOAD` (cloud mode keeps no model in memory) |
| Cloud mode, nothing loaded | `NONE` |
| Local mode, nothing loaded | `LOAD` if `allowLoad`, else `NONE` (§7.3: the next dictation loads it with the new settings) |
| Local mode, loaded, no installed model wanted | `UNLOAD` |
| Local mode, loaded, the wanted key differs | `RELOAD` (free, then load) |
| Local mode, loaded, same key | `NONE` |

- **The load key** (`ModelLoadKey`): the model folder the load would use (the selected one if installed, else the first installed, as `wantedLoadKey` picks; review round 2), the thread count, the `cpu_cluster` value, and the language. (review round 1) The thread count in the key is the **stored** `num_threads` clamped to the core count (`modelLoadKey`), not the count after the cluster cap: a cluster's usable cores come from the process's cpuset, which Android changes as the app moves between cgroups, so a key built with that cap could differ between two syncs with no setting changed (a language change would then reload Parakeet, possibly onto fewer threads). The load itself applies the cluster cap (`threadsForLoad`). Two keys differ when the model, the threads or the cluster differ, **or** the loaded model is a Whisper and the language differs. The language matters only to Whisper, so this replaces `reloadWhisperForLanguage` with the same behaviour. Because the threads are compared after clamping to the cores, changing a stored 8 to 6 on a 6-core phone reloads nothing.
- The service records the key of what it loaded (`loadedKey`) when a load succeeds and clears it in `unloadModel`. A load by the sync counts as a pending load the same way `queueLoad`'s does (idle release, `modelLoading`), and schedules the idle release after it, as `queueLoad` does. (review round 1) `loadedKey` is assigned in the same step as the model (`loadIfMissing`), so a loaded model always has its key. The sync restarts the idle countdown only when it loaded or reloaded a model; a sync that changes nothing leaves the countdown running. On the model thread, before choosing its action, the sync forgets `failedLoad` when the wanted key differs from it (so going back to a model that failed tries it again), and always for `loadSelectedModelNow`.
- **`loadSelectedModelNow()`** replaces the public `reloadModel()` for its two remaining callers: `DownloadService` on `Done` for the selected model ("a model downloaded to be used loads now", PR 4) and `onServiceConnected` when local mode and lazy load is off. It clears `failedLoad` (so a model downloaded again is tried even after a failure) and runs the same sync with `allowLoad = true`. (review round 1) The clearing happens inside the sync's task on the model thread, where loads write `failedLoad`. `ModelDownloader` writes `model_name` before `Done`, so the listener also asks for a sync; the second one finds the key already loaded and does nothing: one load, not two.
- A sync while a dictation uses the model runs between its tasks on the model thread, as a reload does today. A sync during a Whisper translation swap finds nothing loaded (the swap frees the selected model first) and does nothing; the swap's own `ensureModelLoaded` brings the model back.
- Other listener branches stay: `overlay_mode` (events and visibility), `idle_release_minutes` (reschedule the idle release), `trim_silence` (PR 3's `retryLoad`).

What the user notices: picking another model, changing threads or cores, or switching to offline no longer loads a model that isn't loaded; the next dictation loads it (a few seconds, as after an idle release). With lazy load off, switching to offline or turning lazy load off loads the model at once. A loaded model is reloaded once, and only if something it was loaded with changed.

### Ready for the performance preset (§7.2)

CPU and thread settings stay plain prefs (`num_threads`, `cpu_cluster`), with no testing wording. A preset is a later PR; this one makes it possible:
- **The service reacts by itself** (above), so a preset writes its keys in one edit and the model reloads at most once.
- **Threads are capped to the core count.** `CpuClusters.cappedThreads(requested, cores, clusterSize)`: `requested` clamped to 1..`cores` (at least 1 core), then to `clusterSize` when a cluster pin is active and has usable cores. The service passes `Runtime.getRuntime().availableProcessors()`, the same count Advanced and the backup use. A stored 8 on a 6-core phone now runs 6 threads, which is what Advanced already shows. `shownThreads` is the same calculation with Advanced's cluster size, so what Advanced shows is what runs.
- **Cluster role to index.** `enum class CpuRole { LITTLE, MID, BIG }`. Clusters are sorted slowest first. `CpuClusters.role(index, count)`: with fewer than 2 clusters, none; index 0 is `LITTLE`, the last is `BIG`, any other is `MID`. `CpuClusters.choiceFor(role, clusters)` gives the `cpu_cluster` value for a role on this phone: null role or fewer than 2 clusters → `auto`; `LITTLE` → index 0; `BIG` → the last index; `MID` → index `count / 2` with 3 or more clusters, `auto` with 2. The existing labels ("Little cores", "Mid cores", "Big cores" for 2–3 clusters, "Cluster n" otherwise) don't change.
- **The keep-saved rule leaves the dialog.** `CpuClusters.threadsToStore(picked, stored, cores, clusterSize): Int?` returns the count to write, or null for no write. `saved` is `stored` clamped to 1..`cores`; `shown` is `shownThreads(stored, cores, clusterSize)`. Null when a cluster is selected (`clusterSize` not null), the user picked the count already shown, and the saved count is higher (so a count capped by a small cluster comes back when Automatic is picked again); null when `picked == saved`; otherwise `picked`.
- **The thread choices leave the dialog.** `CpuClusters.threadChoices(cores, clusterSize, default)`: counts 1..`threadChoiceMax(cores, clusterSize)`; the label is "`n` of `cores` (default)" for the default count when no cluster is selected, otherwise "`n` of `max`".

### Settings screens: the shared base (`SettingsScreen`)

Every settings screen extends `SettingsScreen` (an `AppCompatActivity`). Screens are built in code; there are no layout XML files.

**Lifecycle.** Edge-to-edge is enabled before `super.onCreate`. A screen builds its page in `onCreate` (or in the optional hook `buildScreen(savedInstanceState)` that `SettingsScreen.onCreate` calls last; PR 6's screens use the hook, so none of them repeats the `onCreate` override). `onResume` runs `refresh()`. `onDestroy` removes the tree listeners and dismisses every open dialog.

**`setScreen(title, bottomBar = null, keepPosition = false, content)`** builds or replaces the page (the assistant calls it once per step):
- A vertical page (top padding 4 dp, bottom 32 dp) filled by `content`, inside a `NestedScrollView` (no clip to padding, `AppBarLayout.ScrollingViewBehavior`), in a `CoordinatorLayout` with a Material 3 large collapsing title (`collapsingToolbarLayoutLargeStyle`, scrims and background `colorSurfaceContainer`, scroll flags scroll | exit-until-collapsed | snap). The toolbar is pinned, `actionBarSize` tall, and has the back arrow (`ic_sym_arrow_back`, content description "Back", goes back) when `showsBackArrow` (false on the main screen).
- An optional `bottomBar` stays below the scrolling page.
- `keepPosition` reopens the rebuilt page at the old scroll position with the title bar as it was (for a page rebuilt after a choice on it); otherwise the page starts at the top with the title expanded.
- Window insets: system bars and cutouts pad the frame's sides and the title bar's top; the larger of the navigation bar and the keyboard pads the bottom bar (on top of its own padding) or else the page. (review round 1) The listener applies them in full and returns them consumed, so no child pads for the same bars again.
- When the keyboard opens, and when focus moves while it is open, the focused text field (with its `TextInputLayout` label) is scrolled above the keyboard with a 16 dp margin; the title collapses first, because while expanded it pushes the page's end off screen and the page would think the field is visible. Only the part of the page that is on screen counts.
- Rebuilding clears the refreshers and removes the old page's layout and focus listeners, so they don't pile up.

**Refresh.** `onRefresh(update)` registers an updater; `refresh()` (open, subclasses add work and call super) runs them all, on resume and after every change. A value that is costly to read is read once per refresh, not once per row (lesson from 1.11).

**Rows.** `settingsRow(title, subtitle, widget = null, icon = null, onClick = null)`: a horizontal row, centred vertically, at least 64 dp tall, padding 16/14 dp, margins 16 dp at the sides and 1 dp above and below. Optional 24 dp icon tinted `colorPrimary`, 16 dp before the text, hidden from accessibility. Title `BodyLarge` in `colorOnSurface`; subtitle `BodyMedium` in `colorOnSurfaceVariant`, 2 dp below, hidden while empty. Optional widget 12 dp after the text. Clickable and focusable only with `onClick`. `LinearLayout.subtitle()` and `LinearLayout.textColumn()` return a row's subtitle view and text column (the model rows add a progress bar there). Rows are a private subclass of `LinearLayout`, which is how grouping recognises them.
- `toggleRow(title, subtitle, icon, get, set)`: a `MaterialSwitch` that takes no touches and no focus; a tap on the row calls `set(!get())`, then `refresh()`. The refresher sets the switch.
- `switchRow(title, subtitle, pref, icon)`: a `toggleRow` for a Boolean pref; its default comes from the pref's declaration, so the switch can't show another default than the service uses. (deep review) The `onChange` parameter is gone: no row used it.
- `choiceRow(title, options, icon, current, onPick, unknownLabel = "")`: the subtitle shows the current choice's label (`unknownLabel` when the value isn't among the options; PR 2's provider row passes "Not set"). A tap opens a single-choice dialog (untagged) with the current one checked; a pick calls `onPick`, closes, refreshes; "Cancel". `current()` is read once per refresh and once per tap, not once per option. An overload binds a pref directly: `choiceRow(title, options, icon, pref)`.
- `navRow(title, subtitle, screen, icon)`: a row with a trailing chevron (`ic_sym_chevron_right`, `colorOnSurfaceVariant`, hidden from accessibility) that opens `screen`.
- **Accessibility (new, also prepares §6.9 for PR 7).** `markCheckable(row, kind, checked)`: the row reports itself to accessibility as a switch or a radio button (class name, checkable, checked), and the inner switch or radio is hidden from accessibility and not focusable. Toggle and switch rows use it, so TalkBack reads "Vibrate, switch, on" on one stop. (deep review) The row's accessibility events carry the same class name and checked state, so TalkBack announces the new state after a double tap. The cleanup prompt rows use it with the radio kind. (review round 1) `clearCheckable(row)` undoes it: the row is a plain clickable row again and the inner switches and radios are visible to accessibility again (still not focusable); for PR 7's model row while its radio is hidden. Row icons and chevrons stay hidden; icon buttons keep their content descriptions.
- `note(text)`: `BodySmall`, `colorOnSurfaceVariant`, padding 32/8 dp. `sectionHeader(title)`: `TitleSmall`, `colorPrimary`, padding 32/24/32/8 dp, marked as an accessibility heading. `textField(label, placeholder, field)`: an outlined `TextInputLayout` with `label` as its floating label and `placeholder` as its placeholder text (an `EditText` hint would draw over the label); `TextInputLayout.input` is its `TextInputEditText`. `dialogContent(views)`: a vertical container with 24/8 dp padding. `rounded(color, radiusDp)`: a rounded fill for cards that aren't rows. `vertical`, `dp`, `hasPerm`, `attrColor` (theme attributes only, never fixed colors), `prefs()`, `toast`.

**Grouping (`regroup`), kept.** After every layout pass (not before every draw: scrolling and ripples only draw), the visible children are walked: a row is an item; a plain `LinearLayout` (exactly that class: the model list, the prompt container) is looked through; any other visible view (header, note, text field) ends a group. Each row then gets its shape from `rowShapes`: 20 dp outer corners at the start and end of its group, 4 dp inner corners, fill `colorSurfaceBright`, and a ripple (`colorControlHighlight`, same shape as mask) when clickable. Shapes are reassigned only when the sequence of rows changed. (deep review) Then each row keeps the background it has when its shape and clickable state are the ones its card was built from; only rows whose look changed get a new one, and the two colors are read once per pass. Filtering a long list (Vocabulary) no longer rebuilds every row's drawables on each keystroke. So code only adds rows and toggles visibility, and groups follow. This is the Material 3 Expressive look the app has used since 1.10.

**Dialogs, kept.** Every dialog of a settings screen goes through `showDialog(dialog, tag = null, args = null, vararg drafts)`:
- A finishing or destroyed screen shows nothing (a model list that arrives late). Closed dialogs are dropped from the list first.
- All open dialogs are dismissed in `onDestroy`, so none leaks its window on a rotation, a dark mode switch or a resize.
- A dialog with a **tag** is saved while it shows: in `onSaveInstanceState` the last tagged dialog that is showing is written as `dialog` (tag), `dialog_args` (its `args` bundle) and `dialog_drafts` (the text of its `drafts`, in order), unless the drafts together exceed 100 000 characters (saved state has a size limit of about 1 MB per app). (review round 1) Past that limit no dialog is saved at all, neither tag nor args: reopening it with its stored values would quietly drop what was typed or pasted. In `onPostCreate` (after the screen is built) `reopenDialog(tag, args)` shows it again the usual way; if a dialog with that tag was shown (found by identity: the last `showDialog` call during `reopenDialog`, not a position in the list, which `showDialog` prunes; review round 1), its drafts get the saved texts in order: a field whose text is already equal is left alone (so its text watchers don't see an edit), others get the text with the caret at the end. If what the dialog edited is gone, nothing is shown.
- A dialog without a tag is only dismissed. **The API key dialog has no tag and must stay that way** (PR 2's), so a typed key never reaches saved state. `showDialog` doesn't touch window flags, so a `FLAG_SECURE` dialog window stays secure (the API key dialog; the API keys screen and the assistant's key steps set `FLAG_SECURE` on their windows themselves).
- The base `reopenDialog` handles `model` (args `task`, the `CloudTask` name, and `title`) by opening `pickModel`; screens override it for their tags and call super for the rest.
- Tags and arguments are kept exactly, so saved state from before an update still reopens: `model` (`task`, `title`), `builtin` (`id`), `prompt` (`id`, absent for a new prompt), `entry` (`index`, `-1` for a new entry), `text` (no args), `disclosure` (main screen), and PR 2's `address`. They are collected in `DialogTags` (`SettingsLayout.kt`) so one test pins them.

**Request codes** (Minor in §7): `RECORD_AUDIO` on launch 1, `POST_NOTIFICATIONS` 2, `ACCESS_LOCAL_NETWORK` 3, the microphone row 4: same values, as named constants in `SettingsScreen`'s companion (`REQUEST_MIC_ON_LAUNCH`, `REQUEST_NOTIFICATIONS`, `REQUEST_LOCAL_NETWORK`, `REQUEST_MIC_ROW`). `requestLocalNetworkFor` uses its constant; PR 7 moves the others' callers over. (review round 1) `ModelRows`' notification request uses `REQUEST_NOTIFICATIONS` too (it had its own constant 2).

### Cloud rows (PR 2's rules, PR 6's code)

- **`providerRow(task, title)`**: a choice row of `task.providers` by label, icon `ic_sym_dns`; current = `cloudTarget(task).provider`; no provider → nothing checked, subtitle "Not set". A pick writes `task.providerPref = provider.prefValue` inside `forgettingStaleThinkingLevel(task)`.
- **`modelRow(task, title)`**: icon `ic_sym_memory`; subtitle the current model, or "Not set" with no provider; a tap opens `pickModel`.
- **`pickModel(task, title)`**: with no provider, no dialog; a toast says "Pick a provider first." (PR 2's text; if PR 2 merged another presentation, keep PR 2's). Otherwise a dialog titled "`title` (`provider label`)", tag `model`, the field as its draft:
  - a single-line "Model ID" field with placeholder `provider/model` for OpenRouter, else `model`, holding the current model;
  - a status line under it (polite accessibility live region, new, so TalkBack announces the outcome), then a list of model IDs, 300 dp tall where the dialog has the room and only as tall as the dialog offers otherwise (review round 2: a fixed 300 dp was cut off in landscape, like the built-in prompt view in round 1);
  - the list starts with the presets and the status follows `modelListSource(target, task)`: `PresetsOnly` → no status; `Unavailable(...)` → PR 2's message (presets stay, except for no provider); `Fetch` → "Loading models from `provider`…" (`loading_models`), then the fetched list replaces the presets and the status hides, or the status says "Couldn't load the model list (`message`). Enter a model ID." (`model_list_load_failed`; `model_list_empty` when the list came back empty). A result that arrives after the screen is destroyed is ignored;
  - the list filters only once the field was edited (so the full list shows when the dialog opens): case-insensitive substring, and no match shows the whole list. Tapping an ID puts it in the field, caret at the end;
  - **Save**: the trimmed field, or the provider's default when blank, written to `task.modelPref(provider)`. **Default**: removes that pref. **Cancel**. Save and Default go through `forgettingStaleThinkingLevel(task)` and then refresh.
- **`forgettingStaleThinkingLevel(task, change)`**: for `POST_PROCESSING` only, the cleanup target before and after `change`; if the provider or the model differs, `gemini_thinking_level` is removed (a level picked for one model must not carry over to another). Every write of the cleanup provider or model, in the settings and in the assistant, goes through it.
- **`geminiThinkingRow()`**: "Gemini thinking", icon `ic_sym_auto_awesome`. Visible only while the cleanup provider is Gemini and `PostProcessor.geminiThinkingLevels(model)` isn't empty. Subtitle: `geminiThinkingLabel` of the resolved level (`resolveGeminiThinkingLevel(model, geminiThinkingLevel())`). The dialog (untagged) offers only that model's levels with their labels, the resolved one checked. Picking the model's lowest level **removes** the pref (the lowest is the default; nothing is stored for it); another level stores its name. Then close and refresh.

### Advanced screen

Title "Advanced". Rows, in order, with their texts (unchanged unless marked new):

- Header "Local models".
- **CPU threads** (icon `ic_sym_memory`). Subtitle: the label of the shown count among `threadChoices`. Tap: single-choice dialog (untagged) titled "CPU threads" with `threadChoices(cores, clusterSize, threadChoiceDefault(cores))`, the shown count checked; a pick writes `threadsToStore(...)` when it isn't null; close; refresh. No reload call.
- Note: "More threads transcribe faster but use more battery."
- Cap note, shown only while a cluster is selected and the shown count is below the saved one: `cluster_thread_cap` with "`n` core(s)" of the cluster, "`n` thread(s)" shown, and the saved count ("1 core", "2 cores"; never "1 cores").
- **CPU cores** (icon `ic_sym_memory`): choices "Automatic" (`auto`) then each detected cluster's index with its label. A stored value that isn't among them shows as Automatic. A pick writes `cpu_cluster`. Shown, with its note, only when the phone has 2 or more clusters. Note: "Automatic lets Android spread transcription over all cores. Little cores use less battery but transcribe slower; big cores are fastest."
- **Free model memory when idle** (icon `ic_sym_memory_alt`): 0, 2, 5, 15, 30 → "Never", "After `n` minutes". Note: "Large models use several hundred MB while loaded, which makes Android more likely to stop the service. Once freed, the model loads again while you speak; the first dictation after a pause can take a few seconds longer. Sleep time counts. Budgie frees the model when the phone next wakes, and it doesn't wake the phone for this."
- **Free the model when the screen turns off** (switch, `release_on_screen_off`, icon `ic_sym_lock`): "Saves memory while the phone is locked. The next dictation loads it again and can take a few seconds longer."
- **Load the model at the first dictation** (switch, `lazy_model_load`, icon `ic_sym_rocket_launch`): "Saves memory after the phone starts until you first dictate; that dictation takes a few seconds longer". Turning it off now loads the model at once in offline mode (§7.4).
- **Transcribe while you speak** (switch, `live_transcription`, icon `ic_sym_speed`): "Each part is transcribed after a pause while you keep talking, so the text is ready sooner. Needs "Trim silence"." Disabled and drawn at 38 % opacity while `trim_silence` is off (it does nothing then).
- Header "Audio".
- **Trim silence** (switch, icon `ic_sym_content_cut`): "Cuts pauses before transcribing: faster, cheaper, and fewer invented words".
- **Clean up audio** (switch, `clean_audio`, icon `ic_sym_tune`): "Filters out low rumble and evens out the volume before transcribing".
- **Recording limit** (icon `ic_sym_timer`): 0, 2, 5, 10, 20, 30 → "Off", "`n` minutes". Note: "A recording stops and is transcribed after this long, with a warning 30 seconds before. OpenAI accepts about 13 minutes of audio."
- **Microphone source** (icon `ic_sym_mic`): "Speech recognition (recommended)" (`voice_recognition`), "Standard microphone" (`mic`). Note: "Try "Standard microphone" if recordings are too quiet on your phone."

The cluster layout is read once per screen (`CpuLayout.clusters()`), and the selected cluster's usable cores once per refresh (it reads `/proc/self/status`). The core count is `availableProcessors()`.

### Button & insertion screen

Title "Button & insertion".
- Header "Button".
- **Show the button** (icon `ic_sym_touch_app`): "Only while typing in a text field" (`keyboard`), "Always" (`always`). Note: "The button shows while a text field is focused, even if you close the keyboard. It never shows over password fields or on the lock screen. While recording, transcribing or offering a retry, it stays visible. If it never shows in an app, choose "Always"."
- **Vibrate** (switch, `haptics`, icon `ic_sym_vibration`): "Click when recording starts and stops, double pulse for AI cleanup, long buzz when discarding. Battery Saver mutes it." While Battery Saver is on (`PowerManager.isPowerSaveMode`), the subtitle is instead: "Muted while Battery Saver is on: Android silences app vibrations to save battery. Turn Battery Saver off to feel the clicks again." **Kept**: Android mutes app vibrations, including Budgie's accessibility-usage ones, under Battery Saver; without the note the switch looks broken. **New (§7.7):** while the screen is resumed it listens for `ACTION_POWER_SAVE_MODE_CHANGED` and refreshes, so toggling Battery Saver from the shade updates the text.
- **Glowing screen edge** (switch, `edge_glow`, icon `ic_sym_crop_free`): "While recording, the screen edges glow red (purple with AI cleanup), so you see it even when your thumb covers the button".
  (after 2.2.0) A choice row replaces the switch on "Button and hot bar": Off, Thin (14 dp), Wide (32 dp). Off writes `edge_glow` false and keeps `edge_glow_width_dp`. Thin and Wide write `edge_glow` true and the width. `edge_glow` keeps its meaning (glow on or off), so a glow that was on reads as Thin.
- **Keep the screen on while dictating** (switch, `keep_screen_on`, icon `ic_sym_brightness_high`): "The screen doesn't time out while you speak or the text is transcribed".
- **Cancel when the screen turns off** (switch, `cancel_on_screen_off`, icon `ic_sym_lock`): "Discards the recording, so audio from a pocket isn't transcribed".
- Header "Insertion", then the note, **reworded (§7.5, and PR 1's rules)**: "On Android 13 and later, Budgie types the text into the focused field the way a keyboard does. Where that isn't possible, it writes the text at the cursor, and pastes it from the clipboard only as a last resort. Copied text is marked sensitive, so Android hides it in the clipboard preview. If you switch to another app or field while Budgie transcribes, the text is only copied. Text dictated in a password field is never typed or copied."

On the main screen, the row that opens this screen gets the subtitle "When the button shows, vibration, edge glow, screen on and off" (§7.5: it promised "how text is inserted", which the screen only explains).

### The cleanup note on the main screen (§7.1)

The note under "Clean up with AI" follows the mode and is updated by a refresher: "A language model fixes punctuation, grammar and recognition errors. " followed by `Prefs.cleanupHint(mode)`. After it, a second note is `CleanupPrompts.DISCLAIMER`: a third-party model can return incomplete, incorrect, or unexpected text. The mode hint:
- `hold` (and any unknown value): "Tap the button for a plain dictation; hold it to dictate with cleanup (the button turns purple)."
- `always`: "Every dictation is cleaned up (the button turns purple). To skip cleanup once, hold the button and slide onto the crossed-out sparkle."
- `never`: "Dictations are inserted as recognized, without cleanup."

PR 7 uses the same `cleanupHint` for the assistant's mode choices and its last page (§6.3), so the wording is shared.

### Accessibility disclosure (`AccessibilityDisclosure`)

The prominent disclosure Google Play requires before an app that isn't an accessibility tool sends the user to turn its accessibility service on.
- `hasConsent(context)`, `giveConsent(context)`, and new `revokeConsent(context)` (for PR 7's "I agree" box, §6.7) read and write `accessibility_consent`; (review round 1) `hasConsent(prefs)` reads it from prefs the caller already holds (`PackageReplacedReceiver`, tests), so the pref is read only here (never backed up, so a restored install sees the disclosure again).
- **`open(activity, show)`: `show` is required (§6.7).** With consent, it opens the accessibility settings directly. Otherwise it builds the dialog: title "Accessibility permission", message `TEXT` (D2), "Agree and continue" (gives consent, then opens the settings) and "Not now"; and hands it to `show`. A settings screen passes `{ showDialog(it, DialogTags.DISCLOSURE) }`, so the dialog goes away with the screen and comes back after a rotation. A default `show` that called `dialog.show()` bypassed that and could leak the window.
- `openSettings(activity)` opens `Settings.ACTION_ACCESSIBILITY_SETTINGS`; `openAppInfo(activity)` opens this app's details (where "Allow restricted settings" lives in the ⋮ menu: Android blocks the accessibility permission for apps installed from a file until that is allowed). If the phone has no activity for the intent, a long toast says "Can't open the accessibility settings on this phone" or "Can't open the app info screen on this phone" instead of crashing (1.11).

### Quick Settings tile (`SettingsTileService`)

A tile that opens the settings from anywhere.
- `onStartListening`: if the tile exists (`qsTile` can be null), set it inactive (it is a shortcut, not an on/off switch) and update it.
- `onClick`: start `MainActivity` with `NEW_TASK | CLEAR_TOP` and collapse the shade. Android 14+: `startActivityAndCollapse(PendingIntent)` with request code **0**, `FLAG_IMMUTABLE | FLAG_UPDATE_CURRENT`. (review round 1) The intent carries its own action, `SettingsTileService.ACTION_OPEN_FROM_TILE`: PendingIntents match by `Intent.filterEquals`, which ignores flags, so without it the download notification's intent (also request code 0, also `MainActivity`) could stand in for the tile's and drop `CLEAR_TOP`. `MainActivity` doesn't look at the action. Older: the deprecated `Intent` variant, the only one there (lint suppression with that reason). The update notice uses `UpdateNotice.REQUEST_CODE`, never 0: with the same request code, the tile's `FLAG_UPDATE_CURRENT` replaced the notice's intent and dropped its extra (1.11). (deep review) Since the action, the two intents never match anyway; the separate request code stays as extra safety.
- §6.4 (the tile ends a first-run assistant) is PR 7's fix in `MainActivity.onNewIntent`.

### Cleanup prompts screen (`CleanupPromptsActivity`)

Title "Cleanup prompts". Note: "The selected prompt is used for AI cleanup and for translation. The info button on a built-in prompt shows its text. From there you can copy it to your prompts and edit it."
- Header "Built-in": **Simple** and **Dev** rows (`builtinRow`): title and subtitle from `CleanupPrompts`; on the right an info icon button (`ic_sym_info`, "View `title`") and a radio; a tap on the row selects the prompt (`CleanupPrompts.select`) and refreshes. `DEV_SUBTITLE` becomes "For coding: technical names, symbols and commands" (PR 2's new Dev prompt has no project names).
- Header "Your prompts": one row per saved prompt (`customRow`): the name, the first non-blank line as preview, an edit button (`ic_sym_edit_note`, "Edit `name`"), a delete button (`ic_sym_delete`, "Delete `name`") and a radio; tap selects. With none: note "No saved prompts yet. Add one to reuse it later." Then "Add prompt" ("Name it and write the instructions", `ic_sym_edit_note`).
- Icon buttons use `materialIconButtonStyle`, tinted `colorOnSurfaceVariant`, and keep their content descriptions; the radio is reported on the row (`markCheckable`, radio kind). The selected id is read once per refresh (it parses JSON).
- Built-in view (tag `builtin`, arg `id`): title, the prompt text (selectable, `BodySmall`) in a scroll as tall as the text, at most 360 dp and at most what the dialog has room for (review round 1: a fixed 360 dp was cut off in landscape and split screen); "Copy to your prompts" opens the edit dialog prefilled with `CleanupPrompts.copyName(id, saved)` and the text; "Close".
- Edit dialog (tag `prompt`, arg `id`, absent for a new prompt; drafts: name, prompt): "Add prompt" or "Edit prompt"; "Name" (placeholder "Meeting notes", one line) and "Prompt" (multi-line, at least 4 lines, text from the top). Save keeps the dialog open with a toast "Enter a name" or "Enter a prompt" when that one is blank after trimming; otherwise `upsert` (a new prompt via `newPrompt`), close, rebuild keeping the position. Reopened with an id that no longer exists: nothing.
- Delete (untagged): "Delete `name`?", "This prompt is removed from the list. If it is selected, Simple cleanup is used instead." → `delete`, rebuild keeping the position.

### Vocabulary screen (`VocabularyActivity`)

Title "Vocabulary". Note: "Each row is the spelling you want. Heard spellings are replaced with that term, as whole words. AI cleanup is also told the terms. A name like iPhone is fixed when only the capitals differ."
- With entries: a "Filter" field (placeholder "Claude", one line, 16/8 dp margins) whose text survives a rebuild; rows whose term or heard spellings don't contain it (case-insensitive) are hidden, and "No words match this filter." shows when none match. Rows are built once per screen; the filter only hides and shows them (500 entries scroll smoothly).
- Without: "No words yet. Add a name or a word you want spelled your way."
- Each row: the term; subtitle "Heard as: a, b" or "Spell this way"; a delete icon button ("Delete `term`") → untagged confirm "Delete `term`?" → `Vocabulary.removeEntry(raw, index)`, rebuild keeping the position. Tap → edit dialog.
- "Add word" ("Correct spelling, and what the transcript says instead", `ic_sym_spellcheck`) and "Edit as text" ("Paste or edit the whole list", `ic_sym_edit_note`).
- **`editEntry(index)`** (tag `entry`, arg `index`, `-1` for new; drafts: term, heard): "Add word" or "Edit word"; message "One heard spelling per line. Each one is replaced with the correct spelling."; "Correct spelling" (placeholder "Claude Code", one line) and "Heard as" (placeholder "cloud code\nclawed code", multi-line, no suggestions, at least 3 lines, text from the top). Save: `Vocabulary.editorError(entries, index, term, heardLines)` → toast and keep the dialog open; else `normalizeEntry`, then `appendEntry` or `replaceEntry(raw, index, …)` on the stored text, write, close, rebuild keeping the position. A list edit replaces or removes only that stored line, so comments and entries past `MAX_ENTRIES` stay.
- "Edit as text" (tag `text`, draft: the text): message "One word or name per line. After "=", list what the transcript says instead, separated by commas. Lines that start with # are comments. Only the first `MAX_ENTRIES` words are used."; field "Words and names" (placeholder "Claude Code = cloud code, clawed code\niPhone", multi-line, no suggestions, at least 6 lines); Save writes the trimmed text as the raw pref.

## What changes (by review §)

- **§7.1** The cleanup note follows the mode (`cleanupHint`).
- **§7.2** (preset items) The service reacts to setting changes itself; threads are capped to the cores; role-to-index mapping; the keep-saved rule and the thread choices are pure functions.
- **§7.3** A settings change never loads a model that isn't loaded; a loaded one reloads only if its load key changed.
- **§7.4** Turning lazy load off loads the model at once in offline mode.
- **§7.5** "Button & insertion" subtitle; the Insertion note is true for Android 11–12 and for PR 1's rules.
- **§6.7** `AccessibilityDisclosure.open` requires `show`. `revokeConsent` is added for PR 7.
- **§7.7** The Battery Saver text updates while the screen is open.
- **§7 Minor** Request codes are named constants (same values).
- **Accessibility:** switch and radio rows report their checked state on one stop; the picker's status is a live region.
- **Wording:** `DEV_SUBTITLE`.

## Decisions for the owner

**D1. Typed pref keys (the plan's redesign).**

Today a pref is a `const val` key in `Prefs`, a separate accessor with its default (`haptics() = getBoolean(HAPTICS, true)`), and, for the backup, membership in one of two hand-kept sets in `SettingsBackup`. A new pref touches three places, and nothing checks that they agree.

- **(a) Typed keys, one way to read (recommended).**
  - `sealed class Pref<T>(val key: String, val backup: BackupRule, val type: PrefType)` with `default: T`; (deep review) each subclass passes its type to the constructor instead of overriding a getter. Subclasses: `BooleanPref`, `IntPref` (default may be computed: `num_threads`), `FloatPref`, `StringPref` (non-null, with a default), `OptionalStringPref` (absent = null; writing null removes).
  - Reads `prefs[Prefs.HAPTICS]`, writes `edit { put(Prefs.HAPTICS, true) }`, `remove(Prefs.X)`. The plain accessors (`haptics()`, `trimSilence()`, …) go away; the derived reads above keep their names.
  - `Prefs.declared` lists every declaration (including PR 2's cloud prefs, built from its table). `Prefs.backupRule(key)` gives a key's rule (Yes for an undeclared key). `SettingsBackup.NOT_BACKED_UP` and `PHONE_SPECIFIC` become `val`s derived from it; their contents don't change.
  - `switchRow` and the pref overload of `choiceRow` take the declaration, so a screen can't use another default than the service.
  - A golden test pins every declaration (key, type, default, rule) against the literal table above.
- **(b) Typed keys, plus the named accessors as one-liners over them.** Readers don't change (`haptics()` stays); writers and tests move to the typed form. Less churn, but two ways to read the same pref.
- **(c) No redesign.** Rewrite the constants and accessors as they are, and add the golden test against `NOT_BACKED_UP`/`PHONE_SPECIFIC`. Least churn; the three places stay separate.

**Risks of (a) and (b):**
- *Compatibility.* Every key, type and default stays byte-identical; the golden test and the strict `FakePrefs` (below) catch a typo or a type change, which would crash existing installs with `ClassCastException`.
- *R8.* Nothing is reached by name or reflection; declarations are plain objects in `object Prefs`. No keep rules. The release build checks it.
- *Initialisation order.* In a Kotlin `object`, `declared` must come after the declarations it lists, or it holds nulls; the golden test fails if it does. `num_threads`'s default is computed when read, so `Prefs` doesn't initialise `LocalTranscriber` early.
- *Backup JSON.* Unchanged: `encode` writes the stored values with their runtime types; declarations only classify keys. An old payload restores exactly as today (`PrefsUpgradeTest`), and `onRestore` doesn't change.
- *`FakePrefs`.* Takes string keys or declarations; tests that used `Prefs.X` as a string write `Prefs.X.key` or pass the declaration.
- *Callers.* (a) touches every reader and writer: `WhisperAccessibilityService` (about 30 reads), `MainActivity`, `SetupWizardActivity`, `TranslationSettingsActivity`, `ApiKeysActivity` (PR 2's, consent only if any), `CleanupPrompts`, `ModelDownloader`, `ModelRows`, `DownloadService`, `PackageReplacedReceiver`, `RadialMenu`, `Translation`, `SettingsBackup`, `SettingsBackupAgent`, `BudgieApp`, `CpuPin` callers, and the tests `ButtonPositionTest`, `CloudProviderTest`, `RadialMenuTest`, `SettingsBackupTest`, `SetupStatusTest`, `UpdateNoticeTest`. All mechanical; the compiler finds every one.
- *Other PRs.* PR 2's code keeps string keys for the cloud prefs (its table); unaffected. PRs 3 and 4 merge before this one and are migrated here. PRs 5, 7, 8 and 9 are described against the typed form.

Recommendation: **(a)**. One declaration per pref is the point of the redesign; (b) keeps a second API that would drift again.

**D2. The disclosure text.**

`TEXT` is inherited (its first bullet line is evilknivel's), so it must be reworded to reach zero. It is the text Google Play's prominent-disclosure rule is about, so the owner should read it.

- **(a) New text, more precise (recommended).** It now says that typing detection runs before a tap, and that cleanup and translation send text (not audio) to the provider, which the old text left out:

  ```text
  Budgie uses Android's accessibility service for three things:

  • to put your dictation into the text field you are typing in, after you use the button
  • to notice when a text field takes input or a keyboard is open, so the button can appear only then and never over a password field, and which app is in front, if you pick apps for the button
  • to see which app you are dictating into, so the style, tone and language you pick there can be used there again; only the name of an app you pick them in is saved, on your phone and in your Android backup

  Apart from noticing text fields and the keyboard, it does nothing until you use the button. To place your text at the cursor and check that it arrived, it reads the text of that one field, in memory only. It never logs, saves or sends what your text fields or your screen contain.
  ```
  (Lines joined with `\n`, one blank line between the parts, no trailing newline.)

  Issue 149 (Play build) removed the last two sentences of the approved text: "Your recording goes only where you chose: nowhere in offline mode, to your chosen provider in online mode. AI cleanup and translation send the text, not the recording, to your chosen provider." Play wants the disclosure about the accessibility use only. The setup assistant's offline/online page now says where the recording and the text go, and a note under "Done by" on the Cleanup screen says that the text of a cleaned-up or translated dictation goes to that service, and the recording does not.
- **(b) Same meaning as today, new words only.** No new facts. Smaller visible change, but the disclosure keeps omitting what cleanup sends.

## Lessons kept (decisions made since the fork, with their reasons)

- **The prefs file is `phonewhisper`** and every key keeps its name and type: renaming either wipes or crashes existing installs.
- **One default per pref.** The switch rows read the same declaration as the service (earlier, a switch showed a different default than the service used).
- **Fresh-install seeding first** (`seedInstallThreads`, 1.11): it recognises a fresh install by empty prefs, so it runs before `migratePrefs` writes anything. It also stores `rename_notice_done`, so a fresh install never gets "Budgie was updated. Tap to turn it back on." at its first update.
- **`threadChoiceDefault`** labels the default the install really has: half the cores (at most 4) on installs seeded since 1.11, `DEFAULT_THREADS` before.
- **Key-value backup, not Auto Backup** (1.12.1): Android postpones Auto Backup while an app counts as in the foreground, which an app with an enabled accessibility service always does. API keys, `setup_done` and the consent are never backed up; the thread count, its default flag and the cluster are restored only on the same phone, threads capped to the cores. A restore overlays the backup and keeps this install's other keys, with `commit` (Android ends the process after a restore).
- **Reload only when a setting really changed** (1.11): now decided in one place, the service, by comparing load keys, instead of a check in each screen.
- **Gemini thinking level:** nothing is stored for the model's lowest level, and a picked level is forgotten when the cleanup provider or model changes.
- **Old cleanup switch:** `use_post_processing` on means Always, off means Hold, while `cleanup_mode` is absent.
- **Dialogs** (1.11): every dialog through `showDialog`, dismissed in `onDestroy`; tagged dialogs come back with their drafts; the API key dialog never has a tag.
- **Settings screens do little per frame and per refresh** (1.11): grouping after a layout pass, costly values read once per refresh, Vocabulary rows built once and filtered by visibility.
- **"Transcribe while you speak" is greyed out without "Trim silence"**, which it needs.
- **The Vibrate note under Battery Saver**: Android mutes app vibrations then; the switch would look broken.
- **Settings intents that a phone lacks show a toast**, not a crash (1.11).
- **Tile request code 0, the update notice its own** (1.11).
- **Built-in prompts are stored by id**, so users who picked Dev get PR 2's new text at once.
- **Vocabulary list edits replace only their line**; "Edit as text" saves the raw text.
- **Theme colors only** (`attrColor`), never fixed values, in the settings.

## Performance

- **No model load for a settings change while the model is unloaded (§7.3).** With lazy load on (the default) and idle release, the model is usually unloaded while the user is in the settings; each tap on a thread count, a core choice or a model used to load several hundred MB.
- **One reload for a group of changes.** Requests are merged per main-loop turn, and the model thread compares load keys, so a second request for the same settings does nothing.
- **Threads never above the core count (§7.2).** More threads than cores only add contention.
- **No extra cost per read.** A typed read is the same in-memory `SharedPreferences` lookup; `declared` is built once.
- The screens keep their per-frame and per-refresh rules (above). The Battery Saver receiver is registered only while the screen is resumed.

## Interface for the tests

Names are a proposal; the implementation agent may refine them, but the tests must keep passing. Everything here is pure Kotlin except where noted, so JVM tests cover it with `FakePrefs`.

**`Prefs.kt`**
- `enum class BackupRule { BACKED_UP, NEVER, SAME_PHONE }`, `enum class PrefType { BOOLEAN, INT, FLOAT, STRING }`.
- `sealed class Pref<T>(val key: String, val backup: BackupRule, val type: PrefType)` (deep review: `type` is a constructor value): `abstract val default: T`, `abstract fun read(prefs: SharedPreferences): T`, `abstract fun write(editor: SharedPreferences.Editor, value: T)`.
- `class BooleanPref(key: String, default: Boolean, backup: BackupRule = BACKED_UP) : Pref<Boolean>`; `class IntPref(key: String, backup: BackupRule = BACKED_UP, defaultOf: () -> Int) : Pref<Int>` (plus a constructor with a fixed `Int`; (tests prep) `IntPref(key: String, fixed: Int, backup: BackupRule = BACKED_UP)`); `class FloatPref(key: String, default: Float, backup: BackupRule = BACKED_UP) : Pref<Float>`; `class StringPref(key: String, default: String, backup: BackupRule = BACKED_UP) : Pref<String>`; `class OptionalStringPref(key: String, backup: BackupRule = BACKED_UP) : Pref<String?>` (default null; writing null removes). (review round 1) Each read is one getter call with the default (`getInt(key, default)`), never `contains` and then a get: a key removed in between would read as 0.
- `operator fun <T> SharedPreferences.get(pref: Pref<T>): T`; `fun <T> SharedPreferences.Editor.put(pref: Pref<T>, value: T): SharedPreferences.Editor`; `fun SharedPreferences.Editor.remove(pref: Pref<*>): SharedPreferences.Editor`.
- `object Prefs`:
  - `FILE = "phonewhisper"`; `of(ctx: Context): SharedPreferences`.
  - One declaration per row of the table, named as today's constants: `USE_LOCAL`, `MODEL_NAME`, `LANGUAGE`, `VOCABULARY`, `POST_PROCESSING_PROMPT`, `CUSTOM_POST_PROCESSING_PROMPT`, `CUSTOM_CLEANUP_PROMPTS`, `CUSTOM_CLEANUP_PROMPTS_UNREADABLE`, `SELECTED_CLEANUP_PROMPT`, `OVERLAY_MODE`, `CANCEL_ON_SCREEN_OFF`, `HAPTICS`, `EDGE_GLOW`, `KEEP_SCREEN_ON`, `TRIM_SILENCE`, `CLEAN_AUDIO`, `LIVE_TRANSCRIPTION`, `NUM_THREADS`, `INSTALL_THREAD_DEFAULT`, `CPU_CLUSTER`, `MAX_RECORDING_MINUTES`, `IDLE_RELEASE_MINUTES`, `RELEASE_ON_SCREEN_OFF`, `LAZY_MODEL_LOAD`, `MIC_SOURCE`, `GEMINI_THINKING_LEVEL`, `CLEANUP_MODE`, `USE_POST_PROCESSING`, `TRANSLATION_LANGUAGES`, `SETUP_DONE`, `ACCESSIBILITY_CONSENT`, `RENAME_NOTICE_DONE`, `BUTTON_RIGHT_EDGE_PORTRAIT`, `BUTTON_RIGHT_EDGE_LANDSCAPE`, `BUTTON_Y_PORTRAIT`, `BUTTON_Y_LANDSCAPE`.
  - `val declared: List<Pref<*>>` (the above plus the cloud prefs); `fun backupRule(key: String): BackupRule`.
  - Value constants as today: `OVERLAY_ALWAYS = "always"`, `OVERLAY_KEYBOARD = "keyboard"`, `MIC_VOICE_RECOGNITION = "voice_recognition"`, `MIC_RAW = "mic"`, `CLEANUP_NEVER/ALWAYS/HOLD`, `MAX_RECORDING_CHOICES = [0, 2, 5, 10, 20, 30]`, `IDLE_RELEASE_CHOICES = [0, 2, 5, 15, 30]`, `CLEANUP_CHOICES` (hold "Only when I hold the button", always "Always", never "Never", in that order), `LANGUAGES: List<Pair<String, String>>` ("" "Detect automatically", then en English, de German, fr French, es Spanish, it Italian, nl Dutch, pl Polish, pt Portuguese, cs Czech, sv Swedish, da Danish, fi Finnish, hu Hungarian, ro Romanian, el Greek, uk Ukrainian, ru Russian, tr Turkish, ar Arabic, hi Hindi, zh Chinese, ja Japanese, ko Korean, in that order).
  - Derived: `SharedPreferences.cleanupMode(): String`, `geminiThinkingLevel(): String?`, `overlayKeyboardOnly(): Boolean`, `translationLanguages(): List<String>`, `buttonPosition(landscape: Boolean): ButtonPosition`, `Editor.putButtonPosition(landscape, position)`, `threadChoiceDefault(cores: Int): Int`, `seedInstallThreads(cores: Int = availableProcessors())`; `data class ButtonPosition(val rightEdge: Boolean, val yFraction: Float)`.
  - `fun cleanupHint(mode: String): String`; `fun startUp(prefs: SharedPreferences, cores: Int)`.
  - (tests prep) The old plain accessors (`useLocal()`, `modelName()`, `language()`, `cancelOnScreenOff()`, `haptics()`, `edgeGlow()`, `keepScreenOn()`, `trimSilence()`, `cleanAudio()`, `liveTranscription()`, `numThreads()`, `cpuCluster()`, `idleReleaseMinutes()`, `releaseOnScreenOff()`, `lazyModelLoad()`, `maxRecordingMinutes()`, `micSource()`) are kept as `TODO("PR 6")` stubs only so callers outside this PR's files compile. Under D1 (a) they go: move their callers to `prefs[Prefs.X]`, then delete them. No test calls them.

(Under D1 (b), the plain accessors exist as well; under (c), the declarations are `const val` keys with the accessors and a separate `backupRule`. The tests below are written against (a) and adapt by name only.)

**`ModelSettings.kt`**
- `val MODEL_SETTING_KEYS: Set<String>` = `use_local`, `model_name`, `num_threads`, `cpu_cluster`, `language`, `lazy_model_load`.
- `data class ModelSyncRequest(val allowLoad: Boolean)`; `fun modelSyncRequest(key: String?, useLocal: Boolean, lazyLoad: Boolean): ModelSyncRequest?`; `fun ModelSyncRequest?.merge(other: ModelSyncRequest?): ModelSyncRequest?`.
- `data class ModelLoadKey(val model: String, val threads: Int, val cluster: String, val language: String)`.
- (review round 2) `fun modelLoadKey(model: String, storedThreads: Int, cores: Int, cluster: String, language: String): ModelLoadKey`: the stored thread count clamped to 1..`cores`, never the cluster cap (review round 1).
- `fun needsReload(loaded: ModelLoadKey, loadedIsWhisper: Boolean, wanted: ModelLoadKey): Boolean`.
- `enum class ModelSyncAction { NONE, LOAD, RELOAD, UNLOAD }`; `fun modelSyncAction(useLocal: Boolean, loaded: ModelLoadKey?, loadedIsWhisper: Boolean, wanted: ModelLoadKey?, allowLoad: Boolean): ModelSyncAction`.
- In the service (Android, phone-checked): `fun loadSelectedModelNow()` (public, replaces `reloadModel()` for outside callers).
- (tests prep) Pinned where the description left it open: with nothing loaded, `LOAD` also needs `wanted != null` (no installed model gives `NONE`, even with `allowLoad`); a loaded model with `wanted == null` gives `UNLOAD` in local mode. A null key gives `ModelSyncRequest(useLocal && !lazyLoad)`, the same as `use_local` and `lazy_model_load`; the other model keys give `allowLoad = false` whatever the mode.

**`CpuClusters.kt`**
- `fun cappedThreads(requested: Int, cores: Int, clusterSize: Int?): Int` (gains `cores`; callers and existing tests updated). (tests prep) Clamp to `1..max(cores, 1)`, then to `clusterSize` when it is above 0 (a cluster of 0 usable cores is ignored). `shownThreads` already calls it and must equal it for every stored count.
- `fun threadsToStore(picked: Int, stored: Int, cores: Int, clusterSize: Int?): Int?`. (tests prep) The saved count is `stored` clamped to `1..cores`; null (write nothing) when a cluster is set, `picked` equals the shown count and the saved count is higher, or when `picked` equals the saved count; else `picked`.
- `fun threadChoices(cores: Int, clusterSize: Int?, default: Int): List<Pair<Int, String>>`. (tests prep) `1..threadChoiceMax(cores, clusterSize)`, labelled "`n` of `max`"; without a cluster the default reads "`n` of `cores` (default)"; with a cluster no row says default.
- `enum class CpuRole { LITTLE, MID, BIG }`; `fun role(index: Int, count: Int): CpuRole?`; `fun choiceFor(role: CpuRole?, clusters: List<CpuCluster>): String`. (tests prep) `CpuRole` is top-level. `role`: null below 2 clusters, else index 0 LITTLE, the last BIG, the rest MID. `choiceFor`: Automatic (`"auto"`) for a null role or fewer than 2 clusters; LITTLE the first cluster's index, BIG the last's; MID the cluster at `size / 2` with 3 or more clusters, Automatic with 2.

**`SettingsLayout.kt`**
- `data class RowShape(val first: Boolean, val last: Boolean)`; `fun rowShapes(items: List<Any?>): List<RowShape?>` (null items are group breaks and give null; consecutive breaks count as one; a row's shape is first/last within its run).
- `object DialogTags { MODEL = "model"; BUILTIN = "builtin"; PROMPT = "prompt"; ENTRY = "entry"; TEXT = "text"; DISCLOSURE = "disclosure"; ADDRESS = "address" }` (deep review: `ApiKeysActivity` uses `ADDRESS` for its address dialog instead of a constant of its own) and the argument keys `ARG_TASK = "task"`, `ARG_TITLE = "title"`, `ARG_ID = "id"`, `ARG_INDEX = "index"`.
- `object DialogState { KEY_TAG = "dialog"; KEY_ARGS = "dialog_args"; KEY_DRAFTS = "dialog_drafts"; MAX_DRAFT_CHARS = 100_000; fun draftsFit(texts: List<String>): Boolean }` (true when the lengths together are at most the limit).
- (tests prep) `enum class CheckableKind { SWITCH, RADIO }` here, for `SettingsScreen.markCheckable(row: View, kind: CheckableKind, checked: Boolean)`.
- (tests prep) `SettingsScreen`'s request codes are named in its `companion object Layout`: `REQUEST_MIC_ON_LAUNCH = 1`, `REQUEST_NOTIFICATIONS = 2`, `REQUEST_LOCAL_NETWORK = 3`, `REQUEST_MIC_ROW = 4` (same values as before; `SettingsLayoutTest` pins them). The screens build in `open fun buildScreen(savedInstanceState: Bundle?)`, which `SettingsScreen.onCreate` calls, so no subclass keeps the old `onCreate` lines.

**`AccessibilityDisclosure`**: `TEXT` (D2), `hasConsent`, `giveConsent`, `revokeConsent`, `open(activity, show)`, `openSettings`, `openAppInfo`. (tests prep) `hasConsent(context: Context)`, `giveConsent(context: Context)`, `revokeConsent(context: Context)`; `CONSENT_PREF` is gone (callers use `Prefs.ACCESSIBILITY_CONSENT`). `AccessibilityDisclosureTest` pins `TEXT` exactly: D2 (a), lines joined with `\n`, one blank line between the parts, no trailing newline.

**`FakePrefs` (`TestPrefs.kt`)**: `FakePrefs(vararg values: Pair<Any, Any>)`, where a key is a `String` or a `Pref<*>`. It behaves like Android's implementation where tests could notice:
- a getter on a value of another type throws `ClassCastException` (today it returned the default, which hid type mistakes);
- `getStringSet` returns the stored set;
- `putX(key, null)` for strings and sets removes;
- listeners are called after `apply`/`commit`, once per key whose value changed (a write of the same value, or a removal of an absent key, calls nothing), and with `null` after `clear()`;
- `getAll()` returns a copy.

## Tests (JVM)

- **`PrefsTest` (rewritten):**
  - **Golden declarations:** `Prefs.declared` as a literal table (key, type, default, backup rule) equals the table in "The prefs", the cloud prefs included; keys are unique; `num_threads`'s default equals `LocalTranscriber.DEFAULT_THREADS`; the landscape button prefs fall back as described.
  - Every declaration read from empty prefs gives its default; a written value reads back; `OptionalStringPref` written null is absent.
  - `backupRule` of an undeclared key (`idle_timer_mode`, `some_new_key`) is `BACKED_UP`.
  - `FILE == "phonewhisper"`; `LANGUAGES`, `CLEANUP_CHOICES`, `MAX_RECORDING_CHOICES`, `IDLE_RELEASE_CHOICES` against literals.
  - `cleanupMode`: the four legacy cases (on → always, off → hold, absent → hold, `cleanup_mode` wins over the old switch) and an unknown stored value returned unchanged.
  - `geminiThinkingLevel`: " low " → "LOW", "" and absent → null.
  - `overlayKeyboardOnly`: absent and `keyboard` true; `always` and an unknown value false.
  - `cleanupHint` for each mode, and an unknown mode gives the hold text.
  - `seedInstallThreads` and `threadChoiceDefault`: today's cases (fresh install seeded with exactly the three keys; a non-empty install untouched; a second start doesn't seed again; the default label for seeded and older installs).
- **`PrefsUpgradeTest` (new; the plan's upgrade tests):**
  - **A 1.3.0-era install** (`use_post_processing` true, `post_processing_prompt` = `legacy_dev_prompt.txt`, `overlay_mode` `always`, `num_threads` 6, `idle_timer_mode` set, no `cleanup_mode`): after `startUp`, `cleanupMode()` is `always`, the Dev prompt is selected, nothing was seeded, `idle_timer_mode` is untouched, `num_threads` is 6, and the old keys are still there.
  - **An install from before the prompt list** (an active custom prompt and a different `custom_post_processing_prompt`): two saved prompts, the active one selected (the migration's own tests stay in `CleanupPromptsTest`).
  - **A fresh install:** `startUp` seeds the three keys and selects Simple.
  - **`startUp` twice** leaves the same map.
  - **An old backup still restores:** a literal format-1 payload as 1.12.1 writes it (keys of every type and rule, plus an undeclared key) decodes and restores to the expected puts and removes on the same phone and on another phone; and `encode` of a fixed map equals a literal JSON string, byte for byte.
- **`SettingsBackupTest`** (Budgie's; one test added): `NOT_BACKED_UP` and `PHONE_SPECIFIC` equal the literal sets above. (tests prep) A second test checks they equal the `NEVER` and `SAME_PHONE` keys of `Prefs.declared`. The existing tests stay, with `.key` where they used `Prefs` constants as strings.
- **`FakePrefsTest` (new):** each rule in the `FakePrefs` list.
- **`ModelSettingsTest` (new):**
  - `modelSyncRequest`: each model key; `use_local` to true with lazy on and off; `lazy_model_load` to false in local and cloud mode; `lazy_model_load` to true; a null key; an unrelated key gives null; `merge` ORs `allowLoad` and keeps null as "nothing".
  - `needsReload`: each field alone; the language only for Whisper.
  - `modelSyncAction`: every row of the table.
  - A preset-like edit of `num_threads` and `cpu_cluster` in one `FakePrefs` edit produces one merged request (listener calls collected and merged).
- **`CpuClustersTest`** (additions): `cappedThreads` caps to the cores (8 on 6 cores → 6; 0 → 1; cluster below the cores wins); `threadsToStore`: the keep-saved case, `picked == saved`, a plain pick, and Automatic; `threadChoices` labels with and without a cluster; `role` and `choiceFor` for 1, 2, 3 and 4 clusters, and a null role.
- **`SettingsLayoutTest` (new):** `rowShapes` (one row; a run of three; a break in the middle; leading, trailing and doubled breaks); `DialogTags` and `DialogState` literals; `draftsFit` at and over the limit.
- **`CleanupPromptsTest`** (the test "old preset versions become the current presets" rewritten; the other tests in the file are Budgie's and stay): `PostProcessor.migratePrompt` maps the old Dev text (`legacy_dev_prompt.txt`, and `legacy_dev_prompt_rule0.txt` if PR 2's migration covers it) to `DEV_PROMPT`, and each of the four old Simple texts the test pins today (the original; the one with "and the original language: never translate"; the one adding self-corrections and lists; the one adding the question-mark sentence) to `SIMPLE_PROMPT`; a custom text and null pass through; the current Simple text still contains "restarts a phrase", "question mark", "corrects themselves", "numbered" and "bulleted". Each old text is a migration key that must stay byte-exact: it carries a comment saying an older version stored exactly this text, and it is written on lines of a new shape (a list of old texts, joined pieces), so blame attributes the lines to this PR while the strings stay identical. If blame still matches a piece, move that text into a test resource file and allowlist it like `legacy_dev_prompt.txt`.

## Phone checklist

1. **Settings carry over:** install the test APK over a build of `main` with settings changed on every screen (non-default values, a saved prompt, vocabulary, a cluster): everything shows as before.
2. **Backup:** `adb shell bmgr backupnow <package>`, uninstall, reinstall: general settings come back; keys, setup and consent don't; on the same phone the threads and cluster come back.
3. **Model settings with the model unloaded** (offline, lazy load on, before the first dictation): change threads, cores and the model: no load in the log; the next dictation loads once with the new settings.
4. **With the model loaded** (dictate once): change threads: one "Loaded model" line. Change a 6-core phone's threads to its maximum and back: no reload when the stored count clamped to the cores is the same (review round 2). Pick another model: one reload. Change the language with a Whisper model loaded: one reload; with Parakeet: none.
5. **Lazy load:** offline, turn "Load the model at the first dictation" off: the model loads at once. Switch to online: the model is freed. Back to offline (lazy off): it loads.
6. **Download:** download a model to use it: it loads once when done.
7. **Cleanup note:** switch the mode between Hold, Always and Never: the note under it follows.
8. **Button & insertion:** the main-screen subtitle and the Insertion note read as above. Turn Battery Saver on from the shade with the screen open: the Vibrate text changes at once.
9. **Disclosure:** on a fresh install, tap the accessibility row: the disclosure (D2 text) shows; rotate: it stays; "Agree and continue" opens the settings.
10. **Dialogs survive a rotation** with typed text: model picker, prompt editor, built-in view, vocabulary entry, Edit as text. The API key dialog closes instead.
11. **TalkBack:** a switch row is one stop and reads its state; the cleanup prompt rows read "selected"/"not selected" and their info, edit and delete buttons by name; the model picker announces "Loading…" and then the result.
12. **Tile:** opens the settings; after an update notice, the notice still opens the disclosure.
13. **Retry icon:** make a transcription fail (airplane mode, online): the orange button shows the new refresh glyph in black (after 2.2.0; white before).
14. **Advanced:** on a phone with clusters, pick a small cluster: the cap note shows; pick Automatic: the saved count is back.

## Implementation notes

- `scripts/inherited_lines.py` uses `git blame -w -M -C`: a line left with exactly the old text keeps its old attribution. Typical traps: `override fun onCreate(savedInstanceState: Bundle?) {` with `super.onCreate(savedInstanceState)` (use `buildScreen`), `orientation = LinearLayout.HORIZONTAL` / `gravity = Gravity.CENTER_VERTICAL` in the action containers (build them with one shared helper), `minLines = 3`, a row title or subtitle alone on its line (write a row's pref, title and subtitle together), `.setTitle(...)` / `.setNegativeButton("Cancel", null)` chains (one shared builder for single-choice dialogs). The visible texts stay as listed; only the lines change shape.
- Check each file of this PR, and `ic_retry.xml`, with the script before review.
- Only the prefs file name and the old keys are compatibility exceptions, each with a comment.

## Implementation notes (tests prep)

Written while preparing the tests and stubs; for the implementation agent.

**What the stubs leave.** Every body in Scope is `TODO("PR 6")`; signatures follow "Interface for the tests" with the (tests prep) changes above. Already written and final:
- The pref declarations in `Prefs.kt` (keys, types, defaults, backup rules; `NUM_THREADS`'s default reads `LocalTranscriber.DEFAULT_THREADS` when asked), `Prefs.FILE`, the value constants, `MAX_RECORDING_CHOICES`, `IDLE_RELEASE_CHOICES`, `CLEANUP_CHOICES`, `LANGUAGES` and `ButtonPosition`. The golden table in `PrefsTest` pins them. `Prefs.declared` and `backupRule` are stubs: build the cloud part from `CloudProvider.entries` and `CloudTask` (see "The prefs"), and build `declared` so it never holds a declaration that isn't initialised yet (`by lazy`, or after the declarations).
- `RowShape`, `CheckableKind`, `DialogTags` and `DialogState`'s constants (`SettingsLayout.kt`); `ModelSyncRequest`, `ModelLoadKey`, `ModelSyncAction` (`ModelSettings.kt`); `CpuRole`.
- `SettingsScreen.kt`: every row, dialog and lifecycle helper is a stub, in a `companion object Layout` with the request codes. Kept as they were: `addBackgroundSteps` (PR 8 rewrites it; its 12 lines are the only inherited ones left in this PR's files), `askAboutCustomKey` (PR 2's) and `requestLocalNetworkFor` (its `3` now `REQUEST_LOCAL_NETWORK`).
- `ButtonSettingsActivity`, `AdvancedSettingsActivity` and `SettingsTileService` are bodies of stubs only; `CleanupPromptsActivity` and `VocabularyActivity` keep their helpers, with `buildScreen`, `builtinRow`, `customRow` and `editEntry` stubbed. Those classes and `AccessibilityDisclosure` are `internal` and `SettingsScreen`'s constructor `protected` only so their header lines read differently; change that back if you like, as long as the line stays new.

**Changed outside this PR's files, for compiling only.**
- `.key` added where a declaration was used as a string: `CleanupPrompts.kt` (9), `MainActivity.kt` (9), `ModelDownloader.kt` (1), `ModelRows.kt` (1), `PackageReplacedReceiver.kt` (3), `SettingsBackup.kt` (its two sets and the `NUM_THREADS` compare), `SetupWizardActivity.kt` (3), `TranslationSettingsActivity.kt` (1), `WhisperAccessibilityService.kt` (the prefs listener's `when` and `VOCABULARY`); and the tests `CleanupPromptsTest`, `ModelDownloaderTest`, `SettingsBackupTest`, `UpdateNoticeTest`.
- `AccessibilityDisclosure.CONSENT_PREF` became `Prefs.ACCESSIBILITY_CONSENT.key` in `PackageReplacedReceiver` and `SettingsBackup`.
- `WhisperAccessibilityService.transcriptionThreads()` calls `cappedThreads(numThreads, availableProcessors, clusterSize)`.

**Left for you** (the description asks for them; nothing in the stubs does them yet):
- `BudgieApp` still runs `seedInstallThreads` and the migrations one by one: call `Prefs.startUp`.
- `SettingsBackup.NOT_BACKED_UP` and `PHONE_SPECIFIC` are still written-out sets: derive them from `Prefs.declared` (the second `SettingsBackupTest` test checks it, and passes today only because the stub sets happen to match once `declared` works).
- The service's model listener and `loadSelectedModelNow`; the `reloadModel()` calls in `MainActivity`, `SetupWizardActivity`, `ModelRows` and `DownloadService`.
- The old plain accessors (see the Interface); `CleanupPrompts.UNREADABLE_BACKUP` if it moves; `MainActivity`'s `DIALOG_DISCLOSURE` and the Button & insertion subtitle.
- `CleanupPrompts.DEV_SUBTITLE`: the new text. Its test fails on the old text, not on a `TODO`.
- `ic_retry.xml`: the new glyph (phone checklist 13); the script must count it as new too.

**Helpers.** `FakePrefs` (`TestPrefs.kt`) is strict where Android is: a getter of the wrong type throws, listeners run after `apply`/`commit` for changed keys only, `clear` sends null, `getAll` is a copy. It takes `String` or `Pref` keys. `FakePrefsTest` covers it.

**Points the tests pin that the description left open.**
- `modelSyncAction` never loads without a wanted model; see the Interface for the rest of the table and of `modelSyncRequest`.
- `cappedThreads(x, cores = 0, …)` is 1; a cluster size of 0 is ignored; `threadsToStore` compares against the stored count clamped to the cores (12 stored on 8 cores is 8).
- `buttonPosition` clamps the height to 0–1 in both orientations, and falls back field by field (`contains`, not the declared default). `putButtonPosition` writes exactly two keys.
- `seedInstallThreads` writes its three keys in one edit (a listener sees all three each time).
- `geminiThinkingLevel` trims and upper-cases; whitespace alone is none. `overlayKeyboardOnly` is true only for `keyboard` and absent (case matters).
- `startUp` also normalises a custom address that holds a user name and password (`migrateCustomAddress`), and running it twice changes nothing.
- `PrefsUpgradeTest`'s restore cases: on the same phone a backup without `cpu_cluster` removes the local one, and `num_threads` 12 on 8 cores is stored as 8; on another phone (other model) the three phone-specific keys stay as they were. A long and a string set survive the restore.
- The `encode` literal is what the JVM's org.json writes (keys in hash order); Android's order differs. If you change how `encode` builds its JSON, the literal can only change if the content does.

**The identical-line pitfall.** `scripts/inherited_lines.py` blames with `-w -M -C`, so a new line whose text equals an old one is credited to the old commit. While writing the stubs these lines had to change shape: class headers (`class X : SettingsScreen() {`), `override fun onCreate(savedInstanceState: Bundle?) {`, `// --- Rows ---`, `protected fun switchRow(` and `protected fun <T> choiceRow(` alone on a line, `const val X = "…"` (written `const val X: String = "…"`), `"a" to "b"` pairs (written `Pair(…)`), and the test line `assertEquals("my own prompt", …)`. The old Simple prompt texts in `CleanupPromptsTest` are built from joined sentences, so they stay byte-exact while their lines are new. Run the script on a throwaway commit before review.

## Docs

- **CLAUDE.md:** the typed prefs (D1) replace the list of accessors; "Screens call `reloadModel()`…" becomes the listener rule; `loadSelectedModelNow`; the thread cap; `markCheckable`; `DialogTags`; `Prefs.startUp`; the consent pref's new home.
- **CHANGELOG:** settings changes no longer load an unloaded model; turning lazy load off applies at once; the thread count never exceeds the cores; the cleanup note follows the mode; the Insertion note and the screen's summary; the Battery Saver text updates; TalkBack reads switch rows and prompt rows in one stop; the disclosure text (if D2 (a)); the Dev subtitle.
- **README / PRIVACY:** only if D2 (a) changes how the disclosure is quoted there.

## Out of scope / follow-ups

- §7.6 (update notice over the assistant), §6.1–6.6, §6.8–6.9 and the rest of §6.7: PR 7 (it gets `cleanupHint`, `markCheckable` and `revokeConsent` from here).
- §7.8 (old keys never removed): left. `use_post_processing` and the old prompt keys are still read by upgrades and are in old backups; removing them gains nothing.
- The performance-preset dropdown itself: a later PR, built on the functions above.
- ~~Dropping restored values whose type doesn't match the declaration~~: done in review round 1 (see `SettingsBackup.kt` above); `onRestore` itself is unchanged.
- Moving the remaining hard-coded UI strings to `strings.xml` (CONTRIBUTING asks for help with it).
