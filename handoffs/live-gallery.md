# Live gallery for Android

[Project handoffs](README.md) · [Shared feature brief](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/handoffs/live-gallery.md) · [Event protocol](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/WEBSOCKETS.md)

## Current behavior

[GalleryViewModel](../app/src/main/java/cc/snapcopy/app/GalleryViewModel.kt) watches the visible, unlocked receiving gallery after its first listing, including an empty list. [Shared WebSockets](websockets.md) signal when to refresh the HTTP listing. Pull-to-refresh remains available without the socket.

The gallery combines bursts into one refresh and queues at most one follow-up. It preserves the reviewed batch during a download. [GalleryState](../app/src/main/java/cc/snapcopy/app/GalleryState.kt) keeps selections and results by [file UUID](file-uuids.md), and a replacement gets its own preview and selection.

Once a successful listing confirms a removal, the file is no longer selectable or eligible for retry. A disabled tile stays in place for one second with a red **Deleted** badge. A new listing can restore the file without an earlier timer hiding it. Expired files disappear without a deletion badge. If the whole transfer is unavailable, Android clears the list and shows a link error without interrupting local duplicate cleanup.

## Verification

[GalleryViewModelTest](../app/src/test/java/cc/snapcopy/app/GalleryViewModelTest.kt) passed for coalescing, manual refresh during a live request, late responses, remote deletions, restored files, missing transfers, changes during a save and secure relocking. [LifecycleDeviceTest](../app/src/androidTest/java/cc/snapcopy/app/LifecycleDeviceTest.kt) checked foreground ownership and rotation during a save on Android 16.

## Remaining work

Confirm the HTTP snapshot version contract before comparing its revision to the event stream. Add accessible announcements for additions in [TransferGallery](../app/src/main/java/cc/snapcopy/app/ui/TransferGallery.kt) without moving focus or scroll. Check missing previews, folder picker return, equal-size replacements and deletion mid-download with two clients.

**Cross-client check [LG](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/TESTING.md#scenarios)** — Add, replace and remove files while one is saving. Preserve progress, selection and scroll for unchanged revisions. Rejoin after a missed event.
