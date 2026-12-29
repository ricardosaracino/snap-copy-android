# Snap Copy Android handoffs

[Shared proposal](https://github.com/ricardosaracino/snap-copy-proposal) · [Roadmap](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/ROADMAP.md) · [All projects](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/handoffs/README.md) · [Acceptance tests](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/TESTING.md)

## Implemented on Android

| Handoff | Android behavior | Test |
| --- | --- | --- |
| [Reverse Copy](reverse-copy.md) | Scan a private upload link, review files and send them with Standard or Secure Copy. | RC |
| [File UUIDs](file-uuids.md) | Android 2.1.1 uses server file UUIDs for gallery rows, previews and downloads and validates them in upload responses. | DB |

See the [user guide](../README.md#reverse-copy) and [release checks](../docs/github-releases.md#verify-the-release-apk) for both transfer directions.

## Proposed work

The original proposals were based on [main at 121d93c](https://github.com/ricardosaracino/snap-copy-android/tree/121d93c94bb751a8efb1e6c6f2e138be5440e83d). Kotlin paths in the briefs are relative to `app/src/main/java/cc/snapcopy/app/`.

| Handoff                                       | Outcome                                                                                     | Test |
| --------------------------------------------- | ------------------------------------------------------------------------------------------- | ---- |
| [Shared WebSockets](websockets.md)             | Keep one foreground connection for active Android subscriptions.                            | WS   |
| [Live gallery](live-gallery.md)               | Refresh the gallery without changing the selection or losing download results.               | LG   |
| [Snap Paste](snap-paste.md)                   | Let a user deliberately paste text or an image for transfer and copy eligible incoming text. | SP   |
| [Strip metadata](strip-metadata.md)           | Create a cleaned photo in private working storage before sending it.                         | SM   |
| [Android Share integration](android-share.md) | Make Snap Copy available in the Android Sharesheet for supported files and text.             | AS   |
| [Snap Lens](snap-lens.md)                     | Turn document capture into a reviewed input for an existing phone upload.                    | SL   |
| [Transfer receipts](transfer-receipts.md)     | Report a confirmed local save for the exact file revision.                                   | TR   |
| [Burn after download](burn-after-download.md) | Receive burn-enabled originals without consuming a failed or cancelled save.                 | BA   |
| [Snap Copy Live](snap-copy-live.md)           | Pair from the scanner and keep approved offers available during the foreground session.      | PL   |
| [Snap Request](snap-request.md)               | Route upload-only request links without treating them as downloadable galleries.             | SR   |

## Verification

Run the [Android checks](../README.md#build-and-test) and follow the [project instructions](../AGENTS.md). Check rotation and privacy settings on a test device. Update the privacy text and release notes for changes in behavior. Keep proposals out of store announcements.
