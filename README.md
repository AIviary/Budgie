# Budgie

<p align="center"><img src="docs/images/budgie.png" width="160" alt="Budgie logo: a budgie on a perch that ends in a microphone, with sound waves at its beak"></p>

**Your voice, typed into any app.** Offline by default. Optional AI cleanup. Your keyboard stays.

Budgie is a free, open-source dictation app for Android. A small floating button sits over the text field. Tap it, speak, and the words go into that field as if you typed them. Recognition runs on the phone by default, so audio stays on the device.

Hold the button to send the transcript to an AI model with your own API key: Claude, Gemini, OpenAI, OpenRouter, or a server you run. There is no Budgie account, subscription, or backend.

Needs Android 11 or later, on a 64-bit ARM phone (`arm64-v8a`).

Budgie is not affiliated with Wispr. Version history: [CHANGELOG.md](CHANGELOG.md).

[Install](#install) · [Test builds](#test-builds) · [Setup](#setup) · [Dictate](#dictate) · [Transcription](#transcription) · [Privacy](#privacy) · [Build](BUILDING.md)

## Features

- Floating button over the focused text field. Tap to record. Hold to clean up or translate.
- Local transcription with sherpa-onnx. Offline mode never falls back to the cloud.
- Optional cleanup and translation with your own API key. No Budgie account.
- Inserts text into the field where you started. Never writes into a password field.
- Vocabulary for names and spellings. Cleanup prompts you can switch.
- Android backup restores general settings. API keys and models stay out of the backup.

## Install

1. Download the APK from [GitHub Releases](https://github.com/Oorgalorg/Budgie/releases).
2. Open the APK and install it.
3. If you installed from a file, open **Settings → Apps → Budgie → ⋮ → Allow restricted settings**. Some Android versions show this only after enabling the service fails once ("App was denied access").
4. Open Budgie and follow the setup assistant.

Release APKs use Budgie's release key. Later versions install over earlier ones.

Budgie installs next to Phone Whisper. If Phone Whisper is installed, turn off its accessibility service.

To build from source, see [BUILDING.md](BUILDING.md).

### Test builds

GitHub Actions keeps APKs for 7 days.

- A push to `main` uploads `budgie-<version>-debug-<commit>.apk` and `budgie-<version>-release-<commit>.apk`.
- A pull request uploads `budgie-<version>-debug-<commit>.apk` and `budgie-<version>-test-<commit>.apk`.
- Install the `test` file from a pull request. That file is the smaller build. It is not debuggable.
- About on a phone shows the commit after you install one.

When the `DEBUG_*` secrets exist, CI signs debug APKs and pull request test APKs with one debug key. Later CI APKs with that key install over earlier ones. If those secrets are absent, each CI job still builds with a new debug key. The release key never signs debug or pull request APKs.

The `main` app ID is `io.github.oorgalorg.budgie`. A pull request APK uses `io.github.oorgalorg.budgie.test`, the launcher name Budgie Test, and a launcher icon with teal background `#0E6B6B` and coral accent `#FF7A59`. The store app keeps the navy `#0F1E34` and yellow `#FDC42C` icon.

That test app installs beside `main` or a GitHub Release. Run setup on the test app. Download models again. Turn its accessibility service on. If two buttons appear, turn one service off.

CI artifact names, signing, and the rest of the build notes are in [BUILDING.md](BUILDING.md).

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

The button shows while a text field has focus, including after you close the keyboard. It stays hidden over password fields and on the lock screen. **Button & insertion → Apps** hides it in the apps you pick, or shows it only in them. Drag it to either edge. Portrait and landscape keep separate spots.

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

**Export, import and sync**, on the Vocabulary and the Cleanup prompts screen, moves both lists to another phone in one file, `budgie-prompts-vocabulary.json`. It holds no API keys and no other settings.

- **Import** asks whether to merge or replace. Merge keeps your lists and your selected prompt, and adds what is new. A prompt that differs is added as a second one. A word that both have keeps the heard spellings of both.
- **Keep in sync** (off by default) works through a folder you pick, such as `Documents/Budgie`, that something else copies between your phones, for example Syncthing. An edit or a removal on one phone reaches the other. If both changed, the lists are merged. It runs only while Budgie's accessibility service is on.
- If both phones write the file before Syncthing copied it, Syncthing keeps one version and saves the other as a conflict copy. Budgie ignores that copy: the phone that wrote it merges its own lists into the file.

## AI cleanup and translation

A chat model fixes punctuation, grammar, and recognition errors. It keeps your language.

Hold the button for cleanup (default). You can set cleanup to always or never.

**AI cleanup → Cleanup prompt** opens the prompt list. Pick **Simple cleanup** (default), **Dev cleanup**, or a prompt you saved. You can keep several custom prompts and switch between them. The info button on a built-in prompt opens its full text. **Copy to your prompts** in that view puts the text in a custom prompt so you can edit it. Save then uses the custom prompt.

While Simple is selected, the screen shows a rewrite level and Simple switches. The level is labelled by how much the model may change the speaker's words:

- **Light:** corrections only. Otherwise keep the speaker's words.
- **Standard** (default): the Simple cleanup rules.
- **Polished:** Standard, plus clearer sentences. The language still stays.

At every level, and in Dev, cleanup also repairs misheard words: a word or name that makes no sense in its sentence becomes the similar-sounding one that does, and missing letters are filled in. This has no switch. Words in your Vocabulary are tried first. A prompt you saved is sent as you wrote it, without this rule.

The switches default as follows: fix punctuation and capitalization; end questions with a question mark; drop a restart and keep intended repetition; keep only the correction; put lists of 3+ items on separate lines; remove filler words such as um, hmm, and like. Spoken punctuation words become marks only when dictated: that switch is off by default. The level sets the base prompt. A switch still adds or drops its own rule, even when that rule conflicts with the level. View on Simple shows the composed text for the current level and switches.

**Extra instructions** sit on the same screen. Empty adds nothing. Otherwise Budgie adds the text after the selected prompt and the vocabulary hint. Dev stays one preset. Switches and the rewrite level do not apply to Dev or to a custom prompt. Extra instructions may still append to Dev and to a custom prompt. **Insert Simple cleanup** in the add or edit dialog copies the composed Simple text for the current level and switches. Later level or switch changes do not rewrite a saved custom prompt. Dev cleanup turns "command mode …" into shell commands.

**AI cleanup → Gemini thinking** sets how much a Gemini or Gemma model thinks before it answers. The row shows when Gemini is the cleanup and translation provider. The default is the lowest level that model accepts: Minimal for `gemini-3.1-flash-lite`, `gemini-3.5-flash-lite` and the Gemma 4 models, and Low for `gemini-3.8-flash`. On Gemma 4, Minimal turns thinking off. The list offers only the levels the selected model accepts. A typed model ID that is not in the list uses the lowest safe level, and is asked again with Low if it rejects Minimal. An unknown family omits thinking. Medium and High wait longer for the answer (30 s more) and leave room for the thinking. A picked level resets to the default when you change the model or the provider. The Translation screen has the same row.

If cleanup fails or exceeds 8 s plus 1 s per 100 characters, Budgie inserts the raw text. Custom servers keep their own timeouts.

**Translation:** pick up to 6 languages under **AI cleanup → Translation**. The main screen and the Translation screen both pick the cleanup and translation provider and model, including Gemini. A change on one screen changes the other. Hold the button until the ring is full, then slide onto a language. Only languages Budgie can translate into are offered: your own language is left out, and without a cleanup provider only English is, which a multilingual Whisper model translates on the phone. Without a provider and without such a model, picking English shows a message saying what is missing, and the dictation goes on untranslated. The cleanup and translation model translates. A cleanup and translation key is enough even if cleanup is **Never**. When cleanup is **Always**, the arc also shows a crossed-out sparkle. Slide onto that chip to skip cleanup for that dictation. The next dictation uses Always again. Letting go on **+** or **⚙** drops the recording and opens languages or settings.

Without a cleanup and translation provider, only English is offered. An installed Whisper Base or Small translates that dictation offline. Whisper Small is more accurate than Base.

If translation fails, nothing is inserted. Tap to retry the translation.

## Settings

The main screen holds status, setup, transcription (including vocabulary), and AI cleanup (including the cleanup prompt). The Translation screen also picks the cleanup and translation provider and model, including Gemini. Other pages:

| Page | Contents |
|---|---|
| **Vocabulary** | Your words and names. Each row has the correct spelling and the heard spellings that should become that word. |
| **Cleanup prompt** | *Simple cleanup*, *Dev cleanup*, or a custom prompt you saved. While Simple is selected, a rewrite level and Simple switches compose the prompt. Extra instructions append to the selected prompt. The info button opens a built-in prompt. **Copy to your prompts** is in that view. Add, edit, and delete custom prompts here. **Insert Simple cleanup** copies the composed Simple text into a custom prompt. |
| **API keys** | Provider keys and custom server address (https only) |
| **Button & insertion** | When the button shows, and in which apps, vibration, edge glow (off by default), keep screen on (on by default), cancel on screen off |
| **Advanced** | CPU threads (a fresh install uses half the cores, at least 1 and at most 4), CPU cores (Automatic, or one detected cluster: little cores save battery, big cores are fastest), idle unload (default 5 min; sleep time counts, and the phone is not woken), live transcription (default on), silence trim, audio cleanup, recording limit (default 10 min), microphone source |
| **Keep running** | Maker battery settings |
| **About** | Installed version. Builds from GitHub Actions also show the commit. Opens this repository. |

Advanced also has screen-off unload (default off) and lazy load (default on). Idle time always counts sleep. A recording at the limit warns 30 s before, then stops and transcribes. **CPU cores** stays hidden when the app cannot read a core layout. A cluster choice can make transcription slower.

Android backup saves general settings, including vocabulary, custom cleanup prompts, Simple rewrite level, Simple switches, and extra instructions. A reinstall or a new phone restores those settings automatically. The backup does not include API keys, downloaded models or the folder for **Keep in sync**. Enter the API keys again after a reinstall. Download local models again. The setup assistant and the accessibility notice run again, starting from the restored choices. The thread count and the CPU cluster come back only when the device model and the core count both match the phone that made the backup. Restore then caps the thread count to this phone's cores. On another phone, that phone keeps its own values.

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

Budgie uses the accessibility service to insert text into the focused field and to know when a field takes input. If you pick apps for the button, it also looks at which app is in front. It does not replace your keyboard. It does not log field contents. It acts after you tap the button.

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

## Contribute

Build from source, tests, CI APKs, and the signed release build: [BUILDING.md](BUILDING.md).

Architecture: [CLAUDE.md](CLAUDE.md). Changes: [CHANGELOG.md](CHANGELOG.md). Help: [CONTRIBUTING.md](CONTRIBUTING.md). F-Droid checks: [docs/fdroid-release.md](docs/fdroid-release.md). Beta tags: [docs/beta-release.md](docs/beta-release.md).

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
