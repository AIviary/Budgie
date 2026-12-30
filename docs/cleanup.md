# AI cleanup and translation

This file holds cleanup styles, tones, extra instructions, Gemini thinking, and translation rules. The short cleanup steps stay in [README.md](../README.md). Dictate actions stay in [using.md](using.md).

## Results

AI cleanup and translation use a third-party model. The result can be incomplete, incorrect, or unexpected. Budgie sends instructions that aim to keep your meaning. The model may not follow those instructions. Review the text before you use it.

The setup assistant shows this warning on the AI cleanup page. The **Cleanup** screen shows it under **Clean up with AI**. The privacy policy has the longer form.

## Styles and tones

**Cleanup** sets what cleanup does. **Style** is how much Budgie changes:

- **Quick fix:** only errors: misheard words, typos and punctuation. Filler words stay.
- **Everyday** (default): your words, without filler words and slips. Things you list off become a list.
- **Polished:** also better grammar and smoother sentences.
- **Reworked:** says it better in new words and a new order. It cuts repetition and side comments, and keeps every point, name, number and request.
- **Compact:** cuts rambling, repeats and side comments. It keeps every request, name, number and date. **Compact length** is used when Compact is the style. **Short, natural sentences** cuts rambling and keeps full sentences, requests, names, numbers, and dates. **As few words as possible** cuts to a short note. Fragments are fine. It keeps requests, names, numbers, and dates.
- **Dev:** for coding: technical names, spoken symbols, and "command …" for a shell command.

**Tone** is how the result sounds. It goes with every style except Quick fix:

- **My tone** (default): however you were already talking.
- **Casual:** like a message to a friend.
- **Professional:** for a colleague or a client, polite and direct.
- **Formal:** no contractions or everyday expressions.

With Everyday and Dev, a tone replaces only the words that do not fit it. The tone stays when you change the style.

**Tap a style to open it.** Its page shows every setting it uses: **How much the words may change** (Keep my words, Better grammar and flow, Rewrite as written text, Short, natural sentences, As few words as possible), filler words, restarted phrases, corrections, punctuation, question marks, spoken punctuation, lists and technical terms. Keep my words changes only what the other settings name. Better grammar and flow fixes grammar and leaves nothing out. Rewrite as written text is what Reworked uses. The last two choices are the Compact lengths.

An example at the bottom changes with each setting. The example is written into the app. It is not a live AI result, and it does not show the tone.

## Your own styles

Change a setting of a built-in style and **Save as my own style** appears. Give it a name. The built-in style stays as it was. If you go back without saving, Budgie asks. **New style** in the list copies any style as a start.

A change to a style of your own counts at once. **Rename** and **Delete** are at the end of its page. Your styles show on the hot bar and in **App by app**, and each goes with every tone. The Custom style of older versions is now the first of them, with the name Custom.

Every style also repairs misheard words. A word or name that makes no sense in its sentence becomes the similar-sounding one that does. Missing letters are filled in. This has no switch. A Vocabulary term replaces only a listed heard spelling. Cleanup sees only the Vocabulary entries that appear in this dictation. Cleanup does not replace an unrelated word with a Vocabulary term. If cleanup still writes such a term, Budgie undoes that term and keeps the other cleanup edits. In a dictation of more than about 2,000 words, Budgie skips this check, and such a term stays.

Without a provider, Budgie still lists the styles. A pick then says that cleanup is not set up.

You can also save **your own prompts** on this screen. A saved prompt is sent as you wrote it, without the rule for misheard words and without a tone or the settings of a style. The info button on a style shows its prompt. **Copy to your prompts** there gives you a copy to edit. A copy does not follow later changes to the style.

Transcription and cleanup pick providers separately. **Speech to text** has the one for transcription. **Cleanup** has the one for cleanup and translation.

## Extra instructions

**Extra instructions** sit on the same screen. Empty adds nothing. Otherwise Budgie adds the text after the selected style or prompt.

## Gemini thinking

Budgie supports Gemini 3.1 and later only. Models older than Gemini 3.1 are unsupported.

**AI cleanup → Gemini thinking** sets how much a Gemini or Gemma model thinks before it answers. The row shows when Gemini is the cleanup and translation provider.

The default is the lowest level that model accepts: Minimal for `gemini-3.1-flash-lite`, `gemini-3.5-flash-lite` and the Gemma 4 models, and Low for `gemini-3.8-flash`. On Gemma 4, Minimal turns thinking off. The list offers only the levels the selected model accepts.

A typed model ID that is not in the list uses the lowest safe level. Budgie asks again with Low if the model rejects Minimal. An unknown family omits thinking. Medium and High wait longer for the answer (30 s more) and leave room for the thinking.

A picked level resets to the default when you change the model or the provider. The Translation screen has the same row.

## Cleanup timeout

If cleanup fails or exceeds 8 s plus 1 s per 100 characters, Budgie inserts the raw text. Custom servers keep their own timeouts.

## Translation

Pick up to 6 languages under **AI cleanup → Translation**. Hold the button until the ring is full, slide to **Language**, then toward the middle of the screen, then to a language. During a Floating button recording, hold the button to open the same hot bar. The recording menu has no **Add more**. A language pick then applies to this dictation only.

Only languages Budgie can translate into are offered. Your own language is left out. Without a cleanup provider only English is offered. A multilingual Whisper model translates that dictation on the phone. An installed Whisper Base or Small does that work. Whisper Small is more accurate than Base.

Without a provider and without such a model, picking English shows a message saying what is missing. The dictation goes on untranslated.

The cleanup and translation model translates when a provider is set. A cleanup and translation key is enough even if cleanup is **Never**.

With **As spoken**, or when cleanup is **Never**, the translation only fixes errors. Let go to start recording. Letting go on **Add more** or **Settings** opens languages or settings. Recording does not start.

If translation fails, nothing is inserted. Tap to retry the translation.

Full policy: [PRIVACY.md](../PRIVACY.md).
