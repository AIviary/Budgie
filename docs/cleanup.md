# AI cleanup and translation

This file holds Simple cleanup, extra instructions, Gemini thinking, and translation rules. The short cleanup steps stay in [README.md](../README.md). Dictate actions stay in [using.md](using.md).

## Prompts

**AI cleanup → Cleanup prompt** opens the prompt list. Pick **Simple cleanup** (default), **Dev cleanup**, or a prompt you saved. You can keep several custom prompts and switch between them. The info button on a built-in prompt opens its full text. **Copy to your prompts** in that view puts the text in a custom prompt. Save then uses the custom prompt.

Transcription and cleanup pick providers separately. The main screen and the Translation screen both pick the cleanup and translation provider and model, including Gemini. A change on one screen changes the other.

## Simple cleanup

While Simple is selected, the screen shows a rewrite level and Simple switches. The level is labelled by how much the model may change the speaker's words:

- **Light:** corrections only. Otherwise keep the speaker's words.
- **Standard** (default): the Simple cleanup rules.
- **Polished:** Standard, plus clearer sentences. Cleanup still does not translate.

At every level, and in Dev, cleanup also repairs misheard words: a word or name that makes no sense in its sentence becomes the similar-sounding one that does, and missing letters are filled in. This has no switch. Words in your Vocabulary are tried first. A prompt you saved is sent as you wrote it, without this rule.

The switches default as follows: fix punctuation and capitalization; end questions with a question mark; drop a restart and keep intended repetition; keep only the correction; put lists of 3+ items on separate lines; remove filler words such as um, hmm, and like. Spoken punctuation words become marks only when dictated. That switch is off by default.

The level sets the base prompt. A switch still adds or drops its own rule, even when that rule conflicts with the level. View on Simple shows the composed text for the current level and switches.

## Extra instructions

**Extra instructions** sit on the same screen. Empty adds nothing. Otherwise Budgie adds the text after the selected prompt and the vocabulary hint.

Dev stays one preset. Switches and the rewrite level do not apply to Dev or to a custom prompt. Extra instructions may still append to Dev and to a custom prompt.

**Insert Simple cleanup** in the add or edit dialog copies the composed Simple text for the current level and switches. Later level or switch changes do not rewrite a saved custom prompt.

Dev cleanup turns "command mode …" into shell commands.

## Gemini thinking

**AI cleanup → Gemini thinking** sets how much a Gemini or Gemma model thinks before it answers. The row shows when Gemini is the cleanup and translation provider.

The default is the lowest level that model accepts: Minimal for `gemini-3.1-flash-lite`, `gemini-3.5-flash-lite` and the Gemma 4 models, and Low for `gemini-3.8-flash`. On Gemma 4, Minimal turns thinking off. The list offers only the levels the selected model accepts.

A typed model ID that is not in the list uses the lowest safe level. Budgie asks again with Low if the model rejects Minimal. An unknown family omits thinking. Medium and High wait longer for the answer (30 s more) and leave room for the thinking.

A picked level resets to the default when you change the model or the provider. The Translation screen has the same row.

## Cleanup timeout

If cleanup fails or exceeds 8 s plus 1 s per 100 characters, Budgie inserts the raw text. Custom servers keep their own timeouts.

## Translation

Pick up to 6 languages under **AI cleanup → Translation**. Hold the button until the ring is full, then slide onto a language.

Only languages Budgie can translate into are offered. Your own language is left out. Without a cleanup provider only English is offered. A multilingual Whisper model translates that dictation on the phone. An installed Whisper Base or Small does that work.

Without a provider and without such a model, picking English shows a message saying what is missing. The dictation goes on untranslated.

The cleanup and translation model translates when a provider is set. A cleanup and translation key is enough even if cleanup is **Never**.

When cleanup is **Always**, the arc also shows a crossed-out sparkle. Slide onto that chip to skip cleanup for that dictation. The next dictation uses Always again. Letting go on **+** or **⚙** drops the recording and opens languages or settings.

If translation fails, nothing is inserted. Tap to retry the translation.

Full policy: [PRIVACY.md](../PRIVACY.md).
