# Snap Copy for Android

Snap Copy saves original files from [snapcopy.cc](https://snapcopy.cc/) to your phone. With [Reverse Copy](#reverse-copy), you can also send files from your phone to your computer. It runs on Android 8.0 or newer.

**[Open Snap Copy](https://snapcopy.cc/)** · [Screenshots](#screenshots) · [Reverse Copy](#reverse-copy) · [Receiving files](#receiving-files) · [Architecture](#architecture) · [Development](#development) · [Build and test](#build-and-test) · [GitHub APK](#github-release-apk) · [Play release](#play-release-and-verified-links)

[Privacy policy](PRIVACY.MD) · [MIT license](LICENSE) · [Agent guide](AGENTS.md) · [Changelog](CHANGES.md)

## Screenshots

The screenshots show the home screen, a Standard Share with three photos selected and an unlocked Secure Share with photos and documents. See [Burn after download](#burn-after-download) for the sender and recipient views.

<p align="center">
  <a href="docs/screenshots/home.png"><img src="docs/screenshots/home.png" width="32%" alt="Home screen with Dedup and Scan centered together"></a>
  <a href="docs/screenshots/before-download.jpg"><img src="docs/screenshots/before-download.jpg" width="32%" alt="Standard Share with three photos selected and Download to the right of Dedup and Scan"></a>
  <a href="docs/screenshots/transfer-gallery.jpg"><img src="docs/screenshots/transfer-gallery.jpg" width="32%" alt="Unlocked Secure Share with Lock beside Options and Dedup, Scan and Download along the bottom"></a>
</p>

## Architecture

[MainActivity](app/src/main/java/cc/snapcopy/app/MainActivity.kt) opens transfer links from Android or the QR scanner.
[GalleryViewModel](app/src/main/java/cc/snapcopy/app/GalleryViewModel.kt) manages downloads, retries and duplicate cleanup. [GalleryState](app/src/main/java/cc/snapcopy/app/GalleryState.kt) tracks the files, selections, transfer results and key prompt. When you leave the app, MainActivity passes the saved privacy preference to GalleryViewModel. By default it clears the gallery. If you choose to resume, it keeps the transfer and locks Secure Share.
Both download modes use [TransferApi](app/src/main/java/cc/snapcopy/app/data/TransferApi.kt). Each file in a transfer has a separate UUID. The gallery uses it for selection, previews, downloads and retries. Replacing a file gives it a new UUID and leaves previously saved copies on the device. Dashed arrows show the paths specific to Secure Share and Secure Copy.

While the activity is started, [TransferEvents](app/src/main/java/cc/snapcopy/app/data/TransferEvents.kt) watches for changes to the visible transfer. During uploads one private subscription covers file changes and receipts, including deletions without a receipt. [EventSocket](app/src/main/java/cc/snapcopy/app/data/EventSocket.kt) requests a single-use ticket per subscription with `POST /api/v2/event-tickets` and shares a WebSocket at `/api/v2/events`. GalleryViewModel refreshes the receiving file list over HTTPS after subscription and on each new revision. Sender checks private status when receipts or files change, even after a download is confirmed. The event stream carries no file contents. When the last subscription ends, the socket closes independently of downloads and receipt confirmations.

[Sender](app/src/main/java/cc/snapcopy/app/Sender.kt) checks the private link, stages documents in the existing gallery, skips documents already in the queue and streams the selected originals through [ReverseApi](app/src/main/java/cc/snapcopy/app/data/ReverseApi.kt). Secure Copy publishes the v2 manifest for the transfer UUID before sending any ciphertext. Android validates the returned file UUID and the encrypted filename separately. Retries reuse the local selection, manifest and encrypted filename.

Web or Windows creates the transfer and displays the private QR code. Android checks the upload window with `GET /api/v2/receive/:uuid?mode=standard` or `mode=secure`. The response includes a separate receipt token. The sender uses it for `receipt` tickets and private status requests while the invitation is active. The write token authorizes uploads and burn edits. Both stay in memory.

Public listings contain `files` with a required `burn` setting per file. Each original GET returns `X-Snap-Copy-Claim`. [DownloadClaim](app/src/main/java/cc/snapcopy/app/data/DownloadClaim.kt) confirms only after verification and local publication. It releases on failure or cancellation. A missing acknowledgement leaves the local file saved. Previews never consume a file.

Each download batch uses one [TransferRequests](app/src/main/java/cc/snapcopy/app/data/TransferRequests.kt) instance for cancellation, folder names and a reusable buffer. The app clears the buffer after each file. [AndroidStorage](app/src/main/java/cc/snapcopy/app/data/AndroidStorage.kt) saves new files in Downloads through MediaStore or writes to a folder selected in Android. For cleanup, MainActivity opens Android settings or the folder picker when needed. [AndroidDuplicateStorage](app/src/main/java/cc/snapcopy/app/data/AndroidDuplicateStorage.kt) reads the granted folder or lists Downloads directly with All files access.

```mermaid
flowchart TD
  link[Verified app link] --> activity[MainActivity]
  scanner[QrCameraActivity] -->|Scanned link| activity
  activity -->|Open transfer| gallery[GalleryViewModel]
  activity -->|Apply privacy preference on leaving| gallery
  activity <-->|Request cleanup access| access[Android settings or folder picker]
  screen[SnapCopyScreen] -->|User actions| gallery
  gallery --> state[GalleryState]
  state -->|Render| screen
  activity <-->|Choose files| picker[Android document picker]
  gallery --> sender[Sender]
  sender -->|Stage new documents| state
  sender -->|Stream selected files| reverse[ReverseApi]
  gallery -->|Observe visible transfer| events[TransferEvents]
  sender -->|Watch private status| events
  events -->|Subscribe by transfer and mode| socket[EventSocket]
  socket -->|POST /api/v2/event-tickets| backend[Snap Copy API]
  socket <-->|WebSocket /api/v2/events| backend
  gallery -->|List by transfer UUID| transfer[TransferApi]
  gallery -->|Download by file UUID| transfer
  gallery -->|Choose folder and check access| storage[AndroidStorage]
  storage -->|Save in Downloads| media[MediaStore.Downloads]
  gallery -->|Find and remove duplicates| cleanup[Deduplicator]
  transfer -->|Standard Share| standard[StandardApi]
  transfer -.->|Secure Share| secure[SecureApi]
  transfer -->|Save files| storage
  transfer -->|Confirm or release| claim[DownloadClaim]
  claim -->|Standard or Secure claim route| backend
  transfer -->|Run HTTP calls| requests[TransferRequests]
  storage -->|Copy file contents| requests
  gallery -->|Cancel requests| requests
  standard -->|/api/v2/download| backend
  standard -->|/api/v2/thumbnail| backend
  reverse -->|GET /api/v2/receive/:uuid| backend
  reverse -->|Read private status or update burn in either mode| backend
  reverse -->|POST /api/v2/upload/:uuid| backend
  reverse -.->|PUT /api/v2/secure/manifest/:uuid| backend
  reverse -.->|POST /api/v2/secure/upload/:uuid| backend
  sender -.->|Encrypt on device| keys[SecureKeys]
  secure -.->|/api/v2/secure| backend
  secure -.->|Decrypt using the encrypted filename| keys
  cleanup --> local[AndroidDuplicateStorage]
  local -->|All files access| downloads[Download directory]
  local -->|Folder grant| documents[DocumentsContract]
  storage -->|Save in chosen folder| documents
```

## Reverse Copy

1. Open [Snap Copy](https://snapcopy.cc/) on your computer. From the transfer menu choose **Receive with Standard Copy** or **Receive with Secure Copy**. Leave the QR code open.
2. On your phone, tap **Scan** and scan the private QR code, or open the full private link. For Secure Copy, enter a key or tap **Generate passphrase** for six random words. Type the same key in **Confirm key**, then tap **Continue**. You’ll need this key on your computer.
3. In **Upload**, tap **Choose files** and review the gallery. Tap a tile to change its selection. Tap **Burn** between **Scan** and **Upload** to set [burn after download](#burn-after-download) for all eligible files, or tap a tile’s flame to change just that file. Nothing uploads until you tap **Upload**. Keep the app open while sending.
4. **Uploaded** marks completed files. **Cancel** stops the current batch and leaves completed files available. Tap a failed tile for details. After sending any remaining selection, tap **Retry failed** to resend failures. Change burn on sent files until they transfer. **Transferred** means the recipient’s app confirmed the download. **Burned** appears briefly before the row disappears. A browser may confirm before the file reaches disk. You can add files until the upload link closes.

Choose more files at any time between batches. Picking the same document again keeps its selection and **Uploaded** or **Failed** badge. In Standard Copy, Snap Copy numbers different documents that share a name in your queue. Uploading a name already on the server replaces that file. In Secure Copy, each file has its own encrypted name. On Android 10 and newer, Snap Copy also sends encrypted image previews when the document provider supplies them.

<p align="center">
  <a href="docs/screenshots/set-transfer-key.png"><img src="docs/screenshots/set-transfer-key.png" width="32%" alt="Enter a Secure Copy key or generate a passphrase and confirm it"></a>
  <a href="docs/screenshots/review-uploads.jpg"><img src="docs/screenshots/review-uploads.jpg" width="32%" alt="Standard Copy with four of six photos selected for upload"></a>
  <a href="docs/screenshots/review-secure-uploads.jpg"><img src="docs/screenshots/review-secure-uploads.jpg" width="32%" alt="Secure Copy with burn enabled for all files and four of six photos selected"></a>
</p>

With the default **Clear gallery on opening** setting, switching apps cancels outgoing uploads. Opening the system picker keeps the session open. **Resume last gallery** can keep an active link in memory, but Android cannot restore it after restarting the app process.

## Receiving files

1. Open the transfer link on your phone, or tap **Scan** in Snap Copy and allow camera access to scan the QR code.
2. For Secure Share, enter the key the sender gave you separately and tap **Continue**. In **Download**, all files start selected. Tap a tile to change the checkmark at the top left. An orange flame at the top right means [burn after download](#burn-after-download) is on.
3. Open **Options (⋮) → Save location** to check where files will go. To change it, select an option and tap **Continue**. Then tap **Download**. A **Saved** badge marks each completed file that stays in the share. The **ignored** count shows how many files you left unselected. Snap Copy remembers your choice and highlights the active folder.

In an unlocked secure gallery, tap **Lock** beside **Options** at the top right to require the key again. An active download can finish with the gallery hidden. Saved files are ordinary decrypted copies and remain available after you lock the transfer.

Changing the theme, rotating the phone or returning from the scanner, folder picker or access settings keeps an unexpired session open.

<p align="center">
  <a href="docs/screenshots/transfer-key.png"><img src="docs/screenshots/transfer-key.png" width="32%" alt="Secure Share prompt with an empty transfer key field"></a>
  <a href="docs/screenshots/after-download.jpg"><img src="docs/screenshots/after-download.jpg" width="32%" alt="Gallery showing three photos saved, three ignored and no failures"></a>
  <a href="docs/screenshots/retry-failed.jpg"><img src="docs/screenshots/retry-failed.jpg" width="32%" alt="Download results with one failed photo and Retry failed in the bottom bar"></a>
</p>

The bottom bar expands to show **Download** on the right when a transfer contains files. It shrinks back to **Dedup** and **Scan** when you return home. The scrollbar uses your theme’s accent color and fades when you stop scrolling. Closing the scanner leaves your current transfer unchanged.

### Burn after download

**Sending** — Tap the flame at the top right of a tile to change that file’s burn setting. The **Burn** button after **Scan** changes all eligible files. It appears only while you can edit at least one upload. The button uses the theme’s primary color. An orange flame on a file means burn is on. After a confirmed download, the shared copy disappears. The **Upload** header keeps the totals.

<p align="center">
  <a href="docs/screenshots/burn-settings.jpg"><img src="docs/screenshots/burn-settings.jpg" width="32%" alt="Upload with an orange flame on Waterfront and a white flame on Hillside"></a>
  <a href="docs/screenshots/burned.jpg"><img src="docs/screenshots/burned.jpg" width="32%" alt="Waterfront marked Burned and Hillside marked Transferred after two confirmed downloads"></a>
  <a href="docs/screenshots/after-burn.jpg"><img src="docs/screenshots/after-burn.jpg" width="32%" alt="Hillside remains in the share and the header still shows two sent, two transferred and one burned"></a>
</p>

**Receiving** — An orange flame marks a file that will leave the share after you save it. In this example both files have burn enabled. Once the service confirms the saves, the share is empty and both photos are on your phone.

<p align="center">
  <a href="docs/screenshots/burn-files.jpg"><img src="docs/screenshots/burn-files.jpg" width="32%" alt="Download with both photos selected and an orange flame on each"></a>
  <a href="docs/screenshots/burning.jpg"><img src="docs/screenshots/burning.jpg" width="32%" alt="One photo saved and burned while the second awaits confirmation"></a>
  <a href="docs/screenshots/burn-complete.png"><img src="docs/screenshots/burn-complete.png" width="32%" alt="An empty share showing two saved and two burned with both local copies kept"></a>
</p>

### Options

Tap **⋮** in the top right of the home screen or gallery. Choose a setting and tap **Continue** to apply it or **Cancel** to discard your changes.

- **Theme** — **Snap Copy** uses fuchsia on charcoal. **System** follows light or dark mode and uses your device’s colors on Android 12 and newer. The floating buttons and Options menu share a translucent charcoal background in both themes. On Android 12 and newer, the app blurs the background behind the menu and floating controls.
- **Save location** — Check or change the folder used for downloads and duplicate cleanup.
- **Privacy** — **Clear gallery on opening** is on by default. After you go Home or switch apps, Snap Copy returns to the home screen. Your downloaded files stay in place. Choose **Resume last gallery** to return to the current transfer when available. Secure transfers still require the key again.

<p align="center">
  <a href="docs/screenshots/theme.png"><img src="docs/screenshots/theme.png" width="32%" alt="Theme with Snap Copy selected and System available"></a>
  <a href="docs/screenshots/save-location.png"><img src="docs/screenshots/save-location.png" width="32%" alt="Save location with Downloads selected and an option to browse folders"></a>
  <a href="docs/screenshots/privacy.png"><img src="docs/screenshots/privacy.png" width="32%" alt="Privacy with Clear gallery on opening selected and Resume last gallery available"></a>
</p>

### Save location and duplicate cleanup

| Android version      | Default save location                     | Change the location                                                                              |
| -------------------- | ----------------------------------------- | ------------------------------------------------------------------------------------------------ |
| Android 10 and newer | `Download/`                               | Choose **Browse folders** for another directory. Choose **Downloads** to return to `Download/`.  |
| Android 8 and 9      | Choose a directory on the first download. | Open **Save location**. To change folders later, select **Browse folders** and tap **Continue**. |

Saving new files in Downloads needs no storage permission. Snap Copy keeps any folder you selected through **Browse folders**. Files saved under the previous default stay in `Download/Snap Copy/`. To use that folder again, choose it through **Browse folders**.

For a custom folder, Snap Copy reads existing names once per batch. If a name is taken, it tries numbered copies such as `photo (1).jpg` and remembers where to continue for the next file. If the folder provider leaves out information needed to save files safely, choose another folder and retry.

Tap **Dedup** to find identical files in the save folder, even if their names differ. Snap Copy keeps one dialog open throughout cleanup. If Android needs permission, grant access and return to the dialog.

Choose **Keep newest** or **Keep oldest**. Snap Copy uses the last modified date, then the filename and file identifier to break ties. Tap **Continue** to scan. Review the count and total size before tapping **Delete**. The dialog then shows deletion progress and how many files were deleted or skipped. If the scan finds no duplicates, it goes straight to the result. Cancelling stops further deletions. Snap Copy can’t restore files it has already deleted.

<p align="center">
  <a href="docs/screenshots/deduplicate.png"><img src="docs/screenshots/deduplicate.png" width="32%" alt="Deduplicate files with Keep newest and Keep oldest available before continuing"></a>
</p>

Each scan checks files saved by any app directly in the selected folder. Snap Copy skips subfolders, incomplete files and files with missing or conflicting information. It compares the contents and rechecks both files before deleting a copy.

- **Downloads on Android 11 and newer** — Choose **Downloads** in Snap Copy. Android disables **Use this folder** for the top-level `Download/` directory in its [folder picker](https://developer.android.com/training/data-storage/shared/documents-files#access-restrictions). Tap **Dedup → Open settings**, allow **All files access** and return to Snap Copy. Declining stops the scan.
- **Downloads on Android 10** — Allow access to `Download/` in the folder picker when prompted.
- **A folder selected with Browse folders** — Snap Copy uses the existing folder permission.

### Refreshing and downloading files

The bundled QR scanner works offline and accepts only Snap Copy transfer links. Loading a transfer and downloading files require a connection. If loading fails, reconnect and tap **Retry** or scan the same code again.

The file list updates while the gallery is open, even when it starts empty. If the connection drops, Snap Copy reconnects and checks the file list again. Changes that arrive during a download wait until the batch finishes. You can still refresh manually if live updates are unavailable.

In both **Upload** and **Download**, a file removed from the share shows **Deleted** in red for one second. You can no longer select or retry it. Originals and saved copies stay on your phone.

<p align="center">
  <a href="docs/screenshots/remote-deletion.jpg"><img src="docs/screenshots/remote-deletion.jpg" width="32%" alt="Upload with one file marked Uploaded and the other marked Deleted"></a>
</p>

Pull down on the header to refresh the transfer and retry missing previews without losing your place. At the top of the gallery, you can also pull down on the file grid. An Android toast shows **Files refreshed** or an error. If the refresh fails, tap **Retry** in the gallery.

With **Resume last gallery** enabled, Standard Share also refreshes when you return to the app. A refresh keeps selections and results for the same file UUID, even if the size or expiry changes. A replacement gets a new UUID and starts selected, with its own preview and no previous **Saved** or **Failed** badge. Your saved copy stays on the phone.

In an unlocked Secure Share gallery, refreshing reuses previews for unchanged files and retries missing previews. Snap Copy skips expired files and checks expiry again when the server responds.

The gallery header takes up about a third of the screen and shrinks as you scroll. It shows the first image with a working preview in the transfer’s original order, even when the first file is a document. On Android 12 and newer, the photo fades into a blur behind the title and counts. Older devices use a translucent tint. If the transfer is empty or all previews are unavailable, the header shows the bundled Snap Copy artwork.

Wide photos fill a row and narrower photos share the available width. Screen readers announce filenames even though tiles hide them. Green badges mark successful transfers, orange marks pending work and red marks failures, deletions and burns. A file can still be saved if its preview is unavailable.

During a download, **Cancel** keeps completed files and removes partial output. A file whose size differs from the transfer list gets a **Failed** badge. Tap the badge for the reason or **Retry failed** to download only the failed files. Cancelling a retry keeps unfinished files marked for retry. Rotating the phone preserves the active download.

Keep the app open while downloading. The download dialog keeps the screen awake and dims it after 30 seconds without interaction. Touching the screen or using a key restores the previous brightness and restarts the timer. Finishing, cancelling, or leaving the app restores normal screen behavior.

## Development

Snap Copy supports Android 8.0 (API 26) and newer, targets Android 16 (API 36), and compiles against SDK 37.1. Its application ID is `cc.snapcopy.app`. The gallery uses Jetpack Compose Foundation, Material 3 and Coil 3.7. CameraX provides the camera preview and bundled ML Kit reads QR codes. OkHttp streams the original files.

The standard and round launcher icons share a fuchsia (`#ED6AFF`) foreground with a transparent lightning-bolt cutout on near-black (`#09090B`). Android 13 and newer can use the monochrome layer for themed icons. The [editable SVGs](docs/reusable/) include the mark, mask, launcher foreground, Play icon and in-app cover.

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

The debug APK is at `app/build/outputs/apk/debug/app-debug.apk`. Both lint reports are under `app/build/reports/`. To run the IDE inspections, use **Code → Inspect Code** in the synced Android Studio project.

- JVM tests cover transfer links, key entry, selection, refreshes, progress, cancellation and retries. MockWebServer exercises multipart uploads, secure manifests, streamed downloads and handling a closed upload link. Robolectric checks Android 8 behavior and providers that return extra, reordered or missing document metadata. The storage tests cover repeated rows and conflicting information before and after confirmation.
- [WebSocket tests](app/src/test/java/cc/snapcopy/app/TransferEventsTest.kt) use MockWebServer to verify shared connections, ticket renewal, cancellation and recovery. [Lifecycle tests](app/src/androidTest/java/cc/snapcopy/app/LifecycleDeviceTest.kt) check subscription ownership across backgrounding and rotation during a save.
- Reverse Copy device tests check the centered upload heading, selection, Burn availability, Lock placement beside Options across themes, receipt totals after a tile disappears, key validation and passphrase generation. They also decrypt uploaded filenames, previews and files using the download client.
- Device tests cover QR scanning, app links, gallery layout, Options, privacy preferences, rotation, screen dimming, launcher icons, storage and duplicate confirmation. Secure Share tests use local samples and check theme changes, manual locking, returning from the folder picker, clearing typed keys and cancelling preview requests.
- [Test the signed APK](docs/github-releases.md#verify-the-release-apk) to check scanning, both transfer directions, same-name replacements and duplicate cleanup after release optimization. Use the six [sample photos](app/src/debug/res/drawable-nodpi/) to compare downloaded files with the originals.

### Refresh the screenshots

The [debug previews](app/src/debug/java/cc/snapcopy/app/ui/TransferGalleryPreview.kt) use bundled sample photos, empty key fields and the default theme. Six previews show burn settings, confirmation and the resulting galleries. Another shows a remote deletion. They require no live transfer. On Windows, install Android CLI with preview rendering support. In a PowerShell session that allows local scripts, run the [screenshot script](scripts/update-screenshots.ps1) from the project root.

```powershell
.\scripts\update-screenshots.ps1
```

Use `-AndroidCli` to supply a different executable path. The script renders into `build/screenshots/`, checks all 20 images at 1134 × 2016, exports photo galleries as JPEGs and keeps the other screens as PNGs. It copies four matching JPEGs to the [Google Play listing](store/phone-screenshots/). Review the [full set](docs/screenshots/) for clipping, correct selection counts and legible controls.

### Inspect dependencies and app links

For dependency reviews, run `.\gradlew.bat :app:dependencies --configuration releaseRuntimeClasspath` to see what ships in the app. Use `debugUnitTestRuntimeClasspath` and `debugAndroidTestRuntimeClasspath` for the test suites. Run `.\gradlew.bat :buildEnvironment` to see the build plugins and the patched libraries pinned in the root build script.

To exercise the link handler locally, run one of these commands with a real transfer ID. Secure Share requires a UUID. Enter the transfer key only in the app.

```sh
adb shell am start -W -a android.intent.action.VIEW -d "https://snapcopy.cc/download/TRANSFER_ID" -n cc.snapcopy.app/.MainActivity
adb shell am start -W -a android.intent.action.VIEW -d "https://snapcopy.cc/secure/download/TRANSFER_UUID" -n cc.snapcopy.app/.MainActivity
```

### File UUIDs in API v2

Android 2.1.1 requires the [file UUID contract](handoffs/file-uuids.md) on `/api/v2`. Before rollout, verify the server returns a canonical lowercase UUID v4 in `uuid` for every listed and uploaded file. Missing, invalid or repeated IDs invalidate the listing. Missing or invalid IDs fail the upload acknowledgement. Older deployments that return only name-based identifiers are incompatible.

The scanned link identifies the transfer. For an individual file Android requests `GET /download/:transferUuid/:fileUuid` or `GET /thumbnail/:transferUuid/:fileUuid` relative to the API base below. Standard Share also supports `GET /thumbnail/large/:transferUuid/:fileUuid`. A stale request cannot select another file by name. Secure Share uses the encrypted `filename` for local name decryption and authentication of previews and originals. A failed secure request never falls back to Standard Share.

| Link path                        | Client        | API base                             |
| -------------------------------- | ------------- | ------------------------------------ |
| `/download/{id}`                 | `StandardApi` | `https://snapcopy.cc/api/v2/`        |
| `/secure/download/{id}`          | `SecureApi`   | `https://snapcopy.cc/api/v2/secure/` |
| `/send/{uuid}#writeToken`        | `ReverseApi`  | `https://snapcopy.cc/api/v2/`        |
| `/secure/send/{uuid}#writeToken` | `ReverseApi`  | `https://snapcopy.cc/api/v2/`        |

Test private links with the scanner. Keep real tokens out of shell history. The client uses the fragment as a bearer token for status and writes. The service sets the upload deadline when the computer creates the transfer.

Standard Share uses attachment names and same-origin gallery preview URLs. Secure Share fetches the v2 manifest after key entry and uses libsodium to unlock it locally. It authenticates filenames and streams files in 1 MiB records. Encrypted previews load on demand. The cover and its tile share one request and bypass Coil’s memory and disk caches. Both clients preserve existing files at the destination.

## GitHub release APK

The Windows [release script](scripts/build-release.ps1) builds and verifies the [signed APK](releases/latest/download/snapcopy.apk) and writes its [SHA-256 checksum](releases/latest/download/snapcopy.apk.sha256). It requires the release key and Android SDK Command-line Tools (latest) for the scanner packaging check.

See the [GitHub release guide](docs/github-releases.md) for signing, testing and publishing instructions. Keep [GitHub release notes](CHANGES.md) and [Google Play notes](CHANGES_STORE.md) under **Unreleased** until preparing a release. For the repository social preview, use the 1280 × 640 [Snap Copy Android artwork](docs/github/snap-copy-android-github-1280x640.png) or the [logo-only version](docs/github/snap-copy-android-github-logo-only-1280x640.png).

[![Snap Copy for Android transferring photos to a phone](docs/github/snap-copy-android-github-1280x640.png)](docs/github/snap-copy-android-github-1280x640.png)

## Play release and verified links

This build declares `MANAGE_EXTERNAL_STORAGE` for duplicate cleanup in Downloads. Before submitting to Google Play, review the [All files access policy](https://support.google.com/googleplay/android-developer/answer/10467955), confirm eligibility and obtain approval through the Permissions Declaration Form. A build with this permission requires approval even when users can decline access.

1. Set the release version and increment `versionCode` for each Play upload. If the APK signing key is also your Play upload key, run `.\scripts\build-release.ps1 -IncludePlayBundle` on Windows. The [release script](scripts/build-release.ps1) verifies the signed APK and writes the signed Play bundle and checksum under `build/play-release/<versionName>-<versionCode>/`. The intermediate bundle from `.\gradlew.bat :app:bundleRelease` is unsigned.
2. If Play uses a separate upload key, use Android Studio’s **Generate Signed App Bundle or APK → Android App Bundle** with that key. Keep signing credentials out of version control. Use the [512 × 512 icon](store/play-icon.png), [1024 × 500 feature graphic](store/play-feature.png) and [phone screenshots](store/phone-screenshots/) for the Play listing. The [alternative icon backgrounds](docs/store-icons/) are for comparison. [Play App Signing](https://developer.android.com/studio/publish/app-signing)
3. Start with [assetlinks.json](assetlinks.json), which contains the GitHub APK’s signing fingerprint. If Google Play uses another key, add the SHA-256 fingerprint from **App signing key certificate** in Play Console to the same `sha256_cert_fingerprints` array. Keep the existing fingerprint so both builds can open verified links. [Android website association guide](https://developer.android.com/training/app-links/configure-assetlinks)
4. Serve the file at `https://snapcopy.cc/.well-known/assetlinks.json` with HTTP 200 and the `application/json` content type. Route this path ahead of the website’s HTML fallback.

Install the Play-signed build from an internal testing track. On Android 12 or newer, request verification and check that `snapcopy.cc` reports `verified`. Run the second command again after the device has had time to fetch the association.

```sh
adb shell pm verify-app-links --re-verify cc.snapcopy.app
adb shell pm get-app-links cc.snapcopy.app
```

On a Galaxy, scan a new transfer with the app closed, then scan a second transfer with the app open. Check **Open supported links** in the app settings. Test the same QR on a device without the app to verify browser fallback. Toggle **Apply palette to app icons** on a supported launcher to check both the brand icon and its monochrome lightning-bolt cutout. [App Links verification](https://developer.android.com/training/app-links/verify-applinks)

## Privacy Policy

Anyone with a Standard Share link or QR code can view previews and download available files. Secure Share also requires a key to read the contents. Share that key separately from the link.

Snap Copy scans QR codes on your device. On Android 13 and newer, Snap Copy asks Android to hide transfer previews in Recent apps. Secure Share also requests screenshot protection while the key prompt or gallery is open. Switching apps or tapping **Lock** closes the secure gallery. Saved files remain readable in the folder you chose.

The [Android privacy policy](PRIVACY.MD) explains what the service receives, how the app handles transfer keys and downloads, and what the scanner and duplicate cleanup can access. The [Snap Copy Privacy Policy](https://snapcopy.cc/privacy-policy) explains how the service stores and removes files and how to contact us with privacy questions.

## License

[MIT License](LICENSE) · Copyright © 2026 Ricardo Saracino

[Android artwork](docs/reusable/) · [Original web artwork](https://github.com/ricardosaracino/snap-copy-web/tree/main/src)

The [English BIP39 word list](app/src/main/assets/bip39_english.txt) comes from `@scure/bip39` 2.5.0 under the [MIT license](app/src/main/assets/licenses/scure_bip39.txt).
