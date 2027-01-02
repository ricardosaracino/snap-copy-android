# Reverse Copy for Android

[Project handoffs](README.md) · [Shared feature brief](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/handoffs/reverse-copy.md) · [HTTP contract](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/HTTP.md)

Android handles Standard and Secure Copy uploads in the app. The [user guide](../README.md#reverse-copy) shows the key prompt, review screens and upload controls.

## How sending works

1. The scanner and Android App Links pass the private HTTPS link to [the link parser](../app/src/main/java/cc/snapcopy/app/data/Transfer.kt). It checks the host, path, transfer UUID and write token. The fragment stays out of API URLs and saved screen state.
2. [Sender](../app/src/main/java/cc/snapcopy/app/Sender.kt) checks the upload window, then stages the documents chosen through the Android picker. Picking a document again preserves its current row. Different documents with the same name get distinct names in Standard Copy.
3. [ReverseApi](../app/src/main/java/cc/snapcopy/app/data/ReverseApi.kt) checks access again before a batch. Secure Copy publishes the manifest before streaming encrypted files. A successful response must satisfy the [file UUID contract](file-uuids.md). Secure Copy also checks the encrypted name.
4. Cancelling keeps completed uploads. A retry sends failed rows after any remaining selection. The link deadline ends the session. Reopen the private link after a process restart.

Use the invitation writer for uploads and [burn settings](burn-after-download.md). The separate [receipt grant](transfer-receipts.md) authorizes private status reads and tickets for the foreground [shared WebSocket](websockets.md). The status snapshot identifies each uploaded file by UUID.

## Verification

- [ReverseCopyTest](../app/src/test/java/cc/snapcopy/app/ReverseCopyTest.kt) checks private links, picker retries, upload responses, cancellation and access errors.
- [ReverseCopyDeviceTest](../app/src/androidTest/java/cc/snapcopy/app/ReverseCopyDeviceTest.kt) covers the gallery, key prompt, manifest and decryption of uploaded files and previews.
- Follow the [release checks](../docs/github-releases.md#verify-the-release-apk) for a receiving computer. The [shared RC scenario](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/TESTING.md#scenarios) also describes invitation and approval behavior for future clients.
