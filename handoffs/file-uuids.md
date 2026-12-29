# File UUIDs for Snap Copy Android

[Android handoffs](README.md) · [File contract](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/HTTP.md#file-uuids) · [API storage](https://github.com/ricardosaracino/snap-copy-api/blob/main/handoffs/sqlite-wal.md#file-uuids) · [Migration tests](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/TESTING.md#sqlite-wal-recovery)

**Proposed change for Android 2.1 sending and receiving.** Keep the transfer UUID in the scanned
link. Use the API's file `uuid` for gallery identity, previews and downloads. Keep `filename`
separate. SQLite and the file mapping live on the server. No local database or storage
permission change is required.

## Contract and model

| Value               | Android use                                                                                             |
| ------------------- | ------------------------------------------------------------------------------------------------------- |
| Transfer UUID       | Keep the existing Standard or Secure link, QR parsing, manifest lookup and session scope.               |
| File `uuid`         | Use the server-issued identifier for exactly one published file.                                        |
| Standard `filename` | Show the display name and retain safe attachment naming when saving.                                    |
| Secure `filename`   | Keep the encrypted value for local authentication and decryption. Show only the decrypted display name. |

1. In [Transfer.kt](../app/src/main/java/cc/snapcopy/app/data/Transfer.kt) replace `TransferFile.slug` with a file UUID in the new
   model. Keep the display name independent from the encrypted name. Carry the encrypted value
   in the unlocked Secure session for as long as the file can be requested.
2. In [TransferApi.kt](../app/src/main/java/cc/snapcopy/app/data/TransferApi.kt) validate canonical UUIDs and reject missing,
   malformed or duplicate IDs in a listing. Reuse the shared HTTP, expiry and cancellation
   handling. Request `GET /download/:transferUuid/:fileUuid` under the selected mode. Never
   generate a file ID on the phone or build a path from the display name.
3. In [StandardApi.kt](../app/src/main/java/cc/snapcopy/app/data/StandardApi.kt) preserve the same-origin preview checks,
   content length checks, safe filename fallback and existing destination collision handling.

## Reverse Copy uploads

1. Keep the private link, write token and server deadline checks in [ReverseApi](../app/src/main/java/cc/snapcopy/app/data/ReverseApi.kt).
   Validate the returned `uuid` on every successful upload. A missing or malformed file UUID
   must fail the upload check. For Secure Copy compare the returned `filename` with the exact
   encrypted multipart name separately.
2. In [Sender](../app/src/main/java/cc/snapcopy/app/Sender.kt) and [UploadFile](../app/src/main/java/cc/snapcopy/app/data/UploadFile.kt)
   keep the local selection key independent of the server file UUID. The UUID arrives in
   the upload response. Keep staged selection, progress, cancellation and retries tied
   to their original local rows.
3. Reuse the encrypted filename, transfer key and manifest on retries. Preserve the encrypted
   name in the original and preview stream contexts. Never substitute a local key or file UUID.

## Secure Copy

[SecureApi.kt](../app/src/main/java/cc/snapcopy/app/data/SecureApi.kt) currently requires the filename to equal the slug.
In the UUID contract, validate the two fields independently. Use the file UUID for
`/secure/thumbnail/:transferUuid/:fileUuid` and `/secure/download/:transferUuid/:fileUuid`.
Pass the encrypted filename to [SecureCrypto.kt](../app/src/main/java/cc/snapcopy/app/data/SecureCrypto.kt) for name decryption
and the existing preview and original stream contexts. Rename the old crypto parameter to make
its purpose clear. Keep the v2 manifest, underlying encryption context and bytes unchanged.

Keep the authenticated preview tied to the unlock session and file UUID. Invalidate it on
replacement or lock. Never retry a failed Secure operation as Standard or expose names in logs.

## Gallery and downloads

Update [GalleryState](../app/src/main/java/cc/snapcopy/app/GalleryState.kt), [GalleryViewModel](../app/src/main/java/cc/snapcopy/app/GalleryViewModel.kt) and
[TransferGallery](../app/src/main/java/cc/snapcopy/app/ui/TransferGallery.kt) together. Use the file UUID for selection, Compose
keys, cover and tile requests, progress, results and retry targets within a transfer.

- A refresh that keeps the same UUID preserves that file's selection and completed result.
- A same-name replacement has a new UUID. Drop the old preview, selection and result. Apply
  the current new-file selection rules even when size and expiry match.
- Keep each running save bound to the original UUID. An expired request or late callback
  cannot mark the replacement saved. Never remove an existing local download on refresh.

## Rollout and acceptance

Use the [versioned client transition](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/HTTP.md#client-transition).
Select the contract before sending or receiving. Isolate legacy v2 handling. Never infer a contract
from the identifier's shape or fall back to the old route after a failed UUID lookup.

- Extend [ContractTest](../app/src/test/java/cc/snapcopy/app/ContractTest.kt) with distinct transfer and file UUIDs, malformed
  and repeated IDs, exact request paths, invalid preview origins and stale `404` responses.
- Extend [GalleryViewModelTest](../app/src/test/java/cc/snapcopy/app/GalleryViewModelTest.kt) with refresh, equal-size replacement,
  cancellation, retry and a late completion from the original UUID.
- Use [SecureTransferTest](../app/src/test/java/cc/snapcopy/app/SecureTransferTest.kt) and [SecureGalleryDeviceTest](../app/src/androidTest/java/cc/snapcopy/app/SecureGalleryDeviceTest.kt)
  to verify that the same encrypted name, preview and original still decrypt with a separate
  UUID. Check wrong keys, lock, rotation and saving to a folder with a duplicate name.
- Extend [ReverseCopyTest](../app/src/test/java/cc/snapcopy/app/ReverseCopyTest.kt) and
  [ReverseCopyDeviceTest](../app/src/androidTest/java/cc/snapcopy/app/ReverseCopyDeviceTest.kt)
  with Standard and Secure upload responses, distinct file UUIDs, wrong encrypted names,
  lost responses and retries. Verify the receiving PC opens the original and preview.
- Run the [Android checks](../README.md#build-and-test) when implementing. Verify Standard
  and Secure transfers in both directions with Web and Windows before releasing the UUID client.
