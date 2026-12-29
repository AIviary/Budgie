# Contributing

Thanks for helping with Budgie! Bug reports, ideas, translations and code are all welcome.

## Reporting bugs and ideas

Open an issue at [github.com/AIviary/Budgie/issues](https://github.com/AIviary/Budgie/issues). For bugs, please include your phone model, Android version, the app version (shown under **About** in the settings), the app you dictated into, and what the button and its message showed.

## Translations

**Help wanted!** The app's interface is English only so far. I would love to offer it in German, Spanish, French, and any other language people speak into it.

The texts are still written directly in the Kotlin code, so there are two ways to help:

1. **Android developers**: move the user-visible texts from the Kotlin files (mainly `MainActivity`, `SetupWizardActivity`, the other `*Activity` files, `Prefs.kt`, `ErrorMessages.kt` and the messages in `WhisperAccessibilityService`) into `app/src/main/res/values/strings.xml` and use `getString(R.string.…)`. Small pull requests per screen are perfect.
2. **Translators**: once a screen's texts are in `strings.xml`, add `app/src/main/res/values-<language>/strings.xml` (for example `values-de/strings.xml`) with the translations. No coding needed; you can do it directly in the GitHub web editor. Until then, you can comment on the issue for your language.

Please keep model names, provider names and technical terms like "API key" recognizable, and keep placeholders such as `%1$s` unchanged.

## Code

Budgie supports Gemini 3.1 and later only. Models older than Gemini 3.1 are unsupported. This includes Gemini 2.5 Flash and `gemini-2.5-flash-lite`. Do not add, test, document, or review work for Gemini models older than 3.1. Ignore mentions of those older models unless the task is to remove them.

- Clone with submodules: `git clone --recurse-submodules https://github.com/AIviary/Budgie.git`. An existing clone needs `git submodule update --init --recursive`.
- Build and test: see [BUILDING.md](BUILDING.md). Use `make build` and `make test`. [CLAUDE.md](CLAUDE.md) holds the conventions and a short architecture map. The architecture text is in [docs/architecture/](docs/architecture/).
- After changes to local transcription, the model catalog or the sherpa-onnx version, run `make integration-test` (see [BUILDING.md](BUILDING.md) and [docs/build.md](docs/build.md)).
- Keep pull requests focused, add unit tests for logic that can run on the JVM, and update README.md, PRIVACY.md and CHANGELOG.md when behavior changes. Keep README.md short: install, setup, use, then tables for models and settings. Put dictate extras in docs/using.md, cleanup rules in docs/cleanup.md, settings and Keep running notes in docs/settings.md, the build steps in BUILDING.md, architecture in docs/architecture/ and version notes in CHANGELOG.md.
- Keep a built-in cleanup prompt short: one job per line, one example where a pattern is needed, no lectures. Keep the exact keep-language sentences. Put real newline characters in the list example.
- To publish a beta, follow [docs/beta-release.md](docs/beta-release.md). Tag `main`. Do not publish from a moving `beta` branch.
- `PRIVACY.md` must stay in sync with what the app sends over the network.

Budgie started as a fork of Phone Whisper and evilknivel/phone-whisper, and their code has since been rewritten. CI checks that none of it comes back: `python3 scripts/inherited_lines.py --check` (needs the full git history) fails on any line that `git blame` attributes to those projects. Write contributions fresh; don't copy code from those projects or their forks. The allowlist (`scripts/inherited_allowlist.txt`) holds only strings kept for compatibility, such as the prefs file name and the service's class name, never code to make the check pass. The script and the allowlist belong to the owner (`.github/CODEOWNERS`): a pull request that changes them needs the owner's review where the branch rule asks for code owners. Pull requests are merged with a merge commit, never squashed, and only after the base branch was merged into them, so the merge's tree is the pull request's own: otherwise `git blame` can hand rewritten lines back to the old commits.

By contributing you agree that your contribution is licensed under the [Apache License 2.0](LICENSE).
