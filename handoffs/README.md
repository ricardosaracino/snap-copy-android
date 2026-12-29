# Snap Copy Android handoffs

[Shared proposal](https://github.com/ricardosaracino/snap-copy-proposal) · [Roadmap](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/ROADMAP.md) · [All projects](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/handoffs/README.md) · [Acceptance tests](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/TESTING.md)

The original proposals were based on [main at 121d93c](https://github.com/ricardosaracino/snap-copy-android/tree/121d93c94bb751a8efb1e6c6f2e138be5440e83d). These briefs describe proposed work.

Android 2.1 supports both [Reverse Copy uploads](../README.md#reverse-copy) and [receiving files](../README.md#receiving-files). The file UUID handoff covers both flows. Kotlin file paths below are relative to `app/src/main/java/cc/snapcopy/app/`.

| Handoff                                       | Outcome                                                                                      | Test |
| --------------------------------------------- | -------------------------------------------------------------------------------------------- | ---- |
| [File UUIDs](file-uuids.md)                   | Validate upload UUIDs and use file UUIDs for gallery rows, previews and downloads.           | DB   |
| [Shared WebSockets](websockets.md)            | Keep one foreground connection for active Android subscriptions.                             | WS   |
| [Reverse Copy](reverse-copy.md)               | Use Scan for both incoming download QR codes and outgoing phone transfers.                   | RC   |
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

Run unit tests and lint with the Gradle wrapper. Use connected tests for changes to intents, permissions, storage, lifecycle or Compose. Check rotation and privacy settings.

Follow the [project instructions](../AGENTS.md). Update privacy text and release notes when behaviour changes. Keep planned work out of store announcements.
