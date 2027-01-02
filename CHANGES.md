# Changelog

## Unreleased

### Added

- Confirm completed downloads in both modes. Use **Burn** for eligible uploads or tap an individual file’s flame. Show live transfer receipts in Reverse Copy. Keep saved copies on the device when the service removes a file.
- Document proposed Android features and their acceptance tests in the [implementation handoffs](handoffs/README.md).
- Add Reverse Copy for Standard Copy and Secure Copy. Scan a private upload QR code or open its link, choose files and review the selection in the gallery before uploading. Track progress, cancel and retry failed uploads.
- Generate a six-word Secure Copy passphrase on the device or enter a key. Show or hide each field independently and require a matching confirmation before continuing.

### Improved

- Limit the expanded gallery header to about 35% of the screen so more files are visible. Center **Upload** and **Download** above a single line of counts. On Android 12 and newer, blur the photo behind both lines as the header collapses. Use a translucent tint on older devices.
- Place **Lock** beside **Options** for unlocked secure transfers. Show **Burn** in the theme’s primary color between **Scan** and **Upload** only when a file can be changed. Move selection to the top left of each tile and show an orange flame at the top right when burn is on. Remove the upload deadline and explanatory text from the gallery.
- Use the same translucent charcoal background for the Options menu, floating controls and burn buttons in all themes. On Android 12 and newer, blur the area behind each floating button, menu and action bar while keeping icons and text sharp.
- Hide filenames on gallery tiles while keeping them available to screen readers. Use rounded, dark badges with green text for Uploaded, Saved and Transferred, orange for Pending and Burning, and red for Failed, Deleted and Burned.
- Refresh open receiving galleries automatically and after reconnecting. Combine bursts of changes and wait for active downloads to finish before updating the gallery.
- Skip repeated document picks before querying the provider. Keep existing selections and upload results when adding more files.
- Reuse gallery selections and results on metadata-only refreshes. Reduce allocations when scanning folders with many unique files.

### Fixed

- Remove remotely deleted files from selection and retries in both galleries. Show **Deleted** for one second and preserve local originals and saved copies. Keep duplicate cleanup open if the transfer becomes unavailable.
- Keep burned files in the sent and saved totals after their tiles disappear.
- Track each file by its server UUID so a replacement with the same name, size and expiry starts with a fresh selection, preview and download result. Keep previously saved copies on the device.
- Ignore late progress from cancelled or completed batches. Check file expiry again when a download response arrives, before opening the destination.
- Skip conflicting folder entries during duplicate scans and recheck them after confirmation, before deleting any copy.
- Hide the upload percentage after a file fails so later uploads don’t count the failed file as fully transferred. Keep the sent, failed and ignored counts visible.

### Security

- Keep write tokens out of saved screen state and API URLs. Encrypt Secure Copy filenames, originals and optional previews locally and confirm manifest publication before uploading.

### Technical Changes

- Require UUID v4 on all incoming links. Share access expiry checks and reject event revisions outside the safe integer range.

- Use one private subscription for receipt and file changes during Reverse Copy. Replace rejected tickets via HTTPS and ignore stale end events.
- Refresh the README and Google Play screenshots. Add six reproducible [burn previews](README.md#burn-after-download) for both transfer directions and a [remote deletion preview](README.md#refreshing-and-downloading-files).
- Check private upload status when the file list changes, including after a transfer is confirmed. Test remote deletion, replacement and access loss.
- Share one [WebSocket](handoffs/websockets.md) across foreground subscriptions. Use fresh HTTPS tickets, reject stale revisions and retry dropped connections with bounded backoff. The service must support `/api/v2/event-tickets` and `/api/v2/events` for live updates.
- Share cancellable HTTP handling for ticket requests and uploads. Cover reconnects, access denial, transfer switches, relocking and rotation during a save.
- Clarify Git permissions and track each handoff in the [status index](handoffs/README.md).
- Align README navigation and privacy formatting. Add [agent instructions](AGENTS.md#start-here) for QR scanning, sending and gallery checks.
- Check the computer’s private upload link and deadline through API v2. Stream selected documents to the existing transfer.
- Add transfer, encryption, picker and UI regression tests. Cover repeated picks, delayed responses, conflicting file information and cancellation across batches.
- Update the architecture diagram, privacy documentation, handoffs and signed APK checklist. Generate the README and Google Play screenshots together from Compose previews, including secure uploads and failed downloads.
- Share progress tracking, retry rules, key validation and filename handling across transfers. Share pending selection and accessibility state across choice dialogs. Use theme typography for gallery badges and counts.
- Reuse one download buffer per batch and clear it after each file, including failures and cancellations. Consolidate test setup and cover partial uploads, retry priority and filename fallbacks. Standardize Kotlin, Gradle and resource formatting.
- Update AndroidX Activity Compose to 1.13.1, Core KTX to 1.20.0, JNA to 5.19.1 and the JSON-java test dependency to 20261213.
- Document why duplicate cleanup in Downloads requires All files access on Android 11 and newer. Limit the lint exception to that permission and verify that saving files and checking a granted folder work without it.
- Require [file UUIDs](handoffs/file-uuids.md) in API v2 listings and upload responses. Use them for file requests and keep the encrypted filename for Secure Copy authentication. Deploy the matching API before rolling out this client.
- Test malformed and repeated UUIDs, stale requests, late results, secure previews and upload retries after lost responses.
- Set the Android version to 2.1.1 (code 18).

## [2.0.4] - Draft

### Improved

- Resize the centered bottom bar as actions appear or disappear. Keep the same spacing with two, three or four buttons. Place **Lock** first for unlocked secure transfers, followed by **Dedup**, **Scan** and **Download**. Keep **Retry failed** in the download position.
- Use the same translucent background for the bottom bar, **Back**, **Options** and scanner controls in all themes. Keep the gallery title and file count clear of both header buttons as the header collapses. Disable both gallery buttons together while the scanner opens.
- Show a slim scrollbar in the theme’s primary color while scrolling through the file grid.

### Technical Changes

- Test button spacing and alignment as gallery actions change. Refresh the README and Play listing screenshots and add previews of Theme, Save location and Privacy to the README.
- Set the Android version to 2.0.4 (code 16) and rebuild the signed GitHub APK and SHA-256 checksum.

## [2.0.3] - Draft

### Added

- Add a three-dot **Options** menu for **Theme**, **Save location** and **Privacy** on the home screen and in the gallery. Each dialog uses the same selection rows and Cancel and Continue actions.
- Add **Clear gallery on opening** as the default for Standard Share and Secure Share. Returning to the app starts at home while active downloads can finish with the gallery hidden. Saved files stay in place. Choose **Resume last gallery** to return to an available transfer and enter the key again for Secure Share.

### Improved

- Shorten the bottom bar’s **Deduplicate** label to **Dedup**. The dialog still says **Deduplicate files**.
- Keep duplicate cleanup in one dialog from the initial choice through scanning, review, deletion and results. When Android requires access, the same dialog stays open while Snap Copy checks the permission.
- Show access errors and save folder changes in the cleanup dialog. Keep the duplicate count, total size and explicit **Delete** confirmation before removing any files.
- Use native Android toasts for refresh results, invalid QR codes and camera settings errors. Keep **Retry** available in the gallery. Use the theme’s primary color for scanner text and request it for toast text where Android supports it.

### Technical Changes

- Document shared UI components in the project guidelines and test menu layout, saved preferences, native toast delivery and gallery behavior across app restarts and active downloads.
- Update the README and privacy policy for the new gallery settings and refresh the app and Play listing screenshots.
- Set the Android version to 2.0.3 (code 15) and rebuild the signed GitHub APK and SHA-256 checksum.

## [2.0.2] - Draft

### Improved

- Reuse the next available filename suffix when saving several files with the same name in a custom folder. A failed file creation leaves the name available for retry.
- Read file type, size and modification time together in Downloads. Reuse the digest and buffers within each duplicate scan and deletion, and keep the final byte comparison and metadata checks.
- Read secure previews into a single output buffer and verify the final record even for empty previews.

### Fixed

- Move **Lock** after **Scan** in the bottom bar to prevent accidental locking. **App colors** stays in the top right in both sharing modes and preserves file selections.

### Security

- Lock Secure Share when the gallery goes into the background. Require a fresh key on return and clear partial key entries. Keep the gallery hidden while a download finishes. Preserve the session during rotation and trips to the scanner, folder picker or access settings.

### Technical Changes

- Separate gallery state and selection rules from transfer operations. Share error handling, dialog state and preview sizing across screens.
- Cover secure gallery navigation, interrupted unlocks, duplicate scans with partial reads and filename collisions in regression tests.
- Refresh the Android privacy policy, README, architecture diagram, screenshots and Play listing images.
- Set version 2.0.2 (code 14) and add an optional signed Play bundle to the release script. Verify both artifacts and generate SHA-256 checksums.

## [2.0.1] - Draft

### Improved

- Save directly in `Download/` by default on Android 10 and newer without requiring cleanup permissions. Keep custom folder choices and leave existing files in `Download/Snap Copy/`. Select the old folder through **Browse folders** to use it again.
- Check files saved by any app directly in Downloads. **Deduplicate** requests All files access on Android 11 and newer, asks for folder access on Android 10 and reuses existing grants for custom folders. If access is denied, explain that the scan did not run.
- Use the same full-width rows in Save location, Deduplicate and App colors. Tap **Continue** to apply a selection or **Cancel** to discard it. Review the duplicate count and size before confirming deletion with a single warning that it can’t be undone.

### Fixed

- Fix Secure Share failing before checking the key in optimized Android builds. Show separate messages for a key mismatch, an expired or unavailable link, an invalid response, a connection problem or a device that cannot start Secure Share.

### Technical Changes

- Preserve the JNA constructor used to register libsodium and check for it in the optimized APK before signing. Test a four-character key from the dialog against a Web-compatible transfer.
- Cover default saves, files from other apps, permission changes and dialog choices in regression tests. Update the privacy policy and release guidance for All files access.
- Set the Android version to 2.0.1 (version code 13) and rebuild the signed GitHub APK and SHA-256 checksum.

## [2.0.0] - Draft

### Added

- Open a Secure Share link or scan its QR code. Enter the encryption key and tap **Continue** to preview or download files. Your key stays on this device. Tap **Lock** to close the secure gallery.
- Add **Deduplicate** before **Scan** to find identical files in the current save folder. Its icon shows a photo in front of a dashed frame. Choose **Keep newest** or **Keep oldest**, review the count and size, and confirm deletion. Show how many files were deleted or skipped, including when no duplicates were found. Explain how to include manual copies by choosing a subfolder. Built-in Downloads locations check only Snap Copy’s own files.
- Add **App colors** to switch between the default Snap Copy palette and system light or dark mode with dynamic colors on Android 12 and newer. Remember the selection across launches.
- Explain what Standard Share and Secure Share send to the service in the [Android privacy policy](PRIVACY.md). Cover transfer keys, Recent apps, screenshot protection, scanner diagnostics, decrypted downloads, folder permissions and duplicate cleanup.

### Improved

- Share dialog typography, spacing, actions and progress indicators. Highlight selected options with a tinted background and outline. Keep folder paths neutral and show duplicate choices side by side.
- Use Open Sans throughout the app. Bundle the variable font and its license so the font works offline.
- Update the adaptive launcher icon and app accent to `#ED6AFF` and use the shared Snap Copy wordmark on the in-app cover.
- Refresh the Google Play icon, feature graphic and phone screenshots. Add GitHub social previews, alternative icon backgrounds and editable SVGs. Show file selection, download results, Secure Share and duplicate cleanup in the README.
- Share a secure preview request between the gallery cover and its tile. Reuse unchanged previews within the same unlocked session. Preserve the existing gallery, selection and download results on an unchanged refresh while retrying failed previews.
- Hide file counts when the splash artwork is visible, including empty transfers and transfers without previews. Keep counts on photo covers.

### Fixed

- Keep cleanup results visible until dismissed, even when a transfer link arrives during deletion. Report the actual deletion count after cancellation.
- Keep selections and download results for unchanged secure files when response times vary. Allow retry if the secure session cannot start.
- Read folder names, write permissions and existing filenames by column name when a document provider returns extra or reordered columns. Stop saving or cleaning up if the provider omits required information.

### Security

- Unlock Secure Share v2 on the device. Authenticate filenames, previews and file records with libsodium. Keep keys out of URLs, saved state and server requests, and disable screen capture for secure transfers.

### Technical Changes

- Migrate downloads to API v2. Use the API’s file identifier for gallery selection, previews, downloads and retries. Share request handling, progress, cancellation and storage between Standard Share and Secure Share. Add LazySodium Android and JNA and cover the web client’s v2 compatibility vectors.
- Compare same-size files using SHA-256, then verify the contents of both copies and recheck folder access and file metadata before deletion. Skip unreadable or changed files.
- Reuse one adaptive launcher icon and omit three unused native binaries from the APK.
- Share save location handling, reuse gallery gradients and keep file status labels consistent with accessibility descriptions.
- Add reusable Compose previews for the README and Play screenshots, plus regression tests for folder metadata and gallery refreshes.
- Add a README diagram showing how the Android app handles Standard Share and Secure Share downloads.
- Maintain separate GitHub and Google Play release histories. Document secure link testing and the release checks for both transfer modes.

## [1.0.9] - Draft

### Improved

- When you return to a transfer, Snap Copy shows the splash screen while it refreshes the file list. You keep your place in the gallery and your selections for unchanged files.

### Security

- On Android 13 and newer, the Recent apps screen no longer shows a preview of your transfer.

### Technical Changes

- Cover foreground refresh failures and scroll restoration in tests. Update the project name, repository links and Play listing assets.

## [1.0.8]

### Added

- Pull down on the gallery header to refresh without losing your place. You can also pull down on the file grid when you’re at the top.
- **Files refreshed** appears briefly near the top of the screen after a successful pull or **Retry**. Automatic refreshes stay quiet.

### Technical Changes

- Expand device tests for gestures, refresh feedback, retries and Back navigation.

## [1.0.7]

### Added

- Pull down on the gallery to check for new files and retry missing previews. Snap Copy also refreshes when you return to the app. If the connection fails, the gallery stays open and you can tap **Retry**.

### Improved

- Unchanged files keep their selections and download results. When a sender replaces a file with the same name, Snap Copy uses its size and expiry time to recognize the new version and select it for download.
- The home screen shows the Snap Copy artwork and scanning instructions above the action buttons.

### Fixed

- Downloads skip files that expire while waiting. **Retry failed** only retries files that failed and are still available.

### Technical Changes

- Invalidate cached previews for replacements and recalculate batch progress when files expire. Add regression tests for refresh and expiry.

## [1.0.6]

### Improved

- Tap **Folder** to see your current save location first, marked with a checkmark. For folders in internal storage, you can also see the path.
- After you switch to Downloads or another folder, the Snap Copy shortcut disappears. To return to the original folder, choose **Browse folders** and select `Download/Snap Copy/`.

### Fixed

- Snap Copy now remembers your folder choice even if Android restarts the app while the system picker is open.

### Technical Changes

- Add folder picker regression tests and standardize formatting with EditorConfig and Git line-ending rules.

## [1.0.5]

### Added

- Scan Snap Copy QR codes with the bundled camera scanner. The scanner works offline, and the app needs a connection to load files. Scan the same code again to retry a failed connection.

### Improved

- Browse galleries with previews sized for the screen. Snap Copy can reuse previews in memory without saving them to disk.
- See how many files you left unselected in the download summary.

### Fixed

- Get a clear error if a transfer has duplicate file IDs. Downloads with incomplete or mismatched file sizes are marked as failed.
- Cancel a retry without losing track of unfinished files. The Cancel button stays visible with larger text.

### Technical Changes

- Bundle ML Kit with CameraX, preserve scanner constructors in optimized builds and reduce memory use during batch downloads.

## [1.0.2]

### Improved

- Tap a folder row to choose where files are saved. Each option shows its path.

## [1.0.1]

### Added

- Save directly to Downloads.

### Improved

- See larger previews when available.

## [1.0.0]

### Added

- Open a transfer link, preview files and download your selection.
- Keep the screen awake during downloads with automatic dimming.

### Technical Changes

- Configure Android App Links and prepare signed APK downloads.
