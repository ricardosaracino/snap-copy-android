# Live gallery for Android

[Project handoffs](README.md) · [Shared feature brief](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/handoffs/live-gallery.md) · [Event protocol](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/WEBSOCKETS.md)

Refresh the gallery without changing the selection or losing download results.

Requires versioned snapshots and transfer events.

Related handoffs — [File UUIDs](file-uuids.md) · [Shared WebSockets](websockets.md)

## Integration points

Build on pull-to-refresh in `GalleryViewModel.kt`, `GalleryState.kt` and `ui/TransferGallery.kt`. Reuse the existing thumbnail and duplicate handling.

## Implementation

1. Send manual and socket refreshes through one merge keyed by transfer and file UUID. Check the revision before reusing state. Preserve stable list keys for unchanged rows. Drop stale preview cache entries for replacements.
2. Keep the current batch immutable. Announce additions without moving focus or scroll. Queue at most one follow-up refresh. Clear protected content on lock and resume under the existing privacy preference.

## Acceptance

Test rotation, missing previews, returning from the folder picker, a completed item replaced with equal-size content and a deletion mid-download.

**Cross-client check [LG](https://github.com/ricardosaracino/snap-copy-proposal/blob/main/TESTING.md#scenarios)** — Add, replace and remove files while one is saving. Preserve progress, selection and scroll for unchanged revisions. Rejoin after a missed event.
