# Changelog

All notable changes. Budgie starts at 1.4.0, based on [evilknivel/phone-whisper](https://github.com/evilknivel/phone-whisper) 1.3.0; the entries below it are evilknivel's. Versions before 1.0.0 were betas; 0.3.0 is the last version of the [original app](https://github.com/kafkasl/phone-whisper) by Pol Alvarez.

## [Unreleased]

## 2.6.0-beta.5 – 2027-01-02

This is a beta of 2.6.0.

### Fixed
- In a cleanup prompt, the text after the list example now starts on a new line.

## 2.6.0-beta.4 – 2027-01-01

This is a beta of 2.6.0.

### Changed
- The ring around the button while you hold it is now made of feathers. They fan out from the bottom, up both sides at once, and flick outward when the ring is full. With the button at a screen edge, you now see the progress from start to end.

## 2.6.0-beta.3 – 2026-12-31

This is a beta of 2.6.0.

### Fixed
- The setup assistant no longer closes after the language page. Its pages for offline or cloud, the floating button and keyboard voice typing ended the app, and so did the lists to choose from, such as the languages.
- The number of languages a model knows now names your language in the app's language, not in English.

## 2.6.0-beta.2 – 2026-12-31

This is a beta of 2.6.0.

### Added
- Canary 180M Flash, a local model for English, German, French and Spanish (207 MB). It runs well on any phone.
- Qwen3-ASR 0.6B, a local model for 30 languages, such as Hindi, Turkish, Thai, Indonesian and Malay (987 MB), for phones with 12 GB of memory or more.

### Changed
- The setup assistant now looks at both the language you dictate in and your phone's language. It suggests a model that knows both. If only a less accurate model does, it suggests the best one for the language you dictate in.
- Each suggested model says why it is suggested, and in red what speaks against it, such as "Doesn't support Hindi".

## 2.6.0-beta.1 – 2026-12-31

This is a beta of 2.6.0.

### Added
- SenseVoice Small, a local model for Mandarin, Cantonese, Japanese, Korean and English (240 MB).
- The setup assistant asks what language you dictate in. It starts with your phone's language.
- **Your language** has every language a local model knows: 100 in place of 23, Cantonese included. The same languages can be picked for translation.
- The setup assistant suggests a speech model, and a second one, for your language and your phone's memory. All other models are under **See all models**.
- The app is in 100 languages, every one a speech model understands, plus Traditional Chinese. All but English are machine translations that still need a check by native speakers: see [CONTRIBUTING.md](CONTRIBUTING.md). On Android 13 and later you can pick the app's language in Android's app settings.

### Changed
- Setup assistant: **Turn on Budgie** now comes first. **Allow restricted settings** follows as help for when Android refuses, since App info offers it only after that refusal.
- Each model says how accurate it is, which languages it knows, and whether it runs well on your phone.
- sherpa-onnx, the library that runs the local models, is now 2.0.4 (was 1.13.8).
- The stars of the models are gone. One word says how accurate a model is: Excellent, Good, Fair or Basic.
- Parakeet 0.6B is now called Parakeet 0.6B v3. It and Moonshine Tiny are no longer offered for download. An installed one keeps working.

### Fixed
- A local model that sherpa-onnx cannot load, for example because a file is damaged, no longer ends the app. Budgie reports that the model could not be loaded.

## 2.5.0 – 2026-12-30

### Added
- A custom server on this phone may use `http://`, for example `http://127.0.0.1:9931`. Budgie shows no warning for loopback HTTP.
- A custom server on the local network may use `http://`. Budgie warns that others on the network can see the text and the API key. A public host still needs `https://`.
- Budgie trusts a user-installed certificate authority for a custom server when the resolved address is loopback or LAN. Public hosts still use the system certificate authorities only.
- **Button and hot bar** has a **Screen** row when more than one screen is connected. The floating button can sit on another screen, such as the bottom screen of a dual-screen handheld.

### Changed
- **Report a problem** opens the GitHub issues page. Tap **New issue** there to pick a template.
- The setup assistant's AI cleanup page and the **Cleanup** screen say that a third-party model can return incomplete, incorrect, or unexpected text. Review the text before you use it. The privacy policy says the same.
- Budgie checks the resolved address of a custom server. A name that looks local and resolves to a public IP is refused for HTTP, with "This name resolves to a public address. Use https."
- New Parakeet Ultra downloads come from the official sherpa-onnx Hugging Face pack. The installed size is 672 MB. An Ultra model already on the phone still works. Delete it and download it again to get the official files.

### Fixed
- Turning on the accessibility service no longer crashes. The overlay asked Android for the window manager while the service was still being created.
- The LAN HTTP warning stays under the server address while you type an IP address. It disappeared at the first period.
- **Button and hot bar** shows the **Screen** row on a dual-screen device such as the AYN Thor.

## 2.5.0-beta.3 – 2026-12-30

This is a beta of 2.5.0.

### Fixed
- The LAN HTTP warning stays under the server address while you type an IP address. It disappeared at the first period.
- **Button and hot bar** shows the **Screen** row on a dual-screen device such as the AYN Thor.

## 2.5.0-beta.2 – 2026-12-30

This is a beta of 2.5.0.

### Fixed
- Turning on the accessibility service no longer crashes. The overlay asked Android for the window manager while the service was still being created.
- **Button and hot bar** shows the **Screen** row on a dual-screen device such as the AYN Thor.

## 2.5.0-beta.1 – 2026-12-30

This is a beta of 2.5.0.

### Added
- A custom server on this phone may use `http://`, for example `http://127.0.0.1:9931`. Budgie shows no warning for loopback HTTP.
- A custom server on the local network may use `http://`. Budgie warns that others on the network can see the text and the API key. A public host still needs `https://`.
- Budgie trusts a user-installed certificate authority for a custom server when the resolved address is loopback or LAN. Public hosts still use the system certificate authorities only.
- **Button and hot bar** has a **Screen** row when more than one screen is connected. The floating button can sit on another screen, such as the bottom screen of a dual-screen handheld.

### Changed
- **Report a problem** opens the GitHub issues page. Tap **New issue** there to pick a template.
- The setup assistant's AI cleanup page and the **Cleanup** screen say that a third-party model can return incomplete, incorrect, or unexpected text. Review the text before you use it. The privacy policy says the same.
- Budgie checks the resolved address of a custom server. A name that looks local and resolves to a public IP is refused for HTTP, with "This name resolves to a public address. Use https."
- New Parakeet Ultra downloads come from the official sherpa-onnx Hugging Face pack. The installed size is 672 MB. An Ultra model already on the phone still works. Delete it and download it again to get the official files.

## 2.4.0 – 2026-12-29

### Added
- **Help and about** has a **Privacy policy** row. The setup welcome page links the policy too. The link opens [aiviary.github.io/Budgie/PRIVACY.html](https://aiviary.github.io/Budgie/PRIVACY.html).
- **The setup assistant asks whether you want AI cleanup**, with a before and after example. A yes walks you through the service and its key, when to clean up, the style (with the same live example as in the settings) and the tone. **Not now** and **Set up later** go straight on, and set cleanup to Never.
- **Try it**: the last page of the setup assistant has a field for a first dictation, once Budgie is ready.
- **Get a key** in the setup assistant opens the page of the service's website where you make an API key.
- **Help and about** has a **Report a problem** row. It opens a new GitHub issue for wrong or harmful AI cleanup output.
- The Google Play build gets its updates from Play. It asks at most once a day to download a new version, then offers a restart. Its **Updates** row opens the Play Store, it has no GitHub update check and no **Include beta releases** switch, and setup skips **Allow restricted settings**. The GitHub and F-Droid build does not change.

### Changed
- The setup assistant uses the names, icons and rows of the settings, in plainer words. Its last page has the status card and the next steps of the main screen, and opens the real settings pages. It recommends speech to text on the phone, the floating button, and cleanup set to Always.
- If you use only keyboard voice typing, the last page of the setup assistant no longer explains cleanup with the floating button.
- The setup assistant no longer has a page of its own for **Keep running**. Its last page links the **Keep running** settings.
- AI cleanup with a long vocabulary uses less time, and a very long dictation uses less memory. In a dictation of more than about 2,000 words, Budgie no longer takes back a vocabulary word that cleanup added by itself.
- The accessibility explanation now covers only what the accessibility service does. The offline or online setup page says where your recording goes. The **Cleanup** screen says that the text of a cleaned-up or translated dictation goes to the cleanup service, and the recording does not.
- The accessibility service description in Android settings no longer says that it records audio.
- **About** and the store text link the new project page, [github.com/AIviary/Budgie](https://github.com/AIviary/Budgie).
- The privacy policy (PRIVACY.md) is rewritten for Google Play. It names the publisher, lists every data flow, adds a table of how long each type of data stays and how to delete it, and links `AIviary/Budgie`. It is published at [aiviary.github.io/Budgie/PRIVACY.html](https://aiviary.github.io/Budgie/PRIVACY.html). The draft Play Data safety answers are in `docs/play-data-safety.md`.
- The privacy policy says that Google deletes a long Gemini recording after 48 hours if the delete request fails, or if the connection drops before Budgie learns the name of the file.
- The budgie on the button draws at most 30 times a second while it bobs and flaps, as it already did while singing. On a 120 Hz screen it drew four times as often during transcription and cleanup.
- A recording kept for a retry (orange button) is discarded when Android reports that the phone is out of memory, but only when it is larger than about 5 MB (about 2.5 minutes). The message "Recording discarded: the phone is out of memory" shows, and the phone does not buzz. Shorter recordings stay. Ordinary memory warnings keep every recording, and a kept text always stays.
- After you add, edit or delete a style or a saved prompt, the Cleanup screen rebuilds only those lists. The rest of the page stays.

### Fixed
- The voice screen returns to the previous keyboard after a dictation again. It stayed open.
- The voice screen's **Record** button no longer records at a password field. Before, the speech was recorded and, in online mode, sent for transcription, and the text was then dropped.
- When the voice screen can't insert the text, or AI cleanup failed, the message now shows as a toast, since the screen closes.
- A very long recording now stops and is transcribed before Budgie runs out of memory, with the usual warning 30 s before. Before, it could fail at that point and lose everything said. This stop applies with the limit **Off** and before a set limit. It comes after about 17 minutes on most phones, and earlier on a phone with little memory.
- Settings restored from a backup of an older Budgie version are brought up to date right after the restore, not at the next start of the app.
- A list of saved cleanup prompts that Budgie could not read in full no longer brings back an older copy of the list in place of newer prompts.
- **Keep in sync:** a new phone that joins a shared folder now takes the file's cleanup style, tone and selected prompt. Before, its own defaults went into the file and reset the other phones.
- When the phone runs out of space while Parakeet 110M is unpacked, Budgie deletes the unpacked files and keeps the download. **Tap to continue** is then no longer refused for the space those files took.
- When a call or another app takes the microphone during a recording, or the microphone switch is off, Budgie now says so after about 1.5 s of silence ("No sound: the microphone is off, or a call or another app is using it"). The message stays until sound returns or the recording ends. On the voice typing screen, that message no longer ends at once. Only the message is new: the recording goes on, and the silence is still trimmed or uploaded as before.
- When the voice detector fails to load while memory is short, Budgie tries again after it next frees its memory (idle, screen off or low memory), not only after "Trim silence" is switched.
- Transcribe while you speak: steady noise or speech without a pause for more than a minute no longer makes Budgie hold more and more audio. The live parts stop, and the whole recording is transcribed after the stop.
- **Keep in sync** also looks at the folder when a recording starts. Before, changes from another device could stop arriving after Android closed the storage app, until a list changed on this phone.
- The log no longer names the sync folder when the folder can't be read.
- The budgie on the floating button now has the same size when it is still and when it moves. Before, it became smaller when an animation stopped.
- Setup assistant with TalkBack: after you pick a provider, a cleanup mode or an input path, the focus stays on the row you picked. It no longer jumps to the top of the page.
- With gesture navigation, a press or drag that starts on the floating button is no longer taken as a Back swipe.
- A vocabulary term of up to three capitals, such as `AM = a m`, no longer makes AI cleanup lose the everyday word ("I am" became nothing).
- With **Always ready**, a model whose loading ends Budgie (a damaged file, or a model too big for the phone) is no longer loaded again at every start. Budgie stays up, so another model can be picked. The next dictation still tries the model, and another model loads at the start as usual.
- Cleanup and translation of a long dictation (past about 15 minutes) with Claude or Gemini no longer end as "The result was cut off (too long)".
- Gemini models whose thinking can't be turned off, such as `gemini-2.5-pro`, get the time and room they need, so cleanup with them no longer times out or gets cut off.
- After the floating button was turned off and on again, a chosen **CPU cores** setting could stop applying, and two models could be in memory for a moment. The old model is now freed before the next one loads.
- When a recording can't be handed to the local model, the button turns orange for a retry. It no longer stays busy until you hold it.
- On the voice typing screen, a short message such as "Loading model…" or the 30-second warning goes away again and the status shows.
- If the voice screen closes before it can insert the text, Budgie copies the text. Before, the message said the text was copied, but nothing was copied. A password field still gets no copy.
- In the setup assistant, **Next** with an empty key field keeps the field's focus and the keyboard.
- The daily update check runs again after the phone's clock was set back. Turning the phone during the check no longer sends a second request.
- A server whose certificate the phone doesn't trust now gives "The server's certificate isn't trusted by this phone", not a technical error text.
- An error that says "insufficient" about something other than the account, such as too little audio, no longer reads "No credit left on the API account".
- A long recording for Gemini is uploaded only to an https address of Google's own servers.
- If Budgie cannot build the request that deletes a long Gemini recording, it still asks Google to delete that file.
- Cancelling a download right after continuing it now deletes the part already downloaded, like any other cancel. The row no longer goes back to "Paused". Only when Android refuses to start the download at that moment does the part stay, with the row at "Paused".
- After a change of Android's font size or **Bold text** setting, the message, the language badge and the ✕ beside the floating button use the new text style at once.
- If Android drops the floating button's window, Budgie adds the button again.
- TalkBack reads the ✕ that discards a failed dictation as a button.
- **App by app** opens faster and uses less memory: it reads the icons of the apps it shows, not of every installed app. In a search, the icons appear a moment after the names.
- In a right-to-left language, the choice dialogs with descriptions are indented on the correct side.
- When Budgie finds a second list of saved cleanup prompts that it can't read in full, it now keeps a copy of that one too. Before, only the first such list was kept, so prompts in a later one could be lost.
- When the floating button is turned off during a dictation, that dictation now ends. Before, it could stay as a retry that nothing could reach, with the voice screen showing **Finish dictation with the floating button**, or keep recording.
- A floating-button dictation is no longer typed into the voice screen's text field when the floating button goes away meanwhile.
- The floating button no longer shows the voice screen's dictation as its own, and its ✕ and hot bar no longer change it. A tap or hold on it then shows **Finish the dictation on the voice screen**.
- In cloud mode, a recording stops before the provider's upload limit. A long OpenAI, OpenRouter or custom-server recording no longer ends as "Recording too long for this provider" with a Retry that cannot succeed. Local mode still uses **Recording limit**.
- Cleanup through OpenAI or OpenRouter now waits longer for any model that is not known to be fast, so a reasoning model outside the old list no longer times out.
- A cancelled touch while the hot bar is open now closes the hot bar and starts nothing. Before, the hot bar could stay on the screen with no way to close it.
- With only keyboard voice typing, Budgie keeps the dictation owner and the loaded model after the voice screen closes. The keep lasts for the idle-release time. The next dictation reuses the loaded model. **Load the model at the first dictation** still skips a load at start. **Free model memory when idle** still frees the model after that idle time. A value of Never keeps the loaded model until screen-off, memory pressure, or the end of the process.
- A cloud reply whose error is a plain string, such as `"model not loaded"`, now shows that text. Before, cleanup, translation and Gemini transcription could show only "API error".
- A TalkBack action on the floating button now runs the choice TalkBack named. If that choice is gone, the action does nothing. Before, a changed list could run a different choice.

## 2.4.0-beta.3 – 2026-12-29

This is a beta of 2.4.0.

### Changed
- After you add, edit or delete a style or a saved prompt, the Cleanup screen rebuilds only those lists. The rest of the page stays.

### Fixed
- In cloud mode, a recording stops before the provider's upload limit. A long OpenAI, OpenRouter or custom-server recording no longer ends as "Recording too long for this provider" with a Retry that cannot succeed. Local mode still uses **Recording limit**.
- Cleanup through OpenAI or OpenRouter now waits longer for any model that is not known to be fast, so a reasoning model outside the old list no longer times out.
- A cancelled touch while the hot bar is open now closes the hot bar and starts nothing. Before, the hot bar could stay on the screen with no way to close it.
- With only keyboard voice typing, Budgie keeps the dictation owner and the loaded model after the voice screen closes. The keep lasts for the idle-release time. The next dictation reuses the loaded model. **Load the model at the first dictation** still skips a load at start. **Free model memory when idle** still frees the model after that idle time. A value of Never keeps the loaded model until screen-off, memory pressure, or the end of the process.
- A cloud reply whose error is a plain string, such as `"model not loaded"`, now shows that text. Before, cleanup, translation and Gemini transcription could show only "API error".
- A TalkBack action on the floating button now runs the choice TalkBack named. If that choice is gone, the action does nothing. Before, a changed list could run a different choice.

## 2.4.0-beta.2 – 2026-12-28

This is a beta of 2.4.0.

### Changed
- The privacy policy says that Google deletes a long Gemini recording after 48 hours if the delete request fails, or if the connection drops before Budgie learns the name of the file.

### Fixed
- A vocabulary term of up to three capitals, such as `AM = a m`, no longer makes AI cleanup lose the everyday word ("I am" became nothing).
- With **Always ready**, a model whose loading ends Budgie (a damaged file, or a model too big for the phone) is no longer loaded again at every start. Budgie stays up, so another model can be picked. The next dictation still tries the model, and another model loads at the start as usual.
- Cleanup and translation of a long dictation (past about 15 minutes) with Claude or Gemini no longer end as "The result was cut off (too long)".
- Gemini models whose thinking can't be turned off, such as `gemini-2.5-pro`, get the time and room they need, so cleanup with them no longer times out or gets cut off.
- After the floating button was turned off and on again, a chosen **CPU cores** setting could stop applying, and two models could be in memory for a moment. The old model is now freed before the next one loads.
- When a recording can't be handed to the local model, the button turns orange for a retry. It no longer stays busy until you hold it.
- On the voice typing screen, a short message such as "Loading model…" or the 30-second warning goes away again and the status shows.
- On the voice typing screen, "No sound: the microphone is off, or a call or another app is using it" stays until sound returns or the recording ends. Before, that message ended at once.
- If the voice screen closes before it can insert the text, Budgie copies the text. Before, the message said the text was copied, but nothing was copied. A password field still gets no copy.
- In the setup assistant, **Next** with an empty key field keeps the field's focus and the keyboard.
- The daily update check runs again after the phone's clock was set back. Turning the phone during the check no longer sends a second request.
- A server whose certificate the phone doesn't trust now gives "The server's certificate isn't trusted by this phone", not a technical error text.
- An error that says "insufficient" about something other than the account, such as too little audio, no longer reads "No credit left on the API account".
- A long recording for Gemini is uploaded only to an https address of Google's own servers.
- If Budgie cannot build the request that deletes a long Gemini recording, it still asks Google to delete that file.
- Cancelling a download right after continuing it now deletes the part already downloaded, like any other cancel. The row no longer goes back to "Paused". Only when Android refuses to start the download at that moment does the part stay, with the row at "Paused".
- After a change of Android's font size or **Bold text** setting, the message, the language badge and the ✕ beside the floating button use the new text style at once.
- If Android drops the floating button's window, Budgie adds the button again.
- TalkBack reads the ✕ that discards a failed dictation as a button.
- **App by app** opens faster and uses less memory: it reads the icons of the apps it shows, not of every installed app. In a search, the icons appear a moment after the names.
- In a right-to-left language, the choice dialogs with descriptions are indented on the correct side.
- When Budgie finds a second list of saved cleanup prompts that it can't read in full, it now keeps a copy of that one too. Before, only the first such list was kept, so prompts in a later one could be lost.
- When the floating button is turned off during a dictation, that dictation now ends. Before, it could stay as a retry that nothing could reach, with the voice screen showing **Finish dictation with the floating button**, or keep recording.
- A floating-button dictation is no longer typed into the voice screen's text field when the floating button goes away meanwhile.
- The floating button no longer shows the voice screen's dictation as its own, and its ✕ and hot bar no longer change it. A tap or hold on it then shows **Finish the dictation on the voice screen**.

## 2.4.0-beta.1 – 2026-12-28

This is a beta of 2.4.0.

### Added
- **Help and about** has a **Privacy policy** row. The setup welcome page links the policy too. The link opens [aiviary.github.io/Budgie/PRIVACY.html](https://aiviary.github.io/Budgie/PRIVACY.html).
- **The setup assistant asks whether you want AI cleanup**, with a before and after example. A yes walks you through the service and its key, when to clean up, the style (with the same live example as in the settings) and the tone. **Not now** and **Set up later** go straight on, and set cleanup to Never.
- **Try it**: the last page of the setup assistant has a field for a first dictation, once Budgie is ready.
- **Get a key** in the setup assistant opens the page of the service's website where you make an API key.
- **Help and about** has a **Report a problem** row. It opens a new GitHub issue for wrong or harmful AI cleanup output.
- The Google Play build gets its updates from Play. It asks at most once a day to download a new version, then offers a restart. Its **Updates** row opens the Play Store, it has no GitHub update check and no **Include beta releases** switch, and setup skips **Allow restricted settings**. The GitHub and F-Droid build does not change.

### Changed
- The setup assistant uses the names, icons and rows of the settings, in plainer words. Its last page has the status card and the next steps of the main screen, and opens the real settings pages. It recommends speech to text on the phone, the floating button, and cleanup set to Always.
- If you use only keyboard voice typing, the last page of the setup assistant no longer explains cleanup with the floating button.
- The setup assistant no longer has a page of its own for **Keep running**. Its last page links the **Keep running** settings.
- AI cleanup with a long vocabulary uses less time, and a very long dictation uses less memory. In a dictation of more than about 2,000 words, Budgie no longer takes back a vocabulary word that cleanup added by itself.
- The accessibility explanation now covers only what the accessibility service does. The offline or online setup page says where your recording goes. The **Cleanup** screen says that the text of a cleaned-up or translated dictation goes to the cleanup service, and the recording does not.
- The accessibility service description in Android settings no longer says that it records audio.
- **About** and the store text link the new project page, [github.com/AIviary/Budgie](https://github.com/AIviary/Budgie).
- The privacy policy (PRIVACY.md) is rewritten for Google Play. It names the publisher, lists every data flow, adds a table of how long each type of data stays and how to delete it, and links `AIviary/Budgie`. It is published at [aiviary.github.io/Budgie/PRIVACY.html](https://aiviary.github.io/Budgie/PRIVACY.html). The draft Play Data safety answers are in `docs/play-data-safety.md`.
- The budgie on the button draws at most 30 times a second while it bobs and flaps, as it already did while singing. On a 120 Hz screen it drew four times as often during transcription and cleanup.
- A recording kept for a retry (orange button) is discarded when Android reports that the phone is out of memory, but only when it is larger than about 5 MB (about 2.5 minutes). The message "Recording discarded: the phone is out of memory" shows, and the phone does not buzz. Shorter recordings stay. Ordinary memory warnings keep every recording, and a kept text always stays.

### Fixed
- The voice screen returns to the previous keyboard after a dictation again. It stayed open.
- The voice screen's **Record** button no longer records at a password field. Before, the speech was recorded and, in online mode, sent for transcription, and the text was then dropped.
- When the voice screen can't insert the text, or AI cleanup failed, the message now shows as a toast, since the screen closes.
- A very long recording now stops and is transcribed before Budgie runs out of memory, with the usual warning 30 s before. Before, it could fail at that point and lose everything said. This stop applies with the limit **Off** and before a set limit. It comes after about 17 minutes on most phones, and earlier on a phone with little memory.
- Settings restored from a backup of an older Budgie version are brought up to date right after the restore, not at the next start of the app.
- A list of saved cleanup prompts that Budgie could not read in full no longer brings back an older copy of the list in place of newer prompts.
- **Keep in sync:** a new phone that joins a shared folder now takes the file's cleanup style, tone and selected prompt. Before, its own defaults went into the file and reset the other phones.
- When the phone runs out of space while Parakeet 110M is unpacked, Budgie deletes the unpacked files and keeps the download. **Tap to continue** is then no longer refused for the space those files took.
- When a call or another app takes the microphone during a recording, or the microphone switch is off, Budgie now says so after about 1.5 s of silence ("No sound: the microphone is off, or a call or another app is using it"). The message stays until sound returns or the recording ends. Only the message is new: the recording goes on, and the silence is still trimmed or uploaded as before.
- When the voice detector fails to load while memory is short, Budgie tries again after it next frees its memory (idle, screen off or low memory), not only after "Trim silence" is switched.
- Transcribe while you speak: steady noise or speech without a pause for more than a minute no longer makes Budgie hold more and more audio. The live parts stop, and the whole recording is transcribed after the stop.
- **Keep in sync** also looks at the folder when a recording starts. Before, changes from another device could stop arriving after Android closed the storage app, until a list changed on this phone.
- The log no longer names the sync folder when the folder can't be read.
- The budgie on the floating button now has the same size when it is still and when it moves. Before, it became smaller when an animation stopped.
- Setup assistant with TalkBack: after you pick a provider, a cleanup mode or an input path, the focus stays on the row you picked. It no longer jumps to the top of the page.
- With gesture navigation, a press or drag that starts on the floating button is no longer taken as a Back swipe.

## 2.3.0 – 2026-12-27

### Added
- **Text size** under **Button and hot bar** sets the size of the hot bar text: Default (100%), Large (115%), Larger (130%) or Largest (150%). The rows get taller with the text. Fewer rows then show at a time, and the hot bar scrolls to the others. The label beside the button uses the same size. Android's font size still applies on top, up to 125%.
- The hot bar follows Android's **Bold text** setting (Android 12 and later).
- **Button size** under **Button and hot bar**: Normal (44 dp), Large (56 dp) or Extra large (72 dp). The hold ring, the glyph and the language badge grow with the button.
- **Outline** under **Button and hot bar** puts a thin black or white ring around the button. The button then shows on any background.
- **Show the state in words** under **Button and hot bar**: the label beside the button says Recording, Recording with cleanup, Working or Tap to retry. The label can then use two lines.
- **Hold time** under **Button and hot bar**: Short (0.6 s), Normal (0.8 s) or Long (1.2 s). The ring fills in this time.
- **Glowing screen edge** now has a width: Off, Thin (14 dp) or Wide (32 dp). A glow that was on stays Thin.
- A recording with AI cleanup shows a sparkle on the button for the full recording. Red and purple are no longer the only difference.
- Messages above the button stay longer when you set a longer **Time to take action** in Android's accessibility settings.

### Fixed
- The retry icon on the orange button is black. White on orange had too little contrast.
- The recording hot bar keeps a space for its line "For this dictation only". On a short landscape screen, its last row no longer touches the screen edge.

## 2.2.0 – 2026-12-26

### Added
- **Reworked,** a new cleanup style after Polished. Cleanup may use new words and a new order. It cuts repetition and side comments, and keeps every point, name, number and request, and how sure you sounded. It goes with every tone. Its instructions also apply to a style of your own that uses **Rewrite as written text**.
- During a Floating button recording, hold the button to open the hot bar. A tap still stops and transcribes. The pick applies to this dictation only. Budgie does not save it, even when the hot bar remembers picks for each app or for all apps. The recording menu has no **Settings** and no **Add more**. Lift with no slide to keep recording with no change. TalkBack offers matching actions during the recording. An idle hold still opens the hot bar before recording, and still saves as the remember settings say.

### Fixed
- Budgie Test pull request APKs now show **Budgie Test** in Android keyboard settings, with the full-colored launcher icon. The keyboard switcher under the keyboard still shows the white parrot.

## 2.2.0-beta.2 – 2026-12-26

This is a beta of 2.2.0.

### Added
- The Keyboard voice typing settings page always says: Keyboard voice typing does not work with Gboard. The Floating button still works with Gboard.
- **Look of the button**, under **Button and hot bar**: pick a color on a color chart, a brightness and an opacity (20% to 100%), each on its own for the waiting button, a recording, and a recording with AI cleanup. The ring around the button and the glowing screen edge use your colors too. **Use default** brings the old look back ([#82](https://github.com/AIviary/Budgie/issues/82)).
- **Animations** can be turned off there. The budgie then holds still, and the hot bar opens without unfolding. The ring that shows how long to hold still fills.

### Fixed
- The top of the main settings again says whether the floating button and keyboard voice typing are on or off. 2.2.0-beta.1 had dropped these lines ([#132](https://github.com/AIviary/Budgie/issues/132)).
- After silence, the Floating button and Keyboard voice typing return to idle. Budgie shows "No speech detected". It does not show Retry or ✕. Retry stays when transcription fails and the recording still exists.


## 2.2.0-beta.1 – 2026-12-25

This is a beta of 2.2.0.

### Added
- **Your own cleanup styles.** Tap a style under **Cleanup** to see every setting it is made of. An example at the bottom shows what each setting does. It is written into the app, so it needs no key and is not a live AI result.
- Change a built-in style and Budgie offers to save it as your own, with a name. The built-in style stays as it was. **New style** starts from any style. Make as many as you like. They show on the hot bar and in **App by app**, and they go with every tone.

### Changed
- **Custom** is now the first of your own styles. You can rename or delete it. Apps that use it keep it. **Advanced cleanup** is gone: each style has those settings on its own page.
- **Backup and sync** carries your own styles. An older Budgie that shares the file shows them as saved prompts. If it then writes the file, they stay prompts and can no longer be changed setting by setting.
- **The settings are regrouped.** The main screen is now one short list in three groups, **Your text**, **Dictating** and **Budgie**, and each row shows what is in use. Your settings carry over, and none is gone.
- **Speech to text** holds the choice between this phone and the cloud, your language, the models and the transcription service.
- **Cleanup** holds when to clean up, the style and tone, your prompts, and the service for cleanup and translation.
- **Button and hot bar** turns the floating button on and holds what the hot bar remembers. **Recording** holds everything about the microphone. **Keyboard voice typing** has a page of its own. Its field-read warning is there now.
- **App by app** replaces the two separate app lists. One list shows where the button is hidden and the style, tone and language each app has of its own. **Same as everywhere** follows your settings. A new app no longer starts with a copy of today's settings. **Forget** also takes the app off the floating button's list.
- **Battery and speed** replaces Advanced. **Save battery**, **Balanced** and **Always ready** set everything at once, and each setting stays below them. The values of the presets are not measured on phones yet.
- New names: Trim silence is **Skip silence**, Clean up audio is **Even out the sound**, API keys is **AI services**, and Export, import and sync is **Backup and sync**.

### Fixed
- In "Only while typing in a text field", when Budgie can't tell whether the text field is still on screen, it now checks again up to three times. Before, the button could stay until the screen changed. The device log now shows the result of these checks, never the field's text ([#78](https://github.com/AIviary/Budgie/issues/78)).

## 2.1.1-beta.1 – 2026-12-25

This is a beta of 2.1.1.

### Fixed
- AI cleanup replaces a word with a vocabulary term only when that word is a listed heard spelling. Cleanup sees only the vocabulary entries that appear in this dictation. If cleanup invents a term, Budgie undoes that term and keeps the other cleanup edits.

## 2.1.0 – 2026-12-25

### Added

- **Keyboard voice typing.** Android keyboard settings can list Budgie as a voice input method. A keyboard microphone key can open Budgie when Budgie is the first shortcut. HeliBoard opens the first voice shortcut. If the keyboard does not use Budgie, turn off other voice input methods, or check whether the keyboard can choose the voice input provider. HeliBoard currently cannot choose. Budgie cannot force the keyboard. Budgie has no in-app switch for this path. Android keyboard settings are the only enable and disable control.
- **Keyboard voice typing dictation.** The voice screen records, transcribes, inserts with `commitText`, and returns to the previous keyboard. It uses the saved style, tone, language, and cleanup defaults. It has no hot bar. A missing microphone or local model opens Budgie settings. A failed transcription offers Retry and Close. A password field gets no text and no clipboard copy. A failed insert copies the text.
- **Both paths.** When the floating button and keyboard voice typing are both on, only one dictation runs at a time. The paths share one loaded model and one idle timer. **Keep the floating button while the keyboard is open** is on by default.
- **Input path status** at the top of main settings. The lines say whether the floating button and keyboard voice typing are on or off. When keyboard voice typing is on, a warning says that Budgie can see the selected text field. Budgie does not read that field. The permission is required.
- **Keyboard voice typing** row under **Voice screen**. A tap opens Android keyboard settings. Budgie still has no in-app switch for this path.
- **Setup paths.** The setup assistant lets you pick the floating button, keyboard voice typing, or both. It walks through each chosen path. A first run can finish without the accessibility explanation when you use only keyboard voice typing. The status card can say Ready when keyboard voice typing is on and the rest of setup is in place. Next-step titles are **Turn on the floating button** and **Turn on keyboard voice typing**.

### Changed
- **Hold** opens the hot bar. Recording starts when you lift your finger. The microphone stays off while you slide. A cancelled touch starts nothing.
- **Settings** on the main screen use **Shared**, **Accessibility**, and **Voice screen**. **Apps** hides only the floating button.
- **Hot bar** lists only the apps that already remember a pick. The list uses the same look as **Button & insertion → Apps**: app icons and a **Search all apps** field. Search finds every installed app, including apps with no saved settings. Pick an app to open its style, tone, and language. **Add app** still picks an installed app or takes a package name. Tap a listed app to set its style, tone and language.
- The keyboard voice screen shows the Budgie name and icon. The budgie sings while you speak, the same animation as the floating button.
- When Hot bar remember is only for one dictation, a dictation still starts with that app's saved style, tone, and language. A Hot bar pick then lasts for that dictation only.
- **Compact length** and **How much the words may change** now show a short description under each choice. Compact length says the pick is used when Compact is the style. Advanced cleanup names the word-change choices by what they do. Stored settings and cleanup prompts are unchanged.

### Fixed
- Opening **Keyboard voice typing** no longer crashes Budgie. A keyboard microphone key can still open the voice screen. Close still returns to the previous keyboard.
- Opening settings no longer crashes on Android 14 and later. Budgie now asks Android for the enabled keyboards. It no longer reads a setting that those versions block.
- **Export, import and sync** now includes extra instructions. Android backup already saved that field.
- **Export, import and sync** now includes the current cleanup style, including Custom. An old file without those fields still imports.
- When keyboard voice typing cannot start because the floating button is dictating, the voice screen says **Finish dictation with the floating button**.
- A keyboard dictation and the floating button no longer share Retry. Retry stays on the path that started the dictation. A second Retry tap does not crash.
- Opening the keyboard microphone during a floating-button dictation no longer pretends to record. The second start waits until the first dictation ends.
- The Hot bar app list shows each app's saved style, tone, and language, also when remember is only for one dictation.
- Keyboard voice typing no longer shows the floating button in an app that hides the button.
- **Compact length** and **How much the words may change** now inset the title, the note, and the choice rows on the left, like the rest of the settings screens.
- The keyboard selector and the voice subtype now show **Budgie**. Settings and setup still name the path Keyboard voice typing.
- Hiding or finishing the voice screen now stops its recording and dictation. Close, Back, and a keyboard switch already did this.
- The Hot bar app search field says **Search all apps**.
- The voice screen shows the style and tone chosen for this dictation beside the Budgie icon.
- Voice-screen Retry after no speech or a failed transcription listens again and stays listening until you stop.
- The keyboard selector shows the white Budgie parrot next to the name. The icon uses the same glyph as the tile and overlay, on a transparent background.
- After a failed voice-screen transcription, the screen offers Retry and Close. Close ends Retry and returns to the previous keyboard.

## 2.0.2 – 2026-12-24

### Added
- **The hot bar**, a new menu when you hold the button, replaces the arc. Slide up or down to pick a cleanup style by name, saved prompts included, and the budgie hops along. Slide inward to pick a language as well. The list scrolls, so it holds any number of styles. Letting go without moving works as before.
- **The hot bar remembers your picks.** The style, tone and language you pick there are used again the next time you dictate in that app, until you pick something else. **AI cleanup → Hot bar** sets this separately for style, tone and language: for each app, for all apps, or only for one dictation. As spoken still counts for one dictation.
- **Hot bar** lists only the apps that already remember a pick. The list uses the same look as **Button & insertion → Apps**: app icons and a **Filter** field. Search filters those configured apps. **Add app** still picks an installed app or takes a package name. Tap a listed app to set its style, tone and language.
- **Hot bar apps by hand.** **AI cleanup → Hot bar** can add an app even when the list is empty. Pick an installed app, or type its package name. A new app starts with the current style, tone and language. Tap the app to change those, or to make it forget. A pick on the hot bar still remembers the app you dictate in. The button hide and show list is unchanged.
- **App icons** beside the names on the Hot bar app list and on **Button & insertion → Apps**. Each icon is read once when the list opens. A missing app shows its name only.
- **As spoken** on the hot bar skips AI cleanup for one dictation in every cleanup mode. It replaces the crossed-out sparkle, which only showed when cleanup was Always.
- A label beside the button shows the style, tone and language you picked until the text is in. It also shows a remembered pick, so you see it before you finish speaking.
- TalkBack's actions menu on the button offers "Dictate as …" for each cleanup style, the other tones, and "Dictate without translation" where a language is remembered.
- **Cleanup styles** replace Simple cleanup and its switches: Quick fix, Everyday (the default), Polished, Compact and Dev. **Advanced** shows every setting the style uses. Change one and the style becomes Custom; pick a style again to set everything back.
- **Compact,** a new cleanup style that cuts the rambling and keeps what matters. **Style and tone → Compact length** sets how short: short, natural sentences, or as few words as possible.
- **Tone** for cleanup that may polish or rewrite: My tone, Casual, Professional or Formal. Everyday and Dev take a tone too; cleanup then replaces only the words that don't fit it. Quick fix, As spoken and saved prompts have no tone. **Rewrite** is new and restructures the text freely.
- **Hot bar slide** under **Button & insertion**. It sets how far you slide to move to the next hot bar option: Short (32 dp), Medium (40 dp, the default) or Long (56 dp).
- **Updates** at the bottom of the main settings. Budgie checks GitHub Releases at most once a day when settings open. A newer release highlights the row, for example "Update available: 1.13.3". A tap opens that release page. Budgie does not download or install the APK. **Include beta releases** is off by default: only the latest stable release is offered. Turn it on to see GitHub pre-releases. A failed check leaves the row quiet.

### Changed
- **The hot bar opens with Style, Tone and Language,** each showing what it is set to, then As spoken and Settings. Slide to one, then inward to its choices. A pick stays when you slide back, so you can set the others too.
- **Style and tone are two separate choices.** Style is how much Budgie changes, tone is how the result sounds. The settings screen, now called **Style and tone**, lists both; Tone is no longer in Advanced, and it stays when you change the style.
- The Professional style is now called **Polished**, since Professional is a tone. If you used it, you now have Polished with the Professional tone, which does the same.
- With cleanup set to Never, a translation now fixes only errors, as Quick fix does, instead of using the selected style.
- Your Simple settings carry over. The defaults are now called Everyday, and other switches show as Custom. The Light and Standard levels are now both "Keep my words", since the switches say what cleanup may do.
- Cleanup settings no longer contradict each other: each one puts a single rule into the prompt, and one that is off tells the model to leave that part alone.
- Dev follows the same rules as Everyday, plus the technical ones, and can be adjusted. It now also removes filler words and slips, and no longer corrects grammar unless you allow Polish.
- Built-in cleanup prompts are shorter. Each rule now says its job once, with one example where a pattern is needed. A prompt you saved stays as you wrote it.
- The hot bar now needs a longer slide to move to the next option. The old 24 dp hop was easy to overshoot.
- In the style, tone and language lists, a faint outline marks the choice already in use.
- To remember picks by app, Budgie stores the names of the apps you pick something in, on the phone and in your Android backup. The accessibility notice and PRIVACY.md say so.

### Fixed
- Cleanup now turns things you list off into a list, also when you said them in one sentence, and numbers steps that have an order. Two of its rules contradicted each other, so it often left them in the sentence. Things only mentioned in passing stay there.
- Sliding past the end of the hot bar no longer closes it. A pick counts only when you lift your finger. A cancelled touch, for example when the finger leaves the screen, keeps the menu open.

## 2.0.2-beta.3 – 2026-12-24

This is a beta of 2.0.2.

### Added
- **Hot bar slide** under **Button & insertion**. It sets how far you slide to move to the next hot bar option: Short (32 dp), Medium (40 dp, the default) or Long (56 dp).
- **Hot bar apps by hand.** **AI cleanup → Hot bar** can add an app even when the list is empty. Pick an installed app, or type its package name. A new app starts with the current style, tone and language. Tap the app to change those, or to make it forget. A pick on the hot bar still remembers the app you dictate in. The button hide and show list is unchanged.
- **App icons** beside the names on the Hot bar app list and on **Button & insertion → Apps**. Each icon is read once when the list opens. A missing app shows its name only.

### Changed
- The hot bar now needs a longer slide to move to the next option. The old 24 dp hop was easy to overshoot.
- In the style, tone and language lists, a faint outline marks the choice already in use.

### Fixed
- Sliding past the end of the hot bar no longer closes it. A pick counts only when you lift your finger. A cancelled touch, for example when the finger leaves the screen, keeps the menu open.

## 2.0.2-beta.2 – 2026-12-23

This is a beta of 2.0.2.

### Added
- **Updates** at the bottom of the main settings. Budgie checks GitHub Releases at most once a day when settings open. A newer release highlights the row, for example "Update available: 1.13.3". A tap opens that release page. Budgie does not download or install the APK. **Include beta releases** is off by default: only the latest stable release is offered. Turn it on to see GitHub pre-releases. A failed check leaves the row quiet.

### Changed
- Built-in cleanup prompts are shorter. Each rule now says its job once, with one example where a pattern is needed. A prompt you saved stays as you wrote it.

## 2.0.2-beta.1 – 2026-12-23

This is a beta of 2.0.2.

### Added
- **The hot bar remembers your picks.** The menu you get by holding the button is now called the hot bar. The style, tone and language you pick there are used again the next time you dictate in that app, until you pick something else. **AI cleanup → Hot bar** sets this separately for style, tone and language: for each app, for all apps, or only for one dictation. It also lists the apps with what they remember, and lets you forget them. As spoken still counts for one dictation.
- **Compact,** a new cleanup style that cuts the rambling and keeps what matters. **Style and tone → Compact length** sets how short: short, natural sentences, or as few words as possible.

### Changed
- The label beside the button also shows a remembered style, tone or language, so you see it before you finish speaking.
- TalkBack's actions menu follows what the app remembers, and offers "Dictate without translation" where a language is remembered.
- To remember picks by app, Budgie stores the names of the apps you pick something in, on the phone and in your Android backup. The accessibility notice and PRIVACY.md say so.

## 2.0.1-beta.1 – 2026-12-23

This is a beta of 2.0.1.

### Added
- **Tone on the Perch:** My tone, Casual, Professional or Formal for one dictation. Everyday and Dev take a tone too; cleanup then replaces only the words that don't fit it. Quick fix, As spoken and saved prompts have no tone.
- TalkBack's actions menu on the button offers the other tones.

### Changed
- **The Perch opens with Style, Tone and Language,** each showing what it is set to, then As spoken and Settings. Slide to one, then inward to its choices. A pick stays when you slide back, so you can set the others too.
- **Style and tone are two separate choices.** Style is how much Budgie changes, tone is how the result sounds. The settings screen, now called **Style and tone**, lists both; Tone is no longer in Advanced, and it stays when you change the style.
- The Professional style is now called **Polished**, since Professional is a tone. If you used it, you now have Polished with the Professional tone, which does the same.

### Fixed
- Cleanup now turns things you list off into a list, also when you said them in one sentence, and numbers steps that have an order. Two of its rules contradicted each other, so it often left them in the sentence. Things only mentioned in passing stay there.

## 2.0.0-beta.1 – 2026-12-23

This is a beta of 2.0.0.

### Added
- **The Perch**, a new menu when you hold the button, replaces the arc. Slide up or down to pick a cleanup style by name, saved prompts included, and the budgie hops along. Slide inward to pick a language as well. The list scrolls, so it holds any number of styles. A pick counts for one dictation. Letting go without moving works as before.
- **As spoken** on the Perch skips AI cleanup for one dictation in every cleanup mode. It replaces the crossed-out sparkle, which only showed when cleanup was Always.
- A label beside the button shows the style and language you picked until the text is in.
- TalkBack's actions menu on the button offers "Dictate as …" for each cleanup style.
- **Cleanup styles** replace Simple cleanup and its switches: Quick fix, Everyday (the default), Professional and Dev. **Advanced** shows every setting the style uses. Change one and the style becomes Custom; pick a style again to set everything back.
- **Tone** for cleanup that may polish or rewrite: My tone, Casual, Professional or Formal. **Rewrite** is new and restructures the text freely.

### Changed
- With cleanup set to Never, a translation now fixes only errors, as Quick fix does, instead of using the selected style.
- Your Simple settings carry over. The defaults are now called Everyday, and other switches show as Custom. The Light and Standard levels are now both "Keep my words", since the switches say what cleanup may do.
- Cleanup settings no longer contradict each other: each one puts a single rule into the prompt, and one that is off tells the model to leave that part alone.
- Dev follows the same rules as Everyday, plus the technical ones, and can be adjusted. It now also removes filler words and slips, and no longer corrects grammar unless you allow Polish.

## 1.13.2 – 2026-12-23

### Changed
- AI cleanup now looks for misheard words, also when they are spelled correctly: a word or name that makes no sense in its sentence becomes the similar-sounding one that does. It also completes words with missing letters. This is part of Simple cleanup at every rewrite level and of Dev cleanup, and has no switch. A prompt you saved stays as it is.
- Cleanup uses your Vocabulary to recognize misheard words, not only to spell them.
- Filler removal also covers "hmm", "huh", "like" and "you know" where they mean nothing.
- The Light rewrite level no longer contradicts the Simple switches.

### Fixed
- The button now goes away when the text field does. In Telegram, Discord and other apps that switch from a chat to the chat list inside one window, it stayed on screen ([#78](https://github.com/AIviary/Budgie/issues/78)).

## 1.13.2-beta.1 – 2026-12-23

The beta of 1.13.2, with the same changes.

## 1.13.1 – 2026-12-23

### Added
- **Apps** under Button & insertion: hide the button in the apps you pick, or show it only in them. It works in both button modes ("Only while typing in a text field" and "Always"). With no app picked nothing changes. A dictation that already runs keeps the button until it ends.
- **Export, import and sync**, reached from Vocabulary and from Cleanup prompts: both lists in one JSON file, without API keys or other settings. Import merges the file with your lists or replaces them.
- **Keep in sync** with a folder you pick, for two phones that share it through something like Syncthing (off by default). An edit on one phone reaches the other; if both changed, the lists are merged. It runs only while the accessibility service is on, and nothing polls.
- Simple cleanup can be composed from a rewrite level and switch rows. Light changes punctuation and capitalization only. Standard uses the Simple rules, with filler removal on and spoken punctuation off by default. Polished adds clearer sentences and still does not translate. Extra instructions append after the selected prompt. A custom prompt can insert the current composed Simple text.

### Changed
- The button also shows in Budgie's own text fields, so you can dictate a cleanup prompt or a vocabulary word. It stays hidden over the API key fields.
- The accessibility explanation mentions that Budgie looks at which app is in front if you pick apps for the button.
- The built-in Simple prompt now treats the transcript as text to clean, never as a request, and returns only the cleaned text with no quotes or labels. Anyone with Simple selected gets the composed text at once. A prompt saved with "Copy to your prompts" stays as it is.

## 1.13.1-beta.1 – 2026-12-22

This is a beta of 1.13.1.

### Added
- **Apps** under Button & insertion: hide the button in the apps you pick, or show it only in them. It works in both button modes ("Only while typing in a text field" and "Always"). With no app picked nothing changes. A dictation that already runs keeps the button until it ends.
- **Export, import and sync**, reached from Vocabulary and from Cleanup prompts: both lists in one JSON file, without API keys or other settings. Import merges the file with your lists or replaces them.
- **Keep in sync** with a folder you pick, for two phones that share it through something like Syncthing (off by default). An edit on one phone reaches the other; if both changed, the lists are merged. It runs only while the accessibility service is on, and nothing polls.
- Simple cleanup can be composed from a rewrite level and switch rows. Light changes punctuation and capitalization only. Standard uses the Simple rules, with filler removal on and spoken punctuation off by default. Polished adds clearer sentences and still does not translate. Extra instructions append after the selected prompt. A custom prompt can insert the current composed Simple text.

### Changed
- The button also shows in Budgie's own text fields, so you can dictate a cleanup prompt or a vocabulary word. It stays hidden over the API key fields.
- The accessibility explanation mentions that Budgie looks at which app is in front if you pick apps for the button.
- The built-in Simple prompt now treats the transcript as text to clean, never as a request, and returns only the cleaned text with no quotes or labels. Anyone with Simple selected gets the composed text at once. A prompt saved with "Copy to your prompts" stays as it is.

## 1.13.0 – 2026-12-22

### Added
- TalkBack users can translate and skip cleanup: the button's actions menu offers "Dictate and translate into …" for each language on the arc and, when cleanup is Always, "Dictate without AI cleanup".

### Changed
- Text dictated into a password field is never typed elsewhere or put on the clipboard, also when you move to another field or app before it is ready. A focused password field anywhere stops the insert.
- When the text can't be typed directly, it only goes to the field where the dictation started. Other apps' fields and other fields of the same app are no longer tried; the text is copied instead.
- A custom paste action is used only when it is labelled exactly "Paste", never "Paste and send" or similar.
- Android 11 and 12: with "Only while typing in a text field", the button no longer freezes while the app in front is busy.
- The text-insertion and typing-detection code was rewritten from a written description, with new tests.
- **New Dev cleanup prompt**: the built-in Dev prompt is new, with worked examples for technical names, spoken symbols, questions, explicit shell commands and a dictation that isn't English. It no longer lists the original author's project names: put your own names under Vocabulary. Anyone with Dev selected gets the new text at once, and an old Dev or Simple text kept from before saved prompts existed moves to the current one. A prompt you saved with "Copy to your prompts" stays as it is; a translation now drops the old Dev text's "keep the language" rule from such a copy, so it translates.
- A chat-completions reply that was cut off by the token limit or blocked by a content filter is now an error ("cut off" or "Blocked by the provider's content filter") instead of being inserted as if complete. An error that OpenRouter reports inside a reply is shown too.
- A custom server address with a user name and password (`https://user:pw@host`) is refused with an explanation; an address saved that way before keeps only the address at the next start. An address that isn't a valid URL is refused with "Not a valid address" instead of being saved silently.
- Changing the custom server address to another host asks whether to remove the saved custom API key, so the key isn't sent to a new server without asking. Back keeps everything as it was.
- A transcription or cleanup provider stored by a newer version (for example after a restore) shows "Not set" and sends nothing, instead of switching to OpenAI.
- The model picker says what is missing (a provider, an OpenAI key, a server address, an https address) instead of trying to load a list it can't, and its errors read like the button's ("API key rejected", "No connection"). OpenAI models that only work with the Responses API (`-pro`, `deep-research`, `codex`) are no longer offered for cleanup.
- A reply that can't be read now says "Unexpected response from the server" instead of the parser's message.
- Requests to Anthropic and Google Gemini no longer follow a redirect, so their API key headers can't follow one to another server; a redirect is reported as an error (`HTTP 307`).
- A reply that makes reading fail in any way now ends the dictation with "Unexpected response from the server" at once, instead of leaving the button waiting.
- A Claude cleanup that is repeated without its tuning is no longer stopped early: the button waits for the first request's deadline plus the repeat's doubled one.
- An API key typed in the setup assistant shows as dots again.
- A local transcription error without a message or class name says "unknown error".
- The cloud request, API key and error message code was rewritten from a written description, with new tests.
- Transcribe while you speak: a short phrase followed by a long silence no longer makes a long recording grow in memory. A phrase shorter than 3 s that is still waiting for more speech after 5 s of silence is now transcribed on its own; a pause under 5 s behaves as before.
- Transcribe while you speak: a failure in the live parts can no longer close the app. A failed part is noticed during the recording, no further parts are decoded, and the whole recording is transcribed after the stop as before.
- Trimming silence and the live parts share one voice detector with one pause length (0.6 s; trimming used 0.5 s). A detector that fails to load is not tried again on every dictation, only after "Trim silence" is switched. A trim that fails leaves the recording untrimmed instead of ending the dictation with "Something went wrong".
- A transcription thread that can't be started (out of memory) now ends the dictation with a message instead of closing the app.
- The recording, live transcription and silence-trimming code was rewritten from a written description, with new tests.
- Model downloads continue after a dropped connection instead of starting again: Budgie retries by itself a few times, and a download that still fails, or that Android stopped, keeps what it fetched. The row shows the error with "Tap to continue.", or "Paused at N%. Tap to continue." after Budgie restarts, and a tap continues from there; the files it kept are checked again first. A damaged file no longer throws away the files already downloaded and checked. An unfinished download is kept so it can continue; Budgie deletes it once 7 days have passed since the last attempt (checked when Budgie starts or its settings open), or when you delete it from the row with the bin icon.
- Download errors say what went wrong and what to do ("No connection. Tap to continue.", "Not enough storage: 120 MB needed, 80 MB free.", "The download was damaged. Try again.", "Android's daily time for downloads is used up."), instead of the technical message.
- A download checks the free space before it starts, so it no longer starts only to fail when the phone fills up. The space other downloads still need counts too, so two large downloads can't both start and fill the phone.
- The setup assistant shows download errors and has a button to cancel a download.
- A download that Android refuses to start no longer leaves that model picked.
- A tap on a model that is downloading now picks it on the main screen too, as the setup assistant already did: it is selected when the download finishes.
- Deleting a model is instant and safe during a dictation: the model is moved out of the way first, so a dictation never loads half of it.
- Stopping a dictation while its cleanup starts now always keeps the transcript for a retry.
- Vocabulary: a heard spelling no longer replaces part of a word that goes on with a vowel sign (Hindi, Bengali, Tamil, Thai) or a decomposed accent, and spellings with the Turkish İ match in any case.
- Vocabulary: a word of up to three capital letters, such as "US", "IT" or "AM", no longer replaces every "us", "it" or "am" by itself; it is matched through the heard spellings you list (`US = u s`). Longer terms in capitals and terms like iPhone or GPT4 are fixed on their own as before.
- Vocabulary: a heard spelling right after a letter or digit outside the Basic Multilingual Plane (such as Adlam or rarer CJK ideographs) no longer replaces part of that word.
- `make install` no longer has a default phone: set `PHONE_HOST` in `.env` (see `.env.example`) or on the command line.
- The code inherited from Phone Whisper and its fork has been rewritten; Budgie's credits to both stay. The About row now reads "started from Phone Whisper and evilknivel's fork", and CI checks that no inherited line comes back.
- The model download, install and loading code was rewritten from a written description, with new tests.
- Changing the model, threads, CPU cores or language in the settings no longer loads a model that isn't loaded; it loads at the next dictation. A loaded model is reloaded only when the change affects it (a language change reloads only a Whisper model). Switching to offline with "Load the model at the first dictation" on no longer loads the model at once. Turning "Load the model at the first dictation" off loads the model at once in offline mode.
- A restore from backup skips a setting whose stored type doesn't match (a damaged backup) instead of writing it, so it can't make the app crash at every start.
- The Quick Settings tile always opens the settings at their main screen, also while a model download notification is showing.
- The text of a built-in cleanup prompt, and the model picker's list, fit their dialogs in landscape and split screen.
- Local transcription never runs more threads than the phone has cores, even if a backup or an older version stored more.
- The note under AI cleanup now describes the mode that is chosen.
- Keep running, Samsung: the step names One UI 6.1's "Never auto sleeping apps", opens Android's battery screen when Device care's screen is missing, and a note explains how to "Keep open" Budgie in the recent apps.
- The language chips on the arc always fit on the screen, also when the button sits in a corner or the screen is small; with many languages the arc grows instead of running off the edge.
- Holding the button and moving it slightly no longer opens the settings and drops the recording: only letting go on a chip counts, and nothing is picked near the button.
- The arc closes when the recording stops by itself (time limit, microphone taken away) or when the phone turns; the recording goes on after a turn.
- TalkBack reads the language names on the arc ("Spanish", not "ES").
- The arc, the Translation screen and the main screen list only the languages Budgie can translate into: your own language is left out, and without a cleanup provider only English, which a multilingual Whisper model translates.
- Vibrations now also work on Android 11 and 12 with touch vibration turned off, as they already did on 13 and newer.
- If Android refuses to show the button, Budgie tries again by itself and tells you when it keeps failing, instead of leaving no button until the service is restarted.
- TalkBack reads the button as a button, offers only the actions its current state has, and reads the name of the arc chip under your thumb.
- In right-to-left languages the button may move once to its stored edge, as the button is now always placed in screen coordinates.
- Tapping the button plays no system click sound, which a recording started by the tap could pick up, and TalkBack's long click on it vibrates once, with Budgie's own pattern.
- The button, its ring, messages and arc, and the Translation screen were rewritten from a written description, with new tests.
- A pick of English without a cleanup provider is never dropped without a word: if the recording ends before Budgie has checked for a Whisper model, a message says why it wasn't translated.
- Keep running, OPPO, OnePlus and realme: the general permissions screen no longer opens; app info opens instead, and the step says auto launch is under Battery usage there. The label names OxygenOS and realme UI.
- Keep running, vivo and OPPO: the battery step no longer shows "Done" from Android's battery setting, which doesn't reflect the maker's own toggle.
- Keep running: a step that is done still shows what to do ("Done · …"), so it can be checked again after a system update.
- Keep running: Honor phones made by Huawei open Huawei's screens. The phone maker is matched by whole words, so a name that only contains a maker's name no longer counts.
- Keep running: screens from systems older than Android 11 are no longer tried. Other phones get the Android 14 and 15 wording ("App battery usage"), and the closing note says what to do when a screen without the setting opens.
- Opening the accessibility settings or app info no longer closes the app when the system refuses to open the screen; a message says so instead.
- Keep running: a maker's screen that fails to open in an unexpected way no longer closes the app; the next screen is tried instead.
- The Keep running code was rewritten from a written description, with new tests.
- "Button & insertion": the screen's summary and the Insertion note say what the screen holds and how text gets into the field. The Vibrate text switches to its Battery Saver explanation as soon as Battery Saver turns on or off.
- TalkBack reads a switch row, and a row in the cleanup prompt list, as one item with its state.
- The accessibility disclosure is reworded: it also says that typing detection runs before you tap, and that AI cleanup and translation send the text, not the recording, to your provider.
- The Dev prompt's subtitle reads "For coding: technical names, symbols and commands".
- The retry button shows the Material "refresh" symbol.
- The settings screens and stored settings code were rewritten from a written description, with new tests. Stored settings keep their names and values, and upgrades read the older ones as before.
- **Shorter setup assistant**: six steps (welcome, microphone, offline or online, model or provider and key, accessibility service, a last page). AI cleanup and Keep running are optional pages opened from the last page, which lists what is still to do and says what happens to held dictations in the chosen cleanup mode.
- **Next steps on the main screen**: under the status card, one row per missing item (microphone, accessibility service, model, provider or key); a tap opens the right screen or scrolls to the right setting. A model download shows as a step only while it runs. The microphone, accessibility service and Keep running rows are together under "Phone settings".
- Opening the assistant's AI cleanup page no longer changes the cleanup provider. The cleanup mode and provider you pick there, and a proposed provider, are saved only when you tap Done and the page lets you go on (Always needs a working key); Back keeps the old ones.
- The "Allow restricted settings" row shows only on Android 13 and later, and only while the service isn't running.
- The Quick Settings tile, the update notice and the download notification no longer end, cover or duplicate a setup assistant that is still running on first use (two quick taps open one assistant): the tile and the download notification reopen it at the first step that isn't done yet, the notice at its accessibility step.
- Tapping the download notification opens the main screen, as the tile does, instead of stacking another one on top: other settings screens that are open close, and during setup the assistant reopens at the first step that isn't done yet.
- The assistant says when the accessibility service is on but not running, and right after you come back from the accessibility settings both screens say "Starting" instead of "Not running". Coming back to a screen that already said "Not running" no longer shows "Starting" again first, so the rows don't move under your finger.
- Dismissing the microphone prompt once no longer opens app info; that happens only after Android has blocked the request.
- Back in the assistant keeps an API key you typed but haven't saved yet, until you leave the assistant. Keys are still never saved with the screen.
- Unchecking "I agree" in the assistant withdraws your agreement to the accessibility disclosure.
- TalkBack reads the assistant's options and the model rows as radio buttons with their state, and the rows that open or do something on the main screen and in the assistant as buttons.
- A model delete that is still running when the screen rotates keeps its row locked, and the screen refreshes when it ends. A delete that fails keeps the model selected.
- The main screen's status card has a colored badge, a title and a line in the colors of its state; the assistant's Back is a text button on a tinted bar; the main screen's rows have icons; the Translation row shows no subtitle while it has nothing to say.
- The main screen and setup assistant code was rewritten from a written description, with new tests.

## 1.12.1 – 2026-12-21

### Added
- **Settings backup**: Android backup saves general settings across a reinstall and a device change. The backup includes custom cleanup prompts, vocabulary, and the other general settings. Android restores those settings automatically. API keys and downloaded models stay out of the backup. The setup assistant and the accessibility notice run again after a restore, starting from the restored choices. Restore brings back the thread count and the CPU cluster only when the device model and the core count both match the phone that made the backup, and caps the thread count to this phone's cores. On another phone, that phone keeps its own values. The backup is a key-value backup, so it also runs while the accessibility service is on.

### Changed
- Pull request CI builds install as Budgie Test, with app ID `io.github.oorgalorg.budgie.test`. That app sits beside `main` or a GitHub Release. The test launcher icon uses teal `#0E6B6B` and coral `#FF7A59`. The store icon stays navy `#0F1E34` and yellow `#FDC42C`. Install the `budgie-<version>-test-<commit>.apk` file. That file is the smaller build, and it is not debuggable. `main` keeps `io.github.oorgalorg.budgie`.
- When the `DEBUG_*` secrets exist, CI signs debug APKs and pull request test APKs with one debug key. Later CI APKs then install over earlier ones. If those secrets are absent, CI still builds with a new debug key on each run. The release key never signs those APKs.

## 1.12.0 – 2026-12-21

### Added
- **Google Gemini for cloud transcription**: pick `Google (Gemini)` as the transcription provider. Budgie uses the same Gemini API key as cleanup and translation. The default model is `gemini-transcribe-1`. Budgie sends the recording to the Gemini Interactions API. A recording whose request would pass 20 MB is uploaded with the Gemini Files API first, then deleted.

### Changed
- The ONNX Runtime that runs the local models is now 1.32.0 (was 1.28.0).
- Built with Kotlin 2.5.0, Android Gradle Plugin 9.5.3 and Gradle 9.9.4; `androidx.coordinatorlayout` is 1.4.0.

## 1.11.0 – 2026-12-20

### Added
- **Skip AI cleanup on the arc**: when cleanup is Always, hold the button and slide onto the crossed-out sparkle chip to transcribe that dictation without cleanup. TalkBack names the chip "Skip AI cleanup". The button turns red and a short note says cleanup is off. The saved mode stays Always. The next dictation uses cleanup again. Hold and Never do not show the chip. A language, **+**, and **⚙** stay on the arc. A language still translates.

### Changed
- OpenAI, OpenRouter and custom servers now get the transcript wrapped the same way as Claude and Gemini, with the note that it is text to work on, so a dictated instruction is not carried out. The Dev prompt's shell-command rule works the same on every provider.
- A model you download is selected and loaded when its download finishes, also when you have left the app. The setup assistant keeps your current model in use until the new one is installed.
- Dialogs stay open with what you typed when the screen rotates, dark mode switches or the window is resized (cleanup prompts, vocabulary, custom server address, model ID). The API key dialog closes instead, so a typed key is never stored.
- The API keys screen is kept out of screenshots and the recent apps. On Android 17 it asks for the local network permission when a local server address is already saved.
- The cleanup provider, model and prompt stay on the main screen while translation languages are picked, also with cleanup set to "Never".
- "Transcribe while you speak" is greyed out while "Trim silence" is off.
- TalkBack reads Budgie's messages aloud, and the button says whether it is inserting or what a retry will repeat.
- Changing a setting to the value it already has, or deleting a model that isn't selected, no longer reloads the model.
- A long recording without speech no longer holds all of its audio a second time for live transcription (about 65 MB after ten minutes). When a part of a live transcription fails, the remaining parts are skipped instead of being transcribed before the whole recording is.
- Settings scroll more smoothly, and deleting a model no longer blocks the screen. OpenRouter uploads on Android 12 and older use far less CPU.
- The app uses one wording throughout: "Microphone" for the permission, "provider" for OpenAI, OpenRouter, Claude, Gemini and custom servers, "server address" for a custom server, and the same status words (Allowed, On, Done, Installed, Not set) on every screen.
- The setup assistant gives the real download sizes, and English comes first in the language list. A built-in cleanup prompt is now copied with "Copy to your prompts".
- The Vocabulary editor treats heard spellings that differ only in spaces as the same one.
- The one-time "Budgie was updated" notice no longer plays a sound (new installs; an existing "App updates" channel keeps its setting).

### Fixed
- Dictated text is no longer typed into a field that an app marks as a password only for accessibility (Android 13+).
- An API key pasted with a line break, a space or an invisible character works now. When a request can't be built, the message no longer shows part of the key.
- Budgie no longer closes when Android refuses to start a model download (Android 15+ daily background limit); it says that downloads can't start right now.
- After the microphone permission was denied twice, tapping the microphone row opens the app's system settings instead of doing nothing.
- Picking "translate with Whisper" on the arc no longer freezes the button for up to two seconds.
- Whisper: a passage spoken much more quietly than the rest of a long dictation is no longer left out.
- Clean up audio: a short sentence in a long, mostly silent recording is no longer turned up too far.
- CPU cores: on phones with 16 KB memory pages the setting had no effect, because its helper library could not load. The chosen core group is now applied to all of the recognizer's threads and no longer points at another group when some cores were asleep at start.
- The singing budgie on the button is drawn 30 times a second again; the rate used to climb to the screen's refresh rate while recording.
- Starting a recording or a retry no longer waits for the app in the foreground (Android 11 and 12), so an app that hangs can't freeze the button.
- Models are also freed when the screen turns off or memory runs low while a model is still loading.
- Error messages name the real cause more often: an overloaded provider no longer reads "Server error", a Gemini rate limit no longer reads "No credit left", a 403 that isn't about the key shows the provider's own message, and a 404 from a custom server points at the address as well as the model. Error text from custom servers that answer `{"error": "..."}` or `{"detail": "..."}` is shown instead of "HTTP 4xx".
- Cleanup with a reasoning model (OpenAI o-series and GPT-5, Claude models that always think) no longer times out after 8 seconds, and a long dictation is no longer cut off by Claude's thinking.
- A custom API address that is no valid URL counts as not set instead of failing with every request. A query in the address is dropped, and a full endpoint address such as `https://host/chat/completions` still becomes `https://host/v1`. An `http://` address no longer closes the address dialog, and the setup assistant no longer skips it on the cleanup step.
- Saved cleanup prompts survive a restore that lacks the selected prompt, and a saved list that can't be read is kept aside instead of being overwritten.
- The OpenAI model picker no longer offers `gpt-4o-transcribe-diarize`, which Budgie can't use, and the picker gives up after 15 seconds instead of waiting two minutes.
- A failed model download keeps its error on the model's row until you download it again.
- Huawei and Honor: the "Battery optimization" step opens the battery optimization list it describes.
- A fresh install no longer shows "Budgie was updated. Tap to turn it back on." after its first update. Tapping that notice opens the accessibility step again even after the Quick Settings tile was used.
- Vocabulary: editing or deleting a word works for pasted lists with other line endings, and a retried translation no longer applies the vocabulary twice.
- An English-only Whisper copied in by hand is no longer offered for translation.
- A Gemini thinking level no longer survives a provider change made in the setup assistant.
- Changing the display size while holding the button no longer starts a recording.
- Settings rows that open a system screen show a message on phones that don't have that screen.
- Several rare crashes are closed: an oversized or broken server response, an error while the service shuts down, and a failed model load that left transcription pinned to one CPU cluster.
- GitHub Actions builds of a pull request show the pull request's own commit under About.
- Gemma 4 cleanup that rejects thinking level Minimal is asked again with High. Gemma 4 accepts Minimal and High only. A Gemini model that accepts Low is still asked again with Low. A retry that thinks above the model's lowest level gets more time and output room.
- In the setup assistant, a change of AI cleanup from Hold to Always keeps the typed API key. The saved-key hint also stays. A change of the cleanup provider shows that provider's saved-key hint. It does not keep a key typed for the previous provider.

## 1.10.0 – 2026-12-20

### Added
- **CPU cores** (*Advanced*, default Automatic): pin local transcription to one detected core cluster. Advanced lists Automatic and one choice per cluster that the phone reports. Little cores use less battery but transcribe slower; big cores are fastest. While a cluster is selected, CPU threads shows the capped count (the cluster's cores that Android lets Budgie use) and the choices stop there. The saved thread count stays as it is, and Automatic shows that saved count again. Only transcription is pinned; the rest of Budgie, the settings screens included, keeps every core.
- **Saved cleanup prompts** (*AI cleanup → Cleanup prompt*): keep several custom prompts, give each a name, and pick Simple, Dev, or one of yours from a list. An old custom prompt is kept as a saved prompt.
- **Read and copy a built-in cleanup prompt** (*AI cleanup → Cleanup prompt*): View on Simple or Dev opens the full text. Copy to custom in that view puts the text in a custom prompt so you can edit it. Save then uses the custom prompt.
- **Vocabulary list** (*Transcription → Vocabulary*): add a word with its correct spelling and one or more heard spellings, without typing the old `Term = heard1, heard2` line. The list can be filtered. **Edit as text** still opens the whole list for paste. Editing one word keeps comment lines and any entries past the 500-word runtime cap.
- **Gemini 3.1 Flash Lite and Gemma 4**: the Gemini model list includes `gemini-3.1-flash-lite`, `gemma-4-26b-a4b-it` (Gemma 4 26B A4B) and `gemma-4-31b-it` (Gemma 4 31B). These are the Gemma chat models that the Gemini API hosts.
- **Gemini thinking** (*AI cleanup*): pick the thinking level of the Gemini or Gemma cleanup and translation model. The default is the lowest level that model accepts. The list shows only those levels. Medium and High get more time and room to answer. A picked level resets to the default when you change the model or the provider.

### Changed
- The default Gemini model for cleanup and translation is `gemini-3.1-flash-lite`. A saved model stays as it is. The picker still offers `gemini-3.5-flash-lite` and `gemini-3.8-flash`.
- A fresh install stores the CPU thread count as half the cores, at least 1 and at most 4. An existing install that never stored a thread count keeps the older default of 4, or fewer on phones with fewer cores.
- Advanced defaults change for a setting that was never stored: the model loads at the first dictation, and local models transcribe while you speak. Free the model when the screen turns off stays off. A stored choice stays as it is.
- The idle timer always counts sleep time. Budgie frees the model when the phone next wakes, and it does not wake the phone for this. The setting for how idle time is counted is gone. A stored choice for that setting is ignored.
- While you speak, Budgie converts the new audio in place and reuses the live silence-detector buffer. The button animation uses the latest microphone level and posts at most one update at a time.
- While you speak, the live silence detector runs on its own thread. The recorder does not wait for that work.
- When Budgie inserts text, it reuses the field it already found in that insert. It does not walk the windows again.
- Silence trim no longer holds the trimmer lock during the detector pass. Idle release waits until that pass finishes, then frees the trimmer.
- If the live silence detector does not start in time, Budgie transcribes the full recording instead of waiting without a limit.
- GitHub Actions builds for main and for pull requests download as APK files named with the version, debug or release, and the commit. About on those builds shows the same commit.
- The code now lives in Budgie's own package, `io.github.oorgalorg.budgie`, instead of evilknivel's `com.evilknivel.phonewhisper`. The app ID and your settings stay the same, but Android identifies the accessibility service by its class name. **After updating, turn Budgie on again** in the accessibility settings (the main screen offers this). If notifications are allowed, Budgie also posts "Budgie was updated. Tap to turn it back on." once, after this update only. That tap opens the accessibility explanation. If you added the Quick Settings tile, you may need to add it again.

### Fixed
- Whisper Base dropped the later sentences of a recording that repeated the same speech, including clips under 30 seconds. Longer Whisper audio is now cut at pauses into short pieces, and the texts are joined. The last piece is at least a second long, and a piece with no sound in it is skipped, so Whisper doesn't make up a phrase for silence.
- A new dictation no longer shares the live silence detector with a recording that is still shutting down. If the detector is still in use, Budgie opens a second one and releases it afterwards.
- Gemini 3.8 Flash cleanup no longer sends thinking level Minimal. That model rejects Minimal. Budgie now sends Low, the lowest level the model accepts. A newer model that rejects Minimal is asked again with Low.

## 1.9.0 – 2026-12-19

### Added
- **Clean up audio** (Advanced, on by default): a high-pass filter at 80 Hz removes rumble, handling thumps and wind pops while you record, and before transcribing the speech is brought to an even level (turned up at most 20 dB, peaks kept below clipping). Helps most on phones that record quietly. Turn it off to send the audio as recorded.
- **Cleanup and translation provider**: the main screen and the Translation screen both pick the same service and model, including Google Gemini, even when AI cleanup is Never. A change on one screen changes the other.

### Fixed
- Translating with Claude returns the translation instead of the cleaned-up text in the language you spoke. The translation request now starts with the translation and leaves out the cleanup prompt's rule against translating, which Claude Haiku followed over the instruction to translate.

## 1.8.2 – 2026-12-19

### Changed
- The Vibrate setting says that power saving mode mutes the button's vibrations, and while power saving is on it says so: Android lets only alarms, calls and a few system vibrations through then.

### Fixed
- The button vibrates on phones whose system touch vibration is turned off (for example Samsung's *Touch interactions*). On Android 13 and later, Budgie's vibrations count as accessibility feedback, which that setting doesn't silence.

## 1.8.1 – 2026-12-19

### Fixed
- An empty field in a reply from Claude can no longer insert the word "null" into your text.

## 1.8.0 – 2026-12-19

### Added
- **Google Gemini for AI cleanup**: select `Google (Gemini)` for cleanup and translation with your own API key from Google AI Studio (`aistudio.google.com`). Budgie calls the native Gemini API with `gemini-3.5-flash-lite` as default and `gemini-3.8-flash` as preset.

## 1.7.0 – 2026-12-19

### Added
- Downloads can be cancelled: the download button turns into ✕ while a model downloads, and the notification has a Cancel button. A cancelled download leaves nothing behind.
- TalkBack reads what the button does in each state, and offers its tap and hold as actions; holding it from TalkBack starts a dictation with AI cleanup.
- Budgie's entry in the accessibility settings has a settings link that opens the app.

### Changed
- If you switch to another text field (another chat, say) while Budgie transcribes, the text is copied to the clipboard instead of typed into the wrong field. Budgie never types into a password field, and doesn't put text meant for one on the clipboard either.
- The translation arc picks a language only when your thumb is on or near its chip; between or past the chips, nothing is picked.
- The glowing screen edge uses four thin windows along the edges instead of one over the whole screen.
- The ✕ next to an orange button is easier to hit.
- The singing budgie redraws at 30 frames a second, which spares the battery on fast screens.
- A plain http:// address for a custom server is refused when you save it: Android blocks unencrypted connections, which used to show up only as a vague error at the first dictation. Use https.
- Errors from AI cleanup and translation get the same clear messages as transcription errors (for example "API key rejected").
- The instruction that tells the cleanup model where the transcript is now comes before your prompt, so a translation request is the last thing the model reads.
- The accessibility explanation and the privacy policy now say that Budgie reads the text of the field it types into, in memory only, to place the text and check it arrived.

### Fixed
- In "always" mode the button no longer shows on the lock screen for a moment after the screen turns on.
- Turning the phone upside down (180°) or changing the display size puts the button back in the right place.
- A model you picked in the setup assistant before its download finished is loaded as soon as it is installed.
- A download that was stopped (the phone restarted, Android closed Budgie) no longer leaves hundreds of MB behind; they are cleaned up the next time Budgie opens.
- Very long downloads keep the phone awake past the first hour, and Android's daily limit for background downloads ends them cleanly.
- Rotating the phone during the first start no longer opens a second setup assistant or asks for the microphone twice, and the first start no longer asks for the microphone before the assistant does.
- About no longer closes Budgie on a phone without a browser.
- A tap on the button that started while it changed state (a recording ending by itself, say) is ignored instead of acting on the new state.

### Android 17
- Budgie now targets Android 17. When you save a custom server address on your home network (a private or Tailscale address, or a name like `pc.local`), Android 17 asks whether Budgie may use the local network; without it the server can't be reached, and the error says where to allow it.

## 1.6.0 – 2026-12-19

### Added
- A recording limit under Advanced (default 10 minutes, or off): 30 seconds before it the phone buzzes and says so, then the recording stops and is transcribed. A forgotten recording no longer runs on, and OpenAI, which refuses more than about 13 minutes of audio, gets a clear message ("Recording too long for this provider") instead of an error.

### Changed
- Text goes into the app on a background thread, so an app that is slow to answer can no longer freeze the button. Holding the button while the text is being inserted no longer offers it for a retry, which could insert it twice.
- Cloud uploads are written straight from the recording instead of being copied into memory first, which saves several copies of the audio for long recordings, and live transcription no longer keeps audio it has already transcribed.
- The "wake the phone briefly" idle timer now really frees the model during deep sleep; before, Android could put it off for hours.
- New releases on GitHub show the changes from this file.

### Fixed
- An unexpected error while transcribing ends in a retry instead of closing Budgie, and running out of memory with a large model says so.
- The first moments of a recording are no longer at risk when live transcription is on: recording starts at once while the silence detector loads, and the recorder keeps a second of audio in reserve.
- If the microphone is taken away mid-recording (a call, another app), Budgie transcribes what it has instead of waiting.
- With "Free the model when the screen turns off", a screen that turns off while a dictation is still transcribing now frees the model once it is done.
- Parts of a live transcription that were cancelled are skipped instead of transcribed for nothing.
- Switching "Trim silence" off and on tries the silence detector again after it failed to load.

## 1.5.0 – 2026-12-19

### Changed
- Budgie refuses a model folder it doesn't recognise, instead of guessing its type and loading it wrongly. Models from the app's own list are unaffected; a folder copied over by hand must be one of the supported kinds (Parakeet, NeMo CTC, Whisper, Moonshine). SenseVoice, Paraformer, zipformer and Moonshine v2 models aren't supported.
- Changing **Your language** no longer reloads Parakeet or Moonshine, which don't use it; only a loaded Whisper is reloaded.
- English via offline Whisper translation inserts the text as soon as it is ready; the model you selected loads again afterwards instead of first.

### Fixed
- Live transcription in Chinese or Japanese no longer puts spaces between parts, and a word that continues a sentence across a pause loses the capital the model gave it, when the same dictation also has that word in lower case.
- Parts of a live transcription can no longer share audio, which could repeat a word where they join.
- After an update, Budgie uses the silence detector that comes with it instead of the copy saved by an older version. A failed copy no longer stops the dictation; the recording is used untrimmed.
- A model that fails to load is tried once per dictation instead of twice, so the error comes sooner.

## 1.4.8 – 2026-12-19

### Added
- Holding the button while it transcribes stops waiting: the recording, or its transcript once AI cleanup or translation has it, is kept for a retry (tap) or to discard (✕). A tap still does nothing there, so a double tap on stop can't cancel.

### Fixed
- A dictation could stay on "transcribing" for good when the connection dropped while a cloud answer was arriving: the button ignored taps and kept the screen on until Budgie restarted. Such errors now offer a retry like any other, and if a server doesn't answer in time, Budgie stops waiting by itself.
- Offline Whisper models kept only the first 30 seconds of a recording and silently dropped the rest. Longer recordings are now transcribed in pieces cut at pauses.
- AI cleanup could insert the word "null" when the model returned no text, for example when it declined. Budgie now inserts your raw text with a note saying why, as for any failed cleanup.
- Error messages could read "null" when a server sent an error without a message.
- A failed offline translation can no longer leave Whisper translating the dictations after it.

## 1.4.7 – 2026-12-18

### Added
- Three memory options under Advanced, all off by default so dictation stays as fast as before: count idle time while the phone sleeps (so the model is freed on time overnight), free the model when the screen turns off, and load the model only at the first dictation instead of when the phone starts. *Thanks to JagerSprinkles.*

### Changed
- The app is about half the size: release builds leave out the library code Budgie never uses. *Thanks to JagerSprinkles.*
- Budgie does less in the background between dictations. With the button set to show always, it no longer follows every window change on the phone; the windows around the button (hold ring, ✕, language arc, edge glow, messages) only exist while they show; the silence detector is freed together with the model; and Android's low-memory warnings free an idle model. *Thanks to JagerSprinkles.*
- Fewer redraws and allocations while recording and animating, and the budgie rests between its moves instead of redrawing the same frame. *Thanks to JagerSprinkles.*

## 1.4.6 – 2026-12-18

### Changed
- The budgie on the button moves more. It follows how loud your voice sounds rather than the raw microphone signal, so it lifts its head and sings clearly at a normal speaking voice, not only when you speak up. While transcribing it now leans into its nod, and it flaps its wing further during AI cleanup.

### Fixed
- The microphone could be freed while it was still being read, which can crash the service, and cancelling a recording in its first moment could leave the silence detector in memory. *Thanks to JagerSprinkles.*
- After a recording was aborted while the local model was loading, the model stayed in memory instead of being freed after the idle time. *Thanks to JagerSprinkles.*
- The button no longer moves a few pixels when your thumb wobbles on a tap, dragging it away and back no longer counts as a tap, an interrupted drag puts it back where it was, and the hold ring no longer flickers when you press again quickly. *Thanks to JagerSprinkles.*

## 1.4.5 – 2026-12-18

### Fixed
- The setup assistant no longer gets lost when it comes back on a step that doesn't fit your choice of offline or online (it showed step 0, and Back closed it); it opens the matching step instead. *Thanks to JagerSprinkles.*
- A dictation that is cancelled, discarded or cut short by Android stopping the service can no longer change the button or insert text afterwards. *Thanks to JagerSprinkles.*
- Model downloads show as started the moment you tap them, so a quick second tap can't start one twice, and two downloads at once share one notification instead of overwriting each other. *Thanks to JagerSprinkles.*

## 1.4.4 – 2026-12-18

### Changed
- **The budgie comes alive**: while you speak it lifts its head and sings, with song lines from its beak that follow your voice (since 1.4.2 the button's shadow had hidden the level bars, so there was no sign the microphone was live). It bobs its head while it transcribes and flaps its wing a little during AI cleanup or translation, in place of the wavy ring. With animations turned off in Android's settings it holds still, though singing still follows your voice.

### Fixed
- In the setup assistant, picking an option (such as the service for AI cleanup) no longer scrolls the page back to the top.

## 1.4.3 – 2026-12-18

### Fixed
- Text fields with an example (the server address, a model ID, the vocabulary) showed the example over their label; the example now appears once you tap the field.
- When the keyboard opens, the settings and the setup assistant scroll the field you're typing in above it.
- The setup assistant showed the selected choice unselected for a moment when a page opened.
- API key fields use the normal font instead of a typewriter font.

### Changed
- The setup assistant's cloud step says why Claude isn't listed there (it can't turn speech into text) and that you can pick it for AI cleanup in the next step.

## 1.4.2 – 2026-12-18

### Changed
- **Budgie's own icon**: a budgie on a perch replaces the microphone on the app icon, the floating button and the Quick Settings tile. On Android 13+ the app icon follows your wallpaper colors when themed icons are on.
- **New look (Material 3 Expressive)**: the settings and the setup assistant take your wallpaper colors (Budgie's navy and yellow on phones without them), with a large title that shrinks as you scroll, rows grouped in rounded cards with icons, a status card at the top, Material dialogs and text fields, and a progress bar and a Back / Next bar in the setup assistant.
- The floating button takes your wallpaper colors too, with a wavy spinner while it transcribes; messages, the language badge, the ✕ and the language arc follow the same colors. Recording stays red, AI cleanup purple and errors orange.

### Removed
- Budgie as the voice input behind Gboard's mic button, tried in the pre-release 1.5.0-beta.1. Android only lets you choose the speech-recognition app on a settings screen that Samsung (and stock Android while Google's assistant is the default) doesn't show, so it couldn't be turned on. The code is kept on the `voice-input-service` branch.

## 1.4.1 – 2026-12-17

### Changed
- *Simple cleanup* (the default prompt) applies corrections you make while speaking ("at five, no wait, six" → "at six") and formats three or more spoken items as a numbered list when the order matters, otherwise a bulleted one; a list inside a sentence or question stays comma-separated. It drops a phrase you break off and restart ("I need, I know we need" → "I know we need") and fixes the recognizer's punctuation, such as a question that ended with a period. A stored copy of the previous default is updated to the new one; your own prompts are kept.

## 1.4.0 (Budgie) – 2026-12-17

### Added
- **Claude as AI cleanup provider** (Anthropic API, default Claude Haiku 5.5, preset Claude Sonnet 5.5). Add the key under *More settings → API keys*. Anthropic is offered for cleanup and translation, not transcription.
- **Vocabulary** (*Transcription → Vocabulary*): one word or name per line, optionally `Term = heard1, heard2`. Heard spellings are replaced with yours, as whole words and in one pass, before and after AI cleanup, and AI cleanup is told the spellings. Terms whose capitals carry meaning (iPhone, GPT4) are fixed on their own too.
- Android 13+: dictated text is **typed into the field like a keyboard** (input connection of the accessibility service): at the cursor, keeping formatting and undo, without the clipboard.

### Changed
- New name and app ID (`io.github.oorgalorg.budgie`); it installs next to Phone Whisper.
- The button shows **while a text field takes input**, also after you close the keyboard, instead of only while a keyboard window is open. Android 13+ reports this directly, so there is no more polling. It never shows over password fields or on the lock screen. *Button & insertion → Show the button* now reads "Only while typing in a text field".
- Insertion order: typing like a keyboard, then writing the text at a known cursor position (read back to confirm), then pasting from the clipboard. The *Keep my clipboard* switch is gone. Text never goes into a password field, never into an unfocused field (no more search through the whole window), and never blindly appended to the field's text.
- If you switch apps while a dictation is transcribed, the text is copied to the clipboard instead of going into the other app. A retry goes to the app you are in when you tap it.
- A failed AI cleanup inserts the raw text with a note instead of waiting for a retry. Cleanups have a deadline (8 s plus 1 s per 100 characters; custom servers keep the general timeouts). A failed translation still waits for a retry.
- *Transcribe while you speak* is off by default.
- Only https connections: custom server addresses with http are refused.
- Settings, keys and the vocabulary are excluded from Android's cloud backup and device transfer.

### Fixed
- Releasing the model after idle time could race a recording that had just started, which then failed with "Could not load the local model".
- Parakeet 110M's archive download is now checked against a pinned SHA-256 like every other model file.

## 1.3.0 – 2026-10-28

### Added
- Transcribe while you speak (local models): Silero VAD watches the recording, and after a pause following at least 3 s of speech that part is transcribed in the background while you keep talking. After you stop, only the last part is left, so the wait no longer grows with the length of the dictation. On by default (*Advanced → Transcribe while you speak*, needs *Trim silence*). Ported from evilknivel's InstantSTT for Windows.
- *Keep running* (main screen and a new step of the setup assistant): opens the settings the phone's maker needs so the accessibility service survives battery saving and "clear all" in the recent apps, for Xiaomi/Redmi/POCO, Samsung, Huawei, Honor, OPPO/realme/OnePlus, vivo/iQOO, ASUS, Meizu, Tecno/Infinix, and battery optimization elsewhere. Shows ✓ where the setting can be read (battery optimization, Xiaomi Autostart).

### Changed
- Setup assistant, accessibility step: the steps are numbered and in the order Android needs them: first allow restricted settings in App info (for APKs installed from a file), then turn on the service.

### Fixed
- After "clear all" in the recent apps (e.g. HyperOS's OneKeyClean), the accessibility settings showed Phone Whisper as not working until it was turned off and on: the system killed it and, without Autostart, Android didn't restart it. *Keep running* now walks through the settings that prevent this, and "on, but not running" points there.

## 1.2.1 – 2026-10-25

### Changed
- If the AI cleanup or a translation fails (no network, wrong key, provider error), the raw or untranslated text is no longer inserted. The button turns orange with the error message; a tap retries just the cleanup or translation with the kept transcript (for example after fixing the key), the ✕ discards it. A translation without a configured cleanup provider is handled the same way.

## 1.2.0 – 2026-10-25

### Added
- The screen no longer times out while you dictate or the text is being transcribed (*Button & insertion → Keep the screen on while dictating*, on by default).
- The button remembers its position separately for portrait and landscape, and keeps it after a restart. Turning the phone brings it back to where you put it in that orientation; landscape starts from the portrait spot until you move it there.

## 1.1.1 – 2026-10-25

### Fixed
- In landscape the button could sit on top of the navigation buttons (back, home, recents) at the side of the screen. The button, its messages and the language arc now stay inside the area without the status bar, navigation bar and display cutouts, in every orientation.

## 1.1.0 – 2026-10-25

### Translation
- Hold the button, then slide your thumb onto a target language on the arc that opens around it, and let go: the dictation is transcribed with your selected model and translated by the AI cleanup model. The button shows the language code while you speak.
- Up to 6 target languages under AI cleanup → Translation; your own language is left off the arc.
- Without a cleanup provider, an installed multilingual Whisper (Base or Small) translates into English offline, for that dictation only.
- The *Language* setting is now *Your language* and is also used as the source language when translating.

### Settings shortcuts
- **+** on the arc opens the translation languages, **⚙** the settings.
- New Quick Settings tile that opens the settings.

### Button
- The hold ring also shows when cleanup is set to *never* (red).

### App ID
- The app ID (package name) is now `com.evilknivel.phonewhisper` instead of the original app's `com.kafkasl.phonewhisper`.

### Upgrading from 1.0.0 or a beta
Because of the new app ID, Android installs 1.1.0 as a separate app. Uninstall the old Phone Whisper first, or at least switch off its accessibility service, otherwise two buttons appear. Settings and models don't carry over.

## 1.0.0 – 2026-10-25

First stable release of this fork. Compared with the original 0.3.0:

### Transcription
- Cloud providers: OpenAI, OpenRouter (any speech-to-text model) and custom OpenAI-compatible servers (Groq, self-hosted Whisper), each with a model picker that loads the provider's live model list. OpenAI defaults to `gpt-4o-mini-transcribe`.
- Local models: Parakeet 110M, Parakeet 0.6B, Parakeet Ultra (new), multilingual Whisper Base and Whisper Small (new), Moonshine Tiny. sherpa-onnx 1.13.8.
- Language setting (detect automatically or fixed) for Whisper and the cloud. Whisper no longer translates other languages into English.
- Silence trimming with Silero VAD; recordings without speech are not transcribed.
- Local mode never sends audio to the cloud, also not while the model loads.
- Optional release of the model after idle minutes; it loads again while you speak.
- Configurable CPU threads and microphone source.

### AI cleanup
- Modes: only when holding the button (default), always, never.
- Separate provider and model for cleanup; prompts keep the language and never translate; *Simple cleanup* is the default preset.
- Models that reject `temperature` are retried without it.

### The button
- Shown only while a keyboard is open (default) or always; keeps its edge and height across rotation.
- Tap to dictate (red), hold to dictate with AI cleanup (purple).
- Hold ring larger than the button, growing in the color of the mode; distinct vibrations for start, cleanup and discard; optional glowing screen edge while recording; messages above the thumb.
- Level bars while recording. Retry state (orange) with readable error messages and a ✕ to discard.
- Recording is cancelled when the screen turns off.

### Inserting text
- Only into the focused field, never into another field on the screen.
- Optional "Keep my clipboard": write directly into the field; the clipboard is only a fallback.
- Copied transcripts are marked sensitive; field contents are never logged.

### Models and downloads
- Downloads run in a foreground service with a progress notification, also with the screen off, as SHA-256-checked files from Hugging Face where available.
- Atomic installs, deletable models, unused files pruned (Whisper Base 433 → 161 MB). Whisper Base actually loads now.

### Setup and settings
- First-run setup assistant: microphone, offline or online, model or provider and key, cleanup, accessibility service with the disclosure and consent Google Play requires.
- Status line names what is missing and detects a service that is switched on but not running.
- Settings split into a main screen and API keys, Button & insertion, Advanced; an About row shows the version.
- API keys are entered in a masked, screenshot-protected field that never shows the saved key.

### Project
- Toolchain: AGP 9, Gradle 9, Kotlin 2.4, compileSdk 37, targetSdk 36.
- CI on every push; release workflow with signing via secrets; JNI integration test for every catalog model.
- Documentation in English and German; credits for the original author and the authors of the pull requests whose ideas were used; contribution guide with a call for translators.

### Upgrading from a beta
The 0.4–0.6 betas were signed with a development key, 1.0.0 with the release key. Uninstall the beta once before installing 1.0.0.
