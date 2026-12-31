# Budgie

<p align="center"><img src="docs/images/budgie.png" width="160" alt="Budgie logo: a budgie on a perch that ends in a microphone, with sound waves at its beak"></p>

**Your voice, typed into any app.** Offline by default. Optional AI cleanup. Your keyboard stays.

Budgie is a free, open-source dictation app for Android. A small floating button sits over the text field. Tap it, speak, and the words go into that field as if you typed them.

Hold the button to send the transcript to an AI model with your own API key: Claude, Gemini, OpenAI, OpenRouter, or a server you run. There is no Budgie account, subscription, or backend.

Needs Android 11 or later, on a 64-bit ARM phone (`arm64-v8a`).

Budgie is not affiliated with Wispr. Version history: [CHANGELOG.md](CHANGELOG.md).

[Screenshots](#screenshots) · [Install](#install) · [Test builds](#test-builds) · [Setup](#setup) · [Dictate](#dictate) · [Transcription](#transcription) · [Privacy](#privacy) · [Using](docs/using.md) · [Cleanup](docs/cleanup.md) · [Settings](docs/settings.md) · [Build](BUILDING.md)

## Screenshots

<table>
<tr>
<td align="center"><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/1.png" width="240" alt="A note with the keyboard open and the round Budgie button at the edge of the screen"><br>Tap the button in any text field and speak</td>
<td align="center"><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/2.png" width="240" alt="The hot bar open beside the button, with the list of cleanup styles"><br>Hold for the hot bar: style, tone, language</td>
<td align="center"><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/3.png" width="240" alt="The main screen with the status card Ready and a row for each topic"><br>See what is in use</td>
</tr>
<tr>
<td align="center"><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/4.png" width="240" alt="The Speech to text screen with the list of models on the phone"><br>Pick a model that runs on your phone</td>
<td align="center"><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/5.png" width="240" alt="The Cleanup screen with the styles from Quick fix to Compact"><br>Choose how much cleanup changes</td>
<td align="center"><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/6.png" width="240" alt="The Polished style with its settings and an example before and after"><br>Adjust a style and see its example</td>
</tr>
</table>

## Features

- Floating button over the focused text field. Tap to record. Hold to clean up or translate.
- Keyboard voice typing. Turn it on in Android keyboard settings. A keyboard microphone key can open Budgie.
- Local transcription.
- The app itself in 100 languages. All but English are machine translations: [corrections are welcome](CONTRIBUTING.md#translations).
- Optional cleanup and translation with your own API key. No Budgie account.
- Inserts text into the field where you started. Never writes into a password field.
- Vocabulary for names and spellings. Cleanup styles you can switch and adjust.
- Android backup restores general settings. API keys and models stay out of the backup.

## Install

1. Download the APK from [GitHub Releases](https://github.com/AIviary/Budgie/releases).
2. Open the APK and install it.
3. Open Budgie and follow the setup assistant.
4. If Android refuses to turn Budgie on ("Restricted setting"), open **Settings → Apps → Budgie → ⋮ → Allow restricted settings**, then turn it on again. The menu item shows only after that refusal.

Later versions install over earlier ones. **Updates** at the bottom of the settings opens the GitHub release page. Budgie checks GitHub at most once a day. It does not download or install the APK. **Include beta releases** is off by default.

If Phone Whisper is installed, turn off its accessibility service. Install notes: [docs/using.md](docs/using.md).

To build from source, see [BUILDING.md](BUILDING.md).

### Test builds

Install the `test` APK from a pull request. It installs as **Budgie Test** beside a GitHub Release or a `main` install. Run setup on the test app. Download models again. Turn its accessibility service on. If two buttons appear, turn one service off.

About on a phone shows the commit after you install one.

CI artifact names, signing, and the rest of the build notes are in [BUILDING.md](BUILDING.md).

## Setup

The setup assistant walks through:

1. Welcome, with a link to the privacy policy
2. Microphone permission
3. The language you dictate in. It starts with your phone's language
4. Offline or online transcription. This page says where your recording goes.
5. A local model, or a cloud provider and API key. Budgie suggests one or two models for the language you dictate in, your phone's language and its memory, and says why; the others are under **See all models**
6. Floating button, keyboard voice typing, or both
7. Each chosen path. The floating button needs the accessibility service. Read the explanation and agree first. Keyboard voice typing opens Android keyboard settings. A keyboard-only first run skips the accessibility explanation.
8. AI cleanup, yes or not now. A yes walks you through the service and its key, when to clean up, a style with a live example, and a tone
9. A last page with the status card, anything still to do, a field to try a dictation in, and links to your settings

Skip the assistant if you prefer. Run it again under **Help and about → Run setup again**.

The status card at the top of the settings says whether Budgie is ready. A path is ready when the accessibility service is on, or keyboard voice typing is on, and the rest of setup is in place. Setup does not list the accessibility service as missing when keyboard voice typing is on and the floating button is not required. While something is missing, **Next steps** below it lists each item; tap one to fix it. Next-step titles are **Turn on the floating button** and **Turn on keyboard voice typing**. When the card says **Ready**, open an app, tap a text field, and use the path you set up.

Turn **Keyboard voice typing** on or off in Android keyboard settings. Budgie has no in-app switch for that path. Tap **Keyboard voice typing** in the settings to get there. That page always says: Keyboard voice typing does not work with Gboard. The Floating button still works with Gboard. While it is on, that page warns that Budgie can see the selected text field. Budgie does not read that field. The permission is required.

## Dictate

Use the floating button, or turn on keyboard voice typing and use a keyboard microphone key. HeliBoard opens the first voice shortcut. If the keyboard does not use Budgie, turn off other voice input methods, or check whether the keyboard can choose the voice input provider. HeliBoard currently cannot choose. Budgie cannot force the keyboard.

The voice screen shows the Budgie name and icon. The style and tone chosen for this dictation sit beside the icon. The budgie sings while you speak. The voice screen records, transcribes, and inserts the text. It uses the saved style, tone, language, and cleanup defaults. It has no hot bar and no extra cleanup control. Hold cleanup and the hot bar are the same choice. If the microphone or the local model is missing, Budgie settings open. After a finished dictation, Budgie returns to the previous keyboard. A failed transcription offers Retry and Close. Retry of a kept recording listens again. Retry of kept text sends that text again. It does not retry by itself.

When both paths are on, only one dictation can run at a time. The two paths share one loaded model and one idle timer. **Keep the floating button while the keyboard is open** is on by default.

| Action | Result |
|---|---|
| Tap | Record. Tap again to stop. The button is red while you record (you can pick other colors). |
| Hold, then let go | The hot bar opens. Recording starts when you let go. AI cleanup runs. The button is purple and shows a sparkle. |
| Hold, then slide inward | Pick a cleanup style. |
| Hold, slide to **Tone** or **Language**, then inward | Pick a tone, or a language to translate into. |
| Hold, then slide to **As spoken** | Skip AI cleanup. The button turns red. |
| Orange button | Transcription failed. Tap to retry. Tap **✕** to discard. |
| Hold while it transcribes | Stop waiting. The recording or transcript stays for a retry. |
| Hold while you record | The hot bar opens. A pick applies to this dictation only. A tap still stops and transcribes. |

The button shows while a text field has focus. It stays hidden over password fields and on the lock screen. **App by app** can hide the floating button in some apps. It does not turn off keyboard voice typing. Drag the button to either edge. When more than one screen is connected, **Button and hot bar → Screen** picks the screen that holds the button.

TalkBack names the button action in each state. More dictate notes: [docs/using.md](docs/using.md).

## Insert text

Budgie puts text only into the field and the app where you started. It never writes into a password field.

If Budgie cannot insert the text, it copies it. If you switch apps or fields while Budgie transcribes, the text goes to the clipboard.

Some apps use custom text surfaces or block paste. Then paste the transcript yourself.

**Termux:** swipe the extra-keys row (`ESC`, `CTRL`, `ALT`, …) to Termux's native text input box and dictate there.

Insert order: [docs/using.md](docs/using.md).

## Transcription

**Offline (default).** Audio never leaves the phone.

| Model | Size | Languages | Accuracy |
|---|---:|---|---|
| Parakeet 110M | 132 MB | English | Good |
| Whisper Base | 161 MB | 99 languages | Basic |
| Whisper Small | 375 MB | 99 languages | Fair |
| SenseVoice Small | 240 MB | Mandarin, Cantonese, Japanese, Korean, English | Good |
| Parakeet Ultra | 672 MB | 25 European languages | Excellent |
| Canary 180M Flash | 207 MB | English, German, French, Spanish | Good |
| Qwen3-ASR 0.6B | 987 MB | 30 languages, such as Hindi, Turkish, Thai, Indonesian and Malay | Good |

Tap a model to download it. Tap again to select it. Use the bin icon to delete it. **✕** cancels a download and throws away what it fetched. An interrupted download can continue. Tap the row. A damaged download shows "The download was damaged. Try again."

Qwen3-ASR is for phones with 12 GB of memory or more.

Whisper, SenseVoice, Canary, Qwen3-ASR and cloud transcription use **Your language** (default: detect). Canary can't detect it.

Downloads: [docs/using.md](docs/using.md).

**Online.** OpenAI, OpenRouter, Google Gemini, or your own OpenAI-compatible server. A public custom server needs https. A server on this phone or on the local network may use `http://`. Budgie checks the resolved address. Pick the model from the provider list.

| Provider | Transcription default | Cleanup default |
|---|---|---|
| OpenAI | `gpt-4o-mini-transcribe` | `gpt-4o-mini` |
| OpenRouter | `openai/whisper-large-v3` | `openai/gpt-4o-mini` |
| Anthropic (Claude) | — | `claude-haiku-5-5` |
| Google (Gemini) | `gemini-transcribe-1` | `gemini-3.1-flash-lite` |
| Custom | `whisper-1` | `gpt-4o-mini` |

Claude does cleanup and translation only. Gemini transcribes, cleans up and translates. Budgie supports Gemini 3.1 and later only. Models older than Gemini 3.1 are unsupported. Create a Claude key in the [Claude Console](https://platform.claude.com). Create a Gemini key in [Google AI Studio](https://aistudio.google.com). The same Gemini key works for transcription and for cleanup. A custom server such as `https://api.groq.com/openai/v1` may omit the key. A server on this phone or the local network may use `http://`. Budgie checks the resolved address. Put keys under **AI services**.

API key notes: [docs/settings.md](docs/settings.md).

**Skip silence** (on by default).

**Even out the sound** (on by default).

**Transcribe while you speak** (on by default, local models).

**Vocabulary** on the main screen: each row is the spelling you want. You can add several heard spellings for that one word, for example `cloud code` and `clawed code` for `Claude Code`. **Edit as text** pastes a whole list. Vocabulary fixes names and spellings.

**Backup and sync** moves your words, saved prompts, extra instructions, and cleanup style to another phone in one file, `budgie-prompts-vocabulary.json`. **Import** asks whether to merge or replace. **Keep in sync** is off by default.

Audio options, vocabulary, and sync: [docs/using.md](docs/using.md).

## AI cleanup and translation

A chat model fixes punctuation, grammar, and recognition errors. It keeps your language.

The setup assistant and the **Cleanup** screen warn that the result can be incomplete, incorrect, or unexpected. Review the text before you use it.

Hold the button for cleanup (default). You can set cleanup to always or never.

**Cleanup** sets the cleanup style and tone. Pick **Quick fix**, **Everyday** (default), **Polished**, **Reworked**, **Compact**, **Dev**, a style of your own, or a prompt you saved. Tap a style to see and change what it does.

If cleanup fails, Budgie inserts the raw text.

**Translation:** pick up to 6 languages under **Translation**. Hold the button until the ring is full, slide to **Language**, then inward to a language. Let go to start recording. Letting go on **Add more** or **Settings** opens languages or settings. Recording does not start.

If translation fails, nothing is inserted. Tap to retry the translation.

Cleanup and translation details: [docs/cleanup.md](docs/cleanup.md).

## Settings

The main screen shows the status, then one row per topic with what is in use now.

| Page | Contents |
|---|---|
| **Your text** | |
| Speech to text | On this phone or in the cloud, your language, the local models, the cloud service and its model |
| Cleanup | When to clean up (hold, always, never). The style: *Quick fix*, *Everyday*, *Polished*, *Reworked*, *Compact* and its length, *Dev*, a style of your own, or a prompt you saved. Tap a style to see and change its settings. The tone: *My tone*, *Casual*, *Professional* or *Formal*. Extra instructions, and the service and model for cleanup and translation. |
| Vocabulary | Your words and names. Each row has the correct spelling and the heard spellings that should become that word. |
| Translation | Up to 6 languages for the hot bar |
| **Dictating** | |
| Button and hot bar | Turns the floating button on, and sets when it shows. The screen that holds the button, when more than one screen is connected. What the hot bar remembers, the hold time, the slide distance, and the text size. The size, color, opacity and outline of the button, a label with the state in words, and its animations. Vibration, edge glow (off, thin or wide; off by default), and **Keep running** with the battery settings of your phone maker. |
| Keyboard voice typing | Opens Android keyboard settings. Keep the button while the keyboard is open (on by default). |
| Recording | Microphone access and mode, recording limit (default 10 min), keep the screen on (on by default), cancel on screen off, skip silence, even out the sound |
| App by app | Where the floating button shows, and the style, tone and language an app has of its own |
| **Budgie** | |
| AI services | Provider keys and custom server address. Public hosts need https. Loopback and the local network may use http. |
| Battery and speed | *Save battery*, *Balanced* (default) or *Always ready*, and each setting they are made of. For speech to text on this phone. |
| Backup and sync | Your words, prompts and style in one file |
| Help and about | Run setup again, updates, beta releases (not in the Play build), the privacy policy, a problem report, the installed version. Builds from GitHub Actions also show the commit. |

What the presets set, and the defaults: [docs/settings.md](docs/settings.md).

Android backup restores general settings. API keys and models stay out of the backup. Enter the API keys again after a reinstall. Download local models again. Full backup facts: [PRIVACY.md](PRIVACY.md).

## Keep the service running

If the button stops after you clear recent apps, open **Keep running**. Otherwise settings show Budgie as not working until you turn the service off and on.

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

Maker screens change between versions. If a screen does not open, search the phone's settings for its name. [dontkillmyapp.com](https://dontkillmyapp.com) has details. Keep running notes: [docs/settings.md](docs/settings.md).

## Accessibility

Budgie does not replace your keyboard. It does not log field contents. The floating button acts after you tap it. Keyboard voice typing can see the selected text field only while the voice input method is on. Budgie reads the field input type to refuse a password field. Budgie does not read the field text.

Accessibility reads: [PRIVACY.md](PRIVACY.md).

## Privacy

- Offline: audio stays on the phone.
- Online: audio goes to the provider you pick, with your key.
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

Using: [docs/using.md](docs/using.md). Cleanup: [docs/cleanup.md](docs/cleanup.md). Settings: [docs/settings.md](docs/settings.md). Architecture: [docs/architecture/](docs/architecture/) (short map in [CLAUDE.md](CLAUDE.md)). Changes: [CHANGELOG.md](CHANGELOG.md). Help: [CONTRIBUTING.md](CONTRIBUTING.md). F-Droid checks: [docs/fdroid-release.md](docs/fdroid-release.md). Beta tags: [docs/beta-release.md](docs/beta-release.md).

## Credits

Budgie started as a fork of [Phone Whisper](https://github.com/kafkasl/phone-whisper) by Pol Alvarez, through [evilknivel/phone-whisper](https://github.com/evilknivel/phone-whisper) 1.3.0 ([docs/rewrite-plan.md](docs/rewrite-plan.md)). The ideas and the design they started are theirs, and are credited here.

- **Pol Alvarez** ([@kafkasl](https://github.com/kafkasl)) created Phone Whisper: the floating button, insertion through the accessibility service, local transcription with sherpa-onnx, and cleanup with prompt presets. [Sponsor him](https://github.com/sponsors/kafkasl) if the app helps you.
- **evilknivel** ([@evilknivel](https://github.com/evilknivel)) built the 1.x fork: OpenRouter and custom servers, more models, the setup assistant, hold-to-clean-up, and translation on the arc. [Buy him a coffee](https://buymeacoffee.com/fmholzo).
- **JagerSprinkles** ([pull requests](https://github.com/AIviary/Budgie/pulls?q=is%3Apr+author%3AJagerSprinkles)) contributed dictation sessions, capture and download fixes, Gemini cleanup, and the size and idle-work reductions.

**Software and models**

| Component | Author | License |
|---|---|---|
| [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) | k2-fsa / Next-gen Kaldi | Apache 2.0 |
| [Silero VAD](https://github.com/snakers4/silero-vad) | Silero Team | MIT |
| Parakeet 110M, Parakeet 0.6B v3 | NVIDIA | CC BY 4.0 |
| [Parakeet Ultra](https://huggingface.co/moondream/parakeet-ultra) | Moondream | CC BY 4.0 |
| Whisper Base, Whisper Small | OpenAI | Apache 2.0 (weights), MIT (code) |
| [SenseVoice Small](https://github.com/FunAudioLLM/SenseVoice) | FunAudioLLM, Alibaba Group | [FunASR Model License 1.1](https://github.com/modelscope/FunASR/blob/main/MODEL_LICENSE) |
| [Canary 180M Flash](https://huggingface.co/nvidia/canary-180m-flash) | NVIDIA | CC BY 4.0 |
| [Qwen3-ASR 0.6B](https://huggingface.co/Qwen/Qwen3-ASR-0.6B) | Qwen, Alibaba Cloud ([ONNX export](https://github.com/Wasser1462/Qwen3-ASR-onnx) by Wasser1462) | Apache 2.0 |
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

Apache License 2.0, see [LICENSE](LICENSE). The Phone Whisper name and logo belong to the original author. Budgie does not use the Phone Whisper name or logo.
