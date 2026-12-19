# Budgie

<p align="center"><img src="docs/images/budgie.png" width="160" alt="Budgie logo: a budgie on a perch that ends in a microphone, with sound waves at its beak"></p>

**Your voice, typed into any app. Offline by default, polished by AI when you want it, and your keyboard stays.**

Budgie is a free, open-source alternative to Wispr Flow for Android, built to replace the voice typing in your keyboard (such as Gboard's). A small floating button sits over any app you're typing in. Tap it and speak, and your words land in the text field as if you'd typed them, while you keep using your own keyboard. Speech is recognized on the phone by default, so it works offline and your audio never leaves the device. Hold the button instead, and an AI model tidies up what you said, much like Wispr Flow does: punctuation, the corrections you made mid-sentence, spoken lists. Slide your thumb onto a language, and the text arrives translated.

**Bring your own AI.** AI cleanup uses your own API key: Claude (Anthropic), Gemini (Google), OpenAI, OpenRouter, or a server you run yourself. There is no Budgie account, subscription or backend. With Claude Haiku 5.5, a cleanup costs a small fraction of a cent in API usage.

Budgie is not affiliated with Wispr.

> **Budgie is a fork of a fork.** The app was created by **Pol Alvarez** ([@kafkasl](https://github.com/kafkasl)) as Phone Whisper at [kafkasl/phone-whisper](https://github.com/kafkasl/phone-whisper). **evilknivel** ([evilknivel/phone-whisper](https://github.com/evilknivel/phone-whisper)) added cloud providers, more models, languages, translation and many fixes; Budgie is based on evilknivel's version 1.3.0. Budgie builds on it substantially (see [What Budgie adds](#what-budgie-adds)), so it goes by its own name. Everyone involved is named under [Credits](#credits).

## What Budgie adds

**Ideas from other forks of phone-whisper**, rebuilt here (the authors are named under [Credits](#credits)):
- **Text insertion with fallbacks**, so the text gets in wherever it can:
  1. On Android 13 and later it is **typed like a keyboard** through the field's input connection: at the cursor, keeping formatting and undo, without touching the clipboard. *Idea: SHAREN*
  2. Where that isn't possible, it is **written at the cursor** and read back to confirm it arrived.
  3. Only if both fail is it **pasted from the clipboard**. *Clipboard as the last resort: saltchang*
- **A button that follows the text field**: Android reports when a field starts taking input, so the button appears without polling. *Idea: SGudbrandsson.* It stays when you close the keyboard while the field keeps focus. *Idea: isaacweber613*
- **Vocabulary** for names and jargon, replaced in one pass. *Ideas: SGudbrandsson, saltchang*
- **A smaller download**, with compressed native libraries. *Idea: SGudbrandsson*

**Budgie's own**
- **Claude and Gemini for AI cleanup and translation**, both set up for speed: Claude Haiku 5.5 by default (Claude Sonnet 5.5 offered), or Gemini 3.5 Flash-Lite (Gemini 3.8 Flash offered; Gemini support from JagerSprinkles).
- **Wispr Flow-style cleanup**: the default *Simple cleanup* turns rambling speech into clean text. It applies corrections you make while speaking ("at five, no wait, six" becomes "at six"), turns spoken lists into real lists and drops phrases you restart.
- **Material 3 Expressive design**:
  - Settings and the setup assistant take your wallpaper colors, with Budgie's navy and yellow on phones without them.
  - Large titles shrink as you scroll, settings rows are grouped in rounded cards with icons, and the status sits in a card at the top.
  - The setup assistant has a progress bar and a Back / Next bar.
- **A budgie of its own**:
  - A new icon on the app, the floating button and the Quick Settings tile, which follows your wallpaper colors when themed icons are on.
  - On the button, the budgie sings along while you speak, bobs its head while it transcribes and flaps its wing during AI cleanup.
- **Safer insertion**: text only goes into the app and the field you started dictating in, never into a password field. A cleanup that fails or takes too long inserts the raw text, so you never lose a dictation.
- **Hardening**:
  - Connections are https only, a custom server's too.
  - Settings and API keys are kept out of Android's cloud backup, and a saved key is never shown again.
  - Every model download is checked against a pinned SHA-256, and model folders Budgie doesn't recognize are refused instead of loaded.
  - The build pins its tools: CI actions to exact commits, the Gradle download to its checksum.
  - Targets Android 17.
- **Faster and lighter**:
  - The app is about half the size.
  - It does less in the background between dictations (from JagerSprinkles), and the model is reloaded less often.
  - Idle model memory is freed reliably, also after the screen turns off and in deep sleep.
  - Cloud uploads are streamed instead of copied in memory first.

## Features

**Transcription**
- **Local, on-device** with [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx): Parakeet (110M, 0.6B, Ultra), Whisper (Base, Small) and Moonshine. Audio never leaves the phone, and local mode never falls back to the cloud.
- **Cloud** with OpenAI, [OpenRouter](https://openrouter.ai) (any speech-to-text model there), or your own **OpenAI-compatible server** (Groq, a Whisper server on your computer). The model is selectable per provider, from the provider's live model list.
- **Languages**: Parakeet 0.6B and Ultra understand 25 European languages including German, Whisper 99 languages. A **Your language** setting (default: detect automatically) fixes the spoken language for Whisper and the cloud.
- **Silence trimming** with Silero VAD before transcribing: faster, cheaper, and no invented text for silent stretches. If no speech is detected, nothing is sent; tapping retry sends the untrimmed recording.
- **Audio cleanup**: an 80 Hz high-pass filter removes rumble and handling noise while recording, and the speech is brought to an even level before transcribing (can be switched off).
- **Transcribe while you speak** (local models, off by default): whenever you pause, the part before the pause is already transcribed while you keep talking. After you stop, only the last part is left, so long dictations are ready almost as fast as short ones.

**Vocabulary**
- A list of your own words and names (*Transcription → Vocabulary*), one per line, optionally with what the transcript says instead: `Claude Code = cloud code, clawed code`. Those spellings are replaced with yours, as whole words and in one pass, before and after AI cleanup. AI cleanup is also told your spellings.
- A word whose capitals carry meaning (`iPhone`, `GPT4`) is also fixed when it is only spelled differently; a plain word such as `Will` is left alone.

**AI cleanup (optional)**
- A chat model (Claude via the Anthropic API, Gemini via the Google Gemini API, OpenAI, OpenRouter or your own server) fixes punctuation, grammar and obvious recognition errors. It keeps your language and never translates.
- With **Claude**, the default model is Claude Haiku 5.5 (Claude Sonnet 5.5 is offered too). Budgie sends it the transcript inside tags, with low effort and no extended thinking, to keep it fast.
- With **Gemini**, the default model is `gemini-3.5-flash-lite` (`gemini-3.8-flash` is also a preset). Budgie sends the transcript in tags with low or minimal thinking and keeps the default temperature.
- If the cleanup fails or takes too long (8 s plus 1 s per 100 characters), the raw text is inserted with a note, so you never lose a dictation.
- **Hold the button** to dictate with cleanup, tap it for a plain dictation (default). Cleanup can also be set to *always* or *never*.
- *Simple cleanup* also applies corrections you make while speaking ("at five, no wait, six" becomes "at six") and turns three or more spoken items into a numbered list when the order matters, otherwise a bulleted one.
- Presets: *Simple cleanup* (default), *Dev cleanup* (turns "command mode …" into shell commands), or your own prompt.

**Translation (optional)**
- Speak in your language, insert the text in another one. Pick up to 6 target languages under **AI cleanup → Translation**.
- **Hold** the button until the ring is full: the languages appear on an arc around it. **Slide your thumb** onto one (it lights up, with a tick) and let go. The button shows the language code, e.g. **ES**, while you speak. Letting go near the button is a normal dictation with cleanup.
- Transcription always uses the model from your settings (Parakeet Ultra, say, or the cloud). The **AI cleanup model** then cleans up and translates in one step.
- A key for the cleanup service is enough to translate, even with AI cleanup set to *Never*. The setup assistant picks your cloud transcription service for cleanup too (otherwise it is OpenAI until you pick another), so the key you use for cloud transcription usually already makes that service's cleanup model translate.
- **Without a cleanup provider**, only English is offered: an installed **Whisper Base or Small** translates it offline, for that dictation only. Whisper Small translates noticeably better than Base.
- The arc also has **+** (opens the language list) and **⚙** (opens the settings). Letting go on them drops the recording.

**The button**
- Shows **only while you are typing in a text field** (default) or always. On Android 13 and later Android tells Budgie the moment a field starts or stops taking input, so the button appears with the keyboard, stays when you close the keyboard while the field keeps focus, and needs no polling. It never shows over password fields or on the lock screen. It can be dragged to either edge. Portrait and landscape each remember their own spot, so turning the phone brings it back to where you put it in that orientation. It always stays clear of the status bar and the navigation buttons (also in landscape, where they sit at the side).
- **Tap**: dictate (red while recording). **Hold**: dictate with AI cleanup (purple while recording).
- The budgie on the button sings along while you speak, bobs its head while it transcribes and flaps its wing a little during AI cleanup.
- If transcription fails (no network, wrong key, no credit …), it turns **orange**: tap to retry the same recording (it then goes to the app you are in now), or tap the **✕** next to it to discard it. If a translation fails, the transcript is kept and a tap retries just the translation. A failed AI cleanup inserts the raw text instead.
- Waiting too long for the text? **Hold** the button while it transcribes to stop waiting: the recording (or its transcript) is kept, orange, for a retry. If a server doesn't answer in time, Budgie stops waiting by itself.
- Your thumb covers the button, so the app also tells you without looking: a **ring larger than the button** grows around it while you hold it (purple for AI cleanup, orange for discarding or for no longer waiting; it triggers after 0.8 s), and **different vibrations** mark a normal start (click), a start with AI cleanup (double pulse) and discarding (long buzz); power saving mode mutes them. Optionally the **screen edges glow** red or purple while recording (*Button & insertion → Glowing screen edge*).
- Messages appear above your thumb, above the ring.
- **TalkBack** reads what the button does in each state and offers its tap and hold as actions.
- A **Quick Settings tile** (add *Budgie* in the notification shade's edit mode) opens the settings from anywhere; so does the ⚙ on the arc.
- The screen doesn't time out while you dictate or the text is being transcribed. Turning it off yourself while recording cancels the recording.

**Inserting text**
- On Android 13 and later, Budgie **types the text like a keyboard** through the field's input connection: at the cursor, with formatting and undo intact, and without touching the clipboard.
- Where that isn't possible, it **writes the text at the cursor** (only when the cursor position is known) and reads the field back to check. Only if that fails too is the text **pasted from the clipboard**.
- Only into the focused field, never into another field on the screen, and never into a password field.
- Only into the **app you started dictating in**: if you switch apps while it transcribes, the text is copied to the clipboard instead.
- Copied transcripts are marked sensitive, so Android hides them in the clipboard preview. Budgie doesn't restore your previous clipboard: Android doesn't let a background app read it.

**Models and memory**
- Downloads run in the background with a progress notification, also with the screen off. Every file is checked against a pinned SHA-256.
- Models can be deleted. Files a model doesn't need are removed after installing.
- The model can be unloaded after a few idle minutes (default 5) to save memory. It loads again while you speak the next time.

## Install

### Download the APK

Grab the latest APK from [GitHub Releases](https://github.com/Oorgalorg/Budgie/releases), open it on your phone and install it. Release APKs are signed with Budgie's release key, so later versions install over earlier ones.

Budgie's app ID is `io.github.oorgalorg.budgie`, so it installs next to Phone Whisper. If you have Phone Whisper installed, switch off its accessibility service, otherwise two buttons appear.

Android blocks the accessibility permission for apps installed from a file ("restricted settings"). So first open **Settings → Apps → Budgie → ⋮ → Allow restricted settings**, then enable the service; the setup assistant walks you through it in this order. Some Android versions offer that menu entry only after enabling was refused once ("App was denied access").

### Build from source

Requires JDK 17 and an Android SDK with platform 37 (set `ANDROID_HOME` or `sdk.dir` in `local.properties`).

```bash
git clone https://github.com/Oorgalorg/Budgie.git && cd Budgie
make build
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`. With a phone connected over ADB, `make adb-install` builds and installs it (no restricted-settings prompt this way).

A signed release APK needs your own keystore:

```bash
RELEASE_KEYSTORE_FILE=/path/to/release.keystore RELEASE_KEYSTORE_PASSWORD=... \
RELEASE_KEY_ALIAS=... RELEASE_KEY_PASSWORD=... ./gradlew assembleRelease
# → app/build/outputs/apk/release/app-release.apk
```

## Setup

On first launch a **setup assistant** explains the app and walks you through:

1. the **microphone** permission
2. **offline or online** transcription
3. a **model** (offline; it suggests one for your phone's language and downloads it) or a **cloud service and API key** (online)
4. **AI cleanup**: only when holding the button, always, or never, and the service and key for it
5. the **Accessibility Service**: what it accesses and why, your agreement, then in order: allow restricted settings in App info (for APKs installed from a file) and turn on the service
6. **Keep running**: the settings your phone's maker needs so the service survives battery saving and "clear all" in the recent apps (see [below](#keep-the-service-running))

You can skip it and set everything up yourself, or run it again under **More settings → Setup assistant**.

The **status card** at the top shows what is still missing, for example "Setup needed" with "Missing: accessibility service". When it says "Ready", open any app with a text field and tap the button.

## Settings

The main screen holds status, setup, transcription (mode, your language, models or cloud provider) and AI cleanup (mode, translation languages, service, model, prompt). Everything else is under **More settings**, together with the setup assistant:

| Page | Settings |
|---|---|
| **API keys** | OpenAI, OpenRouter, Anthropic and Gemini keys; address and key of a custom server (https only). Keys are entered in a masked field that never shows the saved key and can't be screenshotted. |
| **Button & insertion** | Show the button only while typing in a text field, or always; vibration; glowing screen edge while recording (off by default); keep the screen on while dictating (on by default); cancel on screen off |
| **Advanced** | CPU threads for local models (default 4); free model memory when idle (never, 2–30 min, default 5); transcribe while you speak (default off); trim silence (default on); clean up audio (high-pass filter and even level, default on); recording limit (off, 2–30 min, default 10; a warning 30 s before, then it stops and transcribes); microphone source (speech recognition or standard microphone) |

At the very bottom, **About** shows the installed version.

## Local models

| Model | Size on device | Languages | Notes |
|---|---:|---|---|
| Parakeet 110M | 132 MB | English | Best value |
| Moonshine Tiny | 124 MB | English | Fastest |
| Whisper Base | 161 MB | 99 languages | Small, many languages |
| Whisper Small | 375 MB | 99 languages | More accurate Whisper |
| Parakeet 0.6B | 671 MB | 25 European languages | Best quality |
| Parakeet Ultra | 630 MB | 25 European languages | Most accurate |

Tap a model to download it (✕ cancels a download), tap it again to select it, and use the bin icon to delete it. Parakeet detects the spoken language itself; Whisper uses the **Your language** setting. The English-only Whisper Base of earlier versions stays usable while installed but is no longer offered.

Most models are downloaded as individual files from Hugging Face (the sherpa-onnx mirrors and [mldecode/parakeet-ultra-onnx-int8](https://huggingface.co/mldecode/parakeet-ultra-onnx-int8)), pinned to a commit. Parakeet 110M comes from the sherpa-onnx release archive. Models live in app storage under `/data/data/io.github.oorgalorg.budgie/files/models/`.

## Cloud providers

| Provider | Transcription default | Cleanup default | Notes |
|---|---|---|---|
| OpenAI | `gpt-4o-mini-transcribe` | `gpt-4o-mini` | Model list loads with your API key |
| OpenRouter | `openai/whisper-large-v3` | `openai/gpt-4o-mini` | Public model list, filterable by typing |
| Anthropic (Claude) | – | `claude-haiku-5-5` | Cleanup and translation only. Create a key in the [Claude Console](https://platform.claude.com). |
| Google (Gemini) | – | `gemini-3.5-flash-lite` | Cleanup and translation only. Create a key in [Google AI Studio](https://aistudio.google.com). |
| Custom | `whisper-1` | `gpt-4o-mini` | Any OpenAI-compatible server over https, e.g. `https://api.groq.com/openai/v1`. Key optional. |

Transcription and cleanup pick their provider separately. Budgie only connects over https. Models that reject `temperature` (OpenAI's reasoning models) are retried without it.

## Why does it need Accessibility?

Budgie uses the Android Accessibility Service to insert dictated text into the focused text field across apps, and to know when a text field takes input (or a keyboard is open) so the button can be shown only then.

It does **not** replace your keyboard, does **not** run background automation, and does **not** log the contents of text fields. It only acts after you tap the button.

## Privacy

- **Local mode**: audio stays on the device, also when the model is missing or still loading.
- **Cloud mode**: audio goes directly from your device to the provider you pick, with your own API key. If no speech is detected, nothing is sent unless you tap retry.
- **Cleanup**: the transcript goes directly to the chat API of the provider you pick.

There is no backend. Full policy: [PRIVACY.md](PRIVACY.md)

## App compatibility

Budgie works best in apps that use standard Android text fields. Some apps use custom text surfaces or block paste; then the transcript stays on the clipboard so you can paste it yourself.

**Termux:** the terminal area is not a standard text field. Swipe the extra keys row (`ESC`, `CTRL`, `ALT`, …) to switch to Termux's native text input box and dictate there.

## Keep the service running

Many phone makers stop apps in the background on top of Android's own battery saving, and "clear all" in the recent apps kills every app that isn't exempt (on Xiaomi: *OneKeyClean*). Android restarts a killed accessibility service only if the phone lets the app start again. Otherwise the accessibility settings show Budgie as not working, and the status says "on, but not running", until you turn the service off and on.

**Setup → Keep running** (also a step of the setup assistant) recognizes the maker and opens the right screens, with a ✓ where the app can read the setting:

| Maker | What to allow |
|---|---|
| Xiaomi, Redmi, POCO (HyperOS, MIUI) | Autostart; Battery saver "No restrictions"; lock the app in the recent apps |
| Samsung (One UI) | Battery "Unrestricted"; add it to *Never sleeping apps* |
| Huawei, Honor | App launch: manage manually (auto-launch, secondary launch, run in background); battery optimization off |
| OPPO, realme, OnePlus (ColorOS) | Auto launch; allow background activity; lock in recent apps |
| vivo, iQOO | Auto start and high background power use; lock in recent apps |
| ASUS, Meizu, Tecno, Infinix | Auto start / background running; battery "Unrestricted" |
| Everything else (Pixel, Motorola, Nokia, …) | Battery "Unrestricted" |

The makers' screens aren't public API and move between system versions; if one doesn't open, the app info opens instead. [dontkillmyapp.com](https://dontkillmyapp.com) has the details for each maker.

## Development

```bash
make build             # debug APK
make test              # unit tests
make integration-test MODELS=/dir WAV=en.wav [WAV_DE=de.wav]   # every catalog model through the real sherpa-onnx JNI (Linux x64)
make adb-install       # build + install via ADB
make clean
```

CI runs the unit tests and builds the APK on every push. Pushing a tag like `v1.0.0` builds a release APK and attaches it to a GitHub release (pre-release for tags with a `-`). To sign releases with a fixed key, set the secrets described in `.github/workflows/release.yml`. [CLAUDE.md](CLAUDE.md) describes the architecture, [CHANGELOG.md](CHANGELOG.md) lists the changes per version, and [CONTRIBUTING.md](CONTRIBUTING.md) explains how to help.

## Current limitations

- Accessibility permission is required for cross-app insertion
- Some apps block paste or text injection, or use custom input surfaces
- Good local models are large (130–670 MB)
- Cloud mode requires your own API key (or your own server)
- The app's interface is English only

## Credits

**Original author**
- **Pol Alvarez** ([@kafkasl](https://github.com/kafkasl)) created Phone Whisper: the idea, the floating push-to-talk button, insertion through the accessibility service, local transcription with sherpa-onnx, the model downloader, cleanup with prompt presets, the settings UI, the logo and the website. If the app saves you time, consider [sponsoring him](https://github.com/sponsors/kafkasl).

**Ideas from pull requests to the original repository**

None of these pull requests were merged here as code. We took their ideas and implemented them our own way; the authors deserve the credit for the ideas and for the problems they found.

| Contributor | Pull requests | What we took from them |
|---|---|---|
| **Renat** | [#8](https://github.com/kafkasl/phone-whisper/pull/8), [#9](https://github.com/kafkasl/phone-whisper/pull/9), [#10](https://github.com/kafkasl/phone-whisper/pull/10), [#11](https://github.com/kafkasl/phone-whisper/pull/11), [#12](https://github.com/kafkasl/phone-whisper/pull/12), [#13](https://github.com/kafkasl/phone-whisper/pull/13) | Show the button only while a keyboard is open; custom transcription API address; inserting without the clipboard; placeholder text in web editors; level meter and cancelling on screen off; retry state with readable error messages |
| **Maxime Borges** | [#19](https://github.com/kafkasl/phone-whisper/pull/19)–[#25](https://github.com/kafkasl/phone-whisper/pull/25) | Direct per-file downloads from Hugging Face instead of slow bz2 archives; downloads in a foreground service; the finding that sherpa-onnx's Whisper default translates into English; correct model sizes; inserting directly while a keyboard is open, and Telegram's placeholder reported as text |
| **ArtificialTruth** | [#16](https://github.com/kafkasl/phone-whisper/pull/16) | Releasing the local model after inactivity and loading it again on demand |
| **Luc Brinkman** ([@lucbrinkman](https://github.com/lucbrinkman)) | [#14](https://github.com/kafkasl/phone-whisper/pull/14) | Proposed an open-source license; the original repository is licensed under Apache 2.0 |

**This fork: evilknivel** ([@evilknivel](https://github.com/evilknivel)), implemented with [Claude Code](https://claude.ai/code). Every idea in this fork that is not credited above comes from evilknivel, among them:
- OpenRouter and custom servers as providers, the live model pickers, separate providers for transcription and cleanup
- Parakeet Ultra and the multilingual Whisper models, the language setting, cleanup that never translates
- the setup assistant, the status line that names what is missing, the settings split into sub-pages, protected API key input
- hold to dictate with AI cleanup, the hold ring in the color of the mode, distinct vibrations, the glowing screen edge, messages above the thumb, the ✕ to discard
- translation by sliding onto a language on the arc, offline English translation with Whisper, the + and ⚙ shortcuts and the Quick Settings tile
- the English and German documentation and the 1.x releases

**Budgie** ([Oorgalorg/Budgie](https://github.com/Oorgalorg/Budgie)), implemented with [Claude Code](https://claude.ai/code), on top of evilknivel's 1.3.0. Ideas taken from other forks of phone-whisper, reimplemented here:
- typing the text through the accessibility service's input connection (Android 13+): SHAREN
- showing the button from the input-method callbacks instead of polling, the vocabulary data model and compressed native libraries: SGudbrandsson
- keeping the button while a field has focus with the keyboard closed: isaacweber613
- single-pass vocabulary replacement and inserting without the clipboard where possible: saltchang
- why the previous clipboard can't be restored on current Android: ingeb0rga

Code contributed to Budgie:
- **JagerSprinkles** ([pull requests](https://github.com/Oorgalorg/Budgie/pulls?q=is%3Apr+author%3AJagerSprinkles)): dictation sessions, so a cancelled dictation can't act later; the recorder's capture session; fixes to the setup assistant, model downloads and the button's touch handling; and the work that halved the app's size and lightened it between dictations

**Software and models used**

| Component | Author | License |
|---|---|---|
| [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) (speech recognition runtime, Kotlin API) | k2-fsa / Next-gen Kaldi | Apache 2.0 |
| [Silero VAD](https://github.com/snakers4/silero-vad) (bundled, silence trimming) | Silero Team | MIT |
| Parakeet 110M, Parakeet 0.6B v3 | NVIDIA | CC BY 4.0 |
| [Parakeet Ultra](https://huggingface.co/moondream/parakeet-ultra) | Moondream (based on NVIDIA Parakeet) | CC BY 4.0 |
| [Parakeet Ultra int8 for sherpa-onnx](https://huggingface.co/mldecode/parakeet-ultra-onnx-int8) | mldecode | CC BY 4.0 |
| Whisper Base, Whisper Small | OpenAI | Apache 2.0 (model weights), MIT (code) |
| Moonshine Tiny | Useful Sensors | MIT |
| sherpa-onnx model conversions on Hugging Face | Fangjun Kuang ([csukuangfj](https://huggingface.co/csukuangfj)) | as the original models |
| OkHttp, AndroidX, Material Components, Apache Commons Compress | Square, Google, Apache Software Foundation | Apache 2.0 |
| [Material Symbols](https://github.com/google/material-design-icons) (settings icons) | Google | Apache 2.0 |
| Claude (optional cleanup, via your own API key) | Anthropic | [Commercial terms](https://www.anthropic.com/legal/commercial-terms) |

The models are downloaded from their publishers at your request and are not part of this repository.

## License

Apache License 2.0, see [LICENSE](LICENSE). Copyright of the original code: Pol Alvarez. The names "Phone Whisper" and the logo belong to the original author; the Apache license does not grant trademark rights, so Budgie doesn't use them.

## Development history

**Original app (March–August 2026, Pol Alvarez, [@kafkasl](https://github.com/kafkasl))**
- MVP: floating overlay button, recording, OpenAI Whisper transcription and insertion through the accessibility service
- Local transcription with sherpa-onnx and a model downloader (Parakeet, Whisper, Moonshine)
- Material 3 settings screen, cleanup with OpenAI chat models and prompt presets, improved insertion fallback, launcher icon, GitHub Pages site, license

**This fork (October 2026, with Claude Code)**
1. **Foundations**: CLAUDE.md, the sherpa-onnx native libraries pinned and committed (`make jni-libs`)
2. **OpenRouter**: separate provider and model choice for transcription and cleanup, with the live model list
3. **Parakeet Ultra**: support for models published as loose files with SHA-256 checks; Ultra added and verified with real recordings
4. **Releases and CI**: release workflow on tags, CI on every push, signing via secrets
5. **Toolchain update**: AGP 9, Gradle 9, Kotlin 2.4, targetSdk 36, sherpa-onnx 1.13.8 (native libs and Kotlin API re-vendored)
6. **Review fixes**: local mode no longer sends audio to the cloud when the model isn't ready; old models are freed; a busy microphone no longer crashes the service; longer network timeouts; text only goes into the focused field; interrupted installs aren't treated as installed; models can be deleted; Whisper Base actually loads; OpenAI model choice; CPU threads setting; protected API key entry
7. **Setup status** that names what is missing and notices a service that is on but not running
8. **Features from the original repo's open pull requests**, reimplemented our own way (see [Credits](#credits)): button only with a keyboard, inserting without the clipboard, level bars, cancel on screen off, retry state with readable errors and a custom API address (ideas by Renat); background and direct Hugging Face downloads and the Whisper language finding (Maxime Borges); freeing the model when idle (ArtificialTruth). Plus silence trimming (VAD), language labels, pruning unused model files, a cleanup prompt that keeps the language, privacy fixes, vibration, microphone source, and settings split into sub-pages
9. **Languages**: language setting for Whisper and the cloud, multilingual Whisper Base and Whisper Small (Whisper had translated German into English with sherpa-onnx's default), complete endings for Whisper Base
10. **Documentation and credits**: complete README, website and privacy policy; credits for the original author and the pull request authors
11. **Setup assistant and hold-to-clean-up**: a first-run assistant for permissions, mode, model or provider, cleanup and the accessibility service (with the disclosure Google Play asks for); holding the button dictates with AI cleanup
12. **Feedback under the thumb**: a hold ring larger than the button, growing in the color of the mode; distinct vibrations; a ✕ next to the orange button to discard; an optional glowing screen edge while recording; messages shown above the thumb
13. **Version 1.0.0**: documentation in English and German, changelog, contribution guide with a call for translators, an About row with the version, and the first release signed with this fork's release key
14. **Translation**: hold the button and slide onto a target language on an arc; the cleanup model translates, or Whisper offline into English without a provider; + and ⚙ on the arc and a Quick Settings tile open the settings
15. **Version 1.1.0**: translation and settings shortcuts as a stable release, and this fork's own app ID `com.evilknivel.phonewhisper`
16. **Version 1.1.1**: the button stays clear of the navigation bar, also in landscape (thanks to feedback from Reddit)
17. **Version 1.2.0**: the screen stays on while dictating, and the button remembers its spot separately for portrait and landscape
18. **Version 1.2.1**: a failed AI cleanup or translation offers a retry instead of inserting the raw text
19. **Version 1.3.0** (evilknivel): local dictations are transcribed in parts while you speak, and *Keep running* walks through the phone maker's settings (Xiaomi Autostart and the like) so "clear all" no longer leaves the accessibility service broken

**Budgie (December 2026, with Claude Code)**
1. **Rename and hardening**: own name and app ID, https only, no cloud backup of settings or keys, SHA-256 check for every model download, compressed native libraries, pinned CI actions
2. **Button follows the text field**: input-method callbacks on Android 13+, kept while a field has focus, never over password fields or the lock screen
3. **Keyboard-style insertion**: commit through the input connection, then set-text at the cursor with a read-back, then the clipboard; only into the app the dictation started in
4. **Version 1.4.0**: vocabulary, Claude as cleanup provider, a deadline for cleanups with the raw text as fallback, and a fix for the idle model release racing a new recording
5. **Version 1.4.1**: *Simple cleanup* handles spoken corrections, lists and restarted phrases
6. **Version 1.4.2**: the budgie icon and the Material 3 Expressive design. A pre-release tried Budgie as the voice input behind Gboard's mic button and was dropped, because Samsung hides the setting that turns it on.
7. **Version 1.4.3**: setup fixes, so example text no longer covers field labels and the keyboard no longer covers the field
8. **Version 1.4.4**: the animated budgie on the button, and the setup assistant keeps its scroll position
9. **Version 1.4.5** (with JagerSprinkles): a cancelled dictation can no longer insert text later, the setup assistant no longer gets lost, and a model download can't start twice
10. **Version 1.4.6** (with JagerSprinkles): the budgie moves visibly at a normal speaking voice, and fixes for the microphone thread, the idle model release and the button's touch handling
11. **Version 1.4.7** (with JagerSprinkles): about half the size, lighter between dictations, and three memory options under Advanced
12. **Version 1.4.8**: hold the button to stop waiting for a transcription, no more dictations stuck on "transcribing" when the connection drops, offline Whisper beyond 30 seconds, and no "null" from an empty cleanup answer
13. **Version 1.5.0**: unknown model folders are refused instead of loaded wrongly, cleaner joins in live transcription (also for Chinese and Japanese), and fewer model reloads
14. **Version 1.6.0**: a recording limit (default 10 minutes), text insertion that a slow app can't freeze, crash fixes, lighter cloud uploads, and model memory freed reliably after screen off and in deep sleep
15. **Version 1.7.0**: targets Android 17; text no longer lands in the wrong field after you switch chats; downloads can be cancelled and leave nothing behind; TalkBack support; a steadier button on the lock screen and after rotation; https-only custom servers
16. **Version 1.8.0**: Google Gemini for AI cleanup and translation, with your own key from Google AI Studio
17. **Version 1.8.1**: no "null" from an empty field in a Claude cleanup reply, and the build checks the Gradle download
18. **Version 1.8.2**: the Vibrate setting says when power saving mode mutes the vibrations, and turning off the system touch vibration no longer mutes them
19. **Version 1.9.0**: "Clean up audio" filters out rumble and evens out the volume before transcribing, and translating with Claude returns the translation instead of the cleaned-up original

## Support

Budgie is a personal fork. If it saves you typing, consider supporting the people it is built on: [Pol Alvarez](https://github.com/sponsors/kafkasl), who created Phone Whisper, and [evilknivel](https://buymeacoffee.com/fmholzo), whose fork Budgie is based on.
