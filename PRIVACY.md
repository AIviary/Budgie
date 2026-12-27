# Privacy Policy for Budgie

This policy covers Budgie at [Oorgalorg/Budgie](https://github.com/Oorgalorg/Budgie).

Budgie is an Android dictation app that records speech, transcribes it, and inserts the result into text fields across apps.

## Data handling

Budgie supports two transcription modes.

### Local mode

In local mode, audio is processed on-device using local speech recognition models. Audio does not leave the device, also not when the local model is missing or still loading: the app then shows a message instead of using a cloud provider.

Silence is trimmed from recordings on the device before transcription (Silero VAD, bundled with the app).

Models are downloaded only when you choose to download them, from GitHub (sherpa-onnx releases) or Hugging Face. These downloads contain no audio or text. An unfinished download stays in app storage on the phone so it can continue where it stopped. Budgie deletes it once 7 days have passed since the last attempt (checked when Budgie starts or its settings open), or when you delete it from the row with the bin icon.

When settings open, Budgie may ask GitHub for the list of Budgie releases, at most once a day. That request sends the phone's address to GitHub and nothing else: no audio, no text, no API key, and no account. A tap on **Updates** opens the release page in the browser. Budgie does not download or install the APK.

### Cloud mode

In cloud mode, recorded audio is sent directly from the device to the transcription API of the provider you select: OpenAI, OpenRouter, Google Gemini, or a custom OpenAI-compatible server whose address you enter. Budgie only connects over https. If you set a fixed language, it is sent along. With silence trimming on (the default), only the parts of the recording with speech are sent. A recording with no detected speech is not sent unless you tap the retry button.

Gemini transcription uses the Interactions API. A short recording goes in that request. A recording whose request would pass 20 MB is uploaded first with the Gemini Files API. Google stores an uploaded file for up to 48 hours. Budgie asks Google to delete the file after the transcript returns.

Budgie sends no user name or password from a custom server address: an address that contains them is refused, and one saved that way by an earlier version keeps only the address. The custom server's API key is sent only to that server. When you change the address to another host, Budgie asks whether to remove the saved key before the new address is saved.

On Android 17, a custom server on your home network needs the local-network permission. Budgie asks for it when you save that address. Without it, the server cannot be reached.

When you open the model picker, the app loads the list of available models from the provider. For OpenAI and a custom server this request includes your API key. No audio or text is sent.

In the setup assistant, a tap on **Get a key** opens the service's website in your browser. Budgie itself sends nothing for this.

If cleanup runs, or if you pick a translation language, the transcribed text is sent directly from the device to the chat API of the cleanup provider you select: Anthropic, Google Gemini, OpenAI, OpenRouter, or a custom server. The selected cleanup prompt is sent with that request, and every provider receives the transcript inside `<transcript>` tags. For a built-in or Custom style, that prompt is the text composed from the style's settings. Extra instructions, when you write some, are sent with the selected prompt. Saved prompts that you do not select stay on the device. Cleanup can run when you hold the button, or on every dictation, depending on the setting. Translation still sends the transcript when cleanup is set to Never, if a cleanup provider is configured. If you keep a vocabulary, its words are sent along as part of the cleanup or translation instructions. Without a cleanup provider, translation into English runs on the device with a Whisper model.

OpenRouter forwards requests to the provider of the model you choose there, which processes the data under its own terms.

## API keys

If you use cloud features, your API keys stay in app storage on the device. Budgie uses those keys only for requests that go directly to those services. Android backup (your Google account backup, and a transfer to a new phone) can copy general settings, including vocabulary, custom cleanup prompts, the cleanup style and its settings, extra instructions and the custom server address. The backup also stores the device model, the core count, the thread count and the CPU cluster. Restore uses the thread count and the CPU cluster only when the device model and the core count both match this phone. The apps in which you hide or show the button (App by app) are part of it, and so are the names of the apps the hot bar remembers something for, with the style, tone and language. The backup does not copy API keys, downloaded models, the folder of the prompts and vocabulary file or any other file. The AI services screen cannot appear in screenshots or in recent apps. A typed API key is never written to saved screen state. Other dialog drafts (prompt, vocabulary, server address, model ID) stay in Android saved instance state while the dialog is open.

A pull request test APK installs as a separate app, Budgie Test, with app ID `io.github.oorgalorg.budgie.test`. Its settings, API keys, and models stay in that app's storage. They do not copy to or from the release app.

I do not operate a relay server for these requests.

## Prompts and vocabulary file

Export writes your vocabulary, your own cleanup styles and saved prompts, which prompt is selected, extra instructions, and the current cleanup style to a file that you choose. The file holds no API keys. Budgie does not upload it. If you pick a folder and turn on "Keep in sync", Budgie reads and writes that file in the folder by itself while the floating button is on, or while keyboard voice typing is on. Sync stops only when both are off. An app that copies the folder, such as Syncthing or a cloud storage app, does so under its own terms.

## Keyboard voice typing

Budgie sees the focused field only while the voice input method is on. When you turn on Keyboard voice typing in Android keyboard settings, Android can give Budgie the selected text field. Budgie reads the field input type to refuse a password field. Budgie does not read the field text. The voice screen records audio for that dictation. Local mode keeps the audio on the phone. Cloud mode sends the audio to the provider you pick. A password field gets no typed text and no clipboard copy. If insert fails, Budgie copies the text to the clipboard and marks it sensitive.

## Accessibility Service

Before you are sent to the system's accessibility settings, the app explains what the service accesses and asks for your agreement.

Budgie uses Android Accessibility Service only to identify the currently focused text field and insert dictated text after you explicitly interact with the floating overlay button, and to know when a text field takes input or a keyboard is open so the button can be shown only then. While the button shows and the keyboard is closed, it also checks whether that field is still on screen, without reading its text. Android tells it the app and the field type (for example, that a field is a password field, where the button stays hidden). If you pick apps in which the button is hidden or shown (App by app), Budgie also looks at which app is in front, in memory only; for this it stores the apps you picked, never which apps you use. When you pick a style, tone or language on the hot bar (the menu you get by holding the button), Budgie stores it with the name of the app you were dictating into, to use it there again. Under App by app you can also set those values for an app. Only apps you pick something in, or set up there, are stored, without a time or a count, on the phone and in your Android backup; the name is never sent to a transcription or cleanup provider. Before Android 13, with the button set to show always, Budgie looks at which app is in front for this. Under App by app you can see these apps, set the style, tone and language of one, and make Budgie forget them. Under Button and hot bar you can turn this off. To show you these lists, it reads the names of the installed apps that have a launcher icon. To insert the text at the cursor, and to check afterwards that it arrived, it reads the current text of the focused field, in memory only and only while inserting; it never logs, stores or sends the contents of text fields. Budgie never types into a password field.

On Android 13 and later the text is typed into the field like a keyboard would, without the clipboard. Only where that and writing the text into the field both fail, or when you switched apps or fields while it was transcribed, is it copied to the clipboard. A password field never receives the text, and Budgie does not copy it then: not when a password field has focus, and not when the dictation was started in one, wherever you are when it is ready. Copied transcripts are marked as sensitive: Android then hides their content in the clipboard preview, and keyboards that honor the flag don't show them as suggestions.

Budgie is not designed to monitor browsing, collect screen content for analytics, or perform background automation.

## Data collection

I do not run a backend for Budgie and do not collect user accounts, analytics, or uploaded recordings myself.

Third-party services you choose to use, such as Anthropic, Google (Gemini), OpenAI or OpenRouter, may process data according to their own terms and privacy policies. Google's Gemini API terms treat free use differently from paid use: on the free tier, Google may use what you send to improve its products, and people may review it. Check those terms before you use a free-tier key for private dictation.

## Contact

For questions about privacy in Budgie, open an issue at [github.com/Oorgalorg/Budgie/issues](https://github.com/Oorgalorg/Budgie/issues).
