# Transfer receipts for Android

[Project handoffs](README.md) · [Shared feature brief](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/handoffs/transfer-receipts.md) · [HTTP contract](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/HTTP.md)

Report a confirmed local save for the exact file revision.

Requires revision-bound delivery claims and private sender status.

Related handoffs — [Shared WebSockets](websockets.md)

## Integration points

Integrate claims into `data/TransferApi.kt`, `data/AndroidStorage.kt` and `GalleryViewModel.kt`. Respect both MediaStore and user-selected destination providers.

## Implementation

1. Distinguish network completion from successful decryption, output close and destination publication. Only confirm after the destination reports success. Leave the existing Saved badge about the local outcome.
2. Retry a lost confirmation with the same key. Show pending confirmation separately from download failure. Do not re-save a file to retry its receipt. Stop reporting after the deadline.

## Acceptance

Test provider close failure, denied access, cancellation, duplicate naming, a bad final encrypted record and a lost acknowledgement.

**Cross-client check [TR](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/TESTING.md#scenarios)** — Distinguish save success, download-manager dispatch, failed decryption, interrupted write and duplicate confirmation. Only one verified client acknowledgement counts.
