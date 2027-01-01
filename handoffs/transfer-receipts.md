# Transfer receipts for Android

[Project handoffs](README.md) · [Shared feature brief](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/handoffs/transfer-receipts.md) · [HTTP contract](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/HTTP.md)

Report a confirmed local save for the exact file revision.

Requires revision-bound delivery claims and private sender status.

Related handoffs — [Shared WebSockets](websockets.md)

## Delivery requirements

Deliver receipts together with [burn after download](burn-after-download.md) and [sender recovery](sender-recovery.md). Inform recipients before saving. Count each file UUID once after a complete original response and a client report of successful verification, write and close. Never count a preview, browser dispatch, cancellation or failed save. A receipt cannot prove identity or viewing.

Show **Transferred** and a transferred count on the sender. Keep the status grant separate from write access. Use `receipt.changed` for private snapshot refresh and `transfer.changed` for listing refresh. Reconcile on reconnect. Keep only the file UUID, time and burn result after consumption, until transfer expiry.

## Integration points

Integrate claims into `data/TransferApi.kt`, `data/AndroidStorage.kt` and `GalleryViewModel.kt`. Respect both MediaStore and user-selected destination providers.

## Implementation

1. Distinguish network completion from successful decryption, output close and destination publication. Only confirm after the destination reports success. Leave the existing Saved badge about the local outcome.
2. Retry a lost confirmation with the same key. Show pending confirmation separately from download failure. Do not re-save a file to retry its receipt. Stop reporting after the deadline.

## Acceptance

Test provider close failure, denied access, cancellation, duplicate naming, a bad final encrypted record and a lost acknowledgement.

**Cross-client check [TR](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/TESTING.md#scenarios)** — Distinguish save success, download-manager dispatch, failed decryption, interrupted write and duplicate confirmation. Only one verified client acknowledgement counts.
