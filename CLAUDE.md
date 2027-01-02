@AGENTS.md
# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Gemini models

Budgie supports Gemini 3.1 and later only. Models older than Gemini 3.1 are unsupported. This includes Gemini 2.5 Flash and `gemini-2.5-flash-lite`. Do not add, test, document, or review work for Gemini models older than 3.1. Ignore mentions of those older models unless the task is to remove them.

## What this is

Budgie is a single-module Android app (Kotlin package and namespace `io.github.oorgalorg.budgie`; app ID `io.github.oorgalorg.budgie` on `main`, tags, and local builds, and `io.github.oorgalorg.budgie.test` when CI sets `BUDGIE_TEST_BUILD=1` on pull requests; minSdk 30, targetSdk 37, compileSdk 37, JDK 17, arm64-v8a only; AGP 9 with its built-in Kotlin, Gradle 9; two product flavors with the same app ID: `foss` for GitHub and F-Droid, `play` for Google Play; a third, `lab`, is an unpublished developer build that saves dictations, [docs/lab.md](docs/lab.md)). It shows a floating push-to-talk overlay button, records audio, trims silence (Silero VAD), transcribes it locally (sherpa-onnx: Parakeet, Whisper, SenseVoice, Canary, Qwen3-ASR, Moonshine) or in the cloud (OpenAI, OpenRouter, Google Gemini, or a custom OpenAI-compatible server), optionally cleans up the text with a chat model from one of those providers, Claude (Anthropic Messages API), or Gemini (Google Gemini API), and inserts the result into the focused text field of whatever app is in the foreground. This repo (AIviary/Budgie) started as a fork of evilknivel/phone-whisper 1.3.0, itself a fork of kafkasl/phone-whisper; the code inherited from both has since been rewritten from written descriptions (docs/rewrite-plan.md, docs/specs/), and CI checks that none of it comes back. Version history lives in CHANGELOG.md.

## Commands

```bash
make build         # ./gradlew assembleFossDebug → app/build/outputs/apk/foss/debug/app-foss-debug.apk
make build-lab     # ./gradlew assembleLabDebug
make test          # ./gradlew testFossDebugUnitTest testPlayDebugUnitTest testLabDebugUnitTest
make integration-test MODELS=/dir WAV=/file.wav   # run every catalog model through the real JNI (Linux x64)
make adb-install   # build + adb install -r
make install       # build + scp the APK to a phone running Termux over SSH and open it there (PHONE_HOST is required, in .env or on the command line; SSH_PORT defaults to 8022)
make push-model MODEL=/path/to/model-dir   # copy a local sherpa-onnx model into the app's files/models/ via adb run-as and mark it installed (only the layouts detectModelConfig knows)
make clean         # ./gradlew clean, then removes build/ (the desktop JNI download) and app/.cxx
python3 scripts/inherited_lines.py           # lines still inherited from phone-whisper or evilknivel, per file (-v FILE... lists them)
python3 scripts/inherited_lines.py --check   # the same, exit 1 if any is left or a file can't be blamed (CI's inherited-lines job); needs the full history
```

Run a single test class or method:

```bash
./gradlew testFossDebugUnitTest --tests 'io.github.oorgalorg.budgie.PostProcessorTest'
./gradlew testFossDebugUnitTest --tests "io.github.oorgalorg.budgie.TranscriberClientTest.a reply's text is the transcript"
```

Read [docs/build.md](docs/build.md) before you change the build, tests, native code, CI, or a release.

## Architecture

Read the linked file before you change that subsystem. Do not use `@` imports for these files: an `@` import loads the file every session.

- Settings and setup: screens, setup assistant, prefs, backup, and restore. [docs/architecture/settings-and-setup.md](docs/architecture/settings-and-setup.md)
- Capture and transcription: `DictationOwner` records, trims silence, and transcribes. [docs/architecture/capture-and-transcription.md](docs/architecture/capture-and-transcription.md)
- Insertion and cloud: insert, cleanup, translation, HTTP, and cloud providers. [docs/architecture/insertion-and-cloud.md](docs/architecture/insertion-and-cloud.md)
- Overlay and Perch: floating button, hold ring, Perch, haptics, and edge glow. [docs/architecture/overlay-and-perch.md](docs/architecture/overlay-and-perch.md)
- Models and downloads: catalog, download, install, `LocalTranscriber`, and sherpa-onnx. [docs/architecture/models-and-downloads.md](docs/architecture/models-and-downloads.md)

## Rules

- Password field: type nothing and copy nothing.
- Logs: show field shape and methods tried; never dictated text or field text.
- API keys: never put them in backups or saved state.
- Local mode never falls back to the cloud.
- Only the `lab` flavor may write a recording or dictated text to storage.
- Accessibility consent is required before the accessibility settings.
- Run `make test` and `make build`.
- After a change to local transcription, the model catalog, or sherpa-onnx, run `make integration-test`.
- Release builds use R8 keep rules. Test a release build on a phone after you add code that JNI or reflection finds by name.
- Merge pull requests with a merge commit. Never squash.
- Run `python3 scripts/inherited_lines.py --check` so inherited fork lines do not come back.

## Pull requests and the project board

- If the PR fixes an issue, put `Closes #<issue number>` in the PR description. Do not add the PR to the project.
- If no issue exists, add the PR to the Budgie project: `gh pr create --project "Budgie"`.
- If adding it to the project fails, say so in your final reply so a person can add it by hand.

## Documentation

README.md, BUILDING.md, PRIVACY.md and CONTRIBUTING.md are in English only (Budgie dropped the upstream German translations). User extras live in [docs/using.md](docs/using.md), [docs/cleanup.md](docs/cleanup.md) and [docs/settings.md](docs/settings.md). Update README.md, PRIVACY.md and CONTRIBUTING.md when user-facing behavior changes, and add user-visible changes to CHANGELOG.md. Update BUILDING.md and [docs/build.md](docs/build.md) when the build, the test commands, CI, native code, or a release change. Update the matching `docs/` file when a user extra changes. Update the matching file under `docs/architecture/` when architecture of that subsystem changes. [docs/fdroid-release.md](docs/fdroid-release.md) describes the clean-tree tag steps, the Fastlane changelog file for each `versionCode`, and the APK verification against an F-Droid rebuild. [docs/beta-release.md](docs/beta-release.md) describes how to publish a beta as a GitHub pre-release from a tag on `main`. Every text a person sees or hears is in `res/values/strings.xml`, with machine translations in `values-<language>/`; code without a `Context` returns a `UiText`. AI prompts, logs, stored values, and model and provider names stay in Kotlin. The rules are in CONTRIBUTING.md under Translations.

## Other directories

- `docs/images/budgie.png` is the README logo. The launcher icon (`ic_launcher_foreground`, `ic_launcher_monochrome` for themed icons) and the button and tile glyph (`ic_budgie`) are vector drawables traced from the icon artwork; the colors are `budgie_navy`, `budgie_yellow` and `budgie_cream`. Pull request builds set `BUDGIE_TEST_BUILD=1` and then use `app/src/testApp/res`: adaptive icon `ic_launcher_test` with teal `#0E6B6B` and coral `#FF7A59`, plus the same monochrome layer for themed icons. Store and `main` builds keep `ic_launcher`.
- `fastlane/metadata/android/en-US/` holds the store listing: `short_description.txt`, `full_description.txt`, `images/icon.png` (512×512), `images/phoneScreenshots/` and `changelogs/<versionCode>.txt`. Add `changelogs/<versionCode>.txt` for every new `versionCode`. The file name is the integer `versionCode`, not `versionName`. Keep the text at most 500 characters. Release builds set `dependenciesInfo.includeInApk` and `includeInBundle` to false so the APK has no dependency metadata block.
- The theme is Material 3 Expressive (`Theme.PhoneWhisper` in `values/themes.xml`). `BudgieApp` applies dynamic (wallpaper) colors; `colors_m3.xml` (light and night) holds the fallback roles, generated from the navy (primary) and yellow (tertiary). Code reads colors through theme attributes (`attrColor(MR.attr.…)`), never fixed values, except the meaning colors of the overlay (recording red and cleanup purple unless the user picked others, retry orange) and the Perch, which is always in Budgie's own colors (`perch_menu`, `budgie_yellow`, `budgie_cream`). `OverlayColors` gives the service the same theme colors; it re-reads them in `onConfigurationChanged`. `ic_sym_*` are Material Symbols Rounded (Apache 2.0) from google/material-design-icons.
- `PRIVACY.md` describes the data flows (local vs. direct to OpenAI/OpenRouter/Anthropic/Gemini/custom server, model downloads, clipboard, Android backup of allowed settings, Android 17 local-network permission, loopback and LAN HTTP, and user CAs for a local resolved address). Keep it in sync if network behavior or backup behavior changes.
