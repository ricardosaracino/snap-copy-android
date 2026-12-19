# Changelog

## Unreleased

### Added

- Document how Snap Copy for Android handles camera access, transfers, scanner diagnostics and saved files.

### Technical Changes

- Maintain separate GitHub and Google Play release histories.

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
