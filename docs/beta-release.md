# Beta release

When a beta from `main` is due, use `scripts/prepare_release.py`. Do not bump the version by hand.

This file tells how to publish a Budgie beta with that script.
A beta is a GitHub pre-release from a tag on `main`.
`.github/workflows/release.yml` builds that tag.
The workflow signs the APK with the same key as a stable release.

Do not sign a `beta` branch push with the release key.
Do not publish a beta from a moving `beta` branch.
[docs/fdroid-release.md](fdroid-release.md) covers the later stable tag and the same script.

The version of a tree is `versionName` and `versionCode` in `app/build.gradle.kts`.

## 1. When to cut a beta

1. Cut a beta when users must install a test build over the official app.
2. Cut a beta when testers need a public APK before the stable tag.
3. Do not cut a beta to share a pull request APK. That APK uses app ID `io.github.oorgalorg.budgie.test`. That APK uses the debug key.
4. Do not cut a beta from a branch that still moves.
5. Tag only a commit that is already on `main`.

Past betas used this path: `v1.4.7-beta.1`, `v1.4.8-beta.1`, and `v1.5.0-beta.1`.

## 2. Run the release script

When a beta from `main` is due, run this script.

1. Start from current `main`. Fetch tags. Keep the tree clean.

```bash
git checkout main
git pull origin main
git fetch origin --tags
git submodule update --init --recursive
```

2. Run the release script.

```bash
python3 scripts/prepare_release.py
```

3. Pick one numbered choice. The script prints the exact `versionName` for each choice:

- next patch
- next minor
- next major
- next beta of the next patch line
- next beta of the next minor line
- next beta number, when the current `versionName` is already a beta

For a beta, pick a beta choice. Use the next beta of the next patch or minor line, or the next beta number when the current `versionName` is already a beta. Do not type a free version.

4. The script sets `versionName` to that `x.y.z-beta.n`. It sets `versionCode` to one more than the highest `versionCode` on `main` and in the released tags. Android then installs the beta over the official app.
5. After that beta, run the script again for the next beta or for the stable tag.

Example: `1.13.1` was published with `versionCode` 44, so `1.13.2-beta.1` uses 45. The later `1.13.2` stable then needs `versionCode` 46 or higher.

The script writes the files, commits them, and opens a pull request against `main`. It does not request a review. Do not target `beta`.

The script polls the pull request checks every 60 seconds. If CI fails, the script prints that a re-run can still pass. It keeps polling every 60 seconds. It does not merge. It does not tag.

If a later check run goes pending and then passes, the script continues. If CI passes, the script asks you to confirm the release. Type `yes` to continue. A yes merges the pull request and tags `main`. Any other answer stops the script. It does not merge. It does not tag.

If the first run already stopped, and `release/<versionName>` already exists, resume the open pull request:

```bash
python3 scripts/prepare_release.py --resume <versionName>
```

Resume waits for CI the same way. Then it asks for `yes` before merge and tag. Resume does not create a second release branch. Resume does not create a second pull request.

Do not merge or tag by hand unless the script cannot.

To inspect the plan without writes:

```bash
python3 scripts/prepare_release.py --dry-run
```

## 3. CHANGELOG and Fastlane notes

`release.yml` requires a Fastlane changelog. It reads GitHub release notes from `CHANGELOG.md`.

1. Let the script write `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt`.
2. Use the integer `versionCode`. Do not use `versionName`. Do not pad the number.
3. Keep that file non-empty. Keep it at most 500 characters. The script makes it from the Unreleased items and stops when they are longer. Run it again with a short text of your own: `python3 scripts/prepare_release.py --notes "..."`.
4. Put the user-visible notes in `CHANGELOG.md` before you run the script.
5. The script writes `## <versionName> – <date>`, for example `## 1.14.0-beta.1 – 2026-12-22`.
6. If the beta has no section of its own, the workflow uses `## x.y.z` or `## Unreleased`.
7. A beta without any of those sections still publishes. The workflow logs a warning. Add the notes anyway.

The Fastlane file for the unused `1.13.0-beta.1` bump started with `Beta.` when `versionCode` was 41.

## 4. Tag form

1. The tag name is `v` plus `versionName`.
2. Example: `versionName` `1.14.0-beta.1` uses tag `v1.14.0-beta.1`.
3. After CI passes and you type `yes`, the script creates an annotated tag and pushes it.

Use the commands below only when the script cannot push the tag.

```bash
git tag -a v<versionName> -m "Budgie <versionName>"
git push origin v<versionName>
```

## 5. What `release.yml` checks

A push of a `v*` tag starts the release job. That job:

1. Fails if the tag is not `v` plus `versionName`.
2. Fails if `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt` is missing, empty, or longer than 500 characters.
3. Fails if any `RELEASE_*` secret is missing: `RELEASE_KEYSTORE_BASE64`, `RELEASE_KEYSTORE_PASSWORD`, `RELEASE_KEY_ALIAS`, `RELEASE_KEY_PASSWORD`.
4. Runs `./gradlew testFossDebugUnitTest testPlayDebugUnitTest assembleFossRelease`.
5. Publishes `budgie-<tag>.apk` and `budgie-<tag>-mapping.txt`. Both come from the `foss` flavor.
6. Marks the GitHub Release as a pre-release when the tag name contains `-`.
7. When the repository variable `PLAY_BUNDLE` is `true`, builds the `play` App Bundle and keeps it as a workflow artifact. The GitHub Release does not get it. See [play-release.md](play-release.md).

## 6. Same signing key as stable

1. Sign every published beta with the `RELEASE_*` secrets.
2. Use the same key as the official stable APK.
3. Users can then install the beta over the official app. The app ID stays `io.github.oorgalorg.budgie`. The `versionCode` must grow.

## 7. Debug key

1. Do not publish a beta that Gradle signed with the debug key.
2. A local `assembleFossRelease` without `RELEASE_KEYSTORE_FILE` falls back to the debug key. That APK cannot update the official app.
3. CI debug APKs, pull request test APKs, and `main` CI artifacts are not published betas.
4. The release key never signs debug APKs or pull request APKs.

## 8. Moving `beta` branch

1. Do not tag a commit that lives only on `beta`.
2. Do not publish a GitHub Release from the `beta` branch head while that branch still moves.
3. Do not change CI so that every `beta` push loads `RELEASE_*` or signs with the release key.
4. Current CI skips the APK build on a `beta` push. Keep that skip.
5. `beta` may stay as an integration line. Users install only a tagged snapshot from `main`.

## 9. Checklist before tagging

The script merges and tags only after CI passes and you type `yes`. Use this list when you finish a release by hand.

1. The release commit is on `origin/main`.
2. `git status --porcelain` prints nothing.
3. Submodules match the pins. Each `git submodule status` line starts with a space.
4. `versionName` is `x.y.z-beta.n`.
5. `versionCode` is higher than the last published `versionCode`.
6. The Fastlane changelog file exists, is non-empty, and is at most 500 characters.
7. `CHANGELOG.md` has the beta section, the `x.y.z` section, or `## Unreleased`.
8. Tag `v<versionName>` does not exist yet.
9. `HEAD` is the release commit on `main`.
10. After the tag push, open the GitHub Release.
11. Confirm that the release is a pre-release.
12. Confirm that both files are attached.

Wait until the release workflow ends. A successful job takes about 8 minutes. The job stops after 20 minutes.
