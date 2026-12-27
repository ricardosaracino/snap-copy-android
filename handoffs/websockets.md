# Shared WebSockets for Android

[Project handoffs](README.md) · [Shared feature brief](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/handoffs/websockets.md) · [Event protocol](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/WEBSOCKETS.md)

Keep one foreground connection for active Android subscriptions.

Implement the shared transport before enabling any live views.

## Integration points

Use the existing OkHttp stack beside `data/TransferApi.kt`. Bind subscription ownership to the visible session in `MainActivity.kt` and `GalleryViewModel.kt`.

## Implementation

1. Exchange scoped tickets over HTTPS. Parse versioned frames into typed updates. Refresh through the existing data layer, coalescing bursts with one active request per scope.
2. Respect the existing clear-gallery and relock preferences. Retire subscriptions on stop or lock and reconcile once after return. A stopped socket must not cancel a user-approved file write.

## Acceptance

Use MockWebServer for ticket expiry, disconnect, background return and reordered responses. Rotate during a save and ensure no duplicate socket or leaked private preview.

**Cross-client check [WS](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/TESTING.md#scenarios)** — Connect two clients, commit an upload, disconnect one client and verify recovery with an HTTP snapshot. Reject a reused ticket and an expired grant.
