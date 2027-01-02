# Budgie Lab

Budgie Lab is a developer build of Budgie that keeps the audio and text of every dictation, to study transcription errors and to prepare training data. It is the `lab` flavor. No release, store or CI job publishes it. Normal Budgie (`foss` and `play`) contains neither the code that writes dictations to storage nor the screen for them, and [PRIVACY.md](../PRIVACY.md) describes normal Budgie only.

## Build and install

```bash
make build-lab   # → app/build/outputs/apk/lab/debug/app-lab-debug.apk
```

Lab has its own app ID (`io.github.oorgalorg.budgie.lab`), name and teal icon, so it sits beside Budgie with its own settings, models and API keys. Turn one of the two floating buttons off.

An APK built on another computer has another debug key and doesn't install over the old one. Uninstalling Lab deletes the saved dictations, so export them first.

## What is saved

The main screen's **Saved dictations** row opens the count, **Export** and **Delete all**. Files stay in the app's private storage, which Android backup excludes, until you export them. An export holds everything you said: keep it out of public places.

- A failed dictation is saved. A retry that works replaces its text.
- Not saved: a dictation that started in or ended at a password field, one that you discarded or that was cancelled while recording, and one where Budgie can't tell what the field is.

The ZIP has `dictations.jsonl`, one JSON object per line, oldest first, and `audio/<id>.wav` (16 kHz mono, before silence trimming and leveling; **Even out the sound** has already filtered out low rumble).

| Field | Meaning |
| --- | --- |
| `id`, `started_at`, `app_version` | The ID is the start time in UTC. |
| `status` | `inserted`, `not_inserted` (transcribed, but not typed into the field), `no_speech` or `failed`. |
| `message` | The message Budgie showed, if any. |
| `audio`, `audio_seconds` | The path in the ZIP, and the length. |
| `speech` | `local`, `provider`, `model`, `language`, `trim_silence`, `live_transcription`, `even_out_sound`. |
| `transcript_source` | `recognized`, or `whisper_translation` (then the transcript is an English translation). |
| `transcript_raw`, `transcript` | Before and after the vocabulary's fixes. Look for errors in `transcript_raw`. |
| `transcribe_ms` | From the stop, or the retry, to the transcript. |
| `cleanup` | `null` without AI cleanup or translation. Else `provider`, `model`, `thinking_level`, `translate_to`, `system` and `user` (the two messages sent), `reply`, `error`, `ms`. |
| `final_text` | The text given to the field. It can differ from `reply`: the vocabulary has the last word. |
| `insert_result` | How the insert ended, as in `InsertResult`. |

A field without a value is `null` or missing.

## Code

`DictationOwner` fills in a `DictationRecord` when `Store.archive` gives it a `DictationArchive`; only `lab` does. `app/src/lab/` holds the archive (`LabArchive`, `DictationFiles`) and the screen. `DictationRecord.mayBeSaved` is the password rule.
