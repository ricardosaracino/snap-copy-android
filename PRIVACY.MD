# Snap Copy for Android Privacy Policy

Last updated: 2027-01-02

Snap Copy for Android, developed by Ricardo Saracino, lets you send and receive files with [Snap Copy](https://snapcopy.cc/) without an account.

## What the service receives

The app uses HTTPS to fetch the file list and load previews as you browse. When you tap **Download**, it requests the selected files. The service receives your IP address, the transfer ID and the IDs of the files you request. Resuming a transfer or pulling down in the gallery can refresh the list.

For live updates, the app sends the transfer ID and sharing mode over HTTPS to request a single-use ticket. It uses that ticket on a secure WebSocket to learn when to fetch the file list again. While sending, the app uses one private subscription for file changes and receipts. It uses the separate receipt token over HTTPS to request a ticket and check transfer status. The socket carries a one-time ticket and change notifications without file contents or filenames. The subscription ends when you leave or lock the gallery, switch transfers or put the app in the background. A download you already started can finish independently.

After Android saves a file, it sends a confirmation to the service. The sender can see which files transferred and when. If burn is enabled, the service removes the shared copy. Your downloaded copy stays on your device. Previews do not count as downloads.

### Reverse Copy

The app checks private upload links with the service. When you choose files, Android grants access to the documents you picked. Snap Copy reads their names, sizes and available previews for review. It keeps the document identifiers in memory so it can skip files already in the upload queue. It sends selected files only when you tap **Upload** or retry a failed upload. A cloud provider may download documents to your device when you preview or send them.

Standard Copy sends filenames and original contents. Secure Copy encrypts filenames, files and any previews on your device. It sends the encrypted transfer key and the information needed to unlock it with your separate key. **Generate passphrase** picks six random words on your device. Snap Copy never sends the key you enter or generate to the service.

The QR code on your computer contains a private upload link. Anyone with that link can change or delete files, set burn on eligible files and view transfer receipts until the invitation closes. A browser can confirm before a file reaches disk. Snap Copy keeps the write token, receipt token and upload selection in memory and excludes them from saved screen state. Leaving the app with **Clear gallery on opening** cancels pending uploads. Files already uploaded remain subject to service retention.

### Standard Share

The service processes filenames and file contents and generates previews for supported images. Anyone with the link or QR code can preview and download available files. Share it only with intended recipients.

### Secure Share

You need the transfer key as well as the link or QR code. Share them separately. When you tap **Continue**, the app fetches the information it needs to check your key on the device. It never sends the key to the service, adds it to the link or saves it for later.

The service can see encrypted filenames, the sizes of encrypted files and expiry times. Your device decrypts filenames for screen readers and saving, displays decrypted previews and decrypts selected files as you download them.

The unlocked session stays in memory. Snap Copy hides the secure gallery when you go Home or switch apps. You need the key again to reopen the transfer. An active download can keep using the session until it finishes or you cancel it. Opening the scanner, folder picker or access settings from Snap Copy keeps the session open.

To lock the gallery immediately, tap **Lock** at the left end of the bottom bar. Changing the theme keeps the gallery unlocked. Snap Copy discards partially entered keys when you leave the app. The session also ends when you change transfers, the transfer expires or Android restarts the app process.

## Screen privacy

**Options (⋮) → Privacy → Clear gallery on opening** is enabled by default. When you go Home or switch apps, Snap Copy clears the current gallery so you return to the home screen. Downloads in progress can finish first with the gallery hidden. Clearing the gallery leaves saved files and the original transfer in place.

Choose **Resume last gallery** to return to the current transfer when available. With this option, Snap Copy includes the transfer ID and sharing mode in Android’s saved screen state. Secure transfers still require a key. Snap Copy stores your privacy and theme preferences on your device.

On Android 13 and newer, Snap Copy asks Android to hide the transfer screen in [Recent apps](<https://developer.android.com/reference/android/app/Activity#setRecentsScreenshotEnabled(boolean)>). You can still take screenshots of an open Standard Share gallery.

While the Secure Share key prompt or gallery is open, Snap Copy asks Android to [block screenshots](https://developer.android.com/reference/android/view/WindowManager.LayoutParams#FLAG_SECURE) and keep that window off non-secure displays. This protection does not apply to saved files you open in other apps.

## Camera and QR codes

When you allow camera access and open the scanner, Google ML Kit reads QR codes on your device, even offline. Snap Copy does not save or upload camera frames. You can revoke camera access in Android settings and still open transfer links.

[ML Kit](https://developers.google.com/ml-kit/terms) sends Google [diagnostic and usage data](https://developers.google.com/ml-kit/android-data-disclosure), including device and app details, installation identifiers, scanner settings, processing times and error codes. Google uses these metrics to maintain and improve the scanner. ML Kit does not send images or decoded QR contents to Google.

## Previews and downloads

- Snap Copy can reuse Standard Share previews in memory. Secure Share previews are decrypted in memory for display. The app disables disk caching for both types of preview.
- On Android 10 and newer, Snap Copy saves new files in Downloads by default without asking for storage access. On Android 8 and 9, you choose a folder first. Open **Options (⋮) → Save location** to change the location. Snap Copy remembers your choice, keeps permission to read and write in a folder you select and checks existing filenames to avoid overwriting files. When you switch folders, Snap Copy asks Android to release the previous folder grant. Clearing app storage resets the preference.
- **Secure Share downloads are decrypted copies.** Anyone with access to the folder may be able to read them. Downloads remain after locking or expiry. Use your file manager to delete them.
- If you choose a cloud folder, its provider may receive decrypted files and sync changes, including deletions, across devices. Its privacy and retention policies apply.

## Duplicate cleanup

**Dedup** checks files saved by any app directly in the current save folder. It skips subfolders. If the folder provider syncs files, reading them may download copies from that provider.

On Android 11 and newer, checking Downloads requires **All files access**. Android gives apps with this permission broad access to read, change and delete files across shared storage. Snap Copy uses it only to check and remove duplicates directly in Downloads. You can decline and still download files. Switching folders does not revoke All files access. You can turn it off in Android settings.

On Android 10, Snap Copy asks for folder access to check Downloads. When you select a custom folder, Snap Copy uses the permission you already granted for that folder.

When you tap **Continue**, Snap Copy compares files of the same size on your device. It keeps the comparison results in memory and does not send file contents or fingerprints to the service. You review the count and total size before tapping **Delete**. Snap Copy compares each pair byte for byte and rechecks file information before deleting a copy. It skips files that have changed, can no longer be read or have conflicting details from the folder provider. Cancelling stops further deletions. Snap Copy cannot undo completed deletions.

## Service retention and contact

The [service privacy policy](https://snapcopy.cc/privacy-policy#privacy-policy-retention) describes automatic cleanup of uploaded files and previews after about an hour. Timing can vary, and files may disappear sooner. Deleting a download does not remove the original from the service.

For privacy questions or deletion requests, use the [Snap Copy privacy contact](https://snapcopy.cc/privacy-policy#privacy-policy-contact). Please leave transfer keys, private links, QR codes and files out of your message.
