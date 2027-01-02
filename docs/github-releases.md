# GitHub APK releases

## Build the signed APK

On Windows, set `JAVA_HOME` to a JDK 21 installation and install Android SDK Platform 37.1, Build Tools 36.0.0 and Command-line Tools (latest). The script reads the SDK path from `ANDROID_HOME` or `local.properties`. You can also pass `-SdkPath` explicitly.

Confirm the release version and choose a higher `versionCode` in [app/build.gradle.kts](../app/build.gradle.kts). Move only the changes going into that release from **Unreleased** to its draft in both [CHANGES.md](../CHANGES.md) and [CHANGES_STORE.md](../CHANGES_STORE.md). Keep the Play locale tags and check the 500-character limit for each language.

Coordinate the APK with the [current API](https://github.com/ricardosaracino/snap-copy-api#sender-recovery-and-receipts)
and [Web client](https://github.com/ricardosaracino/snap-copy-web). Test real UUID v4 links in both
modes, successful saves, release on cancellation, receipt updates and expired invitations.
Compare the signing identity with both copies of `assetlinks.json`. The Web footer serves the
checked-in APK from `main`, so publish its matching SHA-256 file in the same commit.

Run the [build, lint and device checks](../README.md#build-and-test) before signing. From the repository root, run the following command.

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\build-release.ps1
```

The script builds the optimized APK and runs release lint and the debug JVM tests. It uses `apkanalyzer` to [check the constructors required by ML Kit and JNA](../scripts/check-release-apk.ps1) for QR scanning and Secure Share, then aligns and signs the APK. It checks the signature, the certificate against [assetlinks.json](../assetlinks.json) and 16 KB alignment before writing either output.

- `releases/latest/download/snapcopy.apk`
- `releases/latest/download/snapcopy.apk.sha256`

These paths are relative to the repository root. Each successful build replaces the files in `releases/latest/download/`. Gradle's intermediate APK and metadata remain under `app/build/outputs/apk/release/`.

The default signing files are `.signing/snapcopy-release.p12` and `.signing/release-password.dpapi`, with key alias `snapcopy-release`. The password file is encrypted for the Windows account that created it. These files are ignored by Git. Back up the release keystore and its password securely. Updates need the same signing key.

To use another location for the same key, pass `-KeystorePath`, `-KeyAlias`, and `-PasswordFile`. Alternatively, supply the password through `SNAPCOPY_KEYSTORE_PASSWORD`. Set `SNAPCOPY_KEY_PASSWORD` only if the key password differs from the keystore password. Passwords are passed to the signing tool through process environment variables.

Plain `:app:assembleRelease` still builds an unsigned APK. Upload the verified `snapcopy.apk` produced by the script.

## Build the Play bundle with the APK

If your GitHub signing key is also your registered Play upload key, add `-IncludePlayBundle` to the release command.

```powershell
.\scripts\build-release.ps1 -IncludePlayBundle
```

The script runs `:app:bundleRelease`, signs the bundle with the JDK’s `jarsigner` and verifies the signature against the same alias. It writes `app-release.aab` and `app-release.aab.sha256` under `build/play-release/<versionName>-<versionCode>/`. This folder is ignored by Git. The intermediate bundle in `app/build/outputs/bundle/release/` remains unsigned.

Check the [Play release requirements](../README.md#play-release-and-verified-links) before uploading, including the All files access declaration and the upload certificate. The script does not publish either artifact.

## Verify the release APK

Use a dedicated test device or emulator without a debug install of Snap Copy. Verify that the test service supports the [file UUID contract](../handoffs/file-uuids.md) on `/api/v2` before testing transfers. The optimized build needs both the bundled QR decoder and the native libraries used for Secure Share. Use a temporary save folder containing only test files.

```powershell
adb install -r releases/latest/download/snapcopy.apk
```

1. Tap **Scan**. On a fresh install, deny the camera request once, then tap **Allow camera** and grant access. Close and reopen the scanner, then rotate the device.
2. Scan an unrelated QR code. The scanner should show a warning and stay open.
3. Turn off networking and scan a valid Standard Share code. The app should return to the transfer screen with a connection error. Reconnect and tap **Retry** to load the files.
4. For a live check, create a temporary transfer using the [six sample photos](../app/src/debug/res/drawable-nodpi/). Scan its QR code, download all six and compare their SHA-256 hashes with the originals. Replace a photo with a different file of the same name and refresh. Check that the replacement starts selected with a fresh preview and the first download remains on the device. Remove the temporary transfer when finished.
5. Open a test Secure Share link created with a four-character key. Check that an incorrect key leaves the prompt open. Enter the correct key, verify a preview, save a file and compare it with the original. Tap **Lock** and confirm you need the key to reopen the gallery.
6. Download the same sample twice into the temporary folder. Tap **Dedup**, select **Keep newest** and tap **Continue**. Cancel the review and confirm both copies remain. Repeat the scan and tap **Delete**. Verify that one dialog shows the scan, review, deletion progress and result. Confirm that the newer copy and unrelated files remain. Scan again and check that **No duplicates found** appears in the same dialog.
7. Scan a private **Standard Copy** QR code from a test computer. Choose two documents, then pick one of them again. Confirm only two rows appear, deselect one and tap **Upload**. Verify the computer receives only the selected original. Send the remaining file and check the first keeps its **Sent** badge.
8. Repeat with **Secure Copy** and a new key. Open the received file with that key and check its contents match. Check the preview when one was available on the phone. Close the upload link and confirm it can no longer accept files.

## Publish on GitHub

1. Commit and push the release source, including the version in `app/build.gradle.kts`, to [snap-copy-android](https://github.com/ricardosaracino/snap-copy-android).
2. Open [Create a new release](https://github.com/ricardosaracino/snap-copy-android/releases/new). Tag that commit with `v` followed by `versionName` and include the version in the title. For example, use `v1.0.5` and `Snap Copy 1.0.5`.
3. Copy the matching version section from [CHANGES.md](../CHANGES.md) into the release description. Use [CHANGES_STORE.md](../CHANGES_STORE.md) for Play Console.
4. Attach `releases/latest/download/snapcopy.apk` and `releases/latest/download/snapcopy.apk.sha256` from the project. GitHub uses their filenames, `snapcopy.apk` and `snapcopy.apk.sha256`, as the release asset names.
5. Mark it as the latest release, leave the prerelease option unchecked, and publish. After publication, replace the draft marker in both changelogs with the release date in `YYYY-MM-DD` format.

## Website download link

Once the GitHub release is published, use the permanent download link below.

[Download for Android](https://github.com/ricardosaracino/snap-copy-android/releases/latest/download/snapcopy.apk)

```html
<a href="https://github.com/ricardosaracino/snap-copy-android/releases/latest/download/snapcopy.apk">
  Download for Android
</a>
```

GitHub resolves this URL to the asset in the release marked Latest, so the website link stays the same when a new release is published. It is unavailable until a published release contains `snapcopy.apk`. [GitHub documentation](https://docs.github.com/en/repositories/releasing-projects-on-github/linking-to-releases)

For verified transfer links, serve the repository's `assetlinks.json` at `https://snapcopy.cc/.well-known/assetlinks.json` with HTTP 200 and an `application/json` content type. It contains the certificate fingerprint used by this APK. If Play uses a different app signing key, include its fingerprint as well.
