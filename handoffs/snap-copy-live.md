# Snap Copy Live for Android

[Project handoffs](README.md) · [Shared feature brief](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/handoffs/snap-copy-live.md) · [Event protocol](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/WEBSOCKETS.md)

Pair from the scanner and keep approved offers available during the foreground session.

Reuse the invitation mechanism and authenticated event connection.

Related handoffs — [Shared WebSockets](websockets.md) · [Reverse Copy](reverse-copy.md)

## Integration points

Extend the validated link dispatcher and keep membership separate from `GalleryViewModel.kt` transfer credentials. Reuse the foreground socket.

## Implementation

1. Show the pending peer and matching code. Require both approvals. Add the active pair to native send destinations. Keep one fresh grant per batch and accept incoming offers only after user review.
2. On backgrounding, hide protected state and close subscriptions. Resume with a fresh ticket only for valid membership. Clear the member grant and queued references on unlink or expiry.

## Acceptance

Test a Share intent during pairing, a third member, simultaneous opposite sends, relock, process death and a stale offer after disconnect.

**Cross-client check [PL](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/TESTING.md#scenarios)** — Approve two devices once, send in both directions, reconnect one and reject a third device. Ending the session stops new offers.
