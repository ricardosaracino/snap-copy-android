# Shared WebSockets for Android

[Project handoffs](README.md) · [Shared feature brief](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/handoffs/websockets.md) · [Event protocol](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/WEBSOCKETS.md)

## Android implementation

[MainActivity](../app/src/main/java/cc/snapcopy/app/MainActivity.kt) binds collection to the started activity. [GalleryViewModel](../app/src/main/java/cc/snapcopy/app/GalleryViewModel.kt) selects the visible receiving transfer. Changing transfers, locking the gallery or stopping the activity retires the subscription. A save or receipt confirmation already in progress keeps its own lifetime.

- [EventSocket](../app/src/main/java/cc/snapcopy/app/data/EventSocket.kt) requests a single-use ticket from `POST /api/v2/event-tickets` for each subscription. It routes version 1 frames by subscription ID over one shared connection to `/api/v2/events`. The last subscriber closes the socket. Stopping during ticket acquisition cancels the HTTP call.
- [TransferEvents](../app/src/main/java/cc/snapcopy/app/data/TransferEvents.kt) checks the subscription acknowledgement, epoch and revision. Duplicate and older change events are ignored. Reconnection uses a new ticket and starts a new revision sequence. Retry delays grow from one to sixteen seconds and reset after a successful subscription. Denied or ended scopes prompt a final HTTP check and stop retrying.
- [Sender](../app/src/main/java/cc/snapcopy/app/Sender.kt) watches both private receipts and changes to the file list on the same socket. Only the receipt subscription uses the receipt token. The private acknowledgement, `receipt.changed` and `transfer.changed` prompt a private status read. This also catches deletions that produce no receipt. [ReverseCopyTest](../app/src/test/java/cc/snapcopy/app/ReverseCopyTest.kt) verifies the grant and file reconciliation.
- The [live gallery](live-gallery.md) fetches the current file list through the same HTTP path as a manual refresh. A WebSocket message alone cannot mark a download successful or remove a file.

## Verification

- [TransferEventsTest](../app/src/test/java/cc/snapcopy/app/TransferEventsTest.kt) passed against MockWebServer for receipt and transfer events on one connection, independent cancellation, ticket expiry, denied access and reconnection with a new epoch. [DeliveryTest](../app/src/test/java/cc/snapcopy/app/DeliveryTest.kt) also checks reordered revisions.
- [GalleryViewModelTest](../app/src/test/java/cc/snapcopy/app/GalleryViewModelTest.kt) passed for transfer switches, relocking, refresh bursts and an active download.
- [LifecycleDeviceTest](../app/src/androidTest/java/cc/snapcopy/app/LifecycleDeviceTest.kt) verified a single active subscription across backgrounding and rotation while a save finished on Android 16.

## Release status

The Android implementation is verified locally. Before rollout, run the shared scenario against a deployment that supports both endpoints.

**Cross-client check [WS](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/TESTING.md#scenarios)** — Connect two clients, commit an upload, disconnect one client and verify recovery with an HTTP snapshot. Reject a reused ticket and an expired grant.
