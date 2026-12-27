# Snap Request for Android

[Project handoffs](README.md) · [Shared feature brief](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/handoffs/snap-request.md) · [HTTP contract](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/HTTP.md)

Route upload-only request links without treating them as downloadable galleries.

Requires isolated owner and contributor grants, independent storage limits and owner events.

Related handoffs — [Shared WebSockets](websockets.md)

## Integration points

Extend the scanner link classifier in `data/Transfer.kt` and the dispatcher in `MainActivity.kt`. Keep Android ownership in the web app initially.

## Implementation

1. Recognize only the agreed HTTPS contribution route with valid invitation data. Open the web contributor view until native review and append-only uploads are supported. Avoid a browser-to-app loop.
2. If adding native submission, reuse Share selection with the request-specific client. Show only the user’s pending files and receipt of submission. Do not call the ordinary list, preview or delete APIs.

## Acceptance

Test an expired link, malformed QR, mixed unsupported files and repeated names from different phones. Confirm no request credential reaches logs or saved instance state.

**Cross-client check [SR](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/TESTING.md#scenarios)** — Two contributors submit the same filename. Verify neither sees the other, the owner receives both and closing intake prevents further publication.
