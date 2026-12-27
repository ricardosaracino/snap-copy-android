# Reverse Copy for Android

[Project handoffs](README.md) · [Shared feature brief](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/handoffs/reverse-copy.md) · [HTTP contract](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/HTTP.md)

Use Scan for both incoming download QR codes and outgoing phone transfers.

Depends on authorized receive scopes and the shared event channel.

Related handoffs — [Shared WebSockets](websockets.md)

## Integration points

Update `data/Transfer.kt`, `QrCameraActivity.kt` and `MainActivity.kt`. Keep existing Standard and Secure download destinations intact.

## Implementation

1. First support a browser bridge for validated HTTPS send invites on snapcopy.cc. Reject malformed paths, foreign hosts, unexpected ports, user info and missing secrets. Do not claim the send App Links until the native destination works.
2. Then add native selection, review, matching code, approval, grant exchange and a cancellable sender queue. Register both send prefixes in `AndroidManifest.xml`. Implement encryption and manifest publication before advertising native Secure sends.

## Acceptance

Exercise the OS camera, bundled scanner and app links. Test browser fallback without intent loops, process death after claim, cancellation and invalid QR input. Preserve the current receive gallery.

**Cross-client check [RC](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/TESTING.md#scenarios)** — Receive two phone files on the PC, reject a second claimant and verify the phone alone can write. A closed invitation cannot publish another file.
