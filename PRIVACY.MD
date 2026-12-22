# Snap Copy for Android Privacy Policy

Last updated December 22, 2026

Snap Copy for Android, developed by Ricardo Saracino, lets you receive files from [Snap Copy](https://snapcopy.cc/) without an account.

## What the service receives

The app uses HTTPS to fetch the file list and load previews as you browse. When you tap **Download**, it requests the selected files. The service receives your IP address, the transfer ID and the IDs of the files you request. Returning to the app or pulling down in the gallery can refresh the list.

### Standard Share

The service processes filenames and file contents and generates previews for supported images. Anyone with the link or QR code can preview and download available files. Share it only with intended recipients.

### Secure Share

You need the transfer key as well as the link or QR code. Share them separately. When you tap **Continue**, the app fetches the information it needs to check your key on the device. It never sends the key to the service, adds it to the link or saves it for later.

The service can see encrypted filenames, the sizes of encrypted files and expiry times. Your device decrypts filenames and previews for display and decrypts selected files as you download them.

The unlocked session stays in memory. Switching apps can leave the gallery unlocked. Tap **Lock** to require the key again. The session also ends when you change transfers, the transfer expires or Android restarts the app process.

## Screen privacy

On Android 13 and newer, Snap Copy asks Android to hide the transfer screen in [Recent apps](https://developer.android.com/reference/android/app/Activity#setRecentsScreenshotEnabled(boolean)). You can still take screenshots of an open Standard Share gallery.

While the Secure Share key prompt or gallery is open, Snap Copy asks Android to [block screenshots](https://developer.android.com/reference/android/view/WindowManager.LayoutParams#FLAG_SECURE) and keep that window off non-secure displays. This protection does not apply to saved files you open in other apps.

## Camera and QR codes

When you allow camera access and open the scanner, Google ML Kit reads QR codes on your device, even offline. Snap Copy does not save or upload camera frames. You can revoke camera access in Android settings and still open transfer links.

[ML Kit](https://developers.google.com/ml-kit/terms) sends Google [diagnostic and usage data](https://developers.google.com/ml-kit/android-data-disclosure), including device and app details, installation identifiers, scanner settings, processing times and error codes. Google uses these metrics to maintain and improve the scanner. ML Kit does not send images or decoded QR contents to Google.

## Previews and downloads

- Android may retain the transfer ID and sharing mode to restore your screen. Snap Copy can reuse Standard Share previews in memory. Secure Share previews are decrypted in memory for display. The app disables disk caching for both types of preview.
- Snap Copy remembers your save location. If you choose a folder, the app keeps permission to read and write there. It checks existing filenames to avoid overwriting files. Tap **Folder** to change the location. After switching folders, Snap Copy asks Android to release any permission it kept for the previous folder. Clearing app storage resets the preference.
- **Secure Share downloads are decrypted copies.** Anyone with access to the folder may be able to read them. Downloads remain after locking or expiry. Use your file manager to delete them.
- If you choose a cloud folder, its provider may receive decrypted files and sync changes, including deletions, across devices. Its privacy and retention policies apply.

## Duplicate cleanup

**Deduplicate** checks the current save folder and skips subfolders. In the built-in Downloads locations, it checks only files saved by Snap Copy. In a custom folder, it can also read and delete duplicates saved by other apps. If the folder provider syncs files, reading them may download copies from that provider.

When you tap **Continue**, the app compares files of the same size on your device. It does not send their contents or fingerprints to Snap Copy. You review the count and total size before tapping **Delete**. The app rechecks both copies and skips files that have changed or can no longer be read. Cancelling stops further deletions. Snap Copy cannot undo completed deletions.

## Service retention and contact

The [service privacy policy](https://snapcopy.cc/privacy-policy#privacy-policy-retention) describes automatic cleanup of uploaded files and previews after about an hour. Timing can vary, and files may disappear sooner. Deleting a download does not remove the original from the service.

For privacy questions or deletion requests, use the [Snap Copy privacy contact](https://snapcopy.cc/privacy-policy#privacy-policy-contact). Please leave transfer keys, private links, QR codes and files out of your message.
