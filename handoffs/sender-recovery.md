# Sender recovery for Android

[Project handoffs](README.md) · [Shared feature brief](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/handoffs/sender-recovery.md) · [HTTP contract](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/HTTP.md)

## Archived

Android sends through [Reverse Copy](reverse-copy.md). The invitation already grants temporary access to uploads and [private status](transfer-receipts.md). The six-digit code proposal is retired. Browser management links do not apply to QR senders.

[Sender](../app/src/main/java/cc/snapcopy/app/Sender.kt) keeps credentials and selections in memory. After process exit, scan a still-active invitation again. Secure Copy requires a separate key. [ReverseCopyTest](../app/src/test/java/cc/snapcopy/app/ReverseCopyTest.kt) covers link validation and separate receipt access.
