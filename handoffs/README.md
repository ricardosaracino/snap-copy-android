# Snap Copy Android handoffs

[Lifecycle and status definitions](../AGENTS.md#handoff-lifecycle)

Status describes the linked scope on `main`. Confirm deployment or store availability separately.

[Shared proposal](https://github.com/ricardosaracino/snap-copy-proposal) · [Roadmap](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/ROADMAP.md) · [All projects](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/handoffs/README.md) · [Acceptance tests](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/TESTING.md)

## Implemented on Android

| Handoff                         | Status      | Android behavior                                                                                                      | Test |
| ------------------------------- | ----------- | --------------------------------------------------------------------------------------------------------------------- | ---- |
| [Reverse Copy](reverse-copy.md) | Implemented | Scan a private upload link, review files and send them with Standard or Secure Copy.                                  | RC   |
| [File UUIDs](file-uuids.md)     | Implemented | Android 2.1.1 uses server file UUIDs for gallery rows, previews and downloads and validates them in upload responses. | DB   |

See the [user guide](../README.md#reverse-copy) and [release checks](../docs/github-releases.md#verify-the-release-apk) for both transfer directions.

## Proposed work

The original proposals were based on [main at 121d93c](https://github.com/ricardosaracino/snap-copy-android/tree/121d93c94bb751a8efb1e6c6f2e138be5440e83d). Kotlin paths in the briefs are relative to `app/src/main/java/cc/snapcopy/app/`.

| Handoff                                       | Status  | Outcome                                                                                      | Test |
| --------------------------------------------- | ------- | -------------------------------------------------------------------------------------------- | ---- |
| [Shared WebSockets](websockets.md)            | Planned | Keep one foreground connection for active Android subscriptions.                             | WS   |
| [Live gallery](live-gallery.md)               | Planned | Refresh the gallery without changing the selection or losing download results.               | LG   |
| [Snap Paste](snap-paste.md)                   | Planned | Let a user deliberately paste text or an image for transfer and copy eligible incoming text. | SP   |
| [Strip metadata](strip-metadata.md)           | Planned | Create a cleaned photo in private working storage before sending it.                         | SM   |
| [Android Share integration](android-share.md) | Planned | Make Snap Copy available in the Android Sharesheet for supported files and text.             | AS   |
| [Snap Lens](snap-lens.md)                     | Planned | Turn document capture into a reviewed input for an existing phone upload.                    | SL   |
| [Sender recovery](sender-recovery.md)         | Planned | Recover private sender status with a one-time code.                                          | RCV  |
| [Transfer receipts](transfer-receipts.md)     | Planned | Report a confirmed local save for the exact file revision.                                   | TR   |
| [Burn after download](burn-after-download.md) | Planned | Receive burn-enabled originals without consuming a failed or cancelled save.                 | BA   |
| [Snap Copy Live](snap-copy-live.md)           | Planned | Pair from the scanner and keep approved offers available during the foreground session.      | PL   |
| [Snap Request](snap-request.md)               | Planned | Route upload-only request links without treating them as downloadable galleries.             | SR   |

## Verification

Run the [Android checks](../README.md#build-and-test) and follow the [project instructions](../AGENTS.md). Check rotation and privacy settings on a test device. Update the privacy text and release notes for changes in behavior. Keep proposals out of store announcements.
