# Google Play release

This file tells how a Budgie release gets to Google Play. It holds the signing plan, the GitHub secrets for Play, and the steps that only the key holder can do. GitHub and F-Droid steps are in [fdroid-release.md](fdroid-release.md) and [beta-release.md](beta-release.md).

## 1. Flavors

Budgie has two product flavors. Both use the `applicationId` `io.github.oorgalorg.budgie`.

| Flavor | For | Output |
| --- | --- | --- |
| `foss` | GitHub release, F-Droid | APK from `assembleFossRelease` |
| `play` | Google Play | App Bundle (`.aab`) from `bundlePlayRelease` |

The `play` flavor adds Play's In-App Updates library. The `foss` flavor has no Google Play, Play services or Firebase library. `checkFossDependencies` fails a `foss` build when one gets in.

The `foss` APK is reproducible. The `play` bundle does not have to be reproducible, because Play signs the APKs that it makes from the bundle.

## 2. Signing plan

Recommended plan: one app signing key for all users, and a separate upload key for Play.

| Key | Secrets | Signs |
| --- | --- | --- |
| Release key (the current key) | `RELEASE_KEYSTORE_BASE64`, `RELEASE_KEYSTORE_PASSWORD`, `RELEASE_KEY_ALIAS`, `RELEASE_KEY_PASSWORD` | The GitHub APK. F-Droid copies this signature onto its rebuild. Play App Signing signs the Play installs with this key after you upload it. |
| Upload key (new) | `UPLOAD_KEYSTORE_BASE64`, `UPLOAD_KEYSTORE_PASSWORD`, `UPLOAD_KEY_ALIAS`, `UPLOAD_KEY_PASSWORD` | The `.aab` that you upload to Play. Play removes this signature and signs again with the release key. |

Why this plan:

1. Android installs an update only when the signing certificate is the same. With one app signing key, a Play install updates a GitHub install, and a GitHub APK updates a Play install.
2. F-Droid publishes the APK with the developer signature after a reproducible rebuild. That signature stays the release key.
3. If the upload key is lost or leaks, Play can reset it. The release key does not change.

The other plan is a new app signing key that Play makes. Play uses this plan by default for a new app, so step 4 of section 4 changes it. Then a Play install and a GitHub install have different certificates. Users must uninstall to change the source, and they lose their settings and models. Do not use this plan.

Risks of the recommended plan:

1. Google keeps a copy of the release key.
2. If the release key is lost, GitHub and F-Droid users cannot get updates. Play cannot fix that for them.
3. Play cannot change the release key later without key rotation, which GitHub installs do not get.

## 3. What the release workflow does

The bundle step is off by default. To turn it on, set the repository variable `PLAY_BUNDLE` to `true`.

A `v*` tag starts `.github/workflows/release.yml`. When `PLAY_BUNDLE` is `true`, after it publishes the GitHub release, the job:

1. Builds the `play` bundle with `bundlePlayRelease`.
2. Signs the bundle with the upload key when all four `UPLOAD_*` secrets exist.
3. Signs the bundle with the release key when an `UPLOAD_*` secret is missing, and shows a warning. Play accepts that bundle only if the release key is also the upload key.
4. Keeps `budgie-v<versionName>-play.aab` as a workflow artifact. The GitHub release does not get it. The bundle holds the R8 mapping and the native debug symbols, so Play gets them with the upload.

Pull requests and pushes to `main` never read the `UPLOAD_*` or `RELEASE_*` secrets for a bundle. CI builds no `play` APK or bundle. It runs the `play` unit tests, a compile and Lint.

## 4. One-time steps for the key holder

These steps need the release keystore, the Play Console, the F-Droid recipe, or a GitHub secret. Code cannot do them.

F-Droid does not list Budgie now: the `fdroiddata` merge request [!63325](https://gitlab.com/fdroid/fdroiddata/-/merge_requests/63325) was closed on December 21, 2026, without a merge. Thus a tag does not break an F-Droid build. When a recipe goes to `fdroiddata` again, make it build the `foss` flavor (`gradle: [foss]`). See [fdroid-release.md](fdroid-release.md#build-flavor).

Do the Play steps in this order. The person who does steps 4 to 6 needs the release keystore and the Admin permission for the app in the Play Console.

1. Make the upload key on your own computer:

   ```bash
   keytool -genkeypair -v -keystore upload.keystore -alias upload \
     -keyalg RSA -keysize 4096 -validity 10000
   ```

2. Export the upload certificate:

   ```bash
   keytool -export -rfc -keystore upload.keystore -alias upload -file upload_certificate.pem
   ```

3. In the Play Console, create the app with the package name `io.github.oorgalorg.budgie`. You cannot change the package name after the first upload.
4. Open **Test and release > App integrity > Play app signing**. Play gives a new app a Google-generated app signing key by default. Select **Change key**, then the option to export and upload a key from a Java keystore. Do this before the first release to open testing or production. After that release, Play does not let you change to your own key. Do it before the first upload if the page allows it.
5. Download the PEPK tool and the encryption public key from that page. Run the PEPK command that the page shows, with the release keystore and its alias. Upload the encrypted ZIP that it makes. Check that the page then shows the SHA-256 fingerprint of the release certificate.
6. On the same page, upload `upload_certificate.pem` as the upload key certificate.
7. Register the package name `io.github.oorgalorg.budgie` with the release key certificate for Android developer verification. Get the SHA-256 fingerprint from a published APK:

   ```bash
   apksigner verify --print-certs budgie-v<versionName>.apk
   ```

8. Add four repository secrets in GitHub (**Settings > Secrets and variables > Actions**):

   | Secret | Value |
   | --- | --- |
   | `UPLOAD_KEYSTORE_BASE64` | Output of `base64 -w0 upload.keystore` |
   | `UPLOAD_KEYSTORE_PASSWORD` | The keystore password |
   | `UPLOAD_KEY_ALIAS` | `upload`, or the alias from step 1 |
   | `UPLOAD_KEY_PASSWORD` | The key password |

9. Keep a copy of `upload.keystore` and its passwords offline, apart from the release key.

## 5. Each release

1. Make the release with `scripts/prepare_release.py`, as [fdroid-release.md](fdroid-release.md) tells.
2. Wait until the release workflow ends.
3. Open the workflow run. Download `budgie-v<versionName>-play.aab`.
4. Upload the bundle to a Play test track first, for example internal testing.
5. Install the test track build on a phone. Do one dictation in each mode: local, cloud, and with AI cleanup.
6. Promote the build to production when the test passes.

Play and GitHub use the same `versionCode`. Play refuses a `versionCode` that it already has. When `PLAY_BUNDLE` is `true`, a beta tag also makes a bundle. Upload a beta bundle to a test track only.

## 6. Check a bundle

Use [bundletool](https://github.com/google/bundletool) for these checks:

```bash
# Native libraries: 16 KB alignment (p_align 0x4000) for each LOAD segment.
unzip -o app-play-release.aab 'base/lib/arm64-v8a/*' -d aab
for so in aab/base/lib/arm64-v8a/*.so; do llvm-readelf -lW "$so" | grep LOAD; done

# APKs for one phone, and their size.
java -jar bundletool.jar build-apks --bundle=app-play-release.aab --output=budgie.apks
java -jar bundletool.jar get-size total --apks=budgie.apks
```

`llvm-readelf` is in the NDK, under `toolchains/llvm/prebuilt/linux-x86_64/bin/`.

Results for a local `bundlePlayRelease` of 2.3.0 (versionCode 58), bundletool 1.18.3, December 27, 2026:

| Check | Result |
| --- | --- |
| 16 KB alignment | All three libraries have `p_align` `0x4000`: `libsherpa-onnx-jni.so`, `libonnxruntime.so`, `libbudgie-cpu.so`. The bundle config has `PAGE_ALIGNMENT_16K`. |
| Native library packing | Compressed in the split APKs (`jniLibs.useLegacyPackaging = true`). Android extracts them at install, as for the GitHub APK. |
| R8 keep rules | The bundle keeps `com.k2fsa.sherpa.onnx.**`, `CpuAffinity` and `SettingsBackupAgent` with their names, the same as the `foss` APK. |
| Download size | 16.9 MB to 17.0 MB for one phone (`get-size total`). The GitHub APK is 18.8 MB. |
| Bundle file | 34.4 MB, with the R8 mapping and native debug symbols. |

Not checked: an install of the bundle output on a phone, a dictation in each mode, and a 16 KB page size phone.
