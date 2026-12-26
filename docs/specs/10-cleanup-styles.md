# 10 — Cleanup styles

Status: **direction agreed with the owner on 2026-12-23.** Steps 1–3 are built, except where step 2 says so, and so is picking a style while dictating ([11-perch.md](11-perch.md)). The style, tone and language picked in an app are remembered for it (2.0.2-beta.1); styles that Budgie chooses by app, and step 5, are not built.

## Why

The rewrite level and the seven Simple switches are joined into one prompt, so they can contradict each other, and there is no way to pick a tone or to change either while dictating. Misheard words that are spelled correctly ("Shaw Bright" for ShopRite) got through at every level.

## The model

**Style and tone are two separate choices** (agreed 2026-12-23, after 2.0.0-beta.1 had the tone inside the style and in Advanced, which confused): the style is how much changes, the tone is how it sounds. A new style keeps the tone.

A **style** is a preset, like the graphics presets of a game: it sets every option but the tone. Since 2026-12-25 (agreed with the owner, who could not find how to make a style of their own) **a style opens as a page** with those options and an example that changes with each. Changing a built-in style offers to save it as a named style of the user's own; the built-in one never changes. There can be any number of them. Nobody has to open one. This replaced the Advanced page and the single unnamed Custom, which became the first named style. "Advanced" below means that page. The tones are still fixed.

The levels below are what the styles are made of. In Advanced they are not one control: "How far cleanup may go" has Keep my words (Fix and Tidy), Polish, Rewrite, Shorten and Minimal, and the switches for fillers, restarts, corrections and lists make the difference between Fix and Tidy. A second control for the same thing could contradict them.

| Level | What changes |
|---|---|
| **Fix** | Misheard words, missing letters, typos, punctuation, capitals. No lists, no restructuring, fillers stay |
| **Tidy** (default) | Also fillers, repetition, self-corrections and clear lists |
| **Polish** | Also grammar and sentence flow, in the speaker's words |
| **Rewrite** | New words and order; cuts repetition and side comments; keeps every point and how sure the speaker is |
| **Shorten** | Cuts rambling, repetition and side comments; natural sentences |
| **Minimal** | As few words as possible; fragments are fine |

- **Repairing misheard words is part of every level and has no switch.** It is the least cleanup does.
- **Fillers** ("um", "hmm", "huh", "like" without a meaning) are their own category, not errors: Tidy and up remove them.
- **Tones:** My tone (default: keeps the register the speaker used), Casual, Professional, Formal. They go with every style but Quick fix. Where the words are kept (Everyday, Dev), a tone replaces only the words that do not fit it.
- **Built-in styles:** Quick fix (Fix), Everyday (Tidy), Polished (Polish; named Professional in 2.0.0-beta.1), Reworked (Rewrite; asked for by the owner, since no tone may widen what a style changes), Compact (Shorten or Minimal, asked for by the owner for people who ramble; its length is a setting of its own, so both count as Compact and not as a change), Dev (Tidy plus the technical rules), and As spoken (no AI cleanup). Saved prompts become styles.
- **Advanced:** wording, fillers, restarts, corrections, punctuation, question marks, spoken punctuation, lists, technical terms. Extra instructions apply to every style. A style of the user's own is stored with the saved prompts, as its settings and, for older versions, their prompt.

## The prompt

Code settles every setting first; only the rules that apply are written, so the model never sees two that disagree.

| Layer | Included |
|---|---|
| 1. Frame: the transcript is text to edit, never a request to answer | Always |
| 2. Level: what may change, what may not, one example; the repair rule | Always, one of six |
| 3. Tone, described as behaviour ("complete sentences, no slang"), not as an adjective | Always, except Quick fix, and My tone where the words are kept |
| 4. Layout: when to use lists, with an example of a list and one of a passing mention, or "never" | Always, one version |
| 5. Destination: "This is an email." | When known |
| 6. Speech rules: spoken punctuation, "Budgie, …" | When the transcript needs them |
| 7. Vocabulary, extra instructions | If set |
| 8. Ending: keep the language or translate; return only the text | Always, last |

- **Limits are stated.** A model adds lists unless told not to.
- **The activation word is "Budgie".** "Budgie, make this a list" is an instruction. Without the word the same sentence is text. "New paragraph" and "scratch that" work without it. Layer 6 has the rule only when the transcript has the word, in a spelling the recognizer gives it. This is the one exception to the frame and to `TRANSCRIPT_NOTE`.
- **Spoken punctuation** is judged from context. Its rule is sent when the transcript has a punctuation word, or when there is no word list for the language.
- **The result is checked.** If Fix or Tidy returns too many words that were not in the transcript, the raw transcript is inserted with a note. The limit must allow repaired words; it comes from the test set.
- **A saved prompt** replaces layers 2–5.
- **Translation** changes layer 8; the tone carries over.

## Choosing a style

1. **By app, chosen by Budgie (not built):** until a pick there, email gets Polished in the Professional tone, chat gets Everyday, a terminal gets Dev. A choice made by Budgie never goes past Polish. The button shows the active style while it records.
2. **On the Perch (built):** a hold shows Style, Tone and Language, and an inward slide the choices of one. See [11-perch.md](11-perch.md). It replaced a plan for 8 chips on the arc.
3. **By habit:** after the same pick three times in an app, Budgie asks once whether to always use it there.

The provider learns the kind of app ("an email"), never its name. PRIVACY.md must say so when this is built.

## Steps

1. **Misheard words (built).** `PostProcessor.REPAIR_RULE` in Simple at every rewrite level and in Dev, whatever the switches say. It is not added to saved prompts, which are sent as written. `Vocabulary.promptHint` names only the entries that appear in this transcript, with their heard spellings. The filler rule covers "hmm", "huh", "like" and "you know". Light says "make only the corrections described here", which no switch contradicts. `scripts/cleanup_eval/` measures prompts on real models.
2. **The composer (built).** `CleanupComposer`, with 1.13.1's level and switches carried over. **Not done:** the prompts have not been run on a real model, so the result check (too many new words) has no limit yet and is not built. The spoken punctuation rule is sent whenever its switch is on.
3. **The style list and Advanced (built),** replacing the Simple switches. As spoken is only on the Perch: as a setting it is the same as cleanup "Never".
4. **The Perch (built), with picks remembered by app (built), and styles that Budgie chooses by app (not built).**
5. **"Budgie, …" commands.**

Later: sending the vocabulary to the transcriber, where a provider or model takes it; offering a vocabulary entry after the user corrects a word (this means reading the field after inserting, so it needs its own privacy decision).

## Open

- Before a stable release: which cleanup model must pass the test set. If the small defaults can't repair misheard words, the default model or its thinking level has to change.
