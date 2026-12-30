# Google Play Data safety answers (draft)

This file holds the draft answers for the Data safety form in Play Console. Each answer names the code that supports it. The answers must agree with [PRIVACY.md](../PRIVACY.md).

Status: draft, checked against `main` at version 2.3.0 on December 27, 2026. A lawyer has not reviewed it. The open questions are in [Open questions](#open-questions).

Play rules used: [Provide information for Google Play's Data safety section](https://support.google.com/googleplay/android-developer/answer/10787469). The main definitions:

- **Collect** means that the app sends data off the phone. This includes data that goes directly to a third party.
- **Share** means a transfer to a third party. A transfer that the user starts, and expects, is not sharing. A transfer to a service provider of the developer is not sharing.
- Data that the app uses only on the phone is not collected.
- **Optional** means that every user can use the app without that collection.

## Facts that the answers use

| Fact | Code |
| --- | --- |
| Budgie has no server, no account, no ads, no analytics SDK and no crash reporter. | `app/build.gradle.kts` dependencies; `AndroidManifest.xml` has no ad, analytics or account permission. |
| Public hosts, built-in providers, model downloads and the update check use HTTPS. A custom server on this phone or the local network may use HTTP. | `network_security_config.xml` permits cleartext app-wide. `Http.kt` refuses `http://` unless the request is the custom server and the resolved address is loopback or LAN. `CloudProvider.kt`: `customAddressError` refuses public `http://`; a public `http://` address counts as not set up. |
| Local mode sends nothing. | `DictationOwner.kt`: local transcription has no cloud fallback. `LocalTranscriber.kt` runs on the phone. |
| Cloud transcription sends the audio, the model name and the language to the selected provider. | `TranscriberClient.kt` (`transcribe`, `openAiBody`, `openRouterBody`), `GeminiTranscribe.kt`. |
| Cleanup and translation send the transcript, the prompt and the vocabulary hint to the selected provider. | `PostProcessor.kt` (`process`, `wrapTranscript`), `Translation.kt` (`prompt`), `Vocabulary.kt` (`promptHint`). |
| Cleanup does not send the app name. | `PostProcessor.kt` and `CleanupPrompts.kt` read no package name. |
| Each API key goes only to its own provider. Anthropic and Gemini requests follow no redirect. | `CloudProvider.kt` (`cloudTarget`, `AuthStyle`), `Http.kt` (`forKeyOf`). |
| Audio and text stay in memory. Nothing writes them to storage. | `LiveCapture.kt`, `Dictation.kt` (`RetryPayload`). No file writer handles audio or text. |
| Logs hold no dictated text, field text or key. | `TextInserter.kt` logs the field shape only. `CloudProvider.kt` (`requestBuildError`) keeps the key out of error text. |
| The model downloads send no user data. | `ModelCatalog.kt` (Hugging Face and GitHub URLs), `ModelFetch.kt` (`OkHttpFetcher`: only `Range` and `Accept-Encoding` headers). |
| The update check sends no user data. | `UpdateCheck.kt` (`RELEASES_API`, `fetch`: headers `Accept` and `User-Agent: Budgie`). Issue #149 turns it off in the `play` flavor. |
| Installed app names are read on the phone only. | `AppFilter.kt` (`queryIntentActivities`), `AppsActivity.kt`. |
| App names for App by app and the hot bar memory are stored on the phone and in Android backup. | `Prefs.kt` (`app_list`, `hot_bar_apps`), `HotBar.kt`, `SettingsBackup.kt`. |
| API keys, setup flags and the sync folder never go into Android backup. | `Prefs.kt` (`BackupRule.NEVER`), `SettingsBackup.kt` (`NOT_BACKED_UP`). |
| The prompts and vocabulary file goes only to a folder that the user selects. | `SharedFolder.kt`, `PromptVocabularySync.kt`, `PromptVocabularyFile.kt`. |
| The clipboard gets text only when Budgie cannot insert it. Each copy is marked sensitive. | `TextInserter.kt` (`EXTRA_IS_SENSITIVE`), `InsertDecision.kt`, `VoiceInputMethodService.kt`. |

## Data collection and security

| Play question | Answer | Reason |
| --- | --- | --- |
| Does your app collect or share any of the required user data types? | Yes | Cloud mode sends audio and text off the phone. See [Data types](#data-types). |
| Is all of the user data collected by your app encrypted in transit? | Yes (review) | Hosted providers stay HTTPS. LAN HTTP to a custom server can send text and a key off the phone with no TLS. Review this answer before you submit the form. This draft does not change the Yes. See [Open questions](#open-questions), item 8. |
| Do you provide a way for users to request that their data is deleted? | No (recommended) | The developer holds no data. Data sent to a provider is in the user's own account at that provider. See [Open questions](#open-questions), item 6. |
| Independent security review (MASA) | No | Not done. |
| Committed to follow the Play Families policy | Not applicable | Budgie is not made for children. |

## Data types

### Declared

| Play data type | Collected | Shared | Ephemeral | Required or optional | Purpose | Why |
| --- | --- | --- | --- | --- | --- | --- |
| Audio files: Voice or sound recordings | Yes | No | No | Optional | App functionality | Cloud transcription sends the recording to the provider that the user selects. Local mode sends nothing, so every user can avoid it. Not shared: the user selects the provider and starts each dictation. Not ephemeral: the provider can keep the data under its own terms (Gemini Files: up to 48 hours). |
| App activity: Other user-generated content | Yes | No | No | Optional | App functionality | Cleanup and translation send the transcript, the selected prompt, the extra instructions and the vocabulary words. Cleanup "Never" and no translation send nothing. Same reasons as the audio row. |

Use these values in the form for both rows:

1. Is this data collected, shared, or both? **Collected.**
2. Is this data processed ephemerally? **No.**
3. Is this data required for your app, or can users choose whether it's collected? **Users can choose whether this data is collected.**
4. Why is this user data collected? **App functionality.** No other purpose.

### Not declared

| Play category | Answer | Why |
| --- | --- | --- |
| Location (approximate, precise) | Not collected | No location permission. Budgie does not use the IP address for a location. |
| Personal info (name, email, user IDs, address, phone, other) | Not collected | No account. Budgie asks for none of this. A dictation can contain any words, but Budgie does not collect personal info on purpose. API keys: see [Open questions](#open-questions), item 5. |
| Financial info | Not collected | None. |
| Health and fitness | Not collected | None. |
| Messages (emails, SMS, other) | Not collected | Budgie inserts text into a field. It does not read messages. |
| Photos and videos | Not collected | None. |
| Audio files: Music files, Other audio files | Not collected | Only voice recordings, declared above. |
| Files and docs | Not collected | The prompts and vocabulary file goes to a folder that the user selects on the phone. Budgie does not upload it. This matches the Play answer for a user's own cloud storage. |
| Calendar | Not collected | None. |
| Contacts | Not collected | None. |
| App activity: App interactions | Not collected | No analytics. |
| App activity: In-app search history | Not collected | No search. |
| App activity: Installed apps | Not collected | Budgie reads app names on the phone only. App names go off the phone only in Android backup. See [Open questions](#open-questions), item 4. |
| App activity: Other actions | Not collected | None. |
| Web browsing | Not collected | No browser. The accessibility service does not read web content for storage or transfer. |
| App info and performance (crash logs, diagnostics, other) | Not collected | No crash reporter. Logs stay in the Android system log on the phone. |
| Device or other IDs | Not collected | No ID is read. The phone model in Android backup is not an ID of one phone. |

### Other off-phone requests

These requests send no user data. They need no entry in the form:

- Model downloads from Hugging Face and GitHub: IP address and normal request data only.
- Update check to the GitHub API: IP address and normal request data only. Not in the `play` build after issue #149.
- Model list request: the API key goes to OpenAI or the custom server that issued it. No audio, no text.

## Open questions

A lawyer, or JagerSprinkles, must decide these items before the form goes in.

1. **Bring your own key.** The user enters a key and selects the provider. Budgie sends data directly to that provider, under the user's own contract. Is this "collection" by Budgie? This draft says yes, as the safe answer. The other reading uses the Play answer for a user's own cloud storage: not collected.
2. **Sharing.** This draft says "not shared", because the user selects the provider and starts each dictation. Play allows this for a transfer that the user starts and expects. After PR #155, the accessibility disclosure no longer says where data goes. Only these places say it:
   - The setup page "Offline or online": the recording goes to the provider, and cleanup and translation send the text.
   - The **Use cloud transcription** row under **Speech to text**: the recording goes to the service. It says nothing about the text that cleanup sends.

   A user who taps "Skip setup" never sees the setup page. Check if a line about cleanup is necessary on the **Cleanup** screen.
3. **Gemini free tier.** On the free tier, Google can use the data to improve its products, and people can review it. Does this change the sharing answer? PRIVACY.md warns about it. Budgie cannot know if a key is a free-tier key.
4. **Android backup.** The backup holds app names (App by app, hot bar memory), the vocabulary and the prompts. Android sends it to the user's Google account. Budgie cannot read the backup copy. This draft does not declare it. The safe choice: declare "Installed apps" and "Other user-generated content" as collected for backup, optional, App functionality.
5. **API keys.** The key goes only to its own provider, to authenticate the user there. This draft does not declare it. The safe choice: "Personal info: Other info", collected, optional, App functionality.
6. **Deletion request.** This draft answers No, because the developer holds no data. A Yes needs a mechanism, for example a contact email. The policy tells users how to delete data on the phone and at each provider.
7. **GitHub issues as contact.** Play requires a privacy contact. A public issue list can expose private data. Decision (JagerSprinkles, December 27, 2026): keep GitHub issues for now, and add a contact email later.
8. **Encrypted in transit.** LAN HTTP to a custom server can send the transcript and an API key off the phone with no TLS. Loopback HTTP stays on the phone. Review the “encrypted in transit” answer. This draft keeps Yes and does not state that the answer must change.

## Enter by hand in Play Console

Only the Play Console owner can do these steps. Path: **App content** > **Data safety**.

Before the first Play upload, make sure the `play` build has no GitHub update check (issue #149). PRIVACY.md says that only the GitHub and F-Droid builds do the check.

1. Overview: read the page, then select **Next**.
2. Data collection and security: enter the answers from [Data collection and security](#data-collection-and-security).
3. Data types: select **Voice or sound recordings** and **Other user-generated content**. Add more types if a decision in [Open questions](#open-questions) says so.
4. Data usage and handling: enter the four values under [Declared](#declared) for each type.
5. Preview: compare the summary with PRIVACY.md, then select **Submit**.

Also enter the privacy policy URL under **App content** > **Privacy policy**: `https://aiviary.github.io/Budgie/PRIVACY.html`. The workflow `.github/workflows/pages.yml` publishes PRIVACY.md there after each change on `main`. Open the URL before you enter it.

The accessibility declaration and the `dataSync` foreground service declaration are separate App content forms. Issue #152 covers them.

## Keep this file current

Change this file and PRIVACY.md in the same pull request when a change does one of these things:

- Adds a network request, a provider or a third-party library.
- Changes what a request sends.
- Changes what Android backup holds (`BackupRule` in `Prefs.kt`).
- Writes audio or text to storage.
