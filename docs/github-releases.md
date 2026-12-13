# GitHub APK releases

## Build the signed APK

On Windows, set `JAVA_HOME` to a JDK 21 installation and install Android SDK Platform 37.1 and Build Tools 36.0.0. The script reads the SDK path from `ANDROID_HOME` or `local.properties`.

From the repository root:

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\build-release.ps1
```

The script builds the optimized release, runs release lint and JVM tests, aligns the APK, signs it, and verifies both its signature and its certificate against `assetlinks.json`. It writes these files only after verification succeeds:

- `releases/latest/snapcopy.apk`
- `releases/latest/snapcopy.apk.sha256`

These paths are relative to the repository root. Each successful build replaces the files in `releases/latest/`. Gradle's intermediate APK and metadata remain under `app/build/outputs/apk/release/`.

The default signing files are `.signing/snapcopy-release.p12` and `.signing/release-password.dpapi`, with key alias `snapcopy-release`. The password file is encrypted for the Windows account that created it. These files are ignored by Git. Back up the release keystore and its password securely; future updates must use the same signing key.

To use another location for the same key, pass `-KeystorePath`, `-KeyAlias`, and `-PasswordFile`. Alternatively, supply the password through `SNAPCOPY_KEYSTORE_PASSWORD`; `SNAPCOPY_KEY_PASSWORD` is only needed if the key password differs from the keystore password. Passwords are passed to the signing tool through process environment variables.

Plain `:app:assembleRelease` still builds an unsigned APK. Upload the verified `snapcopy.apk` produced by the script.

## Publish on GitHub

1. Commit and push the release source, including the version in `app/build.gradle.kts`, to [snapcopy-android](https://github.com/ricardosaracino/snapcopy-android).
2. Open [Create a new release](https://github.com/ricardosaracino/snapcopy-android/releases/new). Create tag `v1.0.0` at that commit and use title `Snap Copy 1.0.0`.
3. Copy the [release notes](releases/v1.0.0.md) into the description.
4. Attach `releases/latest/snapcopy.apk` and `releases/latest/snapcopy.apk.sha256` from the project. GitHub uses their filenames, `snapcopy.apk` and `snapcopy.apk.sha256`, as the release asset names.
5. Mark it as the latest release, leave the prerelease option unchecked, and publish.

For every subsequent release, increase `versionCode`, update `versionName`, rebuild with the same key, and publish a matching version tag. Keep the APK filename exactly `snapcopy.apk`.

## Website download link

The local project file is `releases/latest/snapcopy.apk`. GitHub's release asset route requires the additional `/download/` segment: `https://github.com/ricardosaracino/snapcopy-android/releases/latest/snapcopy.apk` is not a direct asset download URL. After you upload the APK and publish the release, use this permanent link:

[Download for Android](https://github.com/ricardosaracino/snapcopy-android/releases/latest/download/snapcopy.apk)

```html
<a href="https://github.com/ricardosaracino/snapcopy-android/releases/latest/download/snapcopy.apk">
  Download for Android
</a>
```

GitHub resolves this URL to the asset in the release marked Latest, so the website link stays the same when a new release is published. It is unavailable until a published release contains `snapcopy.apk`. [GitHub documentation](https://docs.github.com/en/repositories/releasing-projects-on-github/linking-to-releases)

For verified transfer links, serve the repository's `assetlinks.json` at `https://snapcopy.cc/.well-known/assetlinks.json` with HTTP 200 and an `application/json` content type. It contains the certificate fingerprint used by this APK. If Play uses a different app signing key, include its fingerprint as well.
