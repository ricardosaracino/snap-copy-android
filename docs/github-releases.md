# GitHub APK releases

## Build the signed APK

On Windows, set `JAVA_HOME` to a JDK 21 installation and install Android SDK Platform 37.1, Build Tools 36.0.0 and Command-line Tools (latest). The script reads the SDK path from `ANDROID_HOME` or `local.properties`. You can also pass `-SdkPath` explicitly.

Before each release, increment `versionCode`, set `versionName` in [app/build.gradle.kts](../app/build.gradle.kts) and prepare the matching release notes. Run the following command from the repository root.

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\build-release.ps1
```

The script builds the optimized APK and runs release lint and the debug JVM tests. It uses `apkanalyzer` to [check ML Kit’s constructors](../scripts/check-scanner-apk.ps1) in the packaged code, then aligns and signs the APK. It checks the signature, the certificate against [assetlinks.json](../assetlinks.json) and 16 KB alignment before writing either output.

- `releases/latest/download/snapcopy.apk`
- `releases/latest/download/snapcopy.apk.sha256`

These paths are relative to the repository root. Each successful build replaces the files in `releases/latest/download/`. Gradle's intermediate APK and metadata remain under `app/build/outputs/apk/release/`.

The default signing files are `.signing/snapcopy-release.p12` and `.signing/release-password.dpapi`, with key alias `snapcopy-release`. The password file is encrypted for the Windows account that created it. These files are ignored by Git. Back up the release keystore and its password securely. Updates need the same signing key.

To use another location for the same key, pass `-KeystorePath`, `-KeyAlias`, and `-PasswordFile`. Alternatively, supply the password through `SNAPCOPY_KEYSTORE_PASSWORD`. Set `SNAPCOPY_KEY_PASSWORD` only if the key password differs from the keystore password. Passwords are passed to the signing tool through process environment variables.

Plain `:app:assembleRelease` still builds an unsigned APK. Upload the verified `snapcopy.apk` produced by the script.

## Verify scanning in the release APK

Use a device or emulator without a debug install of Snap Copy. Debug tests skip the release build’s R8 optimization, which can affect the bundled decoder.

```powershell
adb install -r releases/latest/download/snapcopy.apk
```

1. Tap **Scan**. On a fresh install, deny the camera request once, then tap **Allow camera** and grant access. Close and reopen the scanner, then rotate the device.
2. Scan an unrelated QR code. The scanner should show a warning and stay open.
3. Turn off networking and scan a valid Snap Copy code. The app should return to the transfer screen with a connection error. Reconnect and tap **Retry** to load the files.
4. For a live check, create a temporary transfer using the [six sample photos](../app/src/debug/res/drawable-nodpi/). Scan its QR code, download all six and compare their SHA-256 hashes with the originals. Remove the temporary transfer when finished.

## Publish on GitHub

1. Commit and push the release source, including the version in `app/build.gradle.kts`, to [snap-copy-android](https://github.com/ricardosaracino/snap-copy-android).
2. Open [Create a new release](https://github.com/ricardosaracino/snap-copy-android/releases/new). Tag that commit with `v` followed by `versionName` and include the version in the title. For example, use `v1.0.5` and `Snap Copy 1.0.5`.
3. Copy the matching release notes into the description, such as [the 1.0.5 notes](releases/v1.0.5.md).
4. Attach `releases/latest/download/snapcopy.apk` and `releases/latest/download/snapcopy.apk.sha256` from the project. GitHub uses their filenames, `snapcopy.apk` and `snapcopy.apk.sha256`, as the release asset names.
5. Mark it as the latest release, leave the prerelease option unchecked, and publish.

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
