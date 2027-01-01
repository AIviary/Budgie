# F-Droid release checks

When a release from `main` is due, use `scripts/prepare_release.py`. Do not bump the version by hand.

This file tells how to run that script, and how to verify the published APK against a rebuild. It does not submit the app to F-Droid. A beta uses the same script. Follow [docs/beta-release.md](beta-release.md) for a beta.

The version of a tree is `versionName` and `versionCode` in `app/build.gradle.kts`.

## Clone

The native build reads pinned git submodules under `third_party/`. Clone with those submodules:

```bash
git clone --recurse-submodules https://github.com/AIviary/Budgie.git
cd Budgie
```

If the clone already exists, fetch the submodules:

```bash
git submodule update --init --recursive
```

`git submodule status` must list twelve paths. Each line must start with a space. A leading `-` means the submodule is missing. A leading `+` means the checkout is not the pinned commit.

The pins are:

- `third_party/sherpa-onnx` at `4d40f91` (v2.0.4)
- the other eleven FetchContent libraries at the commits in the git index (`git submodule status` prints them)

ONNX Runtime comes from Maven Central as `com.microsoft.onnxruntime:onnxruntime-android:1.32.0`. F-Droid allows prebuilt FLOSS libraries from Maven Central. The build extracts that AAR and copies `libonnxruntime.so` once. It does not build ONNX Runtime from source. The native build needs NDK `27.2.12479018` (r27c), CMake 3.31.6 exactly (pinned in `app/build.gradle.kts`), JDK 17, and Android platform 37.

## Build flavor

Budgie has two product flavors with the same `applicationId`. F-Droid and the GitHub release use `foss`. Google Play uses `play`, which [play-release.md](play-release.md) describes.

The `foss` flavor has no Google Play, Play services or Firebase library. Each `foss` build runs `checkFossDependencies`. That task fails when the `foss` runtime classpath contains a `com.google.android.play`, `com.google.android.gms` or `com.google.firebase` module.

F-Droid does not list Budgie now. The `fdroiddata` merge request [!63325](https://gitlab.com/fdroid/fdroiddata/-/merge_requests/63325) was closed on December 21, 2026, without a merge. When a recipe goes to `fdroiddata` again, it must build the `foss` flavor. Without that, the build makes both flavors and the APK path changes, so the build fails or takes the wrong APK. Put these lines in each `Builds` entry:

```yaml
    gradle:
      - foss
```

The `foss` release APK is `app/build/outputs/apk/foss/release/app-foss-release.apk`. The recipe lives in the `fdroiddata` repository, not in this repository.

## Fastlane changelog for a new version

F-Droid reads store text from `fastlane/metadata/android/en-US/`. For every new `versionCode`, add one changelog file:

```text
fastlane/metadata/android/en-US/changelogs/<versionCode>.txt
```

Rules:

1. Use the integer `versionCode` from `app/build.gradle.kts`. Do not use `versionName`. Do not pad the number.
2. Write plain text. Keep the file at most 500 characters.
3. Copy the user-visible items from the matching `CHANGELOG.md` section.
4. Keep `short_description.txt` at most 80 characters and `full_description.txt` at most 4000 characters.
5. Keep `images/icon.png` at 512×512. Keep phone screenshots in `images/phoneScreenshots/`.

Example for `versionCode` 37:

```text
fastlane/metadata/android/en-US/changelogs/37.txt
```

Each release uses the next `versionCode`. Add `changelogs/<that-code>.txt` in the same commit that bumps `versionCode`. The release workflow fails when the file is missing or longer than 500 characters.

## Run the release script

When a release from `main` is due, run this script. The script writes the version bump, the changelog, and the Fastlane file. Then it commits those files and opens a pull request.

1. Start from the current `main` with its submodules.

```bash
git checkout main
git pull origin main
git fetch origin --tags
git submodule update --init --recursive
```

2. Confirm that the tree is clean.

```bash
git status --porcelain
git submodule status
```

`git status --porcelain` must print nothing. Each `git submodule status` line must start with a space. If a `third_party/` path is dirty, restore it with `git submodule foreach --recursive git restore .`, then run `git submodule update --init --recursive` again.

3. Run the release script.

```bash
python3 scripts/prepare_release.py
```

The current branch must be `main`, at the same commit as `origin/main`. The script prints the current `versionName`, `versionCode`, and tags. A cloud agent uses `--cloud-agent` and then follows [beta-release.md](beta-release.md).

4. Pick one numbered choice. The script prints the exact `versionName` for each choice:

- next patch
- next minor
- next major
- next beta of the next patch line
- next beta of the next minor line
- next beta number, when the current `versionName` is already a beta

Do not type a free version. The script sets `versionCode` to one more than the highest `versionCode` on `main` and in the released tags. Pass `--choice` with a printed number or key when stdin is not a terminal.

5. The script writes the release files. It renames the Unreleased section in `CHANGELOG.md` to `## <versionName> – <date>`. It accepts `## Unreleased` and `## [Unreleased]`. For a beta it adds `This is a beta of <x.y.z>.` when that line is missing. It writes `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt` from the Unreleased items. If that text is longer than 500 characters, the script stops and writes nothing. Run it again with a short text of your own: `python3 scripts/prepare_release.py --notes "..."`.

6. The script commits those files on `release/<versionName>` and opens a pull request against `main`. It does not request a review. If `gh` cannot open the pull request, the script prints the commands for the developer.

7. The script polls the pull request checks every 60 seconds. If CI fails, the script prints that a re-run can still pass. It keeps polling every 60 seconds. It does not merge. It does not tag.

8. If a later check run goes pending and then passes, the script continues. If CI passes, the script asks you to confirm the release. Type `yes` to continue. A yes merges the pull request with a merge commit, then creates and pushes tag `v<versionName>`. Any other answer stops the script. It does not merge. It does not tag.

If the first run already stopped, and `release/<versionName>` already exists, resume the open pull request:

```bash
python3 scripts/prepare_release.py --resume <versionName>
```

Resume waits for CI the same way. Then it asks for `yes` before merge and tag. Resume does not create a second release branch. Resume does not create a second pull request.

`.github/workflows/release.yml` refuses a tag that does not match `versionName`. The tag workflow still runs the unit tests and the release build.

To inspect the plan without writes:

```bash
python3 scripts/prepare_release.py --dry-run
```

To test the version choices:

```bash
python3 scripts/prepare_release.py --self-check
```

## Tag from a clean tree

`--resume` creates and pushes the tag after CI passes and you type `yes`. Use this section only when that command cannot push the tag.

Tag only when the release commit is on `main`. Do not tag a dirty tree or a checkout that lacks the submodules.

1. Check out `main` and update the submodules.

```bash
git checkout main
git pull origin main
git submodule update --init --recursive
```

2. Confirm that the tree is clean and that `HEAD` is the release commit.

```bash
git status --porcelain
git submodule status
git log -1 --oneline
```

`git status --porcelain` must print nothing. Each `git submodule status` line must start with a space.

3. Create an annotated tag that matches `versionName`, then push the tag.

```bash
git tag -a v<versionName> -m "Budgie <versionName>"
git push origin v<versionName>
```

You can also use **Run workflow** instead of the tag push: see [beta-release.md](beta-release.md#run-workflow-button). That tag is not annotated.

The release workflow checks that the tag matches `versionName`, builds the signed `foss` APK and attaches `budgie-v<versionName>.apk` to the GitHub release. Every release is signed with the same key (the `RELEASE_*` secrets), so it installs over the previous one. Changes to APK signing or alignment are not part of a release: they affect the comparison with the F-Droid rebuild, so make them as a change of their own and repeat the checks below.

## Verify two local release builds

A reproducible release must give the same APK bytes from the same commit, the same JDK, and the same NDK.

1. Start from a clean tree and the pinned submodules.
2. Build the release APK twice. Clean between the builds.

```bash
./gradlew clean
rm -rf app/.cxx app/build
./gradlew assembleFossRelease
cp app/build/outputs/apk/foss/release/app-foss-release.apk /tmp/budgie-build1.apk

./gradlew clean
rm -rf app/.cxx app/build
./gradlew assembleFossRelease
cp app/build/outputs/apk/foss/release/app-foss-release.apk /tmp/budgie-build2.apk
```

3. Compare the APK entries. `diffoscope` can compare the two files. A byte comparison of each ZIP entry is enough when `diffoscope` is absent.

The two APKs must match. The APK must not contain `assets/dexopt/baseline.prof` or a dependency metadata block.

`META-INF/version-control-info.textproto` stays in the APK. It stores the git revision of the commit. Two builds from the same commit keep the same revision.

## Verify the GitHub APK against an F-Droid rebuild

F-Droid rebuilds the tagged source. It then copies the signature from the published APK onto the rebuild and checks that the result verifies. See [F-Droid reproducible builds](https://f-droid.org/docs/Reproducible_Builds/).

The published file is:

```text
https://github.com/AIviary/Budgie/releases/download/v<versionName>/budgie-v<versionName>.apk
```

Use the same tag, the same submodules, NDK `27.2.12479018`, and JDK 17 for the rebuild. Build the `foss` flavor (`./gradlew assembleFossRelease`).

1. Download the published APK.
2. Rebuild from the tag.
3. Compare the published APK with the rebuild.

If the rebuild is unsigned:

```bash
apksigcopier compare --unsigned budgie-v<versionName>.apk rebuilt-unsigned.apk
```

If both APKs are signed, including a local rebuild that Gradle signed with the debug key:

```bash
apksigcopier compare budgie-v<versionName>.apk app/build/outputs/apk/foss/release/app-foss-release.apk
```

`apksigcopier compare` needs `apksigner` from the Android SDK build-tools. A match means the APK contents are the same. The signatures may differ.

If the compare fails, run `diffoscope` on the two APKs and inspect native libraries, `vcsInfo`, and ZIP metadata. Find the cause there before you change signing or alignment.

A local rebuild does not replace the F-Droid build. F-Droid uses its own recipe, `Binaries` URL, and `AllowedAPKSigningKeys` value after the app is submitted. This repository does not submit that recipe.
