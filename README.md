# Snap Copy for Android

Snap Copy opens a transfer from the QR code on [snapcopy.cc](https://snapcopy.cc/) and saves the original files to your phone. Scan the code with your camera or QR scanner. When Android hands the verified link to Snap Copy, the app opens that transfer directly. Opening Snap Copy from the launcher shows the QR instruction.

## Receiving files

All files start selected. Tap a tile to change the selection, then tap **Download**. On Android 10 and newer, files go to **Downloads / Snap Copy** by default. On Android 8 and 9, choose a folder on the first download. Use **Folder → Internal storage / Download** on Android 10 and newer to save directly to `Download/`. Use **Browse folders** to select another location. On Android 8 and 9, **Folder** opens the system picker, where you can select `Download/` directly. Snap Copy remembers the destination.

The header shows the first image with a working preview in the transfer’s original order, even when the first file is a document. If the transfer is empty or all previews are unavailable, the header shows the bundled Snap Copy artwork. Wide photos fill a row and narrower photos share the available width. Every tile displays its filename. A file can still be saved if its preview is unavailable.

During a download, **Cancel** keeps completed files and removes the partial output. Saved and failed badges identify individual results. Tap a failed badge for the reason, or **Retry failed** to download those files again. Rotation preserves the active batch.

Keep the app open while downloading. The download dialog keeps the screen awake and dims it after 30 seconds without interaction. Touching the screen or using a key restores the previous brightness and restarts the timer. Finishing, cancelling, or leaving the app restores normal screen behavior.

| Before download                                                                                                                     | After download                                                                                                                                |
| ----------------------------------------------------------------------------------------------------------------------------------- | --------------------------------------------------------------------------------------------------------------------------------------------- |
| <img src="docs/screenshots/before-download.png" width="300" alt="Snap Copy gallery with five files selected and ready to download"> | <img src="docs/screenshots/after-download.png" width="300" alt="The same gallery after download, showing five saved files and zero failures"> |

## Development

Snap Copy supports Android 8.0 (API 26) and newer, targets Android 16 (API 36), and compiles against SDK 37.1. Its application ID is `cc.snapcopy.app`. The gallery uses Jetpack Compose Foundation, Material 3 and Coil 3.7. OkHttp streams the original files.

Launcher resources include adaptive icons for Android 8 and newer, monochrome layers for Android 13 themed icons, and standard and round PNGs in five densities. The fuchsia mark uses a near-black background and a transparent lightning-bolt cutout. The matching 512 × 512 Play Store icon is in [store/play-icon.png](store/play-icon.png).

Open the repository root in Android Studio and sync the Gradle project. Install Android SDK Platform 37.1, Build Tools 36.0.0 and Platform Tools through SDK Manager. For the command line, set `JAVA_HOME` to a JDK 21 installation. The Gradle daemon uses Amazon Corretto 21, and Kotlin 2.5 compiles to Java 17 bytecode. The wrapper downloads Gradle 9.9.4 and verifies its checksum.

Set `ANDROID_HOME` to the SDK directory or let Android Studio create the machine-specific `local.properties`. When editing that file on Windows, escape the drive colon and use forward slashes, as in `sdk.dir=C\:/Users/YOUR_NAME/AppData/Local/Android/Sdk`.

From PowerShell, run the following commands in the repository root. On macOS or Linux use `./gradlew`.

```powershell
.\gradlew.bat :app:assembleDebug
.\gradlew.bat :app:installDebug
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:lintRelease
.\gradlew.bat :app:connectedDebugAndroidTest
```

The debug APK is at `app/build/outputs/apk/debug/app-debug.apk`. Both lint reports are under `app/build/reports/`. To run the IDE inspections, use **Code → Inspect Code** in the synced Android Studio project. The **Transfer gallery** Compose preview is in `app/src/debug/java/cc/snapcopy/app/ui/TransferGalleryPreview.kt`.

The device tests use a connected, unlocked device or emulator. The folder-grant test opens Android’s directory picker in a temporary test folder. Device checks cover warm and cold links, storage writes, cancellation cleanup, gallery layouts, cover fallback, activity recreation, and the launcher icon. JVM tests use MockWebServer to check URL encoding, original bytes, and cancellation during a blocked read. They also cover filenames and batch state transitions. An API 26 Robolectric test checks the launcher resource and first-save destination on Android 8.

For dependency reviews, run `.\gradlew.bat :app:dependencies --configuration releaseRuntimeClasspath` to see what ships in the app. Use `debugUnitTestRuntimeClasspath` and `debugAndroidTestRuntimeClasspath` for the test suites. Run `.\gradlew.bat :buildEnvironment` to see the build plugins and the patched libraries pinned in the root build script.

To exercise the app’s link handler locally, replace `TRANSFER_ID` with a transfer ID and start the activity explicitly.

```sh
adb shell am start -W -a android.intent.action.VIEW -d "https://snapcopy.cc/download/TRANSFER_ID" -n cc.snapcopy.app/.MainActivity
```

The production API base is `https://snapcopy.cc/api/`. The API returns display names, original-file tokens, byte sizes, and optional preview URLs. Previews retain the API path prefix and are displayed without persistent caching. Downloads stream the original response into a newly created document. The client honors Unicode attachment names and preserves files already at the destination. [API contract](https://github.com/ricardosaracino/snap-copy-api/blob/main/openapi.yaml)

## GitHub release APK

Run `powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\build-release.ps1` with `JAVA_HOME` set to JDK 21. It builds, checks, signs, and verifies [releases/latest/download/snapcopy.apk](releases/latest/download/snapcopy.apk) using the local release key. A [SHA-256 checksum](releases/latest/download/snapcopy.apk.sha256) is written alongside the APK.

See [GitHub release instructions](docs/github-releases.md) for signing setup, publishing `v1.0.1`, and the permanent **Download for Android** link to use on the website. Keep the asset name `snapcopy.apk` for every release.

## Play release and verified links

1. Set the release version and increment `versionCode` for each Play upload. Run `.\gradlew.bat :app:bundleRelease` to build the optimized bundle at `app/build/outputs/bundle/release/app-release.aab`.
2. Use Android Studio’s **Generate Signed App Bundle or APK → Android App Bundle** with your upload key for a Play submission. Keep the keystore and its credentials outside the repository. The command-line release build produces an unsigned bundle. The 512 × 512 listing artwork is available in [store/play-icon.png](store/play-icon.png). [Play App Signing](https://developer.android.com/studio/publish/app-signing)
3. In Play Console, copy the SHA-256 fingerprint under **App signing key certificate**. On the website, serve the following association as `application/json` with HTTP 200 directly at `https://snapcopy.cc/.well-known/assetlinks.json`. Replace the fingerprint placeholder with the real colon-delimited value. Route this exact path to the JSON file ahead of the website’s HTML fallback. [Website association](https://developer.android.com/training/app-links/configure-assetlinks)

```json
[{
  "relation": ["delegate_permission/common.handle_all_urls"],
  "target": {
    "namespace": "android_app",
    "package_name": "cc.snapcopy.app",
    "sha256_cert_fingerprints": ["PLAY_APP_SIGNING_CERTIFICATE_SHA256"]
  }
}]
```

Install the Play-signed build from an internal testing track. On Android 12 or newer, request verification and check that `snapcopy.cc` reports `verified`. Run the second command again after the device has had time to fetch the association.

```sh
adb shell pm verify-app-links --re-verify cc.snapcopy.app
adb shell pm get-app-links cc.snapcopy.app
```

On a Galaxy, scan a new transfer with the app closed, then scan a second transfer with the app open. Check **Open supported links** in the app settings. Test the same QR on a device without the app to verify browser fallback. Toggle **Apply palette to app icons** on a supported launcher to check both the brand icon and its monochrome lightning-bolt cutout. [App Links verification](https://developer.android.com/training/app-links/verify-applinks)

## License

MIT © 2026 Ricardo Saracino. The launcher mark and fallback artwork come from the Snap Copy web project. [License](LICENSE) · [Source artwork](https://github.com/ricardosaracino/snap-copy/tree/main/src)
