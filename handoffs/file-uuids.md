# File UUIDs for Snap Copy Android

[Android handoffs](README.md) · [File contract](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/HTTP.md#file-uuids) · [API storage](https://github.com/ricardosaracino/snap-copy-api/blob/main/handoffs/sqlite-wal.md#file-uuids) · [Deployment tests](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/TESTING.md#sqlite-wal-recovery)

Android 2.1.1 uses the file UUID contract on `/api/v2` for receiving and sending. The server owns the mapping of files to UUIDs. This change requires no new Android storage permissions or local database.

## Identity and requests

| Value | Android use |
| --- | --- |
| Transfer identifier | The scanned link scopes the session, listing, manifest and file requests. |
| File `uuid` | The server identifies one published file. The gallery uses this value for selection, progress, retries, results and preview requests. |
| Standard `filename` | Display the name and use it as the fallback when saving the attachment. |
| Secure `filename` | Retain the encrypted name for authentication within the unlocked session. Display the decrypted name. |
| Local upload key | Tie selection and retries to the staged document, including after the server acknowledges it. |

[TransferApi](../app/src/main/java/cc/snapcopy/app/data/TransferApi.kt) rejects an entire listing if a file UUID is missing, repeated or outside the canonical lowercase UUID v4 format. [StandardApi](../app/src/main/java/cc/snapcopy/app/data/StandardApi.kt) accepts preview URLs only for the expected origin, route and file. The [route table](../README.md#file-uuids-in-api-v2) shows the API base for each mode.

[SecureApi](../app/src/main/java/cc/snapcopy/app/data/SecureApi.kt) requests previews and originals by file UUID. [SecureCrypto](../app/src/main/java/cc/snapcopy/app/data/SecureCrypto.kt) uses the encrypted filename to authenticate the existing v2 streams. Locking ends access to decrypted previews. Secure requests never fall back to Standard Share.

## Refresh and upload behavior

- [GalleryState](../app/src/main/java/cc/snapcopy/app/GalleryState.kt) retains selection and results while the UUID matches. A replacement starts selected with a new preview and no prior result, even when its name, size and expiry are identical.
- [GalleryViewModel](../app/src/main/java/cc/snapcopy/app/GalleryViewModel.kt) binds a running save to its original file. Late results cannot mark a replacement as saved. Refreshing leaves existing downloads on the phone.
- [Reverse Copy](reverse-copy.md) validates the returned UUID for each successful upload. Secure Copy also checks that the returned filename matches the encrypted multipart name. Retries reuse the original encrypted filename, transfer key and manifest. The local key stays off the wire.

## Verification

Run the [Android checks](../README.md#build-and-test). The regression tests cover the following cases.

- [ContractTest](../app/src/test/java/cc/snapcopy/app/ContractTest.kt) checks exact request paths, invalid IDs and preview origins, expiry and stale responses.
- [GalleryViewModelTest](../app/src/test/java/cc/snapcopy/app/GalleryViewModelTest.kt) checks replacement, metadata changes, cancellation, late callbacks and retries.
- [SecureTransferTest](../app/src/test/java/cc/snapcopy/app/SecureTransferTest.kt) and [SecureGalleryDeviceTest](../app/src/androidTest/java/cc/snapcopy/app/SecureGalleryDeviceTest.kt) check decryption with separate file UUIDs and encrypted names, wrong keys, locking, rotation and saves.
- The [Reverse Copy tests](reverse-copy.md#verification) cover upload acknowledgements, encrypted names and lost responses.

Before rollout, verify that the target API issues file UUIDs for listings and uploads. Follow the [release checklist](../docs/github-releases.md#verify-the-release-apk) for Standard and Secure transfers in both directions with Web and Windows.
