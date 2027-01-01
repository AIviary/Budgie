# Using Budgie

This file holds dictate extras, the insert path, downloads, audio options, vocabulary, and export and sync. Install, setup, and the main dictate table stay in [README.md](../README.md). Cleanup and translation rules stay in [cleanup.md](cleanup.md). Settings notes stay in [settings.md](settings.md).

## Install extras

Android shows **Allow restricted settings** in App info only after turning on the service was refused once. The message is "Restricted setting" or "App was denied access". Not every phone or way of installing has this restriction.

Release APKs use Budgie's release key.

Budgie installs next to Phone Whisper. If Phone Whisper is installed, turn off its accessibility service.

**Updates** at the bottom of the main settings opens GitHub Releases. When a newer release exists, the row shows that version. Install the APK from that page. **Include beta releases** is off by default. A person on a beta turns it on to see the next beta.

## Keyboard voice typing

Turn **Keyboard voice typing** on in Android keyboard settings. Budgie has no in-app switch for this path. **Keyboard voice typing** in the settings opens them. A keyboard microphone key can open Budgie when Budgie is the first voice shortcut. HeliBoard opens the first voice shortcut. If the keyboard does not use Budgie, turn off other voice input methods, or check whether the keyboard can choose the voice input provider. HeliBoard currently cannot choose. Budgie cannot force the keyboard.

The voice screen shows the Budgie name and icon. The style and tone chosen for this dictation sit beside the icon. The budgie on that screen sings while you speak. Tap Stop to transcribe. Budgie inserts the text, then returns to the previous keyboard. The screen uses the saved style, tone, language, and cleanup defaults. It has no hot bar. If Hot Bar remembers a pick for the editor app, that pick is used. If that app has no saved pick, the default is used. If the microphone or the local model is missing, Budgie settings open. Record is off in a password field. A password field gets no text and no clipboard copy. A failed insert copies the text. A failed transcription offers **Retry** and **Close**. Retry of a kept recording listens again until you tap Stop. Retry of kept text sends that text again. Budgie does not retry by itself. If the floating button is dictating, the voice screen says **Finish dictation with the floating button**. Retry stays on the path that started the dictation.

When both paths are on, a second start does nothing while the other path dictates. The floating button stays idle while the voice screen dictates. A tap or hold on it then shows **Finish the dictation on the voice screen**. The paths share one model and one idle timer. **Keep the floating button while the keyboard is open** is on by default. After the voice screen returns to the previous keyboard, Budgie keeps a loaded model for the idle-release time. The next dictation reuses it.

Main settings show **Floating button is on** or **Floating button is off**. They also show **Keyboard voice typing is on** or **Keyboard voice typing is off**. The Keyboard voice typing settings page always says: Keyboard voice typing does not work with Gboard. The Floating button still works with Gboard. When keyboard voice typing is on, its settings page shows this warning: when voice typing is on, Budgie can see the selected text field. Budgie does not read that field. The permission is required.

Setup can finish with only keyboard voice typing on. In that case the status card can say Ready while the accessibility service is off.

## Dictate extras

The menu you get by holding is the **hot bar**. Hold the button until the ring is full. The hot bar opens. The microphone stays off while you slide. Recording starts when you lift your finger. A cancelled touch starts nothing. The hot bar shows your **Style**, **Tone** and **Language**, then **As spoken** and **Settings**. Slide to one of the first three, then inward to its choices. The budgie hops from name to name. Your saved prompts are among the styles. Slide back and your pick stays. You can set the others too. Let go when it looks right.

**Tone** is dimmed for Quick fix and saved prompts. Those have none. When cleanup is Never, Style says **Off** until you pick one.

Only how far you slide counts. The thumb position does not change the pick. It also works in a corner. Rest your thumb at the top or bottom of the screen to scroll on. Sliding past the last option keeps the menu open. A pick counts when you let go. **Button and hot bar → Slide distance** sets how far one step is (40 dp by default). **Text size** there makes the hot bar text larger. In a style, tone or language list, a faint outline marks the choice already in use. A label beside the button shows what you picked. Let go without moving to change nothing.

**The hot bar remembers.** The style, tone and language you pick are used again the next time you hold the button in that app, until you pick something else there. If cleanup is Always, they also apply when you tap. **Button and hot bar** sets this separately for style, tone and language: for each app, for all apps, or only for one dictation. When a field is only for one dictation, the dictation still starts with that app's saved value. A pick then lasts for that dictation only. The next dictation uses the saved app default again. A language can stay on everywhere while style and tone depend on the app. **App by app** lists the apps that remember a pick. Tap one to change its style, tone and language, or to make it forget. **As spoken** always counts for one dictation. Before Android 13, with the button set to show always, Budgie watches which app is in front to know where you dictate.

**During a recording.** A tap stops the recording and transcribes. Hold the Floating button until the ring is full (0.8 s by default). The hot bar opens. The menu says the pick is for this dictation only. The recording menu shows **Style**, **Tone**, **Language** and **As spoken**. A pick can change style, tone, language, Compact, or As spoken for this dictation only. Compact uses the saved Compact length. A style pick turns cleanup on for this dictation if it was off. **As spoken** turns cleanup off for this dictation. Budgie keeps the saved remember values. Lift with no slide to change nothing. The recording goes on. TalkBack offers matching actions during the recording. An idle hold still opens the hot bar before recording starts.

The button shows while a text field has focus. On Android 13 and later it still shows after you close the keyboard, if the field keeps focus. Portrait and landscape keep separate spots. Drag the button to either edge. When more than one screen is connected, **Button and hot bar → Screen** picks the screen that holds the button. A drag stays on that screen.

The budgie on the button sings while you speak, nods while it transcribes, and flaps a wing during cleanup.

A ring of feathers fans out around the button, up both sides, while you hold it (0.8 s by default; **Button and hot bar → Hold time** changes it). A recording with AI cleanup shows a sparkle on the button. A click, a double pulse, or a long buzz marks start, cleanup, and discard. A tick marks each step on the hot bar. These vibrations also work with touch vibration turned off in Android's settings. Power saving mode mutes them.

TalkBack names the button action in each state and reads the hot bar. While the button is idle, TalkBack's actions menu also offers "Dictate and translate into …" for each language, "Dictate in a … tone" for each other tone, "Dictate as …" for each other cleanup style, and, when cleanup is Always, "Dictate without AI cleanup". The actions menu follows what the app remembers, and it offers "Dictate without translation" where a language is remembered.

Add the **Budgie** Quick Settings tile to open settings from the notification shade.

If a server does not answer in time, Budgie stops waiting and offers a retry.

## Insert text

Budgie puts text only into the field and the app where you started. It never writes into a password field. Text you started dictating in a password field is never typed elsewhere or copied.

Keyboard voice typing types with the input connection of the field it edits. It does not use the floating-button insert steps below. A password input type gets no text and no clipboard copy. If that insert fails, Budgie copies the text.

Insert order for the floating button:

1. On Android 13 and later, type through the field's input connection, like a keyboard.
2. Else, write at a known cursor, then read the field back.
3. Else, copy to the clipboard (marked sensitive) and paste, with the app's standard paste or an action labelled exactly "Paste".

If you switch apps or fields while Budgie transcribes, the text goes to the clipboard.

Some apps use custom text surfaces or block paste. Then paste the transcript yourself.

**Termux:** the terminal is not a standard text field. Swipe the extra-keys row (`ESC`, `CTRL`, `ALT`, …) to Termux's native text input box and dictate there.

## Downloads

Local models use sherpa-onnx. Offline mode never falls back to the cloud.

Tap a model to download it. Tap again to select it. Use the bin icon to delete it. **✕** cancels a download and throws away what it fetched.

A download that is interrupted (lost connection, Android stopping it, a full phone) keeps what it fetched. The row shows what went wrong with "Tap to continue", or "Paused at N%" after Budgie restarts. A tap continues from there.

If a damaged file is found, only that file is thrown away. The files already checked stay. The row then says "The download was damaged. Try again."

Budgie keeps an unfinished download until 7 days have passed since the last attempt. Budgie checks that when it starts or its settings open. You can also delete the download from the row with the bin icon.

Before a download starts, Budgie checks that the phone has room for it. Every file is checked against a pinned SHA-256.

Parakeet detects the spoken language. Whisper, SenseVoice, Canary, Qwen3-ASR and cloud transcription use **Your language** (default: detect). SenseVoice detects the language when yours is not one of its five. Whisper detects it when yours is Cantonese. Qwen3-ASR detects it when yours is not one of its 30. Canary can't detect it: without a setting that it knows, it uses your phone's language, or else English. A cloud service gets your language only when it is one of 57 common ones, and detects it otherwise.

The setup assistant suggests the most accurate model that runs well on your phone and knows both the language you dictate in and your phone's language. If only Whisper knows both, it suggests the best one for the language you dictate in. **Another option** is a model that knows both, if the first doesn't, else a more accurate one that may be slow on your phone, else the next best. Each says why in normal text, and what speaks against it in red.

**Runs well on your phone** and **May be slow on this phone** go by the phone's total memory: Whisper Small and Parakeet Ultra need a phone sold with 6 GB, Qwen3-ASR one with 12 GB, and the others run well on any. Budgie reads that on the phone and sends it nowhere.

Parakeet 0.6B v3, Moonshine Tiny and the English-only Whisper Base stay usable while installed. Budgie no longer offers them for download.

## Audio options

**Skip silence** (on by default) cuts pauses with Silero VAD. When Budgie hears no speech, it transcribes nothing. The dictation ends in idle. The Floating button and Keyboard voice typing show no Retry and no ✕ after silence. Retry stays for a failed transcription that still has audio.

**Even out the sound** (on by default) filters rumble at 80 Hz and evens the volume.

**Transcribe while you speak** (on by default, local models) transcribes each pause while you keep talking. It needs **Skip silence**.

## Vocabulary

**Vocabulary** on the main screen: each row is the spelling you want. You can add several heard spellings for that one word, for example `cloud code` and `clawed code` for `Claude Code`. **Edit as text** pastes a whole list.

Replacements run as whole words in one pass, before and after cleanup. Cleanup gets only the terms and heard spellings that appear in this dictation. Cleanup may replace a word with a term only when that word is a listed heard spelling. Cleanup leaves an unrelated word unchanged. If cleanup writes a term that the sent text did not have, Budgie puts the original words back for that term. Other cleanup edits stay. In a dictation of more than about 2,000 words, Budgie skips this check, and such a term stays. A term whose capitals carry meaning (`iPhone`, `GPT4`) is also fixed when it is only spelled differently. A short all-capitals term such as `US` or `IT` is matched through heard spellings. Give it heard spellings such as `US = u s`.

## Backup and sync

**Backup and sync** moves your words, your own styles, saved prompts, extra instructions, and cleanup style to another phone in one file, `budgie-prompts-vocabulary.json`. The file holds no API keys. A Budgie up to 2.1.1 that shares the file shows your own styles as saved prompts. An old file without the style fields still imports.

- **Import** asks whether to merge or replace. Merge keeps your lists and your selected prompt, and adds what is new. A prompt that differs is added as a second one. A word that both have keeps the heard spellings of both.
- **Keep in sync** (off by default) works through a folder you pick, such as `Documents/Budgie`, that something else copies between your phones, for example Syncthing. An edit or a removal on one phone reaches the other. If both changed, the lists are merged. A new phone with no lists and the default style takes the file as it is. Sync runs while the floating button is on, or while keyboard voice typing is on. It stops only when both are off.
- If both phones write the file before Syncthing copied it, Syncthing keeps one version and saves the other as a conflict copy. Budgie ignores that copy. The phone that wrote it merges its own lists into the file.

Full policy: [PRIVACY.md](../PRIVACY.md).
