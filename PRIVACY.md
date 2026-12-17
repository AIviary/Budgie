# Privacy Policy for Budgie

This policy covers Budgie at [Oorgalorg/Budgie](https://github.com/Oorgalorg/Budgie), a fork of [evilknivel/phone-whisper](https://github.com/evilknivel/phone-whisper) and [kafkasl/phone-whisper](https://github.com/kafkasl/phone-whisper).

Budgie is an Android dictation app that records speech, transcribes it, and inserts the result into text fields across apps.

## Data handling

Budgie supports two transcription modes.

### Local mode

In local mode, audio is processed on-device using local speech recognition models. Audio does not leave the device, also not when the local model is missing or still loading: the app then shows a message instead of using a cloud provider.

Silence is trimmed from recordings on the device before transcription (Silero VAD, bundled with the app).

Models are downloaded only when you choose to download them, from GitHub (sherpa-onnx releases) or Hugging Face. These downloads contain no audio or text.

### Cloud mode

In cloud mode, recorded audio is sent directly from the device to the transcription API of the provider you select, OpenAI, OpenRouter, or a custom OpenAI-compatible server whose address you enter, to generate text. Budgie only connects over https. If you set a fixed language, it is sent along. With silence trimming on (the default), only the parts of the recording with speech are sent, and a recording with no detected speech is not sent unless you tap the retry button.

When you open the model picker, the app loads the list of available models from the provider. For OpenAI and a custom server this request includes your API key; no audio or text is sent.

If optional cleanup is enabled, the transcribed text is also sent directly from the device to the chat API of the provider you select (Anthropic, OpenAI, OpenRouter or a custom server) to improve punctuation, capitalization, and clarity. If you keep a vocabulary, its words are sent along as part of the cleanup instructions. When you pick a translation language, the same provider also translates it. Without a cleanup provider, translation into English runs on the device with a Whisper model.

OpenRouter forwards requests to the provider of the model you choose there, which processes the data under its own terms.

## API keys

If you use cloud features, your API keys are stored locally on your device in app storage and used to authenticate requests sent directly to those services. App storage is excluded from Android's cloud backup and device-to-device transfer, so keys, your vocabulary and other settings don't leave the phone that way.

I do not operate a relay server for these requests.

## Accessibility Service

Before you are sent to the system's accessibility settings, the app explains what the service accesses and asks for your agreement.

Budgie uses Android Accessibility Service only to identify the currently focused text field and insert dictated text after you explicitly interact with the floating overlay button, and to know when a text field takes input or a keyboard is open so the button can be shown only then. Android tells it the app and the field type (for example, that a field is a password field, where the button stays hidden); it does not read or log the contents of text fields.

On Android 13 and later the text is typed into the field like a keyboard would, without the clipboard. Only where that and writing the text into the field both fail, or when you switched apps while it was transcribed, is it copied to the clipboard. Copied transcripts are marked as sensitive: Android then hides their content in the clipboard preview, and keyboards that honor the flag don't show them as suggestions.

## Voice input

If you choose Budgie as the phone's voice input (speech recognition) in Android's settings, Gboard's mic button and other apps that ask Android for speech recognition record through Budgie. That audio is handled exactly like a dictation started with Budgie's button, under the mode you chose (local or cloud, and cleanup when it is set to always), and the resulting text is returned to the app that asked for it, which inserts it. Android checks that the asking app has microphone permission.

Budgie is not designed to monitor browsing, collect screen content for analytics, or perform background automation.

## Data collection

I do not run a backend for Budgie and do not collect user accounts, analytics, or uploaded recordings myself.

Third-party services you choose to use, such as Anthropic, OpenAI or OpenRouter, may process data according to their own terms and privacy policies.

## Contact

For questions about privacy in Budgie, open an issue at [github.com/Oorgalorg/Budgie/issues](https://github.com/Oorgalorg/Budgie/issues).
