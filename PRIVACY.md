# Privacy Policy for Budgie

Last updated: January 2, 2027.

This privacy policy applies to the Budgie Android app, app ID `io.github.oorgalorg.budgie`. It applies to every copy of the app: Google Play, GitHub releases and F-Droid.

It does not apply to Budgie Lab, a separate developer build with its own app ID that saves recordings and text on the phone. The project does not publish Budgie Lab. See [docs/lab.md](docs/lab.md).

## Who publishes Budgie

The AIviary project on GitHub publishes Budgie. The source code is public at [github.com/AIviary/Budgie](https://github.com/AIviary/Budgie). For privacy questions, see [Contact](#contact).

## Summary

- Budgie is a dictation app. It records your speech, changes it to text, and puts the text into the text field that you use.
- Budgie has no server. The developer receives no recordings, no text, no settings and no API keys.
- Budgie has no user account, no ads, no analytics and no crash reports.
- In local mode, your audio and your text stay on your phone.
- In cloud mode, Budgie sends your audio or your text directly to the provider that you select. Budgie uses the API key that you enter.
- Budgie sells no data. Budgie uses data only to do the dictation that you start.

## Data that Budgie uses

### Microphone

Budgie records audio only after you start a dictation. You start it with the Floating button or with Keyboard voice typing. Budgie keeps the recording in memory only. Budgie never writes a recording to storage.

Before transcription, Budgie removes silence on the phone (Silero VAD, included in the app). It can also filter and level the audio on the phone.

### Local mode

In local mode, a speech model on the phone changes the audio to text. The audio and the text do not leave the phone. When the local model is missing, is not ready yet, or does not load, Budgie shows a message. It does not send the audio to a cloud provider.

Without a cleanup provider, translation into English also runs on the phone, with a Whisper model.

### Cloud transcription

In cloud mode, Budgie sends the recording directly from the phone to the transcription service that you select:

- OpenAI.
- OpenRouter. OpenRouter sends the request to the company of the model that you select. That company processes the data under its own terms.
- Google Gemini API.
- A custom server that is compatible with the OpenAI API. You enter its address.

Budgie sends the recording, the model name and, if you set one that the service is known to accept, the language. With silence trimming on (the default), Budgie sends only the parts of the recording with speech. When Budgie finds no speech, it sends nothing.

For a long recording, Gemini transcription uploads the audio with the Gemini Files API. Google keeps an uploaded file for a maximum of 48 hours. Budgie asks Google to delete the file when the transcript arrives. If that request fails, or the connection drops before Budgie learns the name of the file, Google deletes the file after 48 hours.

### AI cleanup and translation

AI cleanup is optional. It changes the transcript with a chat model, for example to correct punctuation. You select when it runs: never, when you hold the button, or on every dictation.

When cleanup runs, or when you select a translation language, Budgie sends the transcript directly to the cleanup service that you select: Anthropic, Google Gemini API, OpenAI, OpenRouter or a custom server. Budgie also sends these items with the transcript:

- The instructions of the selected cleanup style or saved prompt.
- Your extra instructions, if you write some.
- The words of your vocabulary, if you keep a vocabulary.
- The target language, for a translation.

Budgie does not send the name of the app that you dictate into. Saved prompts that you do not select stay on the phone.

Budgie uses third-party AI services for cleanup and translation. Those services and models are outside Budgie's control. Instructions that Budgie sends aim to keep your meaning. A model can still change, omit, or add words. Budgie does not guarantee that the result is accurate, complete, or fit for a given use. Review inserted text before you rely on it.

### API keys

You enter an API key for each cloud service that you use. Budgie sends each key only to the service that issued it. Budgie never sends a key to the developer.

In the setup assistant, a tap on **Get a key** opens the website of the service in your browser. Budgie sends nothing for this.

When you open the model list, Budgie asks the provider for its models. For OpenAI and a custom server, this request includes your API key. It includes no audio and no text.

When you change a custom server address to a different host, Budgie asks if it must remove the saved key first. Budgie refuses an address that contains a user name or a password.

### Model downloads

Local models download only when you start the download. They come from Hugging Face (`huggingface.co`) and from the sherpa-onnx releases on GitHub (`github.com`). A download request contains no audio, no text and no key. The servers receive your IP address and normal request data.

An unfinished download stays in app storage, so that it can continue later. Budgie deletes it 7 days after the last attempt, or when you delete it.

### Update check

The GitHub and F-Droid builds ask GitHub for the list of Budgie releases, at most once a day, when you open the settings. The request sends your IP address and normal request data to GitHub. It sends no audio, no text, no key and no account. A tap on **Updates** opens the release page in your browser. Budgie does not download or install an update.

### Floating button and the accessibility service

The Floating button needs the Android accessibility service. Before Budgie opens the accessibility settings, it shows what the service does and asks for your agreement.

Budgie uses the accessibility service only for these tasks:

- To find the focused text field, and to put your dictated text into it.
- To know when a text field takes input or a keyboard is open, so that the button can show only then.
- To find if the focused field is a password field. Budgie never types into a password field.
- To find which app is in front, in memory only, when you use **App by app** or the hot bar memory.

To put text at the cursor, and to check that it arrived, Budgie reads the text of the focused field. It does this in memory only, and only during the insert. Budgie never stores, logs or sends the text of a field.

Budgie does not monitor your browsing. It does not collect screen content and does no background automation.

### Keyboard voice typing

Keyboard voice typing is an Android input method. It does not need the accessibility service. While it is on, Android gives Budgie the selected text field. Budgie reads the input type of the field, to refuse a password field. Budgie does not read the text of the field. It records audio only for the dictation that you start.

### Clipboard

Budgie first puts the text directly into the field. On Android 13 and later, it types the text as a keyboard does. When that fails, Budgie writes the text into the field. When both fail, Budgie copies the text to the clipboard and tries to paste it. Budgie also copies the text, without a paste, when you go to a different app or field during the transcription. Budgie marks each copy as sensitive, so Android hides it in the clipboard preview.

Budgie never copies text for a password field. This is also true when the dictation started in a password field.

### Installed apps and the hot bar memory

To show the lists under **App by app**, Budgie reads the names of the installed apps that have a launcher icon. It reads them on the phone only.

Budgie stores app names only for these items:

- The apps where you hide or show the Floating button.
- The apps where you pick a style, tone or language on the hot bar. Budgie stores the pick with the app name, to use it in that app again.

Budgie stores no time and no count of app use. It never sends an app name to a transcription or cleanup service. To stop it, set the hot bar memory to "only for one dictation" under **Button and hot bar**. To delete the stored names, use **Forget** or **Forget all apps** under **App by app**.

### Local network

On Android 17 and later, a custom server on your home network needs the local network permission. Budgie asks for it when you save such an address, including a LAN-style name such as `pc`, `nas.local` or `box.ts.net`. Budgie uses it only to connect to that server. Loopback does not need this permission.

### Notifications

Budgie shows a notification during a model download, and one notification after an update when the Floating button needs to be turned on again. Notifications send no data.

### Prompts and vocabulary file

**Backup and sync** writes your vocabulary, your cleanup styles, your saved prompts and your extra instructions to a file in a folder that you select. The file holds no API keys. Budgie does not upload the file. With **Keep in sync** on, Budgie reads and writes that file by itself. An app that copies the folder, for example a cloud storage app, does this under its own terms.

### Android backup

Budgie uses Android backup for its settings. Android sends the backup to your Google account, under Google's terms. The backup can contain:

- General settings, the vocabulary, your cleanup styles and prompts, and extra instructions.
- The custom server address.
- The App by app lists, and the app names of the hot bar memory with their picks.
- The phone model and the number of processor cores. Budgie uses them to restore the thread count only on the same phone.

The backup never contains API keys, recordings, text, downloaded models, the prompts and vocabulary file, or its folder. To stop it, turn off backup in the Android settings.

### Logs

Budgie writes technical messages to the Android system log on the phone. These messages contain no audio, no dictated text, no field text and no API keys. Budgie does not send the log.

### Test builds

A test build from a GitHub pull request installs as a separate app, Budgie Test (`io.github.oorgalorg.budgie.test`). Its settings, keys and models stay in that app. They do not move to or from Budgie.

## Third parties

Budgie sends data only to a service that you select or start. Each service processes data under its own privacy policy:

| Service | What it receives | When |
| --- | --- | --- |
| [OpenAI](https://openai.com/policies/privacy-policy/) | Audio or transcript, prompt, API key | You select OpenAI for transcription or cleanup |
| [OpenRouter](https://openrouter.ai/privacy) and the company of the model | Audio or transcript, prompt, API key | You select OpenRouter |
| [Anthropic](https://www.anthropic.com/legal/privacy) | Transcript, prompt, API key | You select Anthropic for cleanup |
| [Google Gemini API](https://policies.google.com/privacy) | Audio or transcript, prompt, API key | You select Gemini |
| Your custom server | Audio or transcript, prompt, API key if set | You enter a server address |
| [Hugging Face](https://huggingface.co/privacy) | IP address and request data | You download a model |
| [GitHub](https://docs.github.com/site-policy/privacy-policies/github-general-privacy-statement) | IP address and request data | Model download, update check (GitHub and F-Droid builds) |
| [Google (Android backup)](https://policies.google.com/privacy) | Allowed settings, see [Android backup](#android-backup) | Android backup is on |

On the free tier of the Gemini API, Google can use what you send to improve its products, and people can review it. Read the Gemini API terms before you use a free key for private dictation.

## Security

- Public hosts, built-in providers, model downloads and the update check use HTTPS only. Budgie refuses `http://` for those destinations.
- A custom server may use plain HTTP when the address is this phone (`localhost`, `127.0.0.0/8` or `::1`) or a local network host. Loopback HTTP shows no warning. LAN HTTP shows that others on the network can see the text and the API key. A public host still needs `https://`.
- Budgie checks the address that the connection actually uses. A name that looks local and then resolves to a public IP is treated as public: HTTP is refused, and a user-installed certificate authority is not trusted.
- Budgie trusts a user-installed certificate authority only when the resolved peer address is loopback or LAN. Public resolved addresses use the system certificate authorities only.
- A typed Tailscale address in `100.64.0.0/10` stays a public host. A `.ts.net` name is local only when it resolves to `100.64.0.0/10` or `fd7a:115c:a1e0::/48`.
- Budgie stores API keys in its private app storage. Android prevents other apps from reading this storage. Budgie does not add its own encryption.
- API keys never go into Android backup, logs or saved screen state. The AI services screen does not show in screenshots or in recent apps.
- Budgie sends a key only to the service that issued it. Requests to Anthropic and Gemini do not follow redirects, so a key cannot go to a different host.
- Budgie never types into a password field and never copies text for one.

## Data retention and deletion

The developer stores no data about you. The developer has nothing to delete. All Budgie data on your phone stays there until you delete it or uninstall Budgie.

| Data | Where it stays | How long, and how to delete it |
| --- | --- | --- |
| Recording | Phone memory | Until the dictation ends. Nothing is written to storage. |
| Recording kept for a retry | Phone memory | Until you retry, discard it (✕ or a long press), or Budgie stops. Android low memory also discards a recording larger than about 5 MB. |
| Transcript and cleanup result | Phone memory | Until the text is inserted. After a failed translation, until you retry or discard. |
| Clipboard copy | Android clipboard | Until a different copy replaces it, or Android clears the clipboard. |
| Settings, vocabulary, styles, prompts | App storage | Until you change or delete them, or uninstall Budgie. |
| API keys | App storage | Until you tap **Remove** under **AI services**, or uninstall Budgie. |
| App names (App by app, hot bar memory) | App storage | Until you use **Forget** or **Forget all apps**, or uninstall Budgie. |
| Downloaded models | App storage | Until you delete the model, or uninstall Budgie. Unfinished downloads: 7 days. |
| Update check result | App storage | Replaced at each check. Deleted when you uninstall Budgie. |
| Prompts and vocabulary file | The folder that you select | Until you delete the file. |
| Android backup | Your Google account | Under Google's terms. Delete it in your Google account or Android backup settings. |
| Data sent to a cloud service | That service | Under the terms of that service. Gemini Files: a maximum of 48 hours. Ask the service to delete it. |

## Children

Budgie is not made for children. Budgie does not knowingly collect data from children.

## Changes to this policy

When the data use of Budgie changes, this policy changes in the same release. The date at the top shows the last change. The [history of this file](https://github.com/AIviary/Budgie/commits/main/PRIVACY.md) shows each change.

## Contact

For privacy questions, open an issue at [github.com/AIviary/Budgie/issues](https://github.com/AIviary/Budgie/issues). Do not put private data in an issue: issues are public.
