# 02 — Cloud requests and API keys

Status: **approved by the owner on 2026-12-21.** D1 (a), the provider table, and D2 (a), a new Dev prompt with worked examples, are decided. Review round 1 (2026-12-21) added the redirect rule, the Anthropic watchdog, the parse catch, the masked key field and `ErrorMessages.local`'s fallback; they are marked "review round 1" below.
Plan: [rewrite-plan.md](../rewrite-plan.md), PR 2. Review findings: [legacy-code-review.md](../legacy-code-review.md) §3.1–3.10, §8.2, §8.5, §8.10, and §9's first point.

This description is the only source for the new code. It says what the code must do, not how the old code did it.

## Scope

Everything that turns settings into a cloud request, sends it, and turns the reply into text or a short error:

1. **Providers and targets** (`CloudProvider.kt`). The providers, what each offers per task, the pref keys, the defaults and presets; resolving prefs into a `CloudTarget`; the custom server address; the auth headers; reading an API error body.
2. **Cleanup and translation requests** (`PostProcessor.kt`). The chat-completions request and its parser, sending for all three request shapes, the deadlines, and the two built-in prompts with their migration.
3. **Transcription requests** (`TranscriberClient.kt`). The OpenAI-style multipart upload, the OpenRouter JSON upload, the parser, the deadlines, and handing Gemini to `GeminiTranscribe`.
4. **Model lists** (`OpenRouter.kt`, with `OpenAiModels`). Fetching and filtering a provider's models for the picker.
5. **The API keys screen** (`ApiKeysActivity.kt`), whole.
6. **Error messages** (`ErrorMessages.kt`), whole.
7. **What is missing before dictation works** (`SetupStatus.kt`): `missingSetup` and `AccessibilityState`.
8. **The shared HTTP client** (`Http.kt`): the `Http` object and its client, and `enqueueRead` (new, review round 1: the parse step and the one callback, see "Exactly one callback"). `enqueueText`, `CallHandle`, `networkError`, `guarded` and `stringOrNull` are Budgie's and stay. (deep review) `guarded` is `internal`, and `GeminiTranscribe`'s file poll thread uses it instead of a copy.
9. **Tests.** The inherited tests in `PostProcessorTest`, `CloudProviderTest`, `OpenRouterTest`, `TranscriberClientTest`, `ErrorMessagesTest` and `SetupStatusTest` are replaced by new tests written from this description. Budgie's own tests in those files stay where the behaviour they pin is unchanged ("Tests" below lists the ones that change).

### Rewritten

- `CloudProvider.kt`: `CloudProvider`, `CloudTask`, `CloudTarget`, `cloudTarget`, `defaultBaseUrl`, `normalizeBaseUrl`, the provider/task tables, `transcriptionTarget`/`postProcessingTarget`.
- `PostProcessor.kt`: `Result`, `parseResponse` and its choice/content helpers, `requestBody`, `rejectsTemperature`, `send` (the chat-completions sender), `process`, the Gemini retry client, `DEV_PROMPT`, `LEGACY_PRESETS`, `migratePrompt`, `withoutKeepLanguageRule`.
- `TranscriberClient.kt`: `Result`, both `parseResponse`s, `transcribe`, `openAiRequest`, `openRouterRequest`.
- `OpenRouter.kt`: all of it (`OpenRouter`, `OpenAiModels`, `fetch`).
- `ApiKeysActivity.kt`, `ErrorMessages.kt`, `SetupStatus.kt` (`missingSetup`, `AccessibilityState`): all of it.
- `Http.kt`: the `Http` object's declaration and client, and the `onResponse` override in `enqueueText`.

### Kept (Budgie's own, tested; changed only where a fix below says so)

- `CloudProvider.kt`: `looksLikeLocalNetwork`, `cleanApiKey`, `requestBuildError`, `auth` (its behaviour; its body is driven by the table in D1), `ANTHROPIC_VERSION`, `CLEARTEXT_ADDRESS_MESSAGE`, `apiErrorMessage`.
- `PostProcessor.kt`: `SIMPLE_PROMPT` and its older versions' role in migration, `TRANSCRIPT_NOTE`, `wrapTranscript`, `stripTranscriptTags`, everything Anthropic (`anthropicRequestBody`, `anthropicThinkingOff`, `parseAnthropicResponse`, `rejectsTuning`, `sendAnthropic`, `withTwiceTheDeadline`), everything Gemini (`geminiModelId`, `geminiThinkingLevels`, `resolveGeminiThinkingLevel`, `thinksAboveLowest`, `geminiThinkingLabel`, `geminiThinkingConfig`, `geminiThinkingFallbackLevel`, `geminiRequestBody`, `parseGeminiResponse`, `sendGemini` apart from §8.5), `reasonsFirst`, `callTimeoutMs`, `cleanupCallTimeoutMs`, the constants. Their parse-error branch changes (§3.8). Review round 1 changes three things in them: `cleanupCallTimeoutMs` for Anthropic (its repeat), the client of Anthropic and Gemini requests (no redirects), and where their replies are parsed (inside the parse catch).
- `TranscriberClient.kt`: `callTimeoutMs`, `callTimeoutForPcm`, `callTimeoutFor`, `openRouterBody`. (deep review) The base64 streaming body moves into `base64WavJson`, which `openRouterBody` and `GeminiTranscribe.inlineBody` share.
- `SetupStatus.kt`: `setupStatusLine`.
- `GeminiTranscribe.kt` stays. It changes in four places only: its parse-error message (§3.8), a `baseClient` parameter on `transcribe` for tests, and (review round 1) a client that doesn't follow redirects and parsing inside the parse catch, for all of its requests. (deep review) It also builds its requests with `buildRequestOrNull`, streams its inline body through `TranscriberClient.base64WavJson`, uses `Http`'s `guarded`, and takes the Files API origin from one private function.

### Callers outside these files

They change only as far as the new interface needs:
- `SettingsScreen` (`providerRow`, `modelRow`, `pickModel`), `SetupWizardActivity` (`providerOptions`, `keyFields`, `saveCloud`), `MainActivity`, `TranslationSettingsActivity` and the service read the provider table and `CloudTarget`. The nullable provider (§3.6) and the picker rule (§3.4) touch them.
- `BudgieApp.onCreate` gains one start-up step (§3.2).
- `SettingsBackup.NOT_BACKED_UP` keeps reading `CloudProvider.entries.map { it.keyPref }`.

## Behaviour

### Providers

Five providers, in this display order. Every string in this table is stored in or read from prefs by existing installs and must stay **byte-identical**.

| Provider | Pref value | Label | Key pref | Base URL | Auth header | Key needed |
|---|---|---|---|---|---|---|
| OpenAI | `openai` | OpenAI | `api_key` | `https://api.openai.com/v1` | `Authorization: Bearer <key>` | yes |
| OpenRouter | `openrouter` | OpenRouter | `openrouter_api_key` | `https://openrouter.ai/api/v1` | `Authorization: Bearer <key>` | yes |
| Anthropic | `anthropic` | Anthropic (Claude) | `anthropic_api_key` | `https://api.anthropic.com/v1` | `x-api-key: <key>` and `anthropic-version: 2026-10-21` | yes |
| Gemini | `gemini` | Google (Gemini) | `gemini_api_key` | `https://generativelanguage.googleapis.com/v1beta` | `x-goog-api-key: <key>` | yes |
| Custom | `custom` | Custom (OpenAI-compatible) | `custom_api_key` | the `custom_base_url` pref, normalized | `Authorization: Bearer <key>`, only with a key | no |

Per task:

| Task | Provider pref | OpenRouter list filter |
|---|---|---|
| Transcription | `transcription_provider` | `transcription` |
| Cleanup and translation | `post_processing_provider` | `text` |

Per provider and task (model pref, default model, presets in order, request shape). A dash means the task isn't offered.

| Provider | Transcription | Cleanup and translation |
|---|---|---|
| OpenAI | `openai_transcription_model`, `gpt-4o-mini-transcribe`, [`gpt-4o-mini-transcribe`, `gpt-4o-transcribe`, `whisper-1`], multipart | `openai_post_processing_model`, `gpt-4o-mini`, [`gpt-4o-mini`, `gpt-4.1-mini`, `gpt-4.1-nano`], chat completions |
| OpenRouter | `openrouter_transcription_model`, `openai/whisper-large-v3`, [`openai/whisper-large-v3`, `openai/whisper-large-v3-turbo`, `openai/gpt-4o-mini-transcribe`, `openai/gpt-4o-transcribe`, `mistralai/voxtral-mini-transcribe`, `google/chirp-3`, `elevenlabs/scribe-v2`], JSON with base64 audio | `openrouter_post_processing_model`, `openai/gpt-4o-mini`, [`openai/gpt-4o-mini`, `openai/gpt-4.1-mini`, `google/gemini-2.5-flash-lite`], chat completions |
| Anthropic | — | `anthropic_post_processing_model`, `claude-haiku-5-5`, [`claude-haiku-5-5`, `claude-sonnet-5-5`], Messages API |
| Gemini | `gemini_transcription_model`, `gemini-transcribe-1` (`GeminiTranscribe.DEFAULT_MODEL`), [`gemini-transcribe-1`, `gemini-3.5-transcribe`], Interactions API | `gemini_post_processing_model`, `gemini-3.1-flash-lite`, [`gemini-3.1-flash-lite`, `gemini-3.5-flash-lite`, `gemini-3.8-flash`, `gemma-4-26b-a4b-it`, `gemma-4-31b-it`], generateContent |
| Custom | `custom_transcription_model`, `whisper-1`, [`whisper-1`, `whisper-large-v3-turbo`, `whisper-large-v3`], multipart | `custom_post_processing_model`, `gpt-4o-mini`, [`gpt-4o-mini`], chat completions |

Model list per provider (for the picker): OpenRouter's public list, OpenAI's list filtered by ID, the custom server's list unfiltered, presets only for Anthropic and Gemini.

Budgie supports Gemini 3.1 and later only. Models older than Gemini 3.1 are unsupported. This includes Gemini 2.5 Flash and `gemini-2.5-flash-lite`. Do not add, test, document, or review work for Gemini models older than 3.1. Ignore mentions of those older models unless the task is to remove them.

The pref holding the custom address is `custom_base_url`.

### Resolving a target

`cloudTarget(task)` reads prefs into a `CloudTarget(provider, apiKey, model, baseUrl)`:
- **Provider.** The task's provider pref.
  - Absent or blank: OpenAI, the default for both tasks (a fresh install).
  - A provider this task offers: that provider.
  - **Anything else (new, §3.6):** no provider. That covers an unknown value (for example one restored from a newer version) and a provider the task doesn't offer (`anthropic` for transcription). The target then has no key, no model and no address, and counts as not set up. Nothing is sent, and no other provider's key is read.
- **Model.** The provider's model pref for this task, trimmed. Blank or absent: the default.
- **Key.** The provider's key pref through `cleanApiKey` (printable ASCII without spaces only), so a pasted newline or zero-width space can't make OkHttp's `header()` throw.
- **Base URL.** The table's for a hosted provider, never from prefs. For Custom, `normalizeBaseUrl` of the stored address.

What a target still needs (`missingSetup`, in words for "Set the … in Budgie"; null when it can send):

| Condition, in this order | Text |
|---|---|
| No provider (new) | `cloud provider` |
| Custom, address empty or no http(s) URL | `custom server address` |
| Custom, `http://` address | `https address for the custom server` |
| A provider that needs a key, and the key is empty | `<label> API key` |

`isConfigured` is `missingSetup == null`. `keyRequired` is false only for Custom. `usesCleartext` is true for an `http://` base URL.

### The custom server address

`normalizeBaseUrl(raw)` turns what the user typed into the base URL the endpoints are added to:
- Trimmed. Blank gives "".
- https is added when no scheme is given. The address is parsed as a URL (OkHttp's parser), never cut as text. Anything that isn't an http(s) URL gives "" (`https://`, `my server`, a space in the host, `ftp://…`, a port past 65535).
- A query and a fragment are dropped.
- **New (§3.2):** a user name and password (`user:pw@`) are dropped from the result.
- The path:
  - a host alone (`pc.example.com:8000`) gets `/v1`;
  - a full `/audio/transcriptions`, `/chat/completions` or `/models` address is cut back to what comes before the endpoint, and an empty path then gets `/v1` (`https://host/chat/completions` is `https://host/v1`). The endpoint is matched without case (`/V1/Chat/Completions` becomes `/V1`; the rest of the path keeps its case), and cut again while the path still ends in one (`https://x/v1/models/models` is `https://x/v1`);
  - any other path is the base as entered, `/v1` or not (`/openai/v1`, `/v2`, `/api`): some servers have no `/v1`, so none is guessed.
- Trailing slashes are removed. An http:// address is kept as http, so it can be reported.
- Normalizing twice gives the same result as once.

**Saving an address (new, §3.2, §3.3).** `customAddressError(raw)` says why an address can't be saved, or null when it can. The same rule applies on the API keys screen and in the setup assistant. In this order:
1. Blank: allowed; it clears the address.
2. Not an http(s) URL (normalizes to ""): "Not a valid address".
3. A user name or password in it: "Leave out the user name and password: Budgie doesn't send them. Put a key under API key instead."
4. `http://`: `CLEARTEXT_ADDRESS_MESSAGE`, "Use an https address: Android blocks plain http".

The address is stored as typed (trimmed); it is normalized when read.

**An address saved before this fix with a user name and password (§3.2).** At process start (`BudgieApp.onCreate`, after the existing migrations), a stored address that has a user name or password is replaced by its normalized form, which has none (`migrateCustomAddress`). Those credentials were never sent: OkHttp doesn't turn them into Basic auth. So requests stay exactly as before, but the password leaves the prefs, the address row and the next settings backup. An old backup restored later can bring it back until the next start; `normalizeBaseUrl` keeps it out of every request and the row meanwhile.

**The key when the server changes (new, §3.5).** The custom key belongs to a server. When an address is saved, Budgie asks before the key can go to another server. `customKeyNeedsConfirmation(oldRaw, newRaw, keySaved)` is true when all hold:
- a custom key is saved;
- the old address had a host (it normalized to a URL);
- the new address has a different host (case ignored), or is blank or not a URL. The port doesn't count.

Then a question is shown before anything is saved:
- Title "Remove the saved API key?". Message: "The custom server key was saved for <old host>. Keep it only if <new host> should receive it." (For a blank new address: "…Keep it only if you'll use it with this server again." Wording may be refined.)
- **Remove key**: saves the address and removes `custom_api_key`.
- **Keep key**: saves the address and keeps the key.
- Back, or a tap outside: nothing is saved, and the address dialog stays open with what was typed.

In the setup assistant, the question is asked only when no new key was typed in the key field below the address: a typed key replaces the saved one anyway.

**Local network (Android 17).** Unchanged. Saving an address that `looksLikeLocalNetwork` asks for `ACCESS_LOCAL_NETWORK`, and so does opening the API keys screen with such an address saved, once per visit. `looksLikeLocalNetwork` reads the parsed host: private, link-local and Tailscale (100.64/10) IPs, IPv6 `fc`/`fd`/`fe8`–`feb`, a name without a dot, and `.local`, `.lan`, `.home`, `.home.arpa`, `.internal` and `.ts.net` names; never `localhost`.

### Auth headers

`Request.Builder.auth(target)` adds the table's header for the target's provider:
- Bearer only when there is a key: a custom server may run without one.
- No header is ever sent with an empty value.
- A key goes only to its own provider's base URL. Hosted base URLs are constants, never prefs. The custom key goes only to the custom address. OpenRouter's public model list gets no key. Gemini's file upload address, which comes from the server's reply, gets no key.
- `auth` adds nothing for a target without a provider, even when it has a key.

### Redirects (new, review round 1)

OkHttp follows redirects by default, and when a redirect leaves the host (another host, port or scheme) it removes only the `Authorization` header. A 307 or 308 keeps the method and the body. So a key in any other header (`x-api-key`, `x-goog-api-key`) would go to the new host together with the transcript or the recording.

The rule follows the provider's `auth` style:
- **Any style other than `BEARER`** (today Anthropic and Gemini): the request never follows a redirect. It goes through a client derived from the base client (`newBuilder()`, so the pool is shared) with `followRedirects(false)` and `followSslRedirects(false)`. That covers every request these providers get: Anthropic cleanup and its repeat; Gemini cleanup and its repeat; Gemini transcription's Interactions request and the Files API start, upload, poll and delete. A repeat or a later step is derived from that client, so it keeps the setting.
- A 3xx reply is then an ordinary non-2xx reply, reported through the normal path: `apiErrorMessage(code, body)` with the status code, so the result is the body's error text or `HTTP 307`, and the overlay shows that same text (`ErrorMessages.cloud` rule 17). It is not repeated, and the Anthropic and Gemini repeats only follow a 400.
- **`BEARER`** (OpenAI, OpenRouter, custom servers): OkHttp's default stays. OkHttp drops `Authorization` when a redirect leaves the host, and an OpenAI-compatible server may redirect within itself (a trailing slash, a moved path).

### Cleanup and translation requests

`PostProcessor.process(text, prompt, target, handle, geminiThinkingLevel, baseClient, callback)`:
- **Not set up** (`missingSetup` non-null, including no provider): no request; the callback gets "Set the <missing> in Budgie". The service checks first, so this is a safety net.
- **Chat completions** (OpenAI, OpenRouter, Custom): `POST <base>/chat/completions` with
  - `model`;
  - `messages`: a system message `TRANSCRIPT_NOTE + "\n\n" + prompt`, then a user message `wrapTranscript(text)`;
  - `temperature: 0.0`.

  A 400 whose API message names `temperature` (reasoning models accept only the default) is repeated **once** without it. Any other reply is the answer. No `max_tokens` is sent: OpenAI and OpenRouter default to the model's limit, and OpenAI's reasoning models reject `max_tokens`. A cut-off reply is now an error (below), so a server with a low default limit shows "cut off" instead of inserting half a text.
- **Anthropic** and **Gemini**: unchanged (Budgie's), apart from redirects (above). Anthropic is repeated once without its tuning when a 400 names effort or thinking, with twice the deadline. Gemini is repeated once when a 400 names effort or thinking: with `LOW` if `MINIMAL` was rejected and the model accepts `LOW`, else the next level the model accepts (Gemma 4: `HIGH`), else without a thinking setting.
- **§8.5:** the Gemini repeat uses a client derived from the client of the first request, never a fresh one from `Http.client`, with the deadline its level needs. So `baseClient` reaches every request, and tests see the repeat.

**Deadlines** (unchanged):
- Hosted providers: `8 000 ms + 10 ms per character`, plus `GEMINI_THINKING_EXTRA_MS` when Gemini thinks above the model's lowest level, plus `REASONING_EXTRA_MS` when `reasonsFirst` is true (Claude without a thinking-off setting, or an OpenAI or OpenRouter model that is not known to be fast). This is the OkHttp call timeout.
- Custom: no call timeout and no service watchdog: it may be a slow model on the user's own computer. The shared client's 120 s read timeout still ends a request that receives nothing for two minutes, and a hold on the button stops it at any time. That is the current behaviour (§3.1), kept, and CLAUDE.md is corrected to say so.
- The service's watchdog waits for `cleanupCallTimeoutMs` plus its margin. `cleanupCallTimeoutMs` is the sum of the call deadlines of every request one cleanup may send, with `T` = `callTimeoutMs` of the first request:
  - chat completions: `T + T` (the temperature repeat uses the first request's client);
  - Gemini: `T` + the repeat's own deadline, which is `callTimeoutMs` at the fallback level (`T` again when there is none);
  - **Anthropic: `T + 2T` (new, review round 1).** The first request always sends its tuning (effort, and thinking off where the model allows), so a slow 400 at almost `T` can start the repeat, which gets `2T`. Before, the watchdog allowed `2T` and could stop a repeat that was still within its own deadline;
  - a custom server: none (null).

**Reading a chat-completions reply (§8.2, §8.10).** `parseResponse(json)`, in this order:
1. Not JSON, or not a JSON object: `UNEXPECTED_RESPONSE`.
2. `choices` is a non-empty array, and its first element is an object (the choice):
   1. The choice has an `error` with a message (OpenRouter reports a failure mid-reply this way): that message. If the error's `code` is a JSON number with a whole value from 400 to 599, it is the result's `statusCode`, so `ErrorMessages` can word it: `404` and `404.0` count; `404.5`, `399`, `600` and the string `"404"` don't.
   2. `finish_reason` is `length`: "The result was cut off (too long)", **even with text**. Today a cut-off reply with text is inserted as if complete.
   3. `finish_reason` is `content_filter`: "Blocked by the provider's content filter", even with text.
   4. The message's text, without repeated transcript tags (`stripTranscriptTags`), when it isn't empty: the result.
   5. The message has a `refusal` string that isn't blank: "The model declined: <the first 80 characters of the refusal, trimmed first>".
   6. Otherwise: "Empty response".
3. `choices` is an empty array: "No choices in response".
4. The object has an error text (`apiErrorText`, below): that text.
5. Otherwise (no `choices`, `choices: null`, a choice that isn't an object): `UNEXPECTED_RESPONSE`.

The message's text: `content` as a string; or, for a list, the string items and the `text` of object items whose `type` is `text` or absent, joined. Other parts (reasoning, audio, images) are skipped. JSON `null` anywhere is no text, never the word "null".

A non-2xx reply gives `apiErrorMessage(code, body)` with the status code.

### Transcription requests

`TranscriberClient.transcribe(pcm, target, language, handle, baseClient, callback)` sends 16 kHz mono PCM16 as a WAV. `language` is an ISO 639-1 code; "" lets the provider detect it and sends no language field.
- **Not set up:** no request; "Set the <missing> in Budgie".
- **Multipart** (OpenAI, Custom): `POST <base>/audio/transcriptions`, form parts in this order: `model`, `response_format` = `json`, `language` (only when set), `file` (file name `audio.wav`, the streamed WAV, type `audio/wav`).
- **OpenRouter:** `POST <base>/audio/transcriptions` with `openRouterBody`: `{"model", "language"?, "input_audio": {"data": <base64 WAV>, "format": "wav"}}`, written straight to the connection with an exact content length. JSON with base64 audio is OpenRouter's documented main format.
- **Gemini:** handed to `GeminiTranscribe.transcribe` (Interactions API; inline while the request stays under 20 MB, else uploaded with the Files API and deleted afterwards).
- **Deadline:** `90 000 ms + upload bytes / 50` (about 400 kbit/s), from the body's content length (`callTimeoutFor`). The service's watchdog uses `callTimeoutForPcm`, the base64 figure, which is never shorter. **Custom servers keep this deadline and the watchdog** (the owner's decision, 2026-12-21).

**Reading a transcription reply (§3.7, §3.8).** `parseResponse(json)`, for a 2xx body:
1. Not JSON, or not a JSON object: `UNEXPECTED_RESPONSE`.
2. Has `text`: its string, or no text and no error for JSON `null` or a non-string (nothing was recognized; the service says "No speech detected").
3. Has an error text (`apiErrorText`): that text. **New:** a plain string `{"error": "…"}` counts, as it does for error statuses.
4. Otherwise: `UNEXPECTED_RESPONSE`.

`parseResponse(code, body)`: 2xx is parsed as above; anything else gives `apiErrorMessage(code, body)` with the status code.

### Error text in a body

`apiErrorText(obj)`: the first non-blank of `error.message`, a string `error`, a string `detail` (FastAPI). Strings only: FastAPI's validation list is not text. `apiErrorMessage(code, body)` is that, or `HTTP <code>` when the body has none or isn't JSON. Unchanged apart from the shared helper.

**`UNEXPECTED_RESPONSE` = "Unexpected response from the server" (new, §3.8).** Every parser (chat completions, Anthropic, Gemini cleanup, transcription, Gemini Interactions, model lists) gives this fixed text when a body can't be read. The JSON library's own message is never passed on: Android's includes the whole input.

### Exactly one callback (§3.10)

Every public send function (`PostProcessor.process`, `TranscriberClient.transcribe`, `GeminiTranscribe.transcribe`, the two `listModels`) calls its callback **exactly once**:
- A refusal before any request (not set up, a request that can't be built) calls it at once on the caller's thread.
- Otherwise it is called on an OkHttp thread, through `enqueueText`, which reports a failed body read and logs anything a callback throws.
- The callback is never called inside a `try` that catches what the callback itself throws. Today a synchronous Gemini failure inside `transcribe`'s `try` can run the callback a second time.
- **Parsing can't swallow the callback (new, review round 1).** A hostile or broken body can make parsing throw an `Error`, not an exception: deep nesting overflows Android's org.json recursion (`StackOverflowError`), and a large body can run out of memory. Thrown inside the code that then calls the callback, it reached `guarded`, which only logs, and no callback came. So the work between a reply and the callback is split in two:
  - **read**: everything that looks at the reply (status checks, `parseResponse` and the other parsers, `apiErrorMessage`, `rejectsTemperature`/`rejectsTuning`, the model-list parsers, `GeminiTranscribe.parseInteraction`, `parseUploadedFile` and the upload start's header) runs inside a `catch (Throwable)`. Anything thrown there gives `UNEXPECTED_RESPONSE` (the model lists: `(null, UNEXPECTED_RESPONSE)`). The same holds for turning a network failure into its result.
  - **deliver**: then, outside that catch, exactly one of: the callback, called once with the result; or the next request (a repeat, the next Files API step). What the callback throws is logged by `guarded`, never caught by the read step's catch, so it is never called a second time.
  - `Http.kt` offers this as `OkHttpClient.enqueueRead(request, handle, unreadable, failed, read, deliver)` (see the interface). Every sender uses it, or a variant with the same two steps where a step must also read a header (the Files API start).

A request that can't be built (OkHttp's `IllegalArgumentException`) is reported with `requestBuildError(url, …)` ("Invalid server address", or "The API key contains invalid characters"), never with the exception's message, which ends with the key.

### Model lists for the picker

`modelListSource(target, task)` decides what the picker does (§3.4: today it ignores `missingSetup`):

| Case | Result |
|---|---|
| No provider | `Unavailable(NO_PROVIDER)`: no presets, "Pick a provider first." |
| Anthropic, Gemini | `PresetsOnly`: the presets, no request |
| OpenRouter | `Fetch(OPENROUTER_PUBLIC)`: the public list, no key needed |
| OpenAI without a key | `Unavailable(NEEDS_KEY)`: presets, "Set an OpenAI API key to load all models." |
| OpenAI with a key | `Fetch(OPENAI_FILTERED)` |
| Custom, address empty or invalid | `Unavailable(NEEDS_ADDRESS)`: presets, "Set the server address under API keys." |
| Custom, http address | `Unavailable(NEEDS_HTTPS)`: presets, "Use an https server address under API keys." |
| Custom, ready | `Fetch(SERVER_UNFILTERED)` (the key, if any, is sent) |

The messages live in `strings.xml` (two exist: `set_openai_key_for_models`, `set_server_address`).

Fetching:
- **OpenRouter:** `GET https://openrouter.ai/api/v1/models?output_modalities=<filter>`, no key. Model IDs whose `architecture.output_modalities` contains the filter; an entry without that information is kept, so a schema change doesn't empty the list.
- **OpenAI:** `GET <base>/models` with the key. `/models` has no modality, so IDs are filtered:
  - transcription: the ID contains `transcribe` or starts with `whisper`, and doesn't contain `diarize` (those need a `chunking_strategy` Budgie doesn't send);
  - cleanup: the ID starts with `gpt-` or matches `^o\d`, and contains none of `audio`, `realtime`, `tts`, `transcribe`, `image`, `search`, `embedding`, `instruct`, `moderation`, **and (new, §3.9) none of `deep-research`, `codex`, and no `pro` part between dashes** (`o1-pro`, `gpt-5-pro`, `o3-pro-2025-06-10`). Those are Responses-only models that fail on chat completions.
- **Custom:** `GET <base>/models`, key if set; every non-blank ID, unfiltered: servers name models freely.
- IDs are read with `stringOrNull` (never the text "null"), blank IDs dropped, duplicates removed, sorted.
- A body without a `data` array, or not JSON: `UNEXPECTED_RESPONSE`.
- The request has a 15 s call timeout: the picker shows a spinner, and a stalled read would otherwise hold it for 120 s.
- **Errors reach the picker through `ErrorMessages.cloud`** with the status code (new): "API key rejected", "No connection" and so on, never raw OkHttp or JSON text. A request that can't be built gives `requestBuildError` (§3.7: today the OpenAI list hard-codes "Invalid server address").
- The callback gets `(models, null)` or `(null, message)`, once.

### Error messages

`ErrorMessages.cloud(error, statusCode)` turns a request's error text and status into a short message for the overlay and the picker. `raw` is the text, `lower` its lower case. `said` is true when the API said something: `raw` isn't blank and isn't `HTTP <statusCode>`.
- Key wording: `incorrect api key`, `unauthorized`, `invalid x-api-key`, `authentication`, `api key not valid`.
- Credit wording on a 429: `insufficient`, `billing`, `credit`. On any other status `insufficient` doesn't count (a server's "insufficient audio data" is no bill).
- Rate wording: `rate limit`, `rate-limit`, `retry in`, `try again in`.

The first rule that applies wins:

| # | Rule | Message |
|---|---|---|
| 1 | status 401, or key wording | API key rejected |
| 2 | status 403: if nothing was `said`, or the text has `key`, `permission` or `credential` | API key rejected |
| | status 403 otherwise (region, moderation) | the text, first 120 characters |
| 3 | status 429: credit wording without rate wording (OpenAI's empty account) | No credit left on the API account |
| | status 429 otherwise (Gemini's quota is a rate limit) | Rate limited, try again shortly |
| 4 | status 402, `billing`, `credit` or `quota` | No credit left on the API account |
| 5 | `rate limit` | Rate limited, try again shortly |
| 6 | status 413 | Recording too long for this provider |
| 7 | `model`, and status 404 or `not found` or `does not exist` | Model not found: check the model setting |
| 8 | status 404 | Not found (404): check the model and the server address |
| 9 | `overloaded`, status 529 or 503 (before other 5xx) | The provider is overloaded, try again shortly |
| 10 | status 500 or more | Server error (<status>) |
| 11 | `timeout` or `timed out` | Request timed out |
| 12 | `cleartext` (Android refused an http address) | Plain http is blocked: use an https address |
| 13 | `eperm` or `operation not permitted` (Android 17 without local network access) | Local network access is off for Budgie: allow it in app info, under Permissions |
| 14 | no status, and `certpath`, `trust anchor` or `certificate` (not `handshake` alone: a reset during it is rule 15) | The server's certificate isn't trusted by this phone |
| 15 | `unable to resolve host`, `failed to connect`, `network` or `connection` | No connection |
| 16 | blank | No transcript returned |
| 17 | anything else | the text, first 120 characters |

Rule 1 also keeps OpenAI's 401 text, which echoes part of the key, off the screen. `UNEXPECTED_RESPONSE` matches none of the rules and passes through.

`ErrorMessages.local(error: Throwable)`: "Not enough memory: try a shorter recording or a smaller model" for an `OutOfMemoryError`; otherwise "Local transcription failed: <cause, first 80 characters>". The cause is the exception's message; its simple class name when the message is null or blank; and "unknown error" when that is blank too (an anonymous class), so the text is never "Local transcription failed: " alone (review round 1).

### What is missing before dictation works

`missingSetup(audioGranted, accessibility, useLocal, hasLocalModel, transcription, usePostProcessing, postProcessing)` lists, in this order:
1. "microphone permission", without the permission;
2. "accessibility service", when it is `OFF` (on but not running is not missing: `setupStatusLine` gives it its own sentence);
3. "a local model (download one below)", in local mode without an installed model;
4. in cloud mode, the transcription target's `missingSetup`;
5. when cleanup is part of every dictation (`usePostProcessing`: the caller passes true only for "always"; with "hold" a missing key just leaves held dictations raw), the cleanup target's `missingSetup` + " for cleanup".

`AccessibilityState` is `OFF`, `ENABLED_NOT_RUNNING`, `RUNNING`.

### The API keys screen

`ApiKeysActivity`, title "API keys". The window is `FLAG_SECURE`: the rows show the last characters of each key.
- **"Hosted providers"** section: one key row per hosted provider, in table order, titled "OpenAI API key", "OpenRouter API key", "Anthropic API key", "Gemini API key", with the key icon. Notes under two of them (text unchanged):
  - after Anthropic: "The Anthropic key is for AI cleanup and translation with Claude; it doesn't transcribe. Create one in the Claude Console (platform.claude.com) under API keys."
  - after Gemini: "The Gemini key is for transcription, AI cleanup and translation with Google Gemini. Create one in Google AI Studio (aistudio.google.com)."
- **"Custom server"** section:
  - "Server address" row (link icon). Subtitle: "Not set"; the normalized address; for http, the address and "Blocked: Budgie only connects over https" on a second line; for a stored address that isn't a URL (saved before this fix), "Not a valid address".
  - "API key (optional)" key row.
  - Note: "Any OpenAI-compatible server, e.g. Groq (https://api.groq.com/openai/v1) or a Whisper server on your computer. Pick \"Custom\" as transcription or cleanup provider to use it."
- **Key subtitle:** "Not set"; "…" and the last four characters for a key longer than 7; "…***" for a shorter one.
- **Key dialog** (unchanged):
  - title "<label> API key";
  - the field starts empty and is never filled with the saved key; its hint is "Paste your API key", or "Saved key <masked>: leave empty to keep it";
  - password input in the normal typeface, no personalized learning, no autofill;
  - **one line, and masked (review round 1).** `setSingleLine()` installs its own transformation method, which replaces the password transformation, so a field set up as password input and then made single-line shows the key as it is typed. The password input type alone already keeps the field to one line. If `setSingleLine` is called at all, it comes first, and the password input type (or `PasswordTransformationMethod`) is set after it, last;
  - Save stores the trimmed key only when something was typed; Cancel; Remove (only when a key is saved) removes it;
  - the dialog window is `FLAG_SECURE`, and it has **no tag**, so a typed key is never kept in saved state.
- **Address dialog:**
  - title "Server address", message "An https host, an address that ends in /v1, or a full /audio/transcriptions URL. Plain http is blocked.";
  - field "Server address", placeholder `https://api.groq.com/openai/v1`, URI input, one line, filled with the stored text;
  - tagged `address`, so a rotation keeps it and what was typed;
  - Save checks `customAddressError`. An error shows under the field, and the dialog stays open with the text. Typing clears the error.
  - Then the key question when `customKeyNeedsConfirmation` holds. Then save, ask for local network access if the address looks local, and refresh.
- **Local network:** on resume, once per visit (the flag survives recreation), ask for `ACCESS_LOCAL_NETWORK` if the saved address looks local. The system's question pauses and resumes the screen, so asking on every resume would ask again after "no".

## What changes (by review §)

- **§3.1 (custom cleanup and the 120 s read timeout).** No code change: kept on purpose (see "Deadlines"). CLAUDE.md is corrected.
- **§3.2 (`user:pw@`).** Refused when saved. `normalizeBaseUrl` drops them. A stored one is removed at start.
- **§3.3 (unusable address saved silently).** Refused when saved, with "Not a valid address".
- **§3.4 (picker ignores `missingSetup`).** `modelListSource`.
- **§3.5 (custom key follows a new address).** The key question.
- **§3.6 (unknown provider becomes OpenAI).** No provider, not set up, nothing sent.
- **§3.7.** Model-list build errors use `requestBuildError`. A 2xx `{"error": "text"}` is read.
- **§3.8 (raw parse errors).** `UNEXPECTED_RESPONSE`, and model-list errors go through `ErrorMessages`.
- **§3.9 (Responses-only models offered).** Filtered out.
- **§3.10 (callback twice).** Exactly one callback, never inside a `try` that catches it.
- **§8.2 (cut-off reply inserted).** `finish_reason` is checked before the text.
- **§8.5 (Gemini retry client).** Derived from the first request's client.
- **§8.10.** `choices: null`, a choice's `error`, and non-text parts.
- **§9.** CLAUDE.md: custom transcription keeps its deadline and watchdog; custom cleanup has neither, within the 120 s read timeout.
- **Review round 1:**
  - Anthropic and Gemini requests don't follow redirects, so their key headers can't follow one to another host ("Redirects").
  - The watchdog allows Anthropic's repeat its doubled deadline (`T + 2T`).
  - Parsing runs inside a `catch (Throwable)`, and the callback (or the next request) outside it, exactly once (`enqueueRead`).
  - The API key field stays masked.
  - `ErrorMessages.local` says "unknown error" when it has no name for the cause.
  - The description now states that a copy of Dev or Simple also loses the keep-language rule in a translation, the endpoint cutting (repeated, case ignored), the whole-number choice error code, and the trimmed refusal.
- **Incidental:** the setup assistant's `saveCloud` uses the same address rule and key question. Its call to `requestLocalNetworkFor` moves out of the `prefs().edit {}` block (§6.7), since that code changes anyway.
- **Docs:** PRIVACY.md (the custom key isn't sent to a new server without asking; a user name and password in the address are refused and removed), CHANGELOG (each visible change above, and the new Dev prompt), CLAUDE.md ("Cloud providers" and the pipeline's step 2–4 notes for the table, the nullable provider and `UNEXPECTED_RESPONSE`).

## Decisions (made by the owner on 2026-12-21)

**D1. One provider table (the plan's redesign).** **Decided 2026-12-21: (a).**

Today the facts about a provider are spread out:
- base URLs in `defaultBaseUrl`;
- auth headers in `auth`;
- model prefs, defaults and presets in three maps per `CloudTask`;
- the request shape in a `when` in `TranscriberClient.transcribe` and another in `PostProcessor.process`;
- the model-list kind in a `when` in `SettingsScreen.pickModel`;
- the deadline rule in `callTimeoutMs`.

- **(a) Provider table in `CloudProvider` (chosen).**
  - Each enum entry carries every fact about its provider:
    - `prefValue`, `label`, `keyPref`, `keyTitle` and `keyNote` (for the API keys screen);
    - `fixedBaseUrl` (null for Custom);
    - `auth` (`BEARER`, `ANTHROPIC`, `GOOGLE`), `keyRequired`, `modelList` (a `ModelListKind`), `cleanupHasDeadline`;
    - one offer per task, or null when the task isn't offered. An offer holds the model pref, the default, the presets and the request shape (`TranscriptionWire`: `OPENAI_MULTIPART`, `OPENROUTER_JSON`, `GEMINI_INTERACTIONS`; `CleanupWire`: `CHAT_COMPLETIONS`, `ANTHROPIC_MESSAGES`, `GEMINI_GENERATE`).
  - `CloudTask` keeps only task facts: `providerPref`, `outputModality`, the default provider.
  - Sending dispatches with one exhaustive `when` over the wire, in `transcribe` and in `process`. Deadlines read `cleanupHasDeadline`; `auth` reads `auth`; the picker reads `modelList`.
  - The current accessors stay as thin functions over the table (`task.providers`, `task.presets(p)`, `task.defaultModel(p)`, `task.modelPref(p)`, `p.label`, `p.keyPref`, `p.prefValue`), so the settings screens, the assistant, backup and the existing tests don't change.
  - A new provider that uses an existing request shape is one table entry plus its tests.
  - **Risks:**
    - *Prefs compatibility.* Every string stays byte-identical. A "golden" test asserts the whole table against literal values, so a typo fails the build.
    - *R8.* Nothing is reached by name. `prefValue` becomes an explicit string instead of `name.lowercase()`, which removes today's only reliance on enum names surviving R8. No keep rules are needed. The release build checks this.
    - *Screens and assistant.* They keep the same accessors; display order stays the enum order. `ApiKeysActivity` builds its rows from the table, which the phone checklist covers.
    - *Exhaustive `when`s.* A new wire without a sender doesn't compile, which is intended.
- **(b) Same shape as today, rewritten.** Less churn now, but every new provider still touches five places in four files.
- **(c) One class per provider behind an interface** (`transcribe`, `cleanup`, `listModels`). Most flexible, but five providers share three request shapes, so most classes would delegate. It moves the most code and has the largest regression surface.

**D2. The Dev cleanup prompt.** **Decided 2026-12-21: (a), with a short block of worked examples in new words.**

`DEV_PROMPT` is the original author's text: its rules, its examples, and a list of his own projects (Solveit, fast.ai, nbdev, FastHTML, Hetzner…), plus evilknivel's rule 0. It sits in `PostProcessor.kt`, so PR 2 can't reach zero inherited lines without changing it. The old texts also serve as migration keys: an install that stored an old copy is moved to the current preset.

- **(a) A new Dev prompt now (chosen).**
  - Same purpose, in new words: developer dictation; fix spelling, grammar and punctuation; write technical names correctly; spoken symbols as symbols; never answer a question; return the command when one is explicitly asked for; keep the language. No personal project list: the Vocabulary screen is the place for your own names, and its hint is already added to every cleanup prompt.
  - **The text** (`DEV_PROMPT`, exactly; three paragraphs separated by one blank line, lines separated by `\n`, no trailing newline):

    ```text
    Clean up this dictated transcript from a software developer. Fix spelling, grammar and punctuation. Speech recognition often gets technical words wrong: write the names of programs, programming languages, libraries, services, commands and files the way they are normally written (for example "GitHub", "PostgreSQL", "kubectl", "README.md"). Turn spoken symbols into symbols where they are meant as symbols ("dash dash help" becomes "--help", "dot env" becomes ".env", a "colon" at the end of a phrase becomes ":"). Make an unclear phrase clearer only when its meaning is certain; otherwise keep the speaker's words. A question stays a question: tidy it up, never answer it. When the speaker explicitly asks for a shell or terminal command, return only that command ("command: list all files in this folder" becomes "ls -a"). Return only the cleaned text.

    Examples of a dictated transcript and its cleaned text:
    Dictated: the build fails because post gress isn't running can you restart it with cube control
    Cleaned: The build fails because Postgres isn't running. Can you restart it with kubectl?
    Dictated: run npm install dash dash save dev then open the dot env file
    Cleaned: Run npm install --save-dev, then open the .env file.
    Dictated: why does git rebase change the commit hashes
    Cleaned: Why does git rebase change the commit hashes?
    Dictated: command show the last twenty lines of server dot log
    Cleaned: tail -n 20 server.log

    Keep the language of the transcript: never translate it. For example:
    Dictated: kannst du schauen ob der docker container noch läuft
    Cleaned: Kannst du schauen, ob der Docker-Container noch läuft?
    ```

    The examples cover a misheard technical name (and a request that stays a request), spoken symbols, a question that stays a question, an explicit command, and a transcript that isn't English and stays in its language. They are new; none comes from the old prompt.
  - **Translation (`withoutKeepLanguageRule`).** The keep-language rule and its example form the last paragraph on purpose. For a translation, `withoutKeepLanguageRule` removes that whole paragraph together with the blank line before it (wherever it stands in the prompt, so also when the vocabulary hint follows it). What remains has no keep-language rule and no example that keeps a language; the four developer examples are English in and English out, so they don't teach keeping a language either. Simple's rule is handled as today ("Keep the original meaning and the original language: never translate." becomes "Keep the original meaning.").
  - **Saved copies of the old Dev text (deep review).** "Copy to your prompts" has saved the Dev text of the time since 1.11, and saved prompts are never migrated. A copy of evilknivel's Dev prompt still holds its numbered rule 0 (keep the language, never translate), and Claude Haiku obeyed it in a translation. So `withoutKeepLanguageRule` first drops every line of the prompt whose SHA-256 (hex, of the UTF-8 line without its line break and trimmed of whitespace at both ends, so indentation and a `\r` don't matter) equals that of rule 0's line in `legacy_dev_prompt_rule0.txt`; the line goes with its line break, and all other lines stay as they are. Only the hash is in the code, never the old text. The same sentence inside a longer line stays.
  - **Which prompts (review round 1, the owner's intent).** The rule looks for the presets' exact text, not for a preset's id. So any prompt that contains Dev's keep-language paragraph word for word, with the blank line before it, loses it, and any prompt that contains Simple's sentence gets the shorter one. That is intended: a prompt of your own made from a copy of Dev or Simple, edited elsewhere, must translate as the preset does. A prompt that contains neither text, including one that words a keep-language rule its own way, is returned unchanged.
  - **Migration without the old text in the code.** Old preset versions are recognized by the SHA-256 of their exact text (UTF-8, as given; `CleanupPrompts` trims a stored copy before it asks). `migratePrompt` maps a stored copy of any old version to the current preset. The versions are:
    - Simple: the evilknivel original, 1.4, the "lists", "questions" and "restarts" versions;
    - Dev: the phone-whisper original (`legacy_dev_prompt.txt`) and the evilknivel one with rule 0 (`legacy_dev_prompt_rule0.txt`).

    Users who picked Dev get the new text at once: the selection stores the id `dev`, not the text.
  - The tests need the second old Dev text. It is the new test resource `app/src/test/resources/legacy_dev_prompt_rule0.txt` (the phone-whisper text with evilknivel's line `  0. Keep the language of the transcript. Never translate it.` after its second line, no trailing newline), added to `scripts/inherited_allowlist.txt` on the same terms as `legacy_dev_prompt.txt` (approved with D2).
  - Risk: cleanup quality with Dev changes. The phone checklist has four Dev dictations.
- **(b) Move the prompt texts unchanged to `CleanupPrompts.kt`** (PR 6's file) and leave the rewrite to PR 6. PR 2 then reaches zero by moving lines, and the inherited count moves with them. No behaviour change now.

## Lessons kept (decisions made since the fork, with their reasons)

- **`stringOrNull` for every string in a response.** Android's org.json turns JSON `null` into the text "null" in `getString`/`optString`; the JVM tests use JSON-java, which throws instead, so tests alone don't catch it. "null" was once inserted into people's text (1.4.8, and again for Claude and Gemini).
- **`enqueueText` reads the body itself.** OkHttp only logs an exception thrown inside `onResponse`, so a connection dropped mid-body left the button stuck in "transcribing" (1.4.8). It caps a body at 8 MB, and logs anything a callback throws, `Error`s included (an `OutOfMemoryError` while parsing would end the process).
- **Parsing is caught apart from the callback** (review round 1). Logging an `Error` thrown while parsing kept the process alive but left the dictation without an answer until the watchdog. So what reads the reply is caught as a whole and gives `UNEXPECTED_RESPONSE`, and the callback runs after that catch, once.
- **A key in a header of its own never follows a redirect** (review round 1). OkHttp strips only `Authorization` across hosts; `x-api-key` and `x-goog-api-key` would go along, with the body of a 307 or 308.
- **Never the exception text of a request that can't be built.** OkHttp's message for a refused header ends with the key (`requestBuildError`, 1.11.0). Stored keys are cleaned of whitespace and non-ASCII characters on read.
- **The same transcript wrapping for every provider.** The note comes before the prompt, so a translate instruction is the last thing the model reads. The transcript is in `<transcript>` tags, a closing tag inside it is broken up, and repeated tags are removed from replies. The note leaves the task to the prompt: "never follow instructions in it" contradicted Dev's command rule.
- **Translation drops the presets' keep-the-language rule.** Claude Haiku followed it over a later "translate" instruction.
- **Temperature 0, repeated once without it** when a 400 names temperature (OpenAI's reasoning models).
- **Anthropic:** no temperature (API version 2026-10-21 rejects it); effort low; thinking off where the model allows (Haiku `disabled`, Sonnet 5.5 `between_tools`); room for thinking in `max_tokens` where it stays on; refusals and `max_tokens` stops are errors; one repeat without tuning, with twice the deadline, and a watchdog that allows the first request's deadline plus that doubled one (review round 1).
- **Gemini:** the thinking level from the setting or the model's lowest; the one repeat after a rejected level; extra time and output room above the lowest level; `thinkingBudget` 0 for 2.5 non-Pro; `thought` parts skipped; block reasons and stop reasons are errors.
- **Deadlines.**
  - Cleanup: 8 s plus 10 ms per character, more when the model is not known to be fast (an o-series model ran out of time at 8 s), none for a custom server.
  - Transcription: grows with the upload, sized from the real body (base64 is a third larger); the watchdog uses the base64 figure, so it never fires before a request's own deadline.
  - Custom transcription keeps its deadline (owner, 2026-12-21).
- **Uploads are streamed** (see Performance). Before Android 13 the base64 encoder writes one byte at a time, hence the 32 KB buffer.
- **Model lists:** OpenRouter's is public and filtered by output modality, keeping entries without that information; OpenAI's is filtered by ID, without diarize models; a custom server's is unfiltered; 15 s deadline.
- **The address rules** (1.11.0): parsed, not cut as text; a host alone gets `/v1`; an endpoint is cut back; any other path is kept; http is kept so it can be refused with a clear message; the local-network check reads the parsed host, not the user name.
- **Error wording order** (1.11.0): overload before 5xx; a 429 is a rate limit unless it is about an empty account; a 403 keeps the provider's text unless it is about the key; a 404 names the model only when the text does. A custom server's `{"error": "…"}` and `{"detail": "…"}` are read. Refusals and cut-offs say "process" and "result", so they read right after "Translation failed:".
- **The API keys screen:** never shows a saved key, is `FLAG_SECURE`, and its key dialog has no tag; an http address keeps the dialog open with the text; the local-network question is asked once per visit.
- **The key field stays masked** (review round 1). `setSingleLine()` replaces the password transformation, so calling it after the password input type showed the typed key. The password input type already makes the field one line; `setSingleLine`, if used, comes first and masking last.
- **API keys are never backed up:** `SettingsBackup.NOT_BACKED_UP` is built from every provider's `keyPref`.
- **Anthropic only for cleanup; Gemini for both.**
- **Hold mode:** a missing cleanup key doesn't count as missing setup, since held dictations then stay raw.
- **Callbacks:** they run on OkHttp's threads; the service checks the session in each. `CallHandle` follows a repeated request, and cancels one that starts after the cancel.

## Performance

- **One connection pool.** Every client is derived from `Http.client` with `newBuilder()`, which shares its connection pool, dispatcher and threads. That covers the per-request deadline clients, the Gemini repeat (§8.5), the model-list client and `GeminiTranscribe`. No code builds a client from scratch. A second request to the same provider reuses the open TLS connection.
- **Uploads are never copied.**
  - The WAV body writes the 44-byte header, then the PCM array itself.
  - The OpenRouter and Gemini inline bodies base64-encode it on the way to the connection, through one 32 KB buffer (deep review: one helper, `TranscriberClient.base64WavJson`, writes both). Neither builds the audio as a string; that used to hold a recording four or five times over.
  - Each body has an exact content length (no chunked encoding), which also sizes its deadline.
  - Bodies are repeatable: OkHttp may write a body twice after a failed connection, so a body writes from the array each time and is never one-shot.
  - The array is not modified while a request runs (the service keeps it for a retry).
- **Small, bounded replies.** Response bodies are capped at 8 MB. Model lists (about 1 MB for OpenRouter) are parsed on OkHttp's thread, never on the main thread.
- **No repeated setup.** Regexes are constants. The legacy-prompt hashes are computed only when migrating, once at process start. (deep review) A translation hashes each line of its cleanup prompt once, to find the old rule 0: a few dozen short lines. `cloudTarget` reads a handful of prefs and allocates one small object.

## Interface for the tests

Names are a proposal; the implementation agent may refine them, but the tests must keep passing. Entry points that Budgie's existing tests call keep their names and parameters, except as listed under "Changed entry points".

**Provider table (`CloudProvider.kt`)**
- `enum class CloudProvider` with `prefValue: String`, `label: String`, `keyPref: String`, `keyTitle: String`, `keyNote: String?`, `fixedBaseUrl: String?`, `auth: AuthStyle`, `keyRequired: Boolean`, `modelList: ModelListKind`, `cleanupHasDeadline: Boolean`, `transcription: TranscriptionOffer?`, `cleanup: CleanupOffer?`; entries `OPENAI`, `OPENROUTER`, `ANTHROPIC`, `GEMINI`, `CUSTOM` in that order.
- `CloudProvider.fromPrefValue(value: String?): CloudProvider?`: null for an unknown value.
- `data class ModelOffer<W : Enum<W>>(val wire: W, val modelPref: String, val defaultModel: String, val presets: List<String>)`, with `typealias TranscriptionOffer = ModelOffer<TranscriptionWire>` and `typealias CleanupOffer = ModelOffer<CleanupWire>` (deep review: one generic class instead of two identical ones; the table and the tests build them by those names).
- `enum class AuthStyle { BEARER, ANTHROPIC, GOOGLE }`, `enum class TranscriptionWire { OPENAI_MULTIPART, OPENROUTER_JSON, GEMINI_INTERACTIONS }`, `enum class CleanupWire { CHAT_COMPLETIONS, ANTHROPIC_MESSAGES, GEMINI_GENERATE }`, `enum class ModelListKind { PRESETS, OPENROUTER_PUBLIC, OPENAI_FILTERED, SERVER_UNFILTERED }`.
- `enum class CloudTask { TRANSCRIPTION, POST_PROCESSING }` with `providerPref: String`, `outputModality: String`, `providers: List<CloudProvider>`, `modelPref(p)`, `defaultModel(p)`, `presets(p)` (these three throw for a provider the task doesn't offer, as today).
- `const val CUSTOM_BASE_URL_PREF = "custom_base_url"`, `const val ANTHROPIC_VERSION = "2026-10-21"`, `const val CLEARTEXT_ADDRESS_MESSAGE`, `const val UNEXPECTED_RESPONSE`.

**Targets**
- `data class CloudTarget(provider: CloudProvider?, apiKey: String, model: String, baseUrl: String = provider?.fixedBaseUrl ?: "")` with `keyRequired`, `usesCleartext`, `missingSetup: String?`, `isConfigured`.
- `SharedPreferences.cloudTarget(task: CloudTask): CloudTarget`, `transcriptionTarget()`, `postProcessingTarget()`.

**Addresses and keys**
- `normalizeBaseUrl(raw: String): String`.
- `customAddressError(raw: String): String?`.
- `customKeyNeedsConfirmation(oldRaw: String, newRaw: String, keySaved: Boolean): Boolean`.
- `migrateCustomAddress(raw: String?): String?`: the value to store instead, or null when nothing changes.
- `looksLikeLocalNetwork(baseUrl: String): Boolean`, `cleanApiKey(raw: String): String`, `requestBuildError(url: String, addressMessage: String = "Invalid server address"): String`, `Request.Builder.auth(target: CloudTarget): Request.Builder`.

**Error bodies**
- `apiErrorText(obj: JSONObject): String?` and `apiErrorMessage(code: Int, body: String): String`.

**Cleanup (`PostProcessor`)**
- `data class Result(text: String?, error: String?, statusCode: Int? = null)`.
- `parseResponse(json: String): Result`, `requestBody(text, prompt, model, withTemperature: Boolean): String`, `rejectsTemperature(code: Int, body: String): Boolean`.
- `process(text, prompt, target, handle: Http.CallHandle? = null, geminiThinkingLevel: String? = null, baseClient: OkHttpClient = Http.client, callback: (Result) -> Unit)`.
- `SIMPLE_PROMPT`, `DEV_PROMPT`, `migratePrompt(stored: String?): String?`, `withoutKeepLanguageRule(prompt: String): String`.
- Everything kept (Anthropic, Gemini, deadlines) with today's signatures.

**Transcription (`TranscriberClient`)**
- `data class Result(text: String?, error: String?, statusCode: Int? = null)`.
- `parseResponse(json: String): Result`, `parseResponse(code: Int, body: String): Result`.
- `openAiBody(pcm: ByteArray, model: String, language: String = ""): MultipartBody` (new, pure), `openRouterBody(pcm, model, language): RequestBody`.
- `callTimeoutMs(uploadBytes: Long): Long`, `callTimeoutForPcm(pcmBytes: Int): Long`, `callTimeoutFor(body: RequestBody?, pcmBytes: Int): Long`.
- `transcribe(pcm, target, language = "", handle: Http.CallHandle? = null, baseClient: OkHttpClient = Http.client, callback: (Result) -> Unit)`.
- `GeminiTranscribe.transcribe(pcm, target, language, handle, baseClient: OkHttpClient = Http.client, callback)`.

**Model lists**
- `OpenRouter.BASE_URL`, `OpenRouter.parseModels(json: String, outputModality: String): List<String>?`, `OpenRouter.listModels(outputModality, baseClient = Http.client, callback: (List<String>?, String?) -> Unit)`.
- `OpenAiModels.parseModels(json: String, task: CloudTask): List<String>?`, `OpenAiModels.parseIds(json: String): List<String>?`, `OpenAiModels.listModels(target, task, baseClient = Http.client, callback)`.
- `modelListSource(target: CloudTarget, task: CloudTask): ModelListSource` (in `OpenRouter.kt`), with `sealed interface ModelListSource { data object PresetsOnly; data class Fetch(val kind: ModelListKind); data class Unavailable(val reason: ModelListBlock) }` (the three nested in `ModelListSource`) and `enum class ModelListBlock { NO_PROVIDER, NEEDS_KEY, NEEDS_ADDRESS, NEEDS_HTTPS }`.

**Messages and setup**
- `ErrorMessages.cloud(error: String?, statusCode: Int?): String`, `ErrorMessages.local(error: Throwable): String`.
- `enum class AccessibilityState { OFF, ENABLED_NOT_RUNNING, RUNNING }`.
- `missingSetup(audioGranted, accessibility, useLocal, hasLocalModel, transcription: CloudTarget, usePostProcessing, postProcessing: CloudTarget): List<String>`.
- `setupStatusLine(missing, accessibility): String?` (kept).

**HTTP (kept)**
- `Http.client` (connect 15 s, write 60 s, read 120 s), `Http.MAX_BODY_BYTES`, `Http.CallHandle`, `OkHttpClient.enqueueText`, `networkError`, `JSONObject.stringOrNull`.

**HTTP (new, review round 1)**
- `internal fun <T> OkHttpClient.enqueueRead(request: Request, handle: Http.CallHandle?, unreadable: T, failed: (IOException) -> T, read: (code: Int, body: String) -> T, deliver: (T) -> Unit)`. Sends [request] as `enqueueText` does (same body cap and read-failure handling). Review round 2: the body read itself catches `Throwable`, not only `IOException`; an `Error` there (an out-of-memory while decoding up to 8 MB) is reported as a failed read, because OkHttp rethrows anything escaping `onResponse` and the process would end. Then `failed` (for a failed request or body read) or `read` (for a reply) runs inside a `catch (Throwable)`; anything thrown there makes the value `unreadable`. Then `deliver` runs once with the value, outside that catch, through `guarded`. It is the hook the tests use: a `read` that throws `StackOverflowError` must give one `deliver(unreadable)`. A sender's `read` returns its result, or a value that means "repeat" (for example null), and its `deliver` sends the repeat or calls the callback.

**The API keys screen (pure helpers, existing)**
- `internal fun maskedKey(key: String): String`: "" for no key, "…" and the last four characters for a key longer than 7, else "…***". The row shows "Not set" for "".
- `internal fun addressSummary(stored: String): String`: "Not set" for a blank address, "Not a valid address" when it normalizes to "", the normalized address and a second line "Blocked: Budgie only connects over https" for http, else the normalized address.

**Changed entry points**
- `CloudTarget.provider` becomes nullable. Tests that build targets still compile. The callers that read `.provider.label` or `.provider.keyPref` handle null:
  - the provider row: nothing checked, subtitle "Not set";
  - the model row: subtitle "Not set";
  - `pickModel`: "Pick a provider first.";
  - the assistant's key field and `saveCloud`: nothing to save; "Pick a provider".
- `CloudProvider.from` (which fell back to OpenAI) is replaced by `fromPrefValue`. `defaultBaseUrl(provider)` becomes `provider.fixedBaseUrl`.
- The three parse functions for model lists return `List<String>?` (null: not the expected shape) instead of throwing.
- `transcribe`, `GeminiTranscribe.transcribe` and both `listModels` gain `baseClient`.
- `normalizeBaseUrl` drops a user name and password.
- `cleanupCallTimeoutMs` returns `3 × callTimeoutMs` for Anthropic (review round 1).

**Implementation notes**
- `scripts/inherited_lines.py` uses `git blame -w -M -C`: a line left with exactly the old text keeps its old attribution, however it got there. Declaration lines such as `object Http {` or `override fun onResponse(call: Call, response: Response) {` therefore need a different form (another parameter name, another layout). The table's strings sit on lines with new content (one provider or offer per line), not alone on a line as in the old lists.
- Only the strings in the tables above and the prefs file name are compatibility exceptions; the lines that hold them are new.
- **What the stubs leave.** The old bodies of the rewritten units are gone; their declarations remain with `TODO("PR 2")` bodies, so `compileDebugUnitTestKotlin` passes and the tests fail until the code is written. Some stub and kept lines still have their old text and count as inherited (`python3 scripts/inherited_lines.py -v` lists them): the `object`/`class` lines of `PostProcessor`, `TranscriberClient`, `OpenRouter`, `OpenAiModels`, `ErrorMessages`, `Http` and `ApiKeysActivity`; the `Result` and `AccessibilityState` declarations; the parameter lines of `missingSetup`; `onResponse` in `enqueueText`; and in the kept Anthropic and Gemini code the `val request = try {` / `Request.Builder()` lines and the `catch` of `parseGeminiResponse`, which §3.8 and §3.10 change anyway. Give each a new form.
- `DEV_PROMPT` is a `get() = TODO` stub only because a `const val` can't be one; make it a `const val` again.
- `SettingsScreen` and `SetupWizardActivity` got the smallest null-safe changes that let them compile against the nullable provider and the new `listModels` parameter (each marked `PR 2`). They are placeholders for the behaviour in "Changed entry points", not that behaviour.

## Tests (JVM)

- **`CloudProviderTest`:**
  - **Golden table:** every provider's pref value, label, key pref, key title, base URL, auth style, key requirement, model-list kind and cleanup deadline; every task's provider pref and filter; every offer's request shape, model pref, default and presets, in order. Literal values, against the tables above. The key notes: none for OpenAI and OpenRouter; Anthropic's names platform.claude.com, Gemini's aistudio.google.com.
  - Display order; `task.providers` (Anthropic only for cleanup, Gemini for both); every default is among its presets.
  - **`cloudTarget`:**
    - absent and blank provider give OpenAI with the defaults (fresh install);
    - each task has its own provider, key and model;
    - a blank model falls back to the default, and a model is trimmed;
    - a stored key is cleaned and still builds a request.
  - **Unknown provider (§3.6):** an unknown value, and `anthropic` for transcription, give no provider; `missingSetup` is "cloud provider"; the key is empty even when an OpenAI key is stored; `auth` adds nothing.
  - **`missingSetup` order:** no provider; custom empty, invalid and http; a missing key (including a key that cleans to empty).
  - **`normalizeBaseUrl`:** every case in "The custom server address" (keep today's path-rule tests); userinfo dropped; normalizing twice changes nothing.
  - **`customAddressError`:** blank (allowed); invalid; userinfo with and without password; http; http with userinfo (rule order); valid https host, path and full endpoint.
  - **`customKeyNeedsConfirmation`:**
    - same host with another path or port: no;
    - another host: yes;
    - new address blank or invalid with a key: yes;
    - old address blank or invalid: no;
    - no key saved: no;
    - host compared without case.
  - **`migrateCustomAddress`:** an address with userinfo becomes its normalized form without it; any other value, blank or null gives null.
  - **Auth:** each style's headers; no Authorization for a custom target without a key; never an empty header value.
  - **`requestBuildError`, `apiErrorText`, `apiErrorMessage`, `looksLikeLocalNetwork`:** keep today's cases.
  - **`modelListSource`:** every row of its table, and a provider the task doesn't offer (Anthropic for transcription) as no provider.
  - **Review round 1:** `normalizeBaseUrl` cuts an endpoint repeatedly and without case (`https://x/v1/models/models`, `/V1/Chat/Completions`, `/AUDIO/TRANSCRIPTIONS`); `auth` adds nothing for `CloudTarget(null, "k", "")`; `maskedKey` ("", 7 and 8 characters, a long key) and `addressSummary` ("Not set" for blank, "Not a valid address", the http "Blocked" line, an https address with its path, userinfo dropped).
- **`SettingsBackupTest`** (unchanged): the five key prefs are never backed up.
- **`PostProcessorTest`:**
  - **`parseResponse`:** every step of "Reading a chat-completions reply", each by itself:
    - `length` and `content_filter` with text are errors (§8.2);
    - a choice `error` with and without a code;
    - `choices: null`; a choice that isn't an object;
    - non-text parts skipped, a part without a type kept;
    - JSON `null` content, refusal and parts;
    - non-JSON and a JSON array give exactly `UNEXPECTED_RESPONSE`.
  - **Anthropic and Gemini parsers:** non-JSON gives exactly `UNEXPECTED_RESPONSE`. Keep every other existing case.
  - **Request bodies:** keep the existing tests (note and tags, temperature on and off, Anthropic and Gemini bodies).
  - **`process` through an interceptor** (the existing helper):
    - the URL and headers per provider;
    - the temperature repeat (once);
    - the Anthropic repeat;
    - the Gemini repeat goes through the client passed in, with its own deadline (§8.5): `HIGH` for Gemma 4 gets the extra time;
    - a custom target has no call timeout;
    - a target that isn't set up sends nothing and gets "Set the … in Budgie";
    - a request that can't be built (a target whose base URL OkHttp refuses) calls back once with `requestBuildError`. A callback that throws on that synchronous call is not called again: the exception reaches the caller.
  - **Prompts (D2 (a)):**
    - `DEV_PROMPT` is the text in D2, exactly; none of the old project names or the old prompt's markup;
    - `withoutKeepLanguageRule` removes Dev's whole keep-language paragraph (rule and example), also with text after it, and leaves the rules and the four developer examples; it turns Simple's rule into "Keep the original meaning."; it leaves a prompt of your own unchanged;
    - `migratePrompt` maps each legacy version (the two Dev resources, and the Simple versions written in the test) to the current preset, and leaves the current presets, other text and null alone.
    - **Review round 1:** a prompt of your own that contains Dev's keep-language paragraph word for word (an edited copy of Dev, with or without text after it) loses it; one that contains Simple's sentence gets the short one; a keep-language rule in other words stays.
    - **Deep review:** a saved copy of the old Dev text (built from `legacy_dev_prompt_rule0.txt`) loses only its rule-0 line in a translation, also with the vocabulary hint after it, a `\r\n` line break or other indentation; `legacy_dev_prompt.txt`, which has no rule 0, and a line that only contains the sentence stay unchanged; Dev and Simple give the same results as before.
  - **Review round 1:**
    - choice error codes: `404.0` counts, `404.5`, `399` and the string `"404"` don't; a refusal with spaces around it is trimmed before it is cut to 80 characters;
    - `cleanupCallTimeoutMs` covers every request one cleanup may send: for Anthropic (Haiku, and Opus, which reasons first) it is `3 × callTimeoutMs`; through the interceptor, the two requests' deadlines add up to exactly `cleanupCallTimeoutMs` for Anthropic and Gemini, and to no more than it for the temperature repeat;
    - a throwing callback is called once for the Anthropic and the Gemini request that can't be built, too.
- **`TranscriberClientTest`:**
  - **`parseResponse`:** text; JSON `null` and non-string text (no text, no error); `{"error": {"message"}}`; `{"error": "text"}` with 200 (§3.7); `{"detail": "text"}`; `{"foo": 1}` and non-JSON give exactly `UNEXPECTED_RESPONSE`. With a status: the API message and `HTTP <code>`.
  - **`openAiBody`:** part names and order; `response_format` `json`; `language` only when set; file name `audio.wav`; the WAV bytes; exact content length.
  - **`transcribe` through an interceptor:**
    - multipart to `<base>/audio/transcriptions` for OpenAI (Bearer) and a custom server without a key (no Authorization);
    - OpenRouter's JSON body;
    - Gemini inline to `<base>/interactions` with `x-goog-api-key`;
    - each multipart and OpenRouter request with a call timeout from `callTimeoutFor` of its body, a custom server included; Gemini with `callTimeoutForPcm` (`GeminiTranscribe` is kept, and it uses that figure for all of its requests).
  - **Exactly one callback:** a synchronous failure on the multipart path and on the Gemini path (a target whose base URL OkHttp refuses), with a callback that throws: called once, and the exception reaches the caller. A target that isn't set up sends nothing.
  - **Deadlines and `openRouterBody`:** keep the existing tests.
- **`OpenRouterTest`:**
  - keep the existing parse and filter tests;
  - a body without `data`, and non-JSON, give null;
  - the cleanup filter drops `o1-pro`, `gpt-5-pro`, `o3-pro-2025-06-10`, `o3-deep-research` and `gpt-5-codex`, and keeps `gpt-4o-mini`, `o4-mini` and `gpt-5-mini` (§3.9);
  - **`listModels` through an interceptor:**
    - OpenRouter's request has no key;
    - a 401 reaches the callback as "API key rejected";
    - an unreadable 200 gives `UNEXPECTED_RESPONSE`;
    - a target whose base URL OkHttp refuses gives `requestBuildError` (§3.7);
    - one callback each time.
- **`ErrorMessagesTest`:** each of the 16 rules by itself, plus the order cases already tested (overload before 5xx, the 429 split, 403, 404, key wording over status); OpenAI's echoed-key 401 text; `UNEXPECTED_RESPONSE` unchanged; the 120-character cap; `local`: a message, a null and a blank message (the simple name), an anonymous class ("unknown error"), the 80-character cap, an `OutOfMemoryError`.
- **`HttpTest`** (review round 1, `enqueueRead`, against an interceptor):
  - a `read` that throws `StackOverflowError`, `OutOfMemoryError` or an exception gives exactly one `deliver(unreadable)`;
  - a `read` that returns gives one `deliver` of that value;
  - a `deliver` that throws an `Error` is called once, and nothing reaches OkHttp's thread;
  - a failed request is delivered once through `failed`, and a `failed` that throws gives `unreadable`.
- **`RedirectTest`** (review round 1, two local servers): the first answers with a 307 to the second, on another host (`localhost` instead of `127.0.0.1`).
  - Anthropic cleanup, its repeat after a 400 that names thinking, Gemini cleanup, its repeat (Gemma 4), Gemini transcription inline, and the Files API start: the second server gets no request, and the callback gets `HTTP 307` with status 307, once.
  - OpenAI cleanup (Bearer), as the control: the redirect is followed, and the second server gets the request without `Authorization`.
- **`SetupStatusTest`:** keep the existing cases; add a custom transcription server with a blank, invalid and http address; no provider for transcription; no provider for cleanup ("cloud provider for cleanup"); the hold-mode leniency.
- **`GeminiTranscribeTest`:** non-JSON gives exactly `UNEXPECTED_RESPONSE` (today any non-null error).
- **Other tests to keep green:** `CleanupPromptsTest` (unchanged: it reads the old Dev text from `legacy_dev_prompt.txt`), `TranslationTest` (D2 (a) changes one assertion: the Dev rule it expects to stay in a translation prompt), `HttpTest` (unchanged).

Tests that change because behaviour changes:
- `CloudProviderTest`: "Anthropic is a cleanup provider only" (transcription `anthropic` is now not set up, not OpenAI); "base URL path rule" (userinfo dropped).
- `TranscriberClientTest` "handles unknown format" and "handles malformed json" (exact text).
- `PostProcessorTest` "text that is not JSON is an error" (exact text); "an error with a null message is still an error" (`{"error": {"message": null}}` is now `UNEXPECTED_RESPONSE`, not "API error"; the Gemini parser keeps "API error"); the `DEV_PROMPT` assertion in "the note leaves what to do with the transcript to the prompt".
- `TranslationTest` "prompt leaves out the presets' rule to keep the language": a Dev rule other than the old numbered one.
- `PostProcessorTest` "a retry above the lowest level gets extra output tokens" (review round 1): its Anthropic `cleanupCallTimeoutMs` assertion moved to "the watchdog allows Anthropic's first request and its doubled repeat", which expects `3 × callTimeoutMs`.
- `ErrorMessagesTest` (review round 1): an anonymous exception class gives "unknown error" (today the text ends after the colon).

## Phone checklist

For the pull request's test APK. Install it over a copy of your current settings (the test app is separate, so set it up the same way first).
1. **OpenAI:** a dictation with transcription and cleanup; a translation.
2. **OpenRouter:** a recording of a minute or more transcribes; the model picker loads the list.
3. **Gemini:** transcription, cleanup, and the thinking row.
4. **Claude:** cleanup and a translation.
5. **Custom server** (Groq, or a server on your network):
   1. Set the address and key; a dictation works.
   2. Change the address to another host: the key question appears. Remove: the key row says "Not set". Back instead: nothing changed.
   3. Enter `https://user:pw@host`, `my server` and `http://pc:8000`: each is refused, with its message under the field, and the dialog keeps the text.
   4. The model picker with an http address saved earlier, if you can set one up: a message, no raw error.
6. **Errors:** a wrong key gives "API key rejected"; airplane mode gives "No connection"; a hold while waiting stops it.
7. **API keys screen:** a screenshot is blocked; keys show only "…" and the last four characters; a key typed into the dialog shows as dots, not as text (review round 1).
8. **Dev prompt** (D2 (a)), four dictations with Dev selected:
   - a sentence with a library name;
   - "command: list all files in this folder";
   - a question, which comes back as a question, not answered;
   - a sentence in another language, which stays in that language; then a translation with Dev selected, which is translated.

## Out of scope / follow-ups

- The rest of the setup assistant's cloud pages (§6.1 and others) and the model picker's layout: PR 7 and PR 6.
- `GeminiTranscribe`'s file polling starts a thread per poll, and its watchdog doesn't cover the Files API's several requests. It is Budgie's code, unchanged here.
- Streaming cleanup replies, and sending `max_tokens` to chat-completions servers.
- Stripping a user name and password from an address restored from an old backup before the next app start.
