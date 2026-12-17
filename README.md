# Snap Copy for Android

**[Open Snap Copy](https://snapcopy.cc/)** · [Receiving files](#receiving-files) ·
[Development](#development) · [Build and test](#build-and-test) ·
[GitHub APK](#github-release-apk) · [Play release and verified links](#play-release-and-verified-links) ·
[Privacy Policy](#privacy-policy) · [License](#license)

Snap Copy saves original files from [snapcopy.cc](https://snapcopy.cc/) to your Android phone. It runs on Android 8.0 or newer.

| [![Snap Copy gallery with six photos selected and the Download button visible](./docs/screenshots/before-download.jpg)](./docs/screenshots/before-download.jpg) | [![Snap Copy gallery after downloading all six photos, showing six saved and zero failed](./docs/screenshots/after-download.jpg)](./docs/screenshots/after-download.jpg) |
| :-------------------------------------------------------------------------------------------------------------------------------------------------------------: | :----------------------------------------------------------------------------------------------------------------------------------------------------------------------: |

## Receiving files

1. Open **Snap Copy**, tap **Scan** and allow camera access. Point the camera at a Snap Copy transfer QR code. You can also use your phone’s camera if Android opens the verified link in Snap Copy.
2. Review the files. All files start selected. Tap a tile to include or exclude it.
3. Tap **Folder** to check or change the save location, then tap **Download**. Snap Copy remembers your choice and marks it with a checkmark at the top of the list.

**Scan** and **Folder** are available before you open a transfer. **Download** appears only when a transfer contains files. Closing the scanner leaves your current transfer unchanged.

| Android version      | Default save location                     | Change the location                                                                                                                                                                                          |
|----------------------|-------------------------------------------|--------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| Android 10 and newer | `Download/Snap Copy/`                     | Choose **Downloads** for `Download/` or **Browse folders** for another directory. Once you switch, the **Snap Copy** shortcut disappears. To return, use **Browse folders** to select `Download/Snap Copy/`. |
| Android 8 and 9      | Choose a directory on the first download. | Tap **Folder** to choose a directory. Once you’ve chosen one, tap **Folder → Browse folders** to change it.                                                                                                  |

The bundled QR scanner works offline and accepts only Snap Copy transfer links. Loading a transfer and downloading files require a connection. If loading fails, reconnect and tap **Retry** or scan the same code again.

Pull down on the header to refresh the transfer and retry missing previews without losing your place. At the top of the gallery, you can also pull down on the file grid. **Files refreshed** appears briefly near the top of the screen when the refresh succeeds. If it fails, tap **Retry** in the gallery.

Snap Copy also refreshes when you return to the app. Unchanged files keep their selections and download results. New files and replacements with a different size or expiry time start selected. Downloads skip files that expire before their turn.

The header shows the first image with a working preview in the transfer’s original order, even when the first file is a document. If the transfer is empty or all previews are unavailable, the header shows the bundled Snap Copy artwork. Wide photos fill a row and narrower photos share the available width. Every tile displays its filename. A file can still be saved if its preview is unavailable.

During a download, **Cancel** keeps completed files and removes partial output. A file whose size differs from the transfer list gets a **Failed** badge. Tap the badge for the reason or **Retry failed** to download only the failed files. Cancelling a retry keeps unfinished files marked for retry. Rotating the phone preserves the active download.

Keep the app open while downloading. The download dialog keeps the screen awake and dims it after 30 seconds without interaction. Touching the screen or using a key restores the previous brightness and restarts the timer. Finishing, cancelling, or leaving the app restores normal screen behavior.

## Development

Snap Copy supports Android 8.0 (API 26) and newer, targets Android 16 (API 36), and compiles against SDK 37.1. Its application ID is `cc.snapcopy.app`. The gallery uses Jetpack Compose Foundation, Material 3 and Coil 3.7. CameraX provides the camera preview and bundled ML Kit reads QR codes. OkHttp streams the original files.

Launcher resources include standard and round adaptive icons for Android 8 and newer, with monochrome layers for Android 13 themed icons. The fuchsia mark uses a near-black background and a transparent lightning-bolt cutout. The matching 512 × 512 Play Store icon is in [store/play-icon.png](store/play-icon.png).

Open the repository root in Android Studio and sync the Gradle project. Install Android SDK Platform 37.1, Build Tools 36.0.0 and Platform Tools through SDK Manager. For the command line, set `JAVA_HOME` to a JDK 21 installation. The Gradle daemon uses Amazon Corretto 21, and Kotlin 2.5 compiles to Java 17 bytecode. The wrapper downloads Gradle 9.9.4 and verifies its checksum.

Set `ANDROID_HOME` to the SDK directory or let Android Studio create the machine-specific `local.properties`. When editing that file on Windows, escape the drive colon and use forward slashes, as in `sdk.dir=C\:/Users/YOUR_NAME/AppData/Local/Android/Sdk`.

### Build and test

Run these commands from the repository root in PowerShell. On macOS or Linux, replace `.\gradlew.bat` with `./gradlew`.

```powershell
.\gradlew.bat :app:assembleDebug
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:lintRelease
```

To install the debug APK or run the device tests, connect an unlocked test device or start an emulator. Use a separate emulator if you already have the signed release installed. Both builds use the same application ID with different signing keys.

```powershell
.\gradlew.bat :app:installDebug
.\gradlew.bat :app:connectedDebugAndroidTest
```

The debug APK is at `app/build/outputs/apk/debug/app-debug.apk`. Both lint reports are under `app/build/reports/`. To run the IDE inspections, use **Code → Inspect Code** in the synced Android Studio project. The **Transfer gallery** Compose preview is in `app/src/debug/java/cc/snapcopy/app/ui/TransferGalleryPreview.kt`.

- JVM tests cover transfer links, filenames, selection, progress and retries. MockWebServer exercises malformed lists, partial and chunked downloads, original bytes and cancellation during a blocked read. Robolectric checks launcher icons and first-save behavior on Android 8.
- Device tests cover the bundled QR decoder, Scan button, app links, gallery layout, rotation, screen dimming, launcher icons and storage. The folder permission test opens the system picker in a temporary folder.
- [Test the signed APK](docs/github-releases.md#verify-scanning-in-the-release-apk) to check camera permissions and scanning after release optimization. The six [sample photos](app/src/debug/res/drawable-nodpi/) can be used to compare downloaded files with the originals.

For dependency reviews, run `.\gradlew.bat :app:dependencies --configuration releaseRuntimeClasspath` to see what ships in the app. Use `debugUnitTestRuntimeClasspath` and `debugAndroidTestRuntimeClasspath` for the test suites. Run `.\gradlew.bat :buildEnvironment` to see the build plugins and the patched libraries pinned in the root build script.

To exercise the app’s link handler locally, replace `TRANSFER_ID` with a transfer ID and start the activity explicitly.

```sh
adb shell am start -W -a android.intent.action.VIEW -d "https://snapcopy.cc/download/TRANSFER_ID" -n cc.snapcopy.app/.MainActivity
```

The production API base is `https://snapcopy.cc/api/`. The API returns display names, original-file tokens, byte sizes, and optional preview URLs. Preview requests stay within the API path prefix. Coil sizes previews for the display and reuses them in memory with disk caching disabled. Downloads stream the original response into a newly created document. The client honors Unicode attachment names and preserves files already at the destination. [API contract](https://github.com/ricardosaracino/snap-copy-api/blob/main/openapi.yaml)

## GitHub release APK

The Windows [release script](scripts/build-release.ps1) builds and verifies the [signed APK](releases/latest/download/snapcopy.apk) and writes its [SHA-256 checksum](releases/latest/download/snapcopy.apk.sha256). It requires the release key and Android SDK Command-line Tools (latest) for the scanner packaging check.

See the [GitHub release guide](docs/github-releases.md) for signing, testing and publishing instructions.

## Play release and verified links

1. Set the release version and increment `versionCode` for each Play upload. Run `.\gradlew.bat :app:bundleRelease` to build the optimized bundle at `app/build/outputs/bundle/release/app-release.aab`.
2. Use Android Studio’s **Generate Signed App Bundle or APK → Android App Bundle** with your upload key for a Play submission. Keep the keystore and its credentials outside the repository. The command-line release build produces an unsigned bundle. The 512 × 512 listing artwork is available in [store/play-icon.png](store/play-icon.png). [Play App Signing](https://developer.android.com/studio/publish/app-signing)
3. Start with [assetlinks.json](assetlinks.json), which contains the GitHub APK’s signing fingerprint. If Google Play uses another key, add the SHA-256 fingerprint from **App signing key certificate** in Play Console to the same `sha256_cert_fingerprints` array. Keep the existing fingerprint so both builds can open verified links. [Android website association guide](https://developer.android.com/training/app-links/configure-assetlinks)
4. Serve the file at `https://snapcopy.cc/.well-known/assetlinks.json` with HTTP 200 and the `application/json` content type. Route this path ahead of the website’s HTML fallback.

Install the Play-signed build from an internal testing track. On Android 12 or newer, request verification and check that `snapcopy.cc` reports `verified`. Run the second command again after the device has had time to fetch the association.

```sh
adb shell pm verify-app-links --re-verify cc.snapcopy.app
adb shell pm get-app-links cc.snapcopy.app
```

On a Galaxy, scan a new transfer with the app closed, then scan a second transfer with the app open. Check **Open supported links** in the app settings. Test the same QR on a device without the app to verify browser fallback. Toggle **Apply palette to app icons** on a supported launcher to check both the brand icon and its monochrome lightning-bolt cutout. [App Links verification](https://developer.android.com/training/app-links/verify-applinks)

## Privacy Policy

Anyone with the transfer link or QR code can view previews and download the files while they’re available. Share the link or code only with the intended recipients.

The Android app scans QR codes on your device. It connects to Snap Copy to load the file list, fetch previews and download the files you select. The app remembers your save folder. Files you save there remain available after the transfer expires.

The [Snap Copy Privacy Policy](https://snapcopy.cc/privacy-policy) explains how the service stores and removes files and how to contact us with privacy questions.

## License

MIT © 2026 Ricardo Saracino. The launcher mark and fallback artwork come from the Snap Copy web project. [License](LICENSE) · [Source artwork](https://github.com/ricardosaracino/snap-copy/tree/main/src)
