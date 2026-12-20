# F-Droid release checks

This file describes how to tag the next Budgie release from a clean tree, and how to verify the published APK against a rebuild. It does not submit the app to F-Droid.

The current tree is `versionName` 1.10.0 and `versionCode` 37. Do not bump those values in this document. Do not create a tag from this file.

## Clone

The native build reads pinned git submodules under `third_party/`. Clone with those submodules:

```bash
git clone --recurse-submodules https://github.com/Oorgalorg/Budgie.git
cd Budgie
```

If the clone already exists, fetch the submodules:

```bash
git submodule update --init --recursive
```

`git submodule status` must list nine paths. Each line must start with a space. A leading `-` means the submodule is missing. A leading `+` means the checkout is not the pinned commit.

The pins on this setup are:

- `third_party/sherpa-onnx` at `11afbd0` (v1.13.8)
- the other eight FetchContent libraries at the commits in `.gitmodules` and the git index

ONNX Runtime comes from Maven Central as `com.microsoft.onnxruntime:onnxruntime-android:1.28.0`. F-Droid allows prebuilt FLOSS libraries from Maven Central. The build extracts that AAR and copies `libonnxruntime.so` once. It does not build ONNX Runtime from source. The native build needs NDK `27.2.12479018` (r27c), CMake 3.22.1 exactly (pinned in `app/build.gradle.kts`), JDK 17, and Android platform 37.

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

Example for the current release (`versionCode` 37):

```text
fastlane/metadata/android/en-US/changelogs/37.txt
```

The next release must use the next `versionCode`. Add `changelogs/<that-code>.txt` in the same commit that bumps `versionCode`.

## Tag the next release from a clean tree

Do these steps only after the release commit is on `main`. Do not tag a dirty tree. Do not tag a commit that lacks the submodules.

1. Check out `main` and update the submodules.

```bash
git checkout main
git pull origin main
git submodule update --init --recursive
```

2. Confirm that the tree is clean.

```bash
git status --porcelain
git submodule status
```

`git status --porcelain` must print nothing. Each `git submodule status` line must start with a space.

3. Bump `versionCode` and `versionName` in `app/build.gradle.kts`. The tag name must be `v` plus the new `versionName`. `.github/workflows/release.yml` refuses a tag that does not match.

4. Rename the `## Unreleased` section in `CHANGELOG.md` to `## <versionName> – <date>`. Add user-visible changes only.

5. Add `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt` for the new `versionCode`.

6. Run the unit tests and the release build from that clean tree.

```bash
./gradlew testDebugUnitTest assembleRelease
```

On a machine with `make`, `make test` runs the same unit tests.

7. Commit the version bump, the changelog, and the Fastlane file.

8. Create an annotated tag that matches `versionName`, then push the commit and the tag.

```bash
git tag -a v<versionName> -m "Budgie <versionName>"
git push origin main
git push origin v<versionName>
```

The release workflow builds the signed APK, checks that the tag matches `versionName`, and attaches `budgie-v<versionName>.apk` to the GitHub release. Keep the existing release signing key and the `RELEASE_*` secrets. Do not change APK signing or alignment in this process.

## Verify two local release builds

A reproducible release must give the same APK bytes from the same commit, the same JDK, and the same NDK.

1. Start from a clean tree and the pinned submodules.
2. Build the release APK twice. Clean between the builds.

```bash
./gradlew clean
rm -rf app/.cxx app/build
./gradlew assembleRelease
cp app/build/outputs/apk/release/app-release.apk /tmp/budgie-build1.apk

./gradlew clean
rm -rf app/.cxx app/build
./gradlew assembleRelease
cp app/build/outputs/apk/release/app-release.apk /tmp/budgie-build2.apk
```

3. Compare the APK entries. `diffoscope` can compare the two files. A byte comparison of each ZIP entry is enough when `diffoscope` is absent.

The two APKs must match. The APK must not contain `assets/dexopt/baseline.prof` or a dependency metadata block.

`META-INF/version-control-info.textproto` stays in the APK. It stores the git revision of the commit. Two builds from the same commit keep the same revision.

## Verify the GitHub APK against an F-Droid rebuild

F-Droid rebuilds the tagged source. It then copies the signature from the published APK onto the rebuild and checks that the result verifies. See [F-Droid reproducible builds](https://f-droid.org/docs/Reproducible_Builds/).

The published file is:

```text
https://github.com/Oorgalorg/Budgie/releases/download/v<versionName>/budgie-v<versionName>.apk
```

Use the same tag, the same submodules, NDK `27.2.12479018`, and JDK 17 for the rebuild.

1. Download the published APK.
2. Rebuild from the tag.
3. Compare the published APK with the rebuild.

If the rebuild is unsigned:

```bash
apksigcopier compare --unsigned budgie-v<versionName>.apk rebuilt-unsigned.apk
```

If both APKs are signed, including a local rebuild that Gradle signed with the debug key:

```bash
apksigcopier compare budgie-v<versionName>.apk app/build/outputs/apk/release/app-release.apk
```

`apksigcopier compare` needs `apksigner` from the Android SDK build-tools. A match means the APK contents are the same. The signatures may differ.

If the compare fails, run `diffoscope` on the two APKs and inspect native libraries, `vcsInfo`, and ZIP metadata. Stop and report before you change signing or alignment.

A local rebuild on this machine does not replace the F-Droid build. F-Droid uses its own recipe, `Binaries` URL, and `AllowedAPKSigningKeys` value after the app is submitted. This repository does not submit that recipe.
