# Transfer receipts for Android

[Project handoffs](README.md) · [Shared feature brief](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/handoffs/transfer-receipts.md) · [HTTP contract](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/HTTP.md)

## Both transfer directions

[TransferApi](../app/src/main/java/cc/snapcopy/app/data/TransferApi.kt) claims each original on GET. It verifies the bytes, decrypts Secure Copy locally and waits for destination publication before confirming. Failure or cancellation releases the claim. A lost acknowledgement leaves the local save intact.

[ReverseApi](../app/src/main/java/cc/snapcopy/app/data/ReverseApi.kt) checks the invitation and uses a separate receipt token for private status. [Sender](../app/src/main/java/cc/snapcopy/app/Sender.kt) reconciles its own uploaded UUIDs after subscription, reconnect, changes and later batches. It keeps watching transferred files while the invitation is active. A missing upload is removed from the queue after a successful status check. A confirmed burn shows **Burned** and stays in the totals. Other removals show **Deleted**. Neither action removes the original on the phone.

A receipt records a client confirmation. Browser dispatch can precede a disk save.

## Verification

[DeliveryTest](../app/src/test/java/cc/snapcopy/app/DeliveryTest.kt) and [ReverseCopyTest](../app/src/test/java/cc/snapcopy/app/ReverseCopyTest.kt) passed for confirmation, stale settings, private grants, confirmed burns and deletions before and after a receipt. Test a live transfer between a phone and desktop before release.

**Cross-client check [TR](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/TESTING.md#scenarios)** — Distinguish save success, download-manager dispatch, failed decryption, interrupted write and duplicate confirmation. Only one verified client acknowledgement counts.
