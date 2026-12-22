# Budgie

<p align="center"><img src="docs/images/budgie.png" width="160" alt="Budgie logo: a budgie on a perch that ends in a microphone, with sound waves at its beak"></p>

**Your voice, typed into any app.** Offline by default. Optional AI cleanup. Your keyboard stays.

Budgie is a free, open-source dictation app for Android. A small floating button sits over the text field. Tap it, speak, and the words go into that field as if you typed them. Recognition runs on the phone by default, so audio stays on the device.

Hold the button to send the transcript to an AI model with your own API key: Claude, Gemini, OpenAI, OpenRouter, or a server you run. There is no Budgie account, subscription, or backend.

Needs Android 11 or later, on a 64-bit ARM phone (`arm64-v8a`).

Budgie is not affiliated with Wispr. Version history: [CHANGELOG.md](CHANGELOG.md).

## Install

1. Download the APK from [GitHub Releases](https://github.com/Oorgalorg/Budgie/releases).
2. Open the APK and install it.
3. If you installed from a file, open **Settings → Apps → Budgie → ⋮ → Allow restricted settings**. Some Android versions show this only after enabling the service fails once ("App was denied access").
4. Open Budgie and follow the setup assistant.

Release APKs use Budgie's release key. Later versions install over earlier ones.

GitHub Actions keeps APKs for 7 days. A push to `main` uploads `budgie-<version>-debug-<commit>.apk` and `budgie-<version>-release-<commit>.apk`. A pull request uploads `budgie-<version>-debug-<commit>.apk` and `budgie-<version>-test-<commit>.apk`. Install the `test` file from a pull request. That file is the smaller build. It is not debuggable. About on a phone shows the commit after you install one.

When the `DEBUG_*` secrets exist, CI signs debug APKs and pull request test APKs with one debug key. Later CI APKs with that key install over earlier ones. If those secrets are absent, each CI job still builds with a new debug key. The release key never signs debug or pull request APKs.

The `main` app ID is `io.github.oorgalorg.budgie`. A pull request APK uses `io.github.oorgalorg.budgie.test`, the launcher name Budgie Test, and a launcher icon with teal background `#0E6B6B` and coral accent `#FF7A59`. The store app keeps the navy `#0F1E34` and yellow `#FDC42C` icon. That test app installs beside `main` or a GitHub Release. Run setup on the test app. Download models again. Turn its accessibility service on. If two buttons appear, turn one service off. Budgie installs next to Phone Whisper. If Phone Whisper is installed, turn off its accessibility service.

### Build from source

Needs JDK 17 and an Android SDK with platform 37. Set `ANDROID_HOME`, or put `sdk.dir` in `local.properties`.

```bash
git clone --recurse-submodules https://github.com/Oorgalorg/Budgie.git && cd Budgie
make build
```

The debug APK is `app/build/outputs/apk/debug/app-debug.apk`. With a phone on ADB, `make adb-install` builds and installs it. That path skips the restricted-settings prompt.

If the repository is already cloned, run `git submodule update --init --recursive` before the build. The native build needs the nine pinned submodules under `third_party/`.

Gradle builds the sherpa-onnx v1.13.8 JNI library from the pinned submodules under `third_party/`. Gradle takes ONNX Runtime 1.32.0 from Maven Central (`com.microsoft.onnxruntime:onnxruntime-android`). The task `extractOnnxRuntime` unpacks the AAR headers and the arm64-v8a library before CMake runs. NDK r27c (`27.2.12479018`) and CMake 3.22.1 exactly (pinned in `app/build.gradle.kts`) are required. Set `ANDROID_HOME` or `sdk.dir` in `local.properties` so the build can find them.

Store listing text, the 512×512 icon, phone screenshots and the changelog for each `versionCode` live in `fastlane/metadata/android/en-US/`. For a new release, add `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt`. Use the integer `versionCode`, not `versionName`. Keep that file at most 500 characters. [docs/fdroid-release.md](docs/fdroid-release.md) describes the clean-tree tag and the APK check against an F-Droid rebuild.

Release builds are reproducible: two clean builds from the same commit produce a byte-identical APK, so F-Droid can verify the published binary.

A signed release APK needs your own keystore:

```bash
RELEASE_KEYSTORE_FILE=/path/to/release.keystore RELEASE_KEYSTORE_PASSWORD=... \
RELEASE_KEY_ALIAS=... RELEASE_KEY_PASSWORD=... ./gradlew assembleRelease
# → app/build/outputs/apk/release/app-release.apk
```

## Setup

The setup assistant walks through:

1. Welcome
2. Microphone permission
3. Offline or online transcription
4. A local model, or a cloud provider and API key
5. Accessibility service, after an explanation and your agreement
6. A last page that lists anything still to do

Two optional pages open from the last page: **AI cleanup** (hold, always, or never, and its provider and key) and **Keep running** (the battery settings of your phone maker).

Skip the assistant if you prefer. Run it again under **More settings → Setup assistant**.

The status card at the top of the settings says whether Budgie is ready. While something is missing, **Next steps** below it lists each item; tap one to fix it. When the card says **Ready**, open an app, tap a text field, and tap the button.

## Dictate

| Action | Result |
|---|---|
| Tap | Record. Tap again to stop. The button is red while you record. |
| Hold | Record with AI cleanup. The button is purple. |
| Hold, then slide onto the crossed-out sparkle | Skip AI cleanup for this dictation. Cleanup must be Always. The button turns red. The next dictation uses Always again. |
| Hold, then slide onto a language | Dictate and translate. The button shows the language code, for example **ES**. The chips always fit on the screen, also in a corner. |
| Orange button | Transcription failed. Tap to retry. Tap **✕** to discard. |
| Hold while it transcribes | Stop waiting. The recording or transcript stays for a retry. |

The button shows while a text field has focus, including after you close the keyboard. It stays hidden over password fields and on the lock screen. Drag it to either edge. Portrait and landscape keep separate spots.

The budgie on the button sings while you speak, nods while it transcribes, and flaps a wing during cleanup.

A ring grows around the button while you hold it (0.8 s). A click, a double pulse, or a long buzz marks start, cleanup, and discard; a tick marks each chip on the arc. These vibrations also work with touch vibration turned off in Android's settings. Power saving mode mutes them.

TalkBack names the button action in each state and reads the language names on the arc. While the button is idle, TalkBack's actions menu also offers "Dictate and translate into …" for each language on the arc and, when cleanup is Always, "Dictate without AI cleanup".

Add the **Budgie** Quick Settings tile to open settings from the notification shade.

If a server does not answer in time, Budgie stops waiting and offers a retry.

## Insert text

Budgie puts text only into the field and the app where you started. It never writes into a password field, and text you started dictating in a password field is never typed elsewhere or copied.

1. On Android 13 and later, type through the field's input connection, like a keyboard.
2. Else, write at a known cursor, then read the field back.
3. Else, copy to the clipboard (marked sensitive) and paste, with the app's standard paste or an action labelled exactly "Paste".

If you switch apps or fields while Budgie transcribes, the text goes to the clipboard.

Some apps use custom text surfaces or block paste. Then paste the transcript yourself.

**Termux:** the terminal is not a standard text field. Swipe the extra-keys row (`ESC`, `CTRL`, `ALT`, …) to Termux's native text input box and dictate there.

## Transcription

**Offline (default).** Local models use [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx). Audio never leaves the phone. Offline mode never falls back to the cloud.

| Model | Size | Languages | Notes |
|---|---:|---|---|
| Parakeet 110M | 132 MB | English | Best value |
| Moonshine Tiny | 124 MB | English | Fastest |
| Whisper Base | 161 MB | 99 languages | Small, many languages |
| Whisper Small | 375 MB | 99 languages | More accurate Whisper |
| Parakeet 0.6B | 671 MB | 25 European languages | Best quality |
| Parakeet Ultra | 630 MB | 25 European languages | Most accurate |

Tap a model to download it. Tap again to select it. Use the bin icon to delete it. **✕** cancels a download and throws away what it fetched. A download that is interrupted (lost connection, Android stopping it, a full phone) keeps what it fetched, so it can continue: the row shows what went wrong with "Tap to continue", or "Paused at N%" after Budgie restarts, and a tap continues from there. If a damaged file is found, only that file is thrown away and the files already checked stay; the row then says "The download was damaged. Try again." Budgie keeps an unfinished download until 7 days have passed since the last attempt (checked when Budgie starts or its settings open), or until you delete it from the row with the bin icon. Before a download starts, Budgie checks that the phone has room for it. Every file is checked against a pinned SHA-256.

Parakeet detects the spoken language. Whisper and cloud transcription use **Your language** (default: detect).

The English-only Whisper Base of earlier versions stays usable while installed. Budgie no longer offers it for download.

**Online.** OpenAI, OpenRouter, Google Gemini, or your own OpenAI-compatible server over https. Pick the model from the provider list. Transcription and cleanup pick providers separately.

| Provider | Transcription default | Cleanup default |
|---|---|---|
| OpenAI | `gpt-4o-mini-transcribe` | `gpt-4o-mini` |
| OpenRouter | `openai/whisper-large-v3` | `openai/gpt-4o-mini` |
| Anthropic (Claude) | — | `claude-haiku-5-5` |
| Google (Gemini) | `gemini-transcribe-1` | `gemini-3.1-flash-lite` |
| Custom | `whisper-1` | `gpt-4o-mini` |

Claude does cleanup and translation only. Gemini transcribes, cleans up and translates. Create a Claude key in the [Claude Console](https://platform.claude.com). Create a Gemini key in [Google AI Studio](https://aistudio.google.com). The same Gemini key works for transcription and for cleanup. A custom server such as `https://api.groq.com/openai/v1` may omit the key. Put keys under **More settings → API keys**. A saved key never shows again.

On Android 17, a custom server on your home network needs the local-network permission. Budgie asks when you save that address.

**Trim silence** (on by default) cuts pauses with Silero VAD. No speech means nothing is transcribed. Retry sends the untrimmed recording.

**Clean up audio** (on by default) filters rumble at 80 Hz and evens the volume.

**Transcribe while you speak** (on by default, local models) transcribes each pause while you keep talking. Needs silence trim.

**Vocabulary** on the main screen: each row is the spelling you want. You can add several heard spellings for that one word, for example `cloud code` and `clawed code` for `Claude Code`. **Edit as text** pastes a whole list. Replacements run as whole words in one pass, before and after cleanup. Cleanup also gets the spellings. A term whose capitals carry meaning (`iPhone`, `GPT4`) is also fixed when it is only spelled differently. A short all-capitals term such as `US` or `IT` is not, since "us" and "it" are words: give it heard spellings.

**Export** and **Import** on the Vocabulary screen and on the Cleanup prompts screen move those two lists in one JSON file, `budgie-prompts-vocabulary.json`. The file holds vocabulary, custom prompts, and the selected prompt. It does not hold API keys or other settings. Manual Import asks Merge or Replace. Replace warns before it overwrites the lists on this phone. Merge keeps this phone's lists and selected prompt, and adds new rows from the file.

If Google backup is on for this phone, Budgie already saves prompts and vocabulary there. You do not need Export just to keep a backup. Export and Import share these lists between devices. Use them for a manual backup if you do not use Google services. Android backup does not copy API keys. It also does not copy the remembered folder, the automatic-sync switch, or the last file hash.

You can remember a folder such as `Documents/Budgie`. The Folder row shows that folder name, or that no folder is set. Automatic sync stays off until you turn it on. With automatic sync off, Export writes the file into that folder, a tool such as Syncthing can copy it, and Import on the other phone reads that file by hand. Budgie holds no folder watch in that mode. Turn automatic sync on only after the warning: each new file then replaces the lists on this phone, and a local edit is written back to the file. The watch does not poll. Automatic sync runs only while Budgie's accessibility service is on. Turn that service off to stop the watch, auto-write, and auto-load. Settings, Export, and Import still work.

## AI cleanup and translation

A chat model fixes punctuation, grammar, and recognition errors. It keeps your language.

Hold the button for cleanup (default). You can set cleanup to always or never.

**AI cleanup → Cleanup prompt** opens the prompt list. Pick **Simple cleanup** (default), **Dev cleanup**, or a prompt you saved. You can keep several custom prompts and switch between them. The info button on a built-in prompt opens its full text. **Copy to your prompts** in that view puts the text in a custom prompt so you can edit it. Save then uses the custom prompt. Simple cleanup applies spoken corrections (`at five, no wait, six` becomes `at six`) and turns three or more spoken items into a list. Dev cleanup turns "command mode …" into shell commands. Export and Import on that screen use the same prompts-and-vocabulary file as the Vocabulary screen.

**AI cleanup → Gemini thinking** sets how much a Gemini or Gemma model thinks before it answers. The row shows when Gemini is the cleanup and translation provider. The default is the lowest level that model accepts: Minimal for `gemini-3.1-flash-lite`, `gemini-3.5-flash-lite` and the Gemma 4 models, and Low for `gemini-3.8-flash`. On Gemma 4, Minimal turns thinking off. The list offers only the levels the selected model accepts. A typed model ID that is not in the list uses the lowest safe level, and is asked again with Low if it rejects Minimal. An unknown family omits thinking. Medium and High wait longer for the answer (30 s more) and leave room for the thinking. A picked level resets to the default when you change the model or the provider. The Translation screen has the same row.

If cleanup fails or exceeds 8 s plus 1 s per 100 characters, Budgie inserts the raw text. Custom servers keep their own timeouts.

**Translation:** pick up to 6 languages under **AI cleanup → Translation**. The main screen and the Translation screen both pick the cleanup and translation provider and model, including Gemini. A change on one screen changes the other. Hold the button until the ring is full, then slide onto a language. Only languages Budgie can translate into are offered: your own language is left out, and without a cleanup provider only English is, which a multilingual Whisper model translates on the phone. Without a provider and without such a model, picking English shows a message saying what is missing, and the dictation goes on untranslated. The cleanup and translation model translates. A cleanup and translation key is enough even if cleanup is **Never**. When cleanup is **Always**, the arc also shows a crossed-out sparkle. Slide onto that chip to skip cleanup for that dictation. The next dictation uses Always again. Letting go on **+** or **⚙** drops the recording and opens languages or settings.

Without a cleanup and translation provider, only English is offered. An installed Whisper Base or Small translates that dictation offline. Whisper Small is more accurate than Base.

If translation fails, nothing is inserted. Tap to retry the translation.

## Settings

The main screen holds status, setup, transcription (including vocabulary), and AI cleanup (including the cleanup prompt). The Translation screen also picks the cleanup and translation provider and model, including Gemini. Other pages:

| Page | Contents |
|---|---|
| **Vocabulary** | Your words and names. Each row has the correct spelling and the heard spellings that should become that word. Export and Import move vocabulary and custom prompts in one JSON file. |
| **Cleanup prompt** | *Simple cleanup*, *Dev cleanup*, or a custom prompt you saved. The info button opens a built-in prompt. **Copy to your prompts** is in that view. Add, edit, and delete custom prompts here. Export and Import use the same file as Vocabulary. |
| **Folder** | Remember a folder for that file. The row shows the folder name, or that no folder is set. Automatic sync is off by default. It runs only while the accessibility service is on. |
| **API keys** | Provider keys and custom server address (https only) |
| **Button & insertion** | When the button shows, vibration, edge glow (off by default), keep screen on (on by default), cancel on screen off |
| **Advanced** | CPU threads (a fresh install uses half the cores, at least 1 and at most 4), CPU cores (Automatic, or one detected cluster: little cores save battery, big cores are fastest), idle unload (default 5 min; sleep time counts, and the phone is not woken), live transcription (default on), silence trim, audio cleanup, recording limit (default 10 min), microphone source |
| **Keep running** | Maker battery settings |
| **About** | Installed version. Builds from GitHub Actions also show the commit. Opens this repository. |

Advanced also has screen-off unload (default off) and lazy load (default on). Idle time always counts sleep. A recording at the limit warns 30 s before, then stops and transcribes. **CPU cores** stays hidden when the app cannot read a core layout. A cluster choice can make transcription slower.

Android backup saves general settings, including vocabulary and custom cleanup prompts. A reinstall or a new phone restores those settings automatically. The backup does not include API keys or downloaded models. Enter the API keys again after a reinstall. Download local models again. The setup assistant and the accessibility notice run again, starting from the restored choices. The thread count and the CPU cluster come back only when the device model and the core count both match the phone that made the backup. Restore then caps the thread count to this phone's cores. On another phone, that phone keeps its own values.

Two phones that already have Budgie do not stay in step through Android backup. Use the prompts-and-vocabulary file for that. The remembered folder, the automatic-sync switch, and the last file hash stay on this phone.

## Keep the service running

Many phone makers stop background apps. After **clear all** in recent apps, Android restarts the accessibility service only if the maker allows a restart. Otherwise settings show Budgie as not working until you turn the service off and on.

**Keep running** opens the screens for your maker:

| Maker | Allow |
|---|---|
| Xiaomi, Redmi, POCO | Autostart; battery "No restrictions"; lock in recent apps |
| Samsung | Battery "Unrestricted"; Never auto sleeping apps; keep open in recent apps |
| Huawei, Honor | Manual app launch; battery optimization off; lock in recent apps |
| OPPO, OnePlus, realme | Auto launch; background activity; lock in recent apps |
| vivo, iQOO | Auto start; high background power; lock in recent apps |
| ASUS | Auto start; battery "Unrestricted" |
| Meizu, Tecno, Infinix, itel | Background or auto start; battery "Unrestricted"; lock in recent apps |
| Other | Battery "Unrestricted" |

Maker screens change between versions. If one does not open, Budgie tries the next screen it knows, ending at app info. If a screen opens without the setting, search the phone's settings for its name. [dontkillmyapp.com](https://dontkillmyapp.com) has details.

## Accessibility

Budgie uses the accessibility service to insert text into the focused field and to know when a field takes input. It does not replace your keyboard. It does not log field contents. It acts after you tap the button.

To place the text and check that it arrived, it reads that one field in memory only.

## Privacy

- Offline: audio stays on the phone, including when the model is missing or still loading.
- Online: audio goes to the provider you pick, with your key. No speech means nothing is sent unless you tap retry.
- Cleanup and translation: the transcript goes to the chat provider you pick.

There is no backend. Full policy: [PRIVACY.md](PRIVACY.md).

## Limits

- The accessibility permission is required to insert text across apps.
- Some apps block injection or paste, or use custom input surfaces.
- Local models use 124–671 MB on the phone.
- Cloud features need your own API key or server.
- The interface is English only.

## Development

```bash
make build             # debug APK
make test              # unit tests
make integration-test MODELS=/dir WAV=en.wav [WAV_DE=de.wav] [DOWNLOAD=1]
make adb-install       # build + install via ADB
make clean
```

`make integration-test` runs every catalog model through the desktop sherpa-onnx JNI on Linux x64. That desktop build uses sherpa-onnx's own ONNX Runtime. The APK uses Maven Central ONNX Runtime 1.32.0. See [CLAUDE.md](CLAUDE.md).

CI runs unit tests, debug and release builds, and Android Lint on pull requests and on pushes to `main`. A `main` APK is named with the version, debug or release, and the commit. A pull request install APK is named with the version, `test`, and the commit. Documentation-only changes skip CI. A `v*` tag builds a signed GitHub release. See [`.github/workflows/release.yml`](.github/workflows/release.yml) for release signing secrets. Debug signing secrets are `DEBUG_KEYSTORE_BASE64`, `DEBUG_KEYSTORE_PASSWORD`, `DEBUG_KEY_ALIAS`, and `DEBUG_KEY_PASSWORD`.

Architecture: [CLAUDE.md](CLAUDE.md). Changes: [CHANGELOG.md](CHANGELOG.md). Help: [CONTRIBUTING.md](CONTRIBUTING.md). F-Droid checks: [docs/fdroid-release.md](docs/fdroid-release.md).

## Credits

Budgie started as a fork of [Phone Whisper](https://github.com/kafkasl/phone-whisper) by Pol Alvarez, through [evilknivel/phone-whisper](https://github.com/evilknivel/phone-whisper) 1.3.0. The code that came from those projects has since been rewritten from descriptions of what the app does ([docs/rewrite-plan.md](docs/rewrite-plan.md)). The ideas and the design they started are theirs, and are credited here.

- **Pol Alvarez** ([@kafkasl](https://github.com/kafkasl)) created Phone Whisper: the floating button, insertion through the accessibility service, local transcription with sherpa-onnx, and cleanup with prompt presets. [Sponsor him](https://github.com/sponsors/kafkasl) if the app helps you.
- **evilknivel** ([@evilknivel](https://github.com/evilknivel)) built the 1.x fork: OpenRouter and custom servers, more models, the setup assistant, hold-to-clean-up, and translation on the arc. [Buy him a coffee](https://buymeacoffee.com/fmholzo).
- **JagerSprinkles** ([pull requests](https://github.com/Oorgalorg/Budgie/pulls?q=is%3Apr+author%3AJagerSprinkles)) contributed dictation sessions, capture and download fixes, Gemini cleanup, and the size and idle-work reductions.

**Software and models**

| Component | Author | License |
|---|---|---|
| [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) | k2-fsa / Next-gen Kaldi | Apache 2.0 |
| [Silero VAD](https://github.com/snakers4/silero-vad) | Silero Team | MIT |
| Parakeet 110M, Parakeet 0.6B v3 | NVIDIA | CC BY 4.0 |
| [Parakeet Ultra](https://huggingface.co/moondream/parakeet-ultra) | Moondream | CC BY 4.0 |
| [Parakeet Ultra int8](https://huggingface.co/mldecode/parakeet-ultra-onnx-int8) | mldecode | CC BY 4.0 |
| Whisper Base, Whisper Small | OpenAI | Apache 2.0 (weights), MIT (code) |
| Moonshine Tiny | Useful Sensors | MIT |
| sherpa-onnx conversions | Fangjun Kuang ([csukuangfj](https://huggingface.co/csukuangfj)) | as the original models |
| OkHttp, AndroidX, Material Components, Apache Commons Compress | Square, Google, Apache Software Foundation | Apache 2.0 |
| [Material Symbols](https://github.com/google/material-design-icons) | Google | Apache 2.0 |
| Claude (optional, your API key) | Anthropic | [Commercial terms](https://www.anthropic.com/legal/commercial-terms) |
| Gemini (optional, your API key) | Google | [Gemini API terms](https://ai.google.dev/gemini-api/terms) |
| OpenAI API (optional, your API key) | OpenAI | [Services agreement](https://openai.com/policies/services-agreement/) |
| OpenRouter (optional, your API key) | OpenRouter | [Terms of service](https://openrouter.ai/terms) |

Models download from their publishers when you ask. They are not in this repository.

## License

Apache License 2.0, see [LICENSE](LICENSE). Versions up to 1.12.1 contain code from Phone Whisper (copyright Pol Alvarez) and from evilknivel/phone-whisper, under the same license. The Phone Whisper name and logo belong to the original author. The Apache license does not grant trademark rights, so Budgie does not use them.
