# Beta release

Use `scripts/prepare_release.py` to cut a beta from `main`. Do not bump the version by hand.

A beta is a GitHub pre-release from a tag on `main`.
`.github/workflows/release.yml` builds that tag.
The workflow signs the APK with the same key as a stable release.

Do not sign a `beta` branch push with the release key.
Do not publish a beta from a moving `beta` branch.
[docs/fdroid-release.md](fdroid-release.md) covers the later stable tag and the same script.

A person runs the script. The script opens the pull request.
A cloud agent runs the same script with `--cloud-agent`. The script then prints `NEXT ACTION`.

## Files and names

1. The version lives in `app/build.gradle.kts`. Read `versionName` and `versionCode`.
2. User-visible notes live in `CHANGELOG.md`.
3. Store text lives in `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt`.
4. The release branch is `release/<versionName>`. Example: `release/2.4.0-beta.3`.
5. The tag is `v<versionName>`. Example: `v2.4.0-beta.3`.
6. The pull request base is `main`. Do not target `beta`.
7. The pull request title is `Release <versionName>`.

## Changelog rules

1. Put the user-visible notes in `CHANGELOG.md` under `## [Unreleased]` before you run the script.
2. The Unreleased section must hold at least one `- ` item.
3. The script writes `## <versionName> – <date>`. Example: `## 2.4.0-beta.3 – 2026-12-29`.
4. For a beta, the script adds `This is a beta of <x.y.z>.` when that line is missing.
5. The script writes the Fastlane file from the Unreleased items. A beta Fastlane text starts with `Beta.`.
6. Use the integer `versionCode` in the Fastlane file name. Do not use `versionName`. Do not pad the number.
7. Keep the Fastlane file non-empty. Keep it at most 500 characters.
8. If the Unreleased items make a longer Fastlane text, the script stops and writes nothing.
9. Then run the script again with `--notes "..."`. Keep the final Fastlane text at most 500 characters. For a beta, count the `Beta. ` prefix.
10. Do not write `Beta.` yourself. The script adds `Beta. ` when the text lacks it.
11. If the beta has no section of its own, `release.yml` uses `## x.y.z` or `## Unreleased`.
12. Add the beta section anyway.

## When to cut a beta

1. Cut a beta when users must install a test build over the official app.
2. Cut a beta when testers need a public APK before the stable tag.
3. Do not cut a beta to share a pull request APK. That APK uses app ID `io.github.oorgalorg.budgie.test`. That APK uses the debug key.
4. Do not cut a beta from a branch that still moves.
5. Tag only a commit that is already on `main`.

## Person steps

Do these steps in order.

1. Start from current `main`. Keep the tree clean.

```bash
git checkout main
git pull origin main
git fetch origin --tags
git submodule update --init --recursive
git status --porcelain
git submodule status
```

2. If `git status --porcelain` shows a dirty `third_party/` path, restore it:

```bash
git submodule foreach --recursive git restore .
git submodule update --init --recursive
```

3. `git status --porcelain` must print nothing. Each `git submodule status` line must start with a space.
4. Put the user-visible notes in `CHANGELOG.md` under `## [Unreleased]`.
5. Run the script.

```bash
python3 scripts/prepare_release.py
```

6. Pick one printed choice. For a beta, pick a beta choice.
7. The script writes the files, commits them on `release/<versionName>`, and opens a pull request with `gh pr create`.
8. The script polls CI every 60 seconds. After CI passes, type `yes` to merge with a merge commit and tag.
9. Any other answer stops the script. The pull request stays open. The script does not merge. The script does not tag.
10. If the Fastlane text is too long, run the script again with `--notes`.
11. If `release/<versionName>` already exists, resume:

```bash
python3 scripts/prepare_release.py --resume <versionName>
```

12. To inspect the plan without writes:

```bash
python3 scripts/prepare_release.py --dry-run
```

## Cloud-agent steps

Do these steps in order. Do not skip a step. Do not pick another tool.
Do not run the script without `--cloud-agent`. Do not run `--resume`.
Do not type `yes`. Do not use tmux to feed the script.

1. Read the release task. If the task names neither the beta `versionName` nor a choice key, stop and ask.
2. Use one of these keys:
   - `next-beta`: next beta number on the current line. Use this only when `versionName` is already a beta.
   - `patch-beta`: first beta of the next patch line.
   - `minor-beta`: first beta of the next minor line.
3. Use the key. Do not map the key to a printed number.
4. The release branch is `release/<versionName>`. Do not create a `cursor/` branch for this job.
5. Start from current `main`. Keep the tree clean.

```bash
git checkout main
git pull origin main
git fetch origin --tags
git submodule update --init --recursive
git status --porcelain
git submodule status
```

6. If `git status --porcelain` shows a dirty `third_party/` path, restore it. Do not restore named files inside one submodule. Do not commit submodule dirt.

```bash
git submodule foreach --recursive git restore .
git submodule update --init --recursive
git status --porcelain
```

7. `git status --porcelain` must print nothing. Each `git submodule status` line must start with a space.
8. Inspect the plan. Write nothing. Do not import the script.

```bash
python3 scripts/prepare_release.py --cloud-agent --dry-run --choice <key>
```

9. If the dry run stops because the Fastlane text is too long, run the dry run again with `--notes`. Use only the store text that the release task gives. If the task gives no store text and does not tell you to shorten the Unreleased items, stop and ask. Do not write `Beta.` yourself.
10. If the dry run prints a `versionName` that the task did not name, stop and ask.
11. Run the script for real with the same `--choice` value. Pass the same `--notes` value when the dry run needed it.

```bash
python3 scripts/prepare_release.py --cloud-agent --choice <key>
```

12. The script writes `app/build.gradle.kts`, `CHANGELOG.md`, and `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt`.
13. The script commits those files on `release/<versionName>` and pushes that branch.
14. The script skips `gh pr create`, the CI poll, the yes prompt, the merge, and the tag. The script prints `NEXT ACTION`, then stops.
15. Do the printed `NEXT ACTION` steps. Open the pull request with ManagePullRequest. Do not use `gh pr create`. Do not request reviewers.

```text
action: create_pr
branch_name: release/<versionName>
base_branch: main
title: Release <versionName>
body: Release <versionName> with versionCode <versionCode>.
```

16. Subscribe to CI on `release/<versionName>`. You may also read ManagePullRequest `get_ci_status`. Do not poll in a loop.
17. Do not merge while a check is pending or failed. A failed check can pass after a re-run. Wait again after the re-run.
18. If the task asks only to open the pull request, stop after step 15 and report the pull request URL.
19. Merge only when the release task asks to publish the beta.
20. Merge with ManagePullRequest `merge_pr`. Set `merge_method` to `merge`. Never squash. Never rebase-merge.
21. A cloud session cannot push a tag. Ask the person to start the release: GitHub, **Actions**, **Release**, **Run workflow**, branch `main`. Do not work around the block.
22. Wait until the release workflow ends. Use a one-shot timer, then read the `release.yml` run. A successful job takes about 8 minutes. The job stops after 20 minutes.
23. Report the pull request URL, the merge commit, the tag, and the GitHub Release URL.
24. Confirm that the GitHub Release is a pre-release. Confirm that `budgie-v<versionName>.apk` and `budgie-v<versionName>-mapping.txt` are attached.
25. If `release/<versionName>` already exists, do not run the script again. Do not create a second branch. Push the branch if origin does not have it. Then continue from step 15.

## Run workflow button

**Actions**, **Release**, **Run workflow** on `main` releases the `versionName` on `main`. Use it instead of a tag push.

1. The job builds the commit that set that `versionName`, even if `main` has later commits.
2. The job creates the tag `v<versionName>` only after the build passes.
3. The job stops if that tag exists, or if the branch is not `main`.
4. If GitHub refuses to create the tag because workflow files changed after the release commit, push the tag by hand.

## What `release.yml` checks

A push of a `v*` tag, or **Run workflow**, starts the release job. That job:

1. Fails if the tag is not `v` plus `versionName`.
2. Fails if `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt` is missing, empty, or longer than 500 characters.
3. Fails if any `RELEASE_*` secret is missing: `RELEASE_KEYSTORE_BASE64`, `RELEASE_KEYSTORE_PASSWORD`, `RELEASE_KEY_ALIAS`, `RELEASE_KEY_PASSWORD`.
4. Runs `./gradlew testFossDebugUnitTest testPlayDebugUnitTest assembleFossRelease`.
5. Publishes `budgie-<tag>.apk` and `budgie-<tag>-mapping.txt`. Both come from the `foss` flavor.
6. Marks the GitHub Release as a pre-release when the tag name contains `-`.
7. When the repository variable `PLAY_BUNDLE` is `true`, builds the `play` App Bundle and keeps it as a workflow artifact. The GitHub Release does not get it. See [play-release.md](play-release.md).

## Same signing key as stable

1. Sign every published beta with the `RELEASE_*` secrets.
2. Use the same key as the official stable APK.
3. Users can then install the beta over the official app. The app ID stays `io.github.oorgalorg.budgie`. The `versionCode` must grow.

## Debug key

1. Do not publish a beta that Gradle signed with the debug key.
2. A local `assembleFossRelease` without `RELEASE_KEYSTORE_FILE` falls back to the debug key. That APK cannot update the official app.
3. CI debug APKs, pull request test APKs, and `main` CI artifacts are not published betas.
4. The release key never signs debug APKs or pull request APKs.

## Moving `beta` branch

1. Do not tag a commit that lives only on `beta`.
2. Do not publish a GitHub Release from the `beta` branch head while that branch still moves.
3. Do not change CI so that every `beta` push loads `RELEASE_*` or signs with the release key.
4. Current CI skips the APK build on a `beta` push. Keep that skip.
5. `beta` may stay as an integration line. Users install only a tagged snapshot from `main`.

## Checklist before tagging

The person script merges and tags only after CI passes and you type `yes`. Use this list when you finish a release by hand.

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
