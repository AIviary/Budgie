# Building Budgie

This file holds the build-from-source steps, the test commands, CI APK details, and the signed release build. Google Play steps are in [docs/play-release.md](docs/play-release.md). User install steps stay in [README.md](README.md). Architecture lives in [docs/architecture/](docs/architecture/). [CLAUDE.md](CLAUDE.md) holds the short map. F-Droid tag and rebuild checks stay in [docs/fdroid-release.md](docs/fdroid-release.md). Beta tags are in [docs/beta-release.md](docs/beta-release.md).

## Requirements

- JDK 17
- Android SDK with platform 37
- NDK r27c (`27.2.12479018`)
- CMake 3.31.6 exactly (pinned in `app/build.gradle.kts`)

Set `ANDROID_HOME`, or put `sdk.dir` in `local.properties`. On macOS the Makefile defaults `JAVA_HOME` and `ANDROID_HOME` to the Homebrew and Android Studio paths.

## Clone

```bash
git clone --recurse-submodules https://github.com/AIviary/Budgie.git && cd Budgie
```

If the repository is already cloned, run `git submodule update --init --recursive` before the build. The native build needs the twelve pinned submodules under `third_party/`.

## Build

```bash
make build
```

The debug APK is `app/build/outputs/apk/foss/debug/app-foss-debug.apk`. With a phone on ADB, `make adb-install` builds and installs it. That path skips the restricted-settings prompt.

## Flavors

The app has two published product flavors with the same `applicationId`, and a developer build:

- `foss`: the GitHub release and F-Droid. It has no Google Play, Play services or Firebase library. Each `foss` build runs `checkFossDependencies`, which fails when a `com.google.android.play`, `com.google.android.gms` or `com.google.firebase` module gets into `foss`.
- `play`: Google Play. It adds Play's In-App Updates library (`com.google.android.play:app-update-ktx`).
- `lab`: Budgie Lab, which saves every dictation for study. It has its own `applicationId` and is never published. See [docs/lab.md](docs/lab.md).

Gradle task names contain the flavor: `assembleFossDebug`, `assembleFossRelease`, `testFossDebugUnitTest`, `testPlayDebugUnitTest`, `lintPlayDebug`, `bundlePlayRelease`. A task without a flavor, such as `assembleDebug`, builds every flavor. The flavors share one native build for each build type, because their CMake settings are the same.

## Native libraries

Gradle builds the sherpa-onnx v2.0.4 JNI library from the pinned submodules under `third_party/`. Gradle takes ONNX Runtime 1.32.0 from Maven Central (`com.microsoft.onnxruntime:onnxruntime-android`). The task `extractOnnxRuntime` unpacks the AAR headers and the arm64-v8a library before CMake runs.

## Commands

```bash
make build             # foss debug APK
make build-lab         # Budgie Lab debug APK
make test              # unit tests of every flavor
make integration-test MODELS=/dir WAV=en.wav [WAV_DE=de.wav] [WAVS_SENSE_VOICE=/dir] [DOWNLOAD=1]
make adb-install       # build + install via ADB
make clean
python3 scripts/inherited_lines.py           # list inherited lines
python3 scripts/inherited_lines.py --check   # fail if any inherited line remains
```

`make integration-test` runs every catalog model through the desktop sherpa-onnx JNI on Linux x64. That desktop build uses sherpa-onnx's own ONNX Runtime. The APK uses Maven Central ONNX Runtime 1.32.0. See [docs/build.md](docs/build.md).

After changing a built-in cleanup prompt, run `BUDGIE_WRITE_EVAL_PROMPTS=1 ./gradlew testFossDebugUnitTest --tests '*CleanupEvalPromptsTest'`, then `python3 scripts/cleanup_eval/run.py --provider gemini` (or `openai`, `anthropic`, `openrouter`). It sends made-up dictations to the provider and counts errors fixed and good text damaged. It needs that provider's API key, for example in `GEMINI_API_KEY`.

`DOWNLOAD=1` also downloads Moonshine Tiny and Parakeet 110M for real through `ModelDownloader`, with one connection cut in each, and checks they install and transcribe. It needs the network, about 230 MB.

`python3 scripts/inherited_lines.py --check` needs the full git history. It fails on any line that `git blame` attributes to Phone Whisper or evilknivel/phone-whisper, unless `scripts/inherited_allowlist.txt` lists that line. Write contributions fresh. Do not copy code from those projects or their forks.

## Signed release APK

A signed release APK needs your own keystore:

```bash
RELEASE_KEYSTORE_FILE=/path/to/release.keystore RELEASE_KEYSTORE_PASSWORD=... \
RELEASE_KEY_ALIAS=... RELEASE_KEY_PASSWORD=... ./gradlew assembleFossRelease
# → app/build/outputs/apk/foss/release/app-foss-release.apk
```

`foss` release builds are reproducible: two clean builds from the same commit produce a byte-identical APK, so F-Droid can verify the published binary. The `play` bundle does not have to be reproducible, because Play signs it again.

The same variables sign the `play` App Bundle:

```bash
RELEASE_KEYSTORE_FILE=/path/to/upload.keystore RELEASE_KEYSTORE_PASSWORD=... \
RELEASE_KEY_ALIAS=... RELEASE_KEY_PASSWORD=... ./gradlew bundlePlayRelease
# → app/build/outputs/bundle/playRelease/app-play-release.aab
```

## Store listing files

Store listing text, the 512×512 icon, phone screenshots and the changelog for each `versionCode` live in `fastlane/metadata/android/en-US/`. For a new release, add `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt`. Use the integer `versionCode`, not `versionName`. Keep that file at most 500 characters. [docs/fdroid-release.md](docs/fdroid-release.md) describes the clean-tree tag and the APK check against an F-Droid rebuild. [docs/beta-release.md](docs/beta-release.md) describes a beta tag on `main`.

The README's `docs/images/demo.gif` is drawn by `scripts/demo_gif/render.py`, not recorded. Its texts, icons, colors and model list come from the app's sources. Render it again when a screen it shows changes; the setup is at the top of the script.

## CI APKs

GitHub Actions keeps APKs for 7 days.

- CI APKs are `foss` builds. CI builds no `play` APK or bundle. It runs the `play` unit tests, a `play` compile and `play` Lint.
- A push to `main` uploads `budgie-<version>-debug-<commit>.apk` and `budgie-<version>-release-<commit>.apk`.
- A pull request uploads `budgie-<version>-debug-<commit>.apk` and `budgie-<version>-test-<commit>.apk`.
- Install the `test` file from a pull request. That file is the smaller build. It is not debuggable.
- About on a phone shows the commit after you install one.

When the `DEBUG_*` secrets exist, CI signs debug APKs and pull request test APKs with one debug key. Later CI APKs with that key install over earlier ones. If those secrets are absent, each CI job still builds with a new debug key. The release key never signs debug or pull request APKs.

The `main` app ID is `io.github.oorgalorg.budgie`. A pull request APK uses `io.github.oorgalorg.budgie.test`, the launcher name Budgie Test, and a launcher icon with teal background `#0E6B6B` and coral accent `#FF7A59`. The same name and icon appear in Android keyboard settings. The keyboard switcher under the keyboard keeps the white parrot. The store app keeps the navy `#0F1E34` and yellow `#FDC42C` icon. That test app installs beside `main` or a GitHub Release. Run setup on the test app. Download models again. Turn its accessibility service on. If two buttons appear, turn one service off. Budgie installs next to Phone Whisper. If Phone Whisper is installed, turn off its accessibility service.

CI runs unit tests, debug and release builds, and Android Lint on pull requests and on pushes to `main`. A second job, `inherited-lines`, runs `python3 scripts/inherited_lines.py --check` on those events and on pushes to `beta`. A third job, `integration-test`, runs `make integration-test` with all seven catalog models, `en.wav` and `de.wav`. It uses a standard Linux runner. It caches the JNI tarball, the model files and the WAVs. It does not set `DOWNLOAD=1`. It runs on every push to `main`, including a pull request merge. On a pull request it runs only when a changed path can affect local transcription, the catalog, sherpa-onnx, the desktop JNI pin, or this job. Any other pull request reports check `integration-test` as success and skips the tests. A push to `beta` runs only the inherited-lines check. The build job and the integration-test job skip those pushes, so nothing is signed or cached for them. A `main` APK is named with the version, debug or release, and the commit. A pull request install APK is named with the version, `test`, and the commit. A documentation-only pull request reports required check `build` as success and skips the Gradle build. The same pull request reports check `integration-test` as success and skips the tests. A pull request that changes any other path runs the full build. A documentation-only push to `main` still skips CI. CodeQL skips a documentation-only pull request and a documentation-only push to `main`. A change that touches any other path runs every CodeQL language scan, including C++. The C++ scan drops results under `third_party/` before upload. A `v*` tag, or **Run workflow** on the Release workflow, builds a signed GitHub release with the `foss` APK. The same job builds the `play` App Bundle and keeps it as a workflow artifact only. See [`.github/workflows/release.yml`](.github/workflows/release.yml) for release signing secrets, and [docs/play-release.md](docs/play-release.md) for the Play upload key. Debug signing secrets are `DEBUG_KEYSTORE_BASE64`, `DEBUG_KEYSTORE_PASSWORD`, `DEBUG_KEY_ALIAS`, and `DEBUG_KEY_PASSWORD`.

Merge pull requests with a merge commit, never squash. Merge the base branch into the pull request first, so the merge tree is the pull request's own. A squash, or a merge whose tree differs, can give rewritten lines back to the old commits in `git blame`. See [CONTRIBUTING.md](CONTRIBUTING.md).

Architecture: [docs/architecture/](docs/architecture/). Changes: [CHANGELOG.md](CHANGELOG.md). Help: [CONTRIBUTING.md](CONTRIBUTING.md).
